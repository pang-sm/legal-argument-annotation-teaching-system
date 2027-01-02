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

it('检索跨越命题筛选，安全高亮指南文本，清空后恢复完整目录', async () => {
  vi.mocked(api.get).mockResolvedValue({
    versionCode: 'v3', sections: [{ sectionKey: 'scope', title: '范围', body: '<img>原文' }],
    labels: [
      { code: 'SF', proposition: true, baseType: 'SF', definition: '事实' },
      { code: 'JG', proposition: false, definition: '结构' }
    ]
  })
  const w = mount(GuideView)
  await flushPromises()
  await w.findAll('.filters button')[1].trigger('click')
  expect(w.findAll('tbody tr')).toHaveLength(1)
  const search = w.get('input[type="search"]')
  await search.setValue('结构')
  expect(w.get('mark').text()).toBe('结构')
  expect(w.find('#guide-scope').exists()).toBe(false)
  await search.setValue('<img>')
  expect(w.find('img').exists()).toBe(false)
  expect(w.get('mark').text()).toBe('<img>')
  await w.get('.jump a').trigger('click')
  await flushPromises()
  expect(window.location.hash).toBe('#guide-label-dictionary')
  expect((search.element as HTMLInputElement).value).toBe('')
  expect(w.findAll('tbody tr')).toHaveLength(2)
  w.unmount()
})

it('指定版本被拒绝时保留错误，不回退到生效版本', async () => {
  window.history.replaceState({}, '', '/guide?version=draft')
  vi.mocked(api.get).mockRejectedValueOnce(new Error('无权读取草稿'))
  const w = mount(GuideView)
  await flushPromises()
  expect(w.get('[role="alert"]').text()).toContain('无权读取草稿')
  expect(api.get).toHaveBeenCalledTimes(1)
  expect(w.find('#paper').exists()).toBe(false)
  w.unmount()
})

it('按需读取归档版本并分页，保留版本 ID', async () => {
  vi.mocked(api.get)
    .mockResolvedValueOnce({ sections: [], labels: [] })
    .mockResolvedValueOnce({ items: [], total: 21 })
    .mockResolvedValueOnce({ items: [{ id: 'archived', versionCode: 'v1' }], total: 21 })
  const w = mount(GuideView)
  await flushPromises()
  expect(api.get).toHaveBeenCalledTimes(1)
  Object.defineProperty(w.get('dialog').element, 'showModal', { value: vi.fn() })
  await w.get('.mast button').trigger('click')
  await flushPromises()
  await w.findAll('dialog nav button')[1].trigger('click')
  await flushPromises()
  expect(api.get).toHaveBeenLastCalledWith('/guides?state=ARCHIVED&page=2&pageSize=20')
  expect(w.get('dialog li a').attributes('href')).toBe('/guide?version=archived')
  w.unmount()
})

it('旧版本从正文提取关系图示，新版本优先使用结构化规则', async () => {
  const sections = [{ sectionKey: 'relations', title: '关系', body: '支持关系 S：有序二元。\n\n组合关系 J：共同支持。' }]
  vi.mocked(api.get)
    .mockResolvedValueOnce({ sections, labels: [], relationRules: [] })
    .mockResolvedValueOnce({ sections, labels: [], relationRules: [
      { code: 'A', ordered: true, minimumArguments: 2, maximumArguments: 2, definition: '本版反对规则' }
    ] })
  const legacy = mount(GuideView)
  await flushPromises()
  await legacy.findAll('figure button')[1].trigger('click')
  expect(legacy.get('figcaption').text()).toBe('共同支持。')
  legacy.unmount()
  const current = mount(GuideView)
  await flushPromises()
  expect(current.findAll('figure button')).toHaveLength(1)
  expect(current.get('figcaption').text()).toContain('本版反对规则')
  current.unmount()
})
