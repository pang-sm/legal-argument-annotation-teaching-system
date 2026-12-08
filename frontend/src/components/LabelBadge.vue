<script setup lang="ts">
import { computed } from 'vue'

const props = defineProps<{ code?: string | null }>()

const cls = computed(() => {
  if (!props.code) return 'lbl lbl-none'
  if (props.code.startsWith('GM')) return 'lbl lbl-GM'
  if (props.code.startsWith('SM')) return 'lbl lbl-SM'
  return `lbl lbl-${props.code}`
})

const text = computed(() => props.code || '未标注')
</script>

<template>
  <span :class="cls">{{ text }}</span>
</template>
