<script setup lang="ts">
import { computed } from 'vue'
import type { FeedbackView } from '@/api/types'

export type FeedbackFilter = 'all' | 'wrong' | 'omitted' | 'element' | 'relation'

const props = defineProps<{
  items: FeedbackView[]
  filter: FeedbackFilter
}>()

const emit = defineEmits<{
  (event: 'update:filter', value: FeedbackFilter): void
}>()

function isUnscored(item: FeedbackView): boolean {
  return item.answerStatus === 'UNANSWERABLE' || item.answerStatus === 'NOT_RECORDED'
}

function isOmitted(item: FeedbackView): boolean {
  if (isUnscored(item)) return false
  if (item.answerStatus === 'NOT_ANSWERED') return true
  const raw = (item.actual ?? '').trim()
  return item.correct === false && (!raw || raw === '（未标注）' || raw === '（未填）')
}

function isMislabeled(item: FeedbackView): boolean {
  return !isUnscored(item) && item.correct === false && !isOmitted(item)
}

const stats = computed(() => {
  let elementTotal = 0
  let elementCorrect = 0
  let elementMislabeled = 0
  let elementOmitted = 0

  let relationTotal = 0
  let relationCorrect = 0
  let relationMislabeled = 0
  let relationOmitted = 0

  let unscored = 0

  for (const item of props.items) {
    if (isUnscored(item)) {
      unscored++
      continue
    }
    const isElement = item.dimension === 'ELEMENT_LABEL'
    const omitted = isOmitted(item)
    const mislabeled = isMislabeled(item)
    const ok = item.correct === true

    if (isElement) {
      elementTotal++
      if (ok) elementCorrect++
      else if (omitted) elementOmitted++
      else if (mislabeled) elementMislabeled++
    } else {
      relationTotal++
      if (ok) relationCorrect++
      else if (omitted) relationOmitted++
      else if (mislabeled) relationMislabeled++
    }
  }

  const totalMislabeled = elementMislabeled + relationMislabeled
  const totalOmitted = elementOmitted + relationOmitted
  const totalWrong = totalMislabeled + totalOmitted

  return {
    total: props.items.length,
    elementTotal,
    elementCorrect,
    elementMislabeled,
    elementOmitted,
    relationTotal,
    relationCorrect,
    relationMislabeled,
    relationOmitted,
    totalMislabeled,
    totalOmitted,
    totalWrong,
    unscored
  }
})
</script>

<template>
  <div v-if="items.length > 0" class="tfs" role="region" aria-label="试标反馈概览与筛选">
    <div class="tfs-grid">
      <div v-if="stats.elementTotal > 0" class="tfs-cell">
        <span class="tfs-label">要素标注</span>
        <strong class="tfs-val">{{ stats.elementCorrect }} / {{ stats.elementTotal }} 项一致</strong>
        <span class="tfs-sub">
          <template v-if="stats.elementMislabeled || stats.elementOmitted">
            误标 {{ stats.elementMislabeled }} · 漏标 {{ stats.elementOmitted }}
          </template>
          <template v-else>全部与标准一致</template>
        </span>
      </div>

      <div v-if="stats.relationTotal > 0" class="tfs-cell">
        <span class="tfs-label">关系标注</span>
        <strong class="tfs-val">{{ stats.relationCorrect }} / {{ stats.relationTotal }} 项一致</strong>
        <span class="tfs-sub">
          <template v-if="stats.relationMislabeled || stats.relationOmitted">
            误标 {{ stats.relationMislabeled }} · 漏标 {{ stats.relationOmitted }}
          </template>
          <template v-else>全部与标准一致</template>
        </span>
      </div>

      <div class="tfs-cell" :class="stats.totalWrong > 0 ? 'is-warn' : 'is-ok'">
        <span class="tfs-label">错漏分布</span>
        <strong class="tfs-val">
          <template v-if="stats.totalWrong > 0">
            误标 {{ stats.totalMislabeled }} 项 · 漏标 {{ stats.totalOmitted }} 项
          </template>
          <template v-else>无错漏项目</template>
        </strong>
        <span class="tfs-sub">
          <template v-if="stats.unscored > 0">另含 {{ stats.unscored }} 项不计分历史项目</template>
          <template v-else>建议优先核对差异项对应指南规则</template>
        </span>
      </div>
    </div>

    <div class="tfs-filters" role="group" aria-label="按错误与题型筛选反馈">
      <button type="button" class="btn-mini" :class="{ on: filter === 'all' }" @click="emit('update:filter', 'all')">
        全部题目（{{ stats.total }}）
      </button>
      <button
        v-if="stats.totalWrong > 0"
        type="button"
        class="btn-mini"
        :class="{ on: filter === 'wrong' }"
        @click="emit('update:filter', 'wrong')"
      >
        仅看差异与漏标（{{ stats.totalWrong }}）
      </button>
      <button
        v-if="stats.totalOmitted > 0"
        type="button"
        class="btn-mini"
        :class="{ on: filter === 'omitted' }"
        @click="emit('update:filter', 'omitted')"
      >
        仅看漏标（{{ stats.totalOmitted }}）
      </button>
      <button
        v-if="stats.elementTotal > 0 && stats.relationTotal > 0"
        type="button"
        class="btn-mini"
        :class="{ on: filter === 'element' }"
        @click="emit('update:filter', 'element')"
      >
        要素题（{{ stats.elementTotal }}）
      </button>
      <button
        v-if="stats.elementTotal > 0 && stats.relationTotal > 0"
        type="button"
        class="btn-mini"
        :class="{ on: filter === 'relation' }"
        @click="emit('update:filter', 'relation')"
      >
        关系题（{{ stats.relationTotal }}）
      </button>
    </div>
  </div>
</template>

<style scoped>
.tfs {
  margin: 12px 0 18px;
  padding: 14px 16px;
  background: var(--surface-2);
  border: 1px solid var(--line);
  border-radius: var(--radius-xs);
  display: flex;
  flex-direction: column;
  gap: 12px;
}

.tfs-grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(190px, 1fr));
  gap: 12px 20px;
}

.tfs-cell {
  display: flex;
  flex-direction: column;
  gap: 3px;
  min-width: 0;
}

.tfs-label {
  font-size: 14px;
  color: var(--ink-3);
}

.tfs-val {
  font-size: 16px;
  font-weight: 600;
  color: var(--ink);
  font-variant-numeric: tabular-nums;
}

.tfs-cell.is-warn .tfs-val {
  color: var(--err);
}

.tfs-cell.is-ok .tfs-val {
  color: var(--ok);
}

.tfs-sub {
  font-size: 14px;
  color: var(--ink-2);
}

.tfs-filters {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
  padding-top: 10px;
  border-top: 1px solid var(--line);
}
</style>
