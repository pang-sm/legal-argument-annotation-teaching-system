<script setup lang="ts">
import { computed, ref, useId } from 'vue'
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
const zoomSteps = [0.75, 1, 1.25, 1.5] as const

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
function setZoom(value: number) { focused.value = false; zoom.value = value }
function fitView() {
  focused.value = false
  const area = scrollArea.value
  // Fit width without shrinking default text below the 14px readability floor.
  zoom.value = area ? Math.max(1, Math.min(1.5, (area.clientWidth - 24) / width.value)) : 1
  area?.scrollTo?.({ left: 0, top: 0 })
}
function locateSelected() {
  const node = nodes.value.find(n => props.selectedSegmentId && n.segmentIds.includes(props.selectedSegmentId))
  if (!node || !scrollArea.value) return
  focused.value = false
  zoom.value = 1
  scrollArea.value.scrollTo?.({ left: Math.max(0, node.x - scrollArea.value.clientWidth / 2), top: Math.max(0, node.y - scrollArea.value.clientHeight / 2), behavior: 'smooth' })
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
  if (!edgeActive(edge)) return '#bcc4d2'
  const tone = edgeTone(edge)
  if (tone === 'A') return '#9c2829'
  if (tone === 'M') return '#8a5308'
  return '#263956'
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
      return '#1e3a5f'
    case 'A':
      return '#9c2829'
    case 'J':
      return '#1a606e'
    case 'M':
      return '#8a5308'
    case 'I':
      return '#4b4278'
    default:
      return '#1e3a5f'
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

function clickNode(node: GraphNode) {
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
      </div>
    </div>

    <div ref="scrollArea" class="svg-wrap" tabindex="0" aria-label="论证图滚动区域">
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
            <path d="M0,0 L10,5 L0,10 z" fill="#263956" />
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
            <path d="M0,0 L10,5 L0,10 z" fill="#9c2829" />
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
            <path d="M0,0 L10,5 L0,10 z" fill="#8a5308" />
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
            <path d="M0,0 L10,5 L0,10 z" fill="#bcc4d2" />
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
              @click="clickNode(node)"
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
                  fill="#ffffff"
                  stroke="#1e3a5f"
                  stroke-width="1.65"
                />
                <text
                  :x="node.x"
                  :y="node.y + 5"
                  text-anchor="middle"
                  font-size="15"
                  font-weight="700"
                  fill="#172033"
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
