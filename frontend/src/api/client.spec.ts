import { afterEach, describe, expect, it, vi } from 'vitest'
import { api, ApiError, errorMessage, setCsrfToken } from './client'

afterEach(() => {
  vi.unstubAllGlobals()
  setCsrfToken('')
})

async function failure(status: number, body: Record<string, unknown>, headers: Record<string, string> = {}) {
  vi.stubGlobal('fetch', vi.fn().mockResolvedValue(new Response(JSON.stringify(body), {
    status, headers: { 'Content-Type': 'application/json', ...headers }
  })))
  try {
    await api.get('/tasks')
    throw new Error('请求应失败')
  } catch (error) {
    expect(error).toBeInstanceOf(ApiError)
    return error as ApiError
  }
}

describe('错误信息始终可见且提供恢复动作', () => {
  it.each(['', '   ', '\n\t'])('500 空消息 %j 使用中文回退并保留请求编号', async message => {
    const error = await failure(500, { message, requestId: 'req-500' })
    expect(error.message.trim()).not.toBe('')
    expect(errorMessage(error)).toContain('重试')
    expect(errorMessage(error)).toContain('请求编号：req-500')
  })

  it('401 提示重新登录且保留服务端原因与请求编号', async () => {
    const error = await failure(401, { message: '会话已失效', requestId: 'req-auth' })
    expect(errorMessage(error)).toContain('重新登录')
    expect(errorMessage(error)).toContain('会话已失效')
    expect(errorMessage(error)).toContain('req-auth')
  })

  it('403 提示检查当前角色和资源归属', async () => {
    const error = await failure(403, { message: '访问被拒绝' })
    expect(errorMessage(error)).toContain('权限')
    expect(errorMessage(error)).toContain('角色')
    expect(errorMessage(error)).toContain('归属')
  })

  it('网络失败提供中文重试提示且不会自动重复请求', async () => {
    const fetch = vi.fn().mockRejectedValue(new TypeError('Failed to fetch'))
    vi.stubGlobal('fetch', fetch)
    let caught: unknown
    try { await api.get('/tasks') } catch (error) { caught = error }
    expect(errorMessage(caught)).toContain('网络')
    expect(errorMessage(caught)).toContain('重试')
    expect(fetch).toHaveBeenCalledTimes(1)
  })

  it.each([new Error(''), new Error('  '), null, undefined])('未知空错误 %j 仍显示中文回退', error => {
    expect(errorMessage(error).trim()).not.toBe('')
    expect(errorMessage(error)).toContain('重试')
  })

  it('非 JSON 空响应仍提取响应头请求编号', async () => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(new Response('', {
      status: 502, headers: { 'X-Request-Id': 'req-proxy' }
    })))
    let caught: unknown
    try { await api.get('/tasks') } catch (error) { caught = error }
    expect(errorMessage(caught)).toContain('req-proxy')
    expect(errorMessage(caught)).toContain('重试')
  })

  it('保留修订冲突与 CSRF 语义并附请求编号', () => {
    const stale = errorMessage(new ApiError(409, { code: 'STALE_REVISION', latestRevision: 7, requestId: 'rev-7' }))
    expect(stale).toContain('服务器最新修订号为 7')
    expect(stale).toContain('重新加载后再保存')
    expect(stale).toContain('rev-7')
    expect(errorMessage(new ApiError(403, { code: 'CSRF_FAILED' }))).toBe('会话校验失败，请重新登录')
  })

  it('请求保留 Cookie、CSRF、JSON 与 If-Match，不自动重试', async () => {
    const fetch = vi.fn().mockResolvedValue(new Response(JSON.stringify({ revision: 2 }), {
      headers: { 'Content-Type': 'application/json' }
    }))
    vi.stubGlobal('fetch', fetch)
    setCsrfToken('csrf-test')
    await expect(api.put('/tasks/task/drafts/me', { elements: [] }, 1)).resolves.toEqual({ revision: 2 })
    expect(fetch).toHaveBeenCalledTimes(1)
    expect(fetch).toHaveBeenCalledWith('/api/v1/tasks/task/drafts/me', expect.objectContaining({
      method: 'PUT', credentials: 'include', body: '{"elements":[]}',
      headers: { 'Content-Type': 'application/json', 'X-XSRF-TOKEN': 'csrf-test', 'If-Match': '"1"' }
    }))
  })

  it('每次从服务端读取候选和当前权限，避免使用旧任务修订的缓存投影', async () => {
    const fetch = vi.fn().mockResolvedValue(new Response('{}', {
      headers: { 'Content-Type': 'application/json' }
    }))
    vi.stubGlobal('fetch', fetch)
    await api.get('/tasks/task/comparison-rounds')
    expect(fetch).toHaveBeenCalledWith('/api/v1/tasks/task/comparison-rounds',
      expect.objectContaining({ method: 'GET', credentials: 'include', cache: 'no-store' }))
  })
})

describe('写请求超时', () => {
  afterEach(() => vi.useRealTimers())

  it.each(['/auth/logout', '/auth/me', '/tasks/one/drafts/me'])('%s 等待响应时可中止，不自动重复操作', async path => {
    vi.useFakeTimers()
    const fetch = vi.fn((_url: string, init: RequestInit) => new Promise<Response>((_, reject) => {
      init.signal?.addEventListener('abort', () => reject(init.signal!.reason))
    }))
    vi.stubGlobal('fetch', fetch)
    const pending = path === '/auth/me' ? api.get(path) : api.post(path)
    const signal = fetch.mock.calls[0][1].signal
    expect(signal).toBeDefined()
    const rejected = expect(pending).rejects.toMatchObject({ name: 'TimeoutError' })
    await vi.advanceTimersByTimeAsync(path.startsWith('/auth') ? 15_000 : 60_000)
    expect(signal?.aborted).toBe(true)
    await rejected
    expect(fetch).toHaveBeenCalledTimes(1)
  })

  it('收到响应头后读取正文卡住仍会超时，明确提示先核实写入结果', async () => {
    vi.useFakeTimers()
    const fetch = vi.fn(async (_url: string, init: RequestInit) => {
      const stream = new ReadableStream({
        start(controller) {
          init.signal?.addEventListener('abort', () => controller.error(init.signal!.reason))
        }
      })
      return new Response(stream, { headers: { 'Content-Type': 'application/json' } })
    })
    vi.stubGlobal('fetch', fetch)
    const pending = api.put('/tasks/one/drafts/me', {}, 3).catch(errorMessage)
    expect(fetch.mock.calls[0][1].signal).toBeDefined()
    await vi.advanceTimersByTimeAsync(60_000)
    expect(fetch.mock.calls[0][1].signal?.aborted).toBe(true)
    expect(await pending).toContain('超时')
    expect(await pending).toContain('核实')
  })
})
