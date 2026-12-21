import type { QueryClient } from '@tanstack/react-query'
import { ApiError, type List, type Task } from './api'
import { useAuthStore } from '../stores/auth'

export function canEditList(list: List | undefined, userId?: string) {
  return !!list && (list.my_role === 'owner' || list.my_role === 'editor' || list.owner_id === userId)
}

export function requireListEdit(qc: QueryClient, listId?: string) {
  // no list means the inbox
  if (!listId) return
  const list = qc.getQueryData<List[]>(['lists'])?.find((list) => list.id === listId)
  if (!canEditList(list, useAuthStore.getState().user?.id)) {
    throw new ApiError('This list is read-only', 403)
  }
}

export function requireTaskEdit(qc: QueryClient, taskId: string) {
  const task = qc.getQueriesData<Task[]>({ queryKey: ['tasks'] })
    .flatMap(([, tasks]) => tasks ?? []).find((task) => task.id === taskId)
  requireListEdit(qc, task?.list_id ?? 'missing')
}
