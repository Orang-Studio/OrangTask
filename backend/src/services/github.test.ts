import { afterAll, describe, expect, spyOn, test } from 'bun:test'

// GitHub is faked, the database and valkey are throwaway ones
const url = process.env.TEST_DATABASE_URL
describe.skipIf(!url)('github sync', async () => {
  if (!url) return
  process.env.DATABASE_URL = url
  const { default: sql } = await import('../db/client.js')
  const { default: redis } = await import('./redis.js')
  const { encryptToken, syncGithub } = await import('./github.js')

  let answers: Record<string, unknown> = {}
  const fake = spyOn(globalThis, 'fetch').mockImplementation((async (input: string) => {
    const path = new URL(input).pathname
    return path in answers ? Response.json(answers[path]) : new Response('{}', { status: 403 })
  }) as never)
  const told: string[] = []
  const mine = new Set<string>()
  const ear = redis.duplicate()
  await ear.subscribe('orangtask:events')
  ear.on('message', (_channel, message) => {
    const { userId, payload } = JSON.parse(message)
    if (payload.type === 'list.updated' && mine.has(userId)) told.push(`${userId} ${payload.data.id}`)
  })
  afterAll(() => {
    fake.mockRestore()
    ear.disconnect()
  })

  const person = async () => (await sql`
    INSERT INTO users (email, name) VALUES (${`${crypto.randomUUID()}@example.test`}, 'P') RETURNING id`)[0].id as string
  const issue = (number: number) => ({ number, title: `Issue ${number}`, html_url: 'https://example.test', state: 'open' })
  const titles = async (user: string) =>
    (await sql`SELECT title FROM tasks WHERE created_by = ${user} ORDER BY title`).map((t) => t.title)

  test('tells everyone in the list and keeps tasks when GitHub does not answer', async () => {
    const [me, friend] = [await person(), await person()]
    await sql`INSERT INTO github_connections (user_id, access_token, sync_security) VALUES (${me}, ${encryptToken('x')}, false)`
    mine.add(me).add(friend)
    const all = { '/user/repos': [{ full_name: 'a/b' }], '/repos/a/b/issues': [issue(1), issue(2)] }

    answers = all
    const { list_id } = await syncGithub(me)
    const both = ['a/b#1 Issue 1', 'a/b#2 Issue 2']
    expect(await titles(me)).toEqual(both)

    await sql`INSERT INTO list_members (list_id, user_id, role) VALUES (${list_id}, ${friend}, 'viewer')`
    answers = {}
    await expect(syncGithub(me)).rejects.toThrow('GitHub did not answer')
    answers = { '/user/repos': all['/user/repos'] }
    await syncGithub(me)
    expect(await titles(me)).toEqual(both)

    await Bun.sleep(200)
    told.length = 0
    answers = { ...all, '/repos/a/b/issues': [issue(2)] }
    await syncGithub(me)
    expect(await titles(me)).toEqual(['a/b#2 Issue 2'])
    await Bun.sleep(200)
    expect(told.sort()).toEqual([`${me} ${list_id}`, `${friend} ${list_id}`].sort())
  })
})
