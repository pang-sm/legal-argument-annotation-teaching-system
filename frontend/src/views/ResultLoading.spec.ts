import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import ResultView from './ResultView.vue'
import { api } from '@/api/client'

vi.mock('vue-router', () => ({ useRoute: () => ({ params: { id: 'task' } }) }))
vi.mock('@/api/client', () => ({ api: { get: vi.fn(), post: vi.fn() }, errorMessage: (e: Error) => e.message }))
vi.mock('@/stores/toast', () => ({ toastError: vi.fn(), toastOk: vi.fn(), toastWarn: vi.fn() }))
const first = { result: { document: { title: '第一版正文' } }, graph: null, valid: true, warnings: [] }
beforeEach(() => {
  vi.clearAllMocks()
  vi.mocked(api.get).mockImplementation(async (path) => {
    if (path.endsWith('/snapshots')) return [{ snapshotId: 'first', contentHash: 'hash-one', sourceKind: 'FINAL', valid: true }, { snapshotId: 'second', contentHash: 'hash-two', sourceKind: 'PERSONAL', valid: true }]
    if (path.includes('/exports?page=')) return { page: 1, total: 0, items: [] }
    if (path.endsWith('/results/first')) return structuredClone(first)
    if (path.endsWith('/results/second')) throw new Error('第二版不可访问')
    return { id: 'task' }
  })
})
describe('成果版本切换', () => {
  it('跨窗口失效立即撤下导出资格，已选历史正文仍可核对', async () => {
    const w = mount(ResultView, { global: { stubs: { RouterLink: true } } })
    try {
      await flushPromises()
      vi.mocked(api.get).mockResolvedValueOnce({ id: 'task' })
        .mockResolvedValueOnce([{ snapshotId: 'first', sourceKind: 'FINAL', valid: false }])
      window.dispatchEvent(new Event('lawarg:revalidate'))
      await flushPromises()
      expect(w.text()).toContain('第一版正文')
      expect(w.text()).toContain('历史失效')
      expect(w.findAll('button').find(b => b.text().includes('导出 JSON'))!.attributes('disabled')).toBeDefined()
    } finally { w.unmount() }
  })

  it('加载另一版失败时不能把上一版正文继续显示为当前选中版本', async () => {
    const wrapper = mount(ResultView, { global: { stubs: { RouterLink: true } } })
    await flushPromises()
    expect(wrapper.text()).toContain('第一版正文')
    await wrapper.findAll('.seg-item')[1].trigger('click')
    await flushPromises()
    expect(wrapper.text()).not.toContain('第一版正文')
    expect(wrapper.findAll('button').filter((b) => /导出 JSON|导出 SVG/.test(b.text())).every((b) => b.attributes('disabled') !== undefined)).toBe(true)
  })
})

it('导出成功后记录读取失败，告知文件已生成，重读列表不重新导出', async () => {
  const w = mount(ResultView, { global: { stubs: { RouterLink: true } } })
  await flushPromises()
  const open = vi.spyOn(window, 'open').mockReturnValue(null)
  vi.mocked(api.post).mockResolvedValueOnce({ fileId: 'file' })
  vi.mocked(api.get).mockRejectedValueOnce(new TypeError('fetch failed'))
  await w.findAll('button').find(b => b.text().includes('导出 JSON'))!.trigger('click')
  await flushPromises()
  expect(w.get('[role="alert"]').text()).toContain('JSON 已生成')
  await w.get('[role="alert"] button').trigger('click')
  await flushPromises()
  expect(api.post).toHaveBeenCalledTimes(1)
  expect(w.find('[role="alert"]').exists()).toBe(false)
  open.mockRestore()
  w.unmount()
})

it('已发布示范不得标为个人版，空图只能导出 JSON', async () => {
  vi.mocked(api.get).mockImplementation(async path => {
    if (path.endsWith('/snapshots')) return [{ snapshotId: 'pub', sourceKind: 'DEMO', valid: true }]
    if (path.includes('/exports?page=')) return { page: 1, total: 0, items: [] }
    if (path.endsWith('/results/pub')) return { ...first, result: { provenance: { sourceKind: 'DEMO' } } }
    return { id: 'task', kind: 'DEMO', publishedDemoId: 'pub', demoState: 'PUBLISHED', unifiedConfirmed: true }
  })
  const w = mount(ResultView, { global: { stubs: { RouterLink: true } } })
  await flushPromises()
  expect(w.text()).not.toContain('有效个人提交')
  expect(w.text()).toContain('已发布示范')
  const svg = w.findAll('button').find(b => b.text() === '导出 SVG')!
  expect(svg.attributes('disabled')).toBeDefined()
  svg.element.dispatchEvent(new MouseEvent('click'))
  expect(api.post).not.toHaveBeenCalled()
  expect(w.findAll('button').find(b => b.text() === '导出 JSON')!.attributes('disabled')).toBeUndefined()
  w.unmount()
})

it('结果读取时已失效的当前最终版同时更新流程、归档和导出状态', async () => {
  vi.mocked(api.get).mockImplementation(async path => {
    if (path.endsWith('/snapshots')) return [{ snapshotId: 'final', sourceKind: 'FINAL', valid: true }]
    if (path.includes('/exports?page=')) return { page: 1, total: 0, items: [] }
    if (path.endsWith('/results/final')) return { ...first, valid: false, result: { provenance: { sourceKind: 'FINAL' } } }
    return { id: 'task', kind: 'FORMAL', finalExists: true, currentFinalId: 'final', unifiedConfirmed: true }
  })
  const w = mount(ResultView, { global: { stubs: { RouterLink: true } } })
  await flushPromises()
  expect(w.text()).not.toContain('最终成果有效')
  expect(w.get('.seg-item').text()).toContain('历史失效')
  expect(w.findAll('button').find(b => b.text() === '导出 JSON')!.attributes('disabled')).toBeDefined()
  w.unmount()
})

it('导出时被服务端判定已失效，立即撤下当前有效状态，禁止再次写入', async () => {
  vi.mocked(api.get).mockResolvedValueOnce({ id: 'task', kind: 'FORMAL', finalExists: true, currentFinalId: 'first', unifiedConfirmed: true })
  vi.mocked(api.post).mockRejectedValueOnce(Object.assign(new Error('快照失效'), { status: 409, code: 'STALE_RESULT' }))
  const w = mount(ResultView, { global: { stubs: { RouterLink: true } } })
  await flushPromises()
  const json = w.findAll('button').find(b => b.text() === '导出 JSON')!
  await json.trigger('click')
  await flushPromises()
  expect(w.text()).not.toContain('最终成果有效')
  expect(w.get('.seg-item').text()).toContain('历史失效')
  expect(json.attributes('disabled')).toBeDefined()
  w.unmount()
})

it('切换回同一快照时旧请求晚到不能覆盖最新失效状态', async () => {
  const w = mount(ResultView, { global: { stubs: { RouterLink: true } } })
  await flushPromises()
  let resolveOld!: (data: unknown) => void
  vi.mocked(api.get).mockImplementationOnce(() => new Promise(resolve => { resolveOld = resolve }))
    .mockResolvedValueOnce(structuredClone(first))
    .mockResolvedValueOnce({ ...first, valid: false })
  const [a, b] = w.findAll('.seg-item')
  await b.trigger('click')
  await a.trigger('click')
  await b.trigger('click')
  await flushPromises()
  resolveOld(structuredClone(first))
  await flushPromises()
  expect(w.text()).toContain('历史失效快照（只读）')
  expect(w.findAll('button').find(b => b.text() === '导出 JSON')!.attributes('disabled')).toBeDefined()
  w.unmount()
})
