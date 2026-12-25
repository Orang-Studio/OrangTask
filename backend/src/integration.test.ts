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

suite('api keys', () => {
  test('the example in settings works', async () => {
    const { api } = await demo()
    const { data } = await api('/api-keys', 'POST', { name: 'phone' })
    const res = await fetch(`${BASE}/api/tasks`, { headers: { Authorization: `Bearer ${data.key.raw_key}` } })
    expect(res.status).toBe(200)
    expect((await res.json() as Json).tasks.length).toBeGreaterThan(0)
    expect((await api('/tasks?smart=nope')).status).toBe(400)
  })
})
