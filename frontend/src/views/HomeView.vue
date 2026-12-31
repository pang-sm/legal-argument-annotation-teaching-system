<script setup lang="ts">
import { reportReadError, reportWriteError } from '@/utils/writeFeedback'
import { computed, onMounted, ref } from 'vue'
import { api } from '@/api/client'
import type { PageView, RoleApplication, TaskView } from '@/api/types'
import { retryKey } from '@/utils/retryKey'
import PageHeader from '@/components/PageHeader.vue'
import LoadError from '@/components/LoadError.vue'
import { hasRole, session } from '@/stores/session'
import { accountRoleLabel } from '@/utils/presentation'
import { toastOk } from '@/stores/toast'
import { demoStateLabel, formatDate, roleLabel, taskKindLabel } from '@/utils/task'
import { canPublishDemo, isTaskCompleted } from '@/utils/taskWorkflow'
import TaskWorkflowProgress from '@/components/TaskWorkflowProgress.vue'

const tasks = ref<TaskView[]>([])
const applications = ref<RoleApplication[]>([])
const loading = ref(true)
const error = ref('')
const loaded = ref(false)
const applyRole = ref<'STUDENT' | 'ANNOTATOR'>('STUDENT')
const applyReason = ref('')
const applying = ref(false)
const applicationRequest = retryKey()

const quickLinks = computed(() => {
  const entries: { title: string; to: string }[] = []
  if (hasRole('TEACHER')) {
    entries.push({ title: '教学活动管理', to: '/activities' })
  } else if (hasRole('STUDENT', 'ANNOTATOR')) {
    entries.push({ title: '我的教学活动', to: '/activities' })
  }
  if (hasRole('ADMIN')) {
    entries.push({ title: '用户与角色', to: '/admin/users' })
  }
  entries.push({ title: 'DEMO 示范学习', to: '/demo' })
  entries.push({ title: '标注指南', to: '/guide' })
  return entries
})

const pendingApplicationsCount = computed(() =>
  applications.value.filter((app) => app.state === 'PENDING').length
)

const roleLabelSummary = computed(() =>
  session.user?.roles.length
    ? session.user.roles.map(accountRoleLabel).join(' / ')
    : '未授权普通账号'
)

const totalTasks = ref(0)
const completedTasksCount = ref(0)
const pendingPage = ref<PageView<TaskView> | null>(null)
const pendingCount = computed(() => pendingPage.value?.total ?? todo.value.length)

const todo = computed(() => {
  const items: { label: string; to: string; tag: string; kind: 'formal' | 'demo' }[] = []
  for (const task of pendingPage.value?.items ?? tasks.value) {
    if (isTaskCompleted(task)) continue
    const mine = task.myRole
    const kind = task.kind === 'DEMO' ? 'demo' : 'formal'
    if (mine === 'ANNOTATOR' && (task.finalExists || (task.unifiedConfirmed
      ? task.myDraftSubmitted : task.myProposalState === 'SUBMITTED'))) continue
    if (mine === 'ANNOTATOR' && !task.unifiedConfirmed) {
      items.push({ label: `${task.name}：编制并提交个人切割提案`, to: `/tasks/${task.id}/workbench`, tag: '待切割', kind })
    } else if (mine === 'ANNOTATOR' && !task.finalExists) {
      items.push({ label: `${task.name}：完成要素与关系标注并提交`, to: `/tasks/${task.id}/workbench`, tag: '待标注', kind })
    } else if (mine === 'ADJUDICATOR' && canPublishDemo(task)) {
      items.push({ label: `${task.name}：审核示范稿并发布至 DEMO 学习`, to: '/tasks', tag: '待发布', kind })
    } else if (mine === 'ADJUDICATOR' && !task.unifiedConfirmed) {
      items.push({ label: `${task.name}：核对切割提案并确认统一切割`, to: `/tasks/${task.id}/adjudication`, tag: '待统一', kind })
    } else if (mine === 'ADJUDICATOR' && !task.finalExists) {
      if (task.comparisonRoundState === 'BLOCKED') {
        items.push({ label: `${task.name}：核对失效来源并重建比较轮`, to: `/tasks/${task.id}/adjudication`, tag: '来源失效', kind })
        continue
      }
      const required = task.kind === 'FORMAL' ? 2 : 1
      const waitCount = task.comparisonRoundState !== 'FROZEN' && task.submittedCount < required
      items.push({
        label: waitCount
          ? `${task.name}：等待独立提交（${task.submittedCount}/${required}），可查看切割与进度`
          : `${task.name}：比较提交、裁定并最终确认`,
        to: `/tasks/${task.id}/adjudication`,
        tag: task.pendingReviews > 0 ? `待复核 ${task.pendingReviews}` : waitCount ? '待提交' : '待裁定',
        kind
      })
    } else if (mine === 'MANAGER' && task.kind === 'DEMO' && task.demoPreparedId && (task.demoState === 'PREPARING' || task.demoState === 'REJECTED')) {
      items.push({
        label: `${task.name}：示范稿已确认，前往任务列表提交发布审核`,
        to: '/tasks',
        tag: task.demoState === 'REJECTED' ? '已退回' : '待提审',
        kind
      })
    }
  }
  return items
})

function taskEntryLink(task: TaskView): string {
  if (task.kind === 'DEMO' && task.myRole === 'VIEWER') return '/demo'
  if (task.canAnnotate) return `/tasks/${task.id}/workbench`
  if (task.canAdjudicate) return `/tasks/${task.id}/adjudication`
  return `/tasks/${task.id}/result`
}

async function load(saved = '') {
  loading.value = true
  try {
    const first = hasRole('CREATOR', 'ANNOTATOR', 'ADJUDICATOR')
      ? await api.get<PageView<TaskView>>('/tasks') : { items: [], total: 0 }
    const [pending, completed] = first.total > first.items.length ? await Promise.all([
      api.get<PageView<TaskView>>('/tasks?pending=true&pageSize=8'),
      api.get<PageView<TaskView>>('/tasks?stage=COMPLETED&pageSize=1')
    ]) : [null, null]
    const loadedApplications = await api.get<RoleApplication[]>('/role-applications/me')
    tasks.value = first.items
    totalTasks.value = first.total
    pendingPage.value = pending
    completedTasksCount.value = completed?.total ?? first.items.filter(isTaskCompleted).length
    applications.value = loadedApplications
    loaded.value = true
    error.value = ''
    if (saved) toastOk(saved)
  } catch (e) {
    error.value = reportReadError(e, saved)
  } finally {
    loading.value = false
  }
}

async function submitApplication() {
  if (applying.value) return
  applying.value = true
  try {
    const input = { requestedRole: applyRole.value, reason: applyReason.value }
    await api.post('/role-applications', input, { idempotencyKey: applicationRequest.forRequest(input) })
    applicationRequest.clear()
    applyReason.value = ''
    await load('申请已提交，等待管理员审批')
  } catch (e) {
    reportWriteError(e)
  } finally {
    applying.value = false
  }
}

onMounted(load)
</script>

<template>
  <PageHeader :title="`欢迎回来，${session.user?.displayName ?? ''}`">
    <template #meta>
      <div class="home-identity-bar" role="status">
        <span>当前身份：<b>{{ roleLabelSummary }}</b></span>
        <template v-if="!loading && !error && hasRole('CREATOR', 'ANNOTATOR', 'ADJUDICATOR')">
          <span class="home-sep" aria-hidden="true">·</span>
          <span>待处理 <b :class="{ 'is-accent': todo.length > 0 }">{{ pendingCount }}</b> 项</span>
          <span class="home-sep" aria-hidden="true">·</span>
          <span>可见任务 <b>{{ totalTasks }}</b> 项（已完成 {{ completedTasksCount }} 项）</span>
        </template>
        <span v-else-if="!session.user?.roles.length" class="note">可在下方申请学生或标注员角色</span>
      </div>
    </template>
    <template v-if="hasRole('CREATOR')" #actions>
      <router-link class="btn btn-primary sm" to="/documents">导入文书并创建任务</router-link>
    </template>
  </PageHeader>

  <LoadError :error="error" :stale="loaded" :loading="loading" @retry="load" />

  <div class="home-stack">
    <section class="home-section">
      <div class="home-section-head">
        <h2>待处理事项</h2>
        <span v-if="!loading && todo.length" class="home-count">{{ pendingCount }} 项{{ pendingCount > 8 ? '（展示最近 8 项）' : '' }}</span>
      </div>

      <div v-if="loading" class="home-quiet">正在同步工作区…</div>
      <div v-else-if="error && !loaded" class="home-quiet">待处理事项未能加载。</div>
      <p v-else-if="todo.length === 0" class="home-empty">
        当前没有待处理事项。
      </p>
      <ul v-else class="stage-list home-todo-list">
        <li v-for="(item, index) in todo.slice(0, 8)" :key="index">
          <span class="dot" aria-hidden="true"></span>
          <span :class="item.kind === 'demo' ? 'pill pill-demo' : 'pill pill-formal'">{{ item.tag }}</span>
          <router-link class="todo-link" :to="item.to">{{ item.label }}</router-link>
          <router-link class="todo-go" :to="item.to">前往处理 →</router-link>
        </li>
      </ul>
    </section>

    <section v-if="hasRole('CREATOR', 'ANNOTATOR', 'ADJUDICATOR')" class="home-section">
      <div class="home-section-head">
        <h2>我的任务</h2>
        <span class="spacer"></span>
        <router-link class="section-more" to="/tasks">全部任务 →</router-link>
      </div>

      <div v-if="loading" class="home-quiet">正在加载任务…</div>
      <div v-else-if="error && !loaded" class="home-quiet">任务未能加载。</div>
      <p v-else-if="tasks.length === 0" class="home-empty">暂无任务。</p>
      <div v-else class="home-sheet">
        <div v-for="task in tasks.slice(0, 5)" :key="task.id" class="task-row" :class="{ 'is-completed': isTaskCompleted(task) }">
          <div class="task-row-top">
            <router-link class="task-title-link" :to="taskEntryLink(task)">{{ task.name }}</router-link>
            <span :class="task.kind === 'DEMO' ? 'pill pill-demo' : 'pill pill-formal'">{{ taskKindLabel(task.kind) }}</span>
            <span v-if="task.demoState" class="note">{{ demoStateLabel(task.demoState) }}</span>
            <span class="spacer"></span>
            <span class="note">{{ roleLabel(task.myRole) }}</span>
          </div>
          <div class="task-row-bottom">
            <div class="task-row-workflow">
              <TaskWorkflowProgress :task="task" compact :show-summary="true" :hide-action-link="true" />
            </div>
            <router-link class="btn-mini" :to="taskEntryLink(task)">{{ isTaskCompleted(task) ? '查看任务' : '进入任务' }}</router-link>
          </div>
        </div>
      </div>
    </section>

    <nav class="home-quick-strip" aria-label="快捷前往">
      <span class="home-quick-label">快捷前往</span>
      <router-link v-for="entry in quickLinks" :key="entry.to + entry.title" class="home-quick-link" :to="entry.to">
        {{ entry.title }} →
      </router-link>
    </nav>

    <details class="role-request" :open="!session.user?.roles.length">
      <summary>
        <span>角色自助申请</span>
        <span v-if="pendingApplicationsCount" class="home-count">{{ pendingApplicationsCount }} 项待审批</span>
        <span v-else-if="applications.length" class="home-count">{{ applications.length }} 条记录</span>
      </summary>
      <p class="note">可申请「学生」或「标注员」，经管理员审批后生效。</p>
      <div class="role-form">
        <label class="fld">
          申请角色
          <select v-model="applyRole">
            <option value="STUDENT">学生</option>
            <option value="ANNOTATOR">标注员</option>
          </select>
        </label>
        <label class="fld">
          申请理由（可选）
          <input
            v-model="applyReason"
            placeholder="填写课程或项目说明"
            aria-label="申请理由"
          />
        </label>
        <button type="button" class="btn btn-primary sm role-submit" :disabled="applying" @click="submitApplication">
          提交申请
        </button>
      </div>

      <div v-if="applications.length" class="role-history">
        <h4>我的申请记录</h4>
        <div class="table-wrap">
          <table class="tbl">
            <thead>
              <tr><th>角色</th><th>状态</th><th>提交时间</th></tr>
            </thead>
            <tbody>
              <tr v-for="app in applications" :key="app.id">
                <td>{{ accountRoleLabel(app.requestedRole) }}</td>
                <td>
                  <span :class="app.state === 'PENDING' ? 'chip chip-half' : app.state === 'APPROVED' ? 'chip chip-ok' : 'chip chip-bad'">
                    {{ app.state === 'PENDING' ? '待审批' : app.state === 'APPROVED' ? '已批准' : '已拒绝' }}
                  </span>
                </td>
                <td class="note">{{ formatDate(app.createdAt) }}</td>
              </tr>
            </tbody>
          </table>
        </div>
      </div>
    </details>
  </div>
</template>

<style scoped>
.home-identity-bar {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 4px 10px;
  font-size: 14px;
  color: var(--ink-2);
  margin-top: 4px;
  font-variant-numeric: tabular-nums;
}

.home-identity-bar b {
  color: var(--ink);
  font-weight: 600;
}

.home-identity-bar b.is-accent {
  color: var(--accent);
}

.home-sep {
  color: var(--line-strong);
}

.home-stack {
  display: flex;
  flex-direction: column;
  gap: 22px;
}

.home-section-head {
  display: flex;
  align-items: baseline;
  gap: 10px;
  margin-bottom: 12px;
}

.home-section-head h2 {
  margin: 0;
  font-size: 18px;
  font-weight: 600;
  color: var(--ink);
}

.home-count {
  font-size: 14px;
  color: var(--ink-3);
  font-weight: 400;
  font-variant-numeric: tabular-nums;
}

.section-more {
  font-size: 14px;
  font-weight: 500;
  color: var(--accent);
}

.home-quiet {
  padding: 16px 0;
  color: var(--ink-3);
  font-size: 15px;
  border-top: 1px solid var(--line);
}

.home-empty {
  padding: 14px 0;
  margin: 0;
  font-size: 15px;
  line-height: 1.75;
  color: var(--ink-2);
  border-top: 1px solid var(--line);
}

.home-todo-list {
  background: var(--surface);
  border: 1px solid var(--line);
  border-radius: var(--radius);
  padding: 4px 20px;
}

.todo-link {
  flex: 1 1 240px;
  font-size: 16px;
  font-weight: 500;
  color: var(--ink);
}

.todo-link:hover {
  color: var(--accent);
}

.todo-go {
  font-size: 14px;
  font-weight: 500;
  color: var(--accent);
  white-space: nowrap;
}

.home-sheet {
  background: var(--surface);
  border: 1px solid var(--line);
  border-radius: var(--radius);
  padding: 4px 18px;
}

.home-sheet .task-row {
  padding: 13px 0;
}

.home-sheet .task-row.is-completed {
  opacity: 0.88;
}

.task-row-top {
  display: flex;
  align-items: baseline;
  gap: 8px 10px;
  flex-wrap: wrap;
}

.task-title-link {
  font-family: var(--font-serif);
  font-size: 17px;
  font-weight: 600;
  color: var(--ink);
  line-height: 1.4;
}

.task-title-link:hover {
  color: var(--accent);
}

.task-row-bottom {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 12px 16px;
  flex-wrap: wrap;
  margin-top: 10px;
}

.task-row-workflow {
  flex: 1 1 480px;
  min-width: 0;
}

.home-quick-strip {
  display: flex;
  align-items: center;
  gap: 10px 20px;
  flex-wrap: wrap;
  padding: 14px 0;
  border-top: 1px solid var(--line);
  border-bottom: 1px solid var(--line);
}

.home-quick-label {
  font-size: 14px;
  font-weight: 600;
  color: var(--ink-3);
}

.home-quick-link {
  font-size: 15px;
  font-weight: 500;
  color: var(--ink);
  transition: color 0.14s ease;
}

.home-quick-link:hover {
  color: var(--accent);
}

.role-request {
  background: var(--surface);
  border: 1px solid var(--line);
  border-radius: var(--radius);
  padding: 14px 20px;
}

.role-request summary {
  cursor: pointer;
  list-style: none;
  display: flex;
  align-items: center;
  gap: 10px;
  font-size: 15px;
  font-weight: 600;
  color: var(--ink-2);
  min-height: 28px;
}

.role-request summary::-webkit-details-marker {
  display: none;
}

.role-request summary::before {
  content: '▸';
  font-size: 14px;
  color: var(--ink-3);
  transition: transform 0.14s ease;
}

.role-request[open] summary::before {
  transform: rotate(90deg);
}

.role-request[open] summary {
  color: var(--ink);
  margin-bottom: 12px;
  padding-bottom: 10px;
  border-bottom: 1px solid var(--line);
}

.role-form {
  margin-top: 12px;
  display: grid;
  grid-template-columns: minmax(160px, 220px) minmax(0, 1fr) auto;
  gap: 12px;
  align-items: end;
}

.role-form .fld {
  margin-bottom: 0;
}

.role-submit {
  min-height: 42px;
}

.role-history {
  margin-top: 18px;
  padding-top: 14px;
  border-top: 1px solid var(--line);
}

@media (max-width: 720px) {
  .role-form {
    grid-template-columns: 1fr;
  }
}
</style>
