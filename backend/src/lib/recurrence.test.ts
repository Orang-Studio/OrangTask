import { expect, test } from 'bun:test'
import { firstDue, moveRule, recurrenceError, rollForward } from './recurrence.js'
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

test('very late tasks still repeat', () => {
  expect(next('1990-01-01T09:00', 'FREQ=DAILY;INTERVAL=2', '2026-01-10T12:00')![0]).toBe('2026-01-12T09:00')
  expect(next('1990-01-01T09:00', 'FREQ=WEEKLY;INTERVAL=2;BYDAY=MO,TH', '2026-01-10T12:00')![0]).toBe('2026-01-12T09:00')
  expect(next('1990-01-31T09:00', 'FREQ=MONTHLY', '2026-02-10T12:00')![0]).toBe('2026-03-31T09:00')
})

test('a big count goes on for years', () => {
  expect(next('2022-01-01T09:00', 'FREQ=DAILY;COUNT=3000', '2026-12-25T10:00')).toEqual(['2026-12-26T09:00', 'FREQ=DAILY;COUNT=1180'])
  expect(next('2014-01-06T09:00', 'FREQ=WEEKLY;COUNT=900', '2026-12-25T10:00')).toEqual(['2026-12-28T09:00', 'FREQ=WEEKLY;COUNT=223'])
  expect(next('2014-01-06T09:00', 'FREQ=WEEKLY;INTERVAL=2;BYDAY=MO,TH;COUNT=900', '2026-12-25T10:00')![0]).toBe('2027-01-04T09:00')
})

test('rare dates are found', () => {
  const rare = ';BYDAY=FR;BYMONTHDAY=-1;BYMONTH=12'
  for (const freq of ['DAILY', 'WEEKLY', 'MONTHLY', 'YEARLY']) {
    expect(recurrenceError(`FREQ=${freq}${rare}`, { due_date: parseInZone('2027-01-04T09:00', TZ) }, TZ)).toBeNull()
    expect(next('2027-12-31T09:00', `FREQ=${freq}${rare}`, '2028-01-01T09:00')![0]).toBe('2032-12-31T09:00')
  }
  expect(next('2033-01-01T09:00', `FREQ=DAILY${rare}`, '2033-01-01T10:00')![0]).toBe('2038-12-31T09:00')
})

test('long lists of times stay fast', () => {
  const list = (n: number) => Array.from({ length: n }, (_, i) => i).join()
  const started = performance.now()
  const rule = `FREQ=YEARLY;BYDAY=FR;BYHOUR=${list(24)};BYMINUTE=${list(60)};BYSECOND=${list(60)}`
  expect(recurrenceError(rule, { due_date: parseInZone('2027-12-30T09:00', TZ) }, TZ)).not.toBeNull()
  expect(next('2027-12-30T10:00', rule, '2027-12-30T11:00')).toBeNull()
  expect(performance.now() - started).toBeLessThan(200)
})

test('count and until end the series', () => {
  expect(next('2026-06-05T10:00', 'FREQ=DAILY;COUNT=2', '2026-06-05T09:00')![1]).toBe('FREQ=DAILY;COUNT=1')
  expect(next('2026-06-06T10:00', 'FREQ=DAILY;COUNT=1', '2026-06-06T09:00')).toBeNull()
  expect(next('2026-06-05T10:00', 'FREQ=DAILY;UNTIL=20260605T235959Z', '2026-06-05T09:00')).toBeNull()
  expect(next('2026-06-05T10:00', 'FREQ=DAILY;UNTIL=20260606', '2026-06-05T09:00')![0]).toBe('2026-06-06T10:00')
  expect(next('2026-06-06T10:00', 'FREQ=DAILY;UNTIL=20260606', '2026-06-06T09:00')).toBeNull()
})

test('rejects rules it cannot run', () => {
  expect(recurrenceError('FREQ=YEARLY')).toBeNull()
  expect(recurrenceError('FREQ=SECONDLY')).not.toBeNull()
  expect(recurrenceError('banana')).not.toBeNull()
  expect(recurrenceError('FREQ=DAILY;INTERVAL=0')).not.toBeNull()
})

test('impossible dates end fast instead of blocking the server', () => {
  const on = (due: string) => ({ due_date: parseInZone(due, TZ) })
  const started = performance.now()
  for (const rule of ['FREQ=DAILY;BYMONTH=2;BYMONTHDAY=30', 'FREQ=YEARLY;BYMONTH=2;BYMONTHDAY=30']) {
    expect(recurrenceError(rule)).toBe('recurrence_rule never matches a date')
    expect(next('2027-01-31T10:00', rule, '2027-01-31T11:00')).toBeNull()
  }
  expect(recurrenceError('FREQ=DAILY;INTERVAL=7;BYDAY=MO', on('2027-03-01T00:30'), TZ)).toBeNull()
  expect(recurrenceError('FREQ=DAILY;INTERVAL=7;BYDAY=MO', on('2027-03-02T09:00'), TZ)).not.toBeNull()
  const leap = 'FREQ=YEARLY;INTERVAL=4;BYMONTH=2;BYMONTHDAY=29'
  expect(recurrenceError(leap, on('2027-02-01T09:00'), TZ)).not.toBeNull()
  expect(recurrenceError(leap, on('2028-02-29T09:00'), TZ)).toBeNull()
  for (const freq of ['DAILY', 'WEEKLY', 'MONTHLY', 'YEARLY']) {
    const rule = `FREQ=${freq};BYMONTH=2;BYMONTHDAY=29`
    expect(recurrenceError(rule, on('2028-02-29T09:00'), TZ)).toBeNull()
    expect(next('2028-02-29T09:00', rule, '2028-02-29T10:00')![0]).toBe('2032-02-29T09:00')
  }
  expect(recurrenceError('FREQ=YEARLY;BYMONTH=2;BYMONTHDAY=29')).toBeNull()
  expect(performance.now() - started).toBeLessThan(1500)
  expect(parseInZone('2027-02-30T09:00', TZ)).toBeNull()
})

test('a rule follows its date to another day', () => {
  const move = (rule: string, from: string, to: string, tz = TZ) => moveRule(rule, parseInZone(from, tz)!, parseInZone(to, tz)!, tz)
  // 2027-01-04 is a monday
  expect(move('FREQ=WEEKLY;BYDAY=MO', '2027-01-04T09:00', '2027-01-05T09:00')).toBe('FREQ=WEEKLY;BYDAY=TU')
  expect(move('FREQ=WEEKLY;BYDAY=MO', '2027-01-04T09:00', '2027-01-04T18:00')).toBe('FREQ=WEEKLY;BYDAY=MO')
  expect(move('FREQ=WEEKLY;BYDAY=MO,TH;COUNT=5', '2027-01-04T09:00', '2027-01-05T09:00')).toBe('FREQ=WEEKLY;BYDAY=TU,TH;COUNT=5')
  expect(move('FREQ=WEEKLY;BYDAY=MO,TH', '2027-01-04T09:00', '2027-01-07T09:00')).toBe('FREQ=WEEKLY;BYDAY=MO,TH')
  expect(move('RRULE:FREQ=WEEKLY;INTERVAL=2', '2027-01-04T09:00', '2027-01-05T09:00')).toBe('RRULE:FREQ=WEEKLY;INTERVAL=2')
  expect(move('FREQ=MONTHLY;BYMONTHDAY=15', '2027-01-15T09:00', '2027-01-20T09:00')).toBe('FREQ=MONTHLY;BYMONTHDAY=20')
  expect(move('FREQ=MONTHLY;BYMONTHDAY=-1', '2027-01-31T09:00', '2027-02-05T09:00')).toBe('FREQ=MONTHLY;BYMONTHDAY=5')
  expect(move('FREQ=MONTHLY;BYMONTHDAY=-1', '2027-01-31T09:00', '2027-02-28T09:00')).toBe('FREQ=MONTHLY;BYMONTHDAY=-1')
  expect(move('FREQ=MONTHLY;BYDAY=1MO', '2027-01-04T09:00', '2027-01-12T09:00')).toBe('FREQ=MONTHLY;BYDAY=2TU')
  expect(move('FREQ=MONTHLY;BYDAY=MO;BYSETPOS=-1', '2027-01-25T09:00', '2027-01-29T09:00')).toBe('FREQ=MONTHLY;BYDAY=FR;BYSETPOS=-1')
  expect(move('FREQ=YEARLY;BYMONTH=1;BYMONTHDAY=4', '2027-01-04T09:00', '2027-02-06T09:00')).toBe('FREQ=YEARLY;BYMONTH=2;BYMONTHDAY=6')
  // still monday in new york while utc says tuesday
  expect(move('FREQ=WEEKLY;BYDAY=MO', '2027-01-04T09:00', '2027-01-04T23:30', 'America/New_York')).toBe('FREQ=WEEKLY;BYDAY=MO')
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

test('a repeat without a date gets its first one', () => {
  const first = (rule: string, now = '2026-09-23T10:00') => formatInZone(firstDue(rule, TZ, parseInZone(now, TZ)!)!, TZ).slice(0, 16)
  expect(first('FREQ=WEEKLY;BYDAY=MO')).toBe('2026-09-28T23:59')
  expect(first('FREQ=WEEKLY;BYDAY=WE')).toBe('2026-09-23T23:59')
  expect(first('FREQ=WEEKLY;INTERVAL=2;BYDAY=MO')).toBe('2026-09-28T23:59')
  expect(first('FREQ=DAILY')).toBe('2026-09-23T23:59')
  expect(first('FREQ=MONTHLY')).toBe('2026-09-23T23:59')
  expect(first('FREQ=MONTHLY;BYMONTHDAY=-1')).toBe('2026-09-30T23:59')
  expect(first('FREQ=YEARLY;INTERVAL=4;BYMONTH=2;BYMONTHDAY=29')).toBe('2028-02-29T23:59')
})
