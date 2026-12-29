import { useState, useEffect, useRef } from 'react'
import { useNavigate, useSearchParams } from 'react-router-dom'
import {
  ArrowLeft, User, Palette, Bell, Webhook, Plug, Database, Languages,
  CalendarDays, Download, Upload, Trash2, Lock, Monitor, Moon, Sun, Check, ExternalLink,
  Github, Link2, Unlink, LogOut, FileText, Copy, X, Plus,
} from 'lucide-react'
import { useQueryClient } from '@tanstack/react-query'
import { unzipSync } from 'fflate'
import { useAuthStore } from '../stores/auth'
import { useTheme } from '../hooks/useTheme'
import { useLangStore, LANGUAGES, setLanguage, getEndonym, t, tCount, tNodes, type MessageKey } from '../lib/i18n'
import { weekdayName } from '../lib/recurrence'
import { useWeekStartStore, type WeekStart } from '../stores/weekStart'
import { WebhookManager } from '../components/WebhookManager'
import { useApiKeys, useCreateApiKey, useDeleteApiKey } from '../hooks/useApiKeys'
import { useGithubStatus, useSyncGithub, useUpdateGithubSettings, useDisconnectGithub } from '../hooks/useGithub'
import { api, type ConnectedApp } from '../lib/api'
import { formatDueDate } from '../lib/date'
import { safeHttpUrl } from '../lib/safeUrl'
import { getPushState, enablePush, disablePush, sendTestPush, showLocalTestNotification, type PushState } from '../lib/push'
import { useHaptics } from '../hooks/useHaptics'

type Section = 'profile' | 'appearance' | 'notifications' | 'webhooks' | 'github' | 'integrations' | 'data' | 'legal'

const SECTION_IDS: Section[] = ['profile', 'appearance', 'notifications', 'webhooks', 'github', 'integrations', 'data', 'legal']

export function SettingsPage() {
  const navigate = useNavigate()
  const [params] = useSearchParams()
  const { user, setUser, logout } = useAuthStore()
  const { theme, setTheme } = useTheme()
  const haptics = useHaptics()
  const requested = params.get('section') as Section | null
  const [section, setSection] = useState<Section>(
    requested && SECTION_IDS.includes(requested) ? requested : 'profile',
  )

  const activeTab = useRef<HTMLButtonElement>(null)
  // braces matter, newer Chrome returns a promise here and React would call it as a cleanup
  useEffect(() => {
    activeTab.current?.scrollIntoView({ inline: 'center', block: 'nearest' })
  }, [section])

  const SECTIONS: { id: Section; label: string; icon: typeof User }[] = [
    { id: 'profile', label: t('settings.profile' as MessageKey), icon: User },
    { id: 'appearance', label: t('settings.appearance' as MessageKey), icon: Palette },
    { id: 'notifications', label: t('notifications.title' as MessageKey), icon: Bell },
    { id: 'webhooks', label: t('settings.webhooks' as MessageKey), icon: Webhook },
    { id: 'github', label: t('github.title' as MessageKey), icon: Github },
    { id: 'integrations', label: t('settings.integrations' as MessageKey), icon: Plug },
    { id: 'data', label: t('settings.data' as MessageKey), icon: Database },
    { id: 'legal', label: t('settings.legal' as MessageKey), icon: FileText },
  ]

  return (
    <div className="h-full flex flex-col md:flex-row max-w-4xl mx-auto w-full">

      <div className="md:min-w-52 flex-shrink-0 border-b md:border-b-0 md:border-r border-gray-200 dark:border-ink-700">
        <div className="flex items-center gap-2 px-4 h-14 border-b border-gray-200 dark:border-ink-700">
          <button onClick={() => navigate(-1)} aria-label={t('common.back' as MessageKey)} className="p-1 text-gray-400">
            <ArrowLeft size={20} />
          </button>
          <h1 className="text-lg font-bold uppercase tracking-wide">{t('settings.title' as MessageKey)}</h1>
        </div>
        <nav className="flex md:flex-col overflow-x-auto md:overflow-visible p-2 gap-1 no-scrollbar">
          {SECTIONS.map((s) => (
            <button
              key={s.id}
              ref={section === s.id ? activeTab : undefined}
              onClick={() => { haptics.tap(); setSection(s.id) }}
              className={`flex items-center gap-2 px-3 h-10 text-sm font-medium whitespace-nowrap transition-colors ${
                section === s.id
                  ? 'bg-orange-50 dark:bg-ink-750 text-orange-600 dark:text-orange-400'
                  : 'text-gray-600 dark:text-ink-300 hover:bg-gray-50 dark:hover:bg-ink-750'
              }`}
            >
              <s.icon size={16} className="flex-shrink-0" /> {s.label}
            </button>
          ))}
        </nav>
      </div>

      <div className="flex-1 overflow-y-auto p-4 md:p-6 pb-20">
        {section === 'profile' && <ProfileSection user={user} setUser={setUser} />}
        {section === 'appearance' && (
          <div className="max-w-md space-y-4">
            <SectionTitle title={t('settings.appearance' as MessageKey)} />
            <div>
              <label className="text-xs uppercase tracking-wide text-gray-400 mb-2 block">{t('settings.theme' as MessageKey)}</label>
              <div className="grid grid-cols-3 gap-2">
                {([['light', 'settings.themeLight', Sun], ['dark', 'settings.themeDark', Moon], ['system', 'settings.themeSystem', Monitor]] as const).map(([mode, label, Icon]) => (
                  <button
                    key={mode}
                    onClick={() => { haptics.tap(); setTheme(mode) }}
                    className={`flex flex-col items-center gap-2 p-4 border transition-colors ${
                      theme === mode ? 'border-orange-500 bg-orange-50 dark:bg-ink-750' : 'border-gray-300 dark:border-ink-600'
                    }`}
                  >
                    <Icon size={20} />
                    <span className="text-sm">{t(label as MessageKey)}</span>
                  </button>
                ))}
              </div>
            </div>
            <LanguageSelect />
            <WeekStartSelect />
            <AboutVersion />
          </div>
        )}
        {section === 'notifications' && <NotificationsSection />}
        {section === 'github' && <GithubSection />}
        {section === 'webhooks' && (
          <div className="max-w-2xl">
            <SectionTitle title={t('settings.webhooks' as MessageKey)} />
            <p className="text-sm text-gray-500 dark:text-gray-400 mb-4">
              {t('settings.webhooksDescription' as MessageKey)}
            </p>
            <WebhookManager />
          </div>
        )}
        {section === 'integrations' && <IntegrationsSection />}
        {section === 'data' && <DataSection user={user} logout={logout} />}
        {section === 'legal' && <LegalSection />}
      </div>
    </div>
  )
}

function SectionTitle({ title }: { title: string }) {
  return <h2 className="text-base font-bold uppercase tracking-wide mb-4">{title}</h2>
}

function LanguageSelect() {
  const pref = useLangStore((s) => s.pref)
  const haptics = useHaptics()
  const options = ['system', ...LANGUAGES]

  return (
    <div>
      <label htmlFor="language-select" className="text-xs uppercase tracking-wide text-gray-400 mb-2 block">
        {t('language.title')}
      </label>
      <div className="relative">
        <Languages size={16} className="absolute left-3 top-1/2 -translate-y-1/2 text-gray-400 pointer-events-none" />
        <select
          id="language-select"
          value={pref}
          onChange={(e) => { haptics.tap(); setLanguage(e.target.value) }}
          className="input-field w-full !pl-9 appearance-none cursor-pointer"
        >
          {options.map((option) => (
            <option key={option} value={option}>
              {option === 'system' ? t('language.system') : getEndonym(option)}
            </option>
          ))}
        </select>
      </div>
      <p className="text-sm text-gray-500 dark:text-gray-400 mt-2">{t('language.description')}</p>
    </div>
  )
}

function WeekStartSelect() {
  const { weekStart, setWeekStart } = useWeekStartStore()
  const haptics = useHaptics()
  const dayLabel = (day: number) => {
    const name = weekdayName(day, 'long')
    return name.charAt(0).toUpperCase() + name.slice(1)
  }

  return (
    <div>
      <label htmlFor="week-start-select" className="text-xs uppercase tracking-wide text-gray-400 mb-2 block">
        {t('settings.weekStart')}
      </label>
      <div className="relative">
        <CalendarDays size={16} className="absolute left-3 top-1/2 -translate-y-1/2 text-gray-400 pointer-events-none" />
        <select
          id="week-start-select"
          value={weekStart}
          onChange={(e) => { haptics.tap(); setWeekStart(e.target.value as WeekStart) }}
          className="input-field w-full !pl-9 appearance-none cursor-pointer"
        >
          <option value="auto">{t('settings.weekStartAuto')}</option>
          <option value="monday">{dayLabel(1)}</option>
          <option value="sunday">{dayLabel(0)}</option>
        </select>
      </div>
    </div>
  )
}

function AboutVersion() {
  return (
    <div className="pt-4 border-t border-gray-200 dark:border-ink-700">
      <div className="text-xs uppercase tracking-wide text-gray-400 mb-2">{t('about.title' as MessageKey)}</div>
      <p className="text-sm text-gray-500 dark:text-gray-400">
        {t('about.version' as MessageKey, { version: __APP_VERSION__ })}
      </p>
    </div>
  )
}

function GithubSection() {
  const haptics = useHaptics()
  const [searchParams, setSearchParams] = useSearchParams()
  const { data: status, isLoading } = useGithubStatus()
  const syncGithub = useSyncGithub()
  const updateSettings = useUpdateGithubSettings()
  const disconnect = useDisconnectGithub()
  const [banner, setBanner] = useState('')
  const [error, setError] = useState('')

  useEffect(() => {
    const connected = searchParams.get('github_connected')
    const err = searchParams.get('github_error')
    if (connected) setBanner(t('github.connectedBanner' as MessageKey))
    if (err) setError(t('github.connectError' as MessageKey))
    if (connected || err) {
      searchParams.delete('github_connected')
      searchParams.delete('github_error')
      setSearchParams(searchParams, { replace: true })
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [])

  const connection = status?.connection ?? null

  const connect = async () => {
    haptics.tap()
    setError('')
    try {
      const { url } = await api.get<{ url: string }>('/github/connect')
      window.location.href = url
    } catch (e) {
      setError(e instanceof Error ? e.message : t('github.connectError' as MessageKey))
    }
  }

  const runSync = async () => {
    setError('')
    try {
      await syncGithub.mutateAsync()
      haptics.success()
    } catch (e) {
      setError(e instanceof Error ? e.message : t('github.syncError' as MessageKey))
    }
  }

  const trackers: { key: 'sync_issues' | 'sync_pull_requests' | 'sync_security'; label: string; desc: string; count: number }[] = [
    {
      key: 'sync_issues',
      label: t('github.issues' as MessageKey),
      desc: t('github.issuesDescription' as MessageKey),
      count: status?.counts.issues ?? 0,
    },
    {
      key: 'sync_pull_requests',
      label: t('github.pullRequests' as MessageKey),
      desc: t('github.pullRequestsDescription' as MessageKey),
      count: status?.counts.pull_requests ?? 0,
    },
    {
      key: 'sync_security',
      label: t('github.security' as MessageKey),
      desc: t('github.securityDescription' as MessageKey),
      count: status?.counts.security ?? 0,
    },
  ]

  if (isLoading) {
    return <div className="py-6 text-sm text-gray-400">{t('common.loading')}</div>
  }

  return (
    <div className="max-w-2xl space-y-5">
      <SectionTitle title={t('github.title' as MessageKey)} />
      <p className="text-sm text-gray-500 dark:text-gray-400">{t('github.description' as MessageKey)}</p>

      {banner && (
        <div className="px-3 py-2 text-sm bg-orange-50 dark:bg-ink-750 text-orange-700 dark:text-orange-400">{banner}</div>
      )}
      {error && <div className="px-3 py-2 text-sm text-red-500">{error}</div>}

      <div className="surface p-4 flex flex-wrap items-center gap-3">
        <Github size={18} className="text-gray-500 dark:text-ink-300" />
        <div className="flex-1 min-w-[12rem]">
          <div className="text-sm font-medium">
            {connection ? t('github.signedInAs' as MessageKey, { login: connection.github_login || '' }) : t('github.notConnected' as MessageKey)}
          </div>
          <div className="text-xs text-gray-400 truncate">
            {!status?.configured
              ? t('github.notConfigured' as MessageKey)
              : connection?.last_synced_at
                ? t('github.lastSynced' as MessageKey, { date: formatDueDate(connection.last_synced_at) })
                : t('github.neverSynced' as MessageKey)}
          </div>
        </div>
        {connection ? (
          <div className="flex gap-2">
            <button onClick={runSync} disabled={syncGithub.isPending} className="btn-secondary text-sm disabled:opacity-50">
              {syncGithub.isPending ? t('github.syncing' as MessageKey) : t('github.syncNow' as MessageKey)}
            </button>
            <button
              onClick={() => {
                if (!confirm(t('github.disconnectConfirm' as MessageKey))) return
                haptics.error()
                disconnect.mutate(true)
              }}
              className="btn-secondary text-sm inline-flex items-center"
            >
              <Unlink size={14} className="mr-1.5" /> {t('common.disconnect' as MessageKey)}
            </button>
          </div>
        ) : (
          <button onClick={connect} disabled={!status?.configured} className="btn-primary text-sm disabled:opacity-40">
            {t('github.signIn' as MessageKey)}
          </button>
        )}
      </div>

      {connection?.last_error && <p className="text-sm text-red-500">{connection.last_error}</p>}

      <div className="space-y-2">
        {trackers.map((tracker) => (
          <div key={tracker.key} className="surface p-4 flex items-center gap-4">
            <div className="flex-1 min-w-0">
              <div className="text-sm font-medium">{tracker.label}</div>
              <div className="text-xs text-gray-400">{tracker.desc}</div>
            </div>
            {connection && <span className="text-xs text-gray-400">{tracker.count}</span>}
            <NotifToggle
              checked={connection ? connection[tracker.key] : false}
              onChange={(v) => {
                if (!connection) return
                haptics.tap()
                updateSettings.mutate({ [tracker.key]: v })
              }}
            />
          </div>
        ))}
      </div>

      <p className="text-xs text-gray-400">{t('github.accessNote' as MessageKey)}</p>
    </div>
  )
}

function ProfileSection({ user, setUser }: { user: any; setUser: (u: any) => void }) {
  const { logout } = useAuthStore()
  const navigate = useNavigate()
  const [name, setName] = useState(user?.name || '')
  const [avatarUrl, setAvatarUrl] = useState(user?.avatar_url || '')
  const [saved, setSaved] = useState(false)
  const [hasPin, setHasPin] = useState(false)
  const [pinInput, setPinInput] = useState('')
  const [showPinForm, setShowPinForm] = useState(false)
  const haptics = useHaptics()

  const signOut = async () => {
    haptics.tap()
    await logout()
    navigate('/login')
  }

  useEffect(() => {
    api.get<{ has_pin: boolean }>('/user/pin/status').then((d) => setHasPin(d.has_pin)).catch(() => {})
  }, [])

  const save = async () => {
    const { user: updated } = await api.patch<{ user: any }>('/user', { name, avatar_url: avatarUrl })
    setUser(updated)
    haptics.success()
    setSaved(true)
    setTimeout(() => setSaved(false), 2000)
  }

  const setPin = async () => {
    if (!/^\d{4,6}$/.test(pinInput)) return
    await api.post('/user/pin', { pin: pinInput })
    haptics.success()
    setHasPin(true)
    setPinInput('')
    setShowPinForm(false)
  }

  const removePin = async () => {
    await api.delete('/user/pin')
    setHasPin(false)
  }

  const safeAvatarUrl = safeHttpUrl(avatarUrl)

  return (
    <div className="max-w-md space-y-4">
      <SectionTitle title={t('settings.profile' as MessageKey)} />
      <div className="flex items-center gap-4">
        {safeAvatarUrl ? (
          <img src={safeAvatarUrl} className="w-16 h-16 flex-shrink-0 rounded-full object-cover" alt="" />
        ) : (
          <div className="w-16 h-16 flex-shrink-0 rounded-full bg-orange-500 flex items-center justify-center text-white text-2xl font-bold">
            {name?.[0]?.toUpperCase()}
          </div>
        )}
        <div className="text-sm text-gray-500 dark:text-gray-400">{user?.email}</div>
      </div>

      <div>
        <label className="text-xs uppercase tracking-wide text-gray-400 mb-1 block">{t('common.name' as MessageKey)}</label>
        <input value={name} onChange={(e) => setName(e.target.value)} className="input-field" />
      </div>
      <div>
        <label className="text-xs uppercase tracking-wide text-gray-400 mb-1 block">{t('settings.avatarUrl' as MessageKey)}</label>
        <input value={avatarUrl} onChange={(e) => setAvatarUrl(e.target.value)} placeholder="https://..." className="input-field" />
      </div>
      <button onClick={save} className="btn-primary">
        {saved ? <><Check size={16} className="mr-2" /> {t('common.saved' as MessageKey)}</> : t('settings.saveProfile' as MessageKey)}
      </button>

      {}
      <div className="pt-4 border-t border-gray-200 dark:border-ink-700">
        <div className="flex items-center gap-2 mb-2">
          <Lock size={16} className="text-gray-400" />
          <span className="text-sm font-medium">{t('settings.appPin' as MessageKey)}</span>
          {hasPin && <span className="text-xs px-1.5 py-0.5 bg-green-100 text-green-700 dark:bg-green-950 dark:text-green-400 rounded">{t('common.enabled')}</span>}
        </div>
        <p className="text-sm text-gray-500 dark:text-gray-400 mb-2">
          {t('settings.pinDescription' as MessageKey)}
        </p>
        {hasPin ? (
          <button onClick={removePin} className="btn-secondary text-sm">{t('settings.removePin' as MessageKey)}</button>
        ) : showPinForm ? (
          <div className="flex gap-2">
            <input
              value={pinInput}
              onChange={(e) => setPinInput(e.target.value.replace(/\D/g, '').slice(0, 6))}
              type="password"
              inputMode="numeric"
              placeholder={t('settings.pinPlaceholder' as MessageKey)}
              className="input-field w-32"
            />
            <button onClick={setPin} className="btn-primary">{t('settings.setPin' as MessageKey)}</button>
          </div>
        ) : (
          <button onClick={() => setShowPinForm(true)} className="btn-secondary text-sm">{t('settings.setUpPin' as MessageKey)}</button>
        )}
      </div>

      <ConnectedAccounts />

      <div className="pt-4 border-t border-gray-200 dark:border-ink-700">
        <button onClick={signOut} className="btn-secondary text-sm inline-flex items-center gap-2">
          <LogOut size={16} /> {t('settings.signOut' as MessageKey)}
        </button>
      </div>
    </div>
  )
}

const PROVIDER_LABEL: Record<string, string> = { github: 'GitHub', google: 'Google' }

function GoogleGlyph() {
  return (
    <svg width="16" height="16" viewBox="0 0 24 24" aria-hidden>
      <path fill="#4285F4" d="M22.56 12.25c0-.78-.07-1.53-.2-2.25H12v4.26h5.92c-.26 1.37-1.04 2.53-2.21 3.31v2.77h3.57c2.08-1.92 3.28-4.74 3.28-8.09z"/>
      <path fill="#34A853" d="M12 23c2.97 0 5.46-.98 7.28-2.66l-3.57-2.77c-.98.66-2.23 1.06-3.71 1.06-2.86 0-5.29-1.93-6.16-4.53H2.18v2.84C3.99 20.53 7.7 23 12 23z"/>
      <path fill="#FBBC05" d="M5.84 14.09c-.22-.66-.35-1.36-.35-2.09s.13-1.43.35-2.09V7.07H2.18C1.43 8.55 1 10.22 1 12s.43 3.45 1.18 4.93l3.66-2.84z"/>
      <path fill="#EA4335" d="M12 5.38c1.62 0 3.06.56 4.21 1.64l3.15-3.15C17.45 2.09 14.97 1 12 1 7.7 1 3.99 3.47 2.18 7.07l3.66 2.84c.87-2.6 3.3-4.53 6.16-4.53z"/>
    </svg>
  )
}

type LinkedData = { accounts: { provider: string; provider_email?: string | null }[]; has_password: boolean }

function ConnectedAccounts() {
  const haptics = useHaptics()
  const [searchParams, setSearchParams] = useSearchParams()
  const [data, setData] = useState<LinkedData | null>(null)
  const [providers, setProviders] = useState<{ github: boolean; google: boolean }>({ github: false, google: false })
  const [banner, setBanner] = useState('')
  const [busy, setBusy] = useState('')

  const load = () => api.get<LinkedData>('/auth/linked').then(setData).catch(() => {})

  useEffect(() => {
    load()
    api.get<{ github: boolean; google: boolean }>('/auth/providers').then(setProviders).catch(() => {})

    const linked = searchParams.get('linked')
    const err = searchParams.get('link_error')
    if (linked) setBanner(t('settings.connectedBanner' as MessageKey, { provider: PROVIDER_LABEL[linked] || linked }))
    else if (err === 'in_use') setBanner(t('settings.linkedInUse' as MessageKey))
    if (linked || err) {
      searchParams.delete('linked')
      searchParams.delete('link_error')
      setSearchParams(searchParams, { replace: true })
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [])

  const connect = (p: 'github' | 'google') => {
    haptics.tap()
    window.location.href = `/api/auth/${p}?link=1`
  }

  const disconnect = async (p: 'github' | 'google') => {
    setBusy(p)
    try {
      await api.post('/auth/unlink', { provider: p })
      haptics.tap()
      await load()
    } finally {
      setBusy('')
    }
  }

  const rows: { id: 'github' | 'google'; label: string; glyph: React.ReactNode }[] = [
    { id: 'github', label: 'GitHub', glyph: <Github size={16} /> },
    { id: 'google', label: 'Google', glyph: <GoogleGlyph /> },
  ]

  return (
    <div className="pt-4 border-t border-gray-200 dark:border-ink-700">
      <div className="flex items-center gap-2 mb-1">
        <Link2 size={16} className="text-gray-400" />
        <span className="text-sm font-medium">{t('settings.connectedAccounts' as MessageKey)}</span>
      </div>
      <p className="text-sm text-gray-500 dark:text-gray-400 mb-3">
        {t('settings.connectedAccountsDescription' as MessageKey)}
      </p>

      {banner && (
        <div className="mb-3 px-3 py-2 text-sm bg-orange-50 dark:bg-ink-750 text-orange-700 dark:text-orange-400">
          {banner}
        </div>
      )}

      <div className="space-y-2">
        {rows.map(({ id, label, glyph }) => {
          const linked = data?.accounts.find((a) => a.provider === id)
          const configured = providers[id]
          return (
            <div key={id} className="flex items-center gap-3 surface px-3 py-2.5">
              <span className="w-4 flex justify-center">{glyph}</span>
              <div className="min-w-0 flex-1">
                <div className="text-sm font-medium">{label}</div>
                <div className="text-xs text-gray-400 truncate">
                  {linked
                    ? linked.provider_email || t('common.connected' as MessageKey)
                    : configured ? t('settings.notConnected' as MessageKey) : t('settings.notConfigured' as MessageKey)}
                </div>
              </div>
              {linked ? (
                <button
                  onClick={() => disconnect(id)}
                  disabled={busy === id}
                  className="btn-secondary text-sm disabled:opacity-50 inline-flex items-center"
                >
                  <Unlink size={14} className="mr-1.5" /> {t('common.disconnect' as MessageKey)}
                </button>
              ) : (
                <button
                  onClick={() => connect(id)}
                  disabled={!configured}
                  className="btn-secondary text-sm disabled:opacity-40 disabled:cursor-not-allowed"
                >
                  {t('common.connect' as MessageKey)}
                </button>
              )}
            </div>
          )
        })}
      </div>
    </div>
  )
}

function NotifToggle({ checked, onChange }: { checked: boolean; onChange: (v: boolean) => void }) {
  return (
    <label className="cursor-pointer inline-flex">
      <input type="checkbox" checked={checked} onChange={(e) => onChange(e.target.checked)} className="sr-only peer" />
      <div className="w-9 h-5 bg-gray-300 dark:bg-ink-600 peer-checked:bg-orange-500 rounded-full relative transition-colors after:content-[''] after:absolute after:top-0.5 after:left-0.5 after:bg-white after:w-4 after:h-4 after:rounded-full after:transition-transform peer-checked:after:translate-x-4" />
    </label>
  )
}

type ChannelPrefs = Record<string, { push: boolean; email: boolean }>

function NotificationsSection() {
  const haptics = useHaptics()
  const [prefs, setPrefs] = useState<ChannelPrefs | null>(null)
  const [pushState, setPushState] = useState<PushState>('unsupported')
  const [busy, setBusy] = useState(false)
  const [testMsg, setTestMsg] = useState('')

  const NOTIF_TYPES = [
    { key: 'task_reminder', label: t('settings.notifTaskReminder' as MessageKey), desc: t('settings.notifTaskReminderDesc' as MessageKey) },
    { key: 'task_due_soon', label: t('settings.notifTaskDueSoon' as MessageKey), desc: t('settings.notifTaskDueSoonDesc' as MessageKey) },
    { key: 'task_assigned', label: t('settings.notifTaskAssigned' as MessageKey), desc: t('settings.notifTaskAssignedDesc' as MessageKey) },
    { key: 'list_shared', label: t('settings.notifListShared' as MessageKey), desc: t('settings.notifListSharedDesc' as MessageKey) },
    { key: 'task_completed_by', label: t('settings.notifTaskCompleted' as MessageKey), desc: t('settings.notifTaskCompletedDesc' as MessageKey) },
  ]

  useEffect(() => {
    api.get<{ prefs: ChannelPrefs }>('/user/notification-prefs').then((d) => setPrefs(d.prefs)).catch(() => {})
    getPushState().then(setPushState).catch(() => {})
  }, [])

  const setChannel = (typeKey: string, channel: 'push' | 'email', value: boolean) => {
    if (!prefs) return
    haptics.tap()
    const next = { ...prefs, [typeKey]: { ...prefs[typeKey], [channel]: value } }
    setPrefs(next)
    api.put('/user/notification-prefs', { prefs: next }).catch(() => {})
  }

  const toggleDevicePush = async () => {
    if (busy) return
    setBusy(true)
    try {
      setPushState(pushState === 'subscribed' ? await disablePush() : await enablePush())
    } finally {
      setBusy(false)
    }
  }

  const sendTest = async () => {
    setTestMsg(t('notifications.testing' as MessageKey))
    const local = await showLocalTestNotification().catch(() => false)
    let server: { subscriptions: number } | null = null
    try {
      server = await sendTestPush()
    } catch {
      server = null
    }
    setTestMsg(
      t('notifications.testResult' as MessageKey, {
        local: local ? t('notifications.testShown' as MessageKey) : t('notifications.testFailed' as MessageKey),
        server: server
          ? tCount('notifications.testServerSent', server.subscriptions, { count: server.subscriptions })
          : t('notifications.testFailed' as MessageKey),
      })
    )
    setTimeout(() => setTestMsg(''), 12000)
  }

  return (
    <div className="max-w-lg space-y-5">
      <SectionTitle title={t('notifications.title' as MessageKey)} />

      <div className="surface p-4 flex items-center justify-between gap-4">
        <div>
          <div className="text-sm font-medium">{t('notifications.pushOnDevice' as MessageKey)}</div>
          <div className="text-xs text-gray-400">
            {pushState === 'unsupported' && t('notifications.pushUnsupported' as MessageKey)}
            {pushState === 'denied' && t('notifications.pushBlocked' as MessageKey)}
            {pushState === 'subscribed' && t('notifications.pushSubscribed' as MessageKey)}
            {pushState === 'unsubscribed' && t('notifications.pushUnsubscribed' as MessageKey)}
          </div>
        </div>
        {pushState === 'unsupported' || pushState === 'denied' ? (
          <span className="text-xs text-gray-400 whitespace-nowrap">{pushState === 'denied' ? t('notifications.blocked' as MessageKey) : t('notifications.na' as MessageKey)}</span>
        ) : (
          <button
            onClick={toggleDevicePush}
            disabled={busy}
            className={`${pushState === 'subscribed' ? 'btn-secondary' : 'btn-primary'} text-sm whitespace-nowrap disabled:opacity-50`}
          >
            {pushState === 'subscribed' ? t('notifications.turnOff' as MessageKey) : t('notifications.turnOn' as MessageKey)}
          </button>
        )}
      </div>

      {pushState === 'subscribed' && (
        <div className="flex items-center gap-3 -mt-2">
          <button onClick={sendTest} className="btn-secondary text-sm">{t('notifications.sendTest' as MessageKey)}</button>
          {testMsg && <span className="text-xs text-gray-400">{testMsg}</span>}
        </div>
      )}

      <div>
        <div className="grid grid-cols-[1fr_5rem_4rem] items-center gap-x-3 px-1 pb-2 text-[11px] uppercase tracking-wider text-gray-400 font-semibold border-b border-gray-200 dark:border-ink-700">
          <span>{t('notifications.notifyMe' as MessageKey)}</span>
          <span className="text-center">{t('notifications.push' as MessageKey)}</span>
          <span className="text-center">{t('common.email' as MessageKey)}</span>
        </div>
        {prefs ? NOTIF_TYPES.map((nt) => (
          <div key={nt.key} className="grid grid-cols-[1fr_5rem_4rem] items-center gap-x-3 px-1 py-3 border-b border-gray-100 dark:border-ink-800">
            <div>
              <div className="text-sm font-medium">{nt.label}</div>
              <div className="text-xs text-gray-400">{nt.desc}</div>
            </div>
            <div className="flex justify-center">
              <NotifToggle checked={!!prefs[nt.key]?.push} onChange={(v) => setChannel(nt.key, 'push', v)} />
            </div>
            <div className="flex justify-center">
              <NotifToggle checked={!!prefs[nt.key]?.email} onChange={(v) => setChannel(nt.key, 'email', v)} />
            </div>
          </div>
        )) : (
          <div className="py-6 text-center text-sm text-gray-400">{t('common.loading')}</div>
        )}
      </div>

      <p className="text-xs text-gray-400">
        {t('notifications.footer' as MessageKey)}
      </p>
    </div>
  )
}

function ApiKeysManager() {
  const { data: keys } = useApiKeys()
  const createKey = useCreateApiKey()
  const deleteKey = useDeleteApiKey()
  const haptics = useHaptics()
  const [name, setName] = useState('')
  const [showForm, setShowForm] = useState(false)
  const [revealed, setRevealed] = useState<{ name: string; raw_key: string } | null>(null)
  const [copied, setCopied] = useState(false)

  const handleCreate = async () => {
    if (!name.trim()) return
    const key = await createKey.mutateAsync(name.trim())
    haptics.success()
    setRevealed({ name: key.name, raw_key: key.raw_key })
    setName('')
    setShowForm(false)
  }

  const copyKey = () => {
    if (!revealed) return
    navigator.clipboard.writeText(revealed.raw_key)
    setCopied(true)
    haptics.success()
    setTimeout(() => setCopied(false), 2000)
  }

  return (
    <div className="space-y-3">
      {revealed && (
        <div className="surface p-4 border-orange-300 dark:border-orange-800">
          <div className="text-sm font-medium mb-1">{t('settings.apiKeyCreated' as MessageKey, { name: revealed.name })}</div>
          <p className="text-sm text-gray-500 dark:text-gray-400 mb-2">
            {t('settings.apiKeyCopyWarning' as MessageKey)}
          </p>
          <div className="flex gap-2">
            <code className="flex-1 text-xs bg-gray-100 dark:bg-ink-900 px-2 py-2 truncate rounded">{revealed.raw_key}</code>
            <button onClick={copyKey} className="btn-secondary px-3">
              {copied ? <Check size={14} /> : <Copy size={14} />}
            </button>
          </div>
          <button onClick={() => setRevealed(null)} className="text-sm text-gray-400 hover:text-gray-600 dark:hover:text-white mt-2">
            {t('common.done')}
          </button>
        </div>
      )}

      {keys?.map((k) => (
        <div key={k.id} className="surface p-3 flex items-center gap-3">
          <div className="flex-1 min-w-0">
            <div className="text-sm font-medium">{k.name}</div>
            <div className="text-xs text-gray-400 font-mono">
              {t('settings.apiKeyMeta' as MessageKey, {
                prefix: k.key_prefix,
                used: k.last_used_at ? t('settings.apiKeyLastUsed' as MessageKey, { date: formatDueDate(k.last_used_at) }) : t('settings.apiKeyNeverUsed' as MessageKey),
              })}
            </div>
          </div>
          <button
            onClick={() => {
              if (confirm(t('settings.revokeConfirm' as MessageKey, { name: k.name }))) {
                haptics.error()
                deleteKey.mutate(k.id)
              }
            }}
            className="text-gray-400 hover:text-red-500"
            aria-label={t('settings.revokeLabel' as MessageKey, { name: k.name })}
          >
            <Trash2 size={15} />
          </button>
        </div>
      ))}

      {showForm ? (
        <div className="surface p-4 space-y-3">
          <input
            value={name}
            onChange={(e) => setName(e.target.value)}
            onKeyDown={(e) => e.key === 'Enter' && handleCreate()}
            placeholder={t('settings.apiKeyPlaceholder' as MessageKey)}
            className="input-field w-full"
          />
          <div className="flex gap-2">
            <button onClick={handleCreate} disabled={createKey.isPending} className="btn-primary flex-1">
              {createKey.isPending ? t('settings.creatingKey' as MessageKey) : t('settings.createKey' as MessageKey)}
            </button>
            <button onClick={() => setShowForm(false)} className="btn-secondary px-4"><X size={16} /></button>
          </div>
        </div>
      ) : (
        <button onClick={() => setShowForm(true)} className="btn-secondary w-full">
          <Plus size={16} className="mr-2" /> {t('settings.newApiKey' as MessageKey)}
        </button>
      )}
    </div>
  )
}

function AssistantsSection() {
  const haptics = useHaptics()
  const [apps, setApps] = useState<ConnectedApp[]>([])
  const [url, setUrl] = useState(`${window.location.origin}/mcp`)
  const [copied, setCopied] = useState(false)

  const load = () =>
    api.get<{ grants: ConnectedApp[]; mcp_url: string }>('/oauth/grants')
      .then((d) => { setApps(d.grants); setUrl(d.mcp_url) })
      .catch(() => {})
  useEffect(() => { load() }, [])

  const copy = async () => {
    await navigator.clipboard.writeText(url)
    haptics.success()
    setCopied(true)
    setTimeout(() => setCopied(false), 2000)
  }

  const disconnect = async (app: ConnectedApp) => {
    if (!confirm(t('settings.assistantsDisconnectConfirm' as MessageKey, { name: app.client_name }))) return
    await api.delete(`/oauth/grants/${app.id}`).catch(() => {})
    load()
  }

  return (
    <div className="space-y-4">
      <SectionTitle title={t('settings.assistants' as MessageKey)} />
      <p className="text-sm text-gray-500 dark:text-gray-400">{t('settings.assistantsDescription' as MessageKey)}</p>
      <div className="flex gap-2">
        <code className="flex-1 text-sm bg-gray-100 dark:bg-ink-900 px-3 py-2 truncate rounded select-all">{url}</code>
        <button onClick={copy} className="btn-secondary px-3" aria-label={t('settings.assistantsCopy' as MessageKey)}>
          {copied ? <Check size={14} /> : <Copy size={14} />}
        </button>
      </div>
      <div className="surface p-4 space-y-2 text-sm text-gray-500 dark:text-gray-400">
        <p><strong className="text-gray-900 dark:text-white">Claude</strong> {t('settings.assistantsClaude' as MessageKey)}</p>
        <p><strong className="text-gray-900 dark:text-white">ChatGPT</strong> {t('settings.assistantsChatgpt' as MessageKey)}</p>
      </div>
      {apps.map((app) => (
        <div key={app.id} className="surface p-3 flex items-center gap-3">
          <div className="flex-1 min-w-0">
            <div className="text-sm font-medium truncate">{app.client_name}</div>
            <div className="text-xs text-gray-400">
              {app.last_used_at
                ? t('settings.apiKeyLastUsed' as MessageKey, { date: formatDueDate(app.last_used_at) })
                : t('settings.apiKeyNeverUsed' as MessageKey)}
            </div>
          </div>
          <button
            onClick={() => disconnect(app)}
            className="text-gray-400 hover:text-red-500"
            aria-label={t('settings.revokeLabel' as MessageKey, { name: app.client_name })}
          >
            <Trash2 size={15} />
          </button>
        </div>
      ))}
    </div>
  )
}

function IntegrationsSection() {
  const examples = [
    { name: 'n8n', desc: t('settings.integrationN8nDesc' as MessageKey) },
    { name: 'Zapier', desc: t('settings.integrationZapierDesc' as MessageKey) },
    { name: 'GitHub Actions', desc: t('settings.integrationGithubActionsDesc' as MessageKey) },
  ]
  return (
    <div className="max-w-2xl space-y-8">
      <AssistantsSection />

      <div className="space-y-4">
        <SectionTitle title={t('settings.apiKeys' as MessageKey)} />
        <p className="text-sm text-gray-500 dark:text-gray-400">
          {t('settings.apiKeysDescription' as MessageKey)}
        </p>
        <ApiKeysManager />
      </div>

      <div className="space-y-4">
        <SectionTitle title={t('settings.webhooksAndIntegrations' as MessageKey)} />
        <p className="text-sm text-gray-500 dark:text-gray-400">
          {t('settings.webhooksIntegrationsDescription' as MessageKey)}
        </p>
        <div className="space-y-2">
          {examples.map((ex) => (
            <div key={ex.name} className="surface p-4">
              <div className="flex items-center gap-2 font-medium mb-1">
                <Plug size={16} className="text-orange-500" /> {ex.name}
              </div>
              <p className="text-sm text-gray-500 dark:text-gray-400">{ex.desc}</p>
            </div>
          ))}
        </div>
        <div className="surface p-4">
          <div className="text-xs uppercase tracking-wide text-gray-400 mb-2">{t('settings.webhookPayloadExample' as MessageKey)}</div>
          <pre className="text-xs bg-gray-100 dark:bg-ink-900 p-3 overflow-x-auto rounded">{`POST /api/hooks/<incoming-webhook-token>
{
  "title": "Review PR",
  "due": "tomorrow at 3pm",
  "list": "Work",
  "priority": "high",
  "tags": ["code-review"]
}`}</pre>
        </div>
        <div className="surface p-4">
          <div className="text-xs uppercase tracking-wide text-gray-400 mb-2">{t('settings.apiAccessExample' as MessageKey)}</div>
          <pre className="text-xs bg-gray-100 dark:bg-ink-900 p-3 overflow-x-auto rounded">{`GET /api/tasks
Authorization: Bearer <api-key>`}</pre>
        </div>
      </div>
    </div>
  )
}

function KeepImport() {
  const qc = useQueryClient()
  const haptics = useHaptics()
  const [notes, setNotes] = useState<any[]>([])
  const [fileName, setFileName] = useState('')
  const [listName, setListName] = useState('Google Keep')
  const [includeArchived, setIncludeArchived] = useState(true)
  const [includeTrashed, setIncludeTrashed] = useState(false)
  const [parsing, setParsing] = useState(false)
  const [busy, setBusy] = useState(false)
  const [result, setResult] = useState('')
  const [error, setError] = useState('')

  const isKeepNote = (o: any) =>
    o && typeof o === 'object' &&
    (typeof o.textContent === 'string' || Array.isArray(o.listContent) ||
      typeof o.title === 'string' || typeof o.userEditedTimestampUsec === 'number')

  const onZip = async (file: File | undefined) => {
    setError('')
    setResult('')
    setNotes([])
    setFileName('')
    if (!file) return
    setParsing(true)
    try {
      const buf = new Uint8Array(await file.arrayBuffer())

      const entries = unzipSync(buf, { filter: (f) => f.name.toLowerCase().endsWith('.json') })
      const decoder = new TextDecoder()
      const parsed: any[] = []
      for (const path of Object.keys(entries)) {
        try {
          const obj = JSON.parse(decoder.decode(entries[path]))
          if (isKeepNote(obj)) parsed.push(obj)
        } catch {

        }
      }
      if (parsed.length === 0) {
        setError(t('settings.keepNoNotes' as MessageKey))
        return
      }
      setFileName(file.name)
      setNotes(parsed)
    } catch {
      setError(t('settings.keepReadError' as MessageKey))
    } finally {
      setParsing(false)
    }
  }

  const runImport = async () => {
    if (notes.length === 0 || busy) return
    setBusy(true)
    setError('')
    setResult('')
    try {
      const res = await api.post<{ imported: number; subtasks: number; skipped: number; list: { name: string } }>(
        '/user/import/google-keep',
        { notes, listName, includeArchived, includeTrashed }
      )
      haptics.success()
      setResult(
        tCount('settings.keepResultNotes', res.imported, { count: res.imported }) +
          (res.subtasks ? tCount('settings.keepResultItems', res.subtasks, { count: res.subtasks }) : '') +
          t('settings.keepResultInto' as MessageKey, { list: res.list.name }) +
          (res.skipped ? t('settings.keepResultSkipped' as MessageKey, { count: res.skipped }) : '')
      )
      setNotes([])
      setFileName('')
      qc.invalidateQueries({ queryKey: ['lists'] })
      qc.invalidateQueries({ queryKey: ['tasks'] })
      qc.invalidateQueries({ queryKey: ['tags'] })
    } catch (e) {
      setError(e instanceof Error ? e.message : t('settings.keepImportFailed' as MessageKey))
    } finally {
      setBusy(false)
    }
  }

  return (
    <div>
      <div className="text-sm font-medium mb-1">{t('settings.keepImportTitle' as MessageKey)}</div>
      <p className="text-sm text-gray-500 dark:text-gray-400 mb-2">
        {tNodes('settings.keepImportDescription' as MessageKey, {
          takeout: (
            <a href="https://takeout.google.com/" target="_blank" rel="noreferrer" className="text-orange-500 hover:underline inline-flex items-center gap-0.5">
              Google Takeout <ExternalLink size={12} />
            </a>
          ),
          code: <code className="text-xs">.zip</code>,
        })}
      </p>

      <label className={`btn-secondary inline-flex ${parsing ? 'opacity-60 pointer-events-none' : 'cursor-pointer'}`}>
        <Upload size={16} className="mr-2" /> {parsing ? t('settings.readingZip' as MessageKey) : t('settings.chooseTakeoutZip' as MessageKey)}
        <input
          type="file"
          accept=".zip,application/zip"
          className="hidden"
          disabled={parsing}
          onChange={(e) => onZip(e.target.files?.[0])}
        />
      </label>

      {notes.length > 0 && (
        <div className="mt-3 space-y-3 surface p-3">
          <div className="text-sm">
            {tNodes('settings.keepFound' as MessageKey, {
              count: <strong>{tCount('settings.keepNoteCount', notes.length, { count: notes.length })}</strong>,
            })}
            {fileName && <span className="text-gray-400"> {t('settings.keepFoundInFile' as MessageKey, { fileName })}</span>}
          </div>
          <div>
            <label className="text-xs uppercase tracking-wide text-gray-400 mb-1 block">{t('settings.keepImportIntoList' as MessageKey)}</label>
            <input value={listName} onChange={(e) => setListName(e.target.value)} className="input-field" placeholder="Google Keep" />
          </div>
          <label className="flex items-center gap-2 text-sm cursor-pointer">
            <input type="checkbox" checked={includeArchived} onChange={(e) => setIncludeArchived(e.target.checked)} className="accent-orange-500" />
            {t('settings.keepIncludeArchived' as MessageKey)}
          </label>
          <label className="flex items-center gap-2 text-sm cursor-pointer">
            <input type="checkbox" checked={includeTrashed} onChange={(e) => setIncludeTrashed(e.target.checked)} className="accent-orange-500" />
            {t('settings.keepIncludeTrashed' as MessageKey)}
          </label>
          <button onClick={runImport} disabled={busy} className="btn-primary disabled:opacity-50">
            {busy ? t('settings.keepImporting' as MessageKey) : tCount('settings.keepImportButton', notes.length, { count: notes.length })}
          </button>
        </div>
      )}

      {result && <p className="mt-2 text-sm text-green-600 dark:text-green-400">{result}</p>}
      {error && <p className="mt-2 text-sm text-red-500">{error}</p>}
    </div>
  )
}

function BackupImport() {
  const qc = useQueryClient()
  const [busy, setBusy] = useState(false)
  const [message, setMessage] = useState<{ text: string; error?: boolean } | null>(null)

  const onFile = async (input: HTMLInputElement) => {
    const file = input.files?.[0]
    input.value = ''
    if (!file) return
    setBusy(true)
    setMessage(null)
    try {
      let data: unknown
      try {
        data = JSON.parse(await file.text())
      } catch {
        throw new Error(t('settings.importInvalid' as MessageKey))
      }
      const res = await api.post<{ lists: number; tasks: number }>('/user/import/orangtask', data)
      setMessage({ text: t('settings.importDone' as MessageKey, { lists: res.lists, tasks: res.tasks }) })
      qc.invalidateQueries()
    } catch (e) {
      setMessage({ text: e instanceof Error ? e.message : t('settings.importInvalid' as MessageKey), error: true })
    } finally {
      setBusy(false)
    }
  }

  return (
    <div>
      <div className="text-sm font-medium mb-1">{t('settings.importData' as MessageKey)}</div>
      <p className="text-sm text-gray-500 dark:text-gray-400 mb-2">{t('settings.importDataDescription' as MessageKey)}</p>
      <label className={`btn-secondary inline-flex focus-within:ring-2 focus-within:ring-orange-500 ${busy ? 'opacity-60 pointer-events-none' : 'cursor-pointer'}`}>
        <Upload size={16} className="mr-2" /> {t('settings.importJson' as MessageKey)}
        <input
          type="file"
          accept=".json,application/json"
          className="sr-only"
          disabled={busy}
          onChange={(e) => onFile(e.currentTarget)}
        />
      </label>
      {message && (
        <p role="status" className={`mt-2 text-sm ${message.error ? 'text-red-500' : 'text-green-600 dark:text-green-400'}`}>{message.text}</p>
      )}
    </div>
  )
}

function DataSection({ user, logout }: { user: any; logout: () => void }) {
  const navigate = useNavigate()
  const haptics = useHaptics()
  const [confirmEmail, setConfirmEmail] = useState('')
  const [showDelete, setShowDelete] = useState(false)

  const exportData = () => {
    haptics.tap()
    window.location.href = '/api/user/export'
  }

  const deleteAccount = async () => {
    if (confirmEmail.toLowerCase() !== user?.email?.toLowerCase()) return
    haptics.error()
    await api.delete('/user', { email: confirmEmail })
    await logout()
    navigate('/login')
  }

  return (
    <div className="max-w-md space-y-6">
      <SectionTitle title={t('settings.data' as MessageKey)} />

      <div>
        <div className="text-sm font-medium mb-1">{t('settings.exportData' as MessageKey)}</div>
        <p className="text-sm text-gray-500 dark:text-gray-400 mb-2">{t('settings.exportDataDescription' as MessageKey)}</p>
        <button onClick={exportData} className="btn-secondary">
          <Download size={16} className="mr-2" /> {t('settings.exportJson' as MessageKey)}
        </button>
      </div>

      <BackupImport />

      <div className="pt-6 border-t border-gray-200 dark:border-ink-700">
        <KeepImport />
      </div>

      <div className="pt-6 border-t border-gray-200 dark:border-ink-700">
        <div className="text-sm font-medium text-red-500 mb-1">{t('settings.deleteAccount' as MessageKey)}</div>
        <p className="text-sm text-gray-500 dark:text-gray-400 mb-2">
          {t('settings.deleteAccountDescription' as MessageKey)}
        </p>
        {showDelete ? (
          <div className="space-y-2">
            <p className="text-sm">{tNodes('settings.deleteConfirmInstruction' as MessageKey, { email: <strong>{user?.email}</strong> })}</p>
            <input
              value={confirmEmail}
              onChange={(e) => setConfirmEmail(e.target.value)}
              placeholder={user?.email}
              className="input-field"
            />
            <div className="flex gap-2">
              <button
                onClick={deleteAccount}
                disabled={confirmEmail.toLowerCase() !== user?.email?.toLowerCase()}
                className="btn-brand bg-red-500 text-white px-4 h-11 disabled:opacity-40"
              >
                <Trash2 size={16} className="mr-2" /> {t('settings.deleteForever' as MessageKey)}
              </button>
              <button onClick={() => setShowDelete(false)} className="btn-secondary px-4">{t('common.cancel')}</button>
            </div>
          </div>
        ) : (
          <button onClick={() => setShowDelete(true)} className="btn-brand bg-red-500 text-white px-4 h-11">
            <Trash2 size={16} className="mr-2" /> {t('settings.deleteAccount' as MessageKey)}
          </button>
        )}
      </div>
    </div>
  )
}

function LegalSection() {
  const navigate = useNavigate()
  return (
    <div className="max-w-md space-y-4">
      <SectionTitle title={t('settings.legal' as MessageKey)} />
      <div className="space-y-3">
        <button
          onClick={() => navigate('/legal')}
          className="w-full text-left surface p-4 hover:bg-gray-50 dark:hover:bg-ink-750 transition-colors flex items-center justify-between"
        >
          <div>
            <div className="text-sm font-medium">{t('legal.termsTitle' as MessageKey)}</div>
            <div className="text-xs text-gray-400">{t('settings.termsDescription' as MessageKey)}</div>
          </div>
          <ExternalLink size={16} className="text-gray-400" />
        </button>
        <a
          href="https://discord.gg/cpkfnRuRv7"
          target="_blank"
          rel="noopener noreferrer"
          className="w-full text-left surface p-4 hover:bg-gray-50 dark:hover:bg-ink-750 transition-colors flex items-center justify-between"
        >
          <div>
            <div className="text-sm font-medium">{t('settings.discordCommunity' as MessageKey)}</div>
            <div className="text-xs text-gray-400">{t('settings.discordDescription' as MessageKey)}</div>
          </div>
          <ExternalLink size={16} className="text-gray-400" />
        </a>
      </div>
    </div>
  )
}
