import type { TaskView } from '@/api/types'
import { demoStateLabel, roleLabel, taskKindLabel } from './task'

export type WorkflowStepState = 'done' | 'current' | 'pending' | 'blocked' | 'invalidated' | 'na'

export interface WorkflowStep {
  key: string
  label: string
  state: WorkflowStepState
  stateText: string
  detail?: string
}

export interface WorkflowContextExtra {
  roundBlocked?: boolean
  hasComparisonRound?: boolean
  graphConfirmed?: boolean
  openRelationCount?: number
  decidedElementCount?: number
  totalSegments?: number
  staleSegmentation?: boolean
  proposalState?: string | null
  hasProposalFeedback?: boolean
  draftSubmitted?: boolean
}

export interface TaskNextActionGuide {
  label: string
  to: string
  hint: string
}

export interface TaskWorkflowSummary {
  kindLabel: string
  currentStageLabel: string
  statusTone: 'ok' | 'active' | 'warn' | 'blocked' | 'neutral'
  completedSummary: string
  remainingSummary: string
  blockerReason: string | null
  roleDuty: string
  nextAction: TaskNextActionGuide | null
  steps: WorkflowStep[]
}

const STATE_TEXT: Record<WorkflowStepState, string> = {
  done: '已完成',
  current: '当前阶段',
  pending: '待处理',
  blocked: '受阻',
  invalidated: '已退回 / 失效',
  na: '不适用'
}

function step(key: string, label: string, state: WorkflowStepState, detail?: string): WorkflowStep {
  return { key, label, state, stateText: STATE_TEXT[state], detail }
}

function roleDutyText(task: TaskView): string {
  switch (task.myRole) {
    case 'ANNOTATOR':
      return task.kind === 'DEMO'
        ? '负责示范切割提案及单人要素与关系准备'
        : '负责独立文本切割与双人盲标（要素与关系）'
    case 'ADJUDICATOR':
      return task.kind === 'DEMO'
        ? '负责确认统一切割、核验示范稿并审核发布'
        : '负责一致性校验、冻结比较轮、差异裁定与最终确认'
    case 'MANAGER':
      return task.kind === 'DEMO'
        ? '负责任务成员配置、提交示范审核与成果导出'
        : '负责任务成员配置、进度跟踪与成果导出'
    default:
      return `${roleLabel(task.myRole)}（只读查看）`
  }
}

export function isTaskCompleted(task: TaskView): boolean {
  return task.kind === 'DEMO' ? task.demoState === 'PUBLISHED'
    : !!task.currentFinalId && task.finalExists && task.comparisonRoundState !== 'BLOCKED'
}

export function canPublishDemo(task: TaskView): boolean {
  return task.kind === 'DEMO' && task.canAdjudicate && task.demoState === 'IN_REVIEW'
    && !!task.activeSegId && !!task.demoPreparedId && task.demoPreparedRevision != null
}

function deriveDemoWorkflow(task: TaskView, extra: WorkflowContextExtra): TaskWorkflowSummary {
  const unified = task.unifiedConfirmed
  const published = task.demoState === 'PUBLISHED' && !!task.publishedDemoId
  const demoDraftConfirmed = published || !!task.demoPreparedId
  const preparedSubmitted = demoDraftConfirmed || task.submittedCount > 0 || Boolean(extra.draftSubmitted)
  const rawInReview = task.demoState === 'IN_REVIEW'
  const inReview = rawInReview && demoDraftConfirmed
  const rejected = task.demoState === 'REJECTED'
  const hasPendingReviews = task.pendingReviews > 0

  const segState: WorkflowStepState = unified
    ? 'done'
    : extra.hasProposalFeedback
      ? 'invalidated'
      : 'current'

  const annotateState: WorkflowStepState = !unified
    ? 'pending'
    : extra.staleSegmentation
      ? 'invalidated'
      : preparedSubmitted
        ? 'done'
        : 'current'

  const adjudicateState: WorkflowStepState = !unified
    ? 'pending'
    : !preparedSubmitted && !demoDraftConfirmed
      ? 'pending'
      : hasPendingReviews
        ? 'blocked'
        : demoDraftConfirmed
          ? 'done'
          : 'current'

  const reviewState: WorkflowStepState = hasPendingReviews
    ? 'blocked'
    : published || demoDraftConfirmed
      ? 'na'
      : 'pending'

  const publishState: WorkflowStepState = published
    ? 'done'
    : rejected
      ? 'invalidated'
      : demoDraftConfirmed
        ? 'current'
        : 'pending'

  const steps: WorkflowStep[] = [
    step('create', '创建与分配', 'done', task.myRole === 'VIEWER' ? undefined : `${task.annotatorCount} 名准备人员`),
    step('segment', '示范切割统一', segState, unified ? '已确认统一切割' : '等待确认统一切割'),
    step(
      'annotate',
      '示范标注准备',
      annotateState,
      demoDraftConfirmed ? '示范标注已完成' : unified ? `已提交 ${task.submittedCount} / ${task.annotatorCount}` : '待统一切割后开放'
    ),
    step(
      'adjudicate',
      '示范稿核验确认',
      adjudicateState,
      demoDraftConfirmed
        ? '示范稿已确认'
        : hasPendingReviews
          ? `${task.pendingReviews} 项待专家复核`
          : extra.graphConfirmed
            ? '图示已复核，待确认示范稿'
            : '待审核人核对要素与图示'
    ),
    ...(hasPendingReviews ? [step('expert-review', '专家复核', reviewState, `${task.pendingReviews} 项待登记意见`)] : []),
    step(
      'publish',
      '审核发布教学',
      publishState,
      published
        ? '已发布至 DEMO 示范学习'
        : rejected
          ? '已退回修改，需修订后重提审核'
          : inReview
            ? '已提交审核，待审核人发布'
            : rawInReview
              ? '审核中（待先完成示范稿最终确认）'
              : demoDraftConfirmed
                ? '待任务创建者提交审核'
                : '待确认示范稿'
    )
  ]

  let currentStageLabel = '准备示范切割'
  let statusTone: TaskWorkflowSummary['statusTone'] = 'active'
  let blockerReason: string | null = null
  let remainingSummary = ''
  let completedSummary = '已创建任务并配置成员'

  if (published) {
    currentStageLabel = '已发布至 DEMO 示范学习'
    statusTone = 'ok'
    completedSummary = '切割、示范标注、示范稿确认与审核发布均已完成'
    remainingSummary = '可供教师创建教学活动或全员研读'
  } else if (hasPendingReviews) {
    currentStageLabel = '专家复核（阻断确认）'
    statusTone = 'blocked'
    blockerReason = `存在 ${task.pendingReviews} 项待专家复核争议，完成意见登记前无法确认示范稿。`
    completedSummary = '已完成统一切割与示范标注'
    remainingSummary = `登记 ${task.pendingReviews} 项专家复核意见并完成示范稿确认`
  } else if (rejected) {
    currentStageLabel = '审核退回 · 需修订'
    statusTone = 'warn'
    blockerReason = '示范发布审核已退回，请核对修改意见并在确认新示范稿后重新提交审核。'
    completedSummary = unified ? '已完成统一切割' : '已创建任务'
    remainingSummary = '修订示范稿后重新提交审核'
  } else if (inReview) {
    currentStageLabel = '审核中 · 待人工审核发布'
    statusTone = 'active'
    completedSummary = '示范稿已最终确认并已提交审核'
    remainingSummary = '等待指定审核人审核通过并发布'
  } else if (demoDraftConfirmed) {
    currentStageLabel = '示范稿已最终确认 · 待提交审核'
    statusTone = 'active'
    completedSummary = '统一切割、示范标注与示范稿最终确认已完成'
    remainingSummary = '由任务创建者提交发布审核'
  } else if (!unified) {
    currentStageLabel = rawInReview ? '审核中 · 待示范文本切割' : '示范文本切割'
    statusTone = extra.hasProposalFeedback ? 'warn' : 'active'
    blockerReason = extra.hasProposalFeedback
      ? '切割提案已收到退修意见，需修订并重新提交。'
      : '尚未确认统一切割，要素、关系与图示阶段暂未开放。'
    remainingSummary = extra.proposalState === 'SUBMITTED' && !extra.hasProposalFeedback
      ? '本人提案已提交，等待审核人确认统一切割' : '提交切割提案并由审核人确认统一切割'
  } else if (!preparedSubmitted) {
    currentStageLabel = rawInReview ? '审核中 · 待示范标注准备' : '示范标注准备'
    statusTone = extra.staleSegmentation ? 'warn' : 'active'
    blockerReason = extra.staleSegmentation ? '统一切割已更新，原草稿已失效，请基于当前切割重新标注。' : null
    completedSummary = '已确认统一切割'
    remainingSummary = '完成示范要素与关系标注并提交'
  } else {
    currentStageLabel = rawInReview ? '审核中 · 待示范稿最终确认' : '示范稿核验与图示复核'
    statusTone = 'active'
    completedSummary = '已完成统一切割与示范标注提交'
    remainingSummary = rawInReview
      ? '已处于审核中，需先由指定审核人完成示范稿最终确认后方可审核发布'
      : '由审核人核对要素、关系与图示并完成示范稿最终确认'
  }

  let nextAction: TaskNextActionGuide | null = null
  if (published && task.myRole === 'VIEWER') {
    nextAction = { label: '前往示范学习', to: '/demo', hint: '在示范学习中研读已发布示范' }
  } else if (published) {
    nextAction = { label: '查看示范成果与导出', to: `/tasks/${task.id}/result`, hint: '已发布示范，可导出 JSON/SVG 或在教学活动建课' }
  } else if (task.canAdjudicate && hasPendingReviews) {
    nextAction = { label: '前往处理专家复核', to: `/tasks/${task.id}/adjudication`, hint: `解除 ${task.pendingReviews} 项待复核阻断` }
  } else if (!unified && task.canAnnotate && extra.hasProposalFeedback) {
    nextAction = { label: '修订切割提案', to: `/tasks/${task.id}/workbench`, hint: '按退修意见创建修订草稿' }
  } else if (!unified && task.canAnnotate && extra.proposalState === 'SUBMITTED') {
    nextAction = { label: '查看已提交的切割提案', to: `/tasks/${task.id}/workbench`, hint: '等待审核人确认统一切割' }
  } else if (!unified && task.canAnnotate) {
    nextAction = { label: '编制并提交切割提案', to: `/tasks/${task.id}/workbench`, hint: '完成段落切割后交审核人统一确认' }
  } else if (!unified && task.canAdjudicate) {
    nextAction = { label: '核对并确认统一切割', to: `/tasks/${task.id}/adjudication`, hint: 'DEMO 示范不适用 80% 一致率门槛' }
  } else if (!preparedSubmitted && task.canAnnotate) {
    nextAction = { label: '继续示范要素与关系标注', to: `/tasks/${task.id}/workbench`, hint: '提交后交审核人核验示范稿' }
  } else if (!demoDraftConfirmed && task.canAdjudicate) {
    nextAction = { label: '前往核验并确认示范稿', to: `/tasks/${task.id}/adjudication`, hint: '复核要素、关系与图示后确认示范稿' }
  } else if (demoDraftConfirmed && !inReview && task.myRole === 'MANAGER') {
    nextAction = { label: '在任务列表提交审核', to: '/tasks', hint: '提交指定审核人审核并发布至 DEMO 学习' }
  } else if (canPublishDemo(task)) {
    nextAction = { label: '在任务列表审核并发布', to: '/tasks', hint: '填写审核依据后发布为公开教学示范' }
  } else {
    nextAction = { label: '查看任务成果归档', to: `/tasks/${task.id}/result`, hint: demoStateLabel(task.demoState) || '查看当前已留存快照' }
  }

  return {
    kindLabel: taskKindLabel(task.kind),
    currentStageLabel,
    statusTone,
    completedSummary,
    remainingSummary,
    blockerReason,
    roleDuty: roleDutyText(task),
    nextAction,
    steps
  }
}

export function deriveTaskWorkflow(task: TaskView, context: WorkflowContextExtra = {}): TaskWorkflowSummary {
  const proposalState = context.proposalState ?? task.myProposalState
  const draftSubmitted = context.draftSubmitted ?? task.myDraftSubmitted ?? undefined
  const extra = { ...context, proposalState, draftSubmitted,
    hasProposalFeedback: context.hasProposalFeedback ?? proposalState === 'RETURNED' }
  if (task.kind === 'DEMO') {
    return deriveDemoWorkflow(task, extra)
  }

  const unified = task.unifiedConfirmed
  // 冻结时至少两名合格作者。后续成员变化不改变已冻结的来源。
  const annotatorTarget = 2
  const roundBlocked = Boolean(extra.roundBlocked || task.comparisonRoundState === 'BLOCKED')
  const frozen = !roundBlocked && (extra.hasComparisonRound ?? task.comparisonRoundState === 'FROZEN')
  const finalized = !roundBlocked && task.finalExists && !!task.currentFinalId
  const enoughSubmissions = frozen || finalized || task.submittedCount >= annotatorTarget
  const partialSubmissions = task.submittedCount > 0 && !enoughSubmissions
  const hasPendingReviews = task.pendingReviews > 0
  const graphConfirmed = frozen && extra.graphConfirmed
  const graphReady = frozen && !!extra.totalSegments && extra.decidedElementCount === extra.totalSegments
    && extra.openRelationCount === 0

  const segState: WorkflowStepState = unified
    ? 'done'
    : extra.hasProposalFeedback
      ? 'invalidated'
      : 'current'

  const annotateState: WorkflowStepState = !unified
    ? 'pending'
    : extra.staleSegmentation
      ? 'invalidated'
      : enoughSubmissions || roundBlocked
        ? 'done'
        : 'current'

  const compareAdjudicateState: WorkflowStepState = !unified
    ? 'pending'
    : roundBlocked
      ? 'blocked'
      : finalized || graphConfirmed || graphReady
        ? 'done'
        : enoughSubmissions
          ? 'current'
          : 'pending'

  const graphState: WorkflowStepState = !unified
    ? 'pending'
    : finalized || graphConfirmed
      ? 'done'
      : roundBlocked
        ? 'blocked'
        : graphReady
          ? 'current'
          : 'pending'

  const expertReviewState: WorkflowStepState = hasPendingReviews
    ? 'blocked'
    : finalized
      ? 'na'
      : 'pending'

  const finalState: WorkflowStepState = finalized
    ? 'done'
    : hasPendingReviews || roundBlocked
      ? 'blocked'
      : graphConfirmed
        ? 'current'
        : 'pending'

  const steps: WorkflowStep[] = [
    step('create', '创建与分配', 'done', `${task.annotatorCount} 名独立标注员`),
    step(
      'segment',
      '切割与一致率统一',
      segState,
      unified ? '已确认统一切割' : '需双人提交且一致率 > 80%'
    ),
    step(
      'annotate',
      '双人独立标注',
      annotateState,
      unified
        ? `已独立提交 ${task.submittedCount} / ${task.annotatorCount}`
        : '待统一切割后开放'
    ),
    step(
      'adjudicate',
      '冻结轮与差异裁定',
      compareAdjudicateState,
      roundBlocked
        ? '比较轮来源失效，需重建'
        : finalized
          ? '已完成裁定'
          : frozen
            ? '比较轮已冻结，按冻结来源逐项裁定'
            : enoughSubmissions
              ? '核对合格作者后冻结比较轮'
              : `等待至少 ${annotatorTarget} 份独立提交`
    ),
    step(
      'graph',
      '图示复核',
      graphState,
      finalized || graphConfirmed ? '已确认复核图示' : '裁定后核对图示与表达式'
    ),
    step(
      'review',
      '专家复核（条件）',
      expertReviewState,
      hasPendingReviews
        ? `${task.pendingReviews} 项待复核（阻断确认）`
        : finalized
          ? '无未决争议'
          : '遇疑难争议时触发'
    ),
    step(
      'final',
      '最终成果与导出',
      finalState,
      finalized ? '已生成有效最终成果' : '全部核验通过后确认生成'
    )
  ]

  let currentStageLabel = '双人独立切割与一致率校验'
  let statusTone: TaskWorkflowSummary['statusTone'] = 'active'
  let blockerReason: string | null = null
  let completedSummary = `已创建正式任务并分配 ${task.annotatorCount} 名标注员`
  let remainingSummary = '完成双人切割提案、一致率检验（> 80%）并确认统一切割'

  if (finalized) {
    currentStageLabel = '已完成 · 最终成果有效'
    statusTone = 'ok'
    completedSummary = '切割统一、双人独立标注、差异裁定与图示复核均已完成'
    remainingSummary = '可在「成果与导出」查阅溯源记录并导出 JSON / SVG'
  } else if (roundBlocked) {
    currentStageLabel = '比较轮受阻 · 需重建'
    statusTone = 'blocked'
    blockerReason = '当前比较轮来源失效，无法继续裁定或最终确认。请核对有效提交并创建新比较轮。'
    completedSummary = `已完成统一切割，当前独立提交 ${task.submittedCount} / ${task.annotatorCount}`
    remainingSummary = '选择有效提交创建新比较轮后继续裁定'
  } else if (hasPendingReviews) {
    currentStageLabel = '专家复核（阻断最终确认）'
    statusTone = 'blocked'
    blockerReason = `尚有 ${task.pendingReviews} 项待专家复核争议未登记确认意见，系统将阻止最终确认。`
    completedSummary = `已完成统一切割与 ${task.submittedCount} 份独立提交`
    remainingSummary = `登记 ${task.pendingReviews} 项专家复核意见、确认图示并最终确认`
  } else if (!unified) {
    currentStageLabel = '独立切割与统一切割'
    statusTone = extra.hasProposalFeedback ? 'warn' : 'active'
    blockerReason = extra.hasProposalFeedback
      ? '切割提案已退回修订，请依据退修意见修改后重新提交。'
      : '尚未确认统一切割，要素标注、关系标注与差异裁定暂未开放。'
    remainingSummary = proposalState === 'SUBMITTED' && !extra.hasProposalFeedback
      ? '本人提案已提交，等待裁定者检验一致率并确认统一切割'
      : '等待标注员提交切割提案，并由裁定者检验一致率（严格 > 80%）后确认统一切割'
  } else if (extra.staleSegmentation) {
    currentStageLabel = '切割版本更新 · 需重建草稿'
    statusTone = 'warn'
    blockerReason = '统一切割已替换为新版本，旧版草稿与提交已标记历史失效，请基于当前统一切割重新标注。'
    completedSummary = '新版本统一切割已生效'
    remainingSummary = '基于当前切割重新标注并提交独立结果'
  } else if (!enoughSubmissions) {
    currentStageLabel = partialSubmissions
      ? `双人独立标注（已提交 ${task.submittedCount} / ${task.annotatorCount}）`
      : '双人独立标注'
    statusTone = 'active'
    completedSummary = '已确认统一切割'
    remainingSummary = `尚需 ${Math.max(0, annotatorTarget - task.submittedCount)} 位标注员完成要素与关系标注并提交独立结果`
    if (draftSubmitted) remainingSummary = '本人已有有效提交，等待其他标注员提交'
    if (task.canAdjudicate) {
      blockerReason = `正式任务需至少 ${annotatorTarget} 份独立提交后方可冻结比较轮（当前 ${task.submittedCount} 份）。`
    }
  } else if (graphConfirmed) {
    currentStageLabel = '图示已复核 · 待最终确认'
    statusTone = 'active'
    completedSummary = '统一切割、独立提交、差异裁定与图示复核均已就绪'
    remainingSummary = '核验清单无阻断项后执行最终确认'
  } else if (frozen) {
    currentStageLabel = graphReady ? '待图示复核' : '比较轮已冻结 · 差异裁定'
    completedSummary = '已确认统一切割并冻结比较来源'
    remainingSummary = graphReady ? '核对图示与表达式后进行最终确认' : '按冻结来源完成要素与关系裁定，再复核图示'
  } else {
    currentStageLabel = '冻结比较轮与差异裁定'
    statusTone = 'active'
    completedSummary = `已完成统一切割与 ${task.submittedCount} / ${task.annotatorCount} 份独立提交`
    remainingSummary = '完成比较轮冻结、要素与关系裁定、图示复核及最终确认'
  }

  let nextAction: TaskNextActionGuide | null = null
  if (finalized) {
    nextAction = { label: '查看最终成果与导出', to: `/tasks/${task.id}/result`, hint: '查阅结构化结果、论证图及 JSON/SVG 导出' }
  } else if (task.canAdjudicate && roundBlocked) {
    nextAction = { label: '核对来源并重建比较轮', to: `/tasks/${task.id}/adjudication`, hint: '请从有效提交中重新选择比较来源' }
  } else if (task.canAnnotate && !unified && extra.hasProposalFeedback) {
    nextAction = { label: '修订切割提案', to: `/tasks/${task.id}/workbench`, hint: '按退修意见创建修订草稿' }
  } else if (task.canAnnotate && !unified && proposalState === 'SUBMITTED') {
    nextAction = { label: '查看已提交的切割提案', to: `/tasks/${task.id}/workbench`, hint: '等待裁定者确认统一切割' }
  } else if (task.canAnnotate && !unified) {
    nextAction = { label: '继续个人文本切割', to: `/tasks/${task.id}/workbench`, hint: '按指南 §2.3 完成切割并提交提案' }
  } else if (task.canAdjudicate && !unified) {
    nextAction = { label: '核对切割提案与一致率', to: `/tasks/${task.id}/adjudication`, hint: '登记一致率（> 80%）并确认统一切割' }
  } else if (task.canAnnotate && (extra.staleSegmentation || draftSubmitted === false || (!enoughSubmissions && !draftSubmitted))) {
    nextAction = { label: '继续独立标注与提交', to: `/tasks/${task.id}/workbench`, hint: '独立完成要素类型、关系标注并提交快照' }
  } else if (task.canAdjudicate && hasPendingReviews) {
    nextAction = { label: '处理专家复核事项', to: `/tasks/${task.id}/adjudication`, hint: `登记 ${task.pendingReviews} 项待复核意见以解除阻断` }
  } else if (task.canAdjudicate && enoughSubmissions) {
    nextAction = { label: '前往差异比较与人工裁定', to: `/tasks/${task.id}/adjudication`, hint: frozen ? '根据冻结来源处理分歧并完成图示复核' : '冻结比较轮、处理分歧并完成图示复核' }
  } else if (task.canAdjudicate) {
    nextAction = { label: '查看裁定工作台进度', to: `/tasks/${task.id}/adjudication`, hint: '查看当前提交进度与切割对比' }
  } else if (task.canAnnotate) {
    nextAction = { label: '查看我的标注工作台', to: `/tasks/${task.id}/workbench`, hint: '核对已提交的独立标注内容' }
  } else {
    nextAction = { label: '查看任务成果与归档', to: `/tasks/${task.id}/result`, hint: '查看已有快照与导出记录' }
  }

  return {
    kindLabel: taskKindLabel(task.kind),
    currentStageLabel,
    statusTone,
    completedSummary,
    remainingSummary,
    blockerReason,
    roleDuty: roleDutyText(task),
    nextAction,
    steps
  }
}
