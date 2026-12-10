<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { api, errorMessage } from '@/api/client'
import type { RoleApplication, TaskView } from '@/api/types'
import { hasRole, session } from '@/stores/session'
import { toastError, toastOk } from '@/stores/toast'
import { chipClass, taskKindLabel, taskStages, demoStateLabel } from '@/utils/task'

const tasks = ref<TaskView[]>([])
const applications = ref<RoleApplication[]>([])
const loading = ref(true)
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
      desc: '组织教学活动、配置标准题目、查看本人活动中的学生试标情况',
      to: '/activities',
      badge: '教'
    })
  } else if (hasRole('STUDENT', 'ANNOTATOR')) {
    entries.push({ title: '我的教学活动', desc: '进入本人所属活动，完成独立试标并查看分项反馈', to: '/activities', badge: '学' })
  }
  entries.push({
    title: 'DEMO 示范学习',
    desc: '按原文、切割、类型、关系、图示逐步学习已审核发布的示范案例',
    to: '/demo',
    badge: '学'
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
  const items: { label: string; to: string; done: boolean }[] = []
  for (const task of tasks.value.slice(0, 6)) {
    const mine = task.myRole
    if (mine === 'ANNOTATOR' && !task.unifiedConfirmed) {
      items.push({ label: `${task.name}：编制个人切割提案`, to: `/tasks/${task.id}/workbench`, done: false })
    } else if (mine === 'ANNOTATOR' && !task.unifiedConfirmed) {
      items.push({ label: `${task.name}：等待统一切割`, to: `/tasks/${task.id}/workbench`, done: false })
    } else if (mine === 'ANNOTATOR') {
      items.push({ label: `${task.name}：完成要素与关系标注并提交`, to: `/tasks/${task.id}/workbench`, done: false })
    } else if (mine === 'ADJUDICATOR' && !task.unifiedConfirmed) {
      items.push({ label: `${task.name}：确认统一切割`, to: `/tasks/${task.id}/adjudication`, done: false })
    } else if (mine === 'ADJUDICATOR' && !task.finalExists) {
      items.push({ label: `${task.name}：比较提交并裁定`, to: `/tasks/${task.id}/adjudication`, done: false })
    }
  }
  return items
})

async function load() {
  loading.value = true
  try {
    tasks.value = hasRole('CREATOR', 'ANNOTATOR', 'ADJUDICATOR') ? await api.get<TaskView[]>('/tasks') : []
    applications.value = await api.get<RoleApplication[]>('/role-applications/me')
  } catch (e) {
    toastError(errorMessage(e))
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
    applications.value = await api.get<RoleApplication[]>('/role-applications/me')
  } catch (e) {
    toastError(errorMessage(e))
  } finally {
    applying.value = false
  }
}

onMounted(load)
</script>

<template>
  <div class="page-head">
    <h1>你好，{{ session.user?.displayName }}</h1>
    <p>
      当前账号：<code>{{ session.user?.loginName }}</code> · 已授权角色：
      <span v-if="!session.user?.roles.length" class="muted">暂无业务角色（可申请学生或标注员）</span>
      <span v-for="role in session.user?.roles" :key="role" class="pill pill-role" style="margin-left: 6px">{{ role }}</span>
    </p>
  </div>

  <div class="grid-3">
    <div class="card">
      <h3>进入业务</h3>
      <div class="entry-grid">
        <router-link v-for="entry in roleEntries" :key="entry.to" class="entry" :to="entry.to">
          <span class="entry-badge">{{ entry.badge }}</span>
          <b>{{ entry.title }}</b>
          <em>{{ entry.desc }}</em>
        </router-link>
      </div>
    </div>

    <div class="card">
      <h3>待办提示</h3>
      <div v-if="loading" class="empty">加载中…</div>
      <div v-else-if="todo.length === 0" class="empty">当前没有待处理的标注或裁定事项。</div>
      <ul v-else class="stage-list">
        <li v-for="(item, index) in todo" :key="index">
          <span class="dot"></span>
          <router-link :to="item.to">{{ item.label }}</router-link>
        </li>
      </ul>
      <p class="note mt">
        任务列表只显示本人创建、被分配或经授权管理的任务；管理员身份不会自动获得任务数据访问资格。
      </p>
    </div>

    <div class="card">
      <h3>角色申请</h3>
      <p class="note">
        普通用户可以自助申请「学生」或「标注员」，经管理员批准后生效。其他角色由管理员直接授予。
      </p>
      <div class="row">
        <label class="fld inline">
          申请角色
          <select v-model="applyRole">
            <option value="STUDENT">学生</option>
            <option value="ANNOTATOR">标注员</option>
          </select>
        </label>
        <button class="btn btn-primary sm" :disabled="applying" @click="submitApplication">提交申请</button>
      </div>
      <input v-model="applyReason" class="fld" style="margin-top: 8px" placeholder="申请理由（可选）" />
      <div v-if="applications.length" class="mt">
        <h4>我的申请记录</h4>
        <table class="tbl">
          <thead>
            <tr><th>角色</th><th>状态</th><th>提交时间</th></tr>
          </thead>
          <tbody>
            <tr v-for="app in applications" :key="app.id">
              <td>{{ app.requestedRole }}</td>
              <td><span :class="app.state === 'PENDING' ? 'chip chip-half' : app.state === 'APPROVED' ? 'chip chip-ok' : 'chip chip-bad'">{{ app.state }}</span></td>
              <td class="note">{{ new Date(app.createdAt).toLocaleString('zh-CN') }}</td>
            </tr>
          </tbody>
        </table>
      </div>
    </div>
  </div>

  <div v-if="hasRole('CREATOR', 'ANNOTATOR', 'ADJUDICATOR')" class="card">
    <div class="card-head">
      <h2>我的任务</h2>
      <span class="spacer"></span>
      <router-link class="btn btn-ghost sm" to="/tasks">查看全部</router-link>
    </div>
    <div class="card-body">
      <div v-if="loading" class="empty">加载中…</div>
      <div v-else-if="tasks.length === 0" class="empty">
        暂无任务。任务创建者可在「文书与任务」中导入文书并创建正式任务或示范任务。
      </div>
      <div v-else>
        <div v-for="task in tasks.slice(0, 4)" :key="task.id" class="task-row">
          <div class="row">
            <b>{{ task.name }}</b>
            <span :class="task.kind === 'DEMO' ? 'pill pill-demo' : 'pill pill-formal'">{{ taskKindLabel(task.kind) }}</span>
            <span v-if="task.demoState" class="pill pill-off">{{ demoStateLabel(task.demoState) }}</span>
            <span class="spacer"></span>
            <span class="note">我的身份：{{ task.myRole }}</span>
          </div>
          <div class="row tight mt-sm">
            <span v-for="stage in taskStages(task)" :key="stage.label" :class="chipClass(stage.state)">
              {{ stage.label }}
            </span>
            <span class="spacer"></span>
            <router-link class="btn-mini" :to="task.canAnnotate ? `/tasks/${task.id}/workbench` : task.canAdjudicate ? `/tasks/${task.id}/adjudication` : `/tasks/${task.id}/result`">
              进入任务
            </router-link>
          </div>
        </div>
      </div>
    </div>
  </div>
</template>
