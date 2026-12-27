import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount, type VueWrapper } from '@vue/test-utils'
import App from './App.vue'
import { router } from './router'
import { getCsrfToken, setCsrfToken } from '@/api/client'
import { loadSession, session } from '@/stores/session'
import { toasts } from '@/stores/toast'

const user = { userId: 's', loginName: 'learner', displayName: '学员', roles: ['STUDENT'] as const, csrfToken: 'original' }
const fetchMock = vi.fn<typeof fetch>()
let wrapper: VueWrapper

function json(value: unknown, status = 200) {
  return new Response(JSON.stringify(value), { status, headers: { 'Content-Type': 'application/json' } })
}

beforeEach(async () => {
  window.scrollTo = vi.fn()
  vi.spyOn(window, 'confirm').mockReturnValue(true)
  vi.stubGlobal('fetch', fetchMock)
  fetchMock.mockReset()
    .mockResolvedValueOnce(json({ id: 'one', name: '试标', guideVersionId: 'guide', members: [], segments: [{ key: 'S1', quote: '甲。' }] }))
    .mockResolvedValueOnce(json({ sections: [], labels: [{ code: 'SF', proposition: true, definition: '事实' }] }))
    .mockResolvedValueOnce(json({ standardSegVersionId: 'cut', revision: '1', submitted: false, elements: [], relationNodes: [], roots: [] }))
  session.loading = false
  session.error = ''
  session.user = { ...user, roles: ['STUDENT'] }
  setCsrfToken(user.csrfToken)
  await router.push('/attempt/one')
  wrapper = mount(App, { global: { plugins: [router] } })
  await flushPromises()
  await wrapper.get('select').setValue('SF')
  fetchMock.mockReset()
})

afterEach(() => {
  wrapper.unmount()
  session.user = null
  setCsrfToken('')
  toasts.splice(0)
  vi.useRealTimers()
  vi.restoreAllMocks()
  vi.unstubAllGlobals()
})

function beforeUnloadBlocked() {
  const event = new Event('beforeunload', { cancelable: true })
  window.dispatchEvent(event)
  return event.defaultPrevented
}

describe('退出登录与未保存试标（真实 App、路由、会话和 HTTP 客户端）', () => {
  it('取消时不发出注销请求，保留账号、令牌和未保存编辑', async () => {
    vi.mocked(window.confirm).mockReturnValue(false)
    fetchMock.mockResolvedValueOnce(new Response(null, { status: 204 }))
    await wrapper.get('.chrome-logout').trigger('click')
    await flushPromises()
    expect(window.confirm).toHaveBeenCalledTimes(1)
    expect(fetchMock).not.toHaveBeenCalled()
    expect(session.user).toEqual(user)
    expect(getCsrfToken()).toBe('original')
    expect(router.currentRoute.value.path).toBe('/attempt/one')
    expect(wrapper.get('select').element.value).toBe('SF')
    expect(beforeUnloadBlocked()).toBe(true)
  })

  it('先确认再注销，重复点击只发送一次，响应前仍保护刷新和关闭', async () => {
    let finish!: (response: Response) => void
    fetchMock.mockReturnValueOnce(new Promise(resolve => { finish = resolve }))
    const button = wrapper.get('.chrome-logout')
    await button.trigger('click')
    await button.trigger('click')
    expect(window.confirm).toHaveBeenCalledBefore(fetchMock)
    expect(fetchMock).toHaveBeenCalledTimes(1)
    expect(fetchMock).toHaveBeenCalledWith('/api/v1/auth/logout', expect.objectContaining({
      method: 'POST', credentials: 'include', headers: { 'X-XSRF-TOKEN': 'original' }
    }))
    expect(beforeUnloadBlocked()).toBe(true)
    finish(new Response(null, { status: 204 }))
    await vi.waitFor(() => expect(router.currentRoute.value.name).toBe('login'))
    expect(window.confirm).toHaveBeenCalledTimes(1)
    expect(session.user).toBeNull()
    expect(getCsrfToken()).toBe('')
    expect(beforeUnloadBlocked()).toBe(false)
  })

  it('失败时用服务端身份恢复会话和权限，保留编辑，后续普通导航仍需确认', async () => {
    fetchMock.mockResolvedValueOnce(json({ code: 'CSRF_FAILED' }, 403))
      .mockResolvedValueOnce(json({ ...user, roles: ['ANNOTATOR'], csrfToken: 'renewed' }))
    await wrapper.get('.chrome-logout').trigger('click')
    await flushPromises()
    expect(fetchMock).toHaveBeenLastCalledWith('/api/v1/auth/me', expect.objectContaining({ cache: 'no-store' }))
    expect(session.user?.roles).toEqual(['ANNOTATOR'])
    expect(getCsrfToken()).toBe('renewed')
    expect(wrapper.text()).toContain('退出失败')
    vi.mocked(window.confirm).mockReturnValue(false)
    await router.push('/guide')
    expect(window.confirm).toHaveBeenCalledTimes(2)
    expect(router.currentRoute.value.path).toBe('/attempt/one')
    expect(wrapper.get('select').element.value).toBe('SF')
  })

  it('注销响应丢失且核验失败时不宣称登录或退出成功，可原地重新核验并重试', async () => {
    fetchMock.mockRejectedValueOnce(new TypeError('Failed to fetch')).mockRejectedValueOnce(new TypeError('Failed to fetch'))
    await wrapper.get('.chrome-logout').trigger('click')
    await flushPromises()
    expect(session.user).toBeNull()
    expect(getCsrfToken()).toBe('')
    expect(wrapper.text()).toContain('无法确认')
    expect(wrapper.get('select').element.value).toBe('SF')
    expect(beforeUnloadBlocked()).toBe(true)
    fetchMock.mockResolvedValueOnce(json({ ...user, csrfToken: 'renewed' })).mockResolvedValueOnce(new Response(null, { status: 204 }))
    await wrapper.get('.chrome-logout').trigger('click')
    await vi.waitFor(() => expect(router.currentRoute.value.name).toBe('login'))
    expect(fetchMock).toHaveBeenLastCalledWith('/api/v1/auth/logout', expect.objectContaining({ headers: { 'X-XSRF-TOKEN': 'renewed' } }))
    expect(window.confirm).toHaveBeenCalledTimes(2)
  })

  it.each([401, 502])('注销返回 %i 且会话已失效时回到登录页，不再弹窗', async status => {
    fetchMock.mockResolvedValueOnce(json({}, status)).mockResolvedValueOnce(json({}, 401))
    await wrapper.get('.chrome-logout').trigger('click')
    await vi.waitFor(() => expect(router.currentRoute.value.name).toBe('login'))
    expect(session.user).toBeNull()
    expect(getCsrfToken()).toBe('')
    expect(window.confirm).toHaveBeenCalledTimes(1)
  })

  it('注销超时后只核验一次，已过期则直接离开', async () => {
    vi.useFakeTimers()
    fetchMock.mockImplementationOnce((_url, init) => new Promise<Response>((_, reject) => {
      init?.signal?.addEventListener('abort', () => reject(init.signal!.reason))
    })).mockResolvedValueOnce(json({}, 401))
    await wrapper.get('.chrome-logout').trigger('click')
    await vi.advanceTimersByTimeAsync(15_000)
    vi.useRealTimers()
    await vi.waitFor(() => expect(router.currentRoute.value.name).toBe('login'))
    expect(fetchMock.mock.calls.map(([url]) => url)).toEqual(['/api/v1/auth/logout', '/api/v1/auth/me'])
    expect(window.confirm).toHaveBeenCalledTimes(1)
    expect(session.user).toBeNull()
  })

  it('代理返回异常的成功响应时不能把未验证的身份当成已登录，也不能宣称已注销', async () => {
    fetchMock.mockResolvedValueOnce(new Response('<html>服务暂不可用</html>'))
      .mockResolvedValueOnce(json({ ...user, csrfToken: '' }))
    await wrapper.get('.chrome-logout').trigger('click')
    await flushPromises()
    expect(router.currentRoute.value.name).toBe('attempt')
    expect(wrapper.text()).toContain('无法确认')
    expect(session.user).toBeNull()
    expect(getCsrfToken()).toBe('')
    expect(wrapper.get('select').element.value).toBe('SF')
  })

  it('核验发现浏览器已经切换账号时不把新账号和令牌套用到原编辑页面', async () => {
    fetchMock.mockResolvedValueOnce(json({ code: 'CSRF_FAILED' }, 403))
      .mockResolvedValueOnce(json({ ...user, userId: 'other', csrfToken: 'other-token' }))
    await wrapper.get('.chrome-logout').trigger('click')
    await flushPromises()
    expect(session.user).toBeNull()
    expect(getCsrfToken()).toBe('')
    expect(wrapper.text()).toContain('账号已切换')
    expect(wrapper.get('select').element.value).toBe('SF')
  })

  it('注销前发出的会话查询迟到也不能恢复已注销用户', async () => {
    let finish!: (response: Response) => void
    fetchMock.mockReturnValueOnce(new Promise(resolve => { finish = resolve })).mockResolvedValueOnce(new Response(null, { status: 204 }))
    const pending = loadSession()
    await wrapper.get('.chrome-logout').trigger('click')
    await flushPromises()
    finish(json(user))
    await pending
    await vi.waitFor(() => expect(router.currentRoute.value.name).toBe('login'))
    expect(session.user).toBeNull()
    expect(getCsrfToken()).toBe('')
  })
})
