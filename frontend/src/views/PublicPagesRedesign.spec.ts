import { afterEach, beforeEach, expect, it, vi } from 'vitest'
import { flushPromises, mount, type VueWrapper } from '@vue/test-utils'
import HomeView from './HomeView.vue'
import TaskListView from './TaskListView.vue'
import DocumentsView from './DocumentsView.vue'
import DemoLearnView from './DemoLearnView.vue'
import { api } from '@/api/client'
import { session } from '@/stores/session'

vi.mock('vue-router', () => ({ useRouter: () => ({ push: vi.fn() }) }))
vi.mock('@/api/client', () => ({ api: { get: vi.fn(), post: vi.fn(), form: vi.fn() }, errorMessage: (e: Error) => e.message }))
vi.mock('@/stores/toast', () => ({ toastError: vi.fn(), toastOk: vi.fn(), toastWarn: vi.fn() }))
const wrappers: VueWrapper[] = []
async function render(component: any) {
  const w = mount(component, { global: { stubs: { RouterLink: { props: ['to'], template: '<a :href="to"><slot /></a>' } } } })
  wrappers.push(w)
  await flushPromises()
  return w
}
beforeEach(() => {
  vi.clearAllMocks()
  session.user = { displayName: '陈同学', loginName: 'chen', roles: ['STUDENT', 'ANNOTATOR'] } as any
  vi.mocked(api.get).mockResolvedValue([])
})
afterEach(() => { wrappers.splice(0).forEach(w => w.unmount()); session.user = null })

it('首页不重复账号身份，已有两种可申请角色时仍可展开查看申请状态', async () => {
  vi.mocked(api.get).mockImplementation(async path => path === '/role-applications/me' ? [{ id: 'a', requestedRole: 'STUDENT', state: 'APPROVED' }] : { items: [] })
  const w = await render(HomeView)
  expect(w.find('.page-head').text()).not.toContain('chen')
  expect(w.find('.page-head').text()).not.toContain('ANNOTATOR')
  expect(w.find('.role-request').attributes('open')).toBeUndefined()
  expect(w.find('.role-request').text()).toContain('已批准')
  expect(w.find('.role-request').text()).not.toContain('STUDENT')
})

it('任务主动作去重且保留不同工作台授权入口，成员身份使用中文', async () => {
  vi.mocked(api.get).mockResolvedValue({ page: 1, total: 1, items: [{ id: 't', name: '任务', kind: 'FORMAL', myRole: 'ANNOTATOR', canAnnotate: true, canAdjudicate: true, members: [{ userId: 'u', displayName: '李同学', memberKind: 'ANNOTATOR', active: true }] }] })
  const w = await render(TaskListView)
  expect(w.findAll('a[href="/tasks/t/workbench"]')).toHaveLength(1)
  expect(w.find('a[href="/tasks/t/workbench"]').text()).toBe('进入标注工作台')
  expect(w.find('a[href="/tasks/t/adjudication"]').exists()).toBe(true)
  expect(w.find('a[href="/tasks/t/result"]').exists()).toBe(true)
  expect(w.find('details').text()).toContain('标注员')
  expect(w.find('details').text()).not.toContain('ANNOTATOR')
})

it('可选案件元数据默认折叠但保留导入值，文档标识收进详情', async () => {
  vi.mocked(api.get).mockImplementation(async path => path === '/guides?state=ACTIVE' ? { items: [] } : path === '/documents/mine' ? { items: [{ id: 'document-uuid', title: '文书', documentType: 'ORDINARY' }] } : [])
  vi.mocked(api.form).mockResolvedValue({ documentId: 'document-uuid', revisionId: 'r', title: '文书', frozenText: '甲。', textLengthCp: 2, candidateStartCp: 0, candidateEndCp: 2, warnings: [] })
  const w = await render(DocumentsView)
  expect(w.find('.metadata-details').attributes('open')).toBeUndefined()
  await w.find('.metadata-details input').setValue('（2026）测试案号')
  await w.get('textarea').setValue('甲。')
  await w.findAll('button').find(b => b.text() === '导入并识别范围')!.trigger('click')
  await flushPromises()
  const form = vi.mocked(api.form).mock.calls[0][1] as FormData
  expect(JSON.parse(String(form.get('metadata'))).caseNo).toBe('（2026）测试案号')
  expect(w.find('.document-technical').text()).toContain('document-uuid')
  expect(w.find('.document-technical').attributes('open')).toBeUndefined()
})

it('示范选择器只展示任务名，真实文书全名在摘要完整保留，片段可原生激活', async () => {
  const title = '非常长的真实文书名称与未经截断的案件完整标题'
  vi.mocked(api.get).mockImplementation(async path => path === '/demo-samples' ? [{ id: 'd', name: '示范一', documentTitle: title, guideVersionCode: 'v1.2' }] : [{ segmentId: 's', ordinal: 1, quote: '裁判理由。' }])
  const w = await render(DemoLearnView)
  expect(w.find('option').text()).toBe('示范一')
  expect(w.find('.demo-summary').text()).toContain(title)
  expect(w.find('.tseg').element.tagName).toBe('BUTTON')
  await w.find('.tseg').trigger('click')
  expect(w.find('.tseg').attributes('aria-pressed')).toBe('true')
})

it('文书范围预览保留 Unicode 码点边界及相邻真实上下文', async () => {
  vi.mocked(api.get).mockImplementation(async path => path === '/guides?state=ACTIVE' ? { items: [] } : path === '/documents/mine' ? { items: [] } : [])
  vi.mocked(api.form).mockResolvedValue({ documentId: 'd', revisionId: 'r', title: '文书', frozenText: '前𠀀段。理由正文。后𠀀段', textLengthCp: 12, candidateStartCp: 4, candidateEndCp: 9, warnings: [] })
  const w = await render(DocumentsView)
  await w.get('textarea').setValue('前𠀀段。理由正文。后𠀀段')
  await w.findAll('button').find(b => b.text() === '导入并识别范围')!.trigger('click')
  await flushPromises()
  expect(w.find('.reason-before').text()).toContain('前𠀀段。')
  expect(w.find('.reason-preview').text()).toBe('理由正文。')
  expect(w.find('.reason-after').text()).toContain('后𠀀段')
  await w.findAll('input[type="number"]')[1].setValue(7)
  expect(w.find('.reason-preview').text()).toBe('理由正')
  expect(w.find('.reason-after').text()).toContain('文。后𠀀段')
})
