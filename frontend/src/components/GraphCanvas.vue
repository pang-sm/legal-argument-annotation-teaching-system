<script setup lang="ts">
import { computed } from 'vue'
import type { GraphEdge, GraphNode, GraphView } from '@/api/types'

/**
 * 论证图示。坐标与连线完全来自服务端投影结果，前端只负责绘制与高亮，
 * 保证页面显示、JSON 导出与 SVG 导出使用同一结构。
 */
const props = defineProps<{
  graph?: GraphView | null
  highlight?: string | null
}>()

const emit = defineEmits<{
  (event: 'select-segment', segmentId: string): void
  (event: 'select-relation', relationIds: string[]): void
}>()

const nodes = computed(() => props.graph?.nodes ?? [])
const edges = computed(() => props.graph?.edges ?? [])
const width = computed(() => Math.max(props.graph?.width ?? 320, 320))
const height = computed(() => Math.max(props.graph?.height ?? 160, 160))

const nodeById = computed(() => {
  const map = new Map<string, GraphNode>()
  for (const node of nodes.value) map.set(node.id, node)
  return map
})

function edgeActive(edge: GraphEdge): boolean {
  return !props.highlight || edge.relationIds.includes(props.highlight)
}

function nodeActive(node: GraphNode): boolean {
  return !props.highlight || node.relationIds.includes(props.highlight)
}

function edgeCoords(edge: GraphEdge) {
  const from = nodeById.value.get(edge.from)
  const to = nodeById.value.get(edge.to)
  if (!from || !to) return null
  const fromOffset = from.kind === 'PROP' ? from.height / 2 - 2 : from.relation === 'I' ? 13 : from.height / 2 - 2
  const toOffset = to.kind === 'PROP' ? to.height / 2 - 2 : to.relation === 'I' ? 13 : to.height / 2 - 2
  return {
    x1: from.x,
    y1: from.y - fromOffset,
    x2: to.x,
    y2: to.y + toOffset
  }
}

function clickNode(node: GraphNode) {
  if (node.kind === 'PROP' && node.segmentIds.length > 0) {
    emit('select-segment', node.segmentIds[0])
  } else if (node.kind === 'REL') {
    emit('select-relation', node.relationIds)
  }
}
</script>

<template>
  <div v-if="nodes.length === 0" class="empty">
    尚无关系结构。建立 S/A/J/M/I 关系后，这里将按指南图示规范生成论证图。
  </div>
  <div v-else class="svg-wrap">
    <svg
      class="arg-svg"
      :viewBox="`0 0 ${width} ${height}`"
      :width="width"
      :height="height"
      role="img"
      aria-label="法律论证结构图"
    >
      <defs>
        <marker
          id="graph-arrow"
          viewBox="0 0 10 10"
          refX="9"
          refY="5"
          markerWidth="7"
          markerHeight="7"
          orient="auto-start-reverse"
        >
          <path d="M0,0 L10,5 L0,10 z" fill="#3a4160" />
        </marker>
        <marker
          id="graph-arrow-dim"
          viewBox="0 0 10 10"
          refX="9"
          refY="5"
          markerWidth="7"
          markerHeight="7"
          orient="auto-start-reverse"
        >
          <path d="M0,0 L10,5 L0,10 z" fill="#bcc2d4" />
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
            :stroke="edgeActive(edge) ? '#3a4160' : '#bcc2d4'"
            :stroke-width="edgeActive(edge) ? 1.7 : 1.3"
            stroke-linecap="round"
            :marker-end="edge.arrow ? (edgeActive(edge) ? 'url(#graph-arrow)' : 'url(#graph-arrow-dim)') : undefined"
            :class="{ dim: !edgeActive(edge) }"
          />
        </template>
      </g>

      <g>
        <template v-for="node in nodes" :key="node.id">
          <g
            class="node"
            :class="{ 'prop-on': false }"
            :data-node="node.id"
            :opacity="nodeActive(node) ? 1 : 0.2"
            style="cursor: pointer"
            @click="clickNode(node)"
          >
            <template v-if="node.kind === 'PROP'">
              <rect
                :x="node.x - node.width / 2"
                :y="node.y - node.height / 2"
                :width="node.width"
                :height="node.height"
                rx="5"
                fill="#ffffff"
                stroke="#3a4160"
                stroke-width="1.6"
              />
              <text
                :x="node.x"
                :y="node.y + 5"
                text-anchor="middle"
                font-size="14"
                font-weight="600"
                fill="#232a45"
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
                stroke="#3a4160"
                stroke-width="1.6"
              />
              <text
                :x="node.x"
                :y="node.y + 6"
                text-anchor="middle"
                font-size="16"
                font-weight="700"
                fill="#232a45"
              >
                /
              </text>
            </template>
            <template v-else>
              <circle
                :cx="node.x"
                :cy="node.y"
                r="14"
                :fill="node.relation === 'S' ? '#3a4160' : '#ffffff'"
                stroke="#3a4160"
                :stroke-width="node.relation === 'S' ? 1.2 : 1.8"
              />
              <text
                v-if="node.relation === 'J' || node.relation === 'M'"
                :x="node.x"
                :y="node.y + 6"
                text-anchor="middle"
                font-size="17"
                font-weight="700"
                :fill="'#3a4160'"
              >
                +
              </text>
            </template>
            <title>{{ node.kind === 'PROP' ? node.label : node.relation + ' 关系节点' }}</title>
          </g>
        </template>
      </g>
    </svg>
  </div>
</template>
