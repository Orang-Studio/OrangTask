import type { Task } from './api'

export interface PendingAction {
  type: 'complete' | 'delete'
  task: Task
}

const HIDES_DONE = ['today', 'week', 'upcoming', 'overdue', 'assigned']

// what the list looks like once the waiting actions are sent
export function applyActions(tasks: Task[], actions: readonly PendingAction[], smart?: string): Task[] {
  if (actions.length === 0) return tasks
  const deleted = new Set(actions.filter((a) => a.type === 'delete').map((a) => a.task.id))
  const completed = new Set(actions.filter((a) => a.type === 'complete').map((a) => a.task.id))
  return tasks
    .filter((task) => !deleted.has(task.id) && !(task.parent_id && deleted.has(task.parent_id)))
    .filter((task) => !(completed.has(task.id) && smart && HIDES_DONE.includes(smart)))
    .map((task) => (completed.has(task.id) ? { ...task, status: 'done' } : task))
}
