export type AuthMode = 'demo' | 'oidc'

export interface AuthIdentity {
  actorId: string
  roles: string[]
}

export type LocalRoleSelection = 'SYSTEM_DEFAULT' | 'ADMIN' | 'APPROVER' | 'EXECUTOR' | 'AUDITOR' | 'OPERATOR'

export interface LocalIdentitySelection {
  actorId: string
  role: LocalRoleSelection
}

export const LOCAL_IDENTITY_CHANGED_EVENT = 'safeops:local-identity-changed'
const LOCAL_IDENTITY_STORAGE_KEY = 'safeops.local-identity'

/** Only available in the local/header identity path; JWT identities are never browser-selectable. */
export const localIdentityOptions: Array<LocalIdentitySelection & { label: string }> = [
  { actorId: 'local-console', role: 'SYSTEM_DEFAULT', label: 'System default role (server)' },
  { actorId: 'console-admin', role: 'ADMIN', label: 'Administrator' },
  { actorId: 'console-approver', role: 'APPROVER', label: 'Approver' },
  { actorId: 'console-executor', role: 'EXECUTOR', label: 'Executor' },
  { actorId: 'console-auditor', role: 'AUDITOR', label: 'Auditor' },
  { actorId: 'console-operator', role: 'OPERATOR', label: 'Operator' },
]

const systemDefaultIdentity: LocalIdentitySelection = localIdentityOptions[0]

export function localIdentitySelection(): LocalIdentitySelection {
  try {
    const raw = localStorage.getItem(LOCAL_IDENTITY_STORAGE_KEY)
    if (!raw) return systemDefaultIdentity
    const parsed = JSON.parse(raw) as Partial<LocalIdentitySelection>
    return localIdentityOptions.find(option => option.actorId === parsed.actorId && option.role === parsed.role) || systemDefaultIdentity
  } catch {
    return systemDefaultIdentity
  }
}

export function setLocalIdentitySelection(selection: LocalIdentitySelection): void {
  const selected = localIdentityOptions.find(option => option.actorId === selection.actorId && option.role === selection.role) || systemDefaultIdentity
  localStorage.setItem(LOCAL_IDENTITY_STORAGE_KEY, JSON.stringify(selected))
  window.dispatchEvent(new Event(LOCAL_IDENTITY_CHANGED_EVENT))
}

export function localAuthorizationHeaders(): Record<string, string> {
  const selection = localIdentitySelection()
  return selection.role === 'SYSTEM_DEFAULT'
    ? { 'X-Actor-Id': selection.actorId }
    : { 'X-Actor-Id': selection.actorId, 'X-Actor-Roles': selection.role }
}

export interface AuthProvider {
  readonly mode: AuthMode
  authorizationHeaders(): Promise<Record<string, string>>
  identity(): AuthIdentity | null
  login(): Promise<void>
  logout(): Promise<void>
  onUnauthorized(): void
}

class DemoAuthProvider implements AuthProvider {
  readonly mode = 'demo' as const

  async authorizationHeaders(): Promise<Record<string, string>> {
    // Omitting X-Actor-Roles is deliberate: the server then uses
    // SAFEOPS_LOCAL_DEFAULT_ROLE (ADMIN in the supplied configuration).
    return localAuthorizationHeaders()
  }

  identity(): AuthIdentity {
    const selection = localIdentitySelection()
    return {
      actorId: selection.actorId,
      roles: selection.role === 'SYSTEM_DEFAULT' ? [] : [selection.role],
    }
  }

  async login(): Promise<void> {}
  async logout(): Promise<void> {}
  onUnauthorized(): void {}
}

interface OidcTokenState {
  accessToken: string
  expiresAt: number
  identity: AuthIdentity | null
}

class OidcAuthProvider implements AuthProvider {
  readonly mode = 'oidc' as const
  private token: OidcTokenState | null = null
  private callbackHandled = false

  async authorizationHeaders(): Promise<Record<string, string>> {
    await this.handleCallback()
    if (!this.token || this.token.expiresAt <= Date.now() + 5_000) {
      return {}
    }
    return { Authorization: `Bearer ${this.token.accessToken}` }
  }

  identity(): AuthIdentity | null {
    return this.token?.identity ?? null
  }

  async login(): Promise<void> {
    const authorizeUrl = validateOidcEndpoint(
      'VITE_SAFEOPS_OIDC_AUTHORIZE_URL',
      requiredEnv('VITE_SAFEOPS_OIDC_AUTHORIZE_URL', import.meta.env.VITE_SAFEOPS_OIDC_AUTHORIZE_URL),
      import.meta.env.DEV,
    )
    const clientId = requiredEnv('VITE_SAFEOPS_OIDC_CLIENT_ID', import.meta.env.VITE_SAFEOPS_OIDC_CLIENT_ID)
    const redirectUri = oidcRedirectUri()
    const verifier = base64Url(crypto.getRandomValues(new Uint8Array(32)))
    const challenge = base64Url(new Uint8Array(await crypto.subtle.digest('SHA-256', new TextEncoder().encode(verifier))))
    const state = base64Url(crypto.getRandomValues(new Uint8Array(24)))
    sessionStorage.setItem('safeops.oidc.verifier', verifier)
    sessionStorage.setItem('safeops.oidc.state', state)
    const url = new URL(authorizeUrl)
    url.search = new URLSearchParams({
      response_type: 'code', client_id: clientId, redirect_uri: redirectUri,
      scope: import.meta.env.VITE_SAFEOPS_OIDC_SCOPE || 'openid profile',
      code_challenge: challenge, code_challenge_method: 'S256', state,
    }).toString()
    location.assign(url.toString())
  }

  async logout(): Promise<void> {
    this.token = null
  }

  onUnauthorized(): void {
    this.token = null
  }

  private async handleCallback(): Promise<void> {
    if (this.callbackHandled) return
    this.callbackHandled = true
    const params = new URLSearchParams(location.search)
    if (params.has('error')) {
      this.clearTransientState()
      throw new Error('OIDC authorization failed')
    }
    const code = params.get('code')
    if (!code) return
    const returnedState = params.get('state')
    const expectedState = sessionStorage.getItem('safeops.oidc.state')
    const verifier = sessionStorage.getItem('safeops.oidc.verifier')
    if (!returnedState || returnedState !== expectedState || !verifier) throw new Error('OIDC callback state validation failed')
    const tokenUrl = validateOidcEndpoint(
      'VITE_SAFEOPS_OIDC_TOKEN_URL',
      requiredEnv('VITE_SAFEOPS_OIDC_TOKEN_URL', import.meta.env.VITE_SAFEOPS_OIDC_TOKEN_URL),
      import.meta.env.DEV,
    )
    const clientId = requiredEnv('VITE_SAFEOPS_OIDC_CLIENT_ID', import.meta.env.VITE_SAFEOPS_OIDC_CLIENT_ID)
    const body = new URLSearchParams({
      grant_type: 'authorization_code', code, client_id: clientId,
      redirect_uri: oidcRedirectUri(), code_verifier: verifier,
    })
    const response = await fetch(tokenUrl, {
      method: 'POST', headers: { 'Content-Type': 'application/x-www-form-urlencoded' }, body,
    })
    if (!response.ok) throw new Error('OIDC token exchange failed')
    const payload = await response.json() as { access_token?: string; expires_in?: number }
    if (!payload.access_token) throw new Error('OIDC token response omitted access_token')
    this.token = {
      accessToken: payload.access_token,
      expiresAt: Date.now() + Math.max(1, payload.expires_in ?? 300) * 1000,
      identity: decodeIdentityForDisplay(payload.access_token),
    }
    this.clearTransientState()
    history.replaceState({}, document.title, location.pathname + location.hash)
  }

  private clearTransientState(): void {
    sessionStorage.removeItem('safeops.oidc.state')
    sessionStorage.removeItem('safeops.oidc.verifier')
  }
}

const configuredMode = import.meta.env.VITE_SAFEOPS_AUTH_MODE
export const authMode: AuthMode = configuredMode === 'demo' ? 'demo' : 'oidc'
export const authProvider: AuthProvider = authMode === 'demo' ? new DemoAuthProvider() : new OidcAuthProvider()

function requiredEnv(name: string, value: string | undefined): string {
  if (!value?.trim()) throw new Error(`${name} is required in OIDC mode`)
  return value.trim()
}

function oidcRedirectUri(): string {
  return import.meta.env.VITE_SAFEOPS_OIDC_REDIRECT_URI || `${location.origin}${location.pathname}`
}

function base64Url(bytes: Uint8Array): string {
  let binary = ''
  bytes.forEach(byte => { binary += String.fromCharCode(byte) })
  return btoa(binary).replaceAll('+', '-').replaceAll('/', '_').replaceAll('=', '')
}

export function validateOidcEndpoint(name: string, value: string, allowLocalHttp = false): string {
  let parsed: URL
  try {
    parsed = new URL(value)
  } catch {
    throw new Error(`${name} must be a valid absolute URL`)
  }
  const localHost = parsed.hostname === 'localhost' || parsed.hostname === '127.0.0.1' || parsed.hostname === '[::1]'
  const allowedScheme = parsed.protocol === 'https:' || (allowLocalHttp && parsed.protocol === 'http:' && localHost)
  if (!allowedScheme || parsed.username || parsed.password || parsed.hash) {
    throw new Error(`${name} must be an HTTPS URL without credentials or fragment`)
  }
  return parsed.toString()
}

export function decodeIdentityForDisplay(token: string): AuthIdentity | null {
  try {
    const segment = token.split('.')[1]
    if (!segment) return null
    const normalized = segment.replaceAll('-', '+').replaceAll('_', '/')
    const padded = normalized + '='.repeat((4 - normalized.length % 4) % 4)
    const claims = JSON.parse(atob(padded)) as Record<string, unknown>
    const roles = Array.isArray(claims.roles) ? claims.roles.filter((role): role is string => typeof role === 'string') : []
    return {
      actorId: String(claims.actor_id || claims.preferred_username || claims.sub || ''),
      roles,
    }
  } catch {
    return null
  }
}
