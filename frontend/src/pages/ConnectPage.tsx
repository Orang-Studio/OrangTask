import { useEffect, useState } from 'react'
import { Navigate, useSearchParams } from 'react-router-dom'
import { Check, Link2 } from 'lucide-react'
import { api } from '../lib/api'
import { t, tNodes, type MessageKey } from '../lib/i18n'
import { clearPendingConnect, savePendingConnect } from '../lib/pendingConnect'
import { useAuthStore } from '../stores/auth'
import { Logo } from '../components/Logo'

interface ConnectRequest {
  client_name: string
  host: string
  scopes: string[]
}

const SCOPE_TEXT = [
  ['tasks:read', 'connect.scopeRead'],
  ['tasks:write', 'connect.scopeWrite'],
  ['scratchpads:read', 'connect.scopePadsRead'],
  ['scratchpads:write', 'connect.scopePadsWrite'],
]

export function ConnectPage() {
  const [params] = useSearchParams()
  const id = params.get('request') ?? ''
  const { user, loading, requiresPin } = useAuthStore()
  const [request, setRequest] = useState<ConnectRequest | null>(null)
  const [failed, setFailed] = useState(!id)
  const [busy, setBusy] = useState(false)
  const ready = !loading && !!user && !requiresPin

  useEffect(() => {
    if (!ready || !id) return
    clearPendingConnect()
    api.get<ConnectRequest>(`/oauth/requests/${encodeURIComponent(id)}`).then(setRequest).catch(() => setFailed(true))
  }, [ready, id])

  if (!loading && !ready && id) {
    savePendingConnect(id)
    return <Navigate to={user ? '/pin' : '/login'} replace />
  }

  const answer = async (choice: 'approve' | 'deny') => {
    setBusy(true)
    try {
      const { url } = await api.post<{ url: string }>(`/oauth/requests/${encodeURIComponent(id)}/${choice}`, { scopes: request?.scopes })
      window.location.assign(url)
    } catch {
      setFailed(true)
      setBusy(false)
    }
  }

  return (
    <div className="min-h-screen flex items-center justify-center px-4 py-10 bg-gray-50 dark:bg-ink-900">
      <main className="surface w-full max-w-md p-6 sm:p-8">
        <div className="flex items-center justify-center gap-3">
          <Logo size={48} />
          <Link2 size={20} className="text-gray-400" aria-hidden />
        </div>
        {failed ? (
          <p role="alert" className="mt-6 text-center text-sm text-gray-600 dark:text-gray-300">{t('connect.failed' as MessageKey)}</p>
        ) : !request ? (
          <p role="status" className="mt-6 text-center text-sm text-gray-400">{t('common.loading')}</p>
        ) : (
          <>
            <h1 className="mt-5 text-xl font-bold text-center break-words">
              {t('connect.title' as MessageKey, { name: request.client_name })}
            </h1>
            <p className="mt-2 text-sm text-center text-gray-600 dark:text-gray-300">
              {tNodes('connect.asks' as MessageKey, { host: <strong className="break-all">{request.host}</strong> })}
            </p>
            <ul className="mt-5 space-y-2 text-sm">
              {SCOPE_TEXT.filter(([scope]) => request.scopes.includes(scope)).map(([scope, key]) => (
                <li key={scope} className="flex gap-2"><Check size={16} className="text-orange-500 flex-shrink-0 mt-0.5" />{t(key as MessageKey)}</li>
              ))}
            </ul>
            <p className="mt-5 text-xs text-gray-500 dark:text-gray-400">{t('connect.warning' as MessageKey)}</p>
            <div className="mt-5 flex gap-2">
              <button onClick={() => answer('deny')} disabled={busy} className="btn-secondary flex-1">{t('common.cancel')}</button>
              <button onClick={() => answer('approve')} disabled={busy} className="btn-primary flex-1">{t('connect.allow' as MessageKey)}</button>
            </div>
            <p className="mt-4 text-xs text-center text-gray-400">
              {t('connect.signedInAs' as MessageKey, { name: user?.is_guest ? user.name : user?.email ?? '' })}
            </p>
          </>
        )}
      </main>
    </div>
  )
}
