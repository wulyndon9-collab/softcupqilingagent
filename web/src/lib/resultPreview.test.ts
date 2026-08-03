import { describe, expect, it } from 'vitest'
import { formatStepResult } from './resultPreview'

describe('formatStepResult', () => {
  it('shows useful structured tool output', () => {
    expect(formatStepResult({ structuredOutput: { port: 26278, pid: 1234, processName: 'python3' } }))
      .toContain('"pid": 1234')
  })

  it('redacts secret-bearing fields recursively', () => {
    const rendered = formatStepResult({ structuredOutput: { process: 'java', nested: { apiKey: 'sk-secret' } } })
    expect(rendered).toContain('[REDACTED]')
    expect(rendered).not.toContain('sk-secret')
  })

  it('bounds large output previews', () => {
    expect(formatStepResult({ stdout: 'x'.repeat(5000) })).toContain('[value truncated]')
  })
})
