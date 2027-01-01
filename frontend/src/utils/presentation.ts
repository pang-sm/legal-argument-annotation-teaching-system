/** 仅供界面呈现；授权仍由服务端和 session.hasRole 决定。 */
export function accountRoleLabel(role: string): string {
  return ({ ADMIN: '系统管理员', CREATOR: '任务创建者', ANNOTATOR: '标注员', ADJUDICATOR: '裁定者', TEACHER: '教师', STUDENT: '学生' } as Record<string, string>)[role] ?? role
}

export function documentTypeLabel(type?: string): string {
  return ({ ORDINARY: '普通裁判文书', GUIDING: '指导性案例', REFERENCE: '参考案例' } as Record<string, string>)[type ?? ''] ?? type ?? '未登记'
}

const VALIDATION_ISSUE_LABELS: Record<string, string> = {
  UNUSUAL_SUPPORT_DIRECTION: '支持方向复核提示',
  MATCH_TARGET_NOT_GENERAL: '匹配目标类型提示',
  MATCH_SOURCE_NOT_INDIVIDUAL: '匹配起点类型提示',
  ATTACK_NON_SUPPORT: '反对关系目标提示',
  DUPLICATE_ROOT: '重复根关系提示',
  DUPLICATE_CANONICAL: '重复关系结构',
  NON_PROPOSITION_IN_RELATION: '非命题参与关系',
  UNLABELED_SEGMENT: '引用片段未标注',
  RELATION_REFERENCE_CYCLE: '关系引用成环',
  RELATION_DEPTH_EXCEEDED: '关系嵌套层级超限',
  RELATION_TOO_LARGE: '关系节点规模超限',
  INVALID_ARG_COUNT: '关系参数数量不符',
  DUPLICATE_ARG: '关系参数重复',
  RELATION_SELF_REFERENCE: '关系自我引用',
  UNKNOWN_SEGMENT: '片段引用不匹配',
  UNKNOWN_RELATION_REF: '子关系引用不存在'
}

export function validationIssueCodeLabel(code?: string | null): string {
  if (!code) return '结构复核提示'
  if (VALIDATION_ISSUE_LABELS[code]) return VALIDATION_ISSUE_LABELS[code]
  return /^[A-Z][A-Z0-9_]+$/.test(code) ? '结构复核提示' : code
}

const EXPORT_ERROR_LABELS: Record<string, string> = {
  NO_GRAPH: '无关系结构不可导出 SVG',
  STALE_RESULT: '快照已失效',
  INVALID_RESULT: '结果结构校验未通过',
  UNSUPPORTED_FORMAT: '不支持的导出格式'
}

export function exportErrorCodeLabel(code?: string | null): string {
  if (!code) return ''
  if (EXPORT_ERROR_LABELS[code]) return EXPORT_ERROR_LABELS[code]
  return /^[A-Z][A-Z0-9_]+$/.test(code) ? '导出条件未满足' : code
}

const UUID_REQUEST_SUFFIX = /（请求编号：([0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12})）\s*$/i

/**
 * 将面向普通用户的中文提示与末尾 36 位诊断请求 UUID 分离，
 * 普通提示区展示自然中文，诊断 UUID 保留在 title / data 属性或折叠详情中。
 */
export function splitDiagnosticMessage(raw?: string | null): { message: string; requestId?: string } {
  const text = raw ?? ''
  const match = UUID_REQUEST_SUFFIX.exec(text)
  if (!match) return { message: text }
  return {
    message: text.slice(0, match.index).trim() || text,
    requestId: match[1]
  }
}
