import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount, type VueWrapper } from '@vue/test-utils'
import AttemptView from './AttemptView.vue'
import ActivityView from './ActivityView.vue'
import ActivitiesView from './ActivitiesView.vue'
import { api } from '@/api/client'

vi.mock('vue-router', () => ({ useRoute: () => ({ params: { id: 'activity' } }), useRouter: () => ({ push: vi.fn() }) }))
vi.mock('@/api/client', () => ({ api: { get: vi.fn(), put: vi.fn(), post: vi.fn(), patch: vi.fn() }, errorMessage: (e: Error) => e.message }))
vi.mock('@/stores/toast', () => ({ toastError: vi.fn(), toastOk: vi.fn(), toastWarn: vi.fn() }))
vi.mock('@/stores/session', () => ({ hasRole: () => true }))
const segments = ['S1', 'S2', 'S3'].map((key, index) => ({ key, quote: `片段原文${index + 1}`, startCp: index, endCp: index + 1 }))
const activity = { id: 'activity', name: '练习', myRole: 'TEACHER', guideVersionId: 'guide', revision: 0, segments, members: [], answerKeyId: null }
const attempt = { standardSegVersionId: 'cut', revision: '0', submitted: false, elements: [], relationNodes: [], roots: [] }
const guide = { labels: [{ code: 'SF', definition: '个别事实判断：关于个案事实。' }, { code: 'SM-C', definition: '合同及合同解释：来源于合同。' }], sections: [] }
const wrappers: VueWrapper[] = []
async function render(component: any) { const w = mount(component, { global: { stubs: { RouterLink: true } } }); wrappers.push(w); await flushPromises(); return w }
function button(w: VueWrapper, text: string) { return w.findAll('button').find(b => b.text() === text)! }
beforeEach(() => {
  vi.clearAllMocks()
  vi.mocked(api.get).mockImplementation(async path => structuredClone(path.includes('/guides/') ? guide : path.endsWith('/summary') ? { rows: [] } : path.endsWith('/notes') ? { items: [], page: 1, pageSize: 20, total: 0 } : path.startsWith('/directory') ? [] : path.endsWith('/attempts/me') ? attempt : activity))
})
afterEach(() => wrappers.splice(0).forEach(w => w.unmount()))

describe('教学视觉重构的信息边界', () => {
  it('过滤掉已选学生后清除隐式选择，不能把旧学生加入活动', async () => {
    vi.mocked(api.get).mockImplementation(async path => structuredClone(path.startsWith('/directory') ? [{ id: 'alice', displayName: '甲同学', loginName: 'alice' }, { id: 'bob', displayName: '乙同学', loginName: 'bob' }] : path.includes('/guides/') ? guide : path.endsWith('/summary') ? { rows: [] } : path.endsWith('/notes') ? { items: [], page: 1, pageSize: 20, total: 0 } : activity))
    const w = await render(ActivityView)
    await w.get('select[aria-label="选择学员账号"]').setValue('alice')
    await w.get('input[aria-label="搜索可加入学员姓名"]').setValue('乙')
    expect((w.get('select[aria-label="选择学员账号"]').element as HTMLSelectElement).value).toBe('')
    expect(button(w, '加入活动').attributes('disabled')).toBeDefined()
    await button(w, '加入活动').trigger('click')
    expect(api.patch).not.toHaveBeenCalled()
  })

  it('教师从成员选择器授予培训标注员资格，多角色账号优先显示学生', async () => {
    vi.mocked(api.get).mockImplementation(async path => {
      if (path.endsWith('role=STUDENT')) return [{ id: 'both', displayName: '双角色学员' }]
      if (path.endsWith('role=ANNOTATOR')) return [{ id: 'both', displayName: '双角色学员' }, { id: 'annotator', displayName: '标注员甲' }]
      if (path.includes('/guides/')) return guide
      if (path.endsWith('/summary')) return { rows: [] }
      if (path.endsWith('/notes')) return { items: [], page: 1, pageSize: 20, total: 0 }
      return activity
    })
    const w = await render(ActivityView)
    const choices = w.get('select[aria-label="选择学员账号"]')
    expect(choices.findAll('option').map(option => option.text())).toEqual([
      '选择学员账号…', '双角色学员 · 学生', '标注员甲 · 培训标注员'
    ])
    await choices.setValue('annotator')
    await button(w, '加入活动').trigger('click')
    await flushPromises()
    expect(api.patch).toHaveBeenCalledWith('/activities/activity/members', { add: ['annotator'], remove: [] }, {
      ifMatch: 0, idempotencyKey: expect.any(String)
    })
  })
  it('活动当前成员与累计提交分别展示，不把已移除学生的历史提交当作当前完成率', async () => {
    vi.mocked(api.get).mockImplementation(async path => structuredClone(path === '/activities' ? { items: [{ ...activity, memberCount: 0, submittedCount: 1 }], page: 1, pageSize: 20, total: 1 } : []))
    const w = mount(ActivitiesView, { global: { stubs: { RouterLink: { template: '<a><slot /></a>' } } } })
    wrappers.push(w)
    await flushPromises()
    expect(w.text()).toContain('当前成员 0 人')
    expect(w.text()).toContain('累计已提交 1 人')
    expect(w.text()).not.toContain('1 / 0')
  })
  it('真实反馈未返回标准值时明确接口缺口，不伪装成未作答或推测标准', async () => {
    vi.mocked(api.get).mockImplementation(async path => structuredClone(path.includes('/guides/') ? guide : path.endsWith('/feedback') ? [{ itemKey: 'S1', dimension: 'ELEMENT_LABEL', expected: '', actual: 'SF', correct: true, difference: '与标准标注一致', guideRef: '' }] : path.endsWith('/attempts/me') ? { ...attempt, submitted: true, snapshotId: 'snapshot' } : activity))
    const w = await render(AttemptView)
    expect(w.find('.feedback-expected').text()).toContain('本次反馈未提供标准答案')
    expect(w.find('.feedback-expected').text()).not.toContain('未填')
  })
  it('交卷后先显示真实中文反馈，禁用作答收进默认折叠的快照', async () => {
    vi.mocked(api.get).mockImplementation(async path => structuredClone(path.includes('/guides/') ? guide : path.endsWith('/feedback') ? [{ itemKey: 'S2', dimension: 'ELEMENT_LABEL', expected: 'SM-C', actual: 'SF', correct: false, difference: '实际类型与标准结果不同', guideRef: '§4.2' }] : path.endsWith('/attempts/me') ? { ...attempt, submitted: true, snapshotId: 'snapshot', correct: 0, comparable: 1 } : { ...activity, myRole: 'LEARNER' }))
    const w = await render(AttemptView)
    expect(w.text()).toContain('要素类型题 · 片段 S2')
    expect(w.text()).toContain('SM-C · 合同及合同解释')
    expect(w.text()).not.toContain('ELEMENT_LABEL')
    expect(w.find('details.attempt-snapshot').attributes('open')).toBeUndefined()
    expect(w.html().indexOf('分项反馈')).toBeLessThan(w.html().indexOf('原文与固定片段'))
    expect(w.find('.feedback-quote').text()).toContain('片段原文2')
    expect(w.findAll('button').some(b => b.text() === '确认提交')).toBe(false)
  })
  it('反馈显示提交绑定的版本，教师汇总按历史答题版本展示逐题差异', async () => {
    const item = { itemKey: 'S1', dimension: 'ELEMENT_LABEL', actual: 'SF', expected: 'SM-C', correct: false, guideRef: '§4.2', difference: '实际类型与标准结果不同' }
    const former = { learnerId: 'former', displayName: '原成员甲', state: 'SUBMITTED', answerVersion: 1, correct: 0, comparable: 1, differences: [item] }
    const summary = { memberCount: 1, submittedCount: 0, historicalSubmittedCount: 1, formerRows: [former], rows: [{ learnerId: 'new', displayName: '新成员乙', state: 'NOT_SUBMITTED', differences: [] }] }
    vi.mocked(api.get).mockImplementation(async path => structuredClone(path.includes('/guides/') ? guide : path.endsWith('/feedback') ? [item] : path.endsWith('/attempts/me') ? { ...attempt, submitted: true, snapshotId: 'snapshot', answerVersion: 1 } : path.endsWith('/summary') ? summary : path.endsWith('/notes') ? { items: [], page: 1, pageSize: 20, total: 0 } : path.startsWith('/directory') ? [] : { ...activity, answerVersion: 2, answerPublished: true }))
    const response = await render(AttemptView)
    expect(response.get('.feedback-report').text()).toContain('本次答案版本 v1')
    expect(response.get('.feedback-report').text()).not.toContain('v2')
    const teacher = await render(ActivityView)
    const section = teacher.findAll('section').find(node => node.text().includes('学生试标汇总'))!
    expect(section.text()).toContain('累计已提交 1 人')
    expect(section.text()).toContain('原成员甲')
    expect(section.text()).toContain('新成员乙')
    expect(section.text()).toContain('v1')
    expect(section.text()).toContain('实际类型与标准结果不同')
    expect(section.text()).toContain('SM-C · 合同及合同解释')
  })
  it('不可作答项目未计分，漏答仍进入本次试标分母', async () => {
    const items = [
      { itemKey: 'S1', dimension: 'ELEMENT_LABEL', actual: '（未标注）', expected: 'SF', correct: false,
        answerStatus: 'NOT_ANSWERED', guideRef: '', difference: '此题未作答' },
      { itemKey: 'old-boundary', dimension: 'BOUNDARY', actual: '', expected: '{}', correct: null,
        answerStatus: 'UNANSWERABLE', guideRef: '', difference: '本题不计分' }
    ]
    vi.mocked(api.get).mockImplementation(async path => structuredClone(
      path.includes('/guides/') ? guide
        : path.endsWith('/feedback') ? items
          : path.endsWith('/attempts/me') ? {
            ...attempt, submitted: true, snapshotId: 'snapshot', answerVersion: 1,
            correct: 0, comparable: 1, historicalScore: { correct: 0, comparable: 2 }
          } : activity
    ))
    const w = await render(AttemptView)
    expect(w.get('.feedback-report').text()).toContain('0 / 1 项一致')
    expect(w.get('.feedback-report').text()).toContain('不可作答，未计分')
    expect(w.get('.feedback-report').text()).toContain('未作答')
    expect(w.text()).toContain('原版留存成绩 0 / 2')
    expect(w.findAll('.feedback-different')).toHaveLength(1)
  })

  it('具备全局学生资格的任课教师不能在自己的活动中作答', async () => {
    const w = await render(AttemptView)
    expect(w.find('.attempt-actionbar').exists()).toBe(false)
    expect(w.get('select[aria-label="S1 要素类型"]').attributes('disabled')).toBeDefined()
    expect(w.find('.builder').exists()).toBe(false)
  })
  function useLearner() {
    vi.mocked(api.get).mockImplementation(async path => structuredClone(
      path.includes('/guides/') ? guide : path.endsWith('/attempts/me') ? attempt : { ...activity, myRole: 'LEARNER' }))
  }
  it('作答态只有一组保存提交动作，标签展示绑定字典完整中文名', async () => {
    useLearner()
    const w = await render(AttemptView)
    expect(w.findAll('button').filter(b => b.text() === '保存草稿')).toHaveLength(1)
    expect(w.findAll('button').filter(b => b.text() === '确认提交')).toHaveLength(1)
    expect(w.find('select[aria-label="S1 要素类型"]').text()).toContain('SM-C · 合同及合同解释')
    expect(api.get).not.toHaveBeenCalledWith(expect.stringContaining('feedback'))
  })
  it.each([
    { status: undefined, message: '网络连接中断', prefix: '草稿保存结果待确认' },
    { status: 409, message: '修订已变化', prefix: '版本冲突' }
  ])('$prefix 持久提示并保留本地内容，重试沿用原修订且成功后清除提示', async ({ status, message, prefix }) => {
    useLearner()
    const w = await render(AttemptView)
    await w.find('select[aria-label="S1 要素类型"]').setValue('SF')
    await w.find('.builder .row.tight button').trigger('click')
    const loadedRequests = vi.mocked(api.get).mock.calls.length
    vi.mocked(api.put).mockRejectedValueOnce(Object.assign(new Error(message), { status }))
    await button(w, '保存草稿').trigger('click')
    await flushPromises()
    expect(w.find('[role="alert"]').text()).toContain(prefix)
    expect(w.find('[role="alert"]').text()).toContain(message)
    expect((w.find('select[aria-label="S1 要素类型"]').element as HTMLSelectElement).value).toBe('SF')
    expect(w.find('.builder .row.tight button').attributes('aria-pressed')).toBe('true')
    expect(w.text()).toContain('有未保存修改')
    const unloading = new Event('beforeunload', { cancelable: true })
    window.dispatchEvent(unloading)
    expect(unloading.defaultPrevented).toBe(true)
    const originalRequest = vi.mocked(api.put).mock.calls[0]
    vi.mocked(api.put).mockResolvedValueOnce({ ...attempt, revision: '1' })
    await button(w, '重试保存').trigger('click')
    await flushPromises()
    expect(vi.mocked(api.put).mock.calls[1]).toEqual(originalRequest)
    expect(api.get).toHaveBeenCalledTimes(loadedRequests)
    expect(w.find('[role="alert"]').exists()).toBe(false)
    expect((w.find('select[aria-label="S1 要素类型"]').element as HTMLSelectElement).value).toBe('SF')
    expect(w.find('.builder .row.tight button').attributes('aria-pressed')).toBe('true')
  })
  it('非命题配题保存活动字典的章节键，提交反馈跳到该版对应章节', async () => {
    const boundGuide = {
      ...guide,
      sections: [{ sectionKey: 'bound-non-proposition', title: '4.1 非命题要素' }],
      labels: [{ code: 'IS', definition: '入题句：开启说理。', sectionKey: 'bound-non-proposition' }]
    }
    const item = { itemKey: 'S1', dimension: 'ELEMENT_LABEL', expected: 'IS', actual: 'SF', correct: false, difference: '类型不同', guideRef: 'bound-non-proposition' }
    vi.mocked(api.get).mockImplementation(async path => structuredClone(path.includes('/guides/') ? boundGuide : path.endsWith('/feedback') ? [item] : path.endsWith('/attempts/me') ? { ...attempt, submitted: true, snapshotId: 'snapshot', answerVersion: 1 } : path.endsWith('/summary') ? { rows: [] } : path.endsWith('/notes') ? { items: [], page: 1, pageSize: 20, total: 0 } : path.startsWith('/directory') ? [] : activity))
    const teacher = await render(ActivityView)
    await teacher.get('select[aria-label="S1 标准要素类型"]').setValue('IS')
    expect(teacher.get('.question-preview').text()).toContain('4.1 非命题要素')
    vi.mocked(api.post).mockResolvedValue({ id: 'key', versionNo: 1 })
    await button(teacher, '生成并发布新答案版本').trigger('click')
    await flushPromises()
    expect(api.post).toHaveBeenCalledWith('/activities/activity/answer-keys', { publish: true, items: [
      { itemKey: 'S1', dimension: 'ELEMENT_LABEL', expectedValue: { labelCode: 'IS' }, enabled: true, guideSection: 'bound-non-proposition' }
    ] }, { ifMatch: 0, idempotencyKey: expect.any(String) })
    const learner = mount(AttemptView, { global: { stubs: { RouterLink: {
      props: ['to'], template: '<a :data-target="JSON.stringify(to)"><slot /></a>'
    } } } })
    wrappers.push(learner)
    await flushPromises()
    const link = learner.get('.feedback-comparison a')
    expect(link.text()).toContain('4.1 非命题要素')
    expect(JSON.parse(link.attributes('data-target') ?? '{}')).toEqual({ path: '/guide', query: { version: 'guide' }, hash: '#guide-bound-non-proposition' })
  })
  it('教师点选关系参数发布时保持精确规范键和指南依据', async () => {
    const w = await render(ActivityView)
    await w.find('select[aria-label="关系题类型"]').setValue('S')
    await w.find('select[aria-label="关系题参数 1"]').setValue('S2')
    await w.find('select[aria-label="关系题参数 2"]').setValue('S1')
    await button(w, '加入题目清单').trigger('click')
    vi.mocked(api.post).mockResolvedValueOnce({ id: 'key', versionNo: 2 }).mockResolvedValueOnce({})
    await button(w, '生成并发布新答案版本').trigger('click')
    await flushPromises()
    expect(api.post).toHaveBeenCalledTimes(1)
    expect(api.post).toHaveBeenCalledWith('/activities/activity/answer-keys', { publish: true, items: [
      { itemKey: 'S(P:S2,P:S1)', dimension: 'RELATION_KEY', expectedValue: { canonicalKey: 'S(P:S2,P:S1)' }, guideSection: '§5.1', enabled: true }
    ] }, { ifMatch: 0, idempotencyKey: expect.any(String) })
  })
  it('教师配置中文展示已有答案，把原始数据收进高级详情', async () => {
    vi.mocked(api.get).mockImplementation(async path => structuredClone(path.endsWith('/answer-keys/current') ? { id: 'key', versionNo: 1, state: 'PUBLISHED', items: [{ id: 'i', itemKey: 'S1', dimension: 'ELEMENT_LABEL', expectedValue: '{"labelCode":"SF"}', enabled: true, guideSection: '§4.2' }] } : path.includes('/guides/') ? guide : path.endsWith('/summary') ? { rows: [] } : path.endsWith('/notes') ? { items: [], page: 1, pageSize: 20, total: 0 } : path.startsWith('/directory') ? [] : { ...activity, answerKeyId: 'key' }))
    const w = await render(ActivityView)
    expect(w.find('.answer-table').text()).toContain('SF · 个别事实判断')
    expect(w.find('.answer-table').text()).not.toContain('ELEMENT_LABEL')
    expect(w.find('.answer-table').text()).not.toContain('labelCode')
    expect(w.find('details.answer-technical').exists()).toBe(true)
  })
  it('建课成员可搜索、全选当前结果、清空，隐藏内部角色码', async () => {
    vi.mocked(api.get).mockImplementation(async path => path === '/directory/users?role=STUDENT' ? [{ id: 'a', displayName: '张同学', loginName: '001', roles: ['STUDENT'] }, { id: 'b', displayName: '李同学', loginName: '002', roles: ['STUDENT'] }] : path === '/activities' ? { items: [], page: 1, pageSize: 20, total: 0 } : [])
    const w = await render(ActivitiesView)
    await w.find('input[aria-label="搜索学员姓名"]').setValue('张')
    expect(w.findAll('.member-row')).toHaveLength(1)
    await button(w, '全选当前结果').trigger('click')
    expect(w.text()).toContain('已选 1 名学员')
    expect(w.text()).not.toContain('STUDENT')
    await button(w, '清空选择').trigger('click')
    expect(w.text()).toContain('已选 0 名学员')
  })
})

it('分项反馈只陈述当前答案版的项目一致和结构差异', async () => {
  const items = [
    { itemKey: 'S1', dimension: 'ELEMENT_LABEL', actual: 'SF', expected: 'SF', correct: true,
      answerStatus: 'ANSWERED', guideRef: '§4.2', difference: '与标准标注一致' },
    { itemKey: 'support', dimension: 'RELATION_DIRECTION', actual: 'S(P:S2,P:S1)', expected: 'S(P:S1,P:S2)',
      correct: false, answerStatus: 'ANSWERED', guideRef: '§5.1.1', difference: '关系类型或方向不同' }
  ]
  vi.mocked(api.get).mockImplementation(async path => structuredClone(
    path.includes('/guides/') ? guide
      : path.endsWith('/feedback') ? items
        : path.endsWith('/attempts/me') ? {
          ...attempt, submitted: true, snapshotId: 'snapshot', answerVersion: 3, correct: 1, comparable: 2
        } : { ...activity, myRole: 'LEARNER' }))
  const w = await render(AttemptView)
  const report = w.get('.feedback-report')
  expect(report.get('.feedback-score').text()).toBe('1 / 2 项一致')
  expect(report.text()).toContain('本次答案版本 v3')
  expect(report.get('.feedback-meta-note').text()).toContain('评价仅覆盖本次答案版本的可比项目')
  expect(report.findAll('.feedback-item-head .chip').map(item => item.text())).toEqual(['与标准一致', '存在差异'])
  expect(report.findAll('.feedback-explanation').map(item => item.text())).toEqual(['与标准标注一致', '关系类型或方向不同'])
  expect(report.text()).not.toMatch(/判决(法律上)?正确|法律结论正确|证明充分|结论成立/)
})
