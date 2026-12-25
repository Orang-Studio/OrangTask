import { expect, test } from 'vitest'
import { percentDone } from './percentDone'

test('the percentage never claims too much', () => {
  expect(percentDone({ task_count: 9 })).toBe(0)
  expect(percentDone({ task_count: 1, done_count: 2 })).toBe(66)
  expect(percentDone({ task_count: 500, done_count: 1 })).toBe(1)
  expect(percentDone({ task_count: 1, done_count: 999 })).toBe(99)
  expect(percentDone({ task_count: 0, done_count: 4 })).toBe(100)
})
