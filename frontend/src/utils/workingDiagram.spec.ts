import { describe, expect, it } from 'vitest'
import type { RelationNodeInput } from '@/api/types'
import { connectedRoots, layoutDiagram } from './workingDiagram'

const relations: RelationNodeInput[] = [
  { id: 'j', kind: 'J', args: [{ segmentId: '1' }, { segmentId: '2' }] },
  { id: 's', kind: 'S', args: [{ relationId: 'j' }, { segmentId: '3' }] },
  { id: 'a', kind: 'A', args: [{ segmentId: '2' }, { relationId: 's' }] },
  { id: 'm', kind: 'M', args: [{ segmentId: '4' }, { segmentId: '5' }] }
]

describe('工作台实时论证图', () => {
  it('共享命题或子关系会合并结构，移除桥接关系后重新拆分', () => {
    expect(connectedRoots(['j', 'm', 'a', 's'], relations)).toEqual([['j', 'a', 's'], ['m']])
    const bridge: RelationNodeInput = { id: 'b', kind: 'S', args: [{ relationId: 'm' }, { segmentId: '1' }] }
    expect(connectedRoots(['j', 'm', 'b'], [...relations, bridge])).toEqual([['j', 'm', 'b']])
    expect(connectedRoots(['j', 'm'], relations)).toHaveLength(2)
  })

  it('重复命题有独立的定位路径，箭头指向有序参数的第二项', () => {
    const graph = layoutDiagram(['a'], relations)
    const repeated = graph.nodes.filter(n => n.id === '2')
    expect(new Set(repeated.map(n => n.path)).size).toBe(2)
    expect(graph.wires.filter(w => w.arrow).map(w => w.to.id)).toEqual(['3', 's'])
  })

  it('虚线预览不修改草稿，大型重复结构不会无限展开', () => {
    const copy = structuredClone(relations)
    const graph = layoutDiagram(['j'], relations, { ...relations[1], id: 'preview' })
    expect(graph.nodes.filter(n => n.preview)).toHaveLength(5)
    expect(relations).toEqual(copy)
    const cyclic: RelationNodeInput = { id: 'loop', kind: 'J', args: [{ relationId: 'loop' }] }
    expect(layoutDiagram(['loop'], [cyclic]).error).toContain('结构过大')
  })
})
