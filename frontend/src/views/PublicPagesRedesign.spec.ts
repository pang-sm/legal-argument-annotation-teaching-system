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

const metadataInputs = [
  {
    documentType: 'ORDINARY',
    fields: [
      ['案号', 'caseNo', '（2026）虚构民初1号'],
      ['裁判法院', 'courtName', '虚构测试法院'],
      ['法院层级', 'courtLevel', '基层'],
      ['审级', 'trialLevel', '一审'],
      ['裁判日期', 'judgmentDate', '2026-12-01'],
      ['案件性质', 'caseNature', '民事'],
      ['案由', 'causeOfAction', '合同纠纷'],
      ['裁判结果类型', 'resultType', '部分支持']
    ]
  },
  {
    documentType: 'GUIDING',
    fields: [
      ['案件名称', 'caseName', '虚构指导案例'],
      ['发布时间', 'publicationDate', '2026-12-02'],
      ['案件类型', 'caseType', '行政'],
      ['相关法条', 'relatedArticles', '合成测试法条甲'],
      ['裁判要点', 'keyPoints', '合成裁判要点']
    ]
  },
  {
    documentType: 'REFERENCE',
    fields: [
      ['案件名称', 'caseName', '虚构参考案例'],
      ['入库编号', 'repositoryNo', 'TEST-REFERENCE-01'],
      ['案件类型', 'caseType', '刑事'],
      ['相关法条', 'relatedArticles', '合成测试法条乙'],
      ['裁判要旨', 'holdingSummary', '合成裁判要旨']
    ],
    sourceUri: 'https://example.test/synthetic-reference'
  }
]

it.each(metadataInputs)('$documentType 文书按类别输入并提交每项专属元数据', async ({ documentType, fields, sourceUri }) => {
  vi.mocked(api.get).mockResolvedValue({ items: [] })
  vi.mocked(api.form).mockResolvedValue({
    documentId: 'document', revisionId: 'r', title: '虚构验收文书',
    frozenText: '甲。', textLengthCp: 2, candidateStartCp: 0, candidateEndCp: 2, warnings: []
  })

  const w = await render(DocumentsView)
  await w.get('select').setValue(documentType)
  const labels = w.findAll('.metadata-details label')
  expect(labels.map(label => label.element.firstChild?.textContent?.trim())).toEqual(fields.map(([name]) => name))
  for (const [index, [, , value]] of fields.entries()) {
    await labels[index].get('input, select, textarea').setValue(value)
  }
  await w.get('textarea[placeholder="也可以直接粘贴裁判文书正文"]').setValue('甲。')
  if (sourceUri) {
    const source = w.get('input[placeholder="https://…"]')
    expect(source.element.parentElement?.textContent).toContain('原始文书来源 URI')
    await source.setValue(sourceUri)
  }

  const importButton = w.findAll('button').find(button => button.text() === '导入并识别范围')!
  await importButton.trigger('click')
  await flushPromises()
  const [path, payload] = vi.mocked(api.form).mock.calls[0]
  expect(path).toBe('/documents/import')
  expect(payload.get('documentType')).toBe(documentType)
  expect(JSON.parse(String(payload.get('metadata')))).toEqual(Object.fromEntries(fields.map(([, key, value]) => [key, value])))
  expect(payload.get('text')).toBe('甲。')
  expect(payload.get('sourceUri')).toBe(sourceUri ?? null)

  if (sourceUri) {
    const reopen = w.findAll('button').find(button => button.text() === '重新导入')!
    await reopen.trigger('click')
    const fileInput = w.get('input[type="file"]')
    const file = new File(['甲。'], 'synthetic-reference.txt', { type: 'text/plain' })
    Object.defineProperty(fileInput.element, 'files', { value: [file] })
    await fileInput.trigger('change')
    await w.findAll('button').find(button => button.text() === '导入并识别范围')!.trigger('click')
    const uploaded = vi.mocked(api.form).mock.calls[1][1]
    expect(uploaded.get('sourceUri')).toBe(sourceUri)
    expect(uploaded.get('file')).toBe(file)
    expect(uploaded.has('text')).toBe(false)
  }
})
