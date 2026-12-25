import { expect, test } from 'bun:test'
import { recurrenceError, rollForward } from './recurrence.js'
import { formatInZone, parseHumanDate, parseInZone } from './timezone.js'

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
  expect(next('2027-01-31T10:00', 'FREQ=MONTHLY;BYMONTHDAY=-1', '2027-01-31T11:00')![0]).toBe('2027-02-28T10:00')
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
  expect(recurrenceError('FREQ=DAILY;INTERVAL=0')).not.toBeNull()
})

test('impossible dates end fast instead of blocking the server', () => {
  const started = performance.now()
  for (const rule of ['FREQ=DAILY;BYMONTH=2;BYMONTHDAY=30', 'FREQ=YEARLY;BYMONTH=2;BYMONTHDAY=30']) {
    expect(recurrenceError(rule)).toBe('recurrence_rule never matches a date')
    expect(next('2027-01-31T10:00', rule, '2027-01-31T11:00')).toBeNull()
  }
  expect(recurrenceError('FREQ=DAILY;INTERVAL=7;BYDAY=MO')).toBeNull()
  expect(recurrenceError('FREQ=YEARLY;BYMONTH=2;BYMONTHDAY=29')).toBeNull()
  expect(performance.now() - started).toBeLessThan(5000)
  expect(parseInZone('2027-02-30T09:00', TZ)).toBeNull()
})

test('spoken dates use the users clock', () => {
  const at = (text: string, tz: string) => parseHumanDate(text, tz, new Date('2027-03-27T20:00:00Z'))?.toISOString()
  expect(at('tomorrow at 3pm', 'America/Argentina/Buenos_Aires')).toBe('2027-03-28T18:00:00.000Z')
  // clocks change that night
  expect(at('tomorrow at 3pm', TZ)).toBe('2027-03-28T12:00:00.000Z')
  expect(at('in 2 hours', TZ)).toBe('2027-03-27T22:00:00.000Z')
  expect(at('2027-04-01T09:00', TZ)).toBe('2027-04-01T06:00:00.000Z')
  expect(at('2027-04-01T09:00:00-03:00', TZ)).toBe('2027-04-01T12:00:00.000Z')
  expect(at('someday', TZ)).toBeUndefined()
})
