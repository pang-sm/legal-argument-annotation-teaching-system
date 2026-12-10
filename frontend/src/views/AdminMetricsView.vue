<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { api, errorMessage } from '@/api/client'
import type { MetricDefinition } from '@/api/types'
import PageHeader from '@/components/PageHeader.vue'
import LoadError from '@/components/LoadError.vue'
import StatusBanner from '@/components/StatusBanner.vue'
import { toastError, toastOk } from '@/stores/toast'

const definitions = ref<MetricDefinition[]>([])
const loading = ref(true)
const error = ref('')
const loaded = ref(false)
const busy = ref(false)
const activeDefinition = ref<MetricDefinition | null>(null)
const approval = ref({ approvalEvidence: '', approvedBy: '', approvedOn: '' })
const approved = (definition: MetricDefinition) => definition.state === 'CONFIRMED' && !!definition.approvalEvidence

function showApproval(definition: MetricDefinition) {
  approval.value = { approvalEvidence: '', approvedBy: '', approvedOn: '' }
  activeDefinition.value = definition
}

async function load() {
  loading.value = true
  try {
    definitions.value = await api.get<MetricDefinition[]>('/admin/metric-definitions')
    loaded.value = true
    error.value = ''
  } catch (e) {
    error.value = errorMessage(e)
    toastError(error.value)
  } finally {
    loading.value = false
  }
}

async function registerApproval() {
  if (!activeDefinition.value || loading.value || error.value) return
  busy.value = true
  try {
    await api.post(`/admin/metric-definitions/${activeDefinition.value.id}/confirm`, approval.value)
    toastOk('已登记书面批准依据')
    activeDefinition.value = null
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
    title="一致性口径核验与批准"

    :breadcrumbs="[{ label: '首页', to: '/' }, { label: '系统管理' }, { label: '一致性口径' }]"
  >
    <template #actions><button type="button" class="btn btn-ghost sm" :disabled="loading" @click="load">刷新</button></template>
  </PageHeader>

  <StatusBanner kind="info" title="正式统一确认门槛">
    双人正式统一切割须使用已有书面批准的口径，指标绑定本次实际提案，且精确比率严格大于 80%。三人及以上的正式通过口径待批准。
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
            <td>{{ ['SCOPING', 'SEGMENTATION'].includes(definition.stage) ? '统一切割' : definition.stage }}</td>
            <td><details><summary>公式与缺失值策略</summary><p>{{ definition.formula }}</p><p>{{ definition.missingPolicy }}</p><p>计算单位：{{ definition.unit }}</p></details></td>
            <td>
              <span :class="approved(definition) ? 'chip chip-ok' : 'pill pill-demo'">
                {{ approved(definition) ? '已批准生效' : definition.state === 'RETIRED' ? '已停用' : '候选口径待书面批准' }}
              </span>
              <details v-if="approved(definition)" class="mt-sm">
                <summary>批准依据</summary>
                <p>批准人 {{ definition.approvedBy }} · {{ definition.approvedOn }}</p>
                <p>{{ definition.approvalEvidence }}</p>
              </details>
            </td>
            <td>
              <button
                v-if="!approved(definition) && definition.state !== 'RETIRED' && definition.algorithmCode === 'BOUNDARY_JACCARD_V1'"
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
      <div class="row">
        <button type="submit" class="btn btn-primary sm" :disabled="busy || loading || !!error">保存批准记录</button>
        <button type="button" class="btn btn-ghost sm" :disabled="busy" @click="activeDefinition = null">取消登记</button>
      </div>
    </form>
  </section>
</template>
