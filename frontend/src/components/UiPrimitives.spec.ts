import { describe, expect, it } from 'vitest'
import { mount } from '@vue/test-utils'
import PageHeader from './PageHeader.vue'
import StatusBanner from './StatusBanner.vue'

describe('基础展示组件', () => {
  it('PageHeader 渲染面包屑、标题、副标题与操作区', () => {
    const wrapper = mount(PageHeader, {
      props: {
        title: '我的任务',
        subtitle: '仅显示本人被分配的任务',
        breadcrumbs: [{ label: '首页', to: '/' }, { label: '我的任务' }]
      },
      slots: { actions: '<button class="act">刷新</button>' },
      global: { stubs: { RouterLink: { props: ['to'], template: '<a :href="to"><slot /></a>' } } }
    })
    expect(wrapper.find('h1').text()).toBe('我的任务')
    expect(wrapper.text()).toContain('仅显示本人被分配的任务')
    expect(wrapper.find('a[href="/"]').text()).toBe('首页')
    expect(wrapper.find('.breadcrumb-current').text()).toBe('我的任务')
    expect(wrapper.find('.act').text()).toBe('刷新')
  })

  it('StatusBanner 根据错误/警告级别设置正确的无障碍 role', () => {
    const errBanner = mount(StatusBanner, {
      props: { kind: 'error', title: '保存冲突' },
      slots: { default: '请刷新后重试' }
    })
    expect(errBanner.attributes('role')).toBe('alert')
    expect(errBanner.classes()).toContain('alert-error')
    expect(errBanner.text()).toContain('保存冲突')

    const infoBanner = mount(StatusBanner, {
      props: { kind: 'info' },
      slots: { default: '草稿已同步' }
    })
    expect(infoBanner.attributes('role')).toBe('status')
    expect(infoBanner.classes()).toContain('alert-info')
  })
})
