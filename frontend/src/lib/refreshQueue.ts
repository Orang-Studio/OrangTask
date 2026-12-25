/** runs right away, then at most once per wait with everything that came in between */
export function refreshQueue(refresh: (key: string) => void, waitMs = 1000) {
  const waiting = new Set<string>()
  let timer: ReturnType<typeof setTimeout> | null = null

  const flush = () => {
    timer = null
    if (waiting.size === 0) return
    const keys = [...waiting]
    waiting.clear()
    timer = setTimeout(flush, waitMs)
    keys.forEach(refresh)
  }

  return (...keys: string[]) => {
    keys.forEach((key) => waiting.add(key))
    if (!timer) flush()
  }
}
