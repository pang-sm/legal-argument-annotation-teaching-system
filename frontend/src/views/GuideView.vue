<script setup lang="ts">
import { computed, nextTick, onMounted, onUnmounted, ref } from 'vue'
import { api, errorMessage } from '@/api/client'
import type { GuideVersion, PageView, RuleSet } from '@/api/types'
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
const activeKey = ref<string>('')
let observer: IntersectionObserver | null = null
const history = ref<GuideVersion[]>([])
const historyPage = ref(1)
const historyTotal = ref(0)
const historyLoading = ref(false)
const historyError = ref('')
const historyLoaded = ref(false)

async function loadHistory() {
  historyLoading.value = true
  try {
    const result = await api.get<PageView<GuideVersion>>(
      `/guides?state=ARCHIVED&page=${historyPage.value}&pageSize=20`)
    history.value = result.items
    historyTotal.value = result.total
    historyLoaded.value = true
    historyError.value = ''
  } catch (e) {
    historyError.value = errorMessage(e)
  } finally {
    historyLoading.value = false
  }
}

function toggleHistory(event: Event) {
  if ((event.target as HTMLDetailsElement).open && !historyLoaded.value && !historyLoading.value) void loadHistory()
}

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
  activeKey.value = key
  document.getElementById(`guide-${key}`)?.scrollIntoView({ behavior: 'smooth', block: 'start' })
}

function setupObserver() {
  observer?.disconnect()
  if (typeof IntersectionObserver === 'undefined') return
  observer = new IntersectionObserver(
    (entries) => {
      const visible = entries
        .filter((e) => e.isIntersecting)
        .sort((a, b) => a.boundingClientRect.top - b.boundingClientRect.top)
      if (visible[0]?.target.id) {
        activeKey.value = visible[0].target.id.replace(/^guide-/, '')
      }
    },
    { rootMargin: '-12% 0px -70% 0px', threshold: 0 }
  )
  document.querySelectorAll<HTMLElement>('.guide-section').forEach((el) => observer?.observe(el))
}

async function load() {
  loading.value = true
  try {
    ruleSet.value = await api.get<RuleSet>(requestedVersion ? `/guides/${encodeURIComponent(requestedVersion)}` : '/guides/active')
    loaded.value = true
    error.value = ''
    activeKey.value = ruleSet.value?.sections[0]?.sectionKey ?? ''
    loading.value = false
    await nextTick()
    setupObserver()
    if (window.location.hash) {
      const hashId = decodeURIComponent(window.location.hash.slice(1))
      activeKey.value = hashId.replace(/^guide-/, '')
      document.getElementById(hashId)?.scrollIntoView?.({ block: 'start' })
    }
  } catch (e) {
    error.value = errorMessage(e)
    toastError(error.value)
  } finally {
    loading.value = false
  }
}

onMounted(load)
onUnmounted(() => observer?.disconnect())
</script>

<template>
  <PageHeader
    title="标注指南"
    :breadcrumbs="[{ label: '首页', to: '/' }, { label: '标注指南' }]"
  >
    <template #actions>
      <span v-if="ruleSet" class="pill pill-formal">{{ requestedVersion ? '指定版本' : '当前生效版本' }}：{{ ruleSet.versionCode }}</span>
      <details class="technical-details" @toggle="toggleHistory">
        <summary>历史版本</summary>
        <a v-if="requestedVersion" href="/guide">返回当前版本</a>
        <p v-if="historyLoading" class="note">加载中…</p>
        <LoadError :error="historyError" :stale="historyLoaded" :loading="historyLoading" @retry="loadHistory" />
        <p v-if="historyLoaded && !historyError && !history.length" class="note">暂无历史归档版本。</p>
        <ul v-if="history.length">
          <li v-for="version in history" :key="version.id">
            <a :href="`/guide?version=${version.id}`" :aria-current="requestedVersion === version.id ? 'page' : undefined">{{ version.versionCode }}</a>
          </li>
        </ul>
        <nav v-if="historyTotal > 20" class="row tight" aria-label="指南历史分页">
          <button type="button" class="btn-mini" :disabled="historyLoading || historyPage === 1" @click="historyPage--; loadHistory()">上一页</button>
          <button type="button" class="btn-mini" :disabled="historyLoading || historyPage * 20 >= historyTotal" @click="historyPage++; loadHistory()">下一页</button>
        </nav>
      </details>
    </template>
  </PageHeader>

  <LoadError :error="error" :stale="loaded" :loading="loading" @retry="load" />

  <div v-if="loading" class="empty">加载中…</div>
  <div v-else-if="!error && !ruleSet" class="empty">尚未启用指南版本，请联系管理员导入并启用。</div>
  <template v-else-if="ruleSet && (!error || loaded)">
    <div class="guide-layout">
      <aside class="guide-sidebar">
        <p class="guide-toc-title">章节目录</p>
        <button class="btn btn-ghost guide-toc-toggle" type="button" :aria-expanded="tocOpen" @click="tocOpen = !tocOpen">
          <span>章节目录</span>
          <span>{{ tocOpen ? '收起' : '展开' }}</span>
        </button>
        <nav class="guide-nav" :class="{ open: tocOpen }" aria-label="指南章节导航">
          <button
            v-for="section in ruleSet.sections"
            :key="section.sectionKey"
            type="button"
            class="guide-nav-item"
            :class="{ active: activeKey === section.sectionKey }"
            @click="scrollTo(section.sectionKey)"
          >
            {{ section.title }}
          </button>
          <button
            type="button"
            class="guide-nav-item"
            :class="{ active: activeKey === 'label-dictionary' }"
            @click="scrollTo('label-dictionary')"
          >
            标签字典
          </button>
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
                  <td class="dict-def">{{ label.definition }}</td>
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

<style scoped>
.guide-toc-title {
  margin: 0 0 10px;
  font-size: 14px;
  font-weight: 600;
  color: var(--ink-3);
  letter-spacing: 0.02em;
}

.dict-def {
  font-family: var(--font-serif);
  font-size: 16px;
  line-height: 1.8;
}

@media (max-width: 1079px) {
  .guide-toc-title {
    display: none;
  }
}
</style>
