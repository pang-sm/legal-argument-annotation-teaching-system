import { mount } from '@vue/test-utils'
import { expect, it } from 'vitest'
import { groupRelationRoots } from '@/utils/relationPresentation'
import AdjudicationEvidence from './AdjudicationEvidence.vue'
import AdjudicationPanes from './AdjudicationPanes.vue'

it('核对分组包含间接共享的命题，保留原根关系顺序', () => {
  expect(groupRelationRoots(['S(P:x,P2)', 'J(P3,P4)', 'M(P8,P9)', 'A(P4,S(P1,P5))'], new Map([['x', 1]])))
    .toEqual([['S(P1,P2)', 'J(P3,P4)', 'A(P4,S(P1,P5))'], ['M(P8,P9)']])
})

it('嵌套结构保持有向参数次序，命题选择回传真实序号', async () => {
  const w = mount(AdjudicationEvidence, {
    props: { expression: 'A(P3,S(P1,P2))', labels: new Map([[1, 'SF']]) }
  })
  expect(w.get('svg').text()).toContain('SF')
  await w.get('.node[role=button]').trigger('click')
  expect(w.emitted('select')).toEqual([[3]])
  await w.findAll('.switch button')[1].trigger('click')
  expect(w.findAll('.outline button').map(b => b.text())).toEqual(['反对','P3','支持','P1','P2'])
  await w.setProps({ expression: 'J(' + Array(600).fill('P1').join(',') + ')' })
  expect(w.find('svg').exists()).toBe(false)
  expect(w.get('code').text()).toContain('J(P1,P1')
})

it('三栏分隔条支持键盘调整和双击恢复', async () => {
  const w = mount(AdjudicationPanes, { props: { thirds: true } })
  const handles = w.findAll('[role=separator]')
  expect(handles).toHaveLength(2)
  await handles[0].trigger('keydown', { key: 'ArrowRight' })
  expect(handles[0].attributes('aria-valuenow')).toBe('28')
  expect(handles[1].attributes('aria-valuenow')).toBe('33')
  await handles[0].trigger('dblclick')
  expect(handles[0].attributes('aria-valuenow')).toBe('26')
})
