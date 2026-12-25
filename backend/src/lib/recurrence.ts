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

// enough for the rarest date, like a monday 29 February
const MAX_STEPS: Record<string, number> = { DAILY: 1500, WEEKLY: 500, MONTHLY: 500, YEARLY: 100 }
const MAX_DATES = 40_000
const MAX_TIMES = 100
const DAY = 86_400_000
const WEEKDAYS = ['MO', 'TU', 'WE', 'TH', 'FR', 'SA', 'SU']

const body = (rule: string) => rule.trim().replace(/^RRULE:/i, '').toUpperCase()

const dayOf = (date: Date) => Math.floor(date.getTime() / DAY)

// the same dates searched a year at a time, far faster than day by day
function byYear(rule: string, dtstart: Date): { rule: string; fits: (date: Date) => boolean } {
  const parts = new Map(rule.split(';').filter(Boolean).map((p) => p.split('=') as [string, string]))
  const freq = parts.get('FREQ')
  if ((freq !== 'DAILY' && freq !== 'WEEKLY') || parts.has('BYSETPOS')) return { rule, fits: () => true }
  const every = Number(parts.get('INTERVAL') ?? 1)
  const weekStart = Math.max(0, WEEKDAYS.indexOf(parts.get('WKST') ?? 'MO'))
  const period = (date: Date) => (freq === 'DAILY' ? dayOf(date) : Math.floor((dayOf(date) + 3 - weekStart) / 7))
  const own = freq === 'WEEKLY' && !['BYMONTHDAY', 'BYYEARDAY', 'BYWEEKNO', 'BYEASTER'].some((k) => parts.has(k))
  const days = parts.get('BYDAY')?.replace(/[+-]?\d+/g, '')
  parts.set('BYDAY', days ?? (own ? WEEKDAYS[(dayOf(dtstart) + 3) % 7] : WEEKDAYS.join()))
  parts.set('FREQ', 'YEARLY')
  parts.delete('INTERVAL')
  const first = period(dtstart)
  return { rule: [...parts].map((p) => p.join('=')).join(';'), fits: (date) => (period(date) - first) % every === 0 }
}

// calls visit for each date until it returns false, an impossible rule just ends
function walk(raw: string, dtstart: Date, visit: (date: Date) => boolean) {
  const times = ['HOUR', 'MINUTE', 'SECOND'].reduce((n, unit) => n * (new RegExp(`BY${unit}=([^;]*)`).exec(raw)?.[1].split(',').length ?? 1), 1)
  if (times > MAX_TIMES) throw new Error('too many times a day')
  const { rule, fits } = byYear(raw, dtstart)
  // a bare end date counts through the end of that day
  const parsed = rrulestr(`RRULE:${rule.replace(/(UNTIL=\d{8})(?=;|$)/, '$1T235959Z')}`, { dtstart })
  const { interval } = parsed.options
  const steps = MAX_STEPS[/FREQ=(\w+)/.exec(rule)?.[1] ?? ''] ?? 0
  let reads = 0
  // rrule reads interval on every step and stops at 0
  Object.defineProperty(parsed.options, 'interval', { get: () => (++reads > steps * 2 ? 0 : interval) })
  let dates = 0
  parsed.all((date: Date) => ++dates <= MAX_DATES && (!fits(date) || visit(date)))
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
    walk(body(rule).split(';').filter((p) => !/^(UNTIL|COUNT)=/.test(p)).join(';'), anchor, () => { found = true; return false })
    return found ? null : 'recurrence_rule never matches a date'
  } catch {
    return 'recurrence_rule is not a valid RRULE'
  }
}

/** the first date of a repeat that was made without one */
export function firstDue(raw: string, tz: string, now = new Date()): Date | null {
  const rule = body(raw).split(';').filter((p) => !p.startsWith('INTERVAL=')).join(';')
  let first: Date | null = null
  try {
    walk(rule, anchorOf({}, tz, toWall(now, tz)), (date) => { first = date; return false })
  } catch {
    return null
  }
  return first && fromWall(first, tz)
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
    walk(endless, anchor, (date) => {
      if (date <= anchor) return true
      passed++
      if (date > after) {
        next = date
        return false
      }
      return true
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

const DATE_FIELDS = ['due_date', 'start_date', 'remind_at'] as const

// the date a rule counts from
export const anchorField = (task: Record<string, any>) => DATE_FIELDS.find((k) => task[k])

// moves dates by days on the local clock so 09:00 stays 09:00
export function shiftDates(task: Record<string, any>, ms: number, tz: string): Record<string, Date | null> {
  return Object.fromEntries(DATE_FIELDS.map((k) =>
    [k, task[k] ? fromWall(new Date(toWall(new Date(task[k]), tz).getTime() + ms), tz) : null]))
}

// how far apart two dates are on the local clock
export const wallGap = (from: Date | string, to: Date | string, tz: string) =>
  toWall(new Date(to), tz).getTime() - toWall(new Date(from), tz).getTime()

// swaps the old day in a rule for the new one, monday to tuesday or day 15 to 20
export function moveRule(raw: string, fromDate: Date | string, toDate: Date | string, tz: string): string {
  const [from, to] = [toWall(new Date(fromDate), tz), toWall(new Date(toDate), tz)]
  if (dayOf(from) === dayOf(to)) return raw
  const parts = new Map(body(raw).split(';').filter(Boolean).map((p) => p.split('=') as [string, string]))
  const set = (rule: string, key: string, value: string | number) =>
    rule.replace(new RegExp(`(^|[;:])${key}=[^;]*`, 'i'), `$1${key}=${value}`)
  const swap = (key: string, old: string, now: string) => {
    const list = parts.get(key)!.split(',')
    if (list.includes(now)) return raw
    return set(raw, key, list.length === 1 ? now : [...new Set(list.map((v) => (v === old ? now : v)))].join())
  }
  const monthEnd = (d: Date) => new Date(Date.UTC(d.getUTCFullYear(), d.getUTCMonth() + 1, 0)).getUTCDate()
  const weekday = (d: Date) => WEEKDAYS[(dayOf(d) + 3) % 7]
  const freq = parts.get('FREQ')
  const days = parts.get('BYDAY')
  const dates = parts.get('BYMONTHDAY')

  if (days && dates) return raw
  if (days && !/\d/.test(days) && !parts.has('BYSETPOS')) return swap('BYDAY', weekday(from), weekday(to))
  if (days && freq === 'MONTHLY') {
    const one = /^([+-]?\d+)?([A-Z]{2})$/.exec(days)
    if (!one) return raw
    const nth = Math.ceil(to.getUTCDate() / 7)
    const isLast = to.getUTCDate() + 7 > monthEnd(to)
    const place = nth > 4 || (isLast && Number(one[1] ?? parts.get('BYSETPOS')) < 0) ? -1 : nth
    return one[1] ? set(raw, 'BYDAY', `${place}${weekday(to)}`) : set(set(raw, 'BYDAY', weekday(to)), 'BYSETPOS', place)
  }
  if (dates) {
    const wasLast = dates.split(',').includes('-1') && from.getUTCDate() === monthEnd(from)
    const moved = wasLast && to.getUTCDate() === monthEnd(to)
      ? raw
      : swap('BYMONTHDAY', wasLast ? '-1' : String(from.getUTCDate()), String(to.getUTCDate()))
    return /^\d+$/.test(parts.get('BYMONTH') ?? '') ? set(moved, 'BYMONTH', to.getUTCMonth() + 1) : moved
  }
  return raw
}
