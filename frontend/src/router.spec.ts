import { beforeEach, describe, expect, it, vi } from 'vitest'
import { router } from './router'
import { session } from '@/stores/session'
import type { RoleCode } from '@/api/types'

// 本组只验证真实路由守卫，页面行为由各组件测试覆盖。
vi.mock('@/views/HomeView.vue', () => ({ default: {} }))
vi.mock('@/views/WorkbenchView.vue', () => ({ default: {} }))
vi.mock('@/views/GuideView.vue', () => ({ default: {} }))
vi.mock('@/views/DemoLearnView.vue', () => ({ default: {} }))

beforeEach(() => {
  window.scrollTo = vi.fn()
  session.loading = false
  session.user = { userId: 'me', loginName: 'me', displayName: '测试', csrfToken: 'csrf', roles: [] }
})

describe('入口角色路由隔离', () => {
  it.each([
    ['STUDENT', '/tasks'], ['ADMIN', '/tasks/t/workbench'], ['ANNOTATOR', '/tasks/t/adjudication'],
    ['TEACHER', '/tasks/t/result'], ['ADMIN', '/activities'], ['TEACHER', '/attempt/a']
  ])('%s 直接访问 %s 被送回首页', async (role, path) => {
    session.user!.roles = [role as RoleCode]
    await router.push(path)
    expect(router.currentRoute.value.name).toBe('home')
  })

  it('任务创建者可进入 DEMO 准备工作台，业务归属仍交由后端验证', async () => {
    session.user!.roles = ['CREATOR']
    await router.push('/tasks/demo/workbench')
    expect(router.currentRoute.value.name).toBe('workbench')
  })

  it('任意已登录用户仍可阅读指南和已发布示范', async () => {
    await router.push('/guide')
    expect(router.currentRoute.value.name).toBe('guide')
    await router.push('/demo')
    expect(router.currentRoute.value.name).toBe('demo')
  })
})
