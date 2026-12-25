import { create } from 'zustand'
import { persist } from 'zustand/middleware'
import { api, ApiError } from '../lib/api'

export interface QueuedAction {
  id: string
  type: 'create' | 'update' | 'complete' | 'uncomplete' | 'delete'
  path: string
  method: 'POST' | 'PATCH' | 'DELETE'
  body?: unknown
  createdAt: number
}

interface OfflineState {
  online: boolean
  queue: QueuedAction[]
  setOnline: (v: boolean) => void
  enqueue: (action: Omit<QueuedAction, 'id' | 'createdAt'>) => void
  flush: () => Promise<void>
}

let flushing = false

export const useOfflineStore = create<OfflineState>()(
  persist(
    (set, get) => ({
      online: typeof navigator !== 'undefined' ? navigator.onLine : true,
      queue: [],

      setOnline: (online) => {
        set({ online })
        if (online) get().flush()
      },

      enqueue: (action) => {
        const queued: QueuedAction = {
          ...action,
          id: crypto.randomUUID(),
          createdAt: Date.now(),
        }
        set({ queue: [...get().queue, queued] })
      },

      flush: async () => {
        // two flushes at once would send everything twice
        if (flushing) return
        flushing = true
        for (const action of get().queue) {
          try {
            if (action.method === 'POST') await api.post(action.path, action.body)
            else if (action.method === 'PATCH') await api.patch(action.path, action.body)
            else if (action.method === 'DELETE') await api.delete(action.path)
          } catch (e) {
            // a refused action would be refused forever
            const refused = e instanceof ApiError && e.status < 500 && ![401, 408, 429].includes(e.status)
            if (!refused) continue
          }
          set({ queue: get().queue.filter((item) => item.id !== action.id) })
        }
        flushing = false
      },
    }),
    { name: 'orangtask-offline-queue', partialize: (s) => ({ queue: s.queue }) }
  )
)

if (typeof window !== 'undefined') {
  window.addEventListener('online', () => useOfflineStore.getState().setOnline(true))
  window.addEventListener('offline', () => useOfflineStore.getState().setOnline(false))
}
