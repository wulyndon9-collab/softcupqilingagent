import { useEffect, useState } from 'react'
import { Bot, BrainCircuit, ChevronRight, ClipboardCheck, FileKey2, Home, Menu, Moon, PanelLeftClose, Settings, Shield, Sparkles, Sun } from 'lucide-react'
import { NavLink, Outlet } from 'react-router-dom'
import { authMode, LOCAL_IDENTITY_CHANGED_EVENT, localIdentityOptions, localIdentitySelection, setLocalIdentitySelection } from '../../auth/AuthProvider'
import { Badge } from '../../components/ui/Badge'
import { useConsoleLocale } from '../../i18n/ConsoleLocaleProvider'
import { useRuntimeMode } from '../../runtime/RuntimeModeProvider'

const navigation = [
  { to: '/', label: 'Overview', icon: Home, end: true },
  { to: '/chat', label: 'Agent Chat', icon: Bot },
  { to: '/approvals', label: 'Approval Center', icon: ClipboardCheck },
  { to: '/audit', label: 'Audit Trace', icon: FileKey2 },
  { to: '/knowledge', label: 'RAG Knowledge', icon: BrainCircuit },
  { to: '/settings', label: 'System Settings', icon: Settings },
]

export function ShellLayout() {
  const [collapsed, setCollapsed] = useState(false)
  const [dark, setDark] = useState(true)
  const [identity, setIdentity] = useState(localIdentitySelection)
  const { locale, toggleLocale, t } = useConsoleLocale()
  const { status, loading } = useRuntimeMode()

  useEffect(() => { document.documentElement.dataset.theme = dark ? 'dark' : 'light' }, [dark])
  useEffect(() => {
    const refresh = () => setIdentity(localIdentitySelection())
    window.addEventListener(LOCAL_IDENTITY_CHANGED_EVENT, refresh)
    return () => window.removeEventListener(LOCAL_IDENTITY_CHANGED_EVENT, refresh)
  }, [])

  const real = status?.activeMode === 'REAL_LLM'
  const modeLabel = loading ? t('Checking planner') : !status ? t('Backend offline') : real
    ? t('REAL LLM / {model}', { model: status.activeModel || status.activeProvider })
    : t('DEMO PLANNER / G{generation}', { generation: status.generation })
  const identityValue = `${identity.actorId}:${identity.role}`

  return <div className="shell">
    <aside className={collapsed ? 'collapsed' : ''}>
      <div className="brand"><span className="brandmark"><Shield size={18}/></span><span className="brandtext">SAFEOPS <small>CONSOLE</small></span><button className="icon collapse" onClick={() => setCollapsed(!collapsed)} aria-label={t('Toggle sidebar')}><PanelLeftClose size={18}/></button></div>
      <nav>{navigation.map(({ to, label, icon: Icon, end }) => <NavLink end={end} to={to} key={to}><Icon size={18}/><span>{t(label)}</span></NavLink>)}</nav>
      <div className="sidefooter"><div className="pulse"><i/> {t('AGENT ONLINE')}</div><small>QilingOS / v0.1.0</small></div>
    </aside>
    <main>
      <header>
        <div className="mobile-title"><Menu size={18}/><span>SAFEOPS</span></div>
        <div className="breadcrumb"><span>{t('Command Center')}</span><ChevronRight size={14}/><strong>{t('Protected environment')}</strong></div>
        <div className="top-actions">
          <Badge tone={real ? 'success' : 'demo'}><Sparkles size={12}/> {modeLabel}</Badge>
          {authMode === 'demo' && <label className="global-identity">
            <span>{t('Current role')}</span>
            <small>{identity.role === 'SYSTEM_DEFAULT' ? t('Server policy') : identity.actorId}</small>
            <select aria-label={t('Switch current role')} value={identityValue} onChange={event => {
              const next = localIdentityOptions.find(option => `${option.actorId}:${option.role}` === event.target.value)
              if (next) setLocalIdentitySelection(next)
            }}>
              {localIdentityOptions.map(option => <option key={`${option.actorId}:${option.role}`} value={`${option.actorId}:${option.role}`}>{t(option.label)}</option>)}
            </select>
          </label>}
          <button className="locale-toggle" onClick={toggleLocale} aria-label={t('Switch Chinese or English interface')}>{locale === 'en' ? '中文' : 'EN'}</button>
          <button className="icon" onClick={() => setDark(!dark)} aria-label={t('Switch theme')}>{dark ? <Sun size={17}/> : <Moon size={17}/>}</button>
          <div className="avatar">{identity.role === 'SYSTEM_DEFAULT' ? 'SYS' : identity.role.slice(0, 2)}</div>
        </div>
      </header>
      <Outlet/>
    </main>
  </div>
}
