import { useCallback } from 'react'
import { Area, AreaChart, CartesianGrid, Cell, Pie, PieChart, ResponsiveContainer, Tooltip, XAxis, YAxis } from 'recharts'
import { Bot, ClipboardCheck, FileKey2, Gauge, Shield } from 'lucide-react'
import { api } from '../../api/client'
import { Badge } from '../../components/ui/Badge'
import { Card } from '../../components/ui/Card'
import { MetricCard } from '../../components/ui/MetricCard'
import { SafetyPipeline } from '../../components/safety/SafetyPipeline'
import { useApiStatus } from '../../hooks/useApiStatus'
import { useDemoResource } from '../../hooks/useDemoResource'
import { useConsoleLocale } from '../../i18n/ConsoleLocaleProvider'

export default function DashboardPage() {
  const { t } = useConsoleLocale()
  const { data: system } = useDemoResource(useCallback(() => api.systemStatus(), []), { status: 'UP', serviceName: 'QilingOS SafeOps Agent', version: 'demo', activeProfiles: [], serverTime: '', agent: { status: 'ONLINE', registeredToolCount: 0 }, approvals: { total: 0, pending: 0, highRiskPending: 0 }, audit: { traceCount: 0, integrityMode: 'DEMO' }, rag: { enabled: false, retrieverMode: 'demo', vectorStoreProvider: 'in-memory' }, planner: { activeMode: 'DEMO', activePlanner: 'RULE', activeProvider: 'safeops-deterministic', activeModel: 'rule-planner-v1', generation: 0, changedAt: '', changedBy: '', switchAllowed: false, availableModes: ['DEMO', 'REAL_LLM'], realModeReady: false, realProvider: '', realModel: '', realBaseUrlHost: '', apiKeyConfigured: false, realModeUnavailableReason: 'Backend unavailable' }, runtime: {} })
  const { data: metrics, demo } = useDemoResource(useCallback(() => api.systemMetrics(), []), { generatedAt: '', windowHours: 24, operationTrend: [], riskDistribution: { LOW: 0, MEDIUM: 0, HIGH: 0, CRITICAL: 0 }, approvalStatusDistribution: {}, verification: { total: 0, successful: 0, failed: 0, successRate: 0 }, auditTraceCount: 0, ragRetrievalCount: 0 })
  const { data: health } = useApiStatus()
  const trend = metrics.operationTrend.map(point => ({ h: point.hour, v: point.count }))
  const risks = Object.entries(metrics.riskDistribution).map(([name, v]) => ({ name, label: t(name), v }))
  const riskTotal = risks.reduce((total, item) => total + item.v, 0)

  return <div className="page">
    <div className="pagehead">
      <div><p>{t('SECURE AIOPS COMMAND CENTER')}</p><h1>{t('Operational overview')}</h1></div>
      <Badge tone="demo">{t(demo ? 'DEMO METRICS' : 'LIVE METRICS')}</Badge>
    </div>
    <Card className="hero">
      <div>
        <Badge tone="success"><i/> {health.status === 'UP' ? t('All systems protected') : t(health.status)}</Badge>
        <h2>QilingOS <span>SafeOps Agent</span></h2>
        <p>{t('Every operation is governed by policy, approval, verification, and an auditable hash chain.')}</p>
      </div>
      <div className="radar"><span><Shield size={24}/></span><small>{t('TRUST BOUNDARY')}</small></div>
    </Card>
    <div className="metrics">
      <MetricCard icon={<Bot/>} value={String(system.agent.registeredToolCount)} label={t('Registered tools')} note={t(system.agent.status)} tone="cyan"/>
      <MetricCard icon={<ClipboardCheck/>} value={String(system.approvals.pending)} label={t('Pending approvals')} note={t('{count} high risk', { count: system.approvals.highRiskPending })} tone="amber"/>
      <MetricCard icon={<Gauge/>} value={String(metrics.auditTraceCount)} label={t('Audit traces')} note={t(demo ? 'Demo fallback' : '24h aggregate')} tone="green"/>
      <MetricCard icon={<FileKey2/>} value={String(metrics.ragRetrievalCount)} label={t('RAG retrievals')} note={t('completed retrievals')} tone="violet"/>
    </div>
    <div className="grid two">
      <Card>
        <div className="cardhead"><div><p>{t('SAFETY PIPELINE')}</p><h3>{t('Closed-loop enforcement')}</h3></div></div>
        <SafetyPipeline/>
        <div className="pipeline-note"><Shield size={15}/><span>{t('High-risk operations require human approval and a hash-bound execution lease.')}</span></div>
      </Card>
      <Card>
        <div className="cardhead"><div><p>{t('OPERATION VOLUME')}</p><h3>{t('Last {hours} hours', { hours: metrics.windowHours })}</h3></div></div>
        <div className="chart"><ResponsiveContainer><AreaChart data={trend}><defs><linearGradient id="area" x1="0" y1="0" x2="0" y2="1"><stop stopColor="#49d6ff" stopOpacity=".42"/><stop offset="1" stopColor="#49d6ff" stopOpacity="0"/></linearGradient></defs><CartesianGrid vertical={false} stroke="#ffffff0d"/><XAxis dataKey="h" tickLine={false} axisLine={false}/><YAxis hide/><Tooltip/><Area dataKey="v" stroke="#49d6ff" strokeWidth={2} fill="url(#area)"/></AreaChart></ResponsiveContainer></div>
      </Card>
    </div>
    <div className="grid two lower">
      <Card>
        <div className="cardhead"><div><p>{t('RISK DISTRIBUTION')}</p><h3>{t('Approval requests')}</h3></div></div>
        <div className="risk"><ResponsiveContainer width="45%"><PieChart><Pie data={risks} dataKey="v" innerRadius={45} outerRadius={68} paddingAngle={4}>{risks.map((item, index) => <Cell key={item.name} fill={['#4ee0a4', '#ffbd5b', '#ff8e5b', '#ff657d'][index]}/>)}</Pie><text x="50%" y="52%" textAnchor="middle" fill="currentColor" fontSize="20">{riskTotal}</text></PieChart></ResponsiveContainer><div className="legend">{risks.map(item => <span key={item.name}>{item.label} <b>{item.v}</b></span>)}</div></div>
      </Card>
      <Card>
        <div className="cardhead"><div><p>{t('VERIFICATION')}</p><h3>{t('Execution evidence')}</h3></div><Badge tone="violet">{(metrics.verification.successRate * 100).toFixed(0)}%</Badge></div>
        <div className="vector"><div><strong>{t('{count} verified', { count: metrics.verification.successful })}</strong><span>{t('{failed} failed of {total} completed verifications', { failed: metrics.verification.failed, total: metrics.verification.total })}</span></div></div>
      </Card>
    </div>
  </div>
}
