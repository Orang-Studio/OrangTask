import { t, type MessageKey } from './i18n'

export function pageLocale() {
  return typeof document !== 'undefined' && document.documentElement.lang ? document.documentElement.lang : 'en-US'
}

export function dayKey(d: Date) {
  return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`
}

export interface DayGroup<T> {
  key: string
  label: string
  tasks: T[]
}

// overdue first, then one group per day, tasks come sorted by due date
export function groupByDay<T extends { due_date?: string | null }>(tasks: T[], now = new Date()): DayGroup<T>[] {
  const today = dayKey(now)
  const tomorrow = dayKey(new Date(now.getFullYear(), now.getMonth(), now.getDate() + 1))
  const groups: DayGroup<T>[] = []
  for (const task of tasks) {
    if (!task.due_date) continue
    const date = new Date(task.due_date)
    const day = dayKey(date)
    const key = day < today ? 'overdue' : day
    let group = groups[groups.length - 1]
    if (group?.key !== key) {
      const label = key === 'overdue' ? t('overdue.title' as MessageKey)
        : key === today ? t('date.today' as MessageKey)
        : key === tomorrow ? t('date.tomorrow' as MessageKey)
        : date.toLocaleDateString(pageLocale(), {
            weekday: 'long', month: 'long', day: 'numeric',
            year: date.getFullYear() === now.getFullYear() ? undefined : 'numeric',
          })
      groups.push(group = { key, label, tasks: [] })
    }
    group.tasks.push(task)
  }
  return groups
}

export function formatDueDate(dateStr: string | null | undefined): string {
  if (!dateStr) return ''
  const locale = pageLocale()
  const date = new Date(dateStr)
  const now = new Date()
  const today = new Date(now.getFullYear(), now.getMonth(), now.getDate())
  const target = new Date(date.getFullYear(), date.getMonth(), date.getDate())
  const diffDays = Math.round((target.getTime() - today.getTime()) / 86400000)

  const hasTime = date.getHours() !== 0 || date.getMinutes() !== 0
  const timeStr = hasTime
    ? date.toLocaleTimeString(locale, { hour: 'numeric', minute: '2-digit' })
    : ''

  let dayStr: string
  if (diffDays === 0) dayStr = t('date.today' as MessageKey)
  else if (diffDays === 1) dayStr = t('date.tomorrow' as MessageKey)
  else if (diffDays === -1) dayStr = t('date.yesterday' as MessageKey)
  else if (diffDays > 1 && diffDays < 7) dayStr = date.toLocaleDateString(locale, { weekday: 'short' })
  else dayStr = date.toLocaleDateString(locale, { month: 'short', day: 'numeric' })

  return timeStr ? `${dayStr}, ${timeStr}` : dayStr
}

export function isOverdue(dateStr: string | null | undefined): boolean {
  if (!dateStr) return false
  return new Date(dateStr).getTime() < Date.now()
}

export function isToday(dateStr: string | null | undefined): boolean {
  if (!dateStr) return false
  const d = new Date(dateStr)
  const now = new Date()
  return d.getDate() === now.getDate() && d.getMonth() === now.getMonth() && d.getFullYear() === now.getFullYear()
}

export function toDateTimeLocal(dateStr: string | null | undefined): string {
  if (!dateStr) return ''
  const d = new Date(dateStr)
  const off = d.getTimezoneOffset()
  const local = new Date(d.getTime() - off * 60000)
  return local.toISOString().slice(0, 16)
}
