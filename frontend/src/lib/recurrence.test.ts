import { expect, test } from 'vitest'
import { useWeekStartStore } from '../stores/weekStart'
import { describeRecurrence, firstDayOfWeek, parseRecurrence, toRrule, weekdayOrder } from './recurrence'

test('last day of the month survives the picker', () => {
  const rule = 'FREQ=MONTHLY;BYMONTHDAY=-1'
  expect(toRrule(parseRecurrence(rule)!)).toBe(rule)
  expect(describeRecurrence(rule)).toBe('Monthly · Last day')
  expect(parseRecurrence('FREQ=MONTHLY;BYMONTHDAY=-2')).toBeNull()
  expect(parseRecurrence('FREQ=MONTHLY;BYMONTHDAY=0')).toBeNull()
})

test('the week start setting wins over the locale', () => {
  const { setWeekStart } = useWeekStartStore.getState()
  setWeekStart('monday')
  expect(weekdayOrder()).toEqual([1, 2, 3, 4, 5, 6, 0])
  setWeekStart('sunday')
  expect(weekdayOrder()).toEqual([0, 1, 2, 3, 4, 5, 6])
  setWeekStart('auto')
  expect(firstDayOfWeek()).toBe(0)
})
