import { Hono } from 'hono'
import { HTTPException } from 'hono/http-exception'
import { cors } from 'hono/cors'
import { secureHeaders } from 'hono/secure-headers'
import { logger } from 'hono/logger'
import { createBunWebSocket, serveStatic } from 'hono/bun'
import type { ServerWebSocket } from 'bun'
import { getCookie } from 'hono/cookie'
import { runMigrations } from './db/client.js'
import type { AppEnv } from './types.js'
import sql from './db/client.js'
import { addClient, removeClient } from './ws/pubsub.js'
import { startDueSoonJob } from './services/notifications.js'
import { rateLimit } from './middleware/rateLimit.js'
import authRoutes from './routes/auth.js'
import listsRoutes from './routes/lists.js'
import tasksRoutes from './routes/tasks.js'
import tagsRoutes from './routes/tags.js'
import notificationsRoutes from './routes/notifications.js'
import searchRoutes from './routes/search.js'
import userRoutes from './routes/user.js'
import pushRoutes from './routes/push.js'
import apiKeysRoutes from './routes/apiKeys.js'
import i18nRoutes from './routes/i18n.js'
import githubRoutes from './routes/github.js'
import scratchpadsRoutes from './routes/scratchpads.js'
import oauthRoutes, { oauthApi, wellKnown } from './routes/oauth.js'
import mcpRoutes from './routes/mcp.js'
import { startReminderJob } from './services/reminders.js'
import { startCleanupJob } from './services/cleanup.js'
import { webhooks as webhookRoutes } from './routes/webhooks.js'
import webhookIncoming from './routes/webhooks.js'

const app = new Hono<AppEnv>()
const { upgradeWebSocket, websocket } = createBunWebSocket<ServerWebSocket>()

app.onError((err, c) => {
  if (err instanceof HTTPException) return err.getResponse()
  // postgres could not read an id
  if ('code' in err && err.code === '22P02') return c.json({ error: 'Not found' }, 404)
  // nor a zero byte in any text
  if ('code' in err && err.code === '22021') return c.json({ error: 'Text cannot contain a zero byte' }, 400)
  console.error(err)
  return c.json({ error: 'Internal Server Error' }, 500)
})

const APP_URL = process.env.APP_URL || 'http://localhost:5173'
const isProd = process.env.NODE_ENV === 'production'
const allowedOrigins = isProd
  ? [APP_URL]
  : [APP_URL, 'http://localhost:5173', 'http://localhost:3000']

app.use('*', secureHeaders())
app.use('*', logger())

// open to every origin so mounted before the site only cors
app.route('/.well-known', wellKnown)
app.route('/oauth', oauthRoutes)
app.route('/mcp', mcpRoutes)

app.use('*', cors({
  origin: allowedOrigins,
  credentials: true,
  allowMethods: ['GET', 'POST', 'PUT', 'PATCH', 'DELETE', 'OPTIONS'],
  allowHeaders: ['Content-Type', 'Authorization', 'X-Requested-With'],
}))

app.use('/api/*', rateLimit({ windowMs: 60_000, max: 600, keyPrefix: 'api' }))
app.route('/api/auth', authRoutes)
app.route('/api/lists', listsRoutes)
app.route('/api/tasks', tasksRoutes)
app.route('/api/tags', tagsRoutes)
app.route('/api/notifications', notificationsRoutes)
app.route('/api/search', searchRoutes)
app.route('/api/user', userRoutes)
app.route('/api/push', pushRoutes)
app.route('/api/webhooks', webhookRoutes)
app.route('/api/api-keys', apiKeysRoutes)
app.route('/api/i18n', i18nRoutes)
app.route('/api/github', githubRoutes)
app.route('/api/scratchpads', scratchpadsRoutes)
app.route('/api/oauth', oauthApi)

app.route('/api', webhookIncoming)

app.get('/ws', upgradeWebSocket(async (c) => {

  const token =
    getCookie(c, 'session') || c.req.header('Authorization')?.replace('Bearer ', '')

  let userId: string | null = null

  if (token) {
    const [session] = await sql`
      SELECT s.user_id FROM sessions s
      JOIN users u ON u.id = s.user_id
      WHERE s.token = ${token} AND s.expires_at > now()
    `
    if (session) userId = session.user_id
  }

  const client: { userId: string; send: (data: string) => void } | null = userId
    ? { userId, send: () => {} }
    : null

  return {
    onOpen(_evt: Event, ws: { send: (d: string) => void; close: (code?: number, reason?: string) => void }) {
      if (!client) {
        ws.close(1008, 'Unauthorized')
        return
      }
      client.send = (data: string) => ws.send(data)
      addClient(client)
      ws.send(JSON.stringify({ type: 'connected', userId }))
    },
    onMessage(evt: { data: unknown }, ws: { send: (d: string) => void }) {
      try {
        const msg = JSON.parse(evt.data as string)
        if (msg.type === 'ping') {
          ws.send(JSON.stringify({ type: 'pong' }))
        }
      } catch {}
    },
    onClose() {
      if (client) removeClient(client)
    },
    onError() {
      if (client) removeClient(client)
    },
  }
}))

app.get('/health', (c) => c.json({ ok: true, ts: new Date().toISOString() }))

if (process.env.NODE_ENV === 'production') {
  app.use('/.well-known/*', serveStatic({ root: './public' }))
  app.use('/assets/*', serveStatic({ root: './public' }))
  app.use('/icons/*', serveStatic({ root: './public' }))
  app.get('/favicon.ico', serveStatic({ path: './public/favicon.ico' }))
  app.get('/manifest.webmanifest', serveStatic({ path: './public/manifest.webmanifest' }))
  app.get('/sw.js', serveStatic({ path: './public/sw.js' }))
  app.get('/registerSW.js', serveStatic({ path: './public/registerSW.js' }))
  app.get('*', serveStatic({ path: './public/index.html' }))
}
const PORT = parseInt(process.env.PORT || '3001')
await runMigrations()
console.log('Migrations complete')
startDueSoonJob()
startReminderJob()
startCleanupJob()
console.log(`OrangTask backend running on http://localhost:${PORT}`)
export default {
  port: PORT,
  fetch: app.fetch,
  // a big import answers late, the default of 10 seconds would cut it off
  idleTimeout: 120,
  websocket,
}
