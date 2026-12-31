import { flushPromises, mount } from '@vue/test-utils'
import { expect, it, vi } from 'vitest'
import GraphCanvas from './GraphCanvas.vue'
import type { GraphView } from '@/api/types'

const graph: GraphView = {
  width: 1100, height: 750, layered: true, edges: [],
  nodes: [{ id: 'p', kind: 'PROP', label: 'P1', x: 720, y: 440, width: 56, height: 32,
    segmentIds: ['seg'], relationIds: ['r'] }]
}

function pointer(target: Element, type: string, id: number, x: number, y: number) {
  const event = new MouseEvent(type, { bubbles: true, button: 0, clientX: x, clientY: y })
  Object.defineProperty(event, 'pointerId', { value: id })
  target.dispatchEvent(event)
}

it('背景平移锁定发起指针，跨节点释放不会选中命题，随后正常点击可用', async () => {
  const w = mount(GraphCanvas, { props: { graph } })
  const area = w.get('.svg-wrap').element as HTMLElement
  const prop = w.get('[data-node="p"]')
  area.setPointerCapture = vi.fn()
  area.hasPointerCapture = vi.fn(() => true)
  area.releasePointerCapture = vi.fn()
  pointer(area, 'pointerdown', 3, 90, 80)
  pointer(area, 'pointermove', 4, 10, 20)
  expect(area.scrollLeft).toBe(0)
  pointer(area, 'pointerup', 4, 10, 20)
  pointer(prop.element, 'pointermove', 3, 30, 40)
  expect([area.scrollLeft, area.scrollTop]).toEqual([60, 40])
  expect(area.setPointerCapture).toHaveBeenCalledWith(3)
  pointer(prop.element, 'pointerup', 3, 30, 40)
  prop.element.dispatchEvent(new MouseEvent('click', { bubbles: true, detail: 1 }))
  expect(w.emitted('select-segment')).toBeUndefined()
  pointer(prop.element, 'pointerdown', 3, 30, 40)
  pointer(prop.element, 'pointerup', 3, 30, 40)
  prop.element.dispatchEvent(new MouseEvent('click', { bubbles: true, detail: 1 }))
  expect(w.emitted('select-segment')).toEqual([['seg']])
  expect(area.releasePointerCapture).toHaveBeenCalledWith(3)
  w.unmount()
})

it('定位按缩放后的实际节点中心、既有滚动位置和容器偏移计算，不重置倍率', async () => {
  const w = mount(GraphCanvas, { props: { graph, selectedSegmentId: 'seg' } })
  const area = w.get('.svg-wrap').element as HTMLElement
  Object.defineProperties(area, { clientWidth: { value: 400 }, clientHeight: { value: 260 } })
  area.scrollLeft = 150
  area.scrollTop = 80
  area.scrollTo = vi.fn()
  area.getBoundingClientRect = () => new DOMRect(40, 50, 400, 260)
  w.get('[data-node="p"]').element.getBoundingClientRect = () => new DOMRect(771, 516, 70, 40)
  await w.findAll('button').find(b => b.text() === '125%')!.trigger('click')
  await w.findAll('button').find(b => b.text() === '定位当前命题')!.trigger('click')
  await flushPromises()
  expect(w.get('svg').attributes('width')).toBe('1375')
  expect(area.scrollTo).toHaveBeenCalledWith(expect.objectContaining({ left: 716, top: 436 }))
  w.unmount()
})
