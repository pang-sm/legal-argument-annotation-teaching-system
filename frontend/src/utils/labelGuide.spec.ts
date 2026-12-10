import { describe, expect, it } from 'vitest'
import type { LabelDefinition } from '@/api/types'
import { extractLabelName, groupLabelsByGuide, resolveSectionTitle } from './labelGuide'

function makeLabel(code: string, baseType: string, proposition: boolean, sectionKey: string, definition: string): LabelDefinition {
  return { id: code, guideVersionId: 'v1.2', code, baseType, proposition, sectionKey, definition }
}

const scrambledGuideLabels: LabelDefinition[] = [
  makeLabel('GM-I', 'GM', true, 'gm-subtypes', '法律解释：对法律条文含义、适用范围或适用条件所作的解释性判断。'),
  makeLabel('GF', 'GF', true, 'proposition', '一般事实判断：为规范适用提供经验或背景支撑（不含法律领域），具有类案可重复适用性。'),
  makeLabel('SM', 'SM', true, 'sm-subtypes', '普通个别规范判断：相关主体做出的具有法律意义的评价判断。'),
  makeLabel('GM-U', 'GM', true, 'gm-subtypes', '习惯与行业惯例：来源于社会习惯、交易习惯或行业通行规则的规范性判断。'),
  makeLabel('SM-C', 'SM', true, 'sm-subtypes', '合同及合同解释：来源于合同条款或对合同条款的规范性解释。'),
  makeLabel('SF', 'SF', true, 'proposition', '个别事实判断：关于案件中个别对象的事实判断，是规范适用的前提条件。'),
  makeLabel('GM-O', 'GM', true, 'gm-subtypes', '其他规范判断：无法稳定归入上述类型的一般规范判断。'),
  makeLabel('GM-M', 'GM', true, 'gm-subtypes', '道德与价值观念：基于价值判断、公序良俗或基本原则作出的规范性判断。'),
  makeLabel('GM-L', 'GM', true, 'gm-subtypes', '法律条文：对属于法源的权威性规范性文件内容的直接引用或完全转述。'),
  makeLabel('JG', 'JG', false, 'non-proposition', '判决依据：在总结性陈述后法院作出判决的依据。'),
  makeLabel('JD', 'JD', false, 'non-proposition', '判决结果：法院最终做出的裁判决定。'),
  makeLabel('SS', 'SS', false, 'non-proposition', '总结性陈述：法院最后对整体说理的总结。'),
  makeLabel('IS', 'IS', false, 'non-proposition', '争议焦点：用来刻画法院对案件争议的概括表达。'),
  makeLabel('Non-O', 'NON_O', false, 'non-proposition', '其它非论证成分：不能归类到前述非论证成分的类型。'),
  makeLabel('AS', 'AS', false, 'non-proposition', '态度声明：法院对相关主张态度的表达。')
]

describe('labelGuide 真实指南分类与顺序', () => {
  it('将乱序返回的 15 类标签按真实指南分类与规定顺序排列', () => {
    const groups = groupLabelsByGuide(scrambledGuideLabels)
    expect(groups.map((g) => g.key)).toEqual(['fact', 'sm', 'gm', 'non-proposition'])
    expect(groups.flatMap((g) => g.labels.map((l) => l.code))).toEqual([
      'SF', 'GF',
      'SM', 'SM-C',
      'GM-L', 'GM-I', 'GM-U', 'GM-M', 'GM-O',
      'IS', 'AS', 'SS', 'JG', 'JD', 'Non-O'
    ])
  })

  it('从真实指南定义中提取准确中文名称而不硬编码缩略名', () => {
    expect(extractLabelName({ code: 'SM-C', definition: '合同及合同解释：来源于合同条款。' })).toBe('合同及合同解释')
    expect(extractLabelName({ code: 'Non-O', definition: '其它非论证成分：不能归类到前述类型。' })).toBe('其它非论证成分')
    expect(extractLabelName({ code: 'CUSTOM', definition: '' })).toBe('CUSTOM')
  })

  it('将内部 sectionKey 解析为真实中文章节标题，避免外露内部节键', () => {
    const sections = [
      { id: '1', guideVersionId: 'v1.2', sectionKey: 'sm-subtypes', title: '4.2.4 个别规范判断的子类型', body: '', ordinal: 6 }
    ]
    expect(resolveSectionTitle('sm-subtypes', sections)).toBe('4.2.4 个别规范判断的子类型')
    expect(resolveSectionTitle('unknown-key', sections)).toBe('')
    expect(resolveSectionTitle('§4.2', sections)).toBe('§4.2')
  })
})
