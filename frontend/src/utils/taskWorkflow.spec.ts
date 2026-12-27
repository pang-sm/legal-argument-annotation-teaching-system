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
