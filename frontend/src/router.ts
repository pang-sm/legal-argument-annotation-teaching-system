import { createRouter, createWebHistory } from 'vue-router'
import { hasRole, loadSession, session } from '@/stores/session'

const routes = [
  {
    path: '/login',
    name: 'login',
    component: () => import('@/views/LoginView.vue'),
    meta: { public: true, title: '登录' }
  },
  {
    path: '/welcome',
    name: 'landing',
    component: () => import('@/views/LandingView.vue'),
    meta: { public: true, title: '系统介绍' }
  },
  { path: '/', name: 'home', component: () => import('@/views/HomeView.vue'), meta: { title: '首页' } },
  {
    path: '/guide',
    name: 'guide',
    component: () => import('@/views/GuideView.vue'),
    meta: { title: '标注指南' }
  },
  {
    path: '/documents',
    name: 'documents',
    component: () => import('@/views/DocumentsView.vue'),
    meta: { title: '文书与任务', roles: ['CREATOR'] }
  },
  {
    path: '/tasks',
    name: 'tasks',
    component: () => import('@/views/TaskListView.vue'),
    meta: { title: '我的任务', roles: ['CREATOR', 'ANNOTATOR', 'ADJUDICATOR'] }
  },
  {
    path: '/tasks/:id/workbench',
    name: 'workbench',
    component: () => import('@/views/WorkbenchView.vue'),
    meta: { title: '标注工作台', roles: ['CREATOR', 'ANNOTATOR'] }
  },
  {
    path: '/tasks/:id/adjudication',
    name: 'adjudication',
    component: () => import('@/views/AdjudicationView.vue'),
    meta: { title: '裁定工作台', roles: ['ADJUDICATOR'] }
  },
  {
    path: '/tasks/:id/result',
    name: 'result',
    component: () => import('@/views/ResultView.vue'),
    meta: { title: '成果与导出', roles: ['CREATOR', 'ANNOTATOR', 'ADJUDICATOR'] }
  },
  {
    path: '/demo',
    name: 'demo',
    component: () => import('@/views/DemoLearnView.vue'),
    meta: { title: 'DEMO 示范学习' }
  },
  {
    path: '/activities',
    name: 'activities',
    component: () => import('@/views/ActivitiesView.vue'),
    meta: { title: '教学活动', roles: ['TEACHER', 'STUDENT', 'ANNOTATOR'] }
  },
  {
    path: '/activities/:id',
    name: 'activity',
    component: () => import('@/views/ActivityView.vue'),
    meta: { title: '教学活动详情', roles: ['TEACHER', 'STUDENT', 'ANNOTATOR'] }
  },
  {
    path: '/attempt/:id',
    name: 'attempt',
    component: () => import('@/views/AttemptView.vue'),
    meta: { title: '独立试标', roles: ['STUDENT', 'ANNOTATOR'] }
  },
  {
    path: '/admin/users',
    name: 'admin-users',
    component: () => import('@/views/AdminUsersView.vue'),
    meta: { title: '用户与角色', roles: ['ADMIN'] }
  },
  {
    path: '/admin/guides',
    name: 'admin-guides',
    component: () => import('@/views/AdminGuidesView.vue'),
    meta: { title: '指南版本', roles: ['ADMIN'] }
  },
  {
    path: '/admin/metrics',
    name: 'admin-metrics',
    component: () => import('@/views/AdminMetricsView.vue'),
    meta: { title: '一致性口径', roles: ['ADMIN'] }
  },
  { path: '/:pathMatch(.*)*', redirect: '/' }
]

export const router = createRouter({
  history: createWebHistory(),
  routes,
  scrollBehavior: () => ({ top: 0 })
})

router.beforeEach(async (to) => {
  if (session.loading || (!session.user && !to.meta.public)) {
    await loadSession()
  }
  if (!to.meta.public && !session.user) {
    return { name: 'login', query: { redirect: to.fullPath } }
  }
  if (to.meta.public && session.user && to.name === 'login') {
    return { name: 'home' }
  }
  const roles = to.meta.roles as string[] | undefined
  if (roles && roles.length > 0 && !hasRole(...(roles as never[]))) {
    return { name: 'home' }
  }
  return true
})

router.afterEach((to, _from, failure) => {
  if (failure) return
  document.title = `${String(to.meta.title ?? '')} · 法律论证标注与教学支持系统`
})
