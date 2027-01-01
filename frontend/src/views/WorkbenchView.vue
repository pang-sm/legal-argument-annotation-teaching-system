<script setup lang="ts">
import { computed, nextTick, onMounted, reactive, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { api, errorMessage } from '@/api/client'
import { usePageRevalidation, permissionChanged, versionChanged } from '@/composables/usePageRevalidation'
import type { RuleSet, TaskView, ProposalView, DraftView } from '@/api/types'
import GraphCanvas from '@/components/GraphCanvas.vue'
import LoadError from '@/components/LoadError.vue'
import LabelBadge from '@/components/LabelBadge.vue'
import TaskWorkflowProgress from '@/components/TaskWorkflowProgress.vue'
import { toastError, toastOk } from '@/stores/toast'
import { useSegmentationProposal } from '@/composables/useSegmentationProposal'
import { useAnnotationDraft } from '@/composables/useAnnotationDraft'
import { useUnsavedChanges } from '@/composables/useUnsavedChanges'
import { extractLabelName, groupLabelsByGuide, resolveSectionTitle } from '@/utils/labelGuide'
import { validationIssueCodeLabel } from '@/utils/presentation'
import { roleLabel } from '@/utils/task'

type Stage = 'segment' | 'element' | 'relation' | 'graph'
type MobilePane = 'left' | 'mid' | 'right'

const route = useRoute()
const taskId = String(route.params.id)
const task = ref<TaskView | null>(null)
const ruleSet = ref<RuleSet | null>(null)
const stage = ref<Stage>('segment')
const mobilePane = ref<MobilePane>('mid')
const lookupCollapsed = ref(false)
const segmentationGuideLink = computed(() => {
  const section = ruleSet.value?.sections?.find(section => section.sectionKey === 'granularity' || /^§?2\.3(?:\s|$)/.test(section.title))
  return `/guide?version=${task.value?.guideVersionId ?? ''}${section ? '#guide-' + section.sectionKey : ''}`
})
const onlyUnlabeled = ref(false)
const loading = ref(true)
const { busy, blocked } = usePageRevalidation(loading, checkWorkbench)
const error = ref('')

const {
  submission: proposalSubmission,
  submissionBlock: proposalSubmissionBlock,
  canSubmitProposal,
  canReviseProposal,
  revisionUncertain,
  saveUncertain: proposalSaveUncertain,
  saveError: proposalSaveError,
  saveConflict: proposalSaveConflict,
  proposal,
  spans,
  selectedSpanIndex,
  splitMode,
  proposalDirty,
  canEditProposal,
  splitCandidates,
  loadProposal, installProposal,
  spanText,
  spanLength,
  selectSpan,
  mergeWithNext,
  mergeWithPrevious,
  splitAt,
  resetSpans,
  saveProposal,
  reviseProposal,
  submitProposal
} = useSegmentationProposal(taskId, task, busy, refreshTask)

const {
  submission: draftSubmission,
  submissionBlock: draftSubmissionBlock,
  canSubmitAnnotation,
  hasPendingRelation,
  saveUncertain: draftSaveUncertain,
  saveError: draftSaveError,
  saveConflict: draftSaveConflict,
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
  relationBlock,
  labelHelp,
  validityBanner,
  canEdit,
  loadDraft, installDraft,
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
  draftPayload,
  saveDraft,
  submitAnnotation,
  restartDraft,
  selectSegment
} = useAnnotationDraft(taskId, task, ruleSet, busy, refreshTask)

const submissions = reactive([
  { name: '切割提案', ...proposalSubmission },
  { name: '独立结果', ...draftSubmission }
])
useUnsavedChanges(computed(() => proposalDirty.value || draftDirty.value || hasPendingRelation.value ||
  revisionUncertain.value || submissions.some(item => item.pending)))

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

const warningSegmentIds = computed(() => {
  const set = new Set<string>()
  for (const w of draft.value?.warnings ?? []) {
    if (w.objectId) set.add(w.objectId)
  }
  return set
})

const unlabeledSegmentCount = computed(() =>
  Math.max(0, segments.value.length - labeledCount.value)
)

const activeDefinitionGuideLink = computed(() => {
  const key = activeDefinitionLabel.value?.sectionKey
  if (!key || !task.value?.guideVersionId) return null
  return `/guide?version=${task.value.guideVersionId}#guide-${key}`
})

const builderPreviewText = computed(() => {
  if (builderMembers.value.length === 0) return ''
  const sep = orderedKind.value ? ' → ' : ' ⊕ '
  if (orderedKind.value) {
    const first = builderMembers.value[0] ? memberExpression(builderMembers.value[0]) : '待选槽位 1'
    const second = builderMembers.value[1] ? memberExpression(builderMembers.value[1]) : '待选槽位 2'
    return `${builderKind.value}：${first}${sep}${second}`
  }
  return `${builderKind.value}：${builderMembers.value.map(memberExpression).join(sep)}`
})

const builderRemainingHint = computed(() => {
  if (builderMembers.value.length === 0) return ''
  if (orderedKind.value) {
    if (builderMembers.value.length < 2) return `未完成关系：还需选择第 ${builderMembers.value.length + 1} 个参数后才能添加`
    if (builderMembers.value.length > 2) return '有向关系仅接受 2 个参数，请先移除多余参数'
    return relationBlock.value || '参数已齐备，可点击下方按钮添加关系'
  }
  if (relationBlock.value) return '未完成关系：' + relationBlock.value
  return '已满足最少成员数，可直接添加或继续追加成员'
})

function jumpToNextUnlabeled() {
  if (!segments.value.length) return
  const start = Math.max(0, selectedSegmentIndex.value + 1)
  for (let offset = 0; offset < segments.value.length; offset++) {
    const seg = segments.value[(start + offset) % segments.value.length]
    const labeled = Boolean(elements.value.find((e) => e.segmentId === seg.segmentId)?.labelCode)
    if (!labeled) {
      focusSegment(seg.segmentId)
      return
    }
  }
}

async function focusSegment(segmentId: string) {
  selectSegment(segmentId)
  if (stage.value === 'relation') {
    lookupCollapsed.value = false
    mobilePane.value = 'left'
    if (!filteredSegments.value.some(segment => segment.segmentId === segmentId)) onlyUnlabeled.value = false
  }
  await nextTick()
  const el = document.getElementById(`wb-seg-${segmentId}`)
  el?.scrollIntoView?.({ behavior: 'smooth', block: 'nearest' })
}

function relationSegmentIds(relation: { args: { segmentId?: string | null; relationId?: string | null }[] }): string[] {
  const seen = new Set<string>()
  const out: string[] = []
  const visit = (args: { segmentId?: string | null; relationId?: string | null }[], depth = 0) => {
    if (depth > 20) return
    for (const arg of args) {
      if (arg.segmentId && !seen.has(arg.segmentId)) {
        seen.add(arg.segmentId)
        out.push(arg.segmentId)
      } else if (arg.relationId) {
        const child = relations.value.find((r) => r.id === arg.relationId)
        if (child) visit(child.args, depth + 1)
      }
    }
  }
  visit(relation.args)
  return out
}

const allLabels = computed(() => [...propositionLabels.value, ...nonPropositionLabels.value])
const labelGroups = computed(() => groupLabelsByGuide(allLabels.value))
const orderedLabels = computed(() => labelGroups.value.flatMap((group) => group.labels))
const previewLabelCode = ref<string | null>(null)
const tagContainerRef = ref<HTMLElement | null>(null)

watch(selectedSegmentId, () => {
  previewLabelCode.value = null
})

const activeDefinitionLabel = computed(() => {
  const code = previewLabelCode.value ?? selectedLabel.value?.labelCode ?? null
  if (!code) return null
  return orderedLabels.value.find((label) => label.code === code) ?? labelHelp.value
})

const isPreviewingOtherLabel = computed(() =>
  Boolean(previewLabelCode.value && previewLabelCode.value !== selectedLabel.value?.labelCode)
)

const activeDefinitionSection = computed(() =>
  resolveSectionTitle(activeDefinitionLabel.value?.sectionKey, ruleSet.value?.sections ?? [])
)

function selectElementLabel(code: string) {
  setLabel(code)
  previewLabelCode.value = null
}

function onTagFocusOut(event: FocusEvent) {
  const next = event.relatedTarget as Node | null
  if (next instanceof Element && next.closest('.label-definition-panel')) return
  if (!next || !tagContainerRef.value?.contains(next)) {
    previewLabelCode.value = null
  }
}

function onTagKeydown(event: KeyboardEvent, code: string) {
  const list = orderedLabels.value
  if (!list.length) return
  if (event.key === 'Escape') {
    previewLabelCode.value = null
    return
  }
  const current = list.findIndex((label) => label.code === code)
  if (current < 0) return
  let nextIndex = -1
  if (event.key === 'ArrowRight' || event.key === 'ArrowDown') {
    nextIndex = (current + 1) % list.length
  } else if (event.key === 'ArrowLeft' || event.key === 'ArrowUp') {
    nextIndex = (current - 1 + list.length) % list.length
  } else if (event.key === 'Home') {
    nextIndex = 0
  } else if (event.key === 'End') {
    nextIndex = list.length - 1
  }
  if (nextIndex < 0) return
  event.preventDefault()
  const targetCode = list[nextIndex].code
  previewLabelCode.value = targetCode
  const targetBtn = Array.from(
    tagContainerRef.value?.querySelectorAll<HTMLButtonElement>('button[data-label-code]') ?? []
  ).find((btn) => btn.dataset.labelCode === targetCode)
  targetBtn?.focus()
}

const orderedKind = computed(() => ['S', 'A', 'M'].includes(builderKind.value))
const memberSlots = computed(() => orderedKind.value
  ? Array.from({ length: Math.max(2, builderMembers.value.length) }, (_, index) => builderMembers.value[index] ?? null)
  : builderMembers.value)

function memberTitle(index: number) {
  if (orderedKind.value && index > 1) return `额外参数 ${index + 1}（有向关系仅接受两个参数，请移除）`
  if (builderKind.value === 'S') return index === 0 ? '槽位 1 · 支持者（前提命题或子关系）' : '槽位 2 · 被支持目标（结论命题）'
  if (builderKind.value === 'A') return index === 0 ? '槽位 1 · 反对者（攻击命题）' : '槽位 2 · 被反对目标（命题或支持关系）'
  if (builderKind.value === 'M') return index === 0 ? '槽位 1 · 匹配者（通常为个别判断）' : '槽位 2 · 被匹配者（通常为一般判断）'
  return `${builderKind.value === 'J' ? '组合成员' : '同一命题'} ${index + 1}（无方向）`
}

function memberExpression(member: { type: 'segment' | 'relation'; id: string }) {
  if (member.type === 'segment') return memberLabel(member)
  const relation = relations.value.find(relation => relation.id === member.id)
  return relation ? relationExpression(relation) : '关系已删除，请移除此参数'
}

function swapMembers() {
  if (!canEdit.value || !orderedKind.value || builderMembers.value.length !== 2) return
  builderMembers.value = [builderMembers.value[1], builderMembers.value[0]]
}

function selectStage(next: Stage) {
  stage.value = next
  mobilePane.value = next === 'graph' ? 'right' : 'mid'
}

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
  if (proposalSaveUncertain.value || draftSaveUncertain.value) return { cls: 'pill-demo', text: '保存结果待确认 · 本地修改已保留' }
  if (proposalSaveError.value || draftSaveError.value) return { cls: 'pill-err', text: '保存失败 · 本地修改已保留' }
  if (stage.value === 'segment') {
    if (proposalSubmission.uncertain.value) return { cls: 'pill-demo', text: '切割提案提交结果待确认' }
    if (proposalDirty.value) return { cls: 'pill-demo', text: '切割提案有未保存修改' }
    if (!proposal.value?.revision) return { cls: 'pill-demo', text: '切割提案尚未保存' }
    if (proposalSubmission.submitted.value || proposal.value.state === 'SUBMITTED') return { cls: 'pill-ok', text: '切割提案已提交' }
    return { cls: 'pill-off', text: '切割提案已同步' }
  }
  if (draftSubmission.uncertain.value) return { cls: 'pill-demo', text: '独立结果提交结果待确认' }
  if (hasPendingRelation.value) return { cls: 'pill-demo', text: draftDirty.value ? '草稿有未保存修改 · 关系尚未添加' : '关系尚未添加' }
  if (draftDirty.value) return { cls: 'pill-demo', text: '标注草稿有未保存修改' }
  if (!draft.value?.revision) return { cls: 'pill-demo', text: '标注草稿尚未保存' }
  if (draftSubmission.submitted.value) return { cls: 'pill-ok', text: '本修订已提交独立结果' }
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

const propositionRoleLabels: Record<string, string> = {
  PREMISE: '前提',
  INTERMEDIATE_CONCLUSION: '子结论',
  CONCLUSION: '结论'
}

function relationKindName(kind: string): string {
  return { S: '支持', A: '反对', J: '组合', M: '匹配', I: '同一' }[kind] ?? kind
}

function relationSymbol(kind: string): string {
  return { S: '●', A: '○', J: '⊕', M: '⊕→', I: '/' }[kind] ?? ''
}

async function copyLocalBackup(kind: 'proposal' | 'draft') {
  const payload = kind === 'proposal'
    ? { spans: spans.value }
    : { ...draftPayload(),
        ...(hasPendingRelation.value ? { pendingRelation: { kind: builderKind.value, members: builderMembers.value } } : {}) }
  try {
    await navigator.clipboard.writeText(JSON.stringify(payload, null, 2))
    toastOk('已复制本地备份')
  } catch (e) {
    toastError(`复制失败：${errorMessage(e)}`)
  }
}

async function checkWorkbench() {
  if (!task.value) return
  const next = await api.get<TaskView>(`/tasks/${taskId}`)
  if (!next.canAnnotate) return permissionChanged
  // 回执不明时仍须保留原修订号和原操作键，不能用查询结果替换重试上下文。
  if (proposalSubmission.pending.value || draftSubmission.pending.value || revisionUncertain.value) return
  const [cut, saved] = await Promise.all([
    api.get<ProposalView>(`/tasks/${taskId}/segmentation-proposals/me`),
    next.unifiedConfirmed ? api.get<DraftView>(`/tasks/${taskId}/drafts/me`) : null
  ])
  const cutChanged = cut.revision !== proposal.value?.revision || cut.segVersionId !== proposal.value?.segVersionId ||
    cut.state !== proposal.value?.state || cut.feedback?.recordedAt !== proposal.value?.feedback?.recordedAt
  const draftChanged = saved && (saved.revision !== draft.value?.revision || saved.segVersionId !== draft.value?.segVersionId ||
    saved.staleSegmentation !== draft.value?.staleSegmentation || saved.validity !== draft.value?.validity)
  if (cutChanged && (proposalDirty.value || proposalSaveError.value))
    return '切割提案已更新。' + versionChanged
  if (draftChanged && (draftDirty.value || hasPendingRelation.value || draftSaveError.value))
    return '草稿已更新。' + versionChanged
  if (draft.value && !saved) return versionChanged
  return () => {
    if (cutChanged) installProposal(cut)
    if (draftChanged && saved) installDraft(saved)
    else if (saved && draft.value) draft.value.submitted = saved.submitted
    task.value = next
  }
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
  <div v-else-if="task" class="workbench-page">
    <!-- 顶部工作台上下文与阶段工具栏 -->
    <section class="wb-toolbar" aria-label="工作台状态与操作栏">
      <div class="wb-toolbar-top">
        <div class="wb-title">
          <div class="wb-title-line">
            <h1 class="wb-task-name" :title="task.name">{{ task.name }}</h1>
          </div>
          <em>
            指南 {{ task.guideVersionCode }}
            · {{ task.unifiedConfirmed ? `统一切割已确认（${segments.length} 段）` : '尚未统一切割' }}
          </em>
        </div>

        <details class="wb-context-details">
          <summary>任务详情</summary>
          <div class="wb-context-body">
            <strong>{{ task.name }}</strong>
            <p>{{ task.kind === 'DEMO' ? 'DEMO 示范任务' : '正式任务' }} · {{ docTypeLabel }} · {{ roleLabel(task.myRole) }}</p>
            <p><template v-if="proposal">切割修订 {{ proposal.revision }}</template><template v-if="draft"> · 草稿修订 {{ draft.revision }}</template></p>
            <div class="mt-sm">
              <TaskWorkflowProgress
                :task="task"
                compact
                :show-summary="true"
                :hide-action-link="true"
                :extra="{
                  staleSegmentation: draft?.staleSegmentation,
                  proposalState: proposal?.state,
                  hasProposalFeedback: Boolean(proposal?.feedback),
                  draftSubmitted: draft?.submitted
                }"
              />
            </div>
          </div>
        </details>
        <span class="pill wb-save-status" :class="saveStatus.cls" role="status">{{ saveStatus.text }}</span>
      </div>

      <div class="wb-toolbar-bottom">
        <div class="stage-tabs" role="group" aria-label="四阶段标注流程">
          <button type="button" class="stage-tab" :class="{ on: stage === 'segment' }" :aria-pressed="stage === 'segment'" @click="selectStage('segment')">① 文本切割</button>
          <button type="button" class="stage-tab" :class="{ on: stage === 'element' }" :disabled="!stageEnabled.element" :aria-pressed="stage === 'element'" @click="selectStage('element')">② 要素类型</button>
          <button type="button" class="stage-tab" :class="{ on: stage === 'relation' }" :disabled="!stageEnabled.relation" :aria-pressed="stage === 'relation'" @click="selectStage('relation')">③ 关系标注</button>
          <button type="button" class="stage-tab" :class="{ on: stage === 'graph' }" :disabled="!stageEnabled.graph" :aria-pressed="stage === 'graph'" @click="selectStage('graph')">④ 图示审查</button>
        </div>

        <div class="wb-actions" aria-label="当前阶段保存与提交">
        <template v-if="stage === 'segment'">
          <button type="button" class="btn btn-ghost sm" :disabled="!canEditProposal" @click="saveProposal">保存切割</button>
          <button type="button" class="btn btn-primary sm" :disabled="!canSubmitProposal" :title="proposalSubmissionBlock" @click="submitProposal">提交切割提案</button>
          <button v-if="proposal?.feedback && proposal.state === 'SUBMITTED'" type="button"
            class="btn btn-primary sm" :disabled="!canReviseProposal" @click="reviseProposal">创建修订草稿</button>
          <p v-if="proposal?.feedback" class="alert alert-warn">切割退修意见｜{{ proposal.feedback.note }}</p>
        </template>
        <template v-else>
          <button type="button" class="btn btn-ghost sm" :disabled="busy || !canEdit" @click="saveDraft">保存草稿</button>
          <button type="button" class="btn btn-primary sm" :disabled="!canSubmitAnnotation" :title="draftSubmissionBlock" @click="submitAnnotation">提交独立结果</button>
        </template>
        </div>
      </div>
    </section>

    <div v-if="blocked" class="alert alert-warn" role="alert">
      {{ blocked }}
      <button v-if="proposalDirty" type="button" class="btn btn-ghost sm" @click="copyLocalBackup('proposal')">复制本地切割备份</button>
      <button v-if="draftDirty || hasPendingRelation" type="button" class="btn btn-ghost sm" @click="copyLocalBackup('draft')">复制本地草稿备份</button>
    </div>
    <template v-for="item in submissions" :key="item.name">
      <div v-if="item.refreshError" class="alert alert-warn" role="alert">
        {{ item.name }}已提交，刷新失败。{{ item.refreshError }}
        <button type="button" class="btn btn-ghost sm" :disabled="busy" @click="item.retryRefresh">重新加载{{ item.name }}</button>
      </div>
      <p v-else-if="item.uncertain" class="alert alert-warn" role="alert">
        {{ item.name }}提交结果待确认，请使用原提交按钮重试，系统会复用同一操作键。
      </p>
    </template>
    <p v-if="revisionUncertain" class="alert alert-warn" role="alert">修订草稿创建结果待确认，请再次点击“创建修订草稿”核对结果。</p>
    <p v-if="hasPendingRelation || (stage !== 'segment' && draftSubmissionBlock && canEdit && !draftDirty && !draftSaveError)"
      class="alert alert-warn" role="status">{{ draftSubmissionBlock }}</p>

    <!-- 保存失败持续显示，保留当前本地版本与原修订条件，重试不静默刷新。 -->
    <div v-if="proposalSaveError" class="alert alert-error proposal-save-error" role="alert">
      <p><b>切割{{ proposalSaveUncertain ? '保存结果待确认' : '保存失败' }}：</b>{{ proposalSaveError }}</p>
      <p v-if="proposalSaveConflict">服务端已有更新版本，当前切割提案基于旧版本。本地修改已保留，请先复制备份并核对版本。</p>
      <p v-else>本地切割边界已保留，可以重试保存。</p>
      <div class="row mt-sm">
        <button type="button" class="btn btn-primary sm" :disabled="!canEditProposal" @click="saveProposal">立即重试保存切割</button>
        <button type="button" class="btn btn-ghost sm" @click="copyLocalBackup('proposal')">复制本地切割备份</button>
      </div>
    </div>
    <div v-if="draftSaveError" class="alert alert-error draft-save-error" role="alert">
      <p><b>草稿{{ draftSaveUncertain ? '保存结果待确认' : '保存失败' }}：</b>{{ draftSaveError }}</p>
      <p v-if="draftSaveConflict">服务端已有更新版本，当前草稿基于旧版本。本地修改已保留，请先复制备份并核对版本。</p>
      <p v-else>本地要素与关系已保留，可以重试保存。</p>
      <div class="row mt-sm">
        <button type="button" class="btn btn-primary sm" :disabled="!canEdit" @click="saveDraft">立即重试保存草稿</button>
        <button type="button" class="btn btn-ghost sm" @click="copyLocalBackup('draft')">复制本地草稿备份</button>
      </div>
    </div>

    <!-- 状态提示条（未保存状态已在顶栏状态胶囊实时展示，避免重复提醒） -->
    <div v-if="validityBanner" class="alert alert-warn" role="alert">
      <div class="alert-row">
        <div class="alert-content">{{ validityBanner }}</div>
        <div v-if="draft?.staleSegmentation && task.canAnnotate" class="alert-actions">
          <button type="button" class="btn btn-warn sm" :disabled="busy || !!draftSubmission.refreshError.value" @click="restartDraft">基于当前切割建立空白草稿</button>
        </div>
      </div>
    </div>
    <div v-if="!task.unifiedConfirmed" class="alert alert-info">
      待裁定者确认统一切割后，开放要素、关系与图示阶段。
    </div>
    <div v-if="draft && draft.submitted" class="alert alert-ok">
      已有独立提交记录。可继续修订并再次提交，历史快照保留。
    </div>

    <!-- 窄屏面板切换器（仅 < 920px 显示） -->
    <div v-if="stage !== 'graph'" class="wb-pane-switch" role="group" aria-label="窄屏面板切换">
      <button type="button" class="btn-mini" :aria-pressed="mobilePane === 'left'" :class="{ on: mobilePane === 'left' }" @click="mobilePane = 'left'; lookupCollapsed = false">原文与片段</button>
      <button type="button" class="btn-mini" :aria-pressed="mobilePane === 'mid'" :class="{ on: mobilePane === 'mid' }" @click="mobilePane = 'mid'">当前阶段编辑</button>
      <button v-if="stage === 'relation'" type="button" class="btn-mini" :aria-pressed="mobilePane === 'right'" :class="{ on: mobilePane === 'right' }" @click="mobilePane = 'right'">论证图示</button>
    </div>

    <!-- 按当前阶段分配原文、编辑与图示空间 -->
    <div class="wb" :class="[`stage-${stage}`, { 'lookup-collapsed': lookupCollapsed }]">
      <!-- 左栏：原文定位与片段目录 -->
      <section v-if="stage !== 'graph' && (stage !== 'relation' || !lookupCollapsed)" class="wb-col wb-left" :class="{ 'pane-hidden-mobile': mobilePane !== 'left' }">
        <div class="wb-head">
          <b>{{ stage === 'relation' ? '命题证据速查' : '原文与片段导航' }}</b>
          <button v-if="stage === 'relation'" type="button" class="btn-mini" @click="lookupCollapsed = true; mobilePane = 'mid'">收起命题速查</button>
        </div>
        <div class="wb-body">
          <template v-if="stage !== 'segment' && task.unifiedConfirmed && segments.length">
            <div class="wb-block">
              <div class="row tight mb-sm">
                <h4 style="margin: 0">片段列表</h4>
                <router-link v-if="stage === 'element'" class="mini-link" :to="segmentationGuideLink">切割规则</router-link>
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
                <button
                  type="button"
                  v-for="segment in filteredSegments"
                  :id="`wb-seg-${segment.segmentId}`"
                  :key="segment.segmentId"
                  class="seg-item"
                  :class="{
                    on: segment.segmentId === selectedSegmentId,
                    'seg-unlabeled': !elements.find((e) => e.segmentId === segment.segmentId)?.labelCode,
                    'seg-has-warning': warningSegmentIds.has(segment.segmentId)
                  }"
                  @click="selectSegment(segment.segmentId)"
                >
                  <div class="si-head">
                    <b>P{{ segment.ordinal }}</b>
                    <LabelBadge :code="elements.find((e) => e.segmentId === segment.segmentId)?.labelCode" />
                    <span v-if="warningSegmentIds.has(segment.segmentId)" class="pill pill-err wb-warn-tag">有提示</span>
                  </div>
                  <p>{{ segment.quote }}</p>
                </button>
              </div>
            </div>

            <details v-if="stage === 'element'" class="ref-box wb-context-ref">
              <summary>查看完整裁判理由原文（{{ segments.length }} 段）</summary>
              <div class="text-frame mt-sm">
                <button
                  type="button"
                  v-for="segment in segments"
                  :key="segment.segmentId"
                  class="tseg"
                  :class="{ on: segment.segmentId === selectedSegmentId }"
                  @click="selectSegment(segment.segmentId)"
                >
                  <i>P{{ segment.ordinal }}</i>{{ segment.quote }}
                </button>
              </div>
            </details>
          </template>
          <template v-else>
            <div class="wb-block">
              <div class="row tight mb-sm">
                <h4 style="margin: 0">裁判理由原文（我的切割提案）</h4>
                <span class="spacer"></span>
                <span class="note">{{ spans.length }} 段</span>
              </div>
              <div class="text-frame">
                <button
                  type="button"
                  v-for="(span, index) in spans"
                  :key="index"
                  class="tseg"
                  :class="{ on: selectedSpanIndex === index }"
                  @click="selectSpan(index)"
                >
                  <i>P{{ index + 1 }}</i>{{ spanText(span.startCp, span.endCp) }}
                </button>
              </div>
            </div>
          </template>
        </div>
      </section>

      <!-- 中栏：四阶段核心编辑区 -->
      <section class="wb-col wb-mid" :class="{ 'pane-hidden-mobile': stage !== 'graph' && mobilePane !== 'mid' }"
        @mouseleave="previewLabelCode = null">
        <div class="wb-head">
          <button v-if="stage === 'relation' && lookupCollapsed" type="button" class="btn-mini" @click="lookupCollapsed = false">展开命题速查</button>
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
                <button type="button" class="span-select" :aria-pressed="selectedSpanIndex === index" @click.stop="selectSpan(index)">P{{ index + 1 }} · 选择片段</button>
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
                <p class="note mb-sm">选择拆分位置。引号内标点作为同一单元处理。</p>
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


          </template>

          <!-- 阶段 2：要素类型 -->
          <template v-else-if="stage === 'element'">
            <div v-if="!selectedSegment" class="empty">请在左侧选择一个片段。</div>
            <template v-else>
              <div class="info-box current-evidence-box">
                <div class="row tight">
                  <b class="mono" style="color: var(--accent)">P{{ selectedSegment.ordinal }}</b>
                  <LabelBadge :code="selectedLabel?.labelCode" />
                  <details class="seg-tech-details">
                    <summary>片段详情</summary>
                    <p class="note">码点区间 {{ selectedSegment.startCp }}–{{ selectedSegment.endCp }}（共 {{ selectedSegment.endCp - selectedSegment.startCp }} 码点）</p>
                  </details>
                  <span class="spacer"></span>
                  <button type="button" class="btn-mini" :disabled="selectedSegmentIndex <= 0" @click="stepSegment(-1)">上一片段</button>
                  <button type="button" class="btn-mini" :disabled="selectedSegmentIndex >= segments.length - 1" @click="stepSegment(1)">下一片段</button>
                  <button v-if="unlabeledSegmentCount > 0" type="button" class="btn-mini" @click="jumpToNextUnlabeled">下一未标（{{ unlabeledSegmentCount }}）</button>
                  <button v-if="canEdit && selectedLabel?.labelCode" type="button" class="btn-mini btn-mini-danger" @click="clearLabel">清除标注</button>
                </div>
                <p class="selected-evidence">{{ selectedSegment.quote }}</p>
              </div>

              <div
                ref="tagContainerRef"
                class="tag-groups-region"
                role="region"
                aria-label="15类要素标签选择区"
                @focusout="onTagFocusOut"
              >
                <div v-for="group in labelGroups" :key="group.key" :data-group-key="group.key" class="tag-group">
                  <div class="tag-group-head">
                    <h4>{{ group.title }}</h4>
                    <span class="note">{{ group.hint }}</span>
                  </div>
                  <div class="tag-pane" role="group" :aria-label="group.title">
                    <button
                      v-for="label in group.labels"
                      :key="label.code"
                      type="button"
                      class="tag-btn"
                      :data-label-code="label.code"
                      :aria-pressed="selectedLabel?.labelCode === label.code"
                      :class="[
                        group.proposition ? labelTagClass(label.code) : 'np',
                        {
                          on: selectedLabel?.labelCode === label.code,
                          previewing: previewLabelCode === label.code && selectedLabel?.labelCode !== label.code
                        }
                      ]"
                      :disabled="!canEdit"
                      @click="selectElementLabel(label.code)"
                      @mouseenter="previewLabelCode = label.code"
                      @focus="previewLabelCode = label.code"
                      @keydown="onTagKeydown($event, label.code)"
                    >
                      <code>{{ label.code }}</code>
                      <span class="tag-name">{{ extractLabelName(label) }}</span>
                    </button>
                  </div>
                </div>
              </div>

              <section class="label-definition-panel" @focusout="onTagFocusOut" aria-live="polite" aria-label="当前标签完整释义">
                <template v-if="activeDefinitionLabel">
                  <div class="row tight label-def-head">
                    <LabelBadge :code="activeDefinitionLabel.code" />
                    <b>{{ extractLabelName(activeDefinitionLabel) }}</b>
                    <span v-if="activeDefinitionSection" class="note">{{ activeDefinitionSection }}</span>
                    <router-link v-if="activeDefinitionGuideLink" class="mini-link" :to="activeDefinitionGuideLink">查阅指南章节 ↗</router-link>
                    <span class="spacer"></span>
                    <span v-if="isPreviewingOtherLabel" class="pill pill-demo">正在预览释义 · 回车或点击应用</span>
                    <span v-else class="pill pill-formal">当前已选</span>
                  </div>
                  <p class="label-def-body">{{ activeDefinitionLabel.definition }}</p>
                  <p v-if="activeDefinitionLabel.code.startsWith('GM')" class="note mt-sm">
                    一般规范判断须选具体子类型；能归入 GM-L 至 GM-M 时不使用 GM-O。
                  </p>
                </template>
                <p v-else class="note">
                  请选择上方标签为当前片段归类；悬停或使用方向键聚焦任意标签可随时查看其完整指南释义。
                </p>

                <details v-if="orderedLabels.length" class="label-glossary-details">
                  <summary>查看全部 {{ orderedLabels.length }} 类标签完整释义</summary>
                  <dl class="label-glossary-list">
                    <div v-for="label in orderedLabels" :key="label.code" class="label-glossary-item">
                      <dt>
                        <LabelBadge :code="label.code" />
                        <span>{{ extractLabelName(label) }}</span>
                      </dt>
                      <dd>{{ label.definition }}</dd>
                    </div>
                  </dl>
                </details>
              </section>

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
                  :disabled="!canEdit"
                  :aria-pressed="builderKind === kind"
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
                  :disabled="!canEdit"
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
                  :disabled="!canEdit"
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
                <div v-for="(member, index) in memberSlots" :key="index" class="member-row">
                  <div class="member-slot">
                    <b>{{ memberTitle(index) }}</b>
                    <span v-if="member">{{ memberExpression(member) }}</span>
                    <span v-else class="note">使用上方选择器添加参数</span>
                  </div>
                  <button v-if="member" type="button" class="btn-mini btn-mini-danger" :disabled="!canEdit" :aria-label="`移除参数 ${index + 1}`" @click="removeMember(index)">移除</button>
                </div>
                <button v-if="orderedKind" type="button" class="btn btn-ghost sm" :disabled="!canEdit || builderMembers.length !== 2" @click="swapMembers">调换参数方向</button>
                <div v-if="builderPreviewText" class="builder-preview" :class="{ 'is-ready': !relationBlock }" role="status">
                  <code class="mono">{{ builderPreviewText }}</code>
                  <span>{{ builderRemainingHint }}</span>
                </div>
                <p v-if="!orderedKind && builderMembers.length === 0" class="note">选择至少两个不同成员。组合与同一关系没有方向，可继续增加成员。</p>
              </div>

              <div class="row">
                <button type="button" class="btn btn-primary sm" :disabled="!canEdit || !!relationBlock" :title="relationBlock" @click="addRelation">
                  添加 {{ builderKind }} 关系
                </button>
                <span class="note">共 {{ relations.length }} 个关系节点 · 根关系 {{ roots.length }} 个</span>
              </div>
            </div>

            <div class="row mt mb-sm">
              <h4 style="margin: 0">已建关系列表</h4>
              <span class="spacer"></span>
              <span class="note">选择关系可在图示高亮子树</span>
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
                  <span v-if="roots.includes(relation.id)" class="pill pill-formal">根关系</span>
                  <span class="spacer"></span>
                  <button type="button" class="btn-mini" :disabled="!canEdit" @click.stop="toggleRoot(relation.id)">
                    {{ roots.includes(relation.id) ? '从根列表移除' : '加入根列表' }}
                  </button>
                  <button type="button" class="btn-mini btn-mini-danger" :disabled="!canEdit" @click.stop="removeRelation(relation.id)">删除</button>
                </div>
                <button type="button" class="relation-select" :aria-pressed="highlightRelation === relation.id" @click.stop="highlightRelation = highlightRelation === relation.id ? null : relation.id">{{ relationExpression(relation) }}</button>
                <div v-if="relationSegmentIds(relation).length" class="row tight rel-seg-jumps">
                  <button
                    v-for="segId in relationSegmentIds(relation)"
                    :key="segId"
                    type="button"
                    class="btn-mini rel-seg-btn"
                    :class="{ on: selectedSegmentId === segId }"
                    @click.stop="focusSegment(segId)"
                  >
                    定位 P{{ segments.find((s) => s.segmentId === segId)?.ordinal ?? '?' }}
                  </button>
                </div>
              </div>
            </div>

            <p class="note mt">保存后服务端重新校验并更新论证图；未保存时图示仍对应上次保存的修订。</p>
          </template>

          <!-- 阶段 4：论证图复核 -->
          <template v-else>
            <div class="row mb-sm">
              <h4 style="margin: 0">结构校验状态</h4>
              <span class="spacer"></span>
              <span class="note">已标注 {{ labeledCount }} / {{ segments.length }} 个片段</span>
            </div>

            <div v-if="draft?.warnings?.length" class="mt-sm">
              <div v-for="(warning, index) in draft.warnings" :key="index" class="alert alert-warn">
                <b :title="warning.code">{{ validationIssueCodeLabel(warning.code) }}<template v-if="warning.guideSection"> · {{ warning.guideSection }}</template></b>
                {{ warning.message }}
              </div>
            </div>
            <div v-else-if="draftDirty || hasPendingRelation" class="alert alert-info">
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

            <div v-if="selectedSegment" class="graph-evidence info-box mt">
              <b>所选证据 · P{{ selectedSegment.ordinal }}</b>
              <LabelBadge :code="selectedLabel?.labelCode" />
              <p>{{ selectedSegment.quote }}</p>
              <button type="button" class="btn-mini" @click="selectStage('element')">前往要素标注</button>
            </div>
            <p class="note mt">提交后生成不可覆盖快照，仅供本任务指定裁定者读取。</p>
          </template>
        </div>
      </section>

      <!-- 右栏：论证图示与结构参考 -->
      <section v-if="stage === 'relation' || stage === 'graph'" class="wb-col wb-right" :class="{ 'pane-hidden-mobile': stage === 'relation' && mobilePane !== 'right' }">
        <div class="wb-head">
          <b>论证图示与结构检视</b>
          <span>点击命题定位原文，点击关系高亮子树</span>
        </div>
        <div class="wb-body">
          <label v-if="roots.length" class="fld wb-root-filter">
            <span>根子树定位</span>
            <select :value="highlightRelation ?? ''" aria-label="按根子树定位" @change="highlightRelation = ($event.target as HTMLSelectElement).value || null">
              <option value="">完整论证图</option>
              <option v-for="root in relations.filter(relation => roots.includes(relation.id))" :key="root.id" :value="root.id">{{ relationExpression(root) }}</option>
            </select>
          </label>
          <section v-if="draft?.propositionRoles && Object.keys(draft.propositionRoles).length" class="info-box wb-prop-roles">
            <b class="wb-prop-roles-title">命题角色（按已保存的支持结构推导）</b>
            <ul class="wb-prop-roles-list">
              <li v-for="segment in (draft.segments ?? []).filter(item => draft?.propositionRoles?.[item.segmentId])" :key="segment.segmentId">
                P{{ segment.ordinal }} · {{ propositionRoleLabels[draft.propositionRoles[segment.segmentId]] }}
              </li>
            </ul>
          </section>
          <GraphCanvas
            :graph="draft?.graph"
            :highlight="highlightRelation"
            :selected-segment-id="selectedSegmentId"
            @select-segment="focusSegment"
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

          <details class="info-box mt">
            <summary>规范图示说明（§6.3）</summary>
            <p class="note">
              命题节点仅显示序号，类型见左侧片段列表。M(J(…), pg) 的组合与匹配合并为一个“+”节点；
              S(M(ps,pg), pj) 的支持边自被匹配的一般判断节点引出。图示由已保存的草稿派生。
            </p>
          </details>
        </div>
      </section>
    </div>

    <div class="row mt">
      <router-link class="btn btn-ghost sm" :to="`/tasks/${taskId}/result`">查看成果与导出</router-link>
      <router-link class="btn btn-ghost sm" to="/tasks">返回任务列表</router-link>
    </div>
  </div>
</template>

<style scoped src="./workbench.css"></style>
