<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { api, errorMessage } from '@/api/client'
import type { GraphView, TaskView } from '@/api/types'
import GraphCanvas from '@/components/GraphCanvas.vue'
import LabelBadge from '@/components/LabelBadge.vue'
import PageHeader from '@/components/PageHeader.vue'
import LoadError from '@/components/LoadError.vue'
import { hasRole } from '@/stores/session'
import { toastError } from '@/stores/toast'

const samples = ref<TaskView[]>([])
const selected = ref<TaskView | null>(null)
const segments = ref<{ segmentId: string; ordinal: number; startCp: number; endCp: number; quote: string }[]>([])
const result = ref<Record<string, any> | null>(null)
const graph = ref<GraphView | null>(null)
const step = ref(0)
const loading = ref(true)
const error = ref('')
const activeSegment = ref<string | null>(null)
const highlightRelation = ref<string | null>(null)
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
const activeSegmentObj = computed(() =>
  activeSegment.value ? segments.value.find((s) => s.segmentId === activeSegment.value) ?? null : null
)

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
  highlightRelation.value = null
  segments.value = []
  result.value = null
  graph.value = null
  sampleError.value = ''
  sampleLoading.value = true
  try {
    const loadedSegments = await api.get<typeof segments.value>(`/tasks/${sample.id}/unified-segments`)
    const bundle = sample.publishedDemoId
      ? await api.get<{ result: Record<string, unknown>; graph: GraphView }>(`/tasks/${sample.id}/results/${sample.publishedDemoId}`)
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
  error.value = ''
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
  <PageHeader
    title="DEMO 示范学习"
    :breadcrumbs="[{ label: '首页', to: '/' }, { label: 'DEMO 示范学习' }]"
  >
    <template #actions>
      <router-link v-if="hasRole('TEACHER', 'STUDENT', 'ANNOTATOR')" class="btn btn-ghost sm" to="/activities">前往教学活动与独立试标</router-link>
    </template>
  </PageHeader>
  <div v-if="!hasRole('TEACHER', 'STUDENT', 'ANNOTATOR')" class="alert alert-info">
    教学活动需要相应角色与活动成员资格。可前往<router-link to="/">首页申请学生或标注员角色</router-link>，教师角色请联系管理员；审批后由教师加入教学活动。
  </div>

  <div v-if="loading" class="empty">加载示范案例…</div>
  <LoadError v-else-if="error" :error="error" @retry="load" />
  <div v-else-if="samples.length === 0" class="empty">
    暂无已发布的 DEMO 示范。任务创建者可创建 DEMO 任务，由指定审核人审核后发布。
  </div>
  <template v-else>
    <div class="card demo-sample" style="padding: 16px; margin-bottom: 14px">
      <div class="row">
        <label class="fld inline demo-selector">
          <span>示范案例</span>
          <select :value="selected?.id" @change="select(samples.find((s) => s.id === ($event.target as HTMLSelectElement).value)!)">
            <option v-for="sample in samples" :key="sample.id" :value="sample.id">
              {{ sample.name }}
            </option>
          </select>
        </label>
      </div>
      <p class="demo-summary">{{ selected?.documentTitle }}<template v-if="selected?.guideVersionCode"> · 指南 {{ selected.guideVersionCode }}</template></p>
    </div>

    <div class="stepper" role="group" aria-label="示范学习步骤">
      <button
        v-for="(label, index) in steps"
        :key="label"
        type="button"
        class="step-chip"
        :aria-pressed="step === index" :class="{ on: step === index }"
        @click="step = index"
      >
        {{ index + 1 }}. {{ label }}
      </button>
    </div>

    <div v-if="sampleLoading" class="empty">正在加载所选示范…</div>
    <LoadError v-else-if="sampleError" :error="sampleError" @retry="selected && select(selected)" />
    <section v-else class="card">
      <!-- 步骤 1：原文与切割 -->
      <template v-if="step === 0">
        <div class="card-head">
          <h2>1. 原文与颗粒度切割</h2>
          <span class="spacer"></span>
          <span class="note">共 {{ segments.length }} 个统一片段</span>
        </div>
        <div class="text-frame">
          <button
            type="button"
            v-for="segment in segments"
            :key="segment.segmentId"
            class="tseg"
            :aria-pressed="activeSegment === segment.segmentId" :class="{ on: activeSegment === segment.segmentId }"
            @click="activeSegment = segment.segmentId"
          >
            <i>P{{ segment.ordinal }}</i>{{ segment.quote }}
          </button>
        </div>
      </template>

      <!-- 步骤 2：要素类型 -->
      <template v-else-if="step === 1">
        <div class="card-head">
          <h2>2. 要素类型标注</h2>
          <span class="spacer"></span>
          <span class="note">15 个互斥叶标签</span>
        </div>
        <div class="table-wrap">
          <table class="tbl">
            <thead><tr><th style="width: 60px">序号</th><th>原文</th><th style="width: 110px">类型</th><th>归类说明</th></tr></thead>
            <tbody>
              <tr v-for="segment in segments" :key="segment.segmentId">
                <td><b class="mono" style="color: var(--accent)">P{{ segment.ordinal }}</b></td>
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
        </div>
      </template>

      <!-- 步骤 3：关系结构 -->
      <template v-else-if="step === 2">
        <div class="card-head">
          <h2>3. 论证关系结构</h2>
          <span class="spacer"></span>
          <span class="note">共 {{ relationNodes.length }} 个关系节点</span>
        </div>
        <div class="expr-panel">
          <code v-for="(expression, index) in expressions" :key="index">{{ expression }}</code>
          <div v-if="expressions.length === 0" class="note">该示范没有关系结构。</div>
        </div>
        <div class="table-wrap mt">
          <table class="tbl">
            <thead><tr><th style="width: 70px">类型</th><th>展开表达式</th><th style="width: 80px">根关系</th></tr></thead>
            <tbody>
              <tr v-for="node in relationNodes" :key="node.id">
                <td><span class="rel-badge" :class="`rel-${node.kind}`">{{ node.kind }}</span></td>
                <td><code>{{ exprOf(node) }}</code></td>
                <td>{{ (result?.roots ?? []).includes(node.id) ? '是' : '' }}</td>
              </tr>
              <tr v-if="relationNodes.length === 0"><td colspan="3" class="muted">无关系。</td></tr>
            </tbody>
          </table>
        </div>
      </template>

      <!-- 步骤 4：图示 -->
      <template v-else>
        <div class="card-head">
          <h2>4. 论证图示</h2>
          <span class="spacer"></span>
          <span class="note">点击命题节点可高亮对应图元</span>
        </div>
        <GraphCanvas
          :graph="graph"
          :highlight="highlightRelation"
          :selected-segment-id="activeSegment"
          @select-segment="(id) => (activeSegment = id)"
          @select-relation="(ids) => (highlightRelation = ids[0] ?? null)"
        />
        <div class="legend">
          <span class="legend-item"><span class="legend-dot sym-S">●</span><b>S</b>支持</span>
          <span class="legend-item"><span class="legend-dot sym-A">○</span><b>A</b>反对</span>
          <span class="legend-item"><span class="legend-dot sym-J">+</span><b>J</b>组合</span>
          <span class="legend-item"><span class="legend-dot sym-M">+</span><b>M</b>匹配</span>
          <span class="legend-item"><span class="legend-dot sym-I">/</span><b>I</b>同一</span>
        </div>
        <div v-if="activeSegmentObj" class="info-box mt-sm">
          <div class="row tight">
            <b class="mono" style="color: var(--accent)">所选命题 · P{{ activeSegmentObj.ordinal }}</b>
            <LabelBadge :code="labelOf(activeSegmentObj.segmentId)" />
          </div>
          <p class="reading-evidence mt-sm">{{ activeSegmentObj.quote }}</p>
        </div>
        <p v-else class="note mt-sm">点击上方论证图中的命题节点，可在此核对对应原文片段与要素标签。</p>
      </template>
    </section>

    <div class="row">
      <button type="button" class="btn btn-ghost sm" :disabled="step === 0" @click="step--">上一步</button>
      <button type="button" class="btn btn-primary sm" :disabled="step === steps.length - 1" @click="step++">下一步</button>
    </div>
  </template>
</template>

<style scoped>
.demo-selector { flex: 1 1 340px; min-width: 0; max-width: 100%; }
.demo-selector > span { flex-shrink: 0; }
.demo-selector select { width: 100%; max-width: 560px; min-width: 0; font-size: 16px; text-overflow: ellipsis; }
.demo-summary { margin-top: 10px; font-size: 15px; line-height: 1.75; color: var(--ink-2); overflow-wrap: anywhere; }
.tseg { font: inherit; color: inherit; text-align: left; }
.tseg:focus-visible { outline: none; box-shadow: var(--focus-ring); }
.text-frame { font-family: var(--font-serif); font-size: var(--text-reading); line-height: 2; }
.step-chip { font-size: 15px; min-height: 38px; }
.tbl td:nth-child(2) { font-family: var(--font-serif); font-size: var(--text-reading); line-height: 1.85; }
@media(max-width:640px) {
  .demo-selector { width: 100%; flex-basis: 100%; flex-direction: column; align-items: stretch; }
  .demo-selector select { max-width: 100%; }
}
</style>
