import type { List } from './api'

// 0 until something is done, 100 only when everything is
export function percentDone(list: Pick<List, 'task_count' | 'done_count'>) {
  const done = Number(list.done_count ?? 0)
  return done && Math.max(1, Math.floor((done * 100) / (done + Number(list.task_count ?? 0))))
}
