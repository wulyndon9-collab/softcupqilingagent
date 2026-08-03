import { Activity, ArrowRight, BrainCircuit, CheckCircle2, KeyRound, Network, RefreshCw, ShieldCheck } from 'lucide-react'
import { api, apiErrorMessage } from '../../api/client'
import { authMode, authProvider } from '../../auth/AuthProvider'
import { Card } from '../../components/ui/Card'
import { Toast } from '../../components/ui/Toast'
import { useLocalStorage } from '../../hooks/useLocalStorage'
import { useToast } from '../../hooks/useToast'
import { useConsoleLocale } from '../../i18n/ConsoleLocaleProvider'
import { storage } from '../../lib/storage'
import { useRuntimeMode } from '../../runtime/RuntimeModeProvider'

export default function SettingsPage() {
  const { t } = useConsoleLocale()
  const [base, setBase] = useLocalStorage('safeops.apiBase', '')
  const [user, setUser] = useLocalStorage('safeops.userId', 'operator-1')
  const [health, setHealth] = useLocalStorage('safeops.healthText', 'Not checked')
  const { status, loading, switching, error, refresh, switchMode } = useRuntimeMode()
  const { message, show } = useToast()

  const activate = async (mode: 'DEMO' | 'REAL_LLM') => {
    try {
      const next = await switchMode(mode)
      show(t(next.activeMode === 'REAL_LLM'
        ? 'Real external LLM planner activated · generation {generation}'
        : 'Deterministic demo planner activated · generation {generation}', { generation: next.generation }))
    } catch (caught) {
      show(t(apiErrorMessage(caught)))
    }
  }

  return <div className="page">
    <div className="pagehead"><div><p>{t('CONSOLE CONFIGURATION')}</p><h1>{t('System settings')}</h1></div></div>

    <Card className="planner-runtime-card">
      <div className="cardhead">
        <div><p>{t('VERIFIABLE PLANNER RUNTIME')}</p><h3>{t('Demo / real LLM atomic switch')}</h3></div>
        <BrainCircuit />
      </div>
      <p className="mode-explainer">{t('The planner can switch at runtime without bypassing schema validation, intent controls, policy, approval, restricted execution, verification, or the signed audit chain. Each request records the planner generation it actually used.')}</p>
      <div className="runtime-mode-grid">
        <button
          className={`runtime-mode-option ${status?.activeMode === 'DEMO' ? 'active' : ''}`}
          disabled={loading || switching || !status?.switchAllowed || status?.activeMode === 'DEMO'}
          onClick={() => void activate('DEMO')}
        >
          <span><ShieldCheck size={18}/> {t('Deterministic demo planner')}</span>
          <small>{t('Offline-capable rule planning for stable judging and fail-closed demonstrations.')}</small>
          <b>{t(status?.activeMode === 'DEMO' ? 'ACTIVE' : 'ACTIVATE DEMO')}</b>
        </button>
        <button
          className={`runtime-mode-option real ${status?.activeMode === 'REAL_LLM' ? 'active' : ''}`}
          disabled={loading || switching || !status?.switchAllowed || !status?.realModeReady || status?.activeMode === 'REAL_LLM'}
          onClick={() => void activate('REAL_LLM')}
        >
          <span><KeyRound size={18}/> {t('Real external LLM planner')}</span>
          <small>{t('OpenAI-compatible provider; activation performs a planning-only preflight before atomic swap.')}</small>
          <b>{t(status?.activeMode === 'REAL_LLM' ? 'ACTIVE' : status?.realModeReady ? 'PREFLIGHT & ACTIVATE' : 'SERVER CONFIG REQUIRED')}</b>
        </button>
      </div>
      <div className="runtime-evidence">
        <span><small>{t('ACTIVE MODE')}</small><b>{t(status?.activeMode || 'UNKNOWN')}</b></span>
        <span><small>{t('PLANNER GENERATION')}</small><b>G{status?.generation ?? 0}</b></span>
        <span><small>{t('REAL PROVIDER')}</small><b>{status?.realProvider || t('not configured')}</b></span>
        <span><small>{t('REAL MODEL')}</small><b>{status?.realModel || t('not configured')}</b></span>
        <span><small>{t('API KEY')}</small><b>{t(status?.apiKeyConfigured ? 'CONFIGURED SERVER-SIDE' : 'NOT CONFIGURED')}</b></span>
        <span><small>{t('PROVIDER HOST')}</small><b>{status?.realBaseUrlHost || t('not configured')}</b></span>
      </div>
      {!status?.realModeReady && status?.realModeUnavailableReason && <div className="mode-warning">{t(status.realModeUnavailableReason)}</div>}
      {error && <div className="mode-warning">{t(error)}</div>}
      <div className="settings-actions">
        <button className="ghost" onClick={() => void refresh()} disabled={loading || switching}><RefreshCw size={14}/> {t('Refresh runtime evidence')}</button>
      </div>
      <p className="secret-boundary">{t('API keys are accepted only from server environment/secret management. They are never returned by this API, stored in browser storage, or written to audit events.')}</p>
    </Card>

    <div className="settings-grid">
      <Card>
        <div className="cardhead"><div><p>{t('CONNECTIVITY · {mode}', { mode: authMode.toUpperCase() })}</p><h3>{t('Backend connection')}</h3></div><Activity /></div>
        <label>{t('API base URL')}<input value={base} onChange={event => setBase(event.target.value)} placeholder={t('Leave empty to use the same-origin proxy')} /></label>
        {authMode === 'demo'
          ? <label>{t('Demo operator identity')}<input value={user} onChange={event => setUser(event.target.value)} /></label>
          : <p>{t('Identity comes only from the OIDC token. The browser stores no client secret or actor header.')}</p>}
        <div className="settings-actions">
          <button className="primary" onClick={() => show(t('Configuration saved'))}>{t('Save changes')}</button>
          {authMode === 'oidc' && <button className="ghost" onClick={() => void authProvider.login()}>{t('Sign in with OIDC')}</button>}
          <button className="ghost" onClick={async () => { try { setHealth((await api.health()).status) } catch { setHealth('Unavailable') } }}>{t('Check health')}</button>
        </div>
        <div className="health" data-status={health.toLowerCase()} key={health}><span><i />{t(health)}</span><code>/actuator/health</code></div>
      </Card>
      <Card>
        <div className="cardhead"><div><p>{t('PROJECT RESOURCES')}</p><h3>{t('CI & repository')}</h3></div><Network /></div>
        <a className="resource" href="https://github.com/CHINAITENGINEER/softcupqilingagent/actions/workflows/java-ci.yml" target="_blank" rel="noreferrer">{t('Java CI')} <ArrowRight size={15} /></a>
        <a className="resource" href="https://github.com/CHINAITENGINEER/softcupqilingagent/actions/workflows/milvus-integration.yml" target="_blank" rel="noreferrer">{t('Milvus RAG integration')} <ArrowRight size={15} /></a>
        <a className="resource" href="https://github.com/CHINAITENGINEER/softcupqilingagent" target="_blank" rel="noreferrer">{t('GitHub repository')} <ArrowRight size={15} /></a>
        <div className="mode-proof"><CheckCircle2 size={15}/><span>{t('Mode changes and per-request planner generations are audit-visible.')}</span></div>
        <button className="danger-button" onClick={() => { storage.reset(); location.reload() }}>{t('Reset local console state')}</button>
      </Card>
    </div>
    <Toast message={message} />
  </div>
}
