<script setup lang="ts">
defineProps<{ error: string; stale?: boolean; loading?: boolean }>()
defineEmits<{ retry: [] }>()
</script>

<template>
  <div v-if="error" class="alert alert-error" role="alert">
    {{ error }}
    <span v-if="stale">显示上次成功加载的数据，可能已过期；请重试后再操作。</span>
    <button type="button" class="btn btn-ghost sm" :disabled="loading" @click="$emit('retry')">重试</button>
  </div>
</template>
