import { getCurrentInstance, inject, onBeforeUnmount, onMounted, provide, ref, type InjectionKey, type Ref } from 'vue'
import type { Router } from 'vue-router'

const leaveMessage = '当前有未保存修改、尚未添加的关系或待确认操作。离开可能丢失当前状态，确认离开？'
const logoutKey: InjectionKey<{ editors: Set<Ref<boolean>>; loggingOut: Ref<boolean> }> = Symbol('logout')

/** 由 App 在注销会话前询问当前页面。仅本次已确认的登录页跳转免于再次询问。 */
export function useLogoutGuard() {
  const editors = new Set<Ref<boolean>>()
  const loggingOut = ref(false)
  provide(logoutKey, { editors, loggingOut })
  function confirmLogout() {
    return !Array.from(editors).some(editor => editor.value) || window.confirm(leaveMessage)
  }
  return { loggingOut, confirmLogout }
}

/** 确认只控制是否离开；取消时不保存、不重载，也不修改任何编辑状态。 */
export function useUnsavedChanges(hasChanges: Ref<boolean>) {
  const logout = inject(logoutKey, null)
  logout?.editors.add(hasChanges)
  const router = getCurrentInstance()?.appContext.config.globalProperties.$router as Router | undefined
  const removeGuard = router?.beforeEach((to, from) => {
    if (to.fullPath === from.fullPath || !hasChanges.value) return true
    if (logout?.loggingOut.value) return to.name === 'login'
    return window.confirm(leaveMessage)
  })
  function beforeUnload(event: BeforeUnloadEvent) {
    if (!hasChanges.value) return
    event.preventDefault()
    event.returnValue = ''
  }
  onMounted(() => window.addEventListener('beforeunload', beforeUnload))
  onBeforeUnmount(() => {
    logout?.editors.delete(hasChanges)
    removeGuard?.()
    window.removeEventListener('beforeunload', beforeUnload)
  })
}
