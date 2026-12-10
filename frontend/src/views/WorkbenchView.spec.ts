import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount, type VueWrapper } from '@vue/test-utils'
import WorkbenchView from './WorkbenchView.vue'
import { api } from '@/api/client'
import { toastWarn } from '@/stores/toast'

vi.mock('vue-router', () => ({ useRoute: () => ({ params: { id: 'task-1' } }), useRouter: () => ({}) }))
vi.mock('@/api/client', () => ({ api: { get: vi.fn(), put: vi.fn(), post: vi.fn() }, errorMessage: (e: Error) => e.message }))
vi.mock('@/stores/toast', () => ({ toastError: vi.fn(), toastOk: vi.fn(), toastWarn: vi.fn() }))

const task = { id: 'task-1', kind: 'FORMAL', name: '测试任务', guideVersionId: 'guide', unifiedConfirmed: true, canAnnotate: true }
const proposal = { revision: 1, state: 'DRAFT', reasonText: '甲𠀀，乙。', reasonLengthCp: 5, spans: [{ startCp: 0, endCp: 3 }, { startCp: 3, endCp: 5 }] }
const draft = { revision: 1, segVersionId: 'seg', segments: [{ segmentId: 's1', ordinal: 1, quote: '甲𠀀，', startCp: 0, endCp: 3 }], elements: [], relationNodes: [], roots: [], expressions: [], graph: null, warnings: [], staleSegmentation: false, validity: 'VALID' }
const ruleSet = { labels: [{ code: 'SF', proposition: true, definition: '个别事实' }, { code: 'SM-C', proposition: true, definition: '合同及合同解释' }] }

function button(wrapper: VueWrapper, text: string) {
  const found = wrapper.findAll('button').find((item) => item.text() === text)
  if (!found) throw new Error(`缺少按钮 ${text}`)
  return found
}
async function render() {
  const wrapper = mount(WorkbenchView, { global: { stubs: { RouterLink: true } } })
  await flushPromises()
  return wrapper
}

beforeEach(() => {
  vi.clearAllMocks()
  vi.mocked(api.get).mockImplementation(async (path) => structuredClone(path.endsWith('/drafts/me') ? draft : path.includes('segmentation-proposals') ? proposal : path.includes('/guides/') ? ruleSet : task))
  vi.mocked(api.put).mockImplementation(async (path) => structuredClone(path.endsWith('/drafts/me') ? { ...draft, revision: 2 } : { ...proposal, revision: 2 }))
  vi.mocked(api.post).mockResolvedValue({})
})

describe('工作台阶段隔离', () => {
  it('指南中的 SM-C 可以用于正式要素标注', async () => {
    const wrapper = await render()
    await button(wrapper, '② 要素类型').trigger('click')
    expect(wrapper.findAll('.tag-btn').map((item) => item.text()).join(' ')).toContain('SM-C')
  })

  it('保存切割不能清除尚未保存的要素修改或允许提交旧草稿', async () => {
    const wrapper = await render()
    await button(wrapper, '② 要素类型').trigger('click')
    await wrapper.find('.tag-btn').trigger('click')
    await button(wrapper, '① 文本切割').trigger('click')
    await button(wrapper, '保存切割').trigger('click')
    await flushPromises()
    await button(wrapper, '② 要素类型').trigger('click')
    await button(wrapper, '提交独立结果').trigger('click')
    expect(toastWarn).toHaveBeenCalledWith('请先保存草稿')
    expect(api.post).not.toHaveBeenCalled()
    expect(wrapper.find('.tag-btn.on').text()).toContain('SF')
  })

  it('保存草稿不能清除尚未保存的切割修改或允许提交旧提案', async () => {
    const wrapper = await render()
    await button(wrapper, '恢复为整段').trigger('click')
    await button(wrapper, '② 要素类型').trigger('click')
    await button(wrapper, '保存草稿').trigger('click')
    await flushPromises()
    await button(wrapper, '① 文本切割').trigger('click')
    await button(wrapper, '提交切割提案').trigger('click')
    expect(toastWarn).toHaveBeenCalledWith('请先保存切割提案')
    expect(api.post).not.toHaveBeenCalled()
    expect(wrapper.findAll('.wb-mid .seg-item')).toHaveLength(1)
  })

  it('切割阶段左栏显示个人提案，并排除含扩展字符的末尾标点候选', async () => {
    const wrapper = await render()
    expect(wrapper.find('.wb-left').text()).toContain('我的切割提案')
    await button(wrapper, '恢复为整段').trigger('click')
    await wrapper.find('.wb-mid .seg-item').trigger('click')
    await button(wrapper, '在此段拆分').trigger('click')
    const candidates = wrapper.findAll('.split-opt')
    expect(candidates).toHaveLength(1)
    expect(candidates[0].text()).toContain('甲𠀀，｜乙。')
    await candidates[0].trigger('click')
    await button(wrapper, '保存切割').trigger('click')
    expect(api.put).toHaveBeenCalledWith('/tasks/task-1/segmentation-proposals/me', { spans: [{ startCp: 0, endCp: 3 }, { startCp: 3, endCp: 5 }] }, 1)
  })

  it('已提交的不可修改提案不显示仍可保存的操作', async () => {
    vi.mocked(api.get).mockImplementation(async (path) => structuredClone(path.endsWith('/drafts/me') ? draft : path.includes('segmentation-proposals') ? { ...proposal, state: 'SUBMITTED' } : path.includes('/guides/') ? ruleSet : task))
    const wrapper = await render()
    expect(button(wrapper, '保存切割').attributes('disabled')).toBeDefined()
    expect(button(wrapper, '恢复为整段').attributes('disabled')).toBeDefined()
  })

  it('切割失效后可显式确认建立当前版本空白草稿，保留历史提交', async () => {
    vi.spyOn(window, 'confirm').mockReturnValue(true)
    vi.mocked(api.get).mockImplementation(async (path) => structuredClone(path.endsWith('/drafts/me') ? { ...draft, staleSegmentation: true, activeSegVersionId: 'seg-new', guideVersionId: 'guide' } : path.includes('segmentation-proposals') ? proposal : path.includes('/guides/') ? ruleSet : task))
    const wrapper = await render()
    await button(wrapper, '基于当前切割建立空白草稿').trigger('click')
    await flushPromises()
    expect(api.put).toHaveBeenCalledWith('/tasks/task-1/drafts/me', { segVersionId: 'seg-new', guideVersionId: 'guide', elements: [], relationNodes: [], roots: [] }, 1)
    expect(wrapper.text()).not.toContain('当前草稿基于旧切割版本')
  })
})
