import { describe, expect, it } from 'vitest'
import { taskStages } from './task'
import type { TaskView } from '@/api/types'

function task(overrides: Partial<TaskView>): TaskView {
  return {
    id: 't1',
    name: '任务',
    kind: 'FORMAL',
    demoState: null,
    documentType: 'ORDINARY',
    documentTitle: '案例',
    answerPublic: false,
    guideVersionId: 'g1',
    guideVersionCode: 'v1.2',
    scopeId: 's1',
    scopeStartCp: 0,
    scopeEndCp: 10,
    reasonLengthCp: 10,
    myRole: 'ANNOTATOR',
    revision: 0,
    activeSegId: null,
    currentFinalId: null,
    unifiedConfirmed: false,
    finalExists: false,
    annotatorCount: 2,
    submittedCount: 0,
    pendingReviews: 0,
    canAnnotate: true,
    canAdjudicate: false,
    members: [],
    createdAt: new Date().toISOString(),
    ...overrides
  }
}

describe('任务阶段状态', () => {
  it('未统一切割时后续阶段均为等待', () => {
    const stages = taskStages(task({}))
    expect(stages.map((stage) => stage.state)).toEqual(['wait', 'wait', 'wait', 'wait'])
  })

  it('部分提交显示为进行中', () => {
    const stages = taskStages(task({ unifiedConfirmed: true, submittedCount: 1 }))
    expect(stages[1].state).toBe('half')
  })

  it('全部提交且已有最终结果时显示完成', () => {
    const stages = taskStages(
      task({ unifiedConfirmed: true, submittedCount: 2, finalExists: true })
    )
    expect(stages.map((stage) => stage.state)).toEqual(['ok', 'ok', 'ok', 'ok'])
  })

  it('存在未决复核时裁定阶段标记为待处理', () => {
    const stages = taskStages(task({ unifiedConfirmed: true, submittedCount: 2, pendingReviews: 1 }))
    expect(stages[2].state).toBe('half')
  })
})
