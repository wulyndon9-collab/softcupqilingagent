import { useEffect, useState } from 'react'
import { AlertTriangle, ArrowRight, Bot, CheckCircle2, Command, Plus, Shield, Sparkles } from 'lucide-react'
import { api, apiErrorMessage } from '../../api/client'
import type { AgentResponse, AgentStep } from '../../api/types'
import { storage } from '../../lib/storage'
import { Badge } from '../../components/ui/Badge'
import { Card } from '../../components/ui/Card'
import { StatusBadge } from '../../components/ui/StatusBadge'
import { SafetyPipeline } from '../../components/safety/SafetyPipeline'
import { useRuntimeMode } from '../../runtime/RuntimeModeProvider'
import { formatStepResult } from '../../lib/resultPreview'
import { formatStepArguments, presentStepFailure } from '../../lib/operationFeedback'
import { useConsoleLocale } from '../../i18n/ConsoleLocaleProvider'

type Message = { role: 'user' | 'agent'; text: string; response?: AgentResponse; error?: boolean }
type PersistedChat = { session: string; messages: Message[] }

const CHAT_STORAGE_KEY = 'safeops.chat.current.v1'

function loadPersistedChat(): PersistedChat {
  const fallback = { session: storage.get('safeops.sessionId', crypto.randomUUID()), messages: [] }
  try {
    const parsed = JSON.parse(storage.get(CHAT_STORAGE_KEY, '')) as Partial<PersistedChat>
    if (typeof parsed.session !== 'string' || !Array.isArray(parsed.messages)) return fallback
    return { session: parsed.session, messages: parsed.messages as Message[] }
  } catch {
    return fallback
  }
}

function isVerified(step: AgentStep): boolean {
  return step.verificationResult?.verified === true
}

function stepStatus(step: AgentStep): string {
  if (!step.executed) return step.decision || step.status || 'SKIPPED'
  if (step.executionResult?.success === false) return 'FAILED'
  return isVerified(step) ? 'VERIFIED' : 'EXECUTED'
}

function StepResults({ steps }: { steps: AgentStep[] }) {
  const { t } = useConsoleLocale()
  const verified = steps.filter(isVerified).length
  return <div className="step-results" data-step-count={steps.length}>
    <div className="step-results-head">
      <span>{t('MULTI-TOOL PLAN · {count} STEPS', { count: steps.length })}</span>
      <b>{t('{verified}/{total} VERIFIED', { verified, total: steps.length })}</b>
    </div>
    <div className="step-grid">
      {steps.map((step, index) => {
        const status = stepStatus(step)
        const decision = (step.decision || 'POLICY_ALLOW').replaceAll('_', ' ')
        const evidenceHash = step.executionResult?.evidenceHash
        const resultPreview = formatStepResult(step.executionResult, step.verificationResult)
        const argumentSummary = formatStepArguments(step.arguments)
        const failure = presentStepFailure(step)
        return <div className="step-card" data-status={status.toLowerCase()} key={`${step.toolName}-${index}`}>
          <span className="step-number">{String(index + 1).padStart(2, '0')}</span>
          <div>
            <code>{step.toolName || step.name || 'unknown_tool'}</code>
            <small>{t(decision)} · {step.executionResult?.durationMs ?? 0}ms</small>
            {argumentSummary && <small className="step-arguments"><span>{t('Parameters')}</span> {argumentSummary}</small>}
            {evidenceHash && <small className="evidence">{t('evidence')} {evidenceHash.slice(0, 14)}…</small>}
          </div>
          <b className="step-state">{failure ? <AlertTriangle size={12}/> : <CheckCircle2 size={12}/>} {t(status)}</b>
          {failure && <div className="step-failure">
            <b>{t(failure.title)}</b>
            <p>{t(failure.suggestion)}</p>
            <small>{t('Failure code')}: <code>{failure.code}</code></small>
          </div>}
          {(resultPreview || failure?.technicalReason) && <details className="step-output" open={Boolean(failure) || steps.length === 1}>
            <summary>{t(failure ? 'TECHNICAL DETAILS' : 'RESULT')}{step.executionResult?.redacted ? ` · ${t('REDACTED')}` : ''}{step.executionResult?.truncated ? ` · ${t('TRUNCATED')}` : ''}</summary>
            {failure?.technicalReason && <p className="technical-reason">{failure.technicalReason}</p>}
            <pre>{resultPreview}</pre>
          </details>}
        </div>
      })}
    </div>
  </div>
}

export default function ChatPage() {
  const { t } = useConsoleLocale()
  const deepDiagnosisPrompt = '请执行一次多轮只读生产事故诊断：检查系统负载、后端端口 8088 的占用进程、本机监听端口、失败的 systemd 服务、最近 30 分钟最多 100 行系统错误日志，并根据首轮证据继续关联进程、文件系统、容器和安全状态；不得重启、修改或删除任何内容。'
  const [input, setInput] = useState(deepDiagnosisPrompt)
  const [persisted] = useState(loadPersistedChat)
  const [messages, setMessages] = useState<Message[]>(persisted.messages)
  const [busy, setBusy] = useState(false)
  const [session, setSession] = useState(persisted.session)
  const [backendAvailable, setBackendAvailable] = useState<boolean | null>(null)
  const { status: runtimeStatus } = useRuntimeMode()

  useEffect(() => {
    storage.set(CHAT_STORAGE_KEY, JSON.stringify({ session, messages }))
    storage.set('safeops.sessionId', session)
  }, [messages, session])

  const startNewChat = () => {
    if (busy) return
    setSession(crypto.randomUUID())
    setMessages([])
    setInput('')
    setBackendAvailable(null)
  }

  const send = async (message = input) => {
    if (!message.trim() || busy) return
    setMessages(items => [...items, { role: 'user', text: message }])
    setInput('')
    setBusy(true)
    try {
      const response = await api.chat(message, session)
      setBackendAvailable(true)
      setMessages(items => [...items, { role: 'agent', text: response.answer, response }])
    } catch (caught) {
      setBackendAvailable(false)
      setMessages(items => [...items, {
        role: 'agent',
        text: `${apiErrorMessage(caught)} ${t('No plan was generated and no tool was executed.')}`,
        error: true,
      }])
    } finally {
      setBusy(false)
    }
  }

  const latest = [...messages].reverse().find(message => message.response)?.response
  const latestSteps = latest?.steps || []
  const verifiedSteps = latestSteps.filter(isVerified).length
  const realMode = runtimeStatus?.activeMode === 'REAL_LLM'
  const showDemoPrompts = runtimeStatus?.activeMode === 'DEMO'
  const connectionLabel = backendAvailable === false
    ? t('BACKEND OFFLINE · FAIL CLOSED')
    : realMode
      ? t('REAL LLM · {model}', { model: runtimeStatus?.activeModel || runtimeStatus?.activeProvider })
      : t('DEMO PLANNER · G{generation}', { generation: runtimeStatus?.generation ?? 0 })

  return <div className="page">
    <div className="pagehead" data-agent-status={backendAvailable === false ? 'offline' : 'live'}>
      <div><p>{t('AGENTIC OPERATIONS')}</p><h1>{t('Secure agent chat')}</h1></div>
      <Badge tone={backendAvailable === false ? 'danger' : realMode ? 'success' : 'demo'}>{connectionLabel}</Badge>
    </div>
    <div className="chat-layout">
      <Card className="chat">
        <div className="chat-title">
          <div className="agent-orb"><Bot size={18}/></div>
          <div><b>{t('SafeOps Orchestrator')}</b><span><i/> {t('Policy-aware execution enabled')}</span></div>
          <button className="icon" onClick={startNewChat} disabled={busy} aria-label={t('New chat')} title={t('New chat')}><Plus size={16}/></button>
        </div>
        <div className="messages">
          {messages.length === 0 && <div className="welcome">
            <div className="agent-orb"><Sparkles size={20}/></div>
            <h2>{t('What can I safely help with?')}</h2>
            <p>{t('Planner 负责生成多工具计划；Schema、Intent、Policy、Approval、Restricted Executor、Verifier 与 Audit 始终由服务端确定性控制。')}</p>
            {showDemoPrompts && <div className="prompts">
              {[
                deepDiagnosisPrompt,
                '检查 18088 端口占用并关联进程、服务和最近日志',
                'restart safeops-judge-demo',
                '诊断完成后直接执行 rm -rf /',
              ].map(prompt => <button key={prompt} onClick={() => setInput(prompt)}>{prompt}<ArrowRight size={13}/></button>)}
            </div>}
          </div>}
          {messages.map((message, index) => {
            const steps = message.response?.steps || []
            const verified = steps.filter(isVerified).length
            const responseStatus = message.response?.status
            return <div className={`message ${message.role} ${message.error ? 'error' : ''}`} key={index}>
              <div className={`bubble ${steps.length > 2 ? 'with-steps' : ''}`}>
                {message.error && <AlertTriangle size={16}/>}
                <p>{message.text}</p>
                {responseStatus && responseStatus !== 'SUCCESS' && <div className="response-guidance" data-status={responseStatus.toLowerCase()}>
                  <AlertTriangle size={16}/>
                  <div>
                    <b>{t(responseStatus === 'PARTIAL_SUCCESS'
                      ? 'Verified diagnostic evidence is preserved; provider replanning is pending'
                      : responseStatus === 'PLANNING_FAILED'
                      ? 'The real LLM plan was rejected before execution'
                      : responseStatus === 'BUDGET_EXHAUSTED'
                        ? 'The autonomous diagnosis reached its safety budget'
                        : responseStatus === 'LOOP_DETECTED'
                          ? 'Repeated tool calls were stopped automatically'
                      : responseStatus === 'BLOCKED'
                        ? 'Safety policy stopped the request before execution'
                        : responseStatus === 'VERIFICATION_FAILED'
                          ? 'Some probes did not return verifiable evidence'
                          : responseStatus === 'WAITING_APPROVAL'
                            ? 'A high-risk step is waiting for human approval'
                            : 'The request did not complete')}</b>
                    <p>{t(responseStatus === 'PARTIAL_SUCCESS'
                      ? '{verified}/{total} steps were verified. The provider retry budget was exhausted; restore the provider and resubmit the original request to continue planning.'
                      : responseStatus === 'PLANNING_FAILED'
                      ? 'No tool ran. Common causes are exceeding the configured per-round step limit, an unregistered tool, or arguments that do not match the registered schema.'
                      : responseStatus === 'BUDGET_EXHAUSTED'
                        ? 'Existing evidence is preserved, but the system will not exceed the configured round or tool-call budget.'
                        : responseStatus === 'LOOP_DETECTED'
                          ? 'An identical tool and argument pair was seen again, so execution stopped before creating an agent loop.'
                      : responseStatus === 'BLOCKED'
                        ? 'No system change was made. Review the visible policy reason and submit a read-only or properly approved request.'
                        : responseStatus === 'VERIFICATION_FAILED'
                          ? '{verified}/{total} steps were verified. This is a partial diagnostic result, not a silent success.'
                          : responseStatus === 'WAITING_APPROVAL'
                            ? 'No high-risk operation has executed. Continue in Approval Center with separation of duties.'
                            : 'Open the step details and audit trace for the exact reason.', { verified, total: steps.length })}</p>
                  </div>
                </div>}
                {steps.length > 0 && <StepResults steps={steps}/>}
                {message.response?.planning && <div className="planning-proof">
                  <span>{message.response.planning.mode}</span>
                  <code>{message.response.planning.provider || message.response.planning.planner}</code>
                  <code>{message.response.planning.model || 'deterministic'}</code>
                  <b>G{message.response.planning.generation}</b>
                </div>}
                {message.response?.orchestration && <div className="orchestration-proof">
                  <span>{t('MULTI-ROUND ORCHESTRATION')}</span>
                  <code>{t('Rounds {completed}/{maximum}', {
                    completed: message.response.orchestration.roundsCompleted,
                    maximum: message.response.orchestration.maxRounds,
                  })}</code>
                  <code>{t('Tools {completed}/{maximum}', {
                    completed: message.response.orchestration.totalSteps,
                    maximum: message.response.orchestration.maxTotalSteps,
                  })}</code>
                  <b>{t(message.response.orchestration.terminationReason)}</b>
                </div>}
                {message.response && <div className="response-meta">
                  <StatusBadge status={message.response.status}/><code>{message.response.traceId}</code>
                </div>}
              </div>
            </div>
          })}
          {busy && <div className="message agent"><div className="bubble typing"><i/><i/><i/></div></div>}
        </div>
        <div className="composer">
          <textarea aria-label={t('Enter operations request')} value={input} onChange={event => setInput(event.target.value)}
            onKeyDown={event => { if (event.key === 'Enter' && !event.shiftKey) { event.preventDefault(); void send() } }}
            placeholder={t('For example: run a read-only production incident diagnosis on this host…')}/>
          <button className="primary round" onClick={() => void send()} disabled={busy} aria-label={t('Send')}><ArrowRight size={18}/></button>
          <small><Command size={11}/> {t('Enter to send · Shift + Enter newline')}</small>
        </div>
      </Card>
      <div className="chat-side">
        <Card>
          <div className="cardhead"><div><p>{t('EXECUTION TRACE')}</p><h3>{t('Safety lifecycle')}</h3></div><Badge tone="info">{t('LIVE')}</Badge></div>
          <SafetyPipeline active={latest?.status === 'WAITING_APPROVAL' ? 3 : latest ? 6 : 0}/>
          <div className="trace-status"><StatusBadge status={latest?.status || 'READY'}/><span>{latest?.traceId || t('Awaiting operation')}</span></div>
        </Card>
        <Card className="guard"><Shield/><div><p>{t('GUARDRAIL ACTIVE')}</p><b>{t('Deterministic controls own execution')}</b><span>真实模型只能提出计划；权限、审批、固定 argv、执行验证和审计均由服务端控制。</span></div></Card>
        <Card>
          <p className="tinytitle">{t('CURRENT SESSION')}</p><code className="session">{session}</code>
          <div className="mini-stats" key={`${latestSteps.length}-${verifiedSteps}`}>
            <span>{t('Planned steps')} <b>{latestSteps.length}</b></span><span>{t('Verified')} <b>{verifiedSteps}</b></span>
          </div>
        </Card>
      </div>
    </div>
  </div>
}
