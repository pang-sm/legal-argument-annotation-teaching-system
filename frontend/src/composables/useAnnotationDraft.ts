import { computed, ref, type Ref } from 'vue'
import { api, errorMessage } from '@/api/client'
import type { DraftView, ElementInput, RelationNodeInput, RuleSet, TaskView } from '@/api/types'
import { toastError, toastOk, toastWarn } from '@/stores/toast'
import { isWriteUncertain } from '@/utils/writeOutcome'
import { useWorkbenchSubmission } from './useWorkbenchSubmission'

type Member = { type: 'segment' | 'relation'; id: string }

/** 要素、关系与图示共享同一草稿修订号，与个人切割提案分别追踪保存状态。 */
export function useAnnotationDraft(taskId: string, task: Ref<TaskView | null>, ruleSet: Ref<RuleSet | null>, busy: Ref<boolean>, onSubmitted: () => Promise<void>) {
  const draft = ref<DraftView | null>(null)
  const elements = ref<ElementInput[]>([])
  const relations = ref<RelationNodeInput[]>([])
  const roots = ref<string[]>([])
  const selectedSegmentId = ref<string | null>(null)
  const highlightRelation = ref<string | null>(null)
  const draftDirty = ref(false)
  const saveError = ref('')
  const saveConflict = ref(false)
  const saveUncertain = ref(false)
  const submission = useWorkbenchSubmission(busy, draft, '独立结果已提交，原始提交不可被覆盖', async () => {
    await loadDraft()
    await onSubmitted()
  })
  const builderKind = ref<'S' | 'A' | 'J' | 'M' | 'I'>('S')
  const builderMembers = ref<Member[]>([])

  const labels = computed(() => ruleSet.value?.labels ?? [])
  const propositionLabels = computed(() =>
    labels.value.filter((label) => label.proposition)
  )
  const nonPropositionLabels = computed(() => labels.value.filter((label) => !label.proposition))

  const segments = computed(() => draft.value?.segments ?? [])
  const selectedSegment = computed(() => segments.value.find((s) => s.segmentId === selectedSegmentId.value) ?? null)
  const selectedLabel = computed(() => elements.value.find((e) => e.segmentId === selectedSegmentId.value) ?? null)

  const currentKindDef = computed(() => relations.value.find((r) => r.id === highlightRelation.value) ?? null)

  const builderHint = computed(() => {
    switch (builderKind.value) {
      case 'S':
        return '支持：两个有序参数，方向为支持者 → 被支持命题；注意直接性，不跨层标注传递支持。'
      case 'A':
        return '反对：两个有序参数，可指向命题或已建立的支持关系；跨类型攻击需从严把握。'
      case 'J':
        return '组合：至少两个不同成员，无方向，成员缺一不可，按序号升序显示。'
      case 'M':
        return '匹配：两个有序参数，匹配者 → 被匹配者；典型为个别判断匹配一般判断。'
      default:
        return '同一：至少两个语义等同的命题，无方向；建立后以最大序号命题作为后续代表。'
    }
  })

  const hasPendingRelation = computed(() => builderMembers.value.length > 0)
  const relationBlock = computed(() => {
    const kind = builderKind.value
    if (builderMembers.value.length < 2) return `${kind} 关系至少需要 2 个参数`
    if (['S', 'A', 'M'].includes(kind) && builderMembers.value.length !== 2) return `${kind} 关系恰好需要两个参数`
    if (builderMembers.value.some(m => m.type === 'relation' && !relations.value.some(r => r.id === m.id))) {
      return '关系已删除，请移除此参数'
    }
    for (const member of builderMembers.value) {
      if (member.type !== 'segment') continue
      const code = elements.value.find(element => element.segmentId === member.id)?.labelCode
      if (labels.value.some(label => label.code === code && label.proposition === false)) {
        return `非论证成分（${code}）不能作为关系参数，请移除该参数或核对要素类型`
      }
    }
    if (kind === 'I' && builderMembers.value.some(m => m.type === 'relation')) return '同一关系只接受具有同等语义的命题'
    return ''
  })

  const labelHelp = computed(() => {
    const code = selectedLabel.value?.labelCode
    return labels.value.find((label) => label.code === code) ?? null
  })

  const validityBanner = computed(() => {
    if (!draft.value) return null
    if (draft.value.staleSegmentation) {
      return '统一切割已更新：当前草稿基于旧切割版本，仅可查看历史；请重新确认后建立新草稿。'
    }
    if (draft.value.validity === 'STALE') {
      return '当前草稿已被标记为历史失效，不能提交或导出为当前成果。'
    }
    return null
  })

  const canWrite = computed(() => Boolean(task.value?.canAnnotate && draft.value) &&
    task.value?.unifiedConfirmed !== false && !busy.value && !submission.refreshError.value && !validityBanner.value)
  const canEdit = computed(() => canWrite.value && !submission.uncertain.value)
  const submissionBlock = computed(() => {
    if (hasPendingRelation.value) return '关系尚未添加，请在关系标注中添加关系或移除全部参数'
    if (draftDirty.value || !draft.value?.revision || saveError.value) return '请先保存草稿'
    if (submission.submitted.value) return '本修订已提交，请修改并保存后再提交'
    const labeled = new Set(elements.value.filter(e => e.labelCode?.trim()).map(e => e.segmentId))
    const missing = segments.value.filter(s => !labeled.has(s.segmentId))
    return missing.length ? `还有 ${missing.length} 个片段未标注，请先完成要素标注` : ''
  })
  const canSubmitAnnotation = computed(() => canWrite.value && !submissionBlock.value)

  async function loadDraft() {
    const data = await api.get<DraftView>(`/tasks/${taskId}/drafts/me`)
    installDraft(data)
  }

  function installDraft(data: DraftView) {
    draft.value = data
    elements.value = data.elements.map((element) => ({ ...element }))
    relations.value = data.relationNodes.map((node) => ({
      id: node.id,
      kind: node.kind,
      args: node.args.map((arg) => ({ ...arg }))
    }))
    roots.value = [...data.roots]
    if (!data.segments.some((segment) => segment.segmentId === selectedSegmentId.value) && data.segments.length > 0) {
      selectedSegmentId.value = data.segments[0].segmentId
    }
    draftDirty.value = false
  }

  // ---------------------------------------------------------------- 要素

  function setLabel(code: string) {
    if (!selectedSegmentId.value || !canEdit.value) return
    const existing = elements.value.find((e) => e.segmentId === selectedSegmentId.value)
    if (existing) {
      existing.labelCode = code
    } else {
      elements.value.push({ segmentId: selectedSegmentId.value, labelCode: code, propositionText: null })
    }
    draftDirty.value = true
  }

  function clearLabel() {
    if (!selectedSegmentId.value || !canEdit.value) return
    elements.value = elements.value.filter((e) => e.segmentId !== selectedSegmentId.value)
    draftDirty.value = true
  }

  function setPropositionText(value: string) {
    if (!canEdit.value) return
    const existing = elements.value.find((e) => e.segmentId === selectedSegmentId.value)
    if (existing) {
      existing.propositionText = value || null
      draftDirty.value = true
    }
  }

  // ---------------------------------------------------------------- 关系

  function addMember(type: Member['type'], id: string) {
    if (!canEdit.value || !id) return
    if (builderMembers.value.some((m) => m.type === type && m.id === id)) return
    builderMembers.value.push({ type, id })
  }

  function removeMember(index: number) {
    if (canEdit.value) builderMembers.value.splice(index, 1)
  }

  function memberLabel(member: Member): string {
    if (member.type === 'segment') {
      const segment = segments.value.find((s) => s.segmentId === member.id)
      const element = elements.value.find((e) => e.segmentId === member.id)
      return `${segment ? 'P' + segment.ordinal : '?'}（${element?.labelCode ?? '未标注'}）`
    }
    const relation = relations.value.find((r) => r.id === member.id)
    return relation ? `${relation.kind}(…)` : '关系节点'
  }

  function identityRepresentatives(nodes: RelationNodeInput[]) {
    const groups: Set<string>[] = []
    const ordinals = new Map(segments.value.map(segment => [segment.segmentId, segment.ordinal]))
    const byId = new Map(nodes.map(node => [node.id, node]))
    const identityMembers = new Map<string, Set<string>>()
    function membersOf(node: RelationNodeInput, visited = new Set<string>()): Set<string> {
      if (visited.has(node.id) || node.kind !== 'I') return new Set()
      const previous = identityMembers.get(node.id)
      if (previous) return previous
      visited.add(node.id)
      const members = new Set<string>()
      for (const arg of node.args) {
        if (arg.segmentId) members.add(arg.segmentId)
        const child = arg.relationId ? byId.get(arg.relationId) : undefined
        if (child) membersOf(child, visited).forEach(id => members.add(id))
      }
      visited.delete(node.id)
      identityMembers.set(node.id, members)
      return members
    }
    for (const node of nodes) {
      if (node.kind !== 'I') continue
      const group = new Set(membersOf(node))
      if (group.size < 2) continue
      for (let i = groups.length - 1; i >= 0; i--) {
        if ([...groups[i]].some(id => group.has(id))) {
          groups[i].forEach(id => group.add(id))
          groups.splice(i, 1)
        }
      }
      groups.push(group)
    }
    const aliases = new Map<string, string>()
    for (const group of groups) {
      const ordered = [...group].sort((a, b) => (ordinals.get(a) ?? 0) - (ordinals.get(b) ?? 0))
      const representative = ordered.at(-1)
      if (representative) group.forEach(id => aliases.set(id, representative))
    }
    const relationIds = new Map<string, string>()
    for (const [id, members] of identityMembers) {
      const member = members.values().next().value
      const representative = member ? aliases.get(member) : undefined
      if (representative) relationIds.set(id, representative)
    }
    return { segments: aliases, relations: relationIds }
  }

  const representatives = computed(() => identityRepresentatives(relations.value))

  function addRelation() {
    if (!canEdit.value) return
    const kind = builderKind.value
    if (relationBlock.value) {
      toastWarn(relationBlock.value)
      return
    }
    const id = crypto.randomUUID()
    const args = builderMembers.value.map(member => {
      if (member.type === 'segment') {
        return { segmentId: kind === 'I' ? member.id : representatives.value.segments.get(member.id) ?? member.id }
      }
      const representative = representatives.value.relations.get(member.id)
      return representative ? { segmentId: representative } : { relationId: member.id }
    })
    if (new Set(args.map(arg => arg.segmentId ?? arg.relationId)).size !== args.length) {
      toastWarn('参数引用同一组命题，请选择不同的代表')
      return
    }
    const next = { id, kind, args }
    if (kind === 'I') {
      const aliases = identityRepresentatives([...relations.value, next])
      const affected = relations.value.flatMap(relation => {
        if (relation.kind === 'I') return []
        const before = relationExpression(relation)
        const after = relationExpression(relation, new Set(), aliases)
        return before === after ? [] : [before + ' → ' + after]
      })
      const representativeId = aliases.segments.get(args[0].segmentId!)
      const ordinal = segments.value.find(segment => segment.segmentId === representativeId)?.ordinal
      const impact = affected.length ? affected.join('\n') : '无现有关系受影响'
      if (!window.confirm('确认这些命题语义等同，并使用 P' + ordinal + ' 作为代表？\n' + impact)) return
    }
    relations.value.push(next)
    roots.value.push(id)
    builderMembers.value = []
    draftDirty.value = true
  }

  function removeRelation(id: string) {
    if (!canEdit.value) return
    const dependents = relations.value.filter((relation) =>
      relation.args.some((arg) => arg.relationId === id)
    )
    if (dependents.length > 0 && !confirm('该关系被其他关系引用，删除后需要一并删除依赖关系。是否继续？')) {
      return
    }
    const toRemove = new Set<string>([id])
    let changed = true
    while (changed) {
      changed = false
      for (const relation of relations.value) {
        if (toRemove.has(relation.id)) continue
        if (relation.args.some((arg) => arg.relationId && toRemove.has(arg.relationId))) {
          toRemove.add(relation.id)
          changed = true
        }
      }
    }
    relations.value = relations.value.filter((relation) => !toRemove.has(relation.id))
    roots.value = roots.value.filter((root) => !toRemove.has(root))
    draftDirty.value = true
  }

  function toggleRoot(id: string) {
    if (!canEdit.value) return
    const index = roots.value.indexOf(id)
    if (index >= 0) {
      roots.value.splice(index, 1)
    } else {
      roots.value.push(id)
    }
    draftDirty.value = true
  }

  function relationExpression(relation: RelationNodeInput, ancestors = new Set<string>(),
                              aliases = representatives.value): string {
    if (ancestors.has(relation.id)) return '（循环引用）'
    const visited = new Set(ancestors).add(relation.id)
    const parts = relation.args.map((arg) => {
      if (arg.segmentId) {
        const id = relation.kind === 'I' ? arg.segmentId : aliases.segments.get(arg.segmentId) ?? arg.segmentId
        const segment = segments.value.find(s => s.segmentId === id)
        return segment ? `P${segment.ordinal}` : '?'
      }
      const representative = relation.kind === 'I' || !arg.relationId ? undefined : aliases.relations.get(arg.relationId)
      if (representative) {
        const segment = segments.value.find(item => item.segmentId === representative)
        return segment ? 'P' + segment.ordinal : '?'
      }
      const child = relations.value.find(r => r.id === arg.relationId)
      return child ? relationExpression(child, visited, aliases) : '?'
    })
    return `${relation.kind}(${parts.join(', ')})`
  }

  // ---------------------------------------------------------------- 保存/提交

  function draftPayload() {
    return {
      segVersionId: draft.value?.segVersionId, guideVersionId: draft.value?.guideVersionId,
      elements: elements.value, relationNodes: relations.value, roots: roots.value
    }
  }

  async function saveDraft() {
    if (!draft.value || !canEdit.value) return
    const sentPayload = JSON.stringify(draftPayload())
    busy.value = true
    try {
      const result = await api.put<DraftView>(
        `/tasks/${taskId}/drafts/me`,
        JSON.parse(sentPayload),
        draft.value.revision
      )
      saveError.value = ''
      saveConflict.value = false
      saveUncertain.value = false
      if (JSON.stringify(draftPayload()) === sentPayload) {
        installDraft(result)
      } else {
        // 返回值只确认请求发出时的快照；后续本地编辑继续使用新的修订号保存。
        draft.value = result
        draftDirty.value = true
      }
      if (hasPendingRelation.value) {
        toastWarn('草稿已保存，尚未添加的关系只保留在本页')
      } else if (result.warnings.length > 0) {
        toastWarn(`草稿已保存，存在 ${result.warnings.length} 条指南提示`)
      } else {
        toastOk(`草稿已保存（修订号 ${result.revision}）`)
      }
    } catch (e) {
      saveError.value = errorMessage(e)
      saveConflict.value = Boolean(e && typeof e === 'object' && 'status' in e && (e.status === 409 || e.status === 412))
      saveUncertain.value = isWriteUncertain(e)
      if (saveUncertain.value) toastWarn('草稿保存结果待确认。' + saveError.value)
      else toastError(saveError.value)
    } finally {
      busy.value = false
    }
  }

  async function restartDraft() {
    if (!draft.value?.staleSegmentation || !task.value?.canAnnotate || busy.value || submission.refreshError.value) return
    if (!window.confirm('统一切割已经变更。确认基于当前切割建立空白草稿？当前草稿内容将清空，历史提交继续保留。')) return
    busy.value = true
    try {
      const result = await api.put<DraftView>(`/tasks/${taskId}/drafts/me`, {
        segVersionId: draft.value.activeSegVersionId,
        guideVersionId: draft.value.guideVersionId,
        elements: [], relationNodes: [], roots: []
      }, draft.value.revision)
      installDraft(result)
      builderMembers.value = []
      highlightRelation.value = null
      toastOk('已基于当前统一切割建立空白草稿，历史提交保留')
    } catch (e) {
      if (isWriteUncertain(e)) toastWarn('空白草稿创建结果待确认，请重新加载后核对。' + errorMessage(e))
      else toastError(errorMessage(e))
    } finally {
      busy.value = false
    }
  }

  async function submitAnnotation() {
    if (!draft.value || !canSubmitAnnotation.value) {
      if (submissionBlock.value && !busy.value) toastWarn(submissionBlock.value)
      return
    }
    const { revision, segVersionId } = draft.value
    await submission.submit(idempotencyKey => api.post(`/tasks/${taskId}/submissions`, { segVersionId }, {
      ifMatch: revision, idempotencyKey
    }))
  }

  function selectSegment(segmentId: string) {
    selectedSegmentId.value = segmentId
  }


  return { submission, submissionBlock, canSubmitAnnotation, hasPendingRelation, saveUncertain,
    saveError, saveConflict, draft, elements, relations, roots, selectedSegmentId, highlightRelation, draftDirty, builderKind, builderMembers,
    propositionLabels, nonPropositionLabels, segments, selectedSegment, selectedLabel, currentKindDef, builderHint, relationBlock,
    labelHelp, validityBanner, canEdit, loadDraft, installDraft, setLabel, clearLabel, setPropositionText, addMember, removeMember, memberLabel,
    addRelation, removeRelation, toggleRoot, relationExpression, draftPayload, saveDraft, submitAnnotation, restartDraft, selectSegment }
}
