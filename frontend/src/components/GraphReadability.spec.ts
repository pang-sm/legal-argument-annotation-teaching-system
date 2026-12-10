import { mount } from '@vue/test-utils'
import { expect, it } from 'vitest'
import GraphCanvas from './GraphCanvas.vue'

it('聚焦嵌套根关系包含全部子关系及其命题，且不扩张到共享命题的其他关系', async () => {
  const graph = { width: 420, height: 400, layered: true, nodes: [
    { id: 'p1', kind: 'PROP', label: 'P1', x: 60, y: 330, width: 52, height: 28, relationIds: ['child', 'unrelated'], segmentIds: ['s1'] },
    { id: 'p2', kind: 'PROP', label: 'P2', x: 180, y: 330, width: 52, height: 28, relationIds: ['child'], segmentIds: ['s2'] },
    { id: 'j', kind: 'REL', relation: 'J', x: 120, y: 240, width: 28, height: 28, relationIds: ['child'], segmentIds: [] },
    { id: 's', kind: 'REL', relation: 'S', x: 120, y: 150, width: 28, height: 28, relationIds: ['root'], segmentIds: [] },
    { id: 'p3', kind: 'PROP', label: 'P3', x: 260, y: 150, width: 52, height: 28, relationIds: ['root'], segmentIds: ['s3'] },
    { id: 'other', kind: 'REL', relation: 'A', x: 390, y: 30, width: 28, height: 28, relationIds: ['unrelated'], segmentIds: [] }
  ], edges: [
    { from: 'p1', to: 'j', arrow: false, lateral: false, relationIds: ['child'] },
    { from: 'p2', to: 'j', arrow: false, lateral: false, relationIds: ['child'] },
    { from: 'j', to: 's', arrow: false, lateral: false, relationIds: ['root'] },
    { from: 's', to: 'p3', arrow: true, lateral: false, relationIds: ['root'] },
    { from: 'p1', to: 'other', arrow: true, lateral: false, relationIds: ['unrelated'] }
  ] } as any
  const before = JSON.stringify(graph)
  const w = mount(GraphCanvas, { props: { graph, highlight: 'root' } })
  await w.findAll('button').find(b => b.text() === '聚焦所选结构')!.trigger('click')
  const [x, y, width, height] = w.get('svg').attributes('viewBox')!.split(' ').map(Number) as [number, number, number, number]
  expect(y + height).toBeGreaterThanOrEqual(344)
  expect(x + width).toBeLessThan(376)
  expect(w.findAll('line.dim')).toHaveLength(1)
  expect(JSON.stringify(graph)).toBe(before)
})

it('默认节点字号可读，聚焦只改变视图而不重写权威节点和连线', async () => {
  const graph = { width: 400, height: 240, layered: true, nodes: [
    { id: 'p1', kind: 'PROP', label: 'P1', x: 80, y: 180, width: 52, height: 28, relationIds: ['r1'], segmentIds: ['s1'] },
    { id: 'r1', kind: 'REL', relation: 'S', x: 150, y: 110, width: 28, height: 28, relationIds: ['r1'], segmentIds: [] }
  ], edges: [{ from: 'p1', to: 'r1', arrow: true, lateral: false, relationIds: ['r1'] }] } as any
  const before = JSON.stringify(graph)
  const w = mount(GraphCanvas, { props: { graph, highlight: 'r1' } })
  expect(Number(w.get('[data-node="p1"] text').attributes('font-size'))).toBeGreaterThanOrEqual(14)
  await w.findAll('button').find(b => b.text() === '聚焦所选结构')!.trigger('click')
  expect(w.get('svg').attributes('viewBox')).not.toBe('0 0 400 240')
  expect(w.findAll('[data-node]')).toHaveLength(2)
  expect(JSON.stringify(graph)).toBe(before)
  await w.findAll('button').find(b => b.text() === '100%')!.trigger('click')
  expect(w.get('svg').attributes('viewBox')).toBe('0 0 400 240')
})
