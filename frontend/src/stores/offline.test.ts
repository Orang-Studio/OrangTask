import { expect, it, vi } from 'vitest'

it('sends each change once, drops refused ones and keeps the rest', async () => {
  const store = new Map<string, string>()
  vi.stubGlobal('localStorage', {
    getItem: (key: string) => store.get(key) ?? null,
    setItem: (key: string, value: string) => store.set(key, value),
    removeItem: (key: string) => store.delete(key),
  })
  const sent: string[] = []
  vi.stubGlobal('fetch', async (url: string) => {
    sent.push(url)
    if (url.includes('offline')) throw new TypeError('Failed to fetch')
    return new Response('{}', { status: url.includes('gone') ? 404 : 200, headers: { 'content-type': 'application/json' } })
  })
  const { useOfflineStore } = await import('./offline')
  for (const id of ['ok', 'gone', 'offline']) {
    useOfflineStore.getState().enqueue({ type: 'delete', path: `/tasks/${id}`, method: 'DELETE' })
  }
  await Promise.all([useOfflineStore.getState().flush(), useOfflineStore.getState().flush()])
  expect(sent).toEqual(['/api/tasks/ok', '/api/tasks/gone', '/api/tasks/offline'])
  expect(useOfflineStore.getState().queue.map((a) => a.path)).toEqual(['/tasks/offline'])
})
