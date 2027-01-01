<script setup lang="ts">
import { reportReadError, reportWriteError } from '@/utils/writeFeedback'
import { computed, nextTick, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { api, errorMessage } from '@/api/client'
import type { CaseMetadata, GuideVersion, ImportResult, TaskView } from '@/api/types'
import HomeHero from '@/components/home/HomeHero.vue'
import DocumentReader from '@/components/DocumentReader.vue'
import { hasRole } from '@/stores/session'
import LoadError from '@/components/LoadError.vue'
import { toastError, toastOk, toastWarn } from '@/stores/toast'
import { sliceCp } from '@/utils/codepoints'

interface DirectoryUser {
  id: string
  displayName: string
  role: string
}

const router = useRouter()

const form = reactive({
  documentType: 'ORDINARY',
  title: '',
  sourceUri: '',
  answerPublic: false,
  text: '',
  redactionScope: '',
  redactionNote: '',
  file: null as File | null
})
const metadataByType = reactive<Record<string, CaseMetadata>>({ ORDINARY: {}, GUIDING: {}, REFERENCE: {} })
const metadata = computed(() => metadataByType[form.documentType])
const busy = ref(false)
const imported = ref<ImportResult | null>(null)
const step = ref(1)
const steps = ['文书导入', '确认裁判理由范围', '任务设置']
const method = ref<'file' | 'text' | 'batch'>('file')
const allowBatch = computed(() => hasRole('ADMIN') && hasRole('CREATOR'))
const dragging = ref(false)
const staleRevision = ref(false)
const createdId = ref('')
const fileInput = ref<HTMLInputElement>()
const hero = ref<HTMLElement>()
let disposed = false
onBeforeUnmount(() => { disposed = true })

function go(target: number) {
  step.value = target
  void nextTick(() => hero.value?.scrollIntoView?.({ block: 'start' }))
}
const scopeStart = ref(0)
const scopeEnd = ref(0)
const scopeId = ref<string | null>(null)
const pendingWrites = new Map<string, { signature: string; key: string }>()
let importFile: File | null = null
type RevisionSummary = { id: string; revisionNo: number; parseNote: string; createdAt: string }
type RevisionDetail = RevisionSummary & {
  frozenText: string; redaction: { applied: boolean; scope?: string; note?: string }
}
const history = ref<{ documentId: string; items: RevisionSummary[]; page: number; total: number } | null>(null)
const revision = ref<RevisionDetail | null>(null)
const revisionText = ref('')
const revisionScope = ref('')
const revisionNote = ref('')
const historyLoading = ref(false)

function operation(name: string, body: unknown): string {
  const signature = JSON.stringify(body)
  const previous = pendingWrites.get(name)
  if (previous?.signature === signature) return previous.key
  const key = crypto.randomUUID()
  pendingWrites.set(name, { signature, key })
  return key
}

// 确认只对应一组具体边界，后续编辑必须重新确认。
watch([scopeStart, scopeEnd], () => {
  scopeId.value = null
  if (step.value === 3) go(2)
}, { flush: 'sync' })

const documentsLoading = ref(true)
const documentsLoaded = ref(false)
const documentsError = ref('')
const optionsLoading = ref(true)
const optionsLoaded = ref(false)
const optionsError = ref('')
const guideVersions = ref<GuideVersion[]>([])
const annotators = ref<DirectoryUser[]>([])
const adjudicators = ref<DirectoryUser[]>([])
const myDocuments = ref<{ id: string; title: string; documentType: string; answerPublic: boolean }[]>([])

const taskForm = reactive({
  name: '',
  guideVersionId: '',
  kind: 'FORMAL',
  annotatorIds: [] as string[],
  adjudicatorId: ''
})

const reasonPreview = computed(() => {
  if (!imported.value) return ''
  return sliceCp(imported.value.frozenText, scopeStart.value, scopeEnd.value)
})

const beforeReason = computed(() => imported.value ? sliceCp(imported.value.frozenText, Math.max(0, scopeStart.value - 32), scopeStart.value) : '')
const afterReason = computed(() => imported.value ? sliceCp(imported.value.frozenText, scopeEnd.value, scopeEnd.value + 32) : '')

const canFormal = computed(() => imported.value !== null && !imported.value.answerPublic)

const validRange = computed(() => imported.value && !staleRevision.value &&
  Number.isInteger(scopeStart.value) && Number.isInteger(scopeEnd.value) &&
  scopeStart.value >= 0 && scopeStart.value < scopeEnd.value &&
  scopeEnd.value <= imported.value.textLengthCp && !!reasonPreview.value.trim())

function restoreRange() {
  if (!imported.value) return
  scopeStart.value = imported.value.candidateStartCp
  scopeEnd.value = imported.value.candidateEndCp
}

const unmet = computed(() => {
  if (createdId.value) return '任务已创建'
  if (!scopeId.value) return '确认裁判理由范围后即可创建任务'
  if (optionsLoading.value || optionsError.value) return '请先加载指南与成员'
  if (!taskForm.name.trim()) return '请填写任务名称'
  if (!guideVersions.value.some(g => g.id === taskForm.guideVersionId)) return '请选择启用的标注指南'
  const formal = taskForm.kind === 'FORMAL'
  if (formal && !canFormal.value) return '已公开答案的文书仅可创建示范任务'
  const remaining = (formal ? 2 : 1) - taskForm.annotatorIds.length
  if (remaining > 0) return '还需选择 ' + remaining + ' 名成员'
  if (!taskForm.adjudicatorId) return '请选择裁定者'
  if (formal && taskForm.annotatorIds.includes(taskForm.adjudicatorId)) return '正式任务的裁定者不能兼任标注员'
  return ''
})

type BatchItem = { file: File; key: string; result?: ImportResult; error?: string; loading?: boolean }
const batch = ref<BatchItem[]>([])
const batchSettings = reactive({ documentType: 'ORDINARY', answerPublic: false })
const batchLocked = ref(false)
const documentSettings = computed(() => method.value === 'batch' ? batchSettings : form)

function chooseFiles(files: FileList | null) {
  dragging.value = false
  if (!files?.length || busy.value) return
  if (method.value === 'batch' && allowBatch.value) {
    batch.value = Array.from(files, file => ({ file, key: crypto.randomUUID() }))
    batchLocked.value = false
    return
  }
  if (files.length !== 1) return toastWarn('请选择一份文书')
  method.value = 'file'
  if (!form.title || form.title === form.file?.name.replace(/\.[^.]+$/, '')) {
    form.title = files[0].name.replace(/\.[^.]+$/, '')
  }
  form.file = files[0]
}

async function importBatch() {
  if (!allowBatch.value || busy.value || !batch.value.length) return
  busy.value = true
  batchLocked.value = true
  try {
    for (const item of batch.value) {
      if (disposed || !allowBatch.value) break
      if (item.result) continue
      item.loading = true
      item.error = ''
      const data = new FormData()
      data.append('documentType', batchSettings.documentType)
      data.append('title', item.file.name.replace(/\.[^.]+$/, ''))
      data.append('answerPublic', String(batchSettings.answerPublic))
      data.append('metadata', '{}')
      data.append('file', item.file)
      try {
        item.result = await api.form<ImportResult>('/documents/import', data, { idempotencyKey: item.key })
      } catch (error) {
        item.error = errorMessage(error)
      } finally {
        item.loading = false
      }
    }
    if (!disposed) await loadDocuments()
  } finally {
    busy.value = false
  }
}

async function doImport() {
  if (busy.value) return
  if (method.value === 'batch') return importBatch()
  busy.value = true
  try {
    const data = new FormData()
    data.append('documentType', form.documentType)
    data.append('title', form.title || '未命名文书')
    data.append('answerPublic', String(form.answerPublic))
    data.append('metadata', JSON.stringify(metadata.value))
    if (form.sourceUri.trim()) data.append('sourceUri', form.sourceUri.trim())
    if (form.redactionScope.trim()) data.append('redactionScope', form.redactionScope.trim())
    if (form.redactionNote.trim()) data.append('redactionNote', form.redactionNote.trim())
    if (method.value === 'file' && form.file) {
      data.append('file', form.file)
    } else if (method.value === 'text' && form.text.trim()) {
      data.append('text', form.text)
    } else {
      toastWarn('请上传文件或粘贴文书正文')
      return
    }
    if (importFile !== form.file) pendingWrites.delete('import')
    importFile = form.file
    const signature = [...data.entries()].map(([field, value]) =>
      [field, typeof value === 'string' ? value : value.name])
    const result = await api.form<ImportResult>('/documents/import', data, {
      idempotencyKey: operation('import', signature)
    })
    pendingWrites.delete('import')
    displayImported(result)
    await loadDocuments('文书已导入')
    if (documentsError.value) return
    if (result.warnings.length) {
      toastWarn('文书已导入，但范围识别存在提示，请人工确认边界')
    } else {
      toastOk('文书已导入，请确认裁判理由范围')
    }
  } catch (e) {
    reportWriteError(e)
  } finally {
    busy.value = false
  }
}

function displayImported(result: ImportResult) {
  imported.value = result
  staleRevision.value = false
  createdId.value = ''
  taskForm.annotatorIds = []
  taskForm.adjudicatorId = ''
  taskForm.guideVersionId = guideVersions.value[0]?.id ?? ''
  go(2)
  scopeStart.value = result.candidateStartCp
  scopeEnd.value = result.candidateEndCp
  scopeId.value = null
  taskForm.name = result.title + ' 标注任务'
  taskForm.kind = result.answerPublic ? 'DEMO' : 'FORMAL'
}

async function loadHistory(documentId: string, page = 1, saved = '') {
  historyLoading.value = true
  history.value = null
  revision.value = null
  try {
    const data = await api.get<{ items: RevisionSummary[]; page: number; total: number }>(
      `/documents/${documentId}/revisions?page=${page}`
    )
    history.value = { documentId, ...data }
    if (saved) toastOk(saved)
  } catch (e) {
    reportReadError(e, saved)
  } finally {
    historyLoading.value = false
  }
}

async function readRevision(item: RevisionSummary) {
  if (!history.value) return
  historyLoading.value = true
  revision.value = null
  try {
    revision.value = await api.get<RevisionDetail>(`/documents/${history.value.documentId}/revisions/${item.id}`)
    revisionText.value = revision.value.frozenText
    revisionScope.value = revision.value.redaction.scope ?? ''
    revisionNote.value = revision.value.redaction.note ?? ''
  } catch (e) {
    toastError(errorMessage(e))
  } finally {
    historyLoading.value = false
  }
}

async function saveRevision() {
  if (busy.value) return
  if (!history.value || !revision.value) return
  const source = history.value.documentId
  const expected = revision.value.revisionNo
  const body = { text: revisionText.value, redactionScope: revisionScope.value, redactionNote: revisionNote.value }
  busy.value = true
  try {
    const result = await api.post<ImportResult>(`/documents/${source}/revisions`, body, {
      ifMatch: expected, idempotencyKey: operation('revision', [source, expected, body])
    })
    pendingWrites.delete('revision')
    displayImported(result)
    await loadHistory(source, 1, '新修订已保存，请确认新版本的裁判理由范围')
  } catch (e) {
    reportWriteError(e)
  } finally {
    busy.value = false
  }
}

async function confirmScope() {
  if (busy.value) return
  if (!imported.value || !validRange.value) return
  if (scopeId.value) return go(3)
  busy.value = true
  try {
    const path = `/documents/${imported.value.documentId}/scopes`
    const body = { revisionId: imported.value.revisionId, startCp: scopeStart.value, endCp: scopeEnd.value }
    const revision = imported.value.revisionNo
    const scope = await api.post<{ id: string }>(path, body, {
      ifMatch: revision, idempotencyKey: operation('scope', [path, revision, body])
    })
    pendingWrites.delete('scope')
    scopeId.value = scope.id
    go(3)
    toastOk('裁判理由范围已确认，可以创建任务')
  } catch (e) {
    if ((e as { status?: number })?.status === 412) staleRevision.value = true
    reportWriteError(e)
  } finally {
    busy.value = false
  }
}

async function createTask() {
  if (busy.value || unmet.value) return
  busy.value = true
  try {
    const body = {
      name: taskForm.name,
      scopeId: scopeId.value,
      guideVersionId: taskForm.guideVersionId,
      kind: taskForm.kind,
      annotatorIds: taskForm.annotatorIds,
      adjudicatorId: taskForm.adjudicatorId
    }
    const task = await api.post<TaskView>('/tasks', body, { idempotencyKey: operation('task', body) })
    pendingWrites.delete('task')
    createdId.value = task.id
    if (disposed) return
    try {
      if (await router.push(`/tasks/${task.id}/result`)) toastWarn('任务已创建，请在任务列表中查看')
      else toastOk('任务已创建')
    } catch {
      toastWarn('任务已创建，但页面跳转失败，请在任务列表中查看')
    }
  } catch (e) {
    reportWriteError(e)
  } finally {
    busy.value = false
  }
}

async function loadDocuments(saved = '') {
  documentsLoading.value = true
  try {
    const data = await api.get<{ items: { id: string; title: string; documentType: string; answerPublic: boolean }[] }>(
      '/documents/mine'
    )
    myDocuments.value = data.items
    documentsLoaded.value = true
    documentsError.value = ''
  } catch (e) {
    documentsError.value = reportReadError(e, saved)
  } finally {
    documentsLoading.value = false
  }
}

async function loadOptions() {
  optionsLoading.value = true
  try {
    const { items: guides } = await api.get<{ items: GuideVersion[] }>('/guides?state=ACTIVE')
    const active = guides[0]
    const loadedAnnotators = await api.get<DirectoryUser[]>('/directory/users?role=ANNOTATOR')
    const loadedAdjudicators = await api.get<DirectoryUser[]>('/directory/users?role=ADJUDICATOR')
    guideVersions.value = guides
    annotators.value = loadedAnnotators
    adjudicators.value = loadedAdjudicators
    if (!taskForm.guideVersionId) taskForm.guideVersionId = active?.id ?? guides[0]?.id ?? ''
    optionsLoaded.value = true
    optionsError.value = ''
  } catch (e) {
    optionsError.value = errorMessage(e)
    toastError(optionsError.value)
  } finally {
    optionsLoading.value = false
  }
}

function toggleAnnotator(id: string) {
  const index = taskForm.annotatorIds.indexOf(id)
  if (index >= 0) {
    taskForm.annotatorIds.splice(index, 1)
  } else {
    taskForm.annotatorIds.push(id)
  }
}

function docTypeLabel(type: string): string {
  switch (type) {
    case 'ORDINARY':
      return '普通裁判文书'
    case 'GUIDING':
      return '指导性案例'
    case 'REFERENCE':
      return '参考案例'
    default:
      return type
  }
}

onMounted(async () => {
  await Promise.all([loadOptions(), loadDocuments()])
})
</script>

<template>
  <div class="create-page">
    <div ref="hero" class="anchor"></div>
    <HomeHero class="flow-hero">
      <h1>创建<em>任务</em></h1>
      <ol aria-label="创建步骤">
        <li v-for="(label, i) in steps" :key="label" class="doc-stage-card"
          :class="{ 'stage-pending': step < i+1, 'stage-compact': step > i+1 }"
          :aria-current="step === i+1 ? 'step' : undefined">
          <span>{{ step > i+1 ? '✓' : '0' + (i+1) }}</span>{{ label }}
        </li>
      </ol>
    </HomeHero>
    <div class="flow">
      <LoadError :error="optionsError" :stale="optionsLoaded" :loading="optionsLoading" @retry="loadOptions" />

      <fieldset v-if="step === 1" class="pair" :disabled="busy">
        <section class="panel">
          <header><h2>文书导入</h2><small>导入后请人工核对裁判理由范围</small></header>
          <div class="inside source">
            <div class="methods" role="group" aria-label="导入方式">
              <button :aria-pressed="method === 'file'" @click="method = 'file'">单文件导入</button>
              <button v-if="allowBatch" :aria-pressed="method === 'batch'" @click="method = 'batch'">批量上传</button>
              <button :aria-pressed="method === 'text'" @click="method = 'text'">手动录入 / 粘贴</button>
            </div>
            <label v-show="method !== 'text'" class="drop" :class="{ dragging, short: method === 'batch' && batch.length }"
              @dragover.prevent="dragging = true" @dragleave="dragging = false" @drop.prevent="chooseFiles($event.dataTransfer?.files ?? null)">
              <input ref="fileInput" type="file" accept=".txt,.pdf,.docx" :multiple="method === 'batch'"
                @change="chooseFiles(fileInput?.files ?? null)" @click="fileInput && (fileInput.value = '')" />
              <svg viewBox="0 0 24 24" stroke="currentColor" fill="none" stroke-width="1.5" aria-hidden="true">
                <path d="M12 16V3m-6 6 6-6 6 6M3 15v5h18v-5"/>
              </svg>
              <strong>{{ method === 'batch' ? '拖入多份文书，或点击选择' : form.file?.name || '拖入一份文书，或点击选择' }}</strong>
              <small>PDF（含文本层） · 纯文本 TXT · Word DOCX</small>
            </label>
            <label v-show="method === 'text'" class="manual">文书正文
              <textarea v-model="form.text" rows="10" placeholder="也可以直接粘贴裁判文书正文" @input="method = 'text'"></textarea>
            </label>
            <div v-if="method === 'batch' && allowBatch" aria-live="polite">
              <p>按文件名生成标题，导入后逐份选择文书创建任务。</p>
              <div v-for="item in batch" :key="item.key" class="batch-row">
                <span>{{ item.file.name }}</span>
                <button v-if="item.result" class="soft" @click="displayImported(item.result)">选用文书</button>
                <span v-else :class="{ warn: item.error }">{{ item.error || (item.loading ? '正在导入…' : '等待导入') }}</span>
              </div>
            </div>
          </div>
        </section>
        <section class="panel">
          <header><h2>文书信息</h2></header>
          <div class="inside">
            <label v-if="method !== 'batch'">文书标题
              <input v-model="form.title" :placeholder="method === 'file' ? '默认使用文件名' : '未命名文书'" />
            </label>
            <label>文书类别
              <select v-model="documentSettings.documentType" :disabled="method === 'batch' && batchLocked">
                <option value="ORDINARY">普通裁判文书</option>
                <option value="GUIDING">指导性案例</option>
                <option value="REFERENCE">参考案例</option>
              </select>
            </label>
            <label class="check"><input v-model="documentSettings.answerPublic" type="checkbox" :disabled="method === 'batch' && batchLocked" /> 已公开完整标准答案</label>
            <small>已公开完整答案的文书仅可用于示范任务。</small>
            <details v-if="method !== 'batch'" class="optional">
              <summary>来源、脱敏与案件元数据（可选）</summary>
              <label class="fld">原始文书来源 URI（可选）<input v-model="form.sourceUri" maxlength="2048" placeholder="https://…" /></label>
              <details class="ref-box mt">
                <summary>登记已实施的脱敏（可选）</summary>
                <div class="form-grid">
                  <label class="fld">处理范围<input v-model="form.redactionScope" maxlength="1000" /></label>
                  <label class="fld">处理说明<input v-model="form.redactionNote" maxlength="2000" /></label>
                </div>
              </details>
              <details class="metadata-details ref-box mt">
                <summary>填写案件元数据（可选）</summary>
                <div v-if="form.documentType === 'ORDINARY'" class="form-grid">
                  <label class="fld">案号<input v-model="metadata.caseNo" /></label>
                  <label class="fld">裁判法院<input v-model="metadata.courtName" /></label>
                  <label class="fld">
                    法院层级
                    <select v-model="metadata.courtLevel">
                      <option value="">未填写</option>
                      <option value="基层">基层</option>
                      <option value="中级">中级</option>
                      <option value="高级">高级</option>
                      <option value="最高">最高</option>
                    </select>
                  </label>
                  <label class="fld">
                    审级
                    <select v-model="metadata.trialLevel">
                      <option value="">未填写</option>
                      <option value="一审">一审</option>
                      <option value="二审">二审</option>
                      <option value="再审">再审</option>
                    </select>
                  </label>
                  <label class="fld">裁判日期<input v-model="metadata.judgmentDate" type="date" /></label>
                  <label class="fld">案件性质<input v-model="metadata.caseNature" placeholder="民事 / 刑事 / 行政" /></label>
                  <label class="fld">案由<input v-model="metadata.causeOfAction" /></label>
                  <label class="fld">裁判结果类型<input v-model="metadata.resultType" placeholder="全部支持 / 部分支持 / 驳回" /></label>
                </div>
                <div v-else-if="form.documentType === 'GUIDING'" class="form-grid">
                  <label class="fld">案件名称<input v-model="metadata.caseName" /></label>
                  <label class="fld">发布时间<input v-model="metadata.publicationDate" type="date" /></label>
                  <label class="fld">案件类型<input v-model="metadata.caseType" /></label>
                  <label class="fld">相关法条<input v-model="metadata.relatedArticles" /></label>
                  <label class="fld" style="grid-column: 1 / -1">裁判要点<textarea v-model="metadata.keyPoints" rows="2"></textarea></label>
                </div>
                <div v-else class="form-grid">
                  <label class="fld">案件名称<input v-model="metadata.caseName" /></label>
                  <label class="fld">入库编号<input v-model="metadata.repositoryNo" /></label>
                  <label class="fld">案件类型<input v-model="metadata.caseType" /></label>
                  <label class="fld">相关法条<input v-model="metadata.relatedArticles" /></label>
                  <label class="fld" style="grid-column: 1 / -1">裁判要旨<textarea v-model="metadata.holdingSummary" rows="2"></textarea></label>
                </div>
              </details>
            </details>
          </div>
          <footer>
            <button v-if="imported" class="soft" @click="go(2)">返回当前文书</button>
            <button v-if="method === 'batch'" class="primary" :disabled="!batch.length || batch.every(row => row.result)" @click="doImport">
              {{ busy ? '正在导入…' : batchLocked ? '重试失败项' : '批量导入' }}
            </button>
            <button v-else class="primary" @click="doImport">{{ busy ? '正在导入…' : '导入并识别范围' }}</button>
          </footer>
        </section>
      </fieldset>

      <fieldset v-if="imported && step === 2" class="pair" :disabled="busy">
        <DocumentReader v-model:start="scopeStart" v-model:end="scopeEnd" class="panel" :document="imported"
          :type-label="docTypeLabel(imported.documentType)" :busy="busy" />
        <section class="panel">
          <header><h2>确认裁判理由范围</h2>
            <button v-if="allowBatch && batch.length" @click="method = 'batch'; go(1)">本批文书</button>
          </header>
          <div class="inside">
            <p>在原文中拖选裁判理由，或输入起止码点。起点从 0 开始，终点不包含在选区内。</p>
            <div v-if="staleRevision" role="alert" class="warn">文书修订已更新，请重新导入或在下方修订历史中核对最新版本。</div>
            <div v-for="warning in imported.warnings" :key="warning" class="warn">{{ warning }}</div>
            <div class="split">
              <small>已选 {{ validRange ? scopeEnd - scopeStart : 0 }} 个码点</small>
              <button class="brown" @click="restoreRange">恢复候选范围</button>
            </div>
            <div class="split bounds">
              <label>起点 <input v-model.number="scopeStart" type="number" min="0" :max="imported.textLengthCp - 1" /></label>
              <span>—</span>
              <label>终点 <input v-model.number="scopeEnd" type="number" :min="scopeStart + 1" :max="imported.textLengthCp" /></label>
            </div>
            <div v-if="!validRange && !staleRevision" role="alert" class="warn">请输入有效的起止码点，选区须包含非空白正文。</div>
            <div class="text-frame reason-preview">{{ validRange ? reasonPreview : '（当前范围无效）' }}</div>
            <details class="optional">
              <summary>识别依据与相邻原文</summary>
              <p>{{ imported.parseNote }} {{ imported.candidateBasis }}</p>
              <p class="reason-before">前文　{{ beforeReason }}</p>
              <p class="reason-after">后文　{{ afterReason }}</p>
            </details>
            <small>{{ scopeId ? '范围已确认' : '确认裁判理由范围后即可创建任务' }}</small>
          </div>
          <footer>
            <button class="soft" @click="go(1)">重新导入</button>
            <button class="primary" :disabled="!validRange" @click="confirmScope">{{ scopeId ? '继续设置' : '确认该范围' }}</button>
          </footer>
        </section>
      </fieldset>

      <fieldset v-if="imported && step === 3" class="pair config" :disabled="busy">
        <section class="panel">
          <header><h2>任务设置</h2><small v-if="optionsLoading">正在加载指南和成员…</small></header>
          <div class="inside">
            <label>任务名称<input v-model="taskForm.name" placeholder="填写任务名称" /></label>
            <div class="columns">
              <label>任务性质
                <select v-model="taskForm.kind">
                  <option value="FORMAL" :disabled="!canFormal">正式任务</option>
                  <option value="DEMO">示范任务</option>
                </select>
              </label>
              <label>标注指南
                <select v-model="taskForm.guideVersionId">
                  <option v-if="!guideVersions.length" value="">暂无启用指南</option>
                  <option v-for="version in guideVersions" :key="version.id" :value="version.id">{{ version.versionCode }}</option>
                </select>
              </label>
            </div>
            <small>{{ taskForm.kind === 'FORMAL' ? '至少 2 名独立标注员，裁定者不可兼任。' : '至少 1 名准备人，示范稿须经人工审核后发布。' }}</small>
            <div class="members">
              <strong>{{ taskForm.kind === 'FORMAL' ? '独立标注员' : '示范准备人' }}</strong>　已选 {{ taskForm.annotatorIds.length }} 人
              <div class="people">
                <button v-for="user in annotators" :key="user.id" :aria-pressed="taskForm.annotatorIds.includes(user.id)"
                  :disabled="taskForm.kind === 'FORMAL' && taskForm.adjudicatorId === user.id && !taskForm.annotatorIds.includes(user.id)"
                  @click="toggleAnnotator(user.id)">
                  {{ taskForm.annotatorIds.includes(user.id) ? '✓' : '＋' }} {{ user.displayName }}
                </button>
                <span v-if="!annotators.length && !optionsLoading">暂无可用标注员</span>
              </div>
            </div>
            <label>裁定者
              <select v-model="taskForm.adjudicatorId">
                <option value="">请选择裁定者</option>
                <option v-for="user in adjudicators" :key="user.id" :value="user.id"
                  :disabled="taskForm.kind === 'FORMAL' && taskForm.annotatorIds.includes(user.id)">{{ user.displayName }}</option>
              </select>
            </label>
          </div>
          <footer>
            <button class="soft" @click="go(2)">← 核对范围</button>
            <small role="status">{{ unmet }}</small>
            <router-link v-if="createdId" class="primary" :to="'/tasks/' + createdId + '/result'">查看成果</router-link>
            <button v-else class="primary" :disabled="!!unmet" @click="createTask">{{ busy ? '正在创建…' : '创建任务' }}</button>
          </footer>
        </section>
        <section class="panel">
          <header><h2>文书摘要</h2><span class="brown">✓ 范围已确认</span></header>
          <div class="inside">
            <h3>{{ imported.title }}</h3>
            <p>已选 {{ scopeEnd - scopeStart }} 个码点 · [{{ scopeStart }}, {{ scopeEnd }}) · {{ imported.answerPublic ? '答案已公开，仅限示范' : '答案未公开' }}</p>
            <div class="text-frame reason-preview">{{ reasonPreview }}</div>
          </div>
        </section>
      </fieldset>
      <section class="card mt">
        <div class="card-head">
          <h2>我导入的文书</h2>
          <span class="spacer"></span>
          <span class="note">共 {{ myDocuments.length }} 份</span>
        </div>
        <div class="card-body">
          <LoadError :error="documentsError" :stale="documentsLoaded" :loading="documentsLoading" @retry="loadDocuments" />
          <div v-if="documentsLoading" class="empty">加载文书…</div>
          <div v-else-if="(!documentsError || documentsLoaded) && myDocuments.length === 0" class="empty">暂无文书。</div>
          <div v-else-if="!documentsError || documentsLoaded" class="table-wrap">
            <table class="tbl">
              <thead><tr><th>标题</th><th>类别</th><th>公开答案</th><th>技术详情</th></tr></thead>
              <tbody>
                <tr v-for="document in myDocuments" :key="document.id">
                  <td><b>{{ document.title }}</b></td>
                  <td>{{ docTypeLabel(document.documentType) }}</td>
                  <td>
                    <span :class="document.answerPublic ? 'pill pill-demo' : 'pill pill-off'">
                      {{ document.answerPublic ? '是（仅示范/试标）' : '否' }}
                    </span>
                  </td>
                  <td>
                    <button type="button" class="btn-mini" :disabled="historyLoading || busy" @click="loadHistory(document.id)">修订历史</button>
                    <details class="document-technical"><summary>文档标识</summary><code>{{ document.id }}</code></details>
                  </td>
                </tr>
              </tbody>
            </table>
          </div>
          <section v-if="history" class="mt">
            <h3>文书修订历史</h3>
            <div class="row">
              <button v-for="item in history.items" :key="item.id" type="button" class="btn-mini"
                :disabled="historyLoading || busy" @click="readRevision(item)">第 {{ item.revisionNo }} 版</button>
              <button v-if="history.page > 1" type="button" class="btn-mini"
                @click="loadHistory(history.documentId, history.page - 1)">上一页</button>
              <button v-if="history.page * 20 < history.total" type="button" class="btn-mini"
                @click="loadHistory(history.documentId, history.page + 1)">下一页</button>
            </div>
            <template v-if="revision">
              <p>{{ revision.redaction.applied ? '脱敏范围｜' + revision.redaction.scope : '未登记脱敏处理' }}</p>
              <p v-if="revision.redaction.applied">{{ revision.redaction.note }}</p>
              <form v-if="history.page === 1 && history.items[0]?.id === revision.id" class="mt" @submit.prevent="saveRevision">
                <label class="fld">新版本正文<textarea v-model="revisionText" rows="6" required /></label>
                <div class="form-grid mt">
                  <label class="fld">已实施的脱敏范围<input v-model="revisionScope" maxlength="1000" /></label>
                  <label class="fld">处理说明<input v-model="revisionNote" maxlength="2000" /></label>
                </div>
                <button type="submit" class="btn btn-primary mt" :disabled="busy || !revisionText.trim()">保存为新修订</button>
              </form>
              <div v-else class="text-frame reason-preview">{{ revision.frozenText }}</div>
            </template>
          </section>
        </div>
      </section>
    </div>
  </div>
</template>

<style scoped>
.create-page { color:#1a322c; background:linear-gradient(120deg,#fdfefc,#f5f8f6 65%,#fbf8f4); min-height:calc(100vh - 70px); font:14px/1.6 'Microsoft YaHei',sans-serif }
.anchor { scroll-margin-top:70px }
.create-page .flow-hero { min-height:126px; padding:22px 5%; flex-wrap:wrap; justify-content:flex-start; gap:18px 4vw; border-bottom:1px solid #dbdfd6; background:linear-gradient(115deg,white 20%,#faf8f2 73%,#edf5f2) }
.flow-hero h1 { margin:0; font:700 clamp(32px,3vw,56px)/1.2 'Microsoft YaHei',sans-serif; color:#143e35 }
.flow-hero em { position:relative; margin-left:4px; font:700 1.08em KaiTi,serif; color:transparent; background:linear-gradient(var(--angle,155deg),#985831 55%,#154d41 56%); background-clip:text }
.flow-hero em::after { content:''; position:absolute; inset:auto -7% -3px 2%; height:7px; border-top:2px solid #b47140; border-radius:50%; transform:rotate(-3deg) }
ol { display:flex; list-style:none; margin:0; padding:0 }
li { display:flex; gap:10px; align-items:center; font-weight:600; color:#174e42 }
li + li { margin-left:20px; border-left:1px solid #d4dcd5; padding-left:20px }
li span { display:grid; place-items:center; width:37px; height:37px; border:1px solid #c6d1ca; background:white; border-radius:50%; font:italic 18px Georgia,serif }
.stage-pending, .stage-compact { color:#72837b }
.stage-compact span { background:#dfede6; color:#205647 }
li[aria-current] span, .flow .primary { color:white; background:#174d42; border-color:#174d42 }
.flow { width:92.6%; max-width:1700px; margin:auto; padding:27px 0 46px }
.pair { display:grid; grid-template-columns:minmax(0,1.65fr) minmax(370px,1fr); gap:clamp(18px,1.8vw,34px); padding:0; margin:0; min-width:0; border:0 }
@media(min-width:991px) { .pair > .panel { min-height:max(555px,calc(100vh - 250px)) } }
.config { grid-template-columns:minmax(0,1.35fr) minmax(360px,1fr) }
.panel { min-width:0; overflow:hidden; border-radius:20px; border:1px solid #daddd4; background:#fff; box-shadow:0 12px 34px #21472c07; display:flex; flex-direction:column }
header, footer, .split, .batch-row { display:flex; align-items:center; justify-content:space-between; gap:12px; flex-wrap:wrap }
header { padding:16px 26px; min-height:62px; border-bottom:1px solid #dbdfd5 }
h2 { margin:0; font:600 19px 'Microsoft YaHei',sans-serif }
h3 { margin:0; font:600 22px/1.5 SimSun,serif; overflow-wrap:anywhere }
.inside { flex:1; padding:23px 6% }
.inside p { margin:0 0 16px; overflow-wrap:anywhere }
.inside p, small, .members, .optional { color:#526960; font-size:13px }
.inside > small { display:block; margin-top:6px }
.inside > label + label, .columns, .members, .members + label { margin-top:22px }
.inside label, .members strong { font:600 14px/1.7 'Microsoft YaHei',sans-serif; color:#152d26; display:block }
.inside input:not([type=checkbox],[type=file]), .inside textarea, .inside select { width:100%; border:1px solid #d4e0d9; border-radius:10px; background:white; padding:10px 12px; margin-top:7px; font:400 14px/1.5 'Microsoft YaHei',sans-serif; min-height:43px; color:#152d26; resize:vertical }
.inside input[type=checkbox] { width:16px; height:16px; accent-color:#174d42; vertical-align:middle; margin:0 6px 0 0 }
.inside .check { margin-top:22px }
.optional { margin-top:18px }
summary { cursor:pointer }
.optional > label, .optional p { margin-top:12px }
footer { padding:18px 26px; background:#fafbf9; border-top:1px solid #dbdfd5; margin-top:auto }
.pair button, .pair a { border:0; color:#19483e; background:none; font:inherit; border-radius:10px; cursor:pointer; padding:0 }
.pair .soft { background:#eff4f1; padding:9px 14px }
.pair .primary { padding:12px 23px; margin-left:auto; display:inline-flex; align-items:center; gap:14px }
.primary::after { content:'→'; font-size:17px; line-height:1 }
.pair .primary:enabled:hover { background:#276957 }
.pair button:disabled { opacity:.48; cursor:default }
.pair .brown { color:#93572f }
.warn { color:#a94329 }
.source, .config .inside { padding:23px 3.8% }
.source { display:flex; flex-direction:column; gap:20px }
.methods { display:flex; padding:4px; border-radius:12px; background:#f0f3f0; gap:4px }
.methods button { flex:1; padding:9px 4px }
.methods button[aria-pressed=true] { background:#fff; box-shadow:0 2px 7px #143f3217; font-weight:600 }
.inside .drop, .inside .manual { flex:1; display:flex; flex-direction:column }
.inside .drop { justify-content:center; align-items:center; gap:14px; background:linear-gradient(130deg,#f5faf7,#faf9f4); border:1px dashed #94b8a8; border-radius:14px; padding:20px; min-height:250px; text-align:center; position:relative; transition:border-color .2s }
.drop input { opacity:0; cursor:pointer; position:absolute; inset:0; width:100%; height:100% }
.drop svg { width:52px; padding:12px; background:#e3efe8; color:#174d42; border-radius:16px }
.drop strong { font-size:18px; overflow-wrap:anywhere; max-width:100% }
.drop small { font-weight:400 }
.inside .drop:is(:hover,:focus-within,.dragging) { border-color:#174d42; background:#eef6f0 }
.inside .short { min-height:165px }
.batch-row { padding:9px 0; overflow-wrap:anywhere; border-top:1px solid #dbe3de }
.manual textarea { flex:1 }
.bounds { margin:16px 0 }
.bounds label { display:flex; gap:6px; align-items:center }
.inside .bounds input[type=number] { width:94px; margin:0 }
.reason-preview { background:#f3f7f4; padding:16px; border:0; border-radius:12px; min-height:70px; max-height:30vh; overflow:auto; white-space:pre-wrap; overflow-wrap:anywhere; font:15px/1.9 'Microsoft YaHei',sans-serif }
.config .reason-preview { max-height:44vh }
.columns { display:grid; grid-template-columns:1fr 1fr; gap:12px }
.people { display:flex; flex-wrap:wrap; gap:8px; margin-top:8px }
.people button { padding:10px 14px; border:1px solid #d5e0da }
.people button:enabled:hover, .people button[aria-pressed=true] { background:#e5f0ea; border-color:#669c8a }
.flow > .card { margin-top:28px }
.document-technical { font-size:13px; overflow-wrap:anywhere }
@media(max-width:990px) {
  .pair, .config { grid-template-columns:minmax(0,1fr); min-height:0 }
  .inside, header, footer, .config .inside { padding:18px }
  .create-page .flow-hero { padding:18px 4% }
}
@media(max-width:600px) {
  .create-page .flow-hero { display:flex; align-items:flex-start; flex-direction:column; gap:18px }
  .flow { padding-top:16px }
  ol { justify-content:space-between; width:100% }
  li { flex-direction:column; font-size:12px; gap:4px }
  li + li { margin:0; border:none; padding:0 }
  li span { width:28px; height:28px; font-size:15px }
  .columns { grid-template-columns:1fr }
  .inside .bounds input[type=number] { width:74px; padding:6px }
  .pair .primary { padding:11px 15px }
  footer small { order:-1; width:100% }
  .drop strong { font-size:16px }
}
</style>
