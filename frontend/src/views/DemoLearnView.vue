<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { api, errorMessage } from '@/api/client'
import type { GraphView, TaskView } from '@/api/types'
import GraphCanvas from '@/components/GraphCanvas.vue'
import LabelBadge from '@/components/LabelBadge.vue'
import { toastError } from '@/stores/toast'
import { taskKindLabel } from '@/utils/task'

const samples = ref<TaskView[]>([])
const selected = ref<TaskView | null>(null)
const segments = ref<{ segmentId: string; ordinal: number; startCp: number; endCp: number; quote: string }[]>([])
const result = ref<Record<string, any> | null>(null)
const graph = ref<GraphView | null>(null)
const step = ref(0)
const loading = ref(true)
const error = ref('')
const activeSegment = ref<string | null>(null)
const sampleLoading = ref(false)
const sampleError = ref('')
let selectionRequest = 0

const steps = ['原文与切割', '要素类型', '关系结构', '论证图示']

const elements = computed<any[]>(() => result.value?.elements ?? [])
const relationNodes = computed<any[]>(() => result.value?.relationNodes ?? [])
const expressions = computed<string[]>(() => result.value?.expressions ?? [])

const labelOf = (segmentId: string) =>
  elements.value.find((element) => element.segmentId === segmentId)?.labelCode ?? null

const ordinalOf = (segmentId: string) => segments.value.find((s) => s.segmentId === segmentId)?.ordinal ?? '?'

function exprOf(node: any, depth = 0): string {
  if (!node || depth > 30) return '…'
  const parts = (node.args ?? []).map((arg: any) => {
    if (arg.segmentId) return `P${ordinalOf(arg.segmentId)}`
    const child = relationNodes.value.find((n) => n.id === arg.relationId)
    return child ? exprOf(child, depth + 1) : '?'
  })
  return `${node.kind}(${parts.join(', ')})`
}

async function select(sample: TaskView) {
  const request = ++selectionRequest
  selected.value = sample
  step.value = 0
  activeSegment.value = null
  segments.value = []
  result.value = null
  graph.value = null
  sampleError.value = ''
  sampleLoading.value = true
  try {
    const loadedSegments = await api.get<typeof segments.value>(`/tasks/${sample.id}/unified-segments`)
    const bundle = sample.currentFinalId
      ? await api.get<{ result: Record<string, unknown>; graph: GraphView }>(`/tasks/${sample.id}/results/${sample.currentFinalId}`)
      : null
    if (request !== selectionRequest) return
    segments.value = loadedSegments
    result.value = bundle?.result ?? null
    graph.value = bundle?.graph ?? null
  } catch (e) {
    if (request !== selectionRequest) return
    sampleError.value = errorMessage(e)
    toastError(sampleError.value)
  } finally {
    if (request === selectionRequest) sampleLoading.value = false
  }
}

async function load() {
  loading.value = true
  try {
    samples.value = await api.get<TaskView[]>('/demo-samples')
    if (samples.value.length > 0) {
      await select(samples.value[0])
    }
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
  <div class="page-head">
    <h1>DEMO 示范学习</h1>
    <p>
      DEMO 示范允许单人准备，但必须经指定审核人人工审核后发布，不适用正式双人标注与一致率门槛。
      本页只展示已发布的示范最终结果，演示与独立试标明确分离。
    </p>
  </div>

  <div v-if="loading" class="empty">加载中…</div>
  <div v-else-if="error" class="alert alert-error">{{ error }}</div>
  <div v-else-if="samples.length === 0" class="empty">
    暂无已发布的 DEMO 示范。任务创建者可创建 DEMO 任务，由指定审核人审核后发布。
  </div>
  <template v-else>
    <div class="row" style="margin-bottom: 14px">
      <label class="fld inline">
        示范案例
        <select :value="selected?.id" @change="select(samples.find((s) => s.id === ($event.target as HTMLSelectElement).value)!)">
          <option v-for="sample in samples" :key="sample.id" :value="sample.id">
            {{ sample.name }}（{{ sample.documentTitle }}）
          </option>
        </select>
      </label>
      <span class="spacer"></span>
      <span class="pill pill-demo">{{ taskKindLabel(selected?.kind ?? 'DEMO') }}</span>
      <span class="pill pill-ok">{{ selected?.guideVersionCode }}</span>
    </div>

    <div class="stepper">
      <button v-for="(label, index) in steps" :key="label" class="step-chip" :class="{ on: step === index }" @click="step = index">
        {{ index + 1 }}. {{ label }}
      </button>
    </div>

    <div v-if="sampleLoading" class="empty">正在加载所选示范…</div>
    <div v-else-if="sampleError" class="alert alert-error">{{ sampleError }}</div>
    <div v-else class="card">
      <!-- 步骤 1：原文与切割 -->
      <template v-if="step === 0">
        <h3>原文与颗粒度</h3>
        <p class="note">
          以句号、分号为第一次切割单位；逗号子句中同性质且无明显支持或反对关系时可合并为一个要素。
          过渡语与后方第一个要素合并，双引号内容以双引号为单位。
        </p>
        <div class="text-frame">
          <span
            v-for="segment in segments"
            :key="segment.segmentId"
            class="tseg"
            :class="{ on: activeSegment === segment.segmentId }"
            @click="activeSegment = segment.segmentId"
          >
            <i>P{{ segment.ordinal }}</i>{{ segment.quote }}
          </span>
        </div>
      </template>

      <!-- 步骤 2：要素类型 -->
      <template v-else-if="step === 1">
        <h3>要素类型</h3>
        <p class="note">
          非命题：IS 争议焦点、AS 态度声明、SS 总结性陈述、JG 判决依据、JD 判决结果、Non-O 其它。
          命题：SF/GF 事实判断、SM（含 SM-C）个别规范判断、GM 一般规范判断（必须选择具体子类型）。
        </p>
        <table class="tbl">
          <thead><tr><th style="width: 60px">序号</th><th>原文</th><th style="width: 110px">类型</th><th>说明</th></tr></thead>
          <tbody>
            <tr v-for="segment in segments" :key="segment.segmentId">
              <td><b style="color: var(--accent)">P{{ segment.ordinal }}</b></td>
              <td>{{ segment.quote }}</td>
              <td><LabelBadge :code="labelOf(segment.segmentId)" /></td>
              <td class="note">
                {{ labelOf(segment.segmentId)?.startsWith('GM') ? '一般规范判断（含子类型）'
                  : labelOf(segment.segmentId)?.startsWith('SM') ? '个别规范判断'
                  : labelOf(segment.segmentId) === 'SF' ? '个别事实判断'
                  : labelOf(segment.segmentId) === 'GF' ? '一般事实判断'
                  : labelOf(segment.segmentId) ? '非论证成分' : '—' }}
              </td>
            </tr>
          </tbody>
        </table>
      </template>

      <!-- 步骤 3：关系结构 -->
      <template v-else-if="step === 2">
        <h3>关系结构</h3>
        <p class="note">
          先标注支持关系，再从支持结构中区分组合与匹配，同时处理同一与反对。嵌套结构逐层保留，不得跨层合并。
        </p>
        <div class="expr-panel">
          <code v-for="(expression, index) in expressions" :key="index">{{ expression }}</code>
          <div v-if="expressions.length === 0" class="note">该示范没有关系结构。</div>
        </div>
        <table class="tbl mt">
          <thead><tr><th style="width: 70px">类型</th><th>展开表达式</th><th style="width: 80px">根关系</th></tr></thead>
          <tbody>
            <tr v-for="node in relationNodes" :key="node.id">
              <td><span class="rel-badge">{{ node.kind }}</span></td>
              <td><code>{{ exprOf(node) }}</code></td>
              <td>{{ (result?.roots ?? []).includes(node.id) ? '是' : '' }}</td>
            </tr>
            <tr v-if="relationNodes.length === 0"><td colspan="3" class="muted">无关系。</td></tr>
          </tbody>
        </table>
      </template>

      <!-- 步骤 4：图示 -->
      <template v-else>
        <h3>论证图示</h3>
        <p class="note">
          图示只是关系结构的派生结果：命题为矩形、关系为圆形；“+”节点表示组合或匹配；同一关系以框内“/”表示。
        </p>
        <GraphCanvas :graph="graph" />
        <div class="legend">
          <span><b>S</b>实心圆 ● 支持</span>
          <span><b>A</b>空心圆 ○ 反对</span>
          <span><b>J/M</b>带“+”圆 ⊕</span>
          <span><b>I</b>矩形内 “/”</span>
        </div>
      </template>
    </div>

    <div class="row">
      <button class="btn btn-ghost sm" :disabled="step === 0" @click="step--">上一步</button>
      <button class="btn btn-primary sm" :disabled="step === steps.length - 1" @click="step++">下一步</button>
      <span class="spacer"></span>
      <router-link v-if="selected" class="btn btn-ghost sm" to="/activities">参加教学活动与独立试标</router-link>
    </div>
  </template>
</template>
