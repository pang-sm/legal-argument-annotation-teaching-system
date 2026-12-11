import { flushPromises, mount } from '@vue/test-utils'
import { expect, it, vi } from 'vitest'
import AdminGuidesView from './AdminGuidesView.vue'
import { api } from '@/api/client'

vi.mock('@/api/client', () => ({
  api: { get: vi.fn(), post: vi.fn() },
  errorMessage: (error: Error) => error.message
}))
vi.mock('@/stores/toast', () => ({ toastOk: vi.fn(), toastError: vi.fn() }))

it('指南文件预览后必须核对才能登记，启用另行发送条件及操作键', async () => {
  const draft = { id: 'd', versionCode: 'v2.1', state: 'DRAFT', revision: 0, sourceName: 'fixture.docx', sourceHash: 'bytes-hash' }
  let registered = false
  vi.mocked(api.get).mockImplementation(async path => path === '/guides/import-template'
    ? { sections: [{ sectionKey: 'scope' }], labels: [{ code: 'SF' }], relationRules: [] }
    : { items: registered ? [draft] : [], total: registered ? 1 : 0 })
  vi.mocked(api.post).mockImplementation(async path => {
    if (path === '/guides/import-preview') {
      return { originalName: 'fixture.docx', sourceHash: 'bytes-hash', suggestedVersion: 'v2.1', text: '合成指南正文',
        parseNote: 'DOCX', warnings: [], truncated: false }
    }
    registered = true
    return draft
  })
  vi.stubGlobal('confirm', vi.fn(() => true))
  const view = mount(AdminGuidesView, { global: { stubs: { RouterLink: true } } })
  try {
    await flushPromises()
    const button = (text: string) => view.findAll('button').find(item => item.text() === text)!
    await button('导入指南源文件').trigger('click')
    const fileInput = view.get('input[type=file]')
    const file = new File(['fixture'], 'fixture.docx')
    Object.defineProperty(fileInput.element, 'files', { value: [file] })
    await fileInput.trigger('change')
    await button('预览原文').trigger('click')
    await flushPromises()
    expect(view.text()).toContain('合成指南正文')
    expect(button('登记草稿').attributes('disabled')).toBeDefined()
    await view.get('input[type=checkbox]').setValue(true)
    await button('登记草稿').trigger('click')
    await flushPromises()
    expect(api.post).toHaveBeenCalledWith('/guides', expect.any(FormData), { idempotencyKey: expect.any(String) })
    expect(api.post).not.toHaveBeenCalledWith('/guides/d/activate', expect.anything(), expect.anything())
    expect(view.text()).toContain('待启用草稿')
    await button('启用').trigger('click')
    await flushPromises()
    expect(api.post).toHaveBeenCalledWith('/guides/d/activate', {}, { ifMatch: 0, idempotencyKey: expect.any(String) })
  } finally {
    view.unmount()
    vi.unstubAllGlobals()
  }
})
