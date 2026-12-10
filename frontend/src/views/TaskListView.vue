<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { api, errorMessage } from '@/api/client'
import type { TaskView } from '@/api/types'
import PageHeader from '@/components/PageHeader.vue'
import LoadError from '@/components/LoadError.vue'
import { hasRole } from '@/stores/session'
import { toastError, toastOk, toastWarn } from '@/stores/toast'
import { chipClass, demoStateLabel, roleLabel, taskKindLabel, taskStages } from '@/utils/task'

const tasks = ref<TaskView[]>([])
const loading = ref(true)
const error = ref('')
const loaded = ref(false)
const filter = ref<'ALL' | 'FORMAL' | 'DEMO'>('ALL')

const filtered = computed(() =>
  tasks.value.filter((task) => filter.value === 'ALL' || task.kind === filter.value)
)

const counts = computed(() => ({
  all: tasks.value.length,
  formal: tasks.value.filter((t) => t.kind === 'FORMAL').length,
  demo: tasks.value.filter((t) => t.kind === 'DEMO').length
}))

async function load() {
  loading.value = true
  try {
    tasks.value = await api.get<TaskView[]>('/tasks')
    loaded.value = true
    error.value = ''
  } catch (e) {
    error.value = errorMessage(e)
    toastError(error.value)
  } finally {
    loading.value = false
  }
}

const busy = ref(false)

async function submitDemo(task: TaskView) {
  busy.value = true
  try {
    await api.post(`/tasks/${task.id}/demo/submit`, {})
    toastOk('已提交指定审核人审核')
    await load()
  } catch (e) {
    toastError(errorMessage(e))
  } finally {
    busy.value = false
  }
}

async function reviewDemo(task: TaskView, approve: boolean) {
  const note = window.prompt(approve ? '审核通过说明（将记录审核依据）' : '退回收到的具体问题')
  if (note === null) return
  if (approve && !note.trim()) {
    toastWarn('发布前请填写审核说明')
    return
  }
  busy.value = true
  try {
    await api.post(`/tasks/${task.id}/demo/review`, { approve, note })
    toastOk(approve ? '示范任务已发布，可在 DEMO 示范学习中查看' : '已退回修改')
    await load()
  } catch (e) {
    toastError(errorMessage(e))
  } finally {
    busy.value = false
  }
}

function primaryLink(task: TaskView): string {
  if (task.myRole === 'ADJUDICATOR') return `/tasks/${task.id}/adjudication`
  if (task.myRole === 'ANNOTATOR') return `/tasks/${task.id}/workbench`
  return `/tasks/${task.id}/result`
}

function docTypeLabel(type: string): string {
  switch (type) {
    case 'ORDINARY':
      return '普通裁判文书'
    case 'GUIDING':
      return '指导性案例'
    case 'REFERENCE':
      return '参考案例'
    default:
      return type
  }
}

onMounted(load)
</script>

<template>
  <PageHeader
    title="我的任务"
    :breadcrumbs="[{ label: '首页', to: '/' }, { label: '我的任务' }]"
  >
    <template #actions>
      <router-link v-if="hasRole('CREATOR')" class="btn btn-primary sm" to="/documents">导入文书并创建任务</router-link>
      <button type="button" class="btn btn-ghost sm" :disabled="loading" @click="load">刷新</button>
    </template>
  </PageHeader>

  <div class="row" style="margin-bottom: 14px">
    <div class="tabs" style="margin: 0" role="group" aria-label="任务性质筛选">
      <button type="button" class="tab" :aria-pressed="filter === 'ALL'" :class="{ on: filter === 'ALL' }" @click="filter = 'ALL'">
        全部（{{ counts.all }}）
      </button>
      <button type="button" class="tab" :aria-pressed="filter === 'FORMAL'" :class="{ on: filter === 'FORMAL' }" @click="filter = 'FORMAL'">
        正式任务（{{ counts.formal }}）
      </button>
      <button type="button" class="tab" :aria-pressed="filter === 'DEMO'" :class="{ on: filter === 'DEMO' }" @click="filter = 'DEMO'">
        示范任务（{{ counts.demo }}）
      </button>
    </div>
  </div>

  <LoadError :error="error" :stale="loaded" :loading="loading" @retry="load" />

  <div v-if="loading" class="empty">加载中…</div>
  <div v-else-if="(!error || loaded) && filtered.length === 0" class="empty">暂无符合条件的任务。</div>
  <div v-else-if="!error || loaded">
    <article v-for="task in filtered" :key="task.id" class="card">
      <div class="row">
        <b style="font-size: 18px">{{ task.name }}</b>
        <span :class="task.kind === 'DEMO' ? 'pill pill-demo' : 'pill pill-formal'">{{ taskKindLabel(task.kind) }}</span>
        <span v-if="task.demoState" class="pill pill-off">{{ demoStateLabel(task.demoState) }}</span>
        <span v-if="task.answerPublic" class="pill pill-demo">公开答案</span>
        <span v-if="task.pendingReviews > 0" class="pill pill-err">待专家复核 {{ task.pendingReviews }}</span>
        <span class="spacer"></span>
        <router-link class="btn btn-primary sm" :to="primaryLink(task)">{{ task.myRole === 'ANNOTATOR' ? '进入标注工作台' : task.myRole === 'ADJUDICATOR' ? '进入裁定工作台' : '查看成果' }}</router-link>
      </div>

      <div class="row tight task-meta-row">
        <span v-for="stage in taskStages(task)" :key="stage.label" :class="chipClass(stage.state)">
          {{ stage.label }}
        </span>
        <span class="note">独立提交 {{ task.submittedCount }} / {{ task.annotatorCount }}</span>
        <span class="spacer"></span>
        <div class="row tight task-secondary-actions">
          <router-link v-if="task.canAnnotate && task.myRole !== 'ANNOTATOR'" class="btn-mini" :to="`/tasks/${task.id}/workbench`">标注工作台</router-link>
          <router-link v-if="task.canAdjudicate && task.myRole !== 'ADJUDICATOR'" class="btn-mini" :to="`/tasks/${task.id}/adjudication`">裁定工作台</router-link>
          <button
            v-if="task.kind === 'DEMO' && task.myRole === 'MANAGER' && (task.demoState === 'PREPARING' || task.demoState === 'REJECTED')"
            type="button"
            class="btn-mini btn-mini-warn"
            :disabled="busy || loading || !!error"
            @click="submitDemo(task)"
          >
            提交审核
          </button>
          <template v-if="task.kind === 'DEMO' && task.myRole === 'ADJUDICATOR' && task.demoState === 'IN_REVIEW'">
            <button type="button" class="btn-mini btn-mini-ok" :disabled="busy || loading || !!error" @click="reviewDemo(task, true)">审核通过并发布</button>
            <button type="button" class="btn-mini btn-mini-danger" :disabled="busy || loading || !!error" @click="reviewDemo(task, false)">退回</button>
          </template>
          <router-link v-if="task.myRole === 'ANNOTATOR' || task.myRole === 'ADJUDICATOR'" class="btn-mini" :to="`/tasks/${task.id}/result`">成果与导出</router-link>
        </div>
      </div>

      <details class="task-details mt-sm">
        <summary>文书信息与任务成员（{{ task.members.length }} 人）</summary>
        <p class="note mt-sm">{{ task.documentTitle }} · {{ docTypeLabel(task.documentType) }} · 指南 {{ task.guideVersionCode }} · 本人身份：{{ roleLabel(task.myRole) }}</p>
        <p class="note">裁判理由范围 {{ task.scopeStartCp }}–{{ task.scopeEndCp }}（码点）</p>
        <div class="table-wrap">
          <table class="tbl">
            <thead><tr><th>成员</th><th>账号</th><th>任务身份</th><th>状态</th></tr></thead>
            <tbody>
              <tr v-for="member in task.members" :key="member.userId + member.memberKind">
                <td>{{ member.displayName }}</td>
                <td class="mono">{{ member.loginName }}</td>
                <td>{{ roleLabel(member.memberKind) }}</td>
                <td>
                  <span :class="member.active ? 'chip chip-ok' : 'chip chip-wait'">
                    {{ member.active ? '有效' : '已移除（历史保留）' }}
                  </span>
                </td>
              </tr>
            </tbody>
          </table>
        </div>
      </details>
    </article>
  </div>
</template>

<style scoped>
.task-meta-row {
  margin: 12px 0 4px;
}

.task-details {
  border-top: 1px solid var(--line);
  padding-top: 10px;
}

.task-details summary {
  cursor: pointer;
  font-size: 15px;
  font-weight: 600;
  color: var(--ink-2);
  min-height: 30px;
}
</style>
