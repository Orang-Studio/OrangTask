import { create } from 'zustand'
import { persist } from 'zustand/middleware'

export type WeekStart = 'auto' | 'monday' | 'sunday'

interface WeekStartState {
  weekStart: WeekStart
  setWeekStart: (v: WeekStart) => void
}

export const useWeekStartStore = create<WeekStartState>()(
  persist(
    (set) => ({
      weekStart: 'auto',
      setWeekStart: (weekStart) => set({ weekStart }),
    }),
    { name: 'orangtask-week-start' },
  ),
)
