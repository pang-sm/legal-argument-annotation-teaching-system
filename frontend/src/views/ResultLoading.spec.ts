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
    if (path.endsWith('/results/first')) return first
    if (path.endsWith('/results/second')) throw new Error('第二版不可访问')
    return { id: 'task' }
  })
})
describe('成果版本切换', () => {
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
