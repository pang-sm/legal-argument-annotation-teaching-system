<script setup lang="ts">
import { computed, reactive } from 'vue'
import type { RelationNodeInput, SegmentView } from '@/api/types'
import type { Pick } from '@/utils/workingDiagram'

const props = defineProps<{
  relations: RelationNodeInput[]
  roots: string[]
  segments: SegmentView[]
  members: Pick[]
}>()
defineEmits<{ pick: [item: Pick] }>()
const expanded = reactive(new Set<string>())
const rows = computed(() => {
  const nodes = new Map(props.relations.map(node => [node.id, node]))
  const segments = new Map(props.segments.map(segment => [segment.segmentId, segment]))
  const result: { item: Pick; path: string; depth: number; text: string }[] = []
  function visit(item: Pick, path: string, depth: number) {
    const node = nodes.get(item.id)
    const segment = segments.get(item.id)
    const text = node ? node.kind + ' · ' + node.args.length + ' 个参数' : 'P' + segment?.ordinal + '　' + segment?.quote
    result.push({ item, path, depth, text })
    if (!node || !expanded.has(path)) return
    node.args.forEach((arg, i) => {
      const child: Pick = arg.segmentId ? { type: 'segment', id: arg.segmentId } : { type: 'relation', id: arg.relationId! }
      visit(child, path + '/' + child.id + ':' + i, depth + 1)
    })
  }
  for (const id of props.roots) visit({ id, type: 'relation' }, id, 0)
  return result
})
</script>

<template>
  <div v-for="row in rows" :key="row.path" class="branch" :style="{ paddingLeft: Math.min(6, row.depth) * 15 + 'px' }">
    <button v-if="row.item.type === 'relation'" :aria-expanded="expanded.has(row.path)" aria-label="展开或收起参数"
      @click="expanded.has(row.path) ? expanded.delete(row.path) : expanded.add(row.path)">
      {{ expanded.has(row.path) ? '−' : '＋' }}
    </button>
    <button :aria-pressed="members.some(m => m.id === row.item.id)" @click="$emit('pick', row.item)">{{ row.text }}</button>
  </div>
</template>

<style scoped>
.branch { display:flex; border-bottom:1px solid #edf0eb }
button { color:#23483e; background:none; text-align:left; border:none; padding:9px; cursor:pointer; font:inherit }
button:hover,button[aria-pressed=true] { background:#e6f1eb }
</style>
