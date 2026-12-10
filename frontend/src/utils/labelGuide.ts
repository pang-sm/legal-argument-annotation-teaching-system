import type { GuideSection, LabelDefinition } from '@/api/types'

export interface LabelGuideGroup {
  key: string
  title: string
  hint: string
  proposition: boolean
  labels: LabelDefinition[]
}

const CANONICAL_GROUPS: {
  key: string
  title: string
  hint: string
  proposition: boolean
  codes: string[]
  baseTypes: string[]
}[] = [
  {
    key: 'fact',
    title: '事实判断',
    hint: '命题 · 可作为关系参数',
    proposition: true,
    codes: ['SF', 'GF'],
    baseTypes: ['SF', 'GF']
  },
  {
    key: 'sm',
    title: '个别规范判断',
    hint: '命题 · 可作为关系参数',
    proposition: true,
    codes: ['SM', 'SM-C'],
    baseTypes: ['SM']
  },
  {
    key: 'gm',
    title: '一般规范判断（须选具体子类型）',
    hint: '命题 · 可作为关系参数',
    proposition: true,
    codes: ['GM-L', 'GM-I', 'GM-U', 'GM-M', 'GM-O'],
    baseTypes: ['GM']
  },
  {
    key: 'non-proposition',
    title: '非论证成分',
    hint: '非命题 · 不作为关系参数',
    proposition: false,
    codes: ['IS', 'AS', 'SS', 'JG', 'JD', 'Non-O'],
    baseTypes: ['IS', 'AS', 'SS', 'JG', 'JD', 'NON_O']
  }
]

/** 从绑定指南的真实 definition 中提取准确中文名称，不硬编码缩略名。 */
export function extractLabelName(label: Pick<LabelDefinition, 'code' | 'definition'>): string {
  const name = label.definition?.split(/[：:。\n]/)[0]?.trim()
  return name || label.code
}

/** 根据绑定指南的章节列表解析 sectionKey 的中文标题，避免外露内部节键。 */
export function resolveSectionTitle(sectionKey: string | undefined, sections: GuideSection[] = []): string {
  if (!sectionKey) return ''
  const matched = sections.find((section) => section.sectionKey === sectionKey)
  if (matched?.title) return matched.title
  if (/^§?\d/.test(sectionKey)) return sectionKey
  return ''
}

/** 按真实指南 §4.1、§4.2、§4.2.3、§4.2.4 分类与规定顺序组织叶标签，兼容未来扩展标签。 */
export function groupLabelsByGuide(labels: LabelDefinition[]): LabelGuideGroup[] {
  const buckets = new Map<string, LabelDefinition[]>()
  for (const group of CANONICAL_GROUPS) buckets.set(group.key, [])
  const extraPropositions: LabelDefinition[] = []

  for (const label of labels) {
    const matched =
      CANONICAL_GROUPS.find((group) => group.codes.includes(label.code)) ??
      CANONICAL_GROUPS.find(
        (group) => group.proposition === label.proposition && group.baseTypes.includes(label.baseType)
      )
    if (matched) {
      buckets.get(matched.key)!.push(label)
    } else if (label.proposition) {
      extraPropositions.push(label)
    } else {
      buckets.get('non-proposition')!.push(label)
    }
  }

  const result: LabelGuideGroup[] = []
  for (const group of CANONICAL_GROUPS) {
    const items = buckets.get(group.key)!
    if (items.length === 0) continue
    items.sort((a, b) => {
      const idxA = group.codes.indexOf(a.code)
      const idxB = group.codes.indexOf(b.code)
      if (idxA >= 0 && idxB >= 0) return idxA - idxB
      if (idxA >= 0) return -1
      if (idxB >= 0) return 1
      return a.code.localeCompare(b.code)
    })
    result.push({
      key: group.key,
      title: group.title,
      hint: group.hint,
      proposition: group.proposition,
      labels: items
    })
  }

  if (extraPropositions.length > 0) {
    extraPropositions.sort((a, b) => a.code.localeCompare(b.code))
    result.splice(result.length - (result.at(-1)?.key === 'non-proposition' ? 1 : 0), 0, {
      key: 'other-proposition',
      title: '其他命题要素',
      hint: '命题 · 可作为关系参数',
      proposition: true,
      labels: extraPropositions
    })
  }

  return result
}
