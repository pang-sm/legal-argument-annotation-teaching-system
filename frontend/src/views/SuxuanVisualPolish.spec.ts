import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount, type VueWrapper } from '@vue/test-utils'
import HomeView from './HomeView.vue'
import DocumentsView from './DocumentsView.vue'
import AdjudicationView from './AdjudicationView.vue'
import AttemptView from './AttemptView.vue'
import { api } from '@/api/client'
import { session } from '@/stores/session'

vi.mock('vue-router', () => ({
  useRoute: () => ({ params: { id: 'task-1' } }),
  useRouter: () => ({ push: vi.fn() })
}))
vi.mock('@/api/client', () => ({
  api: { get: vi.fn(), post: vi.fn(), put: vi.fn(), form: vi.fn() },
  errorMessage: (e: Error) => e.message
}))
vi.mock('@/stores/toast', () => ({ toastError: vi.fn(), toastOk: vi.fn(), toastWarn: vi.fn() }))

const wrappers: VueWrapper[] = []
afterEach(() => {
  wrappers.splice(0).forEach((w) => w.unmount())
  session.user = null
  vi.clearAllMocks()
})

describe('素宣研读局部视觉精简回归', () => {
  beforeEach(() => {
    vi.clearAllMocks()
  })

  it('首页对已有角色用户默认收纳角色申请，且去除重复业务入口卡片墙', async () => {
    session.user = {
      userId: 'u-creator',
      loginName: 'creator',
      displayName: '任务创建者',
      csrfToken: '',
      roles: ['CREATOR']
    }
    vi.mocked(api.get).mockImplementation(async path => path === '/tasks' ? { items: [] } : [])
    const w = mount(HomeView, {
      global: { stubs: { RouterLink: { props: ['to'], template: '<a :href="to"><slot /></a>' } } }
    })
    wrappers.push(w)
    await flushPromises()

    expect(w.find('.role-request').attributes('open')).toBeUndefined()
    expect(w.find('.directory-grid').exists()).toBe(false)
    expect(w.find('.home-aside').exists()).toBe(false)

    // 普通无角色用户自动展开角色申请
    session.user = { userId: 'u-new', loginName: 'newuser', displayName: '新用户', csrfToken: '', roles: [] }
    const wNew = mount(HomeView, {
      global: { stubs: { RouterLink: { props: ['to'], template: '<a :href="to"><slot /></a>' } } }
    })
    wrappers.push(wNew)
    await flushPromises()
    expect(wNew.find('.role-request').attributes('open')).toBeDefined()
  })

  it('文书导入页按实际阶段展开，未开始阶段不渲染空白占位区', async () => {
    vi.mocked(api.get).mockImplementation(async (path) =>
      path === '/guides?state=ACTIVE' ? { items: [] } : path === '/documents/mine' ? { items: [] } : []
    )
    vi.mocked(api.form).mockResolvedValue({
      documentId: 'doc-1',
      revisionId: 'rev-1',
      title: '测试文书',
      frozenText: '本院认为，被告构成违约。',
      textLengthCp: 12,
      candidateStartCp: 0,
      candidateEndCp: 12,
      warnings: [],
      answerPublic: false,
      parseNote: '纯文本导入',
      candidateBasis: '全文'
    })

    const w = mount(DocumentsView, { global: { stubs: { RouterLink: true } } })
    wrappers.push(w)
    await flushPromises()

    // 初始仅展开第 1 步，第 2、3 步折叠为单行待开始条
    expect(w.findAll('.doc-stage-card.stage-pending')).toHaveLength(2)
    expect(w.find('.reason-preview').exists()).toBe(false)

    await w.get('textarea').setValue('本院认为，被告构成违约。')
    await w.findAll('button').find((b) => b.text() === '导入并识别范围')!.trigger('click')
    await flushPromises()

    // 导入后第 1 步收起为摘要，第 2 步展开，第 3 步仍为单行待开始条
    expect(w.findAll('.doc-stage-card.stage-compact')).toHaveLength(1)
    expect(w.findAll('.doc-stage-card.stage-pending')).toHaveLength(1)
    expect(w.find('.reason-preview').text()).toBe('本院认为，被告构成违约。')
  })

  it('关系裁定突出中文关系含义与原文证据，最终确认呈现简洁核验清单', async () => {
    const s1 = '11111111-1111-1111-1111-111111111111'
    const s2 = '22222222-2222-2222-2222-222222222222'
    vi.mocked(api.get).mockImplementation(async (path) => {
      if (path === '/tasks/task-1') {
        return { id: 'task-1', name: '合同案', kind: 'FORMAL', unifiedConfirmed: true, guideVersionId: 'g1', guideVersionCode: 'v1.2', revision: 1 } as never
      }
      if (path.includes('/guides/')) return { labels: [{ code: 'SF', definition: '个别事实判断' }] } as never
      if (path.endsWith('/unified-segments')) {
        return [
          { segmentId: s1, ordinal: 1, startCp: 0, endCp: 8, quote: '乙方逾期三十日付款。' },
          { segmentId: s2, ordinal: 2, startCp: 8, endCp: 16, quote: '乙方构成根本违约。' }
        ] as never
      }
      if (path.endsWith('/comparison-rounds')) {
        return { currentRound: { id: 'r1', revision: 1, members: [] }, candidates: [], history: [], historicalSubmissions: [], taskRevision: 1 } as never
      }
      if (path.endsWith('/adjudication-draft')) {
        return {
          revision: 2,
          segVersionId: 'seg-1',
          comparisonRoundId: 'r1',
          graphConfirmed: false,
          elements: [{ segmentId: s1, labelCode: 'SF' }, { segmentId: s2, labelCode: 'SM' }],
          decisions: [],
          expressions: ['S(P1, P2)'],
          submissions: [],
          relationTargets: [{ targetKey: `S(P:${s1},P:${s2})`, status: 'UNRESOLVED', sources: [{ snapshotId: 'snap-1', rootNodeId: 'n1' }] }],
          warnings: [],
          elementSources: {}
        } as never
      }
      if (path.endsWith('/segmentation-comparison')) return { reasonText: '乙方逾期三十日付款。乙方构成根本违约。', proposals: [] } as never
      if (path.endsWith('/review-issues')) return { items: [], page: 1, pageSize: 20, total: 0 } as never
      return [] as never
    })
    vi.mocked(api.post).mockResolvedValue({ submissions: [], differences: [] })

    const w = mount(AdjudicationView, { global: { stubs: { RouterLink: true, GraphCanvas: true } } })
    wrappers.push(w)
    await flushPromises()

    await w.findAll('button').find((b) => b.text().includes('关系裁定'))!.trigger('click')
    expect(w.find('.relation-meaning').text()).toBe('P1 支持 P2')
    expect(w.find('.relation-evidence-list').text()).toContain('乙方逾期三十日付款。')
    expect(w.find('.relation-evidence-list').text()).toContain('乙方构成根本违约。')
    expect(w.find('.relation-expr-supplement').text()).toContain('S(P1,P2)')

    await w.findAll('button').find((b) => b.text().includes('图示与最终确认'))!.trigger('click')
    expect(w.find('.final-checklist').exists()).toBe(true)
    expect(w.find('.final-checklist').text()).toContain('要素覆盖')
    expect(w.find('.final-checklist').text()).toContain('关系处理')
    expect(w.find('.final-checklist').text()).toContain('结构校验')
    expect(w.find('.final-checklist').text()).toContain('图示复核')
    expect(w.find('.final-expr-details').attributes('open')).toBeUndefined()
  })

  it('教学反馈去除重复绿色汇总框与嵌套方框，保持真实分项反馈', async () => {
    vi.mocked(api.get).mockImplementation(async (path) => {
      if (path === '/activities/task-1') {
        return { id: 'task-1', name: '违约责任练习', myRole: 'LEARNER', guideVersionId: 'g1', segments: [{ key: 'S1', quote: '被告逾期未交付货物。', startCp: 0, endCp: 10 }], members: [] } as never
      }
      if (path.includes('/guides/')) return { labels: [{ code: 'SF', definition: '个别事实判断：事实陈述。' }], sections: [] } as never
      if (path.endsWith('/attempts/me')) {
        return { revision: '1', submitted: true, snapshotId: 'snap-1', answerVersion: 1, correct: 1, comparable: 1, elements: [], relationNodes: [], roots: [] } as never
      }
      if (path.endsWith('/feedback')) {
        return [{ itemKey: 'S1', dimension: 'ELEMENT_LABEL', expected: 'SF', actual: 'SF', correct: true, difference: '与标准一致', guideRef: '§4.2' }] as never
      }
      return [] as never
    })

    const w = mount(AttemptView, { global: { stubs: { RouterLink: true } } })
    wrappers.push(w)
    await flushPromises()

    expect(w.find('.alert-ok').exists()).toBe(false)
    expect(w.find('.feedback-report').text()).toContain('1 / 1 项一致')
    expect(w.find('.feedback-report').text()).toContain('本次答案版本 v1')
    expect(w.find('.feedback-footnote').exists()).toBe(false)
  })
})
