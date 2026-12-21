import { expect, test } from 'bun:test'
import { recurrenceError, rollForward } from './recurrence.js'
import { formatInZone, parseInZone } from './timezone.js'

const TZ = 'Europe/Vilnius'
const next = (due: string, rule: string, now: string) => {
  const r = rollForward({ due_date: parseInZone(due, TZ), start_date: null, remind_at: null, recurrence_rule: rule }, TZ, parseInZone(now, TZ)!)
  return r && [formatInZone(r.due_date!, TZ).slice(0, 16), r.recurrence_rule]
}

test('keeps the clock time when the clocks change', () => {
  expect(next('2026-03-28T09:00', 'FREQ=DAILY', '2026-03-28T08:00')).toEqual(['2026-03-29T09:00', 'FREQ=DAILY'])
})

test('late tasks jump to the next future date', () => {
  expect(next('2026-01-01T09:00', 'FREQ=DAILY', '2026-01-10T12:00')![0]).toBe('2026-01-11T09:00')
  expect(next('2026-01-01T09:00', 'FREQ=DAILY', '2026-01-10T08:00')![0]).toBe('2026-01-10T09:00')
})

test('yearly and monthly rules', () => {
  expect(next('2026-06-05T10:00', 'FREQ=YEARLY', '2026-06-05T11:00')![0]).toBe('2027-06-05T10:00')
  expect(next('2026-06-15T10:00', 'FREQ=MONTHLY;BYMONTHDAY=15', '2026-06-01T11:00')![0]).toBe('2026-07-15T10:00')
})

test('count and until end the series', () => {
  expect(next('2026-06-05T10:00', 'FREQ=DAILY;COUNT=2', '2026-06-05T09:00')![1]).toBe('FREQ=DAILY;COUNT=1')
  expect(next('2026-06-06T10:00', 'FREQ=DAILY;COUNT=1', '2026-06-06T09:00')).toBeNull()
  expect(next('2026-06-05T10:00', 'FREQ=DAILY;UNTIL=20260605T235959Z', '2026-06-05T09:00')).toBeNull()
})

test('rejects rules it cannot run', () => {
  expect(recurrenceError('FREQ=YEARLY')).toBeNull()
  expect(recurrenceError('FREQ=SECONDLY')).not.toBeNull()
  expect(recurrenceError('banana')).not.toBeNull()
})
