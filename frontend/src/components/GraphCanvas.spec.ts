import { describe, expect, it } from 'vitest'
import { mount } from '@vue/test-utils'
import GraphCanvas from './GraphCanvas.vue'
import type { GraphView } from '@/api/types'

const graph: GraphView = {
  width: 320,
  height: 200,
  layered: true,
  nodes: [
    {
      id: 'p1',
      kind: 'PROP',
      label: 'P1',
      x: 80,
      y: 120,
      width: 78,
      height: 42,
      relationIds: ['r1'],
      segmentIds: ['seg-1']
    },
    {
      id: 'r1',
      kind: 'REL',
      relation: 'S',
      x: 160,
      y: 80,
      width: 32,
      height: 32,
      relationIds: ['r1'],
      segmentIds: []
    },
    {
      id: 'p2',
      kind: 'PROP',
      label: 'P2',
      x: 240,
      y: 40,
      width: 78,
      height: 42,
      relationIds: ['r1'],
      segmentIds: ['seg-2']
    }
  ],
  edges: [{ from: 'p1', to: 'r1', arrow: false, lateral: false, relationIds: ['r1'] }]
}

describe('GraphCanvas', () => {
  it('无关系时显示空状态而不伪造图形', () => {
    const wrapper = mount(GraphCanvas, { props: { graph: null } })
    expect(wrapper.text()).toContain('尚无关系结构')
    expect(wrapper.find('svg').exists()).toBe(false)
  })

  it('按节点类型绘制矩形命题与圆形关系节点', () => {
    const wrapper = mount(GraphCanvas, { props: { graph } })
    expect(wrapper.findAll('rect').length).toBe(2)
    expect(wrapper.findAll('circle').length).toBe(1)
    expect(wrapper.text()).toContain('P1')
    expect(wrapper.text()).toContain('P2')
    expect(wrapper.findAll('line').length).toBe(1)
  })

  it('点击命题节点发出片段选择事件', async () => {
    const wrapper = mount(GraphCanvas, { props: { graph } })
    await wrapper.find('[data-node="p1"]').trigger('click')
    expect(wrapper.emitted('select-segment')?.[0]).toEqual(['seg-1'])
  })

  it('点击关系节点发出关系高亮事件', async () => {
    const wrapper = mount(GraphCanvas, { props: { graph } })
    await wrapper.find('[data-node="r1"]').trigger('click')
    expect(wrapper.emitted('select-relation')?.[0]).toEqual([['r1']])
  })

  it('不属于高亮关系的节点降低透明度', () => {
    const wrapper = mount(GraphCanvas, { props: { graph, highlight: 'other' } })
    const node = wrapper.find('[data-node="p1"]')
    expect(node.attributes('opacity')).toBe('0.2')
  })
})
