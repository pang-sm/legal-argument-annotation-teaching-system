import { errorMessage } from '@/api/client'
import { toastError, toastWarn } from '@/stores/toast'
import { isWriteUncertain } from '@/utils/writeOutcome'

export function reportWriteError(error: unknown) {
  if (isWriteUncertain(error)) toastWarn('写入结果待确认，请核对后再重试。' + errorMessage(error))
  else toastError(errorMessage(error))
}

export function reportReadError(error: unknown, saved = '') {
  const detail = errorMessage(error)
  const message = saved ? saved + '，但刷新失败，请重试加载。' + detail : detail
  if (saved) toastWarn(message)
  else toastError(message)
  return message
}
