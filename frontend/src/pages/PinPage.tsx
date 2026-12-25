import { useState, useRef, useEffect } from 'react'
import { useNavigate, useSearchParams } from 'react-router-dom'
import { api, ApiError } from '../lib/api'
import { t, type MessageKey } from '../lib/i18n'
import { useAuthStore } from '../stores/auth'
import { Logo } from '../components/Logo'
import { useHaptics } from '../hooks/useHaptics'

export function PinPage() {
  const navigate = useNavigate()
  const [searchParams] = useSearchParams()
  const { fetchMe, setRequiresPin } = useAuthStore()
  const haptics = useHaptics()

  const [pin, setPin] = useState('')
  const [error, setError] = useState('')
  const [submitting, setSubmitting] = useState(false)
  const inputRef = useRef<HTMLInputElement>(null)

  const [recover, setRecover] = useState<'idle' | 'sent'>('idle')
  const [code, setCode] = useState('')
  const [recoverMsg, setRecoverMsg] = useState('')
  const [recoverErr, setRecoverErr] = useState('')
  const [recoverBusy, setRecoverBusy] = useState(false)

  const next = searchParams.get('next') || '/today'

  useEffect(() => {
    inputRef.current?.focus()
  }, [])

  const onChange = (val: string) => {
    const digits = val.replace(/\D/g, '').slice(0, 6)
    setPin(digits)
    setError('')

    if (digits.length === 6) verify(digits)
  }

  const verify = async (value: string) => {
    if (value.length < 4 || submitting) return
    setSubmitting(true)
    try {
      await api.post('/auth/pin/verify', { pin: value })
      haptics.success()
      setRequiresPin(false)
      await fetchMe()
      navigate(next)
    } catch (e) {
      haptics.error()
      const wrong = e instanceof ApiError && e.status === 401
      setError(wrong || !(e instanceof Error) ? t('pin.wrongPin' as MessageKey) : e.message)
      setPin('')
      inputRef.current?.focus()
    } finally {
      setSubmitting(false)
    }
  }

  const requestPinReset = async () => {
    setRecoverBusy(true)
    setRecoverErr('')
    try {
      await api.post('/auth/pin/forgot')
      setRecover('sent')
      setRecoverMsg(t('pin.resetCodeSent' as MessageKey))
    } catch (e) {
      setRecoverErr(e instanceof Error ? e.message : t('pin.resetSendError' as MessageKey))
    } finally {
      setRecoverBusy(false)
    }
  }

  const submitPinReset = async () => {
    if (!/^\d{6}$/.test(code)) {
      setRecoverErr(t('pin.enterCode' as MessageKey))
      return
    }
    setRecoverBusy(true)
    setRecoverErr('')
    try {
      await api.post('/auth/pin/reset', { code })
      haptics.success()

      setRequiresPin(false)
      await fetchMe()
      navigate(next)
    } catch (e) {
      haptics.error()
      setRecoverErr(e instanceof Error ? e.message : t('pin.resetError' as MessageKey))
    } finally {
      setRecoverBusy(false)
    }
  }

  if (recover !== 'idle') {
    return (
      <div className="min-h-screen flex items-center justify-center px-4 bg-gray-50 dark:bg-ink-900">
        <div className="w-full max-w-sm text-center">
          <div className="flex flex-col items-center mb-8">
            <Logo size={48} />
            <h1 className="mt-4 text-xl font-bold uppercase tracking-wider">{t('pin.resetTitle' as MessageKey)}</h1>
            <p className="text-sm text-gray-500 dark:text-gray-400 mt-1">{recoverMsg}</p>
          </div>

          <input
            value={code}
            onChange={(e) => { setCode(e.target.value.replace(/\D/g, '').slice(0, 6)); setRecoverErr('') }}
            onKeyDown={(e) => { if (e.key === 'Enter') submitPinReset() }}
            inputMode="numeric"
            autoFocus
            placeholder="123456"
            className="w-full h-16 text-center text-3xl font-bold tracking-[0.4em] bg-white dark:bg-ink-750 border-2 border-gray-300 dark:border-ink-500 focus:border-orange-500 outline-none transition-colors"
          />

          {recoverErr && <p className="text-sm text-red-500 mt-4">{recoverErr}</p>}

          <button
            onClick={submitPinReset}
            disabled={code.length !== 6 || recoverBusy}
            className="btn-primary w-full mt-6 disabled:opacity-40 disabled:cursor-not-allowed"
          >
            {recoverBusy ? t('pin.waiting' as MessageKey) : t('pin.removePinContinue' as MessageKey)}
          </button>

          <button onClick={requestPinReset} disabled={recoverBusy} className="mt-4 text-sm text-gray-400 hover:text-orange-500">
            {t('login.resendCode' as MessageKey)}
          </button>
          <button
            onClick={() => { setRecover('idle'); setCode(''); setRecoverErr(''); inputRef.current?.focus() }}
            className="block mx-auto mt-3 text-sm text-gray-400 hover:text-orange-500"
          >
            {t('pin.backToEntry' as MessageKey)}
          </button>
        </div>
      </div>
    )
  }

  return (
    <div className="min-h-screen flex items-center justify-center px-4 bg-gray-50 dark:bg-ink-900">
      <div className="w-full max-w-sm text-center">
        <div className="flex flex-col items-center mb-8">
          <Logo size={48} />
          <h1 className="mt-4 text-xl font-bold uppercase tracking-wider">{t('pin.enterPin' as MessageKey)}</h1>
          <p className="text-sm text-gray-500 dark:text-gray-400 mt-1">{t('pin.unlockHint' as MessageKey)}</p>
        </div>

        <input
          ref={inputRef}
          value={pin}
          onChange={(e) => onChange(e.target.value)}
          onKeyDown={(e) => { if (e.key === 'Enter') verify(pin) }}
          type="text"
          inputMode="numeric"
          autoComplete="off"
          autoCorrect="off"
          spellCheck={false}
          maxLength={6}
          name="pin-code"
          data-1p-ignore="true"
          data-lpignore="true"
          aria-label={t('pin.pinLabel' as MessageKey)}
          placeholder="••••"
          className={`pin-mask w-full h-16 text-center text-3xl font-bold tracking-[0.5em] bg-white dark:bg-ink-750 border-2 outline-none transition-colors ${
            error ? 'border-red-500 animate-pulse' : 'border-gray-300 dark:border-ink-500 focus:border-orange-500'
          }`}
        />

        {error && <p className="text-sm text-red-500 mt-4">{error}</p>}

        <button
          onClick={() => verify(pin)}
          disabled={pin.length < 4 || submitting}
          className="btn-primary w-full mt-6 disabled:opacity-40 disabled:cursor-not-allowed"
        >
          {t('common.unlock' as MessageKey)}
        </button>

        <button
          onClick={requestPinReset}
          disabled={recoverBusy}
          className="mt-6 block mx-auto text-sm text-gray-400 hover:text-orange-500 disabled:opacity-50"
        >
          {recoverBusy ? t('pin.sendingResetCode' as MessageKey) : t('pin.forgotPin' as MessageKey)}
        </button>
        {recoverErr && <p className="text-sm text-red-500 mt-2">{recoverErr}</p>}

        <button
          onClick={() => {
            useAuthStore.getState().logout()
            navigate('/login')
          }}
          className="mt-4 block mx-auto text-sm text-gray-400 hover:text-orange-500"
        >
          {t('pin.signOutInstead' as MessageKey)}
        </button>
      </div>
    </div>
  )
}
