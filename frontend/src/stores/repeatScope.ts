import { create } from 'zustand'

export type RepeatScope = 'this' | 'later'

interface RepeatScopeState {
  ask: ((scope: RepeatScope | null) => void) | null
  answer: (scope: RepeatScope | null) => void
}

// lives outside the editor, closing it also saves
export const useRepeatScopeStore = create<RepeatScopeState>((set, get) => ({
  ask: null,
  answer: (scope) => {
    const ask = get().ask
    set({ ask: null })
    ask?.(scope)
  },
}))

export const askRepeatScope = () =>
  new Promise<RepeatScope | null>((resolve) => {
    useRepeatScopeStore.getState().answer(null)
    useRepeatScopeStore.setState({ ask: resolve })
  })
