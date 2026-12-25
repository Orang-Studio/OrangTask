import { Hono, type Context } from 'hono'
import { setCookie, getCookie, deleteCookie } from 'hono/cookie'
import { randomBytes, scryptSync, timingSafeEqual, createHmac, randomInt } from 'crypto'
import sql from '../db/client.js'
import { sendMagicLink, sendPasswordResetCode, sendPinResetCode, sendEmailVerification, sendLoginCode } from '../services/email.js'
import redis from '../services/redis.js'
import { isCaptchaRequired, isVerificationCode, loginFailureCacheKey, verifyRecaptcha } from '../services/authSecurity.js'
import { rateLimit } from '../middleware/rateLimit.js'
import { authMiddleware } from '../middleware/auth.js'
import { nativePlatform, type NativePlatform } from '../lib/platform.js'
import { createSessionTokens, InvalidSessionError, validCompanionDeviceId } from '../services/sessionTokens.js'
import { createDemoUser } from '../services/demo.js'
import { defaultTimezone, validTimezone } from '../lib/timezone.js'
import { pinVersion } from '../lib/pinVersion.js'
import type { AppEnv } from '../types.js'

const app = new Hono<AppEnv>()
const sessionTokens = createSessionTokens(sql)
const createTokenPair = sessionTokens.createTokenPair
const APP_URL = process.env.APP_URL || 'http://localhost:5173'
// github oauth only allows one callback url so sign in and integration forward by state prefix
export const GITHUB_INTEGRATION_STATE_PREFIX = 'int~'

function generateToken(bytes = 32) {
  return randomBytes(bytes).toString('hex')
}

function generateResetCode(): string {
  return randomInt(0, 1_000_000).toString().padStart(6, '0')
}

async function issueEmailVerification(userId: string, email: string) {
  await sql`UPDATE email_verifications SET used = true WHERE user_id = ${userId} AND used = false`
  const token = generateToken()
  await sql`
    INSERT INTO email_verifications (user_id, token, expires_at)
    VALUES (${userId}, ${token}, ${new Date(Date.now() + 24 * 60 * 60 * 1000)})
  `
  await sendEmailVerification(email, token)
}

async function issueLoginCode(userId: string, email: string) {
  await sql`UPDATE email_login_codes SET used = true WHERE user_id = ${userId} AND used = false`
  const code = generateResetCode()
  await sql`
    INSERT INTO email_login_codes (user_id, code_hash, expires_at)
    VALUES (${userId}, ${hashPassword(code)}, ${new Date(Date.now() + 10 * 60 * 1000)})
  `
  await sendLoginCode(email, code)
}

function remoteIp(c: Context<AppEnv>): string | undefined {
  return c.req.header('x-forwarded-for')?.split(',')[0]?.trim()
}

function hashPassword(password: string): string {
  const salt = randomBytes(16).toString('hex')
  const hash = scryptSync(password, salt, 64).toString('hex')
  return `${salt}:${hash}`
}

function verifyPassword(password: string, stored: string): boolean {
  const [salt, hash] = stored.split(':')
  const hashBuf = Buffer.from(hash, 'hex')
  const testBuf = scryptSync(password, salt, 64)
  return timingSafeEqual(hashBuf, testBuf)
}

function clientPlatform(c: Context<AppEnv>): NativePlatform | null {
  return nativePlatform(c.req.header('x-platform'))
}

function isNative(c: Context<AppEnv>): boolean {
  return clientPlatform(c) !== null
}

function nativeTokens(c: Context<AppEnv>, accessToken: string, refreshToken: string) {
  return isNative(c) ? { access_token: accessToken, refresh_token: refreshToken } : {}
}

const NATIVE_AUTH_REDIRECT = 'orangtask://auth-callback'

function buildOAuthState(platform: NativePlatform | null): { token: string; state: string } {
  const token = generateToken()
  return { token, state: platform ? `${token}.${platform}` : token }
}

function parseOAuthState(raw?: string): { token: string; native: boolean } {
  const [token = '', platform] = (raw ?? '').split('.')
  return { token, native: nativePlatform(platform) !== null }
}

function nativeAuthRedirect(c: Context<AppEnv>, params: Record<string, string>) {
  return c.redirect(`${NATIVE_AUTH_REDIRECT}?${new URLSearchParams(params)}`)
}

function oauthError(c: Context<AppEnv>, native: boolean, code: string) {
  return native ? nativeAuthRedirect(c, { error: code }) : c.redirect(`${APP_URL}/login?error=${code}`)
}

function bearerToken(c: Context<AppEnv>): string | undefined {
  return c.req.header('Authorization')?.replace('Bearer ', '')
}

function setAuthCookies(c: Parameters<typeof setCookie>[0], accessToken: string, refreshToken: string) {
  const isProd = process.env.NODE_ENV === 'production'

  setCookie(c, 'session', accessToken, {
    httpOnly: true,
    secure: isProd,
    sameSite: 'Lax',
    maxAge: 60 * 60,
    path: '/',
  })

  setCookie(c, 'refresh_token', refreshToken, {
    httpOnly: true,
    secure: isProd,
    sameSite: 'Lax',
    maxAge: 365 * 24 * 60 * 60,
    path: '/api/auth',
  })
}

const PIN_TTL_MS = 7 * 24 * 60 * 60 * 1000
const pinSecret = () => process.env.SESSION_SECRET || 'change-me'

function signPinToken(uid: string, version: string): string {
  const payload = Buffer.from(JSON.stringify({ uid, version, exp: Date.now() + PIN_TTL_MS })).toString('base64url')
  const mac = createHmac('sha256', pinSecret()).update(payload).digest('base64url')
  return `${payload}.${mac}`
}

function pinTokenValid(token: string | undefined, uid: string, version: string): boolean {
  if (!token || !token.includes('.')) return false
  const [payload, mac] = token.split('.')
  const expected = createHmac('sha256', pinSecret()).update(payload).digest('base64url')
  const a = Buffer.from(mac)
  const b = Buffer.from(expected)
  if (a.length !== b.length || !timingSafeEqual(a, b)) return false
  try {
    const d = JSON.parse(Buffer.from(payload, 'base64url').toString())
    return d.uid === uid && d.version === version && typeof d.exp === 'number' && d.exp > Date.now()
  } catch {
    return false
  }
}

function setPinCookie(c: Parameters<typeof setCookie>[0], uid: string, version: string) {
  setCookie(c, 'pin_ok', signPinToken(uid, version), {
    httpOnly: true,
    secure: process.env.NODE_ENV === 'production',
    sameSite: 'Lax',
    path: '/',

  })
}

app.post('/refresh', async (c) => {
  const refreshToken = getCookie(c, 'refresh_token') || bearerToken(c)
  if (!refreshToken) return c.json({ error: 'No refresh token' }, 401)

  let accessToken: string
  try {
    accessToken = await sessionTokens.refresh(refreshToken)
  } catch (error) {
    if (error instanceof InvalidSessionError) return c.json({ error: 'Invalid or expired refresh token' }, 401)
    throw error
  }

  const isProd = process.env.NODE_ENV === 'production'
  setCookie(c, 'session', accessToken, {
    httpOnly: true,
    secure: isProd,
    sameSite: 'Lax',
    maxAge: 60 * 60,
    path: '/',
  })

  return c.json({ ok: true, ...(isNative(c) ? { access_token: accessToken } : {}) })
})

app.post('/companion-session', authMiddleware, rateLimit({ windowMs: 60000, max: 20, keyPrefix: 'companion' }), async (c) => {
  if (clientPlatform(c) !== 'android') return c.json({ error: 'Android phone authentication required' }, 403)
  const body = await c.req.json().catch(() => null)
  if (!body || !validCompanionDeviceId(body.device_id) || typeof body.refresh_token !== 'string') {
    return c.json({ error: 'Invalid companion session request' }, 400)
  }

  try {
    const tokens = await sessionTokens.companion(
      c.get('userId'),
      bearerToken(c) ?? '',
      body.refresh_token,
      body.device_id,
    )
    // the native phone bridge provisions only after completing the phones existing PIN gate
    c.header('Cache-Control', 'no-store')
    return c.json({
      user: tokens.user,
      access_token: tokens.accessToken,
      refresh_token: tokens.refreshToken,
      requires_pin: false,
    })
  } catch (error) {
    if (error instanceof InvalidSessionError) return c.json({ error: 'Invalid or expired phone session' }, 401)
    throw error
  }
})

app.post('/magic-link', rateLimit({ windowMs: 60000, max: 5, keyPrefix: 'ml' }), async (c) => {
  const { email } = await c.req.json()
  if (!email || !email.includes('@')) return c.json({ error: 'Invalid email' }, 400)

  const token = generateToken()
  const expiresAt = new Date(Date.now() + 15 * 60 * 1000)

  await sql`
    INSERT INTO magic_links (email, token, expires_at)
    VALUES (${email.toLowerCase()}, ${token}, ${expiresAt})
  `

  await sendMagicLink(email.toLowerCase(), token, clientPlatform(c) ?? 'web')
  return c.json({ ok: true })
})

app.get('/magic-link/verify', async (c) => {
  const native = isNative(c)
  const token = c.req.query('token')
  if (!token) return native ? c.json({ error: 'Invalid link' }, 400) : c.redirect(`${APP_URL}/login?error=invalid`)

  const [link] = await sql`
    SELECT * FROM magic_links
    WHERE token = ${token} AND expires_at > now() AND used = false
  `
  if (!link) return native ? c.json({ error: 'Expired or already used link' }, 400) : c.redirect(`${APP_URL}/login?error=expired`)

  await sql`UPDATE magic_links SET used = true WHERE id = ${link.id}`

  let [user] = await sql`SELECT * FROM users WHERE email = ${link.email}`
  if (!user) {
    const name = link.email.split('@')[0]
    ;[user] = await sql`
      INSERT INTO users (email, name)
      VALUES (${link.email}, ${name})
      RETURNING *
    `
    await sql`
      INSERT INTO lists (owner_id, name, color, icon, position)
      VALUES (${user.id}, 'Personal', '#f97316', 'inbox', 0)
    `
  }

  await sql`UPDATE users SET email_verified_at = COALESCE(email_verified_at, now()) WHERE id = ${user.id}`
  const { accessToken, refreshToken } = await createTokenPair(user.id)
  setAuthCookies(c, accessToken, refreshToken)

  if (native) {
    return c.json({
      user: { id: user.id, email: user.email, name: user.name, avatar_url: user.avatar_url },
      requires_pin: !!user.pin_hash,
      access_token: accessToken,
      refresh_token: refreshToken,
    })
  }

  if (user.pin_hash) {
    return c.redirect(`${APP_URL}/pin?next=/today`)
  }
  return c.redirect(`${APP_URL}/today`)
})

async function getSessionUserId(c: Parameters<typeof getCookie>[0]): Promise<string | null> {
  const token = getCookie(c, 'session') || c.req.header('Authorization')?.replace('Bearer ', '')
  if (!token) return null
  const [session] = await sql`SELECT user_id FROM sessions WHERE token = ${token} AND expires_at > now()`
  return session?.user_id ?? null
}

async function upsertOAuthAccount(userId: string, provider: string, providerUserId: string, email?: string | null) {
  await sql`
    INSERT INTO oauth_accounts (user_id, provider, provider_user_id, provider_email)
    VALUES (${userId}, ${provider}, ${providerUserId}, ${email ?? null})
    ON CONFLICT (provider, provider_user_id)
    DO UPDATE SET user_id = EXCLUDED.user_id, provider_email = EXCLUDED.provider_email
  `
}

function setLinkCookie(c: Parameters<typeof setCookie>[0]) {
  setCookie(c, 'oauth_link', '1', {
    httpOnly: true,
    secure: process.env.NODE_ENV === 'production',
    sameSite: 'Lax',
    maxAge: 600,
    path: '/',
  })
}

async function finishOAuth(
  c: Context<AppEnv>,
  provider: 'github' | 'google',
  providerUserId: string,
  email: string | undefined,
  create: { name: string; avatar_url?: string | null },
  native: boolean
) {
  const linkMode = getCookie(c, 'oauth_link') === '1'
  deleteCookie(c, 'oauth_link')
  const currentUserId = await getSessionUserId(c)
  const normalizedEmail = email?.toLowerCase()

  const [existingLink] = await sql`
    SELECT user_id FROM oauth_accounts WHERE provider = ${provider} AND provider_user_id = ${providerUserId}
  `

  if (linkMode && currentUserId) {
    if (existingLink && existingLink.user_id !== currentUserId) {
      return native ? nativeAuthRedirect(c, { error: 'link_in_use' }) : c.redirect(`${APP_URL}/settings?link_error=in_use`)
    }
    await upsertOAuthAccount(currentUserId, provider, providerUserId, normalizedEmail)
    return native ? nativeAuthRedirect(c, { linked: provider }) : c.redirect(`${APP_URL}/settings?linked=${provider}`)
  }

  let userId: string
  let pinHash: string | null = null

  if (existingLink) {
    userId = existingLink.user_id
    const [u] = await sql`SELECT pin_hash FROM users WHERE id = ${userId}`
    pinHash = u?.pin_hash ?? null
  } else {

    let user: any = normalizedEmail
      ? (await sql`SELECT * FROM users WHERE email = ${normalizedEmail}`)[0]
      : null
    if (!user) {
      if (!normalizedEmail) return oauthError(c, native, 'no_email')
      ;[user] = await sql`
        INSERT INTO users (email, name, avatar_url, email_verified_at)
        VALUES (${normalizedEmail}, ${create.name}, ${create.avatar_url || null}, now())
        RETURNING *
      `
      await sql`
        INSERT INTO lists (owner_id, name, color, icon, position)
        VALUES (${user.id}, 'Personal', '#f97316', 'inbox', 0)
      `
    }
    userId = user.id
    pinHash = user.pin_hash ?? null
    await upsertOAuthAccount(userId, provider, providerUserId, normalizedEmail)
  }

  await sql`UPDATE users SET email_verified_at = COALESCE(email_verified_at, now()) WHERE id = ${userId}`
  const { accessToken, refreshToken } = await createTokenPair(userId)

  if (native) return nativeAuthRedirect(c, { access: accessToken, refresh: refreshToken })
  setAuthCookies(c, accessToken, refreshToken)
  if (pinHash) return c.redirect(`${APP_URL}/pin?next=/today`)
  return c.redirect(`${APP_URL}/today`)
}

app.get('/providers', (c) =>
  c.json({
    github: !!process.env.GITHUB_CLIENT_ID,
    google: !!process.env.GOOGLE_CLIENT_ID,
  })
)

app.get('/linked', authMiddleware, async (c) => {
  const userId = c.get('userId')
  const accounts = await sql`
    SELECT provider, provider_email, created_at FROM oauth_accounts WHERE user_id = ${userId} ORDER BY created_at
  `
  const [u] = await sql`SELECT password_hash IS NOT NULL AS has_password FROM users WHERE id = ${userId}`
  return c.json({ accounts, has_password: !!u?.has_password })
})

app.post('/unlink', authMiddleware, async (c) => {
  const userId = c.get('userId')
  const { provider } = await c.req.json().catch(() => ({}))
  if (provider !== 'github' && provider !== 'google') return c.json({ error: 'Invalid provider' }, 400)
  await sql`DELETE FROM oauth_accounts WHERE user_id = ${userId} AND provider = ${provider}`
  return c.json({ ok: true })
})

app.get('/github', async (c) => {
  const clientId = process.env.GITHUB_CLIENT_ID
  if (!clientId) return c.json({ error: 'GitHub OAuth not configured' }, 400)

  if (c.req.query('link') === '1') {
    const uid = await getSessionUserId(c)
    if (!uid) return c.redirect(`${APP_URL}/login`)
    setLinkCookie(c)
  }

  const { token, state } = buildOAuthState(nativePlatform(c.req.query('platform')))
  setCookie(c, 'oauth_state', token, { httpOnly: true, maxAge: 600, path: '/' })
  const params = new URLSearchParams({ client_id: clientId, scope: 'user:email', state })
  const url = `https://github.com/login/oauth/authorize?${params}`
  return c.redirect(url)
})

app.get('/github/callback', async (c) => {
  const { code, state } = c.req.query()
  if (state?.startsWith(GITHUB_INTEGRATION_STATE_PREFIX)) {
    return c.redirect(`/api/github/callback?${new URLSearchParams({ code: code ?? '', state })}`)
  }
  const { token: stateToken, native } = parseOAuthState(state)
  const storedState = getCookie(c, 'oauth_state')
  if (!stateToken || stateToken !== storedState) return oauthError(c, native, 'state')

  const tokenRes = await fetch('https://github.com/login/oauth/access_token', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json', Accept: 'application/json' },
    body: JSON.stringify({
      client_id: process.env.GITHUB_CLIENT_ID,
      client_secret: process.env.GITHUB_CLIENT_SECRET,
      code,
    }),
  })
  const tokenData = await tokenRes.json() as { access_token?: string }
  if (!tokenData.access_token) return oauthError(c, native, 'github')

  const userRes = await fetch('https://api.github.com/user', {
    headers: { Authorization: `Bearer ${tokenData.access_token}`, 'User-Agent': 'OrangTask' },
  })
  const ghUser = await userRes.json() as { id?: number; email?: string; name?: string; login?: string; avatar_url?: string }
  if (!ghUser.id) return oauthError(c, native, 'github')

  let email = ghUser.email
  if (!email) {
    const emailsRes = await fetch('https://api.github.com/user/emails', {
      headers: { Authorization: `Bearer ${tokenData.access_token}`, 'User-Agent': 'OrangTask' },
    })
    const emails = await emailsRes.json() as Array<{ email: string; primary: boolean; verified: boolean }>
    email = emails.find((e) => e.primary && e.verified)?.email
  }

  return finishOAuth(c, 'github', String(ghUser.id), email, {
    name: ghUser.name || ghUser.login || (email ? email.split('@')[0] : 'GitHub user'),
    avatar_url: ghUser.avatar_url,
  }, native)
})

app.get('/google', async (c) => {
  const clientId = process.env.GOOGLE_CLIENT_ID
  if (!clientId) return c.json({ error: 'Google OAuth not configured' }, 400)

  if (c.req.query('link') === '1') {
    const uid = await getSessionUserId(c)
    if (!uid) return c.redirect(`${APP_URL}/login`)
    setLinkCookie(c)
  }

  const { token, state } = buildOAuthState(nativePlatform(c.req.query('platform')))
  setCookie(c, 'oauth_state', token, { httpOnly: true, maxAge: 600, path: '/' })

  const apiUrl = process.env.API_URL || 'http://localhost:3001'
  const params = new URLSearchParams({
    client_id: clientId,
    redirect_uri: `${apiUrl}/api/auth/google/callback`,
    response_type: 'code',
    scope: 'openid email profile',
    state,
  })
  return c.redirect(`https://accounts.google.com/o/oauth2/v2/auth?${params}`)
})

app.get('/google/callback', async (c) => {
  const { code, state } = c.req.query()
  const { token: stateToken, native } = parseOAuthState(state)
  const storedState = getCookie(c, 'oauth_state')
  if (!stateToken || stateToken !== storedState) return oauthError(c, native, 'state')

  const apiUrl = process.env.API_URL || 'http://localhost:3001'
  const tokenRes = await fetch('https://oauth2.googleapis.com/token', {
    method: 'POST',
    headers: { 'Content-Type': 'application/x-www-form-urlencoded' },
    body: new URLSearchParams({
      code,
      client_id: process.env.GOOGLE_CLIENT_ID!,
      client_secret: process.env.GOOGLE_CLIENT_SECRET!,
      redirect_uri: `${apiUrl}/api/auth/google/callback`,
      grant_type: 'authorization_code',
    }),
  })
  const tokenData = await tokenRes.json() as { access_token?: string }
  if (!tokenData.access_token) return oauthError(c, native, 'google')

  const userRes = await fetch('https://www.googleapis.com/oauth2/v2/userinfo', {
    headers: { Authorization: `Bearer ${tokenData.access_token}` },
  })
  const gUser = await userRes.json() as { id?: string; email?: string; verified_email?: boolean; name?: string; picture?: string }
  if (!gUser.id || !gUser.email || gUser.verified_email === false) return oauthError(c, native, 'google')

  return finishOAuth(c, 'google', gUser.id, gUser.email, {
    name: gUser.name || (gUser.email ? gUser.email.split('@')[0] : 'Google user'),
    avatar_url: gUser.picture,
  }, native)
})

app.get('/recaptcha/mobile', (c) => {
  const siteKey = process.env.RECAPTCHA_SITE_KEY
  if (!siteKey) return c.text('Google reCAPTCHA is not configured', 503)

  return c.html(`<!doctype html>
<html><head><meta name="viewport" content="width=device-width,initial-scale=1"><title>Security check</title>
<script src="https://www.google.com/recaptcha/api.js" async defer></script>
<style>body{font-family:system-ui,sans-serif;margin:0;padding:32px;color:#172033;background:#f7f8fa}main{max-width:360px;margin:auto}p{line-height:1.5}</style>
</head><body><main><h1>Security check</h1><p>Complete the Google reCAPTCHA check to return to OrangTask.</p>
<div class="g-recaptcha" data-sitekey="${siteKey}" data-callback="done"></div>
<script>function done(token){location.replace('orangtask://recaptcha?token='+encodeURIComponent(token))}</script>
</main></body></html>`)
})

app.post('/register', rateLimit({ windowMs: 60000, max: 10, keyPrefix: 'reg' }), async (c) => {
  const { email, password, name, recaptcha_token } = await c.req.json().catch(() => ({}))
  if (!email || !password || !name) return c.json({ error: 'Missing fields' }, 400)
  if (password.length < 8) return c.json({ error: 'Password too short' }, 400)
  if (!await verifyRecaptcha(recaptcha_token, remoteIp(c))) {
    return c.json({ error: 'Complete the CAPTCHA challenge', recaptcha_required: true }, 400)
  }

  const normalized = email.toLowerCase()
  const [existing] = await sql`SELECT id FROM users WHERE email = ${normalized}`
  if (existing) return c.json({ error: 'Email already registered' }, 409)

  const [user] = await sql`
    INSERT INTO users (email, password_hash, name)
    VALUES (${normalized}, ${hashPassword(password)}, ${name})
    RETURNING *
  `
  await sql`
    INSERT INTO lists (owner_id, name, color, icon, position)
    VALUES (${user.id}, 'Personal', '#f97316', 'inbox', 0)
  `
  await issueEmailVerification(user.id, user.email)
  const { accessToken, refreshToken } = await createTokenPair(user.id)
  setAuthCookies(c, accessToken, refreshToken)
  return c.json({
    user: { id: user.id, email: user.email, name: user.name, avatar_url: user.avatar_url },
    ...nativeTokens(c, accessToken, refreshToken),
  })
})

app.post('/guest', rateLimit({ windowMs: 60000, max: 10, keyPrefix: 'guest' }), async (c) => {
  const guestEmail = `guest-${crypto.randomUUID()}@guest.orangtask.local`
  const [user] = await sql`
    INSERT INTO users (email, password_hash, name)
    VALUES (${guestEmail}, ${null}, ${'Guest'})
    RETURNING *
  `
  await sql`
    INSERT INTO lists (owner_id, name, color, icon, position)
    VALUES (${user.id}, 'Personal', '#f97316', 'inbox', 0)
  `
  const { accessToken, refreshToken } = await createTokenPair(user.id)
  setAuthCookies(c, accessToken, refreshToken)
  return c.json({
    user: {
      id: user.id,
      email: user.email,
      name: user.name,
      avatar_url: user.avatar_url,
      is_guest: true,
    },
    ...nativeTokens(c, accessToken, refreshToken),
  })
})

// throwaway account filled with samples
app.post('/demo', rateLimit({ windowMs: 60000, max: 5, keyPrefix: 'demo' }), async (c) => {
  const { lang, timezone } = await c.req.json().catch(() => ({}))
  const user = await createDemoUser(lang, validTimezone(timezone) ? timezone : defaultTimezone())
  const { accessToken, refreshToken } = await createTokenPair(user.id)
  setAuthCookies(c, accessToken, refreshToken)
  return c.json({
    user: { id: user.id, email: user.email, name: user.name, avatar_url: user.avatar_url, is_guest: true, timezone: user.timezone },
    ...nativeTokens(c, accessToken, refreshToken),
  }, 201)
})

app.get('/verify-email', async (c) => {
  const token = c.req.query('token')
  if (!token) return c.redirect(`${APP_URL}/login?verification=invalid`)

  const [verification] = await sql`
    SELECT * FROM email_verifications
    WHERE token = ${token} AND used = false AND expires_at > now()
  `
  if (!verification) return c.redirect(`${APP_URL}/login?verification=invalid`)

  await sql.begin(async (tx) => {
    await tx`UPDATE email_verifications SET used = true WHERE id = ${verification.id}`
    await tx`UPDATE users SET email_verified_at = COALESCE(email_verified_at, now()) WHERE id = ${verification.user_id}`
  })
  return c.redirect(`${APP_URL}/login?verification=success`)
})

app.post('/resend-verification', rateLimit({ windowMs: 60000, max: 3, keyPrefix: 'verify-resend' }), async (c) => {
  const { email } = await c.req.json().catch(() => ({}))
  if (!email || !email.includes('@')) return c.json({ error: 'Invalid email' }, 400)
  const [user] = await sql`SELECT id, email, email_verified_at FROM users WHERE email = ${email.toLowerCase()}`
  if (user && !user.email_verified_at) await issueEmailVerification(user.id, user.email)
  return c.json({ ok: true })
})

app.post('/login', rateLimit({ windowMs: 60000, max: 10, keyPrefix: 'login' }), async (c) => {
  const { email, password, recaptcha_token } = await c.req.json().catch(() => ({}))
  if (!email || !password) return c.json({ error: 'Missing fields' }, 400)
  const normalized = email.toLowerCase()
  const failureKey = loginFailureCacheKey(normalized)
  const failedAttempts = Number(await redis.get(failureKey) || 0)

  if (isCaptchaRequired(failedAttempts) && !await verifyRecaptcha(recaptcha_token, remoteIp(c))) {
    return c.json({ error: 'Complete the CAPTCHA challenge', recaptcha_required: true }, 400)
  }

  const [user] = await sql`SELECT * FROM users WHERE email = ${normalized}`
  if (!user || !user.password_hash || !verifyPassword(password, user.password_hash)) {
    const failures = await redis.incr(failureKey)
    if (failures === 1) await redis.expire(failureKey, 15 * 60)
    return c.json({ error: 'Invalid credentials', recaptcha_required: isCaptchaRequired(failures) }, 401)
  }

  await redis.del(failureKey)

  // app store review accounts have no reachable inbox so the emailed code would lock a reviewer out entirely
  const [exempt] = await sql`SELECT 1 FROM login_2fa_exemptions WHERE email = ${normalized}`
  if (exempt) {
    const { accessToken, refreshToken } = await createTokenPair(user.id)
    setAuthCookies(c, accessToken, refreshToken)
    if (user.pin_hash) return c.json({ requires_pin: true, ...nativeTokens(c, accessToken, refreshToken) })
    return c.json({ user: { id: user.id, email: user.email, name: user.name, avatar_url: user.avatar_url }, ...nativeTokens(c, accessToken, refreshToken) })
  }

  await issueLoginCode(user.id, user.email)
  return c.json({ ok: true, requires_email_2fa: true })
})

app.post('/login/2fa/verify', rateLimit({ windowMs: 60000, max: 10, keyPrefix: 'login-2fa' }), async (c) => {
  const { email, code } = await c.req.json().catch(() => ({}))
  if (!email || !isVerificationCode(code)) return c.json({ error: 'Enter a valid 6-digit code' }, 400)

  const [user] = await sql`SELECT * FROM users WHERE email = ${email.toLowerCase()}`
  if (!user) return c.json({ error: 'Invalid or expired code' }, 400)
  const [challenge] = await sql`
    SELECT * FROM email_login_codes
    WHERE user_id = ${user.id} AND used = false AND expires_at > now()
    ORDER BY created_at DESC LIMIT 1
  `
  if (!challenge || challenge.attempts >= 5) {
    if (challenge) await sql`UPDATE email_login_codes SET used = true WHERE id = ${challenge.id}`
    return c.json({ error: 'Invalid or expired code' }, 400)
  }
  if (!verifyPassword(code, challenge.code_hash)) {
    await sql`UPDATE email_login_codes SET attempts = attempts + 1 WHERE id = ${challenge.id}`
    return c.json({ error: 'Invalid or expired code' }, 400)
  }

  await sql`UPDATE email_login_codes SET used = true WHERE id = ${challenge.id}`
  const { accessToken, refreshToken } = await createTokenPair(user.id)
  setAuthCookies(c, accessToken, refreshToken)
  if (user.pin_hash) return c.json({ requires_pin: true, ...nativeTokens(c, accessToken, refreshToken) })
  return c.json({ user: { id: user.id, email: user.email, name: user.name, avatar_url: user.avatar_url }, ...nativeTokens(c, accessToken, refreshToken) })
})

app.post('/login/2fa/resend', rateLimit({ windowMs: 60000, max: 3, keyPrefix: 'login-2fa-resend' }), async (c) => {
  const { email } = await c.req.json().catch(() => ({}))
  if (!email || !email.includes('@')) return c.json({ error: 'Invalid email' }, 400)
  const [user] = await sql`SELECT id, email FROM users WHERE email = ${email.toLowerCase()}`
  if (user) await issueLoginCode(user.id, user.email)
  return c.json({ ok: true })
})

app.post('/forgot-password', rateLimit({ windowMs: 60000, max: 3, keyPrefix: 'pwreset' }), async (c) => {
  const { email } = await c.req.json().catch(() => ({}))
  if (!email || !email.includes('@')) return c.json({ error: 'Invalid email' }, 400)

  const normalized = email.toLowerCase()
  const [user] = await sql`SELECT id FROM users WHERE email = ${normalized}`

  if (user) {

    await sql`UPDATE password_resets SET used = true WHERE email = ${normalized} AND used = false`

    const code = generateResetCode()
    const codeHash = hashPassword(code)
    const expiresAt = new Date(Date.now() + 15 * 60 * 1000)

    await sql`
      INSERT INTO password_resets (email, code_hash, expires_at)
      VALUES (${normalized}, ${codeHash}, ${expiresAt})
    `
    await sendPasswordResetCode(normalized, code)
  }

  return c.json({ ok: true })
})

app.post('/reset-password', rateLimit({ windowMs: 60000, max: 10, keyPrefix: 'pwreset' }), async (c) => {
  const { email, code, password } = await c.req.json().catch(() => ({}))
  if (!email || !code || !password) return c.json({ error: 'Missing fields' }, 400)
  if (password.length < 8) return c.json({ error: 'Password too short' }, 400)

  const normalized = email.toLowerCase()
  const [reset] = await sql`
    SELECT * FROM password_resets
    WHERE email = ${normalized} AND used = false AND expires_at > now()
    ORDER BY created_at DESC
    LIMIT 1
  `
  if (!reset) return c.json({ error: 'Invalid or expired code' }, 400)

  if (reset.attempts >= 5) {
    await sql`UPDATE password_resets SET used = true WHERE id = ${reset.id}`
    return c.json({ error: 'Too many attempts, request a new code' }, 429)
  }

  if (!verifyPassword(code, reset.code_hash)) {
    await sql`UPDATE password_resets SET attempts = attempts + 1 WHERE id = ${reset.id}`
    return c.json({ error: 'Invalid or expired code' }, 400)
  }

  const [user] = await sql`SELECT id FROM users WHERE email = ${normalized}`
  if (!user) return c.json({ error: 'Invalid or expired code' }, 400)

  const hash = hashPassword(password)
  await sql`UPDATE users SET password_hash = ${hash}, updated_at = now() WHERE id = ${user.id}`
  await sql`UPDATE password_resets SET used = true WHERE id = ${reset.id}`

  await sql`DELETE FROM refresh_tokens WHERE user_id = ${user.id}`
  await sql`DELETE FROM sessions WHERE user_id = ${user.id}`

  return c.json({ ok: true })
})

// a wrong PIN from the website counts twice, it asks again after a 401
const pinTries = rateLimit({ windowMs: 60 * 60 * 1000, max: 30, keyPrefix: 'pinverify', key: (c) => c.get('userId') })

app.post('/pin/verify', authMiddleware, pinTries, async (c) => {
  const userId = c.get('userId')
  const { pin } = await c.req.json()

  const [user] = await sql`SELECT pin_hash FROM users WHERE id = ${userId}`
  if (!user?.pin_hash) return c.json({ ok: true })

  const [salt, hash] = user.pin_hash.split(':')
  const hashBuf = Buffer.from(hash, 'hex')
  const testBuf = scryptSync(pin, salt, 64)

  if (!timingSafeEqual(hashBuf, testBuf)) {
    return c.json({ error: 'Wrong PIN' }, 401)
  }

  const version = pinVersion(user.pin_hash)
  setPinCookie(c, userId, version)
  return c.json({ ok: true, pin_version: version })
})

app.post('/pin/forgot', authMiddleware, rateLimit({ windowMs: 60000, max: 3, keyPrefix: 'pinreset' }), async (c) => {
  const userId = c.get('userId')
  const [user] = await sql`SELECT email, pin_hash FROM users WHERE id = ${userId}`
  if (!user?.pin_hash) return c.json({ ok: true })

  await sql`UPDATE password_resets SET used = true WHERE email = ${user.email} AND used = false`

  const code = generateResetCode()
  const codeHash = hashPassword(code)
  const expiresAt = new Date(Date.now() + 15 * 60 * 1000)
  await sql`
    INSERT INTO password_resets (email, code_hash, expires_at)
    VALUES (${user.email}, ${codeHash}, ${expiresAt})
  `
  await sendPinResetCode(user.email, code)
  return c.json({ ok: true })
})

app.post('/pin/reset', authMiddleware, rateLimit({ windowMs: 60000, max: 10, keyPrefix: 'pinreset' }), async (c) => {
  const userId = c.get('userId')
  const { code } = await c.req.json().catch(() => ({}))
  if (!code) return c.json({ error: 'Missing code' }, 400)

  const [user] = await sql`SELECT email FROM users WHERE id = ${userId}`
  const [reset] = await sql`
    SELECT * FROM password_resets
    WHERE email = ${user.email} AND used = false AND expires_at > now()
    ORDER BY created_at DESC
    LIMIT 1
  `
  if (!reset) return c.json({ error: 'Invalid or expired code' }, 400)

  if (reset.attempts >= 5) {
    await sql`UPDATE password_resets SET used = true WHERE id = ${reset.id}`
    return c.json({ error: 'Too many attempts, request a new code' }, 429)
  }

  if (!verifyPassword(code, reset.code_hash)) {
    await sql`UPDATE password_resets SET attempts = attempts + 1 WHERE id = ${reset.id}`
    return c.json({ error: 'Invalid or expired code' }, 400)
  }

  await sql`UPDATE users SET pin_hash = null WHERE id = ${userId}`
  await sql`UPDATE password_resets SET used = true WHERE id = ${reset.id}`
  return c.json({ ok: true })
})

app.post('/logout', async (c) => {
  const body = await c.req.json().catch(() => ({} as Record<string, string>))
  const accessToken = getCookie(c, 'session') || bearerToken(c)
  const refreshToken = getCookie(c, 'refresh_token') || body.refresh_token

  if (refreshToken) await sql`DELETE FROM refresh_tokens WHERE token = ${refreshToken}`
  if (accessToken) await sql`DELETE FROM sessions WHERE token = ${accessToken}`

  deleteCookie(c, 'session')
  deleteCookie(c, 'refresh_token')
  deleteCookie(c, 'pin_ok')
  return c.json({ ok: true })
})

app.get('/me', authMiddleware, async (c) => {
  const user = c.get('user')
  const [row] = await sql`SELECT pin_hash FROM users WHERE id = ${user.id}`
  const pinEnabled = !!row?.pin_hash
  const pin_version = pinEnabled ? pinVersion(row.pin_hash) : null
  const requires_pin = !!pin_version && !pinTokenValid(getCookie(c, 'pin_ok'), user.id, pin_version)
  return c.json({ user: { ...user, pin_enabled: pinEnabled, pin_version }, requires_pin })
})

export default app
