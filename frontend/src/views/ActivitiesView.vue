<script setup lang="ts">
import { reportWriteError } from '@/utils/writeFeedback'
import { computed, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { api, errorMessage } from '@/api/client'
import type { ActivityView, PageView, TaskView, TeachingCandidate } from '@/api/types'
import PageHeader from '@/components/PageHeader.vue'
import LoadError from '@/components/LoadError.vue'
import { hasRole } from '@/stores/session'
import { teachingCandidates, teachingEligibilityLabel } from '@/utils/teachingPresentation'
import { toastError, toastOk, toastWarn } from '@/stores/toast'

interface DirectoryUser {
  id: string
  displayName: string
}

const router = useRouter()

const activities = ref<ActivityView[]>([])
const page = ref(1)
const total = ref(0)
const pageSize = 20
const samples = ref<TaskView[]>([])
const candidates = ref<TeachingCandidate[]>([])
const memberSearch = ref('')
const filteredCandidates = computed(() => candidates.value.filter(student => student.displayName.toLocaleLowerCase().includes(memberSearch.value.trim().toLocaleLowerCase())))
function selectVisibleCandidates() { form.value.memberIds = [...new Set([...form.value.memberIds, ...filteredCandidates.value.map(student => student.id)])] }
const loading = ref(true)
const error = ref('')
const loaded = ref(false)
const planLoading = ref(false)
const planError = ref('')
let planRequest = 0
const busy = ref(false)

const form = ref({
  name: '',
  demoTaskId: '',
  memberIds: [] as string[]
})
const plan = ref<{ key: string; startCp: number; endCp: number; quote: string }[]>([])

const selectedSample = computed(() => samples.value.find((sample) => sample.id === form.value.demoTaskId) ?? null)

async function load(targetPage = page.value) {
  loading.value = true
  try {
    const query = targetPage > 1 ? `?page=${targetPage}&pageSize=${pageSize}` : ''
    const loadedActivities = await api.get<PageView<ActivityView>>(`/activities${query}`)
    let loadedSamples = samples.value
    let loadedCandidates = candidates.value
    if (hasRole('TEACHER')) {
      loadedSamples = await api.get<TaskView[]>('/demo-samples')
      const [students, annotators] = await Promise.all([
        api.get<DirectoryUser[]>('/directory/users?role=STUDENT'),
        api.get<DirectoryUser[]>('/directory/users?role=ANNOTATOR')
      ])
      loadedCandidates = teachingCandidates(students, annotators)
    }
    activities.value = loadedActivities.items
    page.value = loadedActivities.page
    total.value = loadedActivities.total
    samples.value = loadedSamples
    candidates.value = loadedCandidates
    loaded.value = true
    error.value = ''
  } catch (e) {
    error.value = errorMessage(e)
    toastError(error.value)
  } finally {
    loading.value = false
  }
}

async function loadPlan() {
  const request = ++planRequest
  plan.value = []
  planError.value = ''
  planLoading.value = false
  if (!form.value.demoTaskId) return
  const sample = selectedSample.value
  if (!sample) return
  planLoading.value = true
  try {
    const segments = await api.get<{ segmentId: string; ordinal: number; startCp: number; endCp: number; quote: string }[]>(
      `/tasks/${sample.id}/unified-segments`
    )
    if (request !== planRequest) return
    plan.value = segments.map((segment) => ({
      key: `S${segment.ordinal}`,
      startCp: segment.startCp,
      endCp: segment.endCp,
      quote: segment.quote
    }))
    if (!form.value.name) {
      form.value.name = `${sample.documentTitle} · 教学活动`
    }
    if (segments.length === 0) {
      toastWarn('该示范任务尚无统一切割，不能用于建课')
    }
  } catch (e) {
    if (request !== planRequest) return
    planError.value = errorMessage(e)
    toastError(planError.value)
  } finally {
    if (request === planRequest) planLoading.value = false
  }
}

function toggleCandidate(id: string) {
  const index = form.value.memberIds.indexOf(id)
  if (index >= 0) {
    form.value.memberIds.splice(index, 1)
  } else {
    form.value.memberIds.push(id)
  }
}

let pendingCreation: { signature: string; key: string } | undefined

async function createActivity() {
  if (busy.value) return
  if (!form.value.demoTaskId || plan.value.length === 0) {
    toastWarn('请选择已发布的 DEMO 示范作为教学素材')
    return
  }
  busy.value = true
  try {
    const body = {
      name: form.value.name,
      demoTaskId: selectedSample.value?.id,
      demoSnapshotId: selectedSample.value?.publishedDemoId,
      standardSegVersionId: selectedSample.value?.activeSegId,
      scopeId: selectedSample.value?.scopeId,
      guideVersionId: selectedSample.value?.guideVersionId,
      segments: plan.value.map((segment) => ({ key: segment.key, startCp: segment.startCp, endCp: segment.endCp })),
      memberIds: form.value.memberIds
    }
    const signature = JSON.stringify(body)
    if (pendingCreation?.signature !== signature) pendingCreation = { signature, key: crypto.randomUUID() }
    const activity = await api.post<ActivityView>('/activities', body, { idempotencyKey: pendingCreation.key })
    pendingCreation = undefined
    try {
      if (await router.push(`/activities/${activity.id}`)) toastWarn('教学活动已创建，请在活动列表中查看')
      else toastOk('教学活动已创建')
    } catch {
      toastWarn('教学活动已创建，但页面跳转失败，请在活动列表中查看')
    }
  } catch (e) {
    reportWriteError(e)
  } finally {
    busy.value = false
  }
}

onMounted(load)
</script>

<template>
  <div class="teaching-view activities-view">
  <PageHeader
    title="教学活动"
    :breadcrumbs="[{ label: '首页', to: '/' }, { label: '教学活动' }]"
  >
    <template #actions>
      <button type="button" class="btn btn-ghost sm" :disabled="loading" @click="load()">刷新</button>
    </template>
  </PageHeader>

  <LoadError :error="error" :stale="loaded" :loading="loading" @retry="load()" />

  <div v-if="loading" class="empty">加载教学活动…</div>
  <template v-else-if="!error || loaded">
    <section class="section-block">
      <div class="section-title-bar">
        <h2>{{ hasRole('TEACHER') ? '我管理的教学活动' : '我参与的教学活动' }}</h2>
        <span class="note">共 {{ total }} 项</span>
      </div>
      <div v-if="activities.length === 0" class="empty">暂无教学活动。</div>
      <div v-else class="grid-3">
        <router-link v-for="activity in activities" :key="activity.id" class="entry" :to="`/activities/${activity.id}`">
          <b>{{ activity.name }}</b>
          <em>{{ activity.documentTitle }}</em>
          <div class="row tight mt-sm">
            <span v-if="activity.myRole === 'TEACHER'" class="note">当前成员 {{ activity.memberCount }} 人 · 累计已提交 {{ activity.submittedCount }} 人</span>
          </div>
          <div v-if="activity.myRole === 'TEACHER'" class="mt-sm">
            <span :class="activity.answerPublished ? 'chip chip-ok' : 'chip chip-half'">
              {{ activity.answerPublished ? `标准答案已发布${activity.answerVersion == null ? '' : ` v${activity.answerVersion}`}` : '待配置标准答案' }}
            </span>
          </div>
        </router-link>
      </div>
      <div v-if="total > pageSize" class="row mt">
        <button type="button" class="btn btn-ghost sm" :disabled="page <= 1" @click="load(page - 1)">上一页</button>
        <span class="note">第 {{ page }} 页</span>
        <button type="button" class="btn btn-ghost sm" :disabled="page * pageSize >= total" @click="load(page + 1)">下一页</button>
      </div>
    </section>

    <section v-if="hasRole('TEACHER')" class="card mt">
      <div class="card-head">
        <h2>创建教学活动</h2>
        <span class="spacer"></span>
        <span class="note">素材来源：已审核发布的 DEMO 示范</span>
      </div>
      <div class="form-grid">
        <label class="fld">
          活动名称
          <input v-model="form.name" placeholder="例如：劳务合同说理结构练习" />
        </label>
        <label class="fld">
          教学案例（已发布的 DEMO 示范）
          <select v-model="form.demoTaskId" @change="loadPlan">
            <option value="">请选择</option>
            <option v-for="sample in samples" :key="sample.id" :value="sample.id">
              {{ sample.name }}
            </option>
          </select>
        </label>
      </div>

      <LoadError :error="planError" :loading="planLoading" @retry="loadPlan" />
      <div v-if="planLoading" class="empty">加载片段计划…</div>
      <div v-else-if="plan.length" class="mt">
        <h4>片段计划预览（来自示范任务的统一切割，共 {{ plan.length }} 段）</h4>
        <div class="seg-list" style="max-height: 200px">
          <div v-for="segment in plan" :key="segment.key" class="seg-item">
            <div class="si-head">
              <b>{{ segment.key }}</b>
              <span class="len">{{ segment.startCp }}–{{ segment.endCp }} 码点</span>
            </div>
            <p>{{ segment.quote }}</p>
          </div>
        </div>
      </div>

      <h4 class="mt">活动成员</h4>
      <div v-if="candidates.length === 0" class="note">暂无可选学员账号。</div>
      <template v-else>
      <label class="fld mt">搜索学员<input v-model="memberSearch" aria-label="搜索学员姓名" placeholder="输入姓名" /></label>
      <div class="row member-selection-actions"><button type="button" class="btn btn-ghost sm" :disabled="!filteredCandidates.length" @click="selectVisibleCandidates">全选当前结果</button><button type="button" class="btn btn-ghost sm" :disabled="!form.memberIds.length" @click="form.memberIds = []">清空选择</button><span class="note">当前显示 {{ filteredCandidates.length }} / {{ candidates.length }} 人</span></div>
      <div class="member-list">
        <label v-for="student in filteredCandidates" :key="student.id" class="member-row" style="cursor: pointer">
          <input
            type="checkbox"
            :checked="form.memberIds.includes(student.id)"
            @change="toggleCandidate(student.id)"
          />
          <b>{{ student.displayName }}</b>
          <span>{{ teachingEligibilityLabel(student.eligibility) }}</span>
        </label>
      </div>
      <p v-if="!filteredCandidates.length" class="empty">没有匹配的学员账号。</p>
      </template>

      <div class="row mt">
        <button type="button" class="btn btn-primary" :disabled="busy || loading || !!error || planLoading || !!planError || !plan.length" @click="createActivity">创建活动</button>
        <span class="note">已选 {{ form.memberIds.length }} 名学员</span>
      </div>
    </section>
  </template>
  </div>
</template>

<style scoped src="../styles/teaching.css"></style>
