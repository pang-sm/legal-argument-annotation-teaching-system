import { describe, expect, it } from 'vitest'
import { deriveTaskWorkflow } from './taskWorkflow'
import type { TaskView } from '@/api/types'

function makeTask(overrides: Partial<TaskView> = {}): TaskView {
  return {
    id: 'task-1',
    name: '测试案件标注任务',
    kind: 'FORMAL',
    demoState: null,
    documentType: 'ORDINARY',
    documentTitle: '示例裁判文书',
    answerPublic: false,
    guideVersionId: 'g1',
    guideVersionCode: 'v1.2',
    scopeId: 's1',
    scopeStartCp: 0,
    scopeEndCp: 100,
    reasonLengthCp: 100,
    myRole: 'ADJUDICATOR',
    revision: 1,
    activeSegId: null,
    currentFinalId: null,
    publishedDemoId: null,
    demoPreparedId: null,
    demoPreparedRevision: null,
    unifiedConfirmed: false,
    finalExists: false,
    annotatorCount: 2,
    submittedCount: 0,
    pendingReviews: 0,
    canAnnotate: false,
    canAdjudicate: true,
    members: [],
    createdAt: '2026-12-01T10:00:00Z',
    ...overrides
  }
}

describe('deriveTaskWorkflow', () => {
  it('正式任务未统一切割时标记切割为当前阶段且明确阻断原因', () => {
    const wf = deriveTaskWorkflow(makeTask({ unifiedConfirmed: false }))
    expect(wf.steps.find((s) => s.key === 'segment')?.state).toBe('current')
    expect(wf.steps.find((s) => s.key === 'annotate')?.state).toBe('pending')
    expect(wf.steps.find((s) => s.key === 'final')?.state).toBe('pending')
    expect(wf.blockerReason).toContain('尚未确认统一切割')
    expect(wf.nextAction?.to).toBe('/tasks/task-1/adjudication')
  })

  it('正式任务存在待专家复核时将专家复核与最终成果标记为受阻', () => {
    const wf = deriveTaskWorkflow(
      makeTask({
        unifiedConfirmed: true,
        submittedCount: 2,
        pendingReviews: 2
      })
    )
    expect(wf.statusTone).toBe('blocked')
    expect(wf.steps.find((s) => s.key === 'review')?.state).toBe('blocked')
    expect(wf.steps.find((s) => s.key === 'final')?.state).toBe('blocked')
    expect(wf.blockerReason).toContain('2 项待专家复核')
  })

  it('正式任务比较轮来源失效时标记裁定阶段受阻而不伪造完成态', () => {
    const wf = deriveTaskWorkflow(
      makeTask({ unifiedConfirmed: true, submittedCount: 2 }),
      { roundBlocked: true }
    )
    expect(wf.statusTone).toBe('blocked')
    expect(wf.steps.find((s) => s.key === 'adjudicate')?.state).toBe('blocked')
    expect(wf.steps.find((s) => s.key === 'final')?.state).toBe('blocked')
    expect(wf.blockerReason).toContain('来源失效')
  })

  it('正式任务已完成最终确认时专家复核标记为不适用（无未决争议）且最终成果完成', () => {
    const wf = deriveTaskWorkflow(
      makeTask({
        unifiedConfirmed: true,
        submittedCount: 2,
        finalExists: true,
        currentFinalId: 'final-1'
      })
    )
    expect(wf.statusTone).toBe('ok')
    expect(wf.steps.find((s) => s.key === 'review')?.state).toBe('na')
    expect(wf.steps.find((s) => s.key === 'final')?.state).toBe('done')
    expect(wf.nextAction?.to).toBe('/tasks/task-1/result')
  })

  it('示范任务与正式任务采用不同流程，并正确表达已退回与已发布状态', () => {
    const rejected = deriveTaskWorkflow(
      makeTask({
        kind: 'DEMO',
        demoState: 'REJECTED',
        unifiedConfirmed: true,
        annotatorCount: 1,
        submittedCount: 1,
        demoPreparedId: 'prep-1',
        myRole: 'MANAGER',
        canAdjudicate: false
      })
    )
    expect(rejected.steps.some((s) => s.key === 'publish')).toBe(true)
    expect(rejected.steps.find((s) => s.key === 'publish')?.state).toBe('invalidated')
    expect(rejected.blockerReason).toContain('已退回')

    const published = deriveTaskWorkflow(
      makeTask({
        kind: 'DEMO',
        demoState: 'PUBLISHED',
        unifiedConfirmed: true,
        annotatorCount: 1,
        submittedCount: 1,
        publishedDemoId: 'pub-1',
        finalExists: true
      })
    )
    expect(published.statusTone).toBe('ok')
    expect(published.steps.find((s) => s.key === 'publish')?.state).toBe('done')
  })
})

describe('按任务来源与本人进度解释流程', () => {
  it('三人中两人提交即可准备冻结，尚未冻结且要素不全时不显示图示复核已开放', () => {
    const wf = deriveTaskWorkflow(makeTask({ unifiedConfirmed: true, annotatorCount: 3, submittedCount: 2 }),
      { hasComparisonRound: false, totalSegments: 3, decidedElementCount: 1, openRelationCount: 0 })
    expect(wf.steps.find(s => s.key === 'adjudicate')?.state).toBe('current')
    expect(wf.steps.find(s => s.key === 'graph')?.state).toBe('pending')
    expect(wf.remainingSummary).not.toContain('尚需')
  })

  it('已冻结轮不因当下作者离组倒退到待提交，只有来源失效才提示重建', () => {
    const task = makeTask({ unifiedConfirmed: true, submittedCount: 1, comparisonRoundState: 'FROZEN' })
    const frozen = deriveTaskWorkflow(task)
    expect(frozen.steps.find(s => s.key === 'annotate')?.state).toBe('done')
    expect(frozen.steps.find(s => s.key === 'adjudicate')?.detail).toContain('已冻结')
    expect(frozen.remainingSummary).not.toContain('尚需')
    const blocked = deriveTaskWorkflow({ ...task, comparisonRoundState: 'BLOCKED', currentFinalId: 'old', finalExists: true },
      { graphConfirmed: true })
    expect(blocked.statusTone).toBe('blocked')
    expect(blocked.steps.find(s => s.key === 'graph')?.state).toBe('blocked')
    expect(blocked.steps.find(s => s.key === 'final')?.state).toBe('blocked')
    expect(blocked.nextAction?.label).toContain('重建')
  })

  it('本人提交后不再提示再次提交，仍未交的第三人保有独立工作入口', () => {
    const task = makeTask({ myRole: 'ANNOTATOR', canAnnotate: true, canAdjudicate: false, myProposalState: 'SUBMITTED' })
    expect(deriveTaskWorkflow(task).nextAction?.label).not.toContain('继续')
    const returned = deriveTaskWorkflow({ ...task, myProposalState: 'RETURNED' })
    expect(returned.steps.find(s => s.key === 'segment')?.state).toBe('invalidated')
    expect(returned.blockerReason).toContain('退回')
    const done = deriveTaskWorkflow({ ...task, unifiedConfirmed: true, submittedCount: 1, myDraftSubmitted: true })
    expect(done.nextAction?.label).not.toContain('继续')
    const pending = deriveTaskWorkflow({ ...task, unifiedConfirmed: true, annotatorCount: 3, submittedCount: 2, myDraftSubmitted: false })
    expect(pending.nextAction?.label).toContain('继续')
  })

  it('DEMO 已提审不代表已确认示范稿，公开示范的隐藏计数也不表示未完成', () => {
    const pending = deriveTaskWorkflow(makeTask({ kind: 'DEMO', demoState: 'IN_REVIEW', unifiedConfirmed: true, submittedCount: 1 }))
    expect(pending.completedSummary).not.toContain('示范稿已确认')
    expect(pending.steps.find(s => s.key === 'publish')?.state).not.toBe('current')
    expect(pending.nextAction?.to).toBe('/tasks/task-1/adjudication')
    const sample = deriveTaskWorkflow(makeTask({ kind: 'DEMO', demoState: 'PUBLISHED', publishedDemoId: 'pub', unifiedConfirmed: true,
      finalExists: true, myRole: 'VIEWER', canAdjudicate: false, annotatorCount: 0, submittedCount: 0 }))
    expect(sample.steps.find(s => s.key === 'annotate')?.state).toBe('done')
    expect(sample.steps.some(s => s.detail?.includes('0 /'))).toBe(false)
    expect(sample.nextAction?.to).toBe('/demo')
  })
})
