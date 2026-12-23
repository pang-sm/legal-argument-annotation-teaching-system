import { describe, expect, it, vi } from 'vitest'
import { mount } from '@vue/test-utils'
import LandingView from './LandingView.vue'
import { router } from '@/router'

const RouterLink = { props: ['to'], template: '<a :href="to"><slot /></a>' }

function render() {
  return mount(LandingView, { global: { stubs: { RouterLink } } })
}

describe('系统着陆页', () => {
  it('公开路由已注册，未登录可访问', () => {
    const route = router.getRoutes().find((item) => item.path === '/welcome')
    expect(route?.name).toBe('landing')
    expect(route?.meta.public).toBe(true)
  })

  it('呈现标题和三个“进入系统”链接', () => {
    const wrapper = render()
    expect(wrapper.find('h1').text()).toContain('把裁判说理拆成可检验的结构')

    const loginLinks = wrapper.findAll('a[href="/login"]')
    expect(loginLinks.length).toBe(3)
    expect(loginLinks.map((item) => item.text())).toEqual(['进入系统', '进入系统', '进入系统'])
  })

  it('按顺序给出切割、标注、裁定、成果四步', () => {
    const wrapper = render()
    const steps = wrapper.findAll('.l-flow li')
    expect(steps.map((item) => item.find('h3').text())).toEqual(['切割', '标注', '裁定', '成果'])
  })

  it('包含论证示意图与结构表达式', () => {
    const wrapper = render()
    const figure = wrapper.find('.l-figure svg')
    expect(figure.exists()).toBe(true)
    expect(figure.attributes('aria-label')).toContain('P1 支持 P2')
    expect(wrapper.find('.l-code').text()).toContain('S(P1,P2)')
    expect(wrapper.find('.l-code').text()).toContain('A(P3,P2)')
  })

  it('首屏不发起任何网络请求', () => {
    const fetchSpy = vi.spyOn(globalThis, 'fetch')
    render()
    expect(fetchSpy).not.toHaveBeenCalled()
    fetchSpy.mockRestore()
  })
})
