import { reactive } from 'vue'
import { api, setCsrfToken } from '@/api/client'
import type { Me, RoleCode } from '@/api/types'
import { retryKey } from '@/utils/retryKey'

export const session = reactive({
  user: null as Me | null,
  loading: true,
  error: '' as string
})

export async function loadSession(): Promise<Me | null> {
  session.loading = true
  try {
    const me = await api.get<Me>('/auth/me')
    session.user = me
    setCsrfToken(me.csrfToken)
    session.error = ''
    return me
  } catch {
    session.user = null
    setCsrfToken('')
    return null
  } finally {
    session.loading = false
  }
}

export async function login(loginName: string, password: string): Promise<void> {
  const me = await api.post<Me>('/auth/login', { loginName, password })
  session.user = me
  setCsrfToken(me.csrfToken)
  session.error = ''
}

const registration = retryKey()

export async function register(loginName: string, displayName: string, password: string) {
  const input = { loginName, displayName, password }
  await api.post('/auth/register', input, { idempotencyKey: registration.forRequest(input) })
  registration.clear()
}

export async function logout(): Promise<void> {
  try {
    await api.post('/auth/logout')
  } finally {
    session.user = null
    setCsrfToken('')
  }
}

export function hasRole(...roles: RoleCode[]): boolean {
  const current = session.user?.roles ?? []
  return roles.some((role) => current.includes(role))
}

export function hasAnyRole(): boolean {
  return (session.user?.roles?.length ?? 0) > 0
}
