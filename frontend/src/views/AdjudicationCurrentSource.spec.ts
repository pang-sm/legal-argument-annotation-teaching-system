import { afterEach, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { api } from '@/api/client'
import AdjudicationView from './AdjudicationView.vue'

vi.mock('vue-router', () => ({ useRoute: () => ({ params: { id: 'task' } }) }))
vi.mock('@/api/client', () => ({ api: { get: vi.fn(), post: vi.fn() }, errorMessage: (e: Error) => e.message }))
vi.mock('@/stores/toast', () => ({ toastError: vi.fn(), toastOk: vi.fn(), toastWarn: vi.fn() }))

const submissions = ['甲', '乙'].map((ownerName, i) => ({
  ownerName, ownerId: 'user-' + i, snapshotId: 'snapshot-' + i, valid: true,
  labels: { s1: i ? 'GF' : 'SF' }, expressions: [], rootNodeIds: []
}))
const adoptA = { id: 'a', targetKind: 'ELEMENT', targetKey: 's1', action: 'ADOPT', sourceItemId: 's1',
  sourceSnapshotId: 'snapshot-0', reason: '采纳甲的事实标签', effective: true }
const adoptB = { ...adoptA, id: 'b', sourceSnapshotId: 'snapshot-1', reason: '改用乙的标签' }
const relabel = { id: 'manual', targetKind: 'ELEMENT', targetKey: 's1', action: 'RELABEL', reason: '独立核对原文', effective: true }

function state(revision: number, decisions: object[], id?: string, labelCode?: string) {
  return { revision, segVersionId: 'seg', comparisonRoundId: 'round', graphConfirmed: false,
    elements: id ? [{ segmentId: 's1', labelCode }] : [], elementSources: id ? { s1: id } : {},
    decisions, submissions, expressions: [], pendingReviews: 0 }
}

async function render(server: { draft: ReturnType<typeof state>, revision: number, finalId?: string }) {
  vi.mocked(api.get).mockImplementation(async path => {
    if (path === '/tasks/task') return { name: '合成案例', kind: 'FORMAL', canAdjudicate: true, guideVersionId: 'guide',
      revision: server.revision, unifiedConfirmed: true, activeSegId: 'seg', currentFinalId: server.finalId ?? null }
    if (path.endsWith('/adjudication-draft')) return { ...server.draft, taskRevision: server.revision }
    if (path.endsWith('/comparison-rounds')) return { taskRevision: server.revision,
      currentRound: { id: 'round', revision: 1, members: submissions }, candidates: submissions }
    if (path.endsWith('/unified-segments')) return [{ segmentId: 's1', ordinal: 1, quote: '甲付款。' }]
    if (path.endsWith('/segmentation-comparison')) return { reasonText: '甲付款。', proposals: [] }
    if (path.endsWith('/review-issues')) return { items: [], page: 1, pageSize: 20, total: 0 }
    if (path.includes('/guides/')) return { labels: [{ code: 'SF' }, { code: 'GF' }] }
    return []
  })
  vi.mocked(api.post).mockImplementation(async path => path.endsWith('/comparisons') ? {
    comparisonRoundId: 'round', differences: [{ snapshotA: 'snapshot-0', snapshotB: 'snapshot-1',
      report: { elementDiffs: [{ segmentId: 's1' }], relationDiffs: [] } }]
  } : {})
  const w = mount(AdjudicationView, { global: { stubs: { RouterLink: true, GraphCanvas: true, StructuredMetricsPanel: true } } })
  await flushPromises()
  return w
}

afterEach(() => { vi.clearAllMocks() })

it('旧重标记录即使附带来源字段，也不能把独立重标显示为采纳', async () => {
  const legacy = { ...relabel, sourceSnapshotId: 'snapshot-1', sourceItemId: 's1' }
  const w = await render({ revision: 2, draft: state(1, [legacy], 'manual', 'SF') })
  try {
    const row = w.get('tr.row-diff')
    expect(row.find('.adopted-mark').exists()).toBe(false)
    expect(row.find('.is-adopted-source').exists()).toBe(false)
    expect(row.get('[data-column="当前裁定"]').text()).toContain('裁定者独立重标')
    expect(row.get('.decision-reason-note').attributes('title')).toBe(relabel.reason)
  } finally { w.unmount() }
})

it('采纳甲、改采乙、独立重标、撤销、再次采纳并刷新，只展示当前来源与理由', async () => {
  const server = { revision: 2, draft: state(0, []) }
  const w = await render(server)
  try {
    const row = w.get('tr.row-diff')
    const reason = w.get('#adj-reason-input')
    await reason.setValue(adoptA.reason)
    server.draft = state(1, [adoptA], 'a', 'SF')
    await row.findAll('.element-source-cell button')[0].trigger('click')
    await flushPromises()
    expect(api.post).toHaveBeenCalledWith('/tasks/task/decisions', expect.objectContaining({
      action: 'ADOPT', sourceSnapshotId: 'snapshot-0', sourceItemId: 's1', reason: adoptA.reason
    }), expect.objectContaining({ ifMatch: 0 }))
    expect(row.get('.is-adopted-source').attributes('data-column')).toBe('甲')
    expect(row.get('.decision-reason-note').attributes('title')).toBe(adoptA.reason)
    await reason.setValue(adoptB.reason)
    server.draft = state(2, [{ ...adoptA, effective: false }, adoptB], 'b', 'GF')
    await row.findAll('.element-source-cell button')[1].trigger('click')
    await flushPromises()
    expect(api.post).toHaveBeenCalledWith('/tasks/task/decisions', expect.objectContaining({
      sourceSnapshotId: 'snapshot-1', sourceItemId: 's1', targetKey: 's1', reason: adoptB.reason
    }), expect.objectContaining({ ifMatch: 1 }))
    expect(row.findAll('.adopted-mark')).toHaveLength(1)
    expect(row.get('.is-adopted-source').attributes('data-column')).toBe('乙')
    expect(row.get('.decision-reason-note').attributes('title')).toBe(adoptB.reason)
    expect((reason.element as HTMLInputElement).value).toBe('')
    await reason.setValue(relabel.reason)
    const old = [adoptA, adoptB].map(d => ({ ...d, effective: false }))
    server.draft = state(3, [...old, relabel], 'manual', 'GF')
    await row.get('select').setValue('GF')
    await flushPromises()
    expect(api.post).toHaveBeenCalledWith('/tasks/task/decisions', {
      action: 'RELABEL', targetKind: 'ELEMENT', targetKey: 's1', segVersionId: 'seg',
      expectedComparisonRoundId: 'round', newValue: { labelCode: 'GF' }, reason: relabel.reason
    }, expect.objectContaining({ ifMatch: 2 }))
    expect(row.find('.adopted-mark').exists()).toBe(false)
    expect(row.get('.decision-reason-note').attributes('title')).toBe(relabel.reason)
    await reason.setValue('撤销独立重标')
    server.draft = state(4, [...old, { ...relabel, effective: false },
      { id: 'undo', targetKind: 'ELEMENT', targetKey: 's1', action: 'REVOKE', previousDecisionId: 'manual' }])
    await row.get('button.btn-mini-danger').trigger('click')
    await flushPromises()
    expect(api.post).toHaveBeenCalledWith('/decisions/manual/revoke', { reason: '撤销独立重标' }, expect.objectContaining({ ifMatch: 3 }))
    expect(row.find('.adopted-mark, .decision-reason-note, button.btn-mini-danger').exists()).toBe(false)
    await reason.setValue('重新核对后采纳甲')
    server.draft = state(5, [...server.draft.decisions, { ...adoptA, id: 'again', reason: '重新核对后采纳甲' }], 'again', 'SF')
    await row.findAll('.element-source-cell button')[0].trigger('click')
    await flushPromises()
    expect(api.post).toHaveBeenCalledWith('/tasks/task/decisions', expect.objectContaining({
      sourceSnapshotId: 'snapshot-0', reason: '重新核对后采纳甲'
    }), expect.objectContaining({ ifMatch: 4 }))
    await w.findAll('button').find(b => b.text() === '刷新')!.trigger('click')
    await flushPromises()
    expect(w.findAll('.adopted-mark')).toHaveLength(1)
    expect(w.get('.is-adopted-source').attributes('data-column')).toBe('甲')
    expect(w.get('.decision-reason-note').attributes('title')).toBe('重新核对后采纳甲')
    expect((w.get('#adj-reason-input').element as HTMLInputElement).value).toBe('')
  } finally { w.unmount() }
})

it('本窗口撤销使最终成果失效后可继续裁定，其他窗口的新修订仍会阻止写入', async () => {
  const server = { revision: 8, finalId: 'final' as string | undefined, draft: state(5, [adoptA], 'a', 'SF') }
  const w = await render(server)
  try {
    server.revision = 9
    server.finalId = undefined
    server.draft = state(6, [{ ...adoptA, effective: false },
      { id: 'undo', targetKind: 'ELEMENT', targetKey: 's1', action: 'REVOKE', previousDecisionId: 'a' }])
    await w.get('tr.row-diff button.btn-mini-danger').trigger('click')
    await flushPromises()
    window.dispatchEvent(new Event('lawarg:revalidate'))
    await flushPromises()
    expect(w.get('.element-source-cell button').attributes('disabled')).toBeUndefined()
    server.draft = state(7, [adoptB], 'b', 'GF')
    window.dispatchEvent(new Event('lawarg:revalidate'))
    await flushPromises()
    expect(w.text()).toContain('裁定记录已更新')
    expect(w.get('.element-source-cell button').attributes('disabled')).toBeDefined()
  } finally { w.unmount() }
})
