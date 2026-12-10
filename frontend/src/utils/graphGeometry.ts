import type { GraphNode } from '@/api/types'

/** 与服务端 SVG 一致：中心连线与实际图元外形的交点，兼容同层和反向边。 */
function boundary(node: GraphNode, dx: number, dy: number) {
  if (dx === 0 && dy === 0) return { x: node.x, y: node.y }
  const rectangle = node.kind === 'PROP' || node.relation === 'I'
  const halfWidth = node.kind === 'PROP' ? node.width / 2 : 17
  const halfHeight = node.kind === 'PROP' ? node.height / 2 : 13
  const scale = rectangle
    ? Math.min(dx === 0 ? Infinity : halfWidth / Math.abs(dx), dy === 0 ? Infinity : halfHeight / Math.abs(dy))
    : 14 / Math.hypot(dx, dy)
  return { x: node.x + dx * scale, y: node.y + dy * scale }
}

export function edgeEndpoints(from: GraphNode, to: GraphNode) {
  const dx = to.x - from.x
  const dy = to.y - from.y
  const start = boundary(from, dx, dy)
  const end = boundary(to, -dx, -dy)
  return { x1: start.x, y1: start.y, x2: end.x, y2: end.y }
}
