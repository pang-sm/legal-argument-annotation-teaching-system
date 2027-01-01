<script setup lang="ts">
import { reportReadError, reportWriteError } from '@/utils/writeFeedback'
import { computed, nextTick, onMounted, ref } from 'vue'
import { api, errorMessage } from '@/api/client'
import type { TaskView } from '@/api/types'
import HomeHero from '@/components/home/HomeHero.vue'
import TaskTimeline from '@/components/TaskTimeline.vue'
import LoadError from '@/components/LoadError.vue'
import { canPublishDemo } from '@/utils/taskWorkflow'
import TaskWorkflowProgress from '@/components/TaskWorkflowProgress.vue'
import { hasRole } from '@/stores/session'
import { toastError, toastOk, toastWarn } from '@/stores/toast'
import { demoStateLabel, roleLabel } from '@/utils/task'
import { isWriteUncertain } from '@/utils/writeOutcome'

const tasks = ref<TaskView[]>([])
const loading = ref(true)
const error = ref('')
const loaded = ref(false)
const filter = ref<'ALL' | 'FORMAL' | 'DEMO'>('ALL')

const kinds = [
  { value: 'ALL', label: '全部任务' },
  { value: 'FORMAL', label: '正式任务' },
  { value: 'DEMO', label: '示范任务' }
] as const

function openInfo(event: Event) {
  const trigger = event.currentTarget as HTMLButtonElement
  trigger.closest('article')?.querySelector('dialog')?.showModal()
}

function dismissInfo(event: MouseEvent) {
  const dialog = event.currentTarget as HTMLDialogElement
  const rect = dialog.getBoundingClientRect()
  const { clientX, clientY } = event
  if (clientX < rect.left || clientX > rect.right || clientY < rect.top || clientY > rect.bottom) dialog.close()
}

const stage = ref('')
const page = ref(1)
const pageSize = 20
const total = ref(0)
let requestNumber = 0
const queryText = ref('')
const sort = ref('desc')
const visibleTasks = computed(() => {
  const q = queryText.value.trim().toLowerCase()
  const selected = tasks.value.filter(t => [t.name, t.documentTitle, t.id].join(' ').toLowerCase().includes(q))
  return selected.sort((a, b) => {
    if (sort.value === 'name') return a.name.localeCompare(b.name, 'zh-CN')
    if (!a.createdAt || !b.createdAt) return 0
    const diff = a.createdAt.localeCompare(b.createdAt) || a.id.localeCompare(b.id)
    return sort.value === 'asc' ? diff : -diff
  })
})
const allowed = computed(() => hasRole('CREATOR', 'ANNOTATOR', 'ADJUDICATOR'))
const summary = computed(() => {
  if (!allowed.value) return '当前身份没有任务列表权限。'
  if ((['CREATOR', 'ANNOTATOR', 'ADJUDICATOR'] as const).filter(role => hasRole(role)).length > 1)
    return '按每项任务的实际分工管理成员、标注或裁定。'
  if (hasRole('CREATOR')) return '管理任务成员，跟进提交与成果。'
  return hasRole('ADJUDICATOR') ? '核对切割、裁定分歧并审核示范稿。' : '跟进个人切割提案与独立标注。'
})

function clearFilters() {
  queryText.value = ''
  sort.value = 'desc'
  stage.value = ''
  selectKind('ALL')
}

const modal = ref<HTMLDialogElement>()
const selectedTask = ref<TaskView>()
const decision = ref<'approve' | 'reject' | 'submit'>()
const note = ref('')
const writeError = ref('')

function showWriteError(e: unknown) {
  writeError.value = (isWriteUncertain(e) ? '写入结果待确认，请核对后再重试。' : '') + errorMessage(e)
  reportWriteError(e)
}

function showDialog(task: TaskView, action?: typeof decision.value) {
  selectedTask.value = task
  decision.value = action
  note.value = ''
  writeError.value = ''
  void nextTick(() => modal.value?.showModal())
}

function closeDialog() {
  modal.value?.close()
  memberEdit.value = null
  selectedTask.value = undefined
  decision.value = undefined
}

async function load(targetPage = page.value, saved = '') {
  if (!allowed.value) return
  const request = ++requestNumber
  const query = new URLSearchParams({ page: String(targetPage), pageSize: String(pageSize) })
  if (filter.value !== 'ALL') query.set('kind', filter.value)
  if (stage.value) query.set('stage', stage.value)
  loading.value = true
  try {
    const result = await api.get<{ items: TaskView[]; page: number; total: number }>(`/tasks?${query}`)
    if (request !== requestNumber) return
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

const busy = ref(false)
type DirectoryAccount = { id: string; displayName: string }
const memberEdit = ref<{
  task: TaskView; annotators: DirectoryAccount[]; adjudicators: DirectoryAccount[];
  annotatorIds: string[]; adjudicatorId: string
} | null>(null)
let membershipOperation: { fingerprint: string; key: string } | undefined

async function editMembers(task: TaskView) {
  busy.value = true
  try {
    const [annotators, adjudicators] = await Promise.all([
      api.get<DirectoryAccount[]>('/directory/users?role=ANNOTATOR'),
      api.get<DirectoryAccount[]>('/directory/users?role=ADJUDICATOR')
    ])
    showDialog(task)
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
  if (!edit || !edit.adjudicatorId) return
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
    closeDialog()
    membershipOperation = undefined
    await load(page.value, '任务成员已更新')
  } catch (e) {
    showWriteError(e)
  } finally {
    busy.value = false
  }
}
let pendingPublication: { signature: string; key: string } | undefined

async function submitDemo(task: TaskView) {
  if (busy.value) return
  busy.value = true
  try {
    await api.post(`/tasks/${task.id}/demo/submit`, {})
    closeDialog()
    await load(page.value, '已提交指定审核人审核')
  } catch (e) {
    showWriteError(e)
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
  const reviewNote = note.value.trim()
  if (!reviewNote) {
    toastWarn(approve ? '发布前请填写审核说明' : '请填写退回原因')
    return
  }
  busy.value = true
  try {
    if (approve) {
      const signature = JSON.stringify([task.id, task.demoPreparedRevision, task.activeSegId, reviewNote])
      if (pendingPublication?.signature !== signature) pendingPublication = { signature, key: crypto.randomUUID() }
      await api.post(`/tasks/${task.id}/demo-publications`, {
        segVersionId: task.activeSegId, graphConfirmed: true, reviewNote
      }, { ifMatch: task.demoPreparedRevision!, idempotencyKey: pendingPublication.key })
      pendingPublication = undefined
    } else {
      await api.post(`/tasks/${task.id}/demo/review`, { approve, note: reviewNote })
    }
    closeDialog()
    await load(page.value, approve ? '示范任务已发布，可在 DEMO 示范学习中查看' : '已退回修改')
  } catch (e) {
    showWriteError(e)
  } finally {
    busy.value = false
  }
}

function primaryLink(task: TaskView): string {
  if (task.myRole === 'VIEWER' && task.kind === 'DEMO') return '/demo'
  if (task.myRole === 'ADJUDICATOR' && task.canAdjudicate) return `/tasks/${task.id}/adjudication`
  if (task.myRole === 'ANNOTATOR' && task.canAnnotate) return `/tasks/${task.id}/workbench`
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

function confirmDecision() {
  const task = selectedTask.value
  if (!task || !decision.value || loading.value || error.value || busy.value) return
  if (decision.value === 'submit') void submitDemo(task)
  else void reviewDemo(task, decision.value === 'approve')
}

onMounted(() => load())
</script>

<template>
  <div class="task-page">
    <HomeHero task-list :summary="summary" :action="hasRole('CREATOR') ? '导入文书并创建任务' : undefined"
      :to="hasRole('CREATOR') ? '/documents' : undefined" />
    <div v-if="!allowed" class="empty"><router-link to="/">返回工作首页</router-link></div>
    <section v-else class="task-ledger" aria-label="我的任务">
      <div class="toolbar">
        <div class="kinds" role="group" aria-label="任务性质筛选">
          <button v-for="kind in kinds" :key="kind.value" :aria-pressed="filter === kind.value"
            :disabled="busy" @click="selectKind(kind.value)">{{ kind.label }}</button>
        </div>
        <div class="controls">
          <input v-model="queryText" type="search" placeholder="在本页查找任务" aria-label="在本页查找任务" />
          <select v-model="stage" aria-label="任务阶段" :disabled="busy" @change="resetPage">
            <option value="">全部阶段</option>
            <option value="SEGMENTATION">文本切割</option>
            <option value="ANNOTATION">标注</option>
            <option value="ADJUDICATION">裁定或审核</option>
            <option value="COMPLETED">已完成</option>
          </select>
          <select v-model="sort" aria-label="本页排序">
            <option value="desc">本页 · 最新创建</option>
            <option value="asc">本页 · 最早创建</option>
            <option value="name">本页 · 名称排序</option>
          </select>
          <button :disabled="loading || busy" @click="load()">↻ 刷新</button>
        </div>
      </div>

      <LoadError :error="error" :stale="loaded" :loading="loading" @retry="load()" />
      <div v-if="loading" class="empty" role="status">加载中…</div>
      <template v-else-if="loaded">
        <p class="count" aria-live="polite">共 {{ total }} 项　/　本页 {{ visibleTasks.length }} 项{{ queryText.trim() ? '匹配' : '' }}</p>
        <div v-if="!visibleTasks.length" class="empty">
          {{ queryText.trim() ? '本页没有匹配的任务。' : '暂无符合条件的任务。' }}
          <button @click="clearFilters">清除筛选 ↗</button>
        </div>
        <article v-for="(task, index) in visibleTasks" :key="task.id" class="task-entry">
          <span class="serial">{{ String((page - 1) * pageSize + index + 1).padStart(2, '0') }}</span>
          <div class="description">
            <div class="meta">
              <span class="tag" :class="{ demo: task.kind === 'DEMO' }">{{ task.kind === 'DEMO' ? '示范' : '正式' }}</span>
              <span v-if="task.demoState">{{ demoStateLabel(task.demoState) }}</span>
              <span v-if="task.answerPublic">公开答案</span>
              <span v-if="task.pendingReviews > 0 && task.myRole !== 'VIEWER'" class="warn">待专家复核 {{ task.pendingReviews }}</span>
              <time v-if="task.createdAt" :datetime="task.createdAt">创建于 {{ new Date(task.createdAt).toLocaleDateString('zh-CN') }}</time>
            </div>
            <h2><button @click="openInfo($event)">{{ task.name }}</button></h2>
            <button class="more" @click="openInfo($event)">
              {{ roleLabel(task.myRole) }}　/　{{ task.myRole === 'VIEWER' ? '文书信息' : '文书与成员 ' + task.members.length + ' 人' }}　＋
            </button>
          </div>
          <TaskTimeline :task="task" />
          <div class="ops">
            <router-link class="main-action" :to="primaryLink(task)">
              {{ task.myRole === 'VIEWER' && task.kind === 'DEMO' ? '前往示范学习'
                : task.myRole === 'ANNOTATOR' && task.canAnnotate ? '进入标注工作台'
                : task.myRole === 'ADJUDICATOR' && task.canAdjudicate ? '进入裁定工作台' : '查看成果' }}
            </router-link>
            <button v-if="task.myRole === 'MANAGER'" type="button" class="btn-mini" :disabled="busy || loading || !!error"
              @click="editMembers(task)">调整成员</button>
            <router-link v-if="task.canAnnotate && task.myRole !== 'ANNOTATOR'" class="btn-mini" :to="`/tasks/${task.id}/workbench`">标注工作台</router-link>
            <router-link v-if="task.canAdjudicate && task.myRole !== 'ADJUDICATOR'" class="btn-mini" :to="`/tasks/${task.id}/adjudication`">裁定工作台</router-link>
            <button
              v-if="task.kind === 'DEMO' && task.myRole === 'MANAGER' && (task.demoState === 'PREPARING' || task.demoState === 'REJECTED')"
              type="button"
              class="btn-mini btn-mini-warn"
              :disabled="busy || loading || !!error"
              @click="showDialog(task, 'submit')"
            >
              提交审核
            </button>
            <template v-if="task.kind === 'DEMO' && task.canAdjudicate && task.demoState === 'IN_REVIEW'">
              <button type="button" class="btn-mini btn-mini-ok" :disabled="busy || loading || !!error || !canPublishDemo(task)" @click="showDialog(task, 'approve')">审核通过并发布</button>
              <span v-if="!canPublishDemo(task)" class="note">请先在裁定工作台确认待审核示范稿。</span>
              <button type="button" class="btn-mini btn-mini-danger" :disabled="busy || loading || !!error" @click="showDialog(task, 'reject')">退回</button>
            </template>
            <router-link v-if="(task.myRole === 'ANNOTATOR' && task.canAnnotate) || (task.myRole === 'ADJUDICATOR' && task.canAdjudicate)" class="btn-mini" :to="`/tasks/${task.id}/result`">成果与导出</router-link>
          </div>
          <dialog aria-label="任务详情" @click.self="dismissInfo">
            <form method="dialog"><button class="close" aria-label="关闭">×</button></form>
            <h3>{{ task.name }}</h3>
            <TaskWorkflowProgress v-if="task.myRole !== 'VIEWER'" :task="task" hide-action-link />
            <p v-else>已发布示范 · 仅查看</p>
            <details open class="task-details">
              <summary>文书信息<span v-if="task.myRole !== 'VIEWER'">与任务成员（{{ task.members.length }} 人）</span></summary>
              <p class="note mt-sm">{{ task.documentTitle }} · {{ docTypeLabel(task.documentType) }} · 指南 {{ task.guideVersionCode }} · 本人身份：{{ roleLabel(task.myRole) }}</p>
              <p class="note">裁判理由范围 {{ task.scopeStartCp }}–{{ task.scopeEndCp }}（码点）</p>
              <div v-if="task.myRole !== 'VIEWER'" class="table-wrap mt-sm">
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
          </dialog>
        </article>
        <nav v-if="total" aria-label="任务分页">
          <button :disabled="busy || page === 1" @click="load(page - 1)">← 上一页</button>
          <span>第 {{ page }} / {{ Math.ceil(total / pageSize) }} 页</span>
          <button :disabled="busy || page * pageSize >= total" @click="load(page + 1)">下一页 →</button>
        </nav>
      </template>
    </section>
    <dialog ref="modal" :aria-label="memberEdit ? '调整成员' : '示范审核'" @cancel.prevent="!busy && closeDialog()">
      <button class="close" :disabled="busy" aria-label="关闭" @click="closeDialog">×</button>
      <h3>{{ selectedTask?.name }}</h3>
      <p v-if="writeError" class="warn" role="alert">{{ writeError }}</p>
      <form v-if="memberEdit" class="mt" @submit.prevent="saveMembers">
        <fieldset :disabled="busy">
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
            <button type="submit" class="btn btn-primary sm">保存成员</button>
            <button type="button" class="btn sm" @click="closeDialog()">取消</button>
          </div>
        </fieldset>
      </form>
      <form v-else-if="decision" @submit.prevent="confirmDecision">
        <p v-if="decision === 'submit'">确认将这份示范稿提交给指定审核人？</p>
        <label v-else class="fld">{{ decision === 'approve' ? '审核通过说明（将记录审核依据）' : '退回原因' }}
          <textarea v-model="note" required rows="4" :disabled="busy"></textarea>
        </label>
        <div class="row mt">
          <button type="submit" class="btn btn-primary sm" :disabled="busy || (decision !== 'submit' && !note.trim())">
            {{ decision === 'submit' ? '确认提交审核' : decision === 'approve' ? '确认发布' : '确认退回' }}
          </button>
          <button type="button" class="btn sm" :disabled="busy" @click="closeDialog">取消</button>
        </div>
      </form>
    </dialog>
  </div>
</template>

<style scoped>
.task-page { background:white; min-height:calc(100vh - 70px); color:#203831; font:14px/1.65 'Microsoft YaHei',sans-serif }
.task-ledger { margin:auto; width:88%; max-width:1620px; padding-bottom:60px }
.toolbar, .kinds, .controls, .meta, .ops, nav { display:flex; align-items:center; flex-wrap:wrap }
.toolbar { justify-content:space-between; gap:12px; border-bottom:1px solid #c3d2c9; padding:12px 0 }
.kinds { gap:24px }
button:not(.btn), .ops a { font:inherit; border:0; background:none; color:inherit; padding:0; cursor:pointer }
button:disabled { opacity:.45; cursor:default }
button:not(:disabled):hover, .ops a:hover { color:#9a582f }
.kinds button { font-size:15px; padding:7px 0; border-bottom:2px solid transparent }
.kinds [aria-pressed=true] { color:#174f43; border-color:currentColor; font-weight:600 }
.controls { gap:12px }
.controls select, .controls button, nav button, .controls input { font-size:13px; color:#204639; border:1px solid #cad9d0; border-radius:24px; background:white; padding:7px 13px; width:auto }
.controls input { border:0; border-bottom:1px solid #dadfd8; border-radius:0; width:155px }
.controls select { padding-right:8px }
.count { margin:18px 0 6px; color:#586c63 }
.task-entry { display:grid; grid-template-columns:6% 37% 31% 26%; min-height:137px; padding:19px 12px; align-items:center; border-bottom:1px solid #d9dfd6; position:relative }
.task-entry:hover, .task-entry:focus-within { background:linear-gradient(90deg,#f9f5eb,white 79%) }
.task-entry::before { content:''; position:absolute; left:0; top:18%; width:2px; height:64%; background:#9a754d; transform:scaleY(0) }
.task-entry:hover::before, .task-entry:focus-within::before { transform:scaleY(1) }
@media(prefers-reduced-motion:no-preference) {
  .task-entry::before, h2 button { transition:transform .3s }
  h2 button:hover { transform:translateX(4px) }
}
.serial { font:italic 30px Georgia,serif; color:#ae7240; padding-left:9px }
.description { min-width:0; padding-right:16px }
.meta { gap:5px 10px; font-size:12px; color:#435951 }
.tag { padding:1px 9px; border-radius:4px; background:#e8f1eb; color:#175345 }
.demo { color:#8b502b; background:#faf1e6 }
.warn { color:#a3452a }
h2 { font:600 19px/1.5 SimSun,serif; margin:5px 0; color:#1f302c }
h2 button { text-align:left; overflow-wrap:anywhere; max-width:100% }
.description .more { color:#476257; font-size:13px }
.ops { justify-content:flex-end; gap:10px 14px; padding-left:16px; font-size:13px }
.ops .btn-mini { border-bottom:1px solid #d2ded5; border-radius:0; white-space:normal }
.ops .main-action { border-radius:28px; background:#174d42; color:white; padding:8px 15px; transition:transform .25s }
.ops .main-action::after { content:' ↗' }
.ops .main-action:hover { color:white; background:#226356; transform:translateY(-2px) }
.ops .btn-mini-danger { color:#a33e28 }
nav { justify-content:center; gap:24px; margin:30px auto }
dialog { padding:30px; width:min(730px,94vw); max-height:85vh; border:1px solid #ced8cf; border-radius:16px; color:#203831; box-shadow:0 25px 80px #14392b26; background:white }
dialog::backdrop { background:#122f2945; backdrop-filter:blur(4px) }
dialog .close { float:right; font-size:25px; line-height:1; padding:0 5px }
dialog h3 { margin:0 32px 18px 0; font:600 22px/1.5 SimSun,serif; overflow-wrap:anywhere }
dialog details, dialog .fld { margin-top:18px }
summary { cursor:pointer; color:#174d42; font-weight:600 }
fieldset { border:1px solid #d4ded8; padding:16px }
dialog select[multiple] { height:auto; min-height:120px }
@media(max-width:1180px) {
  .task-ledger { width:92% }
  .task-entry { grid-template-columns:6% 34% 33% 27% }
  .serial { padding:0; font-size:24px }
}
@media(max-width:980px) {
  .task-entry { grid-template-columns:42px 1fr 42% }
  .ops { grid-column:2/-1; padding:14px 0 0; justify-content:flex-start }
}
@media(max-width:700px) {
  .task-ledger { width:90% }
  .task-entry { grid-template-columns:38px minmax(0,1fr); padding:18px 0; row-gap:15px }
  .timeline, .ops { grid-column:1/-1; padding:0 }
  .controls { gap:8px }
  .controls input { width:100% }
  .controls select, .controls button { padding:6px 7px; font-size:12px }
  .description { padding:0 }
  dialog { padding:18px }
  nav { gap:10px }
}
@media(prefers-reduced-motion:reduce) { .ops .main-action:hover { transform:none } }
</style>
