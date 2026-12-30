/**
 * Thin wrapper around $fetch for the backend API. In the browser the calls go same-origin to
 * /api/v1/** and the Nuxt server proxy (server/routes/api/v1/[...].ts) adds the backend credentials.
 */
export function useApi() {
  const config = useRuntimeConfig()
  const baseUrl = config.public.apiBaseUrl || ''

  function headers(): Record<string, string> {
    const h: Record<string, string> = { 'Content-Type': 'application/json' }
    let token: string | null = null
    if (import.meta.client) {
      token = localStorage.getItem('auth_token') || useCookie('auth_token').value || null
    } else {
      token = useCookie('auth_token').value || null
    }
    if (token) {
      h.Authorization = `Basic ${token}`
    }
    return h
  }

  function url(path: string, params?: Record<string, string | number | boolean | undefined>): string {
    let u = `${baseUrl}/api/v1${path}`
    if (params) {
      const q = new URLSearchParams()
      for (const [k, v] of Object.entries(params)) {
        if (v !== undefined && v !== '') q.set(k, String(v))
      }
      const s = q.toString()
      if (s) u += `?${s}`
    }
    return u
  }

  function get<T>(path: string, params?: Record<string, string | number | boolean | undefined>): Promise<T> {
    return $fetch<T>(url(path, params), { method: 'GET', headers: headers() })
  }

  function post<T>(path: string, body?: unknown, params?: Record<string, string | number | boolean | undefined>): Promise<T> {
    return $fetch<T>(url(path, params), {
      method: 'POST',
      headers: headers(),
      body: body ? JSON.stringify(body) : undefined,
    })
  }

  return { get, post }
}
