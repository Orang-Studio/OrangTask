import sql from '../db/client.js'
import { createNotification } from './notifications.js'
import { sendFcmSync } from './fcm.js'

type ReminderTask = {
  id: string
  title: string
  list_id: string
  status: string
  created_by: string | null
  assignee_ids: string[] | null
  remind_at: Date | null
}

// only people who can open the list now, the owner steps in for a creator who left
async function recipients(t: ReminderTask): Promise<string[]> {
  const [list] = await sql`
    SELECT owner_id, ARRAY(SELECT user_id FROM list_members WHERE list_id = l.id) as members FROM lists l WHERE id = ${t.list_id}
  `
  if (!list) return []
  const canOpen = (id: string) => id === list.owner_id || list.members.includes(id)
  const assigned = (t.assignee_ids ?? []).filter(canOpen)
  if (assigned.length) return assigned
  return [t.created_by && canOpen(t.created_by) ? t.created_by : list.owner_id]
}

const moment = (t?: ReminderTask) =>
  t?.remind_at && t.status !== 'done' ? new Date(t.remind_at).getTime() : 0

const audience = (t?: ReminderTask) => t && [t.title, t.list_id, ...(t.assignee_ids ?? [])].join()

// wakes phones so their own alarm matches the edit
export function syncReminder(task: Record<string, any>, before?: Record<string, any>, removed: string[] = []) {
  sync(task as ReminderTask, before as ReminderTask, removed).catch((err) => console.error('Reminder sync failed:', err))
}

async function sync(task: ReminderTask, before: ReminderTask | undefined, removed: string[]) {
  const now = moment(task)
  if (!now && !moment(before)) return
  if (now === moment(before) && audience(task) === audience(before) && !removed.length) return
  const current = await recipients(task)
  const users = new Set([...current, ...(before ? await recipients(before) : []), ...removed])
  for (const userId of users) {
    const rings = current.includes(userId)
    sendFcmSync(userId, {
      type: 'reminder_sync',
      task_id: task.id,
      list_id: task.list_id,
      title: rings ? task.title : '',
      remind_at: rings && now ? String(now) : '',
    }).catch(() => {})
  }
}

export async function sendDueReminders() {
  // claimed in one statement so two servers never send twice
  const due = await sql<ReminderTask[]>`
    UPDATE tasks SET reminder_sent_at = now()
    WHERE remind_at <= now() AND reminder_sent_at IS NULL
      AND remind_at > now() - interval '12 hours' AND status <> 'done'
    RETURNING id, title, list_id, status, created_by, assignee_ids, remind_at
  `
  for (const task of due) {
    for (const userId of await recipients(task)) {
      await createNotification(userId, 'task_reminder', task.title, undefined, {
        task_id: task.id,
        list_id: task.list_id,
        remind_at: new Date(task.remind_at!).getTime(),
      }).catch((err) => console.error('Reminder failed:', err))
    }
  }
}

export function startReminderJob() {
  const tick = async () => {
    try {
      await sendDueReminders()
    } catch (err) {
      console.error('Reminder job error:', err)
    }
    // lands on the next full second reminders are set to the minute
    setTimeout(tick, 5000 - (Date.now() % 5000))
  }
  tick()
}
