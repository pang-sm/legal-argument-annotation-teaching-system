import { flushPromises, mount } from '@vue/test-utils'
import { afterEach, beforeEach, expect, it, vi } from 'vitest'
import ResultView from './ResultView.vue'
import { api } from '@/api/client'

vi.mock('vue-router', () => ({ useRoute: () => ({ params: { id: 't' } }) }))
vi.mock('@/api/client', () => ({ api: { get: vi.fn(), post: vi.fn() }, errorMessage: (e: Error) => e.message }))
vi.mock('@/stores/toast', () => ({ toastError: vi.fn(), toastOk: vi.fn(), toastWarn: vi.fn() }))
vi.mock('@/stores/session', () => ({ session: { user: { userId: 'owner' } } }))

function bundle(id: string) {
  return {
    valid: true, warnings: [],
    result: {
      provenance: { snapshotId: id, sourceKind: 'PERSONAL', ownerId: 'owner' },
      segmentation: { segments: [{ segmentId: 'seg', ordinal: 1, quote: '原文-' + id }] },
      elements: [{ segmentId: 'seg', labelCode: 'SF' }], validity: { valid: true }
    },
    graph: { width: 420, height: 200, layered: true, edges: [], nodes: [
      { id: 'p', kind: 'PROP', label: 'P1', x: 80, y: 160, width: 56, height: 32, segmentIds: ['seg'], relationIds: ['r'] },
      { id: 'r', kind: 'REL', relation: 'S', x: 150, y: 50, width: 28, height: 28, segmentIds: [], relationIds: ['r'] }
    ] }
  }
}

let valid: Record<string, boolean>
function render() { return mount(ResultView, { global: { stubs: { RouterLink: true } } }) }
let w: ReturnType<typeof render>
const button = (label: string) => w.findAll('button').find(b => b.text() === label)!
beforeEach(async () => {
  vi.clearAllMocks()
  valid = { a: true, b: true }
  vi.mocked(api.get).mockImplementation(async path => {
    if (path.endsWith('/snapshots')) return Object.entries(valid).map(([snapshotId, valid]) => ({ snapshotId, valid, sourceKind: 'PERSONAL' }))
    if (path.includes('/exports?page=')) return { items: [{ id: 'record', snapshotId: 'a', fileId: 'file', state: 'SUCCESS' }], total: 1, page: 1 }
    if (path.includes('/results/')) return bundle(path.split('/').at(-1)!)
    return { id: 't', revision: 1, kind: 'FORMAL', canAnnotate: true }
  })
  w = render()
  await flushPromises()
})
afterEach(() => w.unmount())

async function selectNodes() {
  await w.get('[data-node="p"]').trigger('click')
  await w.get('[data-node="r"]').trigger('click')
  expect(w.get('.result-selected-seg').text()).toContain('原文-a')
  expect(w.find('.row-diff').exists()).toBe(true)
  expect(button('清除高亮')).toBeDefined()
}

it('两版共用片段和关系编号时，选择与撤回理由仍按快照隔离', async () => {
  await selectNodes()
  await w.get('textarea').setValue('仅用于甲版')
  await w.findAll('.seg-item')[1].trigger('click')
  await flushPromises()
  expect(w.text()).toContain('原文-b')
  expect(w.text()).not.toContain('原文-a')
  expect(w.find('.result-selected-seg, .row-diff, .prop-on').exists()).toBe(false)
  expect(button('清除高亮')).toBeUndefined()
  expect(w.get('textarea').element.value).toBe('')
  await w.findAll('.seg-item')[0].trigger('click')
  await flushPromises()
  expect(w.get('textarea').element.value).toBe('仅用于甲版')
})

it('失效时清空选中状态，保留历史正文并阻断导出、原文件下载和整份 JSON 复制', async () => {
  await selectNodes()
  expect(w.find('a[href*="/files/file/"]').exists()).toBe(true)
  valid.a = false
  window.dispatchEvent(new Event('lawarg:revalidate'))
  await flushPromises()
  expect(w.text()).toContain('历史失效快照（只读）')
  expect(w.text()).toContain('原文-a')
  expect(w.find('.result-selected-seg, .row-diff, .prop-on').exists()).toBe(false)
  expect(button('清除高亮')).toBeUndefined()
  expect(w.find('a[href*="/files/file/"]').exists()).toBe(false)
  for (const label of ['导出 JSON', '导出 SVG', '复制结构化 JSON']) {
    expect(button(label).attributes('disabled')).toBeDefined()
  }
})

it('切换详情期间收到失效通知，之前发起的有效详情响应不能重开导出', async () => {
  let finish!: (value: unknown) => void
  vi.mocked(api.get).mockImplementationOnce(() => new Promise(resolve => { finish = resolve }))
  await w.findAll('.seg-item')[1].trigger('click')
  valid.b = false
  window.dispatchEvent(new Event('lawarg:revalidate'))
  await flushPromises()
  finish(bundle('b'))
  await flushPromises()
  expect(w.text()).toContain('历史失效快照（只读）')
  expect(button('导出 JSON').attributes('disabled')).toBeDefined()
})

it('切换中的版本退出授权归档时丢弃迟到的正文和图示', async () => {
  let finish!: (value: unknown) => void
  vi.mocked(api.get).mockImplementationOnce(() => new Promise(resolve => { finish = resolve }))
  await w.findAll('.seg-item')[1].trigger('click')
  delete valid.b
  window.dispatchEvent(new Event('lawarg:revalidate'))
  await flushPromises()
  finish(bundle('b'))
  await flushPromises()
  expect(w.text()).toContain('当前快照已不可访问')
  expect(w.text()).not.toContain('原文-b')
  expect(w.find('.result-graph-showcase').exists()).toBe(false)
  expect(button('导出 JSON').attributes('disabled')).toBeDefined()
})

it('切换后核验到新修订，旧版撤回理由仍保留且不能提交', async () => {
  await w.get('textarea').setValue('待复核的旧版理由')
  await w.findAll('.seg-item')[1].trigger('click')
  await flushPromises()
  vi.mocked(api.get).mockResolvedValueOnce({ id: 't', revision: 2, kind: 'FORMAL', canAnnotate: true })
  window.dispatchEvent(new Event('lawarg:revalidate'))
  await flushPromises()
  await w.findAll('.seg-item')[0].trigger('click')
  await flushPromises()
  expect(w.get('textarea').element.value).toBe('待复核的旧版理由')
  expect(w.text()).toContain('版本已变化')
  expect(button('确认撤回').attributes('disabled')).toBeDefined()
  await w.get('form').trigger('submit')
  expect(api.post).not.toHaveBeenCalled()
})

it('导出回执晚于版本切换时只刷新归档，不在新版本页面自动打开旧文件', async () => {
  const open = vi.spyOn(window, 'open').mockReturnValue(null)
  try {
    let finish!: (value: unknown) => void
    vi.mocked(api.post).mockImplementationOnce(() => new Promise(resolve => { finish = resolve }))
    await button('导出 JSON').trigger('click')
    await w.findAll('.seg-item')[1].trigger('click')
    await flushPromises()
    finish({ fileId: 'old-file' })
    await flushPromises()
    expect(open).not.toHaveBeenCalled()
    expect(w.text()).toContain('原文-b')
    expect(api.get).toHaveBeenLastCalledWith('/tasks/t/exports?page=1')
    expect(button('导出 JSON').attributes('disabled')).toBeUndefined()
  } finally { open.mockRestore() }
})
