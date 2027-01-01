<script setup lang="ts">
import { reportReadError, reportWriteError } from '@/utils/writeFeedback'
import { usePageRevalidation, versionChanged } from '@/composables/usePageRevalidation'
import { computed, onMounted, ref, onBeforeUnmount } from 'vue'
import { api, errorMessage } from '@/api/client'
import type { TaskView } from '@/api/types'
import PageHeader from '@/components/PageHeader.vue'
import LoadError from '@/components/LoadError.vue'
import { useUnsavedChanges } from '@/composables/useUnsavedChanges'
import { canPublishDemo, isTaskCompleted } from '@/utils/taskWorkflow'
import TaskWorkflowProgress from '@/components/TaskWorkflowProgress.vue'
import { hasRole } from '@/stores/session'
import { toastError, toastOk, toastWarn } from '@/stores/toast'
import { demoReviewStageLabel, roleLabel, taskKindLabel } from '@/utils/task'

const tasks = ref<TaskView[]>([])
const loading = ref(true)
const error = ref('')
const loaded = ref(false)
const filter = ref<'ALL' | 'FORMAL' | 'DEMO'>('ALL')
const searchKeyword = ref('')
const stage = ref('')
const page = ref(1)
const pageSize = 20
const total = ref(0)
let requestNumber = 0

let searchTimer: ReturnType<typeof setTimeout> | undefined
function scheduleSearch() {
  clearTimeout(searchTimer)
  ++requestNumber
  loading.value = true
  loaded.value = false
  page.value = 1
  searchTimer = setTimeout(resetPage, 250)
}
onBeforeUnmount(() => clearTimeout(searchTimer))

const hasActiveFilter = computed(() => filter.value !== 'ALL' || Boolean(stage.value) || Boolean(searchKeyword.value.trim()))

function clearFilters() {
  searchKeyword.value = ''
  filter.value = 'ALL'
  stage.value = ''
  resetPage()
}

function isActionablePrimary(task: TaskView): boolean {
  if (isTaskCompleted(task)) return false
  if (canPublishDemo(task)) return true
  if (task.demoPreparedId) return false
  if (task.myRole === 'VIEWER') return false
  if (task.myRole === 'ANNOTATOR') {
    return task.unifiedConfirmed ? !task.myDraftSubmitted : task.myProposalState !== 'SUBMITTED'
  }
  if (task.myRole === 'ADJUDICATOR') {
    return true
  }
  return false
}

async function load(targetPage = page.value, saved = '') {
  clearTimeout(searchTimer)
  const request = ++requestNumber
  const query = new URLSearchParams({ page: String(targetPage), pageSize: String(pageSize) })
  if (filter.value !== 'ALL') query.set('kind', filter.value)
  if (searchKeyword.value.trim()) query.set('keyword', searchKeyword.value.trim())
  if (stage.value) query.set('stage', stage.value)
  loading.value = true
  try {
    const result = await api.get<{ items: TaskView[]; page: number; total: number }>(`/tasks?${query}`)
    if (request !== requestNumber) return
    const lastPage = Math.max(1, Math.ceil(result.total / pageSize))
    if (targetPage > lastPage) return await load(lastPage, saved)
    tasks.value = result.items
    page.value = result.page
    total.value = result.total
    loaded.value = true
    error.value = ''
    if (saved) toastOk(saved)
  } catch (e) {
    if (request !== requestNumber) return
    error.value = reportReadError(e, saved)
  } finally {
    if (request === requestNumber) loading.value = false
  }
}

function selectKind(kind: typeof filter.value) {
  filter.value = kind
  resetPage()
}

function resetPage() {
  loaded.value = false
  page.value = 1
  void load(1)
}

const { busy, blocked, writing } = usePageRevalidation(loading, async () => {
  const edit = memberEdit.value
  if (!edit) {
    await load()
    return
  }
  const current = await api.get<TaskView>(`/tasks/${edit.task.id}`)
  if (current.revision !== edit.task.revision) return '任务成员已更新。' + versionChanged
})
type DirectoryAccount = { id: string; displayName: string }
const memberEdit = ref<{
  task: TaskView; annotators: DirectoryAccount[]; adjudicators: DirectoryAccount[];
  annotatorIds: string[]; adjudicatorId: string
} | null>(null)
const editing = computed(() => !!memberEdit.value || writing.value)
useUnsavedChanges(computed(() => !!memberEdit.value))
const membersValid = computed(() => {
  const edit = memberEdit.value
  if (!edit?.adjudicatorId) return false
  const selected = new Set(edit.annotatorIds)
  return edit.task.kind === 'DEMO' ? selected.size >= 1 : selected.size >= 2 && !selected.has(edit.adjudicatorId)
})
let membershipOperation: { fingerprint: string; key: string } | undefined

async function editMembers(task: TaskView) {
  if (busy.value || loading.value || memberEdit.value || error.value) return
  busy.value = true
  try {
    const [annotators, adjudicators] = await Promise.all([
      api.get<DirectoryAccount[]>('/directory/users?role=ANNOTATOR'),
      api.get<DirectoryAccount[]>('/directory/users?role=ADJUDICATOR')
    ])
    memberEdit.value = { task, annotators, adjudicators,
      annotatorIds: task.members.filter(member => member.active && member.memberKind === 'ANNOTATOR')
        .map(member => member.userId),
      adjudicatorId: task.members.find(member => member.active && member.memberKind === 'ADJUDICATOR')?.userId ?? ''
    }
  } catch (e) {
    toastError(errorMessage(e))
  } finally {
    busy.value = false
  }
}

async function saveMembers() {
  if (busy.value) return
  const edit = memberEdit.value
  if (!edit || !membersValid.value) return
  const payload = { annotatorIds: edit.annotatorIds, adjudicatorId: edit.adjudicatorId }
  const fingerprint = JSON.stringify([edit.task.id, edit.task.revision, payload])
  if (membershipOperation?.fingerprint !== fingerprint) {
    membershipOperation = { fingerprint, key: crypto.randomUUID() }
  }
  busy.value = true
  try {
    await api.patch(`/tasks/${edit.task.id}/members`, payload, {
      ifMatch: edit.task.revision, idempotencyKey: membershipOperation.key
    })
    memberEdit.value = null
    membershipOperation = undefined
    await load(page.value, '任务成员已更新')
  } catch (e) {
    reportWriteError(e)
  } finally {
    busy.value = false
  }
}
let pendingPublication: { signature: string; key: string } | undefined

async function submitDemo(task: TaskView) {
  if (busy.value) return
  if (!task.demoPreparedId) {
    const promptMsg = !task.unifiedConfirmed
      ? '当前尚未完成统一切割与示范稿最终确认（后续确认统一切割时审核状态会重置为准备中）。确认仍要提前提交审核（进入审核中）？'
      : '当前尚未在裁定工作台完成「确认待审核示范稿」（最终确认）。提前进入「审核中」后，仍须由指定审核人先完成示范稿最终确认，方可「审核通过并发布」。确认继续提交审核？'
    if (!window.confirm(promptMsg)) return
  }
  busy.value = true
  try {
    await api.post(`/tasks/${task.id}/demo/submit`, {})
    await load(page.value, task.demoPreparedId ? '已提交指定审核人进行发布审核' : '已进入审核中状态，待审核人完成示范稿最终确认后可发布')
  } catch (e) {
    reportWriteError(e)
  } finally {
    busy.value = false
  }
}

async function reviewDemo(task: TaskView, approve: boolean) {
  if (busy.value) return
  if (loading.value || error.value || !task.canAdjudicate || task.kind !== 'DEMO' || task.demoState !== 'IN_REVIEW') return
  if (approve && !canPublishDemo(task)) {
    toastWarn('请先在裁定工作台核对并确认待审核示范稿。')
    return
  }
  const note = window.prompt(approve ? '审核通过说明（将记录审核依据）' : '退回收到的具体问题')
  if (note === null) return
  if (!note.trim()) {
    toastWarn(approve ? '发布前请填写审核说明' : '请填写退回原因')
    return
  }
  busy.value = true
  try {
    if (approve) {
      const signature = JSON.stringify([task.id, task.demoPreparedRevision, task.activeSegId, note.trim()])
      if (pendingPublication?.signature !== signature) pendingPublication = { signature, key: crypto.randomUUID() }
      await api.post(`/tasks/${task.id}/demo-publications`, {
        segVersionId: task.activeSegId, graphConfirmed: true, reviewNote: note.trim()
      }, { ifMatch: task.demoPreparedRevision!, idempotencyKey: pendingPublication.key })
      pendingPublication = undefined
    } else {
      await api.post(`/tasks/${task.id}/demo/review`, { approve, note: note.trim() })
    }
    await load(page.value, approve ? '示范任务已发布，可在 DEMO 示范学习中查看' : '已退回修改')
  } catch (e) {
    reportWriteError(e)
  } finally {
    busy.value = false
  }
}

function cancelEdit() {
  memberEdit.value = null
  if (blocked.value) {
    blocked.value = ''
    void load()
  }
}

function primaryLink(task: TaskView): string {
  if (task.myRole === 'VIEWER' && task.kind === 'DEMO') return '/demo'
  if (isTaskCompleted(task)) return `/tasks/${task.id}/result`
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

onMounted(() => load())
</script>

<template>
  <PageHeader
    title="我的任务"
    :breadcrumbs="[{ label: '首页', to: '/' }, { label: '我的任务' }]"
  >
    <template #actions>
      <router-link v-if="hasRole('CREATOR')" class="btn btn-primary sm" to="/documents">导入文书并创建任务</router-link>
      <button type="button" class="btn btn-ghost sm" :disabled="editing || loading" @click="load()">刷新</button>
    </template>
  </PageHeader>
  <p v-if="blocked" class="alert alert-warn" role="alert">{{ blocked }}</p>

  <div class="task-filter-bar">
    <div class="tabs" style="margin: 0" role="group" aria-label="任务性质筛选">
      <button type="button" class="tab" :disabled="editing" :aria-pressed="filter === 'ALL'" :class="{ on: filter === 'ALL' }" @click="selectKind('ALL')">
        全部
      </button>
      <button type="button" class="tab" :disabled="editing" :aria-pressed="filter === 'FORMAL'" :class="{ on: filter === 'FORMAL' }" @click="selectKind('FORMAL')">
        正式任务
      </button>
      <button type="button" class="tab" :disabled="editing" :aria-pressed="filter === 'DEMO'" :class="{ on: filter === 'DEMO' }" @click="selectKind('DEMO')">
        示范任务
      </button>
    </div>
    <div class="task-filter-controls">
      <label class="fld task-search-filter">
        <span class="sr-only">搜索任务或文书名称</span>
        <input
          v-model="searchKeyword"
          type="search"
          :disabled="editing"
          @input="scheduleSearch"
          placeholder="搜索任务或文书名称…"
          aria-label="搜索任务或文书名称"
        />
      </label>
      <label class="fld task-stage-filter">
        <span>任务阶段</span>
        <select v-model="stage" :disabled="editing" @change="resetPage">
          <option value="">全部阶段</option>
          <option value="SEGMENTATION">文本切割</option>
          <option value="ANNOTATION">标注</option>
          <option value="ADJUDICATION">裁定或审核</option>
          <option value="COMPLETED">已完成</option>
        </select>
      </label>
    </div>
  </div>

  <LoadError :error="error" :stale="loaded" :loading="loading" @retry="load()" />

  <div v-if="loading" class="empty">加载中…</div>
  <div v-else-if="(!error || loaded) && tasks.length === 0" class="empty">
    <p>{{ hasActiveFilter ? '当前筛选条件下没有匹配的任务。' : '暂无任务记录。' }}</p>
    <button v-if="hasActiveFilter" type="button" class="btn btn-ghost sm mt-sm" @click="clearFilters">重置筛选条件</button>
  </div>
  <div v-else-if="!error || loaded" class="task-ledger">
    <article v-for="task in tasks" :key="task.id" class="task-entry" :class="{ 'is-done': isTaskCompleted(task) }">
      <div class="task-entry-head">
        <div class="task-entry-title">
          <h2 class="task-name" :title="task.name">{{ task.name }}</h2>
          <div class="task-tags">
            <span :class="task.kind === 'DEMO' ? 'pill pill-demo' : 'pill pill-formal'">{{ taskKindLabel(task.kind) }}</span>
            <span v-if="task.demoState" class="task-meta-text">{{ demoReviewStageLabel(task) }}</span>
            <span v-if="task.answerPublic" class="task-meta-text">公开答案</span>
            <span v-if="task.pendingReviews > 0" class="pill pill-err">待专家复核 {{ task.pendingReviews }}</span>
          </div>
        </div>
        <router-link class="btn sm task-primary-action" :class="isActionablePrimary(task) ? 'btn-primary' : 'btn-ghost'" :to="primaryLink(task)">
          {{ isTaskCompleted(task) && task.myRole !== 'VIEWER' ? '查看成果' : task.myRole === 'ANNOTATOR' ? '进入标注工作台' : task.myRole === 'ADJUDICATOR' ? '进入裁定工作台' : task.myRole === 'VIEWER' && task.kind === 'DEMO' ? '前往示范学习' : '查看成果' }}
        </router-link>
      </div>

      <div class="task-workflow-wrap">
        <TaskWorkflowProgress :task="task" compact :show-summary="true" :hide-action-link="true" />
      </div>

      <div class="task-entry-meta">
        <span v-if="task.myRole !== 'VIEWER'" class="task-sub-count">独立提交 {{ task.submittedCount }} / {{ task.annotatorCount }} · 本人身份：{{ roleLabel(task.myRole) }}</span>

        <div class="row tight task-secondary-actions">
          <button v-if="task.myRole === 'MANAGER'" type="button" class="btn-mini" :disabled="!!memberEdit || busy || loading || !!error"
            @click="editMembers(task)">调整成员</button>
          <router-link v-if="task.canAnnotate && (task.myRole !== 'ANNOTATOR' || isTaskCompleted(task))" class="btn-mini" :to="`/tasks/${task.id}/workbench`">标注工作台</router-link>
          <router-link v-if="task.canAdjudicate && (task.myRole !== 'ADJUDICATOR' || isTaskCompleted(task))" class="btn-mini" :to="`/tasks/${task.id}/adjudication`">裁定工作台</router-link>
          <button
            v-if="task.kind === 'DEMO' && task.myRole === 'MANAGER' && (task.demoState === 'PREPARING' || task.demoState === 'REJECTED')"
            type="button"
            class="btn-mini"
            :class="{ 'btn-mini-warn': Boolean(task.demoPreparedId) }"
            :title="task.demoPreparedId ? '示范稿已最终确认，提交指定审核人执行发布审核' : '建议待审核人完成示范稿最终确认后再提交发布审核'"
            :disabled="!!memberEdit || busy || loading || !!error"
            @click="submitDemo(task)"
          >
            提交审核
          </button>
          <template v-if="task.kind === 'DEMO' && task.canAdjudicate && task.demoState === 'IN_REVIEW'">
            <button type="button" class="btn-mini btn-mini-ok" :disabled="!!memberEdit || busy || loading || !!error || !canPublishDemo(task)" @click="reviewDemo(task, true)">审核通过并发布</button>
            <span v-if="!canPublishDemo(task)" class="note">审核中：请先在裁定工作台完成「确认待审核示范稿」（最终确认）后再发布，或点击退回。</span>
            <span class="action-sep" aria-hidden="true"></span>
            <button type="button" class="btn-mini btn-mini-danger" :disabled="!!memberEdit || busy || loading || !!error" @click="reviewDemo(task, false)">退回</button>
          </template>
          <router-link v-if="!isTaskCompleted(task) && (task.myRole === 'ANNOTATOR' || task.myRole === 'ADJUDICATOR')" class="btn-mini" :to="`/tasks/${task.id}/result`">成果与导出</router-link>
        </div>
      </div>

      <form v-if="memberEdit && memberEdit.task.id === task.id" class="mt" @submit.prevent="saveMembers">
        <fieldset :disabled="writing">
          <legend>调整任务成员</legend>
          <label class="fld">独立标注员
            <select v-model="memberEdit.annotatorIds" multiple>
              <option v-for="user in memberEdit.annotators" :key="user.id" :value="user.id">{{ user.displayName }}</option>
            </select>
          </label>
          <label class="fld">指定裁定者
            <select v-model="memberEdit.adjudicatorId" required>
              <option value="" disabled>请选择裁定者</option>
              <option v-for="user in memberEdit.adjudicators" :key="user.id" :value="user.id">{{ user.displayName }}</option>
            </select>
          </label>
          <div class="row mt">
            <button type="submit" class="btn btn-primary sm" :disabled="busy || !membersValid">保存成员</button>
            <button type="button" class="btn sm" @click="cancelEdit">取消</button>
          </div>
        </fieldset>
      </form>

      <details v-if="task.myRole !== 'VIEWER'" class="task-details">
        <summary>文书信息与任务成员（{{ task.members.length }} 人）</summary>
        <p class="note mt-sm">{{ task.documentTitle }} · {{ docTypeLabel(task.documentType) }} · 指南 {{ task.guideVersionCode }} · 本人身份：{{ roleLabel(task.myRole) }}</p>
        <p class="note">裁判理由范围 {{ task.scopeStartCp }}–{{ task.scopeEndCp }}（码点）</p>
        <div class="table-wrap mt-sm">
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
  <nav v-if="loaded && total > 0" class="row mt" aria-label="任务分页">
    <span>共 {{ total }} 项 · 第 {{ page }} 页</span>
    <button type="button" class="btn-mini" :disabled="editing || loading || page === 1" @click="load(page - 1)">上一页</button>
    <button type="button" class="btn-mini" :disabled="editing || loading || page * pageSize >= total" @click="load(page + 1)">下一页</button>
  </nav>
</template>

<style scoped>
.task-filter-bar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px 14px;
  flex-wrap: wrap;
  margin-bottom: 14px;
}

.task-filter-controls {
  display: flex;
  align-items: center;
  gap: 10px 14px;
  flex-wrap: wrap;
}

.task-search-filter {
  margin-bottom: 0;
}

.task-search-filter input {
  margin-top: 0;
  width: 220px;
}

.sr-only {
  position: absolute;
  width: 1px;
  height: 1px;
  overflow: hidden;
  clip-path: inset(50%);
}

.task-stage-filter {
  display: inline-flex;
  flex-direction: row;
  align-items: center;
  gap: 8px;
  margin-bottom: 0;
  white-space: nowrap;
}

.task-stage-filter select {
  width: auto;
  min-width: 152px;
  margin-top: 0;
}

.task-workflow-wrap {
  margin-top: 10px;
}

.task-ledger {
  background: var(--surface);
  border: 1px solid var(--line);
  border-radius: var(--radius);
}

.task-entry {
  padding: 15px 20px;
  border-bottom: 1px solid var(--line);
  transition: background-color 0.14s ease;
}

.task-entry.is-done {
  background: #fcfbf8;
}

.task-entry:last-child {
  border-bottom: 0;
}

.task-entry-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 12px 16px;
  flex-wrap: wrap;
}

.task-entry-title {
  display: flex;
  align-items: baseline;
  gap: 6px 10px;
  flex-wrap: wrap;
  min-width: 0;
  flex: 1 1 320px;
}

.task-name {
  margin: 0;
  font-family: var(--font-serif);
  font-size: 18px;
  font-weight: 600;
  line-height: 1.4;
  color: var(--ink);
  overflow-wrap: anywhere;
}

.task-primary-action {
  flex: none;
}

.task-tags {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}

.task-meta-text {
  font-size: 14px;
  color: var(--ink-3);
}

.task-entry-meta {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  flex-wrap: wrap;
  margin-top: 10px;
}

.task-sub-count {
  font-size: 14px;
  color: var(--ink-3);
  font-variant-numeric: tabular-nums;
}

.task-details {
  margin-top: 10px;
  padding-top: 8px;
  border-top: 1px solid var(--line);
}

.task-entry form fieldset {
  border: 1px solid var(--line);
  border-radius: var(--radius-sm);
  padding: 14px 16px;
  background: var(--surface-2);
}

.task-entry form legend {
  font-weight: 600;
  font-size: 15px;
  padding: 0 6px;
  color: var(--ink);
}

.task-details summary {
  cursor: pointer;
  font-size: 14px;
  font-weight: 500;
  color: var(--ink-3);
  min-height: 26px;
}

.task-details summary:hover {
  color: var(--accent);
}

@media (max-width: 640px) {
  .task-entry {
    padding: 14px;
  }
  .task-filter-controls,
  .task-search-filter,
  .task-search-filter input,
  .task-stage-filter,
  .task-stage-filter select {
    width: 100%;
  }
}
</style>
