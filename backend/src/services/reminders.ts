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

const recipients = (t: ReminderTask) =>
  t.assignee_ids?.length ? t.assignee_ids : t.created_by ? [t.created_by] : []

const moment = (t?: ReminderTask) =>
  t?.remind_at && t.status !== 'done' ? new Date(t.remind_at).getTime() : 0

// wakes phones so their own alarm matches the edit
export function syncReminder(task: Record<string, any>, before?: Record<string, any>) {
  const now = moment(task as ReminderTask)
  if (now === moment(before as ReminderTask) && task.title === before?.title) return
  if (!now && !moment(before as ReminderTask)) return
  const users = new Set([...recipients(task as ReminderTask), ...(before ? recipients(before as ReminderTask) : [])])
  for (const userId of users) {
    sendFcmSync(userId, {
      type: 'reminder_sync',
      task_id: task.id,
      list_id: task.list_id,
      title: task.title,
      remind_at: now ? String(now) : '',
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
    for (const userId of recipients(task)) {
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
