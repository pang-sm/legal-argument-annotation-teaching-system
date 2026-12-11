import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { defineComponent } from 'vue'
import { flushPromises, mount, type VueWrapper } from '@vue/test-utils'
import { createMemoryHistory, createRouter, RouterView } from 'vue-router'
import WorkbenchView from './WorkbenchView.vue'
import AttemptView from './AttemptView.vue'
import ActivityView from './ActivityView.vue'
import DemoLearnView from './DemoLearnView.vue'
import ResultView from './ResultView.vue'
import { api } from '@/api/client'
import { session } from '@/stores/session'

vi.mock('@/api/client', () => ({ api: { get: vi.fn(), put: vi.fn(), post: vi.fn() }, setCsrfToken: vi.fn(), errorMessage: (e: Error) => e.message }))
vi.mock('@/stores/toast', () => ({ toastError: vi.fn(), toastOk: vi.fn(), toastWarn: vi.fn() }))
const task = { id: 'one', kind: 'FORMAL', name: '任务', guideVersionId: 'guide', unifiedConfirmed: true, canAnnotate: true }
const proposal = { revision: 1, state: 'DRAFT', reasonText: '甲，乙。', reasonLengthCp: 4, spans: [{ startCp: 0, endCp: 2 }, { startCp: 2, endCp: 4 }] }
const draft = { revision: 1, segments: [{ segmentId: 's1', ordinal: 1, quote: '甲，', startCp: 0, endCp: 2 }], elements: [], relationNodes: [], roots: [], expressions: [], warnings: [], validity: 'VALID' }
const activity = { id: 'one', name: '活动', guideVersionId: 'guide', segments: [{ key: 'S1', quote: '甲' }, { key: 'S2', quote: '乙' }], members: [] }
const attempt = { standardSegVersionId: 'cut', revision: '1', submitted: false, elements: [], relationNodes: [], roots: [] }
const wrappers: VueWrapper[] = []
function button(wrapper: VueWrapper, text: string) { return wrapper.findAll('button').find(b => b.text() === text)! }
async function render(component: any, path = '/edit/one') {
  const router = createRouter({ history: createMemoryHistory(), routes: [{ path: '/edit/:id', component }, { path: '/:pathMatch(.*)*', component: { template: '<p>已离开</p>' } }] })
  await router.push(path)
  await router.isReady()
  const wrapper = mount(defineComponent({ components: { RouterView }, template: '<RouterView />' }), { global: { plugins: [router] } })
  wrappers.push(wrapper)
  await flushPromises()
  return { wrapper, router }
}
beforeEach(() => {
  vi.clearAllMocks()
  vi.spyOn(window, 'confirm').mockReturnValue(false)
  vi.mocked(api.get).mockImplementation(async path => structuredClone(path.includes('/guides/') ? { labels: [{ code: 'SF', proposition: true, definition: '事实' }], sections: [] } : path.includes('segmentation-proposals') ? proposal : path.endsWith('/drafts/me') ? draft : path.endsWith('/attempts/me') ? attempt : path.startsWith('/activities/') ? activity : path === '/demo-samples' ? [] : task))
})
afterEach(() => { wrappers.splice(0).forEach(w => w.unmount()); vi.restoreAllMocks(); session.user = null })

describe('未保存编辑离开保护（真实 router）', () => {
  it('工作台取消离开保留切割、要素、关系构建和阶段，确认后才离开', async () => {
    const { wrapper, router } = await render(WorkbenchView)
    await button(wrapper, '恢复为整段').trigger('click')
    await button(wrapper, '② 要素类型').trigger('click')
    await wrapper.find('.tag-btn').trigger('click')
    await button(wrapper, '③ 关系标注').trigger('click')
    await wrapper.find('select[aria-label="添加命题片段参数"]').setValue('s1')
    const before = wrapper.html()
    await router.push('/edit/two')
    expect(router.currentRoute.value.path).toBe('/edit/one')
    await router.push('/away')
    expect(router.currentRoute.value.path).toBe('/edit/one')
    expect(wrapper.html()).toBe(before)
    expect(api.put).not.toHaveBeenCalled()
    const event = new Event('beforeunload', { cancelable: true })
    window.dispatchEvent(event)
    expect(event.defaultPrevented).toBe(true)
    vi.mocked(window.confirm).mockReturnValue(true)
    await router.push('/away')
    expect(router.currentRoute.value.path).toBe('/away')
    const clean = new Event('beforeunload', { cancelable: true })
    window.dispatchEvent(clean)
    expect(clean.defaultPrevented).toBe(false)
  })
  it('试标标签与未添加的关系成员都受保护，取消不重置编辑', async () => {
    const { wrapper, router } = await render(AttemptView)
    await wrapper.find('.builder .row.tight button').trigger('click')
    const before = wrapper.html()
    await router.push('/away')
    expect(router.currentRoute.value.path).toBe('/edit/one')
    expect(wrapper.html()).toBe(before)
    const event = new Event('beforeunload', { cancelable: true })
    window.dispatchEvent(event)
    expect(event.defaultPrevented).toBe(true)
  })
  it('保存成功后无新编辑可离开，保存失败仍受保护', async () => {
    const { wrapper, router } = await render(AttemptView)
    await wrapper.find('select').setValue('SF')
    vi.mocked(api.put).mockRejectedValueOnce(new Error('保存失败'))
    await button(wrapper, '保存草稿').trigger('click')
    await flushPromises()
    await router.push('/away')
    expect(router.currentRoute.value.path).toBe('/edit/one')
    vi.mocked(api.put).mockResolvedValueOnce({ ...attempt, revision: '2' })
    await button(wrapper, '保存草稿').trigger('click')
    await flushPromises()
    expect(api.put).toHaveBeenLastCalledWith('/activities/one/attempts/me', expect.objectContaining({ segVersionId: 'cut' }), 1)
    vi.mocked(window.confirm).mockClear()
    await router.push('/away')
    expect(router.currentRoute.value.path).toBe('/away')
    expect(window.confirm).not.toHaveBeenCalled()
  })
  it('试标提交响应丢失且状态查询失败时冻结原修订，重试重放同一操作键', async () => {
    const { wrapper } = await render(AttemptView)
    vi.mocked(window.confirm).mockReturnValue(true)
    vi.mocked(api.post).mockRejectedValueOnce(new Error('连接中断')).mockResolvedValueOnce({})
    vi.mocked(api.get).mockRejectedValueOnce(new Error('状态查询失败'))
    await button(wrapper, '确认提交').trigger('click')
    await flushPromises()
    const first = vi.mocked(api.post).mock.calls[0]
    expect(first).toEqual(['/activities/one/attempts/submit', { segVersionId: 'cut' }, { ifMatch: 1, idempotencyKey: expect.any(String) }])
    expect(wrapper.text()).toContain('提交结果待确认')
    expect(button(wrapper, '保存草稿').attributes('disabled')).toBeDefined()
    expect(wrapper.find('select').attributes('disabled')).toBeDefined()
    await button(wrapper, '确认提交').trigger('click')
    await flushPromises()
    expect(vi.mocked(api.post).mock.calls[1]).toEqual(first)
    expect(api.put).not.toHaveBeenCalled()
  })
  it('提交响应丢失后读取到已提交状态会恢复提交结果，不重复创建提交', async () => {
    const { wrapper } = await render(AttemptView)
    vi.mocked(window.confirm).mockReturnValue(true)
    vi.mocked(api.post).mockRejectedValueOnce(new Error('响应丢失'))
    vi.mocked(api.get).mockResolvedValueOnce({ ...attempt, submitted: true, revision: '2' })
    await button(wrapper, '确认提交').trigger('click')
    await flushPromises()
    expect(wrapper.text()).toContain('已提交。评价')
    expect(wrapper.findAll('button').some(b => b.text() === '确认提交')).toBe(false)
  })
  it('明确的422拒绝允许修正保存，即使状态查询失败也不把拒绝误作永久未知', async () => {
    const { wrapper } = await render(AttemptView)
    vi.mocked(window.confirm).mockReturnValue(true)
    vi.mocked(api.post).mockRejectedValueOnce(Object.assign(new Error('内容校验失败'), { status: 422 }))
    vi.mocked(api.get).mockRejectedValueOnce(new Error('状态读取失败'))
    await button(wrapper, '确认提交').trigger('click')
    await flushPromises()
    expect(wrapper.find('[role="alert"]').text()).toContain('内容校验失败')
    expect(button(wrapper, '保存草稿').attributes('disabled')).toBeUndefined()
    expect(wrapper.find('select').attributes('disabled')).toBeUndefined()
  })
  it('未知提交重试遭403且查询仍失败时不能解锁编辑，继续保留原操作键', async () => {
    const { wrapper } = await render(AttemptView)
    vi.mocked(window.confirm).mockReturnValue(true)
    vi.mocked(api.post)
      .mockRejectedValueOnce(new Error('首次响应丢失'))
      .mockRejectedValueOnce(Object.assign(new Error('权限已失效'), { status: 403 }))
      .mockRejectedValueOnce(new Error('再次响应丢失'))
    vi.mocked(api.get).mockRejectedValue(new Error('状态查询失败'))
    await button(wrapper, '确认提交').trigger('click')
    await flushPromises()
    const first = vi.mocked(api.post).mock.calls[0]
    expect(first).toEqual(['/activities/one/attempts/submit', { segVersionId: 'cut' }, { ifMatch: 1, idempotencyKey: expect.any(String) }])
    await button(wrapper, '确认提交').trigger('click')
    await flushPromises()
    expect(wrapper.text()).toContain('提交结果待确认')
    expect(button(wrapper, '保存草稿').attributes('disabled')).toBeDefined()
    expect(wrapper.find('select').attributes('disabled')).toBeDefined()
    await button(wrapper, '确认提交').trigger('click')
    await flushPromises()
    expect(vi.mocked(api.post).mock.calls).toEqual([first, first, first])
    expect(api.put).not.toHaveBeenCalled()
  })
})

describe('DEMO 教学入口', () => {
  it.each(['TEACHER', 'STUDENT', 'ANNOTATOR'])('无示范案例时 %s 仍能进入教学活动', async role => {
    session.user = { roles: [role] } as any
    const { wrapper } = await render(DemoLearnView)
    expect(wrapper.find('a[href="/activities"]').exists()).toBe(true)
  })
  it('无教学角色显示申请说明，不能显示受限入口', async () => {
    session.user = { roles: ['ADMIN'] } as any
    const { wrapper } = await render(DemoLearnView)
    expect(wrapper.find('a[href="/activities"]').exists()).toBe(false)
    expect(wrapper.text()).toContain('申请学生或标注员角色')
    expect(wrapper.find('a[href="/"]').exists()).toBe(true)
  })
})

describe('教学详情加载失败', () => {
  it('已存在的答案版本加载失败不能误显示为尚未发布', async () => {
    vi.mocked(api.get).mockImplementation(async path => {
      if (path.endsWith('/answer-keys/current')) throw new Error('答案读取失败')
      return path.endsWith('/summary') ? { rows: [] } : path.endsWith('/notes') ? { items: [], page: 1, pageSize: 20, total: 0 } : path.startsWith('/directory') ? [] : path.includes('/guides/') ? { labels: [] } : { ...activity, myRole: 'TEACHER', answerKeyId: 'key' }
    })
    const { wrapper } = await render(ActivityView)
    expect(wrapper.find('[role="alert"]').text()).toContain('答案读取失败')
    expect(wrapper.text()).not.toContain('尚未发布')
  })
  it('教师刷新汇总失败保留旧汇总并持久标记上次数据', async () => {
    vi.mocked(api.get).mockImplementation(async path => path.endsWith('/summary') ? { rows: [{ learnerId: 's', displayName: '学生甲' }] } : path.endsWith('/notes') ? { items: [], page: 1, pageSize: 20, total: 0 } : path.startsWith('/directory') ? [] : path.includes('/guides/') ? { labels: [] } : { ...activity, myRole: 'TEACHER' })
    const { wrapper } = await render(ActivityView)
    vi.mocked(api.get).mockRejectedValueOnce(new Error('汇总读取失败'))
    await button(wrapper, '刷新汇总').trigger('click')
    await flushPromises()
    expect(wrapper.find('[role="alert"]').text()).toContain('上次成功加载')
    expect(wrapper.text()).toContain('学生甲')
  })
})

describe('导出记录刷新失败', () => {
  it('导出生成后记录读取失败持久显示重试，保留并标明旧记录', async () => {
    vi.spyOn(window, 'open').mockReturnValue(null)
    vi.mocked(api.get).mockImplementation(async path => path.endsWith('/snapshots') ? [{ snapshotId: 'snapshot', sourceKind: 'FINAL', valid: true, contentHash: 'hash' }] : path.includes('/results/') ? { valid: true, result: {}, graph: null, warnings: [] } : path.includes('/exports?page=') ? { page: 1, total: 1, items: [{ id: 'export', format: 'JSON', state: 'SUCCEEDED', snapshotId: 'snapshot' }] } : task)
    vi.mocked(api.post).mockResolvedValue({ fileId: 'file' })
    const { wrapper } = await render(ResultView)
    vi.mocked(api.get).mockRejectedValueOnce(new Error('导出记录刷新失败'))
    await button(wrapper, '导出 JSON').trigger('click')
    await flushPromises()
    expect(wrapper.find('[role="alert"]').text()).toContain('导出记录刷新失败')
    expect(wrapper.find('[role="alert"]').text()).toContain('上次成功加载')
    expect(wrapper.text()).toContain('SUCCEEDED')
  })
})
