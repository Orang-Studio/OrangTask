import { describe, expect, setDefaultTimeout, test } from 'bun:test'
import postgres from 'postgres'
import { BASE, assistant, connect, demo, redirect, rpc, tool, type Json } from './testServer.js'

const suite = BASE ? describe : describe.skip
setDefaultTimeout(30_000)

suite('connector', () => {
  test('asks for sign in and publishes metadata', async () => {
    const res = await fetch(`${BASE}/mcp`, { method: 'POST' })
    expect(res.status).toBe(401)
    const url = /resource_metadata="([^"]+)"/.exec(res.headers.get('www-authenticate')!)![1]
    const meta = await (await fetch(url)).json() as Json
    expect(meta.resource).toBe(`${BASE}/mcp`)
    const as = await (await fetch(`${meta.authorization_servers[0]}/.well-known/oauth-authorization-server`)).json() as Json
    expect(as.code_challenge_methods_supported).toEqual(['S256'])
  })

  test('full flow with task tools', async () => {
    const { token, exchange, verifier, client, api, back } = await connect()
    expect(back.searchParams.get('state')).toBe('s1')
    expect(back.searchParams.get('iss')).toBe(BASE!)
    expect((await token({ ...exchange, code_verifier: verifier, resource: 'https://evil.example/mcp' })).status).toBe(400)
    expect((await token({ ...exchange, code_verifier: 'x'.repeat(43) })).status).toBe(400)
    const tokens = await (await token({ ...exchange, code_verifier: verifier })).json() as Json
    const list = await rpc(tokens.access_token, 'tools/list')
    expect(list.result.tools).toHaveLength(22)
    for (const t of list.result.tools) {
      expect(t.outputSchema.type).toBe('object')
      expect(t.annotations).toMatchObject({
        readOnlyHint: /^(get|list|search|preview)_/.test(t.name), destructiveHint: !/^(get|list|search|preview|create)_/.test(t.name), openWorldHint: false,
      })
    }

    const made = await tool(tokens.access_token, 'create_task', {
      title: 'Birthday', due_date: '2099-07-01T09:00', remind_at: '2099-07-01T08:45', recurrence_rule: 'FREQ=YEARLY',
    })
    expect(made.value.task.due_date).toBe('2099-07-01T09:00:00+03:00')
    expect(made.value.task.remind_at).toBe('2099-07-01T08:45:00+03:00')
    const edited = await tool(tokens.access_token, 'update_task', { id: made.value.task.id, remind_at: '2099-07-01T07:00' })
    expect(edited.value.task.remind_at).toBe('2099-07-01T07:00:00+03:00')
    const done = await tool(tokens.access_token, 'complete_task', { id: made.value.task.id })
    expect(done.value.task.due_date).toBe('2100-07-01T09:00:00+03:00')
    expect((await tool(tokens.access_token, 'delete_task', { id: made.value.task.id })).error).toBeFalsy()
    expect((await tool(tokens.access_token, 'get_task', { id: made.value.task.id })).error).toBe(true)

    // connector tokens never open the normal api
    expect((await fetch(`${BASE}/api/lists`, { headers: { Authorization: `Bearer ${tokens.access_token}` } })).status).toBe(401)

    const next = await (await token({ grant_type: 'refresh_token', refresh_token: tokens.refresh_token, client_id: client.client_id })).json() as Json
    expect((await tool(next.access_token, 'list_lists')).value.lists.length).toBe(4)

    const { data } = await api('/oauth/grants')
    await api(`/oauth/grants/${data.grants[0].id}`, 'DELETE')
    expect((await fetch(`${BASE}/mcp`, { method: 'POST', headers: { Authorization: `Bearer ${next.access_token}` } })).status).toBe(401)
  })

  test('a refresh retry returns the same pair and later reuse closes the connection', async () => {
    const { token, exchange, verifier, client } = await connect()
    const first = await (await token({ ...exchange, code_verifier: verifier })).json() as Json
    const refresh = (t: string) => token({ grant_type: 'refresh_token', refresh_token: t, client_id: client.client_id })
    const status = async (t: string) => (await fetch(`${BASE}/mcp`, { method: 'POST', headers: { Authorization: `Bearer ${t}` } })).status
    const [a, b] = await Promise.all([refresh(first.refresh_token), refresh(first.refresh_token)].map(async (r) => (await r).json() as Promise<Json>))
    expect(a.refresh_token).toBe(b.refresh_token)
    expect(a.access_token).toBe(b.access_token)
    expect(await status(first.access_token)).toBe(401)
    const next = await (await refresh(a.refresh_token)).json() as Json
    expect(await status(next.access_token)).not.toBe(401)
    expect((await refresh(first.refresh_token)).status).toBe(400)
    expect(await status(next.access_token)).toBe(401)
    expect((await refresh(next.refresh_token)).status).toBe(400)
  })

  test('a replayed code closes the connection', async () => {
    const { token, exchange, verifier } = await connect()
    const tokens = await (await token({ ...exchange, code_verifier: verifier })).json() as Json
    expect((await token({ ...exchange, code_verifier: verifier })).status).toBe(400)
    expect((await fetch(`${BASE}/mcp`, { method: 'POST', headers: { Authorization: `Bearer ${tokens.access_token}` } })).status).toBe(401)
  })

  test('read only access has no write tools', async () => {
    const { token, exchange, verifier } = await connect('tasks:read')
    const tokens = await (await token({ ...exchange, code_verifier: verifier })).json() as Json
    const { result } = await rpc(tokens.access_token, 'tools/list')
    expect(result.tools.map((t: Json) => t.name).sort()).toEqual(['get_current_time', 'get_task', 'list_lists', 'list_tags', 'list_tasks', 'preview_delete', 'search_tasks'])
    expect((await tool(tokens.access_token, 'delete_task', { id: crypto.randomUUID() }).catch(() => ({ error: true }))).error).toBe(true)
  })

  test('unknown redirect addresses are refused', async () => {
    const { client } = await connect()
    const res = await fetch(`${BASE}/oauth/authorize?client_id=${client.client_id}&redirect_uri=https://evil.example/cb&response_type=code`, { redirect: 'manual' })
    expect(res.status).toBe(400)
    const bad = await fetch(`${BASE}/oauth/authorize?client_id=${client.client_id}&redirect_uri=${encodeURIComponent(redirect)}&response_type=token`, { redirect: 'manual' })
    expect(bad.status).toBe(400)
    expect(bad.headers.get('location')).toBeNull()
  })
})

const ALL = 'tasks:read tasks:write scratchpads:read scratchpads:write'
const newId = () => crypto.randomUUID()

suite('connector safety', () => {
  // one call for every tool that takes an id, all with ids of someone else
  const attempts = (x: { task: string; list: string; tag: string; pad: string; mine: string; preview: string }): Record<string, Json[]> => ({
    list_tasks: [{ list_id: x.list }],
    get_task: [{ id: x.task }],
    create_task: [{ title: 'in', list_id: x.list }, { title: 'in', parent_id: x.task }],
    create_tasks: [{ tasks: [{ title: 'in', list_id: x.list }] }],
    update_task: [{ id: x.task, title: 'hacked' }, { id: x.task, add_tags: ['hacked'] }, { id: x.mine, parent_id: x.task }],
    update_tasks: [{ task_ids: [x.task], priority: 'low' }],
    reschedule_tasks: [{ task_ids: [x.task], to_date: '2090-01-01' }],
    complete_task: [{ id: x.task }],
    complete_tasks: [{ task_ids: [x.task] }],
    uncomplete_task: [{ id: x.task }],
    move_tasks: [{ task_ids: [x.mine], list_id: x.list }, { task_ids: [x.task], list_id: x.list }],
    preview_delete: [{ task_ids: [x.task] }, { list_id: x.list }],
    delete_task: [{ id: x.task }],
    delete_tasks: [{ task_ids: [x.task], preview_id: x.preview }],
    update_list: [{ id: x.list, name: 'hacked' }],
    delete_list: [{ id: x.list, preview_id: x.preview }],
    delete_tag: [{ id: x.tag }],
    get_scratchpad: [{ id: x.pad }],
    update_scratchpad: [{ id: x.pad, content: 'hacked' }],
    delete_scratchpad: [{ id: x.pad }],
  })
  const NO_IDS = ['get_current_time', 'search_tasks', 'list_lists', 'list_tags', 'create_list', 'list_scratchpads', 'create_scratchpad']

  async function owner() {
    const a = await assistant(ALL)
    const list = (await a.use('create_list', { name: 'Secret list' })).value.list.id
    const task = (await a.use('create_task', { title: 'Secret zebra', list_id: list, tags: ['secret'], due_date: '2099-01-01T09:00' })).value.task.id
    const tag = (await a.use('list_tags')).value.tags.find((t: Json) => t.name === 'secret').id
    const pad = (await a.use('create_scratchpad', { title: 'Secret pad', content: 'zebra' })).value.scratchpad.id
    const preview = (await a.use('preview_delete', { task_ids: [task] })).value.preview_id
    const state = async () => {
      const { exported_at, ...data } = (await a.api('/user/export')).data
      return data
    }
    return { ...a, list, task, tag, pad, preview, state }
  }

  test('no tool reads or changes what belongs to someone else', async () => {
    const a = await owner()
    const b = await assistant(ALL)
    const mine = (await b.use('create_task', { title: 'mine' })).value.task.id
    const before = await a.state()
    const cases = attempts({ ...a, mine })
    const names = (await rpc(b.tokens.access_token, 'tools/list')).result.tools.map((t: Json) => t.name)
    expect(names.sort()).toEqual([...Object.keys(cases), ...NO_IDS].sort())
    for (const [name, calls] of Object.entries(cases)) {
      for (const args of calls) {
        const { error, value } = await b.use(name, args)
        const refused = error || (value.succeeded === 0 && value.failed === 1)
        expect([name, args, !!refused]).toEqual([name, args, true])
        expect(JSON.stringify(value)).not.toMatch(/secret|zebra/i)
      }
    }
    for (const [name, args] of [['search_tasks', { query: 'zebra' }], ['list_tasks', { view: 'all' }], ['list_lists', {}], ['list_tags', {}], ['list_scratchpads', {}]] as const) {
      expect(JSON.stringify((await b.use(name, args)).value)).not.toMatch(/secret|zebra/i)
    }
    expect(await a.state()).toEqual(before)
    // mixed ids only touch the own one
    const mixed = (await b.use('update_tasks', { task_ids: [mine, a.task, newId()], priority: 'high' })).value
    expect(mixed).toMatchObject({ succeeded: 1, failed: 2 })
    expect(await a.state()).toEqual(before)
  })

  test('viewers read a shared list but change nothing, editors can', async () => {
    const a = await owner()
    const b = await assistant(ALL)
    await a.api(`/lists/${a.list}/members`, 'POST', { email: b.user.email, role: 'viewer' })
    const mine = (await b.use('create_task', { title: 'mine' })).value.task.id
    expect((await b.use('get_task', { id: a.task })).value.task).toMatchObject({ title: 'Secret zebra', added_by_someone_else: true })
    const before = await a.state()
    const cases = attempts({ ...a, mine })
    for (const name of Object.keys(cases).filter((n) => !/^(get|list|preview)_/.test(n))) {
      for (const args of cases[name]) {
        const { error, value } = await b.use(name, args)
        expect([name, args, !!(error || value.succeeded === 0)]).toEqual([name, args, true])
      }
    }
    expect(await a.state()).toEqual(before)
    await a.api(`/lists/${a.list}/members/${b.user.id}`, 'PATCH', { role: 'editor' })
    expect((await b.use('update_task', { id: a.task, priority: 'high' })).value.task.priority).toBe('high')
    expect((await b.use('preview_delete', { list_id: a.list })).error).toBe(true)
    await a.api(`/lists/${a.list}/members/${b.user.id}`, 'DELETE')
    expect((await b.use('get_task', { id: a.task })).error).toBe(true)
  })

  test('each scope only opens its own tools', async () => {
    const pads = await assistant('scratchpads:read')
    const names = (await rpc(pads.tokens.access_token, 'tools/list')).result.tools.map((t: Json) => t.name)
    expect(names.sort()).toEqual(['get_scratchpad', 'list_scratchpads'])
    // a consent page that does not name scratchpads cannot grant them
    const { api } = await demo()
    const c = await connect('tasks:read')
    const query = new URLSearchParams({
      response_type: 'code', client_id: c.client.client_id, redirect_uri: redirect, scope: ALL, code_challenge: 'a'.repeat(43), code_challenge_method: 'S256',
    })
    const auth = await fetch(`${BASE}/oauth/authorize?${query}`, { redirect: 'manual' })
    await api(`/oauth/requests/${new URL(auth.headers.get('location')!).searchParams.get('request')}/approve`, 'POST')
    if (process.env.TEST_DATABASE_URL) {
      const db = postgres(process.env.TEST_DATABASE_URL)
      const [grant] = await db`SELECT scope FROM oauth_grants WHERE client_id = ${c.client.client_id} ORDER BY created_at DESC LIMIT 1`
      await db.end()
      expect(grant.scope).toBe('tasks:read tasks:write')
    }
  })

  test.skipIf(!process.env.TEST_DATABASE_URL)('expired and revoked tokens stop working', async () => {
    const status = async (t: string) => (await fetch(`${BASE}/mcp`, { method: 'POST', headers: { Authorization: `Bearer ${t}` } })).status
    const [a, b] = [await assistant(), await assistant()]
    expect(await status(a.tokens.access_token)).not.toBe(401)
    const db = postgres(process.env.TEST_DATABASE_URL!)
    await db`UPDATE oauth_tokens SET expires_at = now() - interval '1 second' WHERE kind = 'access'
      AND grant_id IN (SELECT id FROM oauth_grants WHERE client_id = ${a.client.client_id})`
    await db.end()
    expect(await status(a.tokens.access_token)).toBe(401)
    await fetch(`${BASE}/oauth/revoke`, { method: 'POST', body: new URLSearchParams({ token: b.tokens.refresh_token }) })
    expect(await status(b.tokens.access_token)).toBe(401)
    expect((await b.token({ grant_type: 'refresh_token', refresh_token: b.tokens.refresh_token, client_id: b.client.client_id })).status).toBe(400)
  })

  test('registration only takes small requests', async () => {
    const register = async (body: Json) => (await fetch(`${BASE}/oauth/register`, {
      method: 'POST', headers: { 'Content-Type': 'application/json', 'X-Real-IP': newId() }, body: JSON.stringify(body),
    })).status
    expect(await register({ redirect_uris: [redirect] })).toBe(201)
    expect(await register({ redirect_uris: [`${redirect}?x=${'a'.repeat(600)}`] })).toBe(400)
    expect(await register({ redirect_uris: [redirect], software_statement: 'a'.repeat(40_000) })).toBe(413)
  })

  test.skipIf(!process.env.TEST_DATABASE_URL)('unused registrations go in the end, used ones stay', async () => {
    process.env.DATABASE_URL = process.env.TEST_DATABASE_URL
    const { cleanupOAuth } = await import('./services/oauth.js')
    const db = postgres(process.env.TEST_DATABASE_URL!)
    const add = async (age: string) => {
      const id = `otc_${newId()}`
      await db`INSERT INTO oauth_clients (id, name, redirect_uris, created_at) VALUES (${id}, 't', ${[redirect]}, now() - ${age}::interval)`
      return id
    }
    const { client: used } = await assistant()
    // the last person disconnects before the next cleanup
    await db`DELETE FROM oauth_grants WHERE client_id = ${used.client_id}`
    const [old, waiting, asking] = [await add('181 days'), await add('150 days'), await add('181 days')]
    await db`INSERT INTO oauth_requests (id, client_id, client_name, redirect_uri, scope, code_challenge, expires_at)
      VALUES (${newId()}, ${asking}, 't', ${redirect}, 'tasks:read', 'x', now() + interval '5 minutes')`
    const flood = `flood-${newId()}`
    await db`DELETE FROM oauth_clients WHERE id LIKE 'flood-%'`
    await db`INSERT INTO oauth_clients (id, name, redirect_uris, created_at)
      SELECT ${flood} || n, 't', ${[redirect]}, now() - interval '2 hours' FROM generate_series(1, 10050) n`
    const late = await add('30 minutes')
    await cleanupOAuth()
    const ids = [old, waiting, asking, used.client_id, late]
    const left = await db`SELECT id FROM oauth_clients WHERE id IN ${db(ids)}`
    expect(left.map((r) => r.id).sort()).toEqual([waiting, asking, used.client_id, late].sort())
    const [{ n }] = await db`SELECT COUNT(*)::int as n FROM oauth_clients WHERE id LIKE ${`${flood}%`}`
    expect(n).toBeLessThanOrEqual(10_000)
    expect(n).toBeGreaterThan(9000)
    await db`DELETE FROM oauth_clients WHERE id LIKE ${`${flood}%`}`
    await db.end()
  })

  test.skipIf(!process.env.TEST_DATABASE_URL)('webhook logs go after 30 days', async () => {
    process.env.DATABASE_URL = process.env.TEST_DATABASE_URL
    const { deleteOldDeliveries } = await import('./services/cleanup.js')
    const db = postgres(process.env.TEST_DATABASE_URL!)
    const { user } = await demo()
    const [hook] = await db`INSERT INTO webhooks (user_id, url, direction, name) VALUES (${user.id}, 'https://example.test', 'outgoing', 't') RETURNING id`
    for (const days of [31, 29]) await db`INSERT INTO webhook_deliveries (webhook_id, event, payload, created_at) VALUES (${hook.id}, ${String(days)}, '{}', now() - ${days} * interval '1 day')`
    await deleteOldDeliveries()
    expect((await db`SELECT event FROM webhook_deliveries WHERE webhook_id = ${hook.id}`).map((d) => d.event)).toEqual(['29'])
    await db.end()
  })

  test.skipIf(!process.env.TEST_DATABASE_URL)('webhooks about sharing carry no secrets', async () => {
    const [a, b] = [await demo(), await demo()]
    const db = postgres(process.env.TEST_DATABASE_URL!)
    await db`UPDATE users SET password_hash = 'secret-pass', pin_hash = 'secret-pin' WHERE id IN (${a.user.id}, ${b.user.id})`
    const [hook] = await db`INSERT INTO webhooks (user_id, url, direction, name) VALUES (${a.user.id}, 'http://127.0.0.1:9/', 'outgoing', 't') RETURNING id`
    const { list } = (await a.api('/lists', 'POST', { name: 'x', icon: 'list' })).data
    expect((await a.api(`/lists/${list.id}/members`, 'POST', { email: b.user.email, role: 'viewer' })).status).toBe(201)
    let sent: Json | undefined
    for (let i = 0; i < 20 && !sent; i++) {
      await Bun.sleep(100)
      sent = (await db`SELECT payload FROM webhook_deliveries WHERE webhook_id = ${hook.id} AND event = 'list.shared'`)[0]
    }
    await db.end()
    expect(Object.keys(sent!.payload.data.member).sort()).toEqual(['avatar_url', 'email', 'id', 'name', 'role'])
    expect(sent!.payload.data.member).toMatchObject({ id: b.user.id, role: 'viewer' })
    expect(JSON.stringify(sent)).not.toMatch(/password_hash|pin_hash|secret-/)
  })

  test('the domain token is plain text', async () => {
    const res = await fetch(`${BASE}/.well-known/openai-apps-challenge`)
    expect(res.headers.get('content-type')).toContain('text/plain')
    expect([200, 404]).toContain(res.status)
  })
})

suite('connector tools', () => {
  test('repeated creates add nothing and say so', async () => {
    const { use } = await assistant(ALL)
    const args = { title: 'Pay rent', tags: ['home', 'Home'], subtasks: ['find iban', 'send'], client_key: 'request-0001' }
    const one = (await use('create_task', args)).value
    const two = (await use('create_task', args)).value
    expect(two).toMatchObject({ already_existed: true, task: { id: one.task.id, subtask_count: 2, tags: ['home'] } })
    expect((await use('create_task', { title: 'pay rent' })).value.warnings.join()).toContain('same title')
    const many = { tasks: [{ title: 'a1' }, { title: 'a2', due_date: 'someday' }, { title: 'a3' }], client_key: 'request-0002' }
    const first = (await use('create_tasks', many)).value
    expect(first).toMatchObject({ succeeded: 2, failed: 1 })
    expect(first.results[1]).toMatchObject({ title: 'a2', ok: false })
    const again = (await use('create_tasks', many)).value
    expect(again.results.map((r: Json) => r.id)).toEqual(first.results.map((r: Json) => r.id))
    expect((await use('search_tasks', { query: 'a1' })).value.total).toBe(1)
    const list = (await use('create_list', { name: 'New', client_key: 'request-0003' })).value
    expect((await use('create_list', { name: 'New', client_key: 'request-0003' })).value).toMatchObject({ already_existed: true, list: { id: list.list.id, icon: 'list' } })
  })

  test('everything overdue moves to tomorrow and keeps its times', async () => {
    const c = await assistant(ALL)
    const { use, api } = c
    const day = (n: number) => new Date(Date.now() + n * 86_400_000).toLocaleDateString('sv', { timeZone: 'Europe/Vilnius' })
    await use('create_task', { title: 'late', due_date: `${day(-3)}T10:15`, remind_at: `${day(-3)}T10:00` })
    const bare = (await use('create_task', { title: 'no date' })).value.task.id
    const { tasks, total } = (await use('list_tasks', { view: 'overdue' })).value
    expect(total).toBe(tasks.length)
    const ids = tasks.map((t: Json) => t.id)
    const moved = (await use('reschedule_tasks', { task_ids: [...ids, bare, ids[0]], to_date: day(1) })).value
    expect(moved).toMatchObject({ succeeded: ids.length + 1, failed: 0 })
    const late = moved.results.find((r: Json) => r.task.title === 'late').task
    expect(late.due_date).toStartWith(`${day(1)}T10:15`)
    expect(late.remind_at).toStartWith(`${day(1)}T10:00`)
    expect(moved.results.find((r: Json) => r.id === bare).task.due_date).toStartWith(`${day(1)}T23:59`)
    expect((await use('list_tasks', { view: 'overdue' })).value.total).toBe(0)
    const shifted = (await use('reschedule_tasks', { task_ids: [late.id], shift_days: 1, move_reminder: false })).value.results[0]
    expect(shifted.task.due_date).toStartWith(`${day(2)}T10:15`)
    expect(shifted.warnings.join()).toContain('did not move')
    expect((await use('reschedule_tasks', { task_ids: [late.id], to_time: '18:30' })).value.results[0].task.due_date).toStartWith(`${day(2)}T18:30`)
    expect((await api(`/tasks/${late.id}`)).status).toBe(200)
  })

  test('filters, accents and other timezones', async () => {
    const { use } = await assistant(ALL)
    const made = (await use('create_task', { title: 'Reunión con Íñigo', due_date: '2099-05-10T09:00', timezone: 'America/New_York', priority: 'high', tags: ['Trabajo'] })).value
    expect(made.task.due_date).toBe('2099-05-10T16:00:00+03:00')
    expect((await use('search_tasks', { query: 'inigo REUNION' })).value.tasks[0].id).toBe(made.task.id)
    expect((await use('search_tasks', { query: 'inigo banana' })).value.total).toBe(0)
    expect((await use('search_tasks', { query: '100%_' })).value.total).toBe(0)
    const by = async (args: Json) => (await use('list_tasks', args)).value.tasks.map((t: Json) => t.id)
    expect(await by({ due_from: '2099-05-10', due_to: '2099-05-10', priority: 'high', tag: 'trabajo' })).toEqual([made.task.id])
    expect(await by({ due_from: '2099-05-11' })).toEqual([])
    expect((await use('create_task', { title: 'x', due_date: '2099-02-30' })).error).toBe(true)
    expect((await use('create_task', { title: 'x', timezone: 'Mars/Base', due_date: '2099-02-03' })).error).toBe(true)
  })

  test('last day of the month and safe completing', async () => {
    const { use } = await assistant(ALL)
    const rent = (await use('create_task', { title: 'rent', due_date: '2099-01-31T09:00', recurrence_rule: 'FREQ=MONTHLY;BYMONTHDAY=-1' })).value
    expect(rent.next_dates.map((d: string) => d.slice(0, 10))).toEqual(['2099-02-28', '2099-03-31', '2099-04-30'])
    const once = (await use('complete_task', { id: rent.task.id, due_date: rent.task.due_date })).value
    expect(once).toMatchObject({ moved_to_next_occurrence: true, task: { status: 'todo' } })
    const twice = (await use('complete_task', { id: rent.task.id, due_date: rent.task.due_date })).value
    expect(twice.task.due_date).toStartWith('2099-02-28')
    const plain = (await use('create_task', { title: 'plain' })).value.task.id
    const bulk = async () => (await use('complete_tasks', { task_ids: [plain, rent.task.id] })).value
    expect(await bulk()).toMatchObject({ succeeded: 1, failed: 1 })
    expect((await bulk()).results[0].task.status).toBe('done')
    expect((await use('update_tasks', { task_ids: [plain], status: 'todo' })).value.results[0].task.completed_at).toBeNull()
    expect((await use('create_task', { title: 'x', recurrence_rule: 'FREQ=DAILY;BYMONTH=2;BYMONTHDAY=30' })).error).toBe(true)
    const undated = { title: 'gym', recurrence_rule: 'FREQ=MONTHLY;BYMONTHDAY=-1', client_key: 'undated-0001' }
    const gym = (await use('create_task', undated)).value.task
    expect(gym.due_date).toContain('T23:59')
    expect((await use('create_task', undated)).value).toMatchObject({ already_existed: true, task: { id: gym.id } })
    const later = (await use('update_task', { id: (await use('create_task', { title: 'later' })).value.task.id, recurrence_rule: 'FREQ=DAILY' })).value.task
    expect(later.due_date).toContain('T23:59')
    expect((await use('update_task', { id: later.id, due_date: null })).value.task.due_date).toBeNull()
  })

  test('editing keeps what was not sent', async () => {
    const { use } = await assistant(ALL)
    const { id } = (await use('create_task', { title: 'trip', notes: 'one', due_date: '2099-06-01T12:00', remind_at: '2099-06-01T11:00', tags: ['a', 'b'] })).value.task
    const append = async () => (await use('update_task', { id, append_notes: 'two', add_tags: ['c'], remove_tags: ['A'] })).value.task
    expect(await append()).toMatchObject({ notes: 'one\ntwo', tags: ['b', 'c'], title: 'trip' })
    expect((await append()).notes).toBe('one\ntwo')
    expect((await use('update_task', { id, due_date: '2099-06-02T12:00' })).value.warnings.join()).toContain('did not move')
    expect((await use('update_tasks', { task_ids: [id], remind_minutes_before: 90 })).value.results[0].task.remind_at).toStartWith('2099-06-02T10:30')
    expect((await use('update_task', { id, remind_at: null })).value.task.remind_at).toBeNull()
    const hidden = (await use('create_task', { title: 'a\u202eb\u{e0041}c' })).value.task
    expect(hidden.title).toBe('abc')
  })

  test('bulk deletes need a fresh preview of the same items', async () => {
    const { use } = await assistant(ALL)
    const list = (await use('create_list', { name: 'Old' })).value.list.id
    const parent = (await use('create_task', { title: 'p', list_id: list, subtasks: ['s'] })).value.task.id
    const sub = (await use('get_task', { id: parent })).value.subtasks[0].id
    const other = (await use('create_task', { title: 'o', list_id: list })).value.task.id
    const preview = (await use('preview_delete', { task_ids: [parent, sub] })).value
    expect(preview.tasks_deleted).toBe(2)
    expect((await use('delete_tasks', { task_ids: [parent, sub, other], preview_id: preview.preview_id })).error).toBe(true)
    expect((await use('delete_tasks', { task_ids: [parent], preview_id: 'made up' })).error).toBe(true)
    const [stamp, mac] = preview.preview_id.split('.')
    expect((await use('delete_tasks', { task_ids: [parent, sub], preview_id: `${Number(stamp) + 9_000_000}.${mac}` })).error).toBe(true)
    expect((await use('delete_tasks', { task_ids: [parent, sub], preview_id: preview.preview_id })).value).toMatchObject({ succeeded: 2, failed: 0 })
    const whole = (await use('preview_delete', { list_id: list })).value
    await use('create_task', { title: 'added later', list_id: list })
    expect((await use('delete_list', { id: list, preview_id: whole.preview_id })).error).toBe(true)
    const fresh = (await use('preview_delete', { list_id: list })).value
    expect(fresh).toMatchObject({ tasks_deleted: 2, list: { name: 'Old' } })
    expect((await use('delete_list', { id: list, preview_id: fresh.preview_id })).value.deleted).toBe(true)
    const inbox = (await use('list_lists')).value.lists.find((l: Json) => l.is_inbox).id
    expect((await use('preview_delete', { list_id: inbox })).error).toBe(true)
  })

  test('a preview only fits the exact tasks it was made for', async () => {
    const { use } = await assistant(ALL)
    const list = (await use('create_list', { name: 'Swap' })).value.list.id
    const add = async (title: string, more: Json = {}) => (await use('create_task', { title, list_id: list, ...more })).value.task.id
    const [parent, going] = [await add('parent'), await add('going')]
    const sub = await add('sub', { parent_id: parent })
    const forList = async () => (await use('preview_delete', { list_id: list })).value.preview_id
    const forTask = async () => (await use('preview_delete', { task_ids: [parent] })).value.preview_id
    const refuses = async (whole: string, one: string) => {
      expect((await use('delete_list', { id: list, preview_id: whole })).error).toBe(true)
      expect((await use('delete_tasks', { task_ids: [parent], preview_id: one })).error).toBe(true)
    }
    let ids = [await forList(), await forTask()]
    await use('delete_task', { id: going })
    await use('delete_task', { id: sub })
    await add('came instead')
    const next = await add('other sub', { parent_id: parent })
    await refuses(ids[0], ids[1])
    ids = [await forList(), await forTask()]
    await use('update_task', { id: next, title: 'renamed' })
    await refuses(ids[0], ids[1])
    expect((await use('delete_tasks', { task_ids: [parent], preview_id: await forTask() })).value.succeeded).toBe(1)
    expect((await use('delete_list', { id: list, preview_id: await forList() })).value.deleted).toBe(true)
  })

  test('older habits still work and nothing is skipped silently', async () => {
    const { use } = await assistant(ALL)
    const make = (args: Json) => use('create_task', args)
    const task = (await make({ title: 'a', notes: 'buy oat milk', due_date: '2099-01-01T09:00', client_key: 'same key 1' })).value.task
    expect((await use('update_task', { id: task.id, append_notes: 'milk' })).value.task.notes).toBe('buy oat milk\nmilk')
    const again = (await use('update_task', { id: task.id, append_notes: 'milk' })).value
    expect(again.task.notes).toBe('buy oat milk\nmilk')
    expect(again.warnings[0]).toContain('Nothing was added')
    expect((await make({ title: 'a', due_date: '2099-01-01T09:00', client_key: 'same key 1' })).value.already_existed).toBe(true)
    expect((await make({ title: 'a', due_date: '2099-01-02T09:00', client_key: 'same key 1' })).error).toBe(true)
    expect((await use('update_task', { id: task.id, status: 'done' })).value.task.status).toBe('done')
    const list = (await use('create_list', { name: 'c', color: 'Orange' })).value.list
    expect(list.color).toMatch(/^#[0-9a-f]{6}$/)
    expect((await use('create_list', { name: 'd', color: 'banana' }).catch(() => ({ error: true }))).error).toBe(true)
    const pad = (await use('create_scratchpad', { content: 'xab' })).value.scratchpad.id
    expect((await use('update_scratchpad', { id: pad, append_content: 'ab' })).value.scratchpad.content).toBe('xab\nab')
    const same = (await use('update_scratchpad', { id: pad, append_content: 'ab' })).value
    expect(same.scratchpad.content).toBe('xab\nab')
    expect(same.warnings[0]).toContain('Nothing was added')
  })

  test.skipIf(!process.env.TEST_DATABASE_URL)('a preview notices new people in the list', async () => {
    const [{ use }, guest] = [await assistant(ALL), await demo()]
    const list = (await use('create_list', { name: 'Shared later' })).value.list.id
    const task = (await use('create_task', { title: 't', list_id: list })).value.task.id
    const whole = (await use('preview_delete', { list_id: list })).value.preview_id
    const one = (await use('preview_delete', { task_ids: [task] })).value.preview_id
    const db = postgres(process.env.TEST_DATABASE_URL!)
    await db`INSERT INTO list_members (list_id, user_id, role) VALUES (${list}, ${guest.user.id}, 'viewer')`
    await db.end()
    expect((await use('delete_list', { id: list, preview_id: whole })).error).toBe(true)
    expect((await use('delete_tasks', { task_ids: [task], preview_id: one })).error).toBe(true)
  })

  test('one date of a repeating task can change alone', async () => {
    const { use } = await assistant(ALL)
    const make = async () => (await use('create_task', {
      title: 'wash car', due_date: '2099-01-05T09:00', remind_at: '2099-01-05T08:00', recurrence_rule: 'FREQ=WEEKLY;BYDAY=MO',
    })).value.task.id
    const one = (await use('reschedule_tasks', { task_ids: [await make()], shift_days: 1, scope: 'this' })).value.results[0]
    expect(one.task.recurrence_rule).toBeNull()
    expect(one.task.remind_at).toStartWith('2099-01-06T08:00')
    expect((await use('search_tasks', { query: 'wash' })).value.tasks.find((t: Json) => t.recurrence_rule === 'FREQ=WEEKLY;BYDAY=MO').due_date)
      .toStartWith('2099-01-12T09:00')
    const later = (await use('update_task', { id: await make(), due_date: '2099-01-07T09:00', scope: 'later' })).value
    expect(later.task.recurrence_rule).toBe('FREQ=WEEKLY;BYDAY=WE')
    expect(later.warnings).toBeUndefined()
  })

  test('a task colour can be set, kept and cleared', async () => {
    const { use } = await assistant(ALL)
    const { id, color } = (await use('create_task', { title: 'c', color: 'blue' })).value.task
    expect(color).toBe('#3b82f6')
    expect((await use('update_task', { id, title: 'd' })).value.task.color).toBe('#3b82f6')
    expect((await use('update_tasks', { task_ids: [id], color: 'red' })).value.results[0].task.color).toBe('#ef4444')
    expect((await use('update_task', { id, color: 'nope' })).error).toBe(true)
    expect((await use('update_task', { id, color: null })).value.task.color).toBeNull()
  })

  test('done sent twice finishes a repeating task once', async () => {
    const { use } = await assistant(ALL)
    const make = async (due_date: string) => (await use('create_task', { title: 'r', due_date, recurrence_rule: 'FREQ=DAILY' })).value.task.id
    for (const id of [await make('2020-01-01T23:59'), await make('2020-01-01T00:00')]) {
      const first = (await use('update_task', { id, status: 'done' })).value.task
      const second = await use('update_task', { id, status: 'done' })
      expect(second.error).toBe(true)
      expect(second.value).toContain('Not changed')
      expect((await use('get_task', { id })).value.task.due_date).toBe(first.due_date)
      expect((await use('complete_tasks', { task_ids: [id] })).value.failed).toBe(1)
    }
  })

  test('limits hold', async () => {
    const { use } = await assistant(ALL)
    const ids = Array.from({ length: 51 }, newId)
    expect((await use('complete_tasks', { task_ids: ids }).catch(() => ({ error: true }))).error).toBe(true)
    const calls = await Promise.all(Array.from({ length: 21 }, () => use('complete_tasks', { task_ids: ids.slice(0, 50) })))
    expect(calls.filter((c) => c.error).map((c) => c.value)).toEqual([expect.stringContaining('Too much in one minute')])
  })

  test.skipIf(!process.env.TEST_DATABASE_URL)('searches of one person do not slow down others', async () => {
    const [heavy, other] = [await assistant(ALL), await assistant(ALL)]
    const list = (await heavy.use('create_list', { name: 'Big' })).value.list.id
    const db = postgres(process.env.TEST_DATABASE_URL!)
    await db`INSERT INTO tasks (list_id, created_by, title, notes, position)
      SELECT ${list}, ${heavy.user.id}, 'Ąžuolas ' || n, repeat(md5(n::text) || ' šaltinis ', 400), n FROM generate_series(1, 1500) n`
    await db.end()
    const batch = (n: number) => fetch(`${BASE}/mcp`, {
      method: 'POST',
      headers: {
        Authorization: `Bearer ${heavy.tokens.access_token}`, 'Content-Type': 'application/json',
        Accept: 'application/json, text/event-stream', 'MCP-Protocol-Version': '2025-03-26',
      },
      body: JSON.stringify(Array.from({ length: n }, (_, id) => ({
        jsonrpc: '2.0', id, method: 'tools/call',
        params: { name: 'search_tasks', arguments: { query: 'azuolas saltinis nera kazko tokio cia visai niekur kitur zodis' } },
      }))),
    })
    expect((await batch(25)).status).toBe(400)
    const running = batch(10).then(async (r) => [r.status, await r.text()] as const)
    await Bun.sleep(200)
    const from = performance.now()
    expect((await other.use('list_lists')).error).toBeFalsy()
    expect((await other.use('search_tasks', { query: 'zebra' })).error).toBeFalsy()
    expect(performance.now() - from).toBeLessThan(1500)
    const [status, text] = await running
    expect(status).toBe(200)
    expect(text.match(/total/g)!.length).toBeGreaterThan(0)
    const found = (await heavy.use('search_tasks', { query: 'azuolas 77' })).value
    expect(found.tasks[0].title).toContain('Ąžuolas')
    const many = await Promise.all(Array.from({ length: 80 }, () => heavy.use('search_tasks', { query: 'zz' })))
    expect(many.some((r) => r.error)).toBe(true)
  }, 60_000)

  test.skipIf(!process.env.TEST_DATABASE_URL)('many people searching at once do not block the rest', async () => {
    const people = await Promise.all(Array.from({ length: 24 }, () => assistant(ALL)))
    const other = await assistant(ALL)
    const list = (await people[0].use('create_list', { name: 'Big' })).value.list.id
    const db = postgres(process.env.TEST_DATABASE_URL!)
    await db`INSERT INTO tasks (list_id, title, notes, position)
      SELECT ${list}, 'Big ' || n, repeat(md5(n::text) || ' a ', 550), n FROM generate_series(1, 2000) n`
    for (const p of people.slice(1)) await db`INSERT INTO list_members (list_id, user_id, role) VALUES (${list}, ${p.user.id}, 'viewer')`
    let worst = 0
    let busy = true
    const watch = (async () => {
      while (busy) {
        const from = performance.now()
        expect((await other.use('list_lists')).error).toBeFalsy()
        worst = Math.max(worst, performance.now() - from)
        await Bun.sleep(100)
      }
    })()
    const all = await Promise.all(people.map((p) => p.use('search_tasks', { query: 'a a a a a a a a nothere' })))
    busy = false
    await watch
    expect(all.filter((r) => r.error && r.value.includes('busy')).length).toBeGreaterThanOrEqual(18)
    expect(worst).toBeLessThan(700)
    await db`DELETE FROM lists WHERE id = ${list}`
    await db.end()
    expect((await other.use('search_tasks', { query: 'zebra' })).error).toBeFalsy()
  }, 60_000)

  test('impossible repeats do not hold up others', async () => {
    const { use } = await assistant(ALL)
    let worst = 0
    let busy = true
    const watch = (async () => {
      while (busy) {
        const from = performance.now()
        await fetch(`${BASE}/health`)
        worst = Math.max(worst, performance.now() - from)
      }
    })()
    const bad = { title: 'x', recurrence_rule: 'FREQ=DAILY;BYMONTH=2;BYMONTHDAY=30' }
    const { value } = await use('create_tasks', { tasks: Array.from({ length: 20 }, () => bad) })
    busy = false
    await watch
    expect(value.failed).toBe(20)
    expect(worst).toBeLessThan(700)
    const leap = { title: 'y', due_date: '2027-02-01T09:00', recurrence_rule: 'FREQ=YEARLY;INTERVAL=4;BYMONTH=2;BYMONTHDAY=29' }
    expect((await use('create_task', leap)).error).toBe(true)
    const calls = await Promise.all(Array.from({ length: 5 }, () => use('create_tasks', { tasks: Array.from({ length: 20 }, () => bad) })))
    expect(calls.some((c) => c.error && c.value.includes('in one minute'))).toBe(true)
  })

  test('moving, lists, tags and scratchpads', async () => {
    const { use } = await assistant(ALL)
    const list = (await use('create_list', { name: 'Garden', color: '#22c55e', icon: 'leaf' })).value.list
    const { id } = (await use('create_task', { title: 'dig', subtasks: ['spade'], tags: ['outside'] })).value.task
    expect((await use('move_tasks', { task_ids: [id], list_id: list.id })).value.results[0].task).toMatchObject({ list_name: 'Garden', tags: ['outside'], subtask_count: 1 })
    expect((await use('update_list', { id: list.id, name: 'Yard' })).value.list).toMatchObject({ name: 'Yard', icon: 'leaf', open_tasks: 2 })
    const tag = (await use('list_tags')).value.tags.find((t: Json) => t.name === 'outside').id
    expect((await use('delete_tag', { id: tag })).value.deleted).toBe(true)
    expect((await use('get_task', { id })).value.task.tags).toEqual([])
    const pad = (await use('create_scratchpad', { title: 'Plans', content: 'one' })).value.scratchpad.id
    expect((await use('update_scratchpad', { id: pad, append_content: 'two' })).value.scratchpad.content).toBe('one\ntwo')
    expect((await use('delete_scratchpad', { id: pad })).value.deleted).toBe(true)
    expect((await use('get_scratchpad', { id: pad })).error).toBe(true)
    expect((await use('get_current_time')).value).toMatchObject({ timezone: 'Europe/Vilnius', timezone_is_set: true })
  })
})
