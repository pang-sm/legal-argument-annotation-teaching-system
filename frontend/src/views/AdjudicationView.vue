<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRoute } from 'vue-router'
import { api, errorMessage } from '@/api/client'
import type {
  AdjudicationDraft,
  ComparisonResult,
  MetricDefinition,
  MetricView,
  ProposalSummary,
  ReviewIssue,
  RuleSet,
  SegmentView,
  TaskView
} from '@/api/types'
import GraphCanvas from '@/components/GraphCanvas.vue'
import LabelBadge from '@/components/LabelBadge.vue'
import StatusBanner from '@/components/StatusBanner.vue'
import { toastError, toastOk, toastWarn } from '@/stores/toast'
import { formatDate, taskKindLabel } from '@/utils/task'

const route = useRoute()
const taskId = String(route.params.id)

type Tab = 'segment' | 'element' | 'relation' | 'graph' | 'review'

interface UnifiedSegment extends SegmentView {
  ordinal: number
}

const task = ref<TaskView | null>(null)
const draft = ref<AdjudicationDraft | null>(null)
const comparison = ref<ComparisonResult | null>(null)
const segments = ref<UnifiedSegment[]>([])
const reviews = ref<ReviewIssue[]>([])
const ruleSet = ref<RuleSet | null>(null)
const proposals = ref<ProposalSummary[]>([])
const definitions = ref<MetricDefinition[]>([])
const tab = ref<Tab>('element')
const busy = ref(false)
const loading = ref(true)
const error = ref('')
const onlyDiffSegments = ref(false)
const selectedSegmentId = ref<string | null>(null)
const highlightRelation = ref<string | null>(null)

const reasonInput = ref('')
const selectedProposals = ref<string[]>([])
const selectedDefinition = ref('')
const metricRecord = ref<MetricView | null>(null)
const unifiedSpans = ref<{ startCp: number; endCp: number }[]>([])
const metricEvidence = ref('两名标注员独立切割边界比对')
let pendingUnified: { fingerprint: string; body: Record<string, unknown> } | null = null

const reviewQuestion = ref('')
const reviewTarget = ref('')
const opinionForm = ref<Record<string, { opinion: string; person: string; evidence: string }>>({})

const segmentsById = computed(() => {
  const map = new Map<string, UnifiedSegment>()
  for (const segment of segments.value) map.set(segment.segmentId, segment)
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
      ['ADOPT', 'RELABEL'].includes(decision.action) &&
      !revokedIds.value.has(decision.id)
  )
)

const diffSegmentIds = computed(() => {
  const set = new Set<string>()
  for (const diff of comparison.value?.differences?.[0]?.report.elementDiffs ?? []) {
    set.add(diff.segmentId)
  }
  return set
})

const relationDiffs = computed(() => comparison.value?.differences?.[0]?.report.relationDiffs ?? [])

const displayedSegments = computed(() => {
  if (!onlyDiffSegments.value) return segments.value
  return segments.value.filter((seg) => diffSegmentIds.value.has(seg.segmentId))
})

const submittedProposals = computed(() => proposals.value.filter((proposal) => proposal.state === 'SUBMITTED'))
const confirmedDefinitions = computed(() => definitions.value.filter((definition) => definition.state === 'CONFIRMED'))
const metricValue = computed(() => (metricRecord.value?.value ? Number(metricRecord.value.value) : null))
const metricPasses = computed(() => metricValue.value !== null && metricValue.value > 0.8)

const currentElement = (segmentId: string) =>
  draft.value?.elements.find((element) => element.segmentId === segmentId) ?? null

const elementDecisionId = (segmentId: string) => draft.value?.elementSources?.[segmentId] ?? null

const elementDecision = (segmentId: string) => {
  const id = elementDecisionId(segmentId)
  if (!id) return null
  return draft.value?.decisions.find((d) => d.id === id) ?? null
}

const labelOptions = computed(() => (ruleSet.value?.labels ?? []).map((label) => label.code))
const unresolved = computed(() => reviews.value.filter((issue) => issue.state === 'PENDING').length)
const resolvedCount = computed(() => reviews.value.filter((issue) => issue.state !== 'PENDING').length)
const decidedElementCount = computed(() =>
  segments.value.filter((seg) => Boolean(currentElement(seg.segmentId)?.labelCode)).length
)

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
  return `关系 ${targetKey}`
}

async function loadAll() {
  loading.value = true
  error.value = ''
  try {
    task.value = await api.get<TaskView>(`/tasks/${taskId}`)
    ruleSet.value = await api.get<RuleSet>(`/guides/${task.value.guideVersionId}`)
    proposals.value = await api.get<ProposalSummary[]>(`/tasks/${taskId}/segmentation-proposals`)
    definitions.value = await api.get<MetricDefinition[]>(`/tasks/${taskId}/metric-definitions`)
    reviews.value = await api.get<ReviewIssue[]>(`/tasks/${taskId}/review-issues`)

    if (task.value.unifiedConfirmed) {
      segments.value = await api.get<UnifiedSegment[]>(`/tasks/${taskId}/unified-segments`)
      draft.value = await api.get<AdjudicationDraft>(`/tasks/${taskId}/adjudication-draft`)
      comparison.value = await api.post<ComparisonResult>(`/tasks/${taskId}/comparisons`, {})
    } else {
      tab.value = 'segment'
    }

    if (submittedProposals.value.length > 0 && selectedProposals.value.length === 0) {
      selectedProposals.value = submittedProposals.value.map((proposal) => proposal.segVersionId)
      seedSpansFromProposal(submittedProposals.value[0])
    }
    if (!selectedDefinition.value && confirmedDefinitions.value.length > 0) {
      selectedDefinition.value = confirmedDefinitions.value[0].id
    }
  } catch (e) {
    error.value = errorMessage(e)
    toastError(error.value)
  } finally {
    loading.value = false
  }
}

function seedSpansFromProposal(proposal: ProposalSummary) {
  const spans: { startCp: number; endCp: number }[] = []
  let start = 0
  for (const end of proposal.boundaryEnds) {
    if (end > start) {
      spans.push({ startCp: start, endCp: end })
      start = end
    }
  }
  unifiedSpans.value = spans
}

function toggleProposal(id: string) {
  const index = selectedProposals.value.indexOf(id)
  if (index >= 0) selectedProposals.value.splice(index, 1)
  else selectedProposals.value.push(id)
  metricRecord.value = null
}

async function recordMetric() {
  if (!selectedDefinition.value || selectedProposals.value.length < 2) {
    toastWarn('需要选择已确认的口径与至少两份已提交提案')
    return
  }
  busy.value = true
  try {
    const record = await api.post<MetricView>(`/tasks/${taskId}/metrics`, {
      definitionId: selectedDefinition.value,
      proposalIds: selectedProposals.value,
      evidence: metricEvidence.value
    })
    metricRecord.value = record
    if (Number(record.value) > 0.8) {
      toastOk(`一致性 ${record.value}，严格大于 80%，可用于统一确认`)
    } else {
      toastWarn(`一致性 ${record.value}，未超过 80%，不能确认统一切割`)
    }
  } catch (e) {
    toastError(errorMessage(e))
  } finally {
    busy.value = false
  }
}

function splitUnified(index: number) {
  const span = unifiedSpans.value[index]
  const middle = Math.floor((span.startCp + span.endCp) / 2)
  unifiedSpans.value.splice(index, 1, { startCp: span.startCp, endCp: middle }, { startCp: middle, endCp: span.endCp })
}

function mergeUnified(index: number) {
  if (index >= unifiedSpans.value.length - 1) return
  unifiedSpans.value[index] = {
    startCp: unifiedSpans.value[index].startCp,
    endCp: unifiedSpans.value[index + 1].endCp
  }
  unifiedSpans.value.splice(index + 1, 1)
}

async function confirmUnified() {
  if (selectedProposals.value.length === 0) {
    toastWarn('统一切割必须引用真实提案')
    return
  }
  if (task.value?.kind === 'FORMAL' && !metricRecord.value) {
    toastWarn('正式任务需要先登记一致性指标')
    return
  }
  busy.value = true
  try {
    const content = {
      proposalIds: selectedProposals.value,
      spans: unifiedSpans.value,
      metricId: metricRecord.value?.id ?? null,
      reason: reasonInput.value || '按一致切割、不一致择一、遗漏补充、错误纠正四项原则确定'
    }
    const fingerprint = JSON.stringify(content)
    if (!pendingUnified || pendingUnified.fingerprint !== fingerprint) {
      pendingUnified = { fingerprint, body: { ...JSON.parse(fingerprint), operationId: crypto.randomUUID() } }
    }
    await api.post(`/tasks/${taskId}/unified-segmentations`, pendingUnified.body)
    pendingUnified = null
    toastOk('统一切割已确认，标注员可以开始标注')
    await loadAll()
    tab.value = 'element'
  } catch (e) {
    toastError(errorMessage(e))
  } finally {
    busy.value = false
  }
}

async function reloadDraft(structureChanged = false) {
  // A successful edit has already invalidated the old final on the server. Clear it
  // before refreshing so even a failed follow-up read cannot advertise it as current.
  if (structureChanged && task.value) {
    task.value = { ...task.value, currentFinalId: null, finalExists: false }
    if (draft.value) draft.value = { ...draft.value, graphConfirmed: false }
  }
  const [nextTask, nextDraft, nextReviews] = await Promise.all([
    api.get<TaskView>(`/tasks/${taskId}`),
    api.get<AdjudicationDraft>(`/tasks/${taskId}/adjudication-draft`),
    api.get<ReviewIssue[]>(`/tasks/${taskId}/review-issues`)
  ])
  task.value = nextTask
  draft.value = nextDraft
  reviews.value = nextReviews
}

async function decide(body: Record<string, unknown>, success: string) {
  if (!draft.value) return
  busy.value = true
  try {
    await api.post(`/tasks/${taskId}/decisions`, { ...body, expectedRevision: draft.value.revision })
    await reloadDraft(true)
    toastOk(success)
  } catch (e) {
    toastError(errorMessage(e))
  } finally {
    busy.value = false
  }
}

function adoptElement(submissionId: string, segmentId: string) {
  decide(
    {
      targetKind: 'ELEMENT',
      targetKey: segmentId,
      sourceSnapshotId: submissionId,
      sourceItemId: segmentId,
      action: 'ADOPT',
      reason: reasonInput.value || '采纳该标注员的要素类型'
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
      newValue: { labelCode },
      reason: reasonInput.value || '裁定者重新标注要素类型'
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
      action: 'ADOPT',
      reason: reasonInput.value || '采纳该标注员的关系结构'
    },
    '已采纳关系结构'
  )
}

async function revoke(decisionId: string) {
  if (!draft.value) return
  busy.value = true
  try {
    await api.post(`/decisions/${decisionId}/revoke`, {
      reason: reasonInput.value || '撤销原裁定并重新核对',
      expectedRevision: draft.value.revision
    })
    await reloadDraft(true)
    toastOk('已追加撤销记录，历史决定保留')
  } catch (e) {
    toastError(errorMessage(e))
  } finally {
    busy.value = false
  }
}

async function confirmGraph() {
  if (!draft.value) return
  busy.value = true
  try {
    await api.post(`/tasks/${taskId}/graph-confirmation`, {
      reason: reasonInput.value || '已核对节点、符号、连线与表达式一致性',
      expectedRevision: draft.value.revision,
      expectedSegVersionId: draft.value.segVersionId
    })
    await reloadDraft()
    toastOk('论证图已确认复核')
  } catch (e) {
    toastError(errorMessage(e))
  } finally {
    busy.value = false
  }
}

async function finalize() {
  if (!draft.value) return
  busy.value = true
  try {
    await api.post(`/tasks/${taskId}/finalizations`, {
      draftRevision: draft.value.revision,
      graphConfirmed: draft.value.graphConfirmed,
      operationId: crypto.randomUUID()
    })
    await loadAll()
    toastOk('最终结果已确认')
  } catch (e) {
    toastError(errorMessage(e))
  } finally {
    busy.value = false
  }
}

async function createReview() {
  if (!reviewQuestion.value.trim()) {
    toastWarn('请填写待复核的问题')
    return
  }
  busy.value = true
  try {
    await api.post(`/tasks/${taskId}/review-issues`, {
      objectRef: reviewTarget.value ? { segmentId: reviewTarget.value } : {},
      question: reviewQuestion.value.trim()
    })
    reviewQuestion.value = ''
    reviews.value = await api.get<ReviewIssue[]>(`/tasks/${taskId}/review-issues`)
    toastOk('已登记待复核事项')
  } catch (e) {
    toastError(errorMessage(e))
  } finally {
    busy.value = false
  }
}

function opinionOf(id: string) {
  if (!opinionForm.value[id]) {
    opinionForm.value[id] = { opinion: '', person: '', evidence: '' }
  }
  return opinionForm.value[id]
}

async function resolveReview(id: string) {
  const form = opinionOf(id)
  busy.value = true
  try {
    await api.post(`/review-issues/${id}/opinion`, {
      opinion: form.opinion,
      confirmedPerson: form.person,
      evidence: form.evidence
    })
    reviews.value = await api.get<ReviewIssue[]>(`/tasks/${taskId}/review-issues`)
    toastOk('复核意见已登记')
  } catch (e) {
    toastError(errorMessage(e))
  } finally {
    busy.value = false
  }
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
  <div v-if="loading" class="empty">加载裁定工作台…</div>
  <div v-else-if="error" class="alert alert-error" role="alert">{{ error }}</div>
  <template v-else-if="task">
    <!-- 顶部裁定上下文栏 -->
    <section class="wb-toolbar">
      <div class="wb-toolbar-top">
        <div class="wb-title">
          <div class="wb-title-line">
            <span :class="task.kind === 'DEMO' ? 'pill pill-demo' : 'pill pill-formal'">{{ taskKindLabel(task.kind) }}</span>
            <span>{{ task.name }} · 裁定工作台</span>
          </div>
          <em>
            指南 {{ task.guideVersionCode }}
            · 任务修订 {{ task.revision }}
            · 裁定草稿修订 {{ draft?.revision ?? 0 }}
            · 已裁定要素 {{ decidedElementCount }}/{{ segments.length }}
            · 专家复核：待处理 {{ unresolved }} / 已处理 {{ resolvedCount }}
          </em>
        </div>
        <span class="spacer"></span>
        <span class="pill" :class="adjudicationStatusBadge.cls">{{ adjudicationStatusBadge.text }}</span>
        <button type="button" class="btn btn-ghost sm" :disabled="busy" @click="loadAll">刷新</button>
      </div>

      <div class="wb-toolbar-bottom">
        <div class="tabs" style="margin: 0" role="tablist">
          <button type="button" class="tab" :class="{ on: tab === 'segment' }" @click="tab = 'segment'">① 统一切割</button>
          <button type="button" class="tab" :class="{ on: tab === 'element' }" :disabled="!task.unifiedConfirmed" @click="tab = 'element'">
            ② 要素裁定
            <span v-if="diffSegmentIds.size > 0" class="pill pill-demo" style="font-size: 10.5px; padding: 0 6px">{{ diffSegmentIds.size }} 分歧</span>
          </button>
          <button type="button" class="tab" :class="{ on: tab === 'relation' }" :disabled="!task.unifiedConfirmed" @click="tab = 'relation'">
            ③ 关系裁定
            <span v-if="relationDiffs.length > 0" class="pill pill-demo" style="font-size: 10.5px; padding: 0 6px">{{ relationDiffs.length }} 差异</span>
          </button>
          <button type="button" class="tab" :class="{ on: tab === 'graph' }" :disabled="!task.unifiedConfirmed" @click="tab = 'graph'">④ 图示与最终确认</button>
          <button type="button" class="tab" :class="{ on: tab === 'review' }" @click="tab = 'review'">
            ⑤ 专家复核
            <span v-if="unresolved > 0" class="pill pill-err" style="font-size: 10.5px; padding: 0 6px">{{ unresolved }}</span>
          </button>
        </div>
      </div>
    </section>

    <StatusBanner v-if="unresolved > 0" kind="warn" title="存在待专家复核事项">
      当前有 {{ unresolved }} 项待专家复核争议尚未登记确认意见，系统将阻止最终确认。请前往「专家复核」标签页登记线下专家确认意见与依据。
    </StatusBanner>

    <!-- 裁定理由上下文输入条 -->
    <div class="adj-reason-bar">
      <label for="adj-reason-input">本次裁定理由</label>
      <input
        id="adj-reason-input"
        v-model="reasonInput"
        class="fld"
        style="flex: 1; margin: 0"
        placeholder="将写入下一条采纳、重标、撤销或确认记录；留空时使用默认说明"
      />
    </div>

    <!-- 1. 统一切割 -->
    <template v-if="tab === 'segment'">
      <div class="grid-2">
        <section class="card">
          <div class="card-head">
            <h2>独立切割提案比较</h2>
            <span class="spacer"></span>
            <span class="note">仅已提交提案可参与统一切割</span>
          </div>
          <div v-if="proposals.length === 0" class="empty">尚无标注员提交切割提案。</div>
          <div v-else class="table-wrap">
            <table class="tbl">
              <thead><tr><th>标注员</th><th>状态</th><th>片段数</th><th>边界终点（码点）</th><th>选择</th></tr></thead>
              <tbody>
                <tr v-for="proposal in proposals" :key="proposal.segVersionId">
                  <td><b>{{ proposal.ownerName }}</b></td>
                  <td>
                    <span :class="proposal.state === 'SUBMITTED' ? 'chip chip-ok' : 'chip chip-wait'">
                      {{ proposal.state === 'SUBMITTED' ? '已提交' : '草稿' }}
                    </span>
                  </td>
                  <td class="num">{{ proposal.segmentCount }}</td>
                  <td class="mono small">{{ proposal.boundaryEnds.join(', ') }}</td>
                  <td>
                    <button
                      type="button"
                      class="btn-mini"
                      :class="{ on: selectedProposals.includes(proposal.segVersionId) }"
                      :disabled="proposal.state !== 'SUBMITTED'"
                      @click="toggleProposal(proposal.segVersionId)"
                    >
                      {{ selectedProposals.includes(proposal.segVersionId) ? '已选' : '选择' }}
                    </button>
                  </td>
                </tr>
              </tbody>
            </table>
          </div>
          <div v-if="submittedProposals.length" class="row mt">
            <button
              v-for="(prop, idx) in submittedProposals"
              :key="prop.segVersionId"
              type="button"
              class="btn-mini"
              @click="seedSpansFromProposal(prop)"
            >
              以 {{ prop.ownerName }}（提案 {{ idx + 1 }}）生成统一草案
            </button>
          </div>
        </section>

        <section class="card">
          <div class="card-head">
            <h2>一致性指标登记</h2>
            <span class="spacer"></span>
            <span class="note">门槛：严格大于 0.80</span>
          </div>
          <div v-if="definitions.length === 0" class="alert alert-warn">
            尚无指标口径。请管理员先在「一致性口径」中登记并确认计算口径（TBD-01）。
          </div>
          <label class="fld">
            指标口径
            <select v-model="selectedDefinition">
              <option value="">请选择</option>
              <option v-for="definition in definitions" :key="definition.id" :value="definition.id">
                {{ definition.versionCode }}（{{ definition.state === 'CONFIRMED' ? '已确认' : `${definition.state} · 待确认不可用于正式任务` }}）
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
              :disabled="busy || !selectedDefinition || selectedProposals.length < 2"
              @click="recordMetric"
            >
              登记一致性结果
            </button>
            <span v-if="metricRecord" class="pill" :class="metricPasses ? 'pill-ok' : 'pill-err'">
              计算值 {{ metricRecord.value }} · {{ metricPasses ? '超过 80%' : '未超过 80%' }}
            </span>
          </div>
          <div v-if="metricRecord" class="info-box mt-sm">
            <p class="small">口径：<code class="mono">{{ metricRecord.definitionCode }}</code></p>
            <p v-if="metricRecord.numerator" class="small">
              分子 {{ metricRecord.numerator }} / 分母 {{ metricRecord.denominator }}
            </p>
            <p class="small" :class="metricPasses ? 'ok-text' : 'err-text'">
              门槛规则：必须严格大于 0.80（正好 0.80 不通过）。
            </p>
          </div>
          <p class="note mt">
            PROPOSED 口径尚未由项目负责人正式批准；未确认口径、未绑定本次提案或一致率未超过 80% 时，正式任务不能确认统一切割。
          </p>
        </section>
      </div>

      <section class="card">
        <div class="card-head">
          <h2>统一版本草案</h2>
          <span class="spacer"></span>
          <span class="note">共 {{ unifiedSpans.length }} 个片段</span>
        </div>
        <div v-if="unifiedSpans.length === 0" class="empty">先选择提案生成统一草案，再按四项原则逐段调整边界。</div>
        <div v-else class="seg-list" style="max-height: 360px">
          <div v-for="(span, index) in unifiedSpans" :key="index" class="seg-item">
            <div class="si-head">
              <b>P{{ index + 1 }}</b>
              <span class="len">{{ span.startCp }}–{{ span.endCp }}（{{ span.endCp - span.startCp }} 码点）</span>
            </div>
            <div class="row tight">
              <button type="button" class="btn-mini" :disabled="index === 0" @click="mergeUnified(index - 1)">与上一段合并</button>
              <button type="button" class="btn-mini" :disabled="index === unifiedSpans.length - 1" @click="mergeUnified(index)">与下一段合并</button>
              <button type="button" class="btn-mini" @click="splitUnified(index)">对半拆分</button>
            </div>
          </div>
        </div>

        <div class="row mt">
          <button type="button" class="btn btn-primary" :disabled="busy || unifiedSpans.length === 0" @click="confirmUnified">
            确认统一切割
          </button>
          <span class="note">
            {{ task.kind === 'FORMAL' ? '正式任务需要已确认口径且超过 80% 的一致性指标' : 'DEMO 示范不适用一致率门槛' }}
          </span>
        </div>
      </section>
    </template>

    <!-- 2. 要素裁定 -->
    <template v-else-if="tab === 'element'">
      <section class="card">
        <div class="card-head">
          <h2>独立提交来源与对照</h2>
          <span class="spacer"></span>
          <span class="note">
            {{ comparison?.submissions.length ?? 0 }} 份提交 ·
            要素分歧 {{ diffSegmentIds.size }} 项 ·
            关系差异 {{ relationDiffs.length }} 项
          </span>
        </div>
        <div v-if="!draft?.submissions.length" class="empty">尚无真实提交。未提交成员不生成对照列。</div>
        <div v-else class="adj-columns">
          <div v-for="(submission, idx) in draft.submissions" :key="submission.snapshotId" class="adj-card">
            <h4>
              <span>{{ ['①', '②', '③', '④'][idx] ?? `#${idx + 1}` }}</span>
              {{ submission.ownerName }}
              <span v-if="submission.valid" class="pill pill-ok">有效</span>
              <span v-else class="pill pill-off">历史失效</span>
            </h4>
            <div class="snap">快照 {{ submission.snapshotId.slice(0, 8) }} · {{ formatDate(submission.submittedAt) }}</div>
            <div v-for="segment in segments" :key="segment.segmentId" class="adj-line">
              <b>P{{ segment.ordinal }}</b>
              <LabelBadge :code="submission.labels[segment.segmentId]" />
              <span v-if="diffSegmentIds.has(segment.segmentId)" class="pill pill-demo" style="font-size: 10px; padding: 0 5px">分歧</span>
            </div>
          </div>
        </div>

        <div v-if="comparison?.differences?.[0]?.report.elementDiffs?.length" class="mt">
          <h4>要素差异定位（半自动识别，不构成自动裁定）</h4>
          <div v-for="(diff, index) in comparison.differences[0].report.elementDiffs" :key="index" class="diff-row">
            <b>{{ segmentLabel(diff.segmentId) }}</b>
            <span v-if="diff.kind === 'DIFFERENT'">
              第一份为 <LabelBadge :code="diff.labelA" /> ，第二份为 <LabelBadge :code="diff.labelB" />
            </span>
            <span v-else-if="diff.kind === 'ONLY_A'">仅第一份标注为 <LabelBadge :code="diff.labelA" /></span>
            <span v-else>仅第二份标注为 <LabelBadge :code="diff.labelB" /></span>
          </div>
        </div>
      </section>

      <section class="card">
        <div class="card-head">
          <h2>逐片段要素裁定</h2>
          <span class="spacer"></span>
          <button
            type="button"
            class="btn-mini"
            :class="{ on: onlyDiffSegments }"
            @click="onlyDiffSegments = !onlyDiffSegments"
          >
            {{ onlyDiffSegments ? '显示全部片段' : `仅看分歧片段（${diffSegmentIds.size}）` }}
          </button>
          <span class="note">「采纳」绑定原始提交快照；「裁定者重标」明确记录为裁定者独立输入</span>
        </div>

        <div class="table-wrap">
          <table class="tbl">
            <thead>
              <tr>
                <th style="width: 68px">片段</th>
                <th>原文</th>
                <th style="width: 100px">{{ draft?.submissions[0]?.ownerName ?? '第一份' }}</th>
                <th style="width: 100px">{{ draft?.submissions[1]?.ownerName ?? '第二份' }}</th>
                <th style="width: 130px">当前裁定</th>
                <th style="width: 310px">裁定操作（采纳 / 重标 / 撤销）</th>
              </tr>
            </thead>
            <tbody>
              <tr
                v-for="segment in displayedSegments"
                :key="segment.segmentId"
                :class="{ 'row-diff': diffSegmentIds.has(segment.segmentId) }"
              >
                <td>
                  <b class="mono" style="color: var(--accent)">P{{ segment.ordinal }}</b>
                  <div v-if="diffSegmentIds.has(segment.segmentId)" class="mt-sm">
                    <span class="pill pill-demo" style="font-size: 10px; padding: 0 5px">分歧</span>
                  </div>
                </td>
                <td class="small">{{ segment.quote }}</td>
                <td><LabelBadge :code="labelOf(segment.segmentId, draft!.submissions[0]?.snapshotId ?? '')" /></td>
                <td><LabelBadge :code="labelOf(segment.segmentId, draft!.submissions[1]?.snapshotId ?? '')" /></td>
                <td>
                  <LabelBadge :code="currentElement(segment.segmentId)?.labelCode" />
                  <div v-if="elementDecision(segment.segmentId)" class="note mt-sm">
                    {{ actionLabel(elementDecision(segment.segmentId)!.action) }}
                  </div>
                </td>
                <td>
                  <div class="row tight">
                    <button
                      v-if="draft!.submissions[0]"
                      type="button"
                      class="btn-mini btn-mini-ok"
                      :disabled="busy || !labelOf(segment.segmentId, draft!.submissions[0].snapshotId)"
                      @click="adoptElement(draft!.submissions[0].snapshotId, segment.segmentId)"
                    >
                      采纳①
                    </button>
                    <button
                      v-if="draft!.submissions[1]"
                      type="button"
                      class="btn-mini btn-mini-ok"
                      :disabled="busy || !labelOf(segment.segmentId, draft!.submissions[1].snapshotId)"
                      @click="adoptElement(draft!.submissions[1].snapshotId, segment.segmentId)"
                    >
                      采纳②
                    </button>
                    <select
                      class="relabel-select"
                      aria-label="裁定者重标"
                      :value="''"
                      :disabled="busy"
                      @change="relabelElement(segment.segmentId, ($event.target as HTMLSelectElement).value); ($event.target as HTMLSelectElement).value = ''"
                    >
                      <option value="">裁定者重标…</option>
                      <option v-for="code in labelOptions" :key="code" :value="code">{{ code }}</option>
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
        <p class="note mt">
          原独立提交快照不可覆盖；每次裁定均保留决定人、时间、理由与来源快照。撤销通过追加 REVOKE 记录实现，不删除历史。
        </p>
      </section>
    </template>

    <!-- 3. 关系裁定 -->
    <template v-else-if="tab === 'relation'">
      <section v-if="relationDiffs.length" class="card">
        <div class="card-head">
          <h2>关系差异识别（方向、成员与嵌套差异）</h2>
          <span class="spacer"></span>
          <span class="pill pill-demo">{{ relationDiffs.length }} 项差异</span>
        </div>
        <div v-for="(diff, index) in relationDiffs" :key="index" class="diff-row">
          <div class="row tight">
            <span class="pill pill-err" style="font-size: 10.5px">{{ diff.kind }}</span>
            <span>{{ diff.detail }}</span>
          </div>
          <div v-if="diff.expressionA || diff.expressionB" class="row mt-sm small">
            <span v-if="diff.expressionA">提交①：<code class="mono">{{ diff.expressionA }}</code></span>
            <span v-if="diff.expressionB">提交②：<code class="mono">{{ diff.expressionB }}</code></span>
          </div>
        </div>
      </section>

      <section class="card">
        <div class="card-head"><h2>各份提交的顶层关系子树</h2></div>
        <div v-if="!draft?.submissions.length" class="empty">尚无真实提交。</div>
        <div v-else class="adj-columns">
          <div v-for="submission in draft.submissions" :key="submission.snapshotId" class="adj-card">
            <h4>
              {{ submission.ownerName }}
              <span v-if="submission.valid" class="pill pill-ok">有效</span>
              <span v-else class="pill pill-off">历史失效</span>
            </h4>
            <div class="snap">快照 {{ submission.snapshotId.slice(0, 8) }} · {{ formatDate(submission.submittedAt) }}</div>
            <div v-if="submission.expressions.length === 0" class="note">该提交没有关系结构（可合法为空）。</div>
            <div
              v-for="(expression, index) in submission.expressions"
              :key="index"
              class="adj-line"
              style="align-items: flex-start"
            >
              <div style="flex: 1"><code class="mono" style="color: var(--ink)">{{ expression }}</code></div>
              <button
                type="button"
                class="btn-mini btn-mini-ok"
                :disabled="busy"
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
          <span class="spacer"></span>
          <span class="note">按根关系整棵子树采纳，嵌套结构完整保留</span>
        </div>
        <div v-if="effectiveRelationDecisions.length === 0" class="empty">尚未采纳任何关系。</div>
        <div v-else class="table-wrap">
          <table class="tbl">
            <thead><tr><th>目标结构</th><th>动作</th><th>来源快照</th><th>裁定理由</th><th style="width: 80px">操作</th></tr></thead>
            <tbody>
              <tr v-for="decision in effectiveRelationDecisions" :key="decision.id">
                <td class="mono small">{{ decision.targetKey }}</td>
                <td><span class="pill pill-formal">{{ actionLabel(decision.action) }}</span></td>
                <td class="mono small">{{ decision.sourceSnapshotId?.slice(0, 8) ?? '—' }}</td>
                <td class="small">{{ decision.reason }}</td>
                <td>
                  <button type="button" class="btn-mini btn-mini-danger" :disabled="busy" @click="revoke(decision.id)">撤销</button>
                </td>
              </tr>
            </tbody>
          </table>
        </div>

        <div class="mt">
          <h4>裁定草稿中的最终表达式</h4>
          <div class="expr-panel">
            <code v-for="(expression, index) in draft?.expressions" :key="index">{{ expression }}</code>
            <div v-if="!draft?.expressions?.length" class="note">当前裁定草稿没有根关系。</div>
          </div>
        </div>
      </section>
    </template>

    <!-- 4. 图示与最终确认 -->
    <template v-else-if="tab === 'graph'">
      <div class="grid-2">
        <section class="card">
          <div class="card-head">
            <h2>裁定论证图预览</h2>
            <span class="spacer"></span>
            <span class="note">与导出 SVG 同源投影</span>
          </div>
          <GraphCanvas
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
        </section>

        <section class="card">
          <div class="card-head">
            <h2>最终确认核验清单</h2>
            <span class="spacer"></span>
            <span :class="draft?.graphConfirmed ? 'pill pill-ok' : 'pill pill-demo'">
              {{ draft?.graphConfirmed ? '图示已复核' : '图示待复核' }}
            </span>
          </div>

          <ul class="checklist">
            <li :class="decidedElementCount === segments.length && segments.length > 0 ? 'check-ok' : 'check-warn'">
              <b>要素覆盖：</b>已裁定 {{ decidedElementCount }} / {{ segments.length }} 个片段
            </li>
            <li :class="unresolved === 0 ? 'check-ok' : 'check-block'">
              <b>专家复核：</b>{{ unresolved === 0 ? `无待复核事项（已处理 ${resolvedCount} 项）` : `存在 ${unresolved} 项待专家复核，阻断最终确认` }}
            </li>
            <li :class="draft?.graphConfirmed ? 'check-ok' : 'check-warn'">
              <b>图示复核：</b>{{ draft?.graphConfirmed ? '已确认节点、符号、连线与表达式一致' : '尚未确认复核图示' }}
            </li>
          </ul>

          <div v-if="draft?.warnings?.length">
            <div v-for="(warning, index) in draft.warnings" :key="index" class="alert alert-warn">
              <b>{{ warning.code }}<template v-if="warning.guideSection"> · {{ warning.guideSection }}</template></b>
              {{ warning.message }}
            </div>
          </div>
          <div v-else class="alert alert-ok">最终结构校验通过（结构合法性校验，不替代法律实质判断）。</div>

          <h4>形式化表达式</h4>
          <div class="expr-panel">
            <code v-for="(expression, index) in draft?.expressions" :key="index">{{ expression }}</code>
            <div v-if="!draft?.expressions?.length" class="note">没有根关系。</div>
          </div>

          <div class="row mt">
            <button type="button" class="btn btn-ghost" :disabled="busy" @click="confirmGraph">确认已复核图示</button>
            <button
              type="button"
              class="btn btn-primary"
              :disabled="busy || !draft?.graphConfirmed || unresolved > 0"
              @click="finalize"
            >
              最终确认并生成结果
            </button>
          </div>
          <p class="note mt">
            最终确认前必须复核图示、处理完全部待专家复核事项，并满足正式任务的双人真实提交条件。
            既有最终结果在新裁定发生后自动退出当前有效状态，但正文与来源永久保留。
          </p>

          <div v-if="task.currentFinalId" class="alert alert-info mt">
            当前有效最终结果：<code class="mono">{{ task.currentFinalId }}</code>
            <router-link :to="`/tasks/${taskId}/result`" style="margin-left: 8px; font-weight: 600">前往查看与导出</router-link>
          </div>
        </section>
      </div>
    </template>

    <!-- 5. 专家复核 -->
    <template v-else>
      <section class="card">
        <div class="card-head">
          <h2>提请专家复核</h2>
          <span class="spacer"></span>
          <span class="note">待复核事项存在时，服务端将阻断最终确认</span>
        </div>
        <label class="fld">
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
        <button type="button" class="btn btn-primary sm" :disabled="busy" @click="createReview">登记待复核事项</button>
        <p class="note mt">未经真实专家线下确认不得伪造意见；所有意见均需登记确认人说明与客观依据。</p>
      </section>

      <section class="card">
        <div class="card-head">
          <h2>复核事项清单</h2>
          <span class="spacer"></span>
          <span class="pill pill-err" v-if="unresolved > 0">待复核 {{ unresolved }}</span>
          <span class="pill pill-ok">已复核 {{ resolvedCount }}</span>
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
              {{ issue.state === 'PENDING' ? '待专家复核' : '已复核' }}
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
          <div v-else class="mt">
            <div class="form-grid">
              <label class="fld">复核意见<input v-model="opinionOf(issue.id).opinion" /></label>
              <label class="fld">确认人说明<input v-model="opinionOf(issue.id).person" /></label>
            </div>
            <label class="fld">依据<input v-model="opinionOf(issue.id).evidence" placeholder="线下确认时间、文件或会议记录" /></label>
            <button type="button" class="btn btn-ok sm" :disabled="busy" @click="resolveReview(issue.id)">登记复核意见</button>
          </div>
        </div>
      </section>
    </template>

    <!-- 裁定历史与留痕（始终可展开查看） -->
    <section v-if="draft && draft.decisions.length > 0" class="card mt">
      <details class="ref-box" open>
        <summary>裁定历史与依据留痕（共 {{ draft.decisions.length }} 条决定记录）</summary>
        <div class="table-wrap">
          <table class="tbl">
            <thead>
              <tr>
                <th>时间</th>
                <th>动作</th>
                <th>目标</th>
                <th>来源快照</th>
                <th>裁定理由</th>
                <th>状态</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="dec in draft.decisions" :key="dec.id">
                <td class="note">{{ formatDate(dec.createdAt) }}</td>
                <td>
                  <span
                    class="pill"
                    :class="
                      dec.action === 'RELABEL'
                        ? 'pill-demo'
                        : dec.action === 'REVOKE'
                          ? 'pill-err'
                          : dec.action === 'CONFIRM_GRAPH'
                            ? 'pill-ok'
                            : 'pill-formal'
                    "
                  >
                    {{ actionLabel(dec.action) }}
                  </span>
                </td>
                <td class="mono small">{{ decisionTargetText(dec.targetKind, dec.targetKey) }}</td>
                <td class="mono small">{{ dec.sourceSnapshotId ? dec.sourceSnapshotId.slice(0, 8) : '裁定者独立输入' }}</td>
                <td class="small">{{ dec.reason }}</td>
                <td>
                  <span v-if="revokedIds.has(dec.id)" class="chip chip-wait">已被撤销</span>
                  <span v-else-if="dec.action === 'REVOKE'" class="chip chip-bad">撤销记录</span>
                  <span v-else class="chip chip-ok">当前有效</span>
                </td>
              </tr>
            </tbody>
          </table>
        </div>
      </details>
    </section>

    <div class="row mt">
      <router-link class="btn btn-ghost sm" :to="`/tasks/${taskId}/result`">查看成果与导出</router-link>
      <router-link class="btn btn-ghost sm" to="/tasks">返回任务列表</router-link>
    </div>
  </template>
</template>
