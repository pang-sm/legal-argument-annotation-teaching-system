<script setup lang="ts">
import { ref, watch } from 'vue'
import { api, errorMessage } from '@/api/client'
import type { MigrationFlag, SegmentationMigrationAdvice, SegmentationComparison } from '@/api/types'
import { formatDate } from '@/utils/task'

const props = defineProps<{
  taskId: string
  versions: NonNullable<SegmentationComparison['unifiedVersions']>
  currentId?: string
}>()
const oldId = ref('')
const newId = ref('')
const advice = ref<SegmentationMigrationAdvice | null>(null)
const busy = ref(false)
const error = ref('')
const flagNames: Record<MigrationFlag, string> = {
  EXACT: '区间相同', SPLIT: '拆分', MERGE: '合并', OVERLAP: '部分重叠', UNMATCHED: '无对应'
}
const percent = new Intl.NumberFormat('zh-CN', { style: 'percent', maximumFractionDigits: 2 })

watch(() => [props.versions, props.currentId] as const, ([versions, current]) => {
  newId.value = current ?? versions[0]?.segVersionId ?? ''
  oldId.value = versions.find(version => version.segVersionId !== newId.value)?.segVersionId ?? ''
  advice.value = null
  error.value = ''
}, { immediate: true })
watch([oldId, newId], () => { advice.value = null; error.value = '' })

function versionLabel(version: { segVersionId: string; confirmedAt: string }) {
  const name = version.segVersionId === props.currentId ? '当前统一版本' : '历史统一版本'
  return `${name} · ${formatDate(version.confirmedAt)} · ${version.segVersionId.slice(0, 8)}`
}

async function compare() {
  if (!oldId.value || !newId.value || oldId.value === newId.value) return
  const request = new URLSearchParams({ oldSegVersionId: oldId.value, newSegVersionId: newId.value })
  busy.value = true
  error.value = ''
  try {
    const result = await api.get<SegmentationMigrationAdvice>(
      `/tasks/${props.taskId}/segmentation-migration-advice?${request}`)
    if (result.oldSegVersionId === oldId.value && result.newSegVersionId === newId.value) advice.value = result
  } catch (e) {
    error.value = errorMessage(e)
  } finally {
    busy.value = false
  }
}
</script>

<template>
  <details class="ref-box mb">
    <summary>查看切割版本迁移建议</summary>
    <p class="note">建议根据冻结原文的字符区间计算。请核对候选片段后在新版本自行作业。</p>
    <div class="version-fields">
      <label class="fld">旧统一切割
        <select v-model="oldId" :disabled="busy">
          <option v-for="version in versions" :key="version.segVersionId" :value="version.segVersionId">{{ versionLabel(version) }}</option>
        </select>
      </label>
      <label class="fld">新统一切割
        <select v-model="newId" :disabled="busy">
          <option v-for="version in versions" :key="version.segVersionId" :value="version.segVersionId">{{ versionLabel(version) }}</option>
        </select>
      </label>
    </div>
    <button type="button" class="btn btn-ghost sm mt" :disabled="busy || !oldId || !newId || oldId === newId" @click="compare">
      {{ busy ? '正在查询…' : '查询区间建议' }}
    </button>
    <p v-if="error" role="alert" class="alert alert-error mt">{{ error }}</p>
    <p v-if="advice?.requiresAlignment" role="status" class="alert alert-warn mt">
      两个版本的文书修订或理由范围不同。需要重新对齐原文后再核对片段。
    </p>
    <template v-else-if="advice">
      <div class="table-wrap mt">
        <table class="tbl">
          <thead><tr><th>旧区间（码点）</th><th>对应类型</th><th>新区间候选与重叠比例</th></tr></thead>
          <tbody>
            <tr v-for="entry in advice.entries" :key="entry.oldSegmentId">
              <td>{{ entry.oldStartCp }}–{{ entry.oldEndCp }}</td>
              <td>{{ entry.flags.map(flag => flagNames[flag]).join('、') }}</td>
              <td>
                <ul v-if="entry.candidates.length">
                  <li v-for="candidate in entry.candidates" :key="candidate.newSegmentId">
                    {{ candidate.newStartCp }}–{{ candidate.newEndCp }}（{{ candidate.flags.map(flag => flagNames[flag]).join('、') }}）
                    · 旧段覆盖 {{ percent.format(candidate.oldCoverage) }} · 新段覆盖 {{ percent.format(candidate.newCoverage) }}
                    · 交并比 {{ percent.format(candidate.iou) }}
                  </li>
                </ul>
                <span v-else>—</span>
              </td>
            </tr>
          </tbody>
        </table>
      </div>
      <details v-if="advice.unmatchedNewSegmentIds.length" class="ref-box mt">
        <summary>{{ advice.unmatchedNewSegmentIds.length }} 份新区间无对应旧片段</summary>
        <ul><li v-for="id in advice.unmatchedNewSegmentIds" :key="id"><code>{{ id }}</code></li></ul>
      </details>
    </template>
  </details>
</template>

<style scoped>
.version-fields {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(min(100%, 16rem), 1fr));
  gap: .75rem;
}
.version-fields select {
  max-width: 100%;
}
</style>
