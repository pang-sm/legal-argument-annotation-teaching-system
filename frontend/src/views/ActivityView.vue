<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { api, errorMessage } from '@/api/client'
import type { ActivityView, AnswerKeyView, AttemptView, RuleSet, SummaryView } from '@/api/types'
import PageHeader from '@/components/PageHeader.vue'
import LoadError from '@/components/LoadError.vue'
import { toastError, toastOk, toastWarn } from '@/stores/toast'
import { canonicalTeachingRelation, readableTeachingRelation, teachingAnswerText, teachingDimension, teachingFeedbackStatus, teachingGuideSection, teachingLabelText, teachingQuestionTitle, teachingRelationNames, type TeachingRelationKind } from '@/utils/teachingPresentation'
import { formatDate } from '@/utils/task'
import { documentTypeLabel } from '@/utils/presentation'
import { groupLabelsByGuide } from '@/utils/labelGuide'

const route = useRoute()
const activityId = String(route.params.id)

const activity = ref<ActivityView | null>(null)
const ruleSet = ref<RuleSet | null>(null)
const attempt = ref<AttemptView | null>(null)
const summary = ref<SummaryView | null>(null)
const answerKey = ref<AnswerKeyView | null>(null)
const notes = ref<{ id: string; note_kind: string; content: string; created_at: string; sourceFeedbackIds?: string[] }[]>([])
const loading = ref(true)
const busy = ref(false)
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
const noteSourceLabels = computed(() => new Map(
  [...(summary.value?.rows ?? []), ...(summary.value?.formerRows ?? [])].flatMap(row =>
    row.differences.flatMap(item => item.feedbackId
      ? [[item.feedbackId, row.displayName + ' · ' + teachingQuestionTitle(item.dimension, item.itemKey)] as const]
      : [])
  )
))
const addMemberId = ref('')
const candidates = ref<{ id: string; displayName: string; loginName: string; roles: string[] }[]>([])

const isTeacher = computed(() => activity.value?.myRole === 'TEACHER')
const labelOptions = computed(() =>
  groupLabelsByGuide(ruleSet.value?.labels ?? []).flatMap((group) => group.labels)
)
const filteredCandidates = computed(() => candidates.value.filter(user => `${user.displayName} ${user.loginName}`.toLocaleLowerCase().includes(memberSearch.value.trim().toLocaleLowerCase()) && !activity.value?.members.some(member => member.userId === user.id && member.active)))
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

async function loadAll() {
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
      notes.value = await api.get(`/activities/${activityId}/notes`)
      if (activity.value.answerKeyId) {
        answerKey.value = await api.get<AnswerKeyView>(`/activities/${activityId}/answer-keys/current`)
      } else {
        answerKey.value = null
      }
      candidates.value = await api.get('/directory/users?role=STUDENT')
    } else {
      expected.value = {}
      relationQuestions.value = []
      attempt.value = await api.get<AttemptView>(`/activities/${activityId}/attempts/me`)
    }
  } catch (e) {
    error.value = errorMessage(e)
    toastError(error.value)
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

async function addMember() {
  if (busy.value || !isTeacher.value || !selectedCandidateValid.value) return
  busy.value = true
  try {
    await api.patch(`/activities/${activityId}/members`, { add: [addMemberId.value], remove: [] })
    addMemberId.value = ''
    await loadAll()
    toastOk('成员已加入')
  } catch (e) {
    toastError(errorMessage(e))
  } finally {
    busy.value = false
  }
}

async function removeMember(userId: string) {
  busy.value = true
  try {
    await api.patch(`/activities/${activityId}/members`, { add: [], remove: [userId] })
    await loadAll()
    toastOk('成员已移除，历史记录保留')
  } catch (e) {
    toastError(errorMessage(e))
  } finally {
    busy.value = false
  }
}

async function publishAnswerKey() {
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
    const key = await api.post<AnswerKeyView>(`/activities/${activityId}/answer-keys`, { items })
    await api.post(`/activities/${activityId}/answer-keys/${key.id}/publish`, {})
    toastOk(`标准答案版本 v${key.versionNo} 已发布`)
    await loadAll()
  } catch (e) {
    toastError(errorMessage(e))
  } finally {
    busy.value = false
  }
}

async function refreshNotes() {
  notesLoading.value = true
  try {
    notes.value = await api.get(`/activities/${activityId}/notes`)
    notesError.value = ''
  } catch (e) {
    notesError.value = errorMessage(e)
    toastError(notesError.value)
  } finally {
    notesLoading.value = false
  }
}

function noteOperationKey() {
  const signature = JSON.stringify([noteKind.value, noteContent.value.trim(), [...noteSources.value].sort()])
  if (pendingNote?.signature !== signature) pendingNote = { signature, key: crypto.randomUUID() }
  return pendingNote.key
}

async function addNote() {
  if (!noteContent.value.trim()) return
  busy.value = true
  try {
    await api.post(`/activities/${activityId}/notes`, {
      kind: noteKind.value,
      content: noteContent.value.trim(),
      sourceFeedbackIds: [...noteSources.value].sort()
    }, { idempotencyKey: noteOperationKey() })
    pendingNote = undefined
    noteContent.value = ''
    noteSources.value = []
    await refreshNotes()
    toastOk('已记录')
  } catch (e) {
    toastError(errorMessage(e))
  } finally {
    busy.value = false
  }
}

onMounted(loadAll)
</script>

<template>
  <div v-if="loading" class="empty">加载活动详情…</div>
  <LoadError v-else-if="error" :error="error" @retry="loadAll" />
  <div v-else-if="activity" class="teaching-view activity-view">
    <PageHeader
      :title="activity.name || '教学活动'"
      :subtitle="`${activity.documentTitle || ''} · ${documentTypeLabel(activity.documentType)} · ${activity.answerPublished ? `当前标准答案 v${activity.answerVersion}` : '尚未配置标准答案'}`"
      :breadcrumbs="[{ label: '首页', to: '/' }, { label: '教学活动', to: '/activities' }, { label: activity.name || '活动详情' }]"
    >
      <template #actions>
        <span class="pill pill-role">当前成员 {{ activity.memberCount }}</span>
        <span class="pill pill-ok">累计已提交 {{ activity.submittedCount }}</span>
        <router-link v-if="!isTeacher" class="btn btn-primary sm" :to="`/attempt/${activityId}`">
          {{ attempt?.submitted ? '查看我的答案与反馈' : '进入独立试标' }}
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

      <section class="card">
        <div class="card-head">
          <h2>活动成员</h2>
          <span class="spacer"></span>
          <span class="note">当前 {{ activity.memberCount }} 人 · 成员资格记录 {{ activity.members.length }} 条</span>
        </div>
        <div class="table-wrap">
          <table class="tbl">
            <thead><tr><th>学生</th><th>资格</th><th>状态</th><th v-if="isTeacher">操作</th></tr></thead>
            <tbody>
              <tr v-for="(member, index) in activity.members" :key="`${member.userId}-${index}`">
                <td><b>{{ member.displayName }}</b></td>
                <td>{{ member.eligibility === 'STUDENT' ? '学生' : '培训标注员' }}</td>
                <td>
                  <span :class="member.active ? 'chip chip-ok' : 'chip chip-wait'">
                    {{ member.active ? '有效' : '已移除' }}
                  </span>
                </td>
                <td v-if="isTeacher">
                  <button v-if="member.active" type="button" class="btn-mini btn-mini-danger" :disabled="busy" @click="removeMember(member.userId)">移除</button>
                </td>
              </tr>
            </tbody>
          </table>
        </div>

        <div v-if="isTeacher" class="member-add mt">
          <label class="fld">搜索可加入学生<input v-model="memberSearch" aria-label="搜索可加入学生姓名或账号" placeholder="输入姓名或账号" /></label>
          <div class="row">
          <select v-model="addMemberId" class="btn-mini" style="min-width: 190px" aria-label="选择学生账号">
            <option value="">选择学生账号…</option>
            <option v-for="user in filteredCandidates" :key="user.id" :value="user.id">
              {{ user.displayName }}（{{ user.loginName }}）
            </option>
          </select>
          <button type="button" class="btn btn-ghost sm" :disabled="busy || !selectedCandidateValid" @click="addMember">加入活动</button>
          </div>
        </div>
        <p class="note mt">移除成员只停止后续访问，历史试标记录永久保留。</p>
      </section>
    </div>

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
          <div v-for="group in [{ title: '当前成员', rows: summary.rows }, { title: '已移除成员的历史提交', rows: summary.formerRows ?? [] }]" :key="group.title">
            <div v-if="group.rows.length" class="table-wrap">
              <table class="tbl">
                <caption>{{ group.title }}</caption>
                <thead><tr><th>学生</th><th>提交状态</th><th>比对答案版本</th><th class="num">一致项</th><th class="num">可比项</th><th>分项差异</th></tr></thead>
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
                          <p>作答：{{ teachingAnswerText(item.actual, item.dimension, labelOptions) }}</p>
                          <p>标准：{{ teachingAnswerText(item.expected, item.dimension, labelOptions) }}</p>
                          <p>{{ item.difference }}<span v-if="item.guideRef"> · {{ guideReferenceText(item.guideRef) }}</span></p>
                          <label v-if="item.feedbackId" class="note">
                            <input v-model="noteSources" type="checkbox" :value="item.feedbackId" :disabled="busy" />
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
          <p class="note mt-sm">标准答案仅在服务端用于比对，学生在提交试标前不会收到任何期望值。</p>
        </div>

        <div class="mt">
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
          <p class="note">与学生作答能力一致：仅引用固定片段，不配置嵌套关系。支持、反对、匹配保留参数方向；组合、同一不区分顺序。</p>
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
          <button type="button" class="btn btn-primary sm" :disabled="busy" @click="publishAnswerKey">
            生成并发布新答案版本
          </button>
          <p class="note mt">
            已用于比较的答案版本不可原地修改；修改将生成新版本，历史反馈继续绑定原版本。
          </p>
        </div>
      </section>

      <section class="card">
        <div class="card-head"><h2>疑难题与指南校准建议</h2></div>
        <div class="row">
          <select v-model="noteKind" class="btn-mini" aria-label="记录类型">
            <option value="DIFFICULT_ITEM">疑难题</option>
            <option value="CALIBRATION_SUGGESTION">指南校准建议</option>
          </select>
          <input v-model="noteContent" class="fld" style="flex: 1; margin: 0" aria-label="教学笔记内容" placeholder="记录教学中的典型分歧与处理建议" />
          <button type="button" class="btn btn-ghost sm" :disabled="busy || !noteContent" @click="addNote">记录</button>
        </div>
        <p v-if="noteSources.length" class="note">已关联 {{ noteSources.length }} 项教学反馈</p>
        <LoadError :error="notesError" stale :loading="notesLoading" @retry="refreshNotes" />
        <div v-if="notesLoading" class="note">刷新教学记录…</div>
        <div v-if="notes.length" class="mt">
          <div v-for="note in notes" :key="note.id" class="adj-line">
            <span :class="note.note_kind === 'DIFFICULT_ITEM' ? 'pill pill-demo' : 'pill pill-formal'">
              {{ note.note_kind === 'DIFFICULT_ITEM' ? '疑难题' : '校准建议' }}
            </span>
            <span style="flex: 1">{{ note.content }}<span v-if="note.sourceFeedbackIds?.length" class="note">
                · 关联反馈 {{ note.sourceFeedbackIds.map(id => noteSourceLabels.get(id) ?? id).join('、') }}
              </span></span>
            <span class="note">{{ formatDate(note.created_at) }}</span>
          </div>
        </div>
        <p class="note mt">教学笔记仅作为校准参考建议，不会直接修改正式任务引用的指南版本。</p>
      </section>
    </template>

    <!-- 学生视图 -->
    <template v-else>
      <section class="card">
        <div class="card-head">
          <h2>我的试标状态</h2>
          <span class="spacer"></span>
          <span v-if="attempt" :class="attempt.submitted ? 'pill pill-ok' : 'pill pill-demo'">
            {{ attempt.submitted ? '已提交' : '草稿进行中' }}
          </span>
        </div>
        <div v-if="!attempt" class="empty">加载中…</div>
        <template v-else>
          <dl class="kv">
            <dt>当前状态</dt>
            <dd>{{ attempt.submitted ? '已提交（快照已保存）' : '草稿未提交' }}</dd>
            <template v-if="attempt.submitted">
              <dt>本次答案版本</dt>
              <dd>{{ attempt.answerVersion != null ? `v${attempt.answerVersion}` : '提交时无绑定答案版本' }}</dd>
            </template>
            <dt>可比项</dt>
            <dd>{{ attempt.submitted ? attempt.comparable ?? '—' : '—' }}</dd>
            <dt>一致项</dt>
            <dd>{{ attempt.submitted ? attempt.correct ?? '—' : '—' }}</dd>
          </dl>
          <div class="row mt">
            <router-link class="btn btn-primary sm" :to="`/attempt/${activityId}`">
              {{ attempt.submitted ? '查看我的答案与反馈' : '继续独立试标' }}
            </router-link>
          </div>
          <p class="note mt">
            提交前系统不会返回标准答案。未配置题目时仅显示提交状态，不生成虚构分数。
          </p>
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
