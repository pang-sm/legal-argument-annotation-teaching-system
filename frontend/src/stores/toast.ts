import { reactive } from 'vue'

export interface Toast {
  id: number
  message: string
  kind: 'info' | 'ok' | 'warn' | 'error'
}

export const toasts = reactive<Toast[]>([])

let seq = 0

export function notify(message: string, kind: Toast['kind'] = 'info') {
  const id = ++seq
  toasts.push({ id, message, kind })
  window.setTimeout(() => {
    const index = toasts.findIndex((t) => t.id === id)
    if (index >= 0) toasts.splice(index, 1)
  }, kind === 'error' ? 6000 : 3500)
}

export const toastOk = (message: string) => notify(message, 'ok')
export const toastError = (message: string) => notify(message, 'error')
export const toastWarn = (message: string) => notify(message, 'warn')
