<script setup lang="ts">
import { usePageRevalidation, permissionChanged, versionChanged } from '@/composables/usePageRevalidation'
import { reportReadError } from '@/utils/writeFeedback'
import { computed, nextTick, onMounted, ref } from 'vue'
import { useRoute } from 'vue-router'
import { isWriteUncertain } from '@/utils/writeOutcome'
import { api, errorMessage } from '@/api/client'
import type { ActivityView, AttemptView, FeedbackView, RuleSet, TeachingAttemptCondition, TrainingRelation } from '@/api/types'
import LabelBadge from '@/components/LabelBadge.vue'
import PageHeader from '@/components/PageHeader.vue'
import LoadError from '@/components/LoadError.vue'
import TeachingFeedbackSummary, { type FeedbackFilter } from '@/components/TeachingFeedbackSummary.vue'
import { toastError, toastOk, toastWarn } from '@/stores/toast'
import { canonicalTeachingRelation, feedbackOutcome, teachingAnswerText, teachingFeedbackActualText, teachingFeedbackStatus, teachingGuideSection, teachingLabelText, teachingQuestionTitle, teachingRelationNames, type TeachingRelationKind } from '@/utils/teachingPresentation'
import { cpLength } from '@/utils/codepoints'
import { groupLabelsByGuide } from '@/utils/labelGuide'
import { useUnsavedChanges } from '@/composables/useUnsavedChanges'
import { formatDate } from '@/utils/task'

const route = useRoute()
const activityId = String(route.params.id)

const activity = ref<ActivityView | null>(null)
const ruleSet = ref<RuleSet | null>(null)
const attempt = ref<AttemptView | null>(null)
const feedback = ref<FeedbackView[]>([])
const labels = ref<Record<string, string>>({})
const relationKind = ref<TeachingRelationKind>('S')
const relationMembers = ref<string[]>([])
const relations = ref<TrainingRelation[]>([])
const roots = ref<string[]>([])
const dirty = ref(false)
const loading = ref(true)
const { busy, blocked } = usePageRevalidation(loading, checkPage)
const error = ref('')
const pendingSubmit = ref<{ revision: number; key: string } | null>(null)
const submitUncertain = ref(false)
const submitError = ref('')
const saveError = ref('')
const history = ref<AttemptView['history']>([])
const viewingHistory = ref(false)
const historyError = ref('')
const feedbackFilter = ref<FeedbackFilter>('all')
const highlightedSegmentKey = ref<string | null>(null)
const snapshotDetailsOpen = ref(false)
let pendingRestart: { revision: string; key: string } | undefined

useUnsavedChanges(computed(() => dirty.value || (!attempt.value?.submitted && relationMembers.value.length > 0) || submitUncertain.value))

const submitted = computed(() => attempt.value?.submitted ?? false)
const closed = computed(() => activity.value?.state === 'CLOSED' || activity.value?.state === 'ARCHIVED')
const teacherPreview = computed(() => activity.value?.myRole === 'TEACHER')
const editable = computed(() => !teacherPreview.value && !submitted.value && !closed.value && !viewingHistory.value)
const score = computed(() => {
  if (!attempt.value?.comparable || attempt.value.correct == null) return null
  return `${attempt.value.correct} / ${attempt.value.comparable}`
})
const labelOptions = computed(() =>
  groupLabelsByGuide(ruleSet.value?.labels ?? []).flatMap((group) => group.labels)
)
function feedbackQuote(item: FeedbackView) {
  const keys = item.dimension === 'ELEMENT_LABEL' ? [item.itemKey] : [...new Set((`${item.expected} ${item.itemKey}`.match(/P:([^,()]+)/g) ?? []).map(key => key.slice(2)))]
  return activity.value?.segments.filter(segment => keys.includes(segment.key)) ?? []
}
const feedbackWithSections = computed(() => feedback.value.map(item => ({
  ...item,
  outcome: feedbackOutcome(item),
  section: teachingGuideSection(item.guideRef ?? '', ruleSet.value?.sections ?? [])
})))

const visibleFeedback = computed(() => {
  if (feedbackFilter.value === 'all') return feedbackWithSections.value
  const list = feedbackWithSections.value.filter(item => item.outcome !== 'unscored')
  if (feedbackFilter.value === 'wrong') {
    return list.filter(item => item.outcome === 'wrong' || item.outcome === 'omitted')
  }
  if (feedbackFilter.value === 'omitted') {
    return list.filter(item => item.outcome === 'omitted')
  }
  if (feedbackFilter.value === 'element') {
    return list.filter((item) => item.dimension === 'ELEMENT_LABEL')
  }
  return list.filter((item) => item.dimension !== 'ELEMENT_LABEL')
})

async function locateSegmentInSnapshot(segmentKey: string) {
  highlightedSegmentKey.value = segmentKey
  snapshotDetailsOpen.value = true
  await nextTick()
  document.getElementById(`attempt-seg-${segmentKey}`)?.scrollIntoView?.({ behavior: 'smooth', block: 'center' })
}
const validLabels = computed(() => {
  const definitions = new Map(labelOptions.value.map(label => [label.code, label]))
  const valid = new Map<string, boolean>()
  for (const { key } of activity.value?.segments ?? []) {
    const label = definitions.get(labels.value[key])
    if (label) valid.set(key, label.proposition)
  }
  return valid
})
const labeledCount = computed(() => validLabels.value.size)

function relationKey(kind: string, members: string[]) {
  const code = kind.trim().toUpperCase()
  if (!Object.hasOwn(teachingRelationNames, code) || members.some(key => !validLabels.value.get(key))) return null
  try {
    return canonicalTeachingRelation(code as TeachingRelationKind, members)
  } catch {
    return null
  }
}

// 进度只反映可作答的平面关系。保留原行，允许学生修正标签或删除无效关系。
const relationProgress = computed(() => {
  const keys = new Set<string>()
  const issues = relations.value.map(({ kind, args }) => {
    const key = relationKey(kind, args.map(arg => arg.relationId ? '' : arg.segmentKey ?? ''))
    if (!key) return '请检查关系类型和参数，成员须为不同的已标注命题。'
    if (keys.has(key)) return '关系重复，请删除重复项。'
    keys.add(key)
    return ''
  })
  return { keys, issues }
})

function loadAll() {
  return refreshPage()
}

async function refreshPage(saved = '') {
  loading.value = true
  feedback.value = []
  error.value = ''
  try {
    activity.value = await api.get<ActivityView>(`/activities/${activityId}`)
    ruleSet.value = await api.get<RuleSet>(`/guides/${activity.value.guideVersionId}`)
    const current = await api.get<AttemptView>(`/activities/${activityId}/attempts/me`)
    showCurrent(current, await readFeedback(current))
  } catch (e) {
    error.value = reportReadError(e, saved)
  } finally {
    loading.value = false
  }
}

async function readFeedback(view: AttemptView) {
  return view.submitted && view.snapshotId
    ? api.get<FeedbackView[]>(`/training-snapshots/${view.snapshotId}/feedback`) : []
}

function showCurrent(view: AttemptView, items: FeedbackView[]) {
  attempt.value = view
  history.value = view.history ?? []
  viewingHistory.value = false
  feedback.value = items
  loadPayload(view)
  dirty.value = false
  pendingSubmit.value = null
  submitUncertain.value = false
  submitError.value = ''
  saveError.value = ''
}

function loadPayload(view: AttemptView) {
  feedbackFilter.value = 'all'
  highlightedSegmentKey.value = null
  snapshotDetailsOpen.value = false
  labels.value = {}
  for (const element of view.elements) {
    if (element.segmentKey && element.labelCode) labels.value[element.segmentKey] = element.labelCode
  }
  relations.value = view.relationNodes.map(relation => ({
    id: relation.id,
    kind: relation.kind,
    args: relation.args.map(arg => ({ ...arg }))
  }))
  roots.value = [...view.roots]
  relationMembers.value = []
}

async function restart() {
  if (!attempt.value?.submitted || viewingHistory.value || closed.value || busy.value) return
  if (!window.confirm('开始新一轮试标？本次作答和反馈将保留在试标历史。')) return
  busy.value = true
  historyError.value = ''
  const revision = attempt.value.revision
  if (pendingRestart?.revision !== revision) pendingRestart = { revision, key: crypto.randomUUID() }
  try {
    await api.post(`/activities/${activityId}/attempts/me/restart`, {}, {
      ifMatch: revision, idempotencyKey: pendingRestart.key
    })
    pendingRestart = undefined
    await refreshPage('已创建新一轮试标')
    if (!error.value) toastOk('已创建新一轮试标')
  } catch (e) {
    historyError.value = (isWriteUncertain(e) ? '重新试标结果待确认，请核对后重试。' : '') + errorMessage(e)
  } finally {
    busy.value = false
  }
}

async function viewHistory(snapshotId: string) {
  if (busy.value || submitUncertain.value) return
  if ((dirty.value || relationMembers.value.length) && !window.confirm('打开历史提交将放弃当前未保存的修改。继续？')) return
  busy.value = true
  historyError.value = ''
  try {
    const [snapshot, items] = await Promise.all([
      api.get<AttemptView>(`/training-snapshots/${snapshotId}`),
      api.get<FeedbackView[]>(`/training-snapshots/${snapshotId}/feedback`)
    ])
    attempt.value = snapshot
    feedback.value = items
    viewingHistory.value = true
    loadPayload(snapshot)
    dirty.value = false
  } catch (e) {
    historyError.value = errorMessage(e)
  } finally {
    busy.value = false
  }
}

function setLabel(segmentKey: string, code: string) {
  if (!editable.value || busy.value || submitUncertain.value) return
  if (!code) {
    delete labels.value[segmentKey]
  } else {
    labels.value[segmentKey] = code
  }
  dirty.value = true
}

function toggleMember(segmentKey: string) {
  if (!editable.value || busy.value || submitUncertain.value) return
  const index = relationMembers.value.indexOf(segmentKey)
  if (index >= 0) {
    relationMembers.value.splice(index, 1)
  } else {
    relationMembers.value.push(segmentKey)
  }
}

function addRelation() {
  if (!editable.value || busy.value || submitUncertain.value) return
  if (['S', 'A', 'M'].includes(relationKind.value) && relationMembers.value.length !== 2) {
    toastWarn(`${relationKind.value} 关系恰好需要两个参数`)
    return
  }
  const required = 2
  if (relationMembers.value.length < required) {
    toastWarn(`该关系至少需要 ${required} 个成员`)
    return
  }
  const key = relationKey(relationKind.value, relationMembers.value)
  if (!key) return toastWarn('请先将所选片段标注为命题，再添加关系。')
  if (relationProgress.value.keys.has(key)) return toastWarn('该关系已存在，请调整或取消所选参数。')
  const id = crypto.randomUUID()
  relations.value.push({
    id,
    kind: relationKind.value,
    args: relationMembers.value.map((key) => ({ segmentKey: key }))
  })
  roots.value.push(id)
  relationMembers.value = []
  dirty.value = true
}

function removeRelation(id: string) {
  if (!editable.value || busy.value || submitUncertain.value) return
  relations.value = relations.value.filter((relation) => relation.id !== id)
  roots.value = roots.value.filter((root) => root !== id)
  dirty.value = true
}

function payload() {
  const elements = Object.entries(labels.value).map(([segmentKey, labelCode]) => ({ segmentKey, labelCode }))
  return {
    schemaVersion: '1.0',
    elements,
    relationNodes: relations.value,
    roots: roots.value
  }
}

function attemptCondition(): TeachingAttemptCondition {
  const segVersionId = attempt.value?.standardSegVersionId
  if (!segVersionId) throw new Error('活动未提供经审核的标准切割，请刷新后查看活动状态。')
  return { segVersionId }
}

async function save() {
  if (!attempt.value || !editable.value || busy.value || submitUncertain.value) return
  const sentPayload = JSON.stringify(payload())
  busy.value = true
  try {
    const revision = Number(attempt.value.revision)
    const condition = attemptCondition()
    const saved = await api.put<AttemptView>(
      `/activities/${activityId}/attempts/me`,
      { payload: JSON.parse(sentPayload), ...condition },
      revision
    )
    attempt.value = saved
    dirty.value = JSON.stringify(payload()) !== sentPayload
    pendingSubmit.value = null
    submitError.value = ''
    saveError.value = ''
    toastOk(`试标草稿已保存（修订号 ${saved.revision}）`)
  } catch (e) {
    const message = errorMessage(e)
    const status = (e as { status?: number } | null)?.status
    saveError.value = status === 409 || status === 412 ? `版本冲突：${message}`
      : isWriteUncertain(e) ? `草稿保存结果待确认：${message}` : `草稿保存失败：${message}`
    toastError(saveError.value)
  } finally {
    busy.value = false
  }
}

async function submit() {
  if (!attempt.value || !editable.value || busy.value) return
  if (relationMembers.value.length) return toastWarn('请先添加关系或取消所选参数')
  if (dirty.value) {
    toastWarn('请先保存草稿')
    return
  }
  if (!window.confirm('确认提交本次独立试标？提交后将生成快照并显示反馈；取消会保留当前草稿。')) return
  pendingSubmit.value ??= { revision: Number(attempt.value.revision), key: crypto.randomUUID() }
  const previouslyUncertain = submitUncertain.value
  busy.value = true
  submitError.value = ''
  try {
    await api.post(`/activities/${activityId}/attempts/submit`, attemptCondition(), {
      ifMatch: pendingSubmit.value.revision, idempotencyKey: pendingSubmit.value.key
    })
    pendingSubmit.value = null
    submitUncertain.value = false
    await refreshPage('试标已提交')
    if (!error.value) toastOk('试标已提交')
  } catch (e) {
    submitError.value = errorMessage(e)
    const status = (e as { status?: number } | null)?.status
    const rejected = Boolean(status && status >= 400 && status < 500 && status !== 408 && status !== 429)
    // 本次请求被明确拒绝，也不能证明更早失联的请求没有提交。
    submitUncertain.value = previouslyUncertain || !rejected
    if (submitUncertain.value) toastWarn('提交结果待确认，正在核对试标记录')
    else toastError(submitError.value)
    try {
      const current = await api.get<AttemptView>(`/activities/${activityId}/attempts/me`)
      if (current.submitted) {
        try {
          showCurrent(current, await readFeedback(current))
        } catch (feedbackError) {
          showCurrent(current, [])
          error.value = '试标已提交，但反馈刷新失败。' + errorMessage(feedbackError)
        }
      } else if (Number(current.revision) !== pendingSubmit.value?.revision) {
        pendingSubmit.value = null
        submitUncertain.value = false
        error.value = '草稿修订已变化，请重新加载并核对后提交。'
      }
      // 网络失败时 DRAFT 也可能仍有在途提交，继续保留原键与编辑锁。
    } catch {
      // 结果仍未知：保留原修订及操作键，只允许查询结果或原键重试。
    }
  } finally {
    busy.value = false
  }
}

async function checkPage() {
  if (!activity.value || !attempt.value || viewingHistory.value) return
  const path = `/activities/${activityId}`
  const next = await api.get<ActivityView>(path)
  if (next.myRole !== activity.value.myRole) return permissionChanged
  if (next.state !== activity.value.state || next.standardSegVersionId !== activity.value.standardSegVersionId)
    return '练习状态已变化。' + versionChanged
  const saved = await api.get<AttemptView>(path + '/attempts/me')
  if (submitUncertain.value && saved.submitted && saved.attemptNo === attempt.value.attemptNo) {
    const items = await readFeedback(saved)
    return () => {
      activity.value = next
      showCurrent(saved, items)
    }
  }
  if (saved.revision !== attempt.value.revision ||
    saved.attemptNo !== attempt.value.attemptNo || saved.submitted !== attempt.value.submitted)
    return '试标记录已更新。' + versionChanged
  // 发布新答案不会改变学生已保存的作答或历史反馈。
  return () => { activity.value = next }
}

onMounted(loadAll)
</script>

<template>
  <p v-if="blocked" class="alert alert-warn" role="alert">{{ blocked }}</p>
  <div v-if="loading" class="empty">加载独立试标…</div>
  <LoadError v-else-if="error" :error="error" @retry="loadAll" />
  <div v-else-if="activity && attempt" class="teaching-view attempt-view">
    <PageHeader
      :title="`独立试标 · ${activity.name}`"
      :subtitle="teacherPreview ? '教师预览（只读）' : submitted ? undefined : '独立完成要素与关系标注，提交后查看分项反馈。'"
      :breadcrumbs="[
        { label: '首页', to: '/' },
        { label: '教学活动', to: '/activities' },
        { label: activity.name, to: `/activities/${activityId}` },
        { label: '独立试标' }
      ]"
    >
    </PageHeader>
    <div class="row">
      <span v-if="attempt.attemptNo" class="note">第 {{ attempt.attemptNo }} 次试标</span>
      <span v-if="closed" class="note">活动已归档</span>
      <button v-if="viewingHistory" class="btn btn-ghost sm" type="button" :disabled="busy" @click="loadAll">返回当前试标</button>
      <button v-else-if="submitted && !closed && activity.myRole === 'LEARNER'" class="btn btn-ghost sm" type="button" :disabled="busy" @click="restart">重新试标</button>
    </div>
    <p v-if="historyError" class="alert alert-error" role="alert">{{ historyError }}</p>
    <details v-if="history?.length" class="attempt-snapshot">
      <summary>试标历史（{{ history.length }} 次提交）</summary>
      <div v-for="entry in history" :key="entry.snapshotId" class="row mt-sm">
        <button class="btn btn-ghost sm" type="button" :disabled="busy || submitUncertain" @click="viewHistory(entry.snapshotId)">
          第 {{ entry.attemptNo }} 次提交
        </button>
        <span v-if="entry.submittedAt" class="note">{{ formatDate(entry.submittedAt) }}</span>
        <span class="note">{{ entry.answerVersion != null ? `答案版本 v${entry.answerVersion}` : '提交时无标准答案' }}</span>
      </div>
    </details>
    <div v-if="editable" class="attempt-actionbar" role="region" aria-label="试标提交操作">
        <span v-if="dirty" class="pill pill-demo">有未保存修改</span>
        <span v-else class="pill pill-off">草稿修订 {{ attempt.revision }}</span>
        <span class="note attempt-progress-note">
          要素 {{ labeledCount }} / {{ activity.segments.length }}
          <template v-if="activity.segments.length - labeledCount > 0">（尚缺 {{ activity.segments.length - labeledCount }} 段）</template>
          · 关系 {{ relationProgress.keys.size }} 条
        </span>
        <button type="button" class="btn btn-ghost sm" :disabled="busy || submitUncertain" @click="save">保存草稿</button>
        <span v-if="relationMembers.length" class="note">有尚未添加的关系，请先添加或取消所选参数。</span>
        <button type="button" class="btn btn-primary sm" :disabled="busy || relationMembers.length > 0" @click="submit">确认提交</button>
    </div>

    <div v-if="saveError && !submitted" class="alert alert-error" role="alert">
      <div>{{ saveError }}。本地作答已保留，本次保存尚未确认成功；重试仍按当前草稿修订校验，不会覆盖其他修订。</div>
      <button type="button" class="btn btn-ghost sm" :disabled="busy || submitUncertain" @click="save">重试保存</button>
    </div>

    <div v-if="submitError && !submitUncertain && !submitted" class="alert alert-error" role="alert">
      提交未完成：{{ submitError }}。请修正后保存，或再次确认提交。
    </div>
    <div v-if="submitUncertain" class="alert alert-warn" role="alert">
      提交结果待确认：服务端可能已完成本次提交。暂时锁定编辑与保存；请点击「确认提交」使用原操作键重试，不会创建另一份提交。
    </div>

    <section v-if="submitted" class="card feedback-report" aria-label="本次试标反馈">
      <div class="card-head feedback-report-head">
        <h2>分项反馈</h2>
        <span class="note">{{ attempt.answerVersion != null ? `本次答案版本 v${attempt.answerVersion}` : '本次提交无绑定答案版本' }}</span>
        <span class="spacer"></span>
        <strong class="feedback-score">{{ score ? `${score} 项一致` : '无可比较项目' }}</strong>
      </div>
      <p class="note feedback-meta-note">
        已提交。评价仅覆盖本次答案版本的可比项目，漏答计错、未配置题不计分。
        <template v-if="attempt.historicalScore">
          原版留存成绩 {{ attempt.historicalScore.correct }} / {{ attempt.historicalScore.comparable }}（含旧版不可作答题）。
        </template>
      </p>
      <TeachingFeedbackSummary
        v-if="feedback.length > 0"
        :items="feedback"
        :filter="feedbackFilter"
        @update:filter="feedbackFilter = $event"
      />
      <div v-if="feedback.length === 0" class="empty">本次答案未配置题目，仅记录提交状态。</div>
      <div v-else-if="visibleFeedback.length === 0" class="empty">当前筛选条件下没有对应题目。</div>
      <article v-for="(item, index) in visibleFeedback" :key="index" class="feedback-card" :class="{ 'feedback-different': item.outcome === 'omitted' || item.outcome === 'wrong', 'feedback-unscored': item.outcome === 'unscored' }">
        <div class="feedback-item-head">
          <h3>{{ teachingQuestionTitle(item.dimension, item.itemKey) }}</h3>
          <span class="chip" :class="item.correct === true ? 'chip-ok' : item.correct === false ? 'chip-bad' : 'chip-wait'">{{ teachingFeedbackStatus(item) }}</span>
        </div>
        <blockquote v-for="segment in feedbackQuote(item)" :key="segment.key" class="feedback-quote">
          <b>{{ segment.key }}</b> {{ segment.quote }}
          <button type="button" class="feedback-locate-btn" @click="locateSegmentInSnapshot(segment.key)">定位原文</button>
        </blockquote>
        <div v-if="item.outcome !== 'unscored'" class="feedback-comparison">
          <div>
            <span class="note">
              我的答案
              <span v-if="item.correct === false" class="feedback-err-kind">
                （{{ item.outcome === 'omitted' ? '漏标 / 未作答' : '误标' }}）
              </span>
            </span>
            <strong>{{ teachingFeedbackActualText(item, labelOptions) }}</strong>
          </div>
          <div class="feedback-expected"><span class="note">标准答案</span><strong>{{ item.expected ? teachingAnswerText(item.expected, item.dimension, labelOptions) : '本次反馈未提供标准答案' }}</strong></div>
          <div><span class="note">规则依据</span><router-link :to="{ path: '/guide', query: { version: activity.guideVersionId }, hash: item.section ? `#guide-${item.section.sectionKey}` : '' }">{{ item.guideRef ? `查阅指南 ${item.section?.sectionKey === item.guideRef ? item.section.title : item.guideRef}` : '查看本次指南' }}</router-link></div>
        </div>
        <p v-if="item.difference && item.difference !== teachingFeedbackStatus(item)" class="feedback-explanation">{{ item.difference }}</p>
      </article>
    </section>

    <component :is="submitted ? 'details' : 'div'" :open="submitted && snapshotDetailsOpen ? true : undefined" :class="submitted ? 'attempt-snapshot' : 'attempt-workspace'" @toggle="submitted && (snapshotDetailsOpen = ($event.target as HTMLDetailsElement).open)">
      <summary v-if="submitted">查看本次作答快照（只读）</summary>
    <section class="card">
      <div class="card-head">
        <h2>原文与固定片段</h2>
        <span class="spacer"></span>
        <span class="note">已标注 {{ labeledCount }} / {{ activity.segments.length }} 段</span>
      </div>
      <div class="text-frame">
        <span
          v-for="segment in activity.segments"
          :id="`attempt-seg-${segment.key}`"
          :key="segment.key"
          class="tseg"
          :class="{ on: relationMembers.includes(segment.key) || highlightedSegmentKey === segment.key }"
        >
          <i>{{ segment.key }}</i>{{ segment.quote }}
        </span>
      </div>
    </section>

    <div class="grid-2">
      <section class="card">
        <div class="card-head"><h2>要素类型标注</h2></div>
        <div v-for="segment in activity.segments" :key="segment.key" class="seg-item">
          <div class="si-head">
            <b>{{ segment.key }}</b>
            <LabelBadge :code="labels[segment.key]" /><span v-if="labels[segment.key]" class="note">{{ teachingLabelText(labels[segment.key], labelOptions) }}</span>
            <span class="len">{{ cpLength(segment.quote) }} 码点</span>
          </div>
          <p>{{ segment.quote }}</p>
          <select
            class="btn-mini mt-sm"
            :aria-label="`${segment.key} 要素类型`"
            :value="labels[segment.key] ?? ''"
            :disabled="!editable || busy || submitUncertain"
            @change="setLabel(segment.key, ($event.target as HTMLSelectElement).value)"
          >
            <option value="">未标注</option>
            <option v-for="label in labelOptions" :key="label.code" :value="label.code">{{ teachingLabelText(label.code, labelOptions) }}</option>
          </select>
        </div>
      </section>

      <section class="card">
        <div class="card-head">
          <h2>关系标注（可选）</h2>
          <span class="spacer"></span>
          <span class="note">本练习考查平面片段关系</span>
        </div>
        <div v-if="editable" class="builder">
          <div class="kind-row">
            <button
              v-for="kind in (['S', 'A', 'J', 'M', 'I'] as const)"
              :key="kind"
              type="button"
              class="kind-btn"
              :class="[`kind-${kind}`, { on: relationKind === kind }]"
              :disabled="busy || submitUncertain"
              :aria-pressed="relationKind === kind"
              :aria-label="`${teachingRelationNames[kind]}关系`"
              @click="relationKind = kind"
            >
              <b>{{ kind }}</b>
              <em>{{ teachingRelationNames[kind] }}</em>
            </button>
          </div>
          <p class="note relation-direction">{{ relationKind === 'S' ? '依次选择：支持者 → 被支持命题' : relationKind === 'A' ? '依次选择：反对者 → 被反对命题' : relationKind === 'M' ? '依次选择：匹配者 → 被匹配命题' : '选择至少两个不同成员，无先后方向' }}</p>
          <div class="row tight">
            <button
              v-for="segment in activity.segments"
              :key="segment.key"
              type="button"
              class="btn-mini"
              :class="{ on: relationMembers.includes(segment.key) }"
              :aria-pressed="relationMembers.includes(segment.key)"
              :aria-label="`选择关系参数 ${segment.key}`"
              :disabled="busy || submitUncertain"
              @click="toggleMember(segment.key)"
            >
              {{ segment.key }}
            </button>
          </div>
          <p v-if="relationMembers.length" class="note">已选顺序：{{ relationMembers.join(['S', 'A', 'M'].includes(relationKind) ? ' → ' : '、') }}</p>
          <div class="row mt-sm">
            <button type="button" class="btn btn-primary sm" :disabled="busy || submitUncertain || relationMembers.length < 2" @click="addRelation">添加关系</button>
          </div>
        </div>

        <div v-if="relations.length === 0" class="empty mt">尚未建立关系。</div>
        <div v-else class="mt">
          <div v-for="(relation, index) in relations" :key="relation.id" class="rel-row">
            <div class="rr-head">
              <span class="rel-badge" :class="`rel-${relation.kind}`">{{ teachingRelationNames[relation.kind] }} {{ relation.kind }}</span>
              <span class="small mono">{{ relation.args.map((arg) => arg.segmentKey || '历史子关系（仅展示，不可作答）').join(['S', 'A', 'M'].includes(relation.kind) ? ' → ' : '、') }}</span>
              <span class="spacer"></span>
              <button v-if="editable" type="button" class="btn-mini btn-mini-danger" :disabled="busy || submitUncertain" @click="removeRelation(relation.id)">删除</button>
            </div>
            <p v-if="editable && relationProgress.issues[index]" class="note">{{ relationProgress.issues[index] }}</p>
          </div>
        </div>
      </section>
    </div>
    </component>

    <div class="row">
      <router-link class="btn btn-ghost sm" :to="`/activities/${activityId}`">返回活动</router-link>
      <router-link class="btn btn-ghost sm" to="/demo">DEMO 示范学习</router-link>
    </div>
  </div>
</template>

<style scoped src="../styles/teaching.css"></style>
