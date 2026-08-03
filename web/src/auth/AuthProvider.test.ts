import { beforeEach, describe, expect, it, vi } from 'vitest'
import { decodeIdentityForDisplay, localAuthorizationHeaders, localIdentitySelection, setLocalIdentitySelection, validateOidcEndpoint } from './AuthProvider'

const base64Url = (value: object) => btoa(JSON.stringify(value))
  .replaceAll('+', '-').replaceAll('/', '_').replaceAll('=', '')

const localValues = new Map<string, string>()
beforeEach(() => {
  localValues.clear()
  vi.stubGlobal('localStorage', {
    getItem: (key: string) => localValues.get(key) ?? null,
    setItem: (key: string, value: string) => localValues.set(key, value),
    removeItem: (key: string) => localValues.delete(key),
  })
  vi.stubGlobal('window', { dispatchEvent: () => true })
})

describe('OIDC auth safety helpers', () => {
  it('decodes identity only for display without treating it as authorization', () => {
    const token = `${base64Url({ alg: 'none' })}.${base64Url({
      actor_id: 'actor-1', roles: ['OPERATOR', 42],
    })}.unsigned`

    expect(decodeIdentityForDisplay(token)).toEqual({
      actorId: 'actor-1', roles: ['OPERATOR'],
    })
    expect(decodeIdentityForDisplay('not-a-jwt')).toBeNull()
  })

  it('requires HTTPS IdP endpoints except explicit local development HTTP', () => {
    expect(validateOidcEndpoint('issuer', 'https://idp.example.test/oauth/token')).toBe(
      'https://idp.example.test/oauth/token',
    )
    expect(() => validateOidcEndpoint('issuer', 'http://idp.example.test/token', true)).toThrow(/HTTPS/)
    expect(validateOidcEndpoint('issuer', 'http://localhost:8080/token', true)).toBe(
      'http://localhost:8080/token',
    )
    expect(() => validateOidcEndpoint('issuer', 'https://user:secret@idp.example.test/token')).toThrow(/credentials/)
    expect(() => validateOidcEndpoint('issuer', 'https://idp.example.test/token#secret')).toThrow(/fragment/)
  })
})

describe('local role selection', () => {
  it('uses the server-configured default role by omitting the role header', () => {
    localStorage.removeItem('safeops.local-identity')
    expect(localIdentitySelection()).toMatchObject({ actorId: 'local-console', role: 'SYSTEM_DEFAULT' })
    expect(localAuthorizationHeaders()).toEqual({ 'X-Actor-Id': 'local-console' })
  })

  it('sends the selected single role consistently on every local request', () => {
    setLocalIdentitySelection({ actorId: 'console-auditor', role: 'AUDITOR' })
    expect(localAuthorizationHeaders()).toEqual({
      'X-Actor-Id': 'console-auditor',
      'X-Actor-Roles': 'AUDITOR',
    })
    setLocalIdentitySelection({ actorId: 'local-console', role: 'SYSTEM_DEFAULT' })
  })
})
