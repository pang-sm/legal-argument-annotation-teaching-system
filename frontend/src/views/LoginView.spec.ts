import { afterEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount, RouterLinkStub, type VueWrapper } from '@vue/test-utils'
import LoginView from './LoginView.vue'
import { login, register } from '@/stores/session'
import { toastError } from '@/stores/toast'

const push = vi.hoisted(() => vi.fn())
vi.mock('vue-router', () => ({
  useRoute: () => ({ query: { redirect: '/tasks' } }),
  useRouter: () => ({ push })
}))
vi.mock('@/stores/session', () => ({ login: vi.fn(), register: vi.fn() }))
vi.mock('@/stores/toast', () => ({ toastError: vi.fn(), toastOk: vi.fn() }))
vi.mock('@/api/client', () => ({ errorMessage: (e: Error) => e.message }))

let page: VueWrapper
function render() {
  page = mount(LoginView, { global: { stubs: { RouterLink: RouterLinkStub } } })
  return page
}

afterEach(() => {
  page?.unmount()
  vi.restoreAllMocks()
  vi.clearAllMocks()
  vi.unstubAllEnvs()
  vi.useRealTimers()
})

describe('登录与注册', () => {
  it('登录和注册页均保留系统介绍入口', async () => {
    const view = render()
    expect(view.getComponent(RouterLinkStub).props('to')).toBe('/welcome')
    await view.get('.mode-switch').trigger('click')
    expect(view.getComponent(RouterLinkStub).props('to')).toBe('/welcome')
  })

  it('背景文字靠近时暂停并避开指针，进入表单后恢复漂浮', async () => {
    vi.useFakeTimers()
    // jsdom 没有排版引擎，给第一条文字和表单设置互不重叠的边界。
    vi.spyOn(HTMLElement.prototype, 'getBoundingClientRect').mockImplementation(function (this: HTMLElement) {
      return this.matches('header, section, footer') ? new DOMRect(500, 0, 200, 400) : new DOMRect(0, 0, 1440, 900)
    })
    vi.spyOn(HTMLElement.prototype, 'offsetWidth', 'get').mockReturnValue(240)
    vi.spyOn(HTMLElement.prototype, 'offsetHeight', 'get').mockReturnValue(50)
    const view = render()
    const area = view.get('.auth-scenes')
    const text = view.get<HTMLElement>('.passage')
    expect(view.findAll('.passage')).toHaveLength(27)
    await area.trigger('pointermove', { clientX: 180, clientY: 35 })
    await vi.advanceTimersByTimeAsync(32)
    expect(text.classes()).toContain('near')
    expect(text.element.style.getPropertyValue('--strength')).toBe('1')
    expect(parseFloat(text.element.style.getPropertyValue('--dy'))).toBeLessThan(0)
    await view.get('#account').trigger('pointermove', { clientX: 180, clientY: 35 })
    await vi.advanceTimersByTimeAsync(32)
    expect(text.classes()).not.toContain('near')
    expect(text.element.style.getPropertyValue('--dy')).toBe('')
  })

  it('登录保留密码原文并回到受保护的目标页', async () => {
    const view = render()
    await view.get('#account').setValue('  reader  ')
    await view.get('#password').setValue(' pass phrase ')
    await view.get('form').trigger('submit')
    await flushPromises()
    expect(login).toHaveBeenCalledWith('reader', ' pass phrase ')
    expect(push).toHaveBeenCalledWith('/tasks')
  })

  it('只在本地确认密码，注册成功返回登录且不自动登录', async () => {
    const view = render()
    await view.get('.mode-switch').trigger('click')
    await view.get('#account').setValue('  reader ')
    await view.get('#display').setValue('  读者 ')
    await view.get('#password').setValue('sample pass')
    await view.get('#confirm').setValue('different')
    expect(view.get('#confirm-hint').text()).toBe('两次密码不一致')
    await view.get('form').trigger('submit')
    expect(register).not.toHaveBeenCalled()
    await view.get('#confirm').setValue('sample pass')
    await view.get('form').trigger('submit')
    await flushPromises()
    expect(register).toHaveBeenCalledWith('reader', '读者', 'sample pass')
    expect(view.find('#confirm').exists()).toBe(false)
    expect(view.get('#password').attributes('autocomplete')).toBe('current-password')
    expect(login).not.toHaveBeenCalled()
    expect(push).not.toHaveBeenCalled()
  })

  it('独立切换密码显隐，切换模式后恢复隐藏', async () => {
    const view = render()
    await view.get('.mode-switch').trigger('click')
    await view.get('[aria-label="显示确认密码"]').trigger('click')
    expect(view.get('#confirm').attributes('type')).toBe('text')
    expect(view.get('#password').attributes('type')).toBe('password')
    await view.get('[aria-label="显示密码"]').trigger('click')
    expect(view.get('#password').attributes('type')).toBe('text')
    await view.get('.mode-switch').trigger('click')
    expect(view.get('#password').attributes('type')).toBe('password')
  })

  it('请求中阻止重复提交，失败后恢复按钮并显示错误', async () => {
    let rejectLogin!: (reason: Error) => void
    vi.mocked(login).mockReturnValueOnce(new Promise<void>((_, reject) => { rejectLogin = reject }))
    const view = render()
    await view.get('form').trigger('submit')
    await view.get('form').trigger('submit')
    expect(login).toHaveBeenCalledTimes(1)
    expect(view.get('.mode-switch').attributes('disabled')).toBeDefined()
    rejectLogin(new Error('登录失败'))
    await flushPromises()
    expect(view.get('[role="alert"]').text()).toBe('登录失败')
    expect(toastError).toHaveBeenCalledWith('登录失败')
    expect(view.get('.auth-submit').attributes('disabled')).toBeUndefined()
    expect(push).not.toHaveBeenCalled()
  })

  it('演示入口仅在配置开启时显示，选择账号只填充表单', async () => {
    vi.stubEnv('VITE_SHOW_DEMO_ACCOUNTS', 'false')
    expect(render().find('.demo-accounts').exists()).toBe(false)
    page.unmount()
    vi.stubEnv('VITE_SHOW_DEMO_ACCOUNTS', 'true')
    const view = render()
    await view.get('.demo-user').trigger('click')
    expect(view.get<HTMLInputElement>('#account').element.value).toBe('admin')
    expect(login).not.toHaveBeenCalled()
  })

  it('四个场景循环切换，暂停轮播不影响手动切换和表单内容', async () => {
    vi.useFakeTimers()
    const view = render()
    await view.get('#account').setValue('reader')
    expect(view.findAll('nav button')).toHaveLength(4)
    await view.get('.play').trigger('click')
    await vi.advanceTimersByTimeAsync(7000)
    expect(view.get('.caption').text()).toBe('文书标注')
    await view.get('[aria-label="上一业务场景"]').trigger('click')
    expect(view.get('.caption').text()).toBe('独立研习')
    await view.get('[aria-label="下一业务场景"]').trigger('click')
    expect(view.get('.caption').text()).toBe('文书标注')
    expect(view.get<HTMLInputElement>('#account').element.value).toBe('reader')
  })
})
