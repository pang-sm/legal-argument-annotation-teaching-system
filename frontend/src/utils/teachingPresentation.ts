import type { TeachingCandidate, TeachingEligibility } from '@/api/types'
import type { FeedbackView, GuideSection } from '@/api/types'

type Label = { code: string; definition?: string }
export type TeachingRelationKind = 'S' | 'A' | 'J' | 'M' | 'I'
export const teachingRelationNames: Record<string, string> = { S: '支持', A: '反对', J: '组合', M: '匹配', I: '同一' }

/** Names are taken from the activity's bound guide, including all leaf subtypes. */
export function teachingLabelText(code: string | null | undefined, labels: Label[] = []) {
  if (!code) return '未标注'
  const definition = labels.find(label => label.code === code)?.definition
  const name = definition?.split(/[：:。\n]/)[0]?.trim()
  return name ? `${code} · ${name}` : code
}

/** New items carry a section key. Legacy numbered citations can target a subsection of a heading. */
export function teachingGuideSection(reference: string, sections: Pick<GuideSection, 'sectionKey' | 'title'>[]) {
  const text = reference.trim()
  if (!text) return undefined
  const exact = sections.find(section => section.sectionKey === text)
  if (exact) return exact

  const number = /^§?\s*(\d+(?:\.\d+)*)$/.exec(text)?.[1]
  if (!number) return undefined
  let best: (typeof sections)[number] | undefined
  let depth = 0
  for (const section of sections) {
    const heading = /^\s*(\d+(?:\.\d+)*)(?:[—–-](\d+(?:\.\d+)*))?(?=\s|$)/.exec(section.title)
    if (!heading) continue
    const [, first, last] = heading
    const levels = first.split('.').length
    const prefix = number.split('.').slice(0, levels).join('.')
    const inRange = last && prefix.split('.').length === levels
      && prefix.localeCompare(first, 'en', { numeric: true }) >= 0
      && prefix.localeCompare(last, 'en', { numeric: true }) <= 0
    if (levels > depth && (prefix === first || inRange)) {
      best = section
      depth = levels
    }
  }
  return best
}

/** Mirrors AnswerComparator: S/A/M preserve order, J/I use a Java TreeSet. */
export function canonicalTeachingRelation(kind: TeachingRelationKind, members: string[]) {
  if (members.length < 2 || (['S', 'A', 'M'].includes(kind) && members.length !== 2)) {
    throw new Error('支持、反对、匹配关系需要两个参数；组合、同一关系至少需要两个成员。')
  }
  if (members.some(member => !member || /[(),:\s]/.test(member)) || new Set(members).size !== members.length) {
    throw new Error('请选择不同的固定片段；本练习仅支持平面关系。')
  }
  const parts = members.map(member => `P:${member}`)
  if (kind === 'J' || kind === 'I') parts.sort()
  return `${kind}(${parts.join(',')})`
}

export function teachingDimension(dimension: string) {
  return ({ ELEMENT_LABEL: '要素类型', RELATION_KEY: '论证关系', RELATION_DIRECTION: '关系方向', RELATION_MEMBER: '关系成员', BOUNDARY: '切割边界' } as Record<string, string>)[dimension] ?? '其他题目'
}

export function readableTeachingRelation(key: string) {
  // Also display existing nested read-only records without exposing P: storage syntax.
  return key.replace(/P:([^,()]+)/g, '$1').replace(/([SAJMI])\(([^()]*)\)/g, (_, kind: string, body: string) => {
    const separator = ['S', 'A', 'M'].includes(kind) ? ' → ' : '、'
    return `${teachingRelationNames[kind]}关系（${body.split(',').join(separator)}）`
  })
}

export function teachingAnswerText(value: string | null | undefined, dimension: string, labels: Label[] = []) {
  if (!value) return '（未填）'
  let text = value
  try {
    const parsed = JSON.parse(value)
    if (parsed && typeof parsed === 'object') {
      if (typeof parsed.labelCode === 'string') text = parsed.labelCode
      else if (typeof parsed.canonicalKey === 'string') text = parsed.canonicalKey
      else if (typeof parsed.members === 'string') {
        const cleanMembers = parsed.members.replace(/P:([^,()\s]+)/g, '$1').split(',').map((s: string) => s.trim()).filter(Boolean).join('、')
        text = `${teachingRelationNames[parsed.kind] ?? ''}关系成员：${cleanMembers}`
      }
      else return '该答案请在高级详情中核查'
    }
  } catch { /* Feedback API also returns plain codes and expressions. */ }
  return dimension === 'ELEMENT_LABEL' ? teachingLabelText(text, labels) : readableTeachingRelation(text)
}

export function teachingFeedbackActualText(
  item: Pick<FeedbackView, 'actual' | 'dimension' | 'answerStatus' | 'correct'>,
  labels: Label[] = []
) {
  if (feedbackOutcome(item) === 'omitted') {
    return item.dimension === 'ELEMENT_LABEL' ? '（未标注）' : '（未建立该关系）'
  }
  return teachingAnswerText(item.actual, item.dimension, labels)
}

type FeedbackResult = Pick<FeedbackView, 'answerStatus' | 'correct'> & { actual?: string }

/** 是否计分只看服务端结果。旧反馈缺少答题状态时才按历史占位文字区分漏标和误标。 */
export function feedbackOutcome(item: FeedbackResult) {
  if (item.correct == null || item.answerStatus === 'UNANSWERABLE' || item.answerStatus === 'NOT_RECORDED') return 'unscored'
  if (item.correct) return 'correct'
  if (item.answerStatus === 'ANSWERED') return 'wrong'
  if (item.answerStatus === 'NOT_ANSWERED') return 'omitted'
  const actual = item.actual?.trim()
  return !actual || ['（未标注）', '（未填）', '（未建立该关系）'].includes(actual) ? 'omitted' : 'wrong'
}

export function teachingFeedbackStatus(item: FeedbackResult) {
  if (item.answerStatus === 'UNANSWERABLE') return '不可作答，未计分'
  const outcome = feedbackOutcome(item)
  if (outcome === 'unscored') return '历史反馈未留存，未计分'
  if (outcome === 'omitted') return '未作答'
  return item.correct ? '与标准一致' : '存在差异'
}

export function teachingQuestionTitle(dimension: string, itemKey: string) {
  if (dimension === 'ELEMENT_LABEL') return `要素类型题 · 片段 ${itemKey}`
  return `${teachingDimension(dimension)}题 · ${readableTeachingRelation(itemKey)}`
}

export function teachingEligibilityLabel(eligibility: TeachingEligibility) {
  return eligibility === 'STUDENT' ? '学生' : '培训标注员'
}

export function teachingCandidates(
  students: Pick<TeachingCandidate, 'id' | 'displayName'>[],
  annotators: Pick<TeachingCandidate, 'id' | 'displayName'>[]
): TeachingCandidate[] {
  const candidates = new Map<string, TeachingCandidate>()
  for (const student of students) candidates.set(student.id, { ...student, eligibility: 'STUDENT' })
  for (const annotator of annotators) {
    if (!candidates.has(annotator.id)) {
      candidates.set(annotator.id, { ...annotator, eligibility: 'TRAINED_ANNOTATOR' })
    }
  }
  return [...candidates.values()]
}
