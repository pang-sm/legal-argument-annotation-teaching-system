<script setup lang="ts">
import { computed, nextTick, onMounted, ref } from 'vue'
import { api, errorMessage } from '@/api/client'
import type { RuleSet } from '@/api/types'
import LabelBadge from '@/components/LabelBadge.vue'
import PageHeader from '@/components/PageHeader.vue'
import LoadError from '@/components/LoadError.vue'
import { toastError } from '@/stores/toast'
import { groupLabelsByGuide } from '@/utils/labelGuide'

const requestedVersion = new URLSearchParams(window.location.search).get('version')
const ruleSet = ref<RuleSet | null>(null)
const loading = ref(true)
const error = ref('')
const loaded = ref(false)
const tocOpen = ref(false)
const labelFilter = ref<'ALL' | 'PROP' | 'NP'>('ALL')

const orderedLabels = computed(() =>
  groupLabelsByGuide(ruleSet.value?.labels ?? []).flatMap((group) => group.labels)
)

const filteredLabels = computed(() => {
  const list = orderedLabels.value
  if (labelFilter.value === 'PROP') return list.filter((l) => l.proposition)
  if (labelFilter.value === 'NP') return list.filter((l) => !l.proposition)
  return list
})

function scrollTo(key: string) {
  tocOpen.value = false
  document.getElementById(`guide-${key}`)?.scrollIntoView({ behavior: 'smooth', block: 'start' })
}

async function load() {
  loading.value = true
  try {
    ruleSet.value = await api.get<RuleSet>(requestedVersion ? `/guides/${encodeURIComponent(requestedVersion)}` : '/guides/active')
    loaded.value = true
    error.value = ''
    loading.value = false
    await nextTick()
    if (window.location.hash) document.getElementById(decodeURIComponent(window.location.hash.slice(1)))?.scrollIntoView?.({ block: 'start' })
  } catch (e) {
    error.value = errorMessage(e)
    toastError(error.value)
  } finally {
    loading.value = false
  }
}

onMounted(load)
</script>

<template>
  <PageHeader
    title="标注指南"
    subtitle="新指南启用后，已开始任务仍使用原绑定版本。"
    :breadcrumbs="[{ label: '首页', to: '/' }, { label: '标注指南' }]"
  >
    <template #actions>
      <span v-if="ruleSet" class="pill pill-ok">{{ requestedVersion ? '指定版本' : '当前生效版本' }}：{{ ruleSet.versionCode }}</span>
    </template>
  </PageHeader>

  <LoadError :error="error" :stale="loaded" :loading="loading" @retry="load" />

  <div v-if="loading" class="empty">加载中…</div>
  <div v-else-if="!error && !ruleSet" class="empty">尚未启用指南版本，请联系管理员导入并启用。</div>
  <template v-else-if="ruleSet && (!error || loaded)">
    <div class="guide-layout">
    <aside class="guide-sidebar">
    <button class="btn guide-toc-toggle" type="button" :aria-expanded="tocOpen" @click="tocOpen = !tocOpen">章节目录</button>
    <nav class="guide-nav" :class="{ open: tocOpen }" aria-label="指南章节导航">
      <button
        v-for="section in ruleSet.sections"
        :key="section.sectionKey"
        type="button"
        class="guide-nav-item"
        @click="scrollTo(section.sectionKey)"
      >
        {{ section.title }}
      </button>
      <button type="button" class="guide-nav-item" @click="scrollTo('label-dictionary')">标签字典</button>
    </nav>
    </aside>
    <article class="guide-document">

    <section
      v-for="section in ruleSet.sections"
      :id="`guide-${section.sectionKey}`"
      :key="section.id"
      class="guide-section"
    >
      <div class="card-head">
        <h2>{{ section.title }}</h2>
        <span class="spacer"></span>
      </div>
      <pre>{{ section.body }}</pre>
    </section>

    <section id="guide-label-dictionary" class="guide-section">
      <div class="card-head">
        <h2>标签字典（{{ ruleSet.labels.length }} 个叶标签）</h2>
        <span class="spacer"></span>
        <div class="row tight">
          <button type="button" class="btn-mini" :class="{ on: labelFilter === 'ALL' }" @click="labelFilter = 'ALL'">全部</button>
          <button type="button" class="btn-mini" :class="{ on: labelFilter === 'PROP' }" @click="labelFilter = 'PROP'">命题</button>
          <button type="button" class="btn-mini" :class="{ on: labelFilter === 'NP' }" @click="labelFilter = 'NP'">非命题</button>
        </div>
      </div>
      <div class="table-wrap">
        <table class="tbl">
          <thead>
            <tr><th>叶标签</th><th>基本类</th><th>命题属性</th><th>定义</th></tr>
          </thead>
          <tbody>
            <tr v-for="label in filteredLabels" :key="label.code">
              <td><LabelBadge :code="label.code" /></td>
              <td class="mono small">{{ label.proposition ? label.baseType : '非命题' }}</td>
              <td>
                <span :class="label.proposition ? 'chip chip-doing' : 'chip chip-wait'">
                  {{ label.proposition ? '命题' : '非命题' }}
                </span>
              </td>
              <td>{{ label.definition }}</td>
            </tr>
          </tbody>
        </table>
      </div>
      <p class="note mt">
        一般规范判断必须选择具体子类型（GM-L / GM-I / GM-U / GM-M / GM-O），不再单独提供无子类型的 GM。
      </p>
    </section>

    </article>
    </div>
  </template>
</template>
