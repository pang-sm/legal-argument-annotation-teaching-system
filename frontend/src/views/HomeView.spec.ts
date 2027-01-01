import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import ReviewStatusPanel from '@/components/ReviewStatusPanel.vue'
import HomeView from './HomeView.vue'
import { api } from '@/api/client'
import { session } from '@/stores/session'

vi.mock('@/api/client', () => ({ api: { get: vi.fn() }, errorMessage: (e: Error) => e.message }))
vi.mock('@/stores/toast', () => ({ toastError: vi.fn(), toastOk: vi.fn() }))
const options = { global: { stubs: { RouterLink: { props: ['to'], template: '<a :href="to"><slot /></a>' } } } }
beforeEach(() => {
  vi.clearAllMocks()
  localStorage.clear()
  session.user = { userId: 'me', loginName: 'me', displayName: '测试', csrfToken: '', roles: ['CREATOR'] }
  vi.mocked(api.get).mockImplementation(async (path) => path === '/tasks' ? { items: [{ id: 'task', myRole: 'MANAGER', canAnnotate: false, canAdjudicate: false, name: '任务', kind: 'DEMO' }] } : [])
})
describe('首页业务入口', () => {
  it('管理员仅请求本人申请和待审批队列', async () => {
    session.user!.roles = ['ADMIN']
    vi.mocked(api.get).mockImplementation(async path => path === '/role-applications/me' ? [] : {
      items: [{ id: 'r1', applicantName: '小明', requestedRole: 'STUDENT' }]
    })
    const wrapper = mount(HomeView, options)
    await flushPromises()
    expect(vi.mocked(api.get).mock.calls.map(([path]) => path)).toEqual([
      '/role-applications/me', '/role-applications?state=PENDING&page=1&pageSize=20'
    ])
    expect(wrapper.get('.home-todo-list a').attributes('href')).toBe('/admin/users')
    expect(wrapper.get('.home-todo-list').text()).toContain('小明')
    wrapper.unmount()
  })
  it('按账号隔离收藏，并在角色变更时丢弃迟到的任务响应', async () => {
    session.user!.roles = ['ANNOTATOR']
    const page = { items: [{ id: 'a', name: '私人任务', myRole: 'ANNOTATOR', canAnnotate: true }] }
    vi.mocked(api.get).mockImplementation(async path => path === '/tasks' ? page : [])
    const wrapper = mount(HomeView, options)
    await flushPromises()
    await wrapper.get('.pin').trigger('click')
    expect(wrapper.get('.pin').attributes('aria-pressed')).toBe('true')
    session.user!.userId = 'another'
    await flushPromises()
    expect(wrapper.get('.pin').attributes('aria-pressed')).toBe('false')
    let resolve!: (result: typeof page) => void
    vi.mocked(api.get).mockReturnValueOnce(new Promise<typeof page>(done => { resolve = done }))
    session.user!.userId = 'me'
    await flushPromises()
    session.user!.roles = ['STUDENT']
    await flushPromises()
    resolve(page)
    await flushPromises()
    expect(wrapper.text()).not.toContain('私人任务')
    expect(wrapper.find('.pin').exists()).toBe(false)
    wrapper.unmount()
  })
  it('创建者进入只读成果，不被送入无资格的裁定台', async () => {
    const wrapper = mount(HomeView, options)
    await flushPromises()
    expect(wrapper.find('a[href="/tasks/task/result"]').exists()).toBe(true)
    expect(wrapper.find('a[href="/tasks/task/adjudication"]').exists()).toBe(false)
  })
  it('学生首页提供所属教学活动，无正式任务入口', async () => {
    session.user!.roles = ['STUDENT']
    vi.mocked(api.get).mockResolvedValue([])
    const wrapper = mount(HomeView, options)
    await flushPromises()
    expect(wrapper.find('a[href="/tasks"]').exists()).toBe(false)
    expect(wrapper.find('a[href="/activities"]').exists()).toBe(true)
  })
})

it('首页按有效比较轮、本人提交和已确认示范稿显示待办', async () => {
  const base = { kind: 'FORMAL', myRole: 'ADJUDICATOR', canAdjudicate: true, unifiedConfirmed: true,
    annotatorCount: 3, submittedCount: 2, pendingReviews: 0 }
  const tasks = [
    { name: '双人就绪' },
    { name: '已冻结', comparisonRoundState: 'FROZEN', submittedCount: 1 },
    { name: '来源失效', comparisonRoundState: 'BLOCKED', submittedCount: 1 },
    { name: '公开样例', kind: 'DEMO', demoState: 'PUBLISHED', myRole: 'VIEWER', canAdjudicate: false },
    { name: '尚无稿件', kind: 'DEMO', demoState: 'IN_REVIEW' },
    { name: '已交标注', myRole: 'ANNOTATOR', myDraftSubmitted: true },
    { name: '已交切割', myRole: 'ANNOTATOR', unifiedConfirmed: false, myProposalState: 'SUBMITTED' },
    { name: '已有稿件', kind: 'DEMO', demoState: 'IN_REVIEW', activeSegId: 's', demoPreparedId: 'p', demoPreparedRevision: 0 }
  ].map((row, i) => ({ ...base, ...row, id: String(i) }))
  vi.mocked(api.get).mockResolvedValueOnce({ items: tasks }).mockResolvedValueOnce([])
  const view = mount(HomeView, { global: { stubs: {
    TaskWorkflowProgress: true, RouterLink: { props: ['to'], template: '<a :href="to"><slot /></a>' }
  } } })
  await flushPromises()
  const todo = view.get('.home-todo-list').text()
  expect(todo).not.toMatch(/等待独立提交|已交标注|已交切割|尚无稿件：审核示范稿/)
  expect(todo).toContain('双人就绪')
  expect(todo).toContain('已冻结')
  expect(todo).toContain('重建比较轮')
  expect(todo).toContain('已有稿件：审核示范稿')
  expect(view.findAll('.task-title-link')[3].attributes('href')).toBe('/demo')
  view.unmount()
})

it('图示核验通过后仍需完整要素与有效比较轮', async () => {
  const panel = mount(ReviewStatusPanel, { ...options, props: {
    taskId: 't', taskKind: 'FORMAL', totalSegments: 2, decidedElementCount: 1,
    hasRoundOrOpenRelations: false, openRelationCount: 0, warnings: [], unresolvedReviews: 0,
    resolvedReviews: 0, roundBlocked: false, waitingForRound: true, graphConfirmed: true, busy: false
  } })
  const confirm = () => panel.findAll('button').find(b => b.text().includes('最终确认并生成'))!
  expect(panel.text()).toContain('请先确认并冻结比较来源')
  expect(confirm().attributes('disabled')).toBeDefined()
  await panel.setProps({ waitingForRound: false })
  expect(confirm().attributes('disabled')).toBeDefined()
  await panel.setProps({ decidedElementCount: 2 })
  expect(confirm().attributes('disabled')).toBeUndefined()
  await confirm().trigger('click')
  expect(panel.emitted('finalize')).toHaveLength(1)
  panel.unmount()
})
