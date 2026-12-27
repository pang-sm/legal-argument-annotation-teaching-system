import { ref } from 'vue'
import { api, errorMessage } from '@/api/client'
import { toastError, toastOk, toastWarn } from '@/stores/toast'
import { isWriteUncertain } from '@/utils/writeOutcome'

interface Write {
  path: string
  body: Record<string, unknown>
  revision?: number
  success: string
  committed?: () => void
  refresh: () => Promise<void>
  invalidate?: () => void
}

/** Reuse an operation key only for the exact request whose response was lost. */
export function useAdjudicationWrite() {
  const busy = ref(false)
  const error = ref('')
  const uncertain = ref(false)
  const pending = new Map<string, string>()

  async function write(request: Write) {
    if (busy.value || error.value) return
    const { path, body, revision, success, committed, refresh, invalidate } = request
    const fingerprint = JSON.stringify([path, revision, body])
    const key = pending.get(fingerprint) ?? crypto.randomUUID()
    busy.value = true
    try {
      try {
        await api.post(path, body, { ifMatch: revision, idempotencyKey: key })
      } catch (e) {
        if (pending.has(fingerprint) || isWriteUncertain(e)) {
          uncertain.value = true
          pending.set(fingerprint, key)
          invalidate?.()
          toastWarn('写入结果尚未确认，请刷新核对或使用原内容重试。' + errorMessage(e))
        } else {
          toastError(errorMessage(e))
        }
        return
      }
      if (pending.delete(fingerprint)) uncertain.value = pending.size > 0
      invalidate?.()
      committed?.()
      try {
        await refresh()
      } catch (e) {
        error.value = '操作已保存，但刷新失败。请重新加载，无需重复提交。' + errorMessage(e)
        toastWarn(error.value)
        return
      }
      toastOk(success)
    } finally {
      busy.value = false
    }
  }

  return { busy, error, uncertain, write }
}
