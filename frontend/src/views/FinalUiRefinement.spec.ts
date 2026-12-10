import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount, type VueWrapper } from '@vue/test-utils'
import WorkbenchView from './WorkbenchView.vue'
import LoginView from './LoginView.vue'
import GuideView from './GuideView.vue'
import { api } from '@/api/client'
import * as sessionStore from '@/stores/session'

const pushMock = vi.fn()
vi.mock('vue-router', () => ({
  useRoute: () => ({ params: { id: 'task-refine' }, query: {} }),
  useRouter: () => ({ push: pushMock })
}))
vi.mock('@/api/client', () => ({
  api: { get: vi.fn(), put: vi.fn(), post: vi.fn() },
  errorMessage: (e: Error) => e.message
}))
vi.mock('@/stores/toast', () => ({ toastError: vi.fn(), toastOk: vi.fn(), toastWarn: vi.fn() }))

const fullScrambledLabels = [
  { id: '1', guideVersionId: 'g1', code: 'GM-I', baseType: 'GM', proposition: true, sectionKey: 'gm-subtypes', definition: '法律解释：对法律条文含义、适用范围或适用条件所作的解释性判断。' },
  { id: '2', guideVersionId: 'g1', code: 'GF', baseType: 'GF', proposition: true, sectionKey: 'proposition', definition: '一般事实判断：为规范适用提供经验或背景支撑（不含法律领域），具有类案可重复适用性。' },
  { id: '3', guideVersionId: 'g1', code: 'SM', baseType: 'SM', proposition: true, sectionKey: 'sm-subtypes', definition: '普通个别规范判断：相关主体做出的具有法律意义的评价判断，其正确性依赖于对一般规范性判断的理解和解释。' },
  { id: '4', guideVersionId: 'g1', code: 'GM-U', baseType: 'GM', proposition: true, sectionKey: 'gm-subtypes', definition: '习惯与行业惯例：来源于社会习惯、交易习惯或行业通行规则的规范性判断。' },
  { id: '5', guideVersionId: 'g1', code: 'SM-C', baseType: 'SM', proposition: true, sectionKey: 'sm-subtypes', definition: '合同及合同解释：来源于合同条款或对合同条款的规范性解释。' },
  { id: '6', guideVersionId: 'g1', code: 'SF', baseType: 'SF', proposition: true, sectionKey: 'proposition', definition: '个别事实判断：关于案件中个别对象的事实判断，是规范适用的前提条件。' },
  { id: '7', guideVersionId: 'g1', code: 'GM-O', baseType: 'GM', proposition: true, sectionKey: 'gm-subtypes', definition: '其他规范判断：无法稳定归入上述类型的一般规范判断，以及各种非法源性质的规范性文件。' },
  { id: '8', guideVersionId: 'g1', code: 'GM-M', baseType: 'GM', proposition: true, sectionKey: 'gm-subtypes', definition: '道德与价值观念：基于价值判断、公序良俗或基本原则作出的规范性判断。' },
  { id: '9', guideVersionId: 'g1', code: 'GM-L', baseType: 'GM', proposition: true, sectionKey: 'gm-subtypes', definition: '法律条文：对属于法源的权威性规范性文件内容的直接引用或完全转述。' },
  { id: '10', guideVersionId: 'g1', code: 'JG', baseType: 'JG', proposition: false, sectionKey: 'non-proposition', definition: '判决依据：在总结性陈述后法院作出判决的依据。' },
  { id: '11', guideVersionId: 'g1', code: 'JD', baseType: 'JD', proposition: false, sectionKey: 'non-proposition', definition: '判决结果：法院最终做出的裁判决定。' },
  { id: '12', guideVersionId: 'g1', code: 'SS', baseType: 'SS', proposition: false, sectionKey: 'non-proposition', definition: '总结性陈述：法院最后对整体说理的总结。' },
  { id: '13', guideVersionId: 'g1', code: 'IS', baseType: 'IS', proposition: false, sectionKey: 'non-proposition', definition: '争议焦点：用来刻画法院对案件争议的概括表达，并非一方的主张或意见。' },
  { id: '14', guideVersionId: 'g1', code: 'Non-O', baseType: 'NON_O', proposition: false, sectionKey: 'non-proposition', definition: '其它非论证成分：不能归类到前述非论证成分的类型。' },
  { id: '15', guideVersionId: 'g1', code: 'AS', baseType: 'AS', proposition: false, sectionKey: 'non-proposition', definition: '态度声明：法院对相关主张态度的表达。' }
]

const guideSections = [
  { id: 's1', guideVersionId: 'g1', sectionKey: 'non-proposition', title: '4.1 非命题要素（非论证成分）', body: '正文', ordinal: 1 },
  { id: 's2', guideVersionId: 'g1', sectionKey: 'proposition', title: '4.2 命题要素类型', body: '正文', ordinal: 2 },
  { id: 's3', guideVersionId: 'g1', sectionKey: 'gm-subtypes', title: '4.2.3 一般规范判断的子类型', body: '正文', ordinal: 3 },
  { id: 's4', guideVersionId: 'g1', sectionKey: 'sm-subtypes', title: '4.2.4 个别规范判断的子类型', body: '正文', ordinal: 4 }
]

const wrappers: VueWrapper[] = []
afterEach(() => {
  wrappers.splice(0).forEach((w) => w.unmount())
  vi.restoreAllMocks()
})

describe('生产页面局部精简回归测试', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    vi.mocked(api.get).mockImplementation(async (path) => {
      if (path.endsWith('/drafts/me')) {
        return structuredClone({
          revision: 1,
          segVersionId: 'seg-1',
          segments: [
            { segmentId: 'p1', ordinal: 1, quote: '双方的约定是判断权利义务的依据。', startCp: 0, endCp: 16 },
            { segmentId: 'p2', ordinal: 2, quote: '甲方的内部使用不构成违反约定。', startCp: 16, endCp: 31 }
          ],
          elements: [{ segmentId: 'p1', labelCode: 'SF' }],
          relationNodes: [],
          roots: [],
          expressions: [],
          graph: null,
          warnings: [],
          staleSegmentation: false,
          validity: 'VALID'
        })
      }
      if (path.includes('segmentation-proposals')) {
        return structuredClone({ revision: 1, state: 'SUBMITTED', reasonText: '双方的约定是判断权利义务的依据。甲方的内部使用不构成违反约定。', reasonLengthCp: 31, spans: [{ startCp: 0, endCp: 16 }, { startCp: 16, endCp: 31 }] })
      }
      if (path.includes('/guides/')) {
        return structuredClone({ versionId: 'g1', versionCode: 'v1.2', sections: guideSections, labels: fullScrambledLabels })
      }
      return structuredClone({ id: 'task-refine', kind: 'FORMAL', name: '精简回归任务', documentType: 'ORDINARY', guideVersionId: 'g1', guideVersionCode: 'v1.2', myRole: 'ANNOTATOR', unifiedConfirmed: true, canAnnotate: true })
    })
  })

  it('要素标注工作台按真实指南顺序渲染15类精简标签按钮、独立展示完整释义并支持键盘浏览与细节收纳', async () => {
    const w = mount(WorkbenchView, { attachTo: document.body, global: { stubs: { RouterLink: true } } })
    wrappers.push(w)
    await flushPromises()
    await w.findAll('button').find((b) => b.text() === '② 要素类型')!.trigger('click')

    // 1. 15类标签按指南规定顺序排列
    const codes = w.findAll('.tag-btn code').map((el) => el.text())
    expect(codes).toEqual([
      'SF', 'GF', 'SM', 'SM-C',
      'GM-L', 'GM-I', 'GM-U', 'GM-M', 'GM-O',
      'IS', 'AS', 'SS', 'JG', 'JD', 'Non-O'
    ])

    // 2. 按钮展示代码与准确中文名称，不堆砌完整长定义
    const sfBtn = w.get('button[data-label-code="SF"]')
    expect(sfBtn.text()).toContain('SF')
    expect(sfBtn.text()).toContain('个别事实判断')
    expect(sfBtn.text()).not.toContain('规范适用的前提条件')

    // 3. 独立区域展示当前选中标签的完整释义与中文章节名（不外露内部 sectionKey）
    const defPanel = w.get('.label-definition-panel')
    expect(defPanel.text()).toContain('个别事实判断：关于案件中个别对象的事实判断，是规范适用的前提条件。')
    expect(defPanel.text()).toContain('4.2 命题要素类型')
    expect(defPanel.text()).not.toContain('proposition')

    // 4. 键盘方向键切换焦点并按需预览其他标签完整释义，不改变当前选中标签；Escape 恢复已选释义
    await sfBtn.trigger('keydown', { key: 'ArrowRight' })
    expect(defPanel.text()).toContain('一般事实判断：为规范适用提供经验或背景支撑')
    expect(defPanel.text()).toContain('正在预览释义')
    expect(w.get('button[data-label-code="SF"]').classes()).toContain('on')
    await w.get('button[data-label-code="GF"]').trigger('keydown', { key: 'Escape' })
    expect(defPanel.text()).toContain('当前已选')
    expect(defPanel.text()).toContain('个别事实判断：关于案件中个别对象的事实判断')

    // 5. 减少同一原文重复展示：完整原文与码点计数默认收纳在折叠详情中
    expect(w.find('.wb-context-ref').attributes('open')).toBeUndefined()
    expect(w.find('.seg-tech-details').attributes('open')).toBeUndefined()
    expect(w.find('.seg-tech-details').text()).toContain('16 码点')
    expect(w.findAll('.wb-left .seg-item .len')).toHaveLength(0)
  })

  it('登录页将系统名称与标识置于登录表单上方，去除冗余宣传文案并保留认证提交逻辑', async () => {
    const loginSpy = vi.spyOn(sessionStore, 'login').mockResolvedValue(undefined)
    const w = mount(LoginView, { global: { stubs: { RouterLink: true } } })
    wrappers.push(w)

    const html = w.html()
    expect(html.indexOf('法律论证标注与教学支持系统')).toBeLessThan(html.indexOf('账号登录'))
    expect(w.text()).not.toContain('以结构化方法分析裁判说理')
    expect(w.text()).not.toContain('阅读裁判理由，标注论证结构')

    await w.get('input[autocomplete="username"]').setValue('annotator_a')
    await w.get('input[type="password"]').setValue('demo1234')
    await w.get('form').trigger('submit')
    await flushPromises()
    expect(loginSpy).toHaveBeenCalledWith('annotator_a', 'demo1234')
    expect(pushMock).toHaveBeenCalledWith('/')
  })

  it('标注指南页标签字典同样按真实指南规定顺序排列', async () => {
    const w = mount(GuideView, { global: { stubs: { RouterLink: true } } })
    wrappers.push(w)
    await flushPromises()
    const codes = w.findAll('#guide-label-dictionary tbody .lbl').map((el) => el.text())
    expect(codes).toEqual([
      'SF', 'GF', 'SM', 'SM-C',
      'GM-L', 'GM-I', 'GM-U', 'GM-M', 'GM-O',
      'IS', 'AS', 'SS', 'JG', 'JD', 'Non-O'
    ])
  })
})
