<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRoute } from 'vue-router'
import { api, errorMessage } from '@/api/client'
import type { ActivityView, AnswerKeyView, AttemptView, RuleSet, SummaryView } from '@/api/types'
import LabelBadge from '@/components/LabelBadge.vue'
import { toastError, toastOk, toastWarn } from '@/stores/toast'
import { formatDate } from '@/utils/task'

const route = useRoute()
const activityId = String(route.params.id)

const activity = ref<ActivityView | null>(null)
const ruleSet = ref<RuleSet | null>(null)
const attempt = ref<AttemptView | null>(null)
const summary = ref<SummaryView | null>(null)
const answerKey = ref<AnswerKeyView | null>(null)
const notes = ref<{ id: string; note_kind: string; content: string; created_at: string }[]>([])
const loading = ref(true)
const busy = ref(false)
const error = ref('')

const expected = ref<Record<string, string>>({})
const relationKeys = ref('')
const guideSection = ref('§5.1')
const noteKind = ref<'DIFFICULT_ITEM' | 'CALIBRATION_SUGGESTION'>('DIFFICULT_ITEM')
const noteContent = ref('')
const addMemberId = ref('')
const candidates = ref<{ id: string; displayName: string; loginName: string; roles: string[] }[]>([])

const isTeacher = computed(() => activity.value?.myRole === 'TEACHER')
const labelCodes = computed(() => (ruleSet.value?.labels ?? []).map((label) => label.code))

async function loadAll() {
  loading.value = true
  error.value = ''
  try {
    activity.value = await api.get<ActivityView>(`/activities/${activityId}`)
    ruleSet.value = await api.get<RuleSet>(`/guides/${activity.value.guideVersionId}`)
    if (isTeacher.value) {
      summary.value = await api.get<SummaryView>(`/activities/${activityId}/summary`)
      notes.value = await api.get(`/activities/${activityId}/notes`)
      if (activity.value.answerKeyId) {
        try {
          answerKey.value = await api.get<AnswerKeyView>(`/activities/${activityId}/answer-keys/current`)
        } catch {
          answerKey.value = null
        }
      } else {
        answerKey.value = null
      }
      candidates.value = await api.get('/directory/users?role=STUDENT')
    } else {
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
  } catch (e) {
    toastError(errorMessage(e))
  } finally {
    busy.value = false
  }
}

async function addMember() {
  if (!addMemberId.value) return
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
    items.push({
      itemKey: segment.key,
      dimension: 'ELEMENT_LABEL',
      expectedValue: { labelCode: code },
      guideSection: '§4.2',
      enabled: true
    })
  }
  for (const line of relationKeys.value.split('\n')) {
    const key = line.trim()
    if (!key) continue
    items.push({
      itemKey: key,
      dimension: 'RELATION_KEY',
      expectedValue: { canonicalKey: key },
      guideSection: guideSection.value || '§5.1',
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

async function addNote() {
  if (!noteContent.value.trim()) return
  busy.value = true
  try {
    await api.post(`/activities/${activityId}/notes`, {
      kind: noteKind.value,
      content: noteContent.value.trim(),
      sourceFeedbackIds: []
    })
    noteContent.value = ''
    notes.value = await api.get(`/activities/${activityId}/notes`)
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
  <div v-if="loading" class="empty">加载中…</div>
  <div v-else-if="error" class="alert alert-error">{{ error }}</div>
  <template v-else-if="activity">
    <div class="page-head">
      <h1>{{ activity.name }}</h1>
      <p>
        {{ activity.documentTitle }} · {{ activity.documentType }} ·
        {{ activity.answerPublished ? `标准答案 v${activity.answerVersion}` : '尚未配置标准答案' }}
      </p>
    </div>

    <div class="row" style="margin-bottom: 14px">
      <span class="pill pill-role">成员 {{ activity.memberCount }}</span>
      <span class="pill pill-ok">已提交 {{ activity.submittedCount }}</span>
      <span class="spacer"></span>
      <router-link v-if="!isTeacher" class="btn btn-primary sm" :to="`/attempt/${activityId}`">
        进入独立试标
      </router-link>
      <button class="btn btn-ghost sm" @click="loadAll">刷新</button>
    </div>

    <div class="grid-2">
      <div class="card">
        <div class="card-head"><h2>片段计划</h2></div>
        <div class="card-body">
          <div class="seg-list">
            <div v-for="segment in activity.segments" :key="segment.key" class="seg-item">
              <div class="si-head">
                <b>{{ segment.key }}</b>
                <span class="len">{{ segment.startCp }}–{{ segment.endCp }}</span>
              </div>
              <p>{{ segment.quote }}</p>
            </div>
          </div>
        </div>
      </div>

      <div class="card">
        <div class="card-head"><h2>成员</h2></div>
        <div class="card-body">
          <table class="tbl">
            <thead><tr><th>学生</th><th>资格</th><th>状态</th><th v-if="isTeacher"></th></tr></thead>
            <tbody>
              <tr v-for="member in activity.members" :key="member.userId">
                <td>{{ member.displayName }}</td>
                <td>{{ member.eligibility === 'STUDENT' ? '学生' : '培训标注员' }}</td>
                <td>{{ member.active ? '有效' : '已移除' }}</td>
                <td v-if="isTeacher">
                  <button v-if="member.active" class="btn-mini" :disabled="busy" @click="removeMember(member.userId)">移除</button>
                </td>
              </tr>
            </tbody>
          </table>

          <div v-if="isTeacher" class="row mt">
            <select v-model="addMemberId" class="btn-mini" style="min-width: 180px">
              <option value="">选择学生账号…</option>
              <option v-for="user in candidates" :key="user.id" :value="user.id">
                {{ user.displayName }}（{{ user.loginName }}）
              </option>
            </select>
            <button class="btn btn-ghost sm" :disabled="busy || !addMemberId" @click="addMember">加入活动</button>
          </div>
          <p class="note mt">只接纳学生身份；移除成员只停止后续访问，历史试标记录保留。</p>
        </div>
      </div>
    </div>

    <!-- 教师视图 -->
    <template v-if="isTeacher">
      <div class="card">
        <div class="card-head"><h2>教学汇总</h2></div>
        <div class="card-body">
          <div v-if="!summary" class="empty">加载中…</div>
          <template v-else>
            <table class="tbl">
              <thead><tr><th>学生</th><th>状态</th><th>正确项</th><th>可比项</th></tr></thead>
              <tbody>
                <tr v-for="row in summary.rows" :key="row.learnerId">
                  <td>{{ row.displayName }}</td>
                  <td>
                    <span :class="row.state === 'SUBMITTED' ? 'chip chip-ok' : 'chip chip-wait'">
                      {{ row.state === 'SUBMITTED' ? '已提交' : '未提交' }}
                    </span>
                  </td>
                  <td>{{ row.correct ?? '—' }}</td>
                  <td>{{ row.comparable ?? '—' }}</td>
                </tr>
              </tbody>
            </table>
            <p class="note mt">{{ summary.note }}</p>
            <button class="btn btn-ghost sm" :disabled="busy" @click="refreshSummary">刷新汇总</button>
          </template>
        </div>
      </div>

      <div class="card">
        <div class="card-head">
          <h2>标准答案</h2>
          <span class="spacer"></span>
          <span v-if="answerKey" class="pill pill-ok">v{{ answerKey.versionNo }} · {{ answerKey.state }}</span>
        </div>
        <div class="card-body">
          <div v-if="answerKey">
            <table class="tbl">
              <thead><tr><th>题目</th><th>维度</th><th>期望值</th><th>指南</th><th>启用</th></tr></thead>
              <tbody>
                <tr v-for="item in answerKey.items" :key="item.id">
                  <td class="mono small">{{ item.itemKey }}</td>
                  <td>{{ item.dimension }}</td>
                  <td class="mono small">{{ item.expectedValue }}</td>
                  <td>{{ item.guideSection }}</td>
                  <td>{{ item.enabled ? '是' : '否' }}</td>
                </tr>
              </tbody>
            </table>
            <p class="note mt">标准答案只供服务端比较，学生提交前不会收到任何期望值。</p>
          </div>

          <div class="mt">
            <h4>按片段设置标准标签</h4>
            <div v-for="segment in activity.segments" :key="segment.key" class="adj-line">
              <b>{{ segment.key }}</b>
              <span class="small" style="flex: 1">{{ segment.quote.slice(0, 30) }}…</span>
              <select v-model="expected[segment.key]" class="btn-mini">
                <option value="">不参与评分</option>
                <option v-for="code in labelCodes" :key="code" :value="code">{{ code }}</option>
              </select>
            </div>

            <label class="fld mt">
              额外关系题（每行一个规范键，例如 S(P:S1,P:S2)）
              <textarea v-model="relationKeys" rows="3" placeholder="S(P:S1,P:S2)"></textarea>
            </label>
            <label class="fld">
              指南依据
              <input v-model="guideSection" placeholder="§5.1.1" />
            </label>
            <button class="btn btn-primary sm" :disabled="busy" @click="publishAnswerKey">
              生成并发布新答案版本
            </button>
            <p class="note mt">
              已用于比较的答案版本不可原地修改；修改需生成新版本，历史反馈继续绑定原版本。
            </p>
          </div>
        </div>
      </div>

      <div class="card">
        <div class="card-head"><h2>疑难题与校准建议</h2></div>
        <div class="card-body">
          <div class="row">
            <select v-model="noteKind" class="btn-mini">
              <option value="DIFFICULT_ITEM">疑难题</option>
              <option value="CALIBRATION_SUGGESTION">指南校准建议</option>
            </select>
            <input v-model="noteContent" class="fld" style="flex: 1; margin: 0" placeholder="记录实际分歧与处理建议" />
            <button class="btn btn-ghost sm" :disabled="busy || !noteContent" @click="addNote">记录</button>
          </div>
          <div v-if="notes.length" class="mt">
            <div v-for="note in notes" :key="note.id" class="adj-line">
              <span class="pill pill-off">{{ note.note_kind === 'DIFFICULT_ITEM' ? '疑难题' : '校准建议' }}</span>
              <span style="flex: 1">{{ note.content }}</span>
              <span class="note">{{ formatDate(note.created_at) }}</span>
            </div>
          </div>
          <p class="note mt">记录只作为建议，不会直接修改正式任务引用的指南版本。</p>
        </div>
      </div>
    </template>

    <!-- 学生视图 -->
    <template v-else>
      <div class="card">
        <div class="card-head"><h2>我的试标状态</h2></div>
        <div class="card-body">
          <div v-if="!attempt" class="empty">加载中…</div>
          <template v-else>
            <dl class="kv">
              <dt>状态</dt>
              <dd>{{ attempt.submitted ? '已提交' : '草稿' }}</dd>
              <dt>提交时间</dt>
              <dd>{{ attempt.submitted ? '已保存快照' : '尚未提交' }}</dd>
              <dt>可比项</dt>
              <dd>{{ attempt.comparable ?? '—' }}</dd>
              <dt>正确项</dt>
              <dd>{{ attempt.correct ?? '—' }}</dd>
            </dl>
            <div class="row mt">
              <router-link class="btn btn-primary sm" :to="`/attempt/${activityId}`">
                {{ attempt.submitted ? '查看我的答案与反馈' : '继续独立试标' }}
              </router-link>
            </div>
            <p class="note mt">
              提交前系统不会返回标准答案。未配置题目时只显示提交状态，不生成虚构分数。
            </p>
          </template>
        </div>
      </div>
    </template>

    <div class="row">
      <router-link class="btn btn-ghost sm" to="/activities">返回活动列表</router-link>
      <router-link class="btn btn-ghost sm" to="/demo">DEMO 示范学习</router-link>
    </div>
  </template>
</template>
