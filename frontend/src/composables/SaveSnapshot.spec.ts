import { describe, expect, it, vi, beforeEach } from 'vitest'
import { ref } from 'vue'
import { useAnnotationDraft } from './useAnnotationDraft'
import { useSegmentationProposal } from './useSegmentationProposal'
import { api } from '@/api/client'

vi.mock('@/api/client', () => ({ api: { get: vi.fn(), put: vi.fn(), post: vi.fn() }, errorMessage: (e: Error) => e.message }))
vi.mock('@/stores/toast', () => ({ toastError: vi.fn(), toastOk: vi.fn(), toastWarn: vi.fn() }))
const draft = { revision: 1, segments: [{ segmentId: 's', ordinal: 1 }], elements: [], relationNodes: [], roots: [], expressions: [], warnings: [] }
beforeEach(() => vi.clearAllMocks())
describe('保存只确认请求发出时的编辑快照', () => {
  it('草稿保存中发生的新本地编辑不能被响应覆盖或清除 dirty，后续保存使用新修订号', async () => {
    vi.mocked(api.get).mockResolvedValue(structuredClone(draft))
    let resolve!: (value: any) => void
    vi.mocked(api.put).mockImplementationOnce(() => new Promise(r => { resolve = r }))
    const state = useAnnotationDraft('task', ref({ canAnnotate: true } as any), ref(null), ref(false), async () => {})
    await state.loadDraft()
    state.setLabel('SF')
    const saving = state.saveDraft()
    state.elements.value[0].propositionText = '保存发出后的新命题'
    resolve({ ...draft, revision: 2, elements: [{ segmentId: 's', labelCode: 'SF', propositionText: null }] })
    await saving
    expect(state.elements.value[0].propositionText).toBe('保存发出后的新命题')
    expect(state.draftDirty.value).toBe(true)
    expect(vi.mocked(api.put).mock.calls[0][1]).toEqual({ elements: [{ segmentId: 's', labelCode: 'SF', propositionText: null }], relationNodes: [], roots: [] })
    vi.mocked(api.put).mockResolvedValueOnce({ ...draft, revision: 3, elements: state.elements.value })
    await state.saveDraft()
    expect(vi.mocked(api.put).mock.calls[1][2]).toBe(2)
    expect(state.draftDirty.value).toBe(false)
  })
  it('切割保存中新增边界继续为 dirty，请求体不随本地数组变化', async () => {
    const proposal = { revision: 1, state: 'DRAFT', reasonLengthCp: 4, reasonText: '甲乙丙丁', spans: [{ startCp: 0, endCp: 4 }] }
    vi.mocked(api.get).mockResolvedValue(proposal)
    let resolve!: (value: any) => void
    vi.mocked(api.put).mockImplementationOnce(() => new Promise(r => { resolve = r }))
    const state = useSegmentationProposal('task', ref({ canAnnotate: true } as any), ref(false), async () => {})
    await state.loadProposal()
    const saving = state.saveProposal()
    state.spans.value.splice(0, 1, { startCp: 0, endCp: 2 }, { startCp: 2, endCp: 4 })
    resolve({ ...proposal, revision: 2 })
    await saving
    expect(state.spans.value).toHaveLength(2)
    expect(state.proposalDirty.value).toBe(true)
    expect(vi.mocked(api.put).mock.calls[0][1]).toEqual({ spans: [{ startCp: 0, endCp: 4 }] })
  })
})
