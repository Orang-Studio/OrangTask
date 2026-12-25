import sql from '../db/client.js'
import { anchorField, moveRule, rollForward, shiftDates, wallGap } from '../lib/recurrence.js'
import { defaultTimezone } from '../lib/timezone.js'
import { broadcastManyToListMembers } from '../ws/pubsub.js'
import { sendParents } from './taskEvents.js'

export async function userTimezone(userId: string): Promise<string> {
  const [row] = await sql`SELECT timezone FROM users WHERE id = ${userId}`
  return row?.timezone || defaultTimezone()
}

// a recurring task moves to its next date instead of closing
export async function finishTask(task: Record<string, any>, userId: string) {
  const next = task.status === 'done' ? null : rollForward(task as never, await userTimezone(userId))
  if (!next) {
    const [done] = await sql`
      UPDATE tasks SET status = 'done', completed_at = now(), updated_at = now()
      WHERE id = ${task.id}
      RETURNING *
    `
    return { task: done, rolled: false }
  }
  // the due date guard keeps a double tap from skipping one
  const [moved] = await sql`
    UPDATE tasks SET status = 'todo', completed_at = null, updated_at = now(),
      due_date = ${next.due_date}, start_date = ${next.start_date}, remind_at = ${next.remind_at},
      reminder_sent_at = null, recurrence_rule = ${next.recurrence_rule}
    WHERE id = ${task.id} AND date_trunc('milliseconds', due_date) IS NOT DISTINCT FROM ${task.due_date}
    RETURNING *
  `
  if (!moved) {
    const [current] = await sql`SELECT * FROM tasks WHERE id = ${task.id}`
    return { task: current, rolled: true }
  }
  const reopened = await sql`
    UPDATE tasks SET status = 'todo', completed_at = null, updated_at = now()
    WHERE parent_id = ${task.id} AND status = 'done'
    RETURNING *
  `
  broadcastManyToListMembers(task.list_id, reopened.map((data) => ({ type: 'task.updated', data })))
    .then(() => sendParents(task.id))
    .catch(() => {})
  return { task: moved, rolled: true }
}

const COPIED = ['list_id', 'created_by', 'assigned_to', 'assignee_ids', 'title', 'notes', 'priority', 'color', 'position'] as const

// this row keeps its date and stops repeating, a copy carries the series on
export async function splitRepeat(task: Record<string, any>, tz: string): Promise<Record<string, any>[] | null> {
  const next = rollForward(task as never, tz)
  return sql.begin(async (tx) => {
    const [mine] = await tx`
      UPDATE tasks SET recurrence_rule = null
      WHERE id = ${task.id} AND recurrence_rule = ${task.recurrence_rule}
        AND date_trunc('milliseconds', due_date) IS NOT DISTINCT FROM ${task.due_date}
      RETURNING id
    `
    // somebody finished or split it a moment ago
    if (!mine) return null
    if (!next) return []

    const tree = await tx`
      WITH RECURSIVE tree AS (
        SELECT id, 0 as depth FROM tasks WHERE id = ${task.id}
        UNION ALL
        SELECT t.id, tree.depth + 1 FROM tasks t JOIN tree ON t.parent_id = tree.id
      )
      SELECT t.* FROM tasks t JOIN tree ON tree.id = t.id ORDER BY tree.depth
    `
    const ids = new Map<string, string>(tree.map((t) => [t.id, crypto.randomUUID()]))
    const field = anchorField(task)
    const gap = field ? wallGap(task[field], next[field]!, tz) : 0
    const copies = tree.map((t) => ({
      ...Object.fromEntries(COPIED.map((k) => [k, t[k]])),
      id: ids.get(t.id)!,
      parent_id: ids.get(t.parent_id) ?? t.parent_id,
      ...(t.id === task.id ? next : { ...shiftDates(t, gap, tz), recurrence_rule: t.recurrence_rule }),
    }))
    const saved = await tx`INSERT INTO tasks ${tx(copies as Record<string, any>[])} RETURNING *`
    await tx`
      INSERT INTO task_tags (task_id, tag_id)
      SELECT c.copy, tt.tag_id FROM task_tags tt
      JOIN unnest(${[...ids.keys()]}::uuid[], ${[...ids.values()]}::uuid[]) AS c(old, copy) ON c.old = tt.task_id
    `
    return [...saved]
  })
}

// a rescheduled repeat takes its other dates along, and its rule when later ones move too
export function moveRepeat(task: Record<string, any>, body: Record<string, any>, tz: string) {
  const field = anchorField(task)
  if (!field || !body[field]) return
  const gap = wallGap(task[field], body[field], tz)
  if (!gap) return
  const moved = shiftDates(task, gap, tz)
  for (const key of Object.keys(moved)) if (task[key] && !(key in body)) body[key] = moved[key]
  if (body.scope === 'later' && !('recurrence_rule' in body)) {
    body.recurrence_rule = moveRule(task.recurrence_rule, task[field], body[field], tz)
  }
}
