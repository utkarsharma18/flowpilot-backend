const base = import.meta.env.VITE_API_BASE_URL?.trim().replace(/\/+$/, '') ?? ''

export class ApiError extends Error {
  constructor(readonly status: number, message: string, readonly problem?: Record<string, unknown>) {
    super(message)
    this.name = 'ApiError'
  }
}

type ApiOptions = Omit<RequestInit, 'body'> & { json?: unknown; form?: FormData; download?: boolean; accessToken?: string }

export async function apiRequest<T>(path: `/${string}`, options: ApiOptions = {}): Promise<T> {
  const { json, form, download, accessToken, ...init } = options
  const headers = new Headers(init.headers)
  headers.set('Accept', download ? 'application/octet-stream, application/problem+json' : 'application/json, application/problem+json')
  if (json !== undefined) headers.set('Content-Type', 'application/json')
  if (accessToken) headers.set('Authorization', `Bearer ${accessToken}`)

  const response = await fetch(base + path, { ...init, headers, body: form ?? JSON.stringify(json) })
  if (response.status === 204 || response.status === 205) return undefined as T
  const isJson = /(?:\/|\+)json\b/i.test(response.headers.get('Content-Type') ?? '')
  if (!response.ok) {
    const message = `Request failed (HTTP ${response.status}).`
    if (!isJson) throw new ApiError(response.status, message)
    const data: unknown = await response.json().catch(() => null)
    const problem = data && typeof data === 'object' ? data as Record<string, unknown> : undefined
    throw new ApiError(response.status, typeof problem?.detail === 'string' ? problem.detail : message, problem)
  }
  if (download) return response.blob() as Promise<T>
  if (!isJson) throw new ApiError(response.status, 'The backend returned a non-JSON response.')
  return response.json().catch(() => {
    throw new ApiError(response.status, 'The backend returned invalid JSON.')
  }) as Promise<T>
}
