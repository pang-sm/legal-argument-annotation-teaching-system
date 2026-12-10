<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { api, errorMessage } from '@/api/client'
import type { GuideVersion, RuleSet } from '@/api/types'
import PageHeader from '@/components/PageHeader.vue'
import LoadError from '@/components/LoadError.vue'
import { toastError, toastOk } from '@/stores/toast'
import { formatDate } from '@/utils/task'

const versions = ref<GuideVersion[]>([])
const current = ref<RuleSet | null>(null)
const loading = ref(true)
const error = ref('')
const loaded = ref(false)
const busy = ref(false)
const versionCode = ref('')
const payloadText = ref('')
const showEditor = ref(false)
const payloadSummary = computed(() => {
  try {
    const value = JSON.parse(payloadText.value)
    return Array.isArray(value.sections) && Array.isArray(value.labels)
      ? `结构预检：${value.sections.length} 节 · ${value.labels.length} 个标签；完整规则由服务端校验。` : '需要 sections 与 labels 数组。'
  } catch { return 'JSON 尚未解析成功，请检查格式。' }
})
async function copyHash(value: string) {
  try { await navigator.clipboard.writeText(value); toastOk('哈希已复制') }
  catch { toastError('复制失败，可从详情中选择复制') }
}

async function load() {
  loading.value = true
  try {
    const loadedVersions = await api.get<GuideVersion[]>('/guides')
    const loadedCurrent = loadedVersions.some(version => version.state === 'ACTIVE')
      ? await api.get<RuleSet>('/guides/active') : null
    versions.value = loadedVersions
    current.value = loadedCurrent
    loaded.value = true
    error.value = ''
  } catch (e) {
    error.value = errorMessage(e)
    toastError(error.value)
  } finally {
    loading.value = false
  }
}

function startClone() {
  if (!current.value) return
  versionCode.value = current.value.versionCode + '-rev'
  payloadText.value = JSON.stringify(
    {
      sourceText: current.value.versionCode,
      sections: current.value.sections.map((section) => ({
        sectionKey: section.sectionKey,
        title: section.title,
        body: section.body,
        exampleRef: section.exampleRef
      })),
      labels: current.value.labels.map((label) => ({
        code: label.code,
        baseType: label.baseType,
        proposition: label.proposition,
        sectionKey: label.sectionKey,
        definition: label.definition
      }))
    },
    null,
    2
  )
  showEditor.value = true
}

async function register() {
  busy.value = true
  try {
    const parsed = JSON.parse(payloadText.value)
    const version = await api.post<GuideVersion>('/admin/guides', {
      versionCode: versionCode.value,
      sourceText: parsed.sourceText ?? versionCode.value,
      sections: parsed.sections,
      labels: parsed.labels
    })
    toastOk('新版本已登记（草稿状态）')
    await load()
    await api.post(`/admin/guides/${version.id}/activate`, {})
    toastOk('新版本已启用；已开始任务继续引用原版本')
    await load()
  } catch (e) {
    toastError(e instanceof SyntaxError ? 'JSON 格式不正确' : errorMessage(e))
  } finally {
    busy.value = false
  }
}

async function activate(version: GuideVersion) {
  if (!confirm(`启用指南版本 ${version.versionCode}？已开始任务仍引用原版本。`)) return
  busy.value = true
  try {
    await api.post(`/admin/guides/${version.id}/activate`, {})
    toastOk('版本已启用')
    await load()
  } catch (e) {
    toastError(errorMessage(e))
  } finally {
    busy.value = false
  }
}

onMounted(load)
</script>

<template>
  <PageHeader
    title="指南版本"
    subtitle="启用新版本只影响后续选择；已开始任务继续绑定原版本。导入失败或规则不完整时，上一有效版本保持不变。"
    :breadcrumbs="[{ label: '首页', to: '/' }, { label: '系统管理' }, { label: '指南版本' }]"
  >
    <template #actions>
      <button type="button" class="btn btn-primary sm" :disabled="!current || loading || !!error" @click="startClone">基于当前版本登记新版本</button>
    </template>
  </PageHeader>

  <LoadError :error="error" :stale="loaded" :loading="loading" @retry="load" />

  <div v-if="loading" class="empty">加载中…</div>
  <template v-else-if="!error || loaded">
    <section class="card">
      <div class="card-head">
        <h2>已登记版本</h2>
        <span class="spacer"></span>
        <span class="note">共 {{ versions.length }} 个版本</span>
      </div>
      <div class="table-wrap">
        <table class="tbl">
          <thead><tr><th>版次</th><th>状态</th><th>生效时间</th><th>来源哈希</th><th style="width: 100px">操作</th></tr></thead>
          <tbody>
            <tr v-for="version in versions" :key="version.id">
              <td><b>{{ version.versionCode }}</b></td>
              <td>
                <span :class="version.state === 'ACTIVE' ? 'chip chip-ok' : 'pill pill-off'">{{ version.state === 'ACTIVE' ? '当前生效' : version.state === 'DRAFT' ? '待启用草稿' : '历史归档' }}</span>
              </td>
              <td class="note">{{ formatDate(version.effectiveAt) }}</td>
              <td><details class="technical-details"><summary>来源与校验</summary><code>{{ version.sourceHash }}</code><button type="button" class="btn-mini" @click="copyHash(version.sourceHash)">复制哈希</button></details></td>
              <td>
                <button v-if="version.state !== 'ACTIVE'" type="button" class="btn-mini" :disabled="busy || loading || !!error" @click="activate(version)">
                  启用
                </button>
                <span v-else class="note">当前生效</span>
              </td>
            </tr>
          </tbody>
        </table>
      </div>
    </section>

    <section v-if="showEditor" class="card">
      <div class="card-head"><h2>高级维护：登记结构化规则</h2></div>
      <p>登记并启用新版本；校验失败不影响当前版本，已开始任务继续绑定原版本。</p>
      <label class="fld">
        版次编号
        <input v-model="versionCode" />
      </label>
      <label class="fld">
        章节与标签字典（JSON）
        <textarea v-model="payloadText" rows="14" class="mono"></textarea>
      </label>
      <p role="status">{{ payloadSummary }}</p>
      <div class="row">
        <button type="button" class="btn btn-primary sm" :disabled="busy || !versionCode" @click="register">登记并启用</button>
        <button type="button" class="btn btn-ghost sm" @click="showEditor = false">取消</button>
      </div>
      <p class="note mt">
        新标签必须进入新指南版本；启用后旧任务仍按原版本解释。不得直接改写已提交快照引用的规则。
      </p>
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
