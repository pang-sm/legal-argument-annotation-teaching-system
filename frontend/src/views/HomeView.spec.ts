import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import HomeView from './HomeView.vue'
import { api } from '@/api/client'
import { session } from '@/stores/session'

vi.mock('@/api/client', () => ({ api: { get: vi.fn() }, errorMessage: (e: Error) => e.message }))
vi.mock('@/stores/toast', () => ({ toastError: vi.fn(), toastOk: vi.fn() }))
const options = { global: { stubs: { RouterLink: { props: ['to'], template: '<a :href="to"><slot /></a>' } } } }
beforeEach(() => {
  vi.clearAllMocks()
  session.user = { userId: 'me', loginName: 'me', displayName: '测试', csrfToken: '', roles: ['CREATOR'] }
  vi.mocked(api.get).mockImplementation(async (path) => path === '/tasks' ? { items: [{ id: 'task', myRole: 'MANAGER', canAnnotate: false, canAdjudicate: false, name: '任务', kind: 'DEMO' }] } : [])
})
describe('首页业务入口', () => {
  it('创建者进入只读成果，不被送入无资格的裁定台', async () => {
    const wrapper = mount(HomeView, options)
    await flushPromises()
    expect(wrapper.find('a[href="/tasks/task/result"]').exists()).toBe(true)
    expect(wrapper.find('a[href="/tasks/task/adjudication"]').exists()).toBe(false)
  })
  it('学生首页提供所属教学活动，无正式任务入口', async () => {
    session.user!.roles = ['STUDENT']
    vi.mocked(api.get).mockResolvedValue([])
    const wrapper = mount(HomeView, options)
    await flushPromises()
    expect(wrapper.find('a[href="/tasks"]').exists()).toBe(false)
    expect(wrapper.find('a[href="/activities"]').exists()).toBe(true)
  })
})
