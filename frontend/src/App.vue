<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { hasRole, loadSession, logout, session } from '@/stores/session'
import BrandMark from '@/components/BrandMark.vue'
import HomeChrome from '@/components/home/HomeChrome.vue'
import ToastHost from '@/components/ToastHost.vue'
import { toastError } from '@/stores/toast'
import { accountRoleLabel } from '@/utils/presentation'
import { useLogoutGuard } from '@/composables/useUnsavedChanges'

const route = useRoute()
const router = useRouter()
const { loggingOut, confirmLogout } = useLogoutGuard()

const showShell = computed(() => route.name !== 'login' && route.name !== 'landing')
const isTaskList = computed(() => route.name === 'tasks')
const isDocuments = computed(() => route.name === 'documents')
const isWorkbench = computed(() => route.name === 'workbench')
const useHomeChrome = computed(() => route.name === 'home' || route.name === 'guide' || route.name === 'adjudication'
  || route.name === 'result' || isTaskList.value || isDocuments.value || isWorkbench.value)
const taskIdentity = computed(() => JSON.stringify([session.user?.userId, session.user?.roles]))
const isWideWorkspace = computed(() => route.name === 'adjudication')

interface NavItem {
  label: string
  to: string
  active: boolean
  icon: string
}

const navGroups = computed(() => {
  const groups: { label: string; items: NavItem[] }[] = []
  const path = route.path
  groups.push({
    label: '研读与概览',
    items: [
      { label: '首页', to: '/', active: path === '/', icon: 'home' },
      { label: '标注指南', to: '/guide', active: path.startsWith('/guide'), icon: 'book' }
    ]
  })
  const formal: NavItem[] = []
  if (hasRole('CREATOR')) {
    formal.push({ label: '创建任务', to: '/documents', active: path.startsWith('/documents'), icon: 'file' })
  }
  if (hasRole('CREATOR', 'ANNOTATOR', 'ADJUDICATOR')) {
    formal.push({ label: '我的任务', to: '/tasks', active: path === '/tasks', icon: 'list' })
  }
  if (hasRole('ANNOTATOR')) {
    const taskId = currentTaskId()
    if (taskId) {
      formal.push({
        label: '标注工作台',
        to: `/tasks/${taskId}/workbench`,
        active: path.endsWith('/workbench'),
        icon: 'pen'
      })
    }
  }
  if (hasRole('ADJUDICATOR')) {
    const taskId = currentTaskId()
    if (taskId) {
      formal.push({
        label: '裁定工作台',
        to: `/tasks/${taskId}/adjudication`,
        active: path.endsWith('/adjudication'),
        icon: 'scale'
      })
    }
  }
  if (formal.length > 0) {
    groups.push({ label: '正式标注', items: formal })
  }
  groups.push({
    label: '教学与示范',
    items: [
      { label: 'DEMO 示范', to: '/demo', active: path.startsWith('/demo'), icon: 'layers' },
      ...(hasRole('TEACHER', 'STUDENT', 'ANNOTATOR')
        ? [{ label: '教学活动', to: '/activities', active: path.startsWith('/activities') || path.startsWith('/attempt'), icon: 'edu' }]
        : [])
    ]
  })
  if (hasRole('ADMIN')) {
    groups.push({
      label: '系统管理',
      items: [
        { label: '用户与角色', to: '/admin/users', active: path.startsWith('/admin/users'), icon: 'users' },
        { label: '指南版本', to: '/admin/guides', active: path.startsWith('/admin/guides'), icon: 'archive' },
        { label: '一致性口径', to: '/admin/metrics', active: path.startsWith('/admin/metrics'), icon: 'check' }
      ]
    })
  }
  return groups
})

const roleSummary = computed(() =>
  session.user?.roles.length
    ? session.user.roles.map(accountRoleLabel).join(' / ')
    : '普通用户'
)

const showUserChip = computed(() =>
  Boolean(session.user?.displayName && session.user.displayName !== roleSummary.value)
)

function currentTaskId(): string | null {
  if (!route.path.startsWith('/tasks/')) return null
  const id = route.params.id
  return typeof id === 'string' ? id : null
}

// 从其他标签页或窗口返回时同步角色，不重载可能含有未保存内容的工作台。
function refreshAccess() {
  if (document.hidden || !showShell.value || loggingOut.value || session.loading) return
  if (session.user || session.error) void loadSession()
}
onMounted(() => {
  window.addEventListener('focus', refreshAccess)
  document.addEventListener('visibilitychange', refreshAccess)
})
onBeforeUnmount(() => {
  window.removeEventListener('focus', refreshAccess)
  document.removeEventListener('visibilitychange', refreshAccess)
})

async function doLogout() {
  if (loggingOut.value || !confirmLogout()) return
  loggingOut.value = true
  try {
    await logout()
    if (await router.replace('/login')) toastError('会话已结束，请刷新页面返回登录')
  } catch {
    toastError(session.error || (session.user ? '退出失败，当前会话仍有效，请重试' : '会话已结束，请刷新页面返回登录'))
  } finally {
    loggingOut.value = false
  }
}
</script>

<template>
  <div class="app-shell" :inert="loggingOut" :class="{ 'shell-rail': showShell && !isWideWorkspace && !useHomeChrome, 'shell-workspace': showShell && isWideWorkspace, 'shell-auth': !showShell }">
    <a v-if="showShell" class="skip-link" href="#main-content">跳至主要内容</a>

    <!-- 标准页：收敛左侧栏（桌面端）+ 顶栏（中小屏）；工作台页：全宽精简顶栏 -->
    <HomeChrome v-if="useHomeChrome" :groups="navGroups" :roles="roleSummary" :task-list="route.name !== 'home'" @logout="doLogout" />
    <template v-else-if="showShell">
      <header class="app-chrome" :class="{ 'chrome-topbar': isWideWorkspace, 'chrome-rail': !isWideWorkspace }">
        <div class="chrome-head">
          <router-link class="brand" to="/">
            <BrandMark :size="30" />
            <div class="brand-text">
              <b><span>法律论证标注</span><span>与教学支持系统</span></b>
            </div>
          </router-link>
        </div>

        <nav class="navbar" aria-label="主导航">
          <div v-for="group in navGroups" :key="group.label" class="nav-section">
            <span v-if="!isWideWorkspace" class="nav-section-label">{{ group.label }}</span>
            <router-link
              v-for="item in group.items"
              :key="item.to"
              class="nav-item"
              :class="{ active: item.active }"
              :aria-current="item.active ? 'page' : undefined"
              :to="item.to"
            >
              <svg v-if="!isWideWorkspace" class="nav-icon" viewBox="0 0 18 18" fill="none" aria-hidden="true">
                <path v-if="item.icon === 'home'" d="M2.5 8.2L9 3l6.5 5.2M4.5 7.2V15h9V7.2" stroke="currentColor" stroke-width="1.45" stroke-linecap="round" stroke-linejoin="round" />
                <path v-else-if="item.icon === 'book'" d="M3.5 4.2A1.7 1.7 0 0 1 5.2 2.5H14.5v12.5H5.2a1.7 1.7 0 0 0-1.7 1.7V4.2ZM3.5 14.5a1.5 1.5 0 0 1 1.5-1.5h9.5" stroke="currentColor" stroke-width="1.45" stroke-linecap="round" stroke-linejoin="round" />
                <path v-else-if="item.icon === 'file'" d="M4.5 2.5h6l3 3v10h-9v-13ZM10.5 2.5v3h3M6.8 9h4.4M6.8 11.8h4.4" stroke="currentColor" stroke-width="1.45" stroke-linecap="round" stroke-linejoin="round" />
                <path v-else-if="item.icon === 'list'" d="M3.5 5h11M3.5 9h11M3.5 13h7.5" stroke="currentColor" stroke-width="1.5" stroke-linecap="round" />
                <path v-else-if="item.icon === 'pen'" d="M12.6 3.4l2 2-7.8 7.8-2.6.6.6-2.6 7.8-7.8Z" stroke="currentColor" stroke-width="1.45" stroke-linecap="round" stroke-linejoin="round" />
                <path v-else-if="item.icon === 'scale'" d="M9 3v12M5 15h8M4 6.5h10M4.5 6.5L2.8 10.5h3.4L4.5 6.5ZM13.5 6.5l-1.7 4h3.4l-1.7-4Z" stroke="currentColor" stroke-width="1.4" stroke-linecap="round" stroke-linejoin="round" />
                <path v-else-if="item.icon === 'layers'" d="M9 3L2.5 6.5 9 10l6.5-3.5L9 3ZM2.5 10L9 13.5 15.5 10" stroke="currentColor" stroke-width="1.45" stroke-linecap="round" stroke-linejoin="round" />
                <path v-else-if="item.icon === 'edu'" d="M2.2 6.8L9 3.5l6.8 3.3L9 10.1 2.2 6.8ZM4.8 8.3v4.1c0 1 1.9 2.1 4.2 2.1s4.2-1.1 4.2-2.1V8.3" stroke="currentColor" stroke-width="1.45" stroke-linecap="round" stroke-linejoin="round" />
                <path v-else-if="item.icon === 'users'" d="M6.8 8.5a2.5 2.5 0 1 0 0-5 2.5 2.5 0 0 0 0 5ZM2.5 14.8c.4-2 2-3.3 4.3-3.3s3.9 1.3 4.3 3.3M12.2 4.3a2.1 2.1 0 0 1 0 4M15.5 14.8c-.3-1.4-1.3-2.5-2.7-2.9" stroke="currentColor" stroke-width="1.4" stroke-linecap="round" stroke-linejoin="round" />
                <path v-else-if="item.icon === 'archive'" d="M3 4.5h12v3H3v-3ZM4.2 7.5v7h9.6v-7M7.5 10.5h3" stroke="currentColor" stroke-width="1.45" stroke-linecap="round" stroke-linejoin="round" />
                <path v-else d="M3.5 9.2l3.4 3.4 7.6-7.6" stroke="currentColor" stroke-width="1.55" stroke-linecap="round" stroke-linejoin="round" />
              </svg>
              <span>{{ item.label }}</span>
            </router-link>
          </div>
        </nav>

        <div class="chrome-footer">
          <span v-if="session.error" role="alert">{{ session.error }}</span>
          <div v-if="session.user" class="account-meta">
            <span v-if="showUserChip" class="account-name">{{ session.user.displayName }}</span>
            <span class="account-role" title="当前服务端授予的角色">{{ roleSummary }}</span>
          </div>
          <button type="button" class="chrome-logout" :disabled="loggingOut" @click="doLogout">退出登录</button>
        </div>
      </header>
    </template>

    <div class="app-stage">
      <router-view v-slot="{ Component }">
        <main id="main-content" class="main" :class="{ narrow: route.name === 'login', wide: isWideWorkspace, flush: route.name === 'landing' || useHomeChrome }">
          <component :is="Component" v-if="!isDocuments || hasRole('CREATOR')"
            :key="isTaskList || isDocuments ? taskIdentity : route.fullPath ?? route.path" />
          <div v-else class="empty">当前账号没有创建任务权限。<router-link to="/">返回工作首页</router-link></div>
        </main>
      </router-view>
    </div>

    <ToastHost />
  </div>
</template>
