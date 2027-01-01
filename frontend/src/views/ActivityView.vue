<script setup lang="ts">
import { usePageRevalidation, permissionChanged, versionChanged } from '@/composables/usePageRevalidation'
import { reportReadError, reportWriteError } from '@/utils/writeFeedback'
import { computed, onMounted, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { api, errorMessage } from '@/api/client'
import type { ActivityView, AnswerKeyView, AttemptView, GraphView, PageView, RuleSet, SummaryView, TeachingCandidate, TeachingNote } from '@/api/types'
import GraphCanvas from '@/components/GraphCanvas.vue'
import PageHeader from '@/components/PageHeader.vue'
import LoadError from '@/components/LoadError.vue'
import TeachingSummaryHotspots from '@/components/TeachingSummaryHotspots.vue'
import { toastError, toastOk, toastWarn } from '@/stores/toast'
import { teachingCandidates, teachingEligibilityLabel, canonicalTeachingRelation, readableTeachingRelation, teachingAnswerText, teachingFeedbackActualText, teachingDimension, teachingFeedbackStatus, teachingGuideSection, teachingLabelText, teachingQuestionTitle, teachingRelationNames, type TeachingRelationKind } from '@/utils/teachingPresentation'
import { formatDate } from '@/utils/task'
import { documentTypeLabel } from '@/utils/presentation'
import { groupLabelsByGuide } from '@/utils/labelGuide'
import { retryKey } from '@/utils/retryKey'

const route = useRoute()
const activityId = String(route.params.id)

const activity = ref<ActivityView | null>(null)
const ruleSet = ref<RuleSet | null>(null)
const attempt = ref<AttemptView | null>(null)
const summary = ref<SummaryView | null>(null)
const answerKey = ref<AnswerKeyView | null>(null)
const answerHistory = ref<AnswerKeyView[]>([])
const answerHistoryError = ref('')
const answerPage = ref(1)
const answerTotal = ref(0)
const chosenAnswer = ref<AnswerKeyView | null>(null)
const notes = ref<TeachingNote[]>([])
const noteHistory = ref<TeachingNote[]>([])
const activeHistory = ref('')
const editingNote = ref<TeachingNote | null>(null)
const notePage = ref(1)
const notePageSize = 20
const noteTotal = ref(0)
const example = ref<{ elements: { segmentId: string; labelCode: string }[]; expressions: string[]; graph: GraphView } | null>(null)
const exampleError = ref('')
const exampleLoading = ref(false)
const loading = ref(true)
const { busy, blocked } = usePageRevalidation(loading, checkPage)
const error = ref('')
const summaryError = ref('')
const notesError = ref('')
const notesLoading = ref(false)

const expected = ref<Record<string, string>>({})
const relationKind = ref<TeachingRelationKind>('S')
const relationArgs = ref(['', ''])
const relationQuestions = ref<{ key: string; guideSection: string }[]>([])
const memberSearch = ref('')
const guideSection = ref('§5.1')
const noteKind = ref<'DIFFICULT_ITEM' | 'CALIBRATION_SUGGESTION'>('DIFFICULT_ITEM')
const noteContent = ref('')
const noteSources = ref<string[]>([])
let pendingNote: { signature: string; key: string } | undefined
let pendingClose: { revision: number; key: string } | undefined
const memberOperation = retryKey()
const answerOperation = retryKey()
const noteSourceLabels = computed(() => new Map(
  [...(summary.value?.rows ?? []), ...(summary.value?.formerRows ?? [])].flatMap(row =>
    row.differences.flatMap(item => item.feedbackId
      ? [[item.feedbackId, row.displayName + ' · ' + teachingQuestionTitle(item.dimension, item.itemKey)] as const]
      : [])
  )
))
const addMemberId = ref('')
const candidates = ref<TeachingCandidate[]>([])

const isTeacher = computed(() => activity.value?.myRole === 'TEACHER')
const closed = computed(() => activity.value?.state === 'CLOSED' || activity.value?.state === 'ARCHIVED')
const summaryGroups = computed(() => {
  if (!summary.value) return []
  const groups: { title: string; rows: SummaryView['rows'] }[] = []
  for (const [title, rows] of [
    ['当前成员', summary.value.rows], ['已移除成员的历史提交', summary.value.formerRows ?? []]
  ] as const) {
    const byAnswer = new Map<string, SummaryView['rows']>()
    for (const row of rows) {
      const version = row.answerVersion != null ? `答案 v${row.answerVersion}`
        : row.state === 'SUBMITTED' ? '提交时无标准答案' : '未提交'
      if (!byAnswer.has(version)) byAnswer.set(version, [])
      byAnswer.get(version)!.push(row)
    }
    for (const [version, entries] of byAnswer) groups.push({ title: `${title} · ${version}`, rows: entries })
  }
  return groups
})
const labelOptions = computed(() =>
  groupLabelsByGuide(ruleSet.value?.labels ?? []).flatMap((group) => group.labels)
)
const filteredCandidates = computed(() => candidates.value.filter(user => user.displayName.toLocaleLowerCase().includes(memberSearch.value.trim().toLocaleLowerCase()) && !activity.value?.members.some(member => member.userId === user.id && member.active)))
const selectedCandidateValid = computed(() => filteredCandidates.value.some(user => user.id === addMemberId.value))
watch(filteredCandidates, () => { if (!selectedCandidateValid.value) addMemberId.value = '' })
const questionCount = computed(() => Object.values(expected.value).filter(Boolean).length + relationQuestions.value.length)
function sectionForLabel(code: string) {
  const key = labelOptions.value.find(label => label.code === code)?.sectionKey
  return ruleSet.value?.sections.find(section => section.sectionKey === key)
}
function guideReferenceText(reference: string) {
  const section = teachingGuideSection(reference, ruleSet.value?.sections ?? [])
  return section?.sectionKey === reference ? section.title : reference
}
function addRelationQuestion() {
  try {
    const key = canonicalTeachingRelation(relationKind.value, relationArgs.value)
    if (!relationArgs.value.every(arg => activity.value?.segments.some(segment => segment.key === arg))) throw new Error('请选择当前活动的固定片段。')
    if (relationQuestions.value.some(question => question.key === key)) throw new Error('该关系题已在清单中。')
    relationQuestions.value.push({ key, guideSection: guideSection.value || '§5.1' })
    relationArgs.value = ['', '']
  } catch (e) { toastWarn(errorMessage(e)) }
}
function changeRelationKind() { relationArgs.value = ['', ''] }

function loadAll() {
  return refreshPage()
}

async function refreshPage(saved = '') {
  loading.value = true
  error.value = ''
  summaryError.value = ''
  notesError.value = ''
  answerKey.value = null
  summary.value = null
  try {
    activity.value = await api.get<ActivityView>(`/activities/${activityId}`)
    ruleSet.value = await api.get<RuleSet>(`/guides/${activity.value.guideVersionId}`)
    if (isTeacher.value) {
      summary.value = await api.get<SummaryView>(`/activities/${activityId}/summary`)
      await refreshNotes()
      if (activity.value.answerKeyId) {
        answerKey.value = await api.get<AnswerKeyView>(`/activities/${activityId}/answer-keys/current`)
      } else {
        answerKey.value = null
      }
      const [students, annotators] = closed.value ? [[], []] : await Promise.all([
        api.get<{ id: string; displayName: string }[]>('/directory/users?role=STUDENT'),
        api.get<{ id: string; displayName: string }[]>('/directory/users?role=ANNOTATOR')
      ])
      candidates.value = teachingCandidates(students, annotators)
    } else {
      expected.value = {}
      relationQuestions.value = []
      attempt.value = await api.get<AttemptView>(`/activities/${activityId}/attempts/me`)
    }
  } catch (e) {
    error.value = reportReadError(e, saved)
  } finally {
    loading.value = false
  }
}

async function refreshSummary() {
  busy.value = true
  try {
    summary.value = await api.get<SummaryView>(`/activities/${activityId}/summary`)
    summaryError.value = ''
  } catch (e) {
    summaryError.value = errorMessage(e)
    toastError(summaryError.value)
  } finally {
    busy.value = false
  }
}

async function loadExample(event: Event) {
  if (!(event.currentTarget as HTMLDetailsElement).open || example.value || exampleLoading.value) return
  exampleLoading.value = true
  exampleError.value = ''
  try {
    example.value = await api.get(`/activities/${activityId}/demo`)
  } catch (e) {
    exampleError.value = errorMessage(e)
  } finally {
    exampleLoading.value = false
  }
}

async function addMember() {
  if (busy.value || closed.value || !isTeacher.value || !selectedCandidateValid.value) return
  busy.value = true
  try {
    const body = { add: [addMemberId.value], remove: [] }
    const revision = activity.value?.revision
    await api.patch(`/activities/${activityId}/members`, body,
      { ifMatch: revision, idempotencyKey: memberOperation.forRequest([revision, body]) })
    memberOperation.clear()
    addMemberId.value = ''
    await refreshPage('成员已加入')
    if (!error.value) toastOk('成员已加入')
  } catch (e) {
    reportWriteError(e)
  } finally {
    busy.value = false
  }
}

async function removeMember(userId: string) {
  if (busy.value || closed.value) return
  busy.value = true
  try {
    const body = { add: [], remove: [userId] }
    const revision = activity.value?.revision
    await api.patch(`/activities/${activityId}/members`, body,
      { ifMatch: revision, idempotencyKey: memberOperation.forRequest([revision, body]) })
    memberOperation.clear()
    await refreshPage('成员已移除，历史记录保留')
    if (!error.value) toastOk('成员已移除，历史记录保留')
  } catch (e) {
    reportWriteError(e)
  } finally {
    busy.value = false
  }
}

async function saveAnswerKey(publish: boolean) {
  if (busy.value || closed.value) return
  const items: Record<string, unknown>[] = []
  for (const segment of activity.value?.segments ?? []) {
    const code = expected.value[segment.key]
    if (!code) continue
    const section = sectionForLabel(code)
    if (!section) {
      toastWarn(`绑定指南中找不到标签 ${code} 对应的章节，请核对指南。`)
      return
    }
    items.push({
      itemKey: segment.key,
      dimension: 'ELEMENT_LABEL',
      expectedValue: { labelCode: code },
      guideSection: section.sectionKey,
      ...(segment.segmentId ? { segmentId: segment.segmentId } : {}),
      enabled: true
    })
  }
  for (const question of relationQuestions.value) {
    const key = question.key
    items.push({
      itemKey: key,
      dimension: 'RELATION_KEY',
      expectedValue: { canonicalKey: key },
      guideSection: question.guideSection,
      enabled: true
    })
  }
  if (items.length === 0) {
    toastWarn('至少需要配置一个题目项')
    return
  }
  busy.value = true
  try {
    const body = { items, publish }
    const revision = activity.value?.revision
    const key = await api.post<AnswerKeyView>(`/activities/${activityId}/answer-keys`, body,
      { ifMatch: revision, idempotencyKey: answerOperation.forRequest([revision, body]) })
    answerOperation.clear()
    const saved = `标准答案版本 v${key.versionNo} ${publish ? '已发布' : '已保存草稿'}`
    await refreshPage(saved)
    if (!error.value) toastOk(saved)
  } catch (e) {
    reportWriteError(e)
  } finally {
    busy.value = false
  }
}

async function loadAnswerHistory(page = 1) {
  answerHistoryError.value = ''
  try {
    const result = await api.get<PageView<AnswerKeyView>>(`/activities/${activityId}/answer-keys?page=${page}&pageSize=20`)
    answerHistory.value = result.items
    answerPage.value = result.page
    answerTotal.value = result.total
  } catch (e) {
    answerHistoryError.value = errorMessage(e)
  }
}

async function publishDraftAnswer(key: AnswerKeyView) {
  if (busy.value || closed.value) return
  if (!window.confirm(`发布草稿 v${key.versionNo}？`)) return
  busy.value = true
  try {
    const revision = activity.value?.revision
    await api.post(`/activities/${activityId}/answer-keys/${key.id}/publish`, {},
      { ifMatch: revision, idempotencyKey: answerOperation.forRequest([revision, key.id]) })
    answerOperation.clear()
    chosenAnswer.value = null
    const saved = `标准答案版本 v${key.versionNo} 已发布`
    await refreshPage(saved)
    if (error.value) return
    await loadAnswerHistory()
    if (answerHistoryError.value) toastWarn(saved + '，但历史记录刷新失败')
    else toastOk(saved)
  } catch (e) {
    reportWriteError(e)
  } finally {
    busy.value = false
  }
}

async function refreshNotes(page = notePage.value) {
  notesLoading.value = true
  try {
    const query = page > 1 ? `?page=${page}&pageSize=${notePageSize}` : ''
    const result = await api.get<PageView<TeachingNote>>(`/activities/${activityId}/notes${query}`)
    notes.value = result.items
    notePage.value = result.page
    noteTotal.value = result.total
    notesError.value = ''
  } catch (e) {
    notesError.value = errorMessage(e)
    toastError(notesError.value)
  } finally {
    notesLoading.value = false
  }
}

function noteOperationKey() {
  const signature = JSON.stringify([editingNote.value?.id, noteKind.value, noteContent.value.trim(), [...noteSources.value].sort()])
  if (pendingNote?.signature !== signature) pendingNote = { signature, key: crypto.randomUUID() }
  return pendingNote.key
}

function startNoteRevision(note: TeachingNote) {
  editingNote.value = note
  noteKind.value = note.noteKind
  noteContent.value = note.content
  noteSources.value = [...note.sourceFeedbackIds]
}

function cancelNoteRevision() {
  editingNote.value = null
  noteContent.value = ''
  noteSources.value = []
  pendingNote = undefined
}

async function toggleNoteHistory(note: TeachingNote) {
  if (activeHistory.value === note.issueId) {
    activeHistory.value = ''
    return
  }
  notesLoading.value = true
  try {
    noteHistory.value = await api.get(`/activities/${activityId}/notes/${note.issueId}/versions`)
    activeHistory.value = note.issueId
    notesError.value = ''
  } catch (e) {
    notesError.value = errorMessage(e)
  } finally {
    notesLoading.value = false
  }
}

async function addNote() {
  if (!noteContent.value.trim() || busy.value || closed.value) return
  busy.value = true
  try {
    const record = {
      content: noteContent.value.trim(),
      sourceFeedbackIds: [...noteSources.value].sort()
    }
    const base = `/activities/${activityId}/notes`
    const current = editingNote.value
    const idempotencyKey = noteOperationKey()
    if (current) {
      await api.post(`${base}/${current.issueId}/versions`, record, { ifMatch: current.version, idempotencyKey })
      activeHistory.value = ''
    } else {
      await api.post(base, { kind: noteKind.value, ...record }, { idempotencyKey })
    }
    if (noteOperationKey() === idempotencyKey) cancelNoteRevision()
    await refreshNotes(1)
    if (notesError.value) toastWarn('笔记已保存，但刷新失败，请重试加载')
    else toastOk(current ? '已保存笔记修订' : '已记录')
  } catch (e) {
    reportWriteError(e)
  } finally {
    busy.value = false
  }
}

async function closeActivity() {
  if (!activity.value || closed.value || busy.value || !isTeacher.value) return
  if (!window.confirm('归档教学活动？学习者仍可查看已提交记录，此活动的作答和管理将转为只读。')) return
  busy.value = true
  const revision = activity.value.revision
  if (pendingClose?.revision !== revision) pendingClose = { revision, key: crypto.randomUUID() }
  try {
    activity.value = await api.post<ActivityView>(`/activities/${activityId}/close`, {}, {
      ifMatch: revision, idempotencyKey: pendingClose.key
    })
    pendingClose = undefined
    cancelNoteRevision()
    toastOk('活动已归档')
  } catch (e) {
    reportWriteError(e)
  } finally {
    busy.value = false
  }
}

async function checkPage() {
  if (!activity.value) return
  const next = await api.get<ActivityView>(`/activities/${activityId}`)
  if (next.myRole !== activity.value.myRole) return permissionChanged
  if (next.revision !== activity.value.revision || next.state !== activity.value.state ||
    next.answerKeyId !== activity.value.answerKeyId) return '教学活动已更新。' + versionChanged
}

onMounted(loadAll)
</script>

<template>
  <p v-if="blocked" class="alert alert-warn" role="alert">{{ blocked }}</p>
  <div v-if="loading" class="empty">加载活动详情…</div>
  <LoadError v-else-if="error" :error="error" @retry="loadAll" />
  <div v-else-if="activity" class="teaching-view activity-view">
    <PageHeader
      :title="activity.name || '教学活动'"
      :subtitle="`${activity.documentTitle || ''} · ${documentTypeLabel(activity.documentType)}${isTeacher ? (activity.answerPublished ? ` · 当前标准答案 v${activity.answerVersion}` : ' · 尚未配置标准答案') : ''}`"
      :breadcrumbs="[{ label: '首页', to: '/' }, { label: '教学活动', to: '/activities' }, { label: activity.name || '活动详情' }]"
    >
      <template #actions>
        <span v-if="isTeacher" class="pill pill-role">当前成员 {{ activity.memberCount }}</span>
        <span v-if="isTeacher" class="pill pill-ok">累计已提交 {{ activity.submittedCount }}</span>
        <span v-if="closed" class="note">已归档</span>
        <button v-else-if="isTeacher" type="button" class="btn btn-ghost sm" :disabled="busy" @click="closeActivity">归档活动</button>
        <router-link v-if="!isTeacher" class="btn btn-primary sm" :to="`/attempt/${activityId}`">
          {{ closed ? '查看试标记录' : attempt?.submitted ? '查看我的答案与反馈' : '进入独立试标' }}
        </router-link>
        <button type="button" class="btn btn-ghost sm" :disabled="busy" @click="loadAll">刷新</button>
      </template>
    </PageHeader>

    <div class="grid-2">
      <section class="card">
        <div class="card-head">
          <h2>固定片段计划</h2>
          <span class="spacer"></span>
          <span class="note">共 {{ activity.segments.length }} 段</span>
        </div>
        <div class="seg-list">
          <div v-for="segment in activity.segments" :key="segment.key" class="seg-item">
            <div class="si-head">
              <b>{{ segment.key }}</b>
              <span class="len">{{ segment.startCp }}–{{ segment.endCp }} 码点</span>
            </div>
            <p>{{ segment.quote }}</p>
          </div>
        </div>
      </section>

      <section v-if="isTeacher" class="card">
        <div class="card-head">
          <h2>活动成员</h2>
          <span class="spacer"></span>
          <span class="note">当前 {{ activity.memberCount }} 人 · 成员资格记录 {{ activity.members.length }} 条</span>
        </div>
        <div class="table-wrap">
          <table class="tbl">
            <thead><tr><th>学员</th><th>资格</th><th>状态</th><th v-if="isTeacher">操作</th></tr></thead>
            <tbody>
              <tr v-for="(member, index) in activity.members" :key="`${member.userId}-${index}`">
                <td><b>{{ member.displayName }}</b></td>
                <td>{{ teachingEligibilityLabel(member.eligibility) }}</td>
                <td>
                  <span :class="member.active ? 'chip chip-ok' : 'chip chip-wait'">
                    {{ member.active ? '有效' : '已移除' }}
                  </span>
                </td>
                <td v-if="isTeacher">
                  <button v-if="member.active && !closed" type="button" class="btn-mini btn-mini-danger" :disabled="busy" @click="removeMember(member.userId)">移除</button>
                </td>
              </tr>
            </tbody>
          </table>
        </div>

        <div v-if="!closed" class="member-add mt">
          <label class="fld">搜索可加入学员<input v-model="memberSearch" aria-label="搜索可加入学员姓名" placeholder="输入姓名" /></label>
          <div class="row">
          <select v-model="addMemberId" class="btn-mini" style="min-width: 190px" aria-label="选择学员账号">
            <option value="">选择学员账号…</option>
            <option v-for="user in filteredCandidates" :key="user.id" :value="user.id">
              {{ user.displayName }} · {{ teachingEligibilityLabel(user.eligibility) }}
            </option>
          </select>
          <button type="button" class="btn btn-ghost sm" :disabled="busy || !selectedCandidateValid" @click="addMember">加入活动</button>
          </div>
        </div>
        <p v-if="isTeacher" class="note mt">移除成员不影响历史试标记录。</p>
      </section>
    </div>

    <details v-if="activity.demoFinalSnapshotId" class="card" @toggle="loadExample">
      <summary>查看本活动的示范版本</summary>
      <p v-if="exampleLoading" class="note">加载示范版本…</p>
      <p v-if="exampleError" class="alert alert-error" role="alert">{{ exampleError }}</p>
      <template v-if="example">
        <div v-for="segment in activity.segments" :key="segment.key" class="adj-line">
          <strong>{{ segment.key }}</strong>
          <span>{{ segment.quote }}</span>
          <span class="note">
            {{ teachingLabelText(example.elements.find(element => element.segmentId === segment.segmentId)?.labelCode, labelOptions) }}
          </span>
        </div>
        <p v-for="expression in example.expressions" :key="expression" class="note">{{ expression }}</p>
        <GraphCanvas :graph="example.graph" />
      </template>
    </details>

    <!-- 教师管理工作区 -->
    <template v-if="isTeacher">
      <section class="card">
        <div class="card-head">
          <h2>学生试标汇总</h2>
          <span class="spacer"></span>
          <button type="button" class="btn btn-ghost sm" :disabled="busy" @click="refreshSummary">刷新汇总</button>
        </div>
        <LoadError :error="summaryError" :stale="!!summary" :loading="busy" @retry="refreshSummary" />
        <div v-if="!summary" class="empty">加载中…</div>
        <template v-else>
          <p>当前成员 {{ summary.memberCount }} 人，已提交 {{ summary.submittedCount }} 人。累计已提交 {{ summary.historicalSubmittedCount }} 人。</p>
          <TeachingSummaryHotspots
            :summary="summary"
            :guide-version-id="activity.guideVersionId"
            :guide-ref-label="guideReferenceText"
            :sections="ruleSet?.sections"
          />
          <div v-for="group in summaryGroups" :key="group.title">
            <div v-if="group.rows.length" class="table-wrap">
              <table class="tbl">
                <caption>{{ group.title }}</caption>
                <thead><tr><th>学员</th><th>提交状态</th><th>比对答案版本</th><th class="num">一致项</th><th class="num">可比项</th><th>分项差异</th></tr></thead>
                <tbody>
                  <tr v-for="row in group.rows" :key="row.learnerId">
                    <td><b>{{ row.displayName }}</b></td>
                    <td><span :class="row.state === 'SUBMITTED' ? 'chip chip-ok' : 'chip chip-wait'">{{ row.state === 'SUBMITTED' ? '已提交' : '未提交' }}</span></td>
                    <td>{{ row.answerVersion != null ? `v${row.answerVersion}` : '—' }}</td>
                    <td class="num">{{ row.correct ?? '—' }}</td>
                    <td class="num">{{ row.comparable ?? '—' }}</td>
                    <td>
                      <details v-if="row.differences?.length">
                        <summary>查看 {{ row.differences.length }} 项</summary>
                        <section v-for="item in row.differences" :key="item.feedbackId ?? item.itemKey" class="mt-sm">
                          <b>{{ teachingQuestionTitle(item.dimension, item.itemKey) }}</b>
                          <p>{{ teachingFeedbackStatus(item) }}</p>
                          <p>作答：{{ teachingFeedbackActualText(item, labelOptions) }}</p>
                          <p>标准：{{ teachingAnswerText(item.expected, item.dimension, labelOptions) }}</p>
                          <p>{{ item.difference }}<span v-if="item.guideRef"> · {{ guideReferenceText(item.guideRef) }}</span></p>
                          <label v-if="item.feedbackId" class="note">
                            <input v-model="noteSources" type="checkbox" :value="item.feedbackId" :disabled="busy || closed" />
                            关联到教学笔记
                          </label>
                        </section>
                      </details>
                      <span v-else>{{ row.comparable ? '各项一致' : row.configured === 0 ? '未配置' : '—' }}</span>
                      <p v-if="row.historicalScore" class="note">原版留存 {{ row.historicalScore.correct }} / {{ row.historicalScore.comparable }}</p>
                    </td>
                  </tr>
                </tbody>
              </table>
            </div>
          </div>
          <p class="note mt">{{ summary.note }}</p>
        </template>
      </section>

      <section class="card">
        <div class="card-head">
          <h2>标准答案配置</h2>
          <span class="spacer"></span>
          <span v-if="answerKey" class="pill pill-ok">v{{ answerKey.versionNo }} · {{ answerKey.state === 'PUBLISHED' ? '已发布' : '草稿' }}</span>
          <span v-else class="pill pill-demo">尚未发布</span>
        </div>

        <div v-if="answerKey" class="mb-sm">
          <div class="table-wrap">
            <table class="tbl answer-table">
              <thead><tr><th>题号 / 对象</th><th>考查题型</th><th>标准答案</th><th>指南依据</th><th>状态</th></tr></thead>
              <tbody>
                <tr v-for="(item, index) in answerKey.items" :key="item.id">
                  <td>{{ item.dimension === 'ELEMENT_LABEL' ? `片段 ${item.itemKey}` : `${item.dimension.startsWith('RELATION') ? '关系题' : '题目'} #${index + 1}` }}</td>
                  <td>{{ teachingDimension(item.dimension) }}</td>
                  <td>{{ teachingAnswerText(item.expectedValue, item.dimension, labelOptions) }}</td>
                  <td>{{ guideReferenceText(item.guideSection) }}</td>
                  <td>{{ !item.enabled ? '已停用' : item.answerStatus === 'UNANSWERABLE' ? '不可作答，未计分' : '参与比对' }}</td>
                </tr>
              </tbody>
            </table>
          </div>
          <details class="answer-technical"><summary>高级详情：已发布题目原始数据</summary><pre>{{ JSON.stringify(answerKey.items, null, 2) }}</pre></details>
        </div>

        <details class="mt" @toggle="($event.currentTarget as HTMLDetailsElement).open && loadAnswerHistory()">
          <summary>答案版本历史</summary>
          <p v-if="answerHistoryError" class="alert alert-error" role="alert">{{ answerHistoryError }}</p>
          <div v-for="version in answerHistory" :key="version.id" class="row mt-sm">
            <button type="button" class="btn btn-ghost sm" @click="chosenAnswer = chosenAnswer?.id === version.id ? null : version">
              v{{ version.versionNo }} · {{ version.state === 'PUBLISHED' ? '已发布' : version.state === 'DRAFT' ? '草稿' : '已停用' }}
            </button>
            <button v-if="chosenAnswer?.id === version.id && version.state === 'DRAFT' && !closed" type="button"
                    class="btn btn-ghost sm" :disabled="busy" @click="publishDraftAnswer(version)">发布此草稿</button>
          </div>
          <div v-if="answerTotal > 20" class="row mt-sm">
            <button type="button" class="btn btn-ghost sm" :disabled="answerPage <= 1" @click="loadAnswerHistory(answerPage - 1)">上一页</button>
            <span class="note">第 {{ answerPage }} 页</span>
            <button type="button" class="btn btn-ghost sm" :disabled="answerPage * 20 >= answerTotal" @click="loadAnswerHistory(answerPage + 1)">下一页</button>
          </div>
          <ul v-if="chosenAnswer">
            <li v-for="item in chosenAnswer.items" :key="item.id">
              {{ teachingQuestionTitle(item.dimension, item.itemKey) }} · {{ teachingAnswerText(item.expectedValue, item.dimension, labelOptions) }}
              <span v-if="item.guideSection" class="note"> · {{ guideReferenceText(item.guideSection) }}</span>
            </li>
          </ul>
        </details>

        <div v-if="!closed" class="mt">
          <h4>按片段配置要素标准标签（生成新版本）</h4>
          <div v-for="segment in activity.segments" :key="segment.key" class="adj-line">
            <b>{{ segment.key }}</b>
            <span class="small" style="flex: 1">{{ segment.quote }}</span>
            <select v-model="expected[segment.key]" class="btn-mini" :aria-label="`${segment.key} 标准要素类型`" :disabled="busy">
              <option value="">不参与评分</option>
              <option v-for="label in labelOptions" :key="label.code" :value="label.code">{{ teachingLabelText(label.code, labelOptions) }}</option>
            </select>
          </div>

          <h4 class="mt">平面论证关系题</h4>
          <p class="note">仅引用固定片段（不支持嵌套）；支持、反对、匹配区分方向。</p>
          <div class="relation-question-builder">
            <label class="fld">关系类型<select v-model="relationKind" aria-label="关系题类型" :disabled="busy" @change="changeRelationKind"><option v-for="(name, kind) in teachingRelationNames" :key="kind" :value="kind">{{ kind }} · {{ name }}关系</option></select></label>
            <label v-for="(_, index) in relationArgs" :key="index" class="fld">{{ ['S', 'A', 'M'].includes(relationKind) ? (index === 0 ? '参数 1 · 起点' : '参数 2 · 目标') : `成员 ${index + 1}` }}<select v-model="relationArgs[index]" :aria-label="`关系题参数 ${index + 1}`" :disabled="busy"><option value="">请选择片段</option><option v-for="segment in activity.segments" :key="segment.key" :value="segment.key" :disabled="relationArgs.includes(segment.key) && relationArgs[index] !== segment.key">{{ segment.key }} · {{ segment.quote }}</option></select></label>
            <label class="fld">指南依据<input v-model="guideSection" :disabled="busy" placeholder="§5.1" /></label>
          </div>
          <div class="row">
            <button v-if="['J', 'I'].includes(relationKind)" type="button" class="btn btn-ghost sm" :disabled="busy || relationArgs.length >= activity.segments.length" @click="relationArgs.push('')">增加成员槽位</button>
            <button v-if="relationArgs.length > 2" type="button" class="btn btn-ghost sm" :disabled="busy" @click="relationArgs.pop()">减少成员槽位</button>
            <button type="button" class="btn btn-ghost sm" :disabled="busy" @click="addRelationQuestion">加入题目清单</button>
          </div>
          <div v-if="relationQuestions.length" class="question-list">
            <div v-for="(question, index) in relationQuestions" :key="question.key" class="adj-line"><strong>{{ readableTeachingRelation(question.key) }}</strong><span class="note">指南 {{ question.guideSection }}</span><button type="button" class="btn-mini btn-mini-danger" :aria-label="`移除关系题 ${index + 1}`" :disabled="busy" @click="relationQuestions.splice(index, 1)">移除题目</button></div>
          </div>
          <details v-if="questionCount" class="question-preview mt"><summary>发布前预览 · {{ questionCount }} 道可作答题</summary><p class="note">以下是提交后反馈使用的参考答案；学生提交前不会看到标准值。</p><p v-for="(code, key) in expected" :key="key" v-show="code">片段 {{ key }}：{{ teachingLabelText(code, labelOptions) }} · 指南 {{ sectionForLabel(code)?.title ?? '未登记对应章节' }}</p><p v-for="question in relationQuestions" :key="question.key">{{ readableTeachingRelation(question.key) }} · 指南 {{ question.guideSection }}</p></details>
          <details v-if="relationQuestions.length" class="answer-technical"><summary>高级详情：关系规范键</summary><p v-for="question in relationQuestions" :key="question.key" class="mono">{{ question.key }}</p></details>
          <button type="button" class="btn btn-ghost sm" :disabled="busy" @click="saveAnswerKey(false)">保存答案草稿</button>
          <button type="button" class="btn btn-primary sm" :disabled="busy" @click="saveAnswerKey(true)">
            生成并发布新答案版本
          </button>
          <p class="note mt">
            发布将生成新版本，历史反馈仍绑定原版本。
          </p>
        </div>
      </section>

      <section class="card">
        <div class="card-head"><h2>疑难题与指南校准建议</h2></div>
        <div v-if="!closed" class="row">
          <select v-model="noteKind" class="btn-mini" aria-label="记录类型" :disabled="Boolean(editingNote)">
            <option value="DIFFICULT_ITEM">疑难题</option>
            <option value="CALIBRATION_SUGGESTION">指南校准建议</option>
          </select>
          <input v-model="noteContent" class="fld" style="flex: 1; margin: 0" aria-label="教学笔记内容" placeholder="记录教学中的典型分歧与处理建议" />
          <button type="button" class="btn btn-ghost sm" :disabled="busy || !noteContent" @click="addNote">{{ editingNote ? '保存修订' : '记录' }}</button>
          <button v-if="editingNote" type="button" class="btn btn-ghost sm" :disabled="busy" @click="cancelNoteRevision">取消修订</button>
        </div>
        <p v-if="noteSources.length" class="note">已关联 {{ noteSources.length }} 项教学反馈</p>
        <LoadError :error="notesError" stale :loading="notesLoading" @retry="refreshNotes()" />
        <div v-if="notesLoading" class="note">刷新教学记录…</div>
        <div v-if="notes.length" class="mt">
          <div v-for="note in notes" :key="note.id" class="mt">
            <div class="adj-line">
              <span :class="note.noteKind === 'DIFFICULT_ITEM' ? 'pill pill-demo' : 'pill pill-formal'">
                {{ note.noteKind === 'DIFFICULT_ITEM' ? '疑难题' : '校准建议' }}
              </span>
              <span style="flex: 1">{{ note.content }}<span v-if="note.sourceFeedbackIds?.length" class="note">
                  · 关联反馈 {{ note.sourceFeedbackIds.map(id => noteSourceLabels.get(id) ?? '历史分项反馈').join('、') }}
                </span></span>
              <span class="note">第 {{ note.version }} 版 · {{ activity.teacherName }} · {{ formatDate(note.revisedAt) }}</span>
              <button v-if="!closed" type="button" class="btn btn-ghost sm" :disabled="busy || notesLoading" @click="startNoteRevision(note)">修订</button>
              <button type="button" class="btn btn-ghost sm" :disabled="notesLoading" @click="toggleNoteHistory(note)">
                {{ activeHistory === note.issueId ? '收起修订历史' : '查看修订历史' }}
              </button>
            </div>
            <div v-if="activeHistory === note.issueId" class="mt-sm">
              <div v-for="version in noteHistory" :key="version.id" class="adj-line">
                <span class="note">第 {{ version.version }} 版 · {{ activity.teacherName }} · {{ formatDate(version.revisedAt) }}</span>
                <span>{{ version.content }}</span>
                <span v-if="version.sourceFeedbackIds?.length" class="note">
                  关联反馈 {{ version.sourceFeedbackIds.map(id => noteSourceLabels.get(id) ?? '历史分项反馈').join('、') }}
                </span>
              </div>
            </div>
          </div>
        </div>
        <div v-if="notePage > 1 || noteTotal > notePageSize" class="row mt-sm">
          <button type="button" class="btn btn-ghost sm" :disabled="notesLoading || notePage === 1" @click="refreshNotes(notePage - 1)">上一页</button>
          <span class="note">第 {{ notePage }} 页</span>
          <button type="button" class="btn btn-ghost sm" :disabled="notesLoading || notePage * notePageSize >= noteTotal" @click="refreshNotes(notePage + 1)">下一页</button>
        </div>
      </section>
    </template>

    <!-- 学生视图 -->
    <template v-else>
      <section class="card">
        <div class="card-head">
          <h2>我的试标状态</h2>
          <span class="spacer"></span>
          <span v-if="attempt" :class="attempt.submitted ? 'chip chip-ok' : 'chip chip-half'">
            {{ attempt.submitted ? '已提交' : '草稿进行中' }}
          </span>
        </div>
        <div v-if="!attempt" class="empty">加载中…</div>
        <template v-else>
          <dl v-if="attempt.submitted" class="kv">
            <dt>本次答案版本</dt>
            <dd>{{ attempt.answerVersion != null ? `v${attempt.answerVersion}` : '提交时无绑定答案版本' }}</dd>
            <dt>可比项</dt>
            <dd>{{ attempt.comparable ?? '—' }}</dd>
            <dt>一致项</dt>
            <dd>{{ attempt.correct ?? '—' }}</dd>
          </dl>
          <div class="row mt">
            <router-link class="btn btn-primary sm" :to="`/attempt/${activityId}`">
              {{ attempt.submitted ? '查看我的答案与反馈' : '继续独立试标' }}
            </router-link>
          </div>
        </template>
      </section>
    </template>

    <div class="row">
      <router-link class="btn btn-ghost sm" to="/activities">返回活动列表</router-link>
      <router-link class="btn btn-ghost sm" to="/demo">DEMO 示范学习</router-link>
    </div>
  </div>
</template>

<style scoped src="../styles/teaching.css"></style>
