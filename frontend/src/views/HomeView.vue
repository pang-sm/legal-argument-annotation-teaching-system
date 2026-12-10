<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { api, errorMessage } from '@/api/client'
import type { RoleApplication, TaskView } from '@/api/types'
import PageHeader from '@/components/PageHeader.vue'
import LoadError from '@/components/LoadError.vue'
import { hasRole, session } from '@/stores/session'
import { accountRoleLabel } from '@/utils/presentation'
import { toastError, toastOk } from '@/stores/toast'
import { chipClass, demoStateLabel, formatDate, roleLabel, taskKindLabel, taskStages } from '@/utils/task'

const tasks = ref<TaskView[]>([])
const applications = ref<RoleApplication[]>([])
const loading = ref(true)
const error = ref('')
const loaded = ref(false)
const applyRole = ref<'STUDENT' | 'ANNOTATOR'>('STUDENT')
const applyReason = ref('')
const applying = ref(false)

const roleEntries = computed(() => {
  const entries: { title: string; desc: string; to: string }[] = []
  if (hasRole('CREATOR')) {
    entries.push({
      title: '文书导入与任务创建',
      desc: '导入裁判文书、确认理由范围、分配标注与裁定成员',
      to: '/documents'
    })
  }
  if (hasRole('ANNOTATOR')) {
    entries.push({
      title: '我的标注任务',
      desc: '按统一切割完成要素与关系标注并提交独立结果',
      to: '/tasks'
    })
  }
  if (hasRole('ADJUDICATOR')) {
    entries.push({
      title: '我的裁定任务',
      desc: '比较真实提交、统一切割、裁定分歧并最终确认',
      to: '/tasks'
    })
  }
  if (hasRole('TEACHER')) {
    entries.push({
      title: '教学活动管理',
      desc: '基于已发布示范建课、配置标准答案与查看试标汇总',
      to: '/activities'
    })
  } else if (hasRole('STUDENT', 'ANNOTATOR')) {
    entries.push({
      title: '我的教学活动',
      desc: '进入所属活动完成独立试标并核对分项反馈',
      to: '/activities'
    })
  }
  if (hasRole('ADMIN')) {
    entries.push({
      title: '用户与角色管理',
      desc: '审批角色申请、维护账号状态与权限授权',
      to: '/admin/users'
    })
  }
  entries.push({
    title: 'DEMO 示范学习',
    desc: '按切割、要素、关系、图示逐步研读已发布示范案例',
    to: '/demo'
  })
  entries.push({
    title: '标注指南',
    desc: '查阅 v1.2 修订版颗粒度、15 类标签与五种关系规范',
    to: '/guide'
  })
  return entries
})

const todo = computed(() => {
  const items: { label: string; to: string; tag: string; kind: 'formal' | 'demo' }[] = []
  for (const task of tasks.value.slice(0, 8)) {
    const mine = task.myRole
    const kind = task.kind === 'DEMO' ? 'demo' : 'formal'
    if (mine === 'ANNOTATOR' && !task.unifiedConfirmed) {
      items.push({ label: `${task.name}：编制并提交个人切割提案`, to: `/tasks/${task.id}/workbench`, tag: '待切割', kind })
    } else if (mine === 'ANNOTATOR' && !task.finalExists) {
      items.push({ label: `${task.name}：完成要素与关系标注并提交`, to: `/tasks/${task.id}/workbench`, tag: '待标注', kind })
    } else if (mine === 'ADJUDICATOR' && !task.unifiedConfirmed) {
      items.push({ label: `${task.name}：核对切割提案并确认统一切割`, to: `/tasks/${task.id}/adjudication`, tag: '待统一', kind })
    } else if (mine === 'ADJUDICATOR' && !task.finalExists) {
      items.push({
        label: `${task.name}：比较提交、裁定并最终确认`,
        to: `/tasks/${task.id}/adjudication`,
        tag: task.pendingReviews > 0 ? `待复核 ${task.pendingReviews}` : '待裁定',
        kind
      })
    }
  }
  return items
})

function taskEntryLink(task: TaskView): string {
  if (task.canAnnotate) return `/tasks/${task.id}/workbench`
  if (task.canAdjudicate) return `/tasks/${task.id}/adjudication`
  return `/tasks/${task.id}/result`
}

async function load() {
  loading.value = true
  try {
    const loadedTasks = hasRole('CREATOR', 'ANNOTATOR', 'ADJUDICATOR') ? await api.get<TaskView[]>('/tasks') : []
    const loadedApplications = await api.get<RoleApplication[]>('/role-applications/me')
    tasks.value = loadedTasks
    applications.value = loadedApplications
    loaded.value = true
    error.value = ''
  } catch (e) {
    error.value = errorMessage(e)
    toastError(error.value)
  } finally {
    loading.value = false
  }
}

async function submitApplication() {
  applying.value = true
  try {
    await api.post('/role-applications', { requestedRole: applyRole.value, reason: applyReason.value })
    toastOk('申请已提交，等待管理员审批')
    applyReason.value = ''
    await load()
  } catch (e) {
    toastError(errorMessage(e))
  } finally {
    applying.value = false
  }
}

onMounted(load)
</script>

<template>
  <PageHeader :title="`欢迎回来，${session.user?.displayName ?? ''}`">
    <template v-if="!session.user?.roles.length" #meta>
      <p class="note">当前为普通账号，可在右侧申请学生或标注员权限。</p>
    </template>
    <template v-if="hasRole('CREATOR')" #actions>
      <router-link class="btn btn-primary sm" to="/documents">导入文书并创建任务</router-link>
    </template>
  </PageHeader>

  <LoadError :error="error" :stale="loaded" :loading="loading" @retry="load" />

  <div class="home-layout">
    <!-- 主工作区：待处理队列、任务台账与常用入口 -->
    <div class="home-main">
      <section class="home-section">
        <div class="home-section-head">
          <h2>待处理事项</h2>
          <span v-if="!loading && todo.length" class="home-count">{{ todo.length }} 项</span>
        </div>

        <div v-if="loading" class="home-quiet">正在同步工作区…</div>
        <div v-else-if="error && !loaded" class="home-quiet">待处理事项未能加载。</div>
        <p v-else-if="todo.length === 0" class="home-empty">
          当前没有待处理的标注或裁定事项。
          <template v-if="hasRole('TEACHER', 'STUDENT') && !hasRole('ANNOTATOR', 'ADJUDICATOR')">
            可前往「教学活动」或「DEMO 示范学习」开展课程学习。
          </template>
        </p>
        <ul v-else class="stage-list home-todo-list">
          <li v-for="(item, index) in todo" :key="index">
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
        <p v-else-if="tasks.length === 0" class="home-empty">
          暂无任务。任务创建者可在「文书与任务」中导入文书并创建正式或示范任务。
        </p>
        <div v-else class="home-sheet">
          <div v-for="task in tasks.slice(0, 5)" :key="task.id" class="task-row">
            <div class="task-row-top">
              <router-link class="task-title-link" :to="taskEntryLink(task)">{{ task.name }}</router-link>
              <span :class="task.kind === 'DEMO' ? 'pill pill-demo' : 'pill pill-formal'">{{ taskKindLabel(task.kind) }}</span>
              <span v-if="task.demoState" class="note">{{ demoStateLabel(task.demoState) }}</span>
              <span class="spacer"></span>
              <span class="note">{{ roleLabel(task.myRole) }}</span>
            </div>
            <div class="task-row-bottom">
              <div class="stage-inline">
                <span v-for="stage in taskStages(task)" :key="stage.label" :class="chipClass(stage.state)">
                  {{ stage.label }}
                </span>
              </div>
              <router-link class="btn-mini" :to="taskEntryLink(task)">进入任务</router-link>
            </div>
          </div>
        </div>
      </section>

      <section class="home-section">
        <div class="home-section-head">
          <h2>业务入口</h2>
        </div>
        <div class="directory-grid">
          <router-link v-for="entry in roleEntries" :key="entry.to + entry.title" class="directory-item" :to="entry.to">
            <span class="directory-title">{{ entry.title }}</span>
            <span class="directory-desc">{{ entry.desc }}</span>
          </router-link>
        </div>
      </section>
    </div>

    <!-- 侧栏：角色自助申请与状态记录 -->
    <aside class="home-aside">
      <details class="role-request" :open="!hasRole('STUDENT') || !hasRole('ANNOTATOR')">
        <summary>角色自助申请</summary>
        <p class="note">
          普通用户可申请「学生」或「标注员」，经管理员批准后生效；审批前不会获得对应数据权限。
        </p>
        <div class="role-form">
          <label class="fld">
            申请角色
            <select v-model="applyRole">
              <option value="STUDENT">学生</option>
              <option value="ANNOTATOR">标注员</option>
            </select>
          </label>
          <input
            v-model="applyReason"
            class="fld"
            placeholder="申请理由（可选）"
            aria-label="申请理由"
          />
          <button type="button" class="btn btn-primary sm" :disabled="applying" @click="submitApplication">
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
    </aside>
  </div>
</template>

<style scoped>
.home-main {
  display: flex;
  flex-direction: column;
  gap: 32px;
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
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  flex-wrap: wrap;
  margin-top: 10px;
}

.stage-inline {
  display: flex;
  align-items: center;
  gap: 4px;
  flex-wrap: wrap;
}

.directory-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  column-gap: 24px;
  border-top: 1px solid var(--line);
}

.directory-item {
  display: flex;
  flex-direction: column;
  gap: 4px;
  padding: 16px 18px 16px 4px;
  border-bottom: 1px solid var(--line);
  color: var(--ink);
  transition: background-color 0.14s ease, padding-left 0.14s ease;
}

.directory-item:hover {
  background: var(--surface);
  padding-left: 12px;
}

.directory-title {
  font-size: 16px;
  font-weight: 600;
  color: var(--ink);
}

.directory-item:hover .directory-title {
  color: var(--accent);
}

.directory-desc {
  font-size: 14px;
  line-height: 1.6;
  color: var(--ink-3);
}

.role-request {
  background: var(--surface);
  border: 1px solid var(--line);
  border-radius: var(--radius);
  padding: 18px 20px;
}

.role-request summary {
  cursor: pointer;
  font-size: 16px;
  font-weight: 600;
  color: var(--ink);
  min-height: 28px;
}

.role-request[open] summary {
  margin-bottom: 12px;
  padding-bottom: 10px;
  border-bottom: 1px solid var(--line);
}

.role-form {
  margin-top: 14px;
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.role-form .fld {
  margin-bottom: 0;
}

.role-history {
  margin-top: 18px;
  padding-top: 14px;
  border-top: 1px solid var(--line);
}

@media (max-width: 720px) {
  .directory-grid {
    grid-template-columns: 1fr;
  }
}
</style>
