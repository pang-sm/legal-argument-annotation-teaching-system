<script setup lang="ts">
defineProps<{
  kind?: 'info' | 'ok' | 'warn' | 'error'
  title?: string
}>()
</script>

<template>
  <div
    class="alert"
    :class="`alert-${kind ?? 'info'}`"
    :role="kind === 'error' || kind === 'warn' ? 'alert' : 'status'"
  >
    <div class="alert-row">
      <div class="alert-content">
        <b v-if="title">{{ title }}</b>
        <slot />
      </div>
      <div v-if="$slots.actions" class="alert-actions">
        <slot name="actions" />
      </div>
    </div>
  </div>
</template>
