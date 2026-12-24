import { Hono } from 'hono'
import { randomBytes, createHmac } from 'crypto'
import sql from '../db/client.js'
import { authMiddleware } from '../middleware/auth.js'
import { assertPublicUrl, safePostJson, UnsafeUrlError } from '../services/safeFetch.js'
import { MAX, PRIORITIES, enumField, firstError, textField } from '../lib/validate.js'
import { parseHumanDate } from '../lib/timezone.js'
import { userTimezone } from '../services/taskCompletion.js'
import { syncReminder } from '../services/reminders.js'
import { broadcastToListMembers, publishToUser } from '../ws/pubsub.js'
import type { AppEnv } from '../types.js'

const app = new Hono<AppEnv>()

const MAX_INCOMING_TAGS = 25

app.post('/hooks/:token', async (c) => {
  const token = c.req.param('token')
  const [webhook] = await sql`
    SELECT * FROM webhooks WHERE incoming_token = ${token} AND direction = 'incoming' AND enabled = true
  `
  if (!webhook) return c.json({ error: 'Not found' }, 404)

  const body = await c.req.json()
  const { title, notes, due, remind_at, list: listName, priority, tags } = body

  const invalid = firstError(
    textField(title, 'title', MAX.title, { required: true }),
    textField(notes, 'notes', MAX.notes),
    textField(listName, 'list', MAX.listName),
    textField(due, 'due', 200),
    textField(remind_at, 'remind_at', 200),
    enumField(priority, 'priority', PRIORITIES),
  )
  if (invalid) return c.json({ error: invalid }, 400)

  if (tags !== undefined && tags !== null && !Array.isArray(tags)) {
    return c.json({ error: 'tags must be an array' }, 400)
  }
  if (Array.isArray(tags) && tags.length > MAX_INCOMING_TAGS) {
    return c.json({ error: `At most ${MAX_INCOMING_TAGS} tags per task` }, 400)
  }

  const tz = await userTimezone(webhook.user_id)
  const due_date = due ? parseHumanDate(due, tz) : null
  const remindAt = remind_at ? parseHumanDate(remind_at, tz) : null
  if (remind_at && !remindAt) return c.json({ error: 'remind_at is not a valid date' }, 400)

  const targetList = listName || 'Incoming'
  let [list] = await sql`
    SELECT * FROM lists
    WHERE owner_id = ${webhook.user_id} AND lower(name) = lower(${targetList})
  `
  if (!list) {
    ;[list] = await sql`
      INSERT INTO lists (owner_id, name, color, icon, position)
      VALUES (${webhook.user_id}, ${targetList}, '#6366f1', 'webhook', 999)
      RETURNING *
    `
    publishToUser(webhook.user_id, { type: 'list.updated', data: list }).catch(() => {})
  }

  const [task] = await sql`
    INSERT INTO tasks (list_id, created_by, title, notes, priority, due_date, remind_at, position)
    VALUES (
      ${list.id}, ${webhook.user_id},
      ${title}, ${notes || null},
      ${['none','low','medium','high'].includes(priority) ? priority : 'none'},
      ${due_date}, ${remindAt}, 0
    )
    RETURNING *
  `

  if (Array.isArray(tags)) {
    for (const tagName of tags) {
      if (typeof tagName !== 'string' || tagName === '' || tagName.length > MAX.tagName) continue
      const [tag] = await sql`
        INSERT INTO tags (owner_id, name) VALUES (${webhook.user_id}, ${tagName})
        ON CONFLICT (owner_id, name) DO UPDATE SET name = EXCLUDED.name
        RETURNING *
      `
      await sql`INSERT INTO task_tags (task_id, tag_id) VALUES (${task.id}, ${tag.id}) ON CONFLICT DO NOTHING`
    }
  }

  broadcastToListMembers(list.id, { type: 'task.created', data: task }).catch(() => {})
  syncReminder(task)

  return c.json({ task }, 201)
})

const webhooks = new Hono<AppEnv>()
webhooks.use('*', authMiddleware)

webhooks.get('/', async (c) => {
  const userId = c.get('userId')
  const items = await sql`SELECT * FROM webhooks WHERE user_id = ${userId} ORDER BY created_at DESC`
  return c.json({ webhooks: items })
})

webhooks.post('/', async (c) => {
  const userId = c.get('userId')
  const { name, url, direction, events } = await c.req.json()

  if (!direction) return c.json({ error: 'direction required' }, 400)
  if (direction === 'outgoing' && !url) return c.json({ error: 'url required for outgoing' }, 400)

  const invalidField = firstError(
    textField(name, 'name', MAX.webhookName, { required: true }),
    textField(url, 'url', MAX.webhookUrl),
    enumField(direction, 'direction', ['incoming', 'outgoing']),
  )
  if (invalidField) return c.json({ error: invalidField }, 400)

  if (direction === 'outgoing') {
    try {
      await assertPublicUrl(url)
    } catch (err) {
      if (err instanceof UnsafeUrlError) return c.json({ error: err.message }, 400)
      throw err
    }
  }

  const secret = randomBytes(32).toString('hex')
  const incoming_token = direction === 'incoming' ? randomBytes(24).toString('hex') : null

  const [webhook] = await sql`
    INSERT INTO webhooks (user_id, name, url, direction, secret, events, incoming_token)
    VALUES (${userId}, ${name}, ${url || null}, ${direction}, ${secret}, ${events ? sql.array(events) : null}, ${incoming_token})
    RETURNING *
  `
  return c.json({ webhook }, 201)
})

webhooks.patch('/:id', async (c) => {
  const userId = c.get('userId')
  const id = c.req.param('id')
  const { name, url, events, enabled } = await c.req.json()

  const invalidField = firstError(
    textField(name, 'name', MAX.webhookName),
    textField(url, 'url', MAX.webhookUrl),
  )
  if (invalidField) return c.json({ error: invalidField }, 400)

  if (url != null) {
    try {
      await assertPublicUrl(url)
    } catch (err) {
      if (err instanceof UnsafeUrlError) return c.json({ error: err.message }, 400)
      throw err
    }
  }

  const [updated] = await sql`
    UPDATE webhooks SET
      name = COALESCE(${name ?? null}, name),
      url = COALESCE(${url ?? null}, url),
      events = COALESCE(${events ? sql.array(events) : null}, events),
      enabled = COALESCE(${enabled ?? null}, enabled)
    WHERE id = ${id} AND user_id = ${userId}
    RETURNING *
  `
  if (!updated) return c.json({ error: 'Not found' }, 404)
  return c.json({ webhook: updated })
})

webhooks.delete('/:id', async (c) => {
  const userId = c.get('userId')
  const id = c.req.param('id')
  await sql`DELETE FROM webhooks WHERE id = ${id} AND user_id = ${userId}`
  return c.json({ ok: true })
})

webhooks.get('/:id/deliveries', async (c) => {
  const userId = c.get('userId')
  const id = c.req.param('id')

  const [webhook] = await sql`SELECT 1 FROM webhooks WHERE id = ${id} AND user_id = ${userId}`
  if (!webhook) return c.json({ error: 'Not found' }, 404)

  const deliveries = await sql`
    SELECT * FROM webhook_deliveries WHERE webhook_id = ${id}
    ORDER BY created_at DESC LIMIT 50
  `
  return c.json({ deliveries })
})

webhooks.post('/:id/test', async (c) => {
  const userId = c.get('userId')
  const id = c.req.param('id')

  const [webhook] = await sql`SELECT * FROM webhooks WHERE id = ${id} AND user_id = ${userId}`
  if (!webhook) return c.json({ error: 'Not found' }, 404)

  const payload = {
    event: 'test',
    timestamp: new Date().toISOString(),
    data: { message: 'OrangTask webhook test' },
  }

  const body = JSON.stringify(payload)
  const signature = webhook.secret
    ? `sha256=${createHmac('sha256', webhook.secret).update(body).digest('hex')}`
    : undefined

  let statusCode = 0
  let responseBody = ''
  let error = ''

  try {
    const res = await safePostJson(webhook.url, body, {
      'Content-Type': 'application/json',
      ...(signature ? { 'X-OrangTask-Signature': signature } : {}),
    })
    statusCode = res.status
    responseBody = (await res.text()).slice(0, 4000)
  } catch (err: unknown) {
    error = err instanceof Error ? err.message : String(err)
  }

  await sql`
    INSERT INTO webhook_deliveries (webhook_id, event, payload, status_code, response_body, delivered_at, error)
    VALUES (${id}, 'test', ${sql.json(payload)}, ${statusCode || null}, ${responseBody || null}, ${statusCode ? new Date() : null}, ${error || null})
  `

  return c.json({ statusCode, responseBody, error })
})

export { webhooks }
export default app