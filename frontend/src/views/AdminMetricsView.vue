<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { api, errorMessage } from '@/api/client'
import type { MetricDefinition } from '@/api/types'
import PageHeader from '@/components/PageHeader.vue'
import LoadError from '@/components/LoadError.vue'
import StatusBanner from '@/components/StatusBanner.vue'
import { toastError, toastOk } from '@/stores/toast'
import { formatDate } from '@/utils/task'

const definitions = ref<MetricDefinition[]>([])
const loading = ref(true)
const error = ref('')
const loaded = ref(false)
const busy = ref(false)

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

async function confirmDefinition(definition: MetricDefinition) {
  if (!confirm('确认该一致性口径可用于正式统一确认？此操作代表项目负责人已批准该计算口径。')) return
  busy.value = true
  try {
    await api.post(`/admin/metric-definitions/${definition.id}/confirm`, {})
    toastOk('口径已确认')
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
    口径已获项目负责人批准，指标绑定本次实际提案，且计算值严格大于 0.80，才可确认正式任务的统一切割。
  </StatusBanner>

  <LoadError :error="error" :stale="loaded" :loading="loading" @retry="load" />

  <div v-if="loading" class="empty">加载中…</div>
  <section v-else-if="!error || loaded" class="card">
    <div class="card-head">
      <h2>指标定义</h2>
      <span class="spacer"></span>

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
              <span :class="definition.state === 'CONFIRMED' ? 'chip chip-ok' : 'pill pill-demo'">
                {{ definition.state === 'CONFIRMED' ? '已批准生效' : '待批准候选草案' }}
              </span>
              <div v-if="definition.confirmedAt" class="note mt-sm">{{ formatDate(definition.confirmedAt) }}</div>
            </td>
            <td>
              <button
                v-if="definition.state !== 'CONFIRMED'"
                type="button"
                class="btn-mini btn-mini-warn"
                :disabled="busy || loading || !!error"
                @click="confirmDefinition(definition)"
              >
                确认口径
              </button>
              <span v-else class="note">已批准</span>
            </td>
          </tr>
        </tbody>
      </table>
    </div>
  </section>
</template>
