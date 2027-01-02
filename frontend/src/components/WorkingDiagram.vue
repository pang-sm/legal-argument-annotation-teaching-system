<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import type { RelationNodeInput, SegmentView } from '@/api/types'
import { connectedRoots, layoutDiagram, type DiagramNode, type Pick, type Point, type Wire } from '@/utils/workingDiagram'

const props = defineProps<{
  relations: RelationNodeInput[]
  roots: string[]
  segments: SegmentView[]
  members: Pick[]
  preview?: RelationNodeInput
  highlight: string | null
  hover: string
  positions: Map<string, Point>
}>()
const emit = defineEmits<{ pick: [item: Pick]; hover: [id: string] }>()
const groups = computed(() => connectedRoots(props.roots, props.relations))
const group = ref('')
const zoom = ref(1)
const svg = ref<SVGSVGElement>()
const labels = computed(() => new Map(props.segments.map(s => [s.segmentId, s])))
const names: Record<string,string> = { S: '支持', A: '反对', J: '组合', I: '同一', M: '匹配' }
const scope = computed(() => groups.value.find(g => g[0] === group.value) ?? props.roots)
watch(groups, list => { if (!list.some(g => g[0] === group.value)) group.value = '' })
const diagram = computed(() => layoutDiagram(scope.value, props.relations, props.preview))
const key = (n: DiagramNode) => group.value + '/' + n.path
const pos = (n: DiagramNode) => props.positions.get(key(n)) ?? n
const rank = (n: DiagramNode) => props.members.findIndex(m => m.id === n.id && m.type === n.type) + 1
function reset() {
  for (const node of diagram.value.nodes) props.positions.delete(key(node))
  zoom.value = 1
}
function line(w: Wire) {
  const a = pos(w.from), b = pos(w.to)
  const dx = b.x - a.x, dy = b.y - a.y
  const gap = w.to.kind ? 15 / Math.max(1, Math.hypot(dx,dy)) : 1 / Math.max(1, Math.abs(dx)/31, Math.abs(dy)/20)
  return 'M' + a.x + ',' + a.y + 'L' + (b.x - dx * gap) + ',' + (b.y - dy * gap)
}

let drag: { start: Point; base: Point; moved: boolean; pointer: number } | undefined
function locationOf(e: PointerEvent) {
  return new DOMPoint(e.clientX, e.clientY).matrixTransform(svg.value!.getScreenCTM()!.inverse())
}
function start(e: PointerEvent, n: DiagramNode) {
  if (e.button !== 0) return
  drag = { start: locationOf(e), base: pos(n), moved: false, pointer: e.pointerId }
  ;(e.currentTarget as Element).setPointerCapture(e.pointerId)
}
function move(e: PointerEvent, n: DiagramNode) {
  if (!drag || e.pointerId !== drag.pointer) return
  const point = locationOf(e)
  const dx = point.x - drag.start.x, dy = point.y - drag.start.y
  if (!drag.moved && Math.hypot(dx, dy) < 4) return
  drag.moved = true
  props.positions.set(key(n), {
    x: Math.max(32, Math.min(diagram.value.width - 32, drag.base.x + dx)),
    y: Math.max(22, Math.min(diagram.value.height - 32, drag.base.y + dy))
  })
}
function finish(e: PointerEvent, n: DiagramNode) {
  if (drag?.pointer !== e.pointerId) return
  if (!drag.moved && n.id !== props.preview?.id) emit('pick', n)
  drag = undefined
}
</script>

<template>
  <div class="diagram">
    <div class="tools">
      <select v-model="group" aria-label="选择独立结构">
        <option value="">全部结构 · {{ groups.length }}</option>
        <option v-for="(ids,i) in groups" :key="ids[0]" :value="ids[0]">结构 {{ i + 1 }} · {{ ids.length }} 个根</option>
      </select>
      <button @click="reset">重置布局</button>
    </div>
    <div class="surface">
      <p v-if="diagram.error">{{ diagram.error }}</p>
      <p v-else-if="!diagram.nodes.length">暂无根关系。选择命题或已有关系后，在此预览结构。</p>
      <svg v-else ref="svg" :viewBox="`0 0 ${diagram.width} ${diagram.height}`"
        :style="{ width: zoom * 100 + '%', minWidth: diagram.width * zoom * .65 + 'px', maxWidth: diagram.width * zoom * 1.08 + 'px' }"
        aria-label="草稿关系结构">
        <defs><marker id="live-tip" markerWidth="7" markerHeight="7" refX="6" refY="3" orient="auto"><path d="M0 0L6 3L0 6Z" fill="#47766a"/></marker></defs>
        <path v-for="(wire,i) in diagram.wires" :key="i" :d="line(wire)" stroke="#47766a" stroke-width="1.6"
          :stroke-dasharray="wire.preview ? '5 4' : undefined" :marker-end="wire.arrow ? 'url(#live-tip)' : undefined"/>
        <g v-for="n in diagram.nodes" :key="n.path" :transform="`translate(${pos(n).x} ${pos(n).y})`" role="button" tabindex="0"
          :class="{ active: rank(n) || hover===n.id || highlight===n.id, preview:n.preview }"
          @pointerdown="start($event,n)" @pointermove="move($event,n)" @pointerup="finish($event,n)" @pointercancel="drag=undefined"
          @mouseenter="emit('hover',n.id)" @mouseleave="emit('hover','')" @keydown.enter.prevent="n.id!==preview?.id && emit('pick',n)">
          <title>{{ n.kind ? names[n.kind] : labels.get(n.id)?.quote }}</title>
          <template v-if="!n.kind">
            <rect x="-28" y="-18" width="56" height="36" rx="5"/>
            <text y="5">P{{ labels.get(n.id)?.ordinal }}</text>
          </template>
          <template v-else>
            <circle r="13" :style="{ fill:n.kind==='S' ? '#195645' : 'white' }"/>
            <text y="5">{{ n.kind==='I' ? '/' : ['M','J'].includes(n.kind) ? '+' : '' }}</text>
            <text y="29" font-size="12">{{ names[n.kind] }}</text>
          </template>
          <text v-if="rank(n)" x="23" y="-20" fill="#a95e1f">{{ rank(n) }}</text>
        </g>
      </svg>
    </div>
    <div class="tools">
      <span>{{ preview ? '虚线为待添加关系' : '点击选取 · 拖动排版' }}</span>
      <button aria-label="缩小" @click="zoom=Math.max(.5,zoom-.25)">−</button>
      <button @click="zoom=1">适应宽度</button>
      <button aria-label="放大" @click="zoom=Math.min(3,zoom+.25)">＋</button>
    </div>
  </div>
</template>

<style scoped>
.diagram { display:flex; flex-direction:column; height:100%; min-height:300px; color:#345349 }
.surface { background:radial-gradient(#d1e2da 1px,transparent 1px) 0 0/18px 18px #fafcf9; flex:1; overflow:auto; min-height:180px }
.tools { display:flex; gap:5px; align-items:center; flex-wrap:wrap; padding:9px 12px; background:#fafbf8; border-block:1px solid #dee6df; font-size:12px }
.tools span { margin-right:auto }
button, select { font:inherit; color:inherit; background:white; border:1px solid #d4dfda; border-radius:20px; padding:6px 9px; cursor:pointer }
select { min-width:100px; flex:1 }
p { padding:26px; line-height:1.8; color:#637970 }
svg { display:block; margin:12px auto }
g { cursor:grab; touch-action:none; user-select:none }
g:active { cursor:grabbing }
text { text-anchor:middle; pointer-events:none; font-family:Georgia,SimSun,serif }
rect,circle { fill:white; stroke:#1d584b; stroke-width:1.7 }
.active :is(rect,circle),g:focus :is(rect,circle) { stroke:#be7735; stroke-width:3; fill:#fdf1da }
.preview :is(rect,circle) { stroke-dasharray:4 3 }
</style>
