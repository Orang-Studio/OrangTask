import { bodyLimit } from 'hono/body-limit'
import { Hono, type Context } from 'hono'
import { cors } from 'hono/cors'
import sql from '../db/client.js'
import { authMiddleware } from '../middleware/auth.js'
import { rateLimit } from '../middleware/rateLimit.js'
import {
  ISSUER, MCP_RESOURCE, OAuthError, SCOPES, approveRequest, cleanClientName, denyRequest,
  exchangeCode, knownResource, loadClient, normalizeScope, randomToken, redirectAllowed, refreshTokens, registerClient,
  revokeToken, validRedirectUri,
} from '../services/oauth.js'
import type { AppEnv } from '../types.js'

const APP_URL = process.env.APP_URL || 'http://localhost:5173'
const open = cors({ origin: '*', allowMethods: ['GET', 'POST', 'OPTIONS'], allowHeaders: ['*'] })

export const wellKnown = new Hono<AppEnv>()

const resourceMetadata = (c: Context) =>
  c.json({
    resource: MCP_RESOURCE,
    authorization_servers: [ISSUER],
    scopes_supported: SCOPES,
    bearer_methods_supported: ['header'],
    resource_name: 'OrangTask',
  })

const serverMetadata = (c: Context) =>
  c.json({
    issuer: ISSUER,
    authorization_endpoint: `${ISSUER}/oauth/authorize`,
    token_endpoint: `${ISSUER}/oauth/token`,
    registration_endpoint: `${ISSUER}/oauth/register`,
    revocation_endpoint: `${ISSUER}/oauth/revoke`,
    scopes_supported: [...SCOPES, 'offline_access'],
    response_types_supported: ['code'],
    response_modes_supported: ['query'],
    grant_types_supported: ['authorization_code', 'refresh_token'],
    token_endpoint_auth_methods_supported: ['none'],
    revocation_endpoint_auth_methods_supported: ['none'],
    code_challenge_methods_supported: ['S256'],
    client_id_metadata_document_supported: true,
    authorization_response_iss_parameter_supported: true,
  })

wellKnown.use('/oauth-*', open)
wellKnown.get('/oauth-protected-resource', resourceMetadata)
wellKnown.get('/oauth-protected-resource/mcp', resourceMetadata)
wellKnown.get('/oauth-authorization-server', serverMetadata)

// proves to openai that the domain is ours, the token comes from their portal
wellKnown.get('/openai-apps-challenge', (c) =>
  process.env.OPENAI_APPS_CHALLENGE ? c.text(process.env.OPENAI_APPS_CHALLENGE) : c.text('Not found', 404))

const app = new Hono<AppEnv>()
app.use('/token', open)
app.use('/register', open)
app.use('/revoke', open)

const problem = (c: Context, code: string, description: string, status: 400 | 401 = 400) => {
  c.header('Cache-Control', 'no-store')
  return c.json({ error: code, error_description: description }, status)
}

async function formBody(c: Context): Promise<Record<string, string>> {
  const raw = await c.req.parseBody().catch(() => ({}))
  return Object.fromEntries(Object.entries(raw).filter((e): e is [string, string] => typeof e[1] === 'string'))
}

app.get('/authorize', rateLimit({ windowMs: 60000, max: 60, keyPrefix: 'oauth-auth' }), async (c) => {
  const q = c.req.query()
  // never redirect before the address is known to belong to the client
  let client
  try {
    client = await loadClient(q.client_id)
  } catch (err) {
    return c.text((err as Error).message, 400)
  }
  if (!q.redirect_uri || !redirectAllowed(client.redirect_uris, q.redirect_uri)) {
    return c.text('redirect_uri is not registered for this client', 400)
  }

  // anyone can register a client, so no redirect before consent
  const fail = (error: string, description: string) => c.text(`${error}: ${description}`, 400)

  if (q.response_type !== 'code') return fail('unsupported_response_type', 'Only code is supported')
  if (q.code_challenge_method !== 'S256' || !/^[A-Za-z0-9_-]{43}$/.test(q.code_challenge ?? '')) {
    return fail('invalid_request', 'PKCE with S256 is required')
  }
  if (!knownResource(q.resource)) return fail('invalid_target', 'Unknown resource')
  if ((q.state ?? '').length > 4000) return fail('invalid_request', 'state is too long')

  const id = randomToken('')
  await sql`
    INSERT INTO oauth_requests (id, client_id, client_name, redirect_uri, scope, state, code_challenge, expires_at)
    VALUES (${id}, ${client.id}, ${client.name}, ${q.redirect_uri}, ${normalizeScope(q.scope)},
      ${q.state ?? null}, ${q.code_challenge}, now() + interval '30 minutes')
  `
  return c.redirect(`${APP_URL}/connect?request=${id}`)
})

const small = bodyLimit({ maxSize: 32 * 1024 })

app.post('/token', small, rateLimit({ windowMs: 60000, max: 300, keyPrefix: 'oauth-token' }), async (c) => {
  const body = await formBody(c)
  c.header('Cache-Control', 'no-store')
  try {
    if (body.grant_type === 'authorization_code') return c.json(await exchangeCode(body))
    if (body.grant_type === 'refresh_token') return c.json(await refreshTokens(body))
    return problem(c, 'unsupported_grant_type', 'Use authorization_code or refresh_token')
  } catch (err) {
    if (err instanceof OAuthError) return problem(c, err.code, err.message)
    throw err
  }
})

const perDay = rateLimit({ windowMs: 86_400_000, max: 1000, keyPrefix: 'oauth-reg-day' })

app.post('/register', small, rateLimit({ windowMs: 60000, max: 60, keyPrefix: 'oauth-reg' }), perDay, async (c) => {
  const body = await c.req.json().catch(() => null)
  const uris = body?.redirect_uris
  if (!Array.isArray(uris) || uris.length === 0 || uris.length > 10 || !uris.every((u) => validRedirectUri(u) && u.length <= 500)) {
    return problem(c, 'invalid_redirect_uri', 'redirect_uris must be https or loopback addresses of at most 500 characters')
  }
  const client = await registerClient(cleanClientName(body.client_name), uris)
  c.header('Cache-Control', 'no-store')
  return c.json({
    client_id: client.id,
    client_id_issued_at: Math.floor(Date.now() / 1000),
    client_name: client.name,
    redirect_uris: client.redirect_uris,
    grant_types: ['authorization_code', 'refresh_token'],
    response_types: ['code'],
    token_endpoint_auth_method: 'none',
    scope: SCOPES.join(' '),
  }, 201)
})

app.post('/revoke', small, rateLimit({ windowMs: 60000, max: 60, keyPrefix: 'oauth-rev' }), async (c) => {
  const { token } = await formBody(c)
  if (token) await revokeToken(token)
  return c.body(null, 200)
})

// consent screen and connected apps, signed in people only
export const oauthApi = new Hono<AppEnv>()
oauthApi.use('*', authMiddleware)
oauthApi.use('*', async (c, next) => {
  if (c.get('viaApiKey')) return c.json({ error: 'Sign in to manage connected apps' }, 403)
  await next()
})

oauthApi.get('/requests/:id', async (c) => {
  const [req] = await sql`
    SELECT client_name, redirect_uri, scope FROM oauth_requests
    WHERE id = ${c.req.param('id')} AND expires_at > now()
  `
  if (!req) return c.json({ error: 'This request has expired, start again from the app' }, 404)
  return c.json({ client_name: req.client_name, host: new URL(req.redirect_uri).host, scopes: req.scope.split(' ') })
})

oauthApi.post('/requests/:id/approve', async (c) => {
  const { scopes } = await c.req.json().catch(() => ({})) as { scopes?: unknown }
  const url = await approveRequest(c.req.param('id'), c.get('userId'), scopes)
  return url ? c.json({ url }) : c.json({ error: 'This request has expired, start again from the app' }, 404)
})

oauthApi.post('/requests/:id/deny', async (c) => {
  const url = await denyRequest(c.req.param('id'))
  return url ? c.json({ url }) : c.json({ error: 'This request has expired, start again from the app' }, 404)
})

oauthApi.get('/grants', async (c) => {
  const grants = await sql`
    SELECT id, client_name, scope, created_at, last_used_at FROM oauth_grants g
    WHERE user_id = ${c.get('userId')} AND EXISTS (SELECT 1 FROM oauth_tokens t WHERE t.grant_id = g.id)
    ORDER BY created_at DESC
  `
  return c.json({ grants, mcp_url: MCP_RESOURCE })
})

oauthApi.delete('/grants/:id', async (c) => {
  await sql`DELETE FROM oauth_grants WHERE id::text = ${c.req.param('id')} AND user_id = ${c.get('userId')}`
  return c.json({ ok: true })
})

export default app
