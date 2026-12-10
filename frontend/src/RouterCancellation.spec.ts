import { expect, it, vi } from 'vitest'
import { router } from './router'
import { session } from '@/stores/session'

vi.mock('@/views/WorkbenchView.vue', () => ({ default: {} }))
vi.mock('@/views/TaskListView.vue', () => ({ default: {} }))

it('B-1 cancelled navigation retains the title of the editor that remains visible', async () => {
  window.scrollTo = vi.fn()
  session.loading = false
  session.user = { userId: 'me', loginName: 'me', displayName: 'test', csrfToken: 'csrf', roles: ['ANNOTATOR'] }
  await router.push('/tasks/task/workbench')
  const title = document.title
  const removeGuard = router.beforeEach(() => false)
  try {
    await router.push('/tasks')
    expect(router.currentRoute.value.name).toBe('workbench')
    expect(document.title).toBe(title)
  } finally {
    removeGuard()
  }
})
