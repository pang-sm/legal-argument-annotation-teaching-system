import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import DemoLearnView from './DemoLearnView.vue'
import { api } from '@/api/client'

vi.mock('@/api/client', () => ({ api: { get: vi.fn() }, errorMessage: (e: Error) => e.message }))
vi.mock('@/stores/toast', () => ({ toastError: vi.fn() }))
beforeEach(() => {
  vi.clearAllMocks()
  vi.mocked(api.get).mockImplementation(async (path) => {
    if (path === '/demo-samples') return [{ id: 'first', name: '示范一' }, { id: 'second', name: '示范二' }]
    if (path.includes('/tasks/first/')) return [{ segmentId: 'p1', ordinal: 1, quote: '第一示范原文' }]
    throw new Error('第二示范加载失败')
  })
})
describe('示范案例切换', () => {
  it('另一案例加载失败时清除上一案例的片段和标准结果', async () => {
    const wrapper = mount(DemoLearnView, { global: { stubs: { RouterLink: true } } })
    await flushPromises()
    expect(wrapper.text()).toContain('第一示范原文')
    await wrapper.get('select').setValue('second')
    await flushPromises()
    expect(wrapper.text()).not.toContain('第一示范原文')
    expect(wrapper.text()).toContain('第二示范加载失败')
  })
})
