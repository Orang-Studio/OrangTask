import sql from '../db/client.js'
import { fromWall, toWall } from '../lib/timezone.js'
import { getInboxId } from './inbox.js'
import TEXT from './demoTexts.json'

export const DEMO_DAYS = 7
const DEMO_EMAIL = 'demo-%@guest.orangtask.local'

export async function createDemoUser(langInput: unknown, tz: string) {
  const s = Object.hasOwn(TEXT, String(langInput)) ? TEXT[langInput as keyof typeof TEXT] : TEXT.en
  const [user] = await sql`
    INSERT INTO users (email, name, timezone)
    VALUES (${`demo-${crypto.randomUUID()}@guest.orangtask.local`}, ${s.user}, ${tz})
    RETURNING *
  `
  const at = (days: number, hour: number, minute = 0) => {
    const wall = toWall(new Date(), tz)
    wall.setUTCDate(wall.getUTCDate() + days)
    wall.setUTCHours(hour, minute, 0, 0)
    return fromWall(wall, tz)
  }
  const list = async (name: string, color: string, icon: string, position: number): Promise<string> => {
    const [row] = await sql`
      INSERT INTO lists (owner_id, name, color, icon, position)
      VALUES (${user.id}, ${name}, ${color}, ${icon}, ${position}) RETURNING id
    `
    return row.id
  }
  let position = 0
  const task = async (listId: string, title: string, extra: Record<string, unknown> = {}): Promise<string> => {
    const [row] = await sql`
      INSERT INTO tasks ${sql({ list_id: listId, created_by: user.id, title, position: position++, ...extra } as Record<string, any>)}
      RETURNING id
    `
    return row.id
  }

  const inbox = await getInboxId(user.id)
  const work = await list(s.work, '#f97316', 'briefcase', 0)
  const home = await list(s.home, '#22c55e', 'home', 1)
  const shopping = await list(s.shopping, '#3b82f6', 'cart', 2)

  await task(inbox, s.today1, { due_date: at(0, 23, 59), notes: s.note })
  const report = await task(work, s.today2, { due_date: at(0, 23, 30), priority: 'high' })
  const launch = await task(work, s.launch, { due_date: at(3, 12), priority: 'medium', start_date: at(1, 9) })
  await task(work, s.sub1, { parent_id: launch, status: 'done', completed_at: new Date() })
  await task(work, s.sub2, { parent_id: launch })
  await task(work, s.sub3, { parent_id: launch })
  await task(home, s.overdue, { due_date: at(-2, 18), priority: 'high' })
  await task(home, s.call, { due_date: at(1, 10), remind_at: at(1, 9, 30) })
  await task(home, s.plants, { due_date: at(2, 19), recurrence_rule: 'FREQ=WEEKLY;INTERVAL=1' })
  await task(home, s.birthday, { due_date: at(20, 9), remind_at: at(20, 9), recurrence_rule: 'FREQ=YEARLY' })
  await task(shopping, s.milk)
  await task(shopping, s.bread, { status: 'done', completed_at: new Date() })
  await task(shopping, s.coffee, { priority: 'low' })

  const [tag] = await sql`INSERT INTO tags (owner_id, name, color) VALUES (${user.id}, ${s.tag}, '#ef4444') RETURNING id`
  await sql`INSERT INTO task_tags (task_id, tag_id) VALUES (${report}, ${tag.id})`
  await sql`INSERT INTO scratchpads (user_id, title, content, position) VALUES (${user.id}, ${s.pad}, ${s.padText}, 0)`
  return user
}

export async function deleteOldDemos() {
  await sql`
    DELETE FROM users WHERE email LIKE ${DEMO_EMAIL} AND created_at < now() - make_interval(days => ${DEMO_DAYS})
  `
}
