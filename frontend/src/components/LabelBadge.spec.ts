import { describe, expect, it } from 'vitest'
import { mount } from '@vue/test-utils'
import LabelBadge from './LabelBadge.vue'

describe('LabelBadge', () => {
  it('未标注时显示中性文本', () => {
    const wrapper = mount(LabelBadge, { props: { code: null } })
    expect(wrapper.text()).toBe('未标注')
    expect(wrapper.classes()).toContain('lbl-none')
  })

  it('一般规范判断使用 GM 色标', () => {
    const wrapper = mount(LabelBadge, { props: { code: 'GM-L' } })
    expect(wrapper.classes()).toContain('lbl-GM')
    expect(wrapper.text()).toBe('GM-L')
  })

  it('个别规范判断使用 SM 色标', () => {
    const wrapper = mount(LabelBadge, { props: { code: 'SM-C' } })
    expect(wrapper.classes()).toContain('lbl-SM')
  })

  it('非命题使用对应色标', () => {
    const wrapper = mount(LabelBadge, { props: { code: 'IS' } })
    expect(wrapper.classes()).toContain('lbl-IS')
  })
})
