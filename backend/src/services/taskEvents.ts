import sql from '../db/client.js'
import { broadcastToListMembers } from '../ws/pubsub.js'

// an empty tag list and not null, older phones read null as no change
export const taskExtras = sql`
  COALESCE((SELECT ARRAY_AGG(tg.name ORDER BY tg.id) FROM task_tags tt JOIN tags tg ON tg.id = tt.tag_id WHERE tt.task_id = t.id), '{}') as tag_names,
  COALESCE((SELECT ARRAY_AGG(tg.id ORDER BY tg.id) FROM task_tags tt JOIN tags tg ON tg.id = tt.tag_id WHERE tt.task_id = t.id), '{}') as tag_ids,
  (SELECT COUNT(*) FROM tasks sub WHERE sub.parent_id = t.id) as subtask_count`

/** whole tasks with tags and subtask count, in the order of the ids */
export const fullTasks = (ids: string[]) => sql`
  SELECT t.*, au.name as assignee_name, au.avatar_url as assignee_avatar, ${taskExtras}
  FROM tasks t LEFT JOIN users au ON au.id = t.assigned_to
  WHERE t.id = ANY(${sql.array(ids)}::uuid[])
  ORDER BY array_position(${sql.array(ids)}::uuid[], t.id)
`

export async function sendTask(id: string, type = 'task.updated') {
  const [task] = await fullTasks([id])
  if (!task) return
  await broadcastToListMembers(task.list_id, { type, data: task })
  await sendParents(task.parent_id)
}

const waiting = new Set<string>()
let sending = false

// one at a time so the newest count always arrives last
export async function sendParents(...ids: (string | null | undefined)[]) {
  for (const id of ids) if (id) waiting.add(id)
  if (sending) return
  sending = true
  try {
    for (const id of waiting) {
      waiting.delete(id)
      await sendTask(id).catch(() => {})
    }
  } finally {
    sending = false
  }
}
