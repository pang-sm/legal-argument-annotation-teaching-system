import { expect, it } from 'vitest'
import { compareResults, type SnapshotContent } from './resultComparison'

const segments = ['a', 'b','c'].map((segmentId, i) => ({
  segmentId, ordinal: i + 1, quote: segmentId, startCp: i, endCp: i + 1
}))
const result: SnapshotContent = {
  segmentation: { segVersionId: 'cut', segments },
  elements: [{ segmentId: 'a', labelCode: 'SF', propositionText: '已交付' }],
  roots: ['top'],
  relationNodes: [
    { id: 'top', kind: 'S', args: [{ relationId: 'nested' }, { segmentId: 'c' }] },
    { id: 'nested', kind: 'J', args: [{ segmentId: 'a' }, { segmentId: 'b' }] }
  ]
}

it('按统一片段标识对齐，识别命题文本差异及切割版本变化', () => {
  const other = structuredClone(result)
  other.elements![0].propositionText = '未交付'
  other.segmentation!.segments!.reverse()
  expect(compareResults(result, other).rows.filter(row => row.changed).map(row => row.segment.segmentId)).toEqual(['a'])
  other.segmentation!.segVersionId = 'another'
  expect(compareResults(result, other).aligned).toBe(false)
})

it.each(['J','I','S','M','A'] as const)('嵌套关系 %s 按成员顺序规则比较', kind => {
  const first = structuredClone(result)
  first.relationNodes![1].kind = kind
  const second = structuredClone(first)
  second.relationNodes![1].args.reverse()
  second.relationNodes![1].id = 'another'
  second.relationNodes![0].args[0].relationId = 'another'
  const changes = compareResults(first, second).relations.filter(row => row.changed)
  expect(changes).toHaveLength(kind === 'J' || kind === 'I' ? 0 : 2)
})
