<script setup lang="ts">
import { toasts } from '@/stores/toast'
</script>

<template>
  <div class="toast-host">
    <div v-for="toast in toasts" :key="toast.id" class="toast" :class="toast.kind">
      <span class="toast-dot"></span>
      <span>{{ toast.message }}</span>
    </div>
  </div>
</template>
