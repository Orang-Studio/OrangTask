import { useQuery, useMutation, useQueryClient } from '@tanstack/react-query'
import { ApiError, api, completePath, fetchAllPages, Task } from '../lib/api'
import type { RepeatScope } from '../stores/repeatScope'
import { requireListEdit, requireTaskEdit } from '../lib/taskAccess'
import { useOfflineStore } from '../stores/offline'
import { useUndoableTaskActions } from '../components/UndoableTaskDelete'

export type TaskPatch = { id: string; scope?: RepeatScope } & Partial<Task>

export type SmartView = 'today' | 'week' | 'upcoming' | 'overdue' | 'all' | 'assigned'

export function useTasks(opts: { listId?: string; smart?: SmartView; parentId?: string }, enabled = true) {
  const { applyPending } = useUndoableTaskActions()
  const params = new URLSearchParams()
  if (opts.listId) params.set('listId', opts.listId)
  if (opts.smart) params.set('smart', opts.smart)
  if (opts.parentId) params.set('parentId', opts.parentId)

  return useQuery({
    queryKey: ['tasks', opts],
    enabled,
    queryFn: () => fetchAllPages<Task>('/tasks', 'tasks', params),
    select: (tasks) => applyPending(tasks, opts.smart),
  })
}

export function useCalendarTasks(from: Date, to: Date, enabled = true) {
  const { applyPending } = useUndoableTaskActions()
  const range = { smart: 'calendar', from: from.toISOString(), to: to.toISOString() }

  return useQuery({
    // under tasks so every task mutation refreshes the calendar too
    queryKey: ['tasks', range],
    enabled,
    queryFn: () => fetchAllPages<Task>('/tasks', 'tasks', new URLSearchParams(range)),
    select: (tasks) => applyPending(tasks),
    placeholderData: (previous) => previous,
  })
}

export function useCreateTask() {
  const qc = useQueryClient()
  return useMutation({
    mutationFn: (body: Partial<Task> & { client_key?: string }) => {
      requireListEdit(qc, body.list_id)
      // the queue below sends the same key, so a lost answer adds nothing twice
      body.client_key ??= crypto.randomUUID()
      return api.post<{ task: Task }>('/tasks', body).then((d) => d.task)
    },
    onSuccess: () => {
      qc.invalidateQueries({ queryKey: ['tasks'] })
      qc.invalidateQueries({ queryKey: ['lists'] })
    },
    onError: (_e, body) => {

      if (!navigator.onLine && !(_e instanceof ApiError && _e.status === 403)) {
        useOfflineStore.getState().enqueue({ type: 'create', path: '/tasks', method: 'POST', body })
      }
    },
  })
}

export function useUpdateTask() {
  const qc = useQueryClient()
  return useMutation({
    mutationFn: ({ id, ...body }: TaskPatch) => {
      requireTaskEdit(qc, id)
      return api.patch<{ task: Task }>(`/tasks/${id}`, body).then((d) => d.task)
    },
    onMutate: async ({ id, scope, ...body }) => {
      if (scope === 'this') body.recurrence_rule = null
      requireTaskEdit(qc, id)
      await qc.cancelQueries({ queryKey: ['tasks'] })
      const previous = qc.getQueriesData<Task[]>({ queryKey: ['tasks'] })
      qc.setQueriesData<Task[]>({ queryKey: ['tasks'] }, (old) =>
        old?.map((t) => (t.id === id ? { ...t, ...body } : t))
      )
      return { previous }
    },
    onError: (_e, vars, ctx) => {
      ctx?.previous?.forEach(([key, data]) => qc.setQueryData(key, data))
      if (!navigator.onLine && !(_e instanceof ApiError && _e.status === 403)) {
        const { id, ...body } = vars
        useOfflineStore.getState().enqueue({ type: 'update', path: `/tasks/${id}`, method: 'PATCH', body })
      }
    },
    onSettled: () => qc.invalidateQueries({ queryKey: ['tasks'] }),
  })
}

export function useCompleteTask() {
  const qc = useQueryClient()
  const { undoComplete } = useUndoableTaskActions()
  const mutation = useMutation({
    mutationFn: ({ id, path }: { id: string; complete: boolean; path: string }) => {
      requireTaskEdit(qc, id)
      return api.post<{ task: Task }>(path)
    },
    onMutate: async ({ id, complete }) => {
      requireTaskEdit(qc, id)
      await qc.cancelQueries({ queryKey: ['tasks'] })
      const previous = qc.getQueriesData<Task[]>({ queryKey: ['tasks'] })
      qc.setQueriesData<Task[]>({ queryKey: ['tasks'] }, (old) =>
        old?.map((t) =>
          t.id === id
            ? { ...t, status: complete ? 'done' : 'todo', completed_at: complete ? new Date().toISOString() : null }
            : t
        )
      )
      return { previous }
    },
    onError: (_e, vars, ctx) => {
      ctx?.previous?.forEach(([key, data]) => qc.setQueryData(key, data))
      if (!navigator.onLine && !(_e instanceof ApiError && _e.status === 403)) {
        useOfflineStore.getState().enqueue({
          type: vars.complete ? 'complete' : 'uncomplete',
          path: vars.path,
          method: 'POST',
        })
      }
    },
    onSettled: () => {
      qc.invalidateQueries({ queryKey: ['tasks'] })
      qc.invalidateQueries({ queryKey: ['lists'] })
    },
  })
  return {
    mutate: ({ task, complete }: { task: Task; complete: boolean }) => {
      if (undoComplete(task.id)) return
      mutation.mutate({ id: task.id, complete, path: complete ? completePath(task) : `/tasks/${task.id}/uncomplete` })
    },
  }
}

export function useDeleteTask() {
  return { mutate: useUndoableTaskActions().mutate }
}

export function useReorderTasks() {
  const qc = useQueryClient()
  return useMutation({
    mutationFn: (ids: string[]) => {
      ids.forEach((id) => requireTaskEdit(qc, id))
      return api.patch('/tasks/reorder', { items: ids.map((id, position) => ({ id, position })) })
    },
    onMutate: async (ids) => {
      ids.forEach((id) => requireTaskEdit(qc, id))
      await qc.cancelQueries({ queryKey: ['tasks'] })
      const previous = qc.getQueriesData<Task[]>({ queryKey: ['tasks'] })
      const index = new Map(ids.map((id, i) => [id, i]))
      previous.forEach(([key, old]) => {
        if (!old?.some((t) => index.has(t.id))) return
        const moved = old.map((t) => (index.has(t.id) ? { ...t, position: index.get(t.id)! } : t))
        // smart views sort by date only list and subtask views follow positions
        const opts = key[1] as { listId?: string; smart?: string } | undefined
        if (opts?.listId && !opts.smart) moved.sort((a, b) => a.position - b.position)
        qc.setQueryData(key, moved)
      })
      return { previous }
    },
    onError: (_e, ids, ctx) => {
      // offline the new order stays on screen and is sent on reconnect
      if (!navigator.onLine && !(_e instanceof ApiError && _e.status === 403)) {
        useOfflineStore.getState().enqueue({
          type: 'update',
          path: '/tasks/reorder',
          method: 'PATCH',
          body: { items: ids.map((id, position) => ({ id, position })) },
        })
        return
      }
      ctx?.previous?.forEach(([key, data]) => qc.setQueryData(key, data))
    },
    onSettled: () => {
      if (navigator.onLine) qc.invalidateQueries({ queryKey: ['tasks'] })
    },
  })
}
