<script setup lang="ts">
export type ElementFilterMode = 'all' | 'diff' | 'undecided'

const props = defineProps<{
  totalSegments: number
  decidedCount: number
  diffCount: number
  undecidedCount: number
  undecidedDiffCount: number
  filterMode: ElementFilterMode
  activeDiffPosition: number
  totalNavigableDiffs: number
  hasActiveSegment: boolean
}>()

const emit = defineEmits<{
  (event: 'update:filterMode', mode: ElementFilterMode): void
  (event: 'prev-diff'): void
  (event: 'next-diff'): void
  (event: 'locate-active'): void
}>()

function toggleDiff() {
  emit('update:filterMode', props.filterMode === 'diff' ? 'all' : 'diff')
}

function toggleUndecided() {
  emit('update:filterMode', props.filterMode === 'undecided' ? 'all' : 'undecided')
}
</script>

<template>
  <div class="dp-bar" role="region" aria-label="要素裁定进度与分歧导航">
    <div class="dp-stats">
      <span class="dp-stat">
        已裁定 <b>{{ decidedCount }} / {{ totalSegments }}</b>
      </span>
      <span class="dp-stat" :class="{ 'is-warn': diffCount > 0 }">
        存在分歧 <b>{{ diffCount }}</b>
        <template v-if="undecidedDiffCount > 0">（待裁 {{ undecidedDiffCount }}）</template>
      </span>
      <span class="dp-stat" :class="{ 'is-ok': undecidedCount === 0 && totalSegments > 0 }">
        未裁定 <b>{{ undecidedCount }}</b>
      </span>
    </div>

    <div class="dp-controls">
      <div class="dp-filters" role="group" aria-label="片段筛选">
        <button
          type="button"
          class="btn-mini"
          :class="{ on: filterMode === 'diff' }"
          :aria-pressed="filterMode === 'diff'"
          @click="toggleDiff"
        >
          {{ filterMode === 'diff' ? '显示全部片段' : `仅看分歧片段（${diffCount}）` }}
        </button>
        <button
          type="button"
          class="btn-mini"
          :class="{ on: filterMode === 'undecided' }"
          :aria-pressed="filterMode === 'undecided'"
          @click="toggleUndecided"
        >
          {{ filterMode === 'undecided' ? '取消未裁筛选' : `仅看未裁定（${undecidedCount}）` }}
        </button>
      </div>

      <div v-if="totalNavigableDiffs > 0" class="dp-nav" role="group" aria-label="分歧逐项跳转">
        <button type="button" class="btn-mini" @click="emit('prev-diff')">上一处分歧</button>
        <span class="dp-pos" aria-live="polite">
          {{ activeDiffPosition > 0 ? `${activeDiffPosition} / ${totalNavigableDiffs}` : `共 ${totalNavigableDiffs} 处` }}
        </span>
        <button type="button" class="btn-mini" @click="emit('next-diff')">下一处分歧</button>
        <button
          v-if="hasActiveSegment"
          type="button"
          class="btn-mini"
          @click="emit('locate-active')"
        >
          返回当前片段
        </button>
      </div>
    </div>
  </div>
</template>

<style scoped>
.dp-bar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px 16px;
  flex-wrap: wrap;
  padding: 10px 14px;
  margin-bottom: 14px;
  background: var(--surface-2);
  border: 1px solid var(--line);
  border-radius: var(--radius-xs);
}

.dp-stats {
  display: flex;
  align-items: center;
  gap: 8px 16px;
  flex-wrap: wrap;
  font-size: 14px;
  color: var(--ink-2);
  font-variant-numeric: tabular-nums;
}

.dp-stat b {
  color: var(--ink);
  font-weight: 600;
}

.dp-stat.is-warn b {
  color: var(--warn);
}

.dp-stat.is-ok b {
  color: var(--ok);
}

.dp-controls {
  display: flex;
  align-items: center;
  gap: 8px 12px;
  flex-wrap: wrap;
}

.dp-filters,
.dp-nav {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  flex-wrap: wrap;
}

.dp-pos {
  font-size: 14px;
  color: var(--ink-3);
  font-variant-numeric: tabular-nums;
  padding: 0 4px;
}
</style>
