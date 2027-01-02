<script setup lang="ts">
import { computed, ref } from 'vue'

const props = defineProps<{ thirds?: boolean; single?: boolean }>()
const defaults = () => props.thirds ? [26, 35, 39] : [59, 41]
const widths = ref(defaults())
const grid = ref<HTMLElement>()
const columns = computed(() => widths.value.map(n => 'minmax(0,' + n + 'fr)').join(' 16px '))
let drag: { index: number; x: number; original: number[] } | undefined

function adjust(index: number, change: number, original = widths.value) {
  const min = props.thirds ? 21 : 30
  const delta = Math.max(min - original[index], Math.min(original[index + 1] - min, change))
  const next = [...original]
  next[index] += delta
  next[index + 1] -= delta
  widths.value = next
}
function start(event: PointerEvent, index: number) {
  if (event.button !== 0) return
  const handle = event.currentTarget as HTMLElement
  handle.setPointerCapture(event.pointerId)
  drag = { index, x: event.clientX, original: widths.value }
}
function resize(event: PointerEvent) {
  if (!drag || !grid.value) return
  const space = grid.value.clientWidth - (props.thirds ? 32 : 16)
  adjust(drag.index, (event.clientX - drag.x) * 100 / space, drag.original)
}
</script>

<template>
  <div ref="grid" class="panes" :style="{ '--columns': single ? 'minmax(0,1fr)' : columns }">
    <slot v-if="!single" name="left" />
    <template v-for="i in (thirds ? 2 : 1)" :key="i">
      <div v-if="!single" class="handle" role="separator" tabindex="0" aria-orientation="vertical"
        :aria-label="'调整第 ' + i + ' 栏宽度'" :aria-valuenow="Math.round(widths[i-1])"
        title="拖动或用左右键调整栏宽，双击恢复"
        @keydown.left.prevent="adjust(i-1, -2)" @keydown.right.prevent="adjust(i-1, 2)"
        @keydown.home.prevent="widths = defaults()" @dblclick="widths = defaults()"
        @pointerdown="start($event, i-1)" @pointermove="resize" @lostpointercapture="drag = undefined"></div>
      <slot v-if="thirds && i === 1" name="middle" />
      <slot v-else name="right" />
    </template>
  </div>
</template>

<style scoped>
.panes { display:grid; grid-template-columns:var(--columns); margin:12px 0; align-items:stretch }
.handle { cursor:col-resize; touch-action:none; display:grid; place-items:center }
.handle::after { content:''; width:4px; height:50px; background:#b5c9bf; border-radius:6px }
.handle:is(:hover,:focus-visible,:active)::after { background:#165744 }
.panes > :slotted(.card) { min-width:0; margin:0; max-height:max(530px,calc(100dvh - 335px)); overflow:auto; scrollbar-width:thin }
@media(max-width:1050px){
  .panes { grid-template-columns:minmax(0,1fr); gap:14px }
  .handle { display:none }
  .panes > :slotted(.card) { max-height:none }
}
</style>
