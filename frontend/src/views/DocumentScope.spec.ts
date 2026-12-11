import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import DocumentsView from './DocumentsView.vue'
import { api } from '@/api/client'

vi.mock('vue-router', () => ({ useRouter: () => ({ push: vi.fn() }) }))
vi.mock('@/api/client', () => ({ api: { get: vi.fn(), form: vi.fn(), post: vi.fn() }, errorMessage: (e: Error) => e.message }))
vi.mock('@/stores/toast', () => ({ toastError: vi.fn(), toastOk: vi.fn(), toastWarn: vi.fn() }))
beforeEach(() => {
  vi.clearAllMocks()
  vi.mocked(api.get).mockImplementation(async (path) => path === '/guides?state=ACTIVE' ? { items: [] } : path === '/documents/mine' ? { items: [] } : [])
  vi.mocked(api.form).mockResolvedValue({ documentId: 'doc', revisionId: 'rev', title: '测试', frozenText: '甲𠀀，乙。', textLengthCp: 5, candidateStartCp: 0, candidateEndCp: 5, warnings: [], answerPublic: true })
  vi.mocked(api.post).mockResolvedValue({ id: 'scope' })
})
describe('人工确认范围', () => {
  it('修改已确认边界后必须重新确认，不能用旧scope创建任务', async () => {
    const wrapper = mount(DocumentsView)
    await flushPromises()
    await wrapper.get('textarea').setValue('甲𠀀，乙。')
    await wrapper.findAll('button').find((b) => b.text() === '导入并识别范围')!.trigger('click')
    await flushPromises()
    await wrapper.findAll('button').find((b) => b.text() === '确认该范围')!.trigger('click')
    await flushPromises()
    expect(wrapper.text()).toContain('范围已确认')
    await wrapper.findAll('input[type="number"]')[1].setValue(3)
    expect(wrapper.text()).not.toContain('范围已确认')
    expect(wrapper.text()).toContain('确认裁判理由范围后即可创建任务')
    expect(wrapper.find('.text-frame').text()).toBe('甲𠀀，')
  })
})
