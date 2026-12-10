<script setup lang="ts">
import { toasts } from '@/stores/toast'
</script>

<template>
  <div class="toast-host" role="region" aria-label="系统提示" aria-live="polite">
    <div v-for="toast in toasts" :key="toast.id" class="toast" :class="toast.kind" role="status">
      <span class="toast-dot" aria-hidden="true"></span>
      <span>{{ toast.message }}</span>
    </div>
  </div>
</template>
