import { useCallback, useEffect, useState } from 'react'
import { Shield } from 'lucide-react'
import { api, apiErrorMessage } from '../../api/client'
import type { Approval, ApprovalDecision, ApprovalExecution } from '../../api/types'
import { approvals as demoApprovals } from '../../data/demo'
import { authMode, LOCAL_IDENTITY_CHANGED_EVENT, localIdentitySelection } from '../../auth/AuthProvider'
import { ApprovalCard } from '../../components/safety/ApprovalCard'
import { Badge } from '../../components/ui/Badge'
import { Card } from '../../components/ui/Card'
import { Toast } from '../../components/ui/Toast'
import { useDemoResource } from '../../hooks/useDemoResource'
import { useToast } from '../../hooks/useToast'
import { useConsoleLocale } from '../../i18n/ConsoleLocaleProvider'

// Kept only for backward-compatible rendering of historical demo markup.
// The selector itself is hidden; the global selector in ShellLayout is authoritative.
const demoIdentities = [
  { actorId: 'operator-1', role: 'Requester' },
  { actorId: 'approver-1', role: 'Approver' },
  { actorId: 'executor-1', role: 'Executor' },
  { actorId: 'auditor-1', role: 'Auditor' },
]

const executionInProgress = new Set(['PENDING', 'CLAIMED', 'RUNNING'])

async function waitForExecution(
  initial: ApprovalExecution,
  onProgress: (execution: ApprovalExecution) => void,
): Promise<ApprovalExecution> {
  let current = { ...initial }
  for (let attempt = 0; attempt < 20 && current.executionId && executionInProgress.has(current.status || ''); attempt += 1) {
    await new Promise(resolve => window.setTimeout(resolve, 300))
    current = { ...await api.execution(current.executionId) }
    onProgress(current)
  }
  return current
}

export default function ApprovalCenterPage() {
  const { t } = useConsoleLocale()
  const { data, demo, setData, reload } = useDemoResource(useCallback(() => api.approvals(), []), demoApprovals)
  const [selected, setSelected] = useState<Approval | null>(null)
  const [lease, setLease] = useState<ApprovalDecision | null>(null)
  const [execution, setExecution] = useState<ApprovalExecution | null>(null)
  const { message, show } = useToast()
  const [currentActor, setCurrentActor] = useState(() => localIdentitySelection().actorId)
  useEffect(() => {
    const refresh = () => setCurrentActor(localIdentitySelection().actorId)
    window.addEventListener(LOCAL_IDENTITY_CHANGED_EVENT, refresh)
    return () => window.removeEventListener(LOCAL_IDENTITY_CHANGED_EVENT, refresh)
  }, [])
  const switchActor = (actorId: string) => { localStorage.setItem('safeops.userId', actorId); setCurrentActor(actorId) }
  const leaseFromDetail = (approval: Approval): ApprovalDecision | null => {
    if (!approval.executionLeaseId || approval.executionLeaseConsumed) return null
    return { approvalId: approval.approvalId, status: approval.status, leaseId: approval.executionLeaseId, actionHash: approval.actionHash || '', leaseExpiresAt: approval.executionLeaseExpiresAt || '' }
  }
  const open = async (item: Approval) => {
    setLease(null)
    setExecution(null)
    if (demo) { setSelected(item); return }
    try {
      const detail = await api.approval(item.approvalId)
      setSelected(detail)
      setLease(leaseFromDetail(detail))
    } catch (error) { show(t(apiErrorMessage(error)), 'danger') }
  }
  const decide = async (item: Approval, decision: 'approve' | 'reject') => {
    if (demo) {
      const status = decision === 'approve' ? 'APPROVED' : 'REJECTED'
      const update = { ...item, status }
      setData(data.map(value => value.approvalId === item.approvalId ? update : value))
      setSelected(update)
      if (decision === 'approve') setLease({ approvalId: item.approvalId, status, leaseId: `demo-${item.approvalId}`, actionHash: item.actionHash || 'demo', leaseExpiresAt: 'demo only' })
      return
    }
    try {
      const result = await api.decide(item.approvalId, decision)
      setLease(result)
      const detail = await api.approval(item.approvalId)
      setSelected(detail)
      setData(data.map(value => value.approvalId === item.approvalId ? detail : value))
      show(t('Approval {status}', { status: t(result.status.toLowerCase()) }))
    } catch (error) {
      show(t(apiErrorMessage(error)), 'danger')
    }
  }
  const execute = async () => {
    if (!selected || !lease) return
    if (demo) {
      setExecution({ leaseId: lease.leaseId, status: 'SUCCEEDED', executionSuccess: true, verified: true, failureCode: 'none', verificationReason: 'Demo execution only' })
      setSelected({ ...selected, status: 'CONSUMED' })
      return
    }
    try {
      const submitted = { ...await api.execute(lease.leaseId, selected.toolName, selected.arguments || {}) }
      setExecution(submitted)
      show(t('Execution queued: {id}', { id: submitted.executionId || t('pending') }))
      const result = await waitForExecution(submitted, progress => setExecution({ ...progress }))
      setExecution({ ...result })
      setSelected({ ...await api.approval(selected.approvalId) })
      await reload()
      show(
        result.executionSuccess && result.verified
          ? t('Operation executed and verified')
          : t('Execution finished safely: {status}', { status: t(result.status || 'UNKNOWN') }),
        result.executionSuccess && result.verified ? 'success' : 'danger',
      )
    } catch (error) {
      show(t(apiErrorMessage(error)), 'danger')
    }
  }
  const pending = data.filter(item => item.status === 'PENDING')
  const critical = pending.filter(item => item.riskLevel === 'CRITICAL' || item.riskLevel === 'HIGH')
  const executionSummary = execution ? t('Execution: {status} · Success: {success} · Verified: {verified} · Failure: {failure} · {reason}', {
    status: t(execution.status || 'UNKNOWN'),
    success: t(String(execution.executionSuccess)),
    verified: t(String(execution.verified)),
    failure: execution.failureCode || t('none'),
    reason: t(execution.verificationReason || ''),
  }) : ''
  const detailFields: Array<[string, string | undefined]> = selected ? [
    ['approvalId', selected.approvalId], ['traceId', selected.traceId], ['requester', selected.requester],
    ['toolName', selected.toolName], ['serviceName', selected.serviceName], ['arguments', JSON.stringify(selected.arguments || {}, null, 2)],
    ['riskLevel', selected.riskLevel], ['reason', selected.reason], ['status', selected.status], ['actionHash', selected.actionHash],
    ['createdAt', selected.createdAt], ['expiresAt', selected.expiresAt], ['decidedAt', selected.decidedAt], ['decidedBy', selected.decidedBy],
  ] : []

  return <div className="page">
    <div className="pagehead"><div><p>{t('HUMAN-IN-THE-LOOP CONTROL')}</p><h1>{t('Approval center')}</h1></div><Badge tone="demo">{t(demo ? 'DEMO QUEUE' : 'LIVE QUEUE')}</Badge></div>
    <div className="approval-banner">
      <Shield/>
      <div><b>{t('{count} operations await trusted authorization', { count: pending.length })}</b><span>{t('Approval creates a short-lived lease bound to the approved action hash. Current actor:')} <code>{currentActor}</code>.</span></div>
      {authMode === 'demo' && <label className="identity-switch">{t('Demo identity')}<select aria-label={t('Switch demo identity')} value={currentActor} onChange={event => switchActor(event.target.value)}>{demoIdentities.map(identity => <option value={identity.actorId} key={identity.actorId}>{t(identity.role)} · {identity.actorId}</option>)}</select></label>}
      {/* Legacy page-local selector intentionally disabled: the global header selector owns identity. */}
      <Badge tone="danger">{critical.length} {t('HIGH')}+</Badge>
    </div>
    <Card><div className="table-head"><div><p>{t('APPROVAL QUEUE')}</p><h3>{t('Risk-aware operations')}</h3></div></div><div className="approval-list">{data.map(item => <ApprovalCard approval={item} onDecide={decide} onOpen={open} key={item.approvalId}/>)}</div></Card>
    {selected && <div className="modal-backdrop" role="presentation"><Card className="approval-detail" key={`${selected.approvalId}-${selected.status}-${execution?.status || 'none'}`}>
      <div className="cardhead"><h3>{t('Approval detail')}</h3><button className="ghost" onClick={() => setSelected(null)}>{t('Close')}</button></div>
      <dl>{detailFields.map(([key, value]) => <div key={key}><dt>{t(key)}</dt><dd><code>{key === 'status' || key === 'riskLevel' ? t(String(value || 'UNKNOWN')) : value || '—'}</code></dd></div>)}</dl>
      {lease && <p>{t('Lease')}: <code>{lease.leaseId}</code> · {t('Hash')}: <code>{lease.actionHash}</code> · {t('Expires')}: {t(lease.leaseExpiresAt)}</p>}
      {!demo && selected.status === 'PENDING' && selected.requester === currentActor && <p className="health">{t('Separation of duties: requester')} <code>{currentActor}</code> {t('cannot approve this action. Use the Demo identity selector above to switch to')} <code>approver-1</code>.</p>}
      {selected.status === 'PENDING' && <div className="actions"><button className="approve" disabled={!demo && selected.requester === currentActor} title={!demo && selected.requester === currentActor ? t('Requester cannot approve their own action.') : undefined} onClick={() => decide(selected, 'approve')}>{t('Approve')}</button><button className="reject" onClick={() => decide(selected, 'reject')}>{t('Reject')}</button></div>}
      {!demo && selected.status === 'APPROVED' && selected.decidedBy === currentActor && <p className="health">{t('Separation of duties: approver')} <code>{currentActor}</code> {t('cannot execute this action. Switch to')} <code>executor-1</code>.</p>}
      {selected.status === 'APPROVED' && lease && <button className="primary" disabled={!demo && selected.decidedBy === currentActor} title={!demo && selected.decidedBy === currentActor ? t('Approver cannot execute their own approved action.') : undefined} onClick={execute}>{t('Execute approved operation')}</button>}
      {execution && <p data-execution-status={execution.status} key={`${execution.executionId || lease?.leaseId}-${execution.status}`}>{executionSummary}</p>}
    </Card></div>}
    <Toast message={message}/>
  </div>
}
