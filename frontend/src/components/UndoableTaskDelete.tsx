import { createContext, useCallback, useContext, useEffect, useMemo, useRef, useState } from 'react'
import { AnimatePresence, motion } from 'framer-motion'
import { useQueryClient } from '@tanstack/react-query'
import { RotateCcw, X } from 'lucide-react'
import { canEditList } from '../lib/taskAccess'
import { useAuthStore } from '../stores/auth'
import { api, completePath, List, Task } from '../lib/api'
import { scheduleDelete } from '../lib/undoableDelete'
import { applyActions, type PendingAction } from '../lib/pendingActions'
import { useOfflineStore } from '../stores/offline'
import { t, type MessageKey } from '../lib/i18n'

interface WaitingAction extends PendingAction {
  timer: ReturnType<typeof setTimeout>
}

interface DeleteTaskContextValue {
  mutate: (task: Task) => void
  complete: (task: Task) => void
  undoComplete: (taskId: string) => boolean
  applyPending: (tasks: Task[], smart?: string) => Task[]
}

const DeleteTaskContext = createContext<DeleteTaskContextValue | null>(null)
export function useUndoableTaskActions() {
  const context = useContext(DeleteTaskContext)
  if (!context) throw new Error('useUndoableTaskActions outside provider')
  return context
}

export function UndoableTaskDeleteProvider({ children }: { children: React.ReactNode }) {
  const queryClient = useQueryClient()
  const pendingRef = useRef<WaitingAction[]>([])
  const [pending, setPending] = useState<WaitingAction[]>([])
  const [sending, setSending] = useState<PendingAction[]>([])
  const [error, setError] = useState<string | null>(null)
  const errorTimerRef = useRef<ReturnType<typeof setTimeout> | null>(null)

  const showError = useCallback((message: string) => {
    if (errorTimerRef.current) clearTimeout(errorTimerRef.current)
    setError(message)
    errorTimerRef.current = setTimeout(() => setError(null), 5000)
  }, [])

  const updatePending = useCallback((next: WaitingAction[]) => {
    pendingRef.current = next
    setPending(next)
  }, [])

  const send = useCallback(async (action: PendingAction) => {
    const { type, task } = action
    const deleting = type === 'delete'
    const path = deleting ? `/tasks/${task.id}` : completePath(task)
    const enqueue = () =>
      useOfflineStore.getState().enqueue({ type, path, method: deleting ? 'DELETE' : 'POST' })
    try {
      if (!useOfflineStore.getState().online) {
        enqueue()
      } else {
        try {
          await (deleting ? api.delete(path) : api.post(path))
        } catch (e) {
          if (navigator.onLine) throw e
          enqueue()
        }
      }
      for (const [key, tasks] of queryClient.getQueriesData<Task[]>({ queryKey: ['tasks'] })) {
        const smart = (key[1] as { smart?: string } | undefined)?.smart
        if (tasks) queryClient.setQueryData(key, applyActions(tasks, [action], smart))
      }
    } catch {
      showError(t((deleting ? 'undo.couldNotDelete' : 'undo.couldNotComplete') as MessageKey))
    }
    setSending((current) => current.filter((item) => item !== action))
    queryClient.invalidateQueries({ queryKey: ['tasks'] })
    queryClient.invalidateQueries({ queryKey: ['lists'] })
  }, [queryClient, showError])

  const commit = useCallback((action: WaitingAction) => {
    if (!pendingRef.current.includes(action)) return
    clearTimeout(action.timer)
    updatePending(pendingRef.current.filter((item) => item !== action))
    setSending((current) => [...current, action])
    void send(action)
  }, [send, updatePending])

  const stage = useCallback((type: PendingAction['type'], task: Task) => {
    const list = queryClient.getQueryData<List[]>(['lists'])?.find((list) => list.id === task.list_id)
    if (!canEditList(list, useAuthStore.getState().user?.id)) return
    const earlier = pendingRef.current.find((item) => item.task.id === task.id)
    if (earlier?.type === type) return
    if (earlier) commit(earlier)
    const action: WaitingAction = { type, task, timer: scheduleDelete(() => commit(action)) }
    updatePending([...pendingRef.current, action])
  }, [commit, queryClient, updatePending])

  const undo = useCallback((action: WaitingAction) => {
    clearTimeout(action.timer)
    updatePending(pendingRef.current.filter((item) => item !== action))
  }, [updatePending])

  useEffect(() => () => {
    if (errorTimerRef.current) clearTimeout(errorTimerRef.current)
  }, [])

  // a phone can close a hidden page without another word
  useEffect(() => {
    const onHide = () => {
      if (document.visibilityState === 'hidden') pendingRef.current.forEach(commit)
    }
    document.addEventListener('visibilitychange', onHide)
    return () => document.removeEventListener('visibilitychange', onHide)
  }, [commit])

  const contextValue = useMemo(() => ({
    mutate: (task: Task) => stage('delete', task),
    complete: (task: Task) => stage('complete', task),
    undoComplete: (taskId: string) => {
      const action = pendingRef.current.find((item) => item.type === 'complete' && item.task.id === taskId)
      if (action) undo(action)
      return Boolean(action)
    },
    applyPending: (tasks: Task[], smart?: string) => applyActions(tasks, [...pending, ...sending], smart),
  }), [stage, undo, pending, sending])

  return (
    <DeleteTaskContext.Provider value={contextValue}>
      {children}
      <div
        className="fixed z-[100] left-4 right-4 bottom-[calc(5rem+env(safe-area-inset-bottom))] md:left-auto md:right-6 md:bottom-6 md:w-96"
        aria-live="polite"
      >
        <div className="space-y-2">
          <AnimatePresence initial={false}>
            {pending.map((action) => (
              <motion.div
                key={`${action.type}-${action.task.id}`}
                initial={{ opacity: 0, y: 16 }}
                animate={{ opacity: 1, y: 0 }}
                exit={{ opacity: 0, y: 8 }}
                role="status"
                className="flex items-center gap-3 bg-ink-900 dark:bg-white text-white dark:text-ink-900 px-4 py-3 shadow-xl"
              >
                <span className="min-w-0 flex-1 truncate text-sm">
                  {t((action.type === 'delete' ? 'undo.deleted' : 'undo.completed') as MessageKey, { title: action.task.title })}
                </span>
                <button
                  type="button"
                  onClick={() => undo(action)}
                  className="flex items-center gap-1.5 text-sm font-bold uppercase tracking-wide text-orange-400 hover:text-orange-300"
                >
                  <RotateCcw size={15} /> {t('undo.undo' as MessageKey)}
                </button>
              </motion.div>
            ))}
            {error && (
              <motion.div
                key="delete-error"
                initial={{ opacity: 0, y: 16 }}
                animate={{ opacity: 1, y: 0 }}
                exit={{ opacity: 0, y: 8 }}
                role="alert"
                className="flex items-center gap-3 bg-red-600 text-white px-4 py-3 shadow-xl"
              >
                <span className="flex-1 text-sm">{error}</span>
                <button type="button" onClick={() => setError(null)} aria-label={t('undo.dismiss' as MessageKey)}>
                  <X size={17} />
                </button>
              </motion.div>
            )}
          </AnimatePresence>
        </div>
      </div>
    </DeleteTaskContext.Provider>
  )
}