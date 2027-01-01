import { describe, expect, it } from 'vitest'
import {
  describeRelationMeaning,
  extractRelationOrdinals,
  extractRelationRootKind,
  relationDiffKindLabel,
  resolveRelationKey
} from './relationPresentation'

describe('关系裁定中文语义与原文证据解析', () => {
  const ordinals = new Map<string, number>([
    ['seg-1', 1],
    ['seg-2', 2],
    ['seg-3', 3]
  ])

  it('将平面与嵌套规范键转换为自然中文关系含义', () => {
    expect(describeRelationMeaning('S(P:seg-1,P:seg-2)', ordinals)).toBe('P1 支持 P2')
    expect(describeRelationMeaning('A(P2, P1)')).toBe('P2 反对 P1')
    expect(describeRelationMeaning('S(J(P1, P2), P3)')).toBe('（P1 与 P2 组合）支持 P3')
    expect(describeRelationMeaning('S(P:seg-1,M(P:seg-2,P:seg-3))', ordinals)).toBe('P1 支持（P2 匹配 P3）')
    expect(describeRelationMeaning('I(P1, P2, P3)')).toBe('P1 与 P2 与 P3 同一')
  })

  it('按出现顺序去重提取关联片段序号用于呈现原文证据', () => {
    expect(extractRelationOrdinals('S(P:seg-1,M(P:seg-2,P:seg-1))', ordinals)).toEqual([1, 2])
    expect(extractRelationOrdinals('S(P3,P1) A(P1,P2)')).toEqual([3, 1, 2])
  })

  it('保留精确可读表达式并正确翻译差异类型', () => {
    expect(resolveRelationKey('S(P:seg-1,M(P:seg-2,P:seg-1))', ordinals)).toBe('S(P1,M(P2,P1))')
    expect(extractRelationRootKind('M(P1, P2)')).toBe('M')
    expect(relationDiffKindLabel('DIRECTION')).toBe('方向不同')
    expect(relationDiffKindLabel('MISSING')).toBe('单方缺失')
    expect(relationDiffKindLabel('MEMBERS')).toBe('成员或结构不同')
    expect(relationDiffKindLabel('ONLY_A')).toBe('仅第一份包含')
    expect(relationDiffKindLabel('ONLY_B')).toBe('仅第二份包含')
  })
})
