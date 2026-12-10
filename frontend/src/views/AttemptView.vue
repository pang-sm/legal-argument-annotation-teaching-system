<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRoute } from 'vue-router'
import { api, errorMessage } from '@/api/client'
import type { ActivityView, AttemptView, FeedbackView, RuleSet } from '@/api/types'
import LabelBadge from '@/components/LabelBadge.vue'
import { toastError, toastOk, toastWarn } from '@/stores/toast'
import { cpLength } from '@/utils/codepoints'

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

const submitted = computed(() => attempt.value?.submitted ?? false)
const score = computed(() => {
  if (attempt.value?.comparable == null) return null
  return `${attempt.value.correct ?? 0} / ${attempt.value.comparable}`
})
const labelCodes = computed(() => (ruleSet.value?.labels ?? []).map((label) => label.code))

const propositionCodes = computed(() =>
  (ruleSet.value?.labels ?? []).filter((label) => label.proposition).map((label) => label.code)
)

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
  } catch (e) {
    error.value = errorMessage(e)
    toastError(error.value)
  } finally {
    loading.value = false
  }
}

function setLabel(segmentKey: string, code: string) {
  if (submitted.value || busy.value) return
  if (!code) {
    delete labels.value[segmentKey]
  } else {
    labels.value[segmentKey] = code
  }
  dirty.value = true
}

function toggleMember(segmentKey: string) {
  if (submitted.value || busy.value) return
  const index = relationMembers.value.indexOf(segmentKey)
  if (index >= 0) {
    relationMembers.value.splice(index, 1)
  } else {
    relationMembers.value.push(segmentKey)
  }
}

function addRelation() {
  if (submitted.value || busy.value) return
  if (['S', 'A', 'M'].includes(relationKind.value) && relationMembers.value.length !== 2) {
    toastWarn(`${relationKind.value} 关系恰好需要两个参数`)
    return
  }
  const required = ['S', 'A', 'M'].includes(relationKind.value) ? 2 : 2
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
  if (submitted.value || busy.value) return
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
  if (!attempt.value) return
  busy.value = true
  try {
    const revision = Number(attempt.value.revision)
    const saved = await api.put<AttemptView>(
      `/activities/${activityId}/attempts/me`,
      { payload: payload(), expectedRevision: revision },
      revision
    )
    attempt.value = saved
    dirty.value = false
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
  busy.value = true
  try {
    await api.post(`/activities/${activityId}/attempts/submit`, {
      revision: Number(attempt.value.revision),
      operationId: crypto.randomUUID()
    })
    toastOk('试标已提交')
    await loadAll()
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
  <template v-else-if="activity && attempt">
    <div class="page-head">
      <h1>独立试标 · {{ activity.name }}</h1>
      <p>
        提交前不会显示标准答案。试标记录按「活动 × 账号」独立保存，与正式标注数据完全隔离。
      </p>
    </div>

    <div v-if="submitted" class="alert alert-ok">
      已提交。评价覆盖该活动实际配置的可比项目：{{ score ?? '无可比较项目' }}。
      未配置的题目不计入分母，也不生成百分制总分。
    </div>

    <div class="card">
      <div class="card-head">
        <h2>原文与片段</h2>
        <span class="spacer"></span>
        <span v-if="dirty && !submitted" class="pill pill-demo">有未保存修改</span>
      </div>
      <div class="card-body">
        <div class="text-frame">
          <span v-for="segment in activity.segments" :key="segment.key" class="tseg" :class="{ on: relationMembers.includes(segment.key) }">
            <i>{{ segment.key }}</i>{{ segment.quote }}
          </span>
        </div>
      </div>
    </div>

    <div class="grid-2">
      <div class="card">
        <div class="card-head"><h2>要素类型</h2></div>
        <div class="card-body">
          <div v-for="segment in activity.segments" :key="segment.key" class="seg-item">
            <div class="si-head">
              <b>{{ segment.key }}</b>
              <LabelBadge :code="labels[segment.key]" />
              <span class="len">{{ cpLength(segment.quote) }} 码点</span>
            </div>
            <p>{{ segment.quote }}</p>
            <select
              class="btn-mini mt-sm"
              :value="labels[segment.key] ?? ''"
              :disabled="submitted || busy"
              @change="setLabel(segment.key, ($event.target as HTMLSelectElement).value)"
            >
              <option value="">未标注</option>
              <option v-for="code in labelCodes" :key="code" :value="code">{{ code }}</option>
            </select>
          </div>
        </div>
      </div>

      <div class="card">
        <div class="card-head"><h2>关系（可选）</h2></div>
        <div class="card-body">
          <div v-if="!submitted" class="builder">
            <div class="kind-row">
              <button
                v-for="kind in (['S', 'A', 'J', 'M', 'I'] as const)"
                :key="kind"
                class="kind-btn"
                :class="{ on: relationKind === kind }"
                :disabled="busy"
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
                class="btn-mini"
                :class="{ on: relationMembers.includes(segment.key) }"
                :disabled="busy"
                @click="toggleMember(segment.key)"
              >
                {{ segment.key }}
              </button>
            </div>
            <div class="row mt-sm">
              <button class="btn btn-primary sm" :disabled="busy || relationMembers.length < 2" @click="addRelation">添加关系</button>
              <span class="note">S/A/M 需两个成员，J/I 至少两个</span>
            </div>
          </div>

          <div v-if="relations.length === 0" class="empty mt">尚未建立关系。</div>
          <div v-else class="mt">
            <div v-for="relation in relations" :key="relation.id" class="rel-row">
              <div class="rr-head">
                <span class="rel-badge">{{ relation.kind }}</span>
                <span class="small">{{ relation.args.map((arg) => arg.segmentKey).join(' , ') }}</span>
                <span class="spacer"></span>
                <button v-if="!submitted" class="btn-mini" :disabled="busy" @click="removeRelation(relation.id)">删除</button>
              </div>
            </div>
          </div>

          <div class="row mt">
            <button v-if="!submitted" class="btn btn-ghost sm" :disabled="busy" @click="save">保存草稿</button>
            <button v-if="!submitted" class="btn btn-primary sm" :disabled="busy" @click="submit">确认提交</button>
            <span v-if="!submitted" class="note">提交前请确认；取消只会保留草稿。</span>
          </div>
        </div>
      </div>
    </div>

    <div v-if="submitted" class="card">
      <div class="card-head">
        <h2>分项反馈</h2>
        <span class="spacer"></span>
        <span class="note">{{ feedback.filter((item) => item.correct).length }} / {{ feedback.length }} 项正确</span>
      </div>
      <div class="card-body">
        <div v-if="feedback.length === 0" class="empty">该活动未配置可比题目，只记录提交状态。</div>
        <div v-for="(item, index) in feedback" :key="index" class="diff-row" :style="{ borderLeftColor: item.correct ? 'var(--ok)' : 'var(--err)' }">
          <div class="row">
            <span :class="item.correct ? 'chip chip-ok' : 'chip chip-bad'">{{ item.correct ? '正确' : '不一致' }}</span>
            <b>{{ item.itemKey }}</b>
            <span class="note">{{ item.dimension }}</span>
            <span class="spacer"></span>
            <span class="note">{{ item.guideRef }}</span>
          </div>
          <p class="small mt-sm">标准结果：<code>{{ item.expected }}</code></p>
          <p class="small">我的答案：<code>{{ item.actual }}</code></p>
          <p class="small muted">{{ item.difference }}</p>
        </div>
      </div>
    </div>

    <div class="row">
      <router-link class="btn btn-ghost sm" :to="`/activities/${activityId}`">返回活动</router-link>
      <router-link class="btn btn-ghost sm" to="/demo">DEMO 示范学习</router-link>
    </div>
  </template>
</template>
