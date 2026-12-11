import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount, type VueWrapper } from '@vue/test-utils'
import AdjudicationView from './AdjudicationView.vue'
import { api } from '@/api/client'

vi.mock('vue-router', () => ({ useRoute: () => ({ params: { id: 'task' } }) }))
vi.mock('@/api/client', () => ({ api: { get: vi.fn(), post: vi.fn() }, errorMessage: (e: Error) => e.message }))
vi.mock('@/stores/toast', () => ({ toastError: vi.fn(), toastOk: vi.fn(), toastWarn: vi.fn() }))

const task = { id: 'task', name: '测试裁定', kind: 'FORMAL', guideVersionId: 'guide', unifiedConfirmed: true, currentFinalId: 'old-final' }
const emptyReviewPage = { items: [], page: 1, pageSize: 20, total: 0 }
const draft = { segVersionId: 'seg', comparisonRoundId: 'round', revision: 4, graphConfirmed: true, elements: [{ segmentId: 's1', labelCode: 'SF' }],
  decisions: [{ id: 'd1', action: 'RELABEL', targetKind: 'ELEMENT', targetKey: 's1', decidedValue: '{"labelCode":"SF"}' }],
  relationNodes: [], roots: [], expressions: [], submissions: [], elementSources: { s1: 'd1' }, graph: null, validation: { ok: true, errors: [], warnings: [] } }

function button(w: VueWrapper, text: string) {
  const b = w.findAll('button').find(b => b.text().includes(text))
  if (!b) throw new Error(`缺少按钮：${text}`)
  return b
}

beforeEach(() => {
  vi.clearAllMocks()
  vi.mocked(api.get).mockImplementation(async path => {
    if (path === '/tasks/task') return { ...task } as never
    if (path.includes('/guides/')) return { labels: [{ code: 'SF' }, { code: 'GF' }] } as never
    if (path.endsWith('/segmentation-comparison')) return { reasonText: '原文', proposals: [] } as never
    if (path.endsWith('/adjudication-draft')) return structuredClone(draft) as never
    if (path.endsWith('/comparison-rounds')) return { currentRound: { id: 'round', revision: 1, members: [] }, candidates: [] } as never
    if (path.endsWith('/unified-segments')) return [{ segmentId: 's1', ordinal: 1, quote: '原文', startCp: 0, endCp: 2 }] as never
    if (path.endsWith('/review-issues')) return emptyReviewPage as never
    return [] as never
  })
  vi.mocked(api.post).mockResolvedValue({ submissions: [], differences: [] })
})

describe('B-3/B-5 adjudication state', () => {
  it('binds graph confirmation to the revision rendered with the graph', async () => {
    const w = mount(AdjudicationView, { global: { stubs: { RouterLink: true, GraphCanvas: true } } })
    await flushPromises()
    await button(w, '图示').trigger('click')
    await flushPromises()
    await button(w, '确认已复核图示').trigger('click')
    await flushPromises()
    expect(api.post).toHaveBeenCalledWith('/tasks/task/graph-confirmation', {
      reason: expect.any(String), expectedSegVersionId: 'seg', expectedComparisonRoundId: 'round'
    }, { ifMatch: 4, idempotencyKey: expect.any(String) })
    w.unmount()
  })

  it('reuses the graph confirmation key after losing the response', async () => {
    vi.mocked(api.post).mockImplementation(async path => {
      if (path.endsWith('/graph-confirmation')) throw new Error('response lost')
      return { submissions: [], differences: [] }
    })
    const w = mount(AdjudicationView, { global: { stubs: { RouterLink: true, GraphCanvas: true } } })
    await flushPromises()
    await button(w, '图示').trigger('click')
    await flushPromises()
    await button(w, '确认已复核图示').trigger('click')
    await flushPromises()
    await button(w, '确认已复核图示').trigger('click')
    await flushPromises()
    const requests = vi.mocked(api.post).mock.calls.filter(([path]) => path.endsWith('/graph-confirmation'))
    expect(requests).toHaveLength(2)
    expect(requests[0][2]).toEqual({ ifMatch: 4, idempotencyKey: expect.any(String) })
    expect(requests[1]).toEqual(requests[0])
    w.unmount()
  })

  it('reuses the same unified operation and immutable body after an uncertain response', async () => {
    vi.mocked(api.get).mockImplementation(async path => {
      if (path === '/tasks/task') return { ...task, kind: 'DEMO', unifiedConfirmed: false } as never
      if (path.includes('/guides/')) return { labels: [] } as never
      if (path.endsWith('/segmentation-comparison')) return { reasonText: '原文', proposals: [{ segVersionId: 'p1', state: 'SUBMITTED', boundaryEnds: [2] }] } as never
      if (path.endsWith('/review-issues')) return emptyReviewPage as never
      return [] as never
    })
    vi.mocked(api.post).mockRejectedValue(new Error('response lost'))
    const w = mount(AdjudicationView, { global: { stubs: { RouterLink: true, GraphCanvas: true } } })
    await flushPromises()
    await button(w, '确认统一切割').trigger('click')
    await flushPromises()
    await button(w, '确认统一切割').trigger('click')
    await flushPromises()
    const requests = vi.mocked(api.post).mock.calls.filter(([p]) => p.endsWith('/unified-segmentations'))
    expect(requests).toHaveLength(2)
    expect(requests[1][1]).toEqual(requests[0][1])
    expect(requests[1][2]).toEqual(requests[0][2])
    expect(requests[0][2]).toEqual(expect.objectContaining({ idempotencyKey: expect.any(String) }))
    w.unmount()
  })

  it('refreshes the current final pointer after revoking a decision', async () => {
    const w = mount(AdjudicationView, { global: { stubs: { RouterLink: true, GraphCanvas: true } } })
    await flushPromises()
    expect(w.text()).toContain('已生成最终成果')
    vi.mocked(api.post).mockImplementation(async path => {
      if (path.includes('/revoke')) {
        vi.mocked(api.get).mockImplementation(async p => {
          if (p === '/tasks/task') return { ...task, currentFinalId: null, finalExists: false } as never
          if (p.endsWith('/adjudication-draft')) return { ...draft, revision: 5, graphConfirmed: false } as never
          if (p.endsWith('/review-issues')) return emptyReviewPage as never
          return [] as never
        })
      }
      return {} as never
    })
    await button(w, '撤销').trigger('click')
    await flushPromises()
    expect(w.text()).not.toContain('已生成最终成果')
    expect(w.text()).not.toContain('当前有效最终结果')
    expect(w.text()).toContain('待图示复核')
    expect(vi.mocked(api.get).mock.calls.filter(([p]) => p === '/tasks/task')).toHaveLength(2)
    w.unmount()
  })
})
