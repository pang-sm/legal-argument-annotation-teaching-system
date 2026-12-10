<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { api, errorMessage } from '@/api/client'
import type { RuleSet } from '@/api/types'
import LabelBadge from '@/components/LabelBadge.vue'
import PageHeader from '@/components/PageHeader.vue'
import LoadError from '@/components/LoadError.vue'
import { toastError } from '@/stores/toast'

const ruleSet = ref<RuleSet | null>(null)
const loading = ref(true)
const error = ref('')
const loaded = ref(false)
const labelFilter = ref<'ALL' | 'PROP' | 'NP'>('ALL')

const filteredLabels = computed(() => {
  const list = ruleSet.value?.labels ?? []
  if (labelFilter.value === 'PROP') return list.filter((l) => l.proposition)
  if (labelFilter.value === 'NP') return list.filter((l) => !l.proposition)
  return list
})

const relations = [
  { code: 'S', name: '支持', shape: '实心圆 ●', flow: '支持者 → 被支持命题', note: '有序二元；注意直接性，P1→P2、P2→P3 时不标 P1→P3' },
  { code: 'A', name: '反对', shape: '空心圆 ○', flow: '反对者 → 被反对者', note: '可指向命题，也可指向已建立的支持关系 A(p3, S(p1,p2))' },
  { code: 'J', name: '组合', shape: '带“+”圆 ⊕', flow: '无向连线', note: '至少两个不同成员，成员缺一不可，按序号升序' },
  { code: 'M', name: '匹配', shape: '带“+”圆 ⊕', flow: '匹配者 → 被匹配者', note: '组合关系的特殊形态，典型为个别判断匹配一般判断' },
  { code: 'I', name: '同一', shape: '矩形框内 “/”', flow: '无方向', note: '仅语义等同；建立后以最大序号命题作为后续代表' }
]

const nesting = [
  { title: '组合内嵌于匹配', expr: 'M(J(p1, p2), p3)' },
  { title: '匹配内嵌于组合', expr: 'J(M(p1, p2), M(p3, p4))' },
  { title: '组合内嵌于支持', expr: 'S(J(p1, p2), p3)' },
  { title: '匹配内嵌于支持', expr: 'S(M(p1, p2), p3)' },
  { title: '支持内嵌于反对', expr: 'A(p3, S(p1, p2))' },
  { title: '多层嵌套', expr: 'S(M(J(p1, p2, p3), p4), p5)' }
]

function scrollTo(key: string) {
  document.getElementById(`guide-${key}`)?.scrollIntoView({ behavior: 'smooth', block: 'start' })
}

async function load() {
  loading.value = true
  try {
    ruleSet.value = await api.get<RuleSet>('/guides/active')
    loaded.value = true
    error.value = ''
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
    subtitle="本页内容来自服务端当前生效的规则字典。任务一旦绑定指南版本，后续启用新版本不会改写已开始任务的解释口径。"
    :breadcrumbs="[{ label: '首页', to: '/' }, { label: '标注指南' }]"
  >
    <template #actions>
      <span v-if="ruleSet" class="pill pill-ok">当前生效版本：{{ ruleSet.versionCode }}</span>
    </template>
  </PageHeader>

  <LoadError :error="error" :stale="loaded" :loading="loading" @retry="load" />

  <div v-if="loading" class="empty">加载中…</div>
  <div v-else-if="!error && !ruleSet" class="empty">尚未启用指南版本，请联系管理员导入并启用。</div>
  <template v-else-if="ruleSet && (!error || loaded)">
    <nav class="guide-nav" aria-label="指南章节导航">
      <button
        v-for="section in ruleSet.sections"
        :key="section.sectionKey"
        type="button"
        class="guide-nav-item"
        @click="scrollTo(section.sectionKey)"
      >
        {{ section.title }}
      </button>
      <button type="button" class="guide-nav-item" @click="scrollTo('labels')">标签字典</button>
      <button type="button" class="guide-nav-item" @click="scrollTo('relations')">五种关系</button>
      <button type="button" class="guide-nav-item" @click="scrollTo('nesting')">嵌套表达</button>
    </nav>

    <section class="card">
      <div class="card-head"><h2>两阶段四步骤</h2></div>
      <ol class="ul">
        <li><b>颗粒度对齐（文本切割）</b>：以句号、分号为第一次切割单位，再以逗号考查子句的同质性与论证关系。</li>
        <li><b>要素标注</b>：对统一后的文本给出要素性质与序号。</li>
        <li><b>关系标注</b>：先支持，再从支持中区分组合与匹配，同步标注同一与反对。</li>
        <li><b>图示生成</b>：由同一关系结构生成形式化表达式与论证图。</li>
      </ol>
      <p class="note">命题角色（前提、子结论、结论）不作为手工标签，由关系结构推导。</p>
    </section>

    <section
      v-for="section in ruleSet.sections"
      :id="`guide-${section.sectionKey}`"
      :key="section.id"
      class="card guide-section"
    >
      <div class="card-head">
        <h2>{{ section.title }}</h2>
        <span class="spacer"></span>
        <span class="note mono">{{ section.sectionKey }}</span>
      </div>
      <pre>{{ section.body }}</pre>
    </section>

    <section id="guide-labels" class="card guide-section">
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
            <tr><th>叶标签</th><th>基本类</th><th>命题属性</th><th>定义</th><th>章节</th></tr>
          </thead>
          <tbody>
            <tr v-for="label in filteredLabels" :key="label.code">
              <td><LabelBadge :code="label.code" /></td>
              <td class="mono small">{{ label.baseType }}</td>
              <td>
                <span :class="label.proposition ? 'chip chip-doing' : 'chip chip-wait'">
                  {{ label.proposition ? '命题' : '非命题' }}
                </span>
              </td>
              <td>{{ label.definition }}</td>
              <td class="note mono">{{ label.sectionKey }}</td>
            </tr>
          </tbody>
        </table>
      </div>
      <p class="note mt">
        一般规范判断必须选择具体子类型（GM-L / GM-I / GM-U / GM-M / GM-O），不再单独提供无子类型的 GM。
      </p>
    </section>

    <section id="guide-relations" class="card guide-section">
      <div class="card-head"><h2>五种关系与图示</h2></div>
      <div class="table-wrap">
        <table class="tbl">
          <thead>
            <tr><th>类型</th><th>名称</th><th>图元</th><th>方向</th><th>标注要点</th></tr>
          </thead>
          <tbody>
            <tr v-for="rel in relations" :key="rel.code">
              <td><span class="rel-badge" :class="`rel-${rel.code}`">{{ rel.code }}</span></td>
              <td><b>{{ rel.name }}</b></td>
              <td>{{ rel.shape }}</td>
              <td>{{ rel.flow }}</td>
              <td>{{ rel.note }}</td>
            </tr>
          </tbody>
        </table>
      </div>
    </section>

    <section id="guide-nesting" class="card guide-section">
      <div class="card-head"><h2>嵌套表达范式</h2></div>
      <div class="nest-grid">
        <div v-for="item in nesting" :key="item.expr" class="nest-card">
          <b>{{ item.title }}</b>
          <code>{{ item.expr }}</code>
        </div>
      </div>
      <p class="note mt">
        §6.3 特例：M(J(…), pg) 的组合与匹配合并为一个“+”节点；S(M(ps,pg), pj) 的支持边自被匹配的一般判断节点引出；
        J(M1, M2) 的组合连线连接匹配关系节点本身。
      </p>
    </section>
  </template>
</template>
