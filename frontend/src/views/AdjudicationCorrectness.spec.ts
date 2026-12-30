import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount, type VueWrapper } from '@vue/test-utils'
import AdjudicationView from './AdjudicationView.vue'
import { toastOk, toastWarn } from '@/stores/toast'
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
  it('其他窗口追加决定后保留理由并禁止按旧版本确认图示', async () => {
    const w = mount(AdjudicationView, { global: { stubs: { RouterLink: true, GraphCanvas: true } } })
    try {
      await flushPromises()
      await button(w, '图示').trigger('click')
      await w.get('#adj-reason-input').setValue('此处理由需要保留')
      vi.mocked(api.get).mockResolvedValueOnce({ ...task, canAdjudicate: true })
        .mockResolvedValueOnce({ ...draft, revision: 5 })
      window.dispatchEvent(new Event('lawarg:revalidate'))
      await flushPromises()
      expect(w.text()).toContain('裁定记录已更新')
      expect((w.get('#adj-reason-input').element as HTMLTextAreaElement).value).toBe('此处理由需要保留')
      expect(button(w, '确认已复核图示').attributes('disabled')).toBeDefined()
    } finally { w.unmount() }
  })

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

function editingPage() {
  return mount(AdjudicationView, { global: { stubs: { RouterLink: true, GraphCanvas: true } } })
}

function protectedOnClose() {
  return !window.dispatchEvent(new Event('beforeunload', { cancelable: true }))
}

describe('裁定操作与未保存数据', () => {
  it('阻止空白重标理由，失败保留原目标理由且禁止改用到撤销，成功才清空', async () => {
    const w = editingPage()
    await flushPromises()
    const reason = w.get('#adj-reason-input')
    const select = w.get('.relabel-select')
    await reason.setValue(' 　')
    await select.setValue('GF')
    expect(api.post).not.toHaveBeenCalledWith('/tasks/task/decisions', expect.anything(), expect.anything())
    await reason.setValue('  原因甲  ')
    vi.mocked(api.post).mockRejectedValueOnce(Object.assign(new Error('版本冲突'), { status: 412 }))
    await select.setValue('GF')
    await flushPromises()
    expect((reason.element as HTMLInputElement).value).toBe('  原因甲  ')
    await button(w, '撤销').trigger('click')
    expect(api.post).not.toHaveBeenCalledWith('/decisions/d1/revoke', expect.anything(), expect.anything())
    await select.setValue('GF')
    await flushPromises()
    expect(api.post).toHaveBeenCalledWith('/tasks/task/decisions', expect.objectContaining({ reason: '原因甲' }), expect.anything())
    expect((reason.element as HTMLInputElement).value).toBe('')
    expect(protectedOnClose()).toBe(false)
    w.unmount()
  })

  it('仅消费发送时的理由，换标签保留编辑，连续点击只写一次', async () => {
    const w = editingPage()
    await flushPromises()
    const input = w.get('#adj-reason-input')
    await input.setValue('甲')
    let finish!: () => void
    vi.mocked(api.post).mockImplementationOnce(() => new Promise<void>(resolve => { finish = resolve }))
    await button(w, '撤销').trigger('click')
    await button(w, '撤销').trigger('click')
    await input.setValue('乙')
    await button(w, '图示').trigger('click')
    expect((input.element as HTMLInputElement).value).toBe('')
    finish()
    await flushPromises()
    await button(w, '要素裁定').trigger('click')
    expect((input.element as HTMLInputElement).value).toBe('乙')
    expect(vi.mocked(api.post).mock.calls.filter(([p]) => p.includes('/revoke'))).toHaveLength(1)
    expect(protectedOnClose()).toBe(true)
    w.unmount()
  })

  it('写入已成功但刷新失败时隐藏旧成果，重新加载不会重发撤销', async () => {
    const w = editingPage()
    await flushPromises()
    vi.mocked(api.get).mockRejectedValueOnce(new TypeError('fetch failed'))
    await button(w, '撤销').trigger('click')
    await flushPromises()
    expect(w.text()).toContain('已保存')
    expect(w.text()).not.toContain('已生成最终成果')
    expect(toastOk).not.toHaveBeenCalled()
    expect(toastWarn).toHaveBeenCalledWith(expect.stringContaining('刷新失败'))
    await button(w, '重新加载').trigger('click')
    await flushPromises()
    expect(vi.mocked(api.post).mock.calls.filter(([p]) => p.includes('/revoke'))).toHaveLength(1)
    w.unmount()
  })

  it('空表单无保护，复核意见、确认人、依据和问题均受保护，写入分别解除', async () => {
    const get = vi.mocked(api.get).getMockImplementation()!
    vi.mocked(api.get).mockImplementation(async path => path.endsWith('/review-issues')
      ? { ...emptyReviewPage, items: [{ id: 'review', state: 'PENDING', question: '争议', revision: 1 }] }
      : get(path))
    const w = editingPage()
    await flushPromises()
    await button(w, '专家复核').trigger('click')
    expect(protectedOnClose()).toBe(false)
    const inputs = w.findAll('section input')
    expect(inputs).toHaveLength(3)
    for (const input of inputs) {
      await input.setValue('说明')
      expect(protectedOnClose()).toBe(true)
      await input.setValue('')
      expect(protectedOnClose()).toBe(false)
    }
    for (const input of inputs) await input.setValue('说明')
    await w.get('textarea').setValue('待核对')
    await button(w, '登记复核意见').trigger('click')
    await flushPromises()
    expect(protectedOnClose()).toBe(true)
    await button(w, '登记待复核事项').trigger('click')
    await flushPromises()
    expect(protectedOnClose()).toBe(false)
    w.unmount()
  })

  it('缺少要素覆盖时阻止最终确认', async () => {
    const get = vi.mocked(api.get).getMockImplementation()!
    vi.mocked(api.get).mockImplementation(async path => path.endsWith('/adjudication-draft')
      ? { ...draft, elements: [] } : get(path))
    const w = editingPage()
    await flushPromises()
    await button(w, '图示').trigger('click')
    expect(button(w, '最终确认并生成结果').attributes('disabled')).toBeDefined()
    w.unmount()
  })
})

it('请求结果不明后仅重新核对，不能因为后续拒绝而断言之前未写入', async () => {
  const w = editingPage()
  await flushPromises()
  await button(w, '图示').trigger('click')
  vi.mocked(api.post).mockRejectedValueOnce(new DOMException('timeout', 'TimeoutError'))
    .mockRejectedValueOnce(Object.assign(new Error('版本冲突'), { status: 412 }))
  for (let i = 0; i < 2; i++) {
    await button(w, '确认已复核图示').trigger('click')
    await flushPromises()
  }
  expect(toastWarn).toHaveBeenCalledTimes(2)
  expect(w.text()).toContain('结果尚未确认')
  await button(w, '刷新').trigger('click')
  await flushPromises()
  expect(w.text()).not.toContain('结果尚未确认')
  w.unmount()
})
