const KEY = 'orangtask-pending-connect'
const MAX_AGE = 30 * 60 * 1000

// local storage since a magic link opens in a new tab
export function savePendingConnect(request: string) {
  localStorage.setItem(KEY, JSON.stringify({ request, at: Date.now() }))
}

export function clearPendingConnect() {
  localStorage.removeItem(KEY)
}

export function takePendingConnect(): string | null {
  try {
    const { request, at } = JSON.parse(localStorage.getItem(KEY) ?? 'null') ?? {}
    if (typeof request !== 'string' || Date.now() - at > MAX_AGE) return null
    return `/connect?request=${encodeURIComponent(request)}`
  } catch {
    return null
  }
}
