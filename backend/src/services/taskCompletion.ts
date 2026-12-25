import sql from '../db/client.js'
import { rollForward } from '../lib/recurrence.js'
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
