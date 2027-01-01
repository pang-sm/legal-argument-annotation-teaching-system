import type { TaskView } from '@/api/types'
import { canPublishDemo } from '@/utils/taskWorkflow'

export interface HomeItem {
  id: string
  title: string
  detail: string
  tag: string
  action: string
  to: string
  createdAt: string
}

export function taskEntryLink(task: TaskView): string {
  if (task.kind === 'DEMO' && task.myRole === 'VIEWER') return '/demo'
  if (task.canAnnotate) return `/tasks/${task.id}/workbench`
  if (task.canAdjudicate) return `/tasks/${task.id}/adjudication`
  return `/tasks/${task.id}/result`
}

export function taskTodo(task: TaskView): HomeItem | undefined {
  const item = (tag: string, detail: string, action: string, to = taskEntryLink(task)): HomeItem => ({
    id: 'task:' + task.id, title: task.name, createdAt: task.createdAt, tag, detail, action, to
  })
  if (task.myRole === 'ANNOTATOR' && task.canAnnotate && !task.finalExists) {
    if (!task.unifiedConfirmed) {
      if (task.myProposalState === 'SUBMITTED') return
      return item('待切割', '编制并提交个人切割提案', '进入切割')
    }
    if (!task.myDraftSubmitted) return item('待标注', '完成要素与关系标注并提交', '继续标注')
  }
  if (task.myRole === 'ADJUDICATOR' && task.canAdjudicate) {
    if (canPublishDemo(task)) return item('待发布', '审核示范稿并发布至 DEMO 学习', '前往审核', '/tasks')
    const desk = `/tasks/${task.id}/adjudication`
    if (!task.unifiedConfirmed) return item('待统一', '核对切割提案并确认统一切割', '核对提案', desk)
    if (task.finalExists) return
    if (task.comparisonRoundState === 'BLOCKED') {
      return item('来源失效', '核对失效来源并重建比较轮', '核对来源', desk)
    }
    const required = task.kind === 'FORMAL' ? 2 : 1
    const waiting = task.comparisonRoundState !== 'FROZEN' && task.submittedCount < required
    return item(
      task.pendingReviews > 0 ? `待复核 ${task.pendingReviews}` : waiting ? '待提交' : '待裁定',
      waiting ? `等待独立提交（${task.submittedCount}/${required}），可查看切割与进度` : '比较提交、裁定并最终确认',
      waiting ? '查看进度' : '进入裁定', desk
    )
  }
  if (task.myRole === 'MANAGER' && task.kind === 'DEMO' && task.demoPreparedId &&
      (task.demoState === 'PREPARING' || task.demoState === 'REJECTED')) {
    return item(task.demoState === 'REJECTED' ? '已退回' : '待提审', '示范稿已确认，前往任务列表提交发布审核', '前往提审', '/tasks')
  }
}
