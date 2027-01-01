<script setup lang="ts">
import { usePageRevalidation, versionChanged } from '@/composables/usePageRevalidation'
import { reportReadError } from '@/utils/writeFeedback'
import { computed, onMounted, ref } from 'vue'
import { useRoute } from 'vue-router'
import { isWriteUncertain } from '@/utils/writeOutcome'
import { api, errorMessage } from '@/api/client'
import { session } from '@/stores/session'
import type { ExportResult, GraphView, ResultBundle, TaskView } from '@/api/types'
import GraphCanvas from '@/components/GraphCanvas.vue'
import LabelBadge from '@/components/LabelBadge.vue'
import PageHeader from '@/components/PageHeader.vue'
import LoadError from '@/components/LoadError.vue'
import TaskWorkflowProgress from '@/components/TaskWorkflowProgress.vue'
import { toastError, toastOk, toastWarn } from '@/stores/toast'
import { documentTypeLabel, exportErrorCodeLabel, validationIssueCodeLabel } from '@/utils/presentation'
import { formatDate, taskKindLabel } from '@/utils/task'

interface SnapshotSummary {
  snapshotId: string
  ownerId?: string | null
  ownerName: string
  sourceKind: string
  submittedAt: string
  contentHash: string
  valid: boolean
}

interface ExportRecordView {
  id: string
  format: string
  state: string
  snapshotId: string
  fileId?: string | null
  contentHash?: string | null
  requestedBy?: string | null
  errorCode?: string | null
  createdAt: string
}

const route = useRoute()
const taskId = String(route.params.id)
const requestedSnapshot = typeof route.query?.snapshot === 'string' ? route.query.snapshot : ''

const task = ref<TaskView | null>(null)
const snapshots = ref<SnapshotSummary[]>([])
const selected = ref<string>('')
const bundle = ref<ResultBundle | null>(null)
const exports = ref<ExportRecordView[]>([])
const exportsError = ref('')
const exportsLoading = ref(false)
const exportPage = ref(1)
const exportTotal = ref(0)
let pendingExport: { snapshotId: string; format: string; key: string } | undefined
let pendingWithdrawal: { fingerprint: string; key: string } | undefined
const loading = ref(true)
const { busy, blocked } = usePageRevalidation(loading, checkPage)
const error = ref('')
const resultLoading = ref(false)
let resultRequest = 0
const resultError = ref('')
const activeSegmentId = ref<string | null>(null)
const highlightRelation = ref<string | null>(null)

const withdrawalDrafts = ref(new Map<string, { text: string; revision: number | undefined }>())
const withdrawalReason = computed({
  get: () => withdrawalDrafts.value.get(selected.value)?.text ?? '',
  set: (text: string) => {
    if (!text.trim()) withdrawalDrafts.value.delete(selected.value)
    else withdrawalDrafts.value.set(selected.value, {
      text, revision: withdrawalDrafts.value.get(selected.value)?.revision ?? task.value?.revision
    })
  }
})
const withdrawalStale = computed(() => withdrawalReason.value !== '' &&
  withdrawalDrafts.value.get(selected.value)?.revision !== task.value?.revision)

const selectedSnapshot = computed(() => snapshots.value.find((s) => s.snapshotId === selected.value) ?? null)
const result = computed<Record<string, any> | null>(() => (bundle.value?.result as Record<string, any>) ?? null)

const segments = computed<any[]>(() => result.value?.segmentation?.segments ?? [])
const elements = computed<any[]>(() => result.value?.elements ?? [])
const relationNodes = computed<any[]>(() => result.value?.relationNodes ?? [])
const expressions = computed<string[]>(() => result.value?.expressions ?? [])
const graph = computed<GraphView | null>(() => bundle.value?.graph ?? null)
const currentFinal = computed(() => Boolean(bundle.value?.valid && selected.value === task.value?.currentFinalId
  && (result.value?.provenance?.sourceKind ?? selectedSnapshot.value?.sourceKind) === 'FINAL'))
const exportStatus = computed(() => {
  if (!bundle.value?.valid) return '历史失效 · 禁止导出'
  if (blocked.value) return '状态待核实 · 暂停导出'
  if (currentFinal.value) return '当前有效最终成果 · 允许导出'
  if (selected.value === task.value?.publishedDemoId) return '已发布示范 · 允许导出'
  return '有效个人提交 · 允许导出'
})
const canExportSvg = computed(() => Boolean(bundle.value?.valid && graph.value?.nodes.length))
const sourceLabel = (kind?: string) => kind === 'DEMO' ? '教学示范' : kind === 'FINAL' ? '最终版' : '个人版'

const metadataLabels: Record<string, string> = {
  caseNo: '案号', courtName: '法院', courtLevel: '法院层级', trialLevel: '审级',
  judgmentDate: '裁判日期', caseNature: '案件性质', causeOfAction: '案由', resultType: '裁判结果',
  caseName: '案例名称', publicationDate: '发布日期', caseType: '案件类型', relatedArticles: '相关法条',
  keyPoints: '裁判要点', repositoryNo: '入库编号', holdingSummary: '裁判要旨'
}
const caseFields = computed(() => Object.entries(result.value?.document?.caseMetadata ?? {})
  .filter(([, value]) => value != null && value !== '')
  .map(([key, value]) => ({ label: metadataLabels[key] ?? key, value })))
const validityReasons: Record<string, string> = {
  ADJUDICATION_CHANGED: '人工裁定已更新', SEGMENTATION_REPLACED: '统一切割已更换', FINAL_REPLACED: '后续最终版已确认',
  DEMO_REPLACED: '后续示范稿已更新替代', COMPARISON_ROUND_REPLACED: '比较轮已更换', COMPARISON_SOURCE_INVALID: '冻结来源已失效',
  SOURCE_WITHDRAWN: '标注员已撤回该次提交', SOURCE_INVALIDATED: '裁定者已判定该来源失效'
}
const decisionActions: Record<string, string> = {
  ADOPT: '采纳', RELABEL: '重新标注', EXCLUDE: '明确不采纳', KEEP_CURRENT: '保留当前结构', REVOKE: '撤销', CONFIRM_GRAPH: '确认图示'
}

const labelBySegment = computed(() => {
  const map = new Map<string, string>()
  for (const element of elements.value) map.set(element.segmentId, element.labelCode)
  return map
})

const ordinalBySegment = computed(() => {
  const map = new Map<string, number>()
  for (const segment of segments.value) map.set(segment.segmentId, segment.ordinal)
  return map
})

const activeSegmentObj = computed(() =>
  activeSegmentId.value ? segments.value.find((s) => s.segmentId === activeSegmentId.value) ?? null : null
)

function jumpToSegmentRow(segmentId: string) {
  activeSegmentId.value = segmentId
  document.getElementById(`result-seg-row-${segmentId}`)?.scrollIntoView?.({ behavior: 'smooth', block: 'center' })
}

function exprOf(node: any, depth = 0): string {
  if (!node || depth > 30) return '…'
  const parts = (node.args ?? []).map((arg: any) => {
    if (arg.segmentId) {
      const ordinal = ordinalBySegment.value.get(arg.segmentId)
      return ordinal ? `P${ordinal}` : '?'
    }
    const child = relationNodes.value.find((n) => n.id === arg.relationId)
    return child ? exprOf(child, depth + 1) : '?'
  })
  return `${node.kind}(${parts.join(', ')})`
}

function loadAll() {
  return refreshPage()
}

async function refreshPage(saved = '') {
  loading.value = true
  error.value = ''
  try {
    task.value = await api.get<TaskView>(`/tasks/${taskId}`)
    snapshots.value = await api.get<SnapshotSummary[]>(`/tasks/${taskId}/snapshots`)
    const preferred =
      snapshots.value.find((s) => s.snapshotId === (task.value?.publishedDemoId ?? task.value?.currentFinalId) && s.valid) ??
      snapshots.value.find((s) => s.valid) ?? snapshots.value[0]
    const snapshotId = requestedSnapshot || preferred?.snapshotId
    if (snapshotId) {
      selected.value = snapshotId
      await loadResult(snapshotId)
    }
    await refreshExports()
  } catch (e) {
    error.value = reportReadError(e, saved)
  } finally {
    loading.value = false
  }
}

// 详情或导出检查晚于任务和归档读取，仅撤下该快照对应的有效状态。
function markInvalid(snapshotId: string) {
  const row = snapshots.value.find(snapshot => snapshot.snapshotId === snapshotId)
  if (row) row.valid = false
  if (selected.value === snapshotId && bundle.value?.valid) {
    bundle.value.valid = false
    activeSegmentId.value = null
    highlightRelation.value = null
  }
  if (task.value?.currentFinalId === snapshotId) {
    task.value.currentFinalId = null
    task.value.finalExists = false
  }
  if (task.value?.publishedDemoId === snapshotId) {
    task.value.publishedDemoId = null
    task.value.demoPreparedId = null
    task.value.finalExists = false
  }
}

async function loadResult(snapshotId: string) {
  const request = ++resultRequest
  bundle.value = null
  resultError.value = ''
  activeSegmentId.value = null
  highlightRelation.value = null
  resultLoading.value = true
  try {
    const data = await api.get<ResultBundle>(`/tasks/${taskId}/results/${snapshotId}`)
    if (request !== resultRequest) return
    bundle.value = data
    // 详情请求在途时，跨窗口核验可能已撤下该版本的导出资格。
    if (!data.valid || selectedSnapshot.value?.valid === false) markInvalid(snapshotId)
  } catch (e) {
    if (request !== resultRequest) return
    resultError.value = errorMessage(e)
    throw e
  } finally {
    if (request === resultRequest) resultLoading.value = false
  }
}

async function copyProvenance() {
  try {
    await navigator.clipboard.writeText(JSON.stringify({ snapshotId: selected.value, document: result.value?.document, documentRevision: result.value?.documentRevision,
      reasonScope: result.value?.reasonScope, guide: result.value?.guide, segVersionId: result.value?.segmentation?.segVersionId,
      provenance: result.value?.provenance, validity: result.value?.validity }, null, 2))
    toastOk('溯源信息已复制')
  } catch { toastError('复制失败，请从技术详情选择复制') }
}

async function choose(snapshotId: string) {
  selected.value = snapshotId
  try {
    await loadResult(snapshotId)
  } catch (e) {
    toastError(errorMessage(e))
  }
}

async function refreshExports(page = 1, saved = '') {
  exportsLoading.value = true
  try {
    const records = await api.get<{ items: ExportRecordView[]; page: number; total: number }>(
      `/tasks/${taskId}/exports?page=${page}`)
    exports.value = records.items
    exportPage.value = records.page
    exportTotal.value = records.total
    exportsError.value = ''
  } catch (e) {
    exportsError.value = saved ? saved + '，但记录刷新失败。' + errorMessage(e) : errorMessage(e)
    if (saved) toastWarn(exportsError.value)
    else toastError(exportsError.value)
  } finally {
    exportsLoading.value = false
  }
}

async function exportAs(format: 'JSON' | 'SVG') {
  if (!selected.value || !bundle.value?.valid || resultLoading.value || busy.value) return
  if (format === 'SVG' && !canExportSvg.value) return
  const snapshotId = selected.value
  busy.value = true
  try {
    if (!pendingExport || pendingExport.snapshotId !== selected.value || pendingExport.format !== format) {
      pendingExport = { snapshotId: selected.value, format, key: crypto.randomUUID() }
    }
    const res = await api.post<ExportResult>(`/tasks/${taskId}/exports`, {
      snapshotId: selected.value, format
    }, { idempotencyKey: pendingExport.key })
    pendingExport = undefined
    if (selected.value === snapshotId && bundle.value?.valid && !blocked.value) {
      window.open(`/api/v1/files/${res.fileId}/download`, '_blank')
    }
    await refreshExports(1, `${format} 已生成`)
    if (!exportsError.value) toastOk(`${format} 已生成`)
  } catch (e) {
    if ((e as { code?: string } | null)?.code === 'STALE_RESULT') markInvalid(snapshotId)
    if (isWriteUncertain(e)) toastWarn('导出结果待确认，请核对导出记录。' + errorMessage(e))
    else toastError(errorMessage(e))
    await refreshExports()
  } finally {
    busy.value = false
  }
}

async function withdrawOwnSnapshot() {
  const snapshotId = selected.value
  const revision = task.value?.revision
  const reason = withdrawalReason.value.trim()
  if (!snapshotId || revision == null || !reason || busy.value || withdrawalStale.value || !bundle.value?.valid) return
  if (!window.confirm('撤回作品会阻断依赖此来源的比较轮与最终成果。确认继续？')) return
  const fingerprint = JSON.stringify([snapshotId, revision, reason])
  if (pendingWithdrawal?.fingerprint !== fingerprint) {
    pendingWithdrawal = { fingerprint, key: crypto.randomUUID() }
  }
  busy.value = true
  try {
    await api.post(`/tasks/${taskId}/snapshots/${snapshotId}/withdrawal`, { reason },
      { ifMatch: revision, idempotencyKey: pendingWithdrawal.key })
    pendingWithdrawal = undefined
    if (withdrawalDrafts.value.get(snapshotId)?.text.trim() === reason) withdrawalDrafts.value.delete(snapshotId)
    bundle.value = null
    await refreshPage('已撤回独立提交')
    if (!error.value) toastOk('已撤回独立提交，历史快照仍可追溯')
  } catch (e) {
    if (isWriteUncertain(e)) {
      bundle.value = null
      error.value = '撤回结果待确认，请重新加载核对。' + errorMessage(e)
    } else toastError(errorMessage(e))
  } finally {
    busy.value = false
  }
}

async function copyJson() {
  if (!result.value || !bundle.value?.valid || busy.value) return
  try {
    await navigator.clipboard.writeText(JSON.stringify(result.value, null, 2))
    toastOk('结构化 JSON 已复制到剪贴板')
  } catch {
    toastWarn('浏览器不允许写入剪贴板')
  }
}

async function checkPage() {
  if (!task.value) return
  const path = `/tasks/${taskId}`
  const next = await api.get<TaskView>(path)
  const rows = await api.get<SnapshotSummary[]>(path + '/snapshots')
  return () => {
    task.value = next
    snapshots.value = rows
    if (selected.value && !selectedSnapshot.value) {
      // 已退出授权归档，不能继续展示或接收在途详情。
      resultRequest++
      resultLoading.value = false
      bundle.value = null
      activeSegmentId.value = null
      highlightRelation.value = null
      resultError.value = '当前快照已不可访问，请选择其他版本。'
    } else if (selectedSnapshot.value && !selectedSnapshot.value.valid) markInvalid(selected.value)
  }
}

onMounted(loadAll)
</script>

<template>
  <p v-if="blocked" class="alert alert-warn" role="alert">{{ blocked }}</p>
  <div v-if="loading" class="empty">加载成果与导出…</div>
  <LoadError v-else-if="error" :error="error" @retry="loadAll" />
  <template v-else-if="task">
    <PageHeader
      title="成果与导出"
      :subtitle="`${task.name} · ${taskKindLabel(task.kind)} · 指南 ${task.guideVersionCode}`"
      :breadcrumbs="[{ label: '首页', to: '/' }, { label: '我的任务', to: '/tasks' }, { label: '成果与导出' }]"
    >
      <template #actions>
        <router-link v-if="task.canAnnotate" class="btn btn-ghost sm" :to="`/tasks/${taskId}/workbench`">标注工作台</router-link>
        <router-link v-if="task.canAdjudicate" class="btn btn-ghost sm" :to="`/tasks/${taskId}/adjudication`">裁定工作台</router-link>
      </template>
    </PageHeader>

    <section class="card result-workflow-card">
      <TaskWorkflowProgress :task="task" compact :show-summary="true" :hide-action-link="true" />
    </section>

    <div class="grid-2">
      <section class="card">
        <div class="card-head">
          <h2>成果版本归档</h2>
          <span class="spacer"></span>
          <span class="note">共 {{ snapshots.length }} 个快照</span>
        </div>
        <div v-if="snapshots.length === 0" class="empty">尚无提交或最终结果。</div>
        <div v-else class="seg-list" style="max-height: 270px">
          <button type="button"
            v-for="snapshot in snapshots"
            :key="snapshot.snapshotId"
            class="seg-item"
            :class="{ on: selected === snapshot.snapshotId }"
            @click="choose(snapshot.snapshotId)"
          >
            <div class="si-head">
              <b>{{ sourceLabel(snapshot.sourceKind) }}</b>
              <span class="pill" :class="snapshot.valid ? 'pill-ok' : 'pill-err'">
                {{ snapshot.valid ? '有效' : '历史失效' }}
              </span>
              <span class="len">{{ formatDate(snapshot.submittedAt) }}</span>
            </div>
            <p>{{ snapshot.ownerName }}</p>
          </button>
        </div>
      </section>

      <section class="card">
        <div class="card-head">
          <h2>成果导出</h2>
          <span class="spacer"></span>
          <span v-if="bundle" :class="bundle.valid ? 'pill pill-ok' : 'pill pill-err'">
            {{ exportStatus }}
          </span>
        </div>
        <div class="row">
          <button type="button" class="btn btn-primary" :disabled="busy || !selected || !bundle?.valid" @click="exportAs('JSON')">
            导出 JSON
          </button>
          <button type="button" class="btn btn-ghost" :disabled="busy || !selected || !canExportSvg" @click="exportAs('SVG')">
            导出 SVG
          </button>
          <button type="button" class="btn btn-ghost" :disabled="busy || !result || !bundle?.valid" @click="copyJson">复制结构化 JSON</button>
        </div>
        <p class="note mt">
          支持 JSON 与 SVG 同源导出。无关系结构时无法生成 SVG。本版暂不支持 Excel 或 PNG。
        </p>

        <h4 class="mt">导出记录</h4>
        <LoadError :error="exportsError" stale :loading="exportsLoading" @retry="refreshExports(exportPage)" />
        <div v-if="exportTotal > 20" class="row" aria-label="导出记录分页">
          <button type="button" class="btn-mini" :disabled="exportsLoading || exportPage === 1"
            @click="refreshExports(exportPage - 1)">上一页</button>
          <span>第 {{ exportPage }} 页</span>
          <button type="button" class="btn-mini" :disabled="exportsLoading || exportPage * 20 >= exportTotal"
            @click="refreshExports(exportPage + 1)">下一页</button>
        </div>
        <div v-if="exportsLoading" class="note">刷新导出记录…</div>
        <div v-else-if="!exportsError && exports.length === 0" class="note">尚无导出记录。</div>
        <div v-else-if="exports.length" class="table-wrap">
          <table class="tbl">
            <thead><tr><th>格式</th><th>状态</th><th>快照</th><th>时间</th></tr></thead>
            <tbody>
              <tr v-for="record in exports" :key="record.id">
                <td><b>{{ record.format }}</b></td>
                <td>
                  <span :class="['SUCCESS', 'SUCCEEDED'].includes(record.state) ? 'chip chip-ok' : 'chip chip-bad'">
                    {{ ['SUCCESS', 'SUCCEEDED'].includes(record.state) ? '成功' : '失败' }}{{ record.errorCode ? ' · ' + exportErrorCodeLabel(record.errorCode) : '' }}
                  </span>
                  <details class="technical-details">
                    <summary>导出记录详情</summary>
                    <p>记录 <code>{{ record.id }}</code> · {{ ['SUCCESS', 'SUCCEEDED'].includes(record.state) ? '已生成' : '未生成' }}（<code>{{ record.errorCode ?? record.state }}</code>）</p>
                    <p v-if="record.requestedBy">导出人 <code>{{ record.requestedBy }}</code></p>
                    <p v-if="record.contentHash">文件摘要 <code>{{ record.contentHash }}</code></p>
                    <a v-if="record.fileId && ['SUCCESS', 'SUCCEEDED'].includes(record.state) && !blocked &&
                      snapshots.some(s => s.snapshotId === record.snapshotId && s.valid)"
                      :href="`/api/v1/files/${record.fileId}/download`">下载当时生成的文件</a>
                  </details>
                </td>
                <td><button type="button" class="btn-mini" @click="choose(record.snapshotId)">查阅快照</button></td>
                <td class="note">{{ formatDate(record.createdAt) }}</td>
              </tr>
            </tbody>
          </table>
        </div>
      </section>
    </div>

    <div v-if="resultLoading" class="empty">正在加载所选成果…</div>
    <LoadError v-else-if="resultError" :error="resultError" @retry="choose(selected)" />
    <template v-if="bundle && result">
      <div v-if="!bundle.valid" class="alert alert-warn" role="alert">
        <b>历史失效快照（只读）</b>
        {{ validityReasons[result.validity?.reasonCode] ?? result.validity?.reasonCode ?? '该版本已退出当前有效成果，未记录具体原因。' }}
        <button v-if="result.validity?.replacementSnapshotId" type="button" class="btn-mini"
          @click="choose(result.validity.replacementSnapshotId)">查阅替代版本</button>
      </div>

      <section class="card result-graph-showcase">
        <div class="card-head">
          <h2>论证图示</h2>
          <span class="spacer"></span>
          <span class="note">可拖动画布或缩放；点击命题节点查看完整原文，点击关系节点高亮子树</span>
        </div>
        <GraphCanvas
          :key="`${selected}-${bundle.valid}`"
          :graph="graph"
          :highlight="highlightRelation"
          :selected-segment-id="activeSegmentId"
          @select-segment="(id) => (activeSegmentId = id)"
          @select-relation="(ids) => (highlightRelation = ids[0] ?? null)"
        />
        <div class="legend">
          <span class="legend-item"><span class="legend-dot sym-S">●</span><b>S</b>支持</span>
          <span class="legend-item"><span class="legend-dot sym-A">○</span><b>A</b>反对</span>
          <span class="legend-item"><span class="legend-dot sym-J">+</span><b>J</b>组合</span>
          <span class="legend-item"><span class="legend-dot sym-M">+</span><b>M</b>匹配</span>
          <span class="legend-item"><span class="legend-dot sym-I">/</span><b>I</b>同一</span>
        </div>
        <div v-if="activeSegmentObj" class="info-box mt-sm result-selected-seg">
          <div class="row tight">
            <b class="mono" style="color: var(--accent)">所选命题 · P{{ activeSegmentObj.ordinal }}</b>
            <LabelBadge :code="labelBySegment.get(activeSegmentObj.segmentId)" />
            <span class="spacer"></span>
            <button type="button" class="btn-mini" @click="jumpToSegmentRow(activeSegmentObj.segmentId)">定位到明细表</button>
          </div>
          <p class="reading-evidence mt-sm">{{ activeSegmentObj.quote }}</p>
        </div>
      </section>

      <section class="card">
        <div class="card-head"><h2>结构化结果摘要</h2></div>
        <dl class="kv">
          <dt>文书类型</dt><dd>{{ documentTypeLabel(result.document?.documentType) }} · {{ result.document?.title }}</dd>
          <template v-for="field in caseFields" :key="field.label"><dt>{{ field.label }}</dt><dd>{{ field.value }}</dd></template>
          <dt v-if="result.documentRevision?.revisionNo">文书修订</dt><dd v-if="result.documentRevision?.revisionNo">第 {{ result.documentRevision.revisionNo }} 版</dd>
          <dt v-if="result.documentRevision?.redaction">脱敏记录</dt>
          <dd v-if="result.documentRevision?.redaction">
            {{ result.documentRevision.redaction.applied ? result.documentRevision.redaction.scope : '未登记脱敏处理' }}
            <p v-if="result.documentRevision.redaction.applied">{{ result.documentRevision.redaction.note }}</p>
          </dd>
          <dt>片段数</dt><dd>{{ segments.length }}</dd>
          <dt>要素数</dt><dd>{{ elements.length }}</dd>
          <dt>关系节点</dt><dd>{{ relationNodes.length }}</dd>
          <dt>指南版本</dt><dd>{{ result.guide?.versionCode }}</dd>
          <dt>来源</dt><dd>{{ sourceLabel(result.provenance?.sourceKind) }} · {{ selectedSnapshot?.ownerName }}</dd>
        </dl>

        <details class="ref-box technical-details mt">
          <summary>溯源与哈希校验信息</summary>
          <p v-if="result.validity?.basisId">失效依据：<code>{{ result.validity.basisId }}</code></p>
          <p>快照：<code>{{ selected }}</code></p>
          <p>文书修订：<code>{{ result.documentRevision?.revisionId }}</code></p>
          <p>范围版本：<code>{{ result.reasonScope?.scopeId }}</code></p>
          <p>切割版本：<code>{{ result.segmentation?.segVersionId }}</code></p>
          <p v-for="proposal in result.segmentation?.proposalSources" :key="proposal.proposalId">
            切割提案 <code>{{ proposal.proposalId }}</code> · 提交人 <code>{{ proposal.ownerId }}</code> · 修订 {{ proposal.revision }}
          </p>
          <p>指南版本：<code>{{ result.guide?.versionId }}</code></p>
          <p v-if="result.provenance?.comparisonRound">
            比较轮 v{{ result.provenance.comparisonRound.revision }} · {{ result.provenance.comparisonRound.sourceCount }} 份冻结来源
          </p>
          <p v-else-if="result.provenance?.sourceKind === 'FINAL' && result.provenance?.taskKind === 'FORMAL'" class="note">
            本版在比较轮启用前形成，来源以已留存的裁定记录为准。
          </p>
          <p v-if="result.provenance?.decisionIds?.length">本版采用的裁定决定：
            <code v-for="decisionId in result.provenance.decisionIds" :key="decisionId">{{ decisionId }} </code>
          </p>
          <p v-if="result.provenance?.finalizedBy">最终确认人：<code>{{ result.provenance.finalizedBy }}</code></p>
          <p>内容哈希：<code>{{ result.provenance?.contentHash }}</code></p>
          <p>理由范围：{{ result.reasonScope?.startCp }}–{{ result.reasonScope?.endCp }}（码点）</p>
          <button type="button" class="btn-mini" @click="copyProvenance">复制溯源信息</button>
        </details>
        <details v-if="bundle?.valid && result.provenance?.sourceKind === 'PERSONAL' &&
          result.provenance?.ownerId === session.user?.userId && task?.canAnnotate" class="ref-box technical-details mt">
          <summary>撤回本人独立提交</summary>
          <form @submit.prevent="withdrawOwnSnapshot">
            <label class="fld mt">撤回理由<textarea v-model="withdrawalReason" required rows="2"></textarea></label>
            <p v-if="withdrawalStale" class="alert alert-warn" role="alert">{{ versionChanged }}</p>
            <button class="btn btn-danger sm" type="submit" :disabled="busy || withdrawalStale || !withdrawalReason.trim()">确认撤回</button>
          </form>
        </details>
        <details v-if="result.provenance?.comparisonRound?.sources" class="ref-box technical-details mt">
          <summary>比较轮冻结来源（{{ result.provenance.comparisonRound.sourceCount }}）</summary>
          <p>轮次编号 <code>{{ result.provenance.comparisonRound.id }}</code></p>
          <div v-for="source in result.provenance.comparisonRound.sources" :key="source.snapshotId" class="mt">
            <p>快照 <code>{{ source.snapshotId }}</code></p>
            <p>作者 <code>{{ source.ownerId }}</code> · {{ formatDate(source.submittedAt) }}</p>
            <p>内容哈希 <code>{{ source.contentHash }}</code></p>
          </div>
        </details>
        <details v-if="result.provenance?.decisions" class="ref-box technical-details mt">
          <summary>人工裁定与独立提交来源（{{ result.provenance.decisions.length }}）</summary>
          <p v-if="result.provenance.historyCaptured === false" class="note">本版只留存已绑定决定，可追溯范围以现有记录为准。</p>
          <ol class="provenance-timeline mt-sm">
            <li v-for="decision in result.provenance.decisions" :key="decision.id" class="provenance-step">
              <div class="row tight">
                <span class="pill pill-formal">{{ decisionActions[decision.action] ?? decision.action }}</span>
                <span v-if="decision.appliedToFinal" class="pill pill-ok">已用于本版</span>
                <span class="spacer"></span>
                <span class="note">{{ formatDate(decision.createdAt) }}</span>
              </div>
              <p class="mt-sm">{{ decision.reason }}</p>
              <p class="note">决定 <code>{{ decision.id }}</code></p>
              <p v-if="decision.sourceSnapshotId" class="note">独立快照 <code>{{ decision.sourceSnapshotId }}</code> · 来源条目 <code>{{ decision.sourceItemId }}</code></p>
              <p v-if="decision.previousDecisionId" class="note">前序决定 <code>{{ decision.previousDecisionId }}</code></p>
            </li>
          </ol>
        </details>
        <details v-if="result.provenance && 'reviews' in result.provenance" class="ref-box technical-details mt">
          <summary>最终确认时的专家复核</summary>
          <p v-if="result.provenance.reviews == null">历史版本未留存复核绑定。</p>
          <p v-else-if="!result.provenance.reviews.length">本次确认时没有已登记的复核意见。</p>
          <div v-for="review in result.provenance.reviews ?? []" :key="review.id" class="mt">
            <b>{{ review.question }}</b><p>{{ review.opinion }}</p>
            <p>确认人 {{ review.confirmedPerson }} · {{ formatDate(review.resolvedAt) }}</p>
            <p>依据 {{ review.evidence }}</p>
          </div>
        </details>
        <h4 class="mt">形式化表达式</h4>
        <div class="expr-panel">
          <code v-for="(expression, index) in expressions" :key="index">{{ expression }}</code>
          <div v-if="expressions.length === 0" class="note">当前无根关系。</div>
        </div>

        <div v-if="bundle.warnings.length" class="mt">
          <div v-for="(warning, index) in bundle.warnings" :key="index" class="alert alert-warn">
            <b :title="warning.code">{{ validationIssueCodeLabel(warning.code) }}</b>{{ warning.message }}
          </div>
        </div>
      </section>

      <section class="card">
        <div class="card-head"><h2>片段与要素明细</h2></div>
        <div class="table-wrap">
          <table class="tbl">
            <thead>
              <tr><th style="width: 56px">序号</th><th>原文</th><th style="width: 110px">要素类型</th><th>命题表达</th></tr>
            </thead>
            <tbody>
              <tr
                v-for="segment in segments"
                :id="`result-seg-row-${segment.segmentId}`"
                :key="segment.segmentId"
                :class="{ 'row-diff': activeSegmentId === segment.segmentId }"
                tabindex="0"
                style="cursor: pointer"
                @keydown.enter="activeSegmentId = segment.segmentId"
                @keydown.space.prevent="activeSegmentId = segment.segmentId"
                @click="activeSegmentId = segment.segmentId"
              >
                <td><b class="mono" style="color: var(--accent)">P{{ segment.ordinal }}</b></td>
                <td class="reading-evidence">
                  <span>{{ segment.quote }}</span>
                  <details class="technical-details inline-pos"><summary>位置</summary>{{ segment.startCp }}–{{ segment.endCp }}（码点）</details>
                </td>
                <td><LabelBadge :code="labelBySegment.get(segment.segmentId)" /></td>
                <td class="small">{{ elements.find((e) => e.segmentId === segment.segmentId)?.propositionText ?? '—' }}</td>
              </tr>
            </tbody>
          </table>
        </div>
      </section>

      <section class="card">
        <div class="card-head"><h2>关系结构明细</h2></div>
        <div class="table-wrap">
          <table class="tbl">
            <thead><tr><th style="width: 60px">类型</th><th>表达式</th><th style="width: 90px">根关系</th></tr></thead>
            <tbody>
              <tr v-for="node in relationNodes" :key="node.id">
                <td><span class="rel-badge" :class="`rel-${node.kind}`">{{ node.kind }}</span></td>
                <td><code>{{ exprOf(node) }}</code></td>
                <td>{{ (result.roots ?? []).includes(node.id) ? '是' : '' }}</td>
              </tr>
              <tr v-if="relationNodes.length === 0">
                <td colspan="3" class="muted">当前无关系结构。</td>
              </tr>
            </tbody>
          </table>
        </div>
      </section>
    </template>

    <div class="row">
      <router-link v-if="task.canAnnotate" class="btn btn-ghost sm" :to="`/tasks/${taskId}/workbench`">返回标注工作台</router-link>
      <router-link v-if="task.canAdjudicate" class="btn btn-ghost sm" :to="`/tasks/${taskId}/adjudication`">返回裁定工作台</router-link>
      <router-link class="btn btn-ghost sm" to="/tasks">返回任务列表</router-link>
    </div>
  </template>
</template>

<style scoped>
.result-workflow-card {
  padding: 10px 16px;
  margin-bottom: 14px;
}
.result-selected-seg p {
  margin: 0;
}
.provenance-timeline {
  list-style: none;
  margin: 8px 0 0;
  padding: 0 0 0 12px;
  border-left: 2px solid var(--line);
  display: flex;
  flex-direction: column;
  gap: 10px;
}
.provenance-step {
  padding: 8px 12px;
  background: var(--surface);
  border: 1px solid var(--line);
  border-radius: var(--radius-xs);
}
.inline-pos {
  display: inline-block;
  margin-left: 10px;
  font-family: var(--font);
  vertical-align: baseline;
}
.inline-pos summary {
  display: inline;
  color: var(--ink-3);
}
</style>
