import * as chrono from 'chrono-node'
import { cut, spanishDate, spanishPriority, spanishRepeat } from './spanish'

export interface ParsedInput {
  title: string
  due_date: Date | null
  priority: 'none' | 'low' | 'medium' | 'high'
  recurrence_rule: string | null
}

const PRIORITY_WORDS: Record<string, ParsedInput['priority']> = {
  'high priority': 'high',
  'low priority': 'low',
  'medium priority': 'medium',
  urgent: 'high',
  '!high': 'high',
  '!medium': 'medium',
  '!low': 'low',
  p1: 'high',
  p2: 'medium',
  p3: 'low',
}

const DAY_CODES = ['MO', 'TU', 'WE', 'TH', 'FR', 'SA', 'SU']
const DAY = '(?:mon|tues?|wed|thu(?:rs?)?|fri|sat|sun|(?:mon|tues|wednes|thurs|fri|satur|sun)day)'
const EVERY_DAYS = new RegExp(`\\bevery ${DAY}(?:(?:\\s*,\\s*|\\s+and\\s+)(?:every\\s+)?${DAY})*\\b`)

function detectRecurrence(text: string): { rule: string | null; matched: string | null } {
  const lower = text.toLowerCase()

  const patterns: Array<[RegExp, string]> = [
    [/\bevery day\b|\bdaily\b/, 'FREQ=DAILY'],
    [/\bevery week\b|\bweekly\b/, 'FREQ=WEEKLY'],
    [/\b(?:(?:on )?the )?last day of (?:every|each) month\b|\bevery (?:last day of the month|month on the last day)\b/, 'FREQ=MONTHLY;BYMONTHDAY=-1'],
    [/\bevery month\b|\bmonthly\b/, 'FREQ=MONTHLY'],
    [/\bevery year\b|\byearly\b|\bannually\b/, 'FREQ=YEARLY'],
    [/\bweekdays\b|\bevery weekday\b/, 'FREQ=WEEKLY;BYDAY=MO,TU,WE,TH,FR'],
  ]

  for (const [regex, rule] of patterns) {
    const match = lower.match(regex)
    if (match) return { rule, matched: match[0] }
  }
  const days = lower.match(EVERY_DAYS)
  if (!days) return { rule: null, matched: null }
  const named = DAY_CODES.filter((code) => new RegExp(`\\b${code}`, 'i').test(days[0]))
  return { rule: `FREQ=WEEKLY;BYDAY=${named.join(',')}`, matched: days[0] }
}

const MONTH = 'sept|january|february|march|april|may|june|july|august|september|october|november|december'
const MONTHS = `(?:${MONTH}|jan|feb|mar|apr|jun|jul|aug|sep|oct|nov|dec)`
const MAYBE_DATE = new RegExp(`(^|\\s)(sun|mon|wed|sat|second|${MONTH})(?=$|[\\s.,;:!?])`, 'gi')
const DAY_BEFORE = /(?:^|\s)(?:on|by|due|next|this|every|until|before)$/i
const NO_DAY_BEFORE = /(?:^|\s)(?:the|a|an|in|of|from|for|to|full|direct|el|la|al|del|en)$/i
const TIME_AFTER = new RegExp(`^,?\\s+(?:(?:at\\s+)?(?:\\d{1,2}(?::\\d|\\s*[ap]m\\b)|noon|midnight)|(?:morning|afternoon|evening|night)\\b|\\d{1,2}(?:st|nd|rd|th)?\\s+${MONTHS}\\b|${MONTHS}\\s+\\d)`, 'i')
const DAY_AFTER = /^(?:\s*$|[.,;:!?]|\s+(?:at|with)\s)/i
const MONTH_BEFORE = /(?:(?:^|\s)(?:in|by)|\d(?:st|nd|rd|th)?(?:\s+of)?)$/i

function isDate(word: string, before: string, after: string) {
  if (/^second$/i.test(word)) return false
  if (!/^(?:sun|mon|wed|sat)$/i.test(word)) return MONTH_BEFORE.test(before) || /^\s+\d/.test(after)
  return DAY_BEFORE.test(before) || TIME_AFTER.test(after) || (DAY_AFTER.test(after) && !NO_DAY_BEFORE.test(before))
}

// same length as the input so positions stay valid
const hidePlainWords = (text: string) =>
  text.replace(MAYBE_DATE, (all: string, gap: string, word: string, at: number) =>
    isDate(word, text.slice(0, at).trimEnd(), text.slice(at + all.length)) ? all : gap + 'x'.repeat(word.length))

function firstDate(rule: string, clock: Date, now: Date, from: Date): Date {
  const day = from > now ? new Date(from) : new Date(now)
  day.setHours(clock.getHours(), clock.getMinutes(), 0, 0)
  const days = rule.split('BYDAY=')[1]
  const fits = () => {
    if (rule.includes('BYMONTHDAY')) return new Date(day.getFullYear(), day.getMonth(), day.getDate() + 1).getDate() === 1
    return !days || days.includes(DAY_CODES[(day.getDay() + 6) % 7])
  }
  while (day <= now || !fits()) day.setDate(day.getDate() + 1)
  return day
}

/** from is the day a repeat may start on */
export function parseQuickAdd(input: string, now = new Date(), from = now): ParsedInput {
  let title = input
  let priority: ParsedInput['priority'] = 'none'

  for (const [word, level] of Object.entries(PRIORITY_WORDS)) {
    // whole words only, "urgente" starts with "urgent"
    const match = new RegExp(`(^|\\s)${word}(?=$|[\\s.,;:!?])`, 'i').exec(title)
    if (match) {
      priority = level
      title = cut(title, match).trim()
      break
    }
  }
  const spanish = priority === 'none' ? spanishPriority(title) : null
  if (spanish) {
    priority = spanish.level
    title = cut(title, spanish.match).trim()
  }

  let { rule, matched } = detectRecurrence(title)
  if (matched) {
    const idx = title.toLowerCase().indexOf(matched)
    title = (title.slice(0, idx) + title.slice(idx + matched.length)).trim()
  } else {
    const repeat = spanishRepeat(title)
    if (repeat) {
      rule = repeat.rule
      title = cut(title, repeat.match).trim()
    }
  }

  // "3 días" is not "3 d"
  const results = chrono.parse(hidePlainWords(title), now, { forwardDate: true }).filter((r) =>
    !/^\p{L}/u.test(title.slice(r.index + r.text.length)) && !/\p{L}$/u.test(title.slice(0, r.index)) &&
    !/^(?:morning|afternoon|evening|night)$/i.test(r.text))
  let due_date: Date | null = null

  const start = results[0]?.start
  let hasDay = start && (start.isCertain('day') || start.isCertain('weekday') || start.isCertain('month'))
  const found = hasDay ? null : spanishDate(title, now)

  if (found) {
    due_date = found.due
    title = found.title
    hasDay = found.hasDay
  } else if (results.length > 0) {
    const result = results[0]
    due_date = result.start.date()
    if (!start.isCertain('hour')) {
      if (/tonight/i.test(result.text)) due_date.setHours(20, 0, 0, 0)
      else if (!/morning|noon|midday|evening|night/i.test(result.text)) due_date.setHours(23, 59, 0, 0)
    }

    title = (title.slice(0, result.index) + title.slice(result.index + result.text.length)).trim()
  }
  if (rule && !hasDay) due_date = firstDate(rule, due_date ?? new Date(2000, 0, 1, 23, 59), now, from)

  title = title.replace(/\s+(on|at|by|in|every)\s*$/i, '').trim()
  title = title.replace(/\s{2,}/g, ' ').trim()

  return { title, due_date, priority, recurrence_rule: rule }
}
