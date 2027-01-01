<script setup lang="ts">
import { computed } from 'vue'
import { splitDiagnosticMessage } from '@/utils/presentation'

const props = defineProps<{ error: string; stale?: boolean; loading?: boolean }>()
defineEmits<{ retry: [] }>()

const parsed = computed(() => splitDiagnosticMessage(props.error))
</script>

<template>
  <div
    v-if="error"
    class="alert alert-error"
    role="alert"
    :title="parsed.requestId ? `诊断请求编号：${parsed.requestId}` : undefined"
    :data-request-id="parsed.requestId"
  >
    {{ parsed.message }}
    <span v-if="stale">显示上次成功加载的数据，可能已过期；请重试后再操作。</span>
    <button type="button" class="btn btn-ghost sm" :disabled="loading" @click="$emit('retry')">重试</button>
  </div>
</template>
