import { useEffect, useRef } from 'react'
import { useRepeatScopeStore } from '../stores/repeatScope'
import { t, type MessageKey } from '../lib/i18n'

export function RepeatScopeDialog() {
  const ref = useRef<HTMLDialogElement>(null)
  const open = useRepeatScopeStore((s) => s.ask !== null)
  const answer = useRepeatScopeStore((s) => s.answer)

  useEffect(() => {
    if (open) ref.current?.showModal()
    else ref.current?.close()
  }, [open])

  return (
    <dialog
      ref={ref}
      aria-labelledby="repeat-scope-title"
      onCancel={() => answer(null)}
      onClick={(e) => { if (e.target === e.currentTarget) answer(null) }}
      className="w-full max-w-xs p-0 bg-white dark:bg-ink-850 text-inherit border border-gray-200 dark:border-ink-600 shadow-2xl backdrop:bg-black/50"
    >
      <div className="p-5 flex flex-col gap-2">
        <h2 id="repeat-scope-title" className="font-bold uppercase tracking-wide mb-2">{t('repeat.scopeTitle' as MessageKey)}</h2>
        <button onClick={() => answer('this')} className="btn-primary">{t('repeat.scopeThis' as MessageKey)}</button>
        <button onClick={() => answer('later')} className="btn-secondary border border-gray-200 dark:border-ink-600">
          {t('repeat.scopeLater' as MessageKey)}
        </button>
        <button onClick={() => answer(null)} className="h-11 text-sm text-gray-500 dark:text-gray-400 hover:text-orange-500">
          {t('common.cancel' as MessageKey)}
        </button>
      </div>
    </dialog>
  )
}
