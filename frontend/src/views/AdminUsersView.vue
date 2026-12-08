<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { api, errorMessage } from '@/api/client'
import type { AdminUser, RoleApplication } from '@/api/types'
import { toastError, toastOk, toastWarn } from '@/stores/toast'
import { formatDate } from '@/utils/task'

const roles = ['ADMIN', 'CREATOR', 'ANNOTATOR', 'ADJUDICATOR', 'TEACHER', 'STUDENT'] as const

const users = ref<AdminUser[]>([])
const applications = ref<RoleApplication[]>([])
const loading = ref(true)
const busy = ref(false)

const createForm = ref({ loginName: '', displayName: '', password: '', roles: [] as string[] })
const resetTarget = ref<string | null>(null)
const resetPassword = ref('')

const pending = computed(() => applications.value.filter((application) => application.state === 'PENDING'))

async function load() {
  loading.value = true
  try {
    users.value = await api.get<AdminUser[]>('/admin/users')
    applications.value = await api.get<RoleApplication[]>('/admin/role-applications')
  } catch (e) {
    toastError(errorMessage(e))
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

async function changeRoles(user: AdminUser, role: string, grant: boolean) {
  busy.value = true
  try {
    await api.patch(`/admin/users/${user.id}/roles`, grant ? { grant: [role], revoke: [] } : { grant: [], revoke: [role] })
    toastOk(grant ? '角色已授予' : '角色已撤销（历史数据保留）')
    await load()
  } catch (e) {
    toastError(errorMessage(e))
  } finally {
    busy.value = false
  }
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
  <div class="page-head">
    <h1>用户与角色</h1>
    <p>
      管理员负责账号与角色，但不会因管理员身份自动获得任务、标注或学生数据的访问资格。
      撤销角色立即收回对应入口，不删除任何历史记录。
    </p>
  </div>

  <div v-if="loading" class="empty">加载中…</div>
  <template v-else>
    <div class="card">
      <div class="card-head">
        <h2>待审批角色申请</h2>
        <span class="spacer"></span>
        <span class="note">{{ pending.length }} 条</span>
      </div>
      <div class="card-body">
        <div v-if="pending.length === 0" class="empty">没有待审批的申请。</div>
        <table v-else class="tbl">
          <thead><tr><th>账号</th><th>申请角色</th><th>理由</th><th>提交时间</th><th>操作</th></tr></thead>
          <tbody>
            <tr v-for="application in pending" :key="application.id">
              <td class="mono">{{ users.find((u) => u.id === application.userId)?.loginName ?? application.userId }}</td>
              <td>{{ application.requestedRole }}</td>
              <td class="small">{{ application.reason || '—' }}</td>
              <td class="note">{{ formatDate(application.createdAt) }}</td>
              <td>
                <button class="btn-mini" :disabled="busy" @click="decide(application, 'APPROVE')">批准</button>
                <button class="btn-mini" :disabled="busy" @click="decide(application, 'REJECT')">拒绝</button>
              </td>
            </tr>
          </tbody>
        </table>
      </div>
    </div>

    <div class="card">
      <div class="card-head"><h2>创建账号</h2></div>
      <div class="card-body">
        <div class="form-grid">
          <label class="fld">账号<input v-model="createForm.loginName" placeholder="登录名" /></label>
          <label class="fld">显示名称<input v-model="createForm.displayName" /></label>
          <label class="fld">初始口令<input v-model="createForm.password" type="password" placeholder="至少 8 位" /></label>
          <label class="fld">
            初始角色
            <select v-model="createForm.roles" multiple size="3">
              <option v-for="role in roles" :key="role" :value="role">{{ role }}</option>
            </select>
          </label>
        </div>
        <button class="btn btn-primary sm" :disabled="busy" @click="createUser">创建账号</button>
      </div>
    </div>

    <div class="card">
      <div class="card-head"><h2>账号列表</h2></div>
      <div class="card-body">
        <table class="tbl">
          <thead>
            <tr><th>显示名</th><th>账号</th><th>状态</th><th>角色</th><th style="width: 300px">操作</th></tr>
          </thead>
          <tbody>
            <tr v-for="user in users" :key="user.id">
              <td>{{ user.displayName }}</td>
              <td class="mono">{{ user.loginName }}</td>
              <td>
                <span :class="user.status === 'ACTIVE' ? 'chip chip-ok' : 'chip chip-bad'">{{ user.status }}</span>
              </td>
              <td>
                <label v-for="role in roles" :key="role" class="chk" style="display: inline-flex; margin-right: 8px; font-size: 11.5px">
                  <input
                    type="checkbox"
                    :checked="user.roles.includes(role)"
                    :disabled="busy"
                    @change="changeRoles(user, role, ($event.target as HTMLInputElement).checked)"
                  />
                  {{ role }}
                </label>
              </td>
              <td>
                <div class="row tight">
                  <button class="btn-mini" :disabled="busy" @click="toggleStatus(user)">
                    {{ user.status === 'ACTIVE' ? '停用' : '启用' }}
                  </button>
                  <button class="btn-mini" :disabled="busy" @click="resetTarget = user.id">重置口令</button>
                </div>
                <div v-if="resetTarget === user.id" class="row tight mt-sm">
                  <input v-model="resetPassword" type="password" class="btn-mini" placeholder="新口令（至少 8 位）" style="width: 160px" />
                  <button class="btn-mini" :disabled="busy" @click="doReset">确认</button>
                  <button class="btn-mini" @click="resetTarget = null">取消</button>
                </div>
              </td>
            </tr>
          </tbody>
        </table>
      </div>
    </div>
  </template>
</template>
