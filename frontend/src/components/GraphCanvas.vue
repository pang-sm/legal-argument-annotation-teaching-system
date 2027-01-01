<script setup lang="ts">
import { computed, nextTick, ref, useId } from 'vue'
import type { GraphEdge, GraphNode, GraphView } from '@/api/types'
import { edgeEndpoints } from '@/utils/graphGeometry'

/**
 * 论证图示工作区。坐标、节点与连线完全来自服务端 GraphProjector 投影结果，
 * 前端只负责按规范符号绘制、缩放与交互高亮，保证页面显示与 JSON/SVG 导出同源一致。
 */
const props = defineProps<{
  graph?: GraphView | null
  highlight?: string | null
  selectedSegmentId?: string | null
}>()

const markerId = `graph-arrow-${useId()}`
const zoom = ref(1)
const focused = ref(false)
const scrollArea = ref<HTMLElement | null>(null)
const dragging = ref(false)
let dragPointer: number | null = null
let moved = false
let dragStartX = 0
let dragStartY = 0
let dragScrollLeft = 0
let dragScrollTop = 0
const zoomSteps = [0.75, 1, 1.25, 1.5] as const
const MIN_FIT_ZOOM = 0.35
const MAX_FIT_ZOOM = 1.5
const CONTENT_PAD = 24

function nodeHalfWidth(node: GraphNode): number {
  if (node.kind === 'PROP') return (node.width || 78) / 2
  if (node.relation === 'I') return 17
  return Math.max(14, (node.width || 28) / 2)
}

function nodeHalfHeight(node: GraphNode): number {
  if (node.kind === 'PROP') return (node.height || 42) / 2
  if (node.relation === 'I') return 13
  return Math.max(14, (node.height || 28) / 2)
}

function onCanvasPointerDown(event: PointerEvent) {
  if (event.button !== 0 || dragPointer !== null) return
  moved = false
  if ((event.target as Element | null)?.closest?.('.node')) return
  const area = scrollArea.value
  if (!area) return
  dragPointer = event.pointerId
  area.setPointerCapture?.(event.pointerId)
  dragging.value = true
  dragStartX = event.clientX
  dragStartY = event.clientY
  dragScrollLeft = area.scrollLeft
  dragScrollTop = area.scrollTop
}

function onCanvasPointerMove(event: PointerEvent) {
  if (!dragging.value || dragPointer !== event.pointerId || !scrollArea.value) return
  if (Math.hypot(event.clientX - dragStartX, event.clientY - dragStartY) > 4) moved = true
  scrollArea.value.scrollLeft = dragScrollLeft - (event.clientX - dragStartX)
  scrollArea.value.scrollTop = dragScrollTop - (event.clientY - dragStartY)
}

function onCanvasPointerUp(event: PointerEvent) {
  if (event.pointerId !== dragPointer) return
  const area = scrollArea.value
  dragPointer = null
  dragging.value = false
  if (area?.hasPointerCapture?.(event.pointerId)) area.releasePointerCapture(event.pointerId)
}

const emit = defineEmits<{
  (event: 'select-segment', segmentId: string): void
  (event: 'select-relation', relationIds: string[]): void
}>()

const nodes = computed(() => props.graph?.nodes ?? [])
const edges = computed(() => props.graph?.edges ?? [])
const width = computed(() => Math.max(props.graph?.width ?? 320, 320))
const height = computed(() => Math.max(props.graph?.height ?? 160, 160))
// Projection edges carry the enclosing relation ID. Descend through REL endpoints
// only: expanding through shared proposition memberships would include other roots.
const focusedRelations = computed(() => {
  const ids = new Set<string>(props.highlight ? [props.highlight] : [])
  const byId = new Map(nodes.value.map(node => [node.id, node]))
  let changed = true
  while (changed) {
    changed = false
    for (const edge of edges.value) {
      if (!edge.relationIds.some(id => ids.has(id))) continue
      for (const endpoint of [edge.from, edge.to]) {
        const node = byId.get(endpoint)
        if (node?.kind !== 'REL') continue
        for (const id of node.relationIds) if (!ids.has(id)) { ids.add(id); changed = true }
      }
    }
  }
  return ids
})
const focusedNodeIds = computed(() => {
  const ids = new Set(nodes.value.filter(node => node.relationIds.some(id => focusedRelations.value.has(id))).map(node => node.id))
  for (const edge of edges.value) if (edge.relationIds.some(id => focusedRelations.value.has(id))) { ids.add(edge.from); ids.add(edge.to) }
  return ids
})
const bounds = computed(() => {
  const selected = focused.value && props.highlight ? nodes.value.filter(node => focusedNodeIds.value.has(node.id)) : []
  if (!selected.length) return { x: 0, y: 0, width: width.value, height: height.value }
  const x = Math.max(0, Math.min(...selected.map(n => n.x - n.width / 2)) - 32)
  const y = Math.max(0, Math.min(...selected.map(n => n.y - n.height / 2)) - 32)
  return { x, y, width: Math.max(...selected.map(n => n.x + n.width / 2)) + 32 - x, height: Math.max(...selected.map(n => n.y + n.height / 2)) + 32 - y }
})
const contentBounds = computed(() => {
  if (!nodes.value.length) {
    return {
      minX: 0,
      minY: 0,
      maxX: width.value,
      maxY: height.value,
      centerX: width.value / 2,
      centerY: height.value / 2
    }
  }
  const minX = Math.max(0, Math.min(...nodes.value.map(n => n.x - nodeHalfWidth(n))) - CONTENT_PAD)
  const minY = Math.max(0, Math.min(...nodes.value.map(n => n.y - nodeHalfHeight(n))) - CONTENT_PAD)
  const maxX = Math.max(...nodes.value.map(n => n.x + nodeHalfWidth(n))) + CONTENT_PAD
  const maxY = Math.max(...nodes.value.map(n => n.y + nodeHalfHeight(n))) + CONTENT_PAD
  return {
    minX,
    minY,
    maxX,
    maxY,
    centerX: (minX + maxX) / 2,
    centerY: (minY + maxY) / 2
  }
})
function setZoom(value: number) { focused.value = false; zoom.value = value }
async function fitView() {
  focused.value = false
  const area = scrollArea.value
  if (!area || area.clientWidth <= 0) {
    zoom.value = 1
    return
  }
  const style = typeof window !== 'undefined' && window.getComputedStyle ? window.getComputedStyle(area) : null
  const padX = style ? (parseFloat(style.paddingLeft) || 0) + (parseFloat(style.paddingRight) || 0) : 0
  const padY = style ? (parseFloat(style.paddingTop) || 0) + (parseFloat(style.paddingBottom) || 0) : 0
  const insetX = padX > 0 ? padX + 8 : 24
  const insetY = padY > 0 ? padY + 8 : 24
  const availW = Math.max(120, area.clientWidth - insetX)

  const maxH = style ? parseFloat(style.maxHeight || '') : NaN
  const rawH = area.scrollHeight <= area.clientHeight + 1 && Number.isFinite(maxH) && maxH > area.clientHeight
    ? maxH
    : area.clientHeight
  const availH = rawH > 0 ? Math.max(100, rawH - insetY) : Number.POSITIVE_INFINITY

  const targetW = Math.max(width.value, contentBounds.value.maxX)
  const targetH = Math.max(height.value, contentBounds.value.maxY)
  const fitted = Math.min(availW / targetW, availH / targetH)
  const clamped = Math.max(MIN_FIT_ZOOM, Math.min(MAX_FIT_ZOOM, fitted))
  zoom.value = Math.floor(clamped * 1000) / 1000

  await nextTick()
  const currentArea = scrollArea.value
  if (!currentArea) return
  const scaledW = Math.round(bounds.value.width * zoom.value)
  const scaledH = Math.round(bounds.value.height * zoom.value)
  const left = scaledW > availW
    ? Math.max(0, Math.round((contentBounds.value.centerX - bounds.value.x) * zoom.value - currentArea.clientWidth / 2))
    : 0
  const top = scaledH > availH
    ? Math.max(0, Math.round((contentBounds.value.centerY - bounds.value.y) * zoom.value - currentArea.clientHeight / 2))
    : 0
  currentArea.scrollTo?.({ left, top })
}
async function locateSelected() {
  focused.value = false
  await nextTick()
  const area = scrollArea.value
  const node = area?.querySelector('.node.prop-on')
  if (!area || !node) return
  // 使用实际图元边界，计入缩放、居中留白与当前滚动量。
  const target = node.getBoundingClientRect()
  const viewport = area.getBoundingClientRect()
  area.scrollTo?.({
    left: Math.max(0, area.scrollLeft + target.left + target.width / 2 - viewport.left - area.clientLeft - area.clientWidth / 2),
    top: Math.max(0, area.scrollTop + target.top + target.height / 2 - viewport.top - area.clientTop - area.clientHeight / 2),
    behavior: 'smooth'
  })
}
const displayWidth = computed(() => Math.round(bounds.value.width * zoom.value))
const displayHeight = computed(() => Math.round(bounds.value.height * zoom.value))

const propCount = computed(() => nodes.value.filter((n) => n.kind === 'PROP').length)
const relCount = computed(() => nodes.value.filter((n) => n.kind === 'REL').length)

const nodeById = computed(() => {
  const map = new Map<string, GraphNode>()
  for (const node of nodes.value) map.set(node.id, node)
  return map
})

function edgeActive(edge: GraphEdge): boolean {
  if (focused.value && props.highlight) return edge.relationIds.some(id => focusedRelations.value.has(id))
  return !props.highlight || edge.relationIds.includes(props.highlight)
}

function nodeActive(node: GraphNode): boolean {
  if (focused.value && props.highlight) return focusedNodeIds.value.has(node.id)
  return !props.highlight || node.relationIds.includes(props.highlight)
}

function edgeTone(edge: GraphEdge): 'default' | 'A' | 'M' {
  const from = nodeById.value.get(edge.from)
  const to = nodeById.value.get(edge.to)
  if (from?.relation === 'A' || to?.relation === 'A') return 'A'
  if (from?.relation === 'M' || to?.relation === 'M') return 'M'
  return 'default'
}

function edgeStroke(edge: GraphEdge): string {
  if (!edgeActive(edge)) return '#c8c2b6'
  const tone = edgeTone(edge)
  if (tone === 'A') return '#a42828'
  if (tone === 'M') return '#8c500a'
  return '#2a3d39'
}

function edgeMarker(edge: GraphEdge): string | undefined {
  if (!edge.arrow) return undefined
  if (!edgeActive(edge)) return `url(#${markerId}-dim)`
  const tone = edgeTone(edge)
  if (tone === 'A') return `url(#${markerId}-A)`
  if (tone === 'M') return `url(#${markerId}-M)`
  return `url(#${markerId})`
}

function relStroke(relation?: string | null): string {
  switch (relation) {
    case 'S':
      return '#1b574e'
    case 'A':
      return '#a42828'
    case 'J':
      return '#244a78'
    case 'M':
      return '#8c500a'
    case 'I':
      return '#4a3f78'
    default:
      return '#1b574e'
  }
}

function edgeCoords(edge: GraphEdge) {
  const from = nodeById.value.get(edge.from)
  const to = nodeById.value.get(edge.to)
  if (!from || !to) return null
  return edgeEndpoints(from, to)
}

function nodeTitle(node: GraphNode): string {
  if (node.kind === 'PROP') return `命题 ${node.label ?? ''}（点击定位原文）`
  const name = { S: '支持', A: '反对', J: '组合', M: '匹配', I: '同一' }[node.relation ?? ''] ?? node.relation ?? ''
  return `${node.relation ?? ''} ${name}关系节点（点击高亮关联结构）`
}

function clickNode(node: GraphNode, event?: MouseEvent) {
  if (event?.detail && moved) return
  if (node.kind === 'PROP' && node.segmentIds.length > 0) {
    emit('select-segment', node.segmentIds[0])
  } else if (node.kind === 'REL') {
    emit('select-relation', node.relationIds)
  }
}

function clearHighlight() {
  emit('select-relation', [])
}
</script>

<template>
  <div v-if="nodes.length === 0" class="empty">
    尚无关系结构。建立 S/A/J/M/I 关系并保存后，这里将按指南图示规范生成论证图。
  </div>
  <div v-else class="graph-workspace">
    <div class="graph-toolbar">
      <span class="graph-stats">命题 {{ propCount }} · 关系节点 {{ relCount }} · 连线 {{ edges.length }}</span>
      <span class="spacer"></span>
      <button
        v-if="highlight"
        type="button"
        class="btn-mini btn-mini-warn"
        @click="clearHighlight"
      >
        清除高亮
      </button>
      <button type="button" class="btn-mini" @click="fitView">适合视图</button>
      <button v-if="highlight" type="button" class="btn-mini" @click="focused = true; zoom = 1">聚焦所选结构</button>
      <button v-if="selectedSegmentId" type="button" class="btn-mini" @click="locateSelected">定位当前命题</button>
      <div class="graph-zoom-group" role="group" aria-label="图示缩放">
        <button
          v-for="step in zoomSteps"
          :key="step"
          type="button"
          class="btn-mini"
          :class="{ on: zoom === step }"
          @click="setZoom(step)"
        >
          {{ Math.round(step * 100) }}%
        </button>
        <span
          v-if="!zoomSteps.includes(zoom as (typeof zoomSteps)[number])"
          class="graph-zoom-current"
          aria-live="polite"
        >
          {{ Math.round(zoom * 100) }}%
        </span>
      </div>
    </div>

    <div
      ref="scrollArea"
      class="svg-wrap"
      :class="{ 'is-dragging': dragging }"
      tabindex="0"
      aria-label="论证图滚动区域"
      @pointerdown="onCanvasPointerDown"
      @pointermove="onCanvasPointerMove"
      @pointerup="onCanvasPointerUp"
      @lostpointercapture="onCanvasPointerUp"
      @pointercancel="onCanvasPointerUp"
    >
      <svg
        class="arg-svg"
        :viewBox="`${bounds.x} ${bounds.y} ${bounds.width} ${bounds.height}`"
        :width="displayWidth"
        :height="displayHeight"
        role="img"
        aria-label="法律论证结构图"
      >
        <defs>
          <marker
            :id="markerId"
            viewBox="0 0 10 10"
            refX="9"
            refY="5"
            markerWidth="7"
            markerHeight="7"
            orient="auto-start-reverse"
          >
            <path d="M0,0 L10,5 L0,10 z" fill="#2a3d39" />
          </marker>
          <marker
            :id="`${markerId}-A`"
            viewBox="0 0 10 10"
            refX="9"
            refY="5"
            markerWidth="7"
            markerHeight="7"
            orient="auto-start-reverse"
          >
            <path d="M0,0 L10,5 L0,10 z" fill="#a42828" />
          </marker>
          <marker
            :id="`${markerId}-M`"
            viewBox="0 0 10 10"
            refX="9"
            refY="5"
            markerWidth="7"
            markerHeight="7"
            orient="auto-start-reverse"
          >
            <path d="M0,0 L10,5 L0,10 z" fill="#8c500a" />
          </marker>
          <marker
            :id="`${markerId}-dim`"
            viewBox="0 0 10 10"
            refX="9"
            refY="5"
            markerWidth="7"
            markerHeight="7"
            orient="auto-start-reverse"
          >
            <path d="M0,0 L10,5 L0,10 z" fill="#c8c2b6" />
          </marker>
        </defs>

        <g>
          <template v-for="(edge, index) in edges" :key="`${edge.from}-${edge.to}-${index}`">
            <line
              v-if="edgeCoords(edge)"
              :x1="edgeCoords(edge)!.x1"
              :y1="edgeCoords(edge)!.y1"
              :x2="edgeCoords(edge)!.x2"
              :y2="edgeCoords(edge)!.y2"
              :stroke="edgeStroke(edge)"
              :stroke-width="edgeActive(edge) ? 1.8 : 1.3"
              stroke-linecap="round"
              :marker-end="edgeMarker(edge)"
              :class="{ dim: !edgeActive(edge) }"
            />
          </template>
        </g>

        <g>
          <template v-for="node in nodes" :key="node.id">
            <g
              class="node"
              :class="{ 'prop-on': !!selectedSegmentId && node.segmentIds.includes(selectedSegmentId) }"
              :data-node="node.id"
              :opacity="nodeActive(node) ? 1 : 0.2"
              tabindex="0"
              role="button"
              :aria-label="nodeTitle(node)"
              style="cursor: pointer"
              @click="clickNode(node, $event)"
              @keydown.enter.prevent="clickNode(node)"
              @keydown.space.prevent="clickNode(node)"
            >
              <template v-if="node.kind === 'PROP'">
                <rect
                  :x="node.x - node.width / 2"
                  :y="node.y - node.height / 2"
                  :width="node.width"
                  :height="node.height"
                  rx="5"
                  fill="#fffefc"
                  stroke="#2a3d39"
                  stroke-width="1.6"
                />
                <text
                  :x="node.x"
                  :y="node.y + 5"
                  text-anchor="middle"
                  font-size="15"
                  font-weight="600"
                  fill="#1b1a17"
                >
                  {{ node.label }}
                </text>
              </template>
              <template v-else-if="node.relation === 'I'">
                <rect
                  :x="node.x - 17"
                  :y="node.y - 13"
                  width="34"
                  height="26"
                  rx="4"
                  fill="#ffffff"
                  :stroke="relStroke('I')"
                  stroke-width="1.75"
                />
                <text
                  :x="node.x"
                  :y="node.y + 6"
                  text-anchor="middle"
                  font-size="16"
                  font-weight="700"
                  :fill="relStroke('I')"
                >
                  /
                </text>
              </template>
              <template v-else>
                <circle
                  :cx="node.x"
                  :cy="node.y"
                  r="14"
                  :fill="node.relation === 'S' ? relStroke('S') : '#ffffff'"
                  :stroke="relStroke(node.relation)"
                  :stroke-width="node.relation === 'S' ? 1.4 : 2"
                />
                <text
                  v-if="node.relation === 'J' || node.relation === 'M'"
                  :x="node.x"
                  :y="node.y + 6"
                  text-anchor="middle"
                  font-size="17"
                  font-weight="700"
                  :fill="relStroke(node.relation)"
                >
                  +
                </text>
              </template>
              <title>{{ nodeTitle(node) }}</title>
            </g>
          </template>
        </g>
      </svg>
    </div>
  </div>
</template>

<style scoped>
.svg-wrap {
  cursor: grab;
  touch-action: pinch-zoom;
}

.arg-svg {
  transition: none;
}

.svg-wrap.is-dragging {
  cursor: grabbing;
  user-select: none;
}
</style>
