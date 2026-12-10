import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import WorkbenchView from './WorkbenchView.vue'
import { api } from '@/api/client'

vi.mock('vue-router', () => ({ useRoute: () => ({ params: { id: 'task-ui' } }), useRouter: () => ({}) }))
vi.mock('@/api/client', () => ({ api: { get: vi.fn(), put: vi.fn(), post: vi.fn() }, errorMessage: (e: Error) => e.message }))
vi.mock('@/stores/toast', () => ({ toastError: vi.fn(), toastOk: vi.fn(), toastWarn: vi.fn() }))

const task = {
  id: 'task-ui',
  kind: 'FORMAL',
  name: '买卖合同纠纷',
  documentType: 'ORDINARY',
  guideVersionId: 'g1',
  guideVersionCode: 'v1.2',
  myRole: 'ANNOTATOR',
  unifiedConfirmed: true,
  canAnnotate: true
}
const proposal = { revision: 1, state: 'SUBMITTED', reasonText: '甲乙订立合同。乙方未付款。', reasonLengthCp: 13, spans: [{ startCp: 0, endCp: 7 }, { startCp: 7, endCp: 13 }] }
const draft = {
  revision: 2,
  segVersionId: 'seg-1',
  segments: [
    { segmentId: 's1', ordinal: 1, quote: '甲乙订立合同。', startCp: 0, endCp: 7 },
    { segmentId: 's2', ordinal: 2, quote: '乙方未付款。', startCp: 7, endCp: 13 }
  ],
  elements: [{ segmentId: 's1', labelCode: 'SF' }],
  relationNodes: [],
  roots: [],
  expressions: [],
  graph: null,
  warnings: [],
  staleSegmentation: false,
  validity: 'VALID'
}
const ruleSet = {
  labels: [
    { code: 'SF', proposition: true, sectionKey: '§4.1', definition: '个别事实判断' },
    { code: 'SM', proposition: true, sectionKey: '§4.2', definition: '个别规范判断' }
  ]
}

beforeEach(() => {
  vi.clearAllMocks()
  vi.mocked(api.get).mockImplementation(async (path) =>
    structuredClone(
      path.endsWith('/drafts/me')
        ? draft
        : path.includes('segmentation-proposals')
          ? proposal
          : path.includes('/guides/')
            ? ruleSet
            : task
    )
  )
})

describe('工作台导航与辅助交互', () => {
  it('支持仅看未标注片段筛选与上下片段快速切换，并实时反映未保存状态', async () => {
    const wrapper = mount(WorkbenchView, { global: { stubs: { RouterLink: true } } })
    await flushPromises()

    await wrapper.findAll('button').find((b) => b.text() === '② 要素类型')!.trigger('click')
    expect(wrapper.findAll('.wb-left .seg-item')).toHaveLength(2)

    await wrapper.findAll('button').find((b) => b.text() === '仅未标注')!.trigger('click')
    expect(wrapper.findAll('.wb-left .seg-item')).toHaveLength(1)
    expect(wrapper.find('.wb-left .seg-item').text()).toContain('P2')

    await wrapper.findAll('button').find((b) => b.text() === '下一片段')!.trigger('click')
    expect(wrapper.find('.wb-mid .info-box').text()).toContain('P2')

    await wrapper.find('.tag-btn').trigger('click')
    expect(wrapper.find('.wb-toolbar').text()).toContain('标注草稿有未保存修改')
  })
})
