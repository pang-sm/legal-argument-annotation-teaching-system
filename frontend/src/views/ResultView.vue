<script setup lang="ts">
import { reportReadError } from '@/utils/writeFeedback'
import { computed, nextTick, onMounted, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { isWriteUncertain } from '@/utils/writeOutcome'
import { api, errorMessage } from '@/api/client'
import { session } from '@/stores/session'
import type { ExportResult, GraphView, ResultBundle, RuleSet, TaskView } from '@/api/types'
import GraphCanvas from '@/components/GraphCanvas.vue'
import { teachingLabelText } from '@/utils/teachingPresentation'
import HomeHero from '@/components/home/HomeHero.vue'
import { compareResults, indexResult } from '@/utils/resultComparison'
import LoadError from '@/components/LoadError.vue'
import TaskWorkflowProgress from '@/components/TaskWorkflowProgress.vue'
import { toastError, toastOk, toastWarn } from '@/stores/toast'
import { documentTypeLabel } from '@/utils/presentation'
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
const busy = ref(false)
const loading = ref(true)
const error = ref('')
const resultLoading = ref(false)
let resultRequest = 0
const resultError = ref('')
const activeSegmentId = ref<string | null>(null)
const highlightRelation = ref<string | null>(null)

const withdrawalReason = ref('')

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
  COMPARISON_ROUND_REPLACED: '比较轮已更换', COMPARISON_SOURCE_INVALID: '冻结来源已失效'
}
const decisionActions: Record<string, string> = {
  ADOPT: '采纳', RELABEL: '重新标注', EXCLUDE: '明确不采纳', KEEP_CURRENT: '保留当前结构', REVOKE: '撤销', CONFIRM_GRAPH: '确认图示'
}

const view = ref<'overview' | 'compare' | 'exports'>('overview')
const tabs = [
  { id: 'overview', title: '成果总览' },
  { id: 'compare', title: '版本对比' },
  { id: 'exports', title: '导出记录' }
] as const
const sourceDialog = ref<HTMLDialogElement>()
const exportDialog = ref<HTMLDialogElement>()
const relationsDialog = ref<HTMLDialogElement>()
const graphDialog = ref<HTMLDialogElement>()
const canvas = ref<InstanceType<typeof GraphCanvas>>()
const fileName = ref('')
const downloadError = ref('')
const index = computed(() => indexResult(result.value ?? {}))
const labels = ref<RuleSet['labels']>([])
watch(() => result.value?.guide?.versionId, async (id, _, onCleanup) => {
  labels.value = []
  if (!id) return
  let current = true
  onCleanup(() => { current = false })
  try {
    const guide = await api.get<RuleSet>(`/guides/${encodeURIComponent(id)}`)
    if (current) labels.value = guide.labels ?? []
  } catch {
    // Historical results remain readable by code when the guide is unavailable.
    if (current) toastWarn('暂时无法加载指南释义，保留原始标签编码。')
  }
})
const selectedRelation = computed(() => highlightRelation.value ? index.value.describe(highlightRelation.value) : null)
const evidence = computed(() => selectedRelation.value?.evidence ?? (activeSegmentId.value ? [activeSegmentId.value] : []))
const snapshotName = (s: SnapshotSummary) => [s.ownerName, sourceLabel(s.sourceKind), s.submittedAt && formatDate(s.submittedAt),
  !s.valid && '历史失效'].filter(Boolean).join(' · ')

function locateSegment(id: string | null, fromGraph = false) {
  highlightRelation.value = null
  activeSegmentId.value = id
  if (fromGraph) scrollEvidence()
  else void nextTick(() => canvas.value?.locateSelected?.())
}

function scrollEvidence() {
  const id = evidence.value[0]
  if (id) document.getElementById('result-segment-' + id)?.scrollIntoView?.({ block: 'nearest' })
}

function locateRelation(ids: string[]) {
  activeSegmentId.value = null
  highlightRelation.value = ids[0] ?? null
  scrollEvidence()
}

const peers = computed(() => snapshots.value.filter(s => s.snapshotId !== selected.value))
const peerId = ref('')
const peer = ref<ResultBundle | null>(null)
const compareError = ref('')
const comparing = ref(false)
const showAll = ref(false)
const diff = computed(() => peer.value && result.value ? compareResults(peer.value.result, result.value) : null)
let comparisonRequest = 0
async function loadPeer() {
  const request = ++comparisonRequest
  peer.value = null
  compareError.value = ''
  comparing.value = false
  if (view.value !== 'compare' || !bundle.value || !peers.value.length) return
  if (!peers.value.some(s => s.snapshotId === peerId.value)) {
    peerId.value = (peers.value.find(s => s.valid) ?? peers.value[0]).snapshotId
  }
  const id = peerId.value
  comparing.value = true
  try {
    const data = await api.get<ResultBundle>(`/tasks/${taskId}/results/${id}`)
    if (request !== comparisonRequest) return
    if (!data.valid) markInvalid(id)
    peer.value = data
  } catch (e) {
    if (request === comparisonRequest) compareError.value = errorMessage(e)
  } finally {
    if (request === comparisonRequest) comparing.value = false
  }
}
watch([view, bundle], loadPeer, { flush: 'sync' })

async function jumpTo(id: string, segment?: string, relation?: string) {
  view.value = 'overview'
  if (selected.value !== id) await choose(id)
  if (selected.value !== id || !bundle.value) return
  await nextTick()
  if (segment) locateSegment(segment)
  if (relation) locateRelation([relation])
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
    selected.value = snapshotId ?? ''
    bundle.value = null
    resultError.value = ''
    if (snapshotId) {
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
  if (selected.value === snapshotId && bundle.value) bundle.value.valid = false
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
    const data = await api.get<ResultBundle>(`/tasks/${taskId}/results/${encodeURIComponent(snapshotId)}`)
    if (request !== resultRequest) return
    bundle.value = data
    if (!data.valid) markInvalid(snapshotId)
    else if (selectedSnapshot.value) selectedSnapshot.value.valid = true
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
  if (busy.value) return
  if (sourceDialog.value?.open) sourceDialog.value.close()
  withdrawalReason.value = ''
  selected.value = snapshotId
  try {
    await loadResult(snapshotId)
  } catch (e) {
    toastError(errorMessage(e))
  }
}

let recordsRequest = 0
async function refreshExports(page = 1, saved = '') {
  const request = ++recordsRequest
  exportsLoading.value = true
  try {
    const records = await api.get<{ items: ExportRecordView[]; page: number; total: number }>(
      `/tasks/${taskId}/exports?page=${page}`)
    if (request !== recordsRequest) return
    exports.value = records.items
    exportPage.value = records.page
    exportTotal.value = records.total
    exportsError.value = ''
  } catch (e) {
    if (request !== recordsRequest) return
    exportsError.value = saved ? saved + '，但记录刷新失败。' + errorMessage(e) : errorMessage(e)
    if (saved) toastWarn(exportsError.value)
    else toastError(exportsError.value)
  } finally {
    if (request === recordsRequest) exportsLoading.value = false
  }
}

async function exportAs(format: 'JSON' | 'SVG') {
  downloadError.value = ''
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
    const url = `/api/v1/files/${res.fileId}/download`
    const name = fileName.value.trim()
    if (!name) window.open(url, '_blank', 'noopener')
    else {
      try {
        const response = await fetch(url, { credentials: 'same-origin' })
        if (!response.ok || response.redirected) throw new Error()
        const link = document.createElement('a')
        link.href = URL.createObjectURL(await response.blob())
        link.download = name.replace(/[\\/:*?"<>|]/g, '_').replace(/\.(json|svg)$/i, '') + '.' + format.toLowerCase()
        link.click()
        setTimeout(() => URL.revokeObjectURL(link.href), 30000)
      } catch {
        downloadError.value = '文件已生成，下载未完成。请到导出记录重新下载。'
      }
    }
    await refreshExports(1, `${format} 已生成`)
    if (!downloadError.value && exportDialog.value?.open) exportDialog.value.close()
    if (!exportsError.value && !downloadError.value) toastOk(`${format} 已生成`)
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
  if (!snapshotId || revision == null || !reason || busy.value) return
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
    if (withdrawalReason.value.trim() === reason) withdrawalReason.value = ''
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
  if (!result.value) return
  try {
    await navigator.clipboard.writeText(JSON.stringify(result.value, null, 2))
    toastOk('结构化 JSON 已复制到剪贴板')
  } catch {
    toastWarn('浏览器不允许写入剪贴板')
  }
}

onMounted(loadAll)
</script>

<template>
  <div v-if="loading" class="empty">加载成果与导出…</div>
  <LoadError v-else-if="error" :error="error" @retry="loadAll" />
  <div v-else-if="task" class="result-page">
    <HomeHero class="result-hero">
      <h1>成果<em>与导出</em></h1>
      <div class="case-name">{{ taskKindLabel(task.kind) }}　/　{{ task.name }}</div>
      <router-link class="guide-link" target="_blank" rel="noopener"
        :to="'/guide?version=' + (result?.guide?.versionId ?? task.guideVersionId)">
        标注指南　{{ result?.guide?.versionCode ?? task.guideVersionCode }} ↗
      </router-link>
    </HomeHero>
    <div class="result-body">
      <div class="result-bar">
        <nav aria-label="成果视图">
          <button v-for="(tab, i) in tabs" :key="tab.id" :aria-pressed="view === tab.id" @click="view = tab.id">
            <i>0{{ i + 1 }}</i>{{ tab.title }}
          </button>
        </nav>
        <div class="actions">
          <select :value="selected" :disabled="busy || !snapshots.length" aria-label="当前成果及导出版本"
            @change="choose(($event.target as HTMLSelectElement).value)">
            <option v-if="!selectedSnapshot" :value="selected">{{ selected ? '指定快照' : '暂无成果' }}</option>
            <option v-for="s in snapshots" :key="s.snapshotId" :value="s.snapshotId">{{ snapshotName(s) }}</option>
          </select>
          <button class="btn" @click="sourceDialog?.showModal()">溯源</button>
          <button class="btn primary" :disabled="busy || !bundle?.valid" @click="downloadError = ''; exportDialog?.showModal()">导出文件 ↓</button>
        </div>
      </div>

      <dialog ref="exportDialog" aria-label="导出文件">
        <form method="dialog"><button class="btn">关闭</button></form>
        <div class="card-head">
          <h2>成果导出</h2>
          <span class="spacer"></span>
          <span v-if="bundle" :class="bundle.valid ? 'pill pill-ok' : 'pill pill-err'">
            {{ exportStatus }}
          </span>
        </div>
        <p>{{ selectedSnapshot ? snapshotName(selectedSnapshot) : selected }}</p>
        <label class="fld">文件名（可选）
          <input v-model="fileName" :disabled="busy" maxlength="100" placeholder="使用服务器默认名称">
        </label>
        <p>导出所选版本的完整快照，不包含页面高亮。自定义文件名仅用于本次保存。</p>
        <div class="row">
          <button type="button" class="btn btn-primary" :disabled="busy || !selected || !bundle?.valid" @click="exportAs('JSON')">
            导出 JSON
          </button>
          <button type="button" class="btn btn-ghost" :disabled="busy || !selected || !canExportSvg" @click="exportAs('SVG')">
            导出 SVG
          </button>
          <button type="button" class="btn btn-ghost" :disabled="!result" @click="copyJson">复制结构化 JSON</button>
        </div>
        <p class="note mt">
          支持 JSON 与 SVG 同源导出。无关系结构时无法生成 SVG。本版暂不支持 Excel 或 PNG。
        </p>
        <p v-if="downloadError" role="alert">{{ downloadError }}</p>
      </dialog>

      <dialog ref="sourceDialog" aria-label="成果溯源">
        <form method="dialog"><button class="btn">关闭</button></form>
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
            :disabled="busy" @click="choose(snapshot.snapshotId)"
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
        <section v-if="result && bundle">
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
              <button class="btn btn-ghost sm" type="submit" :disabled="busy || !withdrawalReason.trim()">确认撤回</button>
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
        </section>
      </dialog>

      <LoadError :error="exportsError" stale :loading="exportsLoading" @retry="refreshExports(exportPage)" />
      <section v-show="view === 'exports'" class="paper records">
        <header><h2>导出记录</h2><button class="btn" :disabled="exportsLoading" @click="refreshExports(exportPage)">刷新记录</button></header>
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
                    {{ ['SUCCESS', 'SUCCEEDED'].includes(record.state) ? '成功' : '失败' }}{{ record.errorCode ? ' · ' + record.errorCode : '' }}
                  </span>
                  <details class="technical-details">
                    <summary>导出记录详情</summary>
                    <p>记录 <code>{{ record.id }}</code> · {{ record.state }}</p>
                    <p v-if="record.requestedBy">导出人 <code>{{ record.requestedBy }}</code></p>
                    <p v-if="record.contentHash">文件摘要 <code>{{ record.contentHash }}</code></p>
                    <a v-if="record.fileId && ['SUCCESS', 'SUCCEEDED'].includes(record.state)" :href="`/api/v1/files/${record.fileId}/download`">再次下载</a>
                  </details>
                </td>
                <td><button type="button" class="btn-mini" :disabled="busy" @click="jumpTo(record.snapshotId)">查阅快照</button></td>
                <td class="note">{{ formatDate(record.createdAt) }}</td>
              </tr>
            </tbody>
          </table>
        </div>
      </section>
      <template v-if="view !== 'exports'">
        <div v-if="resultLoading" class="empty">正在加载所选成果…</div>
        <LoadError v-else-if="resultError" :error="resultError" @retry="choose(selected)" />
        <section v-else-if="!bundle" class="paper no-results">
          <header><h2>成果总览</h2><span class="tag">暂无可见快照</span></header>
          <div>
            <svg width="80" height="74" viewBox="0 0 80 74" fill="none" stroke="currentColor" stroke-width="1.6" aria-hidden="true">
              <path d="M14 13h40v50H14zM24 13V5h41v46H54M22 25h24M22 33h19M22 41h14"/>
              <circle cx="51" cy="48" r="12" fill="white" stroke="#a86e38"/><path d="M60 57l11 11" stroke="#a86e38"/>
            </svg>
            <h3>尚无提交或最终结果。</h3>
            <p>可见版本取决于任务分工和提交状态。完成提交或裁定后，可在此查阅和导出成果。</p>
            <button class="btn" @click="loadAll">刷新成果</button>
          </div>
        </section>
        <template v-if="bundle && result">
          <div v-if="!bundle.valid" class="alert alert-warn" role="alert">
            <b>历史失效快照（只读）</b>
            {{ validityReasons[result.validity?.reasonCode] ?? result.validity?.reasonCode ?? '该版本已退出当前有效成果，未记录具体原因。' }}
            <button v-if="result.validity?.replacementSnapshotId" type="button" class="btn-mini"
              @click="choose(result.validity.replacementSnapshotId)">查阅替代版本</button>
          </div>
          <div v-if="bundle.warnings.length" class="mt">
            <div v-for="(warning, index) in bundle.warnings" :key="index" class="alert alert-warn">
              <b>{{ warning.code }}</b>{{ warning.message }}
            </div>
          </div>
          <div v-if="view === 'overview'" class="result-grid">
            <section class="paper">
              <header><h2>裁判理由</h2><span class="tag">{{ segments.length }} 个片段</span></header>
              <div class="reading">
                <button v-for="s in segments" :id="'result-segment-' + s.segmentId" :key="s.segmentId"
                  class="entry" :aria-pressed="evidence.includes(s.segmentId)" @click="locateSegment(s.segmentId)">
                  <span class="line"><i>§ {{ String(s.ordinal).padStart(2, '0') }}</i>
                    <span class="tag" :class="{ warm: index.elements.get(s.segmentId)?.labelCode === 'IS' }">
                      {{ teachingLabelText(index.elements.get(s.segmentId)?.labelCode, labels) }}
                    </span>
                  </span>
                  <span class="quote">{{ s.quote }}</span>
                  <small v-if="index.elements.get(s.segmentId)?.propositionText">命题　{{ index.elements.get(s.segmentId)?.propositionText }}</small>
                  <small v-if="activeSegmentId === s.segmentId">位置　{{ s.startCp }}–{{ s.endCp }} 码点</small>
                </button>
                <p v-if="!segments.length" class="empty">当前快照没有片段。</p>
              </div>
              <footer>选择片段定位图示<button class="btn" @click="relationsDialog?.showModal()">查看关系式</button></footer>
            </section>
            <section class="paper diagram">
              <header><h2>论证图示</h2><button class="btn" :disabled="!graph?.nodes.length" @click="graphDialog?.showModal()">放大查看</button></header>
              <div class="legend">
                <span class="legend-item"><span class="legend-dot sym-S">●</span><b>S</b>支持</span>
                <span class="legend-item"><span class="legend-dot sym-A">○</span><b>A</b>反对</span>
                <span class="legend-item"><span class="legend-dot sym-J">+</span><b>J</b>组合</span>
                <span class="legend-item"><span class="legend-dot sym-M">+</span><b>M</b>匹配</span>
                <span class="legend-item"><span class="legend-dot sym-I">/</span><b>I</b>同一</span>
              </div>
              <GraphCanvas ref="canvas" pannable :graph="graph" :highlight="highlightRelation" :selected-segment-id="activeSegmentId"
                @select-segment="locateSegment($event, true)" @select-relation="locateRelation" />
              <div class="evidence">
                <code v-if="selectedRelation">{{ selectedRelation.expression }}</code>
                <span v-if="!evidence.length">选择命题或关系，查看引用原文。</span>
                <div v-for="id in evidence" :key="id">§ {{ index.segments.get(id)?.ordinal }}　{{ index.segments.get(id)?.quote }}</div>
              </div>
            </section>
          </div>
          <dialog ref="graphDialog" class="zoom" aria-label="放大论证图">
            <form method="dialog"><button class="btn">关闭</button></form>
            <h2>论证图示</h2>
            <GraphCanvas pannable :graph="graph" :highlight="highlightRelation" :selected-segment-id="activeSegmentId"
              @select-segment="locateSegment($event, true)" @select-relation="locateRelation" />
            <div v-for="id in evidence" :key="id">§ {{ index.segments.get(id)?.ordinal }}　{{ index.segments.get(id)?.quote }}</div>
          </dialog>
          <dialog ref="relationsDialog" aria-label="关系式">
            <form method="dialog"><button class="btn">关闭</button></form>
            <h4 class="mt">形式化表达式</h4>
            <div class="expr-panel">
              <code v-for="(expression, index) in expressions" :key="index">{{ expression }}</code>
              <div v-if="expressions.length === 0" class="note">当前无根关系。</div>
            </div>
            <section class="card">
              <div class="card-head"><h2>关系结构明细</h2></div>
              <div class="table-wrap">
                <table class="tbl">
                  <thead><tr><th style="width: 60px">类型</th><th>表达式</th><th style="width: 90px">根关系</th></tr></thead>
                  <tbody>
                    <tr v-for="node in relationNodes" :key="node.id">
                      <td><span class="rel-badge" :class="`rel-${node.kind}`">{{ node.kind }}</span></td>
                      <td><button class="btn" @click="relationsDialog?.close(); locateRelation([node.id])">{{ index.describe(node.id).expression }}</button></td>
                      <td>{{ (result.roots ?? []).includes(node.id) ? '是' : '' }}</td>
                    </tr>
                    <tr v-if="relationNodes.length === 0">
                      <td colspan="3" class="muted">当前无关系结构。</td>
                    </tr>
                  </tbody>
                </table>
              </div>
            </section>
          </dialog>
          <template v-if="view === 'compare'">
            <div v-if="!peers.length" class="empty">暂无其他可查看的成果版本。</div>
            <div v-else class="result-grid">
              <section class="paper">
                <header>
                  <h2>要素差异</h2>
                  <span v-if="diff?.aligned" class="tag warm">{{ diff.rows.filter(row => row.changed).length }} 项</span>
                  <select v-model="peerId" aria-label="对照版本" @change="loadPeer">
                    <option v-for="s in peers" :key="s.snapshotId" :value="s.snapshotId">{{ snapshotName(s) }}</option>
                  </select>
                </header>
                <div class="reading">
                  <LoadError v-if="compareError" :error="compareError" @retry="loadPeer"/>
                  <div v-else-if="comparing" class="empty">正在读取对照版本…</div>
                  <div v-else-if="!diff?.aligned" class="empty">统一切割版本或片段标识不同，无法逐项对比。</div>
                  <template v-else>
                    <button v-for="row in diff.rows.filter(r => showAll || r.changed)" :key="row.segment.segmentId"
                      class="entry difference" @click="jumpTo(selected, row.segment.segmentId)">
                      <span><i>§ {{ row.segment.ordinal }}</i>　{{ row.segment.quote }}</span>
                      <span class="dual">
                        <span><small>对照版本</small>{{ row.first?.labelCode ?? '未标注' }}　{{ row.first?.propositionText }}</span>
                        <span><small>当前版本</small>{{ row.second?.labelCode ?? '未标注' }}　{{ row.second?.propositionText }}</span>
                      </span>
                      <small>定位当前版本 ↗</small>
                    </button>
                    <p v-if="!showAll && !diff.rows.some(r => r.changed)">标签与命题文本全部一致。</p>
                  </template>
                </div>
                <footer>
                  <button class="btn" :aria-pressed="showAll" @click="showAll = !showAll">{{ showAll ? '仅看差异' : '显示全部' }}</button>
                  按统一片段逐项核对
                </footer>
              </section>
              <section class="paper">
                <header>
                  <h2>根关系差异</h2>
                  <span v-if="diff?.aligned" class="tag warm">{{ diff.relations.filter(r => r.changed).length }} 项</span>
                  <small>保留有向关系的参数顺序</small>
                </header>
                <div v-if="diff?.aligned" class="reading">
                  <article v-for="row in diff.relations.filter(r => showAll || r.changed)" :key="row.root.key" class="entry difference">
                    <span><b class="tag" :class="{ warm: !row.second }">{{ row.changed ? row.second ? '仅当前版' : '仅对照版' : '两版共有' }}</b>
                      <code>{{ row.root.expression }}</code></span>
                    <span v-for="s in row.evidence" :key="s?.segmentId">§ {{ s?.ordinal }}　{{ s?.quote }}</span>
                    <button class="btn" :disabled="busy" @click="jumpTo(row.second ? selected : peerId, undefined, row.root.id)">
                      {{ row.second ? '查看当前版图示' : '切换到对照版并查看图示' }} ↗
                    </button>
                  </article>
                  <p v-if="!diff.relations.some(r => showAll || r.changed)">暂无根关系差异。</p>
                </div>
                <footer>支持 S　反对 A　组合 J　匹配 M　同一 I</footer>
              </section>
            </div>
          </template>
        </template>
      </template>
      <div class="bottom">
        <span v-if="bundle">{{ exportStatus }}　/　{{ segments.length }} 个片段　{{ relationNodes.length }} 个关系节点</span>
        <router-link v-if="task.canAnnotate" class="btn btn-ghost sm" :to="`/tasks/${taskId}/workbench`">返回标注工作台</router-link>
        <router-link v-if="task.canAdjudicate" class="btn btn-ghost sm" :to="`/tasks/${taskId}/adjudication`">返回裁定工作台</router-link>
        <router-link class="btn btn-ghost sm" to="/tasks">返回任务列表</router-link>
      </div>
      <details class="workflow" :open="!snapshots.length"><summary>任务流程与版本进度</summary>
        <TaskWorkflowProgress :task="task" compact :show-summary="true" :hide-action-link="true" />
      </details>
    </div>
  </div>
</template>


<style scoped>
.result-page {
  --accent:#154e42;
  --line:#dce6de;
  color:#173c33;
  min-height:calc(100vh - 70px);
  background:linear-gradient(115deg,white,#f6f8f5 78%);
  font:15px/1.6 'Microsoft YaHei',sans-serif;
}
.result-hero.hero.page-head {
  min-height:126px; margin:0; padding:22px 2.6%; gap:24px;
  background:linear-gradient(110deg,#fff 18%,#fbfaf6 48%,#edf4f0);
}
.result-hero :deep(.margins) { mask-image:linear-gradient(90deg,transparent 36%,black 60%,black 82%,transparent 93%) }
.result-hero h1 {
  flex:none; padding:0 12px; margin:0; color:#145043; font:700 36px/1.15 'Microsoft YaHei',sans-serif;
  border-inline:2px solid #ba875b; background:linear-gradient(#ba875b,#ba875b) left top/6px 2px no-repeat,
    linear-gradient(#ba875b,#ba875b) right top/6px 2px no-repeat,linear-gradient(#ba875b,#ba875b) left bottom/6px 2px no-repeat,
    linear-gradient(#ba875b,#ba875b) right bottom/6px 2px no-repeat;
}
.result-hero em { font:500 36px/1.1 var(--font-serif); letter-spacing:3px; background:linear-gradient(var(--angle,145deg),#155043 35%,#ae6738 69%); background-clip:text; color:transparent }
.case-name { border-left:1px solid #d9ded5; padding-left:24px; overflow-wrap:anywhere; font-size:16px }
.guide-link,.result-page .btn { border:1px solid #d3dfd7; background:white; border-radius:24px; padding:8px 14px; color:var(--accent); font-size:14px; text-decoration:none }
.guide-link { margin-left:auto; flex:none }
.result-page button { cursor:pointer }
.result-page button:disabled { cursor:not-allowed; opacity:.55 }
.result-page .btn:hover:enabled,.guide-link:hover { background:#edf6ef }
.result-page .primary,.result-page .btn-primary { background:var(--accent); color:white }
.result-page .primary:hover:enabled,.result-page .btn-primary:hover:enabled { background:#266e5e }
.result-body { padding:10px 2.6% 36px; margin:auto; max-width:1840px }
.result-bar,nav,.actions,nav button,header,footer,.bottom,.line { display:flex; align-items:center; flex-wrap:wrap; gap:10px }
.result-bar,.line,footer { justify-content:space-between }
.result-bar { margin-bottom:12px }
nav { gap:18px }
nav button { padding:10px 0; border:none; border-bottom:2px solid transparent; font-weight:600; color:#52675f; background:none; gap:7px }
i { color:#a46030; font:italic 16px Georgia }
nav i { font:15px/28px Georgia }
nav button[aria-pressed=true],nav button:hover { color:var(--accent); border-color:var(--accent) }
nav button[aria-pressed=true] i { color:white; background:var(--accent); border-radius:50%; width:28px }
.result-page select { border:1px solid #ceded3; border-radius:9px; max-width:250px; width:auto; min-height:40px; font-size:14px; color:#174437; background:white }
.result-grid { display:grid; grid-template-columns:minmax(0,41fr) minmax(0,58fr); gap:16px }
.paper { display:flex; flex-direction:column; background:white; border:1px solid var(--line); border-radius:18px; overflow:hidden; min-width:0; box-shadow:0 6px 22px #1a4b3207 }
.result-grid .paper { height:max(515px,calc(100dvh - 335px)) }
header,footer { padding:12px 18px; min-height:62px }
header { border-bottom:1px solid var(--line) }
footer,.evidence { margin-top:auto; border-top:1px solid var(--line); background:#fafcf9; font-size:14px }
header > :last-child:not(h2) { margin-left:auto }
h2 { font:600 18px/1.4 var(--font-serif); color:#13463a; margin:0; display:flex; gap:9px; align-items:center }
h2::before { content:''; width:3px; height:15px; background:linear-gradient(#17584b 64%,white 64% 74%,#ad7440 74%) }
.reading { overflow:auto; flex:1; padding:12px; scrollbar-width:thin }
.entry { display:grid; text-align:left; width:100%; gap:8px; border-radius:11px; padding:14px; background:white; color:inherit; border:1px solid transparent; overflow-wrap:anywhere; scroll-margin-top:90px }
.entry:hover,.entry[aria-pressed=true] { background:#edf5f0; border-color:#b3d1c2; box-shadow:inset 3px 0 #25735c }
.quote { white-space:pre-wrap; font:17px/1.85 var(--font-serif) }
small,.bottom,.workflow { color:#56736a; font-size:13px }
.legend { justify-content:center; padding:10px; margin:0; font-size:13px }
.diagram :deep(.graph-workspace) { display:flex; flex-direction:column; flex:1; min-height:0; overflow:auto }
.result-page :deep(.svg-wrap) { cursor:grab; user-select:none; background:radial-gradient(#cddfd6 1px,transparent 1px) 0 0/18px 18px #fafcf9 }
.diagram :deep(.svg-wrap) { flex:1; min-height:155px; overflow:auto }
.result-page :deep(.graph-toolbar) { padding:6px 12px; gap:6px; flex-wrap:wrap; background:white; border:none; justify-content:center }
.result-page :deep(.graph-toolbar .btn-mini) { border-radius:20px; min-height:30px; padding:4px 10px; font-size:13px; color:#155044; border-color:#d5e1da }
.result-page :deep(.graph-toolbar .btn-mini.on) { background:#155044; color:white }
.no-results > div { text-align:center; padding:38px 20px; background:linear-gradient(110deg,#fff,#f8fbf9) }
.no-results h3 { margin:12px 0 6px; font:600 20px var(--font-serif) }
.no-results p { color:#5c7169; margin:0 0 18px }
.evidence { padding:12px 20px; max-height:26%; overflow:auto; overflow-wrap:anywhere }
.difference { border-color:var(--line); margin-bottom:10px; font-size:14px }
.difference .btn { justify-self:start }
.dual { display:grid; grid-template-columns:1fr 1fr; gap:10px }
.dual span { background:#f7f4ed; border-radius:10px; padding:12px; min-width:0 }
.dual small { display:block }
.dual span:last-child,.tag { color:var(--accent); background:#eaf4ee }
.tag { border-radius:6px; font-size:13px; padding:5px 10px; font-weight:400 }
.warm { background:#fff2df; color:#925421 }
.bottom { margin:12px 0; justify-content:flex-end }
.bottom > span { margin-right:auto }
.workflow summary { cursor:pointer }
dialog { width:min(680px,94vw); max-height:85dvh; padding:24px; border:1px solid var(--line); border-radius:18px; color:inherit; overflow-wrap:anywhere }
dialog::backdrop { background:#112c2566 }
dialog form[method=dialog] { float:right; margin:0 0 12px 12px }
dialog .card-head { min-height:42px }
dialog.zoom { width:94vw }
.zoom :deep(.svg-wrap) { max-height:65vh; overflow:auto }
.records { padding-bottom:16px }
.records > :not(header) { margin:14px 18px 0 }
@media(max-width:940px){
  .result-grid { grid-template-columns:minmax(0,1fr) }
  .result-grid .paper { height:auto; max-height:78dvh }
  .diagram { min-height:440px }
  .result-hero.hero.page-head { flex-wrap:wrap; gap:12px; padding:16px }
  .result-hero h1,.result-hero em { font-size:24px }
  .case-name { order:3; width:100%; padding:0; border:0 }
  .result-page select { flex:1; min-width:0; max-width:100% }
  .actions { width:100% }
  .result-page .btn,.guide-link { padding:7px 10px; font-size:13px }
  nav { gap:12px }
  .bottom > span { width:100% }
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
</style>
