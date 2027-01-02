<script setup lang="ts">
import { computed, ref, useId, watch } from 'vue'
import { parseRelationAst, relationKindName } from '@/utils/relationPresentation'

const props = defineProps<{ expression: string; selected?: number; labels: Map<number, string> }>()
const emit = defineEmits<{ select: [ordinal: number] }>()
const tree = ref(false)
const arrow = 'candidate-arrow-' + useId()
type Point = { x: number; y: number }
type Node = Point & { text: string; ordinal?: number; depth: number }
const moved = ref<Record<number, Point>>({})
const svg = ref<SVGSVGElement>()
let drag: { index: number; start: Point; node: Point } | undefined
watch(() => props.expression, () => { moved.value = {}; drag = undefined })

// Only arrange a local view of this candidate. The confirmed graph comes from the draft API.
const layout = computed(() => {
  if (props.expression.split(/[,(]/).length > 600) return null
  const root = parseRelationAst(props.expression, new Map())
  if (!root) return null
  const nodes: Node[] = []
  const links: { from: number; to: number; directed: boolean }[] = []
  let row = 0
  const outline: Node[] = []
  function visit(node: NonNullable<typeof root>, depth: number): number {
    if (node.type === 'leaf') {
      const leaf = { text: node.label, ordinal: node.ordinal ?? undefined, depth, x: 0, y: 56 + row++ * 84 }
      outline.push(leaf)
      return nodes.push(leaf) - 1
    }
    outline.push({ text: node.kind, depth, x: 0, y: 0 })
    const children = node.args.map(arg => visit(arg, depth + 1))
    const index = nodes.push({ text: node.kind, depth, x: 0,
      y: children.length ? (nodes[children[0]].y + nodes[children[children.length - 1]].y) / 2 : 56 }) - 1
    const directed = ['S','A','M'].includes(node.kind)
    children.forEach((child, i) => links.push({
      from: directed && i === 1 ? index : child,
      to: directed && i === 1 ? child : index,
      directed: directed && i === 1
    }))
    return index
  }
  visit(root, 0)
  const width = Math.max(360, 110 + Math.max(...nodes.map(n => n.depth)) * 122)
  nodes.forEach(node => { node.x = width - 56 - node.depth * 122 })
  if (nodes.length === 3 && root.type === 'relation' && root.args.length === 2) {
    nodes[0].x = 54
    nodes[1].x = width - 54
    nodes[2].x = width / 2
    nodes.forEach(n => { n.y = 76 })
    row = 1
  }
  return { nodes, links, outline, width, height: Math.max(166, row * 84 + 42) }
})
const points = computed(() => layout.value?.nodes.map((n, i) => ({ ...n, ...moved.value[i] })) ?? [])
function point(e: PointerEvent) {
  const matrix = svg.value!.getScreenCTM()!
  return new DOMPoint(e.clientX, e.clientY).matrixTransform(matrix.inverse())
}
function start(e: PointerEvent, index: number) {
  if (e.button !== 0) return
  const el = e.currentTarget as SVGGElement
  el.setPointerCapture(e.pointerId)
  drag = { index, start: point(e), node: points.value[index] }
}
function move(e: PointerEvent) {
  if (!drag || !layout.value) return
  const p = point(e)
  moved.value[drag.index] = {
    x: Math.max(38, Math.min(layout.value.width - 38, drag.node.x + p.x - drag.start.x)),
    y: Math.max(26, Math.min(layout.value.height - 50, drag.node.y + p.y - drag.start.y))
  }
}
function select(node: Node) {
  if (node.ordinal != null) emit('select', node.ordinal)
}
</script>

<template>
  <div class="switch">
    <button :aria-pressed="!tree" @click="tree = false">论证图</button>
    <button :aria-pressed="tree" @click="tree = true">嵌套结构</button>
  </div>
  <template v-if="layout">
    <div v-if="tree" class="outline">
      <button v-for="(node, i) in layout.outline" :key="i" :disabled="node.ordinal == null"
        :style="{ marginLeft: node.depth * 16 + 'px' }" @click="select(node)">
        {{ node.ordinal != null ? node.text : relationKindName(node.text) }}
      </button>
    </div>
    <template v-else>
      <div class="tools">拖动节点调整位置<button @click="moved = {}">重置布局</button></div>
      <div class="diagram">
        <svg ref="svg" :viewBox="'0 0 ' + layout.width + ' ' + layout.height" :style="{ minWidth:layout.width + 'px' }"
          aria-label="关系结构图" @pointermove="move" @lostpointercapture="drag = undefined">
          <defs>
            <marker :id="arrow" markerWidth="7" markerHeight="7" refX="6" refY="3.5" orient="auto">
              <path d="M0 0L7 3.5L0 7Z" fill="#376859"/>
            </marker>
          </defs>
          <g v-for="(edge, i) in layout.links" :key="i" stroke="#376859" stroke-width="1.7">
            <line :x1="points[edge.from].x" :y1="points[edge.from].y" :x2="points[edge.to].x" :y2="points[edge.to].y"/>
            <line v-if="edge.directed" :x1="points[edge.from].x" :y1="points[edge.from].y"
              :x2="(points[edge.from].x + points[edge.to].x)/2" :y2="(points[edge.from].y + points[edge.to].y)/2"
              :marker-end="'url(#' + arrow + ')'"/>
          </g>
          <g v-for="(node,i) in points" :key="i" class="node" :transform="'translate('+node.x+','+node.y+')'"
            :tabindex="node.ordinal != null ? 0 : undefined" :role="node.ordinal != null ? 'button' : undefined"
            @pointerdown="start($event,i)" @click="select(node)" @keydown.enter="select(node)" @keydown.space.prevent="select(node)">
            <rect v-if="node.ordinal != null" x="-32" y="-20" width="64" height="40" rx="6"
              stroke="#155448" stroke-width="2" :fill="selected === node.ordinal ? '#dceee5' : 'white'"/>
            <circle v-else r="14" :fill="node.text === 'S' ? '#155448' : 'white'" stroke="#155448" stroke-width="2"/>
            <text y="6" text-anchor="middle" :fill="node.text === 'S' ? 'white' : '#155448'">{{ node.text }}</text>
            <text y="40" font-size="13" text-anchor="middle" fill="#855b34">{{ node.ordinal != null ? labels.get(node.ordinal) || '待定' : relationKindName(node.text) }}</text>
          </g>
        </svg>
      </div>
    </template>
  </template>
  <p v-else>结构较复杂，请核对下方表达式。</p>
  <code>{{ expression }}</code>
</template>

<style scoped>
.switch,.tools { display:flex; gap:8px; align-items:center; justify-content:space-between; margin:10px 0; color:#61746e; font-size:13px }
button { border:1px solid #d6e3dc; border-radius:20px; padding:8px 12px; background:white; cursor:pointer; color:#164b3c }
.switch button { flex:1 }
button:hover,button[aria-pressed=true] { background:#e9f3ed; border-color:#83ab98 }
.diagram,.outline { overflow:auto; max-height:360px; border-radius:10px; border:1px solid #dfebe4; background:radial-gradient(#cee1d8 1px,transparent 1px) 0 0 / 18px 18px #fafcfa }
.outline button { display:block; margin:6px }
svg { display:block; width:100% }
.node { cursor:grab; user-select:none; touch-action:none }
code { display:block; padding:12px; overflow-wrap:anywhere; text-align:center }
</style>
