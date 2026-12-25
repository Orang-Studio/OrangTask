import { useMemo } from 'react'
import { useQuery, useMutation, useQueryClient } from '@tanstack/react-query'
import { requireTaskEdit } from '../lib/taskAccess'
import { useAuthStore } from '../stores/auth'
import { api, fetchAllPages, List, Member, Tag, Task } from '../lib/api'

export function useLists() {
  return useQuery({
    queryKey: ['lists'],
    queryFn: () => fetchAllPages<List>('/lists', 'lists', new URLSearchParams({ inbox: '1' })),
  })
}

// the server calls the inbox Inbox in every language
export const useIsInbox = () => {
  const { data } = useLists()
  return (listId: string) => Boolean(data?.find((list) => list.id === listId)?.is_inbox)
}

// the inbox holds tasks added without a list and is never shown as one
export function useVisibleLists() {
  const query = useLists()
  const data = useMemo(() => query.data?.filter((list) => !list.is_inbox), [query.data])
  return { ...query, data }
}

export function useCreateList() {
  const qc = useQueryClient()
  return useMutation({
    mutationFn: (body: Partial<List>) => api.post<{ list: List }>('/lists', body).then((d) => d.list),
    onSuccess: () => qc.invalidateQueries({ queryKey: ['lists'] }),
  })
}

export function useUpdateList() {
  const qc = useQueryClient()
  return useMutation({
    mutationFn: ({ id, ...body }: { id: string } & Partial<List>) =>
      api.patch<{ list: List }>(`/lists/${id}`, body).then((d) => d.list),
    onSuccess: () => qc.invalidateQueries({ queryKey: ['lists'] }),
  })
}

export function useReorderLists() {
  const qc = useQueryClient()
  return useMutation({
    mutationFn: (ids: string[]) =>
      api.patch('/lists/reorder', { items: ids.map((id, position) => ({ id, position })) }),
    onMutate: async (ids) => {
      await qc.cancelQueries({ queryKey: ['lists'] })
      const previous = qc.getQueryData<List[]>(['lists'])
      const index = new Map(ids.map((id, i) => [id, i]))
      if (previous) {
        qc.setQueryData<List[]>(['lists'], previous
          .map((l) => (index.has(l.id) ? { ...l, position: index.get(l.id)! } : l))
          .sort((a, b) => a.position - b.position))
      }
      return { previous }
    },
    onError: (_e, _ids, ctx) => {
      if (ctx?.previous) qc.setQueryData(['lists'], ctx.previous)
    },
    onSettled: () => qc.invalidateQueries({ queryKey: ['lists'] }),
  })
}

export function useDeleteList() {
  const qc = useQueryClient()
  return useMutation({
    mutationFn: (id: string) => api.delete(`/lists/${id}`),
    onSuccess: () => {
      qc.invalidateQueries({ queryKey: ['lists'] })
      qc.invalidateQueries({ queryKey: ['tasks'] })
    },
  })
}

export function useListMembers(listId: string | undefined) {
  return useQuery({
    queryKey: ['list-members', listId],
    queryFn: () => fetchAllPages<Member>(`/lists/${listId}/members`, 'members'),
    enabled: !!listId,
  })
}

export function useInviteMember() {
  const qc = useQueryClient()
  return useMutation({
    mutationFn: ({ listId, email, role }: { listId: string; email: string; role?: string }) =>
      api.post(`/lists/${listId}/members`, { email, role }),
    onSuccess: (_d, vars) => qc.invalidateQueries({ queryKey: ['list-members', vars.listId] }),
  })
}

export function useUpdateMemberRole() {
  const qc = useQueryClient()
  return useMutation({
    mutationFn: ({ listId, userId, role }: { listId: string; userId: string; role: string }) =>
      api.patch(`/lists/${listId}/members/${userId}`, { role }),
    onSuccess: (_d, vars) => qc.invalidateQueries({ queryKey: ['list-members', vars.listId] }),
  })
}

export function useRemoveMember() {
  const qc = useQueryClient()
  return useMutation({
    mutationFn: ({ listId, userId }: { listId: string; userId: string }) =>
      api.delete(`/lists/${listId}/members/${userId}`),
    onSuccess: (_d, vars) => qc.invalidateQueries({ queryKey: ['list-members', vars.listId] }),
  })
}

// with a list also returns tags other members already use in it
export function useTags(listId?: string) {
  return useQuery({
    queryKey: listId ? ['tags', listId] : ['tags'],
    queryFn: () => fetchAllPages<Tag>('/tags', 'tags', listId ? new URLSearchParams({ listId }) : undefined),
  })
}

export function useCreateTag() {
  const qc = useQueryClient()
  return useMutation({
    mutationFn: (body: { name: string; color?: string }) => api.post<{ tag: Tag }>('/tags', body).then((d) => d.tag),
    onSuccess: () => qc.invalidateQueries({ queryKey: ['tags'] }),
  })
}

export function useDeleteTag() {
  const qc = useQueryClient()
  return useMutation({
    mutationFn: (id: string) => api.delete(`/tags/${id}`),
    onSuccess: () => qc.invalidateQueries({ queryKey: ['tags'] }),
  })
}

export function useAddTagToTask() {
  const qc = useQueryClient()
  return useMutation({
    mutationFn: ({ taskId, tagId }: { taskId: string; tagId: string }) =>
      {
        requireTaskEdit(qc, taskId)
        return api.post(`/tasks/${taskId}/tags/${tagId}`)
      },
    onSuccess: () => qc.invalidateQueries({ queryKey: ['tasks'] }),
  })
}

export function useRemoveTagFromTask() {
  const qc = useQueryClient()
  return useMutation({
    mutationFn: ({ taskId, tagId }: { taskId: string; tagId: string }) =>
      {
        requireTaskEdit(qc, taskId)
        return api.delete(`/tasks/${taskId}/tags/${tagId}`)
      },
    onSuccess: () => qc.invalidateQueries({ queryKey: ['tasks'] }),
  })
}
export function useLeaveList() {
  const qc = useQueryClient()
  return useMutation({
    mutationFn: (id: string) => {
      const userId = useAuthStore.getState().user?.id
      if (!userId) throw new Error('Unauthorized')
      return api.delete(`/lists/${id}/members/${userId}`)
    },
    onSuccess: (_data, id) => {
      qc.setQueryData<List[]>(['lists'], (lists) => lists?.filter((list) => list.id !== id))
      qc.setQueriesData<Task[]>({ queryKey: ['tasks'] },
        (tasks) => tasks?.filter((task) => task.list_id !== id))
      qc.removeQueries({ queryKey: ['list-members', id] })
      qc.invalidateQueries({ queryKey: ['lists'] })
      qc.invalidateQueries({ queryKey: ['tasks'] })
    },
  })
}
