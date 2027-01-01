import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { enableAutoUnmount, flushPromises, mount, type VueWrapper } from '@vue/test-utils'
import WorkbenchView from './WorkbenchView.vue'
import { api } from '@/api/client'

enableAutoUnmount(afterEach)

vi.mock('vue-router', () => ({ useRoute: () => ({ params: { id: 'work' } }), useRouter: () => ({}) }))
vi.mock('@/api/client', () => ({ api: { get: vi.fn(), put: vi.fn(), post: vi.fn() }, errorMessage: (e: Error) => e.message }))
vi.mock('@/stores/toast', () => ({ toastError: vi.fn(), toastOk: vi.fn(), toastWarn: vi.fn() }))
const definition = '个别规范判断：针对本案特定当事人的权利义务作出规范性判断，保留完整指南释义。'
const task = { name: '真实接口任务', guideVersionId: 'guide', unifiedConfirmed: true, canAnnotate: true }
const segments = [1, 2, 3].map(i => ({ segmentId: `s${i}`, ordinal: i, quote: `证据${i}。`, startCp: i - 1, endCp: i }))
const child = { id: 'shared', kind: 'J', args: [{ segmentId: 's1' }, { segmentId: 's2' }] }
const draft = { revision: 3, segVersionId: 'seg', guideVersionId: 'guide', segments, elements: segments.map(s => ({ segmentId: s.segmentId, labelCode: 'SM' })), relationNodes: [child], roots: ['shared'], expressions: ['J(P1, P2)'], graph: null, warnings: [], validity: 'VALID' }
function button(w: VueWrapper, text: string) {
  const b = w.findAll('button').find(b => b.text() === text)
  if (!b) throw new Error(`缺少按钮 ${text}`)
  return b
}
async function render() {
  const w = mount(WorkbenchView, { global: { stubs: { RouterLink: true } } })
  await flushPromises()
  return w
}
beforeEach(() => {
  vi.clearAllMocks()
  vi.mocked(api.get).mockImplementation(async path => structuredClone(path.endsWith('/drafts/me') ? draft : path.includes('segmentation-proposals') ? { revision: 1, state: 'DRAFT', reasonText: '甲，乙。', reasonLengthCp: 4, spans: [{ startCp: 0, endCp: 4 }] } : path.includes('/guides/') ? { labels: [{ code: 'SM', proposition: true, definition }] } : task))
  vi.mocked(api.put).mockResolvedValue(structuredClone(draft) as any)
})

describe('工作台阶段工作区', () => {
  it('非论证成分不能作为关系参数，保留已选参数供修正', async () => {
    const original = vi.mocked(api.get).getMockImplementation()!
    vi.mocked(api.get).mockImplementation(async path => {
      if (path.includes('/guides/')) return { labels: [{ code: 'SM', proposition: true }, { code: 'IS', proposition: false }] }
      if (path.endsWith('/drafts/me')) return { ...structuredClone(draft),
        elements: draft.elements.map(e => e.segmentId === 's3' ? { ...e, labelCode: 'IS' } : e) }
      return original(path)
    })
    const w = await render()
    try {
      await button(w, '③ 关系标注').trigger('click')
      const select = w.get('select[aria-label="添加命题片段参数"]')
      await select.setValue('s1')
      await select.setValue('s3')
      expect(button(w, '添加 S 关系').attributes('disabled')).toBeDefined()
      expect(w.get('.builder-preview').text()).toContain('IS')
      await w.get('[aria-label="移除参数 2"]').trigger('click')
      await select.setValue('s2')
      expect(button(w, '添加 S 关系').attributes('disabled')).toBeUndefined()
    } finally {
      w.unmount()
    }
  })

  it('仅选参数即保护未完成关系，保存其余草稿和跨阶段查看都不允许遗漏提交', async () => {
    vi.mocked(api.put).mockImplementation(async (_, body, revision) => ({
      ...structuredClone(draft), ...(body as object), revision: Number(revision) + 1
    }))
    const w = await render()
    try {
      await button(w, '③ 关系标注').trigger('click')
      await w.get('select[aria-label="添加子关系参数"]').setValue('shared')
      await w.get('select[aria-label="添加命题片段参数"]').setValue('s3')
      await button(w, '提交独立结果').trigger('click')
      button(w, '提交独立结果').element.dispatchEvent(new MouseEvent('click'))
      expect(api.post).not.toHaveBeenCalled()
      expect(button(w, '提交独立结果').attributes('disabled')).toBeDefined()
      expect(w.get('.wb-save-status').text()).toContain('尚未添加')
      await button(w, '保存草稿').trigger('click')
      await flushPromises()
      expect(api.put).toHaveBeenCalledWith('/tasks/work/drafts/me', expect.objectContaining({
        segVersionId: 'seg', guideVersionId: 'guide', relationNodes: [child], roots: ['shared']
      }), 3)
      await button(w, '④ 图示审查').trigger('click')
      expect(w.text()).toContain('尚未添加')
      expect(button(w, '提交独立结果').attributes('disabled')).toBeDefined()
      const leaving = new Event('beforeunload', { cancelable: true })
      window.dispatchEvent(leaving)
      expect(leaving.defaultPrevented).toBe(true)
      await button(w, '③ 关系标注').trigger('click')
      expect(w.get('.member-row').text()).toContain('J(P1, P2)')
      await button(w, '添加 S 关系').trigger('click')
      expect(w.get('.wb-save-status').text()).toContain('未保存修改')
      expect(button(w, '提交独立结果').attributes('disabled')).toBeDefined()
      await button(w, '保存草稿').trigger('click')
      await flushPromises()
      expect(api.put).toHaveBeenLastCalledWith('/tasks/work/drafts/me', expect.objectContaining({
        relationNodes: [child, expect.objectContaining({ kind: 'S', args: [{ relationId: 'shared' }, { segmentId: 's3' }] })]
      }), 4)
      expect(button(w, '提交独立结果').attributes('disabled')).toBeUndefined()
    } finally {
      w.unmount()
    }
  })

  it.each([
    ['② 要素类型', '提交独立结果', '独立结果', '保存草稿'],
    ['① 文本切割', '提交切割提案', '切割提案', '保存切割']
  ])('%s 提交成功后刷新失败只允许重新读取，同一版本不会再次提交', async (stage, submit, name, save) => {
    const w = await render()
    try {
      await button(w, stage).trigger('click')
      vi.mocked(api.post).mockResolvedValueOnce({ state: 'SUBMITTED', revision: 2 })
      vi.mocked(api.get).mockRejectedValueOnce(new Error('读取中断'))
      await button(w, submit).trigger('click')
      await flushPromises()
      expect(w.text()).toContain(name + '已提交')
      expect(w.text()).toContain('刷新失败')
      expect(button(w, submit).attributes('disabled')).toBeDefined()
      expect(button(w, save).attributes('disabled')).toBeDefined()
      const reads = vi.mocked(api.get).mock.calls.length
      await button(w, '重新加载' + name).trigger('click')
      await flushPromises()
      expect(vi.mocked(api.get).mock.calls.length).toBeGreaterThan(reads)
      expect(w.text()).not.toContain('刷新失败')
      await button(w, submit).trigger('click')
      expect(api.post).toHaveBeenCalledTimes(1)
      expect(api.put).not.toHaveBeenCalled()
    } finally {
      w.unmount()
    }
  })

  it('独立提交结果不确定时冻结编辑并原键重试，刷新任务失败只重读，另存新修订后才允许再提交', async () => {
    const w = await render()
    try {
      await button(w, '② 要素类型').trigger('click')
      vi.mocked(api.post).mockRejectedValueOnce(new DOMException('超时', 'TimeoutError')).mockResolvedValueOnce({})
      await button(w, '提交独立结果').trigger('click')
      await flushPromises()
      expect(w.text()).toContain('提交结果待确认')
      expect(button(w, '保存草稿').attributes('disabled')).toBeDefined()
      expect(w.get('.tag-btn').attributes('disabled')).toBeDefined()
      vi.mocked(api.get).mockResolvedValueOnce({ ...draft, submitted: true }).mockRejectedValueOnce(new Error('任务刷新中断'))
      await button(w, '提交独立结果').trigger('click')
      await flushPromises()
      const first = vi.mocked(api.post).mock.calls[0]
      expect(first).toEqual(['/tasks/work/submissions', { segVersionId: 'seg' }, { ifMatch: 3, idempotencyKey: expect.any(String) }])
      expect(vi.mocked(api.post).mock.calls).toEqual([first, first])
      expect(w.text()).toContain('刷新失败')
      await button(w, '重新加载独立结果').trigger('click')
      await flushPromises()
      expect(button(w, '提交独立结果').attributes('disabled')).toBeDefined()
      await w.get('textarea').setValue('另存命题')
      vi.mocked(api.put).mockResolvedValueOnce({ ...draft, revision: 4, submitted: true })
      await button(w, '保存草稿').trigger('click')
      await flushPromises()
      await button(w, '提交独立结果').trigger('click')
      await flushPromises()
      expect(vi.mocked(api.post).mock.calls[2][2]).toMatchObject({ ifMatch: 4, idempotencyKey: expect.not.stringMatching(first[2]!.idempotencyKey!) })
    } finally {
      w.unmount()
    }
  })

  it('切割提交连点只写一次，首次超时后重试遭拒仍保留原键与提案版本', async () => {
    const w = await render()
    try {
      let timeout!: (reason: Error) => void
      vi.mocked(api.post).mockImplementationOnce(() => new Promise((_, reject) => { timeout = reject }))
        .mockRejectedValueOnce(Object.assign(new Error('会话过期'), { status: 403 }))
        .mockResolvedValueOnce({ state: 'SUBMITTED', revision: 2 })
      const submit = button(w, '提交切割提案')
      await submit.trigger('click')
      submit.element.dispatchEvent(new MouseEvent('click'))
      expect(api.post).toHaveBeenCalledTimes(1)
      timeout(new DOMException('超时', 'TimeoutError'))
      await flushPromises()
      await submit.trigger('click')
      await flushPromises()
      expect(w.text()).toContain('提交结果待确认')
      expect(button(w, '恢复为整段').attributes('disabled')).toBeDefined()
      await submit.trigger('click')
      await flushPromises()
      const first = vi.mocked(api.post).mock.calls[0]
      expect(first).toEqual(['/tasks/work/segmentation-proposals/me/submit', {}, { ifMatch: 1, idempotencyKey: expect.any(String) }])
      expect(vi.mocked(api.post).mock.calls).toEqual([first, first, first])
      expect(w.text()).not.toContain('提交结果待确认')
    } finally {
      w.unmount()
    }
  })

  it('根子树选择来自当前真实根关系，并传给权威图的高亮与聚焦', async () => {
    const w = await render()
    await button(w, '④ 图示审查').trigger('click')
    const picker = w.get('select[aria-label="按根子树定位"]')
    expect(picker.text()).toContain('J(P1, P2)')
    await picker.setValue('shared')
    expect(w.findComponent({ name: 'GraphCanvas' }).props('highlight')).toBe('shared')
    expect(api.put).not.toHaveBeenCalled()
    w.unmount()
  })
  it('切割和要素阶段不渲染空图，完整显示指南释义且只保留公共保存操作', async () => {
    const w = await render()
    expect(w.find('.wb-right').exists()).toBe(false)
    expect(w.findAll('button').filter(b => b.text() === '提交切割提案')).toHaveLength(1)
    expect(w.findAll('button').some(b => b.text() === '在此段拆分')).toBe(true)
    await button(w, '② 要素类型').trigger('click')
    expect(w.find('.tag-btn').text()).toContain('SM')
    expect(w.find('.tag-btn').text()).toContain('个别规范判断')
    expect(w.find('.label-definition-panel').text()).toContain(definition)
    expect(w.find('.wb-right').exists()).toBe(false)
    expect(w.findAll('button').filter(b => b.text() === '保存草稿')).toHaveLength(1)
    expect(w.find('.wb-left .seg-item').element.tagName).toBe('BUTTON')
  })

  it.each(['S', 'A', 'M'])('%s 换向只交换两个参数，并保存共享子关系引用', async kind => {
    const w = await render()
    await button(w, '③ 关系标注').trigger('click')
    await w.find(`.kind-${kind}`).trigger('click')
    await w.find('select[aria-label="添加子关系参数"]').setValue('shared')
    await w.find('select[aria-label="添加命题片段参数"]').setValue('s3')
    await button(w, '调换参数方向').trigger('click')
    await button(w, `添加 ${kind} 关系`).trigger('click')
    await button(w, '保存草稿').trigger('click')
    const payload = vi.mocked(api.put).mock.calls[0][1] as any
    expect(payload.relationNodes[0]).toEqual(child)
    expect(payload.relationNodes[1]).toEqual(expect.objectContaining({ kind, args: [{ segmentId: 's3' }, { relationId: 'shared' }] }))
    expect(payload.roots).toContain('shared')
  })

  it.each(['J', 'I'])('%s 保留多成员能力且不提供有向交换', async kind => {
    const w = await render()
    await button(w, '③ 关系标注').trigger('click')
    await w.find(`.kind-${kind}`).trigger('click')
    for (const id of ['s1', 's2', 's3']) await w.find('select[aria-label="添加命题片段参数"]').setValue(id)
    expect(w.findAll('button').some(b => b.text() === '调换参数方向')).toBe(false)
    const confirmIdentity = vi.spyOn(window, 'confirm').mockReturnValue(true)
    await button(w, `添加 ${kind} 关系`).trigger('click')
    if (kind === 'I') expect(confirmIdentity).toHaveBeenCalledWith(expect.stringContaining('J(P1, P2) → J(P3, P3)'))
    else expect(confirmIdentity).not.toHaveBeenCalled()
    confirmIdentity.mockRestore()
    await button(w, '保存草稿').trigger('click')
    const payload = vi.mocked(api.put).mock.calls[0][1] as any
    expect(payload.relationNodes[1].args).toEqual([{ segmentId: 's1' }, { segmentId: 's2' }, { segmentId: 's3' }])
  })

  it('新关系引用历史嵌套同一组时使用最大命题序号', async () => {
    const inner = { id: 'inner', kind: 'I', args: [{ segmentId: 's1' }, { segmentId: 's2' }] }
    const outer = { id: 'outer', kind: 'I', args: [{ relationId: 'inner' }, { segmentId: 's3' }] }
    vi.mocked(api.get).mockImplementation(async path => path.endsWith('/drafts/me')
      ? { ...structuredClone(draft), segments: [...segments, { ...segments[2], segmentId: 's4', ordinal: 4 }],
          relationNodes: [inner, outer], roots: ['outer'] } as any
      : path.includes('segmentation-proposals') ? { revision: 1, spans: [] } as any : task as any)
    const w = await render()
    await button(w, '③ 关系标注').trigger('click')
    await w.find('.kind-S').trigger('click')
    await w.get('select[aria-label="添加命题片段参数"]').setValue('s1')
    await w.get('select[aria-label="添加命题片段参数"]').setValue('s4')
    await button(w, '添加 S 关系').trigger('click')
    await button(w, '保存草稿').trigger('click')
    const payload = vi.mocked(api.put).mock.calls[0][1] as any
    expect(payload.relationNodes[1]).toEqual(outer)
    expect(payload.relationNodes[2].args).toEqual([{ segmentId: 's3' }, { segmentId: 's4' }])
  })

  it('切换有向关系时不丢弃额外参数，必须先移除多余成员', async () => {
    const w = await render()
    await button(w, '③ 关系标注').trigger('click')
    await w.find('.kind-J').trigger('click')
    for (const id of ['s1', 's2', 's3']) await w.find('select[aria-label="添加命题片段参数"]').setValue(id)
    await w.find('.kind-S').trigger('click')
    expect(w.findAll('.member-row')).toHaveLength(3)
    expect(button(w, '调换参数方向').attributes('disabled')).toBeDefined()
    expect(button(w, '添加 S 关系').attributes('disabled')).toBeDefined()
  })

  it('删除构建器中引用的子关系后保留可移除的失效参数，不造成页面崩溃', async () => {
    const w = await render()
    await button(w, '③ 关系标注').trigger('click')
    await w.find('select[aria-label="添加子关系参数"]').setValue('shared')
    await button(w, '删除').trigger('click')
    expect(w.find('.member-row').text()).toContain('关系已删除')
    await w.find('button[aria-label="移除参数 1"]').trigger('click')
    expect(w.findAll('.member-row').every(row => row.text().includes('使用上方选择器添加参数'))).toBe(true)
  })

  it('关系速查可折叠，图示审查移除重复列表并仍可由图定位所选证据', async () => {
    const w = await render()
    await button(w, '③ 关系标注').trigger('click')
    await button(w, '收起命题速查').trigger('click')
    expect(w.find('.wb-left').exists()).toBe(false)
    await button(w, '展开命题速查').trigger('click')
    expect(w.find('.wb-left').exists()).toBe(true)
    await button(w, '④ 图示审查').trigger('click')
    expect(w.find('.wb-left').exists()).toBe(false)
    expect(w.find('.wb-mid .seg-list').exists()).toBe(false)
    w.findComponent({ name: 'GraphCanvas' }).vm.$emit('select-segment', 's3')
    await w.vm.$nextTick()
    expect(w.find('.graph-evidence').text()).toContain('证据3。')
    expect(w.findAll('button').filter(b => b.text() === '提交独立结果')).toHaveLength(1)
  })

  it('切割保存失败持久展示，切换阶段保留错误和本地边界，重试仍绑定原修订', async () => {
    const w = await render()
    await button(w, '恢复为整段').trigger('click')
    vi.mocked(api.put).mockRejectedValueOnce(new Error('切割保存网络中断'))
    await button(w, '保存切割').trigger('click')
    await flushPromises()
    expect(w.find('.proposal-save-error[role="alert"]').text()).toContain('切割保存网络中断')
    await button(w, '② 要素类型').trigger('click')
    expect(w.find('.proposal-save-error').exists()).toBe(true)
    await button(w, '立即重试保存切割').trigger('click')
    await flushPromises()
    expect(vi.mocked(api.put).mock.calls.map(call => call.slice(1))).toEqual([
      [{ spans: [{ startCp: 0, endCp: 4 }] }, 1],
      [{ spans: [{ startCp: 0, endCp: 4 }] }, 1]
    ])
    expect(w.find('.proposal-save-error').exists()).toBe(false)
  })

  it('409 草稿保存保留本地命题与嵌套关系，复制实际备份且不静默取新版本', async () => {
    const copy = vi.fn().mockResolvedValue(undefined)
    Object.defineProperty(navigator, 'clipboard', { configurable: true, value: { writeText: copy } })
    const w = await render()
    const initialReads = vi.mocked(api.get).mock.calls.length
    await button(w, '② 要素类型').trigger('click')
    await w.find('textarea').setValue('本地保留的命题')
    vi.mocked(api.put).mockRejectedValueOnce(Object.assign(new Error('修订不匹配'), { status: 409 }))
    await button(w, '保存草稿').trigger('click')
    await flushPromises()
    expect(w.find('.draft-save-error[role="alert"]').text()).toContain('旧版本')
    expect(w.find('.draft-save-error').text()).toContain('本地修改已保留')
    expect(w.find('textarea').element.value).toBe('本地保留的命题')
    await button(w, '复制本地草稿备份').trigger('click')
    await flushPromises()
    expect(JSON.parse(copy.mock.calls[0][0])).toEqual(vi.mocked(api.put).mock.calls[0][1])
    await button(w, '④ 图示审查').trigger('click')
    expect(w.find('.draft-save-error').exists()).toBe(true)
    await button(w, '立即重试保存草稿').trigger('click')
    await flushPromises()
    expect(vi.mocked(api.put).mock.calls[1].slice(1)).toEqual(vi.mocked(api.put).mock.calls[0].slice(1))
    expect(api.get).toHaveBeenCalledTimes(initialReads)
    expect(w.find('.draft-save-error').exists()).toBe(false)
  })
})

it('关系定位会恢复被折叠并被筛选隐藏的命题证据，保留构建中的参数', async () => {
  const w = await render()
  try {
    await button(w, '③ 关系标注').trigger('click')
    await w.get('select[aria-label="添加命题片段参数"]').setValue('s3')
    await button(w, '仅未标注').trigger('click')
    await button(w, '收起命题速查').trigger('click')
    await button(w, '定位 P2').trigger('click')
    expect(w.get('#wb-seg-s2').classes()).toContain('on')
    expect(w.get('.builder-preview').text()).toContain('P3')
    expect(w.get('.builder-preview').classes()).not.toContain('is-ready')
    expect(button(w, '提交独立结果').attributes('disabled')).toBeDefined()
  } finally {
    w.unmount()
  }
})

it('从标签预览移到指南链接时仍定位预览章节，不覆盖已选标签', async () => {
  const labels = [
    { code: 'SM', proposition: true, sectionKey: 'sm-subtypes', definition },
    { code: 'SF', proposition: true, sectionKey: 'proposition', definition: '个别事实判断' }
  ]
  vi.mocked(api.get).mockImplementation(async path => structuredClone(path.endsWith('/drafts/me') ? draft
    : path.includes('segmentation-proposals') ? { revision: 1, state: 'DRAFT', spans: [] }
      : path.includes('/guides/') ? { labels, sections: labels.map(l => ({ sectionKey: l.sectionKey, title: l.definition })) } : task))
  const w = await render()
  try {
    await button(w, '② 要素类型').trigger('click')
    await w.get('button[data-label-code="SF"]').trigger('mouseenter')
    const link = w.get('.label-definition-panel .mini-link')
    await w.get('.tag-groups-region').trigger('mouseleave', { relatedTarget: link.element })
    expect(link.attributes('to')).toBe('/guide?version=guide#guide-proposition')
    expect(w.get('button[data-label-code="SM"]').attributes('aria-pressed')).toBe('true')
    expect(api.put).not.toHaveBeenCalled()
  } finally {
    w.unmount()
  }
})

it('撤销任务权限后保留待添加关系并禁止旧页继续写入', async () => {
  const w = await render()
  try {
    await button(w, '③ 关系标注').trigger('click')
    await w.get('select[aria-label="添加子关系参数"]').setValue('shared')
    vi.mocked(api.get).mockRejectedValue(Object.assign(new Error('无权访问'), { status: 404 }))
    window.dispatchEvent(new Event('lawarg:revalidate'))
    await flushPromises()
    expect(button(w, '保存草稿').attributes('disabled')).toBeDefined()
    expect(w.get('.member-row').text()).toContain('J(P1, P2)')
    expect(w.text()).toContain('权限')
    expect(api.put).not.toHaveBeenCalled()
  } finally { w.unmount() }
})

it('另一窗口更新同一草稿时保留本地输入，不借用新修订号提交', async () => {
  const w = await render()
  try {
    await button(w, '② 要素类型').trigger('click')
    await w.get('textarea').setValue('本窗口的命题')
    const original = vi.mocked(api.get).getMockImplementation()!
    vi.mocked(api.get).mockImplementation(async path => path.endsWith('/drafts/me')
      ? { ...structuredClone(draft), revision: 4 } : original(path))
    window.dispatchEvent(new Event('lawarg:revalidate'))
    await flushPromises()
    expect(w.get('textarea').element.value).toBe('本窗口的命题')
    expect(button(w, '保存草稿').attributes('disabled')).toBeDefined()
    expect(w.text()).toContain('草稿已更新')
  } finally { w.unmount() }
})

it('同一次核验只发一组请求，保存开始后忽略迟到的旧读结果', async () => {
  const w = await render()
  try {
    await button(w, '② 要素类型').trigger('click')
    let finish!: (value: unknown) => void
    const reads = vi.mocked(api.get).mock.calls.length
    vi.mocked(api.get).mockImplementationOnce(() => new Promise(resolve => { finish = resolve }))
    window.dispatchEvent(new Event('lawarg:revalidate'))
    window.dispatchEvent(new Event('lawarg:revalidate'))
    expect(api.get).toHaveBeenCalledTimes(reads + 1)
    await w.get('textarea').setValue('刚保存的命题')
    vi.mocked(api.put).mockImplementationOnce(async (_, body) => ({ ...draft, ...(body as object), revision: 4 }))
    await button(w, '保存草稿').trigger('click')
    await flushPromises()
    finish(task)
    await flushPromises()
    expect(w.get('textarea').element.value).toBe('刚保存的命题')
    expect(button(w, '保存草稿').attributes('disabled')).toBeUndefined()
  } finally { w.unmount() }
})
