import * as rruleModule from 'rrule'
import { fromWall, toWall } from './timezone.js'

const { rrulestr } = ((rruleModule as { default?: typeof rruleModule }).default ?? rruleModule)

export interface RecurringTask {
  due_date: Date | string | null
  start_date: Date | string | null
  remind_at: Date | string | null
  recurrence_rule: string | null
}

export interface RolledDates {
  due_date: Date | null
  start_date: Date | null
  remind_at: Date | null
  recurrence_rule: string
}

const MAX_STEPS = 20_000

const body = (rule: string) => rule.trim().replace(/^RRULE:/i, '').toUpperCase()

export function recurrenceError(rule: unknown): string | null {
  if (rule === undefined || rule === null || rule === '') return null
  if (typeof rule !== 'string') return 'recurrence_rule must be a string'
  try {
    rrulestr(`RRULE:${body(rule)}`, { dtstart: new Date() })
    return /(^|;)FREQ=(DAILY|WEEKLY|MONTHLY|YEARLY)(;|$)/.test(body(rule))
      ? null
      : 'recurrence_rule needs FREQ=DAILY, WEEKLY, MONTHLY or YEARLY'
  } catch {
    return 'recurrence_rule is not a valid RRULE'
  }
}

// dates of the next occurrence, null once the rule has ended
export function rollForward(task: RecurringTask, tz: string, now = new Date()): RolledDates | null {
  if (!task.recurrence_rule) return null
  const at = (v: Date | string | null) => (v ? toWall(new Date(v), tz) : null)
  const due = at(task.due_date)
  const start = at(task.start_date)
  const remind = at(task.remind_at)

  const today = toWall(now, tz)
  const endOfDay = new Date(today)
  endOfDay.setUTCHours(23, 59, 0, 0)
  const anchor = due ?? start ?? remind ?? endOfDay

  const rule = body(task.recurrence_rule)
  const count = /(?:^|;)COUNT=(\d+)/.exec(rule)
  const endless = rule.split(';').filter((p) => p && !p.startsWith('COUNT=')).join(';')

  let next: Date | null = null
  let passed = 0
  try {
    const parsed = rrulestr(`RRULE:${endless}`, { dtstart: anchor })
    const after = anchor > today ? anchor : today
    parsed.all((date: Date) => {
      if (date <= anchor) return true
      passed++
      if (date > after) {
        next = date
        return false
      }
      return passed < MAX_STEPS
    })
  } catch {
    return null
  }
  if (!next) return null

  let nextRule = task.recurrence_rule
  if (count) {
    const left = Number(count[1]) - passed
    if (left < 1) return null
    nextRule = nextRule.replace(/COUNT=\d+/i, `COUNT=${left}`)
  }

  const shift = (next as Date).getTime() - anchor.getTime()
  const move = (wall: Date | null) => (wall ? fromWall(new Date(wall.getTime() + shift), tz) : null)
  const undated = !due && !start && !remind
  return {
    due_date: undated ? fromWall(next, tz) : move(due),
    start_date: move(start),
    remind_at: move(remind),
    recurrence_rule: nextRule,
  }
}
