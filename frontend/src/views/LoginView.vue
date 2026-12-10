<script setup lang="ts">
import { ref } from 'vue'
import { accountRoleLabel } from '@/utils/presentation'
import { useRoute, useRouter } from 'vue-router'
import { login, register } from '@/stores/session'
import { errorMessage } from '@/api/client'
import { toastError, toastOk } from '@/stores/toast'

const router = useRouter()
const route = useRoute()

const showDemoAccounts = import.meta.env.VITE_SHOW_DEMO_ACCOUNTS === 'true'

const mode = ref<'login' | 'register'>('login')
const loginName = ref('')
const password = ref('')
const displayName = ref('')
const busy = ref(false)
const error = ref('')

const demos = [
  { login: 'admin', name: '系统管理员', role: 'ADMIN', note: '账号、角色、指南版本、一致性口径' },
  { login: 'creator', name: '任务创建者', role: 'CREATOR', note: '导入文书、创建任务、分配人员' },
  { login: 'annotator_a', name: '标注员 A（李同学）', role: 'ANNOTATOR + STUDENT', note: '独立切割、要素与关系标注' },
  { login: 'annotator_b', name: '标注员 B（王同学）', role: 'ANNOTATOR', note: '与 A 相互独立的第二位标注员' },
  { login: 'adjudicator', name: '张老师', role: 'ADJUDICATOR + TEACHER', note: '裁定者 + 教学活动教师' },
  { login: 'student_a', name: '陈同学', role: 'STUDENT', note: '参加教学活动与独立试标' },
  { login: 'student_b', name: '周同学', role: 'STUDENT', note: '未提交对照学生' },
  { login: 'newuser', name: '未授权普通用户', role: '无角色', note: '演示注册后的角色申请流程' }
]

function fill(login: string) {
  loginName.value = login
  password.value = 'demo1234'
  mode.value = 'login'
  error.value = ''
}

async function submit() {
  busy.value = true
  error.value = ''
  try {
    if (mode.value === 'login') {
      await login(loginName.value.trim(), password.value)
      toastOk('登录成功')
      const redirect = typeof route.query.redirect === 'string' ? route.query.redirect : '/'
      await router.push(redirect)
    } else {
      await register(loginName.value.trim(), displayName.value.trim(), password.value)
      toastOk('注册成功，请登录后申请学生或标注员角色')
      mode.value = 'login'
    }
  } catch (e) {
    error.value = errorMessage(e)
    toastError(error.value)
  } finally {
    busy.value = false
  }
}
</script>

<template>
  <div class="auth-wrap">
    <section class="auth-brand">
      <div class="brand" style="gap: 12px">
        <div class="brand-mark" style="width: 46px; height: 46px; font-size: 22px" aria-hidden="true">法</div>
        <div class="brand-text">
          <b style="font-size: 16.5px">法律论证标注与教学支持系统</b>
          <i>南京大学《软件工程与计算 2》课程项目 · 指南 v1.2 修订版</i>
        </div>
      </div>

      <h1>以结构化方法分析裁判说理</h1>
      <p class="auth-sub">阅读裁判理由，标注论证结构，开展独立试标与教学反馈。</p>

      <details v-if="showDemoAccounts" class="ref-box mt demo-accounts">
        <summary>本地课程演示账号（点击展开）</summary>
        <p class="note">仅限演示环境，口令 demo1234。</p>
        <div class="demo-users">
          <button
            v-for="demo in demos"
            :key="demo.login"
            class="demo-user"
            type="button"
            @click="fill(demo.login)"
          >
            <div class="row tight" style="justify-content: space-between">
              <b>{{ demo.name }}</b>
              <span class="pill pill-off" >{{ demo.role.split(' + ').map(accountRoleLabel).join(' · ') }}</span>
            </div>
          </button>
        </div>
      </details>
    </section>

    <section class="card auth-card">
      <div class="tabs">
        <button
          type="button"
          class="tab"
          :class="{ on: mode === 'login' }"
          :aria-pressed="mode === 'login'"
          @click="mode = 'login'"
        >
          账号登录
        </button>
        <button
          type="button"
          class="tab"
          :class="{ on: mode === 'register' }"
          :aria-pressed="mode === 'register'"
          @click="mode = 'register'"
        >
          注册普通账号
        </button>
      </div>

      <form @submit.prevent="submit">
        <label class="fld">
          账号
          <input v-model="loginName" autocomplete="username" placeholder="请输入登录账号" required />
        </label>
        <label v-if="mode === 'register'" class="fld">
          显示名称
          <input v-model="displayName" placeholder="真实姓名或称呼" required />
        </label>
        <label class="fld">
          口令
          <input
            v-model="password"
            type="password"
            :autocomplete="mode === 'login' ? 'current-password' : 'new-password'"
            placeholder="至少 8 位字符"
            required
          />
        </label>

        <div v-if="error" class="alert alert-error" role="alert">{{ error }}</div>

        <button type="submit" class="btn btn-primary" style="width: 100%" :disabled="busy">
          {{ busy ? '处理中…' : mode === 'login' ? '登录系统' : '创建普通账号' }}
        </button>
      </form>

      <div v-if="mode === 'register'" class="rule-inline mt">
        <p>
          注册后可申请学生或标注员角色，由管理员审批。
        </p>
      </div>
    </section>
  </div>
</template>
