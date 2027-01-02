import type { RelationNodeInput } from '@/api/types'

export type Pick = { type: 'segment' | 'relation'; id: string }
export type Point = { x: number; y: number }
export type DiagramNode = Point & Pick & { path: string; kind?: string; preview: boolean }
export type Wire = { from: DiagramNode; to: DiagramNode; arrow: boolean; preview: boolean }

// 根关系共享同一个命题或子关系时属于同一结构。未列入根的关系仍可在关系列表编辑。
export function connectedRoots(roots: string[], relations: RelationNodeInput[]) {
  const byId = new Map(relations.map(r => [r.id, r]))
  const owners = new Map<string, number>()
  const groups = roots.map((_, i) => i)
  function group(i: number): number {
    while (groups[i] !== i) i = groups[i]
    return i
  }
  roots.forEach((root, i) => {
    const stack = ['r:' + root]
    while (stack.length) {
      const key = stack.pop()!
      const owner = owners.get(key)
      if (owner !== undefined) {
        groups[group(i)] = group(owner)
        continue
      }
      owners.set(key, i)
      if (key.startsWith('r:')) {
        for (const arg of byId.get(key.slice(2))?.args ?? []) {
          if (arg.segmentId) stack.push('p:' + arg.segmentId)
          if (arg.relationId) stack.push('r:' + arg.relationId)
        }
      }
    }
  })
  const result = new Map<number, string[]>()
  roots.forEach((id, i) => {
    const key = group(i)
    if (!result.has(key)) result.set(key, [])
    result.get(key)!.push(id)
  })
  return [...result.values()]
}

// 以出现路径区分同一命题的多个图元。每棵子树返回占用尺寸及对外连接点。
export function layoutDiagram(roots: string[], relations: RelationNodeInput[], preview?: RelationNodeInput) {
  const nodes: DiagramNode[] = []
  const wires: Wire[] = []
  const byId = new Map(relations.map(r => [r.id, r]))
  if (preview) byId.set(preview.id, preview)
  let count = 0
  function place(pick: Pick, x: number, y: number, path: string, depth: number, pending: boolean):
    { width: number; height: number; node: DiagramNode } {
    if (++count > 600 || depth > 100) throw new RangeError('展开结构过大，请选择单个结构或在列表核对。')
    const r = pick.type === 'relation' ? byId.get(pick.id) : undefined
    const node = { ...pick, path, x: x + 38, y: y + 34, kind: r?.kind, preview: pending }
    nodes.push(node)
    if (!r) return { width: 76, height: 68, node }
    const ordered = ['S', 'M', 'A'].includes(r.kind)
    let width = 0
    let height = 0
    const children = r.args.map((arg, index) => {
      const child: Pick = arg.segmentId ? { type: 'segment', id: arg.segmentId } : { type: 'relation', id: arg.relationId! }
      const first = nodes.length
      const box = place(child, x + (ordered ? width : 0), y + (ordered ? 0 : height), path + '.' + index, depth + 1, pending)
      if (ordered) {
        if (!index) node.x = x + box.width + 52
        width += box.width + 104
        height = Math.max(height, box.height)
      } else {
        width = Math.max(width, box.width)
        height += box.height
      }
      return { ...box, first, end: nodes.length }
    })
    node.y = y + height / 2
    if (!ordered) node.x = x + width + 54
    children.forEach((box, i) => {
      if (ordered && box.height < height) {
        for (let j = box.first; j < box.end; j++) nodes[j].y += (height - box.height) / 2
      }
      const target = ordered && i === 1
      wires.push({ from: target ? node : box.node, to: target ? box.node : node, arrow: target, preview: pending })
    })
    return { node, width: ordered ? width - 104 : width + 90, height }
  }
  let height = 12
  let width = 0
  try {
    for (const id of preview ? [preview.id, ...roots] : roots) {
      const box = place({ type: 'relation', id }, 10, height, id, 0, id === preview?.id)
      height += box.height + 36
      width = Math.max(width, box.width + 20)
    }
    return { nodes, wires, width, height, error: '' }
  } catch (error) {
    if (!(error instanceof RangeError)) throw error
    return { nodes: [], wires: [], width: 0, height: 0, error: error.message }
  }
}
