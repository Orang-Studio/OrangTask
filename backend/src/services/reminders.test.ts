import { describe, expect, mock, test } from 'bun:test'

// runs the routes in this process so pushes can be caught
const url = process.env.TEST_DATABASE_URL
describe.skipIf(!url)('who gets reminders', async () => {
  if (!url) return
  process.env.DATABASE_URL = url
  const pushes: Record<string, string>[] = []
  mock.module('./fcm.js', () => ({
    fcmConfigured: true, sendFcm: async () => {}, saveDeviceToken: async () => {}, removeDeviceToken: async () => {}, deviceTokenCount: async () => 1,
    sendFcmSync: async (user: string, data: Record<string, string>) => { pushes.push({ user, ...data }) },
  }))
  const { default: sql } = await import('../db/client.js')
  const { default: tasks } = await import('../routes/tasks.js')
  const { default: lists } = await import('../routes/lists.js')
  const { sendDueReminders } = await import('./reminders.js')
  const { sendDueSoon } = await import('./notifications.js')

  type Row = Record<string, any>
  const person = async (name: string) => (await sql`
    INSERT INTO users (email, name) VALUES (${`${crypto.randomUUID()}@example.test`}, ${name}) RETURNING *`)[0] as Row
  const list = async (owner: Row, ...members: Row[]) => {
    const [row] = await sql`INSERT INTO lists (owner_id, name) VALUES (${owner.id}, 'l') RETURNING id`
    for (const m of members) await sql`INSERT INTO list_members (list_id, user_id, role) VALUES (${row.id}, ${m.id}, 'editor')`
    return row.id as string
  }
  const call = async (app: typeof tasks, user: Row, path: string, method: string, body?: Row) => {
    const res = await app.request(path, {
      method, headers: { 'Content-Type': 'application/json' }, body: body && JSON.stringify(body),
    }, { internalUser: user })
    expect(res.status).toBeLessThan(300)
    return await res.json() as Row
  }
  const told = async (task: string) => (await sql`
    SELECT user_id, title FROM notifications WHERE metadata->>'task_id' = ${task} AND type IN ('task_reminder', 'task_due_soon')`)
    .map((n) => [n.user_id, n.title])
  const minutes = (n: number) => new Date(Date.now() + n * 60_000).toISOString()
  const pushed = async () => { await Bun.sleep(300); return pushes.splice(0) }

  test('both halves of a split repeat ring', async () => {
    const me = await person('me')
    const l = await list(me)
    const { task } = await call(tasks, me, '/', 'POST', {
      title: 'daily', list_id: l, due_date: minutes(60), remind_at: minutes(30), recurrence_rule: 'FREQ=DAILY',
    })
    await pushed()
    const { task: one, series } = await call(tasks, me, `/${task.id}`, 'PATCH', { scope: 'this', remind_at: minutes(45) })
    const rings = Object.fromEntries((await pushed()).map((p) => [p.task_id, Number(p.remind_at)]))
    expect(rings).toEqual({ [one.id]: Date.parse(one.remind_at), [series.id]: Date.parse(series.remind_at) })
    expect(Date.parse(series.remind_at)).toBeGreaterThan(Date.now() + 20 * 3600_000)
  })

  test('a moved task stops telling the people it left', async () => {
    const [a, b, c] = [await person('A'), await person('B'), await person('C')]
    const shared = await list(a, b, c)
    const own = await list(a)
    const { task } = await call(tasks, b, '/', 'POST', { title: 'old', list_id: shared, remind_at: minutes(60) })
    const sub = (await call(tasks, a, '/', 'POST', { title: 'sub', list_id: shared, parent_id: task.id, remind_at: minutes(60), assignee_ids: [c.id] })).task
    const soon = (await call(tasks, b, '/', 'POST', { title: 'soon', list_id: shared, due_date: minutes(30) })).task
    await pushed()
    for (const t of [task, soon]) await call(tasks, a, `/${t.id}/move`, 'POST', { list_id: own })
    const out = await pushed()
    const got = (id: string, user: Row) => out.filter((p) => p.task_id === id && p.user === user.id).map((p) => [p.title, !!p.remind_at])
    expect(got(task.id, b)).toEqual([['', false]])
    expect(got(task.id, a)).toEqual([['old', true]])
    expect(got(sub.id, c)).toEqual([['', false]])
    expect(got(sub.id, a)).toEqual([['sub', true]])
    for (const t of [task, soon]) await call(tasks, a, `/${t.id}`, 'PATCH', { title: 'private' })
    expect((await pushed()).map((p) => p.user)).toEqual([a.id])
    await sql`UPDATE tasks SET remind_at = now() WHERE id = ${task.id}`
    await sendDueReminders()
    await sendDueSoon()
    await Bun.sleep(500)
    expect(await told(task.id)).toEqual([[a.id, 'private']])
    expect(await told(soon.id)).toEqual([[a.id, 'Task due soon: private']])
  })

  test('a removed member hears nothing, the others still do', async () => {
    const [a, b, c] = [await person('A'), await person('B'), await person('C')]
    const shared = await list(a, b, c)
    const make = async (body: Row) => (await call(tasks, b, '/', 'POST', { title: 't', list_id: shared, ...body })).task
    const mine = await make({ remind_at: minutes(60) })
    const both = await make({ remind_at: minutes(60), assignee_ids: [b.id, c.id] })
    const soon = await make({ due_date: minutes(30), assignee_ids: [c.id] })
    await pushed()
    await call(lists, a, `/${shared}/members/${b.id}`, 'DELETE')
    const out = await pushed()
    expect(out.filter((p) => p.user === b.id).map((p) => [p.task_id, p.remind_at, p.title]).sort())
      .toEqual([[mine.id, '', ''], [both.id, '', '']].sort())
    expect(out.find((p) => p.user === a.id)).toMatchObject({ task_id: mine.id, title: 't' })
    await sql`UPDATE tasks SET remind_at = now() WHERE id IN (${mine.id}, ${both.id})`
    await sendDueReminders()
    await sendDueSoon()
    await Bun.sleep(500)
    expect((await told(mine.id)).map(([u]) => u)).toEqual([a.id])
    expect((await told(both.id)).map(([u]) => u)).toEqual([c.id])
    expect((await told(soon.id)).map(([u]) => u)).toEqual([c.id])
  })

  test('deleting a list, a parent or an account turns off the alarms of others', async () => {
    const { default: account } = await import('../routes/user.js')
    const [a, b, c] = [await person('A'), await person('B'), await person('C')]
    const shared = await list(a, b, c)
    const theirs = await list(b, a)
    const make = async (by: Row, body: Row) => (await call(tasks, by, '/', 'POST', { title: 'secret', remind_at: minutes(60), ...body })).task.id as string
    const parent = await make(a, { list_id: shared, remind_at: undefined })
    const sub = await make(a, { list_id: shared, parent_id: parent, assignee_ids: [b.id, c.id] })
    const gone = await list(a, b)
    const inList = await make(b, { list_id: gone })
    const past = await make(b, { list_id: gone, remind_at: minutes(-60) })
    const mine = await make(a, { list_id: shared, assignee_ids: [c.id] })
    const left = await make(a, { list_id: theirs })
    await pushed()
    const stops = async () => (await pushed()).map((p) => [p.user, p.task_id, p.title, p.remind_at].join()).sort()
    await call(tasks, a, `/${parent}`, 'DELETE')
    expect(await stops()).toEqual([`${b.id},${sub},,`, `${c.id},${sub},,`].sort())
    await call(lists, a, `/${gone}`, 'DELETE')
    const out = await stops()
    expect(out).toEqual([`${b.id},${inList},,`])
    expect(out.join()).not.toContain(past)
    await call(account, a, '/', 'DELETE', { email: a.email })
    const last = await pushed()
    expect(last.filter((p) => p.user === c.id).map((p) => [p.task_id, p.title, p.remind_at])).toEqual([[mine, '', '']])
    // the owner of the other list takes over what a created there
    expect(last.filter((p) => p.user === b.id).map((p) => [p.task_id, p.title, !!p.remind_at])).toEqual([[left, 'secret', true]])
  })
})
