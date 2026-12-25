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

// rrule reads interval on every step and stops at 0, else an impossible date blocks for 30 s
function bounded(rule: string, dtstart: Date) {
  const parsed = rrulestr(`RRULE:${rule}`, { dtstart })
  const { interval } = parsed.options
  let reads = 0
  Object.defineProperty(parsed.options, 'interval', { get: () => (++reads > MAX_STEPS * 2 ? 0 : interval) })
  return parsed
}

export function recurrenceError(rule: unknown): string | null {
  if (rule === undefined || rule === null || rule === '') return null
  if (typeof rule !== 'string') return 'recurrence_rule must be a string'
  try {
    rrulestr(`RRULE:${body(rule)}`, { dtstart: new Date() })
    if (!/(^|;)FREQ=(DAILY|WEEKLY|MONTHLY|YEARLY)(;|$)/.test(body(rule))) {
      return 'recurrence_rule needs FREQ=DAILY, WEEKLY, MONTHLY or YEARLY'
    }
    if (/(^|;)INTERVAL=0+(;|$)/.test(body(rule))) return 'recurrence_rule is not a valid RRULE'
    let found = false
    bounded(body(rule).split(';').filter((p) => !/^(UNTIL|INTERVAL)=/.test(p)).join(';'), new Date())
      .all(() => { found = true; return false })
    return found ? null : 'recurrence_rule never matches a date'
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
    const after = anchor > today ? anchor : today
    bounded(endless, anchor).all((date: Date) => {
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
