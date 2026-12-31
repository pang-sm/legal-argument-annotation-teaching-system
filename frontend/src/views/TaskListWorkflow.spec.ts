import { expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import TaskListView from './TaskListView.vue'
import { api } from '@/api/client'

vi.mock('@/api/client', () => ({ api: { get: vi.fn(), post: vi.fn(), patch: vi.fn() }, errorMessage: (e: Error) => e.message }))
vi.mock('@/stores/session', () => ({ hasRole: () => true }))
vi.mock('@/stores/toast', () => ({ toastError: vi.fn(), toastOk: vi.fn(), toastWarn: vi.fn() }))

it('公开示范不提供受限成果入口，审核中的未确认示范稿不能点击发布，仍可退回', async () => {
  const demo = { id: 'task', name: '示范', kind: 'DEMO', members: [], annotatorCount: 0, submittedCount: 0, unifiedConfirmed: true }
  vi.mocked(api.get).mockResolvedValue({ items: [
    { ...demo, id: 'sample', myRole: 'VIEWER', demoState: 'PUBLISHED', publishedDemoId: 'pub' },
    { ...demo, myRole: 'ADJUDICATOR', canAdjudicate: true, demoState: 'IN_REVIEW' }
  ], page: 1, total: 2 })
  const w = mount(TaskListView, { global: { stubs: {
    RouterLink: { props: ['to'], template: '<a :href="to"><slot /></a>' }
  } } })
  await flushPromises()
  const sample = w.findAll('.task-entry')[0]
  expect(sample.get('a').attributes('href')).toBe('/demo')
  expect(sample.text()).not.toContain('0 / 0')
  const approve = w.findAll('button').find(b => b.text() === '审核通过并发布')!
  expect(approve.attributes('disabled')).toBeDefined()
  expect(w.findAll('button').find(b => b.text() === '退回')!.attributes('disabled')).toBeUndefined()
  w.unmount()
})

it('示范任务调整成员不可清空准备人，允许直接替换', async () => {
  const task = { id: 'demo', name: '示范', kind: 'DEMO', myRole: 'MANAGER', revision: 5,
    members: [{ userId: 'a', active: true, memberKind: 'ANNOTATOR' },
      { userId: 'judge', active: true, memberKind: 'ADJUDICATOR' }] }
  vi.mocked(api.get).mockImplementation(async path => path.startsWith('/tasks?')
    ? { items: [task], page: 1, total: 1 } : ['a', 'b', 'judge'].map(id => ({ id, displayName: id })))
  const w = mount(TaskListView, { global: { stubs: { RouterLink: true } } })
  try {
    await flushPromises()
    await w.findAll('button').find(b => b.text() === '调整成员')!.trigger('click')
    await flushPromises()
    for (const control of w.findAll('.task-filter-bar button, .task-filter-bar select, input[type=search], .task-secondary-actions button')) {
      expect(control.attributes('disabled')).toBeDefined()
    }
    await w.get('select[multiple]').setValue([])
    expect(w.get('button[type=submit]').attributes('disabled')).toBeDefined()
    await w.get('form').trigger('submit')
    expect(api.patch).not.toHaveBeenCalled()
    await w.get('select[multiple]').setValue(['b'])
    await w.get('form').trigger('submit')
    expect(api.patch).toHaveBeenCalledWith('/tasks/demo/members',
      { annotatorIds: ['b'], adjudicatorId: 'judge' }, expect.objectContaining({ ifMatch: 5 }))
  } finally { w.unmount() }
})
