<script setup lang="ts">
import { computed, nextTick, onMounted, onUnmounted, ref, watch } from 'vue'
import HomeIcon from './HomeIcon.vue'
import type { HomeItem } from './homeItems'

const props = defineProps<{ items: HomeItem[]; saved: string[]; loading: boolean; failed: boolean }>()
const emit = defineEmits<{ save: [id: string]; visit: [id: string] }>()
const query = ref('')
const tab = ref('全部')
const order = ref('default')
const reverse = ref(false)
const compact = ref(false)
const list = ref<HTMLElement>()
const columns = ref(2)
const first = ref(0)
const tabs = computed(() => ['全部', ...new Set(props.items.map(item => item.tag)), '已收藏'])
const marked = (item: HomeItem) => props.saved.includes(item.id)
const matches = computed(() => {
  const q = query.value.trim().toLowerCase()
  const rows = props.items.filter(item =>
    (tab.value === '全部' || tab.value === item.tag || (tab.value === '已收藏' && marked(item))) &&
    [item.tag, item.title, item.detail].join(' ').toLowerCase().includes(q))
  const direction = reverse.value ? -1 : 1
  if (order.value === 'default') return rows
  return rows.sort((a, b) => direction * (order.value === 'title'
    ? a.title.localeCompare(b.title, 'zh-CN')
    : order.value === 'star' ? Number(marked(b)) - Number(marked(a))
    : b.createdAt.localeCompare(a.createdAt)))
})
const capacity = computed(() => columns.value * (compact.value ? 6 : 3))
function measure() {
  const el = list.value
  if (!el) return
  columns.value = getComputedStyle(el).gridTemplateColumns.split(' ').length
  first.value = Math.round(el.scrollTop / parseFloat(getComputedStyle(el).gridAutoRows)) * columns.value || 0
}
function shift(rows: number) {
  const el = list.value
  if (!el) return
  el.scrollBy({ top: rows * parseFloat(getComputedStyle(el).gridAutoRows),
    behavior: window.matchMedia('(prefers-reduced-motion: reduce)').matches ? 'instant' : 'smooth' })
}
let observer: ResizeObserver | undefined
onMounted(() => {
  if (typeof ResizeObserver !== 'undefined' && list.value) {
    observer = new ResizeObserver(measure)
    observer.observe(list.value)
  }
})
onUnmounted(() => observer?.disconnect())
watch(tabs, next => { if (!next.includes(tab.value)) tab.value = '全部' })
watch([tab, query, order, reverse, compact], async () => {
  await nextTick()
  if (list.value) list.value.scrollTop = 0
  measure()
})
</script>

<template>
  <section class="feed">
    <div class="toolbar">
      <h2>待办事项 <em v-if="!loading && !failed">{{ String(matches.length).padStart(2, '0') }}</em></h2>
      <div class="controls">
        <label><HomeIcon name="search" /><input v-model="query" aria-label="搜索待办" type="search" placeholder="搜索待办" /></label>
        <select v-model="order" aria-label="待办排序" @change="reverse = false">
          <option value="default">默认排序</option><option value="date">创建时间</option>
          <option value="title">事项名称</option><option value="star">收藏优先</option>
        </select>
        <button v-if="order !== 'default'" aria-label="切换排序方向" @click="reverse = !reverse">{{ reverse ? '↓' : '↑' }}</button>
        <button :aria-pressed="compact" @click="compact = !compact">{{ compact ? '卡片列表' : '紧凑列表' }}</button>
      </div>
    </div>
    <div class="filters">
      <button v-for="name in tabs" :key="name" :aria-pressed="tab === name" @click="tab = name">{{ name }}</button>
    </div>
    <div v-show="!loading && matches.length" ref="list" class="home-todo-list" :class="{ compact }"
      role="region" tabindex="0" aria-label="待办事项列表" @scroll="measure"
      @keydown.up.prevent="shift(-1)" @keydown.down.prevent="shift(1)">
      <article v-for="(item, i) in matches" :key="item.id" :style="{ '--delay': Math.min(i, 5) * 48 + 'ms' }">
        <div class="state"><i>{{ String(i + 1).padStart(2, '0') }} /</i> {{ item.tag }}</div>
        <router-link :to="item.to" :title="item.title + '：' + item.detail" @click="emit('visit', item.id)">
          <strong>{{ item.title }}</strong><span class="separator">：</span><small>{{ item.detail }}</small>
          <span class="action">{{ item.action }} ↗</span>
        </router-link>
        <button class="pin" :aria-label="(marked(item) ? '取消收藏' : '收藏') + item.title"
          :aria-pressed="marked(item)" @click="emit('save', item.id)"><HomeIcon name="save" /></button>
      </article>
    </div>
    <p v-if="loading">正在同步工作区…</p>
    <p v-else-if="failed">待处理事项未能加载。</p>
    <p v-else-if="!matches.length">{{ query ? '没有匹配的待办。' : tab === '已收藏' ? '点击书签，收藏需要跟进的事项。' : '当前没有待处理事项。' }}</p>
    <div v-else-if="matches.length > capacity" class="pager">
      <button :disabled="!first" @click="shift(-1)">↑ 上一行</button>
      <span aria-live="polite">{{ first + 1 }}–{{ Math.min(first + capacity, matches.length) }} / {{ matches.length }} 项</span>
      <button :disabled="first + capacity >= matches.length" @click="shift(1)">下一行 ↓</button>
    </div>
  </section>
</template>

<style scoped>
.feed { min-width:0 }
.toolbar, .controls, .filters, label, .pager { display:flex; align-items:center; flex-wrap:wrap; gap:9px }
.toolbar { justify-content:space-between; padding-top:5px }
em { font:italic 30px Georgia; color:#885831 }
.feed button, .feed select, .feed input { width:auto; min-height:0; margin:0; font:13px/1.55 'Microsoft YaHei',sans-serif; color:#37554a; background:transparent; border:0; padding:0; cursor:pointer; box-shadow:none }
.controls button, .controls select, .pager button { border:1px solid #d6e0da; border-radius:20px; padding:5px 10px }
.controls button:hover, .pager button:enabled:hover { background:#edf4ef }
label { border-bottom:1px solid #d6ded8; gap:5px; padding-bottom:3px }
label :deep(svg) { width:17px }
.feed input { width:84px; cursor:text }
.filters { border-bottom:1px solid #d7dfda; column-gap:19px; margin-top:5px }
.filters button { padding:10px 0; border-bottom:2px solid transparent; font-size:14px }
.filters button[aria-pressed=true] { color:#174d42; border-color:currentColor; font-weight:600 }
.home-todo-list {
  --step:178px; display:grid; grid-template-columns:repeat(2,minmax(0,1fr)); column-gap:14px;
  grid-auto-rows:var(--step); max-height:calc(3 * var(--step)); overflow:auto; scrollbar-width:thin;
  overscroll-behavior:contain; padding:0 8px 0 3px; scroll-snap-type:y mandatory;
}
article { position:relative; margin:9px 0; padding:14px 16px; isolation:isolate; transition:transform .32s; scroll-snap-align:start; scroll-margin:9px; animation:rise .48s var(--delay) backwards }
article::before { content:''; position:absolute; inset:0; z-index:-1; background:linear-gradient(135deg,#f5efe4,#fcfaf6); clip-path:polygon(0 0,calc(100% - 23px) 0,100% 23px,100% 100%,0 100%); border-left:2px solid #bf9861 }
article:nth-child(even)::before { background:linear-gradient(135deg,#e6efeb,#f8faf8); border-color:#70988b }
article::after { content:''; position:absolute; right:0; top:0; width:23px; height:23px; background:linear-gradient(45deg,#d9c4a4 49%,transparent 51%); transition:scale .3s; transform-origin:top right; pointer-events:none }
article:nth-child(even)::after { background:linear-gradient(45deg,#afc9bd 49%,transparent 51%) }
article:is(:hover,:focus-within) { transform:translateY(-4px) rotate(-.45deg) }
article:hover::after { scale:1.18 }
.state { font-size:13px; color:#885831 }
article:nth-child(even) .state { color:#174d42 }
i { font:italic 18px Georgia; margin-right:6px }
article a { color:#162e27; display:block; line-height:1.4; margin-top:6px; min-width:0 }
article a::after { content:''; position:absolute; inset:0 }
article strong, article small { display:-webkit-box; -webkit-box-orient:vertical; -webkit-line-clamp:2; overflow:hidden }
article small { color:#52655d; margin-top:4px; font-size:13px }
.separator { position:absolute; clip-path:inset(100%) }
.action { position:absolute; bottom:10px; right:16px; font-size:13px; color:#174d42 }
.feed .pin { position:absolute; top:9px; right:22px; padding:6px; color:#69776f }
.pin :deep(svg) { width:17px; height:17px }
.pin:hover, .pin[aria-pressed=true] { color:#885831 }
.pin[aria-pressed=true] :deep(svg) { fill:currentColor }
.compact { --step:64px; max-height:calc(6 * var(--step)); grid-template-columns:minmax(0,1fr) }
.compact article { display:flex; align-items:center; gap:12px; padding:0; margin:0; border-bottom:1px solid #dde5de; scroll-margin:0 }
.compact article::before, .compact article::after, .compact small { display:none }
.compact .state { flex:none }
.compact a { margin:0; flex:1 }
.compact strong { white-space:nowrap; display:block; text-overflow:ellipsis; font-size:14px }
.compact .pin { position:relative; inset:auto }
.compact .action { display:none }
.pager { justify-content:center; font-size:13px }
.pager button:disabled { opacity:.45 }
p { color:#62746b; padding:18px 0 }
@keyframes rise { from { opacity:0; translate:0 12px } }
@media(max-width:660px) { .home-todo-list { grid-template-columns:minmax(0,1fr) } .controls { gap:5px } .controls select, .controls button { padding-inline:6px } }
@media(prefers-reduced-motion:reduce) { article, article:is(:hover,:focus-within) { animation:none; transform:none; transition:none } }
</style>
