import { describe, expect, it } from 'vitest'
import { parseQuickAdd } from '../chrono'
import { emptyRecurrence, monthlyLabel } from '../recurrence'
import en from './en.json'
import lt from './lt.json'
// applyLanguage sets document documentElement lang these tests run without a DOM
globalThis.document ??= { documentElement: {} } as Document

const { applyLanguage, resolveLanguage, getEndonym, LANGUAGES, loadLanguage, t, tCount } = await import('./index')
await Promise.all(LANGUAGES.map(loadLanguage))

describe('i18n catalogs', () => {
  it('translates into Lithuanian, not the English fallback', () => {
    applyLanguage('lt')
    // regression the eager JSON glob yields module namespaces so an unwrapped catalog silently returned undefined for every key and fell back to English
    expect(t('settings.appearance')).toBe(lt['settings.appearance'])
    expect(t('settings.appearance')).not.toBe(en['settings.appearance'])
  })

  it('interpolates variables in the active catalog', () => {
    applyLanguage('lt')
    expect(t('about.version', { version: '1.2.3' })).toContain('1.2.3')
    expect(t('about.version', { version: '1.2.3' })).toBe(
      lt['about.version'].replace('{version}', '1.2.3'),
    )
  })

  it('switches back to English', () => {
    applyLanguage('lt')
    applyLanguage('en')
    expect(t('settings.appearance')).toBe(en['settings.appearance'])
  })

  it('shows every language by its own name', () => {
    expect(LANGUAGES.map(getEndonym)).toEqual([
      'English', 'Español', 'Italiano', 'Latviešu', 'Lietuvių', 'Polski', 'Русский', 'Українська', '简体中文',
    ])
  })

  it.each(LANGUAGES)('%s has every text and every counting form', async (lang) => {
    const { default: catalog } = await import(`./${lang}.json`)
    const forms = new Intl.PluralRules(lang).resolvedOptions().pluralCategories
    for (const key of Object.keys(en)) {
      const base = key.match(/(.+)_(one|other)$/)?.[1]
      if (!base || !(`${base}_other` in en)) expect(catalog, key).toHaveProperty([key])
      // spanish, italian and lithuanian use many only for millions and fractions
      else for (const form of forms) if (form !== 'many' || ['pl', 'ru', 'uk'].includes(lang)) expect(catalog, base).toHaveProperty([`${base}_${form}`])
    }
    applyLanguage(lang)
    expect(tCount('repeat.unitDays', 5)).toBe(catalog[`repeat.unitDays_${new Intl.PluralRules(lang).select(5)}`])
  })

  it.each(LANGUAGES)('the quick add example in %s works', (lang) => {
    applyLanguage(lang)
    const example = t('quickAdd.placeholder').match(/["„“«](.+?)["“”»]|(?:e\.g\.|p\. ej\.|pvz\.,) (.+)/)!.slice(1).find(Boolean)!
    const parsed = parseQuickAdd(example)
    expect(parsed.due_date).not.toBeNull()
    expect(parsed.priority).toBe(example.includes('high') ? 'high' : 'none')
  })

  it.each([
    ['en', 'First Monday', 'Last Sunday'],
    ['lt', 'Pirmas pirmadienis', 'Paskutinis sekmadienis'],
    ['es', 'Primer lunes', 'Último domingo'],
    ['it', 'Primo lunedì', 'Ultima domenica'],
    ['lv', 'Pirmā pirmdiena', 'Pēdējā svētdiena'],
    ['pl', 'Pierwszy poniedziałek', 'Ostatnia niedziela'],
    ['ru', 'Первый понедельник', 'Последнее воскресенье'],
    ['uk', 'Перший понеділок', 'Остання неділя'],
    ['zh', '第一个星期一', '最后一个星期日'],
  ])('the order word fits the weekday in %s', (lang, monday, sunday) => {
    applyLanguage(lang)
    const label = (n: number, day: number) => monthlyLabel({ ...emptyRecurrence('MONTHLY'), monthlyMode: 'dayOfWeek', weekOrdinal: n, monthWeekday: day })
    expect(label(1, 1)).toBe(monday)
    expect(label(-1, 0)).toBe(sunday)
  })

  it('resolves an explicit preference over the system language', () => {
    expect(resolveLanguage('lt')).toBe('lt')
    expect(resolveLanguage('en')).toBe('en')
  })
})
