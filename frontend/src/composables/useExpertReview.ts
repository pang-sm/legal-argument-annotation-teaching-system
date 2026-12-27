import { computed, ref, type Ref } from 'vue'
import { api, errorMessage } from '@/api/client'
import type { PageView, ReviewIssue } from '@/api/types'
import { toastError, toastWarn } from '@/stores/toast'
import type { useAdjudicationWrite } from './useAdjudicationWrite'

interface Opinion { opinion: string; person: string; evidence: string }

export function useExpertReview(
  taskId: string, segmentVersion: Ref<string | undefined>,
  { write, busy }: ReturnType<typeof useAdjudicationWrite>, refresh: () => Promise<void>
) {
  const reviewPage = ref<PageView<ReviewIssue>>({ items: [], page: 1, pageSize: 20, total: 0 })
  const reviews = computed(() => reviewPage.value.items)
  const reviewFilters = ref({ state: '', segVersionId: '' })
  const reviewLoading = ref(false)
  const reviewQuestion = ref('')
  const reviewTarget = ref('')
  const relationReviewTarget = ref('')
  const forms = ref<Record<string, Opinion>>({})
  const hasOpinion = (form: Opinion) => Object.values(form).some(value => value.trim())
  const reviewDirty = computed(() => !!reviewQuestion.value.trim() || Object.values(forms.value).some(hasOpinion))
  const canCreateReview = computed(() => !!segmentVersion.value && !!reviewQuestion.value.trim())
  let generation = 0

  async function readReviews(page = 1) {
    const request = ++generation
    const query = new URLSearchParams()
    if (page > 1) query.set('page', String(page))
    if (reviewFilters.value.state) query.set('state', reviewFilters.value.state)
    if (reviewFilters.value.segVersionId) query.set('segVersionId', reviewFilters.value.segVersionId)
    reviewLoading.value = true
    try {
      const result = await api.get<PageView<ReviewIssue>>(`/tasks/${taskId}/review-issues${query.size ? '?' + query : ''}`)
      if (request === generation) reviewPage.value = result
    } catch (e) {
      if (request === generation) throw e
    } finally {
      if (request === generation) reviewLoading.value = false
    }
  }

  async function showReviewPage(page: number) {
    if (busy.value) return
    try {
      await readReviews(page)
    } catch (e) {
      toastError(errorMessage(e))
    }
  }

  function createReview() {
    if (!canCreateReview.value) return
    const question = reviewQuestion.value.trim()
    const relationTargetKey = relationReviewTarget.value
    const segmentId = reviewTarget.value
    const objectRef = relationTargetKey ? { relationTargetKey } : segmentId ? { segmentId } : {}
    return write({
      path: `/tasks/${taskId}/review-issues`,
      body: { objectRef, question, segVersionId: segmentVersion.value },
      committed() {
        if (question !== reviewQuestion.value.trim() || relationTargetKey !== relationReviewTarget.value
          || segmentId !== reviewTarget.value) return
        reviewQuestion.value = reviewTarget.value = relationReviewTarget.value = ''
      },
      success: '已登记待复核事项', refresh
    })
  }

  function opinionOf(id: string) {
    return forms.value[id] ??= { opinion: '', person: '', evidence: '' }
  }

  function canResolve(issue: ReviewIssue) {
    const form = opinionOf(issue.id)
    return issue.state === 'PENDING' && !issue.historical && issue.revision != null
      && !!(form.opinion.trim() && form.person.trim() && form.evidence.trim())
  }

  function resolveReview(id: string) {
    const issue = reviews.value.find(item => item.id === id)
    if (!issue || !canResolve(issue)) return
    const { opinion, person, evidence } = opinionOf(id)
    return write({
      path: `/review-issues/${id}/opinion`, revision: issue.revision,
      body: { opinion: opinion.trim(), confirmedPerson: person.trim(), evidence: evidence.trim() },
      committed() {
        const form = opinionOf(id)
        if (opinion === form.opinion && person === form.person && evidence === form.evidence) {
          delete forms.value[id]
        } else {
          toastWarn('已保留发送后修改的意见，请核对记录')
        }
      },
      success: '复核意见已登记', refresh
    })
  }

  return { reviewPage, reviews, reviewFilters, reviewLoading, reviewQuestion, reviewTarget,
    relationReviewTarget, reviewDirty, canCreateReview, createReview, opinionOf, canResolve,
    resolveReview, readReviews, showReviewPage }
}
