import { createHash } from 'crypto'
import { textField } from './validate.js'

export function clientKeyError(key: unknown): string | null {
  const bad = textField(key, 'client_key', 120)
  if (bad || !key) return bad
  return (key as string).length < 8 ? 'client_key must be at least 8 characters' : null
}

// the same key always gives the same id so a retry hits the first row
export function idFromKey(kind: string, userId: string, key: string): string {
  const h = createHash('sha256').update(JSON.stringify([kind, userId, key])).digest('hex')
  return `${h.slice(0, 8)}-${h.slice(8, 12)}-8${h.slice(13, 16)}-a${h.slice(17, 20)}-${h.slice(20, 32)}`
}
