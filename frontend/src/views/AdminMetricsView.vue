<script setup lang="ts">
import { reportReadError, reportWriteError } from '@/utils/writeFeedback'
import { onMounted, ref } from 'vue'
import { api, errorMessage } from '@/api/client'
import type { MetricDefinition } from '@/api/types'
import PageHeader from '@/components/PageHeader.vue'
import LoadError from '@/components/LoadError.vue'
import StatusBanner from '@/components/StatusBanner.vue'
import { toastOk } from '@/stores/toast'

const definitions = ref<MetricDefinition[]>([])
const loading = ref(true)
const error = ref('')
const loaded = ref(false)
const busy = ref(false)
const activeDefinition = ref<MetricDefinition | null>(null)
const emptyApproval = () => ({ approvalEvidence: '', approvedBy: '', approvedOn: '', periodPolicy: '', thresholdPolicy: '' })
const approval = ref(emptyApproval())
const approved = (definition: MetricDefinition) => definition.state === 'CONFIRMED' && !!definition.approvalEvidence
const structured = (definition: MetricDefinition) => ['ELEMENT', 'RELATION'].includes(definition.stage)
const stageLabel = (definition: MetricDefinition) => {
  if (definition.stage === 'ELEMENT') return '要素标注'
  if (definition.stage === 'RELATION') return '关系结构'
  return ['SCOPING', 'SEGMENTATION'].includes(definition.stage) ? '统一切割' : definition.stage
}
const proposal = ref({ versionCode: '', algorithmCode: '' })
const ranges = ref({ definitionId: '', startA: '', endA: '', startB: '', endB: '' })
interface Summary {
  sampleCount: number
  scoredCount: number
  meanValue: number | null
}
interface Period {
  start: string
  end: string
  approved: Summary
  candidate: Summary
}
const periodComparison = ref<Period[]>([])
const periodError = ref('')
const periodLoading = ref(false)

function describeSummary(summary: Summary) {
  const result = summary.meanValue == null ? '无可计算值' : `均值 ${(summary.meanValue * 100).toFixed(2)}%`
  return `${result} · 有值 ${summary.scoredCount} / ${summary.sampleCount} 条`
}

function showApproval(definition: MetricDefinition) {
  approval.value = emptyApproval()
  activeDefinition.value = definition
}

async function load(saved = '') {
  loading.value = true
  try {
    definitions.value = await api.get<MetricDefinition[]>('/admin/metric-definitions')
    loaded.value = true
    error.value = ''
    if (saved) toastOk(saved)
  } catch (e) {
    error.value = reportReadError(e, saved)
  } finally {
    loading.value = false
  }
}

async function registerApproval() {
  if (busy.value) return
  if (!activeDefinition.value || loading.value || error.value) return
  busy.value = true
  try {
    await api.post(`/admin/metric-definitions/${activeDefinition.value.id}/confirm`, approval.value)
    activeDefinition.value = null
    await load('已登记书面批准依据')
  } catch (e) {
    reportWriteError(e)
  } finally {
    busy.value = false
  }
}

async function registerProposal() {
  if (busy.value) return
  busy.value = true
  try {
    await api.post('/admin/metric-definitions', proposal.value)
    proposal.value = { versionCode: '', algorithmCode: '' }
    await load('已登记候选口径')
  } catch (e) {
    reportWriteError(e)
  } finally {
    busy.value = false
  }
}

async function comparePeriods() {
  periodLoading.value = true
  periodComparison.value = []
  periodError.value = ''
  try {
    const query = new URLSearchParams(ranges.value)
    periodComparison.value = await api.get<Period[]>(`/admin/metric-periods?${query}`)
  } catch (e) {
    periodError.value = errorMessage(e)
  } finally {
    periodLoading.value = false
  }
}

onMounted(load)
</script>

<template>
  <PageHeader
    title="一致性口径核验与批准"

    :breadcrumbs="[{ label: '首页', to: '/' }, { label: '系统管理' }, { label: '一致性口径' }]"
  >
    <template #actions><button type="button" class="btn btn-ghost sm" :disabled="loading" @click="load()">刷新</button></template>
  </PageHeader>

  <StatusBanner kind="info" title="正式统一确认门槛">
    双人正式统一切割须使用书面批准口径且精确比率严格大于 80%；三人及以上通过口径待批准。
  </StatusBanner>

  <LoadError :error="error" :stale="loaded" :loading="loading" @retry="load" />

  <div v-if="loading" class="empty">加载中…</div>
  <section v-else-if="!error || loaded" class="card">
    <div class="card-head">
      <h2>指标定义</h2>
    </div>
    <div v-if="definitions.length === 0" class="empty">尚未登记任何口径。</div>
    <div v-else class="table-wrap">
      <table class="tbl">
        <thead>
          <tr><th>口径名称与编码</th><th>适用阶段</th><th>计算详情</th><th>批准状态</th><th>操作</th></tr>
        </thead>
        <tbody>
          <tr v-for="definition in definitions" :key="definition.id">
            <td class="mono"><b>{{ definition.versionCode }}</b></td>
            <td>{{ stageLabel(definition) }}</td>
            <td><details><summary>公式与缺失值策略</summary><p>{{ definition.formula }}</p><p>{{ definition.missingPolicy }}</p><p>计算单位：{{ definition.unit }}</p></details></td>
            <td>
              <span :class="approved(definition) ? 'chip chip-ok' : 'pill pill-demo'">
                {{ approved(definition) ? '已批准生效' : definition.state === 'RETIRED' ? '已停用' : '候选口径待书面批准' }}
              </span>
              <details v-if="approved(definition)" class="mt-sm">
                <summary>批准依据</summary>
                <p>批准人 {{ definition.approvedBy }} · {{ definition.approvedOn }}</p>
                <p style="white-space: pre-line">{{ definition.approvalEvidence }}</p>
              </details>
            </td>
            <td>
              <button
                v-if="!approved(definition) && definition.state !== 'RETIRED' && (definition.algorithmCode === 'BOUNDARY_JACCARD_V1' || structured(definition))"
                type="button"
                class="btn-mini btn-mini-warn"
                :disabled="busy || loading || !!error"
                @click="showApproval(definition)"
              >
                登记书面批准
              </button>
              <span v-else class="note">—</span>
            </td>
          </tr>
        </tbody>
      </table>
    </div>
    <form v-if="activeDefinition" class="info-box mt" @submit.prevent="registerApproval">
      <h3>登记 {{ activeDefinition.versionCode }} 的书面批准</h3>
      <label class="fld">领域批准人<input v-model.trim="approval.approvedBy" required></label>
      <label class="fld">批准日期<input v-model="approval.approvedOn" type="date" required></label>
      <label class="fld">书面依据<textarea v-model.trim="approval.approvalEvidence" rows="3" required></textarea></label>
      <template v-if="structured(activeDefinition)">
        <label class="fld">获批周期口径<input v-model.trim="approval.periodPolicy" required></label>
        <label class="fld">获批阈值口径<input v-model.trim="approval.thresholdPolicy" required></label>
      </template>
      <div class="row">
        <button type="submit" class="btn btn-primary sm" :disabled="busy || loading || !!error">保存批准记录</button>
        <button type="button" class="btn btn-ghost sm" :disabled="busy" @click="activeDefinition = null">取消登记</button>
      </div>
    </form>
  </section>
  <section v-if="loaded && !error" class="card mt">
    <div class="card-head"><h2>登记候选口径</h2></div>
    <form class="row metrics-inline-form" @submit.prevent="registerProposal">
      <label class="fld">版本编码<input v-model.trim="proposal.versionCode" pattern="[A-Za-z0-9_\-]{1,32}" maxlength="32" required></label>
      <label class="fld">计算方式
        <select v-model="proposal.algorithmCode" required>
          <option value="">请选择</option>
          <option value="ELEMENT_EXACT_V1">要素标注 · 片段标签精确一致比例</option>
          <option value="RELATION_ROOT_JACCARD_V1">关系结构 · 规范化关系根集合</option>
        </select>
      </label>
      <button type="submit" class="btn btn-primary sm metrics-submit-btn" :disabled="busy || loading">登记版本</button>
    </form>
  </section>
  <section v-if="loaded && definitions.length" class="card mt">
    <div class="card-head"><h2>周期比较</h2></div>
    <form @submit.prevent="comparePeriods" @input="periodComparison = []">
      <label class="fld">同一指标版本
        <select v-model="ranges.definitionId" required>
          <option value="">请选择</option>
          <option v-for="definition in definitions" :key="definition.id" :value="definition.id">
            {{ stageLabel(definition) }} · {{ definition.versionCode }}
          </option>
        </select>
      </label>
      <div class="row">
        <label class="fld">周期一开始（UTC）<input v-model="ranges.startA" type="date" :max="ranges.endA || undefined" required></label>
        <label class="fld">周期一结束（UTC）<input v-model="ranges.endA" type="date" :min="ranges.startA || undefined" required></label>
      </div>
      <div class="row">
        <label class="fld">周期二开始（UTC）<input v-model="ranges.startB" type="date" :max="ranges.endB || undefined" required></label>
        <label class="fld">周期二结束（UTC）<input v-model="ranges.endB" type="date" :min="ranges.startB || undefined" required></label>
      </div>
      <p class="note">结构化指标以登记的完整周期查询，切割指标按结果登记日期查询。</p>
      <button type="submit" class="btn btn-primary sm" :disabled="periodLoading">比较结果</button>
    </form>
    <StatusBanner v-if="periodError" kind="error" title="周期比较失败">{{ periodError }}</StatusBanner>
      <div v-if="periodComparison.length" class="table-wrap mt">
      <table class="tbl">
        <thead><tr><th>周期（UTC）</th><th>已批准口径结果</th><th>候选结果</th></tr></thead>
        <tbody>
          <tr v-for="(period, index) in periodComparison" :key="index">
            <td>{{ period.start }} 至 {{ period.end }}</td>
            <td>{{ describeSummary(period.approved) }}</td>
            <td>{{ describeSummary(period.candidate) }}</td>
          </tr>
        </tbody>
      </table>
    </div>
  </section>
</template>

<style scoped>
.metrics-inline-form {
  align-items: flex-end;
  gap: 12px 16px;
}

.metrics-inline-form .fld {
  margin-bottom: 0;
}

.metrics-submit-btn {
  min-height: 40px;
}
</style>
