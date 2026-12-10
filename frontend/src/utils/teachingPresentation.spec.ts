import { describe, expect, it } from 'vitest'
import { canonicalTeachingRelation, teachingAnswerText, teachingLabelText, teachingQuestionTitle } from './teachingPresentation'

const labels = [{ code: 'SF', definition: '个别事实判断：关于案件中个别对象的事实判断。' }, { code: 'SM-C', definition: '合同及合同解释：来源于合同条款。' }]

describe('教学题目可读展示与平面规范键', () => {
  it('使用绑定指南的真实完整中文名称，不猜测未知类型', () => {
    expect(teachingLabelText('SM-C', labels)).toBe('SM-C · 合同及合同解释')
    expect(teachingLabelText('NEW', labels)).toBe('NEW')
  })
  it('有序关系保留参数顺序，集合关系按服务端字符串排序', () => {
    expect(canonicalTeachingRelation('S', ['S2', 'S1'])).toBe('S(P:S2,P:S1)')
    expect(canonicalTeachingRelation('J', ['S2', 'S10', 'S1'])).toBe('J(P:S1,P:S10,P:S2)')
    expect(canonicalTeachingRelation('I', ['S2', 'S1'])).toBe('I(P:S1,P:S2)')
  })
  it('拒绝超出学生端能力的空参数、重复、嵌套与不合数量的题目', () => {
    expect(() => canonicalTeachingRelation('S', ['S1'])).toThrow()
    expect(() => canonicalTeachingRelation('M', ['S1', 'S2', 'S3'])).toThrow()
    expect(() => canonicalTeachingRelation('I', ['S1', 'S1'])).toThrow()
    expect(() => canonicalTeachingRelation('J', ['S1', 'S(P:S2,P:S3)'])).toThrow()
  })
  it('标准答案 JSON 变成中文标签，规范键变成可读方向', () => {
    expect(teachingAnswerText('{"labelCode":"SF"}', 'ELEMENT_LABEL', labels)).toBe('SF · 个别事实判断')
    expect(teachingAnswerText('{"canonicalKey":"S(P:S1,P:S2)"}', 'RELATION_KEY', labels)).toBe('支持关系（S1 → S2）')
    expect(teachingQuestionTitle('ELEMENT_LABEL', 'S2')).toBe('要素类型题 · 片段 S2')
    expect(teachingQuestionTitle('RELATION_KEY', 'S(P:S1,P:S2)')).toBe('论证关系题 · 支持关系（S1 → S2）')
  })
})
