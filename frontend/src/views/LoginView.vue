<script setup lang="ts">
import { ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { login, register } from '@/stores/session'
import { errorMessage } from '@/api/client'
import { toastError, toastOk } from '@/stores/toast'

const router = useRouter()
const route = useRoute()

const mode = ref<'login' | 'register'>('login')
const loginName = ref('')
const password = ref('')
const displayName = ref('')
const busy = ref(false)
const error = ref('')

const demos = [
  { login: 'admin', name: '系统管理员', note: '账号、角色、指南版本、一致性口径' },
  { login: 'creator', name: '任务创建者', note: '导入文书、创建任务、分配人员' },
  { login: 'annotator_a', name: '标注员 A（李同学）', note: '独立切割、要素与关系标注' },
  { login: 'annotator_b', name: '标注员 B（王同学）', note: '与 A 相互独立的第二位标注员' },
  { login: 'adjudicator', name: '张老师', note: '裁定者 + 教师' },
  { login: 'student_a', name: '陈同学', note: '学生（参加教学活动与独立试标）' },
  { login: 'student_b', name: '周同学', note: '学生' },
  { login: 'newuser', name: '未授权普通用户', note: '无任何业务角色，用于演示角色申请' }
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
        <div class="brand-mark" style="width: 52px; height: 52px; font-size: 24px">法</div>
        <div class="brand-text">
          <b style="font-size: 17px">法律论证标注与教学支持系统</b>
          <i>南京大学《软件工程与计算 2》课程小组项目</i>
        </div>
      </div>
      <h1>把裁判说理拆成可检验的结构</h1>
      <p class="auth-sub">
        系统以《中文裁判文书说理部分法律论证结构标注与图示指南》v1.2 修订版为业务基准，支持文本切割、要素与关系标注、
        论证图示、双人独立标注、人工裁定、成果导出以及教学活动中的独立试标与分项反馈。
      </p>
      <p class="auth-sub">
        正式标注与教学辅助共用账号、指南与标注工具，但人员关系与业务数据严格隔离：管理员身份不会自动获得任务数据权限，
        教师只能查看本人活动中的学生记录。
      </p>

      <div class="card mt">
        <h3>演示账号（口令均为 demo1234）</h3>
        <p class="note">仅用于本地课程演示，正式部署请关闭种子数据并设置强口令。</p>
        <div class="demo-users">
          <button v-for="demo in demos" :key="demo.login" class="demo-user" type="button" @click="fill(demo.login)">
            <b>{{ demo.name }}</b>
            <em>{{ demo.login }}</em>
            <span>{{ demo.note }}</span>
          </button>
        </div>
      </div>
    </section>

    <section class="card auth-card">
      <div class="tabs">
        <button class="tab" :class="{ on: mode === 'login' }" @click="mode = 'login'">登录</button>
        <button class="tab" :class="{ on: mode === 'register' }" @click="mode = 'register'">注册普通账号</button>
      </div>

      <form @submit.prevent="submit">
        <label class="fld">
          账号
          <input v-model="loginName" autocomplete="username" placeholder="请输入账号" required />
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
            placeholder="至少 8 位"
            required
          />
        </label>

        <div v-if="error" class="alert alert-error">{{ error }}</div>

        <button class="btn btn-primary" style="width: 100%; justify-content: center" :disabled="busy">
          {{ busy ? '处理中…' : mode === 'login' ? '登录' : '注册' }}
        </button>
      </form>

      <p class="note mt">
        注册只创建普通账号，不自动获得任何业务角色。学生与标注员需在首页自助申请并由管理员批准；教师、任务创建者、裁定者与系统管理员只能由管理员授予。
      </p>
    </section>
  </div>
</template>
