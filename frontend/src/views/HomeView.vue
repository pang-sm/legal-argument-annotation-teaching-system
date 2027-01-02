<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { api } from '@/api/client'
import type { ActivityView, PageView, RoleApplication, TaskView } from '@/api/types'
import { hasRole, session } from '@/stores/session'
import { toastOk } from '@/stores/toast'
import { reportReadError, reportWriteError } from '@/utils/writeFeedback'
import { retryKey } from '@/utils/retryKey'
import { accountRoleLabel } from '@/utils/presentation'
import { demoStateLabel, formatDate, roleLabel, taskKindLabel } from '@/utils/task'
import LoadError from '@/components/LoadError.vue'
import TaskWorkflowProgress from '@/components/TaskWorkflowProgress.vue'
import HomeHero from '@/components/home/HomeHero.vue'
import HomeIcon from '@/components/home/HomeIcon.vue'
import HomeFeed from '@/components/home/HomeFeed.vue'
import { taskEntryLink, taskTodo, type HomeItem } from '@/components/home/homeItems'

const tasks = ref<TaskView[]>([])
const applications = ref<RoleApplication[]>([])
const reviews = ref<RoleApplication[]>([])
const activities = ref<ActivityView[]>([])
const loading = ref(true)
const error = ref('')
const loaded = ref(false)
const applyRole = ref<'STUDENT' | 'ANNOTATOR'>('STUDENT')
const applyReason = ref('')
const applying = ref(false)
const applicationRequest = retryKey()
const taskAccess = computed(() => hasRole('CREATOR', 'ANNOTATOR', 'ADJUDICATOR'))
const activityAccess = computed(() => hasRole('TEACHER', 'STUDENT', 'ANNOTATOR'))
const pendingApplicationsCount = computed(() => applications.value.filter(a => a.state === 'PENDING').length)

const quickLinks = computed(() => {
  const links: { title: string; to: string; icon: string; hint: string }[] = []
  if (taskAccess.value) links.push({ title: '我的任务', to: '/tasks', icon: 'list', hint: '查看任务进度与成果' })
  if (hasRole('CREATOR')) links.push({ title: '创建任务', to: '/documents', icon: 'file', hint: '导入文书并创建任务' })
  if (activityAccess.value) links.push({ title: '教学活动', to: '/activities', icon: 'edu', hint: hasRole('TEACHER') ? '管理活动与标准答案' : '查看活动与独立试标' })
  if (hasRole('ADMIN')) links.push(
    { title: '用户与角色', to: '/admin/users', icon: 'users', hint: '处理角色申请与授权' },
    { title: '指南版本', to: '/admin/guides', icon: 'archive', hint: '管理指南版本' },
    { title: '一致性口径', to: '/admin/metrics', icon: 'check', hint: '核对切割一致率规则' }
  )
  links.push(
    { title: '示范学习', to: '/demo', icon: 'layers', hint: '研读已发布的示范' },
    { title: '标注指南', to: '/guide', icon: 'book', hint: '查阅切割、要素与关系规则' }
  )
  return links
})

const todo = computed<HomeItem[]>(() => {
  const items = tasks.value.slice(0, 8).map(taskTodo).filter((item): item is HomeItem => !!item)
  for (const app of reviews.value) {
    items.push({ id: 'review:' + app.id, tag: '待审批', title: (app.applicantName || '用户') + ' · 申请' + accountRoleLabel(app.requestedRole),
      action: '前往审批', detail: '核对申请理由和已有角色', to: '/admin/users', createdAt: app.createdAt })
  }
  return items
})
const primary = computed(() => {
  const first = todo.value[0]
  if (first) return first
  const link = quickLinks.value.find(entry => entry.to === '/documents') || quickLinks.value[0]
  return { to: link.to, action: link.title, id: link.to }
})
const summary = computed(() => {
  if (loading.value) return '正在同步工作区…'
  if (error.value) return loaded.value ? '同步失败，当前显示上次加载的内容。' : '工作区加载失败，请重试。'
  if (todo.value.length) return `你有 ${todo.value.length} 项待办。${todo.value[0].detail}。`
  if (!session.user?.roles.length) return pendingApplicationsCount.value ? '角色申请正在审批中。' : '当前为普通账号，可在下方申请学生或标注员角色。'
  if (activities.value.length) return '查看教学活动，研读示范与试标记录。'
  return '当前没有待处理事项。'
})

// 本机只保留标识符。名称和跳转必须从本次授权的结果重新解析。
const saved = ref<string[]>([])
const recentIds = ref<string[]>([])
const storageKey = computed(() => 'lawarg.home.v1.' + session.user?.userId)
function readIds(key: string): string[] {
  try {
    const value: unknown = JSON.parse(localStorage.getItem(key) || '[]')
    return Array.isArray(value) ? value.filter(x => typeof x === 'string') : []
  } catch { return [] }
}
function storeIds(key: string, ids: string[]) {
  try { localStorage.setItem(key, JSON.stringify(ids)) } catch { /* 存储不可用时仅在当前页保留。 */ }
}
function toggleSave(id: string) {
  saved.value = saved.value.includes(id) ? saved.value.filter(x => x !== id) : [id, ...saved.value]
  storeIds(storageKey.value + '.saved', saved.value)
}
function visit(id: string) {
  recentIds.value = [id, ...recentIds.value.filter(x => x !== id)].slice(0, 8)
  storeIds(storageKey.value + '.recent', recentIds.value)
}
const recent = computed(() => {
  const links = [
    ...quickLinks.value.map(x => ({ ...x, id: x.to })),
    ...todo.value,
    ...tasks.value.map(x => ({ id: 'entry:' + x.id, title: x.name, to: taskEntryLink(x) })),
    ...activities.value.map(x => ({ id: 'activity:' + x.id, title: x.name, to: '/activities/' + x.id }))
  ]
  return recentIds.value.flatMap(id => links.filter(link => link.id === id)).slice(0, 4)
})

let generation = 0
async function load(savedMessage = '') {
  const token = ++generation
  loading.value = true
  try {
    const [page, requests, teaching, pending] = await Promise.all([
      taskAccess.value ? api.get<PageView<TaskView>>('/tasks') : null,
      api.get<RoleApplication[]>('/role-applications/me'),
      activityAccess.value ? api.get<PageView<ActivityView>>('/activities') : null,
      hasRole('ADMIN') ? api.get<PageView<RoleApplication>>('/role-applications?state=PENDING&page=1&pageSize=20') : null
    ])
    if (token !== generation) return
    tasks.value = page?.items ?? []
    applications.value = requests
    activities.value = teaching?.items ?? []
    reviews.value = pending?.items ?? []
    loaded.value = true
    error.value = ''
    if (savedMessage) toastOk(savedMessage)
  } catch (e) {
    if (token === generation) error.value = reportReadError(e, savedMessage)
  } finally {
    if (token === generation) loading.value = false
  }
}
async function submitApplication() {
  if (applying.value || !session.user) return
  const token = generation
  applying.value = true
  try {
    const input = { requestedRole: applyRole.value, reason: applyReason.value }
    await api.post('/role-applications', input, { idempotencyKey: applicationRequest.forRequest(input) })
    if (token !== generation) return
    applicationRequest.clear()
    applyReason.value = ''
    await load('申请已提交，等待管理员审批')
  } catch (e) {
    if (token === generation) reportWriteError(e)
  } finally {
    applying.value = false
  }
}
const identity = computed(() => JSON.stringify([session.user?.userId, session.user?.roles]))
watch(identity, () => {
  generation++
  tasks.value = []
  reviews.value = []
  activities.value = []
  applications.value = []
  loaded.value = false
  error.value = ''
  applyReason.value = ''
  applyRole.value = 'STUDENT'
  applicationRequest.clear()
  saved.value = readIds(storageKey.value + '.saved')
  recentIds.value = readIds(storageKey.value + '.recent')
  if (session.user) void load()
}, { immediate: true })
onBeforeUnmount(() => { generation++ })
</script>

<template>
  <div v-if="session.user" class="work-home">
    <HomeHero :summary="summary" :action="primary.action" :to="primary.to" @visit="visit(primary.id)" />
    <div class="home-stack">
      <LoadError :error="error" :stale="loaded" :loading="loading" @retry="load()" />
      <div class="workspace-grid">
        <div class="work-column">
          <HomeFeed :key="identity" :items="todo" :saved="saved" :loading="loading" :failed="!!error && !loaded"
            @save="toggleSave" @visit="visit" />
          <section v-if="activityAccess && activities.length" class="activities">
            <h2>教学活动</h2>
            <router-link v-for="a in activities.slice(0, 4)" :key="a.id" :to="'/activities/' + a.id" class="activity"
              @click="visit('activity:' + a.id)">
              <strong>{{ a.name }}</strong>
              <small>{{ a.myRole === 'TEACHER' ? '我负责' : a.teacherName + ' 老师' }} · {{ a.state === 'CLOSED' ? '已归档' : '进行中' }} ↗</small>
            </router-link>
          </section>
        </div>
        <aside>
          <h2>快捷入口</h2>
          <div class="ribbons">
            <router-link v-for="entry in quickLinks.slice(0, 3)" :key="entry.to" :to="entry.to"
              :target="entry.to === '/guide' ? '_blank' : undefined" rel="noopener" @click="visit(entry.to)">
              <HomeIcon :name="entry.icon" /><span class="arrow">↗</span>
              <span>{{ entry.title }}<small>{{ entry.hint }}</small></span>
            </router-link>
          </div>
          <div v-if="quickLinks.length > 3" class="extra">
            <router-link v-for="entry in quickLinks.slice(3)" :key="entry.to" :to="entry.to"
              :target="entry.to === '/guide' ? '_blank' : undefined" rel="noopener" @click="visit(entry.to)">{{ entry.title }} ↗</router-link>
          </div>
          <h2>最近访问</h2>
          <p v-if="!recent.length" class="note">从首页打开的页面会显示在这里。</p>
          <router-link v-for="entry in recent" :key="entry.id" :to="entry.to" class="record" @click="visit(entry.id)">
            {{ entry.title }} <span>↗</span>
          </router-link>
        </aside>
      </div>
      <section v-if="hasRole('CREATOR', 'ANNOTATOR', 'ADJUDICATOR')" class="home-section">
        <div class="home-section-head">
          <h2>我的任务</h2>
          <span class="spacer"></span>
          <router-link @click="visit('/tasks')" class="section-more" to="/tasks">全部任务 →</router-link>
        </div>

        <div v-if="loading" class="home-quiet">正在加载任务…</div>
        <div v-else-if="error && !loaded" class="home-quiet">任务未能加载。</div>
        <p v-else-if="tasks.length === 0" class="home-empty">暂无任务。</p>
        <div v-else class="home-sheet">
          <div v-for="task in tasks.slice(0, 5)" :key="task.id" class="task-row">
            <div class="task-row-top">
              <router-link class="task-title-link" @click="visit('entry:' + task.id)" :to="taskEntryLink(task)">{{ task.name }}</router-link>
              <span :class="task.kind === 'DEMO' ? 'pill pill-demo' : 'pill pill-formal'">{{ taskKindLabel(task.kind) }}</span>
              <span v-if="task.demoState" class="note">{{ demoStateLabel(task.demoState) }}</span>
              <span class="spacer"></span>
              <span class="note">{{ roleLabel(task.myRole) }}</span>
            </div>
            <div class="task-row-bottom">
              <div class="task-row-workflow">
                <TaskWorkflowProgress :task="task" compact :show-summary="true" :hide-action-link="true" />
              </div>
              <router-link class="btn-mini" @click="visit('entry:' + task.id)" :to="taskEntryLink(task)">进入任务</router-link>
            </div>
          </div>
        </div>
      </section>

      <details id="home-application" :key="identity" class="role-request" :open="!session.user?.roles.length">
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
      <footer><span>收藏和最近访问仅保存在本机</span><router-link to="/welcome">系统介绍 ↗</router-link></footer>
    </div>
  </div>
</template>

<style scoped>
.home-stack {
  display: flex;
  flex-direction: column;
  gap: 28px;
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

.home-sheet {
  background: var(--surface);
  border: 1px solid var(--line);
  border-radius: var(--radius);
  padding: 6px 20px;
}

.task-row-top {
  display: flex;
  align-items: baseline;
  gap: 10px;
  flex-wrap: wrap;
}

.task-title-link {
  font-family: var(--font-serif);
  font-size: 18px;
  font-weight: 600;
  color: var(--ink);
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

.work-home {
  background:white; color:#182b27; min-height:calc(100vh - 70px);
  font:15px/1.6 'Microsoft YaHei',sans-serif;
}
.home-stack { width:87%; max-width:1700px; margin:auto; padding:18px 0 28px }
.workspace-grid { display:grid; grid-template-columns:minmax(0,1.86fr) minmax(305px,1fr); gap:4.6vw }
.work-column, aside { min-width:0 }
.work-home :deep(h2) { display:flex; gap:10px; align-items:center; margin:0; font:600 22px/1.45 SimSun,serif; letter-spacing:.08em; color:#182b27 }
aside h2::after, .activities h2::after { content:''; flex:1; height:1px; background:linear-gradient(90deg,#c4d0c9,transparent) }
.ribbons { display:flex; gap:8px; padding-top:10px; margin-bottom:28px }
.ribbons a {
  display:flex; flex:1; flex-direction:column; align-items:flex-start; justify-content:space-between;
  min-width:0; min-height:164px; padding:14px 11px 30px; gap:12px; position:relative;
  background:#194e42; color:white; font:600 16px SimSun,serif;
  clip-path:polygon(0 0,100% 0,100% 100%,50% calc(100% - 14px),0 100%);
  transition:transform .38s,flex .4s;
}
.ribbons a:nth-child(2) { background:#eaddc7; color:#503920; transform:translateY(9px) }
.ribbons a:nth-child(3) { background:#e7edea; color:#254538; transform:translateY(3px) }
.ribbons small { display:block; font:12px/1.5 'Microsoft YaHei',sans-serif; opacity:0; max-height:0; overflow:hidden; transition:opacity .25s,max-height .35s }
.ribbons .arrow { position:absolute; right:12px; top:13px; transition:translate .3s }
.ribbons a:is(:hover,:focus-visible) { flex:1.5; transform:translateY(-5px) }
.ribbons a:is(:hover,:focus-visible) small { opacity:1; max-height:60px; margin-top:7px }
.ribbons a:hover .arrow { translate:3px -3px }
.extra { margin:-7px 0 22px; display:flex; flex-wrap:wrap; gap:8px 18px; font-size:14px }
.record, .activity, footer { display:flex; align-items:center; justify-content:space-between; gap:12px; color:#28463c; padding:10px 0 }
.record { position:relative; padding-left:28px; transition:translate .3s }
.record:hover { translate:5px }
.record::before { content:''; position:absolute; left:5px; width:9px; height:9px; border:1px solid #966d3d; border-radius:50%; background:white }
h2 + .record::before { background:#174d42; border-color:#174d42 }
.record:not(:last-child)::after { content:''; position:absolute; left:9px; top:calc(50% + 5px); height:calc(100% - 10px); border-left:1px dashed #9daea7 }
.activities { margin-top:26px }
.activity { border-bottom:1px solid var(--line) }
.activity small { color:#586963; flex:none }
footer { border-top:1px solid var(--line); font-size:13px; color:#65746f }
@media(max-width:1350px) {
  .home-stack { width:91% }
  .workspace-grid { gap:3vw }
  .ribbons a { font-size:14px; padding-inline:9px }
}
@media(max-width:1050px) {
  .workspace-grid { grid-template-columns:minmax(0,1fr); gap:28px }
  .ribbons a { min-height:130px }
}
@media(prefers-reduced-motion:reduce) { .ribbons a, .ribbons small, .record { transition:none } }
</style>
