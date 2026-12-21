import sql from '../db/client.js'
import { fromWall, toWall } from '../lib/timezone.js'
import { getInboxId } from './inbox.js'

export const DEMO_DAYS = 7
const DEMO_EMAIL = 'demo-%@guest.orangtask.local'

type Lang = 'en' | 'lt' | 'es'

const TEXT: Record<Lang, Record<string, string>> = {
  en: {
    user: 'Demo', work: 'Work', home: 'Home', shopping: 'Shopping', tag: 'important',
    today1: 'Try adding a task below', today2: 'Send the weekly report', overdue: 'Pay the electricity bill',
    launch: 'Prepare the product launch', sub1: 'Write the announcement', sub2: 'Take screenshots', sub3: 'Book the meeting room',
    call: 'Call the dentist', birthday: "Mum's birthday", plants: 'Water the plants', milk: 'Milk', bread: 'Bread', coffee: 'Coffee beans',
    note: 'Reorder lists by holding and dragging them.', pad: 'Ideas', padText: 'Scratchpads are for notes that are not tasks yet.',
  },
  lt: {
    user: 'Demo', work: 'Darbas', home: 'Namai', shopping: 'Pirkiniai', tag: 'svarbu',
    today1: 'Pabandykite pridėti užduotį apačioje', today2: 'Išsiųsti savaitės ataskaitą', overdue: 'Sumokėti už elektrą',
    launch: 'Paruošti produkto pristatymą', sub1: 'Parašyti pranešimą', sub2: 'Padaryti ekrano nuotraukas', sub3: 'Užsakyti susitikimų kambarį',
    call: 'Paskambinti odontologui', birthday: 'Mamos gimtadienis', plants: 'Palaistyti augalus', milk: 'Pienas', bread: 'Duona', coffee: 'Kavos pupelės',
    note: 'Sąrašus galite pertvarkyti palaikę ir tempdami.', pad: 'Idėjos', padText: 'Juodraščiai skirti užrašams, kurie dar nėra užduotys.',
  },
  es: {
    user: 'Demo', work: 'Trabajo', home: 'Casa', shopping: 'Compras', tag: 'importante',
    today1: 'Prueba a añadir una tarea abajo', today2: 'Enviar el informe semanal', overdue: 'Pagar la factura de la luz',
    launch: 'Preparar el lanzamiento del producto', sub1: 'Escribir el anuncio', sub2: 'Hacer capturas de pantalla', sub3: 'Reservar la sala de reuniones',
    call: 'Llamar al dentista', birthday: 'Cumpleaños de mamá', plants: 'Regar las plantas', milk: 'Leche', bread: 'Pan', coffee: 'Café en grano',
    note: 'Mantén pulsada una lista y arrástrala para cambiar el orden.', pad: 'Ideas', padText: 'Los borradores son para notas que aún no son tareas.',
  },
}

export async function createDemoUser(langInput: unknown, tz: string) {
  const lang: Lang = langInput === 'lt' || langInput === 'es' ? langInput : 'en'
  const s = TEXT[lang]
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
  const shopping = await list(s.shopping, '#3b82f6', 'shopping-cart', 2)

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
