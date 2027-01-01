import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount, type VueWrapper } from '@vue/test-utils'
import { api } from '@/api/client'
import { revalidateEvent } from '@/composables/usePageRevalidation'
import AttemptView from './AttemptView.vue'

vi.mock('vue-router', () => ({ useRoute: () => ({ params: { id: 'course' } }) }))
vi.mock('@/api/client', () => ({ api: { get: vi.fn(), put: vi.fn(), post: vi.fn() }, errorMessage: (e: Error) => e.message }))
vi.mock('@/stores/toast', () => ({ toastWarn: vi.fn(), toastError: vi.fn(), toastOk: vi.fn() }))

const segments = ['S1', 'S2', 'S3'].map(key => ({ key, quote: key }))
const activity = { id: 'course', name: '组合练习', state: 'OPEN', myRole: 'LEARNER',
  standardSegVersionId: 'cut', guideVersionId: 'guide', segments }
const guide = { labels: [{ code: 'SF', proposition: true }, { code: 'SM', proposition: true },
  { code: 'IS', proposition: false }], sections: [] }
const draft = { revision: '1', attemptNo: 1, standardSegVersionId: 'cut', submitted: false,
  elements: [{ segmentKey: 'S1', labelCode: 'SF' }, { segmentKey: 'S2', labelCode: 'SM' }],
  relationNodes: [], roots: [], history: [] }
const submitted = { ...draft, revision: '2', snapshotId: 'snap', submitted: true, answerVersion: 2,
  elements: [{ segmentKey: 'S1', labelCode: 'SM' }], history: [{ snapshotId: 'snap', attemptNo: 1, answerVersion: 2 }] }
let view: VueWrapper

function button(text: string) { return view.findAll('button').find(node => node.text() === text)! }
function progress() { return view.get('.attempt-progress-note').text() }
async function render(attempt: object = draft) {
  vi.mocked(api.get).mockImplementation(async path => structuredClone(
    path.endsWith('/attempts/me') ? attempt : path.startsWith('/guides/') ? guide : path.endsWith('/feedback') ? [] : activity))
  view = mount(AttemptView, { global: { stubs: { RouterLink: true } } })
  await flushPromises()
}
async function addRelation(kind: string, ...keys: string[]) {
  await view.get('.kind-' + kind).trigger('click')
  for (const key of keys) await view.get('[aria-label="选择关系参数 ' + key + '"]').trigger('click')
  await button('添加关系').trigger('click')
}
async function revalidate() {
  window.dispatchEvent(new Event(revalidateEvent))
  await flushPromises()
}
beforeEach(() => {
  vi.resetAllMocks()
  vi.spyOn(window, 'confirm').mockReturnValue(true)
})
afterEach(() => { view.unmount(); vi.restoreAllMocks() })

describe('试标进度和跨窗口回读', () => {
  it('仅统计当前固定片段的有效标签，并按规范关系去重，排除越界、缺项、重复参数和子关系', async () => {
    const relation = (id: string, kind: string, ...keys: string[]) => ({ id, kind, args: keys.map(segmentKey => ({ segmentKey })) })
    const nodes = [relation('a', ' j ', 'S2', 'S1'), relation('b', 'J', 'S1', 'S2'),
      relation('c', 'S', 'S1', 'S3'), relation('d', 'A', 'S1', 'unknown'), relation('e', 'M', 'S1'),
      relation('f', 'I', 'S1', 'S1'), relation('g', 'X', 'S1', 'S2'),
      { id: 'h', kind: 'S', args: [{ relationId: 'a' }, { segmentKey: 'S2' }] }]
    await render({ ...draft, elements: [...draft.elements, draft.elements[0], { segmentKey: 'S3', labelCode: 'OLD' },
      { segmentKey: 'other', labelCode: 'SM' }], relationNodes: nodes, roots: nodes.map(node => node.id) })
    expect(progress()).toContain('要素 2 / 3')
    expect(progress()).toContain('尚缺 1 段')
    expect(progress()).toContain('关系 1 条')
    expect(view.text()).toContain('已标注 2 / 3 段')
  })

  it('组合倒序不能重复添加，改成非命题即时扣除关系进度，恢复后无需重建', async () => {
    await render()
    await addRelation('J', 'S2', 'S1')
    await addRelation('J', 'S1', 'S2')
    expect(view.findAll('.rel-row')).toHaveLength(1)
    expect(progress()).toContain('关系 1 条')
    const first = view.get('[aria-label="S1 要素类型"]')
    await first.setValue('IS')
    expect(progress()).toContain('要素 2 / 3')
    expect(progress()).toContain('关系 0 条')
    expect(view.findAll('.rel-row')).toHaveLength(1)
    await first.setValue('SF')
    expect(progress()).toContain('关系 1 条')
  })

  it('支持关系保留方向，未标注片段不能建立关系', async () => {
    await render()
    await addRelation('S', 'S1', 'S2')
    await addRelation('S', 'S2', 'S1')
    await addRelation('A', 'S1', 'S3')
    expect(progress()).toContain('关系 2 条')
    expect(view.findAll('.rel-row')).toHaveLength(2)
    expect(view.text()).toContain('有尚未添加的关系')
  })

  it('教师发布答案不泄露标准或重置编辑，其他窗口提交则保留本地内容并禁写', async () => {
    await render()
    const first = view.get('[aria-label="S1 要素类型"]')
    await first.setValue('IS')
    vi.mocked(api.get).mockResolvedValueOnce({ ...activity, revision: 2, answerPublished: true })
    await revalidate()
    expect(button('保存草稿').attributes('disabled')).toBeUndefined()
    expect(api.get).not.toHaveBeenCalledWith(expect.stringMatching(/answer-keys|feedback/))
    vi.mocked(api.get).mockResolvedValueOnce(activity).mockResolvedValueOnce(submitted)
    await revalidate()
    expect(view.text()).toContain('试标记录已更新')
    expect((first.element as HTMLSelectElement).value).toBe('IS')
    expect(button('保存草稿').attributes('disabled')).toBeDefined()
    expect(button('确认提交').attributes('disabled')).toBeDefined()
  })

  it('提交异常后取回已提交快照时，作答、进度及历史都来自服务端记录', async () => {
    await render()
    vi.mocked(api.post).mockRejectedValueOnce(new Error('响应丢失'))
    vi.mocked(api.get).mockResolvedValueOnce(submitted)
    await button('确认提交').trigger('click')
    await flushPromises()
    expect(view.text()).toContain('本次答案版本 v2')
    expect(view.text()).toContain('已标注 1 / 3 段')
    expect(view.text()).toContain('第 1 次提交')
    expect((view.get('[aria-label="S1 要素类型"]').element as HTMLSelectElement).value).toBe('SM')
    expect(api.post).toHaveBeenCalledTimes(1)
  })

  it('提交与首次查询同时失联，切回页面核实到已提交后直接恢复反馈，无需再发提交', async () => {
    await render()
    vi.mocked(api.post).mockRejectedValueOnce(new Error('响应丢失'))
    vi.mocked(api.get).mockRejectedValueOnce(new Error('离线'))
    await button('确认提交').trigger('click')
    await flushPromises()
    expect(view.text()).toContain('提交结果待确认')
    vi.mocked(api.get).mockResolvedValueOnce(activity).mockResolvedValueOnce(submitted)
    await revalidate()
    expect(view.text()).toContain('本次答案版本 v2')
    expect(view.text()).not.toContain('提交结果待确认')
    expect(api.get).toHaveBeenCalledWith('/training-snapshots/snap/feedback')
    expect(api.post).toHaveBeenCalledTimes(1)
  })
})
