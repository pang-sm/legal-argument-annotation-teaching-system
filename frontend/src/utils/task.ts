import type { TaskView } from '@/api/types'

export function taskKindLabel(kind: string): string {
  return kind === 'DEMO' ? '示范任务' : '正式任务'
}

export function demoStateLabel(state?: string | null): string {
  switch (state) {
    case 'PREPARING':
      return '准备中'
    case 'IN_REVIEW':
      return '待人工审核'
    case 'PUBLISHED':
      return '已发布'
    case 'REJECTED':
      return '已退回'
    default:
      return ''
  }
}

export function demoReviewStageLabel(
  task: Pick<TaskView, 'demoState' | 'demoPreparedId' | 'publishedDemoId' | 'unifiedConfirmed'>
): string {
  switch (task.demoState) {
    case 'PUBLISHED':
      return '已审核发布'
    case 'REJECTED':
      return '审核已退回'
    case 'IN_REVIEW':
      if (task.demoPreparedId) return '审核中 · 待审核发布'
      if (!task.unifiedConfirmed) return '审核中 · 待统一切割与最终确认'
      return '审核中 · 待最终确认示范稿'
    case 'PREPARING':
      return task.demoPreparedId ? '已最终确认 · 待提交审核' : '准备中'
    default:
      return ''
  }
}

export function roleLabel(role: string): string {
  switch (role) {
    case 'MANAGER':
      return '创建者 / 管理者'
    case 'ADJUDICATOR':
      return '指定裁定者'
    case 'ANNOTATOR':
      return '标注员'
    default:
      return '仅查看'
  }
}

export interface StageChip {
  label: string
  state: 'ok' | 'doing' | 'wait' | 'half'
}

export function taskStages(task: TaskView): StageChip[] {
  const segmented = task.unifiedConfirmed ? 'ok' : 'wait'
  const annotating =
    task.submittedCount >= task.annotatorCount && task.annotatorCount > 0
      ? 'ok'
      : task.submittedCount > 0
        ? 'half'
        : 'wait'
  const adjudicated = task.finalExists ? 'ok' : task.pendingReviews > 0 ? 'half' : 'wait'
  return [
    { label: '统一切割', state: segmented },
    { label: '独立提交', state: annotating },
    { label: '裁定', state: adjudicated },
    { label: '最终成果', state: task.finalExists ? 'ok' : 'wait' }
  ]
}

export function chipClass(state: StageChip['state']): string {
  switch (state) {
    case 'ok':
      return 'chip chip-ok'
    case 'doing':
      return 'chip chip-doing'
    case 'half':
      return 'chip chip-half'
    default:
      return 'chip chip-wait'
  }
}

export function formatDate(value?: string | null): string {
  if (!value) return '—'
  try {
    return new Date(value).toLocaleString('zh-CN', { hour12: false })
  } catch {
    return value
  }
}
