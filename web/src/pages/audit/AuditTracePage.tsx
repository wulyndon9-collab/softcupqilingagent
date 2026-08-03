import { useCallback, useEffect, useMemo, useState } from 'react'
import { Search, Shield } from 'lucide-react'
import { api } from '../../api/client'
import type { TraceRetrospective } from '../../api/types'
import { traces as demoTraces } from '../../data/demo'
import { shortDate } from '../../lib/format'
import { useDemoResource } from '../../hooks/useDemoResource'
import { useConsoleLocale } from '../../i18n/ConsoleLocaleProvider'
import { AuditHashChain } from '../../components/safety/AuditHashChain'
import { Badge } from '../../components/ui/Badge'
import { Card } from '../../components/ui/Card'
import { Empty } from '../../components/ui/Empty'
import { StatusBadge } from '../../components/ui/StatusBadge'

export default function AuditTracePage() {
  const { t } = useConsoleLocale()
  const request = useCallback(() => api.traces(), [])
  const { data, demo, loading } = useDemoResource(request, demoTraces)
  const [query, setQuery] = useState('')
  const [selectedId, setSelectedId] = useState(demoTraces[0].traceId)
  const [integrity, setIntegrity] = useState<boolean | null>(null)
  const [retrospective, setRetrospective] = useState<TraceRetrospective | null>(null)
  const selected = data.find(trace => trace.traceId === selectedId) || data[0]
  const filtered = useMemo(() => data.filter(trace => trace.traceId.includes(query) || trace.status?.includes(query.toUpperCase())), [data, query])

  useEffect(() => {
    let active = true
    if (!selected) { setIntegrity(null); setRetrospective(null); return () => { active = false } }
    if (demo) { setIntegrity(true); setRetrospective(null); return () => { active = false } }
    setIntegrity(null)
    setRetrospective(null)
    void api.integrity(selected.traceId)
      .then(result => { if (active) setIntegrity(Boolean(result.intact ?? result.valid)) })
      .catch(() => { if (active) setIntegrity(false) })
    void api.retrospective(selected.traceId)
      .then(result => { if (active) setRetrospective(result) })
      .catch(() => { if (active) setRetrospective(null) })
    return () => { active = false }
  }, [demo, selected])

  const integrityStatus = integrity === null ? 'checking' : integrity ? 'valid' : 'invalid'
  return <div className="page">
    <div className="pagehead">
      <div><p>{t('TAMPER-EVIDENT OBSERVABILITY')}</p><h1>{t('Audit trace')}</h1></div>
      <Badge key={demo ? 'demo' : 'connected'} tone={demo ? 'demo' : 'success'}>{t(demo ? 'DEMO MODE' : 'CHAIN CONNECTED')}</Badge>
    </div>
    <div className="audit-layout">
      <Card className="trace-list">
        <div className="table-head">
          <div><p>{t('TRACE EXPLORER')}</p><h3>{t('Auditable operations')}</h3></div>
          <label className="search"><Search size={15}/><input value={query} onChange={event => setQuery(event.target.value)} placeholder={t('traceId / status')}/></label>
        </div>
        {loading
          ? <Empty title={t('Loading trace ledger')} detail={t('Connecting to the audit service…')}/>
          : filtered.length
            ? filtered.map(trace => <button className={`trace-row ${selected?.traceId === trace.traceId ? 'selected' : ''}`} onClick={() => setSelectedId(trace.traceId)} key={trace.traceId}><span className="trace-dot"/><div><b>{trace.traceId}</b><p>{t(trace.userInput || trace.summary || 'SafeOps operation')}</p><small>{shortDate(trace.startedAt)}</small></div><StatusBadge status={trace.status}/></button>)
            : <Empty title={t('No matching traces')} detail={t('Try a different trace ID or status.')}/>
        }
      </Card>
      <Card className="chain">
        <div className="cardhead"><div><p>{t('AUDITABLE OPERATION')}</p><h3>{selected?.traceId || t('Select a trace')}</h3></div>{selected && <StatusBadge status={selected.status}/>}</div>
        {selected ? <>
          <div className="trace-context">
            <div><span>{t('Original request')}</span><p>{selected.userInput || selected.summary || t('No request text was recorded.')}</p></div>
            <div><span>{t('Final outcome')}</span><p>{selected.finalAnswer || t('No final response was recorded.')}</p></div>
          </div>
          <div className="integrity" data-status={integrityStatus} data-valid={integrity === false ? 'false' : 'true'} key={`${selected.traceId}-${integrityStatus}`}>
            <span><Shield size={18}/></span>
            <div>
              <b>{t(integrity === null ? 'Checking integrity…' : integrity ? 'Integrity verified' : 'Integrity verification failed')}</b>
              <p>{t(integrity === false ? 'Server-side integrity verification failed. Stop the demonstration and preserve the evidence.' : 'The server recomputes event hashes and verifies every previousHash link.')}</p>
            </div>
            <Badge tone={integrity === false ? 'danger' : integrity === null ? 'info' : 'success'}>{t(integrity === null ? 'CHECKING' : integrity ? 'VALID' : 'INVALID')}</Badge>
          </div>
          {retrospective && <section className="retrospective" data-failure={retrospective.status === 'FAILURE_LOCATED' ? 'true' : 'false'}>
            <div className="retrospective-head"><div><span>{t('AUTOMATED TRACEBACK')}</span><h3>{t(retrospective.status === 'FAILURE_LOCATED' ? 'Failure located automatically' : 'No failure detected')}</h3></div><Badge tone={retrospective.status === 'FAILURE_LOCATED' ? 'danger' : 'success'}>{t(retrospective.failurePhase || 'NONE')}</Badge></div>
            <div className="retrospective-grid"><div><small>{t('Failure point')}</small><b>{retrospective.failureEventType || t('None')}</b></div><div><small>{t('Completed evidence')}</small><b>{retrospective.completedEvents}/{retrospective.totalEvents}</b></div><div><small>{t('Automatic retries')}</small><b>{retrospective.retryCount}</b></div></div>
            <p><b>{t('Cause')}:</b> {t(retrospective.failureReason || retrospective.conclusion)}</p>
            <p><b>{t('Recommended action')}:</b> {t(retrospective.recommendedAction)}</p>
            {retrospective.evidence.length > 0 && <details><summary>{t('Traceback evidence')}</summary><ol>{retrospective.evidence.map(item => <li key={`${item.sequence}-${item.eventType}`}><code>#{item.sequence} {item.eventType}</code> — {t(item.reason)}</li>)}</ol></details>}
          </section>}
          <div className="audit-events-title"><span>{t('Auditable operation events')}</span><small>{t('Hashes are available under technical evidence.')}</small></div>
          <AuditHashChain trace={selected}/>
        </> : <Empty
          title={t('No trace selected')}
          detail={t('Choose an item from the audit ledger.')}
        />}
      </Card>
    </div>
  </div>
}
