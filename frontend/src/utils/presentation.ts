/** 仅供界面呈现；授权仍由服务端和 session.hasRole 决定。 */
export function accountRoleLabel(role: string): string {
  return ({ ADMIN: '系统管理员', CREATOR: '任务创建者', ANNOTATOR: '标注员', ADJUDICATOR: '裁定者', TEACHER: '教师', STUDENT: '学生' } as Record<string, string>)[role] ?? role
}

export function documentTypeLabel(type?: string): string {
  return ({ ORDINARY: '普通裁判文书', GUIDING: '指导性案例', REFERENCE: '参考案例' } as Record<string, string>)[type ?? ''] ?? type ?? '未登记'
}
