<script setup lang="ts">
import { reportReadError, reportWriteError } from '@/utils/writeFeedback'
import { computed, onMounted, ref } from 'vue'
import { api, errorMessage } from '@/api/client'
import type { GuidePreview, GuideRelationRule, GuideVersion, PageView, RuleSet } from '@/api/types'
import PageHeader from '@/components/PageHeader.vue'
import LoadError from '@/components/LoadError.vue'
import { toastError, toastOk } from '@/stores/toast'
import { formatDate } from '@/utils/task'
import { retryKey } from '@/utils/retryKey'

interface VersionPage extends PageView<GuideVersion> { activeVersionId?: string | null }

const versions = ref<GuideVersion[]>([])
const current = ref<RuleSet | null>(null)
const loading = ref(true)
const error = ref('')
const loaded = ref(false)
const busy = ref(false)
const page = ref(1)
const pageSize = 20
const total = ref(0)
const state = ref('')
const versionCode = ref('')
const payloadText = ref('')
const showEditor = ref(false)
const selectedFile = ref<File | null>(null)
const preview = ref<GuidePreview | null>(null)
const confirmed = ref(false)
const registerRequest = retryKey()
const activateRequest = retryKey()

const structure = computed(() => {
  try {
    const value = JSON.parse(payloadText.value)
    if (Array.isArray(value.sections) && Array.isArray(value.labels) && Array.isArray(value.relationRules)) return value
  } catch { /* Wait for the editor to contain valid JSON. */ }
  return null
})

async function load(saved = '') {
  loading.value = true
  try {
    const params = new URLSearchParams({ page: String(page.value), pageSize: String(pageSize) })
    if (state.value) params.set('state', state.value)
    const result = await api.get<VersionPage>(`/guides?${params}`)
    current.value = result.activeVersionId ? await api.get<RuleSet>('/guides/active') : null
    versions.value = result.items
    total.value = result.total
    loaded.value = true
    error.value = ''
    if (saved) toastOk(saved)
  } catch (e) {
    error.value = reportReadError(e, saved)
  } finally {
    loading.value = false
  }
}

function selectFile(event: Event) {
  selectedFile.value = (event.target as HTMLInputElement).files?.[0] ?? null
  preview.value = null
  confirmed.value = false
}

function fileForm(file: File) {
  const form = new FormData()
  form.append('file', file)
  return form
}

async function previewFile() {
  const file = selectedFile.value
  if (!file) return
  busy.value = true
  try {
    const result = await api.post<GuidePreview>('/guides/import-preview', fileForm(file))
    if (file !== selectedFile.value) return
    preview.value = result
    versionCode.value = result.suggestedVersion ?? ''
    confirmed.value = false
    if (payloadText.value) return
    const template = await api.get<{ sections: unknown[]; labels: unknown[]; relationRules: GuideRelationRule[] }>(
      '/guides/import-template')
    payloadText.value = JSON.stringify(current.value ? {
      sections: current.value.sections.map(({ sectionKey, title, body, exampleRef }) =>
        ({ sectionKey, title, body, exampleRef })),
      labels: current.value.labels.map(({ code, baseType, proposition, sectionKey, definition }) =>
        ({ code, baseType, proposition, sectionKey, definition })),
      relationRules: current.value.relationRules?.length ? current.value.relationRules : template.relationRules
    } : template, null, 2)
  } catch (e) {
    toastError(errorMessage(e))
  } finally {
    busy.value = false
  }
}

async function register() {
  if (busy.value) return
  if (!selectedFile.value || !preview.value || !structure.value || !confirmed.value) return
  busy.value = true
  try {
    const { sections, labels, relationRules } = structure.value
    const input = {
      versionCode: versionCode.value.trim(), previewHash: preview.value.sourceHash,
      confirmed: true, sections, labels, relationRules
    }
    const form = fileForm(selectedFile.value)
    form.append('data', new Blob([JSON.stringify(input)], { type: 'application/json' }))
    await api.post<GuideVersion>('/guides', form, {
      idempotencyKey: registerRequest.forRequest([preview.value.originalName, input])
    })
    registerRequest.clear()
    showEditor.value = false
    selectedFile.value = null
    preview.value = null
    confirmed.value = false
    payloadText.value = ''
    state.value = 'DRAFT'
    page.value = 1
    await load('指南草稿已登记')
  } catch (e) {
    reportWriteError(e)
  } finally {
    busy.value = false
  }
}

async function activate(version: GuideVersion) {
  if (busy.value) return
  if (!confirm(`启用指南版本 ${version.versionCode}？已开始任务仍引用原版本。`)) return
  busy.value = true
  try {
    await api.post(`/guides/${version.id}/activate`, {}, {
      ifMatch: version.revision, idempotencyKey: activateRequest.forRequest([version.id, version.revision])
    })
    activateRequest.clear()
    await load('指南版本已启用')
  } catch (e) {
    reportWriteError(e)
  } finally {
    busy.value = false
  }
}

async function copyHash(value: string) {
  try { await navigator.clipboard.writeText(value); toastOk('哈希已复制') }
  catch { toastError('复制失败，可从详情中选择复制') }
}

onMounted(load)
</script>

<template>
  <PageHeader
    title="指南版本"
    subtitle="启用新版本仅影响新建任务，已有任务保持原版本。"
    :breadcrumbs="[{ label: '首页', to: '/' }, { label: '系统管理' }, { label: '指南版本' }]"
  >
    <template #actions>
      <button type="button" class="btn btn-primary sm" :disabled="loading || !!error" @click="showEditor = !showEditor">导入指南源文件</button>
    </template>
  </PageHeader>

  <LoadError :error="error" :stale="loaded" :loading="loading" @retry="load" />

  <div v-if="loading" class="empty">加载中…</div>
  <template v-else-if="!error || loaded">
    <section v-if="showEditor" class="card">
      <div class="card-head"><h2>导入与核对</h2></div>
      <label class="fld">
        指南源文件（TXT、DOCX 或含文本层的 PDF）
        <input type="file" accept=".txt,.docx,.pdf" :disabled="busy" @change="selectFile" />
      </label>
      <button type="button" class="btn btn-primary sm" :disabled="busy || !selectedFile" @click="previewFile">预览原文</button>
      <template v-if="preview">
        <details open class="source-preview mt">
          <summary>{{ preview.originalName }} · {{ preview.parseNote }}</summary>
          <pre>{{ preview.text }}</pre>
          <p v-if="preview.truncated" class="note">预览仅显示文件前 60,000 字符。可对照本地文件继续核对。</p>
          <p v-for="warning in preview.warnings" :key="warning" class="note">{{ warning }}</p>
        </details>
        <label class="fld mt">
          版次编号
          <input v-model="versionCode" maxlength="32" @input="confirmed = false" />
        </label>
        <label class="fld">
          章节、标签字典和关系规则（JSON）
          <textarea v-model="payloadText" rows="12" class="mono" @input="confirmed = false"></textarea>
        </label>
        <p v-if="structure" class="note" role="status">{{ structure.sections.length }} 节 · {{ structure.labels.length }} 个标签 · {{ structure.relationRules.length }} 种关系</p>
        <p v-else class="note" role="status">请输入包含 sections、labels 和 relationRules 的 JSON。</p>
        <label class="chk"><input v-model="confirmed" type="checkbox" />我已对照源文件核对版次、章节、标签和关系规则</label>
        <div class="row mt-sm">
          <button type="button" class="btn btn-primary sm" :disabled="busy || !versionCode.trim() || !structure || !confirmed" @click="register">登记草稿</button>
          <button type="button" class="btn btn-ghost sm" :disabled="busy" @click="showEditor = false">取消</button>
        </div>
      </template>
    </section>

    <section class="card">
      <div class="card-head">
        <h2>已登记版本</h2>
        <span class="spacer"></span>
        <label class="fld inline">状态
          <select v-model="state" @change="page = 1; load()">
            <option value="">全部</option><option value="ACTIVE">当前生效</option>
            <option value="DRAFT">待启用草稿</option><option value="ARCHIVED">历史归档</option>
          </select>
        </label>
        <span class="note">共 {{ total }} 个版本</span>
      </div>
      <div class="table-wrap">
        <table class="tbl">
          <thead><tr><th>版次</th><th>状态</th><th>生效时间</th><th>来源</th><th>操作</th></tr></thead>
          <tbody>
            <tr v-for="version in versions" :key="version.id">
              <td><router-link :to="`/guide?version=${version.id}`">{{ version.versionCode }}</router-link></td>
              <td>
                <span :class="version.state === 'ACTIVE' ? 'chip chip-ok' : 'pill pill-off'">{{ version.state === 'ACTIVE' ? '当前生效' : version.state === 'DRAFT' ? '待启用草稿' : '历史归档' }}</span>
              </td>
              <td class="note">{{ formatDate(version.effectiveAt) }}</td>
              <td>
                <a v-if="version.sourceName" :href="`/api/v1/guides/${version.id}/source`" download>{{ version.sourceName }}</a>
                <details class="technical-details"><summary>来源校验</summary><code>{{ version.sourceHash }}</code><button type="button" class="btn-mini" @click="copyHash(version.sourceHash)">复制哈希</button></details>
              </td>
              <td>
                <button v-if="version.state === 'DRAFT'" type="button" class="btn-mini" :disabled="busy || loading || !!error" @click="activate(version)">启用</button>
                <router-link v-else :to="`/guide?version=${version.id}`">查看</router-link>
              </td>
            </tr>
          </tbody>
        </table>
      </div>
      <nav v-if="total > pageSize" class="row tight mt-sm" aria-label="指南版本分页">
        <button type="button" class="btn-mini" :disabled="page === 1" @click="page--; load()">上一页</button>
        <span class="note">{{ page }} / {{ Math.ceil(total / pageSize) }}</span>
        <button type="button" class="btn-mini" :disabled="page * pageSize >= total" @click="page++; load()">下一页</button>
      </nav>
    </section>

    <section v-if="current" class="card">
      <div class="card-head">
        <h2>当前生效章节：{{ current.versionCode }}</h2>
        <span class="spacer"></span>
        <span class="note">{{ current.sections.length }} 节 · {{ current.labels.length }} 个叶标签</span>
      </div>
      <div class="table-wrap">
        <table class="tbl">
          <thead><tr><th>章节标题</th><th>查看</th></tr></thead>
          <tbody>
            <tr v-for="section in current.sections" :key="section.sectionKey">
              <td>{{ section.title }}</td>
              <td><router-link :to="`/guide?version=${current.versionId}#guide-${section.sectionKey}`">阅读正文</router-link></td>
            </tr>
          </tbody>
        </table>
      </div>
    </section>
  </template>
</template>

<style scoped>
.source-preview {
  border-block: 1px solid var(--line);
  padding-block: 12px;
}

.source-preview summary {
  cursor: pointer;
}

.source-preview pre {
  max-height: 22rem;
  overflow: auto;
  white-space: pre-wrap;
  overflow-wrap: anywhere;
  font: 16px/1.7 var(--font-serif);
}
</style>
