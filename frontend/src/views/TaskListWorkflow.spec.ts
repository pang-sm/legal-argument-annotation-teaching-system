import { beforeEach, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import TaskListView from './TaskListView.vue'
import { api } from '@/api/client'

vi.mock('@/api/client', () => ({ api: { get: vi.fn(), post: vi.fn() }, errorMessage: (e: Error) => e.message }))
vi.mock('@/stores/session', () => ({
  session: { user: { displayName: '裁定员', roles: ['ADJUDICATOR'] } },
  hasRole: (...roles: string[]) => roles.includes('ADJUDICATOR')
}))
vi.mock('@/stores/toast', () => ({ toastError: vi.fn(), toastOk: vi.fn(), toastWarn: vi.fn() }))

beforeEach(() => { vi.clearAllMocks() })

const options = { global: { stubs: {
  RouterLink: { props: ['to'], template: '<a :href="to"><slot /></a>' }
} } }

it('公开示范不提供受限成果入口，审核中的未确认示范稿不能点击发布，仍可退回', async () => {
  const demo = { id: 'task', name: '示范', kind: 'DEMO', members: [], annotatorCount: 0, submittedCount: 0, unifiedConfirmed: true }
  vi.mocked(api.get).mockResolvedValue({ items: [
    { ...demo, id: 'sample', myRole: 'VIEWER', demoState: 'PUBLISHED', publishedDemoId: 'pub' },
    { ...demo, myRole: 'ADJUDICATOR', canAdjudicate: true, demoState: 'IN_REVIEW' }
  ], page: 1, total: 2 })
  const w = mount(TaskListView, options)
  await flushPromises()
  const sample = w.findAll('.task-entry')[0]
  expect(sample.get('a').attributes('href')).toBe('/demo')
  expect(sample.text()).not.toContain('0 / 0')
  expect(sample.find('table').exists()).toBe(false)
  expect(sample.find('.twp').exists()).toBe(false)
  const approve = w.findAll('button').find(b => b.text() === '审核通过并发布')!
  expect(approve.attributes('disabled')).toBeDefined()
  expect(w.findAll('button').find(b => b.text() === '退回')!.attributes('disabled')).toBeUndefined()
  w.unmount()
})

it('本页查找与排序不重新请求，性质与阶段筛选使用服务器分页', async () => {
  const task = { kind: 'FORMAL', members: [], myRole: 'ADJUDICATOR', canAdjudicate: true }
  vi.mocked(api.get).mockResolvedValue({ items: [
    { ...task, id: 'a', name: '甲', documentTitle: '借款合同', createdAt: '2025-01-01' },
    { ...task, id: 'b', name: '乙', documentTitle: '劳动争议', createdAt: '2025-02-01' }
  ], page: 1, total: 25 })
  const w = mount(TaskListView, options)
  await flushPromises()
  expect(w.get('h2').text()).toBe('乙')
  await w.get('[aria-label="本页排序"]').setValue('asc')
  expect(w.get('h2').text()).toBe('甲')
  await w.get('input[type=search]').setValue('劳动')
  expect(w.findAll('h2')).toHaveLength(1)
  expect(w.get('h2').text()).toBe('乙')
  expect(api.get).toHaveBeenCalledTimes(1)
  await w.get('nav button:last-child').trigger('click')
  expect(api.get).toHaveBeenLastCalledWith('/tasks?page=2&pageSize=20')
  await w.get('.kinds button:last-child').trigger('click')
  await w.get('[aria-label="任务阶段"]').setValue('ADJUDICATION')
  expect(api.get).toHaveBeenLastCalledWith('/tasks?page=1&pageSize=20&kind=DEMO&stage=ADJUDICATION')
  w.unmount()
})

it.each([true, false])('示范审核保留说明，发布携带版本且失败重试复用操作标识，是否通过 %s', async approve => {
  const task = { id: 't', name: '示范', kind: 'DEMO', members: [], myRole: 'ADJUDICATOR', canAdjudicate: true,
    demoState: 'IN_REVIEW', activeSegId: 'seg', demoPreparedId: 'draft', demoPreparedRevision: 0, unifiedConfirmed: true }
  vi.mocked(api.get).mockResolvedValue({ items: [task], page: 1, total: 1 })
  vi.mocked(api.post).mockRejectedValueOnce(new Error('网络中断')).mockResolvedValueOnce({})
  const w = mount(TaskListView, options)
  await flushPromises()
  const modal = w.get('dialog[aria-label="示范审核"]')
  Object.assign(modal.element, { showModal: vi.fn(), close: vi.fn() })
  await w.get(approve ? '.btn-mini-ok' : '.btn-mini-danger').trigger('click')
  expect(modal.get('button[type=submit]').attributes('disabled')).toBeDefined()
  await modal.get('textarea').setValue('  核对结果  ')
  await modal.get('form').trigger('submit')
  await flushPromises()
  expect(modal.get('[role=alert]').text()).toContain('网络中断')
  await modal.get('form').trigger('submit')
  await flushPromises()
  if (approve) {
    expect(api.post).toHaveBeenCalledWith('/tasks/t/demo-publications', {
      segVersionId: 'seg', graphConfirmed: true, reviewNote: '核对结果'
    }, { ifMatch: 0, idempotencyKey: expect.any(String) })
  } else {
    expect(api.post).toHaveBeenCalledWith('/tasks/t/demo/review', { approve: false, note: '核对结果' })
  }
  expect(api.post).toHaveBeenCalledTimes(2)
  expect(vi.mocked(api.post).mock.calls[0]).toEqual(vi.mocked(api.post).mock.calls[1])
  w.unmount()
})
