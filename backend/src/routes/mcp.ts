import { Hono } from 'hono'
import { cors } from 'hono/cors'
import { McpServer, createMcpHandler } from '@modelcontextprotocol/server'
import { z } from 'zod'
import listsRoutes from './lists.js'
import searchRoutes from './search.js'
import tagsRoutes from './tags.js'
import tasksRoutes from './tasks.js'
import { rateLimit } from '../middleware/rateLimit.js'
import { ISSUER, verifyAccessToken } from '../services/oauth.js'
import { defaultTimezone, formatInZone, parseInZone } from '../lib/timezone.js'
import type { AppEnv, AppUser } from '../types.js'

const internal = new Hono<AppEnv>()
internal.route('/lists', listsRoutes)
internal.route('/tasks', tasksRoutes)
internal.route('/tags', tagsRoutes)
internal.route('/search', searchRoutes)

type Json = Record<string, any>

async function call(user: AppUser, path: string, method = 'GET', body?: Json): Promise<Json> {
  const res = await internal.request(path, {
    method,
    headers: body ? { 'Content-Type': 'application/json' } : {},
    body: body ? JSON.stringify(body) : undefined,
  }, { internalUser: user })
  const data = await res.json().catch(() => ({})) as Json
  if (!res.ok) throw new Error(data.error || `Request failed (${res.status})`)
  return data
}

const PRIORITY = z.enum(['none', 'low', 'medium', 'high'])
const ID = z.string().uuid()

const DUE = 'When it is due, ISO 8601. Without an offset it means the user\'s own clock, e.g. 2027-03-14T09:00. A bare date means the end of that day.'
const REMIND = 'Exact moment to alert the user, same format as due_date. Their phone rings and vibrates at this minute even when locked.'
const REPEAT = 'RRULE for repeating tasks, e.g. FREQ=YEARLY, FREQ=MONTHLY;BYMONTHDAY=1, FREQ=WEEKLY;BYDAY=MO,TH, FREQ=DAILY;INTERVAL=2. Set due_date to the first occurrence.'

function buildServer(user: AppUser, canWrite: boolean) {
  const tz = user.timezone || defaultTimezone()
  const show = (v: unknown) => (v ? formatInZone(new Date(v as string), tz) : null)

  const slim = (t: Json) => ({
    id: t.id,
    title: t.title,
    status: t.status,
    priority: t.priority,
    due_date: show(t.due_date),
    start_date: show(t.start_date),
    remind_at: show(t.remind_at),
    recurrence_rule: t.recurrence_rule ?? null,
    list_id: t.list_id,
    list_name: t.list_name,
    parent_id: t.parent_id ?? null,
    tags: t.tag_names?.filter(Boolean) ?? [],
    subtask_count: t.subtask_count != null ? Number(t.subtask_count) : undefined,
    notes: t.notes ?? null,
  })

  const dates = (args: Json) => {
    const out = { ...args }
    for (const key of ['due_date', 'start_date', 'remind_at']) {
      if (typeof out[key] !== 'string') continue
      const parsed = parseInZone(out[key], tz)
      if (!parsed) throw new Error(`${key} is not a valid date`)
      out[key] = parsed.toISOString()
    }
    return out
  }

  const run = async (fn: () => Promise<unknown>) => {
    try {
      const value = await fn()
      return { content: [{ type: 'text' as const, text: JSON.stringify(value, null, 2) }] }
    } catch (err) {
      return { content: [{ type: 'text' as const, text: `error: ${(err as Error).message}` }], isError: true }
    }
  }

  const server = new McpServer(
    { name: 'orangtask', title: 'OrangTask', version: '3.0.0', websiteUrl: ISSUER },
    {
      instructions:
        `Tasks and lists of ${user.name}. Their timezone is ${tz} and it is ${formatInZone(new Date(), tz)} there now. ` +
        'Times are returned in that timezone. Look a task up with search_tasks or list_tasks before changing it.',
    },
  )
  const read = { readOnlyHint: true, openWorldHint: false }
  const write = { readOnlyHint: false, destructiveHint: false, openWorldHint: false }

  server.registerTool('list_tasks', {
    title: 'List tasks',
    description: 'Tasks from one list by list_id, or from a view: today, week, overdue, assigned, all. Defaults to today. Only top level tasks.',
    inputSchema: z.object({
      view: z.enum(['today', 'week', 'overdue', 'assigned', 'all']).optional(),
      list_id: ID.optional(),
      include_done: z.boolean().optional().describe('also return completed tasks'),
      offset: z.number().int().min(0).optional().describe('next_offset of the previous page'),
    }),
    annotations: read,
  }, ({ view, list_id, include_done, offset }) => run(async () => {
    const q = new URLSearchParams({ limit: '100', offset: String(offset ?? 0) })
    if (list_id) q.set('listId', list_id)
    else q.set('smart', view ?? 'today')
    const { tasks, nextOffset } = await call(user, `/tasks?${q}`)
    return {
      tasks: tasks.filter((t: Json) => include_done || t.status !== 'done').map(slim),
      next_offset: nextOffset,
    }
  }))

  server.registerTool('get_task', {
    title: 'Get task',
    description: 'Every field of one task together with its subtasks.',
    inputSchema: z.object({ id: ID }),
    annotations: read,
  }, ({ id }) => run(async () => {
    const { task } = await call(user, `/tasks/${id}`)
    const { tasks } = await call(user, `/tasks?listId=${task.list_id}&parentId=${id}`)
    return { ...slim(task), subtasks: tasks.map(slim) }
  }))

  server.registerTool('search_tasks', {
    title: 'Search tasks',
    description: 'Find tasks by words in the title or notes, at least 2 characters.',
    inputSchema: z.object({ query: z.string().min(2) }),
    annotations: read,
  }, ({ query }) => run(async () => {
    const { results } = await call(user, `/search?q=${encodeURIComponent(query)}`)
    return results.map((t: Json) => ({
      id: t.id, title: t.title, status: t.status, priority: t.priority,
      due_date: show(t.due_date), list_id: t.list_id, list_name: t.list_name,
    }))
  }))

  server.registerTool('list_lists', {
    title: 'List lists',
    description: 'Every list the user can open, with the ids the task tools need.',
    inputSchema: z.object({}),
    annotations: read,
  }, () => run(async () => {
    const { lists } = await call(user, '/lists?inbox=1')
    return lists.map((l: Json) => ({
      id: l.id, name: l.name, is_inbox: l.is_inbox, is_shared: l.is_shared, role: l.my_role, open_tasks: Number(l.task_count),
    }))
  }))

  server.registerTool('list_tags', {
    title: 'List tags',
    description: 'All tags of the user.',
    inputSchema: z.object({}),
    annotations: read,
  }, () => run(async () => (await call(user, '/tags')).tags))

  if (!canWrite) return server

  server.registerTool('create_task', {
    title: 'Create task',
    description: 'Add a task. Without list_id it goes to the inbox, outside all lists. Pass parent_id to make it a subtask.',
    inputSchema: z.object({
      title: z.string().min(1).max(500),
      list_id: ID.optional(),
      parent_id: ID.optional(),
      notes: z.string().optional(),
      priority: PRIORITY.optional(),
      due_date: z.string().optional().describe(DUE),
      start_date: z.string().optional().describe('ISO 8601, same rules as due_date'),
      remind_at: z.string().optional().describe(REMIND),
      recurrence_rule: z.string().optional().describe(REPEAT),
    }),
    annotations: write,
  }, (args) => run(async () => slim((await call(user, '/tasks', 'POST', dates(args))).task)))

  server.registerTool('update_task', {
    title: 'Edit task',
    description: 'Change a task. Only the fields you pass are touched, null clears a field.',
    inputSchema: z.object({
      id: ID,
      title: z.string().min(1).max(500).optional(),
      notes: z.string().nullable().optional(),
      priority: PRIORITY.optional(),
      status: z.enum(['todo', 'doing', 'done']).optional(),
      due_date: z.string().nullable().optional().describe(DUE),
      start_date: z.string().nullable().optional(),
      remind_at: z.string().nullable().optional().describe(REMIND),
      recurrence_rule: z.string().nullable().optional().describe(REPEAT),
      parent_id: ID.nullable().optional().describe('new parent in the same list, null for top level'),
    }),
    annotations: { ...write, idempotentHint: true },
  }, ({ id, ...fields }) => run(async () => {
    if (Object.keys(fields).length === 0) throw new Error('Pass at least one field to change')
    return slim((await call(user, `/tasks/${id}`, 'PATCH', dates(fields))).task)
  }))

  server.registerTool('complete_task', {
    title: 'Complete task',
    description: 'Mark a task done. A repeating task moves to its next date instead and stays open.',
    inputSchema: z.object({ id: ID }),
    annotations: write,
  }, ({ id }) => run(async () => {
    const { task, rolled } = await call(user, `/tasks/${id}/complete`, 'POST')
    return { ...slim(task), moved_to_next_occurrence: rolled }
  }))

  server.registerTool('uncomplete_task', {
    title: 'Reopen task',
    description: 'Move a completed task back to todo.',
    inputSchema: z.object({ id: ID }),
    annotations: write,
  }, ({ id }) => run(async () => slim((await call(user, `/tasks/${id}/uncomplete`, 'POST')).task)))

  server.registerTool('delete_task', {
    title: 'Delete task',
    description: 'Permanently delete a task and its subtasks. This cannot be undone.',
    inputSchema: z.object({ id: ID }),
    annotations: { ...write, destructiveHint: true },
  }, ({ id }) => run(() => call(user, `/tasks/${id}`, 'DELETE')))

  server.registerTool('create_list', {
    title: 'Create list',
    description: 'Create a new list.',
    inputSchema: z.object({ name: z.string().min(1).max(100), color: z.string().optional().describe('hex colour') }),
    annotations: write,
  }, (args) => run(async () => {
    const { list } = await call(user, '/lists', 'POST', args)
    return { id: list.id, name: list.name }
  }))

  return server
}

const handler = createMcpHandler(({ authInfo }) => {
  const user = authInfo?.extra?.user as AppUser
  return buildServer(user, authInfo!.scopes.includes('tasks:write'))
})

const app = new Hono<AppEnv>()

app.use('*', cors({
  origin: '*',
  allowMethods: ['GET', 'POST', 'DELETE', 'OPTIONS'],
  allowHeaders: ['*', 'Authorization'],
  exposeHeaders: ['WWW-Authenticate', 'Mcp-Session-Id', 'Mcp-Protocol-Version'],
}))

app.all('/', async (c, next) => {
  const token = /^Bearer\s+(\S+)$/i.exec(c.req.header('Authorization') ?? '')?.[1]
  const grant = token?.startsWith('oto_') ? await verifyAccessToken(token) : null
  if (!grant) {
    const reason = token ? 'error="invalid_token", error_description="The access token is invalid or expired", ' : ''
    c.header('WWW-Authenticate',
      `Bearer ${reason}resource_metadata="${ISSUER}/.well-known/oauth-protected-resource/mcp", scope="tasks:read tasks:write"`)
    return c.json({ error: 'unauthorized' }, 401)
  }
  c.set('mcpGrant', { token: token!, ...grant })
  await next()
}, rateLimit({ windowMs: 60_000, max: 240, keyPrefix: 'mcp', key: (c) => (c.get('mcpGrant') as Json).id }), async (c) => {
  const g = c.get('mcpGrant') as Json
  const user: AppUser = { id: g.id, email: g.email, name: g.name, avatar_url: g.avatar_url, timezone: g.timezone }
  return handler.fetch(c.req.raw, {
    authInfo: {
      token: g.token,
      clientId: g.client_id,
      scopes: g.scope.split(' '),
      expiresAt: Math.floor(new Date(g.expires_at).getTime() / 1000),
      extra: { user },
    },
  })
})

export default app
