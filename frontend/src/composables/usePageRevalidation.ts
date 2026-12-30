import { computed, onBeforeUnmount, onMounted, ref, watch, type Ref } from 'vue'

export const revalidateEvent = 'lawarg:revalidate'
export const permissionChanged = '访问权限已变化，已暂停写入。请保留本地内容并核对权限。'
export const versionChanged = '版本已变化，已暂停写入。请保留本地内容并重新加载。'

// 读取期间允许继续编辑。仅在请求仍属于当前页面和同一次编辑时执行返回的更新。
type Check = () => Promise<string | (() => void) | undefined>

export function usePageRevalidation(loading: Ref<boolean>, check: Check) {
  const writing = ref(false)
  const blocked = ref('')
  const busy = computed({
    get: () => writing.value || !!blocked.value,
    set: (value: boolean) => { writing.value = value }
  })
  let generation = 0
  let checking = false
  function invalidate() {
    generation++
    checking = false
  }
  watch([loading, writing], () => {
    invalidate()
    if (loading.value) blocked.value = ''
  }, { flush: 'sync' })

  async function revalidate(event: Event) {
    if ((event as CustomEvent).detail === false) {
      invalidate()
      blocked.value = '会话未核实，已暂停写入。请检查网络和登录状态。'
      return
    }
    if (loading.value || writing.value || checking) return
    checking = true
    const current = ++generation
    try {
      const result = await check()
      if (current !== generation) return
      if (typeof result === 'function') result()
      blocked.value = typeof result === 'string' ? result : ''
    } catch (error) {
      if (current !== generation) return
      const status = (error as { status?: number })?.status
      blocked.value = status === 401 || status === 403 || status === 404
        ? permissionChanged : '无法核实当前版本，已暂停写入。请检查网络后重新切回此页。'
    } finally {
      if (current === generation) checking = false
    }
  }

  onMounted(() => window.addEventListener(revalidateEvent, revalidate))
  onBeforeUnmount(() => {
    invalidate()
    window.removeEventListener(revalidateEvent, revalidate)
  })
  return { busy, blocked, writing }
}
