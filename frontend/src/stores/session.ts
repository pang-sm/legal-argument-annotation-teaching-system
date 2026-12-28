import { reactive } from 'vue'
import { api, setCsrfToken } from '@/api/client'
import type { Me, RoleCode } from '@/api/types'
import { retryKey } from '@/utils/retryKey'

export const session = reactive({
  user: null as Me | null,
  loading: true,
  error: '' as string
})

let sessionVersion = 0
let unverifiedUserId: string | undefined

function updateSession(me: Me | null, error = '') {
  sessionVersion++
  unverifiedUserId = error ? session.user?.userId ?? unverifiedUserId : undefined
  session.user = me
  session.loading = false
  session.error = error
  setCsrfToken(me?.csrfToken ?? '')
}

function validateSession(me: Me) {
  if (!me?.userId || !Array.isArray(me.roles) || !me.csrfToken?.trim()) {
    throw new Error('无法确认服务端返回的会话信息，请重试')
  }
}

function expired(error: unknown) {
  return (error as { status?: number } | null)?.status === 401
}

export async function loadSession(context: 'page' | 'logout' = 'page'): Promise<Me | null> {
  const version = ++sessionVersion
  const expectedUserId = session.user?.userId ?? unverifiedUserId
  session.loading = true
  try {
    const me = await api.get<Me>('/auth/me')
    if (version !== sessionVersion) return session.user
    validateSession(me)
    if (expectedUserId && me.userId !== expectedUserId) {
      updateSession(null, '账号已切换，请保留当前编辑并刷新页面核对身份')
    } else {
      updateSession(me)
    }
  } catch (error) {
    if (version === sessionVersion) {
      // 编辑页即便收到 401 也要记住原账号，后续重新聚焦不能把编辑交给其他账号。
      const expiredMessage = expectedUserId && context === 'page' ? '会话已失效，请保留当前编辑并重新登录' : ''
      updateSession(null, expired(error) ? expiredMessage : '无法确认当前会话状态，请检查网络后重试')
    }
  }
  return session.user
}

export async function login(loginName: string, password: string): Promise<void> {
  const me = await api.post<Me>('/auth/login', { loginName, password })
  validateSession(me)
  updateSession(me)
}

const registration = retryKey()

export async function register(loginName: string, displayName: string, password: string) {
  const input = { loginName, displayName, password }
  await api.post('/auth/register', input, { idempotencyKey: registration.forRequest(input) })
  registration.clear()
}

export async function logout(): Promise<void> {
  // 上一次结果未明时先核验身份和令牌，不能用旧编辑页注销另一账号。
  if (!session.user) {
    await loadSession('logout')
    if (session.error) throw new Error(session.error)
    if (!session.user) return
  }

  // 让注销前发出的会话查询失效，避免迟到响应恢复旧用户。
  sessionVersion++
  session.loading = false
  try {
    // 服务端约定返回 204，代理返回的 HTML 等异常响应需要重新核验。
    if (await api.post('/auth/logout') !== undefined) throw new Error('无法确认注销结果')
  } catch (error) {
    if (!expired(error)) {
      const me = await loadSession('logout')
      if (me || session.error) throw error
    }
  }
  updateSession(null)
}

export function hasRole(...roles: RoleCode[]): boolean {
  const current = session.user?.roles ?? []
  return roles.some((role) => current.includes(role))
}

export function hasAnyRole(): boolean {
  return (session.user?.roles?.length ?? 0) > 0
}
