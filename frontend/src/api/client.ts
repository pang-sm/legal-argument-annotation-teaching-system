/** 与服务端交互的唯一入口：同源 Cookie 会话 + CSRF 令牌 + 统一错误结构。 */

const FAILURE_MESSAGE = '请求失败，请稍后重试'

function nonBlank(value: unknown): string | undefined {
  return typeof value === 'string' && value.trim() ? value.trim() : undefined
}

export class ApiError extends Error {
  readonly status: number
  readonly code: string
  readonly requestId?: string
  readonly details: { path?: string; message?: string; code?: string; objectId?: string; guideSection?: string }[]
  readonly latestRevision?: number

  constructor(status: number, body: Record<string, unknown>) {
    super(nonBlank(body?.message) ?? FAILURE_MESSAGE)
    this.status = status
    this.code = String(body?.code ?? 'ERROR')
    this.requestId = nonBlank(body?.requestId)
    this.details = Array.isArray(body?.details)
      ? (body.details as ApiError['details'])
      : []
    this.latestRevision = typeof body?.latestRevision === 'number' ? body.latestRevision : undefined
  }
}

let csrfToken = ''

export function setCsrfToken(token: string) {
  csrfToken = token
}

export function getCsrfToken() {
  return csrfToken
}

const BASE = '/api/v1'

interface RequestOptions {
  method?: 'GET' | 'POST' | 'PUT' | 'PATCH' | 'DELETE'
  body?: unknown
  ifMatch?: number | string
  ifNoneMatch?: boolean
  idempotencyKey?: string
  raw?: boolean
}

async function request<T>(path: string, options: RequestOptions = {}): Promise<T> {
  const sessionCheck = path === '/auth/logout' || path === '/auth/me'
  const write = options.method && options.method !== 'GET' && !(options.body instanceof FormData)
  if (!sessionCheck && !write) return sendRequest<T>(path, options)

  // 中止本地等待不能撤销服务器的写入。计时覆盖响应正文，调用方核实后再决定是否重试。
  const controller = new AbortController()
  const timeout = new DOMException('请求超时，请核实操作结果后再重试', 'TimeoutError')
  const timer = setTimeout(() => controller.abort(timeout), sessionCheck ? 12_000 : 60_000)
  try {
    return await sendRequest<T>(path, options, controller.signal)
  } catch (error) {
    // 部分浏览器在读正文期间中止时只返回 AbortError。
    throw controller.signal.aborted ? timeout : error
  } finally {
    clearTimeout(timer)
  }
}

async function sendRequest<T>(path: string, options: RequestOptions, signal?: AbortSignal): Promise<T> {
  const method = options.method ?? 'GET'
  const headers: Record<string, string> = {}
  if (options.body !== undefined && !(options.body instanceof FormData)) {
    headers['Content-Type'] = 'application/json'
  }
  if (method !== 'GET' && csrfToken) {
    headers['X-XSRF-TOKEN'] = csrfToken
  }
  if (options.ifMatch !== undefined) {
    headers['If-Match'] = `"${options.ifMatch}"`
  }

  if (options.ifNoneMatch) headers['If-None-Match'] = '*'
  if (options.idempotencyKey) headers['Idempotency-Key'] = options.idempotencyKey

  const response = await fetch(`${BASE}${path}`, {
    method,
    headers,
    credentials: 'include',
    signal,
    ...(method === 'GET' ? { cache: 'no-store' } : {}),
    body:
      options.body === undefined
        ? undefined
        : options.body instanceof FormData
          ? options.body
          : JSON.stringify(options.body)
  })

  if (response.status === 204) {
    return undefined as T
  }

  const contentType = response.headers.get('content-type') ?? ''
  if (options.raw && response.ok) {
    return (await response.text()) as T
  }
  if (contentType.includes('application/json')) {
    const body = await response.json()
    if (!response.ok) {
      const errorBody = body && typeof body === 'object' && !Array.isArray(body) ? body : {}
      throw new ApiError(response.status, {
        ...errorBody,
        requestId: nonBlank(errorBody.requestId) ?? response.headers.get('X-Request-Id')
      })
    }
    return body as T
  }
  const text = await response.text()
  if (!response.ok) {
    throw new ApiError(response.status, {
      code: 'HTTP_' + response.status, message: text, requestId: response.headers.get('X-Request-Id')
    })
  }
  return text as T
}

export const api = {
  get: <T>(path: string) => request<T>(path),
  post: <T>(path: string, body?: unknown, options?: Pick<RequestOptions, 'ifMatch' | 'idempotencyKey'>) =>
    request<T>(path, { method: 'POST', body, ...options }),
  put: <T>(path: string, body: unknown, ifMatch?: number | string) =>
    request<T>(path, {
      method: 'PUT', body,
      ...(ifMatch === 0 && (path.endsWith('/segmentation-proposals/me') || path.endsWith('/drafts/me') || path.endsWith('/attempts/me'))
        ? { ifNoneMatch: true } : { ifMatch })
    }),
  patch: <T>(path: string, body?: unknown, options?: Pick<RequestOptions, 'ifMatch' | 'idempotencyKey'>) =>
    request<T>(path, { method: 'PATCH', body, ...options }),
  form: <T>(path: string, form: FormData, options?: Pick<RequestOptions, 'ifMatch' | 'idempotencyKey'>) =>
    request<T>(path, { method: 'POST', body: form, ...options }),
  raw: (path: string) => request<string>(path, { raw: true })
}

export function errorMessage(error: unknown): string {
  if (error instanceof DOMException && error.name === 'TimeoutError') return error.message
  if (error instanceof ApiError) {
    let message = nonBlank(error.message) ?? FAILURE_MESSAGE
    if (error.code === 'STALE_REVISION') {
      message = `版本冲突：服务器最新修订号为 ${error.latestRevision ?? '未知'}，请重新加载后再保存`
    } else if (error.code === 'CSRF_FAILED') {
      message = '会话校验失败，请重新登录'
    } else if (error.status === 401) {
      message = `${message}；请重新登录后重试`
    } else if (error.status === 403) {
      message = `${message}；请检查当前角色权限及资源归属`
    }
    return error.requestId ? `${message}（请求编号：${error.requestId}）` : message
  }
  if (error instanceof TypeError && /failed to fetch|fetch failed|networkerror|network request failed|load failed/i.test(error.message)) {
    return '网络连接失败，请检查网络后重试'
  }
  return error instanceof Error ? nonBlank(error.message) ?? FAILURE_MESSAGE : FAILURE_MESSAGE
}
