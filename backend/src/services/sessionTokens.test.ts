import { afterAll, beforeAll, beforeEach, describe, expect, test } from 'bun:test'
import { randomUUID } from 'crypto'
import { readFileSync } from 'fs'
import postgres, { type Sql } from 'postgres'
import { createSessionTokens, InvalidSessionError, validCompanionDeviceId } from './sessionTokens.js'

test('companion device IDs accept installation/node identifiers and reject malformed or oversized values', () => {
  expect(validCompanionDeviceId('d695a530-530d-4ecb-b1ca-716e9d589cb4')).toBe(true)
  expect(validCompanionDeviceId('watch:abc_123')).toBe(true)
  for (const value of [null, '', 'watch with spaces', '../watch', 'a'.repeat(129)]) {
    expect(validCompanionDeviceId(value)).toBe(false)
  }
})

// This suite never connects to the application's DATABASE_URL. Supply an
// isolated PostgreSQL database explicitly; every run uses a temporary schema.
const databaseUrl = process.env.COMPANION_TEST_DATABASE_URL
describe.skipIf(!databaseUrl)('phone-owned companion sessions (PostgreSQL)', () => {
  let admin: Sql
  let sql: Sql
  let tokens: ReturnType<typeof createSessionTokens>
  let userId: string
  const schema = `companion_test_${randomUUID().replaceAll('-', '')}`

  beforeAll(async () => {
    admin = postgres(databaseUrl!, { max: 1, onnotice: () => {} })
    await admin.unsafe(`CREATE SCHEMA "${schema}"`)
    sql = postgres(databaseUrl!, { max: 8, connection: { search_path: schema }, onnotice: () => {} })
    for (const migration of ['001_initial.sql', '002_refresh_tokens_pin.sql', '012_companion_sessions.sql']) {
      await sql.unsafe(readFileSync(new URL(`../db/migrations/${migration}`, import.meta.url), 'utf8'))
    }
    tokens = createSessionTokens(sql)
  })

  beforeEach(async () => {
    await sql`TRUNCATE TABLE users CASCADE`
    const [user] = await sql`
      INSERT INTO users (email, name, pin_hash) VALUES ('watch@example.test', 'Watch user', 'phone-pin-hash') RETURNING id
    `
    userId = user.id
  })

  afterAll(async () => {
    if (sql) await sql.end()
    if (admin) {
      await admin.unsafe(`DROP SCHEMA IF EXISTS "${schema}" CASCADE`)
      await admin.end()
    }
  })

  test('issues an independent watch pair and preserves the authenticated user', async () => {
    const phone = await tokens.createTokenPair(userId)
    const watch = await tokens.companion(userId, phone.accessToken, phone.refreshToken, 'watch-one')
    expect(watch.refreshToken).not.toBe(phone.refreshToken)
    expect(watch.accessToken).not.toBe(phone.accessToken)
    expect(watch.user.id).toBe(userId)
    expect(watch.user.pin_enabled).toBe(true)
    const [row] = await sql`
      SELECT child.parent_refresh_token_id, parent.id FROM refresh_tokens child
      JOIN refresh_tokens parent ON parent.id = child.parent_refresh_token_id
      WHERE child.token = ${watch.refreshToken} AND parent.token = ${phone.refreshToken}
    `
    expect(row.parent_refresh_token_id).toBe(row.id)
  })

  test('duplicate and concurrent deliveries reuse the watch refresh token without invalidating earlier access', async () => {
    const phone = await tokens.createTokenPair(userId)
    const watches = await Promise.all(Array.from({ length: 3 }, () =>
      tokens.companion(userId, phone.accessToken, phone.refreshToken, 'watch-one'),
    ))
    expect(new Set(watches.map((watch) => watch.refreshToken)).size).toBe(1)
    expect(new Set(watches.map((watch) => watch.accessToken)).size).toBe(3)
    const [count] = await sql`SELECT count(*)::int AS total FROM sessions WHERE token IN ${sql(watches.map((watch) => watch.accessToken))}`
    expect(count.total).toBe(3)
    const otherWatch = await tokens.companion(userId, phone.accessToken, phone.refreshToken, 'watch-two')
    expect(otherWatch.refreshToken).not.toBe(watches[0].refreshToken)
  })

  test('watch refresh is independent and renews persistently while keeping its refresh token stable', async () => {
    const phone = await tokens.createTokenPair(userId)
    const watch = await tokens.companion(userId, phone.accessToken, phone.refreshToken, 'watch-one')
    await sql`UPDATE refresh_tokens SET expires_at = now() + interval '1 day' WHERE token = ${watch.refreshToken}`
    const accessToken = await tokens.refresh(watch.refreshToken)
    expect(accessToken).not.toBe(watch.accessToken)
    const [refresh] = await sql`SELECT token, expires_at > now() + interval '364 days' AS renewed FROM refresh_tokens WHERE token = ${watch.refreshToken}`
    expect(refresh.token).toBe(watch.refreshToken)
    expect(refresh.renewed).toBe(true)
    expect((await sql`SELECT id FROM refresh_tokens WHERE token = ${phone.refreshToken}`).length).toBe(1)
  })

  test('phone logout revokes every watch refresh and access session including renewed tokens', async () => {
    const phone = await tokens.createTokenPair(userId)
    const watch = await tokens.companion(userId, phone.accessToken, phone.refreshToken, 'watch-one')
    const renewedAccess = await tokens.refresh(watch.refreshToken)
    await sql`DELETE FROM refresh_tokens WHERE token = ${phone.refreshToken}`
    expect((await sql`SELECT id FROM refresh_tokens WHERE user_id = ${userId}`).length).toBe(0)
    expect((await sql`SELECT id FROM sessions WHERE token IN ${sql([watch.accessToken, renewedAccess, phone.accessToken])}`).length).toBe(0)
    await expect(tokens.refresh(watch.refreshToken)).rejects.toBeInstanceOf(InvalidSessionError)
  })

  test('a watch cannot provision another watch, and an API key cannot replace the phone access session', async () => {
    const phone = await tokens.createTokenPair(userId)
    const watch = await tokens.companion(userId, phone.accessToken, phone.refreshToken, 'watch-one')
    await expect(tokens.companion(userId, watch.accessToken, watch.refreshToken, 'watch-two')).rejects.toBeInstanceOf(InvalidSessionError)
    await expect(tokens.companion(userId, watch.accessToken, phone.refreshToken, 'watch-two')).rejects.toBeInstanceOf(InvalidSessionError)
    await expect(tokens.companion(userId, 'ot_api_fake-key', phone.refreshToken, 'watch-two')).rejects.toBeInstanceOf(InvalidSessionError)
  })

  test('concurrent watch renewal and phone revocation never recreate a revoked session', async () => {
    const phone = await tokens.createTokenPair(userId)
    const watch = await tokens.companion(userId, phone.accessToken, phone.refreshToken, 'watch-one')
    const outcomes = await Promise.allSettled([
      tokens.refresh(watch.refreshToken),
      sql`DELETE FROM refresh_tokens WHERE token = ${phone.refreshToken}`,
    ])
    expect(outcomes[1].status).toBe('fulfilled')
    if (outcomes[0].status === 'rejected') expect(outcomes[0].reason).toBeInstanceOf(InvalidSessionError)
    expect((await sql`SELECT id FROM refresh_tokens WHERE user_id = ${userId}`).length).toBe(0)
    expect((await sql`SELECT id FROM sessions WHERE user_id = ${userId}`).length).toBe(0)
  })

  test('rejects cross-account parents and mismatched phone session families', async () => {
    const phone = await tokens.createTokenPair(userId)
    const otherPhone = await tokens.createTokenPair(userId)
    const [otherUser] = await sql`INSERT INTO users (email, name) VALUES ('other@example.test', 'Other') RETURNING id`
    const otherAccount = await tokens.createTokenPair(otherUser.id)
    await expect(tokens.companion(userId, phone.accessToken, otherAccount.refreshToken, 'watch-one')).rejects.toBeInstanceOf(InvalidSessionError)
    await expect(tokens.companion(userId, phone.accessToken, otherPhone.refreshToken, 'watch-one')).rejects.toBeInstanceOf(InvalidSessionError)
  })

  test('rejects expired parent/access and revoked refresh tokens', async () => {
    const phone = await tokens.createTokenPair(userId)
    await sql`UPDATE sessions SET expires_at = now() - interval '1 second' WHERE token = ${phone.accessToken}`
    await expect(tokens.companion(userId, phone.accessToken, phone.refreshToken, 'watch-one')).rejects.toBeInstanceOf(InvalidSessionError)
    await sql`UPDATE refresh_tokens SET expires_at = now() - interval '1 second' WHERE token = ${phone.refreshToken}`
    await expect(tokens.refresh(phone.refreshToken)).rejects.toBeInstanceOf(InvalidSessionError)
  })

  test('accepts a legacy phone access session with its same-user refresh token', async () => {
    const phone = await tokens.createTokenPair(userId)
    await sql`UPDATE sessions SET refresh_token_id = NULL WHERE token = ${phone.accessToken}`
    const watch = await tokens.companion(userId, phone.accessToken, phone.refreshToken, 'watch-one')
    expect(watch.user.id).toBe(userId)
    expect(watch.refreshToken).not.toBe(phone.refreshToken)
  })
})
