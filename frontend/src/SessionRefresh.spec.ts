import { afterEach, beforeEach, expect, it, vi } from 'vitest'
import { flushPromises, mount, type VueWrapper } from '@vue/test-utils'
import { defineComponent, ref } from 'vue'
import { createMemoryHistory, createRouter } from 'vue-router'
import { getCsrfToken, setCsrfToken } from '@/api/client'
import { session } from '@/stores/session'
import { useUnsavedChanges } from '@/composables/useUnsavedChanges'
import App from './App.vue'

const editor = defineComponent({
  setup() { useUnsavedChanges(ref(true)) },
  template: '<textarea>未保存的试标</textarea>'
})
const user = { userId: 'a', loginName: 'a', displayName: '甲', csrfToken: 'old' }
const fetchMock = vi.fn<typeof fetch>()
let wrapper: VueWrapper

function respond(body: unknown, status = 200) {
  fetchMock.mockResolvedValueOnce(new Response(JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json' } }))
}
beforeEach(async () => {
  const router = createRouter({ history: createMemoryHistory(), routes: [{ name: 'attempt', path: '/:pathMatch(.*)*', component: editor }] })
  await router.push('/attempt/one')
  session.loading = false
  session.user = { ...user, roles: ['STUDENT'] }
  session.error = ''
  setCsrfToken('old')
  vi.stubGlobal('fetch', fetchMock.mockReset())
  vi.spyOn(window, 'confirm').mockReturnValue(false)
  wrapper = mount(App, { global: { plugins: [router] } })
})
afterEach(() => {
  wrapper.unmount()
  session.user = null
  setCsrfToken('')
  vi.unstubAllGlobals()
  vi.restoreAllMocks()
})

it('页面重新激活时重新核验角色和令牌，不重载已有编辑或重复发送并行请求', async () => {
  respond({ ...user, roles: ['ADMIN'], csrfToken: 'renewed' })
  window.dispatchEvent(new Event('focus'))
  document.dispatchEvent(new Event('visibilitychange'))
  await flushPromises()
  expect(fetchMock).toHaveBeenCalledTimes(1)
  expect(fetchMock).toHaveBeenCalledWith('/api/v1/auth/me', expect.objectContaining({ cache: 'no-store' }))
  expect(wrapper.get('nav').text()).not.toContain('教学活动')
  expect(wrapper.get('nav').text()).toContain('用户与角色')
  expect(getCsrfToken()).toBe('renewed')
  expect(wrapper.get('textarea').element.value).toBe('未保存的试标')
  expect(window.confirm).not.toHaveBeenCalled()
})

it('过期后另一个账号登录不能接管原编辑页或在该页注销新账号', async () => {
  respond({}, 401)
  window.dispatchEvent(new Event('focus'))
  await flushPromises()
  expect(session.user).toBeNull()
  expect(wrapper.text()).toContain('已失效')
  respond({ ...user, userId: 'b', roles: ['ADMIN'], csrfToken: 'other' })
  window.dispatchEvent(new Event('focus'))
  await flushPromises()
  expect(wrapper.text()).toContain('账号已切换')
  expect(session.user).toBeNull()
  expect(getCsrfToken()).toBe('')
  expect(wrapper.get('textarea').element.value).toBe('未保存的试标')
  await wrapper.get('.chrome-logout').trigger('click')
  expect(window.confirm).toHaveBeenCalledTimes(1)
  expect(fetchMock).toHaveBeenCalledTimes(2)
})
