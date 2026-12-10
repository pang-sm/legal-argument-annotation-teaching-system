import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import AdjudicationView from './AdjudicationView.vue'
import { api } from '@/api/client'

vi.mock('vue-router', () => ({ useRoute: () => ({ params: { id: 'task-adj' } }) }))
vi.mock('@/api/client', () => ({ api: { get: vi.fn(), post: vi.fn() }, errorMessage: (e: Error) => e.message }))
vi.mock('@/stores/toast', () => ({ toastError: vi.fn(), toastOk: vi.fn(), toastWarn: vi.fn() }))

const task = {
  id: 'task-adj',
  kind: 'FORMAL',
  name: '租赁合同裁定任务',
  guideVersionId: 'g1',
  guideVersionCode: 'v1.2',
  revision: 3,
  unifiedConfirmed: true,
  activeSegId: 'seg-v1',
  currentFinalId: null
}

const segments = [
  { segmentId: 's1', ordinal: 1, startCp: 0, endCp: 6, quote: '甲乙签订合同。' },
  { segmentId: 's2', ordinal: 2, startCp: 6, endCp: 12, quote: '乙方逾期付款。' }
]

const draft = {
  segVersionId: 'seg-v1',
  guideVersionId: 'g1',
  revision: 2,
  graphConfirmed: true,
  elements: [{ segmentId: 's1', labelCode: 'SF' }],
  relationNodes: [],
  roots: [],
  expressions: [],
  graph: null,
  warnings: [],
  elementSources: { s1: 'dec-1' },
  decisions: [
    {
      id: 'dec-1',
      targetKind: 'ELEMENT',
      targetKey: 's1',
      action: 'ADOPT',
      sourceSnapshotId: 'snap-a-123456',
      reason: '采纳标注员 A',
      decidedBy: 'adj-1',
      createdAt: '2026-12-09T10:00:00Z'
    }
  ],
  submissions: [
    {
      snapshotId: 'snap-a-123456',
      ownerId: 'u1',
      ownerName: '标注员 A',
      submittedAt: '2026-12-09T09:00:00Z',
      contentHash: 'h1',
      labels: { s1: 'SF', s2: 'SF' },
      expressions: [],
      rootNodeIds: [],
      valid: true
    },
    {
      snapshotId: 'snap-b-654321',
      ownerId: 'u2',
      ownerName: '标注员 B',
      submittedAt: '2026-12-09T09:10:00Z',
      contentHash: 'h2',
      labels: { s1: 'SF', s2: 'SM' },
      expressions: [],
      rootNodeIds: [],
      valid: true
    }
  ],
  pendingReviews: 1,
  validity: 'VALID',
  taskRevision: 3
}

const comparison = {
  segVersionId: 'seg-v1',
  submissions: [],
  differences: [
    {
      snapshotA: 'snap-a-123456',
      snapshotB: 'snap-b-654321',
      report: {
        sameSegmentation: true,
        boundaryDiffs: [],
        elementDiffs: [{ segmentId: 's2', labelA: 'SF', labelB: 'SM', kind: 'DIFFERENT' }],
        relationDiffs: [{ kind: 'DIRECTION', expressionA: 'S(P1,P2)', expressionB: 'S(P2,P1)', detail: '支持方向相反' }],
        totalDifferences: 2
      }
    }
  ]
}

const reviews = [
  {
    id: 'rev-1',
    taskId: 'task-adj',
    objectRef: '{}',
    question: 'P2 属于事实还是规范评价？',
    state: 'PENDING',
    recordedBy: 'adj-1',
    createdAt: '2026-12-09T10:05:00Z'
  }
]

beforeEach(() => {
  vi.clearAllMocks()
  vi.mocked(api.get).mockImplementation(async (path) => {
    if (path.endsWith('/unified-segments')) return structuredClone(segments)
    if (path.endsWith('/adjudication-draft')) return structuredClone(draft)
    if (path.endsWith('/review-issues')) return structuredClone(reviews)
    if (path.endsWith('/segmentation-comparison')) return { reasonText: segments.map(s => s.quote).join(''), proposals: [] }
    if (path.endsWith('/metric-definitions')) return []
    if (path.includes('/guides/')) return { labels: [{ code: 'SF' }, { code: 'SM' }] }
    return structuredClone(task)
  })
  vi.mocked(api.post).mockImplementation(async (path) => {
    if (path.endsWith('/comparisons')) return structuredClone(comparison)
    return {}
  })
})

describe('裁定工作台交互与历史留痕', () => {
  it('清晰标示分歧片段、区分裁定者重标并展示裁定历史', async () => {
    const wrapper = mount(AdjudicationView, { global: { stubs: { RouterLink: true } } })
    await flushPromises()

    expect(wrapper.findAll('tr.row-diff')).toHaveLength(1)
    expect(wrapper.find('select.relabel-select').text()).toContain('裁定者重标')
    expect(wrapper.text()).toContain('裁定历史与依据留痕')
    expect(wrapper.text()).toContain('采纳标注员 A')

    const filterBtn = wrapper.findAll('button').find((b) => b.text().includes('仅看分歧片段'))!
    await filterBtn.trigger('click')
    expect(wrapper.findAll('tbody tr').length).toBeGreaterThanOrEqual(1)
  })

  it('待专家复核状态阻断最终确认按钮并展示明确提示', async () => {
    const wrapper = mount(AdjudicationView, { global: { stubs: { RouterLink: true } } })
    await flushPromises()

    expect(wrapper.text()).toContain('待专家复核')
    const graphTab = wrapper.findAll('button').find((b) => b.text().includes('图示与最终确认'))!
    await graphTab.trigger('click')

    const finalizeBtn = wrapper.findAll('button').find((b) => b.text() === '最终确认并生成结果')!
    expect(finalizeBtn.attributes('disabled')).toBeDefined()
    expect(wrapper.text()).toContain('阻断最终确认')
  })
})
