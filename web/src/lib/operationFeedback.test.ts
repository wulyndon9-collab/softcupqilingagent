import { describe, expect, it } from 'vitest'
import { auditHighlights, formatStepArguments, presentStepFailure } from './operationFeedback'

describe('operation feedback', () => {
  it('shows distinct operation arguments without leaking secrets', () => {
    expect(formatStepArguments({ operation: 'PORT_OWNER', port: 18090 })).toBe('operation=PORT_OWNER · port=18090')
    expect(formatStepArguments({ operation: 'STATUS', apiKey: 'secret' })).toBe('operation=STATUS')
  })

  it('turns missing container runtime into an actionable explanation', () => {
    const presentation = presentStepFailure({
      toolName: 'inspect_containers', executed: true, message: '执行完成但验证失败',
      executionResult: { success: false, failureCode: 'CAPABILITY_UNAVAILABLE', stderr: 'docker or podman is not installed' },
      verificationResult: { verified: false, reason: 'read-only tool execution failed' },
    })
    expect(presentation?.title).toContain('required inspection capability')
    expect(presentation?.code).toBe('CAPABILITY_UNAVAILABLE')
    expect(presentation?.technicalReason).toContain('docker or podman')
  })

  it('explains policy blocks as pre-execution safety decisions', () => {
    const presentation = presentStepFailure({ decision: 'BLOCK', executed: false, message: 'Dangerous intent detected' })
    expect(presentation?.title).toContain('before execution')
    expect(presentation?.code).toBe('POLICY_BLOCKED')
  })

  it('prioritizes human audit fields and hides request plumbing', () => {
    expect(auditHighlights({ payload: {
      requestId: 'internal-request-id', toolName: 'inspect_resources', stepId: 'step-1',
      arguments: { operation: 'LOAD' }, reason: 'collect load evidence', apiKey: 'never-show',
    } })).toEqual([
      { key: 'stepId', value: 'step-1' },
      { key: 'toolName', value: 'inspect_resources' },
      { key: 'arguments', value: 'operation=LOAD' },
      { key: 'reason', value: 'collect load evidence' },
    ])
  })
})
