import { flushPromises, mount } from '@vue/test-utils'
import { beforeEach, expect, it, vi } from 'vitest'
import AdminUsersView from './AdminUsersView.vue'
import { api } from '@/api/client'

vi.mock('@/api/client', () => ({ api: { get: vi.fn(), patch: vi.fn() }, errorMessage: (e: Error) => e.message }))
vi.mock('@/stores/toast', () => ({ toastError: vi.fn(), toastOk: vi.fn(), toastWarn: vi.fn() }))
beforeEach(() => {
  vi.clearAllMocks()
  vi.mocked(api.get).mockImplementation(async path => path.startsWith('/users?') ? { items: [{ id: 'u', displayName: '系统管理员', loginName: 'admin', roles: ['ADMIN'], status: 'ACTIVE', revision: 1 }], total: 1 } : { items: [], total: 0 })
})

it('角色选择只修改本地草稿，明确保存时一次提交差集，取消不撤权', async () => {
  const w = mount(AdminUsersView, { global: { stubs: { RouterLink: true } } })
  await flushPromises()
  const button = (text: string) => w.findAll('button').find(b => b.text() === text)!
  expect(w.findAll('input[type=checkbox]')).toHaveLength(0)
  await button('配置角色').trigger('click')
  await w.get('input[value="STUDENT"]').setValue(true)
  expect(api.patch).not.toHaveBeenCalled()
  await button('取消配置').trigger('click')
  expect(api.patch).not.toHaveBeenCalled()
  await button('配置角色').trigger('click')
  expect((w.get('input[value="STUDENT"]').element as HTMLInputElement).checked).toBe(false)
  await w.get('input[value="STUDENT"]').setValue(true)
  await button('保存角色变更').trigger('click')
  await flushPromises()
  expect(api.patch).toHaveBeenCalledTimes(1)
  expect(api.patch).toHaveBeenCalledWith('/users/u/roles', { grant: ['STUDENT'], revoke: [] },
    { ifMatch: 1, idempotencyKey: expect.any(String) })
  w.unmount()
})

it('刷新后的并发新增角色不会被旧的配置草稿隐式撤销', async () => {
  const w = mount(AdminUsersView, { global: { stubs: { RouterLink: true } } })
  await flushPromises()
  const button = (text: string) => w.findAll('button').find(b => b.text() === text)!
  await button('配置角色').trigger('click')
  await w.get('input[value="STUDENT"]').setValue(true)
  vi.mocked(api.get).mockImplementation(async path => path.startsWith('/users?') ? { items: [{ id: 'u', displayName: '系统管理员', loginName: 'admin', roles: ['ADMIN', 'TEACHER'], status: 'ACTIVE', revision: 2 }], total: 1 } : { items: [], total: 0 })
  await button('刷新').trigger('click')
  await flushPromises()
  await button('保存角色变更').trigger('click')
  await flushPromises()
  expect(api.patch).toHaveBeenCalledWith('/users/u/roles', { grant: ['STUDENT'], revoke: [] },
    { ifMatch: 1, idempotencyKey: expect.any(String) })
  w.unmount()
})
