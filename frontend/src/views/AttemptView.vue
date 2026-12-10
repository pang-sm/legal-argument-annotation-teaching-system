<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRoute } from 'vue-router'
import { api, errorMessage } from '@/api/client'
import type { ActivityView, AttemptView, FeedbackView, RuleSet } from '@/api/types'
import LabelBadge from '@/components/LabelBadge.vue'
import PageHeader from '@/components/PageHeader.vue'
import LoadError from '@/components/LoadError.vue'
import { toastError, toastOk, toastWarn } from '@/stores/toast'
import { cpLength } from '@/utils/codepoints'
import { useUnsavedChanges } from '@/composables/useUnsavedChanges'

const route = useRoute()
const activityId = String(route.params.id)

const activity = ref<ActivityView | null>(null)
const ruleSet = ref<RuleSet | null>(null)
const attempt = ref<AttemptView | null>(null)
const feedback = ref<FeedbackView[]>([])
const labels = ref<Record<string, string>>({})
const relationKind = ref<'S' | 'A' | 'J' | 'M' | 'I'>('S')
const relationMembers = ref<string[]>([])
const relations = ref<{ id: string; kind: string; args: { segmentKey?: string | null; relationId?: string | null }[] }[]>([])
const roots = ref<string[]>([])
const dirty = ref(false)
const busy = ref(false)
const loading = ref(true)
const error = ref('')
const pendingSubmit = ref<{ revision: number; operationId: string } | null>(null)
const submitUncertain = ref(false)
const submitError = ref('')

useUnsavedChanges(computed(() => dirty.value || (!attempt.value?.submitted && relationMembers.value.length > 0) || submitUncertain.value))

const submitted = computed(() => attempt.value?.submitted ?? false)
const score = computed(() => {
  if (attempt.value?.comparable == null) return null
  return `${attempt.value.correct ?? 0} / ${attempt.value.comparable}`
})
const labelCodes = computed(() => (ruleSet.value?.labels ?? []).map((label) => label.code))
const labeledCount = computed(() => Object.values(labels.value).filter(Boolean).length)

async function loadAll() {
  loading.value = true
  error.value = ''
  try {
    activity.value = await api.get<ActivityView>(`/activities/${activityId}`)
    ruleSet.value = await api.get<RuleSet>(`/guides/${activity.value.guideVersionId}`)
    attempt.value = await api.get<AttemptView>(`/activities/${activityId}/attempts/me`)
    labels.value = {}
    for (const element of attempt.value.elements) {
      if (element.segmentKey && element.labelCode) labels.value[element.segmentKey] = element.labelCode
    }
    relations.value = attempt.value.relationNodes.map((relation) => ({
      id: relation.id,
      kind: relation.kind,
      args: relation.args.map((arg) => ({ ...arg }))
    }))
    roots.value = [...attempt.value.roots]
    if (attempt.value.submitted && attempt.value.snapshotId) {
      feedback.value = await api.get<FeedbackView[]>(`/training-snapshots/${attempt.value.snapshotId}/feedback`)
    }
    dirty.value = false
    pendingSubmit.value = null
    submitUncertain.value = false
    submitError.value = ''
  } catch (e) {
    error.value = errorMessage(e)
    toastError(error.value)
  } finally {
    loading.value = false
  }
}

function setLabel(segmentKey: string, code: string) {
  if (submitted.value || busy.value || submitUncertain.value) return
  if (!code) {
    delete labels.value[segmentKey]
  } else {
    labels.value[segmentKey] = code
  }
  dirty.value = true
}

function toggleMember(segmentKey: string) {
  if (submitted.value || busy.value || submitUncertain.value) return
  const index = relationMembers.value.indexOf(segmentKey)
  if (index >= 0) {
    relationMembers.value.splice(index, 1)
  } else {
    relationMembers.value.push(segmentKey)
  }
}

function addRelation() {
  if (submitted.value || busy.value || submitUncertain.value) return
  if (['S', 'A', 'M'].includes(relationKind.value) && relationMembers.value.length !== 2) {
    toastWarn(`${relationKind.value} 关系恰好需要两个参数`)
    return
  }
  const required = 2
  if (relationMembers.value.length < required) {
    toastWarn(`该关系至少需要 ${required} 个成员`)
    return
  }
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
  if (submitted.value || busy.value || submitUncertain.value) return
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

async function save() {
  if (!attempt.value || submitted.value || busy.value || submitUncertain.value) return
  const sentPayload = JSON.stringify(payload())
  busy.value = true
  try {
    const revision = Number(attempt.value.revision)
    const saved = await api.put<AttemptView>(
      `/activities/${activityId}/attempts/me`,
      { payload: JSON.parse(sentPayload), expectedRevision: revision },
      revision
    )
    attempt.value = saved
    dirty.value = JSON.stringify(payload()) !== sentPayload
    pendingSubmit.value = null
    submitError.value = ''
    toastOk(`试标草稿已保存（修订号 ${saved.revision}）`)
  } catch (e) {
    toastError(errorMessage(e))
  } finally {
    busy.value = false
  }
}

async function submit() {
  if (!attempt.value || submitted.value || busy.value) return
  if (dirty.value) {
    toastWarn('请先保存草稿')
    return
  }
  if (!window.confirm('确认提交本次独立试标？提交后将生成快照并显示反馈；取消会保留当前草稿。')) return
  pendingSubmit.value ??= { revision: Number(attempt.value.revision), operationId: crypto.randomUUID() }
  const previouslyUncertain = submitUncertain.value
  busy.value = true
  submitError.value = ''
  try {
    await api.post(`/activities/${activityId}/attempts/submit`, { ...pendingSubmit.value })
    toastOk('试标已提交')
    await loadAll()
  } catch (e) {
    submitError.value = errorMessage(e)
    toastError(submitError.value)
    const status = (e as { status?: number } | null)?.status
    const rejected = Boolean(status && status >= 400 && status < 500 && status !== 408 && status !== 429)
    // 本次请求被明确拒绝，也不能证明更早失联的请求没有提交。
    submitUncertain.value = previouslyUncertain || !rejected
    try {
      const current = await api.get<AttemptView>(`/activities/${activityId}/attempts/me`)
      if (current.submitted) {
        submitUncertain.value = false
        attempt.value = current
        pendingSubmit.value = null
        if (current.snapshotId) {
          try {
            feedback.value = await api.get<FeedbackView[]>(`/training-snapshots/${current.snapshotId}/feedback`)
          } catch (feedbackError) {
            error.value = errorMessage(feedbackError)
          }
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

onMounted(loadAll)
</script>

<template>
  <div v-if="loading" class="empty">加载独立试标…</div>
  <LoadError v-else-if="error" :error="error" @retry="loadAll" />
  <template v-else-if="activity && attempt">
    <PageHeader
      :title="`独立试标 · ${activity.name}`"
      subtitle="提交前系统不会返回标准答案。试标记录按「活动 × 账号」独立保存，与正式标注任务完全隔离。"
      :breadcrumbs="[
        { label: '首页', to: '/' },
        { label: '教学活动', to: '/activities' },
        { label: activity.name, to: `/activities/${activityId}` },
        { label: '独立试标' }
      ]"
    >
      <template #actions>
        <span v-if="submitted" class="pill pill-ok">已提交</span>
        <span v-else-if="dirty" class="pill pill-demo">有未保存修改</span>
        <span v-else class="pill pill-off">草稿修订 {{ attempt.revision }}</span>
        <button v-if="!submitted" type="button" class="btn btn-ghost sm" :disabled="busy || submitUncertain" @click="save">保存草稿</button>
        <button v-if="!submitted" type="button" class="btn btn-primary sm" :disabled="busy" @click="submit">确认提交</button>
      </template>
    </PageHeader>

    <div v-if="submitError && !submitUncertain && !submitted" class="alert alert-error" role="alert">
      提交未完成：{{ submitError }}。请修正后保存，或再次确认提交。
    </div>
    <div v-if="submitUncertain" class="alert alert-warn" role="alert">
      提交结果待确认：服务端可能已完成本次提交。暂时锁定编辑与保存；请点击「确认提交」使用原操作键重试，不会创建另一份提交。
    </div>

    <div v-if="submitted" class="alert alert-ok">
      已提交。评价仅覆盖该活动实际配置的可比项目：<b>{{ score ?? '无可比较项目' }}</b>。未配置题目不计入分母，也不生成百分制总分。
    </div>

    <section class="card">
      <div class="card-head">
        <h2>原文与固定片段</h2>
        <span class="spacer"></span>
        <span class="note">已标注 {{ labeledCount }} / {{ activity.segments.length }} 段</span>
      </div>
      <div class="text-frame">
        <span
          v-for="segment in activity.segments"
          :key="segment.key"
          class="tseg"
          :class="{ on: relationMembers.includes(segment.key) }"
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
            <LabelBadge :code="labels[segment.key]" />
            <span class="len">{{ cpLength(segment.quote) }} 码点</span>
          </div>
          <p>{{ segment.quote }}</p>
          <select
            class="btn-mini mt-sm"
            :aria-label="`${segment.key} 要素类型`"
            :value="labels[segment.key] ?? ''"
            :disabled="submitted || busy || submitUncertain"
            @change="setLabel(segment.key, ($event.target as HTMLSelectElement).value)"
          >
            <option value="">未标注</option>
            <option v-for="code in labelCodes" :key="code" :value="code">{{ code }}</option>
          </select>
        </div>
      </section>

      <section class="card">
        <div class="card-head">
          <h2>关系标注（可选）</h2>
          <span class="spacer"></span>
          <span class="note">当前支持平面片段关系</span>
        </div>
        <div v-if="!submitted" class="builder">
          <div class="kind-row">
            <button
              v-for="kind in (['S', 'A', 'J', 'M', 'I'] as const)"
              :key="kind"
              type="button"
              class="kind-btn"
              :class="[`kind-${kind}`, { on: relationKind === kind }]"
              :disabled="busy || submitUncertain"
              @click="relationKind = kind"
            >
              <b>{{ kind }}</b>
              <em>{{ { S: '支持', A: '反对', J: '组合', M: '匹配', I: '同一' }[kind] }}</em>
            </button>
          </div>
          <div class="row tight">
            <button
              v-for="segment in activity.segments"
              :key="segment.key"
              type="button"
              class="btn-mini"
              :class="{ on: relationMembers.includes(segment.key) }"
              :disabled="busy || submitUncertain"
              @click="toggleMember(segment.key)"
            >
              {{ segment.key }}
            </button>
          </div>
          <div class="row mt-sm">
            <button type="button" class="btn btn-primary sm" :disabled="busy || submitUncertain || relationMembers.length < 2" @click="addRelation">添加关系</button>
            <span class="note">S/A/M 恰好需两个有序参数，J/I 至少两个成员</span>
          </div>
        </div>

        <div v-if="relations.length === 0" class="empty mt">尚未建立关系。</div>
        <div v-else class="mt">
          <div v-for="relation in relations" :key="relation.id" class="rel-row">
            <div class="rr-head">
              <span class="rel-badge" :class="`rel-${relation.kind}`">{{ relation.kind }}</span>
              <span class="small mono">{{ relation.args.map((arg) => arg.segmentKey).join(' , ') }}</span>
              <span class="spacer"></span>
              <button v-if="!submitted" type="button" class="btn-mini btn-mini-danger" :disabled="busy || submitUncertain" @click="removeRelation(relation.id)">删除</button>
            </div>
          </div>
        </div>

        <div v-if="!submitted" class="row mt">
          <button type="button" class="btn btn-ghost sm" :disabled="busy || submitUncertain" @click="save">保存草稿</button>
          <button type="button" class="btn btn-primary sm" :disabled="busy" @click="submit">确认提交</button>
          <span class="note">提交前请先保存；取消确认仅保留当前草稿。</span>
        </div>
      </section>
    </div>

    <section v-if="submitted" class="card">
      <div class="card-head">
        <h2>分项反馈</h2>
        <span class="spacer"></span>
        <span class="pill pill-formal">{{ feedback.filter((item) => item.correct).length }} / {{ feedback.length }} 项正确</span>
      </div>
      <div v-if="feedback.length === 0" class="empty">该活动未配置可比题目，只记录提交状态。</div>
      <div
        v-for="(item, index) in feedback"
        :key="index"
        class="diff-row"
        :style="{ borderLeftColor: item.correct ? 'var(--ok)' : 'var(--err)' }"
      >
        <div class="row">
          <span :class="item.correct ? 'chip chip-ok' : 'chip chip-bad'">{{ item.correct ? '正确' : '不一致' }}</span>
          <b class="mono">{{ item.itemKey }}</b>
          <span class="note">{{ item.dimension }}</span>
          <span class="spacer"></span>
          <span class="pill pill-off">{{ item.guideRef }}</span>
        </div>
        <p v-if="item.expected" class="small mt-sm">标准结果：<code class="mono">{{ item.expected }}</code></p>
        <p class="small mt-sm">我的答案：<code class="mono">{{ item.actual || '（未填）' }}</code></p>
        <p class="small muted">{{ item.difference }}</p>
      </div>
    </section>

    <div class="row">
      <router-link class="btn btn-ghost sm" :to="`/activities/${activityId}`">返回活动</router-link>
      <router-link class="btn btn-ghost sm" to="/demo">DEMO 示范学习</router-link>
    </div>
  </template>
</template>
