import { describe, expect, it } from 'vitest'
import { translateConsoleText, zhTranslations } from './ConsoleLocaleProvider'

describe('console localization', () => {
  it('keeps English text and interpolates dynamic values', () => {
    expect(translateConsoleText('en', 'Last {hours} hours', { hours: 24 })).toBe('Last 24 hours')
  })

  it('translates dynamic runtime and metrics labels', () => {
    expect(translateConsoleText('zh-CN', 'REAL LLM · {model}', { model: 'glm-4.7' })).toBe('真实 LLM · glm-4.7')
    expect(translateConsoleText('zh-CN', '{count} operations await trusted authorization', { count: 3 })).toBe('3 项操作等待可信授权')
    expect(translateConsoleText('zh-CN', '{failed} failed of {total} completed verifications', { failed: 1, total: 8 })).toBe('已完成 8 次验证，其中 1 次失败')
  })

  it('translates a known provider error even when the backend adds a status prefix', () => {
    expect(translateConsoleText('zh-CN', '503 PROVIDER_TEMPORARY_ERROR: LLM provider request failed'))
      .toBe('503 PROVIDER_TEMPORARY_ERROR: LLM 提供商请求失败')
  })

  it('keeps technical identifiers that are not UI copy', () => {
    expect(translateConsoleText('zh-CN', 'open.bigmodel.cn')).toBe('open.bigmodel.cn')
    expect(translateConsoleText('zh-CN', 'glm-4.7')).toBe('glm-4.7')
  })

  it('covers every high-visibility page area', () => {
    const keys = [
      'Operational overview',
      'Secure agent chat',
      'Approval center',
      'Audit trace',
      'Knowledge intelligence',
      'System settings',
      'MULTI-TOOL PLAN · {count} STEPS',
      'Demo / real LLM atomic switch',
      'PREFLIGHT & ACTIVATE',
      'Integrity verification failed',
      'Execution queued: {id}',
    ]
    for (const key of keys) expect(zhTranslations[key], key).toBeTruthy()
  })
})
