<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { api, errorMessage } from '@/api/client'
import type { RoleApplication, TaskView } from '@/api/types'
import PageHeader from '@/components/PageHeader.vue'
import LoadError from '@/components/LoadError.vue'
import { hasRole, session } from '@/stores/session'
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
  const entries: { title: string; desc: string; to: string; badge: string }[] = []
  if (hasRole('CREATOR')) {
    entries.push({
      title: '文书导入与任务创建',
      desc: '导入裁判文书、确认裁判理由范围、分配双人标注员与指定裁定者',
      to: '/documents',
      badge: '创'
    })
  }
  if (hasRole('ANNOTATOR')) {
    entries.push({
      title: '我的标注任务',
      desc: '按统一切割完成要素与关系标注，并提交本人独立结果',
      to: '/tasks',
      badge: '标'
    })
  }
  if (hasRole('ADJUDICATOR')) {
    entries.push({
      title: '我的裁定任务',
      desc: '比较真实独立提交、确认统一切割、裁定并最终确认论证结构',
      to: '/tasks',
      badge: '裁'
    })
  }
  if (hasRole('TEACHER')) {
    entries.push({
      title: '教学活动管理',
      desc: '基于已发布示范建课、配置标准题目、查看学生试标汇总',
      to: '/activities',
      badge: '教'
    })
  } else if (hasRole('STUDENT', 'ANNOTATOR')) {
    entries.push({
      title: '我的教学活动',
      desc: '进入本人所属活动，完成独立试标并查看分项反馈',
      to: '/activities',
      badge: '学'
    })
  }
  if (hasRole('ADMIN')) {
    entries.push({
      title: '用户与角色管理',
      desc: '审批角色申请、管理账号状态与角色授权',
      to: '/admin/users',
      badge: '管'
    })
  }
  entries.push({
    title: 'DEMO 示范学习',
    desc: '按原文、切割、类型、关系、图示逐步学习已审核发布的示范案例',
    to: '/demo',
    badge: '示'
  })
  entries.push({
    title: '标注指南',
    desc: '查阅 v1.2 修订版指南：颗粒度、命题类型、五种关系与图示规范',
    to: '/guide',
    badge: '指'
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
  <PageHeader :title="`欢迎，${session.user?.displayName ?? ''}`">
    <template #meta>
      <p class="row tight" style="margin-top: 4px">
        <span class="note">账号 <code class="mono">{{ session.user?.loginName }}</code></span>
        <span class="note">·</span>
        <span v-if="!session.user?.roles.length" class="note">暂无业务角色（可在右侧申请学生或标注员）</span>
        <span v-for="role in session.user?.roles" :key="role" class="pill pill-role">{{ role }}</span>
      </p>
    </template>
    <template #actions>
      <router-link v-if="hasRole('CREATOR')" class="btn btn-primary sm" to="/documents">导入文书并创建任务</router-link>
      <router-link v-if="hasRole('TEACHER', 'STUDENT', 'ANNOTATOR')" class="btn btn-ghost sm" to="/activities">教学活动</router-link>
      <router-link class="btn btn-ghost sm" to="/guide">查阅指南</router-link>
    </template>
  </PageHeader>

  <LoadError :error="error" :stale="loaded" :loading="loading" @retry="load" />

  <div class="home-layout">
    <!-- 主栏：待处理事项与我的任务 -->
    <div>
      <section class="card">
        <div class="card-head">
          <h2>待处理事项</h2>
          <span class="spacer"></span>
          <span class="note">依据当前账号权限与真实任务状态生成</span>
        </div>
        <div v-if="loading" class="empty">加载中…</div>
        <div v-else-if="error && !loaded" class="note">待处理事项未能加载。</div>
        <div v-else-if="todo.length === 0" class="empty">
          当前没有待处理的标注或裁定事项。
          <template v-if="hasRole('TEACHER', 'STUDENT') && !hasRole('ANNOTATOR', 'ADJUDICATOR')">
            可前往「教学活动」或「DEMO 示范学习」开展课程学习。
          </template>
        </div>
        <ul v-else class="stage-list">
          <li v-for="(item, index) in todo" :key="index">
            <span class="dot" aria-hidden="true"></span>
            <span :class="item.kind === 'demo' ? 'pill pill-demo' : 'pill pill-formal'">{{ item.tag }}</span>
            <router-link :to="item.to" style="flex: 1; font-weight: 500">{{ item.label }}</router-link>
            <router-link class="btn-mini" :to="item.to">前往处理</router-link>
          </li>
        </ul>
      </section>

      <section v-if="hasRole('CREATOR', 'ANNOTATOR', 'ADJUDICATOR')" class="card">
        <div class="card-head">
          <h2>我的任务</h2>
          <span class="spacer"></span>
          <span class="note">仅显示本人创建或被分配的任务</span>
          <router-link class="btn btn-ghost sm" to="/tasks">查看全部</router-link>
        </div>
        <div v-if="loading" class="empty">加载中…</div>
        <div v-else-if="error && !loaded" class="note">任务未能加载。</div>
        <div v-else-if="tasks.length === 0" class="empty">
          暂无任务。任务创建者可在「文书与任务」中导入文书并创建正式任务或示范任务。
        </div>
        <div v-else>
          <div v-for="task in tasks.slice(0, 5)" :key="task.id" class="task-row">
            <div class="row">
              <b style="font-size: 14.5px">{{ task.name }}</b>
              <span :class="task.kind === 'DEMO' ? 'pill pill-demo' : 'pill pill-formal'">{{ taskKindLabel(task.kind) }}</span>
              <span v-if="task.demoState" class="pill pill-off">{{ demoStateLabel(task.demoState) }}</span>
              <span class="spacer"></span>
              <span class="note">身份：{{ roleLabel(task.myRole) }}</span>
            </div>
            <div class="row tight mt-sm">
              <span v-for="stage in taskStages(task)" :key="stage.label" :class="chipClass(stage.state)">
                {{ stage.label }}
              </span>
              <span class="spacer"></span>
              <router-link class="btn-mini" :to="taskEntryLink(task)">进入任务</router-link>
            </div>
          </div>
        </div>
      </section>

      <section class="section-block">
        <div class="section-title-bar">
          <h3>业务入口</h3>
          <span class="note">仅展示当前角色可进入的功能模块</span>
        </div>
        <div class="entry-grid">
          <router-link v-for="entry in roleEntries" :key="entry.to + entry.title" class="entry" :to="entry.to">
            <span class="entry-badge" aria-hidden="true">{{ entry.badge }}</span>
            <b>{{ entry.title }}</b>
            <em>{{ entry.desc }}</em>
          </router-link>
        </div>
      </section>
    </div>

    <!-- 侧栏：角色申请与权限说明 -->
    <aside>
      <section class="card">
        <div class="card-head">
          <h2>角色自助申请</h2>
        </div>
        <p class="note">
          普通用户可申请「学生」或「标注员」，经系统管理员批准后生效；审批前不会获得对应数据权限。
        </p>
        <div class="row mt-sm">
          <label class="fld inline">
            申请角色
            <select v-model="applyRole">
              <option value="STUDENT">学生</option>
              <option value="ANNOTATOR">标注员</option>
            </select>
          </label>
          <button type="button" class="btn btn-primary sm" :disabled="applying" @click="submitApplication">
            提交申请
          </button>
        </div>
        <input
          v-model="applyReason"
          class="fld mt-sm"
          style="margin-bottom: 0"
          placeholder="申请理由（可选）"
          aria-label="申请理由"
        />

        <div v-if="applications.length" class="mt">
          <h4>我的申请记录</h4>
          <div class="table-wrap">
            <table class="tbl">
              <thead>
                <tr><th>角色</th><th>状态</th><th>提交时间</th></tr>
              </thead>
              <tbody>
                <tr v-for="app in applications" :key="app.id">
                  <td>{{ app.requestedRole }}</td>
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
      </section>

      <div class="rule-inline">
        <p><b>数据隔离说明</b></p>
        <p>
          任务列表只显示本人创建、被分配或经授权管理的任务；管理员身份不会自动获得正式任务、个人标注或学生记录访问资格。
        </p>
      </div>
    </aside>
  </div>
</template>
