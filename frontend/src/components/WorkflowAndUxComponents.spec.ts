import { describe, expect, it } from 'vitest'
import { mount } from '@vue/test-utils'
import TaskWorkflowProgress from './TaskWorkflowProgress.vue'
import DecisionProgress from './DecisionProgress.vue'
import DecisionHistoryTimeline from './DecisionHistoryTimeline.vue'
import ReviewStatusPanel from './ReviewStatusPanel.vue'
import TeachingFeedbackSummary from './TeachingFeedbackSummary.vue'
import TeachingSummaryHotspots from './TeachingSummaryHotspots.vue'
import type { DecisionView, FeedbackView, SummaryView, TaskView } from '@/api/types'

const routerLinkStub = { props: ['to'], template: '<a :href="typeof to === \'string\' ? to : to.path"><slot /></a>' }

describe('专业体验新增展示组件', () => {
  it('TaskWorkflowProgress 渲染阶段状态符号、阻断说明与下一步入口', () => {
    const task: TaskView = {
      id: 't-1',
      name: '合同纠纷任务',
      kind: 'FORMAL',
      demoState: null,
      documentType: 'ORDINARY',
      documentTitle: '示例文书',
      answerPublic: false,
      guideVersionId: 'g1',
      guideVersionCode: 'v1.2',
      scopeId: 's1',
      scopeStartCp: 0,
      scopeEndCp: 50,
      reasonLengthCp: 50,
      myRole: 'ADJUDICATOR',
      revision: 1,
      unifiedConfirmed: true,
      finalExists: false,
      annotatorCount: 2,
      submittedCount: 2,
      pendingReviews: 1,
      canAnnotate: false,
      canAdjudicate: true,
      members: [],
      createdAt: '2026-12-01T00:00:00Z'
    }
    const w = mount(TaskWorkflowProgress, {
      props: { task, showSummary: true },
      global: { stubs: { RouterLink: routerLinkStub } }
    })
    expect(w.text()).toContain('专家复核（条件）')
    expect(w.text()).toContain('受阻说明')
    expect(w.text()).toContain('处理专家复核事项')
    expect(w.find('.twp-step.is-blocked').exists()).toBe(true)
    w.unmount()
  })

  it('DecisionProgress 支持筛选模式切换与上一处/下一处分歧事件', async () => {
    const w = mount(DecisionProgress, {
      props: {
        totalSegments: 6,
        decidedCount: 2,
        diffCount: 3,
        undecidedCount: 4,
        undecidedDiffCount: 2,
        filterMode: 'all',
        activeDiffPosition: 1,
        totalNavigableDiffs: 3,
        hasActiveSegment: true
      }
    })
    expect(w.text()).toContain('已裁定 2 / 6')
    expect(w.text()).toContain('1 / 3')

    await w.findAll('button').find((b) => b.text().includes('仅看分歧片段'))!.trigger('click')
    expect(w.emitted('update:filterMode')?.[0]).toEqual(['diff'])

    await w.findAll('button').find((b) => b.text().includes('仅看未裁定'))!.trigger('click')
    expect(w.emitted('update:filterMode')?.[1]).toEqual(['undecided'])

    await w.findAll('button').find((b) => b.text() === '下一处分歧')!.trigger('click')
    expect(w.emitted('next-diff')).toHaveLength(1)

    await w.findAll('button').find((b) => b.text() === '返回当前片段')!.trigger('click')
    expect(w.emitted('locate-active')).toHaveLength(1)
    w.unmount()
  })

  it('DecisionHistoryTimeline 按真实数据筛选当前有效、撤销与历史轮决定', async () => {
    const decisions: DecisionView[] = [
      {
        id: 'd1',
        targetKind: 'ELEMENT',
        targetKey: 's1',
        action: 'ADOPT',
        sourceSnapshotId: 'snap-a',
        reason: '采纳标注员 A 的事实判断',
        decidedBy: 'adj-1',
        createdAt: '2026-12-09T10:00:00Z'
      },
      {
        id: 'd2',
        targetKind: 'ELEMENT',
        targetKey: 's2',
        action: 'REVOKE',
        reason: '撤销前序重标',
        decidedBy: 'adj-1',
        createdAt: '2026-12-09T10:05:00Z',
        previousDecisionId: 'd0'
      },
      {
        id: 'd-old',
        targetKind: 'ELEMENT',
        targetKey: 's1',
        action: 'RELABEL',
        reason: '上一比较轮重标记录',
        decidedBy: 'adj-1',
        createdAt: '2026-12-08T10:00:00Z'
      }
    ]
    const w = mount(DecisionHistoryTimeline, {
      props: {
        decisions,
        activeIds: new Set(['d1', 'd2']),
        revokedIds: new Set<string>(),
        resolveTarget: (_k, key) => `要素 ${key}`,
        resolveSource: (id) => (id === 'snap-a' ? '标注员 A' : '裁定者'),
        resolveAction: (a) => ({ ADOPT: '采纳', REVOKE: '撤销', RELABEL: '重标' }[a] ?? a),
        formatTime: (v) => v ?? '—'
      }
    })
    expect(w.findAll('.dht-item')).toHaveLength(3)
    await w.findAll('button').find((b) => b.text().includes('当前有效'))!.trigger('click')
    expect(w.findAll('.dht-item')).toHaveLength(1)
    expect(w.text()).toContain('采纳标注员 A 的事实判断')

    await w.findAll('button').find((b) => b.text().includes('历史比较轮'))!.trigger('click')
    expect(w.findAll('.dht-item')).toHaveLength(1)
    expect(w.text()).toContain('上一比较轮重标记录')
    w.unmount()
  })

  it('ReviewStatusPanel 清晰表达阻断条件并提供返回对应区域的快捷入口', async () => {
    const w = mount(ReviewStatusPanel, {
      props: {
        taskId: 't1',
        taskKind: 'FORMAL',
        decidedElementCount: 2,
        totalSegments: 4,
        hasRoundOrOpenRelations: true,
        openRelationCount: 1,
        warnings: [],
        unresolvedReviews: 1,
        resolvedReviews: 0,
        roundBlocked: false,
        graphConfirmed: false,
        busy: false
      },
      global: { stubs: { RouterLink: routerLinkStub } }
    })
    expect(w.text()).toContain('当前无法最终确认')
    expect(w.findAll('button').find((b) => b.text() === '最终确认并生成结果')?.attributes('disabled')).toBeDefined()

    await w.findAll('button').find((b) => b.text() === '处理专家复核')!.trigger('click')
    expect(w.emitted('go-tab')?.[0]).toEqual(['review'])

    await w.findAll('button').find((b) => b.text() === '前往关系裁定')!.trigger('click')
    expect(w.emitted('go-tab')?.[1]).toEqual(['relation'])
    w.unmount()
  })

  it('TeachingFeedbackSummary 区分要素/关系及误标/漏标并支持筛选', async () => {
    const items: FeedbackView[] = [
      { itemKey: 'S1', dimension: 'ELEMENT_LABEL', expected: 'GM-L', actual: 'GM-L', correct: true, difference: '一致', guideRef: '§4.2', answerKeyId: 'k1', answerVersion: 1, answerStatus: 'ANSWERED' },
      { itemKey: 'S2', dimension: 'ELEMENT_LABEL', expected: 'SF', actual: 'SM', correct: false, difference: '误标', guideRef: '§4.2', answerKeyId: 'k1', answerVersion: 1, answerStatus: 'ANSWERED' },
      { itemKey: 'S3', dimension: 'ELEMENT_LABEL', expected: 'SF', actual: '（未标注）', correct: false, difference: '漏标', guideRef: '§4.2', answerKeyId: 'k1', answerVersion: 1, answerStatus: 'NOT_ANSWERED' },
      { itemKey: 'S(P:S2,P:S4)', dimension: 'RELATION_KEY', expected: 'S(P:S2,P:S4)', actual: '', correct: false, difference: '未作答', guideRef: '§5.1', answerKeyId: 'k1', answerVersion: 1, answerStatus: 'NOT_ANSWERED' }
    ]
    const w = mount(TeachingFeedbackSummary, {
      props: { items, filter: 'all' }
    })
    expect(w.text()).toContain('1 / 3 项一致')
    expect(w.text()).toContain('0 / 1 项一致')
    expect(w.text()).toContain('误标 1 项 · 漏标 2 项')

    await w.findAll('button').find((b) => b.text().includes('仅看漏标'))!.trigger('click')
    expect(w.emitted('update:filter')?.[0]).toEqual(['omitted'])
    w.unmount()
  })

  it('TeachingSummaryHotspots 基于真实汇总统计班级高频错漏项', () => {
    const summary: SummaryView = {
      activityId: 'a1',
      activityName: '课堂练习',
      memberCount: 2,
      submittedCount: 1,
      historicalSubmittedCount: 1,
      formerRows: [],
      note: '',
      rows: [
        {
          learnerId: 'u1',
          displayName: '陈同学',
          state: 'SUBMITTED',
          correct: 1,
          comparable: 3,
          differences: [
            { itemKey: 'S2', dimension: 'ELEMENT_LABEL', expected: 'SF', actual: 'SM', correct: false, difference: '不同', guideRef: '§4.2', answerKeyId: 'k', answerVersion: 1, answerStatus: 'ANSWERED' },
            { itemKey: 'S3', dimension: 'ELEMENT_LABEL', expected: 'SF', actual: '（未标注）', correct: false, difference: '未作答', guideRef: '§4.2', answerKeyId: 'k', answerVersion: 1, answerStatus: 'NOT_ANSWERED' }
          ]
        },
        {
          learnerId: 'u2',
          displayName: '周同学',
          state: 'NOT_SUBMITTED',
          differences: []
        }
      ]
    }
    const w = mount(TeachingSummaryHotspots, {
      props: { summary, guideVersionId: 'g1', guideRefLabel: (r) => r },
      global: { stubs: { RouterLink: routerLinkStub } }
    })
    expect(w.text()).toContain('已提交 1 人 · 未提交 1 人')
    expect(w.text()).toContain('要素差异 2 人次')
    expect(w.text()).toContain('高频差异与漏标题目')
    expect(w.text()).toContain('要素类型题 · 片段 S2')
    w.unmount()
  })
})
