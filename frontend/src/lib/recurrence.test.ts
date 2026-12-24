import { expect, test } from 'vitest'
import { describeRecurrence, parseRecurrence, toRrule } from './recurrence'

test('last day of the month survives the picker', () => {
  const rule = 'FREQ=MONTHLY;BYMONTHDAY=-1'
  expect(toRrule(parseRecurrence(rule)!)).toBe(rule)
  expect(describeRecurrence(rule)).toBe('Monthly · Last day')
  expect(parseRecurrence('FREQ=MONTHLY;BYMONTHDAY=-2')).toBeNull()
  expect(parseRecurrence('FREQ=MONTHLY;BYMONTHDAY=0')).toBeNull()
})
