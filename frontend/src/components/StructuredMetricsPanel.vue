<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { api, errorMessage } from '@/api/client'
import type { AdjudicationDraft, MetricDefinition } from '@/api/types'
import StatusBanner from '@/components/StatusBanner.vue'

interface StructuredRecord {
  id: string
  versionCode: string
  stage: string
  unit: string
  comparisonRoundId: string
  segVersionId: string
  snapshotIds: string[]
  scopeHash: string
  periodStart: string
  periodEnd: string
  numerator: number
  denominator: number | null
  value: number | null
  evidence: string
  formula: string
  missingPolicy: string
  confirmed: boolean
}

interface MetricsView {
  definitions: MetricDefinition[]
  records: StructuredRecord[]
}

const props = defineProps<{
  taskId: string
  roundId?: string | null
  submissions: AdjudicationDraft['submissions']
  blocked: boolean
}>()

const records = ref<StructuredRecord[]>([])
const definitions = ref<MetricDefinition[]>([])
const loading = ref(false)
const loaded = ref(false)
const busy = ref(false)
const error = ref('')
const form = ref({ definitionId: '', first: '', second: '', periodStart: '', periodEnd: '' })
const sources = computed(() => props.submissions.filter(source => source.valid))
const selectedDefinition = computed(() => definitions.value.find(definition => definition.id === form.value.definitionId))
const path = computed(() => `/tasks/${props.taskId}/structured-metrics`)
const stageName = (stage: string) => stage === 'ELEMENT' ? '要素标注' : '关系结构'
const percent = (value: number) => `${(value * 100).toFixed(2)}%`

watch(sources, (entries) => {
  form.value.first = entries[0]?.snapshotId ?? ''
  form.value.second = entries[1]?.snapshotId ?? ''
}, { immediate: true })

async function load() {
  if (loading.value) return
  loading.value = true
  error.value = ''
  try {
    const data = await api.get<MetricsView>(path.value)
    definitions.value = data.definitions.filter(definition => definition.state !== 'RETIRED')
    records.value = data.records
    loaded.value = true
  } catch (e) {
    error.value = errorMessage(e)
  } finally {
    loading.value = false
  }
}

function loadOnOpen(event: Event) {
  if ((event.currentTarget as HTMLDetailsElement).open && !loaded.value) void load()
}

async function record() {
  if (!props.roundId || props.blocked || busy.value) return
  const { definitionId, first, second, periodStart, periodEnd } = form.value
  busy.value = true
  error.value = ''
  try {
    await api.post(path.value, {
      definitionId, comparisonRoundId: props.roundId, snapshotIds: [first, second], periodStart, periodEnd
    })
    await load()
  } catch (e) {
    error.value = errorMessage(e)
  } finally {
    busy.value = false
  }
}
</script>

<template>
  <details class="card smp-panel" @toggle="loadOnOpen">
    <summary class="smp-summary">结构化标注一致性与周期记录</summary>
    <StatusBanner v-if="error" kind="error" title="指标操作失败">{{ error }}</StatusBanner>
    <div v-if="loading" class="empty">读取指标记录…</div>
    <template v-else-if="loaded">
      <form v-if="!blocked && sources.length >= 2 && definitions.length" class="mt" @submit.prevent="record">
        <div class="row">
          <label class="fld">指标版本
            <select v-model="form.definitionId" required>
              <option value="">请选择</option>
              <option v-for="definition in definitions" :key="definition.id" :value="definition.id">
                {{ stageName(definition.stage) }} · {{ definition.versionCode }} · {{ definition.approvalEvidence ? '已批准' : '候选' }}
              </option>
            </select>
          </label>
          <label class="fld">提交一
            <select v-model="form.first" required>
              <option v-for="source in sources" :key="source.snapshotId" :value="source.snapshotId" :disabled="source.snapshotId === form.second">
                {{ source.ownerName }} · {{ source.submittedAt?.slice(0, 10) }}
              </option>
            </select>
          </label>
          <label class="fld">提交二
            <select v-model="form.second" required>
              <option v-for="source in sources" :key="source.snapshotId" :value="source.snapshotId" :disabled="source.snapshotId === form.first">
                {{ source.ownerName }} · {{ source.submittedAt?.slice(0, 10) }}
              </option>
            </select>
          </label>
          <label class="fld">周期开始（UTC）<input v-model="form.periodStart" type="date" :max="form.periodEnd || undefined" required></label>
          <label class="fld">周期结束（UTC）<input v-model="form.periodEnd" type="date" :min="form.periodStart || undefined" required></label>
        </div>
        <p v-if="selectedDefinition" class="note">{{ selectedDefinition.formula }}。{{ selectedDefinition.missingPolicy }}。</p>
        <button type="submit" class="btn btn-primary sm" :disabled="busy || form.first === form.second">计算并保存</button>
      </form>
      <p v-else class="note">{{ blocked || sources.length < 2 ? '冻结有效比较轮后可登记结果。' : '请由管理员先登记结构化指标口径。' }}</p>
      <div v-if="records.length" class="table-wrap mt">
        <table class="tbl">
          <thead><tr><th>类别与版本</th><th>周期（UTC）</th><th>比率</th><th>登记状态</th><th>计算依据</th></tr></thead>
          <tbody>
            <tr v-for="item in records" :key="item.id">
              <td>{{ stageName(item.stage) }} · {{ item.versionCode }}</td>
              <td>{{ item.periodStart }} 至 {{ item.periodEnd }}</td>
              <td>{{ item.value == null ? '无可计算值' : percent(item.value) }}<span v-if="item.denominator">（{{ item.numerator }}/{{ item.denominator }}）</span></td>
              <td>{{ item.confirmed ? '已批准口径结果' : '候选结果' }}</td>
              <td>
                <details>
                  <summary>查看依据</summary>
                  <p>{{ item.formula }}。{{ item.missingPolicy }}。</p>
                  <p>{{ item.evidence }}</p>
                  <p>比较轮 <code>{{ item.comparisonRoundId }}</code></p>
                  <p>切割 <code>{{ item.segVersionId }}</code></p>
                  <p v-for="id in item.snapshotIds" :key="id">快照 <code>{{ id }}</code></p>
                  <p>范围哈希 <code>{{ item.scopeHash }}</code></p>
                </details>
              </td>
            </tr>
          </tbody>
        </table>
      </div>
      <p v-else class="empty">尚无结构化一致性记录。</p>
    </template>
    <button v-if="error && !loading" type="button" class="btn btn-ghost sm" @click="load">重新读取</button>
  </details>
</template>

<style scoped>
.smp-panel {
  padding: 8px 14px;
  margin-bottom: 10px;
}

.smp-summary {
  cursor: pointer;
  font-size: 14px;
  font-weight: 500;
  color: var(--ink-2);
  min-height: 24px;
}

.smp-summary:hover {
  color: var(--accent);
}
</style>
