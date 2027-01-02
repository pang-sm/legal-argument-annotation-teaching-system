<script setup lang="ts">
import { computed, nextTick, onMounted, ref } from 'vue'
import HomeHero from '@/components/home/HomeHero.vue'
import AdjudicationPanes from '@/components/AdjudicationPanes.vue'
import AdjudicationEvidence from '@/components/AdjudicationEvidence.vue'
import SegmentationMigrationAdvice from '@/components/SegmentationMigrationAdvice.vue'
import StructuredMetricsPanel from '@/components/StructuredMetricsPanel.vue'
import { useUnsavedChanges } from '@/composables/useUnsavedChanges'
import { useAdjudicationWrite } from '@/composables/useAdjudicationWrite'
import { useExpertReview } from '@/composables/useExpertReview'
import { useDecisionReason } from '@/composables/useDecisionReason'
import { isWriteUncertain } from '@/utils/writeOutcome'
import { useRoute } from 'vue-router'
import { api, errorMessage } from '@/api/client'
import type {
  AdjudicationDraft,
  ComparisonResult,
  ComparisonRoundWorkspace,
  RelationTarget,
  MetricDefinition,
  MetricView,
  SegmentationComparison,
  RuleSet,
  SegmentView,
  TaskView
} from '@/api/types'
import GraphCanvas from '@/components/GraphCanvas.vue'
import LabelBadge from '@/components/LabelBadge.vue'
import StatusBanner from '@/components/StatusBanner.vue'
import DecisionProgress, { type ElementFilterMode } from '@/components/DecisionProgress.vue'
import DecisionHistoryTimeline from '@/components/DecisionHistoryTimeline.vue'
import ReviewStatusPanel from '@/components/ReviewStatusPanel.vue'
import TaskWorkflowProgress from '@/components/TaskWorkflowProgress.vue'
import { toastError, toastOk, toastWarn } from '@/stores/toast'
import { formatDate, taskKindLabel } from '@/utils/task'
import { punctuationPositions } from '@/utils/codepoints'
import {
  describeRelationMeaning,
  extractRelationOrdinals,
  extractRelationRootKind,
  groupRelationRoots,
  relationDiffKindLabel,
  relationKindName,
  resolveRelationKey
} from '@/utils/relationPresentation'

const route = useRoute()
const taskId = String(route.params.id)

type Tab = 'proposal' | 'segment' | 'element' | 'relation' | 'graph' | 'review'

interface UnifiedSegment extends SegmentView {
  ordinal: number
}

const task = ref<TaskView | null>(null)
const draft = ref<AdjudicationDraft | null>(null)
const comparison = ref<ComparisonResult | null>(null)
const rounds = ref<ComparisonRoundWorkspace | null>(null)
const selectedRoundSources = ref<string[]>([])
const showRoundSelection = ref(false)
const onlyOpenRelations = ref(false)
const segments = ref<UnifiedSegment[]>([])
const writes = useAdjudicationWrite()
const { busy, error, uncertain, write } = writes
const { reviewPage, reviews, reviewFilters, reviewLoading, reviewQuestion, reviewTarget,
  relationReviewTarget, reviewDirty, canCreateReview, createReview, opinionOf, canResolve,
  resolveReview, readReviews, showReviewPage } = useExpertReview(
  taskId, computed(() => draft.value?.segVersionId ?? task.value?.activeSegId ?? undefined), writes, reloadDraft
)
const ruleSet = ref<RuleSet | null>(null)
const segmentationComparison = ref<SegmentationComparison | null>(null)
const proposals = computed(() => segmentationComparison.value?.proposals ?? [])
const manualBoundary = ref<number | null>(null)
const definitions = ref<MetricDefinition[]>([])
const tab = ref<Tab>('element')
const loading = ref(false)
const onlyDiffSegments = ref(false)
const elementFilterMode = ref<ElementFilterMode>('all')
const activeRelationTargetKey = ref<string | null>(null)
const selectedSegmentId = ref<string | null>(null)
const highlightRelation = ref<string | null>(null)

const { reasonInput, reasonDirty, takeReason } = useDecisionReason(tab)
const selectedProposals = ref<string[]>([])
const returningProposal = ref<{ id: string; revision: number } | null>(null)
const returnNote = ref('')
const selectedDefinition = ref('')
const metricRecord = ref<MetricView | null>(null)
const unifiedSpans = ref<{ startCp: number; endCp: number }[]>([])
const splitPositions = ref<Record<number, string>>({})
const metricEvidence = ref('已提交独立提案切割边界比对')
const staleSegmentation = ref(false)
const savedEvidence = ref(metricEvidence.value)
const segmentationState = computed(() => JSON.stringify([unifiedSpans.value, [...selectedProposals.value].sort()]))
const savedSegmentation = ref(segmentationState.value)
const segmentationDirty = computed(() => savedSegmentation.value !== segmentationState.value)
useUnsavedChanges(computed(() => uncertain.value || reasonDirty.value || reviewDirty.value || segmentationDirty.value
  || !!returnNote.value.trim() || metricEvidence.value.trim() !== savedEvidence.value))

const segmentsById = computed(() => {
  const map = new Map<string, UnifiedSegment>()
  for (const segment of segments.value) map.set(segment.segmentId, segment)
  return map
})

const ordinalBySegmentId = computed(() => {
  const map = new Map<string, number>()
  for (const segment of segments.value) map.set(segment.segmentId, segment.ordinal)
  return map
})

const segmentByOrdinal = computed(() => {
  const map = new Map<number, UnifiedSegment>()
  for (const segment of segments.value) map.set(segment.ordinal, segment)
  return map
})

const revokedIds = computed(() => {
  const set = new Set<string>()
  for (const decision of draft.value?.decisions ?? []) {
    if (decision.action === 'REVOKE' && decision.previousDecisionId) set.add(decision.previousDecisionId)
  }
  return set
})

const effectiveRelationDecisions = computed(() =>
  (draft.value?.decisions ?? []).filter(
    (decision) =>
      decision.targetKind === 'RELATION' &&
      ['ADOPT', 'RELABEL', 'KEEP_CURRENT', 'EXCLUDE'].includes(decision.action) &&
      !revokedIds.value.has(decision.id) &&
      (decision.effective !== false || decision.sourceInvalid)
  )
)

const comparisonPairs = computed(() => comparison.value?.differences ?? [])
const diffSegmentIds = computed(() => new Set(comparisonPairs.value.flatMap(pair =>
  (pair.report.elementDiffs ?? []).map(diff => diff.segmentId)
)))
const relationPairs = computed(() => comparisonPairs.value.filter(pair => pair.report.relationDiffs?.length))
const relationDiffs = computed(() => relationPairs.value.flatMap(pair => pair.report.relationDiffs))
const roundEditBlocked = computed(() => task.value?.kind === 'FORMAL'
  && (!draft.value?.comparisonRoundId || draft.value.roundBlocked
    || rounds.value?.currentRound?.id !== draft.value.comparisonRoundId
    || rounds.value.currentRound.members.some(source => source.valid === false)))
const relationOpen = (status: string) => !['ADOPTED', 'EXCLUDED', 'KEPT'].includes(status)
const openRelationCount = computed(() => (draft.value?.relationTargets ?? []).filter(target => relationOpen(target.status)).length)
const visibleRelationTargets = computed(() => (draft.value?.relationTargets ?? []).filter(target =>
  !onlyOpenRelations.value || relationOpen(target.status)))
const recordedDecisions = computed(() => [
  ...(draft.value?.decisions ?? []), ...(draft.value?.historyDecisions ?? [])
])
const activeDecisionIds = computed(() => new Set(draft.value?.decisions.map(decision => decision.id)))
const authorStates: Record<string, string> = {
  ELIGIBLE: '当前有任务资格', EXITED: '作者已退出', ROLE_REVOKED: '作者已撤权', DISABLED: '作者已停用'
}
const relationStates: Record<string, string> = {
  UNRESOLVED: '待处理', ADOPTED: '已采纳', EXCLUDED: '明确不采纳', KEPT: '已保留当前结构',
  REVOKED: '已撤销，待处理', SOURCE_INVALID: '来源失效', PENDING_REVIEW: '待专家复核'
}
const selectedProposalSources = computed(() => submittedProposals.value.filter(p => selectedProposals.value.includes(p.segVersionId)))
const boundarySources = computed(() => {
  const sources = new Map<number, Set<string>>()
  for (const proposal of selectedProposalSources.value) {
    for (const end of proposal.boundaryEnds) {
      if (!sources.has(end)) sources.set(end, new Set())
      sources.get(end)!.add(proposal.segVersionId)
    }
  }
  return sources
})
const proposalBoundaryPositions = computed(() => [...boundarySources.value.keys()].sort((a, b) => a - b))
const sourceCodePoints = computed(() => Array.from(segmentationComparison.value?.reasonText ?? ''))
function sourceQuote(start: number, end: number) {
  return sourceCodePoints.value.slice(start, end).join('')
}
const draftEnds = computed(() => new Set(unifiedSpans.value.map(span => span.endCp)))
const comparisonRuns = computed(() => {
  const length = sourceCodePoints.value.length
  const ends = new Set([...proposalBoundaryPositions.value, ...draftEnds.value, length])
  let start = 0
  return [...ends].filter(end => end > 0 && end <= length).sort((a, b) => a - b).map(end => {
    const text = sourceQuote(start, end)
    start = end
    const votes = boundarySources.value.get(end)?.size ?? 0
    const kind = votes === 0 ? '新增' : votes === selectedProposalSources.value.length ? '一致' : '分歧'
    return { end, text, kind }
  })
})
const canAddBoundary = computed(() => manualBoundary.value !== null && Number.isInteger(manualBoundary.value)
  && manualBoundary.value > 0 && manualBoundary.value < sourceCodePoints.value.length
  && !draftEnds.value.has(manualBoundary.value) && unifiedSpans.value.length > 0)
const activeTarget = computed(() => visibleRelationTargets.value.find(t => t.targetKey === activeRelationTargetKey.value)
  ?? visibleRelationTargets.value[0])
const graphLabels = computed(() => new Map(segments.value.map(s =>
  [s.ordinal, currentElement(s.segmentId)?.labelCode ?? '待定'] as const)))
const reviewGroups = computed(() => groupRelationRoots(draft.value?.expressions ?? [], ordinalBySegmentId.value))
const reviewGroup = ref(-1)
const demoExpression = ref('')

function locateEvidence(ordinal: number) {
  const segment = segmentByOrdinal.value.get(ordinal)
  if (!segment) return
  selectedSegmentId.value = segment.segmentId
  document.getElementById('adj-evidence-' + ordinal)?.scrollIntoView?.({ block: 'nearest' })
}

const stageItems: { id: Tab; text: string }[] = [
  { id: 'proposal', text: '提案对比' }, { id: 'segment', text: '统一切割' },
  { id: 'element', text: '要素裁定' }, { id: 'relation', text: '关系裁定' },
  { id: 'graph', text: '图示与最终确认' }, { id: 'review', text: '专家复核' }
]
const stageEnabled = (id: Tab) => task.value?.unifiedConfirmed || ['proposal', 'segment', 'review'].includes(id)

function navigateStage(event: KeyboardEvent) {
  if (!['ArrowLeft', 'ArrowRight', 'Home', 'End'].includes(event.key)) return
  event.preventDefault()
  const enabled = stageItems.filter(s => stageEnabled(s.id))
  const current = enabled.findIndex(s => s.id === tab.value)
  const index = event.key === 'Home' ? 0 : event.key === 'End' ? enabled.length - 1 : (current + (event.key === 'ArrowRight' ? 1 : -1) + enabled.length) % enabled.length
  tab.value = enabled[index].id
  const list = (event.currentTarget as HTMLElement).closest('[role="tablist"]')
  ;(list?.querySelector(`#adj-tab-${tab.value}`) as HTMLButtonElement | null)?.focus()
}

function sourceName(id: string) {
  return draft.value?.submissions.find(s => s.snapshotId === id)?.ownerName
    ?? comparison.value?.submissions?.find(s => s.snapshotId === id)?.ownerName
    ?? rounds.value?.historicalSubmissions?.find(s => s.snapshotId === id)?.ownerName
    ?? '来源信息未返回'
}

function readableRelationKey(key: string) {
  return resolveRelationKey(key, ordinalBySegmentId.value)
}

function relationMeaning(raw: string) {
  return describeRelationMeaning(raw, ordinalBySegmentId.value)
}

function relationEvidenceSegments(raw: string): UnifiedSegment[] {
  return extractRelationOrdinals(raw, ordinalBySegmentId.value)
    .map((ordinal) => segmentByOrdinal.value.get(ordinal))
    .filter((segment): segment is UnifiedSegment => Boolean(segment))
}

function relationRootKind(raw: string) {
  return extractRelationRootKind(raw)
}

function elementSourceText(segmentId: string) {
  const decision = elementDecision(segmentId)
  if (!decision) return '待裁定'
  return decision.sourceSnapshotId ? `采纳 ${sourceName(decision.sourceSnapshotId)}` : '裁定者独立重标'
}

function boundaryDescription(position: number) {
  const sources = selectedProposalSources.value
  const votes = boundarySources.value.get(position)
  const cutting = sources.filter(p => votes?.has(p.segVersionId)).map(p => p.ownerName)
  const uncut = sources.filter(p => !votes?.has(p.segVersionId)).map(p => p.ownerName)
  if (!sources.length) return '尚未选择提案'
  if (!cutting.length) return `裁定草案新增边界：所选 ${sources.length} 份提案均未在此切分`
  return !uncut.length ? `所选 ${sources.length} 份提案边界一致` : `边界分歧：${cutting.join('、') || '无提案'}切分；${uncut.join('、')}未切`
}

const splitOffsets = computed(() =>
  punctuationPositions(segmentationComparison.value?.reasonText ?? '', '，。；！？：、,;!?\n')
)
const splitOptionsBySpan = computed(() => {
  const offsets = splitOffsets.value
  let position = 0
  return unifiedSpans.value.map(span => {
    while (position < offsets.length && offsets[position] <= span.startCp) position++
    const first = position
    while (position < offsets.length && offsets[position] < span.endCp) position++
    return offsets.slice(first, position)
  })
})

function splitOptions(index: number) {
  return splitOptionsBySpan.value[index] ?? []
}

const displayedSegments = computed(() => {
  if (elementFilterMode.value === 'diff' || onlyDiffSegments.value) {
    return segments.value.filter((seg) => diffSegmentIds.value.has(seg.segmentId))
  }
  if (elementFilterMode.value === 'undecided') {
    return segments.value.filter((seg) => !currentElement(seg.segmentId)?.labelCode)
  }
  return segments.value
})

const tableMode = ref(false)
const focusId = computed(() => displayedSegments.value.find(s => s.segmentId === selectedSegmentId.value)?.segmentId
  ?? displayedSegments.value[0]?.segmentId)
const undecidedSegmentCount = computed(() =>
  segments.value.filter((seg) => !currentElement(seg.segmentId)?.labelCode).length
)

const diffSegmentsOrdered = computed(() =>
  segments.value.filter((seg) => diffSegmentIds.value.has(seg.segmentId))
)

const undecidedDiffSegmentCount = computed(() =>
  diffSegmentsOrdered.value.filter((seg) => !currentElement(seg.segmentId)?.labelCode).length
)

const activeDiffPosition = computed(() => {
  if (!selectedSegmentId.value) return 0
  const idx = diffSegmentsOrdered.value.findIndex((seg) => seg.segmentId === selectedSegmentId.value)
  return idx >= 0 ? idx + 1 : 0
})

const selectedSegment = computed(() =>
  selectedSegmentId.value ? segmentsById.value.get(selectedSegmentId.value) ?? null : null
)

function setElementFilterMode(mode: ElementFilterMode) {
  elementFilterMode.value = mode
  onlyDiffSegments.value = mode === 'diff'
}

function focusSegmentRow(segmentId: string) {
  selectedSegmentId.value = segmentId
  if (!displayedSegments.value.some(segment => segment.segmentId === segmentId)) setElementFilterMode('all')
  void nextTick(() => {
    const prefix = tableMode.value || window.innerWidth <= 1050 ? 'adj-seg-row-' : 'choice-'
    document.getElementById(prefix + segmentId)?.scrollIntoView?.({ behavior: 'smooth', block: 'nearest' })
  })
}

function stepDiffSegment(delta: number) {
  const list = diffSegmentsOrdered.value
  if (!list.length) return
  const current = list.findIndex((seg) => seg.segmentId === selectedSegmentId.value)
  const nextIndex = current < 0
    ? (delta > 0 ? 0 : list.length - 1)
    : (current + delta + list.length) % list.length
  const target = list[nextIndex]
  if (elementFilterMode.value === 'undecided' && currentElement(target.segmentId)?.labelCode) {
    setElementFilterMode('all')
  }
  focusSegmentRow(target.segmentId)
}

function locateActiveSegment() {
  if (selectedSegmentId.value) {
    focusSegmentRow(selectedSegmentId.value)
  }
}

const openRelationTargets = computed(() =>
  (draft.value?.relationTargets ?? []).filter((target) => relationOpen(target.status))
)

function stepOpenRelation(delta: number) {
  const list = openRelationTargets.value
  if (!list.length) return
  const current = list.findIndex((t) => t.targetKey === activeRelationTargetKey.value)
  const nextIndex = current < 0
    ? (delta > 0 ? 0 : list.length - 1)
    : (current + delta + list.length) % list.length
  const target = list[nextIndex]
  activeRelationTargetKey.value = target.targetKey
  const el = document.querySelector(`[data-relation-target="${CSS.escape ? CSS.escape(target.targetKey) : target.targetKey}"]`)
  el?.scrollIntoView?.({ behavior: 'smooth', block: 'center' })
}

function segmentStatusTag(segmentId: string): { cls: string; text: string } {
  const isDiff = diffSegmentIds.value.has(segmentId)
  const decided = Boolean(currentElement(segmentId)?.labelCode)
  if (isDiff && !decided) return { cls: 'chip chip-bad', text: '分歧待裁' }
  if (isDiff && decided) return { cls: 'chip chip-ok', text: '分歧已裁' }
  if (decided) return { cls: 'chip chip-ok', text: '已裁定' }
  return { cls: 'chip chip-wait', text: '各方一致 · 待裁' }
}

const submittedProposals = computed(() => proposals.value.filter((proposal) => proposal.state === 'SUBMITTED'))
const approvedMetric = (definition: MetricDefinition) =>
  definition.state === 'CONFIRMED' && definition.algorithmCode === 'BOUNDARY_JACCARD_V1' && !!definition.approvalEvidence
const confirmedDefinitions = computed(() => definitions.value.filter(approvedMetric))
const canRecordMetric = computed(() => !staleSegmentation.value && task.value?.kind === 'FORMAL' &&
  confirmedDefinitions.value.some(definition => definition.id === selectedDefinition.value) && selectedProposals.value.length >= 2)
const metricPasses = computed(() => canRecordMetric.value && selectedProposals.value.length === 2
  && !!metricRecord.value?.passesFormalGate
  && metricRecord.value.definitionId === selectedDefinition.value
  && metricRecord.value.inputIds.length === selectedProposals.value.length
  && metricRecord.value.inputIds.every(id => selectedProposals.value.includes(id)))
const canConfirmUnified = computed(() => !staleSegmentation.value && unifiedSpans.value.length > 0
  && (task.value?.kind === 'DEMO' || metricPasses.value))
const proposalAuthor = (id: string) => proposals.value.find(proposal => proposal.segVersionId === id)?.ownerName ?? id

const currentElement = (segmentId: string) =>
  draft.value?.elements.find((element) => element.segmentId === segmentId) ?? null

const elementDecisionId = (segmentId: string) => draft.value?.elementSources?.[segmentId] ?? null

const elementDecision = (segmentId: string) => {
  const id = elementDecisionId(segmentId)
  if (!id) return null
  return draft.value?.decisions.find((d) => d.id === id) ?? null
}

const unresolved = computed(() => draft.value?.pendingReviews
  ?? reviews.value.filter((issue) => !issue.historical && issue.state === 'PENDING').length)
const resolvedCount = computed(() => draft.value?.resolvedReviews
  ?? reviews.value.filter((issue) => !issue.historical && issue.state === 'RESOLVED').length)
const decidedElementCount = computed(() =>
  segments.value.filter((seg) => Boolean(currentElement(seg.segmentId)?.labelCode)).length
)

const canConfirmGraph = computed(() => !!draft.value && !roundEditBlocked.value && !openRelationCount.value)
const canFinalize = computed(() => canConfirmGraph.value && !!draft.value?.graphConfirmed
  && unresolved.value === 0 && segments.value.length > 0 && decidedElementCount.value === segments.value.length)

const adjudicationStatusBadge = computed(() => {
  if (unresolved.value > 0) return { cls: 'pill-err', text: `待专家复核（${unresolved.value} 项阻断最终确认）` }
  if (task.value?.currentFinalId) return { cls: 'pill-ok', text: '已生成最终成果' }
  if (draft.value?.graphConfirmed) return { cls: 'pill-formal', text: '图示已复核 · 待最终确认' }
  if (task.value?.unifiedConfirmed) return { cls: 'pill-demo', text: '裁定进行中 · 待图示复核' }
  return { cls: 'pill-off', text: '尚未统一切割' }
})

function actionLabel(action: string): string {
  switch (action) {
    case 'ADOPT':
      return '采纳'
    case 'RELABEL':
      return '裁定者重标'
    case 'KEEP_CURRENT':
      return '保留当前结构'
    case 'EXCLUDE':
      return '明确不采纳'
    case 'REVOKE':
      return '撤销'
    case 'CONFIRM_GRAPH':
      return '图示复核'
    default:
      return action
  }
}

function decisionTargetText(targetKind: string, targetKey: string): string {
  if (targetKind === 'ELEMENT') {
    const seg = segmentsById.value.get(targetKey)
    return seg ? `要素 P${seg.ordinal}` : `要素 ${targetKey.slice(0, 8)}`
  }
  if (targetKind === 'GRAPH') return '论证图示'
  return `关系 ${readableRelationKey(targetKey)}`
}

async function loadAll() {
  if (busy.value || loading.value) return
  try {
    await refreshAll()
    uncertain.value = false
  } catch (e) {
    error.value = errorMessage(e)
    toastError(error.value)
  }
}

async function refreshAll() {
  loading.value = true
  error.value = ''
  try {
    const nextTask = await api.get<TaskView>(`/tasks/${taskId}`)
    const [guide, segmentation, metrics] = await Promise.all([
      api.get<RuleSet>(`/guides/${nextTask.guideVersionId}`),
      api.get<SegmentationComparison>(`/tasks/${taskId}/segmentation-comparison`),
      api.get<MetricDefinition[]>(`/tasks/${taskId}/metric-definitions`),
      readReviews()
    ])
    task.value = nextTask
    ruleSet.value = guide
    definitions.value = metrics
    if (nextTask.unifiedConfirmed) {
      const [nextSegments, nextDraft, workspace] = await Promise.all([
        api.get<UnifiedSegment[]>(`/tasks/${taskId}/unified-segments`),
        api.get<AdjudicationDraft>(`/tasks/${taskId}/adjudication-draft`),
        nextTask.kind === 'FORMAL' ? api.get<ComparisonRoundWorkspace>(`/tasks/${taskId}/comparison-rounds`) : null
      ])
      if (nextTask.activeSegId && nextTask.activeSegId !== nextDraft.segVersionId)
        throw new Error('切割版本已更新，请重新加载')
      segments.value = nextSegments
      draft.value = nextDraft
      rounds.value = workspace
      if (workspace) {
        selectedRoundSources.value = (workspace.candidates ?? []).flatMap(source => source.snapshotId ? [source.snapshotId] : [])
        showRoundSelection.value = !workspace.currentRound
      }
      comparison.value = (nextTask.kind === 'DEMO' || !roundEditBlocked.value)
        ? await api.post<ComparisonResult>(`/tasks/${taskId}/comparisons`, { segVersionId: nextTask.activeSegId }) : null
      if (workspace?.currentRound && comparison.value?.comparisonRoundId
        && comparison.value.comparisonRoundId !== workspace.currentRound.id) {
        throw new Error('比较轮已更新，请刷新后重新读取来源')
      }
    } else {
      draft.value = rounds.value = comparison.value = null
      segments.value = []
      if (tab.value !== 'segment') tab.value = 'proposal'
    }
    restoreSegmentation(segmentation)
    if (!selectedDefinition.value && confirmedDefinitions.value.length > 0) {
      selectedDefinition.value = confirmedDefinitions.value[0].id
    }
  } finally {
    loading.value = false
  }
}

async function toggleNextRound() {
  if (busy.value) return
  if (showRoundSelection.value) {
    showRoundSelection.value = false
    return
  }
  busy.value = true
  try {
    const workspace = await api.get<ComparisonRoundWorkspace>(`/tasks/${taskId}/comparison-rounds`)
    if (workspace.currentRound?.id !== draft.value?.comparisonRoundId) {
      await refreshAll().catch(e => { error.value = errorMessage(e); throw e })
      toastWarn('比较轮已更新，请核对当前裁定')
      return
    }
    rounds.value = workspace
    selectedRoundSources.value = workspace.candidates.flatMap(source => source.snapshotId ? [source.snapshotId] : [])
    showRoundSelection.value = true
  } catch (e) {
    toastError(errorMessage(e))
  } finally {
    busy.value = false
  }
}

function clearFinal() {
  if (task.value) task.value = { ...task.value, currentFinalId: null, finalExists: false }
  if (draft.value) draft.value = { ...draft.value, graphConfirmed: false }
}

function freezeComparisonRound() {
  if (!rounds.value || selectedRoundSources.value.length < 2 || busy.value) return
  return write({
    path: `/tasks/${taskId}/comparison-rounds`, body: { snapshotIds: [...selectedRoundSources.value] },
    revision: rounds.value.taskRevision, success: '已确认并冻结当前来源',
    invalidate: clearFinal, refresh: refreshAll
  })
}

function invalidateSource(snapshotId?: string) {
  const revision = rounds.value?.taskRevision ?? task.value?.revision
  if (!snapshotId || revision == null || busy.value) return
  if (!reasonInput.value.trim()) return toastWarn('判定来源失效时请填写本次裁定理由')
  if (!window.confirm('该来源失效会阻断当前比较轮，并使依赖它的成果失效。确认继续？')) return
  const input = takeReason('withdraw:' + snapshotId)
  if (!input) return
  return write({
    path: `/tasks/${taskId}/snapshots/${snapshotId}/withdrawal`, body: { reason: input.reason },
    revision, committed: input.committed, success: '已记录来源失效', invalidate: clearFinal, refresh: refreshAll
  })
}

function restoreSegmentation(next: SegmentationComparison) {
  const previous = segmentationComparison.value
  segmentationComparison.value = next
  const available = submittedProposals.value.map(p => p.segVersionId)
  if (staleSegmentation.value) return
  if (previous && previous.scopeId === next.scopeId && previous.guideVersionId === next.guideVersionId
    && previous.confirmed?.segVersionId === next.confirmed?.segVersionId
    && selectedProposals.value.every(id => available.includes(id))
    && (previous.proposals.length > 0 || available.length === 0)) return

  if (previous && segmentationDirty.value) {
    staleSegmentation.value = true
    metricRecord.value = null
    return
  }
  resetSegmentation()
}

function resetSegmentation() {
  const next = segmentationComparison.value
  if (!next) return
  staleSegmentation.value = false
  const available = submittedProposals.value.map(p => p.segVersionId)
  selectedProposals.value = next.confirmed ? [...next.confirmed.proposalIds] : available
  const manualDemo = task.value?.kind === 'DEMO' && sourceCodePoints.value.length > 0 ? [sourceCodePoints.value.length] : []
  setDraftBoundaries(next.confirmed?.boundaryEnds ?? submittedProposals.value[0]?.boundaryEnds ?? manualDemo)
  metricRecord.value = null
  savedSegmentation.value = segmentationState.value
}

function setDraftBoundaries(ends: number[]) {
  const spans: { startCp: number; endCp: number }[] = []
  let start = 0
  for (const end of ends) {
    if (end > start) {
      spans.push({ startCp: start, endCp: end })
      start = end
    }
  }
  unifiedSpans.value = spans
  splitPositions.value = {}
}

function startReturn(id: string, revision: number) {
  if (returningProposal.value?.id === id) return
  if (returnNote.value.trim() && !window.confirm('切换提案会放弃当前退修意见，确认切换？')) return
  returningProposal.value = { id, revision }
  returnNote.value = ''
}

function returnSegmentationProposal() {
  const proposal = returningProposal.value
  const note = returnNote.value.trim()
  if (!proposal || !note) return
  return write({
    path: `/tasks/${taskId}/segmentation-proposals/${proposal.id}/feedback`, body: { note },
    revision: proposal.revision, success: '已退回，标注员可以创建修订草稿', refresh: refreshAll,
    committed() {
      if (returningProposal.value === proposal && note === returnNote.value.trim()) {
        returningProposal.value = null
        returnNote.value = ''
      }
    }
  })
}

function toggleProposal(id: string) {
  const index = selectedProposals.value.indexOf(id)
  if (index >= 0) selectedProposals.value.splice(index, 1)
  else selectedProposals.value.push(id)
  metricRecord.value = null
  if (index >= 0 && unifiedSpans.value.length) {
    setDraftBoundaries([])
    toastWarn('提案已移出来源，请从所选提案重新生成统一草案')
  }
}

function toggleBoundary(position: number) {
  if (!Number.isInteger(position) || position <= 0 || position >= sourceCodePoints.value.length) return
  const index = unifiedSpans.value.findIndex(span => span.startCp < position && position <= span.endCp)
  if (index < 0) return
  const span = unifiedSpans.value[index]
  if (span.endCp === position) {
    mergeUnified(index)
  } else {
    unifiedSpans.value.splice(index, 1, { startCp: span.startCp, endCp: position }, { startCp: position, endCp: span.endCp })
    splitPositions.value = {}
  }
}

function addManualBoundary() {
  if (canAddBoundary.value && manualBoundary.value !== null) {
    toggleBoundary(manualBoundary.value)
    manualBoundary.value = null
  }
}

async function recordMetric() {
  if (busy.value) return
  if (!canRecordMetric.value) {
    toastWarn('需要选择已批准的口径与至少两份已提交提案')
    return
  }
  busy.value = true
  try {
    const evidence = metricEvidence.value.trim()
    const record = await api.post<MetricView>(`/tasks/${taskId}/metrics`, {
      definitionId: selectedDefinition.value,
      proposalIds: selectedProposals.value,
      evidence
    })
    savedEvidence.value = evidence
    metricRecord.value = record
    if (record.pairCount && record.pairCount > 1) {
      toastOk('已登记各对一致率。多人正式通过口径待批准')
    } else if (record.passesFormalGate) {
      toastOk('精确比率超过 80%，可用于统一确认')
    } else {
      toastWarn('精确比率未超过 80%，不能确认统一切割')
    }
  } catch (e) {
    if (isWriteUncertain(e)) toastWarn('指标登记结果尚未确认，请先核对记录。' + errorMessage(e))
    else toastError(errorMessage(e))
  } finally {
    busy.value = false
  }
}

function splitUnified(index: number) {
  const position = Number(splitPositions.value[index])
  if (!splitOptions(index).includes(position)) return
  toggleBoundary(position)
}

function mergeUnified(index: number) {
  if (index >= unifiedSpans.value.length - 1) return
  unifiedSpans.value[index] = {
    startCp: unifiedSpans.value[index].startCp,
    endCp: unifiedSpans.value[index + 1].endCp
  }
  unifiedSpans.value.splice(index + 1, 1)
  splitPositions.value = {}
}

function confirmUnified() {
  if (busy.value || !canConfirmUnified.value) return
  const proposalIds = [...selectedProposals.value]
  const spans = unifiedSpans.value.map(span => ({ ...span }))
  const metricId = metricRecord.value?.id ?? null
  const input = takeReason(JSON.stringify([proposalIds, spans, metricId]), '按一致切割、不一致择一、遗漏补充、错误纠正四项原则确定')
  if (!input) return
  const state = segmentationState.value
  return write({
    path: `/tasks/${taskId}/unified-segmentations`, revision: task.value?.revision,
    body: { proposalIds, spans, metricId, reason: input.reason },
    committed() {
      input.committed()
      savedSegmentation.value = state
      metricRecord.value = null
      if (tab.value === 'segment' || tab.value === 'proposal') tab.value = 'element'
    },
    invalidate: clearFinal, refresh: refreshAll, success: '统一切割已确认，标注员可以开始标注'
  })
}

async function reloadDraft() {
  const [nextTask, nextDraft] = await Promise.all([
    api.get<TaskView>(`/tasks/${taskId}`),
    api.get<AdjudicationDraft>(`/tasks/${taskId}/adjudication-draft`),
    readReviews(reviewPage.value.page)
  ])
  if (nextDraft.segVersionId !== draft.value?.segVersionId
      || nextDraft.comparisonRoundId !== draft.value?.comparisonRoundId
      || (nextTask.activeSegId && nextTask.activeSegId !== nextDraft.segVersionId)) {
    throw new Error('切割或比较轮已更新，请重新加载')
  }
  task.value = nextTask
  draft.value = nextDraft
}

function decide(body: Record<string, unknown>, success: string) {
  if (busy.value || !draft.value || roundEditBlocked.value) return
  const { segVersionId, comparisonRoundId, revision } = draft.value
  const input = takeReason(JSON.stringify([segVersionId, comparisonRoundId, body]))
  if (!input) return
  return write({
    path: `/tasks/${taskId}/decisions`, revision,
    body: { ...body, reason: input.reason, segVersionId, expectedComparisonRoundId: comparisonRoundId },
    committed: input.committed, invalidate: clearFinal, refresh: reloadDraft, success
  })
}

function adoptElement(submissionId: string, segmentId: string) {
  decide(
    {
      targetKind: 'ELEMENT',
      targetKey: segmentId,
      sourceSnapshotId: submissionId,
      sourceItemId: segmentId,
      action: 'ADOPT'
    },
    '已采纳要素标注'
  )
}

function relabelElement(segmentId: string, labelCode: string) {
  if (!labelCode) return
  decide(
    {
      targetKind: 'ELEMENT',
      targetKey: segmentId,
      action: 'RELABEL',
      newValue: { labelCode }
    },
    '已记录裁定者重标决定'
  )
}

function adoptRelation(submissionId: string, nodeId: string) {
  decide(
    {
      targetKind: 'RELATION',
      sourceSnapshotId: submissionId,
      sourceItemId: nodeId,
      action: 'ADOPT'
    },
    '已采纳关系结构'
  )
}

function excludeRelation(target: RelationTarget, source: RelationTarget['sources'][number]) {
  if (!reasonInput.value.trim()) {
    toastWarn('明确不采纳时请填写本次裁定理由')
    return
  }
  return decide({
    targetKind: 'RELATION', action: 'EXCLUDE', targetKey: target.targetKey,
    sourceSnapshotId: source.snapshotId, sourceItemId: source.rootNodeId
  }, '已记录不采纳理由')
}

function keepRelation(root: NonNullable<AdjudicationDraft['baseFinalRoots']>[number]) {
  const sourceSnapshotId = rounds.value?.currentRound?.baseFinalSnapshotId
  if (!sourceSnapshotId || !reasonInput.value.trim()) {
    toastWarn('保留当前结构时请填写本次裁定理由')
    return
  }
  return decide({
    targetKind: 'RELATION', action: 'KEEP_CURRENT', targetKey: root.targetKey,
    sourceSnapshotId, sourceItemId: root.rootNodeId
  }, '已保留指定最终版的根关系')
}

function reviewRelation(targetKey: string) {
  if (reviewQuestion.value.trim() && relationReviewTarget.value !== targetKey
    && !window.confirm('将已输入的复核问题关联到此关系？')) return
  relationReviewTarget.value = targetKey
  reviewTarget.value = ''
  tab.value = 'review'
}

function revoke(decisionId: string, sourceInvalid = false) {
  if (busy.value || !draft.value || (roundEditBlocked.value && !sourceInvalid)) return
  const input = takeReason('revoke:' + decisionId, '撤销原裁定并重新核对')
  if (!input) return
  return write({
    path: `/decisions/${decisionId}/revoke`, body: { reason: input.reason }, revision: draft.value.revision,
    committed: input.committed, invalidate: clearFinal, refresh: reloadDraft, success: '已追加撤销记录，历史决定保留'
  })
}

function confirmGraph() {
  if (busy.value || !draft.value || !canConfirmGraph.value) return
  const { segVersionId, comparisonRoundId, revision } = draft.value
  const input = takeReason('graph:' + segVersionId + ':' + revision, '已核对节点、符号、连线与表达式一致性')
  if (!input) return
  return write({
    path: `/tasks/${taskId}/graph-confirmation`, revision,
    body: { reason: input.reason, expectedSegVersionId: segVersionId,
      ...(comparisonRoundId ? { expectedComparisonRoundId: comparisonRoundId } : {}) },
    committed: input.committed, refresh: reloadDraft, success: '论证图已确认复核'
  })
}

function finalize() {
  if (!draft.value || !canFinalize.value) return
  const { graphConfirmed, segVersionId, comparisonRoundId, revision } = draft.value
  return write({
    path: `/tasks/${taskId}/finalizations`, revision,
    body: { graphConfirmed, segVersionId, expectedComparisonRoundId: comparisonRoundId },
    refresh: refreshAll, success: task.value?.kind === 'DEMO' ? '示范稿已确认，可以审核发布' : '最终结果已确认'
  })
}

const labelOf = (segmentId: string, submissionId: string) => {
  const submission = draft.value?.submissions.find((s) => s.snapshotId === submissionId)
  return submission?.labels?.[segmentId] ?? null
}

const segmentLabel = (segmentId: string) => {
  const segment = segmentsById.value.get(segmentId)
  return segment ? `P${segment.ordinal}` : '?'
}

const segmentQuote = (segmentId: string) => segmentsById.value.get(segmentId)?.quote ?? ''

onMounted(loadAll)
</script>

<template>
  <div class="adjudication-page">
  <div v-if="loading" class="empty">加载裁定工作台…</div>
  <div v-else-if="error" class="alert alert-error" role="alert">
    <p>{{ error }}</p>
    <button type="button" class="btn-mini" @click="loadAll">重新加载</button>
  </div>
  <template v-else-if="task">
    <HomeHero class="ruling-hero">
      <h1>裁定 <em>工作台</em></h1>
      <div class="case-name">{{ taskKindLabel(task.kind) }}　/　{{ task.name }}</div>
      <router-link class="ruling-guide" target="_blank" rel="noopener"
        :to="'/guide?version=' + task.guideVersionId">标注指南　{{ task.guideVersionCode }} ↗</router-link>
    </HomeHero>
    <div class="ruling-body">
      <div class="ruling-stages">
        <div class="stage-list" role="tablist" aria-label="裁定阶段">
          <button v-for="(stage, index) in stageItems" :id="`adj-tab-${stage.id}`" :key="stage.id" type="button"
            role="tab" :aria-selected="tab === stage.id" :aria-controls="`adj-panel-${stage.id}`" :tabindex="tab === stage.id ? 0 : -1"
            :disabled="!stageEnabled(stage.id)" @click="tab = stage.id" @keydown="navigateStage">
            <i>0{{ index + 1 }}</i>{{ stage.text }}
            <small v-if="stage.id === 'element' && diffSegmentIds.size">{{ diffSegmentIds.size }} 分歧</small>
            <small v-if="stage.id === 'relation' && relationDiffs.length">{{ relationDiffs.length }} 差异</small>
            <small v-if="stage.id === 'review' && unresolved">{{ unresolved }}</small>
          </button>
        </div>
        <span class="pill" :class="adjudicationStatusBadge.cls">{{ adjudicationStatusBadge.text }}</span>
        <button type="button" class="btn-mini" :disabled="busy" @click="loadAll">刷新</button>
      </div>
    <p v-if="uncertain" class="alert alert-warn" role="alert">写入结果尚未确认，请刷新核对或使用原内容重试。</p>
    <StatusBanner v-if="unresolved > 0" kind="warn" title="存在待专家复核事项">
      当前有 {{ unresolved }} 项待专家复核争议尚未登记确认意见，系统将阻止最终确认。请前往「专家复核」标签页登记线下专家确认意见与依据。
      <button type="button" class="btn btn-ghost" @click="tab = 'review'">处理专家复核</button>
    </StatusBanner>

    <div class="adj-context-strip" :class="{ compact: tab === 'proposal' }">
      <div v-show="tab !== 'proposal'" class="adj-reason-inline">
        <label for="adj-reason-input">本次裁定理由</label>
        <input
          id="adj-reason-input"
          v-model="reasonInput"
          class="fld"
          style="flex: 1; margin: 0"
          :placeholder="tab === 'segment' || tab === 'graph' ? '可补充确认依据，留空使用默认理由' : '采纳、重标、明确不采纳、保留当前结构及判定来源失效时必填'"
        />
      </div>
      <details class="adj-technical">
        <summary>任务流程与切割版本详情</summary>
        <div class="adj-technical-body">
          <p>指南 {{ task.guideVersionCode }} · 已裁定要素 {{ decidedElementCount }}/{{ segments.length }}
            · 专家复核：待处理 {{ unresolved }} / 已处理 {{ resolvedCount }}</p>
          <TaskWorkflowProgress
            :task="task"
            compact
            :show-summary="true"
            :hide-action-link="true"
            :extra="{
              roundBlocked: Boolean(draft?.comparisonRoundId && roundEditBlocked),
              hasComparisonRound: Boolean(draft?.comparisonRoundId),
              graphConfirmed: Boolean(draft?.graphConfirmed),
              openRelationCount: openRelationCount,
              decidedElementCount: decidedElementCount,
              totalSegments: segments.length
            }"
          />
          <p class="mt-sm">任务修订 {{ task.revision }} · 裁定草稿修订 {{ draft?.revision ?? 0 }}</p>
          <template v-if="segmentationComparison">
            <p>文书修订：<code>{{ segmentationComparison.documentRevisionId }}</code> · 理由范围：<code>{{ segmentationComparison.scopeId }}</code>
              （文书码点 {{ segmentationComparison.scopeStartCp }}–{{ segmentationComparison.scopeEndCp }}）</p>
            <p>理由范围哈希：<code>{{ segmentationComparison.scopeHash }}</code> · 指南版本：<code>{{ segmentationComparison.guideVersionId }}</code></p>
          </template>
          <p>统一切割版本：<code>{{ draft?.segVersionId ?? '尚未确认' }}</code></p>
        </div>
      </details>
    </div>

    <section v-if="rounds && task.kind === 'FORMAL' && ['element', 'relation', 'graph'].includes(tab)"
      class="round-strip" aria-label="比较轮与冻结来源">
      <div class="round-strip-head">
        <div class="round-strip-title">
          <h2>{{ rounds.currentRound ? `比较轮 v${rounds.currentRound.revision}` : '选择比较来源' }}</h2>
          <span v-if="rounds.currentRound" class="pill" :class="roundEditBlocked ? 'pill-err' : 'pill-ok'">
            {{ roundEditBlocked ? '来源失效或轮次已更新' : '来源已冻结' }}
          </span>
          <span v-if="rounds.newerSubmissionCount" class="note">有 {{ rounds.newerSubmissionCount }} 份更新的合格提交，可在下一轮选择。</span>
        </div>
        <div class="round-strip-actions">
          <details v-if="rounds.currentRound" class="inline-disclosure">
            <summary>已冻结的 {{ rounds.currentRound.members.length }} 份来源</summary>
            <ul class="round-source-list">
              <li v-for="source in rounds.currentRound.members" :key="source.snapshotId">
                <b>{{ source.ownerName }}</b> · {{ authorStates[source.authorState] ?? source.authorState }}
                <span v-if="source.valid === false" class="chip chip-bad">来源失效</span>
                <details><summary>快照详情</summary>
                  <p><code>{{ source.snapshotId }}</code></p>
                  <button v-if="source.valid !== false" type="button" class="btn-mini btn-mini-danger"
                    :disabled="busy" @click="invalidateSource(source.snapshotId)">判定来源失效</button>
                </details>
              </li>
            </ul>
          </details>
          <details v-if="rounds.history?.length || rounds.historicalSubmissions?.length" class="inline-disclosure">
            <summary>历史比较轮与个人提交</summary>
            <details v-for="old in rounds.history" :key="old.id">
              <summary>比较轮 v{{ old.revision }} · {{ old.members.length }} 份来源</summary>
              <ul class="round-source-list"><li v-for="source in old.members" :key="source.snapshotId">{{ source.ownerName }} · <code>{{ source.snapshotId }}</code></li></ul>
            </details>
            <ul class="round-source-list">
              <li v-for="source in rounds.historicalSubmissions" :key="source.snapshotId">
                {{ source.ownerName }} · {{ source.valid ? '历史提交' : '历史失效' }} · <code>{{ source.snapshotId }}</code>
              </li>
            </ul>
          </details>
          <button v-if="rounds.currentRound" type="button" class="btn btn-ghost sm" :aria-expanded="showRoundSelection"
            :disabled="busy" @click="toggleNextRound">{{ showRoundSelection ? '收起来源选择' : '创建下一比较轮' }}</button>
        </div>
      </div>
      <p v-if="rounds.currentRound && roundEditBlocked" class="alert alert-warn" role="status">
        当前比较轮无法继续裁定或确认成果。请核对来源并选择有效提交创建新轮。
      </p>
      <div v-if="showRoundSelection" class="round-selection mt">
        <p>每位合格标注员可选一份当前版本的最新有效提交。请选择至少两位作者并确认来源。</p>
        <p v-if="rounds.currentRound" class="note">换轮后原决定和最终成果进入历史，新轮从空白裁定草稿开始。</p>
        <ul class="round-source-list">
          <li v-for="source in rounds.candidates" :key="source.ownerId">
            <label>
              <input v-if="source.snapshotId" type="checkbox" v-model="selectedRoundSources" :value="source.snapshotId" :disabled="busy" />
              <b>{{ source.ownerName }}</b>
              <span class="note">{{ source.snapshotId ? formatDate(source.submittedAt ?? '') : source.authorState === 'ELIGIBLE' ? '未提交有效作品' : authorStates[source.authorState] ?? source.authorState }}</span>
            </label>
            <details v-if="source.snapshotId"><summary>快照详情</summary><code>{{ source.snapshotId }}</code></details>
          </li>
        </ul>
        <button data-testid="freeze-comparison" type="button" class="btn btn-primary sm"
          :disabled="busy || selectedRoundSources.length < 2" @click="freezeComparisonRound">
          {{ rounds.currentRound ? '确认来源并创建新轮' : '确认并冻结来源' }}
        </button>
      </div>
    </section>

    <div :id="`adj-panel-${tab}`" role="tabpanel" :aria-labelledby="`adj-tab-${tab}`" tabindex="0">
    <!-- 1. 统一切割 -->
    <template v-if="tab === 'proposal' || tab === 'segment'">
      <SegmentationMigrationAdvice v-if="segmentationComparison?.unifiedVersions && segmentationComparison.unifiedVersions.length > 1"
        :task-id="taskId" :versions="segmentationComparison.unifiedVersions"
        :current-id="segmentationComparison.confirmed?.segVersionId" />
      <div data-testid="unified-editor">
        <AdjudicationPanes>
          <template #left>
            <section class="card passage-card" data-testid="boundary-comparison">
              <div class="card-head">
                <h2>裁判理由原文与边界</h2>
                <span class="pill pill-ok">{{ sourceCodePoints.length }} 码点</span>
              </div>
              <div class="row tight">
                <span class="chip chip-ok">共同边界 {{ comparisonRuns.filter(run => run.end < sourceCodePoints.length && run.kind === '一致').length }}</span>
                <span class="chip chip-half">分歧边界 {{ comparisonRuns.filter(run => run.end < sourceCodePoints.length && run.kind === '分歧').length }}</span>
              </div>
              <p class="note">已选择 {{ selectedProposalSources.length }} 份提案，点击原文边界可切换采纳。</p>
              <p class="source-passage"><template v-for="run in comparisonRuns" :key="run.end"><span class="source-run">{{ run.text }}</span><button
                v-if="run.end < sourceCodePoints.length" type="button" class="boundary-marker" :data-boundary="run.end"
                :class="{ disputed: run.kind === '分歧' }" :aria-pressed="draftEnds.has(run.end)" :disabled="busy || !unifiedSpans.length"
                :aria-label="`码点 ${run.end} · ${boundaryDescription(run.end)} · ${draftEnds.has(run.end) ? '已采纳' : '未采纳'}`"
                :title="boundaryDescription(run.end)" @click="toggleBoundary(run.end)"
              >{{ run.kind }} {{ run.end }}{{ draftEnds.has(run.end) ? ' ✓' : '' }}</button></template></p>
              <details v-if="proposalBoundaryPositions.length" class="ref-box">
                <summary>查看所选提案的逐边界来源</summary>
                <p v-for="position in proposalBoundaryPositions" :key="position"><b>码点 {{ position }}</b> · {{ boundaryDescription(position) }}</p>
              </details>
              <div v-if="unifiedSpans.length" class="row">
                <label class="fld">新增边界码点
                  <input v-model.number="manualBoundary" :disabled="busy" type="number" min="1" :max="sourceCodePoints.length - 1" step="1" aria-label="新增边界码点">
                </label>
                <span v-if="canAddBoundary && manualBoundary !== null" class="note">{{ sourceQuote(Math.max(0, manualBoundary - 8), manualBoundary) }} ｜ {{ sourceQuote(manualBoundary, manualBoundary + 8) }}</span>
                <button type="button" class="btn-mini" :disabled="busy || !canAddBoundary" @click="addManualBoundary">添加边界</button>
              </div>
            </section>
          </template>
          <template #right>
            <section class="card">
              <div v-show="tab === 'proposal'">
                <div class="card-head">
                  <h2>独立切割提案比较</h2>
                  <span class="spacer"></span>
                  <span class="note">仅已提交提案可参与统一切割</span>
                </div>
                <div v-if="proposals.length === 0" class="empty">尚无标注员提交切割提案。</div>
                <div v-for="proposal in proposals" :key="proposal.segVersionId" class="proposal"
                  :class="{ picked: selectedProposals.includes(proposal.segVersionId) }">
                  <div class="row">
                    <b>{{ proposal.ownerName }}</b>
                    <span class="chip">{{ proposal.state === 'SUBMITTED' ? '已提交' : '草稿' }}</span>
                    <span>{{ proposal.segmentCount }} 段</span>
                    <span class="spacer"></span>
                    <button class="btn-mini" :aria-pressed="selectedProposals.includes(proposal.segVersionId)"
                      :disabled="busy || proposal.state !== 'SUBMITTED'" @click="toggleProposal(proposal.segVersionId)">
                      {{ selectedProposals.includes(proposal.segVersionId) ? '已选' : '选择' }}
                    </button>
                    <button v-if="task.kind === 'FORMAL' && proposal.state === 'SUBMITTED'" type="button"
                      class="btn-mini" :disabled="busy"
                      @click="startReturn(proposal.segVersionId, proposal.revision)">退回修订</button>
                  </div>
                  <p class="note">边界终点（码点）　{{ proposal.boundaryEnds.join(' · ') }}</p>
                  <details><summary>提案来源</summary>账号 <code>{{ proposal.ownerId }}</code><br>
                    提案 <code>{{ proposal.segVersionId }}</code> · 修订 {{ proposal.revision }}
                  </details>
                </div>
                <form v-if="returningProposal" class="mt" @submit.prevent="returnSegmentationProposal">
                  <label class="fld">切割错误或修改建议<textarea v-model="returnNote" :disabled="busy" rows="3" maxlength="2000" required /></label>
                  <div class="row mt">
                    <button type="submit" class="btn btn-primary sm" :disabled="busy || !returnNote.trim()">发送退修意见</button>
                    <button type="button" class="btn sm" :disabled="busy" @click="returningProposal = null; returnNote = ''">取消</button>
                  </div>
                </form>
                <div v-if="submittedProposals.length" class="row mt">
                  <button
                    v-for="(prop, idx) in submittedProposals"
                    :key="prop.segVersionId"
                    type="button"
                    class="btn-mini"
                    :disabled="busy || !selectedProposals.includes(prop.segVersionId)"
                    @click="setDraftBoundaries(prop.boundaryEnds)"
                  >
                    以 {{ prop.ownerName }}（提案 {{ idx + 1 }}）生成统一草案
                  </button>
                </div>
                <button class="btn btn-primary mt" @click="tab = 'segment'">统一切割　→</button>
              </div>
              <div v-show="tab === 'segment'">
                <button class="btn-mini" @click="tab = 'proposal'">← 返回提案对比</button>
                <div class="card-head">
                  <h2>统一版本草案</h2>
                  <span class="spacer"></span>
                  <span class="note">共 {{ unifiedSpans.length }} 个片段</span>
                </div>
                <div v-if="unifiedSpans.length === 0" class="empty">先选择提案生成统一草案，再按四项原则逐段调整边界。</div>
                <div v-if="unifiedSpans.length" class="seg-list unified-list">
                  <div v-for="(span, index) in unifiedSpans" :key="index" class="seg-item">
                    <div class="si-head">
                      <b>P{{ index + 1 }}</b>
                      <span class="len">{{ span.startCp }}–{{ span.endCp }}（{{ span.endCp - span.startCp }} 码点）</span>
                    </div>
                    <p class="unified-quote">{{ sourceQuote(span.startCp, span.endCp) }}</p>
                    <p class="boundary-note">{{ boundaryDescription(span.endCp) }}</p>
                    <div class="row tight">
                      <button type="button" class="btn-mini" :disabled="busy || index === 0" @click="mergeUnified(index - 1)">与上一段合并</button>
                      <button type="button" class="btn-mini" :disabled="busy || index === unifiedSpans.length - 1" @click="mergeUnified(index)">与下一段合并</button>
                        <label class="split-choice">P{{ index + 1 }} 精确拆分位置
                          <select v-model="splitPositions[index]" :aria-label="`P${index + 1} 精确拆分位置`" :disabled="busy || !splitOptions(index).length">
                            <option value="">{{ splitOptions(index).length ? '选择标点后的边界' : '本段无内部标点候选' }}</option>
                            <option v-for="position in splitOptions(index)" :key="position" :value="String(position)">{{ sourceQuote(Math.max(span.startCp, position - 12), position) }} ｜ 码点 {{ position }}</option>
                          </select>
                        </label>
                        <button type="button" class="btn-mini" :disabled="busy || !splitPositions[index]" @click="splitUnified(index)">按所选位置拆分</button>
                    </div>
                  </div>
                </div>

                <div class="row mt">
                  <p v-if="staleSegmentation" class="alert alert-warn" role="alert">
                    切割依据已变化，已保留本地草案。请核对后重新编辑。
                    <button type="button" class="btn-mini" :disabled="busy" @click="resetSegmentation">放弃本地草案并载入当前切割</button>
                  </p>
                  <button type="button" class="btn btn-primary" :disabled="busy || !canConfirmUnified" @click="confirmUnified">
                    确认统一切割
                  </button>
                  <span class="note">
                    {{ task.kind === 'FORMAL' ? '正式任务需要已确认口径且超过 80% 的一致性指标' : 'DEMO 示范不适用一致率门槛' }}
                  </span>
                </div>
              </div>
              <section v-if="task.kind === 'FORMAL'" class="metric-block">
                <div class="card-head">
                  <h2>一致性指标登记</h2>
                  <span class="spacer"></span>
                  <span class="note">门槛：严格大于 0.80</span>
                </div>
                <div v-if="confirmedDefinitions.length === 0" class="alert alert-warn">
                  指标口径待确认（TBD-01）。正式统一需要领域负责人书面批准。
                </div>
                <p v-if="selectedProposals.length > 2" class="alert alert-warn">
                  多人正式通过口径待批准。已获批准的双人公式可按不同作者逐对计算，结果仅供核对。
                </p>
                <label class="fld">
                  指标口径
                  <select v-model="selectedDefinition" :disabled="busy" @change="metricRecord = null">
                    <option value="">请选择</option>
                    <option v-for="definition in definitions" :key="definition.id" :value="definition.id">
                      {{ definition.versionCode }}（{{ approvedMetric(definition) ? '已批准' : '候选口径待批准' }}）
                    </option>
                  </select>
                </label>
                <label class="fld">
                  比对依据
                  <input v-model="metricEvidence" />
                </label>
                <div class="row">
                  <button
                    type="button"
                    class="btn btn-ghost sm"
                    :disabled="busy || !canRecordMetric"
                    @click="recordMetric"
                  >
                    登记一致性结果
                  </button>
                  <span v-if="metricRecord" class="pill" :class="metricPasses ? 'pill-ok' : 'pill-err'">
                    计算值 {{ metricRecord.value }} · {{ metricRecord.pairCount && metricRecord.pairCount > 1
                      ? '多人通过口径待批准' : metricPasses ? '精确比率超过 80%' : '精确比率未超过 80%' }}
                  </span>
                </div>
                <div v-if="metricRecord" class="info-box mt-sm">
                  <p class="small">口径：<code class="mono">{{ metricRecord.definitionCode }}</code></p>
                  <p class="small">各对平均 {{ metricRecord.value }} · 最低 {{ metricRecord.minimumValue }}</p>
                  <details v-if="metricRecord.pairs?.length" class="ref-box">
                    <summary>查看 {{ metricRecord.pairCount }} 对计算依据</summary>
                    <div class="table-wrap">
                      <table class="tbl">
                        <thead><tr><th>独立提案作者</th><th>共同边界</th><th>全部边界</th><th>比率</th></tr></thead>
                        <tbody>
                          <tr v-for="pair in metricRecord.pairs" :key="pair.leftProposalId + pair.rightProposalId">
                            <td>{{ proposalAuthor(pair.leftProposalId) }} / {{ proposalAuthor(pair.rightProposalId) }}</td>
                            <td>{{ pair.intersection }}</td><td>{{ pair.union }}</td><td>{{ pair.value }}</td>
                          </tr>
                        </tbody>
                      </table>
                    </div>
                  </details>
                </div>
                <p class="note mt">
                  精确比率须严格大于 80%（等于 80% 不通过）。
                </p>
              </section>
            </section>
          </template>
        </AdjudicationPanes>
      </div>
    </template>

    <!-- 2. 要素裁定 -->
    <template v-else-if="tab === 'element'">
      <section class="source-summary-strip">
        <div class="source-summary-head">
          <div v-if="comparisonPairs.length" data-testid="comparison-source" class="comparison-source">
            <b>当前自动差异报告</b>
            <span class="note">要素分歧 {{ diffSegmentIds.size }} 项 · 关系差异 {{ relationDiffs.length }} 项</span>
            <details class="inline-disclosure">
              <summary>查看 {{ comparisonPairs.length }} 对比较及证据</summary>
              <div class="disclosure-body">
                <p v-for="pair in comparisonPairs" :key="`${pair.snapshotA}:${pair.snapshotB}`">
                  {{ sourceName(pair.snapshotA) }} ↔ {{ sourceName(pair.snapshotB) }} · {{ pair.report.totalDifferences ?? 0 }} 项差异
                  <br /><code>{{ pair.snapshotA }}</code> · <code>{{ pair.snapshotB }}</code>
                </p>
              </div>
            </details>
          </div>
          <span v-else class="note">提交快照来源：{{ draft?.submissions.length ?? 0 }} 份真实提交</span>
          <details class="inline-disclosure" data-testid="source-details">
            <summary>查看全部 {{ draft?.submissions.length ?? 0 }} 份快照、来源与标注详情</summary>
            <div class="disclosure-body">
              <div v-for="submission in draft?.submissions" :key="submission.snapshotId" class="source-detail">
                <h3>{{ submission.ownerName }} · {{ submission.valid ? '有效' : '历史失效' }}</h3>
                <p>{{ formatDate(submission.submittedAt) }}</p>
                <p>快照：<code>{{ submission.snapshotId }}</code></p>
                <p>内容哈希：<code>{{ submission.contentHash }}</code></p>
                <div class="source-labels"><span v-for="segment in segments" :key="segment.segmentId">P{{ segment.ordinal }} <LabelBadge :code="submission.labels[segment.segmentId]" /></span></div>
                <p v-for="(expression, index) in submission.expressions" :key="index"><code>{{ expression }}</code></p>
              </div>
            </div>
          </details>
        </div>
      </section>

      <StructuredMetricsPanel
        v-if="task.kind === 'FORMAL'"
        :task-id="taskId"
        :round-id="draft?.comparisonRoundId"
        :submissions="draft?.submissions ?? []"
        :blocked="roundEditBlocked"
      />

      <section class="card">
        <div class="card-head">
          <h2>逐片段要素裁定</h2>
          <span class="spacer"></span>
          <button v-if="!roundEditBlocked" class="btn-mini" @click="tableMode = !tableMode">
            {{ tableMode ? '逐片段裁定' : '查看全部来源对照表' }}
          </button>
        </div>

        <DecisionProgress
          v-if="!roundEditBlocked"
          :total-segments="segments.length"
          :decided-count="decidedElementCount"
          :diff-count="diffSegmentIds.size"
          :undecided-count="undecidedSegmentCount"
          :undecided-diff-count="undecidedDiffSegmentCount"
          :filter-mode="elementFilterMode"
          :active-diff-position="activeDiffPosition"
          :total-navigable-diffs="diffSegmentsOrdered.length"
          :has-active-segment="Boolean(selectedSegmentId)"
          @update:filter-mode="setElementFilterMode"
          @prev-diff="stepDiffSegment(-1)"
          @next-diff="stepDiffSegment(1)"
          @locate-active="locateActiveSegment"
        />

        <p v-if="roundEditBlocked" class="empty">确认有效的比较来源后可作要素裁定。</p>
        <AdjudicationPanes v-else :single="tableMode">
          <template #left>
            <section class="card segment-picker">
              <div class="card-head"><h2>统一片段</h2><span class="note">{{ displayedSegments.length }} 段</span></div>
              <button v-for="seg in displayedSegments" :key="seg.segmentId" :id="'choice-' + seg.segmentId"
                class="target-choice" :aria-pressed="focusId === seg.segmentId" @click="focusSegmentRow(seg.segmentId)">
                <span class="row">
                  <b>§ {{ seg.ordinal }}</b>
                  <span :class="segmentStatusTag(seg.segmentId).cls">{{ segmentStatusTag(seg.segmentId).text }}</span>
                </span>
                <span>{{ seg.quote }}</span>
              </button>
            </section>
          </template>
          <template #right>
            <div class="table-wrap element-comparison" :class="{ focused: !tableMode }" tabindex="0" aria-label="片段与全部来源对照表">
              <div v-if="!displayedSegments.length" class="empty">当前筛选下暂无片段。</div>
              <table class="tbl">
                <thead>
                  <tr>
                    <th style="width: 96px">片段</th>
                    <th>原文</th>
                    <th v-for="source in draft?.submissions" :key="source.snapshotId" scope="col">{{ source.ownerName }}</th>
                    <th style="width: 140px">当前裁定</th>
                    <th style="width: 300px">裁定操作（采纳 / 重标 / 撤销）</th>
                  </tr>
                </thead>
                <tbody>
                  <tr
                    v-for="segment in displayedSegments"
                    :id="`adj-seg-row-${segment.segmentId}`"
                    :key="segment.segmentId"
                    :class="{
                      'row-diff': diffSegmentIds.has(segment.segmentId),
                      'row-agreed': !diffSegmentIds.has(segment.segmentId),
                      'row-active': focusId === segment.segmentId
                    }"
                    @click="selectedSegmentId = segment.segmentId"
                  >
                    <td>
                      <b class="mono" style="color: var(--accent)">P{{ segment.ordinal }}</b>
                      <div class="mt-sm">
                        <span :class="segmentStatusTag(segment.segmentId).cls">{{ segmentStatusTag(segment.segmentId).text }}</span>
                      </div>
                    </td>
                    <td class="segment-quote" data-column="原文">{{ segment.quote }}</td>
                    <td v-for="source in draft?.submissions" :key="source.snapshotId" :data-column="source.ownerName" class="element-source-cell">
                      <LabelBadge :code="labelOf(segment.segmentId, source.snapshotId)" />
                      <button type="button" class="btn-mini btn-mini-ok" :disabled="busy || !source.valid || !labelOf(segment.segmentId, source.snapshotId)"
                        @click="adoptElement(source.snapshotId, segment.segmentId)">采纳 {{ source.ownerName }}</button>
                    </td>
                    <td data-column="当前裁定">
                      <LabelBadge :code="currentElement(segment.segmentId)?.labelCode" />
                      <p v-if="currentElement(segment.segmentId)?.propositionText">{{ currentElement(segment.segmentId)?.propositionText }}</p>
                      <div v-if="elementDecision(segment.segmentId)" class="note mt-sm">
                        {{ elementSourceText(segment.segmentId) }}
                      </div>
                    </td>
                    <td>
                      <div class="row tight">
                        <select
                          class="relabel-select"
                          :aria-label="`P${segment.ordinal} 裁定者重标`"
                          :value="''"
                          :disabled="busy"
                          @change="relabelElement(segment.segmentId, ($event.target as HTMLSelectElement).value); ($event.target as HTMLSelectElement).value = ''"
                        >
                          <option value="">裁定者重标…</option>
                          <option v-for="label in ruleSet?.labels" :key="label.code" :value="label.code">{{ label.code }} · {{ label.definition }}</option>
                        </select>
                        <button
                          v-if="elementDecisionId(segment.segmentId)"
                          type="button"
                          class="btn-mini btn-mini-danger"
                          :disabled="busy"
                          @click="revoke(elementDecisionId(segment.segmentId)!)"
                        >
                          撤销
                        </button>
                      </div>
                    </td>
                  </tr>
                </tbody>
              </table>
            </div>
          </template>
        </AdjudicationPanes>
      </section>
    </template>

    <!-- 3. 关系裁定 -->
    <template v-else-if="tab === 'relation'">
      <AdjudicationPanes v-if="draft?.comparisonRoundId" thirds>
        <template #left>
          <section class="card">
            <div class="card-head">
              <h2>关系目标处理</h2>
              <span class="pill" :class="openRelationCount ? 'pill-demo' : 'pill-ok'">{{ openRelationCount }} 项待处理</span>
              <span class="spacer"></span>
              <button v-if="openRelationTargets.length > 1" type="button" class="btn-mini" @click="stepOpenRelation(-1)">上一处待处理</button>
              <button v-if="openRelationTargets.length > 1" type="button" class="btn-mini" @click="stepOpenRelation(1)">下一处待处理</button>
              <button type="button" class="btn-mini" :aria-pressed="onlyOpenRelations" @click="onlyOpenRelations = !onlyOpenRelations">
                {{ onlyOpenRelations ? '显示全部关系目标' : '仅看待处理关系' }}
              </button>
            </div>
            <div v-if="!visibleRelationTargets.length" class="empty">当前筛选下无关系目标。</div>
            <button v-for="(item, i) in visibleRelationTargets" :key="item.targetKey"
              :data-relation-target="item.targetKey" class="target-choice"
              :aria-pressed="item.targetKey === activeTarget?.targetKey" @click="activeRelationTargetKey = item.targetKey">
              <span class="row"><b>根关系 {{ i + 1 }}</b>
                <span class="chip" :class="relationOpen(item.status) ? 'chip-half' : 'chip-ok'">
                  {{ relationStates[item.status] ?? item.status }}
                </span>
              </span>
              <span>{{ relationMeaning(item.targetKey) }}</span>
              <small>{{ item.sources.map(s => sourceName(s.snapshotId)).join(' · ') }}</small>
            </button>
          </section>
        </template>
        <template #middle>
          <section class="card">
            <div class="card-head"><h2>根关系裁定</h2></div>
            <article v-for="target in activeTarget ? [activeTarget] : []" :key="target.targetKey">
              <div class="relation-target-head">
                <span v-if="relationRootKind(target.targetKey)" class="rel-badge" :class="`rel-${relationRootKind(target.targetKey)}`">
                  {{ relationKindName(relationRootKind(target.targetKey)!) }}
                </span>
                <h3 class="relation-meaning">{{ relationMeaning(target.targetKey) }}</h3>
                <span class="chip" :class="relationOpen(target.status) ? 'chip-half' : 'chip-ok'">
                  {{ relationStates[target.status] ?? target.status }}
                </span>
                <span class="spacer"></span>
                <button type="button" class="btn-mini" :disabled="busy || roundEditBlocked" @click="reviewRelation(target.targetKey)">提请专家复核</button>
              </div>
              <p class="relation-expr-supplement">
                形式化表达式：<code class="relation-target-key">{{ readableRelationKey(target.targetKey) }}</code>
              </p>
              <ul class="round-source-list relation-source-actions">
                <li v-for="other in draft.submissions.filter(s => !target.sources.some(source => source.snapshotId === s.snapshotId))"
                  :key="other.snapshotId">
                  <b>{{ other.ownerName }}</b><span class="note">未提交此结构</span>
                </li>
                <li v-for="source in target.sources" :key="`${source.snapshotId}:${source.rootNodeId}`">
                  <div>
                    <span class="relation-source-owner">{{ sourceName(source.snapshotId) }}</span>
                    <details v-if="source.originalTargetKey && source.originalTargetKey !== target.targetKey" class="inline-disclosure">
                      <summary>原始关系引用</summary>
                      <code>{{ readableRelationKey(source.originalTargetKey) }}</code>
                    </details>
                  </div>
                  <div class="row tight">
                    <button type="button" class="btn-mini btn-mini-ok" :disabled="busy || roundEditBlocked"
                      @click="adoptRelation(source.snapshotId, source.rootNodeId)">采纳子树</button>
                    <button type="button" class="btn-mini" :disabled="busy || roundEditBlocked"
                      @click="excludeRelation(target, source)">明确不采纳</button>
                  </div>
                </li>
              </ul>
            </article>
            <details v-if="draft.baseFinalRoots?.length" class="ref-box mt">
              <summary>保留基准最终版中的结构</summary>
              <p class="note">请在上方「本次裁定理由」中记录保留依据。</p>
              <div v-for="root in draft.baseFinalRoots" :key="root.rootNodeId" class="base-root-row">
                <div class="base-root-copy">
                  <span class="relation-meaning-inline">{{ relationMeaning(root.targetKey) }}</span>
                  <code class="relation-target-key relation-expr-inline">{{ readableRelationKey(root.targetKey) }}</code>
                </div>
                <button type="button" class="btn-mini" :disabled="busy || roundEditBlocked"
                  @click="keepRelation(root)">保留当前结构</button>
              </div>
            </details>
          </section>
        </template>
        <template #right>
          <section class="card">
            <div class="card-head"><h2>关系依据</h2><span class="chip chip-half">候选结构</span></div>
            <template v-for="target in activeTarget ? [activeTarget] : []" :key="target.targetKey">
              <AdjudicationEvidence :expression="readableRelationKey(target.targetKey)" :labels="graphLabels"
                :selected="selectedSegment?.ordinal" @select="locateEvidence" />
              <h3>引用片段</h3>
              <ul v-if="relationEvidenceSegments(target.targetKey).length" class="relation-evidence-list">
                <li
                  v-for="seg in relationEvidenceSegments(target.targetKey)"
                  :key="seg.segmentId" :id="'adj-evidence-' + seg.ordinal"
                  :class="{ 'is-selected-seg': selectedSegmentId === seg.segmentId }"
                >
                  <button type="button" class="seg-jump-pill mono" @click.stop="selectedSegmentId = seg.segmentId">P{{ seg.ordinal }}</button>
                  <span>{{ seg.quote }}</span>
                </li>
              </ul>
            </template>
          </section>
        </template>
      </AdjudicationPanes>

      <section v-if="relationPairs.length" class="card">
        <div class="card-head">
          <h2>关系差异识别</h2>
          <span class="pill pill-demo">{{ relationDiffs.length }} 项差异</span>
        </div>
        <details v-for="pair in relationPairs" :key="`${pair.snapshotA}:${pair.snapshotB}`" class="ref-box mt" open>
          <summary>{{ sourceName(pair.snapshotA) }} ↔ {{ sourceName(pair.snapshotB) }}（{{ pair.report.relationDiffs.length }} 项）</summary>
          <div v-for="(diff, index) in pair.report.relationDiffs" :key="index" class="diff-row">
            <div class="row tight">
              <span class="pill pill-err">{{ relationDiffKindLabel(diff.kind) }}</span>
              <span class="relation-diff-detail">{{ diff.detail }}</span>
            </div>
            <div v-if="diff.expressionA || diff.expressionB" class="relation-diff-compare">
              <div v-if="diff.expressionA" class="relation-diff-side">
                <span class="note">{{ sourceName(pair.snapshotA) }}</span>
                <p class="relation-meaning-inline">{{ relationMeaning(diff.expressionA) }}</p>
                <p class="relation-expr-supplement">表达式：<code class="mono">{{ readableRelationKey(diff.expressionA) }}</code></p>
              </div>
              <div v-if="diff.expressionB" class="relation-diff-side">
                <span class="note">{{ sourceName(pair.snapshotB) }}</span>
                <p class="relation-meaning-inline">{{ relationMeaning(diff.expressionB) }}</p>
                <p class="relation-expr-supplement">表达式：<code class="mono">{{ readableRelationKey(diff.expressionB) }}</code></p>
              </div>
            </div>
            <ul
              v-if="relationEvidenceSegments(`${diff.expressionA ?? ''} ${diff.expressionB ?? ''}`).length"
              class="relation-evidence-list"
            >
              <li v-for="seg in relationEvidenceSegments(`${diff.expressionA ?? ''} ${diff.expressionB ?? ''}`)" :key="seg.segmentId">
                <b class="mono">P{{ seg.ordinal }}</b>
                <span>{{ seg.quote }}</span>
              </li>
            </ul>
          </div>
        </details>
      </section>

      <section class="card">
        <div class="card-head">
          <h2>各份提交的顶层关系子树</h2>
          <span class="spacer"></span>
          <span class="note">按整棵根子树采纳；如均不适用请提请专家复核</span>
        </div>
        <div v-if="!draft?.submissions.length" class="empty">尚无真实提交。</div>
        <div v-else class="adj-columns">
          <div v-for="submission in draft.submissions" :key="submission.snapshotId" class="adj-card">
            <h4>
              {{ submission.ownerName }}
              <span v-if="submission.valid" class="pill pill-ok">有效</span>
              <span v-else class="pill pill-off">历史失效</span>
            </h4>
            <div class="snap">{{ formatDate(submission.submittedAt) }}</div>
            <details class="snapshot-details">
              <summary>快照来源详情</summary>
              <p>快照：<code>{{ submission.snapshotId }}</code></p>
              <p>内容哈希：<code>{{ submission.contentHash }}</code></p>
            </details>
            <div v-if="submission.expressions.length === 0" class="note">该提交未建立关系结构。</div>
            <div
              v-for="(expression, index) in submission.expressions"
              :key="index"
              class="adj-line relation-sub-item"
            >
              <div class="relation-sub-copy">
                <button v-if="task.kind === 'DEMO'" class="btn-mini"
                  @click="demoExpression = demoExpression === expression ? '' : expression">
                  {{ demoExpression === expression ? '收起图示' : '查看候选图示' }}
                </button>
                <AdjudicationEvidence v-if="task.kind === 'DEMO' && demoExpression === expression"
                  :expression="readableRelationKey(expression)" :labels="graphLabels" :selected="selectedSegment?.ordinal"
                  @select="locateEvidence" />
                <div class="row tight">
                  <span v-if="relationRootKind(expression)" class="rel-badge" :class="`rel-${relationRootKind(expression)}`">
                    {{ relationKindName(relationRootKind(expression)!) }}
                  </span>
                  <span class="relation-meaning-inline">{{ relationMeaning(expression) }}</span>
                </div>
                <ul v-if="relationEvidenceSegments(expression).length" class="relation-evidence-list compact">
                  <li v-for="seg in relationEvidenceSegments(expression)" :key="seg.segmentId"
                    :class="{ 'is-selected-seg': selectedSegmentId === seg.segmentId }">
                    <b class="mono">P{{ seg.ordinal }}</b>
                    <span>{{ seg.quote }}</span>
                  </li>
                </ul>
                <p class="relation-expr-supplement">形式化表达式：<code class="mono">{{ expression }}</code></p>
              </div>
              <button
                v-if="task.kind === 'DEMO'"
                type="button"
                class="btn-mini btn-mini-ok"
                :disabled="busy || !submission.valid"
                @click="adoptRelation(submission.snapshotId, submission.rootNodeIds[index])"
              >
                采纳子树
              </button>
            </div>
          </div>
        </div>
      </section>

      <section class="card">
        <div class="card-head">
          <h2>当前有效关系裁定</h2>
        </div>
        <div v-if="effectiveRelationDecisions.length === 0" class="empty">尚未采纳任何关系。</div>
        <div v-else class="table-wrap">
          <table class="tbl">
            <thead><tr><th>关系含义与原文证据</th><th>动作</th><th>来源快照</th><th>裁定理由</th><th style="width: 80px">操作</th></tr></thead>
            <tbody>
              <tr v-for="decision in effectiveRelationDecisions" :key="decision.id">
                <td>
                  <div class="row tight">
                    <span v-if="relationRootKind(decision.targetKey)" class="rel-badge" :class="`rel-${relationRootKind(decision.targetKey)}`">
                      {{ relationKindName(relationRootKind(decision.targetKey)!) }}
                    </span>
                    <span class="relation-meaning-inline">{{ relationMeaning(decision.targetKey) }}</span>
                  </div>
                  <ul v-if="relationEvidenceSegments(decision.targetKey).length" class="relation-evidence-list compact">
                    <li v-for="seg in relationEvidenceSegments(decision.targetKey)" :key="seg.segmentId">
                      <b class="mono">P{{ seg.ordinal }}</b>
                      <span>{{ seg.quote }}</span>
                    </li>
                  </ul>
                  <p class="relation-expr-supplement">
                    表达式：<code data-testid="relation-expression" class="mono">{{ readableRelationKey(decision.targetKey) }}</code>
                  </p>
                  <details data-testid="relation-target-details" class="inline-disclosure"><summary>结构技术详情</summary><code>{{ decision.targetKey }}</code></details>
                </td>
                <td><span class="pill pill-formal">{{ actionLabel(decision.action) }}</span></td>
                <td class="small">{{ decision.sourceSnapshotId ? sourceName(decision.sourceSnapshotId) : '裁定者独立重标' }}</td>
                <td class="small">{{ decision.reason }}</td>
                <td>
                  <button type="button" class="btn-mini btn-mini-danger" :disabled="busy || (roundEditBlocked && !decision.sourceInvalid)"
                    @click="revoke(decision.id, decision.sourceInvalid)">撤销</button>
                </td>
              </tr>
            </tbody>
          </table>
        </div>

        <details v-if="draft?.expressions?.length" class="ref-box mt">
          <summary>裁定草稿形式化表达式（{{ draft.expressions.length }} 条）</summary>
          <div class="expr-panel mt-sm">
            <code v-for="(expression, index) in draft.expressions" :key="index">{{ expression }}</code>
          </div>
        </details>
      </section>
    </template>

    <!-- 4. 图示与最终确认 -->
    <template v-else-if="tab === 'graph'">
      <AdjudicationPanes>
        <template #left>
          <section class="card">
            <div class="card-head">
              <h2>裁定论证图预览</h2>
              <span class="chip chip-ok">{{ draft?.expressions?.length ?? 0 }} 条根关系</span>
            </div>
            <label v-if="reviewGroups.length" class="row">
              复核范围
              <select v-model="reviewGroup" aria-label="复核范围">
                <option :value="-1">完整论证图</option>
                <option v-for="(group, index) in reviewGroups" :key="index" :value="index">
                  结构 {{ index + 1 }} · {{ group.length }} 条根关系
                </option>
              </select>
            </label>
            <template v-if="reviewGroups[reviewGroup]">
              <p class="note">当前为分组预览，图示确认针对完整裁定稿。</p>
              <AdjudicationEvidence v-for="(expression, i) in reviewGroups[reviewGroup]" :key="i"
                :expression="expression" :labels="graphLabels" :selected="selectedSegment?.ordinal" @select="locateEvidence"/>
            </template>
            <GraphCanvas
              v-else
              :graph="draft?.graph"
              :highlight="highlightRelation"
              :selected-segment-id="selectedSegmentId"
              @select-segment="(id) => (selectedSegmentId = id)"
              @select-relation="(ids) => (highlightRelation = ids[0] ?? null)"
            />
            <div class="legend">
              <span class="legend-item"><span class="legend-dot sym-S">●</span><b>S</b>支持</span>
              <span class="legend-item"><span class="legend-dot sym-A">○</span><b>A</b>反对</span>
              <span class="legend-item"><span class="legend-dot sym-J">+</span><b>J</b>组合</span>
              <span class="legend-item"><span class="legend-dot sym-M">+</span><b>M</b>匹配</span>
              <span class="legend-item"><span class="legend-dot sym-I">/</span><b>I</b>同一</span>
            </div>

            <div v-if="selectedSegment" class="info-box mt graph-selected-seg">
              <div class="row tight">
                <b class="mono" style="color: var(--accent)">所选命题 · P{{ selectedSegment.ordinal }}</b>
                <LabelBadge :code="currentElement(selectedSegment.segmentId)?.labelCode" />
                <span class="note">{{ elementSourceText(selectedSegment.segmentId) }}</span>
                <span class="spacer"></span>
                <button type="button" class="btn-mini" @click="tab = 'element'; focusSegmentRow(selectedSegment.segmentId)">前往要素裁定定位</button>
              </div>
              <p class="selected-seg-quote mt-sm">{{ selectedSegment.quote }}</p>
            </div>
            <p v-else class="note mt-sm">点击上方论证图中的命题节点，可在此核对对应原文片段与当前裁定标签。</p>
          </section>
        </template>
        <template #right>
          <section class="card">
            <div class="card-head">
              <h2>{{ task.kind === 'DEMO' ? '示范稿核验清单' : '最终确认核验清单' }}</h2>
            </div>

            <ReviewStatusPanel
              :task-id="taskId"
              :task-kind="task.kind"
              :decided-element-count="decidedElementCount"
              :total-segments="segments.length"
              :has-round-or-open-relations="Boolean(draft?.comparisonRoundId || openRelationCount > 0)"
              :open-relation-count="openRelationCount"
              :warnings="draft?.warnings ?? []"
              :unresolved-reviews="unresolved"
              :resolved-reviews="resolvedCount"
              :round-blocked="Boolean(draft?.comparisonRoundId && roundEditBlocked)"
              :waiting-for-round="task.kind === 'FORMAL' && !draft?.comparisonRoundId"
              :allow-graph="canConfirmGraph"
              :allow-final="canFinalize"
              :graph-confirmed="Boolean(draft?.graphConfirmed)"
              :busy="busy"
              :current-final-id="task.currentFinalId"
              :published-demo-id="task.publishedDemoId"
              :demo-prepared-id="task.demoPreparedId"
              @go-tab="(nextTab) => (tab = nextTab)"
              @confirm-graph="confirmGraph"
              @finalize="finalize"
            >
              <template #after-actions>
                <details class="final-expr-details mt">
                  <summary>形式化表达式（{{ draft?.expressions?.length ?? 0 }} 条）</summary>
                  <div class="expr-panel mt-sm">
                    <code v-for="(expression, index) in draft?.expressions" :key="index">{{ expression }}</code>
                    <div v-if="!draft?.expressions?.length" class="note">当前无根关系。</div>
                  </div>
                </details>
              </template>
            </ReviewStatusPanel>
          </section>
        </template>
      </AdjudicationPanes>
    </template>

    <!-- 5. 专家复核 -->
    <template v-else>
      <section class="card">
        <div class="card-head">
          <h2>提请专家复核</h2>
          <span class="spacer"></span>
          <span class="note">待复核项将阻断最终确认</span>
        </div>
        <p v-if="relationReviewTarget" class="note">
          争议关系：<b>{{ relationMeaning(relationReviewTarget) }}</b>（<code>{{ readableRelationKey(relationReviewTarget) }}</code>）
          <button type="button" class="btn-mini" @click="relationReviewTarget = ''">清除所选关系</button>
        </p>
        <label v-else class="fld">
          争议对象（可选片段）
          <select v-model="reviewTarget">
            <option value="">整体结构 / 其他</option>
            <option v-for="segment in segments" :key="segment.segmentId" :value="segment.segmentId">
              P{{ segment.ordinal }} · {{ segmentQuote(segment.segmentId).slice(0, 28) }}
            </option>
          </select>
        </label>
        <label class="fld">
          待复核问题
          <textarea v-model="reviewQuestion" rows="2" placeholder="例如：该片段是否应标为争议焦点 IS？"></textarea>
        </label>
        <button type="button" class="btn btn-primary sm" :disabled="busy || !canCreateReview" @click="createReview">登记待复核事项</button>
        <p class="note mt">须据实登记线下专家确认意见、确认人与依据。</p>
      </section>

      <section class="card">
        <div class="card-head">
          <h2>复核事项清单</h2>
          <span class="spacer"></span>
          <span class="pill pill-err" v-if="unresolved > 0">待复核 {{ unresolved }}</span>
          <span class="pill pill-ok">已复核 {{ resolvedCount }}</span>
        </div>
        <div class="row">
          <label class="fld">复核状态
            <select v-model="reviewFilters.state" :disabled="busy || reviewLoading" @change="showReviewPage(1)">
              <option value="">全部状态</option>
              <option value="PENDING">待专家复核</option>
              <option value="RESOLVED">已复核</option>
            </select>
          </label>
          <label v-if="segmentationComparison?.unifiedVersions?.length" class="fld">切割版本
            <select v-model="reviewFilters.segVersionId" :disabled="busy || reviewLoading" @change="showReviewPage(1)">
              <option value="">全部版本</option>
              <option v-for="version in segmentationComparison.unifiedVersions" :key="version.segVersionId" :value="version.segVersionId">
                {{ version.segVersionId === task.activeSegId ? '当前' : '历史' }} · {{ formatDate(version.confirmedAt) }}
              </option>
            </select>
          </label>
        </div>
        <div v-if="reviews.length === 0" class="empty">暂无复核事项。</div>
        <div
          v-for="issue in reviews"
          :key="issue.id"
          class="card"
          :style="{
            background: 'var(--surface-2)',
            borderLeft: `3px solid ${issue.state === 'PENDING' ? 'var(--err)' : 'var(--ok)'}`
          }"
        >
          <div class="row">
            <span :class="issue.state === 'PENDING' ? 'chip chip-bad' : 'chip chip-ok'">
              {{ issue.historical ? '历史复核' : issue.state === 'PENDING' ? '待专家复核' : '已复核' }}
            </span>
            <b>{{ issue.question }}</b>
            <span class="spacer"></span>
            <span class="note">{{ formatDate(issue.createdAt) }}</span>
          </div>
          <div v-if="issue.opinion" class="mt-sm small">
            <p><b>专家意见：</b>{{ issue.opinion }}</p>
            <p><b>确认人说明：</b>{{ issue.confirmedPerson }}</p>
            <p><b>依据记录：</b>{{ issue.evidence }}</p>
          </div>
          <p v-else-if="issue.historical" class="note mt">这是旧切割或未留存切割依据的复核记录，可查阅历史。</p>
          <div v-else class="mt">
            <div class="form-grid">
              <label class="fld">复核意见<input :disabled="busy" v-model="opinionOf(issue.id).opinion" /></label>
              <label class="fld">确认人说明<input :disabled="busy" v-model="opinionOf(issue.id).person" /></label>
            </div>
            <label class="fld">依据<input :disabled="busy" v-model="opinionOf(issue.id).evidence" placeholder="线下确认时间、文件或会议记录" /></label>
            <button type="button" class="btn btn-ok sm" :disabled="busy || !canResolve(issue)" @click="resolveReview(issue.id)">登记复核意见</button>
          </div>
        </div>
        <div v-if="reviewPage.total > reviewPage.pageSize || reviewPage.page > 1" class="row mt">
          <button type="button" class="btn btn-ghost sm" :disabled="busy || reviewLoading || reviewPage.page <= 1" @click="showReviewPage(reviewPage.page - 1)">上一页</button>
          <span class="note">第 {{ reviewPage.page }} 页 · 共 {{ reviewPage.total }} 项</span>
          <button type="button" class="btn btn-ghost sm" :disabled="busy || reviewLoading || reviewPage.page * reviewPage.pageSize >= reviewPage.total" @click="showReviewPage(reviewPage.page + 1)">下一页</button>
        </div>
      </section>
    </template>

    </div>
    <!-- 裁定历史与留痕（结构化时间线 + 有效性筛选） -->
    <section v-if="recordedDecisions.length > 0" class="card mt">
      <details class="ref-box">
        <summary>裁定历史与依据留痕（共 {{ recordedDecisions.length }} 条决定记录）</summary>
        <DecisionHistoryTimeline
          :decisions="recordedDecisions"
          :active-ids="activeDecisionIds"
          :revoked-ids="revokedIds"
          :resolve-target="decisionTargetText"
          :resolve-source="sourceName"
          :resolve-action="actionLabel"
          :format-time="formatDate"
        />
      </details>
    </section>

    <div class="row mt">
      <router-link class="btn btn-ghost sm" :to="`/tasks/${taskId}/result`">查看成果与导出</router-link>
      <router-link class="btn btn-ghost sm" to="/tasks">返回任务列表</router-link>
    </div>
    </div>
  </template>
  </div>
</template>

<style scoped>
.adj-context-strip {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px 16px;
  flex-wrap: wrap;
  padding: 8px 14px;
  margin-bottom: 10px;
  background: var(--surface);
  border: 1px solid var(--line);
  border-radius: var(--radius-sm);
}
.adj-reason-inline {
  display: flex;
  align-items: center;
  gap: 10px;
  flex: 1 1 360px;
  min-width: 0;
}
.adj-reason-inline label {
  font-size: 14px;
  font-weight: 600;
  color: var(--ink-2);
  white-space: nowrap;
}
.adj-technical {
  margin: 0;
  color: var(--ink-3);
  font-size: 14px;
}
.adj-technical summary {
  cursor: pointer;
  padding-block: 4px;
  white-space: nowrap;
}
.adj-technical-body {
  margin-top: 8px;
  padding-top: 8px;
  border-top: 1px solid var(--line);
  color: var(--ink-2);
}
.adj-technical p { margin: 6px 0; }

.round-strip {
  margin-bottom: 10px;
  padding: 9px 14px;
  background: var(--surface);
  border: 1px solid var(--line);
  border-radius: var(--radius-sm);
}
.round-strip-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px 16px;
  flex-wrap: wrap;
}
.round-strip-title {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
}
.round-strip-title h2 {
  margin: 0;
  font-size: 16px;
  font-weight: 600;
}
.round-strip-actions {
  display: flex;
  align-items: center;
  gap: 12px;
  flex-wrap: wrap;
}
.inline-disclosure {
  font-size: 14px;
  color: var(--ink-2);
}
.inline-disclosure > summary {
  cursor: pointer;
  padding-block: 4px;
  color: var(--accent);
  font-weight: 500;
}
.disclosure-body {
  margin-top: 8px;
  padding: 12px 14px;
  background: var(--surface-2);
  border: 1px solid var(--line);
  border-radius: var(--radius-xs);
}

.source-summary-strip {
  margin-bottom: 10px;
  padding: 8px 14px;
  background: var(--surface-2);
  border: 1px solid var(--line);
  border-left: 3px solid var(--accent);
  border-radius: 0 var(--radius-sm) var(--radius-sm) 0;
}
.source-summary-head {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: 10px 18px;
  flex-wrap: wrap;
}
.comparison-source {
  display: flex;
  align-items: baseline;
  gap: 10px 14px;
  flex-wrap: wrap;
  font-size: 15px;
  line-height: 1.6;
}
.comparison-source b {
  font-weight: 600;
  color: var(--ink);
}
.round-source-list { list-style: none; margin: 8px 0 10px; padding: 0; }
.round-source-list li { padding: 8px 0; border-bottom: 1px solid var(--line); overflow-wrap: anywhere; }
.round-source-list label { display: flex; align-items: center; flex-wrap: wrap; gap: 8px; }
.round-source-list code, .relation-target-key { overflow-wrap: anywhere; white-space: normal; }
.element-source-cell { min-width: 136px; }
.element-source-cell button { display: block; margin-top: 8px; }
.adjudication-page { min-width: 0; font-size: 16px; }
.adjudication-page :deep(.small), .adjudication-page :deep(.note), .adjudication-page :deep(.snap),
.adjudication-page :deep(.pill), .adjudication-page :deep(.chip), .adjudication-page :deep(.lbl),
.adjudication-page :deep(.len), .adjudication-page :deep(.legend) { font-size: 14px; }
.adjudication-page :deep(button), .adjudication-page :deep(summary) { font-size: 14px; }
.adjudication-page :deep(input), .adjudication-page :deep(select), .adjudication-page :deep(textarea) { font-size: 16px; min-width: 0; max-width: 100%; }
.adjudication-page :deep(.btn-mini), .adjudication-page :deep(.relabel-select) { min-height: 36px; padding: 6px 11px; }
.adjudication-page :deep(.tbl) { font-size: 15px; }
.adjudication-page :deep(.tbl th) { font-size: 14px; }
.adjudication-page :deep(.tbl td) { vertical-align: top; }
.adjudication-page :deep(.card), .adjudication-page :deep(.row), .adjudication-page :deep(.fld) { min-width: 0; }
.adjudication-page :deep(.card-head) { flex-wrap: wrap; gap: 12px; }
.adjudication-page :deep(.card-head h2) { font-size: 18px; }
.adjudication-page :deep(code) { overflow-wrap: anywhere; white-space: normal; }
.adjudication-page :deep(summary) { cursor: pointer; padding-block: 6px; }
.adjudication-page :deep(button:focus-visible), .adjudication-page :deep(select:focus-visible),
.adjudication-page :deep(summary:focus-visible), .adjudication-page :deep(a:focus-visible) { outline: none; box-shadow: var(--focus-ring); }
.wb-title-line { flex-wrap: wrap; }
.wb-title h1 { font-family: var(--font-serif); font-size: 20px; font-weight: 600; line-height: 1.4; margin: 0; }
.wb-title em { font-size: 14px; font-style: normal; line-height: 1.6; }
.tabs { margin: 0; display: inline-flex; flex-wrap: nowrap; gap: 4px; max-width: 100%; overflow-x: auto; }
.tabs .tab { display: flex; flex: 0 0 auto; align-items: center; gap: 8px; font-size: 15px; min-height: 38px; white-space: nowrap; }
.tabs .pill { padding: 1px 6px; }
.source-detail { padding: 14px 0; border-bottom: 1px solid var(--line); overflow-wrap: anywhere; }
.source-detail:last-child { border-bottom: 0; }
.source-detail h3 { font-size: 16px; margin: 0 0 4px; }
.source-labels { display: flex; flex-wrap: wrap; gap: 10px; margin: 8px 0; }
.source-labels > span { display: inline-flex; align-items: center; gap: 6px; }
.element-comparison table { width: 100%; }
.element-comparison .segment-quote { font-family: var(--font-serif); font-size: 17px; line-height: 1.9; min-width: 200px; white-space: pre-wrap; color: var(--ink); }
.element-comparison .row-diff { border-left: 3px solid var(--warn); background: #fdfbf6; }
.element-comparison .row-agreed td { opacity: 0.92; }
.element-comparison .row-active { outline: 2px solid var(--accent); outline-offset: -2px; background: var(--accent-bg); }
.element-comparison .row-active td { opacity: 1; }
.seg-jump-pill {
  padding: 1px 7px;
  border: 1px solid var(--accent-line);
  border-radius: var(--radius-xs);
  background: var(--accent-bg);
  color: var(--accent-deep);
  font-size: 14px;
  font-weight: 600;
  cursor: pointer;
  flex: none;
}
.seg-jump-pill:hover {
  border-color: var(--accent);
  background: var(--accent-bg-strong);
}
.relation-evidence-list li.is-selected-seg {
  background: var(--accent-bg);
  border-radius: var(--radius-xs);
  padding: 2px 6px;
}
.graph-selected-seg .selected-seg-quote {
  font-family: var(--font-serif);
  font-size: 17px;
  line-height: 1.85;
  color: var(--ink);
  margin: 0;
}
.element-comparison .row.tight { align-items: stretch; flex-wrap: wrap; gap: 8px; }
.element-comparison .relabel-select { width: 100%; margin-top: 0; }
.source-passage { font-family: var(--font-serif); white-space: pre-wrap; overflow-wrap: anywhere; font-size: 18px; line-height: 2.2; padding: 16px 20px; background: #fcfbf8; border: 1px solid var(--line); border-radius: var(--radius-sm); }
.boundary-marker { font-family: var(--font); padding: 2px 7px; margin-inline: 3px; border: 1px solid var(--line-2); border-radius: 4px; color: var(--ink-2); background: var(--surface); cursor: pointer; }
.boundary-marker.disputed { border-color: var(--warn); background: var(--warn-bg); color: var(--warn); }
.boundary-marker[aria-pressed="true"] { border-color: var(--accent); background: var(--accent-bg); color: var(--accent); font-weight: 600; }
.unified-list { max-height: none; overflow: visible; }
.unified-list .seg-item { padding: 18px 16px; border-bottom: 1px solid var(--line); }
.unified-quote { font-family: var(--font-serif); font-size: 18px; line-height: 1.9; white-space: pre-wrap; margin: 10px 0; }
.boundary-note { font-size: 14px; line-height: 1.7; color: var(--ink-3); }
.split-choice { display: grid; gap: 6px; font-size: 14px; min-width: 0; flex: 1 1 240px; max-width: 440px; }
.unified-list .row { align-items: end; flex-wrap: wrap; }
.adjudication-page :deep(.diff-row) { font-size: 15px; line-height: 1.75; }
.adjudication-page :deep(.adj-columns) { grid-template-columns: repeat(auto-fit, minmax(min(100%, 320px), 1fr)); }
.adjudication-page :deep(.adj-card) { min-width: 0; }
.adjudication-page :deep(.adj-line) { flex-wrap: wrap; gap: 12px; font-size: 15px; }
.adjudication-page :deep(.expr-panel code) { font-size: 15px; }
.adjudication-page :deep(.checklist) { font-size: 15px; line-height: 1.75; }
.relation-target-head {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
}
.relation-meaning {
  margin: 0;
  font-family: var(--font-serif);
  font-size: 18px;
  font-weight: 600;
  color: var(--ink);
  line-height: 1.45;
}
.relation-meaning-inline {
  margin: 0;
  font-family: var(--font-serif);
  font-size: 16px;
  font-weight: 600;
  color: var(--ink);
  line-height: 1.55;
}
.relation-evidence-list {
  list-style: none;
  margin: 12px 0 10px;
  padding: 2px 0 2px 14px;
  border-left: 2px solid var(--line-2);
  display: flex;
  flex-direction: column;
  gap: 6px;
}
.relation-evidence-list li {
  display: flex;
  align-items: baseline;
  gap: 10px;
  font-family: var(--font-serif);
  font-size: 17px;
  line-height: 1.8;
  color: var(--ink);
}
.relation-evidence-list li b {
  font-size: 14px;
  color: var(--accent);
  flex: none;
}
.relation-evidence-list.compact {
  margin: 8px 0 6px;
}
.relation-evidence-list.compact li {
  font-size: 16px;
  line-height: 1.7;
}
.relation-expr-supplement {
  margin: 6px 0 0;
  font-size: 14px;
  color: var(--ink-3);
  line-height: 1.5;
}
.relation-expr-supplement code {
  font-size: 14px;
  color: var(--ink-2);
}
.relation-source-actions li {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  flex-wrap: wrap;
}
.relation-source-owner {
  font-weight: 500;
  color: var(--ink);
}
.base-root-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  flex-wrap: wrap;
  padding: 10px 0;
  border-top: 1px solid var(--line);
}
.base-root-copy {
  display: flex;
  flex-direction: column;
  gap: 4px;
  min-width: 0;
}
.relation-expr-inline {
  font-size: 14px;
  color: var(--ink-3);
}
.relation-diff-detail {
  font-weight: 500;
  color: var(--ink);
}
.relation-diff-compare {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(220px, 1fr));
  gap: 10px 20px;
  margin-top: 10px;
}
.relation-diff-side {
  min-width: 0;
}
.relation-sub-item {
  align-items: flex-start;
}
.relation-sub-copy {
  flex: 1 1 220px;
  min-width: 0;
}
.final-checklist {
  list-style: none;
  margin: 0;
  padding: 0;
}
.final-checklist li {
  display: flex;
  align-items: baseline;
  gap: 10px;
  padding: 11px 0;
  border-bottom: 1px solid var(--line);
  font-size: 15px;
  line-height: 1.6;
}
.final-checklist li:last-child {
  border-bottom: 0;
}
.fc-mark {
  width: 18px;
  flex: none;
  text-align: center;
  font-weight: 700;
  font-size: 15px;
}
.fc-label {
  width: 84px;
  flex: none;
  font-weight: 600;
  color: var(--ink);
}
.fc-value {
  flex: 1;
  min-width: 0;
  color: var(--ink-2);
}
.final-checklist li.is-ok .fc-mark {
  color: var(--ok);
}
.final-checklist li.is-warn .fc-mark,
.final-checklist li.is-warn .fc-value {
  color: var(--warn);
}
.final-checklist li.is-block .fc-mark,
.final-checklist li.is-block .fc-value {
  color: var(--err);
  font-weight: 500;
}
.final-expr-details {
  padding-top: 10px;
  border-top: 1px solid var(--line);
  color: var(--ink-3);
}
.final-expr-details summary {
  font-size: 14px;
  font-weight: 500;
}
.graph-final-grid { grid-template-columns: minmax(0, 1.3fr) minmax(320px, 1fr); align-items: start; }
@media (max-width: 1200px) {
  .element-comparison { overflow: visible; }
  .element-comparison table, .element-comparison tbody { display: block; }
  .element-comparison thead { position: absolute; width: 1px; height: 1px; overflow: hidden; clip-path: inset(50%); }
  .element-comparison tbody { display: grid; gap: 14px; }
  .element-comparison tr { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); border: 1px solid var(--line); border-radius: 8px; overflow: hidden; background: var(--surface); }
  .element-comparison td { display: block; min-width: 0; border: 0; padding: 12px 16px; }
  .element-comparison td:first-child, .element-comparison .segment-quote, .element-comparison td[data-column="当前裁定"], .element-comparison td:last-child { grid-column: 1 / -1; }
  .element-comparison td[data-column]::before { content: attr(data-column); display: block; font-weight: 500; font-size: 14px; color: var(--ink-3); margin-bottom: 6px; }
  .element-comparison .segment-quote { padding-top: 0; }
  .element-comparison .segment-quote::before { display: none; }
  .element-comparison td:first-child { display: flex; gap: 12px; align-items: center; padding-bottom: 4px; }
  .element-comparison .relabel-select { width: auto; flex: 1 1 220px; }
}
@media (max-width: 1000px) {
  .adjudication-split, .graph-final-grid { grid-template-columns: minmax(0, 1fr); }
}
@media (max-width: 600px) {
  .wb-toolbar { position: static; }
  .wb-toolbar-top { flex-wrap: wrap; }
  .wb-title { width: 100%; }
  .wb-title h1 { font-size: 19px; }
  .tabs { gap: 4px; }
  .tabs .tab { padding-inline: 10px; min-height: 44px; }
  .adj-reason-inline { flex-direction: column; align-items: stretch; }
  .adjudication-page :deep(.btn-mini), .adjudication-page :deep(button), .adjudication-page :deep(select) { min-height: 44px; }
  .element-comparison td { padding-inline: 12px; }
  .element-comparison tr { grid-template-columns: minmax(0, 1fr); }
  .element-comparison td { grid-column: 1; }
  .adjudication-page :deep(.tbl th), .adjudication-page :deep(.tbl td) { word-break: normal; overflow-wrap: anywhere; }
}

.adjudication-page {
  --accent:#154f42;
  --accent-bg:#eaf4ee;
  --line:#dce6de;
  --radius:16px;
  --radius-sm:9px;
  color:#193a32;
  background:white;
  min-height:calc(100vh - 70px);
}
.ruling-hero.hero.page-head {
  min-height:126px; margin:0; padding:22px 2.6%; gap:24px;
  background:linear-gradient(110deg,#fff 18%,#fbfaf6 48%,#edf4f0);
}
.ruling-hero h1 {
  border-left:6px double #976139; padding-left:16px; flex:none;
  font:600 37px/1.1 var(--font-serif); letter-spacing:.05em; color:#145043; margin:0;
}
.ruling-hero em {
  font:500 32px/1.2 'Microsoft YaHei',sans-serif;
  background:linear-gradient(var(--angle,155deg),#155043 45%,#a46232 64%);
  background-clip:text; color:transparent;
}
.case-name { border-left:1px solid #d9ded5; padding-left:24px; min-width:0; overflow-wrap:anywhere; font-size:16px }
.ruling-guide { margin-left:auto; flex:none; text-decoration:none; color:#154f42; background:#fff; padding:10px 16px; border:1px solid #d3dfd7; border-radius:24px; font-size:14px }
.ruling-guide:hover { background:#eaf4ee }
.ruling-body { padding:10px 2.6% 36px; max-width:1840px; margin:auto }
.ruling-stages,.stage-list,.stage-list button { display:flex; align-items:center; gap:10px; flex-wrap:wrap }
.ruling-stages { margin:0 0 10px }
.stage-list { gap:8px 22px; margin-right:auto }
.stage-list button { background:none; border:none; border-bottom:2px solid transparent; padding:10px 0; color:#52675f; font-weight:600; cursor:pointer; gap:7px }
.stage-list i { font:15px/28px Georgia; color:#93603b }
.stage-list button[aria-selected=true],.stage-list button:hover:enabled { color:var(--accent); border-color:var(--accent) }
.stage-list button[aria-selected=true] i { color:white; background:var(--accent); border-radius:50%; width:28px }
.stage-list button:disabled { opacity:.5; cursor:not-allowed }
.stage-list small { color:#95551f; background:#fff4de; padding:2px 5px; border-radius:6px }
.ruling-body .card,.ruling-body .round-strip { border:1px solid var(--line); border-radius:18px; box-shadow:0 8px 26px #1a4b3210; padding:16px; background:white }
.ruling-body .card + .card { margin-top:14px }
.ruling-body .card-head { padding-bottom:14px; margin-bottom:14px; border-bottom:1px solid #e7ede7; justify-content:space-between }
.ruling-body .card-head h2 { font:600 18px/1.4 var(--font-serif); display:flex; align-items:center; gap:9px; margin:0; color:#13463a }
.ruling-body .card-head h2::before { content:''; width:3px; height:15px; background:linear-gradient(#17584b 64%,white 64% 74%,#ad7440 74%) }
.ruling-body :deep(.btn),.ruling-body :deep(.btn-mini) { border-radius:24px; transition:background .15s }
.ruling-body :deep(.btn-primary) { background:var(--accent); color:white }
.ruling-body :deep(.btn-primary:enabled:hover) { background:#24705e }
.ruling-body :deep(.btn-mini:hover:enabled) { background:#e8f3ec; color:#144538 }
.ruling-body .adj-context-strip { padding:0; border:0; justify-content:flex-end; margin-bottom:6px }
.adj-technical[open] { flex-basis:100%; overflow-wrap:anywhere }
.ruling-hero :deep(.margins) { mask-image:linear-gradient(90deg,transparent 36%,black 60%,black 82%,transparent 93%) }
.adj-context-strip.compact:not(:has(details[open])) { margin:0; min-height:18px }
.adj-context-strip.compact:not(:has(details[open])) summary { font-size:13px; padding:0 }
.ruling-body .adj-context-strip.compact { align-items:center }
.ruling-body .source-summary-strip { border-radius:12px }
.ruling-body .element-comparison { border-radius:10px; max-height:60vh; overflow:auto }
.element-comparison th { position:sticky; top:0; background:#f0f6f2; z-index:1 }
.adj-technical summary { text-align:right }
.ruling-body .source-passage { background:none; padding:4px 0; line-height:2.35; border:none }
.ruling-body .boundary-marker { line-height:1.65; background:#eaf4ed; border:none; border-bottom:2px solid #42816a; color:#155042 }
.ruling-body .boundary-marker.disputed { color:#8d4a19; background:#fff2df; border-color:#ac6a3b }
.proposal,.target-choice { display:grid; gap:10px; margin:10px 0; padding:15px; width:100%; background:white; border-radius:12px; border:1px solid var(--line); color:inherit; text-align:left; overflow-wrap:anywhere }
.proposal.picked,.target-choice[aria-pressed=true],.target-choice:hover { background:#eff6f1; border-color:#7aac95 }
.proposal p { margin:0 }
.target-choice { cursor:pointer; line-height:1.65 }
.target-choice small { color:var(--ink-3) }
.metric-block { margin-top:20px; padding-top:15px; border-top:1px solid var(--line) }
.relation-source-actions li { background:#fafcfb; padding:14px; border-radius:12px; border:1px solid var(--line); flex-wrap:wrap }
.ruling-body .relation-evidence-list li.is-selected-seg { background:#e4f1e9 }
.ruling-body [role=tabpanel] { outline-offset:4px }
@media(min-width:1051px) {
  .ruling-body .adj-context-strip:not(.compact):not(:has(details[open])) {
    position:sticky; top:70px; z-index:5; background:white; padding:6px 0;
  }
  .passage-card { min-height:max(495px,calc(100dvh - 366px)) }
}
@media(max-width:800px) {
  .ruling-hero.hero.page-head { flex-wrap:wrap; padding:18px 14px; gap:14px }
  .ruling-hero h1,.ruling-hero em { font-size:24px }
  .ruling-hero h1 { padding-left:8px }
  .ruling-guide { font-size:12px; padding:8px }
  .case-name { order:3; width:100%; padding:0; border:none }
  .ruling-body { padding:8px 12px 32px }
  .stage-list { gap:4px 14px }
  .ruling-body .card { padding:12px }
  .adj-reason-inline { flex-wrap:wrap }
}
.ruling-body .segment-picker { box-shadow:none; max-height:55vh }
.element-comparison.focused .tbl { display:block; width:100%; min-width:0; border:none }
.focused .tbl thead,.focused .tbl tr:not(.row-active) { display:none }
.focused .tbl tbody { display:block }
.focused .tbl tr.row-active { display:grid; grid-template-columns:repeat(auto-fit,minmax(min(165px,100%),1fr)); gap:12px; box-shadow:none; outline:0; border-radius:12px; padding:10px }
.focused .tbl tr.row-active td { grid-column:1/-1; display:flex; flex-wrap:wrap; gap:8px; align-items:center; padding:12px; border:1px solid var(--line); border-radius:10px; min-width:0; overflow-wrap:anywhere; background:white }
.focused .tbl tr.row-active td.element-source-cell { grid-column:auto; align-items:flex-start; flex-direction:column; background:#f7faf8 }
.focused .tbl td[data-column]::before { display:block; content:attr(data-column); font-weight:600; color:#225343 }
.focused .tbl .segment-quote { font:17px/1.8 var(--font-serif) }
.focused .tbl .row { width:100% }
.focused .tbl .relabel-select { width:100%; min-width:0 }
@media(max-width:1050px) { .ruling-body .segment-picker { max-height:32vh; overflow:auto } }
</style>
