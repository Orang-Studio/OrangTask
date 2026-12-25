import { Context, Next } from 'hono'
import { getCookie } from 'hono/cookie'
import sql from '../db/client.js'
import { API_KEY_PREFIX, hashApiKey, legacyHashApiKey } from '../services/apiKeys.js'
import type { AppEnv, AppUser } from '../types.js'

async function authenticateApiKey(c: Context<AppEnv>, token: string): Promise<boolean> {
  const keyHash = hashApiKey(token)
  const legacyHash = legacyHashApiKey(token)

  const [row] = await sql`
    SELECT k.id as key_id, k.key_hash, u.id as uid, u.email, u.name, u.avatar_url, u.timezone
    FROM api_keys k
    JOIN users u ON u.id = k.user_id
    WHERE k.key_hash IN (${keyHash}, ${legacyHash})
  `
  if (!row) return false

  if (row.key_hash === legacyHash) {
    sql`
      UPDATE api_keys SET key_hash = ${keyHash}, last_used_at = now() WHERE id = ${row.key_id}
    `.catch(() => {})
  } else {
    sql`UPDATE api_keys SET last_used_at = now() WHERE id = ${row.key_id}`.catch(() => {})
  }

  c.set('viaApiKey', true)
  c.set('userId', row.uid)
  c.set('user', { id: row.uid, email: row.email, name: row.name, avatar_url: row.avatar_url, timezone: row.timezone })
  return true
}

// set only by the mcp endpoint, requests from outside cannot reach env
export interface InternalAuth { internalUser: AppUser }

export async function authMiddleware(c: Context<AppEnv>, next: Next) {
  const internal = (c.env as unknown as InternalAuth | undefined)?.internalUser
  if (internal) {
    c.set('userId', internal.id)
    c.set('user', internal)
    return next()
  }

  const token = getCookie(c, 'session') || c.req.header('Authorization')?.replace('Bearer ', '')

  if (!token) {
    return c.json({ error: 'Unauthorized' }, 401)
  }

  if (token.startsWith(API_KEY_PREFIX)) {
    if (await authenticateApiKey(c, token)) return next()
    return c.json({ error: 'Unauthorized' }, 401)
  }

  const [session] = await sql`
    SELECT s.*, u.id as uid, u.email, u.name, u.avatar_url, u.timezone
    FROM sessions s
    JOIN users u ON u.id = s.user_id
    WHERE s.token = ${token}
      AND s.expires_at > now()
  `

  if (!session) {
    return c.json({ error: 'Unauthorized' }, 401)
  }

  c.set('userId', session.uid)
  c.set('user', {
    id: session.uid,
    email: session.email,
    name: session.name,
    avatar_url: session.avatar_url,
    timezone: session.timezone,
    is_guest: typeof session.email === 'string' && session.email.endsWith('@guest.orangtask.local'),
  })

  await next()
}

export function optionalAuth(c: Context<AppEnv>, next: Next) {
  const token = getCookie(c, 'session') || c.req.header('Authorization')?.replace('Bearer ', '')
  if (!token) return next()
  return authMiddleware(c, next)
}