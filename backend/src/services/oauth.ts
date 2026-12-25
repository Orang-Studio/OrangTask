import { createHash, createHmac, randomBytes, timingSafeEqual } from 'crypto'
import type { TransactionSql } from 'postgres'
import sql from '../db/client.js'
import redis from './redis.js'
import { fetchPublic } from './safeFetch.js'

export const SCOPES = ['tasks:read', 'tasks:write', 'scratchpads:read', 'scratchpads:write'] as const
export const ISSUER = (process.env.API_URL || process.env.APP_URL || 'http://localhost:3001').replace(/\/+$/, '')
export const MCP_RESOURCE = `${ISSUER}/mcp`

export const knownResource = (raw?: string) => !raw || [MCP_RESOURCE, ISSUER].includes(raw.replace(/\/+$/, ''))

type Db = typeof sql | TransactionSql

const ACCESS_TTL = 60 * 60
const REFRESH_TTL = 90 * 24 * 60 * 60
// a client that lost the reply may retry the old refresh token
const ROTATION_GRACE_MS = 2 * 60 * 1000

export class OAuthError extends Error {
  constructor(public code: string, message: string) {
    super(message)
  }
}

export interface OAuthClient {
  id: string
  name: string
  redirect_uris: string[]
}

export const randomToken = (prefix: string) => prefix + randomBytes(32).toString('base64url')

export function hashToken(token: string): string {
  return createHmac('sha256', process.env.SESSION_SECRET || 'change-me').update(token).digest('hex')
}

const MAX_UNUSED_CLIENTS = 10_000

const LOOPBACK = new Set(['localhost', '127.0.0.1', '[::1]'])

function parseUrl(raw: unknown): URL | null {
  if (typeof raw !== 'string' || raw.length > 2000) return null
  try {
    return new URL(raw)
  } catch {
    return null
  }
}

export function validRedirectUri(raw: unknown): raw is string {
  const url = parseUrl(raw)
  if (!url || url.hash || url.username || url.password) return false
  return url.protocol === 'https:' || (url.protocol === 'http:' && LOOPBACK.has(url.hostname))
}

// loopback clients pick a fresh port on every run
export function redirectAllowed(registered: string[], requested: string): boolean {
  if (!validRedirectUri(requested)) return false
  if (registered.includes(requested)) return true
  const want = new URL(requested)
  if (want.protocol !== 'http:') return false
  return registered.some((raw) => {
    const have = parseUrl(raw)
    return !!have && have.protocol === 'http:' && have.hostname === want.hostname &&
      have.pathname === want.pathname && have.search === want.search
  })
}

export function cleanClientName(value: unknown): string {
  const name = typeof value === 'string' ? value.replace(/[\p{C}\s]+/gu, ' ').trim().slice(0, 80) : ''
  return name || 'Unnamed app'
}

export function normalizeScope(raw: unknown): string {
  const asked = typeof raw === 'string' ? raw.split(/\s+/) : []
  const known = SCOPES.filter((s) => asked.includes(s))
  return (known.length ? known : [...SCOPES]).join(' ')
}

const MAX_DOCUMENT = 64 * 1024

async function fetchClientDocument(id: string): Promise<OAuthClient> {
  const cached = await redis.get(`oauth-client:${id}`).catch(() => null)
  if (cached) return JSON.parse(cached)

  const res = await fetchPublic(id, {
    headers: { Accept: 'application/json' },
    signal: AbortSignal.timeout(5000),
  })
  if (res.status !== 200 || !res.body) throw new OAuthError('invalid_client', 'Client metadata could not be loaded')

  const chunks: Uint8Array[] = []
  let size = 0
  for await (const chunk of res.body as unknown as AsyncIterable<Uint8Array>) {
    size += chunk.length
    if (size > MAX_DOCUMENT) throw new OAuthError('invalid_client', 'Client metadata is too large')
    chunks.push(chunk)
  }

  let doc: any
  try {
    doc = JSON.parse(Buffer.concat(chunks).toString('utf8'))
  } catch {
    throw new OAuthError('invalid_client', 'Client metadata is not JSON')
  }
  const uris = Array.isArray(doc?.redirect_uris) ? doc.redirect_uris.filter(validRedirectUri) : []
  if (doc?.client_id !== id || uris.length === 0) {
    throw new OAuthError('invalid_client', 'Client metadata does not match its address')
  }
  const client = { id, name: cleanClientName(doc.client_name), redirect_uris: uris }
  await redis.set(`oauth-client:${id}`, JSON.stringify(client), 'EX', 3600).catch(() => {})
  return client
}

export async function loadClient(id: unknown): Promise<OAuthClient> {
  const url = parseUrl(id)
  if (url?.protocol === 'https:' && url.pathname !== '/') {
    try {
      return await fetchClientDocument(id as string)
    } catch (err) {
      if (err instanceof OAuthError) throw err
      throw new OAuthError('invalid_client', 'Client metadata could not be loaded')
    }
  }
  if (typeof id === 'string' && id.startsWith('otc_')) {
    const [client] = await sql<OAuthClient[]>`SELECT id, name, redirect_uris FROM oauth_clients WHERE id = ${id}`
    if (client) return client
  }
  throw new OAuthError('invalid_client', 'Unknown client')
}

export async function registerClient(name: string, redirectUris: string[]): Promise<OAuthClient> {
  const id = randomToken('otc_')
  await sql`INSERT INTO oauth_clients (id, name, redirect_uris) VALUES (${id}, ${name}, ${redirectUris})`
  return { id, name, redirect_uris: redirectUris }
}

export function callbackUrl(redirectUri: string, params: Record<string, string | null | undefined>): string {
  const url = new URL(redirectUri)
  for (const [k, v] of Object.entries(params)) if (v) url.searchParams.set(k, v)
  url.searchParams.set('iss', ISSUER)
  return url.toString()
}

// an older consent page never showed scratchpads, so it cant grant them
const agreed = (scope: string, shown: unknown) =>
  scope.split(' ').filter((s) => s.startsWith('tasks:') || (Array.isArray(shown) && shown.includes(s))).join(' ')

export async function approveRequest(requestId: string, userId: string, shown?: unknown): Promise<string | null> {
  return await sql.begin(async (tx) => {
    const [req] = await tx`DELETE FROM oauth_requests WHERE id = ${requestId} AND expires_at > now() RETURNING *`
    if (!req) return null
    const [grant] = await tx`
      INSERT INTO oauth_grants (user_id, client_id, client_name, scope)
      VALUES (${userId}, ${req.client_id}, ${req.client_name}, ${agreed(req.scope, shown)})
      RETURNING id
    `
    await tx`UPDATE oauth_clients SET created_at = now() + interval '180 days' WHERE id = ${req.client_id}`
    const code = randomToken('ota_')
    await tx`
      INSERT INTO oauth_codes (code_hash, grant_id, redirect_uri, code_challenge, expires_at)
      VALUES (${hashToken(code)}, ${grant.id}, ${req.redirect_uri}, ${req.code_challenge}, now() + interval '5 minutes')
    `
    return callbackUrl(req.redirect_uri, { code, state: req.state })
  })
}

export async function denyRequest(requestId: string): Promise<string | null> {
  const [req] = await sql`DELETE FROM oauth_requests WHERE id = ${requestId} RETURNING *`
  return req ? callbackUrl(req.redirect_uri, { error: 'access_denied', state: req.state }) : null
}

async function issueTokens(grantId: string, scope: string, db: Db = sql, access = randomToken('oto_'), refresh = randomToken('otr_')) {
  const inSeconds = (s: number) => new Date(Date.now() + s * 1000)
  await db`
    INSERT INTO oauth_tokens (token_hash, grant_id, kind, expires_at) VALUES
      (${hashToken(access)}, ${grantId}, 'access', ${inSeconds(ACCESS_TTL)}),
      (${hashToken(refresh)}, ${grantId}, 'refresh', ${inSeconds(REFRESH_TTL)})
  `
  return { access_token: access, token_type: 'Bearer', expires_in: ACCESS_TTL, refresh_token: refresh, scope }
}

export function pkceMatches(verifier: string, challenge: string): boolean {
  if (!/^[A-Za-z0-9\-._~]{43,128}$/.test(verifier)) return false
  const a = createHash('sha256').update(verifier).digest()
  const b = Buffer.from(challenge, 'base64url')
  return a.length === b.length && timingSafeEqual(a, b)
}

export async function exchangeCode(input: Record<string, string>) {
  if (!knownResource(input.resource)) throw new OAuthError('invalid_target', 'Unknown resource')
  const bad = () => new OAuthError('invalid_grant', 'The authorization code is invalid or expired')
  const [row] = await sql`
    SELECT oc.*, g.client_id, g.scope FROM oauth_codes oc JOIN oauth_grants g ON g.id = oc.grant_id
    WHERE oc.code_hash = ${hashToken(input.code ?? '')}
  `
  if (!row) throw bad()
  // a replayed code means it leaked
  if (row.used) {
    await sql`DELETE FROM oauth_grants WHERE id = ${row.grant_id}`
    throw bad()
  }
  if (row.expires_at < new Date() || row.client_id !== input.client_id || row.redirect_uri !== input.redirect_uri) throw bad()
  if (!pkceMatches(input.code_verifier ?? '', row.code_challenge)) throw bad()
  const [claimed] = await sql`
    UPDATE oauth_codes SET used = true WHERE code_hash = ${row.code_hash} AND used = false RETURNING grant_id
  `
  if (!claimed) throw bad()
  return issueTokens(row.grant_id, row.scope)
}

// a known default would make later tokens predictable
const secret = process.env.SESSION_SECRET ?? ''
const ROTATION_KEY = secret.length >= 16 && !/change/i.test(secret) ? secret : randomBytes(32).toString('hex')

// a retry derives the same pair, nothing new is minted
const successor = (kind: 'oto_' | 'otr_', refresh: string) =>
  kind + createHmac('sha256', ROTATION_KEY).update(`next:${kind}${refresh}`).digest('base64url')

export async function refreshTokens(input: Record<string, string>) {
  if (!knownResource(input.resource)) throw new OAuthError('invalid_target', 'Unknown resource')
  const old = input.refresh_token ?? ''
  const access = successor('oto_', old)
  const refresh = successor('otr_', old)
  const result = await sql.begin(async (tx) => {
    const [row] = await tx`
      SELECT t.*, g.client_id, g.scope FROM oauth_tokens t JOIN oauth_grants g ON g.id = t.grant_id
      WHERE t.token_hash = ${hashToken(old)} AND t.kind = 'refresh' AND t.expires_at > now()
      FOR UPDATE OF t
    `
    if (!row || row.client_id !== input.client_id) return null

    if (!row.rotated_at) {
      await tx`UPDATE oauth_tokens SET rotated_at = now() WHERE token_hash = ${row.token_hash}`
      await tx`DELETE FROM oauth_tokens WHERE grant_id = ${row.grant_id} AND kind = 'access'`
      return issueTokens(row.grant_id, row.scope, tx, access, refresh)
    }

    const [live] = await tx`
      SELECT expires_at FROM oauth_tokens a WHERE token_hash = ${hashToken(access)} AND expires_at > now()
        AND EXISTS (SELECT 1 FROM oauth_tokens r WHERE r.token_hash = ${hashToken(refresh)} AND r.rotated_at IS NULL)
    `
    if (live && Date.now() - row.rotated_at.getTime() <= ROTATION_GRACE_MS) {
      const expires_in = Math.floor((live.expires_at.getTime() - Date.now()) / 1000)
      return { access_token: access, token_type: 'Bearer', expires_in, refresh_token: refresh, scope: row.scope }
    }
    // reuse means it leaked
    await tx`DELETE FROM oauth_grants WHERE id = ${row.grant_id}`
    return null
  })
  if (!result) throw new OAuthError('invalid_grant', 'The refresh token is invalid or expired')
  return result
}

export async function revokeToken(token: string) {
  await sql`
    DELETE FROM oauth_grants WHERE id = (SELECT grant_id FROM oauth_tokens WHERE token_hash = ${hashToken(token)})
  `
}

export async function verifyAccessToken(token: string) {
  const [row] = await sql`
    SELECT g.id as grant_id, g.client_id, g.scope, t.expires_at, g.last_used_at,
      u.id, u.email, u.name, u.avatar_url, u.timezone
    FROM oauth_tokens t
    JOIN oauth_grants g ON g.id = t.grant_id
    JOIN users u ON u.id = g.user_id
    WHERE t.token_hash = ${hashToken(token)} AND t.kind = 'access' AND t.expires_at > now()
  `
  if (!row) return null
  if (!row.last_used_at || Date.now() - row.last_used_at.getTime() > 60_000) {
    sql`UPDATE oauth_grants SET last_used_at = now() WHERE id = ${row.grant_id}`.catch(() => {})
  }
  return row
}

export async function cleanupOAuth() {
  await sql`DELETE FROM oauth_requests WHERE expires_at < now()`
  await sql`DELETE FROM oauth_codes WHERE expires_at < now() - interval '1 day'`
  await sql`DELETE FROM oauth_tokens WHERE expires_at < now()`
  // access never finished or fully expired
  await sql`
    DELETE FROM oauth_grants g WHERE created_at < now() - interval '1 day'
      AND NOT EXISTS (SELECT 1 FROM oauth_tokens t WHERE t.grant_id = g.id)
  `
  // a used registration gets a late date, chatgpt keeps one for months
  await sql`
    UPDATE oauth_clients c SET created_at = now() + interval '180 days' WHERE created_at < now() + interval '179 days'
      AND EXISTS (SELECT 1 FROM oauth_grants g WHERE g.client_id = c.id)
  `
  // one app may wait months for its first person, so a flood only pushes out the newest
  await sql`
    DELETE FROM oauth_clients WHERE id IN (
      SELECT id FROM (
        SELECT id, created_at, ROW_NUMBER() OVER (ORDER BY created_at, id) as place FROM oauth_clients c
        WHERE created_at < now()
          AND NOT EXISTS (SELECT 1 FROM oauth_grants g WHERE g.client_id = c.id)
          AND NOT EXISTS (SELECT 1 FROM oauth_requests r WHERE r.client_id = c.id)
      ) unused
      WHERE created_at < now() - interval '180 days' OR (place > ${MAX_UNUSED_CLIENTS} AND created_at < now() - interval '1 hour')
    )
  `
}
