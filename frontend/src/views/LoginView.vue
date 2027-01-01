<script setup lang="ts">
import { computed, ref } from 'vue'
import { accountRoleLabel, splitDiagnosticMessage } from '@/utils/presentation'
import { useRoute, useRouter } from 'vue-router'
import { login, register } from '@/stores/session'
import { errorMessage } from '@/api/client'
import { toastError, toastOk } from '@/stores/toast'
import AuthScenes from '@/components/AuthScenes.vue'

const router = useRouter()
const route = useRoute()

const showDemoAccounts = import.meta.env.VITE_SHOW_DEMO_ACCOUNTS === 'true'

const mode = ref<'login' | 'register'>('login')
const loginName = ref('')
const password = ref('')
const displayName = ref('')
const busy = ref(false)
const error = ref('')

const signup = computed(() => mode.value === 'register')
const heading = computed(() => signup.value ? '创建账号' : '欢迎回来')
const confirmation = ref('')
const showPassword = ref(false)
const showConfirmation = ref(false)
const mismatch = computed(() => signup.value && confirmation.value !== password.value)

function switchMode(next: 'login' | 'register') {
  mode.value = next
  confirmation.value = ''
  showPassword.value = false
  showConfirmation.value = false
  error.value = ''
}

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
  switchMode('login')
}

async function submit() {
  if (busy.value || mismatch.value) return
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
      switchMode('login')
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
  <AuthScenes :busy="busy" :class="{ signup }">
    <header>
      <div class="brand">
        <svg viewBox="0 0 48 48" fill="none" stroke="currentColor" stroke-width="2" aria-hidden="true">
          <path d="M24 3 44 14v21L24 46 4 35V14Z M24 11v25m-9 0h18M10 18l14-3 14 3" />
          <path stroke="#aa8142" d="m15 18-5 10q5 5 10 0Zm18 0-5 10q5 5 10 0Z" />
        </svg>
        法律论证标注与教学支持系统
      </div>
      <button class="mode-switch" type="button" :disabled="busy" @click="switchMode(signup ? 'login' : 'register')">
        {{ signup ? '返回登录' : '注册账号' }} <span aria-hidden="true">↗</span>
      </button>
    </header>

    <section aria-labelledby="auth-heading">
      <h1 id="auth-heading" :aria-label="heading">
        <span :key="mode" aria-hidden="true"><span v-for="(ch, i) in heading" :key="i"
          class="glyph" :style="{ animationDelay: i * 85 + 'ms' }">{{ ch }}</span></span>
      </h1>
      <form :aria-label="signup ? '注册普通账号' : '账号登录'" :aria-busy="busy" @submit.prevent="submit">
        <label for="account">账号</label>
        <div class="field">
          <input id="account" v-model="loginName" name="loginName" autocomplete="username" autocapitalize="none"
            spellcheck="false" placeholder="请输入账号" :aria-describedby="signup ? 'account-hint' : undefined" required />
        </div>
        <small v-if="signup" id="account-hint">3～64 个字符，不区分大小写</small>

        <template v-if="signup">
          <label for="display">显示名称</label>
          <div class="field">
            <input id="display" v-model="displayName" name="displayName" autocomplete="nickname"
              placeholder="真实姓名或称呼" required />
          </div>
        </template>

        <label for="password">密码</label>
        <div class="field">
          <input id="password" v-model="password" name="password" :type="showPassword ? 'text' : 'password'"
            :autocomplete="signup ? 'new-password' : 'current-password'"
            :placeholder="signup ? '至少 8 位字符' : '请输入密码'" required />
          <button type="button" :aria-label="showPassword ? '隐藏密码' : '显示密码'"
            @click="showPassword = !showPassword">{{ showPassword ? '隐藏' : '显示' }}</button>
        </div>

        <template v-if="signup">
          <label for="confirm">确认密码</label>
          <div class="field">
            <input id="confirm" v-model="confirmation" :type="showConfirmation ? 'text' : 'password'"
              autocomplete="new-password" placeholder="请再次输入密码" required
              :aria-invalid="!!confirmation && mismatch" aria-describedby="confirm-hint" />
            <button type="button" :aria-label="showConfirmation ? '隐藏确认密码' : '显示确认密码'"
              @click="showConfirmation = !showConfirmation">{{ showConfirmation ? '隐藏' : '显示' }}</button>
          </div>
          <small id="confirm-hint" aria-live="polite" :class="{ invalid: mismatch }">
            {{ confirmation ? (mismatch ? '两次密码不一致' : '两次密码一致') : '' }}
          </small>
        </template>

        <button type="submit" class="auth-submit" :disabled="busy || (mismatch && !!confirmation)">
          {{ busy ? '处理中…' : signup ? '创建普通账号' : '登录系统' }}
          <span aria-hidden="true">⟶</span>
        </button>
        <div class="feedback">
          <p
            v-if="error"
            role="alert"
            :title="splitDiagnosticMessage(error).requestId ? `诊断请求编号：${splitDiagnosticMessage(error).requestId}` : undefined"
            :data-request-id="splitDiagnosticMessage(error).requestId"
          >{{ splitDiagnosticMessage(error).message }}</p>
          <p v-else-if="signup">注册后可在首页申请学生或标注员角色，经管理员审批生效。</p>
        </div>
      </form>
      <router-link class="auth-landing-link" to="/welcome">首次使用？查看系统介绍 →</router-link>

      <details v-if="showDemoAccounts" class="demo-accounts">
        <summary>本地课程演示账号</summary>
        <p class="note">仅限本地课程演示环境，默认口令 demo1234。</p>
        <div class="demo-users">
          <button
            v-for="demo in demos"
            :key="demo.login"
            class="demo-user"
            :disabled="busy"
            type="button"
            @click="fill(demo.login)"
          >
            <div class="demo-user-row">
              <b>{{ demo.name }}</b>
              <span class="demo-role">{{ demo.role.split(' + ').map(accountRoleLabel).join(' · ') }}</span>
            </div>
          </button>
        </div>
      </details>
    </section>
  </AuthScenes>
</template>

<style scoped>
:global(.shell-auth .main.narrow) {
  max-width: none;
  padding: 0;
}

header, .brand, h1, .field, .auth-submit {
  display: flex;
  align-items: center;
}

header {
  height: 82px;
  justify-content: space-between;
}

.brand {
  gap: 14px;
  font: bold 19px SimSun, serif;
  letter-spacing: 1px;
}

.brand svg { width: 42px; }

.mode-switch, .field button, .auth-submit {
  cursor: pointer;
  color: inherit;
  background: transparent;
  border: 0;
  font: inherit;
}

.mode-switch {
  border: 1px solid #9dabb6;
  border-radius: 30px;
  padding: 10px 20px;
  background: #ffffff94;
  font-size: 14px;
}

.mode-switch:hover { background: #e3edf4; }

section {
  padding: 18px 0 30px;
  margin: auto 0 auto 3vw;
  width: min(385px, 40vw);
}

h1 {
  margin: 0 0 32px;
  font: 500 clamp(44px, 4.5vw, 68px)/1.1 'Songti SC', SimSun, serif;
  color: inherit;
  letter-spacing: .01em;
  gap: 24px;
}

@media (prefers-reduced-motion: no-preference) {
  .glyph {
    display: inline-block;
    animation: rise .55s cubic-bezier(.18, .77, .28, 1) both;
  }
}
@keyframes rise {
  from { opacity: 0; transform: translateY(.38em); }
  to { opacity: 1; transform: none; }
}

h1::after {
  content: '';
  height: 1px;
  flex: 1;
  background: linear-gradient(90deg, #b49460, transparent);
}

label {
  display: block;
  font-size: 14px;
  font-weight: 600;
  letter-spacing: 1.5px;
  color: #1e3243;
  margin-top: 20px;
}

.field { border-bottom: 1px solid #8795a1; transition: border-color .16s ease, box-shadow .16s ease; }
.field:focus-within { border-color: #1b574e; box-shadow: 0 1.5px 0 #1b574e; }
.field:has([aria-invalid=true]) { border-color: #b43a32; box-shadow: 0 1px 0 #b43a32; }

.field input {
  flex: 1;
  min-width: 0;
  height: 48px;
  border: 0;
  background: transparent;
  box-shadow: none;
  font: inherit;
  font-size: 16px;
  color: inherit;
}

.field input:focus { outline: none; }

input::placeholder { color: #5c6d7d; }
.field button {
  font-size: 14px;
  font-weight: 500;
  color: #2b4357;
  padding: 5px 10px;
  min-height: 34px;
  border-radius: 6px;
  background: rgba(255, 254, 252, 0.82);
  border: 1px solid rgba(135, 149, 161, 0.32);
  flex: none;
  white-space: nowrap;
  transition: background-color .14s ease, border-color .14s ease, color .14s ease;
}
.field button:hover { background: #eef4f7; border-color: #7c8f9f; color: #162a3a; }
.mode-switch:focus-visible,
.field button:focus-visible,
.auth-submit:focus-visible,
.auth-landing-link:focus-visible,
.demo-accounts summary:focus-visible {
  outline: 2px solid #1b574e;
  outline-offset: 2px;
}
small { display: block; color: #4d5d6d; font-size: 13px; line-height: 1.5; margin-top: 5px; }
small:empty { display: none; }
#confirm-hint:not(.invalid) { color: #176257; font-weight: 500; }

.auth-submit {
  width: 100%;
  justify-content: space-between;
  margin-top: 26px;
  padding: 15px 25px;
  border-radius: 40px;
  font-size: 16px;
  letter-spacing: 4px;
  line-height: 22px;
  background: #1c3449;
  color: white;
  box-shadow: 0 8px 25px #1f38541c;
  transition: background-color .16s ease, transform .12s ease;
}

.auth-submit span { font: 24px/20px Arial, sans-serif; letter-spacing: 0; }
.auth-submit:hover:enabled { background: #264860; }
button:disabled { cursor: not-allowed; opacity: .65; }
.feedback { margin-top: 14px; min-height: 22px; font-size: 14px; line-height: 1.6; color: #425264; }
.invalid { color: #a02923; font-weight: 500; }
.feedback [role=alert] {
  color: #8f221d;
  background: rgba(251, 237, 237, 0.94);
  border: 1px solid #e6baba;
  border-left: 3px solid #a42828;
  border-radius: 6px;
  padding: 8px 12px;
  margin: 0;
  font-weight: 500;
}
.signup header { height: 66px; }
.signup section { padding: 10px 0; }
.signup h1 { margin-bottom: 14px; font-size: clamp(46px, 4vw, 64px); }
.signup input { height: 40px; min-height: 0; }
.signup .auth-submit { margin-top: 17px; }

.demo-accounts {
  border-top: 1px solid var(--line);
  padding-top: 14px;
}

.demo-accounts summary {
  cursor: pointer;
  font-size: 14px;
  font-weight: 500;
  color: var(--ink-3);
  min-height: 32px;
}

.demo-accounts summary:hover {
  color: var(--accent);
}

.demo-accounts[open] summary {
  margin-bottom: 8px;
  color: var(--ink-2);
}

.demo-user-row {
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: 2px;
}

.demo-accounts :deep(.demo-user) {
  padding: 7px 10px;
}

.demo-role {
  font-size: 13px;
  color: var(--ink-3);
  line-height: 1.35;
}

@media (max-width: 720px) {
  header { gap: 12px; }
  .brand { gap: 6px; font-size: 14px; line-height: 1.4; letter-spacing: 0; text-wrap: balance; }
  .brand svg { flex: none; width: 30px; }
  .mode-switch { white-space: nowrap; padding: 10px 12px; }
  section { width: min(385px, 100%); margin: auto; padding: 20px 0; }
  h1, .signup h1 { font-size: clamp(34px, 10vw, 44px); gap: 10px; }
  .auth-submit { white-space: nowrap; }
}
</style>
