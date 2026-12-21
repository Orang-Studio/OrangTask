import { useLists } from './useLists'
import { useAuthStore } from '../stores/auth'
import { canEditList } from '../lib/taskAccess'
export { canEditList } from '../lib/taskAccess'

export function useTaskAccess(listId?: string) {
  const { data: lists } = useLists()
  const userId = useAuthStore((state) => state.user?.id)
  return canEditList(lists?.find((list) => list.id === listId), userId)
}
