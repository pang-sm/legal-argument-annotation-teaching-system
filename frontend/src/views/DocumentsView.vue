<script setup lang="ts">
import { reportReadError, reportWriteError } from '@/utils/writeFeedback'
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { api, errorMessage } from '@/api/client'
import type { CaseMetadata, GuideVersion, ImportResult, TaskView } from '@/api/types'
import PageHeader from '@/components/PageHeader.vue'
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
const metadata = reactive<CaseMetadata>({})
const busy = ref(false)
const imported = ref<ImportResult | null>(null)
const importPanelOpen = ref(true)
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
watch([scopeStart, scopeEnd], () => { scopeId.value = null })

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

const canCreate = computed(() => {
  if (optionsLoading.value || optionsError.value) return false
  if (!scopeId.value || !taskForm.guideVersionId || !taskForm.adjudicatorId) return false
  if (taskForm.kind === 'FORMAL') {
    return taskForm.annotatorIds.length >= 2 && !taskForm.annotatorIds.includes(taskForm.adjudicatorId)
  }
  return taskForm.annotatorIds.length >= 1
})

function onFileChange(event: Event) {
  const target = event.target as HTMLInputElement
  form.file = target.files?.[0] ?? null
  if (form.file && !form.title) {
    form.title = form.file.name.replace(/\.[^.]+$/, '')
  }
}

function metadataPayload(): string {
  return JSON.stringify(metadata)
}

async function doImport() {
  if (busy.value) return
  busy.value = true
  try {
    const data = new FormData()
    data.append('documentType', form.documentType)
    data.append('title', form.title || '未命名文书')
    data.append('answerPublic', String(form.answerPublic))
    data.append('metadata', metadataPayload())
    if (form.sourceUri.trim()) data.append('sourceUri', form.sourceUri.trim())
    if (form.redactionScope.trim()) data.append('redactionScope', form.redactionScope.trim())
    if (form.redactionNote.trim()) data.append('redactionNote', form.redactionNote.trim())
    if (form.file) {
      data.append('file', form.file)
    } else if (form.text.trim()) {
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
  importPanelOpen.value = false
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
  if (!imported.value) return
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
    toastOk('裁判理由范围已确认，可以创建任务')
  } catch (e) {
    reportWriteError(e)
  } finally {
    busy.value = false
  }
}

async function createTask() {
  if (busy.value) return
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
  <PageHeader
    title="文书与任务"
    subtitle="支持 TXT / DOCX / 文本型 PDF（不含扫描件），导入后需人工确认裁判理由范围。"
    :breadcrumbs="[{ label: '首页', to: '/' }, { label: '文书与任务' }]"
  />

  <div class="workflow-steps" aria-label="创建流程进度">
    <div class="workflow-step" :class="imported ? 'done' : 'active'">
      <span class="workflow-step-num">1</span>
      <span>导入文书与案件信息</span>
    </div>
    <div class="workflow-step" :class="scopeId ? 'done' : imported ? 'active' : ''">
      <span class="workflow-step-num">2</span>
      <span>确认裁判理由范围</span>
    </div>
    <div class="workflow-step" :class="scopeId ? 'active' : ''">
      <span class="workflow-step-num">3</span>
      <span>分配成员并创建任务</span>
    </div>
  </div>

  <LoadError :error="optionsError" :stale="optionsLoaded" :loading="optionsLoading" @retry="loadOptions" />
  <div v-if="optionsLoading" class="empty">加载指南与任务成员选项…</div>

  <div class="doc-flow">
    <!-- 阶段 1：导入文书（完成后自动收起为摘要条，按需展开重新导入） -->
    <section class="card doc-stage-card" :class="{ 'stage-compact': imported && !importPanelOpen }">
      <div class="card-head">
        <h2>① 导入文书</h2>
        <template v-if="imported && !importPanelOpen">
          <span class="pill pill-ok">已导入</span>
          <span class="stage-summary-text">{{ imported.title }} · {{ docTypeLabel(form.documentType) }}</span>
          <span class="spacer"></span>
          <button type="button" class="btn-mini" @click="importPanelOpen = true">重新导入</button>
        </template>
        <template v-else-if="imported">
          <span class="spacer"></span>
          <button type="button" class="btn-mini" @click="importPanelOpen = false">收起</button>
        </template>
      </div>

      <div v-if="!imported || importPanelOpen" class="card-body">
        <div class="form-grid">
          <label class="fld">
            文书类别
            <select v-model="form.documentType">
              <option value="ORDINARY">普通裁判文书</option>
              <option value="GUIDING">指导性案例</option>
              <option value="REFERENCE">参考案例</option>
            </select>
          </label>
          <label class="fld">
            标题
            <input v-model="form.title" placeholder="用于任务列表展示" />
          </label>
        </div>

        <label class="fld">
          上传文件（TXT / DOCX / 文本型 PDF）
          <input type="file" accept=".txt,.docx,.pdf" @change="onFileChange" />
        </label>
        <label class="fld">
          或直接粘贴正文
          <textarea v-model="form.text" rows="5" placeholder="也可以直接粘贴裁判文书正文"></textarea>
        </label>

        <label class="chk">
          <input v-model="form.answerPublic" type="checkbox" />
          已公开标准答案（仅限 DEMO 示范与教学，不可建正式盲标任务）
        </label>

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

        <button type="button" class="btn btn-primary mt" :disabled="busy" @click="doImport">导入并识别范围</button>
      </div>
    </section>

    <!-- 阶段 2：确认裁判理由范围（导入后展开，未导入仅占单行提示） -->
    <section class="card doc-stage-card" :class="{ 'stage-pending': !imported }">
      <div class="card-head">
        <h2>② 确认裁判理由范围</h2>
        <span v-if="!imported" class="note">完成第 ① 步导入后展开</span>
        <template v-else>
          <span v-if="scopeId" class="pill pill-ok">范围已确认</span>
          <span class="spacer"></span>
          <span class="note">{{ imported.parseNote }} · 正文 {{ imported.textLengthCp }} 码点</span>
        </template>
      </div>

      <div v-if="imported" class="card-body">
        <div v-if="imported.warnings.length" class="alert alert-warn">
          <b>范围识别提示</b>
          <div v-for="(warning, index) in imported.warnings" :key="index">{{ warning }}</div>
        </div>
        <p v-if="imported.candidateBasis" class="note">{{ imported.candidateBasis }}</p>

        <div class="form-grid mt">
          <label class="fld">
            范围起始（码点）
            <input v-model.number="scopeStart" type="number" min="0" :max="imported.textLengthCp - 1" :disabled="busy" />
          </label>
          <label class="fld">
            范围结束（码点，不含）
            <input v-model.number="scopeEnd" type="number" :min="scopeStart + 1" :max="imported.textLengthCp" :disabled="busy" />
          </label>
        </div>

        <div class="row tight mb-sm">
          <h4 style="margin: 0">理由正文预览</h4>
          <span class="spacer"></span>
          <span class="note">当前选区 {{ Math.max(0, scopeEnd - scopeStart) }} 码点</span>
        </div>
        <p v-if="beforeReason" class="reason-context reason-before"><span>选区起点前文</span>{{ beforeReason }}</p>
        <div class="text-frame reason-preview">{{ reasonPreview || '（当前范围为空）' }}</div>
        <p v-if="afterReason" class="reason-context reason-after"><span>选区终点后文</span>{{ afterReason }}</p>

        <div class="row mt">
          <button type="button" class="btn btn-primary" :disabled="busy || scopeEnd <= scopeStart" @click="confirmScope">
            确认该范围
          </button>
          <span v-if="scopeId" class="pill pill-ok">范围已确认</span>
          <span class="spacer"></span>
          <span class="note">{{ imported.answerPublic ? '公开答案案例仅可建立 DEMO 任务' : '可建立正式或 DEMO 任务' }}</span>
        </div>
      </div>
    </section>

    <!-- 阶段 3：创建任务（范围确认后展开，未就绪仅占单行提示） -->
    <section class="card doc-stage-card" :class="{ 'stage-pending': !scopeId }">
      <div class="card-head">
        <h2>③ 创建任务</h2>
        <span v-if="!scopeId" class="note">确认裁判理由范围后即可创建任务</span>
        <template v-else>
          <span class="spacer"></span>
          <span class="pill pill-ok">范围已就绪</span>
        </template>
      </div>

      <div v-if="scopeId" class="card-body">
        <div class="form-grid">
          <label class="fld">
            任务名称
            <input v-model="taskForm.name" />
          </label>
          <label class="fld">
            指南版本
            <select v-model="taskForm.guideVersionId">
              <option v-for="version in guideVersions" :key="version.id" :value="version.id">
                {{ version.versionCode }}（{{ version.state === 'ACTIVE' ? '当前生效' : version.state === 'DRAFT' ? '待启用草稿' : '历史归档' }}）
              </option>
            </select>
          </label>
          <label class="fld">
            任务性质
            <select v-model="taskForm.kind">
              <option value="FORMAL" :disabled="!canFormal">正式任务（双人独立标注）</option>
              <option value="DEMO">DEMO 示范任务（单人准备 + 人工审核发布）</option>
            </select>
          </label>
          <label class="fld">
            指定裁定者
            <select v-model="taskForm.adjudicatorId">
              <option value="">请选择</option>
              <option v-for="user in adjudicators" :key="user.id" :value="user.id">
                {{ user.displayName }}
              </option>
            </select>
          </label>
        </div>

        <h4>标注员分配</h4>
        <p class="note">正式任务需至少 2 名标注员，且裁定者不得兼任。</p>
        <div class="member-list">
          <label v-for="user in annotators" :key="user.id" class="member-row" style="cursor: pointer">
            <input
              type="checkbox"
              :checked="taskForm.annotatorIds.includes(user.id)"
              @change="toggleAnnotator(user.id)"
            />
            <b>{{ user.displayName }}</b>

            <span class="spacer"></span>
            <span v-if="taskForm.adjudicatorId === user.id" class="pill pill-err">同时被选为裁定者（正式任务禁止兼任）</span>
          </label>
        </div>

        <div class="row">
          <button type="button" class="btn btn-primary" :disabled="busy || !canCreate" @click="createTask">创建任务</button>
          <span class="note">
            已选标注员 {{ taskForm.annotatorIds.length }} 人
            <template v-if="taskForm.kind === 'FORMAL'">（正式任务至少 2 人）</template>
          </span>
        </div>
      </div>
    </section>
  </div>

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
</template>

<style scoped>
.doc-flow {
  display: flex;
  flex-direction: column;
  gap: 14px;
}

.doc-stage-card {
  margin-bottom: 0;
}

.doc-stage-card.stage-pending,
.doc-stage-card.stage-compact {
  padding: 14px 22px;
  background: var(--surface-2);
}

.doc-stage-card.stage-pending .card-head,
.doc-stage-card.stage-compact .card-head {
  margin-bottom: 0;
  padding-bottom: 0;
  border-bottom: 0;
}

.doc-stage-card.stage-pending .card-head h2 {
  color: var(--ink-3);
  font-weight: 500;
}

.stage-summary-text {
  font-size: 15px;
  color: var(--ink-2);
  overflow-wrap: anywhere;
}

.metadata-details { padding: 14px 16px; }
.metadata-details summary { font-size: 15px; cursor: pointer; }
.metadata-details[open] summary { margin-bottom: 14px; }
.reason-context { margin: 10px 0; padding: 12px 16px; background: var(--surface-2); color: var(--ink-2); font-family: var(--font-serif); font-size: 16px; line-height: 1.85; border-radius: var(--radius-xs); overflow-wrap: anywhere; }
.reason-context span { display: block; font-family: var(--font); color: var(--ink-3); font-size: 14px; margin-bottom: 4px; }
.reason-preview { max-height: 320px; font-family: var(--font-serif); font-size: 17px; line-height: 1.9; white-space: pre-wrap; }
.document-technical { font-size: 14px; }
.document-technical summary { cursor: pointer; white-space: nowrap; }
.document-technical code { display: block; margin-top: 8px; overflow-wrap: anywhere; font-size: 14px; }
.member-row b, .member-row .mono { font-size: 15px; }
</style>
