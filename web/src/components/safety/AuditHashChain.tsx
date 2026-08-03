import { Copy } from 'lucide-react'
import type { AuditTrace } from '../../api/types'
import { now } from '../../lib/format'
import { auditHighlights } from '../../lib/operationFeedback'
import { useConsoleLocale } from '../../i18n/ConsoleLocaleProvider'

export function AuditHashChain({ trace }: { trace: AuditTrace }) {
  const { t } = useConsoleLocale()
  return <div className="eventchain">{(trace.events || []).map((event, index) => {
    const eventHash = event.eventHash || event.hash || ''
    const eventTime = event.eventTime || event.createdAt || now()
    const highlights = auditHighlights(event)
    return <div className="audit-event" key={`${event.sequence ?? index}-${eventHash}`}>
      <span>{event.sequence ?? index + 1}</span>
      <div className="audit-event-content">
        <b className="audit-event-title">{t(event.eventType || 'AUDIT_EVENT')}</b>
        <p className="audit-event-meta">{event.actor || 'safeops-agent'} · {eventTime}</p>
        {event.errorMessage && <div className="audit-error"><b>{t('Failure reason')}</b><span>{event.errorMessage}</span></div>}
        {highlights.length > 0
          ? <div className="audit-highlights">{highlights.map(item => <div className="audit-highlight" key={item.key}><span>{t(item.key)}</span><strong>{t(item.value)}</strong></div>)}</div>
          : <p className="audit-recorded">{t('Event recorded')}</p>}
        <details className="audit-technical">
          <summary>{t('TECHNICAL EVIDENCE')}</summary>
          <div className="audit-hash-row"><span>{t('Previous hash')}</span><code>{event.previousHash || t('GENESIS')}</code></div>
          <div className="audit-hash-row"><span>{t('Event hash')}</span><code>{eventHash || t('missing hash')}</code></div>
          <div className="audit-hash-row"><span>{t('Signing key')}</span><code>{event.keyId || t('legacy')}</code></div>
          <button className="textbtn audit-copy" onClick={() => void navigator.clipboard?.writeText(eventHash)} aria-label={t('Copy event hash')}><Copy size={13}/> {t('Copy event hash')}</button>
        </details>
      </div>
    </div>
  })}</div>
}
