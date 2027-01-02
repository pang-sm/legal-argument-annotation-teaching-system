<script setup lang="ts">
import { computed, nextTick, onMounted, reactive, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { api, errorMessage } from '@/api/client'
import type { RuleSet, TaskView } from '@/api/types'
import HomeHero from '@/components/home/HomeHero.vue'
import WorkingDiagram from '@/components/WorkingDiagram.vue'
import RelationTree from '@/components/RelationTree.vue'
import type { Pick, Point } from '@/utils/workingDiagram'
import { cpLength, toCp, toUtf16 } from '@/utils/codepoints'
import GraphCanvas from '@/components/GraphCanvas.vue'
import LoadError from '@/components/LoadError.vue'
import LabelBadge from '@/components/LabelBadge.vue'
import TaskWorkflowProgress from '@/components/TaskWorkflowProgress.vue'
import { toastError, toastOk } from '@/stores/toast'
import { useSegmentationProposal } from '@/composables/useSegmentationProposal'
import { useAnnotationDraft } from '@/composables/useAnnotationDraft'
import { useUnsavedChanges } from '@/composables/useUnsavedChanges'
import { extractLabelName, groupLabelsByGuide, resolveSectionTitle } from '@/utils/labelGuide'
import { roleLabel } from '@/utils/task'

type Stage = 'segment' | 'element' | 'relation' | 'graph'
type MobilePane = 'left' | 'mid' | 'right'

const route = useRoute()
const taskId = String(route.params.id)
const task = ref<TaskView | null>(null)
const ruleSet = ref<RuleSet | null>(null)
const stage = ref<Stage>('segment')
const mobilePane = ref<MobilePane>('mid')
const lookupCollapsed = ref(false)
const segmentationGuideLink = computed(() => {
  const section = ruleSet.value?.sections?.find(section => section.sectionKey === 'granularity' || /^§?2\.3(?:\s|$)/.test(section.title))
  return `/guide?version=${task.value?.guideVersionId ?? ''}${section ? '#guide-' + section.sectionKey : ''}`
})
const onlyUnlabeled = ref(false)
const loading = ref(true)
const busy = ref(false)
const error = ref('')

const {
  submission: proposalSubmission,
  submissionBlock: proposalSubmissionBlock,
  canSubmitProposal,
  canReviseProposal,
  revisionUncertain,
  saveUncertain: proposalSaveUncertain,
  saveError: proposalSaveError,
  saveConflict: proposalSaveConflict,
  proposal,
  spans,
  selectedSpanIndex,
  splitMode,
  proposalDirty,
  canEditProposal,
  splitCandidates,
  loadProposal,
  spanText,
  spanLength,
  selectSpan,
  mergeWithNext,
  mergeWithPrevious,
  splitAt,
  resetSpans, undoSplit, canUndo,
  saveProposal,
  reviseProposal,
  submitProposal
} = useSegmentationProposal(taskId, task, busy, refreshTask)

const {
  submission: draftSubmission,
  submissionBlock: draftSubmissionBlock,
  canSubmitAnnotation,
  hasPendingRelation,
  saveUncertain: draftSaveUncertain,
  saveError: draftSaveError,
  saveConflict: draftSaveConflict,
  draft,
  elements,
  relations,
  roots,
  selectedSegmentId,
  highlightRelation,
  draftDirty,
  builderKind,
  builderMembers,
  propositionLabels,
  nonPropositionLabels,
  segments,
  selectedSegment,
  selectedLabel,
  currentKindDef,
  builderHint,
  relationBlock,
  labelHelp,
  validityBanner,
  canEdit,
  loadDraft,
  setLabel,
  clearLabel,
  setPropositionText,
  addMember,
  removeMember,
  memberLabel,
  addRelation,
  removeRelation,
  toggleRoot,
  relationExpression,
  draftPayload,
  saveDraft,
  submitAnnotation,
  restartDraft,
  selectSegment
} = useAnnotationDraft(taskId, task, ruleSet, busy, refreshTask)

const submissions = reactive([
  { name: '切割提案', ...proposalSubmission },
  { name: '独立结果', ...draftSubmission }
])
useUnsavedChanges(computed(() => proposalDirty.value || draftDirty.value || hasPendingRelation.value ||
  revisionUncertain.value || submissions.some(item => item.pending)))

const stageEnabled = computed(() => ({
  element: Boolean(task.value?.unifiedConfirmed),
  relation: Boolean(task.value?.unifiedConfirmed),
  graph: Boolean(task.value?.unifiedConfirmed)
}))

const labeledCount = computed(() => elements.value.filter((e) => Boolean(e.labelCode)).length)
const labeledPercent = computed(() =>
  segments.value.length > 0 ? Math.round((labeledCount.value / segments.value.length) * 100) : 0
)

const filteredSegments = computed(() => {
  if (stage.value === 'relation' && !onlyUnlabeled.value) return propositions.value
  if (!onlyUnlabeled.value) return segments.value
  return segments.value.filter((seg) => !elements.value.find((e) => e.segmentId === seg.segmentId)?.labelCode)
})

const selectedSegmentIndex = computed(() =>
  segments.value.findIndex((seg) => seg.segmentId === selectedSegmentId.value)
)

const warningSegmentIds = computed(() => {
  const set = new Set<string>()
  for (const w of draft.value?.warnings ?? []) {
    if (w.objectId) set.add(w.objectId)
  }
  return set
})

const unlabeledSegmentCount = computed(() =>
  Math.max(0, segments.value.length - labeledCount.value)
)

const activeDefinitionGuideLink = computed(() => {
  const key = activeDefinitionLabel.value?.sectionKey
  if (!key || !task.value?.guideVersionId) return null
  return `/guide?version=${task.value.guideVersionId}#guide-${key}`
})

const builderPreviewText = computed(() => {
  if (builderMembers.value.length === 0) return ''
  const sep = orderedKind.value ? ' → ' : ' ⊕ '
  if (orderedKind.value) {
    const first = builderMembers.value[0] ? memberExpression(builderMembers.value[0]) : '待选槽位 1'
    const second = builderMembers.value[1] ? memberExpression(builderMembers.value[1]) : '待选槽位 2'
    return `${builderKind.value}：${first}${sep}${second}`
  }
  return `${builderKind.value}：${builderMembers.value.map(memberExpression).join(sep)}`
})

const builderRemainingHint = computed(() => {
  if (builderMembers.value.length === 0) return ''
  if (orderedKind.value) {
    if (builderMembers.value.length < 2) return `未完成关系：还需选择第 ${builderMembers.value.length + 1} 个参数后才能添加`
    if (builderMembers.value.length > 2) return '有向关系仅接受 2 个参数，请先移除多余参数'
    return relationBlock.value || '参数已齐备，可点击下方按钮添加关系'
  }
  if (relationBlock.value) return '未完成关系：' + relationBlock.value
  return '已满足最少成员数，可直接添加或继续追加成员'
})

function jumpToNextUnlabeled() {
  if (!segments.value.length) return
  const start = Math.max(0, selectedSegmentIndex.value + 1)
  for (let offset = 0; offset < segments.value.length; offset++) {
    const seg = segments.value[(start + offset) % segments.value.length]
    const labeled = Boolean(elements.value.find((e) => e.segmentId === seg.segmentId)?.labelCode)
    if (!labeled) {
      focusSegment(seg.segmentId)
      return
    }
  }
}

async function focusSegment(segmentId: string) {
  selectSegment(segmentId)
  if (stage.value === 'relation') {
    lookupCollapsed.value = false
    mobilePane.value = 'left'
    if (!filteredSegments.value.some(segment => segment.segmentId === segmentId)) onlyUnlabeled.value = false
  }
  await nextTick()
  const el = document.getElementById(`wb-seg-${segmentId}`)
  el?.scrollIntoView?.({ behavior: 'smooth', block: 'nearest' })
}

function relationSegmentIds(relation: { args: { segmentId?: string | null; relationId?: string | null }[] }): string[] {
  const seen = new Set<string>()
  const out: string[] = []
  const visited = new Set<string>()
  const visit = (args: { segmentId?: string | null; relationId?: string | null }[], depth = 0) => {
    if (depth > 20) return
    for (const arg of args) {
      if (arg.segmentId && !seen.has(arg.segmentId)) {
        seen.add(arg.segmentId)
        out.push(arg.segmentId)
      } else if (arg.relationId && !visited.has(arg.relationId)) {
        visited.add(arg.relationId)
        const child = relations.value.find((r) => r.id === arg.relationId)
        if (child) visit(child.args, depth + 1)
      }
    }
  }
  visit(relation.args)
  return out
}

const allLabels = computed(() => [...propositionLabels.value, ...nonPropositionLabels.value])
const labelGroups = computed(() => {
  const ordered = groupLabelsByGuide(allLabels.value).flatMap(group => group.labels)
  return [
    { key: 'proposition', title: '命题要素', proposition: true, labels: ordered.filter(label => label.proposition) },
    { key: 'non-proposition', title: '非命题要素', proposition: false, labels: ordered.filter(label => !label.proposition) }
  ].filter(group => group.labels.length)
})
const orderedLabels = computed(() => labelGroups.value.flatMap((group) => group.labels))
const previewLabelCode = ref<string | null>(null)
const tagContainerRef = ref<HTMLElement | null>(null)

watch(selectedSegmentId, () => {
  previewLabelCode.value = null
})

const activeDefinitionLabel = computed(() => {
  const code = previewLabelCode.value ?? selectedLabel.value?.labelCode ?? null
  if (!code) return null
  return orderedLabels.value.find((label) => label.code === code) ?? labelHelp.value
})

const isPreviewingOtherLabel = computed(() =>
  Boolean(previewLabelCode.value && previewLabelCode.value !== selectedLabel.value?.labelCode)
)

const activeDefinitionSection = computed(() =>
  resolveSectionTitle(activeDefinitionLabel.value?.sectionKey, ruleSet.value?.sections ?? [])
)

function selectElementLabel(code: string) {
  setLabel(code)
  previewLabelCode.value = null
}

function onTagFocusOut(event: FocusEvent) {
  const next = event.relatedTarget as Node | null
  if (next instanceof Element && next.closest('.label-definition-panel')) return
  if (!next || !tagContainerRef.value?.contains(next)) {
    previewLabelCode.value = null
  }
}

function onTagKeydown(event: KeyboardEvent, code: string) {
  const list = orderedLabels.value
  if (!list.length) return
  if (event.key === 'Escape') {
    previewLabelCode.value = null
    return
  }
  const current = list.findIndex((label) => label.code === code)
  if (current < 0) return
  let nextIndex = -1
  if (event.key === 'ArrowRight' || event.key === 'ArrowDown') {
    nextIndex = (current + 1) % list.length
  } else if (event.key === 'ArrowLeft' || event.key === 'ArrowUp') {
    nextIndex = (current - 1 + list.length) % list.length
  } else if (event.key === 'Home') {
    nextIndex = 0
  } else if (event.key === 'End') {
    nextIndex = list.length - 1
  }
  if (nextIndex < 0) return
  event.preventDefault()
  const targetCode = list[nextIndex].code
  previewLabelCode.value = targetCode
  const targetBtn = Array.from(
    tagContainerRef.value?.querySelectorAll<HTMLButtonElement>('button[data-label-code]') ?? []
  ).find((btn) => btn.dataset.labelCode === targetCode)
  targetBtn?.focus()
}

const orderedKind = computed(() => ['S', 'A', 'M'].includes(builderKind.value))
const memberSlots = computed(() => orderedKind.value
  ? Array.from({ length: Math.max(2, builderMembers.value.length) }, (_, index) => builderMembers.value[index] ?? null)
  : builderMembers.value)

function memberTitle(index: number) {
  if (orderedKind.value && index > 1) return `额外参数 ${index + 1}（有向关系仅接受两个参数，请移除）`
  if (builderKind.value === 'S') return index === 0 ? '槽位 1 · 支持者（前提命题或子关系）' : '槽位 2 · 被支持目标（结论命题）'
  if (builderKind.value === 'A') return index === 0 ? '槽位 1 · 反对者（攻击命题）' : '槽位 2 · 被反对目标（命题或支持关系）'
  if (builderKind.value === 'M') return index === 0 ? '槽位 1 · 匹配者（通常为个别判断）' : '槽位 2 · 被匹配者（通常为一般判断）'
  return `${builderKind.value === 'J' ? '组合成员' : '同一命题'} ${index + 1}（无方向）`
}

function memberExpression(member: { type: 'segment' | 'relation'; id: string }) {
  if (member.type === 'segment') return memberLabel(member)
  const relation = relations.value.find(relation => relation.id === member.id)
  return relation ? relationExpression(relation) : '关系已删除，请移除此参数'
}

function swapMembers() {
  if (!canEdit.value || !orderedKind.value || builderMembers.value.length !== 2) return
  builderMembers.value = [builderMembers.value[1], builderMembers.value[0]]
}

function selectStage(next: Stage) {
  if (next !== 'segment' && !task.value?.unifiedConfirmed) return
  if (panel.value === 'list' && next === 'graph') panel.value = 'live'
  stage.value = next
  mobilePane.value = next === 'graph' ? 'right' : 'mid'
}

const docTypeLabel = computed(() => {
  switch (task.value?.documentType) {
    case 'ORDINARY':
      return '普通裁判文书'
    case 'GUIDING':
      return '指导性案例'
    case 'REFERENCE':
      return '参考案例'
    default:
      return task.value?.documentType ?? ''
  }
})

const saveStatus = computed(() => {
  if (proposalSaveUncertain.value || draftSaveUncertain.value) return { cls: 'pill-demo', text: '保存结果待确认 · 本地修改已保留' }
  if (proposalSaveError.value || draftSaveError.value) return { cls: 'pill-err', text: '保存失败 · 本地修改已保留' }
  if (stage.value === 'segment') {
    if (proposalSubmission.uncertain.value) return { cls: 'pill-demo', text: '切割提案提交结果待确认' }
    if (proposalDirty.value) return { cls: 'pill-demo', text: '切割提案有未保存修改' }
    if (!proposal.value?.revision) return { cls: 'pill-demo', text: '切割提案尚未保存' }
    if (proposalSubmission.submitted.value || proposal.value.state === 'SUBMITTED') return { cls: 'pill-ok', text: '切割提案已提交' }
    return { cls: 'pill-off', text: '切割提案已同步' }
  }
  if (draftSubmission.uncertain.value) return { cls: 'pill-demo', text: '独立结果提交结果待确认' }
  if (hasPendingRelation.value) return { cls: 'pill-demo', text: draftDirty.value ? '草稿有未保存修改 · 关系尚未添加' : '关系尚未添加' }
  if (draftDirty.value) return { cls: 'pill-demo', text: '标注草稿有未保存修改' }
  if (!draft.value?.revision) return { cls: 'pill-demo', text: '标注草稿尚未保存' }
  if (draftSubmission.submitted.value) return { cls: 'pill-ok', text: '本修订已提交独立结果' }
  return { cls: 'pill-off', text: '标注草稿已同步' }
})

function labelTagClass(code: string): string {
  if (code.startsWith('GM')) return 'tag-GM'
  if (code.startsWith('SM')) return 'tag-SM'
  if (code === 'SF') return 'tag-SF'
  if (code === 'GF') return 'tag-GF'
  return ''
}

function stepSegment(delta: number) {
  if (segments.value.length === 0) return
  const next = selectedSegmentIndex.value + delta
  if (next >= 0 && next < segments.value.length) {
    void focusSegment(segments.value[next].segmentId)
  }
}

const propositionRoleLabels: Record<string, string> = {
  PREMISE: '前提',
  INTERMEDIATE_CONCLUSION: '子结论',
  CONCLUSION: '结论'
}

function relationKindName(kind: string): string {
  return { S: '支持', A: '反对', J: '组合', M: '匹配', I: '同一' }[kind] ?? kind
}

function relationSymbol(kind: string): string {
  return { S: '●', A: '○', J: '⊕', M: '⊕→', I: '/' }[kind] ?? ''
}

async function copyLocalBackup(kind: 'proposal' | 'draft') {
  const payload = kind === 'proposal'
    ? { spans: spans.value }
    : { ...draftPayload(),
        ...(hasPendingRelation.value ? { pendingRelation: { kind: builderKind.value, members: builderMembers.value } } : {}) }
  try {
    await navigator.clipboard.writeText(JSON.stringify(payload, null, 2))
    toastOk('已复制本地备份')
  } catch (e) {
    toastError(`复制失败：${errorMessage(e)}`)
  }
}

async function refreshTask() {
  task.value = await api.get<TaskView>(`/tasks/${taskId}`)
  if (task.value.canAnnotate && task.value.unifiedConfirmed && !draft.value) await loadDraft()
}

async function loadAll() {
  loading.value = true
  error.value = ''
  try {
    await refreshTask()
    ruleSet.value = await api.get<RuleSet>(`/guides/${task.value!.guideVersionId}`)
    if (task.value!.canAnnotate) await loadProposal()
  } catch (e) {
    error.value = errorMessage(e)
    toastError(error.value)
  } finally {
    loading.value = false
  }
}

const desk = ref<HTMLElement>()
const cut = ref<number | null>(null)
const currentSpan = computed(() => spans.value[selectedSpanIndex.value ?? -1])
watch([selectedSpanIndex, spans, proposal], () => { cut.value = null }, { deep: true, flush: 'sync' })
const validCut = computed(() => !!currentSpan.value && !!cut.value && Number.isInteger(cut.value) &&
  cut.value > 0 && cut.value < currentSpan.value.endCp - currentSpan.value.startCp)

function locateCut(e: MouseEvent, index: number) {
  selectSpan(index)
  cut.value = null
  if (!canEditProposal.value || !e.detail) return
  const quote = (e.currentTarget as HTMLElement).querySelector('.quote')
  if (!quote) return
  const doc = document as Document & {
    caretPositionFromPoint?: (x: number, y: number) => { offsetNode: Node; offset: number } | null
  }
  const point = doc.caretPositionFromPoint?.(e.clientX, e.clientY)
  const range = document.caretRangeFromPoint?.(e.clientX, e.clientY)
  const text = point?.offsetNode ?? range?.startContainer
  if (!text || text.nodeType !== Node.TEXT_NODE || !quote.contains(text)) return
  const value = text.textContent ?? ''
  let cp = toCp(value, point?.offset ?? range?.startOffset ?? 0)
  // 浏览器对字形左半边返回字前插入点，工作台始终在点击的字后切割。
  const box = document.createRange()
  box.setStart(text, toUtf16(value, cp))
  box.setEnd(text, toUtf16(value, cp + 1))
  const rect = box.getBoundingClientRect()
  if (e.clientX >= rect.left && e.clientY >= rect.top && e.clientY <= rect.bottom) cp++
  box.selectNodeContents(quote)
  box.setEnd(text, 0)
  cp += cpLength(box.toString())
  if (cp > 0 && cp < spans.value[index].endCp - spans.value[index].startCp) cut.value = cp
  void nextTick(() => desk.value?.querySelector('.wb-mid .seg-item.on')?.scrollIntoView?.({ block: 'nearest' }))
}

const panel = ref<'live' | 'list' | 'saved'>('live')
const hover = ref('')
const positions = reactive(new Map<string, Point>())
const propositions = computed(() => {
  const codes = new Set(propositionLabels.value.map(label => label.code))
  const ids = new Set(elements.value.filter(e => e.labelCode && codes.has(e.labelCode)).map(e => e.segmentId))
  return segments.value.filter(s => ids.has(s.segmentId))
})
const unused = computed(() => {
  const used = new Set(relations.value.flatMap(r => r.args.map(a => a.segmentId)))
  return propositions.value.filter(s => !used.has(s.segmentId))
})
const pending = computed(() => relationBlock.value || stage.value !== 'relation' ? undefined : {
  id: 'preview', kind: builderKind.value,
  args: builderMembers.value.map(m => m.type === 'segment' ? { segmentId: m.id } : { relationId: m.id })
})
function pick(item: Pick) {
  if (item.type === 'segment') selectSegment(item.id)
  else highlightRelation.value = item.id
  if (stage.value !== 'relation' || !canEdit.value) return
  const i = builderMembers.value.findIndex(m => m.type === item.type && m.id === item.id)
  if (i >= 0) removeMember(i)
  else addMember(item.type, item.id)
}
function chooseEvidence(id: string) {
  if (stage.value === 'relation' && !onlyUnlabeled.value) return pick({ type: 'segment', id })
  selectSegment(id)
  if (stage.value === 'relation') selectStage('element')
  mobilePane.value = 'mid'
}
function moveEvidence(e: KeyboardEvent, delta: number) {
  const index = filteredSegments.value.findIndex(s => s.segmentId === selectedSegmentId.value)
  const next = filteredSegments.value[index + delta]
  if (!next) return
  e.preventDefault()
  selectSegment(next.segmentId)
  document.getElementById('wb-seg-' + next.segmentId)?.focus()
}

const widths = ref([27, 35, 38])
let resize: { index: number; x: number; initial: number[]; total: number } | undefined
function adjust(index: number, delta: number, initial = widths.value) {
  const next = [...initial]
  const shift = Math.min(initial[index+1] - 21, Math.max(21 - initial[index], delta))
  next[index] += shift
  next[index+1] -= shift
  widths.value = next
}
function startResize(e: PointerEvent, index: number) {
  const handle = e.currentTarget as HTMLElement
  handle.setPointerCapture(e.pointerId)
  resize = { index, x:e.clientX, initial:widths.value, total:desk.value!.clientWidth }
}
function resizePane(e: PointerEvent) {
  if (resize) adjust(resize.index, (e.clientX - resize.x) * 100 / resize.total, resize.initial)
}
const columns = computed(() => stage.value === 'relation' && !lookupCollapsed.value
  ? widths.value.map(w => 'minmax(0,' + w + 'fr)').join(' 16px ') : undefined)
watch(() => draft.value?.segVersionId, () => { positions.clear(); panel.value = 'live' })

onMounted(loadAll)
</script>

<template>
  <div v-if="loading" class="empty">加载工作台数据…</div>
  <LoadError v-else-if="error" :error="error" @retry="loadAll" />
  <div v-else-if="task" class="workbench-page">
    <HomeHero class="bench-hero">
      <h1>标注<em>工作台</em></h1>
      <div class="task-name">
        <strong :title="task.name">{{ task.name }}</strong>
        <small>{{ task.kind === 'DEMO' ? '示范任务' : '正式任务' }}　/　{{ task.documentTitle }}</small>
      </div>
      <router-link class="guide" target="_blank" rel="noopener" :to="stage === 'segment' ? segmentationGuideLink : '/guide?version=' + task.guideVersionId">标注指南　{{ task.guideVersionCode }} ↗</router-link>
    </HomeHero>
    <div class="bench-wrap">
    <div v-if="!task.canAnnotate" class="empty">
      当前身份没有该任务的个人标注权限。<router-link :to="'/tasks/' + taskId + '/result'">查看任务成果 ↗</router-link>
    </div>
    <template v-else>
    <section class="wb-toolbar" aria-label="工作台状态与操作栏">
      <div class="wb-toolbar-bottom">
        <div class="stage-tabs" role="group" aria-label="四阶段标注流程">
          <button type="button" class="stage-tab" :class="{ on: stage === 'segment' }" :aria-pressed="stage === 'segment'" @click="selectStage('segment')"><i>①</i> 文本切割</button>
          <button type="button" class="stage-tab" :class="{ on: stage === 'element' }" :disabled="!stageEnabled.element" :aria-pressed="stage === 'element'" @click="selectStage('element')"><i>②</i> 要素类型</button>
          <button type="button" class="stage-tab" :class="{ on: stage === 'relation' }" :disabled="!stageEnabled.relation" :aria-pressed="stage === 'relation'" @click="selectStage('relation')"><i>③</i> 关系标注</button>
          <button type="button" class="stage-tab" :class="{ on: stage === 'graph' }" :disabled="!stageEnabled.graph" :aria-pressed="stage === 'graph'" @click="selectStage('graph')"><i>④</i> 图示审查</button>
        </div>

        <div class="wb-actions" aria-label="当前阶段保存与提交">
        <template v-if="stage === 'segment'">
          <button type="button" class="btn btn-ghost sm" :disabled="!canEditProposal" @click="saveProposal">保存切割</button>
          <button type="button" class="btn btn-primary sm" :disabled="!canSubmitProposal" :title="proposalSubmissionBlock" @click="submitProposal">提交切割提案</button>
          <button v-if="proposal?.feedback && proposal.state === 'SUBMITTED'" type="button"
            class="btn btn-primary sm" :disabled="!canReviseProposal" @click="reviseProposal">创建修订草稿</button>
          <p v-if="proposal?.feedback" class="alert alert-warn">切割退修意见｜{{ proposal.feedback.note }}</p>
        </template>
        <template v-else>
          <button type="button" class="btn btn-ghost sm" :disabled="busy || !canEdit" @click="saveDraft">保存草稿</button>
          <button v-if="stage !== 'graph'" class="btn btn-ghost sm" @click="selectStage(stage === 'element' ? 'relation' : 'graph')">{{ stage === 'element' ? '关系标注' : '论证图复核' }} →</button>
          <button type="button" class="btn btn-primary sm" :disabled="!canSubmitAnnotation" :title="draftSubmissionBlock" @click="submitAnnotation">提交独立结果</button>
        </template>
        </div>
      </div>
      <span class="wb-save-status" :class="saveStatus.cls" role="status">{{ saveStatus.text }}</span>
    </section>
    <template v-for="item in submissions" :key="item.name">
      <div v-if="item.refreshError" class="alert alert-warn" role="alert">
        {{ item.name }}已提交，刷新失败。{{ item.refreshError }}
        <button type="button" class="btn btn-ghost sm" :disabled="busy" @click="item.retryRefresh">重新加载{{ item.name }}</button>
      </div>
      <p v-else-if="item.uncertain" class="alert alert-warn" role="alert">
        {{ item.name }}提交结果待确认，请使用原提交按钮重试，系统会复用同一操作键。
      </p>
    </template>
    <p v-if="revisionUncertain" class="alert alert-warn" role="alert">修订草稿创建结果待确认，请再次点击“创建修订草稿”核对结果。</p>
    <p v-if="stage !== 'relation' && (hasPendingRelation || (stage !== 'segment' && draftSubmissionBlock && canEdit && !draftDirty && !draftSaveError))"
      class="alert alert-warn" role="status">{{ draftSubmissionBlock }}</p>

    <!-- 保存失败持续显示，保留当前本地版本与原修订条件，重试不静默刷新。 -->
    <div v-if="proposalSaveError" class="alert alert-error proposal-save-error" role="alert">
      <p><b>切割{{ proposalSaveUncertain ? '保存结果待确认' : '保存失败' }}：</b>{{ proposalSaveError }}</p>
      <p v-if="proposalSaveConflict">服务端已有更新版本，当前切割提案基于旧版本。本地修改已保留，请先复制备份并核对版本。</p>
      <p v-else>本地切割边界已保留，可以重试保存。</p>
      <div class="row mt-sm">
        <button type="button" class="btn btn-primary sm" :disabled="!canEditProposal" @click="saveProposal">立即重试保存切割</button>
        <button type="button" class="btn btn-ghost sm" @click="copyLocalBackup('proposal')">复制本地切割备份</button>
      </div>
    </div>
    <div v-if="draftSaveError" class="alert alert-error draft-save-error" role="alert">
      <p><b>草稿{{ draftSaveUncertain ? '保存结果待确认' : '保存失败' }}：</b>{{ draftSaveError }}</p>
      <p v-if="draftSaveConflict">服务端已有更新版本，当前草稿基于旧版本。本地修改已保留，请先复制备份并核对版本。</p>
      <p v-else>本地要素与关系已保留，可以重试保存。</p>
      <div class="row mt-sm">
        <button type="button" class="btn btn-primary sm" :disabled="!canEdit" @click="saveDraft">立即重试保存草稿</button>
        <button type="button" class="btn btn-ghost sm" @click="copyLocalBackup('draft')">复制本地草稿备份</button>
      </div>
    </div>

    <!-- 状态提示条（未保存状态已在顶栏状态胶囊实时展示，避免重复提醒） -->
    <div v-if="validityBanner" class="alert alert-warn" role="alert">
      <div class="alert-row">
        <div class="alert-content">{{ validityBanner }}</div>
        <div v-if="draft?.staleSegmentation && task.canAnnotate" class="alert-actions">
          <button type="button" class="btn btn-warn sm" :disabled="busy || !!draftSubmission.refreshError.value" @click="restartDraft">基于当前切割建立空白草稿</button>
        </div>
      </div>
    </div>
    <div v-if="draft && draft.submitted" class="alert alert-ok">
      已有独立提交记录。可继续修订并再次提交，历史快照保留。
    </div>

    <!-- 窄屏面板切换器 -->
    <div v-if="stage !== 'graph'" class="wb-pane-switch" role="group" aria-label="窄屏面板切换">
      <button type="button" class="btn-mini" :aria-pressed="mobilePane === 'left'" :class="{ on: mobilePane === 'left' }" @click="mobilePane = 'left'; lookupCollapsed = false">原文与片段</button>
      <button type="button" class="btn-mini" :aria-pressed="mobilePane === 'mid'" :class="{ on: mobilePane === 'mid' }" @click="mobilePane = 'mid'">当前阶段编辑</button>
      <button v-if="stage === 'relation'" type="button" class="btn-mini" :aria-pressed="mobilePane === 'right'" :class="{ on: mobilePane === 'right' }" @click="mobilePane = 'right'">论证图示</button>
    </div>

    <div ref="desk" class="wb" :style="{ gridTemplateColumns:columns }" :class="['stage-'+stage, { 'lookup-collapsed':lookupCollapsed }]">
      <section v-if="stage !== 'graph' && (stage !== 'relation' || !lookupCollapsed)" class="wb-col wb-left" :class="{ 'pane-hidden-mobile': mobilePane !== 'left' }">
        <div class="wb-head">
          <b>{{ stage === 'relation' ? (onlyUnlabeled ? '待标片段' : '可用命题') : stage === 'segment' ? '裁判理由' : '统一片段' }}</b>
          <small v-if="stage==='segment'">我的切割提案　{{ proposal?.reasonLengthCp }} 字 · 原文只读</small>
          <button v-else class="btn-mini" :class="{on: onlyUnlabeled}" @click="onlyUnlabeled=!onlyUnlabeled">
            {{ onlyUnlabeled ? '显示全部' : '仅未标注' }}
          </button>
          <button v-if="stage === 'relation'" type="button" class="btn-mini" @click="lookupCollapsed = true; mobilePane = 'mid'">收起命题速查</button>
        </div>
        <div class="wb-body">
          <template v-if="stage==='segment'">
            <div class="reading">
              <span v-for="(span,index) in spans" :key="index" class="tseg" :class="{ on:selectedSpanIndex===index }"
                role="button" tabindex="0" @keydown.enter.prevent="selectSpan(index)" @keydown.space.prevent="selectSpan(index)"
                @click="locateCut($event,index)"><i>{{ String(index+1).padStart(2,'0') }}</i><span class="quote"><template
                  v-if="index===selectedSpanIndex && validCut && cut">{{ spanText(span.startCp,span.startCp+cut) }}<span
                    class="cut-mark" aria-hidden="true"></span>{{ spanText(span.startCp+cut,span.endCp) }}</template><template
                  v-else>{{ spanText(span.startCp,span.endCp) }}</template></span></span>
            </div>
          </template>
          <template v-else>
            <div class="seg-list">
              <p v-if="!filteredSegments.length" class="empty">{{ onlyUnlabeled ? '已完成全部片段的标注。' : '暂无命题，请先标注命题要素。' }}</p>
              <button v-for="segment in filteredSegments" :key="segment.segmentId" :id="'wb-seg-'+segment.segmentId" class="seg-item"
                :class="{on:selectedSegmentId===segment.segmentId || (stage==='relation' && (hover===segment.segmentId || builderMembers.some(m=>m.id===segment.segmentId)))}"
                @keydown.up="moveEvidence($event,-1)" @keydown.down="moveEvidence($event,1)"
                @mouseenter="hover=segment.segmentId" @mouseleave="hover=''"
                @click="chooseEvidence(segment.segmentId)">
                <small>{{ elements.find(e=>e.segmentId===segment.segmentId)?.labelCode }}
                  <b v-if="warningSegmentIds.has(segment.segmentId)">有提示</b>
                  <b v-if="stage==='relation' && builderMembers.some(m=>m.id===segment.segmentId)">#{{ builderMembers.findIndex(m=>m.id===segment.segmentId)+1 }}</b>
                </small>
                <i>P{{ segment.ordinal }}</i>{{ segment.quote }}
              </button>
            </div>
            <details v-if="stage === 'element'" class="ref-box wb-context-ref">
              <summary>查看完整裁判理由原文（{{ segments.length }} 段）</summary>
              <div class="text-frame mt-sm">
                <button
                  type="button"
                  v-for="segment in segments"
                  :key="segment.segmentId"
                  class="tseg"
                  :class="{ on: segment.segmentId === selectedSegmentId }"
                  @click="selectSegment(segment.segmentId)"
                >
                  <i>P{{ segment.ordinal }}</i>{{ segment.quote }}
                </button>
              </div>
            </details>
          </template>
        </div>
        <div v-if="stage==='segment'" class="wb-foot">
          <small>点击文字，在该字后定位切点</small>
          <input v-if="currentSpan && canEditProposal" v-model.number="cut" aria-label="段内切点（码点）" type="number" min="1"
            :max="currentSpan.endCp-currentSpan.startCp-1" placeholder="码点" />
          <button class="btn-mini main-btn" :disabled="!canEditProposal || !validCut" @click="cut && splitAt(cut)">在此切割</button>
          <button class="btn-mini" :disabled="!canUndo" @click="undoSplit">撤销</button>
          <button class="btn-mini" :disabled="!canEditProposal" @click="resetSpans">恢复为整段</button>
        </div>
        <div v-if="stage==='element'" class="wb-foot">
          <button class="btn-mini" :disabled="selectedSegmentIndex<=0" @click="stepSegment(-1)">上一片段</button>
          <button class="btn-mini" :disabled="selectedSegmentIndex>=segments.length-1" @click="stepSegment(1)">下一片段</button>
          <button class="btn-mini" :disabled="!unlabeledSegmentCount" @click="jumpToNextUnlabeled">下一未标（{{ unlabeledSegmentCount }}）</button>
          <span>已标 {{ labeledCount }}/{{ segments.length }}</span>
        </div>
      </section>

      <div v-if="stage==='relation' && !lookupCollapsed" class="resize" tabindex="0" role="separator" aria-orientation="vertical"
        aria-label="调整第 1 栏宽度" :aria-valuenow="Math.round(widths[0])"
        @keydown.left.prevent="adjust(0,-2)" @keydown.right.prevent="adjust(0,2)" @dblclick="widths=[27,35,38]"
        @pointerdown="startResize($event,0)" @pointermove="resizePane" @lostpointercapture="resize=undefined"></div>
      <section class="wb-col wb-mid" :class="{ 'pane-hidden-mobile': stage !== 'graph' && mobilePane !== 'mid' }"
        @mouseleave="previewLabelCode = null">
        <div class="wb-head">
          <button v-if="stage === 'relation' && lookupCollapsed" type="button" class="btn-mini" @click="lookupCollapsed = false">展开命题速查</button>
          <b>{{ stage==='segment' ? '切割片段' : stage==='element' ? '要素标注' : stage==='relation' ? '标注操作区' : '复核清单' }}</b>
          <small v-if="stage==='segment'">共 {{ spans.length }} 段　·　连续覆盖全文</small>
          <template v-if="stage==='element' && selectedSegment">
            <details class="seg-tech-details">
              <summary>片段详情</summary>
              <small>码点区间 [{{ selectedSegment.startCp }}, {{ selectedSegment.endCp }})（共 {{ selectedSegment.endCp - selectedSegment.startCp }} 码点）</small>
            </details>
            <LabelBadge :code="selectedLabel?.labelCode" />
            <button v-if="canEdit && selectedLabel?.labelCode" type="button" class="btn-mini" @click="clearLabel">清除标注</button>
          </template>
          <button v-if="stage==='relation'" class="btn-mini" :disabled="!canEdit || !builderMembers.length" @click="builderMembers=[]">清空参数</button>
          <button v-if="stage==='graph'" class="btn-mini" @click="selectStage('relation')">返回关系</button>
        </div>
        <div class="wb-body">
          <template v-if="stage==='segment'">
            <button class="seg-item" v-for="(span,index) in spans" :key="index" :class="{on:index===selectedSpanIndex}" @click="selectSpan(index);cut=null">
              <small>[{{ span.startCp }}, {{ span.endCp }})</small>
              <i>{{ String(index+1).padStart(2,'0') }}</i>{{ spanText(span.startCp,span.endCp) }}
            </button>
          </template>
          <!-- 阶段 2：要素类型 -->
          <template v-else-if="stage === 'element'">
            <div v-if="!selectedSegment" class="empty">请在左侧选择一个片段。</div>
            <template v-else>
              <div class="info-box current-evidence-box">
                <p class="selected-evidence"><b>P{{ selectedSegment.ordinal }}</b>　{{ selectedSegment.quote }}</p>
              </div>

              <div
                ref="tagContainerRef"
                class="tag-groups-region"
                role="region"
                aria-label="15类要素标签选择区"
                @focusout="onTagFocusOut"
              >
                <div v-for="group in labelGroups" :key="group.key" :data-group-key="group.key" class="tag-group">
                  <div class="tag-group-head">
                    <h4>{{ group.title }}</h4>
                  </div>
                  <div class="tag-pane" role="group" :aria-label="group.title">
                    <button
                      v-for="label in group.labels"
                      :key="label.code"
                      type="button"
                      class="tag-btn"
                      :data-label-code="label.code"
                      :title="label.definition"
                      :aria-pressed="selectedLabel?.labelCode === label.code"
                      :class="[
                        group.proposition ? labelTagClass(label.code) : 'np',
                        {
                          on: selectedLabel?.labelCode === label.code,
                          previewing: previewLabelCode === label.code && selectedLabel?.labelCode !== label.code
                        }
                      ]"
                      :disabled="!canEdit"
                      @click="selectElementLabel(label.code)"
                      @mouseenter="previewLabelCode = label.code"
                      @focus="previewLabelCode = label.code"
                      @keydown="onTagKeydown($event, label.code)"
                    >
                      <code>{{ label.code }}</code>
                      <span class="tag-name">{{ extractLabelName(label) }}</span>
                    </button>
                  </div>
                </div>
              </div>

              <section class="label-definition-panel" @focusout="onTagFocusOut" aria-live="polite" aria-label="当前标签完整释义">
                <template v-if="activeDefinitionLabel">
                  <div class="row tight label-def-head">
                    <LabelBadge :code="activeDefinitionLabel.code" />
                    <b>{{ extractLabelName(activeDefinitionLabel) }}</b>
                    <span v-if="activeDefinitionSection" class="note">{{ activeDefinitionSection }}</span>
                    <router-link v-if="activeDefinitionGuideLink" class="mini-link" target="_blank" rel="noopener" :to="activeDefinitionGuideLink">查阅指南章节 ↗</router-link>
                    <span class="spacer"></span>
                    <span v-if="isPreviewingOtherLabel" class="pill pill-demo">正在预览释义 · 回车或点击应用</span>
                    <span v-else class="pill pill-formal">当前已选</span>
                  </div>
                  <p class="label-def-body">{{ activeDefinitionLabel.definition }}</p>
                  <p v-if="activeDefinitionLabel.code.startsWith('GM')" class="note mt-sm">
                    一般规范判断须选具体子类型；能归入 GM-L 至 GM-M 时不使用 GM-O。
                  </p>
                </template>
                <p v-else class="note">
                  请选择上方标签为当前片段归类；悬停或使用方向键聚焦任意标签可随时查看其完整指南释义。
                </p>

                <details v-if="orderedLabels.length" class="label-glossary-details">
                  <summary>查看全部 {{ orderedLabels.length }} 类标签完整释义</summary>
                  <dl class="label-glossary-list">
                    <div v-for="label in orderedLabels" :key="label.code" class="label-glossary-item">
                      <dt>
                        <LabelBadge :code="label.code" />
                        <span>{{ extractLabelName(label) }}</span>
                      </dt>
                      <dd>{{ label.definition }}</dd>
                    </div>
                  </dl>
                </details>
              </section>

              <label class="fld mt">
                提取的命题表达（原文非陈述句时填写，不改变原始证据文本）
                <textarea
                  :value="selectedLabel?.propositionText ?? ''"
                  rows="2"
                  :disabled="!canEdit || !selectedLabel?.labelCode"
                  :placeholder="selectedLabel?.labelCode ? '填写命题表达，保留原文证据' : '请先选择要素标签'"
                  @input="setPropositionText(($event.target as HTMLTextAreaElement).value)"
                ></textarea>
              </label>
            </template>
          </template>

          <!-- 阶段 3：关系标注 -->
          <template v-else-if="stage === 'relation'">
            <div class="builder">
              <div class="kind-row" role="group" aria-label="选择关系类型">
                <button
                  v-for="kind in (['S', 'A', 'J', 'M', 'I'] as const)"
                  :key="kind"
                  type="button"
                  class="kind-btn"
                  :disabled="!canEdit"
                  :aria-pressed="builderKind === kind"
                  :class="[`kind-${kind}`, { on: builderKind === kind }]"
                  @click="builderKind = kind"
                >
                  <b>{{ kind }} {{ relationSymbol(kind) }}</b>
                  <em>{{ relationKindName(kind) }}</em>
                </button>
              </div>
              <p class="note">{{ builderHint }}</p>

            <details class="selectors">
              <summary>按编号选择参数</summary>
              <div class="row tight mt-sm">
                <select
                  class="btn-mini"
                  :disabled="!canEdit"
                  aria-label="添加命题片段参数"
                  @change="addMember('segment', ($event.target as HTMLSelectElement).value); ($event.target as HTMLSelectElement).value = ''"
                >
                  <option value="">添加命题片段…</option>
                  <option v-for="segment in segments" :key="segment.segmentId" :value="segment.segmentId">
                    P{{ segment.ordinal }} · {{ elements.find((e) => e.segmentId === segment.segmentId)?.labelCode ?? '未标注' }}
                  </option>
                </select>
                <select
                  class="btn-mini"
                  :disabled="!canEdit"
                  aria-label="添加子关系参数"
                  @change="addMember('relation', ($event.target as HTMLSelectElement).value); ($event.target as HTMLSelectElement).value = ''"
                >
                  <option value="">添加子关系…</option>
                  <option v-for="relation in relations" :key="relation.id" :value="relation.id">
                    {{ relationExpression(relation) }}
                  </option>
                </select>
                <button
                  v-if="selectedSegment"
                  type="button"
                  class="btn-mini"
                  :disabled="!canEdit"
                  @click="addMember('segment', selectedSegment.segmentId)"
                >
                  加入当前 P{{ selectedSegment.ordinal }}
                </button>
              </div>
            </details>
              <div class="member-list">
                <div v-for="(member, index) in memberSlots" :key="index" class="member-row">
                  <div class="member-slot">
                    <b>{{ memberTitle(index) }}</b>
                    <span v-if="member">{{ memberExpression(member) }}</span>
                    <span v-else class="note">使用上方选择器添加参数</span>
                  </div>
                  <button v-if="member" type="button" class="btn-mini btn-mini-danger" :disabled="!canEdit" :aria-label="`移除参数 ${index + 1}`" @click="removeMember(index)">移除</button>
                </div>
                <button v-if="orderedKind" type="button" class="btn btn-ghost sm" :disabled="!canEdit || builderMembers.length !== 2" @click="swapMembers">调换参数方向</button>
                <div v-if="builderPreviewText" class="builder-preview" :class="{ 'is-ready': !relationBlock }" role="status">
                  <code class="mono">{{ builderPreviewText }}</code>
                  <span>{{ builderRemainingHint }}</span>
                </div>
                <p v-if="!orderedKind && builderMembers.length === 0" class="note">选择至少两个不同成员。组合与同一关系没有方向，可继续增加成员。</p>
              </div>

              <div class="row">
                <button type="button" class="btn btn-primary sm" :disabled="!canEdit || !!relationBlock" :title="relationBlock" @click="addRelation">
                  添加 {{ builderKind }} 关系
                </button>
                <span class="note">共 {{ relations.length }} 个关系节点 · 根关系 {{ roots.length }} 个</span>
              </div>
            </div>

          </template>
          <template v-else>
            <h4>根关系 · {{ roots.length }}</h4>
            <button v-for="r in relations.filter(item=>roots.includes(item.id))" :key="r.id"
              class="seg-item" :class="{on:highlightRelation===r.id}" @click="highlightRelation=r.id">{{ relationExpression(r) }}</button>
            <template v-if="currentKindDef">
              <button v-for="id in relationSegmentIds(currentKindDef)" :key="id" class="seg-item" @click="focusSegment(id)">
                <i>P{{ segments.find(s=>s.segmentId===id)?.ordinal }}</i>{{ segments.find(s=>s.segmentId===id)?.quote }}
              </button>
            </template>
            <details v-if="unused.length">
              <summary>未参与关系的命题 · {{ unused.length }}</summary>
              <button v-for="s in unused" :key="s.segmentId" class="seg-item" @click="focusSegment(s.segmentId)">P{{ s.ordinal }}　{{ s.quote }}</button>
            </details>
            <div class="row mb-sm">
              <h4 style="margin: 0">结构校验状态</h4>
              <span class="spacer"></span>
              <span class="note">已标注 {{ labeledCount }} / {{ segments.length }} 个片段</span>
            </div>

            <div v-if="draft?.warnings?.length" class="mt-sm">
              <div v-for="(warning, index) in draft.warnings" :key="index" class="alert alert-warn">
                <b>{{ warning.code }}<template v-if="warning.guideSection"> · {{ warning.guideSection }}</template></b>
                {{ warning.message }}
              </div>
            </div>
            <div v-else-if="draftDirty || hasPendingRelation" class="alert alert-info">
              当前修改尚未保存，服务端表达式、已保存图示与校验结果仍对应上次保存的草稿。
            </div>
            <div v-else class="alert alert-ok">
              结构校验通过（引用、参数数量、重复与循环引用均无结构错误；结构通过不代表法律实质判断结论）。
            </div>

            <h4 class="mt">已保存的形式化表达式</h4>
            <div class="expr-panel">
              <div v-if="!draft?.expressions?.length" class="note">尚无根关系，表达式为空。</div>
              <code v-for="(expression, index) in draft?.expressions" :key="index">{{ expression }}</code>
            </div>

            <div v-if="selectedSegment" class="graph-evidence info-box mt">
              <b>所选证据 · P{{ selectedSegment.ordinal }}</b>
              <LabelBadge :code="selectedLabel?.labelCode" />
              <p>{{ selectedSegment.quote }}</p>
              <button type="button" class="btn-mini" @click="selectStage('element')">前往要素标注</button>
            </div>
            <p class="note mt">提交后生成不可覆盖快照，仅供本任务指定裁定者读取。</p>
          </template>
        </div>
        <div v-if="stage==='segment' && selectedSpanIndex!==null && canEditProposal" class="wb-foot cuts">
          <div class="row">
            <button class="btn-mini" :disabled="selectedSpanIndex===0" @click="mergeWithPrevious(selectedSpanIndex)">与上一段合并</button>
            <button class="btn-mini" :disabled="selectedSpanIndex===spans.length-1" @click="mergeWithNext(selectedSpanIndex)">与下一段合并</button>
            <button class="btn-mini" @click="splitMode=!splitMode">{{ splitMode ? '收起切点' : '在此段拆分' }}</button>
          </div>
          <b>建议切点 · 点击直接切割</b>
          <div class="choices">
            <span v-if="!splitCandidates.length">本段暂无标点候选，可在原文中定位切点。</span>
            <button v-for="candidate in splitCandidates" :key="candidate.offset" class="btn-mini split-opt"
              :title="candidate.preview" @click="splitAt(candidate.offset)">{{ splitMode ? candidate.preview : Array.from(candidate.preview.split('｜')[0]).slice(-6).join('') + ' ↗' }}</button>
          </div>
        </div>
      </section>
      <div v-if="stage==='relation' && !lookupCollapsed" class="resize" tabindex="0" role="separator" aria-orientation="vertical"
        aria-label="调整第 2 栏宽度" :aria-valuenow="Math.round(widths[1])"
        @keydown.left.prevent="adjust(1,-2)" @keydown.right.prevent="adjust(1,2)" @dblclick="widths=[27,35,38]"
        @pointerdown="startResize($event,1)" @pointermove="resizePane" @lostpointercapture="resize=undefined"></div>
      <!-- 右栏：论证图示与结构参考 -->
      <section v-if="stage === 'relation' || stage === 'graph'" class="wb-col wb-right" :class="{ 'pane-hidden-mobile': stage === 'relation' && mobilePane !== 'right' }">
        <div class="wb-head">
          <button :aria-pressed="panel==='live'" @click="panel='live'">{{ stage==='graph' ? '论证图' : '实时论证图' }}</button>
          <button v-if="stage==='relation'" :aria-pressed="panel==='list'" @click="panel='list'">已有关系 {{ relations.length }}</button>
          <button :aria-pressed="panel==='saved'" @click="panel='saved'">已保存图示</button>
        </div>
        <WorkingDiagram v-if="panel==='live'" :relations="relations" :roots="roots" :segments="segments"
          :members="stage==='relation' ? builderMembers : []" :highlight="highlightRelation" :preview="pending"
          :hover="hover" :positions="positions" @hover="hover=$event" @pick="pick" />
        <div v-if="stage==='relation'" v-show="panel==='list'" class="wb-body">
            <details v-if="roots.length" open>
              <summary>关系树 · 展开并选取参数</summary>
              <RelationTree :relations="relations" :roots="roots" :segments="segments" :members="builderMembers" @pick="pick" />
            </details>
            <div class="row mt mb-sm">
              <h4 style="margin: 0">已建关系列表</h4>
              <span class="spacer"></span>
              <span class="note">点击引用，或管理根关系</span>
            </div>
            <div class="rel-list">
              <div v-if="relations.length === 0" class="empty">尚无关系。无关系也可以提交，系统不强迫编造关系。</div>
              <div
                v-for="relation in relations"
                :key="relation.id"
                class="rel-row" @mouseenter="hover=relation.id" @mouseleave="hover=''"
                :class="{ on: highlightRelation === relation.id }"
                @click="highlightRelation = highlightRelation === relation.id ? null : relation.id"
              >
                <div class="rr-head">
                  <span class="rel-badge" :class="`rel-${relation.kind}`">{{ relation.kind }}</span>
                  <span class="note">{{ relationKindName(relation.kind) }}</span>
                  <span v-if="roots.includes(relation.id)" class="pill pill-formal">根关系</span>
                  <span class="spacer"></span>
                  <button class="btn-mini" :disabled="!canEdit" @click.stop="pick({type:'relation',id:relation.id})">{{ builderMembers.some(m=>m.id===relation.id) ? '取消引用' : '引用' }}</button>
                  <button type="button" class="btn-mini" :disabled="!canEdit" @click.stop="toggleRoot(relation.id)">
                    {{ roots.includes(relation.id) ? '从根列表移除' : '加入根列表' }}
                  </button>
                  <button type="button" class="btn-mini btn-mini-danger" :disabled="!canEdit" @click.stop="removeRelation(relation.id)">删除</button>
                </div>
                <button type="button" class="relation-select" :aria-pressed="highlightRelation === relation.id" @click.stop="highlightRelation = highlightRelation === relation.id ? null : relation.id">{{ relationExpression(relation) }}</button>
                <div v-if="relationSegmentIds(relation).length" class="row tight rel-seg-jumps">
                  <button
                    v-for="segId in relationSegmentIds(relation)"
                    :key="segId"
                    type="button"
                    class="btn-mini rel-seg-btn"
                    :class="{ on: selectedSegmentId === segId }"
                    @click.stop="focusSegment(segId)"
                  >
                    定位 P{{ segments.find((s) => s.segmentId === segId)?.ordinal ?? '?' }}
                  </button>
                </div>
              </div>
            </div>
        </div>
        <div v-show="panel==='saved'" class="wb-body">
          <p class="note">以下为后端根据已保存的草稿生成的规范图示。</p>
          <label v-if="roots.length" class="fld">
            根子树定位
            <select :value="highlightRelation ?? ''" aria-label="按根子树定位" @change="panel='saved'; highlightRelation = ($event.target as HTMLSelectElement).value || null">
              <option value="">完整论证图</option>
              <option v-for="root in relations.filter(relation => roots.includes(relation.id))" :key="root.id" :value="root.id">{{ relationExpression(root) }}</option>
            </select>
          </label>
          <section v-if="draft?.propositionRoles && Object.keys(draft.propositionRoles).length" class="info-box mb-sm">
            <b>命题角色（按已保存的支持结构推导）</b>
            <ul>
              <li v-for="segment in (draft.segments ?? []).filter(item => draft?.propositionRoles?.[item.segmentId])" :key="segment.segmentId">
                P{{ segment.ordinal }} · {{ propositionRoleLabels[draft.propositionRoles[segment.segmentId]] }}
              </li>
            </ul>
          </section>
          <GraphCanvas
            :graph="draft?.graph"
            :highlight="highlightRelation"
            :selected-segment-id="selectedSegmentId"
            @select-segment="focusSegment"
            @select-relation="(ids) => (highlightRelation = ids[0] ?? null)"
          />

          <div class="legend">
            <span class="legend-item"><span class="legend-dot sym-S">●</span><b>S</b>支持</span>
            <span class="legend-item"><span class="legend-dot sym-A">○</span><b>A</b>反对</span>
            <span class="legend-item"><span class="legend-dot sym-J">+</span><b>J</b>组合(无向)</span>
            <span class="legend-item"><span class="legend-dot sym-M">+</span><b>M</b>匹配(有向)</span>
            <span class="legend-item"><span class="legend-dot sym-I">/</span><b>I</b>同一</span>
          </div>

          <div v-if="currentKindDef" class="rule-inline mt">
            <div class="row tight">
              <span class="rel-badge" :class="`rel-${currentKindDef.kind}`">{{ currentKindDef.kind }}</span>
              <b>当前高亮关系</b>
              <span class="spacer"></span>
              <button type="button" class="btn-mini" @click="highlightRelation = null">取消高亮</button>
            </div>
            <p class="mono mt-sm" style="color: var(--accent); font-weight: 700">{{ relationExpression(currentKindDef) }}</p>
            <p class="note">P 序号仅用于展示；服务端关系引用始终绑定片段稳定 ID。</p>
          </div>

          <details class="info-box mt">
            <summary>规范图示说明（§6.3）</summary>
            <p class="note">
              命题节点仅显示序号，类型见左侧片段列表。M(J(…), pg) 的组合与匹配合并为一个“+”节点；
              S(M(ps,pg), pj) 的支持边自被匹配的一般判断节点引出。图示由已保存的草稿派生。
            </p>
          </details>
        </div>
      </section>
    </div>
    <footer>
      <span>{{ stage==='segment' ? '个人提案 · 提交后等待统一切割' : '统一切割已确认 · 草稿修订 ' + (draft?.revision ?? 0) }}</span>
        <details class="wb-context-details">
          <summary>任务详情</summary>
          <div class="wb-context-body">
            <strong>{{ task.name }}</strong>
            <p>{{ task.kind === 'DEMO' ? 'DEMO 示范任务' : '正式任务' }} · {{ docTypeLabel }} · {{ roleLabel(task.myRole) }}</p>
            <p><template v-if="proposal">切割修订 {{ proposal.revision }}</template><template v-if="draft"> · 草稿修订 {{ draft.revision }}</template></p>
            <div class="mt-sm">
              <TaskWorkflowProgress
                :task="task"
                compact
                :show-summary="true"
                :hide-action-link="true"
                :extra="{
                  staleSegmentation: draft?.staleSegmentation,
                  proposalState: proposal?.state,
                  hasProposalFeedback: Boolean(proposal?.feedback),
                  draftSubmitted: draft?.submitted
                }"
              />
            </div>
          </div>
        </details>
      <router-link :to="'/tasks/'+taskId+'/result'">成果与导出 ↗</router-link>
      <router-link to="/tasks">返回任务列表</router-link>
    </footer>
    </template>
    </div>
  </div>
</template>

<style scoped src="./workbench.css"></style>
