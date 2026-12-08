<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { api, errorMessage } from '@/api/client'
import type {
  DraftView,
  ElementInput,
  ProposalView,
  RelationNodeInput,
  RuleSet,
  TaskView
} from '@/api/types'
import GraphCanvas from '@/components/GraphCanvas.vue'
import LabelBadge from '@/components/LabelBadge.vue'
import { toastError, toastOk, toastWarn } from '@/stores/toast'
import { punctuationPositions, sliceCp } from '@/utils/codepoints'
import { taskKindLabel } from '@/utils/task'

type Stage = 'segment' | 'element' | 'relation' | 'graph'
type Member = { type: 'segment' | 'relation'; id: string }

const route = useRoute()
const router = useRouter()
const taskId = String(route.params.id)

const task = ref<TaskView | null>(null)
const ruleSet = ref<RuleSet | null>(null)
const proposal = ref<ProposalView | null>(null)
const draft = ref<DraftView | null>(null)
const stage = ref<Stage>('segment')
const loading = ref(true)
const busy = ref(false)
const error = ref('')

const spans = ref<{ startCp: number; endCp: number }[]>([])
const selectedSpanIndex = ref<number | null>(null)
const elements = ref<ElementInput[]>([])
const relations = ref<RelationNodeInput[]>([])
const roots = ref<string[]>([])
const selectedSegmentId = ref<string | null>(null)
const highlightRelation = ref<string | null>(null)
const dirty = ref(false)

const builderKind = ref<'S' | 'A' | 'J' | 'M' | 'I'>('S')
const builderMembers = ref<Member[]>([])
const splitMode = ref(false)

const labels = computed(() => ruleSet.value?.labels ?? [])
const propositionLabels = computed(() =>
  labels.value.filter((label) => label.proposition && !['SM-C'].includes(label.code))
)
const nonPropositionLabels = computed(() => labels.value.filter((label) => !label.proposition))

const segments = computed(() => draft.value?.segments ?? [])
const selectedSegment = computed(() => segments.value.find((s) => s.segmentId === selectedSegmentId.value) ?? null)
const selectedLabel = computed(() => elements.value.find((e) => e.segmentId === selectedSegmentId.value) ?? null)

const reasonText = computed(() => proposal.value?.reasonText ?? '')

const stageEnabled = computed(() => ({
  segment: true,
  element: Boolean(task.value?.unifiedConfirmed),
  relation: Boolean(task.value?.unifiedConfirmed),
  graph: Boolean(task.value?.unifiedConfirmed)
}))

const currentKindDef = computed(() => relations.value.find((r) => r.id === highlightRelation.value) ?? null)

const builderHint = computed(() => {
  switch (builderKind.value) {
    case 'S':
      return '支持：两个有序参数，方向为支持者 → 被支持命题；注意直接性，不跨层标注传递支持。'
    case 'A':
      return '反对：两个有序参数，可指向命题或已建立的支持关系；跨类型攻击需从严把握。'
    case 'J':
      return '组合：至少两个不同成员，无方向，成员缺一不可，按序号升序显示。'
    case 'M':
      return '匹配：两个有序参数，匹配者 → 被匹配者；典型为个别判断匹配一般判断。'
    default:
      return '同一：至少两个语义等同的命题，无方向；建立后以最大序号命题作为后续代表。'
  }
})

const memberRequirement = computed(() => (['S', 'A', 'M'].includes(builderKind.value) ? 2 : 2))

const labelHelp = computed(() => {
  const code = selectedLabel.value?.labelCode
  return labels.value.find((label) => label.code === code) ?? null
})

const validityBanner = computed(() => {
  if (!draft.value) return null
  if (draft.value.staleSegmentation) {
    return '统一切割已更新：当前草稿基于旧切割版本，仅可查看历史；请重新确认后建立新草稿。'
  }
  if (draft.value.validity === 'STALE') {
    return '当前草稿已被标记为历史失效，不能提交或导出为当前成果。'
  }
  return null
})

const canEdit = computed(() => Boolean(task.value?.canAnnotate) && !draft.value?.staleSegmentation)

// ---------------------------------------------------------------- 加载

async function loadAll() {
  loading.value = true
  error.value = ''
  try {
    task.value = await api.get<TaskView>(`/tasks/${taskId}`)
    ruleSet.value = await api.get<RuleSet>(`/guides/${task.value.guideVersionId}`)
    if (task.value.canAnnotate) {
      await loadProposal()
    }
    if (task.value.unifiedConfirmed) {
      await loadDraft()
    }
  } catch (e) {
    error.value = errorMessage(e)
    toastError(error.value)
  } finally {
    loading.value = false
  }
}

async function loadProposal() {
  const data = await api.get<ProposalView & { revision: number }>(
    `/tasks/${taskId}/segmentation-proposals/me`
  )
  proposal.value = data
  if (data.spans.length > 0) {
    spans.value = data.spans.map((span) => ({ startCp: span.startCp, endCp: span.endCp }))
  } else {
    spans.value = [{ startCp: 0, endCp: data.reasonLengthCp }]
  }
}

async function loadDraft() {
  const data = await api.get<DraftView>(`/tasks/${taskId}/drafts/me`)
  draft.value = data
  elements.value = data.elements.map((element) => ({ ...element }))
  relations.value = data.relationNodes.map((node) => ({
    id: node.id,
    kind: node.kind,
    args: node.args.map((arg) => ({ ...arg }))
  }))
  roots.value = [...data.roots]
  if (!selectedSegmentId.value && data.segments.length > 0) {
    selectedSegmentId.value = data.segments[0].segmentId
  }
  dirty.value = false
}

// ---------------------------------------------------------------- 切割

function spanText(startCp: number, endCp: number): string {
  return sliceCp(reasonText.value, startCp, endCp)
}

function spanLength(startCp: number, endCp: number): number {
  return endCp - startCp
}

const splitCandidates = computed(() => {
  if (!splitMode.value || selectedSpanIndex.value === null) return []
  const span = spans.value[selectedSpanIndex.value]
  if (!span) return []
  const text = spanText(span.startCp, span.endCp)
  const candidates: { offset: number; preview: string; label: string }[] = []
  const sets = [
    { chars: '。', label: '句号' },
    { chars: '；;', label: '分号' },
    { chars: '，,', label: '逗号' },
    { chars: '：:', label: '冒号' }
  ]
  const seen = new Set<number>()
  for (const set of sets) {
    for (const position of punctuationPositions(text, set.chars)) {
      if (position <= 0 || position >= text.length || seen.has(position)) continue
      seen.add(position)
      candidates.push({
        offset: position,
        preview: sliceCp(text, Math.max(0, position - 12), position) + '｜' + sliceCp(text, position, position + 12),
        label: set.label
      })
    }
  }
  return candidates.sort((a, b) => a.offset - b.offset)
})

function selectSpan(index: number) {
  selectedSpanIndex.value = index
  splitMode.value = false
}

function mergeWithNext(index: number) {
  if (index >= spans.value.length - 1) return
  spans.value[index] = { startCp: spans.value[index].startCp, endCp: spans.value[index + 1].endCp }
  spans.value.splice(index + 1, 1)
  selectedSpanIndex.value = index
  dirty.value = true
}

function mergeWithPrevious(index: number) {
  if (index <= 0) return
  spans.value[index - 1] = { startCp: spans.value[index - 1].startCp, endCp: spans.value[index].endCp }
  spans.value.splice(index, 1)
  selectedSpanIndex.value = index - 1
  dirty.value = true
}

function splitAt(offset: number) {
  if (selectedSpanIndex.value === null) return
  const index = selectedSpanIndex.value
  const span = spans.value[index]
  const middle = span.startCp + offset
  if (middle <= span.startCp || middle >= span.endCp) return
  spans.value.splice(index, 1, { startCp: span.startCp, endCp: middle }, { startCp: middle, endCp: span.endCp })
  splitMode.value = false
  dirty.value = true
}

function resetSpans() {
  spans.value = [{ startCp: 0, endCp: proposal.value?.reasonLengthCp ?? 0 }]
  dirty.value = true
}

async function saveProposal() {
  if (!proposal.value) return
  busy.value = true
  try {
    const result = await api.put<ProposalView & { revision: number }>(
      `/tasks/${taskId}/segmentation-proposals/me`,
      { spans: spans.value },
      proposal.value.revision
    )
    proposal.value = result
    toastOk(`切割提案已保存（修订号 ${result.revision}）`)
    dirty.value = false
  } catch (e) {
    toastError(errorMessage(e))
  } finally {
    busy.value = false
  }
}

async function submitProposal() {
  if (!proposal.value) return
  if (dirty.value) {
    toastWarn('请先保存切割提案')
    return
  }
  busy.value = true
  try {
    await api.post(`/tasks/${taskId}/segmentation-proposals/submit`, {
      revision: proposal.value.revision,
      operationId: crypto.randomUUID()
    })
    toastOk('切割提案已提交，等待指定裁定者确认统一切割')
    await loadAll()
  } catch (e) {
    toastError(errorMessage(e))
  } finally {
    busy.value = false
  }
}

// ---------------------------------------------------------------- 要素

function setLabel(code: string) {
  if (!selectedSegmentId.value || !canEdit.value) return
  const existing = elements.value.find((e) => e.segmentId === selectedSegmentId.value)
  if (existing) {
    existing.labelCode = code
  } else {
    elements.value.push({ segmentId: selectedSegmentId.value, labelCode: code, propositionText: null })
  }
  dirty.value = true
}

function clearLabel() {
  if (!selectedSegmentId.value) return
  elements.value = elements.value.filter((e) => e.segmentId !== selectedSegmentId.value)
  dirty.value = true
}

function setPropositionText(value: string) {
  const existing = elements.value.find((e) => e.segmentId === selectedSegmentId.value)
  if (existing) {
    existing.propositionText = value || null
    dirty.value = true
  }
}

// ---------------------------------------------------------------- 关系

function addMember(type: Member['type'], id: string) {
  if (!id) return
  if (builderMembers.value.some((m) => m.type === type && m.id === id)) return
  builderMembers.value.push({ type, id })
}

function removeMember(index: number) {
  builderMembers.value.splice(index, 1)
}

function memberLabel(member: Member): string {
  if (member.type === 'segment') {
    const segment = segments.value.find((s) => s.segmentId === member.id)
    const element = elements.value.find((e) => e.segmentId === member.id)
    return `${segment ? 'P' + segment.ordinal : '?'}（${element?.labelCode ?? '未标注'}）`
  }
  const relation = relations.value.find((r) => r.id === member.id)
  return relation ? `${relation.kind}(…)` : '关系节点'
}

function addRelation() {
  const kind = builderKind.value
  const required = ['S', 'A', 'M'].includes(kind) ? 2 : 2
  if (builderMembers.value.length < required) {
    toastWarn(`${kind} 关系至少需要 ${required} 个参数`)
    return
  }
  if (['S', 'A', 'M'].includes(kind) && builderMembers.value.length !== 2) {
    toastWarn(`${kind} 关系恰好需要两个参数`)
    return
  }
  const id = crypto.randomUUID()
  relations.value.push({
    id,
    kind,
    args: builderMembers.value.map((member) =>
      member.type === 'segment' ? { segmentId: member.id } : { relationId: member.id }
    )
  })
  roots.value.push(id)
  builderMembers.value = []
  dirty.value = true
}

function removeRelation(id: string) {
  const dependents = relations.value.filter((relation) =>
    relation.args.some((arg) => arg.relationId === id)
  )
  if (dependents.length > 0 && !confirm('该关系被其他关系引用，删除后需要一并删除依赖关系。是否继续？')) {
    return
  }
  const toRemove = new Set<string>([id])
  let changed = true
  while (changed) {
    changed = false
    for (const relation of relations.value) {
      if (toRemove.has(relation.id)) continue
      if (relation.args.some((arg) => arg.relationId && toRemove.has(arg.relationId))) {
        toRemove.add(relation.id)
        changed = true
      }
    }
  }
  relations.value = relations.value.filter((relation) => !toRemove.has(relation.id))
  roots.value = roots.value.filter((root) => !toRemove.has(root))
  dirty.value = true
}

function toggleRoot(id: string) {
  const index = roots.value.indexOf(id)
  if (index >= 0) {
    roots.value.splice(index, 1)
  } else {
    roots.value.push(id)
  }
  dirty.value = true
}

function relationExpression(relation: RelationNodeInput): string {
  const parts = relation.args.map((arg) => {
    if (arg.segmentId) {
      const segment = segments.value.find((s) => s.segmentId === arg.segmentId)
      return segment ? `P${segment.ordinal}` : '?'
    }
    const child = relations.value.find((r) => r.id === arg.relationId)
    return child ? relationExpression(child) : '?'
  })
  return `${relation.kind}(${parts.join(', ')})`
}

// ---------------------------------------------------------------- 保存/提交

async function saveDraft() {
  if (!draft.value) return
  busy.value = true
  try {
    const result = await api.put<DraftView>(
      `/tasks/${taskId}/drafts/me`,
      { elements: elements.value, relationNodes: relations.value, roots: roots.value },
      draft.value.revision
    )
    draft.value = result
    elements.value = result.elements.map((element) => ({ ...element }))
    relations.value = result.relationNodes.map((node) => ({
      id: node.id,
      kind: node.kind,
      args: node.args.map((arg) => ({ ...arg }))
    }))
    roots.value = [...result.roots]
    dirty.value = false
    if (result.warnings.length > 0) {
      toastWarn(`草稿已保存，存在 ${result.warnings.length} 条指南提示`)
    } else {
      toastOk(`草稿已保存（修订号 ${result.revision}）`)
    }
  } catch (e) {
    toastError(errorMessage(e))
  } finally {
    busy.value = false
  }
}

async function submitAnnotation() {
  if (!draft.value) return
  if (dirty.value) {
    toastWarn('请先保存草稿')
    return
  }
  busy.value = true
  try {
    await api.post(`/tasks/${taskId}/submissions`, {
      draftRevision: draft.value.revision,
      segVersionId: draft.value.segVersionId,
      operationId: crypto.randomUUID()
    })
    toastOk('独立结果已提交，原始提交不可被覆盖')
    await loadAll()
  } catch (e) {
    toastError(errorMessage(e))
  } finally {
    busy.value = false
  }
}

function selectSegment(segmentId: string) {
  selectedSegmentId.value = segmentId
}

onMounted(loadAll)
</script>

<template>
  <div v-if="loading" class="empty">加载中…</div>
  <div v-else-if="error" class="alert alert-error">{{ error }}</div>
  <template v-else-if="task">
    <div class="wb-toolbar">
      <div class="wb-title">
        <b>{{ task.kind === 'DEMO' ? 'DEMO' : '正式' }}</b>
        <span>{{ task.name }}</span>
        <em>
          指南 {{ task.guideVersionCode }} · 我的身份 {{ task.myRole }}
          <template v-if="proposal"> · 我的切割提案修订号 {{ proposal.revision }}</template>
          <template v-if="draft"> · 草稿修订号 {{ draft.revision }}</template>
        </em>
      </div>

      <div class="stage-tabs">
        <button class="stage-tab" :class="{ on: stage === 'segment' }" @click="stage = 'segment'">① 文本切割</button>
        <button class="stage-tab" :class="{ on: stage === 'element' }" :disabled="!stageEnabled.element" @click="stage = 'element'">② 要素类型</button>
        <button class="stage-tab" :class="{ on: stage === 'relation' }" :disabled="!stageEnabled.relation" @click="stage = 'relation'">③ 关系标注</button>
        <button class="stage-tab" :class="{ on: stage === 'graph' }" :disabled="!stageEnabled.graph" @click="stage = 'graph'">④ 图示审查</button>
      </div>

      <span class="spacer"></span>

      <template v-if="stage === 'segment'">
        <button class="btn btn-ghost sm" :disabled="busy || !task.canAnnotate" @click="saveProposal">保存切割</button>
        <button class="btn btn-primary sm" :disabled="busy || !task.canAnnotate" @click="submitProposal">提交切割提案</button>
      </template>
      <template v-else>
        <button class="btn btn-ghost sm" :disabled="busy || !canEdit" @click="saveDraft">保存草稿</button>
        <button class="btn btn-primary sm" :disabled="busy || !canEdit" @click="submitAnnotation">提交独立结果</button>
      </template>
    </div>

    <div v-if="validityBanner" class="alert alert-warn">{{ validityBanner }}</div>
    <div v-if="!task.unifiedConfirmed" class="alert alert-info">
      本任务尚未确认统一切割。标注员先提交个人切割提案，由指定裁定者确认统一版本后，才能进入要素、关系与图示阶段。
    </div>
    <div v-if="draft && draft.submitted" class="alert alert-ok">
      本人在当前统一切割上已提交独立结果；仍可继续修订草稿并再次提交，历史提交不会被覆盖。
    </div>

    <div class="wb">
      <!-- 左栏：原文与片段 -->
      <section class="wb-col wb-left">
        <div class="wb-head">
          <b>左侧 · 原文与片段</b>
          <span>点击片段同步中间编辑对象与右侧图示</span>
        </div>
        <div class="wb-body">
          <template v-if="task.unifiedConfirmed && segments.length">
            <div class="wb-block">
              <h4>裁判理由原文 <router-link class="mini-link" to="/guide">切割规则</router-link></h4>
              <div class="text-frame">
                <span
                  v-for="segment in segments"
                  :key="segment.segmentId"
                  class="tseg"
                  :class="{ on: segment.segmentId === selectedSegmentId }"
                  @click="selectSegment(segment.segmentId)"
                >
                  <i>P{{ segment.ordinal }}</i>{{ segment.quote }}
                </span>
              </div>
            </div>
            <div class="wb-block">
              <h4>要素列表</h4>
              <div class="seg-list">
                <div
                  v-for="segment in segments"
                  :key="segment.segmentId"
                  class="seg-item"
                  :class="{ on: segment.segmentId === selectedSegmentId }"
                  @click="selectSegment(segment.segmentId)"
                >
                  <div class="si-head">
                    <b>P{{ segment.ordinal }}</b>
                    <LabelBadge :code="elements.find((e) => e.segmentId === segment.segmentId)?.labelCode" />
                    <span class="len">{{ segment.endCp - segment.startCp }} 码点</span>
                  </div>
                  <p>{{ segment.quote }}</p>
                </div>
              </div>
            </div>
          </template>
          <template v-else>
            <div class="wb-block">
              <h4>裁判理由原文（我的切割提案）</h4>
              <div class="text-frame">
                <span
                  v-for="(span, index) in spans"
                  :key="index"
                  class="tseg"
                  :class="{ on: selectedSpanIndex === index }"
                  @click="selectSpan(index)"
                >
                  <i>P{{ index + 1 }}</i>{{ spanText(span.startCp, span.endCp) }}
                </span>
              </div>
            </div>
          </template>
        </div>
      </section>

      <!-- 中栏 -->
      <section class="wb-col wb-mid">
        <div class="wb-head">
          <b>中间 · 标注操作</b>
          <span>
            <template v-if="stage === 'segment'">按指南 §2.3 以句号、分号为第一次切割单位</template>
            <template v-else-if="stage === 'element'">选择片段后给出要素类型与命题表达</template>
            <template v-else-if="stage === 'relation'">先支持，再组合/匹配，同步处理同一与反对</template>
            <template v-else>核对表达式、图示与警告后提交</template>
          </span>
        </div>
        <div class="wb-body">
          <!-- 阶段 1：切割 -->
          <template v-if="stage === 'segment'">
            <div class="rule-inline">
              <p>句号/分号为第一次切割；逗号子句中同性质且无明显支持或反对关系时可合并为一个要素。过渡语与后方第一个要素合并。</p>
            </div>
            <div class="row" style="margin: 8px 0">
              <span class="note">共 {{ spans.length }} 个片段 · 覆盖 {{ spans.length ? spans[spans.length - 1].endCp : 0 }} / {{ proposal?.reasonLengthCp }} 码点</span>
              <span class="spacer"></span>
              <button class="btn-mini" :disabled="!canEdit" @click="resetSpans">恢复为整段</button>
            </div>

            <div v-for="(span, index) in spans" :key="index" class="seg-item" :class="{ on: selectedSpanIndex === index }" @click="selectSpan(index)">
              <div class="si-head">
                <b>P{{ index + 1 }}</b>
                <span class="len">{{ spanLength(span.startCp, span.endCp) }} 码点</span>
              </div>
              <p>{{ spanText(span.startCp, span.endCp) }}</p>
              <div v-if="selectedSpanIndex === index && canEdit" class="row tight mt-sm">
                <button class="btn-mini" :disabled="index === 0" @click.stop="mergeWithPrevious(index)">与上一段合并</button>
                <button class="btn-mini" :disabled="index === spans.length - 1" @click.stop="mergeWithNext(index)">与下一段合并</button>
                <button class="btn-mini" @click.stop="splitMode = !splitMode">{{ splitMode ? '取消拆分' : '在此段拆分' }}</button>
              </div>

              <div v-if="selectedSpanIndex === index && splitMode" class="builder mt-sm">
                <p class="note">选择拆分位置（按标点候选）：</p>
                <div v-if="splitCandidates.length === 0" class="note">该片段内没有可用标点候选。</div>
                <button
                  v-for="candidate in splitCandidates"
                  :key="candidate.offset"
                  class="split-opt btn-ghost"
                  style="display: block; width: 100%; text-align: left; margin-bottom: 5px; padding: 6px 9px; border: 1px solid var(--line-2); border-radius: 5px; background: #fff; cursor: pointer; font-size: 12.5px"
                  @click.stop="splitAt(candidate.offset)"
                >
                  <b>{{ candidate.label }}</b> · {{ candidate.preview }}
                </button>
              </div>
            </div>

            <div class="row mt">
              <button class="btn btn-ghost sm" :disabled="busy || !canEdit" @click="saveProposal">保存草案</button>
              <button class="btn btn-primary sm" :disabled="busy || !canEdit || proposal?.state === 'SUBMITTED'" @click="submitProposal">
                提交切割提案
              </button>
              <span v-if="proposal?.state === 'SUBMITTED'" class="pill pill-ok">已提交，等待裁定</span>
            </div>
          </template>

          <!-- 阶段 2：要素 -->
          <template v-else-if="stage === 'element'">
            <div v-if="!selectedSegment" class="empty">请在左侧选择一个片段。</div>
            <template v-else>
              <div class="info-box" style="margin-bottom: 12px">
                <div class="row">
                  <b style="color: var(--accent)">P{{ selectedSegment.ordinal }}</b>
                  <span class="spacer"></span>
                  <button v-if="canEdit" class="btn-mini" @click="clearLabel">清除标注</button>
                </div>
                <p style="margin-top: 6px">{{ selectedSegment.quote }}</p>
              </div>

              <h4>命题（真值可判断）</h4>
              <div class="tag-pane">
                <button
                  v-for="label in propositionLabels"
                  :key="label.code"
                  class="tag-btn"
                  :class="{ on: selectedLabel?.labelCode === label.code }"
                  :disabled="!canEdit"
                  @click="setLabel(label.code)"
                >
                  <code>{{ label.code }}</code>
                  <span>{{ label.definition.slice(0, 14) }}</span>
                </button>
              </div>

              <h4>非论证成分</h4>
              <div class="tag-pane">
                <button
                  v-for="label in nonPropositionLabels"
                  :key="label.code"
                  class="tag-btn np"
                  :class="{ on: selectedLabel?.labelCode === label.code }"
                  :disabled="!canEdit"
                  @click="setLabel(label.code)"
                >
                  <code>{{ label.code }}</code>
                  <span>{{ label.definition.slice(0, 14) }}</span>
                </button>
              </div>

              <div v-if="labelHelp" class="rule-inline">
                <p><b>{{ labelHelp.code }}</b>：{{ labelHelp.definition }}</p>
                <p class="note">一般规范判断必须选择具体子类型；能归入 GM-L 至 GM-M 时不使用 GM-O。</p>
              </div>

              <label class="fld mt">
                提取的命题表达（原文非陈述句时填写，不改变证据文本）
                <textarea
                  :value="selectedLabel?.propositionText ?? ''"
                  rows="2"
                  :disabled="!canEdit"
                  placeholder="例如：双方签订的租赁合同于 2021 年 6 月 30 日到期后继续有效"
                  @input="setPropositionText(($event.target as HTMLTextAreaElement).value)"
                ></textarea>
              </label>

              <div class="row mt">
                <button class="btn btn-ghost sm" :disabled="busy || !canEdit" @click="saveDraft">保存草稿</button>
                <span class="note">已标注 {{ elements.filter((e) => e.labelCode).length }} / {{ segments.length }} 个片段</span>
              </div>
            </template>
          </template>

          <!-- 阶段 3：关系 -->
          <template v-else-if="stage === 'relation'">
            <div class="builder">
              <div class="kind-row">
                <button
                  v-for="kind in (['S', 'A', 'J', 'M', 'I'] as const)"
                  :key="kind"
                  class="kind-btn"
                  :class="{ on: builderKind === kind }"
                  @click="builderKind = kind"
                >
                  <b>{{ kind }}</b>
                  <em>{{ { S: '支持', A: '反对', J: '组合', M: '匹配', I: '同一' }[kind] }}</em>
                </button>
              </div>
              <p class="note">{{ builderHint }}</p>

              <div class="row tight mt-sm">
                <select class="btn-mini" style="min-width: 190px" @change="addMember('segment', ($event.target as HTMLSelectElement).value); ($event.target as HTMLSelectElement).value = ''">
                  <option value="">添加命题片段…</option>
                  <option v-for="segment in segments" :key="segment.segmentId" :value="segment.segmentId">
                    P{{ segment.ordinal }} · {{ elements.find((e) => e.segmentId === segment.segmentId)?.labelCode ?? '未标注' }}
                  </option>
                </select>
                <select class="btn-mini" style="min-width: 190px" @change="addMember('relation', ($event.target as HTMLSelectElement).value); ($event.target as HTMLSelectElement).value = ''">
                  <option value="">添加子关系…</option>
                  <option v-for="relation in relations" :key="relation.id" :value="relation.id">
                    {{ relationExpression(relation) }}
                  </option>
                </select>
              </div>

              <div class="member-list">
                <div v-for="(member, index) in builderMembers" :key="`${member.type}-${member.id}`" class="member-row">
                  <b>{{ index + 1 }}</b>
                  <span>{{ memberLabel(member) }}</span>
                  <span class="spacer"></span>
                  <button class="btn-mini" @click="removeMember(index)">移除</button>
                </div>
                <div v-if="builderMembers.length === 0" class="note">尚未选择参数。S/A/M 需要两个参数，J/I 至少两个。</div>
              </div>

              <div class="row">
                <button class="btn btn-primary sm" :disabled="!canEdit || builderMembers.length < memberRequirement" @click="addRelation">
                  添加 {{ builderKind }} 关系
                </button>
                <span class="note">共 {{ relations.length }} 个关系节点</span>
              </div>
            </div>

            <h4 class="mt">当前关系</h4>
            <div class="rel-list">
              <div v-if="relations.length === 0" class="empty">尚无关系。无关系也可以提交，系统不强迫编造关系。</div>
              <div
                v-for="relation in relations"
                :key="relation.id"
                class="rel-row"
                :class="{ on: highlightRelation === relation.id }"
                @click="highlightRelation = relation.id"
              >
                <div class="rr-head">
                  <span class="rel-badge">{{ relation.kind }}</span>
                  <span class="note">{{ { S: '支持', A: '反对', J: '组合', M: '匹配', I: '同一' }[relation.kind] }}</span>
                  <span class="spacer"></span>
                  <button class="btn-mini" :disabled="!canEdit" @click.stop="toggleRoot(relation.id)">
                    {{ roots.includes(relation.id) ? '从根列表移除' : '加入根列表' }}
                  </button>
                  <button class="btn-mini" :disabled="!canEdit" @click.stop="removeRelation(relation.id)">删除</button>
                </div>
                <code>{{ relationExpression(relation) }}</code>
              </div>
            </div>

            <div class="row mt">
              <button class="btn btn-ghost sm" :disabled="busy || !canEdit" @click="saveDraft">保存草稿</button>
              <span class="note">根关系 {{ roots.length }} 个（图中展示的顶层结构）</span>
            </div>
          </template>

          <!-- 阶段 4：图示审查 -->
          <template v-else>
            <div class="row">
              <h4 style="margin: 0">结构检查</h4>
              <span class="spacer"></span>
              <button class="btn btn-ghost sm" :disabled="busy || !canEdit" @click="saveDraft">保存并重新校验</button>
            </div>

            <div v-if="draft?.warnings?.length" class="mt">
              <div v-for="(warning, index) in draft.warnings" :key="index" class="alert alert-warn">
                <b>{{ warning.code }}<template v-if="warning.guideSection"> · {{ warning.guideSection }}</template></b>
                {{ warning.message }}
              </div>
            </div>
            <div v-else class="alert alert-ok">结构校验通过：引用、参数数量、重复与循环引用均未发现问题。</div>

            <h4 class="mt">形式化表达式</h4>
            <div class="expr-panel">
              <div v-if="!draft?.expressions?.length" class="note">尚无根关系，表达式为空。</div>
              <code v-for="(expression, index) in draft?.expressions" :key="index">{{ expression }}</code>
            </div>

            <h4 class="mt">要素完成度</h4>
            <div class="seg-list" style="max-height: 220px">
              <div v-for="segment in segments" :key="segment.segmentId" class="seg-item" :class="{ on: segment.segmentId === selectedSegmentId }" @click="selectSegment(segment.segmentId)">
                <div class="si-head">
                  <b>P{{ segment.ordinal }}</b>
                  <LabelBadge :code="elements.find((e) => e.segmentId === segment.segmentId)?.labelCode" />
                  <span class="len">{{ segment.endCp - segment.startCp }} 码点</span>
                </div>
              </div>
            </div>

            <div class="row mt">
              <button class="btn btn-primary" :disabled="busy || !canEdit" @click="submitAnnotation">提交独立结果</button>
              <span class="note">提交后生成不可覆盖的快照，仅供本任务指定裁定者读取。</span>
            </div>
          </template>
        </div>
      </section>

      <!-- 右栏：图示 -->
      <section class="wb-col wb-right">
        <div class="wb-head">
          <b>右侧 · 论证图示与关系结构</b>
          <span>命题为矩形、关系为圆形；点击图元定位原文</span>
        </div>
        <div class="wb-body">
          <GraphCanvas
            :graph="draft?.graph"
            :highlight="highlightRelation"
            @select-segment="selectSegment"
            @select-relation="(ids) => (highlightRelation = ids[0] ?? null)"
          />
          <div class="legend">
            <span><b>S</b>实心圆 ● 支持</span>
            <span><b>A</b>空心圆 ○ 反对</span>
            <span><b>J</b>带“+”圆 ⊕ 无向</span>
            <span><b>M</b>带“+”圆 ⊕ 有向</span>
            <span><b>I</b>矩形内 “/”</span>
          </div>

          <div v-if="currentKindDef" class="rule-inline mt">
            <p>已选关系 <b>{{ currentKindDef.kind }}</b>：{{ relationExpression(currentKindDef) }}</p>
            <p class="note">P 序号仅用于显示；服务端关系引用始终使用片段稳定 ID。</p>
          </div>

          <h4 class="mt">规范图示说明</h4>
          <p class="note">
            命题节点只显示序号，不显示类型；类型在左侧列表中显示。M(J(…), pg) 的组合与匹配合并为一个“+”节点；
            S(M(ps,pg), pj) 的支持边自被匹配的一般判断节点引出。图示只是结构的派生结果，不写回语义结构。
          </p>
        </div>
      </section>
    </div>

    <div class="row mt">
      <router-link class="btn btn-ghost sm" :to="`/tasks/${taskId}/result`">查看成果与导出</router-link>
      <router-link class="btn btn-ghost sm" to="/tasks">返回任务列表</router-link>
    </div>
  </template>
</template>
