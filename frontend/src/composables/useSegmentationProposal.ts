import { computed, ref, type Ref } from 'vue'
import { api, errorMessage } from '@/api/client'
import type { ProposalView, TaskView } from '@/api/types'
import { toastError, toastOk, toastWarn } from '@/stores/toast'
import { punctuationPositions, sliceCp } from '@/utils/codepoints'
import { isWriteUncertain } from '@/utils/writeOutcome'
import { useWorkbenchSubmission } from './useWorkbenchSubmission'

type PendingProposalWrite = { revision: number; key: string }

/** 个人切割提案独立保存，阶段切换不重建状态，也不清除结构化草稿的修改。 */
export function useSegmentationProposal(taskId: string, task: Ref<TaskView | null>, busy: Ref<boolean>, onSubmitted: () => Promise<void>) {
  const proposal = ref<ProposalView | null>(null)
  const spans = ref<{ startCp: number; endCp: number }[]>([])
  const selectedSpanIndex = ref<number | null>(null)
  const splitMode = ref(false)
  const history = ref<{ spans: typeof spans.value; index: number | null; dirty: boolean }[]>([])
  const canUndo = computed(() => canEditProposal.value && history.value.length > 0)
  function remember() {
    history.value.push({ spans: spans.value.slice(), index: selectedSpanIndex.value, dirty: proposalDirty.value })
    if (history.value.length > 50) history.value.shift()
  }

  function undoSplit() {
    if (!canUndo.value) return
    const last = history.value.pop()!
    spans.value = last.spans
    selectedSpanIndex.value = last.index
    proposalDirty.value = last.dirty
    splitMode.value = false
  }

  const proposalDirty = ref(false)
  const saveError = ref('')
  const saveConflict = ref(false)
  const saveUncertain = ref(false)
  const revisionUncertain = ref(false)
  const submission = useWorkbenchSubmission(busy, proposal, '切割提案已提交，等待指定裁定者确认统一切割', async () => {
    await loadProposal()
    await onSubmitted()
  })
  let revisionWrite: PendingProposalWrite | undefined
  const reasonText = computed(() => proposal.value?.reasonText ?? '')
  const canWrite = computed(() => Boolean(task.value?.canAnnotate && proposal.value) && !busy.value && !submission.refreshError.value)
  const canReviseProposal = computed(() => canWrite.value && proposal.value?.state === 'SUBMITTED' && !!proposal.value.feedback)
  const openProposal = computed(() => canWrite.value && proposal.value?.state !== 'SUBMITTED' && !submission.submitted.value)
  const canEditProposal = computed(() => openProposal.value && !submission.uncertain.value)
  const submissionBlock = computed(() => proposalDirty.value || !proposal.value?.revision || saveError.value ? '请先保存切割提案' : '')
  const canSubmitProposal = computed(() => openProposal.value && !submissionBlock.value)

  async function loadProposal() {
    const data = await api.get<ProposalView & { revision: number }>(
      `/tasks/${taskId}/segmentation-proposals/me`
    )
    history.value = []
    proposal.value = data
    if (data.spans.length > 0) {
      spans.value = data.spans.map((span) => ({ startCp: span.startCp, endCp: span.endCp }))
    } else {
      spans.value = [{ startCp: 0, endCp: data.reasonLengthCp }]
    }
    if (selectedSpanIndex.value === null || selectedSpanIndex.value >= spans.value.length) selectedSpanIndex.value = 0
    proposalDirty.value = false
  }

  // ---------------------------------------------------------------- 切割

  function spanText(startCp: number, endCp: number): string {
    return sliceCp(reasonText.value, startCp, endCp)
  }

  function spanLength(startCp: number, endCp: number): number {
    return endCp - startCp
  }

  const splitCandidates = computed(() => {
    if (selectedSpanIndex.value === null) return []
    const span = spans.value[selectedSpanIndex.value]
    if (!span) return []
    const text = spanText(span.startCp, span.endCp)
    const candidates: { offset: number; preview: string; label: string }[] = []
    const sets = [
      { chars: '。', label: '句号' },
      { chars: '；;', label: '分号' },
      { chars: '，,', label: '逗号' },
      { chars: '：:', label: '冒号' }
    ]
    const seen = new Set<number>()
    for (const set of sets) {
      for (const offset of punctuationPositions(reasonText.value, set.chars)) {
        const position = offset - span.startCp
        if (position <= 0 || offset >= span.endCp || seen.has(position)) continue
        seen.add(position)
        candidates.push({
          offset: position,
          preview: sliceCp(text, Math.max(0, position - 12), position) + '｜' + sliceCp(text, position, position + 12),
          label: set.label
        })
      }
    }
    return candidates.sort((a, b) => a.offset - b.offset)
  })

  function selectSpan(index: number) {
    selectedSpanIndex.value = index
    splitMode.value = false
  }

  function mergeWithNext(index: number) {
    if (!canEditProposal.value || index >= spans.value.length - 1) return
    remember()
    spans.value[index] = { startCp: spans.value[index].startCp, endCp: spans.value[index + 1].endCp }
    spans.value.splice(index + 1, 1)
    selectedSpanIndex.value = index
    proposalDirty.value = true
  }

  function mergeWithPrevious(index: number) {
    if (!canEditProposal.value || index <= 0) return
    remember()
    spans.value[index - 1] = { startCp: spans.value[index - 1].startCp, endCp: spans.value[index].endCp }
    spans.value.splice(index, 1)
    selectedSpanIndex.value = index - 1
    proposalDirty.value = true
  }

  function splitAt(offset: number) {
    if (!canEditProposal.value || selectedSpanIndex.value === null) return
    const index = selectedSpanIndex.value
    const span = spans.value[index]
    const middle = span.startCp + offset
    if (middle <= span.startCp || middle >= span.endCp) return
    remember()
    spans.value.splice(index, 1, { startCp: span.startCp, endCp: middle }, { startCp: middle, endCp: span.endCp })
    splitMode.value = false
    proposalDirty.value = true
  }

  function resetSpans() {
    if (!canEditProposal.value) return
    remember()
    selectedSpanIndex.value = 0
    splitMode.value = false
    spans.value = [{ startCp: 0, endCp: proposal.value?.reasonLengthCp ?? 0 }]
    proposalDirty.value = true
  }

  async function saveProposal() {
    if (!proposal.value || !canEditProposal.value) return
    const sentSpans = JSON.stringify(spans.value)
    busy.value = true
    try {
      const result = await api.put<ProposalView & { revision: number }>(
        `/tasks/${taskId}/segmentation-proposals/me`,
        { spans: JSON.parse(sentSpans) },
        proposal.value.revision
      )
      saveError.value = ''
      saveConflict.value = false
      saveUncertain.value = false
      history.value = []
      proposal.value = result
      toastOk(`切割提案已保存（修订号 ${result.revision}）`)
      proposalDirty.value = JSON.stringify(spans.value) !== sentSpans
    } catch (e) {
      saveError.value = errorMessage(e)
      saveConflict.value = Boolean(e && typeof e === 'object' && 'status' in e && (e.status === 409 || e.status === 412))
      saveUncertain.value = isWriteUncertain(e)
      if (saveUncertain.value) toastWarn('切割保存结果待确认。' + saveError.value)
      else toastError(saveError.value)
    } finally {
      busy.value = false
    }
  }

  async function submitProposal() {
    if (!proposal.value || !canSubmitProposal.value) {
      if (submissionBlock.value && !busy.value) toastWarn(submissionBlock.value)
      return
    }
    const revision = proposal.value.revision
    await submission.submit(idempotencyKey => api.post(`/tasks/${taskId}/segmentation-proposals/me/submit`, {}, {
      ifMatch: revision, idempotencyKey
    }))
  }

  async function reviseProposal() {
    const current = proposal.value
    if (!current || !canReviseProposal.value) return
    busy.value = true
    try {
      if (revisionWrite?.revision !== current.revision) {
        revisionWrite = { revision: current.revision, key: crypto.randomUUID() }
      }
      const created = await api.post<ProposalView>(`/tasks/${taskId}/segmentation-proposals/me/revisions`, {}, {
        ifMatch: revisionWrite.revision, idempotencyKey: revisionWrite.key
      })
      revisionWrite = undefined
      revisionUncertain.value = false
      history.value = []
      proposal.value = created
      spans.value = created.spans.map(({ startCp, endCp }) => ({ startCp, endCp }))
      selectedSpanIndex.value = 0
      toastOk('修订草稿已建立，可以调整原切割')
    } catch (e) {
      revisionUncertain.value ||= isWriteUncertain(e)
      if (revisionUncertain.value) toastWarn('修订草稿创建结果待确认，请使用原按钮重试。' + errorMessage(e))
      else toastError(errorMessage(e))
    } finally {
      busy.value = false
    }
  }

  return { canUndo, undoSplit, submission, submissionBlock, canSubmitProposal, canReviseProposal, saveUncertain, revisionUncertain,
    reviseProposal, saveError, saveConflict, proposal, spans, selectedSpanIndex, splitMode, proposalDirty, canEditProposal, splitCandidates,
    loadProposal, spanText, spanLength, selectSpan, mergeWithNext, mergeWithPrevious, splitAt, resetSpans, saveProposal, submitProposal }
}
