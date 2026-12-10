<script setup lang="ts">
import { computed } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { hasRole, logout, session } from '@/stores/session'
import ToastHost from '@/components/ToastHost.vue'
import { toastError } from '@/stores/toast'
import { accountRoleLabel } from '@/utils/presentation'

const route = useRoute()
const router = useRouter()

const showShell = computed(() => route.name !== 'login')
const isWideWorkspace = computed(() => route.name === 'workbench' || route.name === 'adjudication')

const navGroups = computed(() => {
  const groups: { label: string; items: { label: string; to: string; active: boolean }[] }[] = []
  const path = route.path
  groups.push({
    label: '通用',
    items: [
      { label: '首页', to: '/', active: path === '/' },
      { label: '标注指南', to: '/guide', active: path.startsWith('/guide') }
    ]
  })
  const formal: { label: string; to: string; active: boolean }[] = []
  if (hasRole('CREATOR')) {
    formal.push({ label: '文书与任务', to: '/documents', active: path.startsWith('/documents') })
  }
  if (hasRole('CREATOR', 'ANNOTATOR', 'ADJUDICATOR')) {
    formal.push({ label: '我的任务', to: '/tasks', active: path === '/tasks' })
  }
  if (hasRole('ANNOTATOR')) {
    const taskId = currentTaskId()
    if (taskId) {
      formal.push({
        label: '标注工作台',
        to: `/tasks/${taskId}/workbench`,
        active: path.endsWith('/workbench')
      })
    }
  }
  if (hasRole('ADJUDICATOR')) {
    const taskId = currentTaskId()
    if (taskId) {
      formal.push({
        label: '裁定工作台',
        to: `/tasks/${taskId}/adjudication`,
        active: path.endsWith('/adjudication')
      })
    }
  }
  if (formal.length > 0) {
    groups.push({ label: '正式标注', items: formal })
  }
  groups.push({
    label: '教学辅助',
    items: [
      { label: 'DEMO 示范', to: '/demo', active: path.startsWith('/demo') },
      ...(hasRole('TEACHER', 'STUDENT', 'ANNOTATOR')
        ? [{ label: '教学活动', to: '/activities', active: path.startsWith('/activities') || path.startsWith('/attempt') }]
        : [])
    ]
  })
  if (hasRole('ADMIN')) {
    groups.push({
      label: '系统管理',
      items: [
        { label: '用户与角色', to: '/admin/users', active: path.startsWith('/admin/users') },
        { label: '指南版本', to: '/admin/guides', active: path.startsWith('/admin/guides') },
        { label: '一致性口径', to: '/admin/metrics', active: path.startsWith('/admin/metrics') }
      ]
    })
  }
  return groups
})

const roleSummary = computed(() =>
  session.user?.roles.length
    ? session.user.roles.map(accountRoleLabel).join(' / ')
    : '普通用户（无业务角色）'
)

const showUserChip = computed(() =>
  Boolean(session.user?.displayName && session.user.displayName !== roleSummary.value)
)

function currentTaskId(): string | null {
  if (!route.path.startsWith('/tasks/')) return null
  const id = route.params.id
  return typeof id === 'string' ? id : null
}

async function doLogout() {
  try {
    await logout()
    await router.push('/login')
  } catch (error) {
    toastError('退出失败，请重试')
  }
}
</script>

<template>
  <div class="app-shell">
    <a v-if="showShell" class="skip-link" href="#main-content">跳至主要内容</a>
    <template v-if="showShell">
      <header class="topbar">
        <router-link class="brand" to="/">
          <div class="brand-mark" aria-hidden="true">法</div>
          <div class="brand-text">
            <b>法律论证标注与教学支持系统</b>
          </div>
        </router-link>
        <div class="topbar-right">
          <span v-if="session.user" class="pill pill-role" title="当前服务端授予的角色">
            {{ roleSummary }}
          </span>
          <div v-if="showUserChip" class="user-chip">
            <b>{{ session.user?.displayName }}</b>
          </div>
          <button type="button" class="btn btn-ghost sm" @click="doLogout">退出登录</button>
        </div>
      <nav class="navbar" aria-label="主导航">
        <template v-for="group in navGroups" :key="group.label">

          <router-link
            v-for="item in group.items"
            :key="item.to"
            class="nav-item"
            :class="{ active: item.active }"
            :aria-current="item.active ? 'page' : undefined"
            :to="item.to"
          >
            {{ item.label }}
          </router-link>
        </template>
      </nav>
      </header>
    </template>

    <router-view v-slot="{ Component }">
      <main id="main-content" class="main" :class="{ narrow: route.name === 'login', wide: isWideWorkspace }">
        <component :is="Component" :key="route.fullPath ?? route.path" />
      </main>
    </router-view>

    <ToastHost />
  </div>
</template>
