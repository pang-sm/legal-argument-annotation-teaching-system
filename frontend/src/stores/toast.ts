import { reactive } from 'vue'

export interface Toast {
  id: number
  message: string
  kind: 'info' | 'ok' | 'warn' | 'error'
  count?: number
}

export const toasts = reactive<Toast[]>([])

let seq = 0
const timers = new Map<number, number>()
const MAX_TRANSIENT_STACK = 4

function scheduleDismiss(id: number, kind: Toast['kind']) {
  const prev = timers.get(id)
  if (prev !== undefined) window.clearTimeout(prev)
  const handle = window.setTimeout(() => {
    dismissToast(id)
  }, kind === 'error' ? 6000 : 3500)
  timers.set(id, handle)
}

export function dismissToast(id: number) {
  const timer = timers.get(id)
  if (timer !== undefined) {
    window.clearTimeout(timer)
    timers.delete(id)
  }
  const index = toasts.findIndex((t) => t.id === id)
  if (index >= 0) toasts.splice(index, 1)
}

export function notify(message: string, kind: Toast['kind'] = 'info') {
  const normalized = message.trim() || message
  const existing = toasts.find((t) => t.kind === kind && t.message === normalized)
  if (existing) {
    existing.count = (existing.count ?? 1) + 1
    scheduleDismiss(existing.id, kind)
    return
  }
  if (toasts.length >= MAX_TRANSIENT_STACK) {
    const evictable = toasts.find((t) => t.kind === 'info' || t.kind === 'ok')
    if (evictable) dismissToast(evictable.id)
  }
  const id = ++seq
  toasts.push({ id, message: normalized, kind, count: 1 })
  scheduleDismiss(id, kind)
}

export const toastOk = (message: string) => notify(message, 'ok')
export const toastError = (message: string) => notify(message, 'error')
export const toastWarn = (message: string) => notify(message, 'warn')
