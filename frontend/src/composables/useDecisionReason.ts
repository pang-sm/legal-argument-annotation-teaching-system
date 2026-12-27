import { computed, ref, type Ref } from 'vue'
import { toastWarn } from '@/stores/toast'

interface Entry {
  text: string
  target?: string
}

/** An input belongs to one stage. After a failed attempt it stays bound to the
 * same operation until explicitly edited. Object identity also handles A→B→A. */
export function useDecisionReason(stage: Ref<string>) {
  const entries = ref<Record<string, Entry>>({})
  const reasonInput = computed({
    get: () => entries.value[stage.value]?.text ?? '',
    set: (text: string) => { entries.value[stage.value] = { text } }
  })
  const reasonDirty = computed(() => Object.values(entries.value).some(entry => entry.text.trim()))

  function takeReason(target: string, optionalExplanation?: string) {
    const key = stage.value
    const entry = entries.value[key]
    const text = entry?.text.trim()
    if (entry?.target && entry.target !== target) {
      toastWarn('这条理由关联上一次操作，请为新目标重新填写或清空理由')
      return
    }
    if (!text && !optionalExplanation) {
      toastWarn('请填写本次裁定理由')
      return
    }
    if (entry && text) entry.target = target
    return {
      reason: text || optionalExplanation,
      committed() {
        if (entries.value[key] === entry) delete entries.value[key]
      }
    }
  }

  return { reasonInput, reasonDirty, takeReason }
}
