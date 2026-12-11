import { flushPromises, mount } from '@vue/test-utils'
import { beforeEach, expect, it, vi } from 'vitest'
import ResultView from './ResultView.vue'
import { api } from '@/api/client'
const route = vi.hoisted(() => ({ params: { id: 'task' }, query: {} as Record<string, string> }))
vi.mock('vue-router', () => ({ useRoute: () => route }))
vi.mock('@/api/client', () => ({ api: { get: vi.fn() }, errorMessage: (e: Error) => e.message }))
vi.mock('@/stores/toast', () => ({ toastError: vi.fn(), toastOk: vi.fn(), toastWarn: vi.fn() }))
beforeEach(() => {
  vi.clearAllMocks(); route.query = {}
  vi.mocked(api.get).mockImplementation(async path => path === '/tasks/task' ? { name: '历史成果', currentFinalId: null } : path.endsWith('/snapshots') ? [{ snapshotId: 'personal', sourceKind: 'PERSONAL', ownerName: '标注员', valid: true }] : path.includes('/exports?page=') ? { page: 1, total: 1, items: [{ id: 'export', snapshotId: 'old-final', format: 'JSON', state: 'SUCCESS' }] } : { valid: !path.endsWith('/old-final'), result: { provenance: { sourceKind: path.endsWith('/old-final') ? 'FINAL' : 'PERSONAL' } }, graph: null, warnings: [] })
})
it('最终指针已清除时仍可按真实快照引用查阅历史失效成果，导出禁用', async () => {
  route.query.snapshot = 'old-final'
  const w = mount(ResultView, { global: { stubs: { RouterLink: true } } })
  await flushPromises()
  expect(api.get).toHaveBeenCalledWith('/tasks/task/results/old-final')
  expect(w.text()).toContain('历史失效快照（只读）')
  expect(w.findAll('button').find(b => b.text() === '导出 JSON')!.attributes('disabled')).toBeDefined()
  w.unmount()
})
it('个人提交不冒称当前最终成果，导出记录可定位真实归档快照', async () => {
  const w = mount(ResultView, { global: { stubs: { RouterLink: true } } })
  await flushPromises()
  expect(w.text()).toContain('有效个人提交')
  await w.findAll('button').find(b => b.text() === '查阅快照')!.trigger('click')
  await flushPromises()
  expect(api.get).toHaveBeenCalledWith('/tasks/task/results/old-final')
  expect(w.text()).toContain('历史失效快照（只读）')
  w.unmount()
})

it('在已归档版本中展示实际的裁定、复核及替代版本', async () => {
  const old = { snapshotId: 'old', sourceKind: 'FINAL', valid: false }
  vi.mocked(api.get).mockImplementation(async path => {
    if (path === '/tasks/task') return { name: '历史成果', currentFinalId: 'new' }
    if (path.endsWith('/snapshots')) return [old, { ...old, snapshotId: 'new', valid: true }]
    if (path.includes('/exports?page=')) return { page: 1, total: 0, items: [] }
    return { valid: false, graph: null, warnings: [], result: {
      document: { caseMetadata: { caseNo: '测试案号-归档' } }, documentRevision: { revisionNo: 2 },
      validity: { reasonCode: 'ADJUDICATION_CHANGED', replacementSnapshotId: 'new' },
      provenance: { sourceKind: 'FINAL', decisions: [{ id: 'decision', reason: '针对原文采纳', sourceSnapshotId: 'source-42' }],
        reviews: [{ id: 'review', opinion: '维持结论', confirmedPerson: '测试确认人' }] }
    } }
  })
  route.query.snapshot = 'old'
  const w = mount(ResultView, { global: { stubs: { RouterLink: true } } })
  await flushPromises()
  for (const evidence of ['测试案号-归档', '针对原文采纳', 'source-42', '维持结论', '测试确认人']) {
    expect(w.text()).toContain(evidence)
  }
  await w.findAll('button').find(b => b.text().includes('查阅替代版本'))!.trigger('click')
  expect(api.get).toHaveBeenCalledWith('/tasks/task/results/new')
})
