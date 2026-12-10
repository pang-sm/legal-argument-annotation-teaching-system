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

  it('同层有向边从圆的右边到矩形的左边，保持匹配方向', () => {
    const lateral: GraphView = { ...graph, nodes: [{ ...graph.nodes[1], x: 80, y: 80 }, { ...graph.nodes[2], x: 240, y: 80 }], edges: [{ from: 'r1', to: 'p2', arrow: true, lateral: true, relationIds: ['r1'] }] }
    const wrapper = mount(GraphCanvas, { props: { graph: lateral } })
    const line = wrapper.get('line')
    expect(Number(line.attributes('x1'))).toBe(94)
    expect(Number(line.attributes('y1'))).toBe(80)
    expect(Number(line.attributes('x2'))).toBe(201)
    expect(Number(line.attributes('y2'))).toBe(80)
    expect(line.attributes('marker-end')).toBeDefined()
  })

  it('左侧片段选择会突出对应图元', () => {
    const wrapper = mount(GraphCanvas, { props: { graph, selectedSegmentId: 'seg-2' } })
    expect(wrapper.get('[data-node="p2"]').classes()).toContain('prop-on')
    expect(wrapper.get('[data-node="p1"]').classes()).not.toContain('prop-on')
  })

  it('同页多张图使用互不冲突的箭头标记', () => {
    const page = mount({ components: { GraphCanvas }, setup: () => ({ graph }), template: '<GraphCanvas :graph="graph" /><GraphCanvas :graph="graph" />' })
    const [first, second] = page.findAllComponents(GraphCanvas)
    expect(first.get('marker').attributes('id')).not.toBe(second.get('marker').attributes('id'))
  })
})
