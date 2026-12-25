import { Context, Next } from 'hono'
import { ipKey } from '../lib/ipKey.js'
import redis from '../services/redis.js'

interface RateLimitOptions {
  windowMs: number
  max: number
  keyPrefix?: string
  key?: (c: Context) => string
}

export function clientIp(c: Context): string {
  const real = c.req.header('x-real-ip')?.trim()
  if (real) return ipKey(real)

  const forwarded = c.req.header('x-forwarded-for')
  if (forwarded) {
    const hops = forwarded.split(',').map((h) => h.trim()).filter(Boolean)
    if (hops.length > 0) return ipKey(hops[hops.length - 1])
  }

  return 'unknown'
}

const INCR_WITH_TTL = `
local c = redis.call('INCRBY', KEYS[1], ARGV[2] or 1)
if redis.call('TTL', KEYS[1]) < 0 then
  redis.call('EXPIRE', KEYS[1], ARGV[1])
end
return c
`

// for work that costs more than one request, open when redis is down
export async function withinBudget(key: string, cost: number, max: number, windowSec: number): Promise<boolean> {
  try {
    return (await redis.eval(INCR_WITH_TTL, 1, key, String(windowSec), String(cost)) as number) <= max
  } catch (err) {
    console.error('Rate limiter unavailable, allowing work:', err)
    return true
  }
}

export function rateLimit({ windowMs, max, keyPrefix = 'rl', key: keyOf = clientIp }: RateLimitOptions) {
  const windowSec = Math.max(1, Math.floor(windowMs / 1000))

  return async (c: Context, next: Next) => {
    const key = `${keyPrefix}:${keyOf(c)}`

    let count: number
    try {
      count = (await redis.eval(INCR_WITH_TTL, 1, key, String(windowSec))) as number
    } catch (err) {

      console.error('Rate limiter unavailable, allowing request:', err)
      return next()
    }

    if (count > max) {
      c.header('Retry-After', String(windowSec))
      return c.json({ error: 'Too many requests' }, 429)
    }

    await next()
  }
}