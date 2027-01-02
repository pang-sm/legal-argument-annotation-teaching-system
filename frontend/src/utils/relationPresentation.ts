export type RelationKind = 'S' | 'A' | 'J' | 'M' | 'I'

/** Group root expressions by shared propositions, including indirect connections. */
export function groupRelationRoots(expressions: string[], ordinals: Map<string, number>) {
  const parent = expressions.map((_, i) => i)
  const owners = new Map<number, number>()
  function root(i: number): number {
    while (parent[i] !== i) {
      parent[i] = parent[parent[i]]
      i = parent[i]
    }
    return i
  }
  expressions.forEach((expression, i) => {
    for (const ordinal of extractRelationOrdinals(expression, ordinals)) {
      const previous = owners.get(ordinal)
      if (previous == null) owners.set(ordinal, i)
      else parent[root(i)] = root(previous)
    }
  })
  const groups = new Map<number, string[]>()
  expressions.forEach((expression, i) => {
    const key = root(i)
    if (!groups.has(key)) groups.set(key, [])
    groups.get(key)!.push(resolveRelationKey(expression, ordinals))
  })
  return [...groups.values()]
}

export const relationKindLabels: Record<RelationKind, string> = {
  S: '支持',
  A: '反对',
  J: '组合',
  M: '匹配',
  I: '同一'
}

export const relationDiffKindLabels: Record<string, string> = {
  DIRECTION: '方向不同',
  MISSING: '单方缺失',
  EXTRA: '多出结构',
  DIFFERENT: '结构差异',
  MEMBER: '成员不同',
  KIND: '类型不同',
  NESTING: '嵌套层级不同'
}

interface ParsedRelationNode {
  type: 'relation'
  kind: RelationKind
  args: ParsedNode[]
}

interface ParsedLeafNode {
  type: 'leaf'
  label: string
  ordinal: number | null
  segmentId: string | null
}

type ParsedNode = ParsedRelationNode | ParsedLeafNode

export function relationDiffKindLabel(kind: string): string {
  return relationDiffKindLabels[kind] ?? kind
}

export function relationKindName(kind: string): string {
  return (relationKindLabels as Record<string, string>)[kind] ?? kind
}

/**
 * Resolve P:<segmentId> references into P<ordinal> readable notation while preserving exact syntax.
 */
export function resolveRelationKey(
  raw: string,
  ordinalBySegmentId: Map<string, number>
): string {
  return raw.replace(/P:([^,()\s]+)/g, (_, segmentId: string) => {
    const ordinal = ordinalBySegmentId.get(segmentId)
    return ordinal !== undefined ? `P${ordinal}` : '片段未返回'
  })
}

export function parseRelationAst(
  input: string,
  ordinalBySegmentId: Map<string, number>
): ParsedNode | null {
  let cursor = 0
  const text = input.trim()
  if (!text) return null

  function skipSpaces() {
    while (cursor < text.length && /\s/.test(text[cursor])) cursor++
  }

  function parseNode(): ParsedNode | null {
    skipSpaces()
    if (cursor >= text.length) return null

    const kindMatch = /^([SAJMI])\s*\(/.exec(text.slice(cursor))
    if (kindMatch) {
      const kind = kindMatch[1] as RelationKind
      cursor += kindMatch[0].length
      const args: ParsedNode[] = []
      skipSpaces()
      while (cursor < text.length && text[cursor] !== ')') {
        const arg = parseNode()
        if (!arg) return null
        args.push(arg)
        skipSpaces()
        if (text[cursor] === ',') {
          cursor++
          skipSpaces()
        } else {
          break
        }
      }
      if (text[cursor] !== ')') return null
      cursor++
      return { type: 'relation', kind, args }
    }

    const start = cursor
    while (cursor < text.length && text[cursor] !== ',' && text[cursor] !== ')') {
      cursor++
    }
    const token = text.slice(start, cursor).trim()
    if (!token) return null

    if (token.startsWith('P:')) {
      const segmentId = token.slice(2)
      const ordinal = ordinalBySegmentId.get(segmentId) ?? null
      return {
        type: 'leaf',
        label: ordinal !== null ? `P${ordinal}` : '片段未返回',
        ordinal,
        segmentId
      }
    }

    const ordinalMatch = /^P(\d+)$/.exec(token)
    if (ordinalMatch) {
      const ordinal = Number(ordinalMatch[1])
      return {
        type: 'leaf',
        label: token,
        ordinal,
        segmentId: null
      }
    }

    return { type: 'leaf', label: token, ordinal: null, segmentId: null }
  }

  const root = parseNode()
  skipSpaces()
  if (!root || cursor !== text.length) return null
  return root
}

function joinBinary(left: string, verb: string, right: string): string {
  const lhs = left.endsWith('）') ? left : `${left} `
  const rhs = right.startsWith('（') ? right : ` ${right}`
  return `${lhs}${verb}${rhs}`
}

function formatNode(node: ParsedNode, nested: boolean): string {
  if (node.type === 'leaf') return node.label
  const renderedArgs = node.args.map((arg) => formatNode(arg, true))
  let body: string
  if (node.kind === 'S' && renderedArgs.length === 2) {
    body = joinBinary(renderedArgs[0], '支持', renderedArgs[1])
  } else if (node.kind === 'A' && renderedArgs.length === 2) {
    body = joinBinary(renderedArgs[0], '反对', renderedArgs[1])
  } else if (node.kind === 'M' && renderedArgs.length === 2) {
    body = joinBinary(renderedArgs[0], '匹配', renderedArgs[1])
  } else if (node.kind === 'J') {
    body = `${renderedArgs.join(' 与 ')} 组合`
  } else if (node.kind === 'I') {
    body = `${renderedArgs.join(' 与 ')} 同一`
  } else {
    body = `${relationKindLabels[node.kind]}（${renderedArgs.join('、')}）`
  }
  return nested ? `（${body}）` : body
}

export function extractRelationRootKind(raw: string): RelationKind | null {
  const match = /^\s*([SAJMI])\s*\(/.exec(raw)
  return match ? (match[1] as RelationKind) : null
}

/**
 * Convert formal notation like `S(J(P1, P2), P3)` or `S(P:uuid1,M(P:uuid2,P:uuid1))`
 * into plain Chinese legal-argumentation meaning.
 */
export function describeRelationMeaning(
  raw: string,
  ordinalBySegmentId: Map<string, number> = new Map()
): string {
  const ast = parseRelationAst(raw, ordinalBySegmentId)
  if (!ast) return resolveRelationKey(raw, ordinalBySegmentId)
  return formatNode(ast, false)
}

/**
 * Extract deduplicated segment ordinals referenced in a relation key or expression
 * in order of appearance so original text evidence can be shown inline.
 */
export function extractRelationOrdinals(
  raw: string,
  ordinalBySegmentId: Map<string, number> = new Map()
): number[] {
  const ast = parseRelationAst(raw, ordinalBySegmentId)
  const seen = new Set<number>()
  const result: number[] = []

  function collect(node: ParsedNode) {
    if (node.type === 'leaf') {
      if (node.ordinal !== null && !seen.has(node.ordinal)) {
        seen.add(node.ordinal)
        result.push(node.ordinal)
      }
      return
    }
    for (const arg of node.args) collect(arg)
  }

  if (ast) {
    collect(ast)
    return result
  }

  // Fallback regex scan for any P:<id> or P<n> tokens
  const regex = /P:([^,()\s]+)|\bP(\d+)\b/g
  let match: RegExpExecArray | null
  while ((match = regex.exec(raw)) !== null) {
    const ordinal = match[1]
      ? ordinalBySegmentId.get(match[1])
      : Number(match[2])
    if (ordinal !== undefined && !seen.has(ordinal)) {
      seen.add(ordinal)
      result.push(ordinal)
    }
  }
  return result
}
