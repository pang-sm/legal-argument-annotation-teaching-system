import { flushPromises, mount } from '@vue/test-utils'
import { afterEach, expect, it, vi } from 'vitest'
import GuideView from './GuideView.vue'
import { api } from '@/api/client'
vi.mock('@/api/client', () => ({ api: { get: vi.fn() }, errorMessage: (e: Error) => e.message }))
vi.mock('@/stores/toast', () => ({ toastError: vi.fn() }))
afterEach(() => { window.history.replaceState({}, '', '/'); vi.clearAllMocks() })
it('指定版本读取真实历史指南，完整正文保留且内部节键不显示', async () => {
  window.history.replaceState({}, '', '/guide?version=frozen-v1')
  vi.mocked(api.get).mockResolvedValue({ versionId: 'frozen-v1', versionCode: 'v1.2', sections: [{ id: 'entry', sectionKey: 'internal_key', title: '2.3 文本颗粒度', body: '真实指南第一段\n真实指南第二段' }], labels: [] })
  const w = mount(GuideView, { global: { stubs: { RouterLink: true } } })
  await flushPromises()
  expect(api.get).toHaveBeenCalledWith('/guides/frozen-v1')
  expect(w.text()).toContain('真实指南第一段\n真实指南第二段')
  expect(w.text()).not.toContain('internal_key')
  expect(w.text()).toContain('指定版本')
  expect(w.find('.guide-sidebar').exists()).toBe(true)
  w.unmount()
})

it('引用章节在正文加载并挂载后定位，不与附加字典重复ID', async () => {
  window.history.replaceState({}, '', '/guide?version=frozen-v1#guide-relations')
  const scroll = vi.fn()
  Object.defineProperty(HTMLElement.prototype, 'scrollIntoView', { configurable: true, value: scroll })
  vi.mocked(api.get).mockResolvedValue({ versionId: 'frozen-v1', versionCode: 'v1.2', sections: [{ id: 'entry', sectionKey: 'relations', title: '5.1 五种关系类型', body: '绑定版本真实正文' }], labels: [] })
  const w = mount(GuideView, { attachTo: document.body, global: { stubs: { RouterLink: true } } })
  await flushPromises()
  expect(document.querySelectorAll('#guide-relations')).toHaveLength(1)
  expect(scroll).toHaveBeenCalledWith({ block: 'start' })
  w.unmount()
  delete (HTMLElement.prototype as any).scrollIntoView
})
