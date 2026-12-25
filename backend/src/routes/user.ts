import { Hono } from 'hono'
import sql from '../db/client.js'
import { authMiddleware } from '../middleware/auth.js'
import { resolvePrefs } from '../services/notificationPrefs.js'
import { importKeepNotes, type KeepNote } from '../services/keepImport.js'
import { alarmsOf, syncReminder } from '../services/reminders.js'
import { broadcastToListMembers, publishToUser } from '../ws/pubsub.js'
import { firstError, textField, urlField } from '../lib/validate.js'
import { BackupError, exportAccount, importAccount } from '../services/backup.js'
import { validTimezone } from '../lib/timezone.js'
import { pinVersion } from '../lib/pinVersion.js'
import { getInboxId } from '../services/inbox.js'
import type { AppEnv } from '../types.js'

const app = new Hono<AppEnv>()
app.use('*', authMiddleware)

app.patch('/', async (c) => {
  const userId = c.get('userId')
  const { name, avatar_url, timezone } = await c.req.json()

  const invalid = firstError(
    textField(name, 'name', 200),
    urlField(avatar_url, 'avatar_url'),
    timezone === undefined || validTimezone(timezone) ? null : 'timezone is not valid',
  )
  if (invalid) return c.json({ error: invalid }, 400)

  const [user] = await sql`
    UPDATE users SET
      name = COALESCE(${name ?? null}, name),
      avatar_url = COALESCE(${avatar_url ?? null}, avatar_url),
      timezone = COALESCE(${timezone ?? null}, timezone),
      updated_at = now()
    WHERE id = ${userId}
    RETURNING id, email, name, avatar_url, timezone, created_at
  `
  return c.json({ user })
})

app.delete('/', async (c) => {
  const userId = c.get('userId')
  const { email } = await c.req.json()
  if (typeof email !== 'string') return c.json({ error: 'Email required' }, 400)

  const user = c.get('user')
  if (email.toLowerCase() !== user.email.toLowerCase()) {
    return c.json({ error: 'Email does not match' }, 400)
  }

  const stopAlarms = await alarmsOf(sql`t.list_id IN (SELECT id FROM lists WHERE owner_id = ${userId})`)
  const elsewhere = await sql`
    SELECT t.* FROM tasks t JOIN lists l ON l.id = t.list_id
    WHERE l.owner_id <> ${userId} AND t.remind_at > now() AND t.status <> 'done' AND (t.created_by = ${userId} OR ${userId} = ANY(t.assignee_ids))
  `
  await sql`
    UPDATE tasks SET assignee_ids = array_remove(assignee_ids, ${userId}::uuid),
      assigned_to = (array_remove(assignee_ids, ${userId}::uuid))[1]
    WHERE ${userId} = ANY(assignee_ids)
  `
  await sql`DELETE FROM users WHERE id = ${userId}`
  stopAlarms()
  for (const t of elsewhere) syncReminder(t)
  return c.json({ ok: true })
})

app.get('/export', async (c) => {
  c.header('Content-Disposition', 'attachment; filename="orangtask-export.json"')
  c.header('Content-Type', 'application/json')
  return c.body(JSON.stringify(await exportAccount(c.get('userId')), null, 2))
})

app.post('/import/orangtask', async (c) => {
  const userId = c.get('userId')
  const data = await c.req.json().catch(() => null)
  try {
    const result = await importAccount(userId, data)
    // only an id makes every device load everything again
    publishToUser(userId, { type: 'list.updated', data: { id: await getInboxId(userId) } }).catch(() => {})
    return c.json(result)
  } catch (err) {
    if (err instanceof BackupError) return c.json({ error: err.message }, 400)
    throw err
  }
})

app.post('/pin', async (c) => {
  const userId = c.get('userId')
  const { pin } = await c.req.json()

  if (!pin || !/^\d{4,6}$/.test(pin)) {
    return c.json({ error: 'PIN must be 4-6 digits' }, 400)
  }

  const { scryptSync, randomBytes } = await import('crypto')
  const salt = randomBytes(16).toString('hex')
  const hash = scryptSync(pin, salt, 64).toString('hex')
  const pin_hash = `${salt}:${hash}`

  await sql`UPDATE users SET pin_hash = ${pin_hash} WHERE id = ${userId}`
  return c.json({ ok: true, pin_version: pinVersion(pin_hash) })
})

app.delete('/pin', async (c) => {
  const userId = c.get('userId')
  await sql`UPDATE users SET pin_hash = null WHERE id = ${userId}`
  return c.json({ ok: true })
})

app.get('/pin/status', async (c) => {
  const userId = c.get('userId')
  const [user] = await sql`SELECT pin_hash IS NOT NULL as has_pin FROM users WHERE id = ${userId}`
  return c.json({ has_pin: user.has_pin })
})

app.post('/import/google-keep', async (c) => {
  const userId = c.get('userId')
  const body = await c.req.json().catch(() => ({}))
  const notes: KeepNote[] = Array.isArray(body?.notes) ? body.notes : []

  if (notes.length === 0) return c.json({ error: 'No notes to import' }, 400)
  if (notes.length > 5000) return c.json({ error: 'Too many notes (max 5000 per import)' }, 400)

  const result = await importKeepNotes(userId, notes, {
    listName: body?.listName,
    includeArchived: body?.includeArchived,
    includeTrashed: body?.includeTrashed,
  })

  broadcastToListMembers(result.list.id, { type: 'list.updated', data: { id: result.list.id } }).catch(() => {})

  return c.json(result)
})

app.get('/notification-prefs', async (c) => {
  const userId = c.get('userId')
  const [user] = await sql`SELECT notification_prefs FROM users WHERE id = ${userId}`
  return c.json({ prefs: resolvePrefs(user?.notification_prefs) })
})

app.put('/notification-prefs', async (c) => {
  const userId = c.get('userId')
  const body = await c.req.json().catch(() => ({}))
  const clean = resolvePrefs(body?.prefs ?? body)
  await sql`UPDATE users SET notification_prefs = ${sql.json(clean as never)} WHERE id = ${userId}`
  return c.json({ prefs: clean })
})

export default app