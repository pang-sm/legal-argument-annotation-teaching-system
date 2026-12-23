import { afterEach, describe, expect, it, vi } from 'vitest'
import { enableAutoUnmount, mount, RouterLinkStub } from '@vue/test-utils'
import { nextTick } from 'vue'
import LandingView from './LandingView.vue'
import { router } from '@/router'

enableAutoUnmount(afterEach)
afterEach(() => vi.restoreAllMocks())

function render() {
  return mount(LandingView, { global: { stubs: { RouterLink: RouterLinkStub } } })
}

describe('系统着陆页', () => {
  it('公开路由可供访客访问，页头和教学页均指向项目登录页', () => {
    const route = router.resolve('/welcome')
    expect(route.name).toBe('landing')
    expect(route.meta.public).toBe(true)
    const view = render()
    expect(view.findAllComponents(RouterLinkStub).map(link => link.props('to'))).toEqual(['/login', '/login'])
  })

  it('按原型展示五屏、插画、法条节选与要旨', () => {
    const view = render()
    expect(view.findAll('section').map(el => el.attributes('id'))).toEqual(['cover', 'ink', 'logic', 'judge', 'teach'])
    expect(view.get('h1').text()).toContain('自有逻辑')
    expect(view.findAll('figure[role="img"]')).toHaveLength(5)
    for (const page of view.findAll('section')) {
      expect(page.findAll('.margin-text > div')).toHaveLength(20)
      expect(page.get('.margin-text').text()).toContain('节选')
      expect(page.get('.margin-text').text()).toContain('要旨')
    }
  })

  it('试标、翻页、键盘导航和末页返回同步更新页码', async () => {
    const view = render()
    await view.get('.try').trigger('click')
    expect(view.get('#counter').text()).toBe('02 / 05')
    await view.get('#ink .action').trigger('click')
    expect(view.get('#counter').text()).toBe('03 / 05')
    await view.get('#prev').trigger('click')
    expect(view.get('#counter').text()).toBe('02 / 05')
    document.dispatchEvent(new KeyboardEvent('keydown', { key: 'End' }))
    await nextTick()
    expect(view.get('#next').attributes('aria-label')).toBe('返回首页')
    await view.get('#next').trigger('click')
    expect(view.get('#counter').text()).toBe('01 / 05')
    await view.findAll('#ticks button')[3].trigger('click')
    expect(view.get('nav .on').text()).toBe('多人裁定')
  })

  it('各句可独立选择与取消，切换关系示例和裁定说明不提交业务数据', async () => {
    const fetchSpy = vi.spyOn(globalThis, 'fetch')
    const view = render()
    const sentences = view.findAll('#sample button')
    await sentences[0].trigger('click')
    await sentences[1].trigger('click')
    await sentences[0].trigger('click')
    expect(sentences.map(btn => btn.attributes('aria-pressed'))).toEqual(['false', 'true', 'false'])
    for (const [i, button] of view.findAll('.keys button').entries()) {
      await button.trigger('click')
      expect(view.get('.example').text()).toContain(sentences[i].text())
    }
    await view.get('#compare').trigger('click')
    expect(view.get('#difference').text()).toContain('事实还是结论')
    await view.get('#compare').trigger('click')
    expect(view.get('#difference').text()).toBe('')
    expect(fetchSpy).not.toHaveBeenCalled()
  })

  it('离开页面后移除翻页键监听', () => {
    const view = render()
    const press = () => document.dispatchEvent(new KeyboardEvent('keydown', { key: 'PageDown', cancelable: true }))
    expect(press()).toBe(false)
    view.unmount()
    expect(press()).toBe(true)
  })
})
