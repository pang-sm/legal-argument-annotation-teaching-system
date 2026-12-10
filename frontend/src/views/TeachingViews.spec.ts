import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import AttemptView from './AttemptView.vue'
import ActivityView from './ActivityView.vue'
import { api } from '@/api/client'
import { toastError, toastWarn } from '@/stores/toast'

vi.mock('vue-router', () => ({ useRoute: () => ({ params: { id: 'activity' } }) }))
vi.mock('@/api/client', () => ({ api: { get: vi.fn(), put: vi.fn(), post: vi.fn() }, errorMessage: (e: Error) => e.message }))
vi.mock('@/stores/toast', () => ({ toastError: vi.fn(), toastOk: vi.fn(), toastWarn: vi.fn() }))
const segments = ['S1', 'S2', 'S3'].map((key, index) => ({ key, quote: '𠀀', startCp: index, endCp: index + 1 }))
const activity = { id: 'activity', myRole: 'LEARNER', guideVersionId: 'guide', segments, members: [] }
const attempt = { revision: '0', state: 'DRAFT', submitted: false, segments, elements: [], relationNodes: [], roots: [] }
beforeEach(() => {
  vi.clearAllMocks()
  vi.spyOn(window, 'confirm').mockReturnValue(false)
  vi.mocked(api.get).mockImplementation(async (path) => structuredClone(path.endsWith('/attempts/me') ? attempt : path.includes('/guides/') ? { labels: [] } : activity))
  vi.mocked(api.post).mockResolvedValue({})
})
describe('教学试标与反馈边界', () => {
  it('取消确认提交保留草稿，不生成试标快照', async () => {
    const wrapper = mount(AttemptView, { global: { stubs: { RouterLink: true } } })
    await flushPromises()
    await wrapper.findAll('button').find((b) => b.text() === '确认提交')!.trigger('click')
    expect(window.confirm).toHaveBeenCalled()
    expect(api.post).not.toHaveBeenCalled()
    expect(wrapper.findAll('button').some((b) => b.text() === '保存草稿')).toBe(true)
  })

  it('S/A/M 不能误加三个参数，中文扩展字长度按码点显示', async () => {
    const wrapper = mount(AttemptView, { global: { stubs: { RouterLink: true } } })
    await flushPromises()
    expect(wrapper.findAll('.len').every((s) => s.text() === '1 码点')).toBe(true)
    for (const item of wrapper.findAll('.builder .row.tight button')) await item.trigger('click')
    await wrapper.findAll('button').find((b) => b.text() === '添加关系')!.trigger('click')
    expect(toastWarn).toHaveBeenCalledWith('S 关系恰好需要两个参数')
    expect(wrapper.findAll('.rel-row')).toHaveLength(0)
  })

  it('未提交的学习者只请求本人作答，不请求标准答案和反馈', async () => {
    const wrapper = mount(AttemptView, { global: { stubs: { RouterLink: true } } })
    await flushPromises()
    expect(api.get).not.toHaveBeenCalledWith(expect.stringContaining('answer-key'))
    expect(api.get).not.toHaveBeenCalledWith(expect.stringContaining('feedback'))
    expect(wrapper.text()).not.toContain('标准结果：')
  })

  it('教师刷新汇总失败会显示错误，不产生未处理拒绝', async () => {
    vi.mocked(api.get).mockImplementation(async (path) => path.endsWith('/summary') ? { rows: [] } : path.endsWith('/notes') || path.startsWith('/directory') ? [] : path.includes('/guides/') ? { labels: [] } : { ...activity, myRole: 'TEACHER' })
    const wrapper = mount(ActivityView, { global: { stubs: { RouterLink: true } } })
    await flushPromises()
    vi.mocked(api.get).mockRejectedValueOnce(new Error('汇总读取失败'))
    await wrapper.findAll('button').find((b) => b.text() === '刷新汇总')!.trigger('click')
    await flushPromises()
    expect(toastError).toHaveBeenCalledWith('汇总读取失败')
  })
})
