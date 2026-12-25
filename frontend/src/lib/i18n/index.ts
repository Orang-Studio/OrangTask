import { type ReactNode } from 'react'
import { create } from 'zustand'
import { persist } from 'zustand/middleware'
import en from './en.json'

export type Catalog = typeof en
export type MessageKey = keyof Catalog

// every json file in this folder is a language, only the shown one is loaded
export type Language = string
const files = import.meta.glob<Catalog>(['./*.json', '!./en.json'], { import: 'default' })
const catalogs: Record<Language, Catalog | undefined> = { en }
const isLanguage = (code: string) => code === 'en' || `./${code}.json` in files

export async function loadLanguage(lang: Language) {
  if (catalogs[lang]) return
  try {
    catalogs[lang] = await files[`./${lang}.json`]()
  } catch {
    // offline before the first load, english stays
  }
}

let current: Language = 'en'
let catalog: Catalog = en

export function resolveLanguage(pref: Language): Language {
  if (pref !== 'system') return isLanguage(pref) ? pref : 'en'
  const langs = navigator.languages ?? [navigator.language ?? 'en']
  for (const raw of langs) {
    const code = raw.split('-')[0].toLowerCase()
    if (isLanguage(code)) return code
  }
  return 'en'
}

export function applyLanguage(lang: Language) {
  current = lang
  catalog = catalogs[lang] ?? en
  // browsers pick chinese letter shapes and formats by the region
  document.documentElement.lang = lang === 'zh' ? 'zh-CN' : lang
}

interface LangState {
  pref: Language
  setPref: (p: Language) => void
}

export const useLangStore = create<LangState>()(
  persist(
    (set) => ({
      pref: 'system',
      setPref: (pref) => set({ pref }),
    }),
    { name: 'orangtask-lang' },
  ),
)

export function getEndonym(lang: Language): string {
  try {
    const name = new Intl.DisplayNames([lang], { type: 'language' }).of(lang === 'zh' ? 'zh-Hans' : lang) ?? lang
    return name.charAt(0).toLocaleUpperCase(lang) + name.slice(1)
  } catch {
    return lang
  }
}

export const LANGUAGES = ['en', ...Object.keys(files).map((path) => path.slice(2, -5))]
  .sort((a, b) => getEndonym(a).localeCompare(getEndonym(b), 'en'))

export async function setLanguage(pref: Language) {
  await loadLanguage(resolveLanguage(pref))
  useLangStore.getState().setPref(pref)
  applyLanguage(resolveLanguage(pref))
}

export async function initLanguage() {
  const show = async () => {
    const lang = resolveLanguage(useLangStore.getState().pref)
    await loadLanguage(lang)
    applyLanguage(lang)
  }
  window.addEventListener('languagechange', show)
  await show()
}

export function t(key: MessageKey, vars?: Record<string, string | number>): string {
  let str = catalog[key] ?? en[key] ?? key
  if (vars) {
    for (const [name, value] of Object.entries(vars)) {
      str = str.replace(new RegExp(`\\{${name}\\}`, 'g'), String(value))
    }
  }
  return str
}

const PLURAL_CATEGORIES = ['zero', 'one', 'two', 'few', 'many', 'other'] as const

export function tCount(
  key: string,
  count: number,
  vars?: Record<string, string | number>,
): string {
  const category = new Intl.PluralRules(current).select(count)
  let str = ''
  for (const cat of PLURAL_CATEGORIES) {
    const candidate = catalog[`${key}_${cat}` as MessageKey] ?? en[`${key}_${cat}` as MessageKey]
    if (candidate !== undefined) {
      str = candidate
      if (cat === category) break
    }
  }
  if (!str) str = key
  const values = { count, ...vars }
  for (const [name, value] of Object.entries(values)) {
    str = str.replace(new RegExp(`\\{${name}\\}`, 'g'), String(value))
  }
  return str
}

export function tNodes(
  key: MessageKey,
  slots: Record<string, ReactNode>,
  vars?: Record<string, string | number>,
): ReactNode {
  const parts = t(key, vars).split(/\{(\w+)\}/)
  return parts.map((part, i) => {
    if (i % 2 === 1) return slots[part] ?? `{${part}}`
    return part
  })
}

export function useI18n() {
  const pref = useLangStore((s) => s.pref)
  const lang = resolveLanguage(pref)
  return { t, tCount, tNodes, lang, pref, setLanguage }
}
