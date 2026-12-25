import { describe, expect, it } from 'vitest'
import { parseQuickAdd } from './chrono'
import examples from './quickAddExamples.txt?raw'

// a wednesday, android reads the same examples
const NOW = new Date(2026, 8, 23, 10, 0)

const parse = (input: string, from?: Date) => {
  const { title, due_date, priority, recurrence_rule } = parseQuickAdd(input, NOW, from)
  const pad = (n: number) => String(n).padStart(2, '0')
  const due = due_date && `${due_date.getFullYear()}-${pad(due_date.getMonth() + 1)}-${pad(due_date.getDate())} ${pad(due_date.getHours())}:${pad(due_date.getMinutes())}`
  return [title, due ?? '-', priority, recurrence_rule ?? '-']
}

describe('parseQuickAdd', () => {
  it.each(examples.trim().split('\n').map((line) => line.split(' | ')))('%s', (input, ...expected) => {
    expect(parse(input)).toEqual(expected)
  })
  it('starts a repeat on the picked calendar day', () => {
    expect(parse('gym every monday', new Date(2026, 9, 6))[1]).toBe('2026-10-12 23:59')
    expect(parse('water plants daily', new Date(2026, 9, 6))[1]).toBe('2026-10-06 23:59')
    expect(parse('water plants daily', new Date(2026, 8, 1))[1]).toBe('2026-09-23 23:59')
  })
})
