import { createHash, randomBytes } from 'crypto'

// needs a running server with a throwaway database
export const BASE = process.env.INTEGRATION_TEST_URL

export type Json = Record<string, any>

export async function demo(lang = 'en', timezone = 'Europe/Vilnius') {
  const res = await fetch(`${BASE}/api/auth/demo`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json', 'X-Platform': 'android', 'X-Real-IP': randomBytes(8).toString('hex') },
    body: JSON.stringify({ lang, timezone }),
  })
  const data = await res.json() as Json
  const api = async (path: string, method = 'GET', body?: unknown) => {
    const r = await fetch(`${BASE}/api${path}`, {
      method,
      headers: { Authorization: `Bearer ${data.access_token}`, 'Content-Type': 'application/json' },
      body: body === undefined ? undefined : JSON.stringify(body),
    })
    return { status: r.status, data: await r.json() as Json }
  }
  return { user: data.user, api, token: data.access_token as string }
}

export const redirect = 'https://claude.ai/api/mcp/auth_callback'

export async function connect(scope = 'tasks:read tasks:write', person?: Awaited<ReturnType<typeof demo>>) {
  const { api, user } = person ?? await demo()
  const ip = { 'X-Real-IP': randomBytes(8).toString('hex') }
  const client = await (await fetch(`${BASE}/oauth/register`, {
    method: 'POST', headers: { 'Content-Type': 'application/json', ...ip },
    body: JSON.stringify({ client_name: 'Test', redirect_uris: [redirect] }),
  })).json() as Json
  const verifier = randomBytes(32).toString('base64url')
  const query = new URLSearchParams({
    response_type: 'code', client_id: client.client_id, redirect_uri: redirect, state: 's1', scope,
    code_challenge: createHash('sha256').update(verifier).digest('base64url'), code_challenge_method: 'S256',
    resource: `${BASE}/mcp`,
  })
  const auth = await fetch(`${BASE}/oauth/authorize?${query}`, { redirect: 'manual', headers: ip })
  const request = new URL(auth.headers.get('location')!).searchParams.get('request')
  const info = await api(`/oauth/requests/${request}`)
  if (info.data.host !== 'claude.ai') throw new Error('wrong host')
  const { data } = await api(`/oauth/requests/${request}/approve`, 'POST', { scopes: info.data.scopes })
  const back = new URL(data.url)
  const token = (body: Json) => fetch(`${BASE}/oauth/token`, { method: 'POST', body: new URLSearchParams(body as never) })
  const exchange = { grant_type: 'authorization_code', code: back.searchParams.get('code'), client_id: client.client_id, redirect_uri: redirect }
  return { api, user, client, token, exchange, verifier, back }
}

export const rpc = async (token: string, method: string, params: Json = {}) => {
  const res = await fetch(`${BASE}/mcp`, {
    method: 'POST',
    headers: {
      Authorization: `Bearer ${token}`, 'Content-Type': 'application/json',
      Accept: 'application/json, text/event-stream', 'MCP-Protocol-Version': '2025-11-25',
    },
    body: JSON.stringify({ jsonrpc: '2.0', id: 1, method, params }),
  })
  const raw = await res.text()
  const line = raw.split('\n').find((l) => l.startsWith('data: {'))
  return JSON.parse(line ? line.slice(6) : raw) as Json
}
export const tool = async (token: string, name: string, args: Json = {}) => {
  const { result } = await rpc(token, 'tools/call', { name, arguments: args })
  return { error: result.isError, value: result.isError ? result.content[0].text : result.structuredContent }
}

export async function assistant(scope?: string, person?: Awaited<ReturnType<typeof demo>>) {
  const c = await connect(scope, person)
  const tokens = await (await c.token({ ...c.exchange, code_verifier: c.verifier })).json() as Json
  const use = (name: string, args: Json = {}) => tool(tokens.access_token, name, args)
  return { ...c, tokens, use }
}
