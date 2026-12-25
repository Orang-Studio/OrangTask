import { expect, it } from 'vitest'
import type { Task } from './api'
import { applyActions } from './pendingActions'

const task = (id: string, parent_id: string | null = null) => ({ id, parent_id, status: 'todo' }) as Task
const tasks = [task('a'), task('a1', 'a'), task('b')]

it('hides a deleted task together with its subtasks', () => {
  expect(applyActions(tasks, [{ type: 'delete', task: tasks[0] }]).map((t) => t.id)).toEqual(['b'])
})

it('shows a completed task as done where done tasks stay and hides it elsewhere', () => {
  const actions = [{ type: 'complete' as const, task: tasks[2] }]
  expect(applyActions(tasks, actions).map((t) => t.status)).toEqual(['todo', 'todo', 'done'])
  expect(applyActions(tasks, actions, 'all')).toHaveLength(3)
  for (const view of ['today', 'upcoming']) expect(applyActions(tasks, actions, view).map((t) => t.id)).toEqual(['a', 'a1'])
})
