/**
 * Server-side proxy for the trading-engine backend.
 *
 * The browser calls this Nuxt app same-origin at /api/v1/**, so there is no CORS to configure, and
 * this handler (a serverless function on Vercel) forwards the request to the real backend.
 *
 * It forwards the caller's own Authorization header (the Basic token the login page stores) and
 * never adds credentials of its own: the backend checks every request, so a caller who has not
 * logged in gets 401 instead of the fund. The backend's WWW-Authenticate header is dropped so the
 * browser shows the app's login page rather than its native password prompt.
 *
 * Scoped to /api/v1/** so it does not shadow other server routes (e.g.
 * @nuxt/icon's /api/_nuxt_icon endpoint).
 */
export default defineEventHandler((event) => {
  const config = useRuntimeConfig()
  const target = String(config.apiProxyTarget || '').replace(/\/+$/, '')

  if (!target) {
    throw createError({ statusCode: 500, statusMessage: 'apiProxyTarget is not configured' })
  }

  // event.path is the full incoming path incl. query, e.g. /api/v1/fund/overview?x=1
  return proxyRequest(event, `${target}${event.path}`, {
    onResponse(evt) {
      evt.node.res.removeHeader('www-authenticate')
    },
  })
})
