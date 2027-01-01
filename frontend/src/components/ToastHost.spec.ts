import { afterEach, describe, expect, it, vi } from 'vitest'
import { mount } from '@vue/test-utils'
import ToastHost from './ToastHost.vue'
import { toasts, toastError, toastOk, toastWarn } from '@/stores/toast'

let currentRouteName = 'workbench'
vi.mock('vue-router', () => ({
  useRoute: () => ({ get name() { return currentRouteName } })
}))

describe('ToastHost 去重、限量与登录页防重', () => {
  afterEach(() => {
    toasts.splice(0)
    currentRouteName = 'workbench'
    vi.useRealTimers()
  })

  it('短时间相同提示合并计数而不重复堆叠，不同错误完整保留', async () => {
    vi.useFakeTimers()
    const wrapper = mount(ToastHost)
    for (let i = 0; i < 5; i++) {
      toastWarn('请先在要素标注阶段将该片段标注为命题')
    }
    toastError('保存失败：版本冲突')
    toastError('提交失败：缺少根关系')
    await wrapper.vm.$nextTick()

    const pills = wrapper.findAll('.toast')
    expect(pills).toHaveLength(3)
    expect(pills[0].text()).toContain('请先在要素标注阶段将该片段标注为命题')
    expect(pills[0].text()).toContain('×5')
    expect(pills[1].text()).toContain('保存失败：版本冲突')
    expect(pills[2].text()).toContain('提交失败：缺少根关系')
    wrapper.unmount()
  })

  it('登录页已有行内错误横幅时不重复弹出底部错误 Toast，仍保留注册成功提示', async () => {
    currentRouteName = 'login'
    const wrapper = mount(ToastHost)
    toastError('账号或口令不正确')
    toastOk('注册成功，请登录后申请学生或标注员角色')
    await wrapper.vm.$nextTick()

    const pills = wrapper.findAll('.toast')
    expect(pills).toHaveLength(1)
    expect(pills[0].text()).toContain('注册成功')
    wrapper.unmount()
  })
})
