import { describe, expect, it } from 'vitest'
import { parseQuickAdd } from './chrono'

// a wednesday, the same examples run on android and desktop
const NOW = new Date(2026, 8, 23, 10, 0)

const parse = (input: string) => {
  const { title, due_date, priority, recurrence_rule } = parseQuickAdd(input, NOW)
  const pad = (n: number) => String(n).padStart(2, '0')
  const due = due_date && `${due_date.getFullYear()}-${pad(due_date.getMonth() + 1)}-${pad(due_date.getDate())} ${pad(due_date.getHours())}:${pad(due_date.getMinutes())}`
  return [title, due, priority, recurrence_rule]
}

const SPANISH: Array<[string, string, string | null, string?, string?]> = [
  ['pagar alquiler mañana a las 9', 'pagar alquiler', '2026-09-24 09:00'],
  ['informe viernes prioridad alta', 'informe', '2026-09-25 23:59', 'high'],
  ['Pagar luz HOY', 'Pagar luz', '2026-09-23 23:59'],
  ['llamar a Ana pasado mañana', 'llamar a Ana', '2026-09-25 23:59'],
  ['médico el miércoles 9:30', 'médico', '2026-09-23 09:30'],
  ['medico miercoles', 'medico', '2026-09-23 23:59'],
  ['MÉDICO PRÓXIMO MIÉRCOLES', 'MÉDICO', '2026-09-30 23:59'],
  ['compras sábado', 'compras', '2026-09-26 23:59'],
  ['compras el sabado que viene', 'compras', '2026-09-26 23:59'],
  ['entregar en 3 días', 'entregar', '2026-09-26 23:59'],
  ['entregar en 3 dias', 'entregar', '2026-09-26 23:59'],
  ['volver en una semana', 'volver', '2026-09-30 23:59'],
  ['llamar en 2 horas', 'llamar', '2026-09-23 12:00'],
  ['llamar en media hora', 'llamar', '2026-09-23 10:30'],
  ['turno la semana que viene', 'turno', '2026-09-30 23:59'],
  ['turno el mes que viene', 'turno', '2026-10-23 23:59'],
  ['cena a las 9 de la noche', 'cena', '2026-09-23 21:00'],
  ['cena mañana 9 de la noche', 'cena', '2026-09-24 21:00'],
  ['cena esta noche a las 9', 'cena', '2026-09-23 21:00'],
  ['cena esta noche', 'cena', '2026-09-23 20:00'],
  ['correr mañana a la mañana', 'correr', '2026-09-24 09:00'],
  ['correr mañana por la mañana', 'correr', '2026-09-24 09:00'],
  ['correr a la mañana', 'correr', '2026-09-24 09:00'],
  ['correr a las 7 de la mañana', 'correr', '2026-09-24 07:00'],
  ['siesta el lunes a la tarde', 'siesta', '2026-09-28 15:00'],
  ['reunión a las 15:30 el viernes', 'reunión', '2026-09-25 15:30'],
  ['reunión mañana 21hs', 'reunión', '2026-09-24 21:00'],
  ['reunión mañana 5pm', 'reunión', '2026-09-24 17:00'],
  ['almuerzo a la 1 y media de la tarde', 'almuerzo', '2026-09-23 13:30'],
  ['tren a las 9 menos cuarto', 'tren', '2026-09-24 08:45'],
  ['fiesta el 15 de enero', 'fiesta', '2027-01-15 23:59'],
  ['fiesta el lunes 5 de octubre a las 20', 'fiesta', '2026-10-05 20:00'],
  ['renovar 1 de marzo de 2028', 'renovar', '2028-03-01 23:59'],
  ['antes del viernes enviar factura', 'enviar factura', '2026-09-25 23:59'],
  ['mañana, llamar al banco', 'llamar al banco', '2026-09-24 23:59'],
  ['regar cada día', 'regar', null, 'none', 'FREQ=DAILY'],
  ['regar todos los días a las 9', 'regar', '2026-09-24 09:00', 'none', 'FREQ=DAILY'],
  ['regar cada mañana', 'regar', null, 'none', 'FREQ=DAILY'],
  ['gimnasio todos los lunes', 'gimnasio', null, 'none', 'FREQ=WEEKLY;BYDAY=MO'],
  ['gimnasio cada miércoles', 'gimnasio', null, 'none', 'FREQ=WEEKLY;BYDAY=WE'],
  ['gimnasio los lunes y jueves', 'gimnasio', null, 'none', 'FREQ=WEEKLY;BYDAY=MO,TH'],
  ['oficina de lunes a viernes', 'oficina', null, 'none', 'FREQ=WEEKLY;BYDAY=MO,TU,WE,TH,FR'],
  ['pagar alquiler cada mes', 'pagar alquiler', null, 'none', 'FREQ=MONTHLY'],
  ['seguro cada año', 'seguro', null, 'none', 'FREQ=YEARLY'],
  ['urgente llamar a mamá', 'llamar a mamá', null, 'high'],
  ['ordenar prioridad media', 'ordenar', null, 'medium'],
  ['ordenar baja prioridad', 'ordenar', null, 'low'],
]

const PLAIN = [
  'Comprar pan', 'Llamar a Mar', 'Comprar 2 cosas', 'Viaje de 3 días', 'Viaje a Santo Domingo',
  'Tomarse la mañana libre', 'Organizar viernes santo', 'Leer el diario', 'Avenida Insurgentes 300',
  'Mayo y ketchup', 'Informe del jueves pasado', 'Preparar informe semanal', 'Ir a la noche de los museos',
]

const ENGLISH: Array<[string, string, string]> = [
  ['gym tomorrow 5pm', 'gym', '2026-09-24 17:00'],
  ['call Domingo tomorrow 9am', 'call Domingo', '2026-09-24 09:00'],
  ['dentist on monday at 9:30', 'dentist', '2026-09-28 09:30'],
]

describe('parseQuickAdd', () => {
  it.each(SPANISH)('%s', (input, title, due, priority = 'none', rule) => {
    expect(parse(input)).toEqual([title, due, priority, rule ?? null])
  })
  it.each(PLAIN)('leaves "%s" alone', (input) => {
    expect(parse(input)).toEqual([input, null, 'none', null])
  })
  it.each(ENGLISH)('%s', (input, title, due) => {
    expect(parse(input).slice(0, 2)).toEqual([title, due])
  })
})
