import { beforeEach, describe, expect, it, vi } from 'vitest'
import { defineComponent, h, reactive } from 'vue'
import { mount } from '@vue/test-utils'
import App from './App.vue'
import { session } from '@/stores/session'

const route = reactive({ path: '/tasks/one/workbench', name: 'workbench', params: { id: 'one' } })
vi.mock('vue-router', () => ({ useRoute: () => route, useRouter: () => ({ push: vi.fn() }) }))
const Probe = defineComponent({ setup() { const id = route.params.id; return () => h('p', { class: 'probe' }, id) } })
const RouterView = defineComponent({ setup(_, { slots }) { return () => slots.default?.({ Component: Probe }) } })

beforeEach(() => {
  session.loading = false
  session.user = { userId: 'me', loginName: 'me', displayName: '测试', csrfToken: '', roles: ['STUDENT'] }
  route.path = '/tasks/one/workbench'
  route.params.id = 'one'
})
function render() { return mount(App, { global: { stubs: { RouterLink: { props: ['to'], template: '<a :href="to"><slot /></a>' }, RouterView, ToastHost: true } } }) }

describe('导航与页面身份', () => {
  it('学生导航没有正式任务入口，管理员没有教学活动入口', async () => {
    const wrapper = render()
    expect(wrapper.find('nav').text()).not.toContain('我的任务')
    session.user!.roles = ['ADMIN']
    await wrapper.vm.$nextTick()
    expect(wrapper.find('nav').text()).not.toContain('教学活动')
    expect(wrapper.find('nav').text()).toContain('用户与角色')
  })

  it('活动ID不能被用作导航中的正式任务ID', () => {
    route.path = '/activities/activity-1'
    route.params.id = 'activity-1'
    session.user!.roles = ['ANNOTATOR', 'STUDENT']
    const wrapper = render()
    expect(wrapper.find('a[href="/tasks/activity-1/workbench"]').exists()).toBe(false)
  })

  it('同类页面的对象ID改变时重新加载，避免把前一个任务写入当前URL', async () => {
    const wrapper = render()
    expect(wrapper.find('.probe').text()).toBe('one')
    route.params.id = 'two'
    route.path = '/tasks/two/workbench'
    await wrapper.vm.$nextTick()
    expect(wrapper.find('.probe').text()).toBe('two')
  })
})
