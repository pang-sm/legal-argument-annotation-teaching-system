<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRoute } from 'vue-router'
import { api, errorMessage } from '@/api/client'
import type { RuleSet, TaskView } from '@/api/types'
import GraphCanvas from '@/components/GraphCanvas.vue'
import LoadError from '@/components/LoadError.vue'
import LabelBadge from '@/components/LabelBadge.vue'
import { toastError } from '@/stores/toast'
import { useSegmentationProposal } from '@/composables/useSegmentationProposal'
import { useAnnotationDraft } from '@/composables/useAnnotationDraft'
import { useUnsavedChanges } from '@/composables/useUnsavedChanges'
import { roleLabel } from '@/utils/task'

type Stage = 'segment' | 'element' | 'relation' | 'graph'
type MobilePane = 'left' | 'mid' | 'right'

const route = useRoute()
const taskId = String(route.params.id)
const task = ref<TaskView | null>(null)
const ruleSet = ref<RuleSet | null>(null)
const stage = ref<Stage>('segment')
const mobilePane = ref<MobilePane>('mid')
const onlyUnlabeled = ref(false)
const loading = ref(true)
const busy = ref(false)
const error = ref('')

const {
  proposal,
  spans,
  selectedSpanIndex,
  splitMode,
  proposalDirty,
  canEditProposal,
  splitCandidates,
  loadProposal,
  spanText,
  spanLength,
  selectSpan,
  mergeWithNext,
  mergeWithPrevious,
  splitAt,
  resetSpans,
  saveProposal,
  submitProposal
} = useSegmentationProposal(taskId, task, busy, refreshTask)

const {
  draft,
  elements,
  relations,
  roots,
  selectedSegmentId,
  highlightRelation,
  draftDirty,
  builderKind,
  builderMembers,
  propositionLabels,
  nonPropositionLabels,
  segments,
  selectedSegment,
  selectedLabel,
  currentKindDef,
  builderHint,
  memberRequirement,
  labelHelp,
  validityBanner,
  canEdit,
  loadDraft,
  setLabel,
  clearLabel,
  setPropositionText,
  addMember,
  removeMember,
  memberLabel,
  addRelation,
  removeRelation,
  toggleRoot,
  relationExpression,
  saveDraft,
  submitAnnotation,
  restartDraft,
  selectSegment
} = useAnnotationDraft(taskId, task, ruleSet, busy, refreshTask)

useUnsavedChanges(computed(() => proposalDirty.value || draftDirty.value || builderMembers.value.length > 0))

const stageEnabled = computed(() => ({
  element: Boolean(task.value?.unifiedConfirmed),
  relation: Boolean(task.value?.unifiedConfirmed),
  graph: Boolean(task.value?.unifiedConfirmed)
}))

const labeledCount = computed(() => elements.value.filter((e) => Boolean(e.labelCode)).length)
const labeledPercent = computed(() =>
  segments.value.length > 0 ? Math.round((labeledCount.value / segments.value.length) * 100) : 0
)

const filteredSegments = computed(() => {
  if (!onlyUnlabeled.value) return segments.value
  return segments.value.filter((seg) => !elements.value.find((e) => e.segmentId === seg.segmentId)?.labelCode)
})

const selectedSegmentIndex = computed(() =>
  segments.value.findIndex((seg) => seg.segmentId === selectedSegmentId.value)
)

const docTypeLabel = computed(() => {
  switch (task.value?.documentType) {
    case 'ORDINARY':
      return '普通裁判文书'
    case 'GUIDING':
      return '指导性案例'
    case 'REFERENCE':
      return '参考案例'
    default:
      return task.value?.documentType ?? ''
  }
})

const saveStatus = computed(() => {
  if (stage.value === 'segment') {
    if (proposalDirty.value) return { cls: 'pill-demo', text: '切割提案有未保存修改' }
    if (proposal.value?.state === 'SUBMITTED') return { cls: 'pill-ok', text: '切割提案已提交' }
    return { cls: 'pill-off', text: '切割提案已同步' }
  }
  if (draftDirty.value) return { cls: 'pill-demo', text: '标注草稿有未保存修改' }
  if (draft.value?.submitted) return { cls: 'pill-ok', text: '已提交独立结果（草稿已同步）' }
  return { cls: 'pill-off', text: '标注草稿已同步' }
})

function labelTagClass(code: string): string {
  if (code.startsWith('GM')) return 'tag-GM'
  if (code.startsWith('SM')) return 'tag-SM'
  if (code === 'SF') return 'tag-SF'
  if (code === 'GF') return 'tag-GF'
  return ''
}

function stepSegment(delta: number) {
  if (segments.value.length === 0) return
  const next = selectedSegmentIndex.value + delta
  if (next >= 0 && next < segments.value.length) {
    selectSegment(segments.value[next].segmentId)
  }
}

function relationKindName(kind: string): string {
  return { S: '支持', A: '反对', J: '组合', M: '匹配', I: '同一' }[kind] ?? kind
}

function relationSymbol(kind: string): string {
  return { S: '●', A: '○', J: '⊕', M: '⊕→', I: '/' }[kind] ?? ''
}

async function refreshTask() {
  task.value = await api.get<TaskView>(`/tasks/${taskId}`)
  if (task.value.unifiedConfirmed && !draft.value) await loadDraft()
}

async function loadAll() {
  loading.value = true
  error.value = ''
  try {
    await refreshTask()
    ruleSet.value = await api.get<RuleSet>(`/guides/${task.value!.guideVersionId}`)
    if (task.value!.canAnnotate) await loadProposal()
  } catch (e) {
    error.value = errorMessage(e)
    toastError(error.value)
  } finally {
    loading.value = false
  }
}

onMounted(loadAll)
</script>

<template>
  <div v-if="loading" class="empty">加载工作台数据…</div>
  <LoadError v-else-if="error" :error="error" @retry="loadAll" />
  <template v-else-if="task">
    <!-- 顶部工作台上下文与阶段工具栏 -->
    <section class="wb-toolbar" aria-label="工作台状态与操作栏">
      <div class="wb-toolbar-top">
        <div class="wb-title">
          <div class="wb-title-line">
            <span :class="task.kind === 'DEMO' ? 'pill pill-demo' : 'pill pill-formal'">
              {{ task.kind === 'DEMO' ? 'DEMO' : '正式' }}
            </span>
            <span>{{ task.name }}</span>
            <span v-if="docTypeLabel" class="pill pill-off">{{ docTypeLabel }}</span>
          </div>
          <em>
            指南 {{ task.guideVersionCode }}
            · {{ task.unifiedConfirmed ? `统一切割已确认（${segments.length} 段）` : '尚未统一切割' }}
            · 身份 {{ roleLabel(task.myRole) }}
            <template v-if="proposal"> · 切割修订 {{ proposal.revision }}</template>
            <template v-if="draft"> · 草稿修订 {{ draft.revision }}</template>
          </em>
        </div>

        <span class="spacer"></span>

        <span class="pill" :class="saveStatus.cls">{{ saveStatus.text }}</span>
      </div>

      <div class="wb-toolbar-bottom">
        <div class="stage-tabs" role="tablist" aria-label="四阶段标注流程">
          <button type="button" class="stage-tab" :class="{ on: stage === 'segment' }" @click="stage = 'segment'">① 文本切割</button>
          <button type="button" class="stage-tab" :class="{ on: stage === 'element' }" :disabled="!stageEnabled.element" @click="stage = 'element'">② 要素类型</button>
          <button type="button" class="stage-tab" :class="{ on: stage === 'relation' }" :disabled="!stageEnabled.relation" @click="stage = 'relation'">③ 关系标注</button>
          <button type="button" class="stage-tab" :class="{ on: stage === 'graph' }" :disabled="!stageEnabled.graph" @click="stage = 'graph'">④ 图示审查</button>
        </div>

        <span class="spacer"></span>

        <template v-if="stage === 'segment'">
          <button type="button" class="btn btn-ghost sm" :disabled="!canEditProposal" @click="saveProposal">保存切割</button>
          <button type="button" class="btn btn-primary sm" :disabled="!canEditProposal" @click="submitProposal">提交切割提案</button>
        </template>
        <template v-else>
          <button type="button" class="btn btn-ghost sm" :disabled="busy || !canEdit" @click="saveDraft">保存草稿</button>
          <button type="button" class="btn btn-primary sm" :disabled="busy || !canEdit" @click="submitAnnotation">提交独立结果</button>
        </template>
      </div>
    </section>

    <!-- 状态提示条 -->
    <div v-if="proposalDirty || draftDirty" class="alert alert-info" role="status">
      <span v-if="proposalDirty">个人切割提案有未保存修改（切换阶段不会丢失，提交前请先保存）。</span>
      <span v-if="draftDirty">要素与关系草稿有未保存修改（切换阶段不会丢失，提交前请先保存）。</span>
    </div>
    <div v-if="validityBanner" class="alert alert-warn" role="alert">
      <div class="alert-row">
        <div class="alert-content">{{ validityBanner }}</div>
        <div v-if="draft?.staleSegmentation && task.canAnnotate" class="alert-actions">
          <button type="button" class="btn btn-warn sm" :disabled="busy" @click="restartDraft">基于当前切割建立空白草稿</button>
        </div>
      </div>
    </div>
    <div v-if="!task.unifiedConfirmed" class="alert alert-info">
      本任务尚未确认统一切割。请先提交个人切割提案，待指定裁定者确认统一版本后，再进入要素、关系与图示阶段。
    </div>
    <div v-if="draft && draft.submitted" class="alert alert-ok">
      本人在当前统一切割上已提交独立结果；仍可继续修订草稿并再次提交，历史快照不会被覆盖。
    </div>

    <!-- 窄屏面板切换器（仅 < 920px 显示） -->
    <div class="wb-pane-switch" role="tablist" aria-label="窄屏面板切换">
      <button type="button" class="btn-mini" :class="{ on: mobilePane === 'left' }" @click="mobilePane = 'left'">原文与片段</button>
      <button type="button" class="btn-mini" :class="{ on: mobilePane === 'mid' }" @click="mobilePane = 'mid'">当前阶段编辑</button>
      <button type="button" class="btn-mini" :class="{ on: mobilePane === 'right' }" @click="mobilePane = 'right'">论证图示</button>
    </div>

    <!-- 三栏工作台主体 -->
    <div class="wb">
      <!-- 左栏：原文定位与片段目录 -->
      <section class="wb-col wb-left" :class="{ 'pane-hidden-mobile': mobilePane !== 'left' }">
        <div class="wb-head">
          <b>原文与片段导航</b>
          <span>点击片段双向定位编辑区与图示</span>
        </div>
        <div class="wb-body">
          <template v-if="stage !== 'segment' && task.unifiedConfirmed && segments.length">
            <div class="wb-block">
              <div class="row tight mb-sm">
                <h4 style="margin: 0">裁判理由原文</h4>
                <router-link class="mini-link" to="/guide">切割规则</router-link>
                <span class="spacer"></span>
                <span class="note">{{ segments.length }} 段</span>
              </div>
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
              <div class="row tight mb-sm">
                <h4 style="margin: 0">片段列表</h4>
                <span class="spacer"></span>
                <span class="note">已标 {{ labeledCount }}/{{ segments.length }}</span>
                <button
                  type="button"
                  class="btn-mini"
                  :class="{ on: onlyUnlabeled }"
                  @click="onlyUnlabeled = !onlyUnlabeled"
                >
                  {{ onlyUnlabeled ? '显示全部' : '仅未标注' }}
                </button>
              </div>
              <div class="progress-bar mb-sm" aria-label="要素标注完成度">
                <div
                  class="progress-fill"
                  :class="{ ok: labeledPercent === 100 }"
                  :style="{ width: `${labeledPercent}%` }"
                ></div>
              </div>
              <div class="seg-list">
                <div v-if="filteredSegments.length === 0" class="empty">当前筛选条件下无片段。</div>
                <div
                  v-for="segment in filteredSegments"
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
              <div class="row tight mb-sm">
                <h4 style="margin: 0">裁判理由原文（我的切割提案）</h4>
                <span class="spacer"></span>
                <span class="note">{{ spans.length }} 段</span>
              </div>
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

      <!-- 中栏：四阶段核心编辑区 -->
      <section class="wb-col wb-mid" :class="{ 'pane-hidden-mobile': mobilePane !== 'mid' }">
        <div class="wb-head">
          <b>
            <template v-if="stage === 'segment'">阶段一 · 文本切割</template>
            <template v-else-if="stage === 'element'">阶段二 · 要素标注</template>
            <template v-else-if="stage === 'relation'">阶段三 · 关系标注</template>
            <template v-else>阶段四 · 论证图复核</template>
          </b>
          <span>
            <template v-if="stage === 'segment'">按指南 §2.3 以句号、分号为第一次切割单位</template>
            <template v-else-if="stage === 'element'">为每个统一片段选定互斥叶标签与命题表达</template>
            <template v-else-if="stage === 'relation'">先支持，再区分组合与匹配，同步处理同一与反对</template>
            <template v-else>核对结构校验、形式化表达式与图示后提交</template>
          </span>
        </div>
        <div class="wb-body">
          <!-- 阶段 1：文本切割 -->
          <template v-if="stage === 'segment'">
            <div class="rule-inline">
              <p>句号/分号为第一次切割；逗号子句中同性质且无明显支持或反对关系时可合并为一个要素。过渡语与后方第一个要素合并。</p>
            </div>
            <div class="row" style="margin: 10px 0">
              <span class="note">
                共 <b>{{ spans.length }}</b> 个片段 · 覆盖 {{ spans.length ? spans[spans.length - 1].endCp : 0 }} / {{ proposal?.reasonLengthCp ?? 0 }} 码点
              </span>
              <span class="spacer"></span>
              <button type="button" class="btn-mini" :disabled="!canEditProposal" @click="resetSpans">恢复为整段</button>
            </div>

            <div
              v-for="(span, index) in spans"
              :key="index"
              class="seg-item"
              :class="{ on: selectedSpanIndex === index }"
              @click="selectSpan(index)"
            >
              <div class="si-head">
                <b>P{{ index + 1 }}</b>
                <span class="note mono">{{ span.startCp }}–{{ span.endCp }}</span>
                <span class="len">{{ spanLength(span.startCp, span.endCp) }} 码点</span>
              </div>
              <p>{{ spanText(span.startCp, span.endCp) }}</p>
              <div v-if="selectedSpanIndex === index && canEditProposal" class="row tight mt-sm">
                <button type="button" class="btn-mini" :disabled="index === 0" @click.stop="mergeWithPrevious(index)">与上一段合并</button>
                <button type="button" class="btn-mini" :disabled="index === spans.length - 1" @click.stop="mergeWithNext(index)">与下一段合并</button>
                <button type="button" class="btn-mini" :class="{ on: splitMode }" @click.stop="splitMode = !splitMode">{{ splitMode ? '取消拆分' : '在此段拆分' }}</button>
              </div>

              <div v-if="selectedSpanIndex === index && splitMode" class="builder mt-sm">
                <p class="note mb-sm">选择拆分位置（按标点候选，基于 Unicode 码点）：</p>
                <div v-if="splitCandidates.length === 0" class="note">该片段内没有可用标点候选。</div>
                <button
                  v-for="candidate in splitCandidates"
                  :key="candidate.offset"
                  type="button"
                  class="split-opt"
                  @click.stop="splitAt(candidate.offset)"
                >
                  <b>{{ candidate.label }}</b> · {{ candidate.preview }}
                </button>
              </div>
            </div>

            <div class="row mt">
              <button type="button" class="btn btn-ghost sm" :disabled="busy || !canEditProposal" @click="saveProposal">保存草案</button>
              <button type="button" class="btn btn-primary sm" :disabled="busy || !canEditProposal || proposal?.state === 'SUBMITTED'" @click="submitProposal">
                提交切割提案
              </button>
              <span v-if="proposal?.state === 'SUBMITTED'" class="pill pill-ok">已提交，等待裁定</span>
            </div>
          </template>

          <!-- 阶段 2：要素类型 -->
          <template v-else-if="stage === 'element'">
            <div v-if="!selectedSegment" class="empty">请在左侧选择一个片段。</div>
            <template v-else>
              <div class="info-box" style="margin-bottom: 12px">
                <div class="row tight">
                  <b class="mono" style="color: var(--accent)">P{{ selectedSegment.ordinal }}</b>
                  <LabelBadge :code="selectedLabel?.labelCode" />
                  <span class="note">{{ selectedSegment.endCp - selectedSegment.startCp }} 码点</span>
                  <span class="spacer"></span>
                  <button type="button" class="btn-mini" :disabled="selectedSegmentIndex <= 0" @click="stepSegment(-1)">上一片段</button>
                  <button type="button" class="btn-mini" :disabled="selectedSegmentIndex >= segments.length - 1" @click="stepSegment(1)">下一片段</button>
                  <button v-if="canEdit && selectedLabel?.labelCode" type="button" class="btn-mini btn-mini-danger" @click="clearLabel">清除标注</button>
                </div>
                <p style="margin-top: 8px">{{ selectedSegment.quote }}</p>
              </div>

              <h4>命题要素（可作为关系参数）</h4>
              <div class="tag-pane">
                <button
                  v-for="label in propositionLabels"
                  :key="label.code"
                  type="button"
                  class="tag-btn"
                  :class="[labelTagClass(label.code), { on: selectedLabel?.labelCode === label.code }]"
                  :disabled="!canEdit"
                  @click="setLabel(label.code)"
                >
                  <code>{{ label.code }}</code>
                  <span>{{ label.definition.slice(0, 14) }}</span>
                </button>
              </div>

              <h4>非论证成分（不作为关系参数）</h4>
              <div class="tag-pane">
                <button
                  v-for="label in nonPropositionLabels"
                  :key="label.code"
                  type="button"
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
                <p><b>{{ labelHelp.code }}</b>（{{ labelHelp.sectionKey }}）：{{ labelHelp.definition }}</p>
                <p class="note">一般规范判断必须选择具体子类型；能归入 GM-L 至 GM-M 时不使用 GM-O。</p>
              </div>

              <label class="fld mt">
                提取的命题表达（原文非陈述句时填写，不改变原始证据文本）
                <textarea
                  :value="selectedLabel?.propositionText ?? ''"
                  rows="2"
                  :disabled="!canEdit"
                  placeholder="例如：双方签订的租赁合同于 2021 年 6 月 30 日到期后继续有效"
                  @input="setPropositionText(($event.target as HTMLTextAreaElement).value)"
                ></textarea>
              </label>

              <div class="row mt">
                <button type="button" class="btn btn-ghost sm" :disabled="busy || !canEdit" @click="saveDraft">保存草稿</button>
                <span class="note">已标注 {{ labeledCount }} / {{ segments.length }} 个片段</span>
              </div>
            </template>
          </template>

          <!-- 阶段 3：关系标注 -->
          <template v-else-if="stage === 'relation'">
            <div class="builder">
              <div class="kind-row" role="group" aria-label="选择关系类型">
                <button
                  v-for="kind in (['S', 'A', 'J', 'M', 'I'] as const)"
                  :key="kind"
                  type="button"
                  class="kind-btn"
                  :class="[`kind-${kind}`, { on: builderKind === kind }]"
                  @click="builderKind = kind"
                >
                  <b>{{ kind }} {{ relationSymbol(kind) }}</b>
                  <em>{{ relationKindName(kind) }}</em>
                </button>
              </div>
              <p class="note">{{ builderHint }}</p>

              <div class="row tight mt-sm">
                <select
                  class="btn-mini"
                  style="min-width: 185px"
                  aria-label="添加命题片段参数"
                  @change="addMember('segment', ($event.target as HTMLSelectElement).value); ($event.target as HTMLSelectElement).value = ''"
                >
                  <option value="">添加命题片段…</option>
                  <option v-for="segment in segments" :key="segment.segmentId" :value="segment.segmentId">
                    P{{ segment.ordinal }} · {{ elements.find((e) => e.segmentId === segment.segmentId)?.labelCode ?? '未标注' }}
                  </option>
                </select>
                <select
                  class="btn-mini"
                  style="min-width: 185px"
                  aria-label="添加子关系参数"
                  @change="addMember('relation', ($event.target as HTMLSelectElement).value); ($event.target as HTMLSelectElement).value = ''"
                >
                  <option value="">添加子关系…</option>
                  <option v-for="relation in relations" :key="relation.id" :value="relation.id">
                    {{ relationExpression(relation) }}
                  </option>
                </select>
                <button
                  v-if="selectedSegment"
                  type="button"
                  class="btn-mini"
                  :disabled="!canEdit"
                  @click="addMember('segment', selectedSegment.segmentId)"
                >
                  加入当前 P{{ selectedSegment.ordinal }}
                </button>
              </div>

              <div class="member-list">
                <div v-for="(member, index) in builderMembers" :key="`${member.type}-${member.id}`" class="member-row">
                  <b>{{ index + 1 }}</b>
                  <span v-if="['S', 'A', 'M'].includes(builderKind)" class="pill pill-off" style="font-size: 10.5px">
                    {{ index === 0 ? (builderKind === 'S' ? '支持者' : builderKind === 'A' ? '反对者' : '匹配者') : (builderKind === 'S' ? '被支持' : builderKind === 'A' ? '被反对' : '被匹配') }}
                  </span>
                  <span>{{ memberLabel(member) }}</span>
                  <span class="spacer"></span>
                  <button type="button" class="btn-mini btn-mini-danger" @click="removeMember(index)">移除</button>
                </div>
                <div v-if="builderMembers.length === 0" class="note">
                  尚未选择参数。S/A/M 恰好需要两个有序参数，J/I 至少需要两个无序成员。
                </div>
              </div>

              <div class="row">
                <button type="button" class="btn btn-primary sm" :disabled="!canEdit || builderMembers.length < memberRequirement" @click="addRelation">
                  添加 {{ builderKind }} 关系
                </button>
                <span class="note">共 {{ relations.length }} 个关系节点 · 根关系 {{ roots.length }} 个</span>
              </div>
            </div>

            <div class="row mt mb-sm">
              <h4 style="margin: 0">已建关系列表</h4>
              <span class="spacer"></span>
              <span class="note">点击关系可在右侧图示高亮</span>
            </div>
            <div class="rel-list">
              <div v-if="relations.length === 0" class="empty">尚无关系。无关系也可以提交，系统不强迫编造关系。</div>
              <div
                v-for="relation in relations"
                :key="relation.id"
                class="rel-row"
                :class="{ on: highlightRelation === relation.id }"
                @click="highlightRelation = highlightRelation === relation.id ? null : relation.id"
              >
                <div class="rr-head">
                  <span class="rel-badge" :class="`rel-${relation.kind}`">{{ relation.kind }}</span>
                  <span class="note">{{ relationKindName(relation.kind) }}</span>
                  <span v-if="roots.includes(relation.id)" class="pill pill-formal" style="font-size: 10.5px">根关系</span>
                  <span class="spacer"></span>
                  <button type="button" class="btn-mini" :disabled="!canEdit" @click.stop="toggleRoot(relation.id)">
                    {{ roots.includes(relation.id) ? '从根列表移除' : '加入根列表' }}
                  </button>
                  <button type="button" class="btn-mini btn-mini-danger" :disabled="!canEdit" @click.stop="removeRelation(relation.id)">删除</button>
                </div>
                <code>{{ relationExpression(relation) }}</code>
              </div>
            </div>

            <div class="row mt">
              <button type="button" class="btn btn-ghost sm" :disabled="busy || !canEdit" @click="saveDraft">保存草稿</button>
              <span class="note">保存后服务端重新校验并更新右侧论证图</span>
            </div>
          </template>

          <!-- 阶段 4：论证图复核 -->
          <template v-else>
            <div class="row mb-sm">
              <h4 style="margin: 0">结构校验状态</h4>
              <span class="spacer"></span>
              <button type="button" class="btn btn-ghost sm" :disabled="busy || !canEdit" @click="saveDraft">保存并重新校验</button>
            </div>

            <div v-if="draft?.warnings?.length" class="mt-sm">
              <div v-for="(warning, index) in draft.warnings" :key="index" class="alert alert-warn">
                <b>{{ warning.code }}<template v-if="warning.guideSection"> · {{ warning.guideSection }}</template></b>
                {{ warning.message }}
              </div>
            </div>
            <div v-else-if="draftDirty" class="alert alert-info">
              当前修改尚未保存，表达式、图示与校验结果仍对应上次保存的草稿。
            </div>
            <div v-else class="alert alert-ok">
              结构校验通过（引用、参数数量、重复与循环引用均无结构错误；结构通过不代表法律实质判断结论）。
            </div>

            <h4 class="mt">形式化表达式</h4>
            <div class="expr-panel">
              <div v-if="!draft?.expressions?.length" class="note">尚无根关系，表达式为空。</div>
              <code v-for="(expression, index) in draft?.expressions" :key="index">{{ expression }}</code>
            </div>

            <div class="row mt mb-sm">
              <h4 style="margin: 0">要素完成度</h4>
              <span class="spacer"></span>
              <span class="note">已标注 {{ labeledCount }} / {{ segments.length }}</span>
            </div>
            <div class="seg-list" style="max-height: 220px">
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
              </div>
            </div>

            <div class="row mt">
              <button type="button" class="btn btn-primary" :disabled="busy || !canEdit" @click="submitAnnotation">提交独立结果</button>
              <span class="note">提交后生成不可覆盖快照，仅供本任务指定裁定者读取。</span>
            </div>
          </template>
        </div>
      </section>

      <!-- 右栏：论证图示与结构参考 -->
      <section class="wb-col wb-right" :class="{ 'pane-hidden-mobile': mobilePane !== 'right' }">
        <div class="wb-head">
          <b>论证图示与结构检视</b>
          <span>点击命题定位原文，点击关系高亮子树</span>
        </div>
        <div class="wb-body">
          <GraphCanvas
            :graph="draft?.graph"
            :highlight="highlightRelation"
            :selected-segment-id="selectedSegmentId"
            @select-segment="selectSegment"
            @select-relation="(ids) => (highlightRelation = ids[0] ?? null)"
          />

          <div class="legend">
            <span class="legend-item"><span class="legend-dot sym-S">●</span><b>S</b>支持</span>
            <span class="legend-item"><span class="legend-dot sym-A">○</span><b>A</b>反对</span>
            <span class="legend-item"><span class="legend-dot sym-J">+</span><b>J</b>组合(无向)</span>
            <span class="legend-item"><span class="legend-dot sym-M">+</span><b>M</b>匹配(有向)</span>
            <span class="legend-item"><span class="legend-dot sym-I">/</span><b>I</b>同一</span>
          </div>

          <div v-if="currentKindDef" class="rule-inline mt">
            <div class="row tight">
              <span class="rel-badge" :class="`rel-${currentKindDef.kind}`">{{ currentKindDef.kind }}</span>
              <b>当前高亮关系</b>
              <span class="spacer"></span>
              <button type="button" class="btn-mini" @click="highlightRelation = null">取消高亮</button>
            </div>
            <p class="mono mt-sm" style="color: var(--accent); font-weight: 700">{{ relationExpression(currentKindDef) }}</p>
            <p class="note">P 序号仅用于展示；服务端关系引用始终绑定片段稳定 ID。</p>
          </div>

          <div class="info-box mt">
            <h4>规范图示说明（§6.3）</h4>
            <p class="note">
              命题节点仅显示序号，类型见左侧片段列表。M(J(…), pg) 的组合与匹配合并为一个“+”节点；
              S(M(ps,pg), pj) 的支持边自被匹配的一般判断节点引出。图示完全由服务端 GraphProjector 派生，不写回语义结构。
            </p>
          </div>
        </div>
      </section>
    </div>

    <div class="row mt">
      <router-link class="btn btn-ghost sm" :to="`/tasks/${taskId}/result`">查看成果与导出</router-link>
      <router-link class="btn btn-ghost sm" to="/tasks">返回任务列表</router-link>
    </div>
  </template>
</template>
