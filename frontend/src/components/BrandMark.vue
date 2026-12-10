<script setup lang="ts">
withDefaults(defineProps<{ size?: number }>(), { size: 32 })
</script>

<template>
  <span class="brand-seal" :style="{ width: `${size}px`, height: `${size}px` }" aria-hidden="true">
    <svg :width="size" :height="size" viewBox="0 0 32 32" fill="none" xmlns="http://www.w3.org/2000/svg">
      <rect x="0.75" y="0.75" width="30.5" height="30.5" rx="6.5" fill="var(--accent)" stroke="var(--accent-deep)" stroke-width="1" />
      <!-- 法律论证推演结构印记：双前提汇入核心论断，配以平衡横梁 -->
      <rect x="11.5" y="7.5" width="9" height="4.5" rx="1.2" stroke="#FFFEFC" stroke-width="1.6" />
      <path d="M16 12V16.5M10.5 16.5H21.5M10.5 16.5V20M21.5 16.5V20" stroke="#FFFEFC" stroke-width="1.6" stroke-linecap="round" stroke-linejoin="round" />
      <circle cx="10.5" cy="22.5" r="2.2" fill="#FFFEFC" />
      <circle cx="21.5" cy="22.5" r="2.2" stroke="#FFFEFC" stroke-width="1.6" />
    </svg>
  </span>
</template>

<style scoped>
.brand-seal {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  flex: none;
  line-height: 0;
}
</style>
