import sql from '../db/client.js'
import { MAX, PRIORITIES, STATUSES } from '../lib/validate.js'
import { firstDue } from '../lib/recurrence.js'
import { parseInZone } from '../lib/timezone.js'
import { getInboxId } from './inbox.js'
import { userTimezone } from './taskCompletion.js'

export const BACKUP_VERSION = 3
const MAX_TASKS = 20_000
const MAX_LISTS = 1000

type Row = Record<string, any>

export class BackupError extends Error {}

export async function exportAccount(userId: string) {
  const [user] = await sql`SELECT id, email, name, avatar_url, timezone, created_at FROM users WHERE id = ${userId}`
  const lists = await sql`SELECT * FROM lists WHERE owner_id = ${userId} ORDER BY position, created_at`
  const tasks = await sql`
    SELECT t.id, t.list_id, t.parent_id, t.created_by, t.assigned_to, t.assignee_ids, t.title, t.notes, t.priority, t.color,
      t.status, t.due_date, t.start_date, t.remind_at, t.completed_at, t.position, t.recurrence_rule,
      t.created_at, t.updated_at,
      COALESCE((SELECT ARRAY_AGG(tg.name ORDER BY tg.name) FROM task_tags tt JOIN tags tg ON tg.id = tt.tag_id
        WHERE tt.task_id = t.id), '{}') as tags
    FROM tasks t JOIN lists l ON l.id = t.list_id
    WHERE l.owner_id = ${userId}
    ORDER BY t.list_id, t.position, t.created_at
  `
  const tags = await sql`SELECT id, name, color FROM tags WHERE owner_id = ${userId} ORDER BY name`
  const scratchpads = await sql`SELECT * FROM scratchpads WHERE user_id = ${userId} ORDER BY position, created_at`
  const webhooks = await sql`
    SELECT id, name, url, direction, events, enabled, created_at FROM webhooks WHERE user_id = ${userId}
  `
  return { format: 'orangtask', version: BACKUP_VERSION, exported_at: new Date(), user, lists, tasks, tags, scratchpads, webhooks }
}

const rows = (v: unknown): Row[] => (Array.isArray(v) ? v.filter((r) => r && typeof r === 'object') : [])
const text = (v: unknown, max: number) => (typeof v === 'string' && v !== '' ? v.slice(0, max) : null)
const whole = (v: unknown) => (Number.isInteger(v) ? Math.max(-2147483648, Math.min(2147483647, v as number)) : 0)

export async function importAccount(userId: string, data: any) {
  const lists = rows(data?.lists)
  const tasks = rows(data?.tasks)
  const tags = rows(data?.tags)
  const pads = rows(data?.scratchpads)
  if (!lists.length && !tasks.length && !tags.length && !pads.length) {
    throw new BackupError('This is not an OrangTask export')
  }
  if (lists.length > MAX_LISTS || tasks.length > MAX_TASKS || tags.length > MAX_LISTS || pads.length > MAX_LISTS) {
    throw new BackupError('The export is too large')
  }

  const inbox = await getInboxId(userId)
  const tz = await userTimezone(userId)
  const date = (v: unknown) => (typeof v === 'string' ? parseInZone(v, tz) : null)
  const firsts = new Map<string, Date | null>()
  const first = (rule: string) => {
    // odd rules are slow to work out, so a file gets only so many
    if (!firsts.has(rule) && firsts.size < 200) firsts.set(rule, firstDue(rule, tz))
    return firsts.get(rule) ?? null
  }
  return await sql.begin(async (tx) => {
    const insert = async (table: string, items: Row[]) => {
      for (let i = 0; i < items.length; i += 500) {
        await tx`INSERT INTO ${tx(table)} ${tx(items.slice(i, i + 500))}`
      }
    }

    const [top] = await tx`SELECT COALESCE(MAX(position), -1) + 1 as pos FROM lists WHERE owner_id = ${userId}`
    const listIds = new Map<string, string>()
    const newLists: Row[] = []
    for (const l of lists) {
      if (l.is_inbox === true) {
        if (l.id != null) listIds.set(String(l.id), inbox)
        continue
      }
      const id = crypto.randomUUID()
      if (l.id != null) listIds.set(String(l.id), id)
      newLists.push({
        id, owner_id: userId, name: text(l.name, MAX.listName) ?? 'List', color: text(l.color, MAX.listColor),
        icon: text(l.icon, MAX.listIcon), position: Number(top.pos) + newLists.length,
        created_at: date(l.created_at) ?? new Date(), updated_at: date(l.updated_at) ?? new Date(),
      })
    }
    await insert('lists', newLists)

    const tagIds = new Map<string, string>()
    const addTag = async (name: string, color: string | null) => {
      if (tagIds.has(name)) return
      const [tag] = await tx`
        INSERT INTO tags (owner_id, name, color) VALUES (${userId}, ${name}, ${color})
        ON CONFLICT (owner_id, name) DO UPDATE SET color = COALESCE(tags.color, EXCLUDED.color)
        RETURNING id
      `
      tagIds.set(name, tag.id)
    }
    for (const t of tags) {
      const name = text(t.name, MAX.tagName)
      if (name) await addTag(name, text(t.color, MAX.listColor))
    }

    // ids only link subtasks, a missing or repeated one must not drop a task
    const byId = new Map(tasks.filter((t) => t.id != null).map((t) => [String(t.id), t]))
    const placed = new Map<Row, Row>()
    const ordered: Row[] = []
    // parents first, a loop in the file ends up top level
    const place = (t: Row, trail: Set<Row>) => {
      if (placed.has(t)) return
      const parent = t.parent_id ? byId.get(String(t.parent_id)) : undefined
      if (parent && !trail.has(parent) && trail.size < 500) place(parent, new Set(trail).add(parent))
      const above = parent && placed.get(parent)
      const mine = rows([data.user])[0]?.id
      const assigned = Array.isArray(t.assignee_ids) ? t.assignee_ids : [t.assigned_to]
      const isMine = !!mine && assigned.includes(mine)
      const remind = date(t.remind_at)
      const task = {
        id: crypto.randomUUID(), list_id: above?.list_id ?? listIds.get(String(t.list_id)) ?? inbox,
        parent_id: above?.id ?? null, created_by: userId,
        assigned_to: isMine ? userId : null, assignee_ids: isMine ? [userId] : [],
        title: text(t.title, MAX.title) ?? 'Untitled', notes: text(t.notes, MAX.notes),
        priority: PRIORITIES.includes(t.priority) ? t.priority : 'none', color: text(t.color, MAX.listColor),
        status: STATUSES.includes(t.status) ? t.status : 'todo',
        due_date: date(t.due_date), start_date: date(t.start_date), remind_at: remind,
        reminder_sent_at: remind && remind < new Date() ? new Date() : null,
        completed_at: date(t.completed_at), position: whole(t.position),
        recurrence_rule: text(t.recurrence_rule, MAX.recurrenceRule),
        created_at: date(t.created_at) ?? new Date(), updated_at: date(t.updated_at) ?? new Date(),
      }
      if (task.recurrence_rule && task.status !== 'done' && !task.due_date && !task.start_date && !task.remind_at) {
        task.due_date = first(task.recurrence_rule)
      }
      placed.set(t, task)
      ordered.push(task)
    }
    for (const t of tasks) place(t, new Set([t]))
    await insert('tasks', ordered)

    const links: Row[] = []
    for (const t of tasks) {
      const names = new Set((Array.isArray(t.tags) ? t.tags : []).map((n: unknown) => text(n, MAX.tagName)))
      for (const name of names) {
        if (!name) continue
        await addTag(name as string, null)
        links.push({ task_id: placed.get(t)!.id, tag_id: tagIds.get(name as string) })
      }
    }
    await insert('task_tags', links)

    await insert('scratchpads', pads.map((p) => ({
      user_id: userId, title: text(p.title, 200) ?? '', content: text(p.content, MAX.notes) ?? '', position: whole(p.position),
      created_at: date(p.created_at) ?? new Date(), updated_at: date(p.updated_at) ?? new Date(),
    })))

    return { lists: newLists.length, tasks: ordered.length, tags: tagIds.size, scratchpads: pads.length }
  })
}
