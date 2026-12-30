<script setup lang="ts">
import { reportReadError, reportWriteError } from '@/utils/writeFeedback'
import { computed, onMounted, ref } from 'vue'
import { api } from '@/api/client'
import type { AdminUser, PageView, RoleApplication } from '@/api/types'
import { retryKey } from '@/utils/retryKey'
import PageHeader from '@/components/PageHeader.vue'
import LoadError from '@/components/LoadError.vue'
import { toastOk, toastWarn } from '@/stores/toast'
import { accountRoleLabel } from '@/utils/presentation'
import { formatDate } from '@/utils/task'

const roles = ['ADMIN', 'CREATOR', 'ANNOTATOR', 'ADJUDICATOR', 'TEACHER', 'STUDENT'] as const

const users = ref<AdminUser[]>([])
const applications = ref<RoleApplication[]>([])
const loading = ref(true)
const error = ref('')
const loaded = ref(false)
const busy = ref(false)

const createForm = ref({ loginName: '', displayName: '', password: '', roles: [] as string[] })
const resetTarget = ref<AdminUser | null>(null)
const resetPassword = ref('')
const showCreate = ref(false)
const roleTarget = ref<string | null>(null)
const roleDraft = ref<string[]>([])
const roleBaseline = ref<string[]>([])
const roleRevision = ref(0)
const userPage = ref(1)
const applicationPage = ref(1)
const pageSize = 20
const userTotal = ref(0)
const applicationTotal = ref(0)
const keyword = ref('')
const roleFilter = ref('')
const statusFilter = ref('')
const applicationState = ref('PENDING')
const requests = { create: retryKey(), roles: retryKey(), status: retryKey(), decision: retryKey() }
function configureRoles(user: AdminUser) {
  roleTarget.value = user.id
  roleRevision.value = user.revision
  roleDraft.value = [...user.roles]
  roleBaseline.value = [...user.roles]
}

const pendingView = computed(() => applicationState.value === 'PENDING')

async function load(saved = '') {
  loading.value = true
  try {
    const params = new URLSearchParams({ page: String(userPage.value), pageSize: String(pageSize) })
    if (keyword.value.trim()) params.set('keyword', keyword.value.trim())
    if (roleFilter.value) params.set('role', roleFilter.value)
    if (statusFilter.value) params.set('status', statusFilter.value)
    const [loadedUsers, loadedApplications] = await Promise.all([
      api.get<PageView<AdminUser>>(`/users?${params}`),
      api.get<PageView<RoleApplication>>(
        `/role-applications?state=${applicationState.value}&page=${applicationPage.value}&pageSize=${pageSize}`)
    ])
    users.value = loadedUsers.items
    userTotal.value = loadedUsers.total
    applications.value = loadedApplications.items
    applicationTotal.value = loadedApplications.total
    loaded.value = true
    error.value = ''
    if (saved) toastOk(saved)
  } catch (e) {
    error.value = reportReadError(e, saved)
  } finally {
    loading.value = false
  }
}

async function createUser() {
  if (busy.value) return
  busy.value = true
  try {
    const input = createForm.value
    await api.post('/users', input, { idempotencyKey: requests.create.forRequest(input) })
    requests.create.clear()
    createForm.value = { loginName: '', displayName: '', password: '', roles: [] }
    await load('账号已创建')
  } catch (e) {
    reportWriteError(e)
  } finally {
    busy.value = false
  }
}

async function saveRoles(user: AdminUser) {
  if (busy.value) return
  busy.value = true
  try {
    const input = {
      grant: roleDraft.value.filter(role => !roleBaseline.value.includes(role)),
      revoke: roleBaseline.value.filter(role => !roleDraft.value.includes(role))
    }
    const ifMatch = roleRevision.value
    await api.patch(`/users/${user.id}/roles`, input, {
      ifMatch, idempotencyKey: requests.roles.forRequest([user.id, ifMatch, input])
    })
    requests.roles.clear()
    roleTarget.value = null
    await load('角色变更已保存，历史记录保留')
  } catch (e) { reportWriteError(e) }
  finally { busy.value = false }
}

async function toggleStatus(user: AdminUser) {
  if (busy.value) return
  busy.value = true
  try {
    const input = { status: user.status === 'ACTIVE' ? 'DISABLED' : 'ACTIVE' }
    await api.patch(`/users/${user.id}/status`, input, {
      ifMatch: user.revision, idempotencyKey: requests.status.forRequest([user.id, user.revision, input])
    })
    requests.status.clear()
    await load('账号状态已更新')
  } catch (e) {
    reportWriteError(e)
  } finally {
    busy.value = false
  }
}

async function doReset() {
  if (busy.value) return
  if (!resetTarget.value || !resetPassword.value) {
    toastWarn('请输入新口令')
    return
  }
  busy.value = true
  try {
    await api.post(`/users/${resetTarget.value.id}/password-reset`, { password: resetPassword.value },
      { ifMatch: resetTarget.value.revision })
    resetTarget.value = null
    resetPassword.value = ''
    await load('口令已重置，原会话已撤销')
  } catch (e) {
    reportWriteError(e)
  } finally {
    busy.value = false
  }
}

async function decide(application: RoleApplication, decision: 'APPROVE' | 'REJECT') {
  if (busy.value) return
  busy.value = true
  try {
    await api.post(`/role-applications/${application.id}/decision`, { decision }, {
      ifMatch: application.revision,
      idempotencyKey: requests.decision.forRequest([application.id, application.revision, decision])
    })
    requests.decision.clear()
    if (applications.value.length === 1 && applicationPage.value > 1) applicationPage.value--
    await load(decision === 'APPROVE' ? '已批准' : '已拒绝')
  } catch (e) {
    reportWriteError(e)
  } finally {
    busy.value = false
  }
}

onMounted(load)
</script>

<template>
  <PageHeader
    title="用户与角色"
    :breadcrumbs="[{ label: '首页', to: '/' }, { label: '系统管理' }, { label: '用户与角色' }]"
  >
    <template #actions>
      <button type="button" class="btn btn-primary sm" @click="showCreate = !showCreate">创建账号</button>
      <button type="button" class="btn btn-ghost sm" :disabled="loading" @click="load()">刷新</button>
    </template>
  </PageHeader>

  <LoadError :error="error" :stale="loaded" :loading="loading" @retry="load" />

  <div v-if="loading" class="empty">加载中…</div>
  <template v-else-if="!error || loaded">
    <section class="card">
      <div class="card-head">
        <h2>{{ pendingView ? '待审批角色申请' : '角色审批历史' }}</h2>
        <span class="spacer"></span>
        <label class="fld inline">申请状态
          <select v-model="applicationState" @change="applicationPage = 1; load()">
            <option value="PENDING">待审批</option>
            <option value="APPROVED">已批准</option>
            <option value="REJECTED">已拒绝</option>
          </select>
        </label>
      </div>
      <p v-if="applications.length === 0" class="pending-empty">{{ pendingView ? '没有待审批的申请。' : '没有符合条件的审批记录。' }}</p>
      <div v-else class="table-wrap">
        <table class="tbl">
          <thead><tr><th>账号</th><th>申请角色</th><th>理由</th><th>提交时间</th><th>操作</th></tr></thead>
          <tbody>
            <tr v-for="application in applications" :key="application.id">
              <td>
                <b>{{ application.applicantName ?? users.find((u) => u.id === application.userId)?.displayName ?? application.userId }}</b>
                <p class="note">{{ application.applicantRoles?.map(accountRoleLabel).join(' · ') || '普通用户' }}</p>
              </td>
              <td><span class="pill pill-role">{{ accountRoleLabel(application.requestedRole) }}</span></td>
              <td class="small">{{ application.reason || '—' }}</td>
              <td class="note">{{ formatDate(application.createdAt) }}</td>
              <td>
                <div v-if="application.state === 'PENDING'" class="row tight">
                  <button type="button" class="btn-mini btn-mini-ok" :disabled="busy || loading || !!error" @click="decide(application, 'APPROVE')">批准</button>
                  <button type="button" class="btn-mini btn-mini-danger" :disabled="busy || loading || !!error" @click="decide(application, 'REJECT')">拒绝</button>
                </div>
                <span v-else class="note">{{ formatDate(application.decidedAt) }}</span>
              </td>
            </tr>
          </tbody>
        </table>
      </div>
      <nav v-if="applicationTotal > pageSize" class="row tight mt-sm" aria-label="角色申请分页">
        <button type="button" class="btn-mini" :disabled="applicationPage === 1" @click="applicationPage--; load()">上一页</button>
        <span class="note">{{ applicationPage }} / {{ Math.ceil(applicationTotal / pageSize) }}</span>
        <button type="button" class="btn-mini" :disabled="applicationPage * pageSize >= applicationTotal" @click="applicationPage++; load()">下一页</button>
      </nav>
    </section>

    <section v-if="showCreate" class="card">
      <div class="card-head"><h2>创建账号</h2></div>
      <div class="form-grid">
        <label class="fld">账号<input v-model="createForm.loginName" placeholder="登录名" /></label>
        <label class="fld">显示名称<input v-model="createForm.displayName" /></label>
        <label class="fld">初始口令<input v-model="createForm.password" type="password" placeholder="至少 8 位" /></label>
        <fieldset class="role-picker"><legend>初始角色</legend>
          <label v-for="role in roles" :key="role" class="chk">
            <input v-model="createForm.roles" type="checkbox" :value="role" />{{ accountRoleLabel(role) }}
          </label>
        </fieldset>
      </div>
      <button type="button" class="btn btn-primary sm" :disabled="busy || loading || !!error" @click="createUser">创建账号</button>
    </section>

    <section class="card">
      <div class="card-head">
        <h2>账号列表</h2>
        <span class="spacer"></span>
        <span class="note">共 {{ userTotal }} 个账号</span>
      </div>
      <form class="row tight mb account-search" @submit.prevent="userPage = 1; load()">
        <label class="fld inline">账号或姓名 <input v-model="keyword" type="search" placeholder="输入账号或姓名…" /></label>
        <label class="fld inline">角色
          <select v-model="roleFilter"><option value="">全部</option>
            <option v-for="role in roles" :key="role" :value="role">{{ accountRoleLabel(role) }}</option>
          </select>
        </label>
        <label class="fld inline">账号状态
          <select v-model="statusFilter"><option value="">全部</option><option value="ACTIVE">启用</option><option value="DISABLED">已停用</option></select>
        </label>
        <button class="btn btn-ghost sm" type="submit">查询</button>
      </form>
      <div class="table-wrap">
        <table class="tbl">
          <thead>
            <tr><th>显示名</th><th>账号</th><th>状态</th><th>角色授权</th><th style="width: 286px">操作</th></tr>
          </thead>
          <tbody>
            <tr v-for="user in users" :key="user.id">
              <td class="person-name"><b>{{ user.displayName }}</b></td>
              <td class="person-name mono">{{ user.loginName }}</td>
              <td>
                <span :class="user.status === 'ACTIVE' ? 'chip chip-ok' : 'chip chip-bad'">
                  {{ user.status === 'ACTIVE' ? '启用' : '已停用' }}
                </span>
              </td>
              <td>
                <div class="row tight">
                  <span v-for="role in user.roles" :key="role" class="pill pill-role">{{ accountRoleLabel(role) }}</span>
                  <span v-if="!user.roles.length" class="note">普通用户</span>
                </div>
                <fieldset v-if="roleTarget === user.id" class="role-picker mt">
                  <legend>{{ user.displayName }} · 角色配置</legend>
                  <label v-for="role in roles" :key="role" class="chk">
                    <input v-model="roleDraft" type="checkbox" :value="role" :disabled="busy" />
                    {{ accountRoleLabel(role) }}
                  </label>
                  <p class="note">保存后立即生效，不影响历史记录。</p>
                  <button type="button" class="btn btn-primary" :disabled="busy || loading || !!error" @click="saveRoles(user)">保存角色变更</button>
                  <button type="button" class="btn" :disabled="busy" @click="roleTarget = null">取消配置</button>
                </fieldset>
              </td>
              <td>
                <div class="row tight">
                  <button type="button" class="btn-mini" :disabled="busy || loading || !!error" @click="configureRoles(user)">配置角色</button>
                  <button type="button" class="btn-mini" :disabled="busy || loading || !!error" @click="resetTarget = user; resetPassword = ''">重置口令</button>
                  <span class="action-sep" aria-hidden="true"></span>
                  <button
                    type="button"
                    class="btn-mini"
                    :class="user.status === 'ACTIVE' ? 'btn-mini-danger' : 'btn-mini-ok'"
                    :disabled="busy || loading || !!error"
                    @click="toggleStatus(user)"
                  >
                    {{ user.status === 'ACTIVE' ? '停用' : '启用' }}
                  </button>
                </div>
                <div v-if="resetTarget?.id === user.id" class="row tight mt-sm">
                  <input aria-label="新口令" v-model="resetPassword" type="password" class="btn-mini" placeholder="新口令（至少 8 位）" style="width: 150px" />
                  <button type="button" class="btn-mini btn-mini-ok" :disabled="busy || loading || !!error" @click="doReset">确认</button>
                  <button type="button" class="btn-mini" @click="resetTarget = null">取消</button>
                </div>
              </td>
            </tr>
          </tbody>
        </table>
      </div>
      <nav v-if="userTotal > pageSize" class="row tight mt-sm" aria-label="账号列表分页">
        <button type="button" class="btn-mini" :disabled="userPage === 1" @click="userPage--; load()">上一页</button>
        <span class="note">{{ userPage }} / {{ Math.ceil(userTotal / pageSize) }}</span>
        <button type="button" class="btn-mini" :disabled="userPage * pageSize >= userTotal" @click="userPage++; load()">下一页</button>
      </nav>
    </section>
  </template>
</template>

<style scoped>
.pending-empty {
  margin: 0;
  padding: 6px 0;
  font-size: 16px;
  color: var(--ink-3);
}

.account-search {
  align-items: center;
  gap: 10px 14px;
}

.account-search input[type='search'] {
  width: 200px;
}
</style>
