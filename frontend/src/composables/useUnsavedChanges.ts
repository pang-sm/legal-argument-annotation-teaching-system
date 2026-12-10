import { getCurrentInstance, onBeforeUnmount, onMounted, type Ref } from 'vue'
import type { Router } from 'vue-router'

/** 确认只控制是否离开；取消时不保存、不重载，也不修改任何编辑状态。 */
export function useUnsavedChanges(hasChanges: Ref<boolean>) {
  const router = getCurrentInstance()?.appContext.config.globalProperties.$router as Router | undefined
  const removeGuard = router?.beforeEach((to, from) => {
    if (to.fullPath === from.fullPath || !hasChanges.value) return true
    return window.confirm('当前有未保存修改、尚未添加的关系或待确认操作。离开可能丢失当前状态，确认离开？')
  })
  function beforeUnload(event: BeforeUnloadEvent) {
    if (!hasChanges.value) return
    event.preventDefault()
    event.returnValue = ''
  }
  onMounted(() => window.addEventListener('beforeunload', beforeUnload))
  onBeforeUnmount(() => {
    removeGuard?.()
    window.removeEventListener('beforeunload', beforeUnload)
  })
}
