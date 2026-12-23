<script setup lang="ts">
import { ref } from 'vue'
import { accountRoleLabel } from '@/utils/presentation'
import { useRoute, useRouter } from 'vue-router'
import { login, register } from '@/stores/session'
import { errorMessage } from '@/api/client'
import { toastError, toastOk } from '@/stores/toast'
import BrandMark from '@/components/BrandMark.vue'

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
  <div class="auth-page">
    <div class="auth-shell">
      <header class="auth-header">
        <div class="auth-brand-row">
          <BrandMark :size="40" />
          <div class="auth-brand-copy">
            <h1 class="auth-title">法律论证标注与教学支持系统</h1>
            <p class="auth-meta">中文裁判文书说理分析 · 指南 v1.2 修订版</p>
            <router-link class="auth-landing-link" to="/welcome">首次使用？查看系统介绍 →</router-link>
          </div>
        </div>
      </header>

      <section class="auth-sheet">
        <div class="auth-switch" role="tablist" aria-label="登录或注册">
          <button
            type="button"
            class="auth-tab"
            :class="{ on: mode === 'login' }"
            :aria-pressed="mode === 'login'"
            @click="mode = 'login'"
          >
            账号登录
          </button>
          <button
            type="button"
            class="auth-tab"
            :class="{ on: mode === 'register' }"
            :aria-pressed="mode === 'register'"
            @click="mode = 'register'"
          >
            注册普通账号
          </button>
        </div>

        <form class="auth-form" @submit.prevent="submit">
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

          <button type="submit" class="btn btn-primary auth-submit" :disabled="busy">
            {{ busy ? '处理中…' : mode === 'login' ? '登录系统' : '创建普通账号' }}
          </button>
        </form>

        <p v-if="mode === 'register'" class="auth-footnote">
          注册后可在首页申请学生或标注员角色，经管理员审批生效。
        </p>
      </section>

      <details v-if="showDemoAccounts" class="demo-accounts">
        <summary>本地课程演示账号</summary>
        <p class="note">仅限本地课程演示环境，默认口令 demo1234。</p>
        <div class="demo-users">
          <button
            v-for="demo in demos"
            :key="demo.login"
            class="demo-user"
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
    </div>
  </div>
</template>

<style scoped>
.auth-page {
  min-height: calc(100vh - 96px);
  display: flex;
  align-items: center;
  justify-content: center;
  padding: 20px 0 36px;
}

.auth-shell {
  width: 100%;
  max-width: 456px;
  margin: 0 auto;
  display: flex;
  flex-direction: column;
  gap: 22px;
}

.auth-header {
  padding: 0 2px;
}

.auth-brand-row {
  display: flex;
  align-items: center;
  gap: 14px;
}

.auth-brand-copy {
  min-width: 0;
}

.auth-title {
  margin: 0;
  font-family: var(--font-serif);
  font-size: 24px;
  font-weight: 600;
  line-height: 1.32;
  color: var(--ink);
  letter-spacing: -0.01em;
}

.auth-meta {
  margin: 4px 0 0;
  font-size: 14px;
  line-height: 1.5;
  color: var(--ink-3);
}

.auth-sheet {
  background: var(--surface);
  border: 1px solid var(--line);
  border-top: 2px solid var(--accent);
  border-radius: var(--radius);
  padding: 28px 30px 30px;
  box-shadow: var(--shadow-sm);
}

.auth-switch {
  display: flex;
  gap: 24px;
  border-bottom: 1px solid var(--line);
  margin-bottom: 24px;
}

.auth-tab {
  border: 0;
  border-bottom: 2px solid transparent;
  margin-bottom: -1px;
  padding: 0 2px 11px;
  background: transparent;
  font: inherit;
  font-size: 16px;
  font-weight: 500;
  color: var(--ink-3);
  cursor: pointer;
  min-height: 40px;
  transition: color 0.14s ease, border-color 0.14s ease;
}

.auth-tab:hover {
  color: var(--ink);
}

.auth-tab.on {
  color: var(--ink);
  font-weight: 600;
  border-bottom-color: var(--accent);
}

.auth-form .fld {
  margin-bottom: 18px;
}

.auth-submit {
  width: 100%;
  min-height: 46px;
  font-size: 16px;
  margin-top: 6px;
}

.auth-footnote {
  margin: 16px 0 0;
  padding-top: 14px;
  border-top: 1px solid var(--line);
  font-size: 14px;
  color: var(--ink-3);
}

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
  align-items: baseline;
  justify-content: space-between;
  gap: 8px;
}

.demo-role {
  font-size: 14px;
  color: var(--ink-3);
}

@media (max-width: 640px) {
  .auth-page {
    min-height: auto;
    align-items: flex-start;
    padding: 4px 0 20px;
  }

  .auth-shell {
    gap: 16px;
  }

  .auth-title {
    font-size: 20px;
  }

  .auth-sheet {
    padding: 20px 18px 22px;
  }

  .auth-switch {
    margin-bottom: 18px;
  }
}
</style>
