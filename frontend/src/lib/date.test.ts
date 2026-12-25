import { expect, it } from 'vitest'
import { groupByDay } from './date'

it('groups tasks under overdue, today, tomorrow and dates', () => {
  const now = new Date(2026, 11, 30, 15)
  const at = (...d: [number, number, number, number]) => ({ due_date: new Date(...d).toISOString() })
  const groups = groupByDay([
    at(2026, 10, 2, 9), at(2026, 11, 29, 23), at(2026, 11, 30, 9), at(2026, 11, 30, 23),
    at(2026, 11, 31, 0), at(2027, 0, 1, 9), { due_date: null },
  ], now)
  expect(groups.map((g) => [g.key, g.tasks.length])).toEqual([
    ['overdue', 2], ['2026-12-30', 2], ['2026-12-31', 1], ['2027-01-01', 1],
  ])
  expect(groups[3].label).toContain('2027')
})
