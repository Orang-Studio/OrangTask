import { describe, expect, test } from 'bun:test'
import { BASE, demo, type Json } from './testServer.js'

const suite = BASE ? describe : describe.skip

suite('inbox', () => {
  test('a task without a list stays out of the users lists', async () => {
    const { api } = await demo()
    const due = new Date().toISOString()
    const { status, data } = await api('/tasks', 'POST', { title: 'loose', due_date: due })
    expect(status).toBe(201)
    const { data: all } = await api('/lists?inbox=1')
    const inbox = all.lists.find((l: Json) => l.is_inbox)
    expect(data.task.list_id).toBe(inbox.id)
    expect(all.lists.filter((l: Json) => l.is_inbox)).toHaveLength(1)
    const { data: today } = await api('/tasks?smart=today')
    expect(today.tasks.some((t: Json) => t.title === 'loose')).toBe(true)
    expect((await api(`/lists/${inbox.id}`, 'DELETE')).status).toBe(400)
    expect((await api(`/lists/${inbox.id}`, 'PATCH', { name: 'x' })).status).toBe(400)
  })

  test('lists keep a new order', async () => {
    const { api } = await demo()
    const ids = (await api('/lists?inbox=1')).data.lists.filter((l: Json) => !l.is_inbox).map((l: Json) => l.id).reverse()
    await api('/lists/reorder', 'PATCH', { items: ids.map((id: string, position: number) => ({ id, position })) })
    const after = (await api('/lists?inbox=1')).data.lists.filter((l: Json) => !l.is_inbox).map((l: Json) => l.id)
    expect(after).toEqual(ids)
  })
})

suite('ids', () => {
  test('a cut off id is not found', async () => {
    const { api } = await demo()
    expect((await api('/tasks/eea24838/complete', 'POST')).status).toBe(404)
    expect((await api('/tasks/eea24838')).status).toBe(404)
    expect((await api('/lists/eea24838', 'PATCH', { name: 'x' })).status).toBe(404)
    expect((await api('/tasks?listId=eea24838')).status).toBe(404)
  })

  test('a zero byte is refused', async () => {
    const { api } = await demo()
    expect((await api('/tasks/%00/complete', 'POST')).status).toBe(400)
    expect((await api('/tasks', 'POST', { title: 'a\u0000b' })).status).toBe(400)
  })
})

suite('task colour', () => {
  test('stays when an older app sends an edit without it', async () => {
    const { api } = await demo()
    const { data } = await api('/tasks', 'POST', { title: 'red', color: '#ef4444' })
    const edit = async (body: Json) => (await api(`/tasks/${data.task.id}`, 'PATCH', body)).data.task.color
    expect(await edit({ title: 'still red', priority: 'high' })).toBe('#ef4444')
    expect(await edit({ color: '#22c55e' })).toBe('#22c55e')
    expect(await edit({ color: null })).toBeNull()
    expect((await api('/tasks', 'POST', { title: 'plain' })).data.task.color).toBeNull()
    expect((await api(`/tasks/${data.task.id}`, 'PATCH', { color: 'x'.repeat(40) })).status).toBe(400)
  })
})

suite('app PIN', () => {
  test('its version changes with every new PIN', async () => {
    const { api } = await demo()
    const version = async () => (await api('/auth/me')).data.user.pin_version
    expect(await version()).toBeNull()
    const first = (await api('/user/pin', 'POST', { pin: '1234' })).data.pin_version
    expect(first).toHaveLength(16)
    expect(await version()).toBe(first)
    expect((await api('/auth/pin/verify', 'POST', { pin: '1234' })).data.pin_version).toBe(first)
    const second = (await api('/user/pin', 'POST', { pin: '1234' })).data.pin_version
    expect(second).not.toBe(first)
    await api('/user/pin', 'DELETE')
    expect(await version()).toBeNull()
  })

  test('a browser opened with the old PIN locks when the PIN changes', async () => {
    const { api, token } = await demo()
    await api('/user/pin', 'POST', { pin: '1234' })
    const web = (path: string, cookie = '', body?: Json) => fetch(`${BASE}/api${path}`, {
      method: body ? 'POST' : 'GET', body: body && JSON.stringify(body),
      headers: { 'Content-Type': 'application/json', Cookie: `session=${token}; ${cookie}` },
    })
    const cookie = (await web('/auth/pin/verify', '', { pin: '1234' })).headers.get('set-cookie')!.split(';')[0]
    const locked = async () => ((await (await web('/auth/me', cookie)).json()) as Json).requires_pin
    expect(await locked()).toBe(false)
    await api('/user/pin', 'POST', { pin: '5678' })
    expect(await locked()).toBe(true)
  })

  test('guessing stops after 30 tries for this account only', async () => {
    const [a, b] = [await demo(), await demo()]
    for (const { api } of [a, b]) await api('/user/pin', 'POST', { pin: '1234' })
    for (let i = 0; i < 30; i++) expect((await a.api('/auth/pin/verify', 'POST', { pin: '0000' })).status).toBe(401)
    expect((await a.api('/auth/pin/verify', 'POST', { pin: '1234' })).status).toBe(429)
    expect((await b.api('/auth/pin/verify', 'POST', { pin: '1234' })).status).toBe(200)
  })
})

suite('client keys', () => {
  test('a repeated create returns the first row', async () => {
    const [a, b] = [await demo(), await demo()]
    for (const [path, body, kind] of [
      ['/tasks', { title: 'once' }, 'task'], ['/lists', { name: 'once', icon: 'list' }, 'list'], ['/scratchpads', { title: 'once' }, 'scratchpad'],
    ] as const) {
      const send = (api: typeof a.api, extra = {}) => api(path, 'POST', { ...body, client_key: 'same-key-1', ...extra })
      const [one, two] = await Promise.all([send(a.api), send(a.api)])
      expect([one.status, two.status].sort()).toEqual([200, 201])
      expect(one.data[kind].id).toBe(two.data[kind].id)
      expect((await send(a.api, { title: 'other', name: 'other' })).status).toBe(409)
      const theirs = await send(b.api)
      expect(theirs.status).toBe(201)
      expect(theirs.data[kind].id).not.toBe(one.data[kind].id)
    }
    expect((await a.api('/tasks', 'POST', { title: 'x', client_key: 'short' })).status).toBe(400)
  })
})

suite('moving', () => {
  test('a task takes its subtasks to the new list', async () => {
    const { api } = await demo()
    const list = async (name: string) => (await api('/lists', 'POST', { name, icon: 'list' })).data.list.id
    const [from, to] = [await list('from'), await list('to')]
    const add = async (title: string, parent_id?: string) => (await api('/tasks', 'POST', { title, list_id: from, parent_id })).data.task
    const top = await add('top')
    const child = await add('child', top.id)
    const deep = await add('deep', child.id)
    expect((await api(`/tasks/${child.id}/move`, 'POST', { list_id: to })).data.task).toMatchObject({ list_id: to, parent_id: null })
    expect((await api(`/tasks/${deep.id}`)).data.task).toMatchObject({ list_id: to, parent_id: child.id })
    expect((await api(`/tasks/${top.id}`)).data.task.list_id).toBe(from)
    const other = await demo()
    expect((await other.api(`/tasks/${top.id}/move`, 'POST', { list_id: to })).status).toBe(404)
    const { data } = await other.api('/lists', 'POST', { name: 'theirs', icon: 'list' })
    expect((await api(`/tasks/${top.id}/move`, 'POST', { list_id: data.list.id })).status).toBe(404)
  })
})

suite('recurrence', () => {
  test('completing a yearly task moves it one year on', async () => {
    const { api } = await demo()
    const { data } = await api('/tasks', 'POST', {
      title: 'yearly', due_date: '2099-03-14T07:00:00Z', remind_at: '2099-03-14T06:30:00Z', recurrence_rule: 'FREQ=YEARLY',
    })
    const done = await api(`/tasks/${data.task.id}/complete`, 'POST')
    expect(done.data.rolled).toBe(true)
    expect(done.data.task.status).toBe('todo')
    expect(done.data.task.due_date).toBe('2100-03-14T07:00:00.000Z')
    expect(done.data.task.remind_at).toBe('2100-03-14T06:30:00.000Z')
    const patched = await api(`/tasks/${data.task.id}`, 'PATCH', { status: 'done' })
    expect(patched.data.task.due_date).toBe('2101-03-14T07:00:00.000Z')
    expect((await api(`/tasks/${data.task.id}`, 'PATCH', { recurrence_rule: 'nope' })).status).toBe(400)
  })
})

suite('completing twice', () => {
  test('a request sent again does not skip a date', async () => {
    const { api } = await demo()
    const day = (n: number) => new Date(Date.UTC(2030, 0, n, 9)).toISOString()
    const { data } = await api('/tasks', 'POST', { title: 'pills', recurrence_rule: 'FREQ=DAILY', due_date: day(1) })
    const complete = async (due: string) => (await api(`/tasks/${data.task.id}/complete?due=${encodeURIComponent(due)}`, 'POST')).data
    expect((await complete(day(1))).task.due_date).toBe(day(2))
    const again = await complete(day(1))
    expect([again.rolled, again.task.due_date]).toEqual([false, day(2)])
    expect((await complete(day(2))).task.due_date).toBe(day(3))
    // older apps send no date
    expect((await api(`/tasks/${data.task.id}/complete`, 'POST')).data.task.due_date).toBe(day(4))
  })
})

suite('one date of a repeating task', () => {
  const start = async (body: Json, timezone?: string) => {
    const { api } = await demo('en', timezone)
    const { data } = await api('/tasks', 'POST', { title: 'series', ...body })
    const id: string = data.task.id
    return { api, id, edit: (patch: Json) => api(`/tasks/${id}`, 'PATCH', patch) }
  }

  test('only this one leaves a normal task and the series goes on', async () => {
    const { api, id, edit } = await start({
      due_date: '2099-01-31T10:00:00Z', remind_at: '2099-01-31T09:30:00Z', color: '#ef4444',
      recurrence_rule: 'FREQ=MONTHLY;BYMONTHDAY=-1',
    })
    const child = (await api('/tasks', 'POST', { title: 'child', parent_id: id, remind_at: '2099-01-30T10:00:00Z' })).data.task
    await api('/tasks', 'POST', { title: 'grandchild', parent_id: child.id })
    const tag = (await api('/tags', 'POST', { name: 'home' })).data.tag
    await api(`/tasks/${id}/tags/${tag.id}`, 'POST')
    await api(`/tasks/${child.id}/complete`, 'POST')

    const { data } = await edit({ scope: 'this', due_date: '2099-02-02T11:00:00Z' })
    expect(data.task).toMatchObject({
      id, recurrence_rule: null, due_date: '2099-02-02T11:00:00.000Z', remind_at: '2099-02-02T10:30:00.000Z',
    })
    expect(data.series).toMatchObject({
      title: 'series', color: '#ef4444', status: 'todo', recurrence_rule: 'FREQ=MONTHLY;BYMONTHDAY=-1',
      due_date: '2099-02-28T10:00:00.000Z', remind_at: '2099-02-28T09:30:00.000Z',
    })
    expect((await api(`/tasks/${data.series.id}`)).data.task.tag_names).toEqual(['home'])
    const below = async (parent: string) =>
      (await api(`/tasks?listId=${data.series.list_id}&parentId=${parent}`)).data.tasks as Json[]
    const [copy] = await below(data.series.id)
    expect(copy).toMatchObject({ title: 'child', status: 'todo', remind_at: '2099-02-27T10:00:00.000Z' })
    expect((await below(copy.id)).map((t) => t.title)).toEqual(['grandchild'])
    expect((await below(id))[0].status).toBe('done')

    // the same edit sent twice must not split again
    const again = await edit({ scope: 'this', due_date: '2099-02-02T11:00:00Z' })
    expect(again.data.series).toBeUndefined()
    const all = (await api('/tasks?smart=upcoming')).data.tasks.filter((t: Json) => t.title === 'series')
    expect(all.map((t: Json) => t.due_date)).toEqual(['2099-02-02T11:00:00.000Z', '2099-02-28T10:00:00.000Z'])
    const later = await api(`/tasks/${data.series.id}/complete`, 'POST')
    expect(later.data.task.due_date).toBe('2099-03-31T09:00:00.000Z')
  })

  test('two edits at once split only once', async () => {
    const { api, edit } = await start({ due_date: '2099-01-05T10:00:00Z', recurrence_rule: 'FREQ=DAILY' })
    const got = await Promise.all([edit({ scope: 'this', title: 'a' }), edit({ scope: 'this', title: 'b' })])
    expect(got.filter((r) => r.data.series)).toHaveLength(1)
    expect(got.every((r) => [200, 409].includes(r.status))).toBe(true)
    const { data } = await api('/tasks?smart=upcoming')
    expect(data.tasks.filter((t: Json) => t.recurrence_rule === 'FREQ=DAILY')).toHaveLength(1)
  })

  test('this and later moves the rule and the reminder', async () => {
    // a monday
    const { api, id, edit } = await start({
      due_date: '2099-01-05T07:00:00Z', remind_at: '2099-01-05T06:45:00Z', recurrence_rule: 'FREQ=WEEKLY;BYDAY=MO',
    })
    const { data } = await edit({ scope: 'later', due_date: '2099-01-06T08:00:00Z' })
    expect(data.series).toBeUndefined()
    expect(data.task).toMatchObject({ recurrence_rule: 'FREQ=WEEKLY;BYDAY=TU', remind_at: '2099-01-06T07:45:00.000Z' })
    expect((await api(`/tasks/${id}/complete`, 'POST')).data.task.due_date).toBe('2099-01-13T08:00:00.000Z')
    expect((await edit({ scope: 'later', title: 'renamed' })).data.task).toMatchObject({ title: 'renamed', recurrence_rule: 'FREQ=WEEKLY;BYDAY=TU' })
  })

  test('local time holds across zones and clock changes', async () => {
    // the last saturday in march 2099 in vilnius, clocks change that night
    const spring = await start({
      due_date: '2099-03-28T07:00:00Z', remind_at: '2099-03-28T06:00:00Z', recurrence_rule: 'FREQ=DAILY',
    })
    expect((await spring.edit({ scope: 'this', title: 'x' })).data.series).toMatchObject({
      due_date: '2099-03-29T06:00:00.000Z', remind_at: '2099-03-29T05:00:00.000Z',
    })
    // the evening of january 31 in buenos aires is already february in utc
    const south = await start(
      { due_date: '2099-02-01T01:00:00Z', recurrence_rule: 'FREQ=MONTHLY;BYMONTHDAY=-1' }, 'America/Argentina/Buenos_Aires')
    expect((await south.edit({ scope: 'this', title: 'x' })).data.series.due_date).toBe('2099-03-01T01:00:00.000Z')
  })

  test('the end of a series and older apps', async () => {
    const last = await start({ due_date: '2099-01-05T10:00:00Z', recurrence_rule: 'FREQ=DAILY;COUNT=2' })
    const { data } = await last.edit({ scope: 'this', title: 'x' })
    expect(data.series.recurrence_rule).toBe('FREQ=DAILY;COUNT=1')
    const end = await last.api(`/tasks/${data.series.id}`, 'PATCH', { scope: 'this', title: 'end' })
    expect(end.data.series).toBeUndefined()
    expect(end.data.task).toMatchObject({ title: 'end', recurrence_rule: null })

    const old = await start({
      due_date: '2099-01-05T10:00:00Z', remind_at: '2099-01-05T09:00:00Z', recurrence_rule: 'FREQ=WEEKLY;BYDAY=MO',
    })
    expect((await old.edit({ due_date: '2099-01-06T10:00:00Z' })).data.task).toMatchObject({
      recurrence_rule: 'FREQ=WEEKLY;BYDAY=MO', remind_at: '2099-01-05T09:00:00.000Z',
    })
    expect((await old.edit({ scope: 'this', recurrence_rule: 'FREQ=DAILY' })).status).toBe(400)
    expect((await old.edit({ scope: 'all', title: 'x' })).status).toBe(400)
  })
})

suite('reminders', () => {
  test('fires once at the exact time', async () => {
    const { api } = await demo()
    const at = new Date(Date.now() + 1500)
    const { data } = await api('/tasks', 'POST', { title: 'ring', remind_at: at.toISOString() })
    await Bun.sleep(13_000)
    const { data: n } = await api('/notifications')
    const mine = n.notifications.filter((x: Json) => x.type === 'task_reminder' && x.metadata.task_id === data.task.id)
    expect(mine).toHaveLength(1)
    expect(new Date(mine[0].created_at).getTime() - at.getTime()).toBeLessThan(6000)
  }, 20_000)
})

suite('backup', () => {
  test('export and import keep every field', async () => {
    const a = await demo()
    const b = await demo('es')
    await a.api('/tasks', 'POST', { title: 'coloured', color: '#3b82f6' })
    const before = (await a.api('/user/export')).data
    const { status, data } = await b.api('/user/import/orangtask', 'POST', before)
    expect(status).toBe(200)
    expect(data.tasks).toBe(before.tasks.length)
    const after = (await b.api('/user/export')).data
    const names = (e: Json) => Object.fromEntries(e.lists.map((l: Json) => [l.id, l.name]))
    const titles = (e: Json) => Object.fromEntries(e.tasks.map((t: Json) => [t.id, t.title]))
    const shape = (e: Json, t: Json) => ({
      ...t, id: 0, created_by: 0, list_id: names(e)[t.list_id], parent_id: t.parent_id && titles(e)[t.parent_id],
    })
    const sorted = (rows: Json[]) => rows.map((r) => JSON.stringify(r)).sort()
    const wanted = sorted(before.tasks.map((t: Json) => shape(before, t)))
    const got = new Set(sorted(after.tasks.map((t: Json) => shape(after, t))))
    expect(wanted.filter((t) => !got.has(t))).toEqual([])
    expect(after.scratchpads).toHaveLength(2)
    expect((await b.api('/user/import/orangtask', 'POST', { hello: 1 })).status).toBe(400)
  })

  test('the sample in the docs imports', async () => {
    const { api } = await demo('en', 'America/Argentina/Buenos_Aires')
    const page = await Bun.file(new URL('../../docs/json-format.md', import.meta.url)).text()
    const sample = JSON.parse(page.split('<!-- sample -->\n```json\n')[1].split('```')[0])
    const { status, data } = await api('/user/import/orangtask', 'POST', sample)
    expect(status).toBe(200)
    expect(data).toEqual({ lists: 1, tasks: 3, tags: 1, scratchpads: 1 })
    const { data: after } = await api('/user/export')
    const rent = after.tasks.find((t: Json) => t.title === 'Pagar alquiler')
    expect(rent).toMatchObject({ due_date: '2027-01-31T12:00:00.000Z', tags: ['hogar'], priority: 'high' })
    expect(after.tasks.find((t: Json) => t.title === 'Guardar recibo').parent_id).toBe(rent.id)
  })

  test('imported repeats without a date get their first one', async () => {
    const { api } = await demo()
    const { status } = await api('/user/import/orangtask', 'POST', {
      tasks: [
        { title: 'last', recurrence_rule: 'FREQ=MONTHLY;BYMONTHDAY=-1' },
        { title: 'dated', recurrence_rule: 'FREQ=DAILY', due_date: '2099-01-05T10:00:00Z' },
        { title: 'rings', recurrence_rule: 'FREQ=DAILY', remind_at: '2099-01-05T10:00:00Z' },
        { title: 'finished', recurrence_rule: 'FREQ=DAILY', status: 'done' },
        { title: 'broken', recurrence_rule: 'nope' },
      ],
    })
    expect(status).toBe(200)
    const { tasks } = (await api('/user/export')).data
    const due = (title: string) => tasks.find((t: Json) => t.title === title).due_date
    const day = new Date(due('last'))
    expect(day > new Date()).toBe(true)
    expect(new Date(day.getTime() + 86_400_000).toLocaleDateString('en', { day: 'numeric', timeZone: 'Europe/Vilnius' })).toBe('1')
    expect(due('dated')).toBe('2099-01-05T10:00:00.000Z')
    expect([due('rings'), due('finished'), due('broken')]).toEqual([null, null, null])
  })

  test('hand written json keeps tasks with missing or repeated ids', async () => {
    const { api } = await demo('en', 'America/Argentina/Buenos_Aires')
    const { status, data } = await api('/user/import/orangtask', 'POST', {
      lists: [{ name: 'No id' }, { id: 7, name: 'Casa' }],
      tasks: [
        { title: 'one', tags: ['a'], remind_at: '2100-01-31T09:00' },
        { title: 'two', tags: ['b'] },
        { id: 'x', title: 'three', list_id: 7 },
        { id: 'x', title: 'four' },
        { id: 'y', title: 'child', parent_id: 'x' },
        { title: 'grandchild', parent_id: 'y' },
      ],
    })
    expect(status).toBe(200)
    expect(data.tasks).toBe(6)
    const { data: after } = await api('/user/export')
    const get = (title: string) => after.tasks.find((t: Json) => t.title === title)
    const inbox = after.lists.find((l: Json) => l.is_inbox).id
    expect(get('one')).toMatchObject({ list_id: inbox, tags: ['a'], remind_at: '2100-01-31T12:00:00.000Z' })
    expect(get('two')).toMatchObject({ list_id: inbox, tags: ['b'] })
    expect(get('three').list_id).toBe(after.lists.find((l: Json) => l.name === 'Casa').id)
    expect(get('child').parent_id).toBe(get('four').id)
    expect(get('grandchild')).toMatchObject({ parent_id: get('child').id, list_id: get('child').list_id })
  })
})

suite('incoming webhook', () => {
  test('dates use the users timezone and the reminder is kept', async () => {
    const { api } = await demo('en', 'America/Argentina/Buenos_Aires')
    const { data: made } = await api('/webhooks', 'POST', { name: 'phone', direction: 'incoming' })
    const hook = async (body: Json) => {
      const r = await fetch(`${BASE}/api/hooks/${made.webhook.incoming_token}`, {
        method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(body),
      })
      return { status: r.status, data: await r.json() as Json }
    }
    const { status, data } = await hook({ title: 'rent', due: 'January 31 2100 at 3pm', remind_at: '2100-01-31T09:00' })
    expect(status).toBe(201)
    expect(data.task.due_date).toBe('2100-01-31T18:00:00.000Z')
    expect(data.task.remind_at).toBe('2100-01-31T12:00:00.000Z')
    const exact = await hook({ title: 'rent', remind_at: '2100-01-31T09:00:00+02:00' })
    expect(exact.data.task.remind_at).toBe('2100-01-31T07:00:00.000Z')
    expect((await hook({ title: 'rent', remind_at: 'someday' })).status).toBe(400)
  })
})

describe.skipIf(!process.env.TEST_DATABASE_URL)('speed', () => {
  test('finding subtasks never reads the whole table', async () => {
    const db = new Bun.SQL(process.env.TEST_DATABASE_URL!)
    expect(await db`SELECT 1 FROM pg_indexes WHERE tablename = 'tasks' AND indexdef LIKE '%(parent_id)'`).toHaveLength(1)
    await db.end()
  })
})

suite('api keys', () => {
  test('the example in settings works', async () => {
    const { api } = await demo()
    const { data } = await api('/api-keys', 'POST', { name: 'phone' })
    const res = await fetch(`${BASE}/api/tasks`, { headers: { Authorization: `Bearer ${data.key.raw_key}` } })
    expect(res.status).toBe(200)
    expect((await res.json() as Json).tasks.length).toBeGreaterThan(0)
    expect((await api('/tasks?smart=nope')).status).toBe(400)
  })

  test('a repeat without a date starts on the clock of the user', async () => {
    const { api } = await demo('en', 'Pacific/Honolulu')
    const { data } = await api('/api-keys', 'POST', { name: 'script' })
    const res = await fetch(`${BASE}/api/tasks`, {
      method: 'POST', headers: { Authorization: `Bearer ${data.key.raw_key}`, 'Content-Type': 'application/json' },
      body: JSON.stringify({ title: 'water', recurrence_rule: 'FREQ=DAILY' }),
    })
    // 23:59 in Honolulu
    expect((await res.json() as Json).task.due_date.slice(11, 16)).toBe('09:59')
  })
})
