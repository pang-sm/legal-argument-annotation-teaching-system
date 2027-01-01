import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount, type VueWrapper } from '@vue/test-utils'
import { api } from '@/api/client'
import AttemptView from './AttemptView.vue'
import ActivityView from './ActivityView.vue'

vi.mock('vue-router', () => ({ useRoute: () => ({ params: { id: 'one' } }) }))
vi.mock('@/api/client', () => ({ api: { get: vi.fn() }, errorMessage: (e: Error) => e.message }))

const guide = { sections: [{ sectionKey: 'bound', title: '5.1 支持关系' }], labels: [] }
const activity = { id: 'one', name: '课堂', guideVersionId: 'guide', members: [],
  segments: [{ key: 'S1', quote: '相同文字' }, { key: 'S2', quote: '相同文字' }] }
const submitted = { submitted: true, snapshotId: 'new', answerVersion: 2, elements: [], relationNodes: [], roots: [],
  correct: 1, comparable: 3, history: [{ snapshotId: 'old', attemptNo: 1, answerVersion: 1 }] }
const element = { itemKey: 'S1', dimension: 'ELEMENT_LABEL', expected: 'SF', actual: 'SF', guideRef: '§5.1', correct: true,
  answerVersion: 2, answerKeyId: 'k2', answerStatus: 'ANSWERED' }
const relation = { ...element, itemKey: 'S(P:S1,P:S2)', expected: 'S(P:S1,P:S2)', dimension: 'RELATION_KEY', actual: '（未建立该关系）', correct: false, answerStatus: undefined }
const reversed = { ...relation, actual: 'S(P:S2,P:S1)', answerStatus: 'ANSWERED', dimension: 'RELATION_DIRECTION' }
const archived = { ...relation, dimension: 'BOUNDARY', itemKey: 'legacy', correct: null, answerStatus: 'UNANSWERABLE' }
const feedback = [element, relation, reversed, archived, { ...element, itemKey: 'S2', correct: null, answerStatus: 'NOT_RECORDED' }]
let wrapper: VueWrapper

async function render(component: typeof AttemptView | typeof ActivityView) {
  wrapper = mount(component, { attachTo: document.body, global: { stubs: { RouterLink: {
    props: ['to'], template: '<a :data-target="JSON.stringify(to)"><slot /></a>'
  } } } })
  await flushPromises()
}
function button(label: string) { return wrapper.findAll('button').find(b => b.text().includes(label))! }
beforeEach(() => {
  vi.mocked(api.get).mockReset().mockImplementation(async path => {
    if (path.includes('/guides/')) return guide
    if (path.endsWith('/attempts/me')) return submitted
    if (path.endsWith('/old/feedback')) return [{ ...element, answerVersion: 1 }]
    if (path.endsWith('/old')) return { ...submitted, snapshotId: 'old', answerVersion: 1, correct: 1, comparable: 1 }
    if (path.endsWith('/feedback')) return feedback
    return activity
  })
})
afterEach(() => { wrapper.unmount(); vi.restoreAllMocks() })

describe('试标反馈与教师汇总共用计分口径', () => {
  it('旧版未建关系算漏答，反向关系算误标，题型筛选不混入不计分项', async () => {
    await render(AttemptView)
    expect(wrapper.get('.feedback-score').text()).toContain('1 / 3')
    expect(wrapper.get('.tfs').text()).toContain('误标 1 项 · 漏标 1 项')
    await button('关系题（2）').trigger('click')
    expect(wrapper.findAll('.feedback-card')).toHaveLength(2)
    await button('要素题（1）').trigger('click')
    expect(wrapper.findAll('.feedback-card')).toHaveLength(1)
    await button('仅看漏标').trigger('click')
    expect(wrapper.get('.feedback-card').text()).toContain('（未建立该关系）')
    await button('全部题目').trigger('click')
    expect(wrapper.findAll('.feedback-card')).toHaveLength(5)
  })

  it('历史或异常漏标关系记录即使携带其他已建关系，我的答案仍明确显示未建立该关系', async () => {
    vi.mocked(api.get).mockImplementation(async path => {
      if (path.includes('/guides/')) return guide
      if (path.endsWith('/attempts/me')) return submitted
      if (path.endsWith('/feedback')) return [
        { ...relation, answerStatus: 'NOT_ANSWERED', actual: 'J(P:S2,P:S4)', difference: '未建立该题要求的片段关系' }
      ]
      return activity
    })
    await render(AttemptView)
    const card = wrapper.get('.feedback-card')
    expect(card.text()).toContain('漏标 / 未作答')
    expect(card.text()).toContain('（未建立该关系）')
    expect(card.text()).not.toContain('组合关系')
  })

  it('定位同文片段按键打开原文，切换历史后清除旧高亮与筛选', async () => {
    await render(AttemptView)
    await button('仅看差异').trigger('click')
    const target = wrapper.get('#attempt-seg-S2').element
    const scroll = vi.fn()
    Object.defineProperty(target, 'scrollIntoView', { value: scroll })
    await wrapper.findAll('.feedback-locate-btn')[1].trigger('click')
    await flushPromises()
    expect(target.closest('details')?.open).toBe(true)
    expect(target.classList.contains('on')).toBe(true)
    expect(scroll).toHaveBeenCalledOnce()
    await button('第 1 次提交').trigger('click')
    await flushPromises()
    expect(wrapper.findAll('.feedback-card')).toHaveLength(1)
    expect(wrapper.get('#attempt-seg-S2').classes()).not.toContain('on')
    expect(wrapper.get('#attempt-seg-S2').element.closest('details')?.open).toBe(false)
  })

  it('高频题分开显示答案版本，注明已移除成员并跳转到活动绑定指南章节', async () => {
    const row = { learnerId: 'a', displayName: '甲', state: 'SUBMITTED', answerVersion: 2, differences: [relation, archived] }
    const former = { ...row, learnerId: 'b', displayName: '乙', answerVersion: 1,
      differences: [{ ...relation, answerVersion: 1, answerKeyId: 'k1', answerStatus: 'NOT_ANSWERED', actual: 'A(P:S3,P:S4)' }] }
    vi.mocked(api.get).mockImplementation(async path => {
      if (path.includes('/guides/')) return guide
      if (path.endsWith('/summary')) return { rows: [row], formerRows: [former], memberCount: 1, submittedCount: 1, historicalSubmittedCount: 2 }
      if (path.includes('/notes')) return { items: [], page: 1, total: 0 }
      if (path.startsWith('/directory')) return []
      return { ...activity, myRole: 'TEACHER' }
    })
    await render(ActivityView)
    expect(wrapper.get('.tsh').text()).toContain('含已移除成员')
    expect(wrapper.findAll('.tsh-list li')).toHaveLength(2)
    expect(wrapper.get('.tsh-list').text()).toContain('v1')
    expect(wrapper.get('.tsh-list').text()).toContain('v2')
    expect(wrapper.findAll('.tsh-counts').every(cell => cell.text().includes('误标 0 · 漏标 1'))).toBe(true)
    expect(JSON.parse(wrapper.get('.tsh-link').attributes('data-target') ?? 'null')).toEqual({ path: '/guide', query: { version: 'guide' }, hash: '#guide-bound' })
  })
})
