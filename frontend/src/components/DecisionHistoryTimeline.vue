<script setup lang="ts">
import { computed, ref } from 'vue'
import type { DecisionView } from '@/api/types'

type HistoryFilter = 'all' | 'effective' | 'revoked' | 'historical'

const props = defineProps<{
  decisions: DecisionView[]
  activeIds: Set<string>
  revokedIds: Set<string>
  resolveTarget: (targetKind: string, targetKey: string) => string
  resolveSource: (sourceSnapshotId: string) => string
  resolveAction: (action: string) => string
  formatTime: (value?: string | null) => string
}>()

const filter = ref<HistoryFilter>('all')

function statusOf(dec: DecisionView): { key: 'effective' | 'revoked' | 'historical'; cls: string; text: string } {
  if (!props.activeIds.has(dec.id)) {
    return { key: 'historical', cls: 'chip chip-wait', text: '历史轮决定' }
  }
  if (props.revokedIds.has(dec.id)) {
    return { key: 'revoked', cls: 'chip chip-wait', text: '已被撤销' }
  }
  if (dec.action === 'REVOKE') {
    return { key: 'revoked', cls: 'chip chip-bad', text: '撤销记录' }
  }
  if (dec.sourceInvalid) {
    return { key: 'revoked', cls: 'chip chip-bad', text: '来源失效' }
  }
  if (dec.effective === false) {
    return { key: 'revoked', cls: 'chip chip-wait', text: '当前不生效' }
  }
  return { key: 'effective', cls: 'chip chip-ok', text: '当前有效' }
}

const counts = computed(() => {
  let effective = 0
  let revoked = 0
  let historical = 0
  for (const dec of props.decisions) {
    const st = statusOf(dec).key
    if (st === 'effective') effective++
    else if (st === 'revoked') revoked++
    else historical++
  }
  return { all: props.decisions.length, effective, revoked, historical }
})

const visibleDecisions = computed(() => {
  if (filter.value === 'all') return props.decisions
  return props.decisions.filter((dec) => statusOf(dec).key === filter.value)
})

function actionPillClass(action: string): string {
  if (action === 'RELABEL') return 'pill pill-demo'
  if (action === 'REVOKE') return 'pill pill-err'
  if (action === 'CONFIRM_GRAPH') return 'pill pill-ok'
  return 'pill pill-formal'
}
</script>

<template>
  <div class="dht-wrap">
    <div class="dht-filter-bar" role="group" aria-label="裁定历史筛选">
      <button type="button" class="btn-mini" :class="{ on: filter === 'all' }" @click="filter = 'all'">
        全部（{{ counts.all }}）
      </button>
      <button type="button" class="btn-mini" :class="{ on: filter === 'effective' }" @click="filter = 'effective'">
        当前有效（{{ counts.effective }}）
      </button>
      <button
        v-if="counts.revoked > 0"
        type="button"
        class="btn-mini"
        :class="{ on: filter === 'revoked' }"
        @click="filter = 'revoked'"
      >
        撤销与失效（{{ counts.revoked }}）
      </button>
      <button
        v-if="counts.historical > 0"
        type="button"
        class="btn-mini"
        :class="{ on: filter === 'historical' }"
        @click="filter = 'historical'"
      >
        历史比较轮（{{ counts.historical }}）
      </button>
    </div>

    <p v-if="visibleDecisions.length === 0" class="note mt-sm">当前筛选下没有决定记录。</p>
    <ol v-else class="dht-list">
      <li
        v-for="dec in visibleDecisions"
        :key="dec.id"
        class="dht-item"
        :class="`is-${statusOf(dec).key}`"
      >
        <div class="dht-dot" aria-hidden="true"></div>
        <div class="dht-body">
          <div class="dht-head">
            <span :class="actionPillClass(dec.action)">{{ resolveAction(dec.action) }}</span>
            <b class="dht-target">{{ resolveTarget(dec.targetKind, dec.targetKey) }}</b>
            <span :class="statusOf(dec).cls">{{ statusOf(dec).text }}</span>
            <span class="spacer"></span>
            <time class="note">{{ formatTime(dec.createdAt) }}</time>
          </div>

          <p class="dht-reason">{{ dec.reason }}</p>

          <div class="dht-meta">
            <span class="note">
              来源：{{ dec.sourceSnapshotId ? resolveSource(dec.sourceSnapshotId) : '裁定者独立输入' }}
            </span>
            <details class="dht-tech">
              <summary>决定记录详情</summary>
              <div class="dht-tech-body">
                <p>决定编号：<code>{{ dec.id }}</code></p>
                <p>目标规范键：<code>{{ dec.targetKey }}</code></p>
                <p>决定人：<code>{{ dec.decidedBy }}</code></p>
                <p v-if="dec.sourceSnapshotId">来源快照：<code>{{ dec.sourceSnapshotId }}</code></p>
                <p v-if="dec.sourceItemId">来源条目：<code>{{ dec.sourceItemId }}</code></p>
                <p v-if="dec.decidedValue">决定内容：<code>{{ dec.decidedValue }}</code></p>
                <p v-if="dec.previousDecisionId">原决定：<code>{{ dec.previousDecisionId }}</code></p>
              </div>
            </details>
          </div>
        </div>
      </li>
    </ol>
  </div>
</template>

<style scoped>
.dht-wrap {
  margin-top: 10px;
}

.dht-filter-bar {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
  margin-bottom: 14px;
}

.dht-list {
  list-style: none;
  margin: 0;
  padding: 0 0 0 10px;
  border-left: 2px solid var(--line);
  display: flex;
  flex-direction: column;
  gap: 12px;
}

.dht-item {
  position: relative;
  padding: 10px 14px;
  background: var(--surface);
  border: 1px solid var(--line);
  border-radius: var(--radius-xs);
}

.dht-item.is-revoked,
.dht-item.is-historical {
  background: var(--surface-2);
  opacity: 0.9;
}

.dht-dot {
  position: absolute;
  left: -17px;
  top: 16px;
  width: 10px;
  height: 10px;
  border-radius: 50%;
  background: var(--accent);
  border: 2px solid var(--surface);
  box-shadow: 0 0 0 1px var(--accent-line);
}

.dht-item.is-revoked .dht-dot {
  background: var(--err);
  box-shadow: 0 0 0 1px var(--err-line);
}

.dht-item.is-historical .dht-dot {
  background: var(--line-strong);
  box-shadow: 0 0 0 1px var(--line-2);
}

.dht-head {
  display: flex;
  align-items: center;
  gap: 8px 10px;
  flex-wrap: wrap;
}

.dht-target {
  font-size: 15px;
  font-weight: 600;
  color: var(--ink);
  font-family: var(--mono);
}

.dht-reason {
  margin: 6px 0 4px;
  font-size: 15px;
  line-height: 1.65;
  color: var(--ink-2);
}

.dht-meta {
  display: flex;
  align-items: baseline;
  gap: 8px 16px;
  flex-wrap: wrap;
}

.dht-tech {
  font-size: 14px;
  color: var(--ink-3);
}

.dht-tech summary {
  cursor: pointer;
  color: var(--accent);
  padding-block: 2px;
}

.dht-tech-body {
  margin-top: 6px;
  padding: 8px 10px;
  background: var(--surface-2);
  border: 1px solid var(--line);
  border-radius: var(--radius-xs);
  color: var(--ink-2);
}

.dht-tech-body p {
  margin: 4px 0;
  font-size: 14px;
}
</style>
