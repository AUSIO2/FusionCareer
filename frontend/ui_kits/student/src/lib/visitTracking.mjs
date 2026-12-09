function documentEventId() {
  if (globalThis.crypto?.randomUUID) return globalThis.crypto.randomUUID()
  const bytes = globalThis.crypto.getRandomValues(new Uint8Array(16))
  bytes[6] = (bytes[6] & 0x0f) | 0x40
  bytes[8] = (bytes[8] & 0x3f) | 0x80
  const hex = Array.from(bytes, value => value.toString(16).padStart(2, '0')).join('')
  return `${hex.slice(0, 8)}-${hex.slice(8, 12)}-${hex.slice(12, 16)}-${hex.slice(16, 20)}-${hex.slice(20)}`
}

/** One authenticated visit per loaded document, independent of SPA navigation. */
export function createVisitTracker({
  getToken,
  getApiPrefix,
  fetchImpl = (...args) => globalThis.fetch(...args),
  createEventId = documentEventId,
  timeoutMs = 5000,
  retryDelayMs = 250,
}) {
  let eventId
  try { eventId = createEventId() } catch { /* Optional telemetry must not block startup. */ }
  let pending

  async function sendVisit() {
    const token = getToken()
    if (!token || !eventId) return
    const url = `${getApiPrefix()}/user/activity/visit`
    const body = JSON.stringify({ eventId })

    for (let attempt = 0; attempt < 3; attempt += 1) {
      // Do not retry a previous identity after logout or an account change.
      if (getToken() !== token) return
      const controller = new AbortController()
      const timer = setTimeout(() => controller.abort(), timeoutMs)
      try {
        const response = await fetchImpl(url, {
          method: 'POST',
          headers: { 'Content-Type': 'application/json', 'Fusion-Token': token },
          body,
          signal: controller.signal,
          referrerPolicy: 'no-referrer',
          credentials: 'omit',
          redirect: 'error',
        })
        if (response.status < 500 || response.status >= 600) return
      } catch { /* Retry network failures and timeouts without business UI effects. */ }
      finally { clearTimeout(timer) }
      if (attempt < 2 && retryDelayMs > 0) {
        await new Promise(resolve => setTimeout(resolve, retryDelayMs * (attempt + 1)))
      }
    }
  }

  return function recordVisit() {
    // Share the same promise even after failure: navigation cannot start another visit.
    if (!pending) pending = sendVisit().catch(() => {})
    return pending
  }
}
