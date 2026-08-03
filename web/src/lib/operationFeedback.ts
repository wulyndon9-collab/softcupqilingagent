import type { AgentStep, AuditEvent } from '../api/types'

export type StepFailurePresentation = {
  title: string
  suggestion: string
  technicalReason: string
  code: string
}

export type AuditHighlight = { key: string; value: string }

const SENSITIVE_KEY = /api[-_]?key|authorization|cookie|password|secret|access[-_]?token|refresh[-_]?token/i
const TECHNICAL_ONLY_AUDIT_KEYS = new Set(['requestId', 'evidence', 'topKnowledgeIds', 'queryHash'])
const AUDIT_PRIORITY = [
  'userInput', 'finalAnswer', 'stepId', 'toolName', 'arguments', 'decision', 'riskLevel',
  'effectiveRisk', 'reason', 'reasons', 'summary', 'stepCount', 'intentType', 'provider',
  'model', 'generation', 'success', 'verified', 'failureCode', 'durationMs',
  'suggestedRecovery', 'status', 'resultCount', 'approvalId',
]

function compact(value: unknown): string {
  if (value === null || value === undefined || value === '') return ''
  if (Array.isArray(value)) return value.map(compact).filter(Boolean).join('；')
  if (typeof value === 'object') {
    return Object.entries(value as Record<string, unknown>)
      .filter(([key]) => !SENSITIVE_KEY.test(key))
      .map(([key, item]) => `${key}=${compact(item)}`)
      .filter(item => !item.endsWith('='))
      .join(' · ')
  }
  return String(value)
}

function bounded(value: string, max = 320): string {
  return value.length > max ? `${value.slice(0, max)}…` : value
}

export function formatStepArguments(arguments_: Record<string, unknown> | undefined): string {
  if (!arguments_ || Object.keys(arguments_).length === 0) return ''
  return bounded(compact(arguments_), 220)
}

export function presentStepFailure(step: AgentStep): StepFailurePresentation | null {
  const decision = String(step.decision || step.status || '').toUpperCase()
  const execution = step.executionResult
  const verification = step.verificationResult
  const reasons = [
    step.message,
    execution?.stderr,
    verification?.reason,
  ].filter((value): value is string => typeof value === 'string' && Boolean(value.trim()))
    .map(value => value.trim())
    .filter((value, index, values) => values.indexOf(value) === index)
  const raw = reasons.join('\n')
  const normalized = reasons.join(' ').toLowerCase()
  const code = execution?.failureCode || (decision === 'BLOCK' ? 'POLICY_BLOCKED' : verification?.verified === false ? 'UNVERIFIED' : '')

  if (!step.executed && decision === 'WAITING_APPROVAL') {
    return { title: 'This step is waiting for human approval', suggestion: 'Review it in Approval Center; no operation has executed yet.', technicalReason: raw, code: code || 'WAITING_APPROVAL' }
  }
  if (!step.executed && (decision === 'BLOCK' || decision === 'DENY' || decision === 'BLOCKED')) {
    return { title: 'Safety policy stopped this step before execution', suggestion: 'Remove destructive or unauthorized intent and retry with a read-only request.', technicalReason: raw, code: code || 'POLICY_BLOCKED' }
  }
  if (normalized.includes('permission denied') || normalized.includes('not permitted') || normalized.includes('access denied')) {
    return { title: 'The SafeOps service account cannot read this evidence', suggestion: 'Grant the minimum read-only permission for this probe, then retry.', technicalReason: raw, code: code || 'PERMISSION_DENIED' }
  }
  if (normalized.includes('docker') || normalized.includes('podman') || normalized.includes('capability') || normalized.includes('command not found') || normalized.includes('not installed')) {
    return { title: 'This host does not provide the required inspection capability', suggestion: 'Install or enable the relevant runtime, or omit this optional probe.', technicalReason: raw, code: code || 'CAPABILITY_UNAVAILABLE' }
  }
  if (normalized.includes('argument') || normalized.includes('unsupported operation') || normalized.includes('required field')) {
    return { title: 'The LLM generated arguments that do not match the registered tool schema', suggestion: 'Retry with an explicit operation, scope, port, PID, or service name.', technicalReason: raw, code: code || 'INVALID_ARGUMENTS' }
  }
  if (execution?.success === false) {
    return { title: 'The read-only system command did not complete successfully', suggestion: 'Open the technical details below to check the command failure, platform support, or permissions.', technicalReason: raw, code: code || 'TOOL_EXECUTION_FAILED' }
  }
  if (verification?.verified === false) {
    return { title: 'The tool ran, but its result could not be verified', suggestion: verification.suggestedRecovery?.[0] || 'Review the returned evidence and verifier reason before taking action.', technicalReason: raw, code: code || 'UNVERIFIED' }
  }
  return null
}

export function auditHighlights(event: AuditEvent): AuditHighlight[] {
  const payload = event.payload || {}
  const orderedKeys = [
    ...AUDIT_PRIORITY.filter(key => key in payload),
    ...Object.keys(payload).filter(key => !AUDIT_PRIORITY.includes(key)),
  ]
  const seen = new Set<string>()
  const highlights: AuditHighlight[] = []
  for (const key of orderedKeys) {
    if (seen.has(key) || TECHNICAL_ONLY_AUDIT_KEYS.has(key) || SENSITIVE_KEY.test(key)) continue
    seen.add(key)
    const value = bounded(compact(payload[key]))
    if (!value) continue
    highlights.push({ key, value })
    if (highlights.length === 6) break
  }
  return highlights
}
