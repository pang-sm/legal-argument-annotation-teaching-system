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
const attempt = { standardSegVersionId: 'cut', revision: '0', state: 'DRAFT', submitted: false, segments, elements: [], relationNodes: [], roots: [] }
beforeEach(() => {
  vi.clearAllMocks()
  vi.spyOn(window, 'confirm').mockReturnValue(false)
  vi.mocked(api.get).mockImplementation(async (path) => structuredClone(path.endsWith('/attempts/me') ? attempt : path.includes('/guides/') ? { labels: [] } : activity))
  vi.mocked(api.post).mockResolvedValue({})
})
describe('教学试标与反馈边界', () => {
  it('课堂关闭后保留未添加的关系参数并阻止保存', async () => {
    const w = mount(AttemptView, { global: { stubs: { RouterLink: true } } })
    try {
      await flushPromises()
      await w.findAll('.builder .row.tight button')[0].trigger('click')
      const before = w.get('.builder').text()
      vi.mocked(api.get).mockResolvedValueOnce({ ...activity, state: 'CLOSED' })
      window.dispatchEvent(new Event('lawarg:revalidate'))
      await flushPromises()
      expect(w.text()).toContain('练习状态已变化')
      expect(w.get('.builder').text()).toBe(before)
      expect(w.findAll('button').find(b => b.text() === '保存草稿')!.attributes('disabled')).toBeDefined()
      expect(api.put).not.toHaveBeenCalled()
    } finally { w.unmount() }
  })

  it('取消确认提交保留草稿，不生成试标快照', async () => {
    const wrapper = mount(AttemptView, { global: { stubs: { RouterLink: true } } })
    await flushPromises()
    await wrapper.findAll('button').find((b) => b.text() === '确认提交')!.trigger('click')
    expect(window.confirm).toHaveBeenCalled()
    expect(api.post).not.toHaveBeenCalled()
    expect(wrapper.findAll('button').some((b) => b.text() === '保存草稿')).toBe(true)
  })

  it('试标保存和提交只通过请求头传版本及操作键', async () => {
    vi.mocked(window.confirm).mockReturnValue(true)
    vi.mocked(api.put).mockResolvedValueOnce({ ...attempt, revision: '1' })
    const wrapper = mount(AttemptView, { global: { stubs: { RouterLink: true } } })
    await flushPromises()
    await wrapper.findAll('button').find(button => button.text() === '保存草稿')!.trigger('click')
    await flushPromises()
    expect(api.put).toHaveBeenCalledWith('/activities/activity/attempts/me', {
      segVersionId: 'cut', payload: { schemaVersion: '1.0', elements: [], relationNodes: [], roots: [] }
    }, 0)
    await wrapper.findAll('button').find(button => button.text() === '确认提交')!.trigger('click')
    await flushPromises()
    expect(api.post).toHaveBeenCalledWith('/activities/activity/attempts/submit', { segVersionId: 'cut' }, {
      ifMatch: 1, idempotencyKey: expect.any(String)
    })
  })

  it('归档活动保留作答历史，隐藏保存、提交和复作入口', async () => {
    vi.mocked(api.get).mockImplementation(async path => path.endsWith('/attempts/me') ? {
      ...attempt, history: [{ snapshotId: 'old', attemptNo: 1, answerVersion: 2 }]
    } : path.includes('/guides/') ? { labels: [] } : { ...activity, state: 'CLOSED' })
    const wrapper = mount(AttemptView, { global: { stubs: { RouterLink: true } } })
    await flushPromises()
    expect(wrapper.text()).toContain('活动已归档')
    expect(wrapper.text()).toContain('第 1 次提交')
    expect(wrapper.findAll('button').map(button => button.text())).not.toContain('保存草稿')
    expect(wrapper.findAll('button').map(button => button.text())).not.toContain('确认提交')
    expect(wrapper.findAll('button').map(button => button.text())).not.toContain('重新试标')
    expect(api.put).not.toHaveBeenCalled()
    expect(api.post).not.toHaveBeenCalled()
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

  it('学习者可以打开旧快照并开始独立的新一轮试标', async () => {
    const previous = {
      ...attempt, state: 'SUBMITTED', submitted: true, revision: '2', attemptNo: 1,
      snapshotId: 'old', answerVersion: 1, history: [{ snapshotId: 'old', attemptNo: 1, answerVersion: 1 }]
    }
    let restarted = false
    vi.mocked(window.confirm).mockReturnValue(true)
    vi.mocked(api.get).mockImplementation(async path => {
      if (path.endsWith('/attempts/me')) {
        return restarted ? { ...attempt, revision: '3', attemptNo: 2, history: previous.history } : previous
      }
      if (path.endsWith('/training-snapshots/old')) return previous
      if (path.endsWith('/feedback')) return []
      if (path.includes('/guides/')) return { labels: [] }
      return { ...activity, state: 'OPEN' }
    })
    vi.mocked(api.post).mockImplementation(async () => {
      restarted = true
      return { ...attempt, revision: '3', attemptNo: 2 }
    })
    const wrapper = mount(AttemptView, { global: { stubs: { RouterLink: true } } })
    await flushPromises()
    await wrapper.findAll('button').find(button => button.text() === '重新试标')!.trigger('click')
    await flushPromises()
    expect(api.post).toHaveBeenCalledWith('/activities/activity/attempts/me/restart', {}, {
      ifMatch: '2', idempotencyKey: expect.any(String)
    })
    expect(wrapper.text()).toContain('第 2 次试标')
    await wrapper.findAll('button').find(button => button.text().includes('第 1 次提交'))!.trigger('click')
    await flushPromises()
    expect(api.get).toHaveBeenCalledWith('/training-snapshots/old')
    expect(wrapper.text()).toContain('本次答案版本 v1')
    await wrapper.findAll('button').find(button => button.text() === '返回当前试标')!.trigger('click')
    await flushPromises()
    expect(wrapper.text()).toContain('保存草稿')
  })

  it('教师刷新汇总失败会显示错误，不产生未处理拒绝', async () => {
    vi.mocked(api.get).mockImplementation(async (path) => path.endsWith('/summary') ? { rows: [] } : path.endsWith('/notes') ? { items: [], page: 1, pageSize: 20, total: 0 } : path.startsWith('/directory') ? [] : path.includes('/guides/') ? { labels: [] } : { ...activity, myRole: 'TEACHER' })
    const wrapper = mount(ActivityView, { global: { stubs: { RouterLink: true } } })
    await flushPromises()
    vi.mocked(api.get).mockRejectedValueOnce(new Error('汇总读取失败'))
    await wrapper.findAll('button').find((b) => b.text() === '刷新汇总')!.trigger('click')
    await flushPromises()
    expect(toastError).toHaveBeenCalledWith('汇总读取失败')
  })

  it('教师通过当前疑难事项追加修订并查看原有说明', async () => {
    const original = {
      id: 'first', issueId: 'first', version: 1, noteKind: 'DIFFICULT_ITEM',
      content: '原有说明', revisedAt: '2026-12-11T08:32:00Z', sourceFeedbackIds: []
    }
    const revised = { ...original, id: 'second', version: 2, content: '补充处理依据' }
    let head = original
    vi.mocked(api.get).mockImplementation(async path => {
      if (path.endsWith('/versions')) return [revised, original]
      if (path.endsWith('/notes')) return { items: [head], page: 1, pageSize: 20, total: 1 }
      if (path.endsWith('/summary')) return { rows: [] }
      if (path.startsWith('/directory')) return []
      if (path.includes('/guides/')) return { labels: [] }
      return { ...activity, myRole: 'TEACHER', state: 'OPEN' }
    })
    vi.mocked(api.post).mockImplementation(async () => {
      head = revised
      return revised
    })
    const wrapper = mount(ActivityView, { global: { stubs: { RouterLink: true } } })
    await flushPromises()
    await wrapper.findAll('button').find(button => button.text() === '修订')!.trigger('click')
    await wrapper.get('[aria-label="教学笔记内容"]').setValue('补充处理依据')
    await wrapper.findAll('button').find(button => button.text() === '保存修订')!.trigger('click')
    await flushPromises()
    expect(api.post).toHaveBeenCalledWith('/activities/activity/notes/first/versions', {
      content: '补充处理依据', sourceFeedbackIds: []
    }, { ifMatch: 1, idempotencyKey: expect.any(String) })
    await wrapper.findAll('button').find(button => button.text() === '查看修订历史')!.trigger('click')
    await flushPromises()
    expect(wrapper.text()).toContain('补充处理依据')
    expect(wrapper.text()).toContain('原有说明')
  })
})

it('试标含未添加参数时禁止提交，取消选择后提交成功但读取失败只重试读取', async () => {
  vi.mocked(window.confirm).mockReturnValue(true)
  const w = mount(AttemptView, { global: { stubs: { RouterLink: true } } })
  await flushPromises()
  const submit = w.findAll('button').find(b => b.text() === '确认提交')!
  const member = w.get('.builder .row.tight button')
  await member.trigger('click')
  await submit.trigger('click')
  expect(api.post).not.toHaveBeenCalled()
  expect(w.text()).toContain('尚未添加')
  await member.trigger('click')
  vi.mocked(api.get).mockRejectedValueOnce(new TypeError('fetch failed'))
  await submit.trigger('click')
  await flushPromises()
  expect(w.text()).toContain('已提交')
  expect(w.text()).toContain('刷新失败')
  await w.get('[role="alert"] button').trigger('click')
  await flushPromises()
  expect(api.post).toHaveBeenCalledTimes(1)
  w.unmount()
})
