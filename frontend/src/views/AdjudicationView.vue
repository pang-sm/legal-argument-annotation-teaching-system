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

const reasonInput = ref('')
const selectedProposals = ref<string[]>([])
const selectedDefinition = ref('')
const metricRecord = ref<MetricView | null>(null)
const unifiedSpans = ref<{ startCp: number; endCp: number }[]>([])
const metricEvidence = ref('两名标注员独立切割边界比对')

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

const submittedProposals = computed(() => proposals.value.filter((proposal) => proposal.state === 'SUBMITTED'))

const confirmedDefinitions = computed(() => definitions.value.filter((definition) => definition.state === 'CONFIRMED'))

const metricValue = computed(() => (metricRecord.value?.value ? Number(metricRecord.value.value) : null))

const metricPasses = computed(() => metricValue.value !== null && metricValue.value > 0.8)

const currentElement = (segmentId: string) =>
  draft.value?.elements.find((element) => element.segmentId === segmentId) ?? null

const elementDecisionId = (segmentId: string) => draft.value?.elementSources?.[segmentId] ?? null

const labelOptions = computed(() => (ruleSet.value?.labels ?? []).map((label) => label.code))

const unresolved = computed(() => reviews.value.filter((issue) => issue.state === 'PENDING').length)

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
    await api.post(`/tasks/${taskId}/unified-segmentations`, {
      proposalIds: selectedProposals.value,
      spans: unifiedSpans.value,
      metricId: metricRecord.value?.id ?? crypto.randomUUID(),
      reason: reasonInput.value || '按一致切割、不一致择一、遗漏补充、错误纠正四项原则确定',
      operationId: crypto.randomUUID()
    })
    toastOk('统一切割已确认，标注员可以开始标注')
    await loadAll()
    tab.value = 'element'
  } catch (e) {
    toastError(errorMessage(e))
  } finally {
    busy.value = false
  }
}

async function reloadDraft() {
  draft.value = await api.get<AdjudicationDraft>(`/tasks/${taskId}/adjudication-draft`)
  reviews.value = await api.get<ReviewIssue[]>(`/tasks/${taskId}/review-issues`)
}

async function decide(body: Record<string, unknown>, success: string) {
  if (!draft.value) return
  busy.value = true
  try {
    await api.post(`/tasks/${taskId}/decisions`, { ...body, expectedRevision: draft.value.revision })
    await reloadDraft()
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
    '已重标要素类型'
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
    await reloadDraft()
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
      reason: reasonInput.value || '已核对节点、符号、连线与表达式一致性'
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
  <div v-if="loading" class="empty">加载中…</div>
  <div v-else-if="error" class="alert alert-error">{{ error }}</div>
  <template v-else-if="task">
    <div class="card" style="margin-bottom: 12px">
      <div class="row" style="margin-bottom: 10px">
        <div class="wb-title">
          <b>{{ taskKindLabel(task.kind) }}</b>
          <span>{{ task.name }}</span>
          <em>
            指南 {{ task.guideVersionCode }} · 修订号 {{ task.revision }} ·
            裁定草稿 {{ draft?.revision ?? 0 }} · 未决复核 {{ unresolved }}
          </em>
        </div>
        <span class="spacer"></span>
        <span v-if="task.activeSegId" class="pill pill-ok">统一切割已确认</span>
        <span v-else class="pill pill-demo">尚未统一切割</span>
        <button class="btn btn-ghost sm" @click="loadAll">刷新</button>
      </div>
      <div class="tabs" style="margin: 0">
        <button class="tab" :class="{ on: tab === 'segment' }" @click="tab = 'segment'">统一切割</button>
        <button class="tab" :class="{ on: tab === 'element' }" :disabled="!task.unifiedConfirmed" @click="tab = 'element'">要素裁定</button>
        <button class="tab" :class="{ on: tab === 'relation' }" :disabled="!task.unifiedConfirmed" @click="tab = 'relation'">关系裁定</button>
        <button class="tab" :class="{ on: tab === 'graph' }" :disabled="!task.unifiedConfirmed" @click="tab = 'graph'">图示与最终确认</button>
        <button class="tab" :class="{ on: tab === 'review' }" @click="tab = 'review'">专家复核</button>
      </div>
    </div>

    <div class="row" style="margin-bottom: 12px">
      <input
        v-model="reasonInput"
        class="fld"
        style="flex: 1; margin: 0"
        placeholder="裁定理由（写入每条决定；留空时使用默认说明）"
      />
    </div>

    <!-- 统一切割 -->
    <template v-if="tab === 'segment'">
      <div class="grid-2">
        <div class="card">
          <div class="card-head">
            <h2>独立切割提案</h2>
            <span class="spacer"></span>
            <span class="note">只有已提交提案可作为统一依据</span>
          </div>
          <div class="card-body">
            <div v-if="proposals.length === 0" class="empty">尚无标注员提交切割提案。</div>
            <table v-else class="tbl">
              <thead><tr><th>标注员</th><th>状态</th><th>片段数</th><th>选择</th></tr></thead>
              <tbody>
                <tr v-for="proposal in proposals" :key="proposal.segVersionId">
                  <td>{{ proposal.ownerName }}</td>
                  <td>
                    <span :class="proposal.state === 'SUBMITTED' ? 'chip chip-ok' : 'chip chip-wait'">
                      {{ proposal.state }}
                    </span>
                  </td>
                  <td>{{ proposal.segmentCount }}</td>
                  <td>
                    <button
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
            <div v-if="submittedProposals.length" class="row mt">
              <button class="btn-mini" @click="seedSpansFromProposal(submittedProposals[0])">
                以第一份提案作为统一草案
              </button>
              <span class="note">一致性口径：边界点集合 Jaccard 系数</span>
            </div>
          </div>
        </div>

        <div class="card">
          <div class="card-head"><h2>一致性指标</h2></div>
          <div class="card-body">
            <div v-if="definitions.length === 0" class="alert alert-warn">
              尚无指标口径。请管理员先在「一致性口径」中登记并确认计算口径（TBD-01）。
            </div>
            <label class="fld">
              指标口径
              <select v-model="selectedDefinition">
                <option value="">请选择</option>
                <option v-for="definition in definitions" :key="definition.id" :value="definition.id">
                  {{ definition.versionCode }}（{{ definition.state }}）
                </option>
              </select>
            </label>
            <label class="fld">
              比对依据
              <input v-model="metricEvidence" />
            </label>
            <div class="row">
              <button class="btn btn-ghost sm" :disabled="busy || !selectedDefinition || selectedProposals.length < 2" @click="recordMetric">
                登记一致性结果
              </button>
              <span v-if="metricRecord" class="pill" :class="metricPasses ? 'pill-ok' : 'pill-demo'">
                {{ metricRecord.value }}
              </span>
            </div>
            <div v-if="metricRecord" class="mt small">
              <p>口径：{{ metricRecord.definitionCode }}</p>
              <p v-if="metricRecord.numerator">
                分子 {{ metricRecord.numerator }} / 分母 {{ metricRecord.denominator }}
              </p>
              <p :class="metricPasses ? 'ok-text' : 'muted'">
                门槛：严格大于 0.80（正好 0.80 不通过）
              </p>
            </div>
            <p class="note mt">
              未确认口径、未绑定本次提案或一致性未超过 80% 时，正式任务不能确认统一切割。
            </p>
          </div>
        </div>
      </div>

      <div class="card">
        <div class="card-head">
          <h2>统一版本草案</h2>
          <span class="spacer"></span>
          <span class="note">共 {{ unifiedSpans.length }} 个片段</span>
        </div>
        <div class="card-body">
          <div v-if="unifiedSpans.length === 0" class="empty">先选择提案生成草案，再逐段调整边界。</div>
          <div v-else class="seg-list" style="max-height: 360px">
            <div v-for="(span, index) in unifiedSpans" :key="index" class="seg-item">
              <div class="si-head">
                <b>P{{ index + 1 }}</b>
                <span class="len">{{ span.startCp }}–{{ span.endCp }}（{{ span.endCp - span.startCp }} 码点）</span>
              </div>
              <div class="row tight">
                <button class="btn-mini" :disabled="index === 0" @click="mergeUnified(index - 1)">与上一段合并</button>
                <button class="btn-mini" :disabled="index === unifiedSpans.length - 1" @click="mergeUnified(index)">与下一段合并</button>
                <button class="btn-mini" @click="splitUnified(index)">对半拆分</button>
              </div>
            </div>
          </div>

          <div class="row mt">
            <button class="btn btn-primary" :disabled="busy || unifiedSpans.length === 0" @click="confirmUnified">
              确认统一切割
            </button>
            <span class="note">
              {{ task.kind === 'FORMAL' ? '正式任务需要已登记且超过 80% 的一致性指标' : 'DEMO 示范不适用一致率门槛' }}
            </span>
          </div>
        </div>
      </div>
    </template>

    <!-- 要素裁定 -->
    <template v-else-if="tab === 'element'">
      <div class="card">
        <div class="card-head">
          <h2>真实提交对照</h2>
          <span class="spacer"></span>
          <span class="note">
            {{ comparison?.submissions.length ?? 0 }} 份提交 ·
            差异 {{ comparison?.differences?.[0]?.report.totalDifferences ?? 0 }} 项
          </span>
        </div>
        <div class="card-body">
          <div v-if="!draft?.submissions.length" class="empty">尚无真实提交。未提交成员不生成对照列。</div>
          <div v-else class="adj-columns">
            <div v-for="submission in draft.submissions" :key="submission.snapshotId" class="adj-card">
              <h4>
                {{ submission.ownerName }}
                <span v-if="submission.valid" class="pill pill-ok">有效</span>
                <span v-else class="pill pill-off">历史失效</span>
              </h4>
              <div class="snap">{{ submission.snapshotId.slice(0, 8) }} · {{ formatDate(submission.submittedAt) }}</div>
              <div v-for="segment in segments" :key="segment.segmentId" class="adj-line">
                <b>P{{ segment.ordinal }}</b>
                <LabelBadge :code="submission.labels[segment.segmentId]" />
              </div>
            </div>
          </div>

          <div v-if="comparison?.differences?.length" class="mt">
            <h4>差异识别（半自动定位，不构成裁定结论）</h4>
            <div v-for="(diff, index) in comparison.differences[0].report.elementDiffs" :key="index" class="diff-row">
              <b>{{ segmentLabel(diff.segmentId) }}</b>
              <span v-if="diff.kind === 'DIFFERENT'">第一份为 {{ diff.labelA }}，第二份为 {{ diff.labelB }}</span>
              <span v-else-if="diff.kind === 'ONLY_A'">仅第一份标注为 {{ diff.labelA }}</span>
              <span v-else>仅第二份标注为 {{ diff.labelB }}</span>
            </div>
            <p class="note">同切割内按片段 ID 全连接；不同切割只能比较边界，不能把相似 P 序号当成同一命题。</p>
          </div>
        </div>
      </div>

      <div class="card">
        <div class="card-head">
          <h2>逐片段裁定</h2>
          <span class="spacer"></span>
          <span class="note">采纳写入真实来源；重标明确标记为裁定者输入</span>
        </div>
        <div class="card-body">
          <table class="tbl">
            <thead>
              <tr>
                <th style="width: 52px">片段</th>
                <th>原文</th>
                <th style="width: 90px">第一份</th>
                <th style="width: 90px">第二份</th>
                <th style="width: 90px">当前决定</th>
                <th style="width: 260px">操作</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="segment in segments" :key="segment.segmentId">
                <td><b style="color: var(--accent)">P{{ segment.ordinal }}</b></td>
                <td class="small">{{ segment.quote }}</td>
                <td><LabelBadge :code="labelOf(segment.segmentId, draft!.submissions[0]?.snapshotId ?? '')" /></td>
                <td><LabelBadge :code="labelOf(segment.segmentId, draft!.submissions[1]?.snapshotId ?? '')" /></td>
                <td><LabelBadge :code="currentElement(segment.segmentId)?.labelCode" /></td>
                <td>
                  <div class="row tight">
                    <button
                      v-if="draft!.submissions[0]"
                      class="btn-mini"
                      :disabled="busy || !labelOf(segment.segmentId, draft!.submissions[0].snapshotId)"
                      @click="adoptElement(draft!.submissions[0].snapshotId, segment.segmentId)"
                    >
                      采纳①
                    </button>
                    <button
                      v-if="draft!.submissions[1]"
                      class="btn-mini"
                      :disabled="busy || !labelOf(segment.segmentId, draft!.submissions[1].snapshotId)"
                      @click="adoptElement(draft!.submissions[1].snapshotId, segment.segmentId)"
                    >
                      采纳②
                    </button>
                    <select
                      class="btn-mini"
                      style="max-width: 92px"
                      :value="''"
                      :disabled="busy"
                      @change="relabelElement(segment.segmentId, ($event.target as HTMLSelectElement).value); ($event.target as HTMLSelectElement).value = ''"
                    >
                      <option value="">重标…</option>
                      <option v-for="code in labelOptions" :key="code" :value="code">{{ code }}</option>
                    </select>
                    <button
                      v-if="elementDecisionId(segment.segmentId)"
                      class="btn-mini"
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
          <p class="note mt">
            原独立提交不会被覆盖；任何裁定都保留决定人、时间、理由与来源快照。撤销追加新决定，不删除历史。
          </p>
        </div>
      </div>
    </template>

    <!-- 关系裁定 -->
    <template v-else-if="tab === 'relation'">
      <div class="card">
        <div class="card-head"><h2>各份提交的顶层关系</h2></div>
        <div class="card-body">
          <div v-if="!draft?.submissions.length" class="empty">尚无真实提交。</div>
          <div v-else class="adj-columns">
            <div v-for="submission in draft.submissions" :key="submission.snapshotId" class="adj-card">
              <h4>{{ submission.ownerName }}</h4>
              <div v-if="submission.expressions.length === 0" class="note">该提交没有关系结构（可合法为空）。</div>
              <div v-for="(expression, index) in submission.expressions" :key="index" class="adj-line" style="align-items: flex-start">
                <div style="flex: 1"><code style="color: var(--ink)">{{ expression }}</code></div>
                <button class="btn-mini" :disabled="busy" @click="adoptRelation(submission.snapshotId, submission.rootNodeIds[index])">
                  采纳
                </button>
              </div>
            </div>
          </div>
        </div>
      </div>

      <div class="card">
        <div class="card-head">
          <h2>已采纳关系</h2>
          <span class="spacer"></span>
          <span class="note">采纳整棵关系子树，嵌套结构完整保留</span>
        </div>
        <div class="card-body">
          <div v-if="effectiveRelationDecisions.length === 0" class="empty">尚未采纳任何关系。</div>
          <table v-else class="tbl">
            <thead><tr><th>目标结构</th><th>动作</th><th>来源快照</th><th>理由</th><th style="width: 70px">操作</th></tr></thead>
            <tbody>
              <tr v-for="decision in effectiveRelationDecisions" :key="decision.id">
                <td class="mono small">{{ decision.targetKey }}</td>
                <td>{{ decision.action }}</td>
                <td class="mono small">{{ decision.sourceSnapshotId?.slice(0, 8) }}</td>
                <td class="small">{{ decision.reason }}</td>
                <td><button class="btn-mini" :disabled="busy" @click="revoke(decision.id)">撤销</button></td>
              </tr>
            </tbody>
          </table>

          <div class="mt">
            <h4>最终草稿中的关系</h4>
            <div class="expr-panel">
              <code v-for="(expression, index) in draft?.expressions" :key="index">{{ expression }}</code>
              <div v-if="!draft?.expressions?.length" class="note">当前草稿没有根关系。</div>
            </div>
          </div>
        </div>
      </div>
    </template>

    <!-- 图示与最终确认 -->
    <template v-else-if="tab === 'graph'">
      <div class="grid-2">
        <div class="card">
          <div class="card-head"><h2>最终论证图</h2></div>
          <div class="card-body">
            <GraphCanvas :graph="draft?.graph" />
            <div class="legend">
              <span><b>S</b>实心圆 ●</span>
              <span><b>A</b>空心圆 ○</span>
              <span><b>J/M</b>带“+”圆 ⊕</span>
              <span><b>I</b>矩形内 “/”</span>
            </div>
          </div>
        </div>
        <div class="card">
          <div class="card-head">
            <h2>最终确认</h2>
            <span class="spacer"></span>
            <span :class="draft?.graphConfirmed ? 'pill pill-ok' : 'pill pill-off'">
              {{ draft?.graphConfirmed ? '图示已复核' : '图示未复核' }}
            </span>
          </div>
          <div class="card-body">
            <div v-if="draft?.warnings?.length">
              <div v-for="(warning, index) in draft.warnings" :key="index" class="alert alert-warn">
                <b>{{ warning.code }}<template v-if="warning.guideSection"> · {{ warning.guideSection }}</template></b>
                {{ warning.message }}
              </div>
            </div>
            <div v-else class="alert alert-ok">最终结构校验通过。</div>

            <h4>形式化表达式</h4>
            <div class="expr-panel">
              <code v-for="(expression, index) in draft?.expressions" :key="index">{{ expression }}</code>
              <div v-if="!draft?.expressions?.length" class="note">没有根关系。</div>
            </div>

            <div class="row mt">
              <button class="btn btn-ghost" :disabled="busy" @click="confirmGraph">确认已复核图示</button>
              <button class="btn btn-primary" :disabled="busy || !draft?.graphConfirmed" @click="finalize">
                最终确认并生成结果
              </button>
            </div>
            <p class="note mt">
              最终确认前必须复核图示、处理完全部待复核事项，并满足正式任务的双人真实提交条件。
              已存在的最终结果在新裁定发生后自动退出当前有效状态，但仍保留正文与来源。
            </p>

            <div v-if="task.currentFinalId" class="alert alert-info mt">
              当前最终结果：<code>{{ task.currentFinalId }}</code>
              <router-link :to="`/tasks/${taskId}/result`" style="margin-left: 8px">查看与导出</router-link>
            </div>
          </div>
        </div>
      </div>
    </template>

    <!-- 专家复核 -->
    <template v-else>
      <div class="card">
        <div class="card-head"><h2>提请专家复核</h2></div>
        <div class="card-body">
          <label class="fld">
            争议对象（可选片段）
            <select v-model="reviewTarget">
              <option value="">整体结构 / 其他</option>
              <option v-for="segment in segments" :key="segment.segmentId" :value="segment.segmentId">
                P{{ segment.ordinal }} · {{ segmentQuote(segment.segmentId).slice(0, 24) }}
              </option>
            </select>
          </label>
          <label class="fld">
            待复核问题
            <textarea v-model="reviewQuestion" rows="2" placeholder="例如：该片段是否应标为争议焦点 IS？"></textarea>
          </label>
          <button class="btn btn-primary sm" :disabled="busy" @click="createReview">登记待复核事项</button>
          <p class="note mt">未经真实专家确认不得伪造意见；待复核事项存在时不能完成最终确认。</p>
        </div>
      </div>

      <div class="card">
        <div class="card-head"><h2>复核事项</h2></div>
        <div class="card-body">
          <div v-if="reviews.length === 0" class="empty">暂无复核事项。</div>
          <div v-for="issue in reviews" :key="issue.id" class="card" style="background: var(--surface-2)">
            <div class="row">
              <span :class="issue.state === 'PENDING' ? 'chip chip-half' : 'chip chip-ok'">{{ issue.state }}</span>
              <b>{{ issue.question }}</b>
              <span class="spacer"></span>
              <span class="note">{{ formatDate(issue.createdAt) }}</span>
            </div>
            <div v-if="issue.opinion" class="mt-sm small">
              <p><b>意见：</b>{{ issue.opinion }}</p>
              <p><b>确认人说明：</b>{{ issue.confirmedPerson }}</p>
              <p><b>依据：</b>{{ issue.evidence }}</p>
            </div>
            <div v-else class="mt">
              <div class="form-grid">
                <label class="fld">复核意见<input v-model="opinionOf(issue.id).opinion" /></label>
                <label class="fld">确认人说明<input v-model="opinionOf(issue.id).person" /></label>
              </div>
              <label class="fld">依据<input v-model="opinionOf(issue.id).evidence" placeholder="线下确认时间、文件或会议记录" /></label>
              <button class="btn btn-ok sm" :disabled="busy" @click="resolveReview(issue.id)">登记复核意见</button>
            </div>
          </div>
        </div>
      </div>
    </template>
  </template>
</template>
