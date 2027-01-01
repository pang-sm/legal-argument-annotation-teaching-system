import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import DocumentsView from './DocumentsView.vue'
import { api } from '@/api/client'
import { session } from '@/stores/session'

vi.mock('vue-router', () => ({ useRouter: () => ({ push: vi.fn() }) }))
vi.mock('@/api/client', () => ({ api: { get: vi.fn(), form: vi.fn(), post: vi.fn() }, errorMessage: (e: Error) => e.message }))
vi.mock('@/stores/toast', () => ({ toastError: vi.fn(), toastOk: vi.fn(), toastWarn: vi.fn() }))
beforeEach(() => {
  vi.clearAllMocks()
  session.user = { userId: 'c', displayName: '创建者', loginName: 'creator', csrfToken: '', roles: ['CREATOR'] }
  vi.mocked(api.get).mockImplementation(async (path) => path === '/guides?state=ACTIVE' ? { items: [] } : path === '/documents/mine' ? { items: [] } : [])
  vi.mocked(api.form).mockResolvedValue({ documentId: 'doc', revisionId: 'rev', title: '测试', frozenText: '甲𠀀，乙。', textLengthCp: 5, candidateStartCp: 0, candidateEndCp: 5, warnings: [], answerPublic: true })
  vi.mocked(api.post).mockResolvedValue({ id: 'scope' })
})
afterEach(() => { session.user = null })

async function importText() {
  const w = mount(DocumentsView)
  await flushPromises()
  await w.get('.methods button:last-child').trigger('click')
  await w.get('.manual textarea').setValue('甲𠀀，乙。')
  await w.get('footer .primary').trigger('click')
  await flushPromises()
  return w
}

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
    await wrapper.get('.config .soft').trigger('click')
    await wrapper.findAll('input[type="number"]')[1].setValue(3)
    expect(wrapper.text()).not.toContain('范围已确认')
    expect(wrapper.text()).toContain('确认裁判理由范围后即可创建任务')
    expect(wrapper.find('.text-frame').text()).toBe('甲𠀀，')
    wrapper.unmount()
  })

  it('跨高亮边界按码点选区，确认时提交修订号，冲突后停止创建', async () => {
    vi.mocked(api.form).mockResolvedValueOnce({ documentId: 'doc', revisionId: 'rev', revisionNo: 4, title: '测试',
      frozenText: '甲𠀀，乙。', textLengthCp: 5, candidateStartCp: 2, candidateEndCp: 4, warnings: [] })
    const w = mount(DocumentsView, { attachTo: document.body })
    await flushPromises()
    await w.get('.methods button:last-child').trigger('click')
    await w.get('.manual textarea').setValue('甲𠀀，乙。')
    await w.get('footer .primary').trigger('click')
    await flushPromises()
    const text = w.get('.original')
    const range = document.createRange()
    range.setStart(text.element.firstChild!, 1)
    range.setEnd(text.get('mark').element.firstChild!, 1)
    window.getSelection()!.addRange(range)
    await text.trigger('mouseup')
    expect(w.get('.reason-preview').text()).toBe('𠀀，')
    vi.mocked(api.post).mockRejectedValueOnce(Object.assign(new Error('版本冲突'), { status: 412 }))
    await w.get('footer .primary').trigger('click')
    await flushPromises()
    expect(api.post).toHaveBeenCalledWith('/documents/doc/scopes', { revisionId: 'rev', startCp: 1, endCp: 3 },
      { ifMatch: 4, idempotencyKey: expect.any(String) })
    expect(w.get('footer .primary').attributes('disabled')).toBeDefined()
    expect(w.text()).toContain('修订已更新')
    w.unmount()
  })

  it('公开答案仅可建示范，核对相同范围不重复写入并保留人员', async () => {
    vi.mocked(api.get).mockImplementation(async path => path.startsWith('/guides') ? { items: [{ id: 'g' }] }
      : path.startsWith('/directory') ? [{ id: 'u', displayName: '测试用户' }] : { items: [] })
    const w = await importText()
    await w.get('footer .primary').trigger('click')
    await flushPromises()
    expect(w.get('.columns option[value="FORMAL"]').attributes('disabled')).toBeDefined()
    await w.get('.people button').trigger('click')
    await w.get('.config .inside > label select').setValue('u')
    await w.get('footer .soft').trigger('click')
    await w.get('footer .primary').trigger('click')
    expect(w.get('.people button').attributes('aria-pressed')).toBe('true')
    expect(api.post).toHaveBeenCalledTimes(1)
    await w.get('footer .primary').trigger('click')
    expect(api.post).toHaveBeenLastCalledWith('/tasks', expect.objectContaining({
      kind: 'DEMO', annotatorIds: ['u'], adjudicatorId: 'u', guideVersionId: 'g', scopeId: 'scope'
    }), { idempotencyKey: expect.any(String) })
    w.unmount()
  })

  it('仅双角色显示批量上传，失败时仅重试失败文件并保留幂等键', async () => {
    const w = mount(DocumentsView)
    await flushPromises()
    expect(w.text()).not.toContain('批量上传')
    session.user!.roles = ['ADMIN', 'CREATOR']
    await flushPromises()
    await w.get('.methods button:nth-child(2)').trigger('click')
    const input = w.get('.drop input')
    const files = ['甲', '乙'].map(title => new File([title], title + '.txt'))
    Object.defineProperty(input.element, 'files', { value: files })
    await input.trigger('change')
    vi.mocked(api.form).mockRejectedValueOnce(new Error('导入失败'))
    await w.get('footer .primary').trigger('click')
    await flushPromises()
    expect(w.findAll('.batch-row button')).toHaveLength(1)
    expect(w.text()).toContain('导入失败')
    await w.get('footer .primary').trigger('click')
    await flushPromises()
    const calls = vi.mocked(api.form).mock.calls
    expect(calls).toHaveLength(3)
    expect(calls[0][2]?.idempotencyKey).toBeTruthy()
    expect(calls[0][2]).toEqual(calls[2][2])
    expect(calls[0][2]).not.toEqual(calls[1][2])
    expect(w.findAll('.batch-row button')).toHaveLength(2)
    w.unmount()
  })
})
