<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { api, errorMessage } from '@/api/client'
import type { ActivityView, TaskView } from '@/api/types'
import { hasRole } from '@/stores/session'
import { toastError, toastOk, toastWarn } from '@/stores/toast'

interface DirectoryUser {
  id: string
  loginName: string
  displayName: string
  roles: string[]
}

const router = useRouter()

const activities = ref<ActivityView[]>([])
const samples = ref<TaskView[]>([])
const students = ref<DirectoryUser[]>([])
const loading = ref(true)
const busy = ref(false)

const form = ref({
  name: '',
  demoTaskId: '',
  memberIds: [] as string[]
})
const plan = ref<{ key: string; startCp: number; endCp: number; quote: string }[]>([])

const selectedSample = computed(() => samples.value.find((sample) => sample.id === form.value.demoTaskId) ?? null)

async function load() {
  loading.value = true
  try {
    activities.value = await api.get<ActivityView[]>('/activities')
    if (hasRole('TEACHER')) {
      samples.value = await api.get<TaskView[]>('/demo-samples')
      students.value = await api.get<DirectoryUser[]>('/directory/users?role=STUDENT')
    }
  } catch (e) {
    toastError(errorMessage(e))
  } finally {
    loading.value = false
  }
}

async function loadPlan() {
  plan.value = []
  if (!form.value.demoTaskId) return
  const sample = selectedSample.value
  if (!sample) return
  try {
    const segments = await api.get<{ segmentId: string; ordinal: number; startCp: number; endCp: number; quote: string }[]>(
      `/tasks/${sample.id}/unified-segments`
    )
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
    toastError(errorMessage(e))
  }
}

function toggleStudent(id: string) {
  const index = form.value.memberIds.indexOf(id)
  if (index >= 0) {
    form.value.memberIds.splice(index, 1)
  } else {
    form.value.memberIds.push(id)
  }
}

async function createActivity() {
  if (!form.value.demoTaskId || plan.value.length === 0) {
    toastWarn('请选择已发布的 DEMO 示范作为教学素材')
    return
  }
  busy.value = true
  try {
    const activity = await api.post<ActivityView>('/activities', {
      name: form.value.name,
      scopeId: selectedSample.value?.scopeId,
      guideVersionId: selectedSample.value?.guideVersionId,
      segments: plan.value.map((segment) => ({ key: segment.key, startCp: segment.startCp, endCp: segment.endCp })),
      memberIds: form.value.memberIds
    })
    toastOk('教学活动已创建')
    await router.push(`/activities/${activity.id}`)
  } catch (e) {
    toastError(errorMessage(e))
  } finally {
    busy.value = false
  }
}

onMounted(load)
</script>

<template>
  <div class="page-head">
    <h1>教学活动</h1>
    <p>
      教学活动使用固定的片段计划，学生在提交前看不到标准答案。教学试标与正式标注数据完全隔离，
      未提交学生不产生成绩。
    </p>
  </div>

  <div v-if="loading" class="empty">加载中…</div>
  <template v-else>
    <div v-if="activities.length === 0" class="empty">暂无教学活动。</div>
    <div v-else class="grid-3">
      <router-link v-for="activity in activities" :key="activity.id" class="entry" :to="`/activities/${activity.id}`">
        <span class="entry-badge">{{ activity.myRole === 'TEACHER' ? '教' : '学' }}</span>
        <b>{{ activity.name }}</b>
        <em>{{ activity.documentTitle }}</em>
        <em>
          成员 {{ activity.memberCount }} · 已提交 {{ activity.submittedCount }} ·
          {{ activity.answerPublished ? '已配置标准答案' : '未配置标准答案' }}
        </em>
      </router-link>
    </div>

    <div v-if="hasRole('TEACHER')" class="card mt">
      <div class="card-head"><h2>创建教学活动</h2></div>
      <div class="card-body">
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

        <div v-if="plan.length" class="mt">
          <h4>片段计划（来自示范任务的统一切割）</h4>
          <div class="seg-list" style="max-height: 200px">
            <div v-for="segment in plan" :key="segment.key" class="seg-item">
              <div class="si-head">
                <b>{{ segment.key }}</b>
                <span class="len">{{ segment.startCp }}–{{ segment.endCp }}</span>
              </div>
              <p>{{ segment.quote }}</p>
            </div>
          </div>
        </div>

        <h4 class="mt">学生成员</h4>
        <p class="note">只接纳具有学生身份的账号；标注员参加试标需教师显式加入作为培训资格。</p>
        <div v-if="students.length === 0" class="note">暂无可选学生账号。</div>
        <div v-else class="member-list">
          <label v-for="student in students" :key="student.id" class="member-row" style="cursor: pointer">
            <input
              type="checkbox"
              :checked="form.memberIds.includes(student.id)"
              @change="toggleStudent(student.id)"
            />
            <b>{{ student.displayName }}</b>
            <span class="mono">{{ student.loginName }}</span>
            <span class="spacer"></span>
            <span class="note">{{ student.roles.join(' / ') }}</span>
          </label>
        </div>

        <div class="row mt">
          <button class="btn btn-primary" :disabled="busy || !plan.length" @click="createActivity">创建活动</button>
          <span class="note">已选 {{ form.memberIds.length }} 名学生</span>
        </div>
      </div>
    </div>
  </template>
</template>
