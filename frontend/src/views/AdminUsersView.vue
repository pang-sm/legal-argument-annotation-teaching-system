<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { api, errorMessage } from '@/api/client'
import type { AdminUser, RoleApplication } from '@/api/types'
import PageHeader from '@/components/PageHeader.vue'
import LoadError from '@/components/LoadError.vue'
import { toastError, toastOk, toastWarn } from '@/stores/toast'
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
const resetTarget = ref<string | null>(null)
const resetPassword = ref('')
const showCreate = ref(false)
const roleTarget = ref<string | null>(null)
const roleDraft = ref<string[]>([])
const roleBaseline = ref<string[]>([])
function configureRoles(user: AdminUser) {
  roleTarget.value = user.id
  roleDraft.value = [...user.roles]
  roleBaseline.value = [...user.roles]
}

const pending = computed(() => applications.value.filter((application) => application.state === 'PENDING'))

async function load() {
  loading.value = true
  try {
    const loadedUsers = await api.get<AdminUser[]>('/admin/users')
    const loadedApplications = await api.get<RoleApplication[]>('/admin/role-applications')
    users.value = loadedUsers
    applications.value = loadedApplications
    loaded.value = true
    error.value = ''
  } catch (e) {
    error.value = errorMessage(e)
    toastError(error.value)
  } finally {
    loading.value = false
  }
}

async function createUser() {
  busy.value = true
  try {
    await api.post('/admin/users', createForm.value)
    toastOk('账号已创建')
    createForm.value = { loginName: '', displayName: '', password: '', roles: [] }
    await load()
  } catch (e) {
    toastError(errorMessage(e))
  } finally {
    busy.value = false
  }
}

async function saveRoles(user: AdminUser) {
  busy.value = true
  try {
    await api.patch(`/admin/users/${user.id}/roles`, {
      grant: roleDraft.value.filter(role => !roleBaseline.value.includes(role)),
      revoke: roleBaseline.value.filter(role => !roleDraft.value.includes(role))
    })
    roleTarget.value = null
    toastOk('角色变更已保存，历史记录保留')
    await load()
  } catch (e) { toastError(errorMessage(e)) }
  finally { busy.value = false }
}

async function toggleStatus(user: AdminUser) {
  busy.value = true
  try {
    await api.patch(`/admin/users/${user.id}/status`, {
      status: user.status === 'ACTIVE' ? 'DISABLED' : 'ACTIVE'
    })
    toastOk('账号状态已更新')
    await load()
  } catch (e) {
    toastError(errorMessage(e))
  } finally {
    busy.value = false
  }
}

async function doReset() {
  if (!resetTarget.value || !resetPassword.value) {
    toastWarn('请输入新口令')
    return
  }
  busy.value = true
  try {
    await api.post(`/admin/users/${resetTarget.value}/password-reset`, { password: resetPassword.value })
    toastOk('口令已重置，原会话已撤销')
    resetTarget.value = null
    resetPassword.value = ''
  } catch (e) {
    toastError(errorMessage(e))
  } finally {
    busy.value = false
  }
}

async function decide(application: RoleApplication, decision: 'APPROVE' | 'REJECT') {
  busy.value = true
  try {
    await api.post(`/admin/role-applications/${application.id}/decision`, { decision })
    toastOk(decision === 'APPROVE' ? '已批准' : '已拒绝')
    await load()
  } catch (e) {
    toastError(errorMessage(e))
  } finally {
    busy.value = false
  }
}

onMounted(load)
</script>

<template>
  <PageHeader
    title="用户与角色"
    subtitle="维护账号状态与角色授权；撤销角色立即收回对应入口，历史记录保留。"
    :breadcrumbs="[{ label: '首页', to: '/' }, { label: '系统管理' }, { label: '用户与角色' }]"
  >
    <template #actions>
      <button type="button" class="btn btn-primary sm" @click="showCreate = !showCreate">创建账号</button>
      <button type="button" class="btn btn-ghost sm" :disabled="loading" @click="load">刷新</button>
    </template>
  </PageHeader>

  <LoadError :error="error" :stale="loaded" :loading="loading" @retry="load" />

  <div v-if="loading" class="empty">加载中…</div>
  <template v-else-if="!error || loaded">
    <section class="card">
      <div class="card-head">
        <h2>待审批角色申请</h2>
        <span class="spacer"></span>
        <span v-if="pending.length" class="pill pill-demo">{{ pending.length }} 条待审</span>
      </div>
      <p v-if="pending.length === 0" class="pending-empty">没有待审批的申请。</p>
      <div v-else class="table-wrap">
        <table class="tbl">
          <thead><tr><th>账号</th><th>申请角色</th><th>理由</th><th>提交时间</th><th>操作</th></tr></thead>
          <tbody>
            <tr v-for="application in pending" :key="application.id">
              <td class="mono">{{ users.find((u) => u.id === application.userId)?.loginName ?? application.userId }}</td>
              <td><span class="pill pill-role">{{ accountRoleLabel(application.requestedRole) }}</span></td>
              <td class="small">{{ application.reason || '—' }}</td>
              <td class="note">{{ formatDate(application.createdAt) }}</td>
              <td>
                <div class="row tight">
                  <button type="button" class="btn-mini btn-mini-ok" :disabled="busy || loading || !!error" @click="decide(application, 'APPROVE')">批准</button>
                  <button type="button" class="btn-mini btn-mini-danger" :disabled="busy || loading || !!error" @click="decide(application, 'REJECT')">拒绝</button>
                </div>
              </td>
            </tr>
          </tbody>
        </table>
      </div>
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
        <span class="note">共 {{ users.length }} 个账号</span>
      </div>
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
                  <p class="note">保存后授予或撤销对应访问权限，历史记录保留。</p>
                  <button type="button" class="btn btn-primary" :disabled="busy || loading || !!error" @click="saveRoles(user)">保存角色变更</button>
                  <button type="button" class="btn" :disabled="busy" @click="roleTarget = null">取消配置</button>
                </fieldset>
              </td>
              <td>
                <div class="row tight">
                  <button type="button" class="btn-mini" :disabled="busy || loading || !!error" @click="configureRoles(user)">配置角色</button>
                  <button
                    type="button"
                    class="btn-mini"
                    :class="user.status === 'ACTIVE' ? 'btn-mini-danger' : 'btn-mini-ok'"
                    :disabled="busy || loading || !!error"
                    @click="toggleStatus(user)"
                  >
                    {{ user.status === 'ACTIVE' ? '停用' : '启用' }}
                  </button>
                  <button type="button" class="btn-mini" :disabled="busy || loading || !!error" @click="resetTarget = user.id">重置口令</button>
                </div>
                <div v-if="resetTarget === user.id" class="row tight mt-sm">
                  <input aria-label="新口令" v-model="resetPassword" type="password" class="btn-mini" placeholder="新口令（至少 8 位）" style="width: 150px" />
                  <button type="button" class="btn-mini btn-mini-ok" :disabled="busy || loading || !!error" @click="doReset">确认</button>
                  <button type="button" class="btn-mini" @click="resetTarget = null">取消</button>
                </div>
              </td>
            </tr>
          </tbody>
        </table>
      </div>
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
</style>
