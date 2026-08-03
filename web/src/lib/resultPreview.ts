type ExecutionResultView = {
  structuredOutput?: Record<string, unknown>
  stdout?: string
  stderr?: string
  truncated?: boolean
  redacted?: boolean
}

type VerificationResultView = {
  reason?: string
  evidence?: Record<string, unknown>
}

const MAX_PREVIEW_CHARS = 2400
const MAX_STRING_CHARS = 600
const MAX_COLLECTION_ITEMS = 50
const SENSITIVE_KEY = /^(api[-_]?key|authorization|cookie|password|secret|access[-_]?token|refresh[-_]?token)$/i

function sanitize(value: unknown, depth = 0): unknown {
  if (depth > 5) return '[nested data omitted]'
  if (typeof value === 'string') {
    return value.length > MAX_STRING_CHARS ? `${value.slice(0, MAX_STRING_CHARS)}…[value truncated]` : value
  }
  if (Array.isArray(value)) {
    const items = value.slice(0, MAX_COLLECTION_ITEMS).map(item => sanitize(item, depth + 1))
    if (value.length > MAX_COLLECTION_ITEMS) items.push(`[${value.length - MAX_COLLECTION_ITEMS} more items]`)
    return items
  }
  if (value && typeof value === 'object') {
    return Object.fromEntries(Object.entries(value as Record<string, unknown>)
      .slice(0, MAX_COLLECTION_ITEMS)
      .map(([key, item]) => [key, SENSITIVE_KEY.test(key) ? '[REDACTED]' : sanitize(item, depth + 1)]))
  }
  return value
}

function bounded(value: string): string {
  return value.length > MAX_PREVIEW_CHARS ? `${value.slice(0, MAX_PREVIEW_CHARS)}\n…[preview truncated]` : value
}

export function formatStepResult(
  execution?: ExecutionResultView,
  verification?: VerificationResultView,
): string {
  const structured = execution?.structuredOutput
  if (structured && Object.keys(structured).length > 0) {
    return bounded(JSON.stringify(sanitize(structured), null, 2))
  }
  if (execution?.stdout?.trim()) return bounded(String(sanitize(execution.stdout.trim())))
  if (execution?.stderr?.trim()) return bounded(String(sanitize(execution.stderr.trim())))
  if (verification?.evidence && Object.keys(verification.evidence).length > 0) {
    return bounded(JSON.stringify(sanitize(verification.evidence), null, 2))
  }
  return verification?.reason?.trim() ? bounded(String(sanitize(verification.reason.trim()))) : ''
}
