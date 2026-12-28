<script setup lang="ts">
import { computed } from 'vue'
import type { GuideSection, SummaryView } from '@/api/types'
import { feedbackOutcome, teachingGuideSection, teachingQuestionTitle } from '@/utils/teachingPresentation'

const props = defineProps<{
  summary: SummaryView
  guideVersionId: string
  sections?: Pick<GuideSection, 'sectionKey' | 'title'>[]
  guideRefLabel: (refKey: string) => string
}>()

interface HotspotItem {
  key: string
  title: string
  dimension: string
  mislabeled: number
  omitted: number
  total: number
  guideRef: string
  hash: string
}

const stats = computed(() => {
  const activeRows = props.summary.rows ?? []
  const submittedActive = activeRows.filter((r) => r.state === 'SUBMITTED')
  const pendingActive = activeRows.length - submittedActive.length

  const map = new Map<string, HotspotItem>()
  const allRows = [...activeRows, ...(props.summary.formerRows ?? [])]
  let elementErrors = 0
  let relationErrors = 0

  for (const row of allRows) {
    for (const diff of row.differences ?? []) {
      const outcome = feedbackOutcome(diff)
      if (outcome !== 'omitted' && outcome !== 'wrong') continue
      if (diff.dimension === 'ELEMENT_LABEL') elementErrors++
      else relationErrors++

      // 同一片段在不同答案版本中可能有不同的标准与指南引用。
      const version = diff.answerVersion ?? row.answerVersion
      const mapKey = `${diff.answerKeyId ?? row.answerKeyId ?? version}::${diff.dimension}::${diff.itemKey}`
      const section = teachingGuideSection(diff.guideRef ?? '', props.sections ?? [])
      const existing = map.get(mapKey) ?? {
        key: mapKey,
        title: (version == null ? '' : `答案 v${version} · `) + teachingQuestionTitle(diff.dimension, diff.itemKey),
        dimension: diff.dimension,
        mislabeled: 0,
        omitted: 0,
        total: 0,
        guideRef: diff.guideRef,
        hash: section ? `#guide-${section.sectionKey}` : ''
      }
      if (outcome === 'omitted') existing.omitted++
      else existing.mislabeled++
      existing.total++
      map.set(mapKey, existing)
    }
  }

  const hotspots = [...map.values()].sort((a, b) => b.total - a.total).slice(0, 6)
  return {
    submittedActive: submittedActive.length,
    pendingActive,
    elementErrors,
    relationErrors,
    hotspots
  }
})
</script>

<template>
  <div class="tsh" role="region" aria-label="班级错漏分布概览">
    <div class="tsh-metrics">
      <div class="tsh-metric">
        <span class="tsh-label">当前成员作答</span>
        <strong>已提交 {{ stats.submittedActive }} 人 · 未提交 {{ stats.pendingActive }} 人</strong>
      </div>
      <div class="tsh-metric">
        <span class="tsh-label">分项差异分布{{ summary.formerRows?.length ? '（含已移除成员）' : '' }}</span>
        <strong>要素差异 {{ stats.elementErrors }} 人次 · 关系差异 {{ stats.relationErrors }} 人次</strong>
      </div>
    </div>

    <div v-if="stats.hotspots.length > 0" class="tsh-hotspots">
      <h4>高频差异与漏标题目（优先课堂讲评）</h4>
      <ul class="tsh-list">
        <li v-for="item in stats.hotspots" :key="item.key">
          <span class="tsh-title">{{ item.title }}</span>
          <span class="tsh-counts">
            共 {{ item.total }} 人次（误标 {{ item.mislabeled }} · 漏标 {{ item.omitted }}）
          </span>
          <router-link
            v-if="item.guideRef"
            class="tsh-link"
            :to="{ path: '/guide', query: { version: guideVersionId }, hash: item.hash }"
          >
            {{ guideRefLabel(item.guideRef) }}
          </router-link>
        </li>
      </ul>
    </div>
  </div>
</template>

<style scoped>
.tsh {
  margin: 12px 0 18px;
  padding: 14px 16px;
  background: var(--surface-2);
  border: 1px solid var(--line);
  border-radius: var(--radius-xs);
  display: flex;
  flex-direction: column;
  gap: 12px;
}

.tsh-metrics {
  display: flex;
  flex-wrap: wrap;
  gap: 12px 28px;
}

.tsh-metric {
  display: flex;
  flex-direction: column;
  gap: 2px;
}

.tsh-label {
  font-size: 14px;
  color: var(--ink-3);
}

.tsh-metric strong {
  font-size: 15px;
  font-weight: 600;
  color: var(--ink);
  font-variant-numeric: tabular-nums;
}

.tsh-hotspots {
  padding-top: 10px;
  border-top: 1px solid var(--line);
}

.tsh-hotspots h4 {
  margin: 0 0 8px;
  font-size: 14px;
  font-weight: 600;
  color: var(--ink-2);
}

.tsh-list {
  list-style: none;
  margin: 0;
  padding: 0;
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.tsh-list li {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: 8px 14px;
  flex-wrap: wrap;
  font-size: 14px;
  line-height: 1.55;
}

.tsh-title {
  font-weight: 600;
  color: var(--ink);
}

.tsh-counts {
  color: var(--err);
  font-variant-numeric: tabular-nums;
}

.tsh-link {
  font-size: 14px;
  color: var(--accent);
}
</style>
