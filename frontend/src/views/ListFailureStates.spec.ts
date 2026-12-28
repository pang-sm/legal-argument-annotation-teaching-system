import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount, type VueWrapper } from '@vue/test-utils'
import AdminMetricsView from './AdminMetricsView.vue'
import AdminUsersView from './AdminUsersView.vue'
import AdminGuidesView from './AdminGuidesView.vue'
import TaskListView from './TaskListView.vue'
import ActivitiesView from './ActivitiesView.vue'
import GuideView from './GuideView.vue'
import HomeView from './HomeView.vue'
import DocumentsView from './DocumentsView.vue'
import { api } from '@/api/client'
import { session } from '@/stores/session'

vi.mock('vue-router', () => ({ useRouter: () => ({ push: vi.fn() }) }))
vi.mock('@/api/client', () => ({ api: { get: vi.fn(), post: vi.fn() }, setCsrfToken: vi.fn(), errorMessage: (e: Error) => e.message }))
vi.mock('@/stores/toast', () => ({ toastError: vi.fn(), toastOk: vi.fn(), toastWarn: vi.fn() }))
const wrappers: VueWrapper[] = []
beforeEach(() => { vi.clearAllMocks(); session.user = { roles: ['CREATOR'] } as any })
afterEach(() => { wrappers.splice(0).forEach(w => w.unmount()); session.user = null })
describe('列表加载失败与成功空状态分离', () => {
  it.each([
    [AdminMetricsView, '尚未登记任何口径'], [AdminUsersView, '没有待审批的申请'], [AdminGuidesView, '已登记版本'],
    [TaskListView, '暂无符合条件的任务'], [ActivitiesView, '暂无教学活动'], [GuideView, '尚未启用指南版本'],
    [HomeView, '当前没有待处理'], [DocumentsView, '暂无文书']
  ])('首载失败持久显示错误和重试，不伪装为空数据 %#', async (component, emptyText) => {
    vi.mocked(api.get).mockRejectedValue(new Error('服务不可用'))
    const wrapper = mount(component as any, { global: { stubs: { RouterLink: true } } })
    wrappers.push(wrapper)
    await flushPromises()
    expect(wrapper.find('[role="alert"]').text()).toContain('服务不可用')
    expect(wrapper.text()).not.toContain(emptyText)
    expect(wrapper.findAll('button').some(b => b.text() === '重试')).toBe(true)
  })
  it('口径首载失败重试成功才显示真实空状态', async () => {
    vi.mocked(api.get).mockRejectedValueOnce(new Error('暂时失败')).mockResolvedValueOnce([])
    const wrapper = mount(AdminMetricsView, { global: { stubs: { RouterLink: true } } })
    wrappers.push(wrapper)
    await flushPromises()
    await wrapper.findAll('button').find(b => b.text() === '重试')!.trigger('click')
    await flushPromises()
    expect(wrapper.find('[role="alert"]').exists()).toBe(false)
    expect(wrapper.text()).toContain('尚未登记任何口径')
  })
  it('口径刷新失败保留旧数据并明确提示过期，禁止基于过期数据确认', async () => {
    vi.mocked(api.get).mockResolvedValueOnce([{ id: 'm', versionCode: 'v1', state: 'PROPOSED', algorithmCode: 'BOUNDARY_JACCARD_V1' }]).mockRejectedValueOnce(new Error('刷新失败'))
    const wrapper = mount(AdminMetricsView, { global: { stubs: { RouterLink: true } } })
    wrappers.push(wrapper)
    await flushPromises()
    await wrapper.findAll('button').find(b => b.text() === '刷新')!.trigger('click')
    await flushPromises()
    expect(wrapper.text()).toContain('v1')
    expect(wrapper.find('[role="alert"]').text()).toContain('上次成功加载')
    expect(wrapper.findAll('button').find(b => b.text() === '登记书面批准')!.attributes('disabled')).toBeDefined()
  })
})

it('口径登记成功后列表读取失败，重试只读列表，不重发登记', async () => {
  vi.mocked(api.get).mockResolvedValueOnce([]).mockRejectedValueOnce(new Error('连接中断')).mockResolvedValueOnce([])
  vi.mocked(api.post).mockResolvedValueOnce({})
  const wrapper = mount(AdminMetricsView, { global: { stubs: { RouterLink: true } } })
  wrappers.push(wrapper)
  await flushPromises()
  const form = wrapper.findAll('form').find(f => f.text().includes('登记版本'))!
  await form.get('input').setValue('synthetic-v1')
  await form.get('select').setValue('ELEMENT_EXACT_V1')
  await form.trigger('submit')
  await flushPromises()
  expect(wrapper.get('[role="alert"]').text()).toContain('已登记候选口径，但刷新失败')
  await wrapper.get('[role="alert"] button').trigger('click')
  await flushPromises()
  expect(api.post).toHaveBeenCalledTimes(1)
  expect(api.get).toHaveBeenCalledTimes(3)
})
