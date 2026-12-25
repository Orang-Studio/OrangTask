import { describe, expect, test } from 'bun:test'
import { BASE, assistant, demo, type Json } from './testServer.js'

const suite = BASE ? describe : describe.skip

// a second device that only knows what the socket tells it
async function watch(token: string) {
  const rows = new Map<string, Json>()
  const lists: string[] = []
  const gone: string[] = []
  const socket = new WebSocket(`${BASE!.replace('http', 'ws')}/ws`, { headers: { Authorization: `Bearer ${token}` } } as never)
  await new Promise<void>((ready) => {
    socket.onmessage = ({ data }) => {
      const event = JSON.parse(String(data))
      if (event.type === 'connected') ready()
      if (event.type === 'task.deleted') rows.delete(event.data.id)
      else if (event.type.startsWith('task.')) rows.set(event.data.id, { ...rows.get(event.data.id), ...event.data })
      if (event.type === 'list.updated') lists.push(event.data.id)
      if (event.type === 'list.deleted') gone.push(event.data.id)
    }
  })
  const sees = async (id: string, want: Json) => {
    const pick = () => Object.fromEntries(Object.keys(want).map((k) => [k, k === 'subtask_count' ? Number(rows.get(id)?.[k]) : rows.get(id)?.[k]]))
    const end = Date.now() + 2000
    while (Date.now() < end && !Bun.deepEquals(pick(), want)) await Bun.sleep(20)
    expect(pick()).toEqual(want)
  }
  return { rows, sees, lists, gone, close: () => socket.close() }
}

async function setup() {
  const person = await demo()
  const { api } = person
  const list = (await api('/lists', 'POST', { name: 'Home' })).data.list
  const add = async (title: string, parent_id?: string) =>
    (await api('/tasks', 'POST', { title, list_id: list.id, parent_id })).data.task
  return { person, api, list, add, other: await watch(person.token) }
}

suite('subtask count on another device', () => {
  test('add, finish, move, promote and delete', async () => {
    const { api, add, other } = await setup()
    const [one, two] = [await add('One'), await add('Two')]
    const subs = [await add('a', one.id), await add('b', one.id), await add('c', one.id)]
    await other.sees(one.id, { subtask_count: 3 })

    await api(`/tasks/${subs[0].id}/complete`, 'POST')
    await other.sees(subs[0].id, { status: 'done' })
    await other.sees(one.id, { subtask_count: 3 })

    await api(`/tasks/${subs[0].id}`, 'PATCH', { parent_id: two.id })
    await other.sees(one.id, { subtask_count: 2 })
    await other.sees(two.id, { subtask_count: 1 })

    await api(`/tasks/${subs[1].id}`, 'PATCH', { parent_id: null })
    await other.sees(one.id, { subtask_count: 1 })

    await api(`/tasks/${subs[2].id}`, 'DELETE')
    await other.sees(one.id, { subtask_count: 0 })

    const garden = (await api('/lists', 'POST', { name: 'Garden' })).data.list
    await api(`/tasks/${subs[0].id}/move`, 'POST', { list_id: garden.id })
    await other.sees(two.id, { subtask_count: 0 })
    other.close()
  })

  test('60 at once end on the right number', async () => {
    const { add, other } = await setup()
    const parent = await add('Parent')
    await Promise.all(Array.from({ length: 60 }, (_, i) => add(`s${i}`, parent.id)))
    await other.sees(parent.id, { subtask_count: 60 })
    other.close()
  })

  test('a subtask of a subtask reaches every parent above', async () => {
    const { add, other } = await setup()
    const top = await add('Top')
    const mid = await add('Mid', top.id)
    other.rows.clear()
    await add('Low', mid.id)
    await other.sees(mid.id, { subtask_count: 1 })
    await other.sees(top.id, { subtask_count: 1 })
    other.close()
  })

  test('a moved task keeps its tags and count', async () => {
    const { api, add, other } = await setup()
    const task = await add('Trip')
    await add('Pack', task.id)
    const { tag } = (await api('/tags', 'POST', { name: 'fun' })).data
    await api(`/tasks/${task.id}/tags/${tag.id}`, 'POST')
    const garden = (await api('/lists', 'POST', { name: 'Garden' })).data.list
    await api(`/tasks/${task.id}/move`, 'POST', { list_id: garden.id })
    await other.sees(task.id, { list_id: garden.id, tag_names: ['fun'], subtask_count: 1 })
    other.close()
  })

  test('the last tag goes away', async () => {
    const { api, add, list, other } = await setup()
    const task = await add('Milk')
    const { tag } = (await api('/tags', 'POST', { name: 'shop' })).data
    await api(`/tasks/${task.id}/tags/${tag.id}`, 'POST')
    await other.sees(task.id, { tag_names: ['shop'] })
    await api(`/tasks/${task.id}/tags/${tag.id}`, 'DELETE')
    await other.sees(task.id, { tag_names: [], tag_ids: [] })
    const [row] = (await api(`/tasks?listId=${list.id}`)).data.tasks
    expect(row.tag_names).toEqual([])
    other.close()
  })

  test('a list knows how much is done, subtasks of subtasks too', async () => {
    const { api, list, add, other } = await setup()
    const counts = async () => {
      const row = (await api('/lists')).data.lists.find((l: Json) => l.id === list.id)
      return [Number(row.done_count), Number(row.task_count)]
    }
    const top = await add('Top')
    const mid = await add('Mid', top.id)
    const low = await add('Low', mid.id)
    expect(await counts()).toEqual([0, 3])
    await api(`/tasks/${low.id}/complete`, 'POST')
    expect(await counts()).toEqual([1, 2])
    await api(`/tasks/${low.id}/uncomplete`, 'POST')
    expect(await counts()).toEqual([0, 3])
    await api(`/tasks/${low.id}/complete`, 'POST')
    await api(`/tasks/${mid.id}`, 'DELETE')
    expect(await counts()).toEqual([0, 1])
    other.close()
  })

  test('a repeating task opens its subtasks again', async () => {
    const { api, list, add, other } = await setup()
    const { task } = (await api('/tasks', 'POST', {
      title: 'Clean', list_id: list.id, due_date: new Date().toISOString(), recurrence_rule: 'FREQ=DAILY',
    })).data
    const sub = await add('Dust', task.id)
    await api(`/tasks/${sub.id}/complete`, 'POST')
    await other.sees(sub.id, { status: 'done' })
    await api(`/tasks/${task.id}/complete`, 'POST')
    await other.sees(sub.id, { status: 'todo' })
    other.close()
  })

  test('changing one date sends the copied task with its tags and count', async () => {
    const { api, list, add, other } = await setup()
    const top = await add('Top')
    const { task } = (await api('/tasks', 'POST', {
      title: 'Water', list_id: list.id, parent_id: top.id, due_date: '2099-01-05T10:00:00Z', recurrence_rule: 'FREQ=DAILY',
    })).data
    await add('Roses', task.id)
    const { tag } = (await api('/tags', 'POST', { name: 'yard' })).data
    await api(`/tasks/${task.id}/tags/${tag.id}`, 'POST')
    const { series } = (await api(`/tasks/${task.id}`, 'PATCH', { scope: 'this', title: 'Water once' })).data
    expect(series).toMatchObject({ tag_names: ['yard'], subtask_count: '1' })
    await other.sees(series.id, { title: 'Water', tag_names: ['yard'], subtask_count: 1 })
    await other.sees(top.id, { subtask_count: 2 })
    other.close()
  })

  test('an import into the inbox tells the other devices', async () => {
    const { api, other } = await setup()
    other.lists.length = 0
    await api('/user/import/orangtask', 'POST', { tasks: [{ title: 'From a file' }] })
    await Bun.sleep(300)
    expect(other.lists).toHaveLength(1)
    other.close()
  })

  test('a Google Keep import reaches the people of a shared list', async () => {
    const { api, other } = await setup()
    const friend = await demo()
    const { list } = (await api('/lists', 'POST', { name: 'Notes' })).data
    await api(`/lists/${list.id}/members`, 'POST', { email: friend.user.email, role: 'viewer' })
    await Bun.sleep(300)
    const theirs = await watch(friend.token)
    other.lists.length = theirs.lists.length = 0
    await api('/user/import/google-keep', 'POST', { listName: 'Notes', notes: [{ title: 'Milk', listContent: [{ text: 'Oat' }] }] })
    await Bun.sleep(300)
    expect(other.lists).toEqual([list.id])
    expect(theirs.lists).toEqual([list.id])
    other.close()
    theirs.close()
  })

  test('a shared list comes and goes, and its tasks lose the person', async () => {
    const { person, api, add, list } = await setup()
    const friend = await demo()
    const other = await watch(friend.token)
    const mine = await add('Ours')
    await api(`/lists/${list.id}/members`, 'POST', { email: friend.user.email, role: 'editor' })
    await Bun.sleep(300)
    expect(other.lists).toContain(list.id)
    await api(`/tasks/${mine.id}`, 'PATCH', { assignee_ids: [friend.user.id] })
    await other.sees(mine.id, { assigned_to: friend.user.id })
    const owner = await watch(person.token)
    await api(`/lists/${list.id}/members/${friend.user.id}`, 'DELETE')
    await owner.sees(mine.id, { assigned_to: null })
    expect(other.gone).toContain(list.id)
    other.close()
    owner.close()
  })

  test('assistant tools', async () => {
    const { person, add, other } = await setup()
    const parent = await add('Parent')
    const { use } = await assistant(undefined, person)
    const { value } = await use('create_task', { title: 'With subtasks', list_id: parent.list_id, tags: ['x'], subtasks: ['a', 'b'] })
    await other.sees(value.task.id, { subtask_count: 2, tag_names: ['x'] })
    other.close()
  })
})

suite('subtask count in every view', () => {
  test('smart views send it', async () => {
    const { user, api } = await demo()
    const due_date = new Date().toISOString()
    const { task } = (await api('/tasks', 'POST', { title: 'Now', due_date, assignee_ids: [user.id] })).data
    await api('/tasks', 'POST', { title: 'sub', parent_id: task.id })
    const range = `from=${new Date(Date.now() - 864e5).toISOString()}&to=${new Date(Date.now() + 864e5).toISOString()}`
    for (const view of ['smart=all', 'smart=today', 'smart=week', 'smart=upcoming', 'smart=assigned', `smart=calendar&${range}`, `listId=${task.list_id}`]) {
      const row = (await api(`/tasks?${view}`)).data.tasks.find((t: Json) => t.id === task.id)
      expect([view, Number(row?.subtask_count)]).toEqual([view, 1])
    }
  })
})
