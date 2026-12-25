#!/usr/bin/env node

import { McpServer } from '@modelcontextprotocol/sdk/server/mcp.js'
import { StdioServerTransport } from '@modelcontextprotocol/sdk/server/stdio.js'
import { z } from 'zod'

const BASE = (process.env.ORANGTASK_API_URL || 'https://task.oranges.lt').replace(/\/+$/, '')
const KEY = process.env.ORANGTASK_API_KEY

if (!KEY) {
  console.error('ORANGTASK_API_KEY is not set, generate one in Settings > Integrations')
  process.exit(1)
}

async function api(path, { method = 'GET', body } = {}) {
  const res = await fetch(`${BASE}/api${path}`, {
    method,
    headers: {
      Authorization: `Bearer ${KEY}`,
      ...(body ? { 'Content-Type': 'application/json' } : {}),
    },
    body: body ? JSON.stringify(body) : undefined,
  })
  const text = await res.text()
  let data
  try {
    data = text ? JSON.parse(text) : null
  } catch {
    data = { raw: text }
  }
  if (!res.ok) {
    const msg = data?.error || res.statusText
    throw new Error(`${method} ${path} failed (${res.status}): ${msg}`)
  }
  return data
}

const ok = (v) => ({ content: [{ type: 'text', text: JSON.stringify(v, null, 2) }] })
const fail = (e) => ({ content: [{ type: 'text', text: `error: ${e.message}` }], isError: true })
const wrap = (fn) => async (args) => {
  try {
    return ok(await fn(args))
  } catch (e) {
    return fail(e)
  }
}

const slimTask = (t) => ({
  id: t.id,
  title: t.title,
  status: t.status,
  priority: t.priority,
  color: t.color,
  due_date: t.due_date,
  remind_at: t.remind_at,
  recurrence_rule: t.recurrence_rule,
  list_id: t.list_id,
  list_name: t.list_name,
  assignee: t.assignee_name,
  tags: t.tag_names?.filter(Boolean) ?? [],
  subtask_count: t.subtask_count != null ? Number(t.subtask_count) : undefined,
  notes: t.notes ? String(t.notes).slice(0, 300) : undefined,
})

const READ = { readOnlyHint: true, destructiveHint: false, openWorldHint: false }
const ADD = { readOnlyHint: false, destructiveHint: false, openWorldHint: false }
const CHANGE = { readOnlyHint: false, destructiveHint: true, openWorldHint: false }

const DATE = 'ISO 8601 with an offset, like 2027-03-14T09:00:00-03:00, without one it is read as UTC'
const REPEAT = 'RRULE like FREQ=WEEKLY;BYDAY=MO,TH, the last day of each month is FREQ=MONTHLY;BYMONTHDAY=-1'
const CLIENT_KEY = z.string().min(8).max(120).optional().describe('any new text per request, send the same one on a retry so nothing is added twice')

const server = new McpServer({ name: 'orangtask', version: '0.4.0' })

server.registerTool(
  'list_tasks',
  {
    title: 'List tasks',
    annotations: READ,
    description:
      'Read tasks from a smart view (today, week, overdue, assigned, all) or from one list by id. ' +
      'Defaults to the today view.',
    inputSchema: {
      view: z.enum(['today', 'week', 'overdue', 'assigned', 'all']).optional(),
      list_id: z.string().optional(),
    },
  },
  wrap(async ({ view, list_id }) => {
    const q = list_id ? `?listId=${encodeURIComponent(list_id)}` : `?smart=${view || 'today'}`
    const { tasks } = await api(`/tasks${q}`)
    return (tasks || []).map(slimTask)
  })
)

server.registerTool(
  'list_subtasks',
  {
    title: 'List subtasks',
    annotations: READ,
    description:
      'Read the subtasks nested under one parent task. Both ids come from list_tasks or search_tasks output. ' +
      'The other task tools only ever return top level tasks, so use this on any task whose subtask_count is above zero.',
    inputSchema: {
      list_id: z.string().describe('list_id of the parent task'),
      parent_id: z.string().describe('id of the parent task'),
    },
  },
  wrap(async ({ list_id, parent_id }) => {
    const q = `?listId=${encodeURIComponent(list_id)}&parentId=${encodeURIComponent(parent_id)}`
    const { tasks } = await api(`/tasks${q}`)
    return (tasks || []).map(slimTask)
  })
)

server.registerTool(
  'search_tasks',
  {
    title: 'Search tasks',
    annotations: READ,
    description: 'Full text and substring search across task titles and notes, needs at least 2 characters.',
    inputSchema: { query: z.string().min(2) },
  },
  wrap(async ({ query }) => {
    const { results } = await api(`/search?q=${encodeURIComponent(query)}`)
    return (results || []).map(slimTask)
  })
)

server.registerTool(
  'get_task',
  {
    title: 'Get task',
    annotations: READ,
    description: 'One task with its full notes.',
    inputSchema: { id: z.string() },
  },
  wrap(async ({ id }) => {
    const { task } = await api(`/tasks/${encodeURIComponent(id)}`)
    return { ...slimTask(task), start_date: task.start_date, parent_id: task.parent_id, notes: task.notes }
  })
)

server.registerTool(
  'move_task',
  {
    title: 'Move task to a list',
    annotations: CHANGE,
    description: 'Move a task and its subtasks to another list. People who are not in the new list are no longer assigned.',
    inputSchema: { id: z.string(), list_id: z.string().describe('target from list_lists') },
  },
  wrap(async ({ id, list_id }) =>
    slimTask((await api(`/tasks/${encodeURIComponent(id)}/move`, { method: 'POST', body: { list_id } })).task))
)

server.registerTool(
  'create_task',
  {
    title: 'Create task',
    annotations: ADD,
    description:
      'Add a task. Without list_id it goes to the inbox, outside all lists. ' +
      'Pass parent_id to nest the new task under an existing one as a subtask.',
    inputSchema: {
      list_id: z.string().optional(),
      title: z.string(),
      parent_id: z
        .string()
        .optional()
        .describe('id of the parent task, must live in the same list; omit for a top level task'),
      notes: z.string().optional(),
      priority: z.enum(['none', 'low', 'medium', 'high']).optional(),
      color: z.string().optional().describe('hex like #f97316'),
      due_date: z.string().optional().describe(DATE),
      start_date: z.string().optional().describe(DATE),
      remind_at: z.string().optional().describe(`exact minute the phone rings, ${DATE}`),
      assigned_to: z.string().optional().describe('user id, must be a member of the list'),
      recurrence_rule: z.string().optional().describe(REPEAT),
      client_key: CLIENT_KEY,
    },
  },
  wrap(async (args) => slimTask((await api('/tasks', { method: 'POST', body: args })).task))
)

server.registerTool(
  'update_task',
  {
    title: 'Update task',
    annotations: CHANGE,
    description:
      'Change fields on an existing task. Only the fields you pass are touched, their old value is replaced and null clears it. ' +
      'Set parent_id to nest the task under another one, or null to pull it back up to the top level.',
    inputSchema: {
      id: z.string(),
      parent_id: z
        .string()
        .nullable()
        .optional()
        .describe('new parent task id, must be in the same list; null promotes the task to top level'),
      title: z.string().optional(),
      notes: z.string().optional(),
      priority: z.enum(['none', 'low', 'medium', 'high']).optional(),
      color: z.string().nullable().optional().describe('hex like #f97316'),
      status: z.enum(['todo', 'doing', 'done']).optional(),
      due_date: z.string().nullable().optional().describe(DATE),
      start_date: z.string().nullable().optional(),
      remind_at: z.string().nullable().optional().describe('does not follow due_date by itself'),
      assigned_to: z.string().nullable().optional(),
      recurrence_rule: z.string().nullable().optional().describe(REPEAT),
      scope: z
        .enum(['this', 'later'])
        .optional()
        .describe('for a repeating task, this changes only the current date and later changes the following ones too'),
    },
  },
  wrap(async ({ id, ...body }) => {
    if (!Object.keys(body).length) throw new Error('pass at least one field to change')
    return slimTask((await api(`/tasks/${encodeURIComponent(id)}`, { method: 'PATCH', body })).task)
  })
)

server.registerTool(
  'complete_task',
  {
    title: 'Complete task',
    annotations: CHANGE,
    description: 'Mark a task done. A recurring task rolls forward to its next occurrence.',
    inputSchema: { id: z.string() },
  },
  wrap(async ({ id }) => api(`/tasks/${encodeURIComponent(id)}/complete`, { method: 'POST' }))
)

server.registerTool(
  'uncomplete_task',
  {
    title: 'Uncomplete task',
    annotations: CHANGE,
    description: 'Move a done task back to todo.',
    inputSchema: { id: z.string() },
  },
  wrap(async ({ id }) => api(`/tasks/${encodeURIComponent(id)}/uncomplete`, { method: 'POST' }))
)

server.registerTool(
  'delete_task',
  {
    title: 'Delete task',
    annotations: CHANGE,
    description: 'Permanently delete a task and its subtasks. This cannot be undone.',
    inputSchema: { id: z.string() },
  },
  wrap(async ({ id }) => api(`/tasks/${encodeURIComponent(id)}`, { method: 'DELETE' }))
)

server.registerTool(
  'list_lists',
  {
    title: 'List lists',
    annotations: READ,
    description: 'Every list the user owns or has been shared into, with ids for the task tools.',
    inputSchema: {},
  },
  wrap(async () => {
    const { lists } = await api('/lists?inbox=1')
    return (lists || []).map((l) => ({
      id: l.id,
      name: l.name,
      icon: l.icon,
      color: l.color,
      is_shared: l.is_shared,
      role: l.my_role,
    }))
  })
)

server.registerTool(
  'create_list',
  {
    title: 'Create list',
    annotations: ADD,
    description: 'Create a new list owned by the user.',
    inputSchema: {
      name: z.string(),
      color: z.string().optional(),
      icon: z.string().optional(),
      client_key: CLIENT_KEY,
    },
  },
  wrap(async (args) => (await api('/lists', { method: 'POST', body: { icon: 'list', ...args } })).list)
)

server.registerTool(
  'list_tags',
  { title: 'List tags', description: 'All tags defined by the user.', annotations: READ, inputSchema: {} },
  wrap(async () => (await api('/tags')).tags)
)

await server.connect(new StdioServerTransport())
