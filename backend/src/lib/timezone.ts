const formatters = new Map<string, Intl.DateTimeFormat>()

function formatter(tz: string): Intl.DateTimeFormat {
  let f = formatters.get(tz)
  if (!f) {
    f = new Intl.DateTimeFormat('en-US', {
      timeZone: tz, hourCycle: 'h23', year: 'numeric', month: 'numeric', day: 'numeric',
      hour: 'numeric', minute: 'numeric', second: 'numeric',
    })
    formatters.set(tz, f)
  }
  return f
}

export function validTimezone(tz: unknown): tz is string {
  if (typeof tz !== 'string' || !tz || tz.length > 64) return false
  try {
    new Intl.DateTimeFormat('en-US', { timeZone: tz })
    return true
  } catch {
    return false
  }
}

export const defaultTimezone = () => Intl.DateTimeFormat().resolvedOptions().timeZone || 'UTC'

// local clock time written into the utc fields
export function toWall(date: Date, tz: string): Date {
  const p: Record<string, number> = {}
  for (const { type, value } of formatter(tz).formatToParts(date)) p[type] = Number(value)
  return new Date(Date.UTC(p.year, p.month - 1, p.day, p.hour, p.minute, p.second, date.getUTCMilliseconds()))
}

export function fromWall(wall: Date, tz: string): Date {
  const offset = (d: Date) => toWall(d, tz).getTime() - d.getTime()
  const guess = new Date(wall.getTime() - offset(wall))
  return new Date(wall.getTime() - offset(guess))
}

const HAS_ZONE = /(?:z|[+-]\d{2}:?\d{2})$/i

// dates without an offset mean the users own clock
export function parseInZone(value: string, tz: string): Date | null {
  const raw = value.trim()
  const day = /^(\d{4})-(\d{2})-(\d{2})(?:$|[T ])/.exec(raw)
  // Date turns february 30 into march 2
  if (!day || new Date(Date.UTC(+day[1], +day[2] - 1, +day[3])).getUTCDate() !== +day[3]) return null
  if (/^\d{4}-\d{2}-\d{2}$/.test(raw)) return parseInZone(`${raw}T23:59:00`, tz)
  if (HAS_ZONE.test(raw)) {
    const d = new Date(raw)
    return Number.isNaN(d.getTime()) ? null : d
  }
  const wall = new Date(`${raw.replace(' ', 'T')}Z`)
  return Number.isNaN(wall.getTime()) ? null : fromWall(wall, tz)
}

export function formatInZone(date: Date, tz: string): string {
  const wall = toWall(date, tz)
  const minutes = Math.round((wall.getTime() - date.getTime()) / 60000)
  const pad = (n: number) => String(n).padStart(2, '0')
  const abs = Math.abs(minutes)
  return `${wall.toISOString().slice(0, 19)}${minutes < 0 ? '-' : '+'}${pad(Math.floor(abs / 60))}:${pad(abs % 60)}`
}
