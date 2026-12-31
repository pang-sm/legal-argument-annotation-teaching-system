<script setup lang="ts">
import { computed } from 'vue'
import type { TaskView } from '@/api/types'
import { deriveTaskWorkflow, type WorkflowContextExtra, type WorkflowStepState } from '@/utils/taskWorkflow'

const props = withDefaults(
  defineProps<{
    task: TaskView
    extra?: WorkflowContextExtra
    compact?: boolean
    showSummary?: boolean
    hideActionLink?: boolean
  }>(),
  {
    compact: false,
    showSummary: true,
    hideActionLink: false
  }
)

const workflow = computed(() => deriveTaskWorkflow(props.task, props.extra))

function glyphOf(state: WorkflowStepState): string {
  switch (state) {
    case 'done':
      return '✓'
    case 'current':
      return '●'
    case 'blocked':
      return '!'
    case 'invalidated':
      return '↺'
    case 'na':
      return '—'
    default:
      return '○'
  }
}

const toneClass = computed(() => {
  switch (workflow.value.statusTone) {
    case 'ok':
      return 'tone-ok'
    case 'blocked':
      return 'tone-blocked'
    case 'warn':
      return 'tone-warn'
    case 'active':
      return 'tone-active'
    default:
      return 'tone-neutral'
  }
})
</script>

<template>
  <div class="twp" :class="[{ 'twp-compact': compact }, toneClass]" aria-label="任务全流程进度">
    <ol class="twp-track" role="list">
      <li
        v-for="(item, index) in workflow.steps"
        :key="item.key"
        class="twp-step"
        :class="`is-${item.state}`"
        :aria-current="item.state === 'current' ? 'step' : undefined"
        :title="item.detail ? `${item.label}（${item.stateText}）：${item.detail}` : `${item.label}（${item.stateText}）`"
      >
        <span class="twp-glyph" aria-hidden="true">{{ glyphOf(item.state) }}</span>
        <span class="twp-label">{{ item.label }}</span>
        <span class="twp-state-sr">（{{ item.stateText }}）</span>
        <span v-if="index < workflow.steps.length - 1" class="twp-sep" aria-hidden="true">›</span>
      </li>
    </ol>

    <div v-if="showSummary" class="twp-summary">
      <div class="twp-summary-main">
        <span class="twp-stage-badge" :class="toneClass">
          当前阶段：{{ workflow.currentStageLabel }}
        </span>
        <span class="twp-duty">{{ workflow.roleDuty }}</span>
        <span class="twp-remain">{{ workflow.remainingSummary }}</span>
      </div>

      <p v-if="workflow.blockerReason" class="twp-blocker" role="status">
        <b>受阻说明：</b>{{ workflow.blockerReason }}
      </p>

      <div v-if="!hideActionLink && workflow.nextAction" class="twp-next">
        <span class="twp-next-hint">下一步：{{ workflow.nextAction.hint }}</span>
        <router-link class="btn-mini twp-next-btn" :to="workflow.nextAction.to">
          {{ workflow.nextAction.label }} →
        </router-link>
      </div>
    </div>
  </div>
</template>

<style scoped>
.twp {
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.twp-track {
  list-style: none;
  margin: 0;
  padding: 0;
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 4px 3px;
}

.twp-step {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  font-size: 14px;
  line-height: 1.4;
  color: var(--ink-3);
}

.twp-glyph {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 20px;
  height: 20px;
  border-radius: 999px;
  font-size: 13.5px;
  font-weight: 700;
  border: 1px solid var(--line-2);
  background: var(--surface);
  color: var(--ink-3);
  flex: none;
}

.twp-label {
  white-space: nowrap;
}

.twp-state-sr {
  position: absolute;
  width: 1px;
  height: 1px;
  overflow: hidden;
  clip-path: inset(50%);
}

.twp-sep {
  color: var(--line-strong);
  margin: 0 2px;
  font-size: 14px;
}

.twp-step.is-done {
  color: var(--ink-2);
}

.twp-step.is-done .twp-glyph {
  border-color: var(--ok-line);
  background: var(--ok-bg);
  color: var(--ok);
}

.twp-step.is-current {
  color: var(--accent-deep);
  font-weight: 600;
}

.twp-step.is-current .twp-glyph {
  border-color: var(--accent);
  background: var(--accent-bg);
  color: var(--accent);
}

.twp-step.is-blocked {
  color: var(--err);
  font-weight: 600;
}

.twp-step.is-blocked .twp-glyph {
  border-color: var(--err-line);
  background: var(--err-bg);
  color: var(--err);
}

.twp-step.is-invalidated {
  color: var(--warn);
  font-weight: 600;
}

.twp-step.is-invalidated .twp-glyph {
  border-color: var(--warn-line);
  background: var(--warn-bg);
  color: var(--warn);
}

.twp-step.is-na {
  color: var(--ink-3);
  opacity: 0.72;
}

.twp-summary {
  display: flex;
  flex-direction: column;
  gap: 6px;
  padding: 10px 14px;
  background: var(--surface-2);
  border: 1px solid var(--line);
  border-left: 3px solid var(--line-strong);
  border-radius: 0 var(--radius-xs) var(--radius-xs) 0;
  font-size: 14px;
  line-height: 1.6;
}

.twp.tone-ok .twp-summary {
  border-left-color: var(--ok);
}

.twp.tone-active .twp-summary {
  border-left-color: var(--accent);
}

.twp.tone-warn .twp-summary {
  border-left-color: var(--warn);
}

.twp.tone-blocked .twp-summary {
  border-left-color: var(--err);
  background: #fdf7f6;
}

.twp-summary-main {
  display: flex;
  flex-wrap: wrap;
  align-items: baseline;
  gap: 6px 14px;
}

.twp-stage-badge {
  font-weight: 600;
  color: var(--ink);
}

.twp-stage-badge.tone-blocked {
  color: var(--err);
}

.twp-stage-badge.tone-warn {
  color: var(--warn);
}

.twp-stage-badge.tone-ok {
  color: var(--ok);
}

.twp-duty {
  color: var(--ink-2);
}

.twp-remain {
  color: var(--ink-3);
}

.twp-blocker {
  margin: 0;
  color: var(--err);
  font-size: 14px;
  line-height: 1.6;
}

.twp.tone-warn .twp-blocker {
  color: var(--warn);
}

.twp-next {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  flex-wrap: wrap;
  padding-top: 4px;
  border-top: 1px dashed var(--line);
}

.twp-next-hint {
  color: var(--ink-2);
}

.twp-next-btn {
  min-height: 34px;
}

.twp-compact {
  gap: 5px;
}

.twp-compact .twp-summary {
  padding: 6px 12px;
  gap: 4px;
}

.twp-compact .twp-summary-main {
  gap: 4px 12px;
}
</style>
