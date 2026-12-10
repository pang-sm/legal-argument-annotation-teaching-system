import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import AdjudicationView from './AdjudicationView.vue'
import { api } from '@/api/client'

vi.mock('vue-router', () => ({ useRoute: () => ({ params: { id: 'task' } }) }))
vi.mock('@/api/client', () => ({ api: { get: vi.fn(), post: vi.fn() }, errorMessage: (e: Error) => e.message }))
vi.mock('@/stores/toast', () => ({ toastError: vi.fn(), toastOk: vi.fn(), toastWarn: vi.fn() }))

let unified = true
const sources = ['甲', '乙', '丙'].map((ownerName, i) => ({
  snapshotId: `snapshot-${i}`, ownerName, ownerId: `u${i}`, labels: { s1: i ? 'GF' : 'SF' },
  submittedAt: '2026-12-09T09:00:00Z', contentHash: `hash-${i}`, expressions: [], rootNodeIds: [], valid: i !== 2
}))
const button = (w: ReturnType<typeof mount>, text: string) => w.findAll('button').find(b => b.text().includes(text))!
const render = () => mount(AdjudicationView, { global: { stubs: { RouterLink: true, GraphCanvas: true } } })

beforeEach(() => {
  unified = true
  vi.clearAllMocks()
  vi.mocked(api.get).mockImplementation(async path => {
    if (path === '/tasks/task') return { id: 'task', name: '来源测试', kind: 'DEMO', unifiedConfirmed: unified, guideVersionId: 'g' } as never
    if (path.includes('/guides/')) return { labels: [{ code: 'SF' }, { code: 'GF' }] } as never
    if (path.endsWith('/unified-segments')) return [{ segmentId: 's1', ordinal: 1, startCp: 0, endCp: 5, quote: '甲😀，乙。' }] as never
    if (path.endsWith('/adjudication-draft')) return { revision: 8, submissions: sources, elements: [], decisions: [], expressions: [], elementSources: {} } as never
    if (path.endsWith('/segmentation-proposals')) return [
      { segVersionId: 'p1', ownerName: '甲', state: 'SUBMITTED', boundaryEnds: [5], segmentCount: 1 },
      { segVersionId: 'p2', ownerName: '乙', state: 'SUBMITTED', boundaryEnds: [3, 5], segmentCount: 2 }
    ] as never
    return [] as never
  })
  vi.mocked(api.post).mockImplementation(async path => path.endsWith('/comparisons') ? {
    submissions: sources, differences: [{ snapshotA: 'snapshot-1', snapshotB: 'snapshot-2', report: { elementDiffs: [{ segmentId: 's1', kind: 'DIFFERENT' }], relationDiffs: [] } }]
  } : {})
})

describe('裁定展示与来源追溯', () => {
  it('新增草案边界与来源分歧分开标识，不误报一致未切的来源', async () => {
    const originalGet = vi.mocked(api.get).getMockImplementation()!
    vi.mocked(api.get).mockImplementation(async path => path.endsWith('/segmentation-proposals') ? [
      { segVersionId: 'p1', ownerName: '甲', state: 'SUBMITTED', boundaryEnds: [5], segmentCount: 1 },
      { segVersionId: 'p2', ownerName: '乙', state: 'SUBMITTED', boundaryEnds: [5], segmentCount: 1 }
    ] as never : await originalGet(path) as never)
    const w = render()
    await flushPromises()
    await button(w, '统一切割').trigger('click')
    await w.get('select[aria-label="P1 精确拆分位置"]').setValue('3')
    await button(w, '按所选位置拆分').trigger('click')
    expect(w.find('.boundary-note').text()).toContain('裁定草案新增边界')
    expect(w.find('.boundary-note').text()).not.toContain('分歧')
    w.unmount()
  })
  it('renders nested relation targets with actual segment ordinals and preserves canonical sources in details', async () => {
    const first = '11111111-1111-1111-1111-111111111111'
    const second = '22222222-2222-2222-2222-222222222222'
    const canonical = `S(P:${first},M(P:${second},P:${first}))`
    const originalGet = vi.mocked(api.get).getMockImplementation()!
    vi.mocked(api.get).mockImplementation(async path => {
      if (path.endsWith('/unified-segments')) return [
        { segmentId: first, ordinal: 7, startCp: 0, endCp: 1, quote: '甲' },
        { segmentId: second, ordinal: 8, startCp: 1, endCp: 2, quote: '乙' }
      ] as never
      const value = await originalGet(path)
      if (path.endsWith('/adjudication-draft')) return { ...value as object, decisions: [
        { id: 'relation-decision', targetKind: 'RELATION', targetKey: canonical, action: 'ADOPT', sourceSnapshotId: 'snapshot-0', reason: '保留嵌套方向' }
      ] } as never
      return value as never
    })
    const w = render()
    await flushPromises()
    await button(w, '关系裁定').trigger('click')
    expect(w.get('[data-testid="relation-expression"]').text()).toBe('S(P7,M(P8,P7))')
    expect(w.get('[data-testid="relation-target-details"]').text()).toContain(canonical)
    const firstSource = w.findAll('.adj-card')[0]
    expect(firstSource.get('.snap').text()).not.toContain('snapshot-0')
    expect(firstSource.get('.snap').text()).toContain('2026')
    expect(firstSource.find('details').attributes('open')).toBeUndefined()
    expect(firstSource.find('details').text()).toContain('snapshot-0')
    expect(vi.mocked(api.post).mock.calls.filter(([path]) => !path.endsWith('/comparisons'))).toHaveLength(0)
    w.unmount()
  })

  it('names the actual server comparison pair and keeps all snapshots traceable without duplicate segment walls', async () => {
    const w = render()
    await flushPromises()
    const comparison = w.get('[data-testid="comparison-source"]')
    expect(comparison.text()).toContain('乙')
    expect(comparison.text()).toContain('丙')
    expect(comparison.text()).not.toContain('甲')
    expect(w.findAll('.adj-card .adj-line')).toHaveLength(0)
    expect(w.get('[data-testid="source-details"]').text()).toContain('snapshot-2')
    expect(w.get('[data-testid="source-details"]').text()).toContain('历史失效')
    await w.get('select[aria-label="P1 裁定者重标"]').setValue('GF')
    await flushPromises()
    expect(api.post).toHaveBeenCalledWith('/tasks/task/decisions', expect.objectContaining({ targetKey: 's1', expectedRevision: 8, action: 'RELABEL', newValue: { labelCode: 'GF' } }))
    w.unmount()
  })

  it('splits at an actual punctuation code point while preserving the full Unicode source', async () => {
    const w = render()
    await flushPromises()
    await button(w, '统一切割').trigger('click')
    expect(w.get('[data-testid="unified-editor"]').text()).toContain('甲😀，乙。')
    await w.get('select[aria-label="P1 精确拆分位置"]').setValue('3')
    await button(w, '按所选位置拆分').trigger('click')
    const quotes = w.findAll('.unified-quote').map(q => q.text())
    expect(quotes).toEqual(['甲😀，', '乙。'])
    await button(w, '确认统一切割').trigger('click')
    await flushPromises()
    expect(api.post).toHaveBeenCalledWith('/tasks/task/unified-segmentations', expect.objectContaining({ spans: [{ startCp: 0, endCp: 3 }, { startCp: 3, endCp: 5 }] }))
    w.unmount()
  })

  it('shows real proposal boundary owners and an honest source gap before unified confirmation', async () => {
    unified = false
    const w = render()
    await flushPromises()
    expect(w.get('[data-testid="source-unavailable"]').text()).toContain('原文')
    expect(w.get('[data-testid="boundary-comparison"]').text()).toContain('乙')
    expect(w.find('select[aria-label="P1 精确拆分位置"]').exists()).toBe(false)
    expect(vi.mocked(api.get).mock.calls.some(([path]) => path.endsWith('/segmentation-proposals/me'))).toBe(false)
    w.unmount()
  })

  it('moves through enabled stages with keyboard navigation and exposes the active panel', async () => {
    const w = render()
    await flushPromises()
    const active = w.get('[role="tab"][aria-selected="true"]')
    await active.trigger('keydown', { key: 'ArrowRight' })
    expect(w.get('[role="tab"][aria-selected="true"]').text()).toContain('关系裁定')
    expect(w.get('[role="tabpanel"]').attributes('aria-labelledby')).toBe(w.get('[role="tab"][aria-selected="true"]').attributes('id'))
    w.unmount()
  })
})
