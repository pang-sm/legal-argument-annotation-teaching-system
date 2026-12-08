<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { api, errorMessage } from '@/api/client'
import type { RuleSet } from '@/api/types'
import { toastError } from '@/stores/toast'

const ruleSet = ref<RuleSet | null>(null)
const loading = ref(true)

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
  } catch (e) {
    toastError(errorMessage(e))
  } finally {
    loading.value = false
  }
}

onMounted(load)
</script>

<template>
  <div class="page-head">
    <h1>标注指南</h1>
    <p v-if="ruleSet">
      当前生效版本：<b>{{ ruleSet.versionCode }}</b>。本页内容来自服务端规则字典，任务一旦绑定版本，后续启用新版本不会改写已开始任务。
    </p>
  </div>

  <div v-if="loading" class="empty">加载中…</div>
  <div v-else-if="!ruleSet" class="empty">尚未启用指南版本，请联系管理员导入并启用。</div>
  <template v-else>
    <div class="guide-nav">
      <a
        v-for="section in ruleSet.sections"
        :key="section.sectionKey"
        href="javascript:void(0)"
        class="guide-nav-item"
        @click="scrollTo(section.sectionKey)"
      >
        {{ section.title }}
      </a>
      <a href="javascript:void(0)" class="guide-nav-item" @click="scrollTo('labels')">标签字典</a>
      <a href="javascript:void(0)" class="guide-nav-item" @click="scrollTo('relations')">五种关系</a>
      <a href="javascript:void(0)" class="guide-nav-item" @click="scrollTo('nesting')">嵌套表达</a>
    </div>

    <div class="card">
      <h3>两阶段四步骤</h3>
      <ol class="ul">
        <li><b>颗粒度对齐（文本切割）</b>：以句号、分号为第一次切割单位，再以逗号考查子句的同质性与论证关系。</li>
        <li><b>要素标注</b>：对统一后的文本给出要素性质与序号。</li>
        <li><b>关系标注</b>：先支持，再从支持中区分组合与匹配，同步标注同一与反对。</li>
        <li><b>图示生成</b>：由同一关系结构生成形式化表达式与论证图。</li>
      </ol>
      <p class="note">命题角色（前提、子结论、结论）不作为手工标签，由关系结构推导。</p>
    </div>

    <div v-for="section in ruleSet.sections" :id="`guide-${section.sectionKey}`" :key="section.id" class="card guide-section">
      <h3>{{ section.title }}</h3>
      <pre>{{ section.body }}</pre>
    </div>

    <div id="guide-labels" class="card guide-section">
      <h3>标签字典</h3>
      <table class="tbl">
        <thead>
          <tr><th>叶标签</th><th>基本类</th><th>命题</th><th>定义</th><th>章节</th></tr>
        </thead>
        <tbody>
          <tr v-for="label in ruleSet.labels" :key="label.code">
            <td><span :class="label.code.startsWith('GM') ? 'lbl lbl-GM' : label.code.startsWith('SM') ? 'lbl lbl-SM' : `lbl lbl-${label.code}`">{{ label.code }}</span></td>
            <td>{{ label.baseType }}</td>
            <td>{{ label.proposition ? '命题' : '非命题' }}</td>
            <td>{{ label.definition }}</td>
            <td class="note">{{ label.sectionKey }}</td>
          </tr>
        </tbody>
      </table>
      <p class="note mt">
        一般规范判断必须选择具体子类型（GM-L / GM-I / GM-U / GM-M / GM-O），不再单独提供无子类型的 GM。
      </p>
    </div>

    <div id="guide-relations" class="card guide-section">
      <h3>五种关系与图示</h3>
      <table class="tbl">
        <thead>
          <tr><th>类型</th><th>名称</th><th>图元</th><th>方向</th><th>标注要点</th></tr>
        </thead>
        <tbody>
          <tr v-for="rel in relations" :key="rel.code">
            <td><span class="rel-badge">{{ rel.code }}</span></td>
            <td>{{ rel.name }}</td>
            <td>{{ rel.shape }}</td>
            <td>{{ rel.flow }}</td>
            <td>{{ rel.note }}</td>
          </tr>
        </tbody>
      </table>
    </div>

    <div id="guide-nesting" class="card guide-section">
      <h3>嵌套表达</h3>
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
    </div>
  </template>
</template>
