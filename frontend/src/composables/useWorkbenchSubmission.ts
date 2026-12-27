import { computed, ref, type Ref } from 'vue'
import { errorMessage } from '@/api/client'
import { toastError, toastOk, toastWarn } from '@/stores/toast'
import { retryKey } from '@/utils/retryKey'
import { isWriteUncertain } from '@/utils/writeOutcome'

type Version = { revision: number; segVersionId?: string | null }

/** 提交回执与随后的读取分开处理。草稿已有历史提交不代表本修订已经提交。 */
export function useWorkbenchSubmission(
  busy: Ref<boolean>, current: Ref<Version | null>, success: string, refresh: () => Promise<void>
) {
  const key = retryKey()
  const version = computed(() => JSON.stringify([current.value?.segVersionId, current.value?.revision]))
  const submittedVersion = ref('')
  const submitted = computed(() => submittedVersion.value === version.value)
  const refreshError = ref('')
  const uncertain = ref(false)
  const sending = ref(false)
  const pending = computed(() => sending.value || uncertain.value)

  async function reload() {
    try {
      await refresh()
      refreshError.value = ''
    } catch (error) {
      refreshError.value = errorMessage(error)
      toastWarn(success + '，刷新失败，请重新加载')
    }
  }

  async function retryRefresh() {
    if (busy.value || !refreshError.value) return
    busy.value = true
    try {
      await reload()
    } finally {
      busy.value = false
    }
  }

  async function submit(write: (idempotencyKey: string) => Promise<unknown>) {
    if (busy.value || submitted.value || refreshError.value) return
    const sentVersion = version.value
    busy.value = true
    sending.value = true
    try {
      try {
        await write(key.forRequest(sentVersion))
      } catch (error) {
        // 重试被拒绝也不能证明之前丢失回执的请求没有生效。
        uncertain.value ||= isWriteUncertain(error)
        if (uncertain.value) toastWarn('提交结果待确认，请使用原提交按钮重试。' + errorMessage(error))
        else toastError(errorMessage(error))
        return
      }
      submittedVersion.value = sentVersion
      key.clear()
      uncertain.value = false
      sending.value = false
      toastOk(success)
      await reload()
    } finally {
      sending.value = false
      busy.value = false
    }
  }

  return { submitted, uncertain, pending, refreshError, retryRefresh, submit }
}
