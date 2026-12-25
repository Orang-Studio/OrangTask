import { create } from 'zustand'
import { persist } from 'zustand/middleware'

interface UpcomingViewState {
  view: 'calendar' | 'list'
  setView: (v: 'calendar' | 'list') => void
}

export const useUpcomingViewStore = create<UpcomingViewState>()(
  persist(
    (set) => ({
      view: 'calendar',
      setView: (view) => set({ view }),
    }),
    { name: 'orangtask-upcoming-view' },
  ),
)
