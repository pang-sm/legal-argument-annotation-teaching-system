<script setup lang="ts">
export interface BreadcrumbItem {
  label: string
  to?: string
}

defineProps<{
  title: string
  subtitle?: string
  breadcrumbs?: BreadcrumbItem[]
}>()
</script>

<template>
  <header class="page-head">
    <nav v-if="breadcrumbs && breadcrumbs.length" class="breadcrumb" aria-label="页面路径">
      <template v-for="(crumb, index) in breadcrumbs" :key="`${crumb.label}-${index}`">
        <router-link v-if="crumb.to" :to="crumb.to" class="breadcrumb-link">{{ crumb.label }}</router-link>
        <span v-else class="breadcrumb-current">{{ crumb.label }}</span>
        <span v-if="index < breadcrumbs.length - 1" class="breadcrumb-sep" aria-hidden="true">/</span>
      </template>
    </nav>
    <div class="page-head-row">
      <div class="page-head-main">
        <h1>{{ title }}</h1>
        <p v-if="subtitle">{{ subtitle }}</p>
        <slot name="meta" />
      </div>
      <div v-if="$slots.actions" class="page-head-actions">
        <slot name="actions" />
      </div>
    </div>
  </header>
</template>
