<script setup lang="ts">
import { computed, ref } from 'vue'
import type { ImportResult } from '@/api/types'
import { cpLength, sliceCp } from '@/utils/codepoints'

const props = defineProps<{ document: ImportResult; typeLabel: string; busy: boolean }>()
const start = defineModel<number>('start', { required: true })
const end = defineModel<number>('end', { required: true })
const paper = ref<HTMLElement>()
const text = ref<HTMLElement>()
const mark = ref<HTMLElement>()
const parts = computed(() => {
  const { frozenText, textLengthCp } = props.document
  if (!Number.isInteger(start.value) || !Number.isInteger(end.value) ||
      start.value < 0 || end.value > textLengthCp || start.value >= end.value) return [frozenText, '', '']
  return [sliceCp(frozenText, 0, start.value), sliceCp(frozenText, start.value, end.value),
    sliceCp(frozenText, end.value, textLengthCp)]
})

function pick() {
  const selection = window.getSelection()
  if (props.busy || !text.value || !selection?.rangeCount || selection.isCollapsed) return
  const range = selection.getRangeAt(0)
  if (!text.value.contains(range.startContainer) || !text.value.contains(range.endContainer)) return
  // DOM 偏移相对于各自的文本节点。跨越高亮标记时也要从正文开头按码点计算。
  const prefix = range.cloneRange()
  prefix.selectNodeContents(text.value)
  prefix.setEnd(range.startContainer, range.startOffset)
  const from = cpLength(prefix.toString())
  const to = from + cpLength(range.toString())
  if (from < to) {
    start.value = from
    end.value = to
    selection.removeAllRanges()
  }
}

function locate() {
  if (!paper.value || !mark.value) return
  const container = paper.value
  container.scrollTop += mark.value.getBoundingClientRect().top - container.getBoundingClientRect().top - 65
  container.scrollIntoView?.({ block: 'nearest' })
}
</script>

<template>
  <article class="reader">
    <header><h2>文书原文</h2><button type="button" :disabled="!parts[1]" @click="locate">定位选区 ↓</button></header>
    <div ref="paper" class="paper">
      <h3>{{ document.title }}</h3>
      <p>{{ typeLabel }} · 修订 {{ document.revisionNo }} · {{ document.textLengthCp }} 码点</p>
      <div ref="text" class="original" tabindex="0" @mouseup="pick" @touchend="pick" @keyup="pick">{{ parts[0] }}<mark ref="mark">{{ parts[1] }}</mark>{{ parts[2] }}</div>
    </div>
  </article>
</template>

<style scoped>
header { display:flex; justify-content:space-between; align-items:center; padding:18px 26px; border-bottom:1px solid #dbdfd5 }
h2 { margin:0; font:600 19px 'Microsoft YaHei',sans-serif }
button { font:inherit; background:#eff4f1; border:0; border-radius:9px; padding:9px 14px; cursor:pointer; color:#174d42 }
.paper { background:linear-gradient(170deg,#fffefa,white); padding:30px 6%; flex:1; overflow:auto; max-height:max(470px,calc(100vh - 335px)); overflow-wrap:anywhere }
h3 { text-align:center; font:600 22px/1.5 SimSun,serif; margin:0 }
p { text-align:center; color:#53685f; margin:10px 0 24px }
.original { white-space:pre-wrap; font:18px/2.05 SimSun,serif; color:#52625a; user-select:text; cursor:text }
mark { background:#e1f1ea; color:#123f35; border-bottom:1px solid #83bba6; padding:3px 0 }
.original::selection, mark::selection { background:#e7d0ae }
@media(max-width:840px) { .paper { max-height:48vh; min-height:230px; padding:18px } }
</style>
