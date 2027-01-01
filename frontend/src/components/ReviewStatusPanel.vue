<script setup lang="ts">
import { computed } from 'vue'
import type { ValidationIssue } from '@/api/types'
import { validationIssueCodeLabel } from '@/utils/presentation'

export type AdjudicationTab = 'segment' | 'element' | 'relation' | 'graph' | 'review'

const props = withDefaults(defineProps<{
  taskId: string
  taskKind: 'FORMAL' | 'DEMO'
  decidedElementCount: number
  totalSegments: number
  hasRoundOrOpenRelations: boolean
  openRelationCount: number
  warnings: ValidationIssue[]
  unresolvedReviews: number
  resolvedReviews: number
  roundBlocked: boolean
  waitingForRound?: boolean
  allowGraph?: boolean
  allowFinal?: boolean
  graphConfirmed: boolean
  busy: boolean
  currentFinalId?: string | null
  publishedDemoId?: string | null
  demoPreparedId?: string | null
}>(), { allowGraph: true, allowFinal: true })

const emit = defineEmits<{
  (event: 'go-tab', tab: AdjudicationTab): void
  (event: 'confirm-graph'): void
  (event: 'finalize'): void
}>()

const elementsComplete = computed(() => props.totalSegments > 0 && props.decidedElementCount === props.totalSegments)

const blockers = computed(() => {
  const list: string[] = []
  if (!elementsComplete.value) list.push('须完成全部片段的要素裁定')
  if (props.waitingForRound) list.push('请先确认并冻结比较来源')
  if (props.taskKind === 'FORMAL' && props.roundBlocked) {
    list.push('当前比较轮来源失效或已更新，需重建有效比较轮')
  }
  if (props.openRelationCount > 0) {
    list.push(`尚有 ${props.openRelationCount} 项关系目标待处理`)
  }
  if (props.unresolvedReviews > 0) {
    list.push(`存在 ${props.unresolvedReviews} 项待专家复核争议，须登记确认意见`)
  }
  if (!props.graphConfirmed) {
    list.push('需先完成「确认已复核图示」')
  }
  return list
})

const canConfirmGraph = computed(() => !props.busy && props.allowGraph !== false
  && !props.waitingForRound && !props.roundBlocked && props.openRelationCount === 0)
const canFinalize = computed(() => !props.busy && props.allowFinal !== false && blockers.value.length === 0)
</script>

<template>
  <div class="rsp">
    <ul class="final-checklist" aria-label="最终确认核验项">
      <li :class="elementsComplete ? 'is-ok' : 'is-warn'">
        <span class="fc-mark" aria-hidden="true">{{ elementsComplete ? '✓' : '·' }}</span>
        <span class="fc-label">要素覆盖</span>
        <span class="fc-value">已裁定 {{ decidedElementCount }} / {{ totalSegments }} 段</span>
        <span class="fc-badge">{{ elementsComplete ? '已满足' : '待完善' }}</span>
        <button v-if="!elementsComplete" type="button" class="btn-mini fc-jump" @click="emit('go-tab', 'element')">
          前往要素裁定
        </button>
      </li>

      <li v-if="hasRoundOrOpenRelations" :class="openRelationCount === 0 ? 'is-ok' : 'is-block'">
        <span class="fc-mark" aria-hidden="true">{{ openRelationCount === 0 ? '✓' : '!' }}</span>
        <span class="fc-label">关系处理</span>
        <span class="fc-value">
          {{ openRelationCount === 0 ? '全部关系目标已处理' : `尚有 ${openRelationCount} 项关系目标待处理` }}
        </span>
        <span class="fc-badge">{{ openRelationCount === 0 ? '已满足' : '阻断项' }}</span>
        <button v-if="openRelationCount > 0" type="button" class="btn-mini fc-jump" @click="emit('go-tab', 'relation')">
          前往关系裁定
        </button>
      </li>

      <li :class="warnings.length ? 'is-warn' : 'is-ok'">
        <span class="fc-mark" aria-hidden="true">{{ warnings.length ? '!' : '✓' }}</span>
        <span class="fc-label">结构校验</span>
        <span class="fc-value">{{ warnings.length ? `${warnings.length} 项结构提示` : '通过' }}</span>
        <span class="fc-badge">{{ warnings.length ? '请关注' : '已满足' }}</span>
      </li>

      <li :class="unresolvedReviews === 0 ? 'is-ok' : 'is-block'">
        <span class="fc-mark" aria-hidden="true">{{ unresolvedReviews === 0 ? '✓' : '!' }}</span>
        <span class="fc-label">专家复核</span>
        <span class="fc-value">
          {{
            unresolvedReviews === 0
              ? `无待复核（已处理 ${resolvedReviews} 项）`
              : `存在 ${unresolvedReviews} 项待专家复核，阻断最终确认`
          }}
        </span>
        <span class="fc-badge">{{ unresolvedReviews === 0 ? '已满足' : '阻断项' }}</span>
        <button v-if="unresolvedReviews > 0" type="button" class="btn-mini fc-jump" @click="emit('go-tab', 'review')">
          处理专家复核
        </button>
      </li>

      <li v-if="taskKind === 'FORMAL' && (waitingForRound || roundBlocked)" class="is-block">
        <span class="fc-mark" aria-hidden="true">!</span>
        <span class="fc-label">比较轮来源</span>
        <span class="fc-value">{{ waitingForRound ? '尚未冻结比较来源' : '来源失效或轮次已更新，需重建比较轮' }}</span>
        <span class="fc-badge">阻断项</span>
      </li>

      <li :class="graphConfirmed ? 'is-ok' : 'is-warn'">
        <span class="fc-mark" aria-hidden="true">{{ graphConfirmed ? '✓' : '·' }}</span>
        <span class="fc-label">图示复核</span>
        <span class="fc-value">{{ graphConfirmed ? '已确认复核' : '尚未确认复核图示' }}</span>
        <span class="fc-badge">{{ graphConfirmed ? '已满足' : '必经步骤' }}</span>
      </li>
    </ul>

    <div v-if="warnings.length" class="mt-sm">
      <div v-for="(warning, index) in warnings" :key="index" class="alert alert-warn">
        <b :title="warning.code">{{ validationIssueCodeLabel(warning.code) }}<template v-if="warning.guideSection"> · {{ warning.guideSection }}</template></b>
        {{ warning.message }}
      </div>
    </div>

    <div v-if="blockers.length > 0" class="rsp-blocker-note mt-sm" role="status">
      <b>当前无法最终确认：</b>{{ blockers.join('；') }}。
    </div>
    <div v-else class="rsp-ready-note mt-sm" role="status">
      所有前置核验均已满足，可以执行{{ taskKind === 'DEMO' ? '示范稿确认' : '最终确认' }}。
    </div>

    <div class="row mt">
      <button type="button" class="btn btn-ghost" :disabled="!canConfirmGraph" @click="emit('confirm-graph')">
        确认已复核图示
      </button>
      <button type="button" class="btn btn-primary" :disabled="!canFinalize" @click="emit('finalize')">
        {{ taskKind === 'DEMO' ? '确认待审核示范稿' : '最终确认并生成结果' }}
      </button>
    </div>

    <slot name="after-actions" />

    <div v-if="currentFinalId" class="alert alert-info mt">
      当前有效最终结果已生成。
      <router-link :to="`/tasks/${taskId}/result`" style="margin-left: 8px; font-weight: 600">前往查看与导出</router-link>
      <details class="mt-sm">
        <summary style="cursor: pointer; font-size: 13.5px">结果快照编号</summary>
        <code class="mono">{{ currentFinalId }}</code>
      </details>
    </div>
    <div v-if="publishedDemoId" class="alert alert-info mt">
      示范已发布。<router-link :to="`/tasks/${taskId}/result`">前往查看与导出</router-link>
    </div>
    <p v-else-if="demoPreparedId" class="note mt">示范稿已确认，可在「我的任务」中完成审核发布。</p>
  </div>
</template>

<style scoped>
.final-checklist {
  list-style: none;
  margin: 0;
  padding: 0;
}

.final-checklist li {
  display: flex;
  align-items: center;
  gap: 8px 10px;
  flex-wrap: wrap;
  padding: 11px 0;
  border-bottom: 1px solid var(--line);
  font-size: 15px;
  line-height: 1.55;
}

.final-checklist li:last-child {
  border-bottom: 0;
}

.fc-mark {
  width: 18px;
  flex: none;
  text-align: center;
  font-weight: 700;
  font-size: 15px;
}

.fc-label {
  width: 84px;
  flex: none;
  font-weight: 600;
  color: var(--ink);
}

.fc-value {
  flex: 1 1 180px;
  min-width: 0;
  color: var(--ink-2);
}

.fc-badge {
  font-size: 14px;
  padding: 1px 8px;
  border-radius: 999px;
  border: 1px solid var(--line);
  background: var(--surface-2);
  color: var(--ink-3);
  white-space: nowrap;
}

.final-checklist li.is-ok .fc-mark {
  color: var(--ok);
}

.final-checklist li.is-ok .fc-badge {
  border-color: var(--ok-line);
  background: var(--ok-bg);
  color: var(--ok);
}

.final-checklist li.is-warn .fc-mark,
.final-checklist li.is-warn .fc-value {
  color: var(--warn);
}

.final-checklist li.is-warn .fc-badge {
  border-color: var(--warn-line);
  background: var(--warn-bg);
  color: var(--warn);
}

.final-checklist li.is-block .fc-mark,
.final-checklist li.is-block .fc-value {
  color: var(--err);
  font-weight: 500;
}

.final-checklist li.is-block .fc-badge {
  border-color: var(--err-line);
  background: var(--err-bg);
  color: var(--err);
}

.fc-jump {
  min-height: 32px;
  padding: 4px 10px;
}

.rsp-blocker-note {
  padding: 10px 14px;
  background: var(--warn-bg);
  border: 1px solid var(--warn-line);
  border-radius: var(--radius-xs);
  color: var(--warn);
  font-size: 14px;
  line-height: 1.65;
}

.rsp-ready-note {
  padding: 10px 14px;
  background: var(--ok-bg);
  border: 1px solid var(--ok-line);
  border-radius: var(--radius-xs);
  color: var(--ok);
  font-size: 14px;
  line-height: 1.65;
}
</style>
