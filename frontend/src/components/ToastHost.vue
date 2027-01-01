<script setup lang="ts">
import { computed } from 'vue'
import { useRoute } from 'vue-router'
import { dismissToast, toasts } from '@/stores/toast'
import { splitDiagnosticMessage } from '@/utils/presentation'

let route: ReturnType<typeof useRoute> | undefined
try {
  route = useRoute()
} catch {
  route = undefined
}

const visibleToasts = computed(() =>
  toasts
    .filter((toast) => !(route?.name === 'login' && toast.kind === 'error'))
    .map((toast) => ({
      ...toast,
      ...splitDiagnosticMessage(toast.message)
    }))
)
</script>

<template>
  <div class="toast-host" role="region" aria-label="系统提示" aria-live="polite">
    <div
      v-for="toast in visibleToasts"
      :key="toast.id"
      class="toast"
      :class="toast.kind"
      :title="toast.requestId ? `诊断请求编号：${toast.requestId}` : undefined"
      :data-request-id="toast.requestId"
      role="status"
    >
      <span class="toast-dot" aria-hidden="true"></span>
      <span class="toast-text">{{ toast.message }}</span>
      <span v-if="(toast.count ?? 1) > 1" class="toast-count" :aria-label="`已重复提示 ${toast.count} 次`">×{{ toast.count }}</span>
      <button type="button" class="toast-close" aria-label="关闭提示" @click="dismissToast(toast.id)">×</button>
    </div>
  </div>
</template>
