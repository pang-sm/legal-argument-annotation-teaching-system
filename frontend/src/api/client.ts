/** 与服务端交互的唯一入口：同源 Cookie 会话 + CSRF 令牌 + 统一错误结构。 */

export class ApiError extends Error {
  readonly status: number
  readonly code: string
  readonly requestId?: string
  readonly details: { path?: string; message?: string; code?: string; objectId?: string; guideSection?: string }[]
  readonly latestRevision?: number

  constructor(status: number, body: Record<string, unknown>) {
    super(String(body?.message ?? '请求失败'))
    this.status = status
    this.code = String(body?.code ?? 'ERROR')
    this.requestId = body?.requestId ? String(body.requestId) : undefined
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
  raw?: boolean
}

async function request<T>(path: string, options: RequestOptions = {}): Promise<T> {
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

  const response = await fetch(`${BASE}${path}`, {
    method,
    headers,
    credentials: 'include',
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
      throw new ApiError(response.status, body)
    }
    return body as T
  }
  const text = await response.text()
  if (!response.ok) {
    throw new ApiError(response.status, { code: 'HTTP_' + response.status, message: text })
  }
  return text as T
}

export const api = {
  get: <T>(path: string) => request<T>(path),
  post: <T>(path: string, body?: unknown) => request<T>(path, { method: 'POST', body }),
  put: <T>(path: string, body: unknown, ifMatch?: number | string) =>
    request<T>(path, { method: 'PUT', body, ifMatch }),
  patch: <T>(path: string, body?: unknown) => request<T>(path, { method: 'PATCH', body }),
  form: <T>(path: string, form: FormData) => request<T>(path, { method: 'POST', body: form }),
  raw: (path: string) => request<string>(path, { raw: true })
}

export function errorMessage(error: unknown): string {
  if (error instanceof ApiError) {
    if (error.code === 'STALE_REVISION') {
      return `版本冲突：服务器最新修订号为 ${error.latestRevision ?? '未知'}，请重新加载后再保存`
    }
    if (error.code === 'CSRF_FAILED') {
      return '会话校验失败，请重新登录'
    }
    return error.message
  }
  return error instanceof Error ? error.message : '未知错误'
}
