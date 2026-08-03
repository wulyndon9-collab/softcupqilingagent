import { describe, expect, it } from 'vitest'
import type { PlannerRuntimeStatus } from '../api/types'
import { canActivateRealMode, runtimeModeLabel } from './runtimeMode'

const status = (overrides: Partial<PlannerRuntimeStatus> = {}): PlannerRuntimeStatus => ({
  activeMode: 'DEMO',
  activePlanner: 'RULE',
  activeProvider: 'safeops-deterministic',
  activeModel: 'rule-planner-v1',
  generation: 4,
  changedAt: '2026-07-17T00:00:00Z',
  changedBy: 'admin-1',
  switchAllowed: true,
  availableModes: ['DEMO', 'REAL_LLM'],
  realModeReady: true,
  realProvider: 'openai-compatible',
  realModel: 'ops-planner-v1',
  realBaseUrlHost: 'llm.example.test',
  apiKeyConfigured: true,
  realModeUnavailableReason: '',
  ...overrides,
})

describe('runtime planner presentation', () => {
  it('labels deterministic and real modes without inferring from connectivity', () => {
    expect(runtimeModeLabel(status())).toBe('DEMO PLANNER · G4')
    expect(runtimeModeLabel(status({ activeMode: 'REAL_LLM', activeModel: 'ops-planner-v1' }))).toBe('REAL LLM · ops-planner-v1')
    expect(runtimeModeLabel(null)).toBe('Backend offline')
  })

  it('enables real activation only after server-side readiness validation', () => {
    expect(canActivateRealMode(status())).toBe(true)
    expect(canActivateRealMode(status({ realModeReady: false, apiKeyConfigured: false }))).toBe(false)
    expect(canActivateRealMode(status({ switchAllowed: false }))).toBe(false)
    expect(canActivateRealMode(status({ activeMode: 'REAL_LLM' }))).toBe(false)
  })
})
