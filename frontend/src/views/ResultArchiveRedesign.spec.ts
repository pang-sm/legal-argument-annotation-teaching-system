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
  vi.mocked(api.get).mockImplementation(async path => path === '/tasks/task' ? { name: '历史成果', currentFinalId: null } : path.endsWith('/snapshots') ? [{ snapshotId: 'personal', sourceKind: 'PERSONAL', ownerName: '标注员', valid: true }] : path.endsWith('/exports') ? [{ id: 'export', snapshotId: 'old-final', format: 'JSON', state: 'SUCCESS' }] : { valid: !path.endsWith('/old-final'), result: { provenance: { sourceKind: path.endsWith('/old-final') ? 'FINAL' : 'PERSONAL' } }, graph: null, warnings: [] })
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
