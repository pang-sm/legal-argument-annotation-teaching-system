import { describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import TaskListView from './TaskListView.vue'
import ResultView from './ResultView.vue'
import DemoLearnView from './DemoLearnView.vue'
import { api } from '@/api/client'

vi.mock('vue-router', () => ({
  useRoute: () => ({ params: { id: 't1' }, query: {} }),
  useRouter: () => ({ push: vi.fn() })
}))
vi.mock('@/api/client', () => ({
  api: { get: vi.fn(), post: vi.fn(), patch: vi.fn() },
  errorMessage: (e: Error) => e.message
}))
vi.mock('@/stores/session', () => ({
  hasRole: () => true,
  session: { user: { userId: 'u1', displayName: '测试员', roles: ['ANNOTATOR'] } }
}))
vi.mock('@/stores/toast', () => ({ toastError: vi.fn(), toastOk: vi.fn(), toastWarn: vi.fn() }))

const RouterLinkStub = { props: ['to'], template: '<a :href="to"><slot /></a>' }

describe('产品体验与交互精修回归', () => {
  it('任务列表区分待办主按钮与已完成次按钮，并支持关键字筛选与一键重置', async () => {
    const base = {
      kind: 'FORMAL', myRole: 'ANNOTATOR', canAnnotate: true, canAdjudicate: false,
      members: [], annotatorCount: 2, submittedCount: 0, unifiedConfirmed: true, pendingReviews: 0
    }
    const firstPage = {
      items: [
        { ...base, id: 'active-1', name: '买卖合同纠纷待标注', documentTitle: '甲诉乙', myDraftSubmitted: false, finalExists: false },
        { ...base, id: 'done-1', name: '已完结示范任务', kind: 'DEMO', demoState: 'PUBLISHED', documentTitle: '劳务合同', myDraftSubmitted: true, finalExists: true }
      ],
      page: 1,
      total: 2
    }
    vi.mocked(api.get).mockImplementation(async path =>
      path.includes('keyword=') ? { items: [], page: 1, total: 0 } : firstPage)
    const w = mount(TaskListView, { global: { stubs: { RouterLink: RouterLinkStub } } })
    await flushPromises()
    const actions = w.findAll('.task-primary-action')
    expect(actions[0].classes()).toContain('btn-primary')
    expect(actions[1].classes()).toContain('btn-ghost')

    await w.get('input[type="search"]').setValue('不存在的文书名')
    await vi.waitFor(() => expect(w.text()).toContain('当前筛选条件下没有匹配的任务'))
    expect(api.get).toHaveBeenCalledWith('/tasks?page=1&pageSize=20&keyword=' + encodeURIComponent('不存在的文书名'))
    expect(w.findAll('.task-entry')).toHaveLength(0)
    await w.get('button').trigger('click')
    await flushPromises()
    const resetBtn = w.findAll('button').find((b) => b.text() === '重置筛选条件')!
    await resetBtn.trigger('click')
    await flushPromises()
    expect(api.get).toHaveBeenLastCalledWith('/tasks?page=1&pageSize=20')
    expect(w.findAll('.task-entry')).toHaveLength(2)
    w.unmount()
  })

  it('成果页点击论证图命题节点后立即联动展示完整原文与定位按钮', async () => {
    vi.mocked(api.get).mockImplementation(async (path: string) => {
      if (path === '/tasks/t1') return { id: 't1', name: '成果任务', kind: 'DEMO', guideVersionCode: 'v1.2', publishedDemoId: 's1', canAnnotate: true } as never
      if (path === '/tasks/t1/snapshots') return [{ snapshotId: 's1', ownerName: '示范', sourceKind: 'DEMO', submittedAt: '2026-12-30T00:00:00Z', contentHash: 'abc', valid: true }] as never
      if (path.startsWith('/tasks/t1/exports')) return { items: [], page: 1, total: 0 } as never
      if (path === '/tasks/t1/results/s1') {
        return {
          valid: true,
          warnings: [],
          result: {
            document: { documentType: 'ORDINARY', title: '测试文书' },
            guide: { versionCode: 'v1.2' },
            provenance: { sourceKind: 'DEMO', contentHash: 'abc' },
            segmentation: { segments: [{ segmentId: 'seg-1', ordinal: 1, startCp: 0, endCp: 10, quote: '涉案合同依法成立并生效。' }] },
            elements: [{ segmentId: 'seg-1', labelCode: 'SM' }],
            relationNodes: [],
            roots: [],
            expressions: []
          },
          graph: {
            width: 320,
            height: 160,
            nodes: [{ id: 'n1', kind: 'PROP', label: 'P1', x: 100, y: 80, width: 56, height: 32, segmentIds: ['seg-1'], relationIds: [] }],
            edges: []
          }
        } as never
      }
      return [] as never
    })
    const w = mount(ResultView, { global: { stubs: { RouterLink: RouterLinkStub } } })
    await flushPromises()
    expect(w.find('.result-graph-showcase').exists()).toBe(true)
    await w.get('.arg-svg .node').trigger('click')
    expect(w.get('.result-selected-seg').text()).toContain('涉案合同依法成立并生效。')
    expect(w.get('.result-selected-seg').text()).toContain('SM')
    w.unmount()
  })

  it('DEMO 示范学习步骤 4 点击命题节点后展示对应原文与要素标签', async () => {
    vi.mocked(api.get).mockImplementation(async (path: string) => {
      if (path === '/demo-samples') return [{ id: 'd1', name: '示范案例一', documentTitle: '合同案', guideVersionCode: 'v1.2', publishedDemoId: 'snap1' }] as never
      if (path === '/tasks/d1/unified-segments') return [{ segmentId: 'seg-1', ordinal: 1, startCp: 0, endCp: 8, quote: '被告构成根本违约。' }] as never
      if (path === '/tasks/d1/results/snap1') {
        return {
          result: { elements: [{ segmentId: 'seg-1', labelCode: 'SM' }], relationNodes: [], roots: [], expressions: [] },
          graph: {
            width: 320,
            height: 160,
            nodes: [{ id: 'n1', kind: 'PROP', label: 'P1', x: 100, y: 80, width: 56, height: 32, segmentIds: ['seg-1'], relationIds: [] }],
            edges: []
          }
        } as never
      }
      return [] as never
    })
    const w = mount(DemoLearnView, { global: { stubs: { RouterLink: RouterLinkStub } } })
    await flushPromises()
    const step4 = w.findAll('.step-chip').find((b) => b.text().includes('论证图示'))!
    await step4.trigger('click')
    await w.get('.arg-svg .node').trigger('click')
    expect(w.text()).toContain('所选命题 · P1')
    expect(w.text()).toContain('被告构成根本违约。')
    w.unmount()
  })
})
