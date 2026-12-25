import { afterEach, beforeEach, expect, test, vi } from 'vitest'
import { refreshQueue } from './refreshQueue'

beforeEach(() => { vi.useFakeTimers() })
afterEach(() => { vi.useRealTimers() })

test('60 events in a row refresh now and once more at the end', () => {
  const seen: string[] = []
  const push = refreshQueue((key) => seen.push(key))
  for (let i = 0; i < 60; i++) push('tasks', 'lists')
  expect(seen).toEqual(['tasks', 'lists'])
  vi.advanceTimersByTime(1000)
  expect(seen).toEqual(['tasks', 'lists', 'tasks', 'lists'])
  vi.advanceTimersByTime(5000)
  expect(seen).toHaveLength(4)
  push('lists')
  expect(seen).toHaveLength(5)
})

test('a series without an end still refreshes every second', () => {
  let runs = 0
  const push = refreshQueue(() => runs++)
  for (let i = 0; i < 50; i++) {
    push('tasks')
    vi.advanceTimersByTime(100)
  }
  expect(runs).toBeGreaterThanOrEqual(5)
  expect(runs).toBeLessThanOrEqual(6)
})
