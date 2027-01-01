<script setup lang="ts">
import { computed } from 'vue'
import type { TaskView } from '@/api/types'
import { deriveTaskWorkflow } from '@/utils/taskWorkflow'

const props = defineProps<{ task: TaskView }>()
const workflow = computed(() => deriveTaskWorkflow(props.task))
const phases = computed(() => {
  const demo = props.task.kind === 'DEMO'
  // 列表将裁定、图示及专家复核归为一组，详情保留每个步骤和受阻说明。
  return [
    { label: '统一切割', keys: ['segment'] },
    { label: '独立提交', keys: ['annotate'] },
    { label: demo ? '人工审核' : '裁定', keys: ['adjudicate', 'graph', 'review', 'expert-review'] },
    { label: demo ? '示范发布' : '最终成果', keys: ['publish', 'final'] }
  ].map(group => {
    const steps = workflow.value.steps.filter(s => group.keys.includes(s.key) && s.state !== 'na')
    const state = steps.find(s => s.state === 'blocked' || s.state === 'invalidated')?.state
      ?? steps.find(s => s.state === 'current')?.state
      ?? (steps.length && steps.every(s => s.state === 'done') ? 'done' : 'pending')
    return { label: group.label, state, detail: steps.map(s => s.label + ' · ' + s.stateText).join('，') }
  })
})
</script>

<template>
  <div class="timeline">
    <template v-if="task.myRole === 'VIEWER'">已发布示范 · 仅查看</template>
    <template v-else>
      <ol aria-label="任务进度">
        <li v-for="step in phases" :key="step.label" :class="step.state" :title="step.detail"
          :aria-label="step.detail" :aria-current="step.state === 'current' ? 'step' : undefined">
          <i></i>{{ step.label }}
        </li>
      </ol>
      <span>独立提交 {{ task.submittedCount }} / {{ task.annotatorCount }}</span>
      <span v-if="task.demoPreparedId && task.demoState !== 'PUBLISHED'"> · 已有示范稿</span>
      <span v-if="task.demoState === 'IN_REVIEW'"> · 审核中</span>
      <p v-if="workflow.blockerReason && phases.some(s => s.state === 'blocked' || s.state === 'invalidated')" role="status">
        {{ workflow.blockerReason }}
      </p>
    </template>
  </div>
</template>

<style scoped>
.timeline { text-align:center; font-size:12px; color:#445d55 }
ol { display:flex; padding:0; margin:0 0 10px; list-style:none; isolation:isolate }
li { position:relative; flex:1 }
li:not(:last-child)::before { content:''; position:absolute; top:6px; left:50%; width:100%; height:1px; background:#d5dfd9; z-index:-1 }
li.done::before { background:#246051 }
i { display:block; width:13px; height:13px; border-radius:50%; margin:0 auto 6px; border:1px solid #c6d5cd; background:white }
.done i { background:#246051; border-color:#246051 }
.current, .blocked, .invalidated { font-weight:600; color:#a75e23 }
.current i, .blocked i, .invalidated i { background:#bf7434; border-color:#bf7434; box-shadow:inset 0 0 0 3px white }
p { margin:5px 0 0; color:#934523 }
</style>
