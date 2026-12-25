import { Hono } from 'hono'
import { bodyLimit } from 'hono/body-limit'
import { cors } from 'hono/cors'
import { createMcpHandler } from '@modelcontextprotocol/server'
import { rateLimit } from '../middleware/rateLimit.js'
import { buildServer } from '../services/mcpTools.js'
import { ISSUER, SCOPES, verifyAccessToken } from '../services/oauth.js'
import type { AppEnv, AppUser } from '../types.js'

const handler = createMcpHandler(({ authInfo }) =>
  buildServer(authInfo!.extra!.user as AppUser, authInfo!.scopes))

const app = new Hono<AppEnv>()

app.use('*', cors({
  origin: '*',
  allowMethods: ['GET', 'POST', 'DELETE', 'OPTIONS'],
  allowHeaders: ['*', 'Authorization'],
  exposeHeaders: ['WWW-Authenticate', 'Mcp-Session-Id', 'Mcp-Protocol-Version'],
}))

app.all('/', async (c, next) => {
  const token = /^Bearer\s+(\S+)$/i.exec(c.req.header('Authorization') ?? '')?.[1]
  const grant = token?.startsWith('oto_') ? await verifyAccessToken(token) : null
  if (!grant) {
    const reason = token ? 'error="invalid_token", error_description="The access token is invalid or expired", ' : ''
    c.header('WWW-Authenticate',
      `Bearer ${reason}resource_metadata="${ISSUER}/.well-known/oauth-protected-resource/mcp", scope="${SCOPES.join(' ')}"`)
    return c.json({ error: 'unauthorized' }, 401)
  }
  c.set('mcpGrant', { token: token!, ...grant })
  await next()
}, rateLimit({ windowMs: 60_000, max: 240, keyPrefix: 'mcp', key: (c) => c.get('mcpGrant')!.id }), bodyLimit({ maxSize: 5 * 1024 * 1024 }), async (c) => {
  const g = c.get('mcpGrant')!
  const user: AppUser = { id: g.id, email: g.email, name: g.name, avatar_url: g.avatar_url, timezone: g.timezone }
  return handler.fetch(c.req.raw, {
    authInfo: {
      token: g.token,
      clientId: g.client_id,
      scopes: g.scope.split(' '),
      expiresAt: Math.floor(new Date(g.expires_at).getTime() / 1000),
      extra: { user },
    },
  })
})

export default app
