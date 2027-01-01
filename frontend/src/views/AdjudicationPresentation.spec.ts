import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import AdjudicationView from './AdjudicationView.vue'
import { api } from '@/api/client'
import type { SegmentationComparison } from '@/api/types'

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
    if (path.endsWith('/adjudication-draft')) return { revision: 8, segVersionId: 'seg', submissions: sources, elements: [], decisions: [], expressions: [], elementSources: {} } as never
    if (path.endsWith('/review-issues')) return { items: [], page: 1, pageSize: 20, total: 0 } as never
    if (path.endsWith('/segmentation-comparison')) return {
      taskId: 'task', scopeId: 'scope', guideVersionId: 'g', documentRevisionId: 'doc-rev',
      scopeStartCp: 2, scopeEndCp: 7, reasonText: '甲😀，乙。', proposals: [
        { segVersionId: 'p1', ownerId: 'u1', ownerName: '甲', state: 'SUBMITTED', revision: 3, boundaryEnds: [5], segmentCount: 1 },
        { segVersionId: 'p2', ownerId: 'u2', ownerName: '乙', state: 'SUBMITTED', revision: 5, boundaryEnds: [3, 5], segmentCount: 2 }
      ]
    } as never
    return [] as never
  })
  vi.mocked(api.post).mockImplementation(async path => path.endsWith('/comparisons') ? {
    submissions: sources, differences: [{ snapshotA: 'snapshot-1', snapshotB: 'snapshot-2', report: { elementDiffs: [{ segmentId: 's1', kind: 'DIFFERENT' }], relationDiffs: [] } }]
  } : {})
})

describe('正式切割的一致率显示与确认', () => {
  it('按精确门槛标记放行，不把舍入显示值作为阈值', async () => {
    unified = false
    const existing = vi.mocked(api.get).getMockImplementation()!
    vi.mocked(api.get).mockImplementation(async path => {
      if (path === '/tasks/task') return { id: 'task', name: '一致率核对', kind: 'FORMAL',
        unifiedConfirmed: false, guideVersionId: 'g', revision: 7 } as never
      if (path.endsWith('/metric-definitions')) return [{ id: 'definition', versionCode: 'v1',
        state: 'CONFIRMED', approvalEvidence: '测试依据', algorithmCode: 'BOUNDARY_JACCARD_V1' }] as never
      return await existing(path)
    })
    vi.mocked(api.post).mockResolvedValue({ id: 'metric', definitionId: 'definition', value: '0.800000',
      minimumValue: '0.800000', pairCount: 1, passesFormalGate: true, pairs: [],
      inputIds: ['p1', 'p2'] })
    const w = render()
    await flushPromises()
    expect(button(w, '确认统一切割').attributes('disabled')).toBeDefined()
    await button(w, '登记一致性结果').trigger('click')
    await flushPromises()
    expect(w.text()).toContain('精确比率超过 80%')
    expect(button(w, '确认统一切割').attributes('disabled')).toBeUndefined()
    await button(w, '确认统一切割').trigger('click')
    expect(api.post).toHaveBeenCalledWith('/tasks/task/unified-segmentations',
      expect.objectContaining({ metricId: 'metric' }), expect.objectContaining({ ifMatch: 7 }))
    w.unmount()
  })

  it('重新进入页面时恢复匹配当前任务、已批准口径与提案版本的有效一致率记录，提案或口径不匹配时不误放行', async () => {
    unified = false
    const existing = vi.mocked(api.get).getMockImplementation()!
    vi.mocked(api.get).mockImplementation(async path => {
      if (path === '/tasks/task') return { id: 'task', name: '一致率持久化回显', kind: 'FORMAL',
        canAdjudicate: true, unifiedConfirmed: false, guideVersionId: 'g', revision: 9 } as never
      if (path.endsWith('/metric-definitions')) return [
        { id: 'def-approved', versionCode: 'BOUNDARY_JACCARD_V1', state: 'CONFIRMED', approvalEvidence: '批准书', algorithmCode: 'BOUNDARY_JACCARD_V1' },
        { id: 'def-other', versionCode: 'CANDIDATE_V2', state: 'PROPOSED', algorithmCode: 'BOUNDARY_JACCARD_V1' }
      ] as never
      if (path.endsWith('/metrics')) return [
        { id: 'm-stale', definitionId: 'def-approved', definitionCode: 'BOUNDARY_JACCARD_V1', value: '0.950000',
          minimumValue: '0.950000', pairCount: 1, passesFormalGate: false, currentContextValid: false, inputIds: ['p1', 'p2'] },
        { id: 'm-valid', definitionId: 'def-approved', definitionCode: 'BOUNDARY_JACCARD_V1', value: '0.900000',
          minimumValue: '0.900000', pairCount: 1, passesFormalGate: true, currentContextValid: true, inputIds: ['p2', 'p1'], evidence: '双人独立切割比对' }
      ] as never
      return await existing(path)
    })
    const w = render()
    await flushPromises()
    expect(w.text()).toContain('0.900000')
    expect(w.text()).toContain('精确比率超过 80%')
    expect(button(w, '确认统一切割').attributes('disabled')).toBeUndefined()

    // 切换到未批准口径时立即解除放行状态
    await w.get('select').setValue('def-other')
    expect(button(w, '确认统一切割').attributes('disabled')).toBeDefined()

    // 切回已批准口径时重新匹配持久化有效记录
    await w.get('select').setValue('def-approved')
    expect(button(w, '确认统一切割').attributes('disabled')).toBeUndefined()

    // 取消勾选任一提案后立即清除指标放行
    await w.findAll('table button').find(b => b.text() === '已选')!.trigger('click')
    expect(button(w, '确认统一切割').attributes('disabled')).toBeDefined()

    // 重新勾选回原提案组合时恢复有效一致率记录，重新生成统一草案后即可确认
    await w.findAll('table button').find(b => b.text() === '选择')!.trigger('click')
    expect(w.text()).toContain('0.900000')
    await button(w, '生成统一草案').trigger('click')
    expect(button(w, '确认统一切割').attributes('disabled')).toBeUndefined()
    w.unmount()
  })

  it('多窗口焦点重验时若另一窗口退回或更新了提案使一致率失效，自动解除统一确认放行', async () => {
    unified = false
    let metricStillValid = true
    const existing = vi.mocked(api.get).getMockImplementation()!
    vi.mocked(api.get).mockImplementation(async path => {
      if (path === '/tasks/task') return { id: 'task', name: '多窗口一致率同步', kind: 'FORMAL',
        canAdjudicate: true, unifiedConfirmed: false, guideVersionId: 'g', revision: 9 } as never
      if (path.endsWith('/metric-definitions')) return [
        { id: 'def-approved', versionCode: 'BOUNDARY_JACCARD_V1', state: 'CONFIRMED', approvalEvidence: '批准书', algorithmCode: 'BOUNDARY_JACCARD_V1' }
      ] as never
      if (path.endsWith('/metrics')) return [
        { id: 'm-valid', definitionId: 'def-approved', definitionCode: 'BOUNDARY_JACCARD_V1', value: '0.900000',
          minimumValue: '0.900000', pairCount: 1, passesFormalGate: metricStillValid, currentContextValid: metricStillValid, inputIds: ['p1', 'p2'] }
      ] as never
      return await existing(path)
    })
    const w = render()
    await flushPromises()
    expect(button(w, '确认统一切割').attributes('disabled')).toBeUndefined()

    metricStillValid = false
    window.dispatchEvent(new Event('lawarg:revalidate'))
    await flushPromises()
    expect(button(w, '确认统一切割').attributes('disabled')).toBeDefined()
    w.unmount()
  })

  it('未批准口径提示采用自然中文且不暴露 TBD-01 工程占位码', async () => {
    unified = false
    const existing = vi.mocked(api.get).getMockImplementation()!
    vi.mocked(api.get).mockImplementation(async path => {
      if (path === '/tasks/task') return { id: 'task', name: '待批准口径提示', kind: 'FORMAL',
        unifiedConfirmed: false, guideVersionId: 'g', revision: 1 } as never
      if (path.endsWith('/metric-definitions')) return [] as never
      return await existing(path)
    })
    const w = render()
    await flushPromises()
    expect(w.text()).not.toContain('TBD-01')
    expect(w.text()).toContain('书面批准')
    w.unmount()
  })
})

describe('同一标注员多版本提交区分', () => {
  it('同一标注员多次提交时展示提交轮次与同人旧版标识，避免误认为多名独立标注员', async () => {
    const multiSameAuthor = [
      { snapshotId: 'snap-a1', ownerId: 'u-same', ownerName: '李同学', submittedAt: '2026-12-09T09:00:00Z',
        contentHash: 'h1', labels: { s1: 'SF' }, expressions: ['S(P1,P1)'], rootNodeIds: ['r1'], valid: true },
      { snapshotId: 'snap-a2', ownerId: 'u-same', ownerName: '李同学', submittedAt: '2026-12-09T09:30:00Z',
        contentHash: 'h2', labels: { s1: 'GF' }, expressions: ['S(P1,P1)'], rootNodeIds: ['r2'], valid: true }
    ]
    const existing = vi.mocked(api.get).getMockImplementation()!
    vi.mocked(api.get).mockImplementation(async path => {
      if (path.endsWith('/adjudication-draft')) {
        return { revision: 2, segVersionId: 'seg', submissions: multiSameAuthor, elements: [], decisions: [], expressions: [], elementSources: {} } as never
      }
      return await existing(path)
    })
    vi.mocked(api.post).mockImplementation(async path => path.endsWith('/comparisons')
      ? { submissions: multiSameAuthor, differences: [] } : {})
    const w = render()
    await flushPromises()
    const headers = w.findAll('.element-comparison thead th').map(th => th.text())
    expect(headers.some(text => text.includes('第 1 次提交') && text.includes('同人旧版'))).toBe(true)
    expect(headers.some(text => text.includes('第 2 次提交') && text.includes('当前最新'))).toBe(true)
    await button(w, '关系裁定').trigger('click')
    const cards = w.findAll('.adj-card').map(card => card.text())
    expect(cards[0]).toContain('第 1 次提交')
    expect(cards[0]).toContain('同人旧版')
    expect(cards[1]).toContain('第 2 次提交')
    w.unmount()
  })
})

describe('裁定展示与来源追溯', () => {
  it('新增草案边界与来源分歧分开标识，不误报一致未切的来源', async () => {
    const originalGet = vi.mocked(api.get).getMockImplementation()!
    vi.mocked(api.get).mockImplementation(async path => {
      const result = await originalGet(path) as SegmentationComparison
      if (path.endsWith('/segmentation-comparison')) result.proposals[1].boundaryEnds = [5]
      return result as never
    })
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
    await w.get('#adj-reason-input').setValue('根据原文重标')
    await w.get('select[aria-label="P1 裁定者重标"]').setValue('GF')
    await flushPromises()
    expect(api.post).toHaveBeenCalledWith('/tasks/task/decisions',
      expect.objectContaining({ targetKey: 's1', segVersionId: 'seg', action: 'RELABEL', newValue: { labelCode: 'GF' } }),
      expect.objectContaining({ ifMatch: 8, idempotencyKey: expect.any(String) }))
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
    expect(api.post).toHaveBeenCalledWith('/tasks/task/unified-segmentations', expect.objectContaining({ spans: [{ startCp: 0, endCp: 3 }, { startCp: 3, endCp: 5 }] }), expect.objectContaining({ idempotencyKey: expect.any(String) }))
    w.unmount()
  })

  it('withholds the editor when its source cannot be loaded', async () => {
    unified = false
    const originalGet = vi.mocked(api.get).getMockImplementation()!
    vi.mocked(api.get).mockImplementation(async path => {
      if (path.endsWith('/segmentation-comparison')) throw new Error('原文暂不可用')
      return await originalGet(path) as never
    })
    const w = render()
    await flushPromises()
    expect(w.get('[role="alert"]').text()).toContain('原文暂不可用')
    expect(w.find('[data-testid="unified-editor"]').exists()).toBe(false)
    expect(vi.mocked(api.get).mock.calls.some(([path]) => path.endsWith('/segmentation-proposals/me'))).toBe(false)
    w.unmount()
  })

  it('compares submitted boundaries on the bound original before unification and confirms an adjusted draft', async () => {
    unified = false
    const originalGet = vi.mocked(api.get).getMockImplementation()!
    vi.mocked(api.get).mockImplementation(async path => {
      const result = await originalGet(path) as SegmentationComparison
      if (path.endsWith('/segmentation-comparison')) {
        result.reasonText = '𠀀😀，乙。'
        result.proposals[0].boundaryEnds = [1, 5]
        result.proposals[1].boundaryEnds = [1, 3, 5]
      }
      return result as never
    })
    const w = render()
    await flushPromises()
    const original = w.get('[data-testid="boundary-comparison"]')
    expect(original.findAll('.source-run').map(run => run.element.textContent).join('')).toBe('𠀀😀，乙。')
    expect(original.get('[data-boundary="1"]').text()).toContain('一致')
    const disputed = original.get('[data-boundary="3"]')
    expect(disputed.text()).toContain('分歧')
    expect(disputed.attributes('aria-label')).toContain('乙切分')
    await disputed.trigger('click')
    await w.get('input[aria-label="新增边界码点"]').setValue('2')
    await button(w, '添加边界').trigger('click')
    expect(w.findAll('.unified-quote').map(q => q.text())).toEqual(['𠀀', '😀', '，', '乙。'])
    expect(w.text()).toContain('doc-rev')
    expect(w.text()).toContain('p2')
    await button(w, '确认统一切割').trigger('click')
    expect(api.post).toHaveBeenCalledWith('/tasks/task/unified-segmentations', expect.objectContaining({
      proposalIds: ['p1', 'p2'], spans: [{ startCp: 0, endCp: 1 }, { startCp: 1, endCp: 2 }, { startCp: 2, endCp: 3 }, { startCp: 3, endCp: 5 }]
    }), expect.objectContaining({ idempotencyKey: expect.any(String) }))
    w.unmount()
  })

  it('reloads the confirmed manual cuts and only their recorded source versions', async () => {
    const originalGet = vi.mocked(api.get).getMockImplementation()!
    vi.mocked(api.get).mockImplementation(async path => {
      const result = await originalGet(path) as SegmentationComparison
      if (path.endsWith('/segmentation-comparison')) {
        return { ...result, confirmed: { segVersionId: 'unified-2', proposalIds: ['p2'], boundaryEnds: [2, 5] } } as never
      }
      return result as never
    })
    const w = render()
    await flushPromises()
    await button(w, '统一切割').trigger('click')
    expect(w.findAll('.unified-quote').map(q => q.text())).toEqual(['甲😀', '，乙。'])
    expect(w.get('[data-testid="boundary-comparison"]').text()).toContain('已选择 1 份提案')
    await button(w, '确认统一切割').trigger('click')
    expect(api.post).toHaveBeenCalledWith('/tasks/task/unified-segmentations', expect.objectContaining({
      proposalIds: ['p2'], spans: [{ startCp: 0, endCp: 2 }, { startCp: 2, endCp: 5 }]
    }), expect.objectContaining({ idempotencyKey: expect.any(String) }))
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

it('切割草案实际变化才保护，恢复原边界和提交成功后解除', async () => {
  const w = render()
  await flushPromises()
  await button(w, '统一切割').trigger('click')
  const dirty = () => !window.dispatchEvent(new Event('beforeunload', { cancelable: true }))
  expect(dirty()).toBe(false)
  await w.get('[data-boundary="3"]').trigger('click')
  expect(dirty()).toBe(true)
  await button(w, '关系裁定').trigger('click')
  expect(dirty()).toBe(true)
  await button(w, '统一切割').trigger('click')
  await w.get('[data-boundary="3"]').trigger('click')
  expect(dirty()).toBe(false)
  await w.get('[data-boundary="3"]').trigger('click')
  await button(w, '确认统一切割').trigger('click')
  await flushPromises()
  expect(dirty()).toBe(false)
  w.unmount()
})

it('退修意见不因切换提案静默丢失', async () => {
  const get = vi.mocked(api.get).getMockImplementation()!
  vi.mocked(api.get).mockImplementation(async path => path === '/tasks/task'
    ? { kind: 'FORMAL', unifiedConfirmed: false, guideVersionId: 'g' } : get(path))
  const w = render()
  await flushPromises()
  const buttons = w.findAll('button').filter(b => b.text() === '退回修订')
  await buttons[0].trigger('click')
  await w.get('textarea').setValue('当前提案需调整')
  const confirm = vi.spyOn(window, 'confirm').mockReturnValue(false)
  await buttons[1].trigger('click')
  expect(confirm).toHaveBeenCalledOnce()
  expect((w.get('textarea').element as HTMLTextAreaElement).value).toBe('当前提案需调整')
  confirm.mockRestore()
  w.unmount()
})
