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

// enough to reach the next 29 February in each frequency
const MAX_STEPS: Record<string, number> = { DAILY: 1500, WEEKLY: 500, MONTHLY: 500, YEARLY: 100 }
const MAX_DATES = 5000
const DAY = 86_400_000

const body = (rule: string) => rule.trim().replace(/^RRULE:/i, '').toUpperCase()

// rrule reads interval on every step and stops at 0, else an impossible date blocks for 30 s
function bounded(rule: string, dtstart: Date) {
  // a bare end date counts through the end of that day
  const parsed = rrulestr(`RRULE:${rule.replace(/(UNTIL=\d{8})(?=;|$)/, '$1T235959Z')}`, { dtstart })
  const { interval } = parsed.options
  const steps = MAX_STEPS[/FREQ=(\w+)/.exec(rule)?.[1] ?? ''] ?? 0
  let reads = 0
  Object.defineProperty(parsed.options, 'interval', { get: () => (++reads > steps * 2 ? 0 : interval) })
  return parsed
}

type Dates = Partial<Omit<RecurringTask, 'recurrence_rule'>>

function anchorOf(task: Dates, tz: string, today: Date): Date {
  const first = task.due_date || task.start_date || task.remind_at
  if (first) return toWall(new Date(first), tz)
  const endOfDay = new Date(today)
  endOfDay.setUTCHours(23, 59, 0, 0)
  return endOfDay
}

export function recurrenceError(rule: unknown, task: Dates = {}, tz = 'UTC'): string | null {
  if (rule === undefined || rule === null || rule === '') return null
  if (typeof rule !== 'string') return 'recurrence_rule must be a string'
  try {
    const anchor = anchorOf(task, tz, toWall(new Date(), tz))
    rrulestr(`RRULE:${body(rule)}`, { dtstart: anchor })
    if (!/(^|;)FREQ=(DAILY|WEEKLY|MONTHLY|YEARLY)(;|$)/.test(body(rule))) {
      return 'recurrence_rule needs FREQ=DAILY, WEEKLY, MONTHLY or YEARLY'
    }
    if (/(^|;)INTERVAL=0+(;|$)/.test(body(rule))) return 'recurrence_rule is not a valid RRULE'
    let found = false
    bounded(body(rule).split(';').filter((p) => !p.startsWith('UNTIL=')).join(';'), anchor)
      .all(() => { found = true; return false })
    return found ? null : 'recurrence_rule never matches a date'
  } catch {
    return 'recurrence_rule is not a valid RRULE'
  }
}

// skips whole intervals of a late daily or weekly task so few steps are left
function closeTo(today: Date, anchor: Date, rule: string): Date {
  const days = { DAILY: 1, WEEKLY: 7 }[/FREQ=(\w+)/.exec(rule)?.[1] ?? '']
  if (!days || anchor >= today) return anchor
  const step = days * Number(/INTERVAL=(\d+)/.exec(rule)?.[1] ?? 1) * DAY
  return new Date(anchor.getTime() + Math.floor((today.getTime() - anchor.getTime()) / step) * step)
}

// dates of the next occurrence, null once the rule has ended
export function rollForward(task: RecurringTask, tz: string, now = new Date()): RolledDates | null {
  if (!task.recurrence_rule) return null
  const at = (v: Date | string | null) => (v ? toWall(new Date(v), tz) : null)
  const due = at(task.due_date)
  const start = at(task.start_date)
  const remind = at(task.remind_at)

  const today = toWall(now, tz)
  const anchor = anchorOf(task, tz, today)

  const rule = body(task.recurrence_rule)
  const count = /(?:^|;)COUNT=(\d+)/.exec(rule)
  const endless = rule.split(';').filter((p) => p && !p.startsWith('COUNT=')).join(';')

  let next: Date | null = null
  let passed = 0
  try {
    const after = anchor > today ? anchor : today
    bounded(endless, count ? anchor : closeTo(today, anchor, endless)).all((date: Date) => {
      if (date <= anchor) return true
      passed++
      if (date > after) {
        next = date
        return false
      }
      return passed < MAX_DATES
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
