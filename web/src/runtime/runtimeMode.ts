import type { PlannerRuntimeStatus } from '../api/types'

export function runtimeModeLabel(status: PlannerRuntimeStatus | null, loading = false): string {
  if (loading) return 'Checking planner'
  if (!status) return 'Backend offline'
  if (status.activeMode === 'REAL_LLM') {
    return `REAL LLM · ${status.activeModel || status.activeProvider || 'configured provider'}`
  }
  return `DEMO PLANNER · G${status.generation}`
}

export function canActivateRealMode(status: PlannerRuntimeStatus | null): boolean {
  return Boolean(status?.switchAllowed && status.realModeReady && status.activeMode !== 'REAL_LLM')
}
