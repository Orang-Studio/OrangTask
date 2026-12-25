interface Found {
  title: string
  due: Date
  hasDay: boolean
}

const DAYS = ['domingo', 'lunes', 'martes', 'miercoles', 'jueves', 'viernes', 'sabado']
const MONTHS = [
  'enero', 'febrero', 'marzo', 'abril', 'mayo', 'junio', 'julio', 'agosto',
  'septiembre', 'octubre', 'noviembre', 'diciembre',
]
const DAY = DAYS.join('|')
const DAY_REPEAT = '(?:lunes|martes|miercoles|jueves|viernes|sabados?|domingos?)'
const ACCENTS: Record<string, string> = { á: 'a', é: 'e', í: 'i', ó: 'o', ú: 'u', ü: 'u', ñ: 'n' }

// same length as the input so positions stay valid
const fold = (text: string) => text.replace(/[áéíóúüñ]/gi, (c) => ACCENTS[c.toLowerCase()])

// old safari has no lookbehind so the space is group 1
const rx = (pattern: string) => new RegExp(`(^|\\s)${pattern}(?=$|[\\s.,;:!?])`, 'i')

const PRIORITIES: Array<[RegExp, 'low' | 'medium' | 'high']> = [
  [rx('(?:(?:con\\s+)?(?:prioridad\\s+alta|alta\\s+prioridad)|urgente|!alta)'), 'high'],
  [rx('(?:(?:con\\s+)?(?:prioridad\\s+media|media\\s+prioridad)|!media)'), 'medium'],
  [rx('(?:(?:con\\s+)?(?:prioridad\\s+baja|baja\\s+prioridad)|!baja)'), 'low'],
]

export function spanishPriority(text: string) {
  for (const [regex, level] of PRIORITIES) {
    const match = regex.exec(fold(text))
    if (match) return { level, match }
  }
  return null
}

const REPEATS: Array<[RegExp, string]> = [
  [rx('(?:(?:de\\s+)?lunes\\s+a\\s+viernes|entre\\s+semana|(?:cada\\s+dia|todos\\s+los\\s+dias)\\s+(?:habil(?:es)?|laborables?))'), 'FREQ=WEEKLY;BYDAY=MO,TU,WE,TH,FR'],
  [rx('(?:cada\\s+(?:dia|manana|tarde|noche)|todos\\s+los\\s+dias|todas\\s+las\\s+(?:mananas|tardes|noches)|diariamente|a\\s+diario)'), 'FREQ=DAILY'],
  [rx('(?:cada\\s+semana|todas\\s+las\\s+semanas|semanalmente)'), 'FREQ=WEEKLY'],
  [rx('(?:(?:el\\s+)?ultimo\\s+dia\\s+de\\s+(?:cada\\s+mes|todos\\s+los\\s+meses)|(?:cada\\s+ultimo\\s+dia|todos\\s+los\\s+ultimos\\s+dias)\\s+del\\s+mes)'), 'FREQ=MONTHLY;BYMONTHDAY=-1'],
  [rx('(?:cada\\s+mes|todos\\s+los\\s+meses|mensualmente)'), 'FREQ=MONTHLY'],
  [rx('(?:cada\\s+ano|todos\\s+los\\s+anos|anualmente)'), 'FREQ=YEARLY'],
]
const DAY_REPEATS = rx(`(?:todos\\s+los|cada|los)\\s+(${DAY_REPEAT}(?:(?:\\s*,\\s*|\\s+y\\s+)(?:los\\s+)?${DAY_REPEAT})*)`)

export function spanishRepeat(text: string): { rule: string; match: RegExpExecArray } | null {
  const folded = fold(text)
  for (const [regex, rule] of REPEATS) {
    const match = regex.exec(folded)
    if (match) return { rule, match }
  }
  const match = DAY_REPEATS.exec(folded)
  if (!match) return null
  const named = match[2].toLowerCase()
  const days = [1, 2, 3, 4, 5, 6, 0].filter((d) => named.includes(DAYS[d]))
  return { rule: `FREQ=WEEKLY;BYDAY=${days.map((d) => ['SU', 'MO', 'TU', 'WE', 'TH', 'FR', 'SA'][d]).join(',')}`, match }
}

const PERIOD = '(?:de|por|a)\\s+la\\s+(manana|tarde|noche|madrugada)|del\\s+(mediodia)'
const TAIL = `(?:\\s*(?:hs|h|horas?))?(?:\\s*([ap])\\.?\\s?m\\.?|\\s+(?:${PERIOD}))?`
const CLOCK = rx(`a\\s+las?\\s+(\\d{1,2})(?:[:.](\\d{2})|\\s+(y\\s+media|y\\s+cuarto|menos\\s+cuarto))?${TAIL}`)
const CLOCK_WITH_PERIOD = rx(`(\\d{1,2})(?::(\\d{2}))?()(?=\\s*hs\\b|\\s+(?:de\\s+la\\s+(?:manana|tarde|noche|madrugada)|del\\s+mediodia)\\b)${TAIL}`)
const BARE_CLOCK = rx(`(\\d{1,2})(?=:\\d|\\s*[ap]\\.?\\s?m\\b)(?::(\\d{2}))?()${TAIL}`)
const PART_OF_DAY = rx(
  '(?:(?:a|por|en)\\s+la|(?:(?:para|de)\\s+)?(esta)|al(?=\\s+mediodia)|a(?=\\s+medianoche))\\s+(manana|tarde|noche|mediodia|medianoche)(?!\\s+del?\\b)',
)
const PART_HOURS: Record<string, number> = { manana: 9, mediodia: 12, tarde: 15, noche: 20, medianoche: 0 }

type Clock = [hour: number, minute: number]

function clockOf(m: RegExpExecArray, part: string | undefined): Clock | null {
  let hour = Number(m[2])
  let minute = Number(m[3] ?? 0)
  const period = m[6] ?? m[7] ?? (m[5] ? { a: 'manana', p: 'tarde' }[m[5].toLowerCase()] : part)
  if (hour > 23 || minute > 59) return null
  switch (period?.toLowerCase()) {
    case 'manana':
    case 'madrugada':
      if (hour === 12) hour = 0
      break
    case 'tarde':
      if (hour < 12) hour += 12
      break
    case 'mediodia':
      if (hour < 4) hour += 12
      break
    case 'noche':
      if (hour === 12) hour = 0
      else if (hour > 5 && hour < 12) hour += 12
  }
  const fraction = m[4]?.toLowerCase() ?? ''
  if (fraction.endsWith('media')) minute = 30
  else if (fraction.startsWith('menos')) {
    minute = 45
    hour = (hour + 23) % 24
  } else if (fraction) minute = 15
  return [hour, minute]
}

const PREP = '(?:(?:para|antes(?:\\s+de)?|hasta|de)\\s+)?(?:(?:el|del|este)\\s+)?'
const NUMBER = '(\\d{1,4}|una?)'
const count = (n: string) => (/^u/i.test(n) ? 1 : Number(n))

type Rule = [RegExp, (m: RegExpExecArray, now: Date) => Date | null]
const later = (now: Date, days: number, months = 0) => {
  const first = new Date(now.getFullYear(), now.getMonth() + months, 1)
  const last = new Date(first.getFullYear(), first.getMonth() + 1, 0).getDate()
  return new Date(first.getFullYear(), first.getMonth(), (months ? Math.min(now.getDate(), last) : now.getDate()) + days)
}

const RULES: Rule[] = [
  [rx(`${PREP}hoy(?:\\s+mismo)?`), (_, now) => later(now, 0)],
  [rx(`${PREP}pasado\\s+manana`), (_, now) => later(now, 2)],
  // "la mañana" is the morning, not tomorrow
  [rx(`(?:((?:la|una|esa|otra)\\s+)|${PREP})manana(?:\\s+mismo)?`), (m, now) => (m[2] ? null : later(now, 1))],
  [rx('(?:(?:para|de|en)\\s+)?(?:la\\s+)?(?:proxima\\s+semana|semana\\s+(?:que\\s+viene|proxima))'), (_, now) => later(now, 7)],
  [rx(`${PREP}(?:proximo\\s+mes|mes\\s+(?:que\\s+viene|proximo))`), (_, now) => later(now, 0, 1)],
  [rx(`(?:en|dentro\\s+de)\\s+${NUMBER}\\s*(dias?|semanas?|mes(?:es)?)`), (m, now) => {
    const n = count(m[2])
    const unit = m[3][0].toLowerCase()
    return unit === 'm' ? later(now, 0, n) : later(now, unit === 's' ? 7 * n : n)
  }],
  [rx(`(?:(santo\\s+)|${PREP})(proximo\\s+)?(${DAY})(\\s+(?:que\\s+viene|proximo))?(?!\\s+(?:santo|negro|pasado(?!\\s+manana))\\b)`), (m, now) => {
    if (m[2]) return null
    const diff = (DAYS.indexOf(m[4].toLowerCase()) - now.getDay() + 7) % 7
    return later(now, diff === 0 && (m[3] || m[5]) ? 7 : diff)
  }],
  [rx(`${PREP}(?:(?:${DAY}),?\\s+)?(\\d{1,2}(?:ro|º|°)?|primero)\\s+(?:de\\s+)?(${MONTHS.join('|')}|setiembre)(?:,?\\s+(?:del?\\s+)?(\\d{4}))?`), (m, now) => {
    const day = /^p/i.test(m[2]) ? 1 : parseInt(m[2])
    const name = m[3].toLowerCase()
    const month = name === 'setiembre' ? 8 : MONTHS.indexOf(name)
    const date = new Date(m[4] ? Number(m[4]) : now.getFullYear(), month, day)
    if (date.getMonth() !== month || date.getDate() !== day) return null
    if (!m[4] && date < later(now, 0)) date.setFullYear(date.getFullYear() + 1)
    return date
  }],
]
const SOON = rx(`(?:en|dentro\\s+de)\\s+(\\d{1,4}|una?|media)\\s*(minutos?|min|horas?|hs|h)`)

/** the first match with the space before it kept */
export const cut = (text: string, m: RegExpExecArray) =>
  text.slice(0, m.index + m[1].length) + text.slice(m.index + m[0].length)

const tidy = (text: string) => text.replace(/\s{2,}/g, ' ').replace(/^[\s,]+|[\s,]+$/g, '')

export function spanishDate(input: string, now: Date): Found | null {
  const soon = SOON.exec(fold(input))
  if (soon) {
    const unit = /^h/i.test(soon[3]) ? 60 : 1
    const n = /^m/i.test(soon[2]) ? 0.5 : count(soon[2])
    return { title: tidy(cut(input, soon)), due: new Date(now.getTime() + n * unit * 60000), hasDay: true }
  }

  let title = input
  const part = PART_OF_DAY.exec(fold(title))
  if (part) title = cut(title, part)
  const partName = part?.[3].toLowerCase()

  let clock: Clock | null = null
  const takeClock = (regex: RegExp) => {
    const m = clock ? null : regex.exec(fold(title))
    clock = m ? clockOf(m, partName) : clock
    if (m && clock) title = cut(title, m)
  }
  takeClock(CLOCK)
  takeClock(CLOCK_WITH_PERIOD)

  const folded = fold(title)
  let best: { m: RegExpExecArray; date: Date } | null = null
  for (const [regex, resolve] of RULES) {
    const m = regex.exec(folded)
    const date = m && resolve(m, now)
    if (!m || !date) continue
    if (!best || m.index < best.m.index || (m.index === best.m.index && m[0].length > best.m[0].length)) best = { m, date }
  }
  if (best) {
    title = cut(title, best.m)
    takeClock(BARE_CLOCK)
  }
  if (!clock && partName) clock = [PART_HOURS[partName], 0]
  if (!best && !clock) return null

  const due = best?.date ?? later(now, 0)
  const [hour, minute] = clock ?? [23, 59]
  due.setHours(hour, minute, 0, 0)
  if (!best && !part?.[2] && due <= now) due.setDate(due.getDate() + 1)
  return { title: tidy(title), due, hasDay: !!(best || part?.[2]) }
}
