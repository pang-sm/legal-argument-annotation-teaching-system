import { describe, expect, it } from 'vitest'
import { mount } from '@vue/test-utils'
import GraphCanvas from './GraphCanvas.vue'
import type { GraphView } from '@/api/types'

const richGraph: GraphView = {
  width: 400,
  height: 240,
  layered: true,
  nodes: [
    { id: 'p1', kind: 'PROP', label: 'P1', x: 80, y: 180, width: 70, height: 38, relationIds: ['r-s', 'r-a'], segmentIds: ['s1'] },
    { id: 'p2', kind: 'PROP', label: 'P2', x: 220, y: 180, width: 70, height: 38, relationIds: ['r-s'], segmentIds: ['s2'] },
    { id: 'r-s', kind: 'REL', relation: 'S', x: 150, y: 110, width: 28, height: 28, relationIds: ['r-s'], segmentIds: [] },
    { id: 'r-a', kind: 'REL', relation: 'A', x: 260, y: 110, width: 28, height: 28, relationIds: ['r-a'], segmentIds: [] },
    { id: 'r-j', kind: 'REL', relation: 'J', x: 150, y: 50, width: 28, height: 28, relationIds: ['r-j'], segmentIds: [] },
    { id: 'r-m', kind: 'REL', relation: 'M', x: 240, y: 50, width: 28, height: 28, relationIds: ['r-m'], segmentIds: [] },
    { id: 'r-i', kind: 'REL', relation: 'I', x: 330, y: 50, width: 34, height: 26, relationIds: ['r-i'], segmentIds: [] }
  ],
  edges: [
    { from: 'p1', to: 'r-s', arrow: false, lateral: false, relationIds: ['r-s'] },
    { from: 'r-a', to: 'r-s', arrow: true, lateral: true, relationIds: ['r-a'] }
  ]
}

describe('GraphCanvas 交互与视觉增强', () => {
  it('缩放控制按比例调整显示尺寸，同时保持权威 viewBox 不变', async () => {
    const wrapper = mount(GraphCanvas, { props: { graph: richGraph } })
    const svg = wrapper.get('svg')
    expect(svg.attributes('viewBox')).toBe('0 0 400 240')
    expect(svg.attributes('width')).toBe('400')

    const btn125 = wrapper.findAll('button').find((b) => b.text() === '125%')!
    await btn125.trigger('click')
    expect(svg.attributes('viewBox')).toBe('0 0 400 240')
    expect(svg.attributes('width')).toBe('500')
    expect(svg.attributes('height')).toBe('300')
  })

  it('高亮关系时提供清除高亮操作，并支持键盘回车定位原文', async () => {
    const wrapper = mount(GraphCanvas, { props: { graph: richGraph, highlight: 'r-a' } })
    const clearBtn = wrapper.findAll('button').find((b) => b.text() === '清除高亮')
    expect(clearBtn).toBeDefined()
    await clearBtn!.trigger('click')
    expect(wrapper.emitted('select-relation')?.[0]).toEqual([[]])

    await wrapper.get('[data-node="p1"]').trigger('keydown.enter')
    expect(wrapper.emitted('select-segment')?.[0]).toEqual(['s1'])
  })

  it('S/A/J/M/I 关系节点具有可辨识的描边色与图形区分', () => {
    const wrapper = mount(GraphCanvas, { props: { graph: richGraph } })
    const sCircle = wrapper.get('[data-node="r-s"] circle')
    const aCircle = wrapper.get('[data-node="r-a"] circle')
    const jCircle = wrapper.get('[data-node="r-j"] circle')
    const mCircle = wrapper.get('[data-node="r-m"] circle')
    const iRect = wrapper.get('[data-node="r-i"] rect')

    expect(sCircle.attributes('fill')).toBe('#1b574e')
    expect(aCircle.attributes('fill')).toBe('#ffffff')
    expect(aCircle.attributes('stroke')).toBe('#a42828')
    expect(jCircle.attributes('stroke')).toBe('#244a78')
    expect(mCircle.attributes('stroke')).toBe('#8c500a')
    expect(iRect.attributes('stroke')).toBe('#4a3f78')
    expect(new Set([
      sCircle.attributes('stroke'),
      aCircle.attributes('stroke'),
      jCircle.attributes('stroke'),
      mCircle.attributes('stroke'),
      iRect.attributes('stroke')
    ]).size).toBe(5)
  })
})
