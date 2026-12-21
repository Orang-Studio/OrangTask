import sql from '../db/client.js'

export async function getInboxId(userId: string): Promise<string> {
  const [existing] = await sql`SELECT id FROM lists WHERE owner_id = ${userId} AND is_inbox`
  if (existing) return existing.id
  const [created] = await sql`
    INSERT INTO lists (owner_id, name, color, icon, position, is_inbox)
    VALUES (${userId}, 'Inbox', '#f97316', 'inbox', -1, true)
    ON CONFLICT (owner_id) WHERE is_inbox DO UPDATE SET is_inbox = true
    RETURNING id
  `
  return created.id
}
