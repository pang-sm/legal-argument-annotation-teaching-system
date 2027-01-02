import type { ElementInput, RelationNodeInput, SegmentView } from '@/api/types'

export interface SnapshotContent {
  segmentation?: { segVersionId?: string; segments?: SegmentView[] }
  elements?: ElementInput[]
  relationNodes?: RelationNodeInput[]
  roots?: string[]
}

export function indexResult(data: SnapshotContent) {
  const segments = new Map(data.segmentation?.segments?.map(s => [s.segmentId, s]))
  const elements = new Map(data.elements?.map(e => [e.segmentId, e]))
  const nodes = new Map(data.relationNodes?.map(n => [n.id, n]))
  const cache = new Map<string, { key: string; expression: string; evidence: string[] }>()
  function describe(id: string, depth = 0): { key: string; expression: string; evidence: string[] } {
    const cached = cache.get(id)
    if (cached) return cached
    const node = nodes.get(id)
    if (!node || depth > 30) return { key: '?' + id, expression: '…', evidence: [] }
    const parts = node.args.map(arg => arg.segmentId
      ? { key: 'P:' + arg.segmentId, expression: 'P' + (segments.get(arg.segmentId)?.ordinal ?? '?'), evidence: [arg.segmentId] }
      : describe(arg.relationId ?? '', depth + 1))
    const keys = parts.map(p => p.key)
    if (node.kind === 'J' || node.kind === 'I') keys.sort()
    const info = {
      key: node.kind + '(' + keys.join(',') + ')',
      expression: node.kind + '(' + parts.map(p => p.expression).join(', ') + ')',
      evidence: [...new Set(parts.flatMap(p => p.evidence))]
    }
    cache.set(id, info)
    return info
  }
  const roots = new Map((data.roots ?? []).map(id => {
    const info = describe(id)
    return [info.key, { id, ...info }] as const
  }))
  return { segments, elements, roots, describe }
}

export function compareResults(left: SnapshotContent, right: SnapshotContent) {
  const a = indexResult(left)
  const b = indexResult(right)
  const aligned = left.segmentation?.segVersionId === right.segmentation?.segVersionId
    && a.segments.size === b.segments.size && [...a.segments.keys()].every(id => b.segments.has(id))
  const rows = [...b.segments.values()].map(segment => {
    const first = a.elements.get(segment.segmentId)
    const second = b.elements.get(segment.segmentId)
    return { segment, first, second, changed: first?.labelCode !== second?.labelCode
      || (first?.propositionText ?? '') !== (second?.propositionText ?? '') }
  })
  const relations = [...new Set([...a.roots.keys(), ...b.roots.keys()])].map(key => {
    const first = a.roots.get(key)
    const second = b.roots.get(key)
    const root = second ?? first!
    const evidence = root.evidence.map(id => (second ? b : a).segments.get(id))
    return { first, second, root, evidence, changed: !first || !second }
  })
  return { aligned, rows, relations }
}
