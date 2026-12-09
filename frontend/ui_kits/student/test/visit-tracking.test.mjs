import test from 'node:test'
import assert from 'node:assert/strict'
import { createVisitTracker } from '../src/lib/visitTracking.mjs'

const EVENT_ID = '00000000-0000-4000-8000-000000000001'

function fixture({ token = 'authenticated-token', responses = [200], timeoutMs = 5000 } = {}) {
  const state = { token, requests: [], eventIdsCreated: 0 }
  const recordVisit = createVisitTracker({
    getToken: () => state.token,
    getApiPrefix: () => '/api',
    createEventId: () => { state.eventIdsCreated += 1; return EVENT_ID },
    retryDelayMs: 0,
    timeoutMs,
    fetchImpl: async (url, options) => {
      state.requests.push({ url, options })
      const result = responses[Math.min(state.requests.length - 1, responses.length - 1)]
      if (result instanceof Error) throw result
      if (typeof result === 'function') return result(options)
      return { status: result }
    },
  })
  return { state, recordVisit }
}

test('anonymous document makes no visit request', async () => {
  const { state, recordVisit } = fixture({ token: '' })
  await recordVisit()
  await recordVisit()
  assert.deepEqual(state.requests, [])
})

test('concurrent calls and later SPA navigation share one document visit', async () => {
  const { state, recordVisit } = fixture()
  const first = recordVisit()
  assert.equal(recordVisit(), first)
  await first
  await recordVisit()
  assert.equal(state.requests.length, 1)
  assert.equal(state.eventIdsCreated, 1)
  const { url, options } = state.requests[0]
  assert.equal(url, '/api/user/activity/visit')
  assert.equal(options.method, 'POST')
  assert.deepEqual(JSON.parse(options.body), { eventId: EVENT_ID })
  assert.deepEqual(options.headers, {
    'Content-Type': 'application/json', 'Fusion-Token': 'authenticated-token',
  })
  assert.equal(options.referrerPolicy, 'no-referrer')
  assert.equal(options.credentials, 'omit')
  assert.equal(options.redirect, 'error')
})

test('refresh or a new tab creates a distinct document event', async () => {
  const eventIds = []
  function newDocument() {
    return createVisitTracker({
      getToken: () => 'authenticated-token',
      getApiPrefix: () => '/api',
      fetchImpl: async (_url, options) => {
        eventIds.push(JSON.parse(options.body).eventId)
        return { status: 200 }
      },
    })
  }
  await newDocument()()
  await newDocument()()
  assert.equal(eventIds.length, 2)
  assert.notEqual(eventIds[0], eventIds[1])
  for (const id of eventIds) {
    assert.match(id, /^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/i)
  }
})

test('network failure and HTTP 5xx retry at most three times with the same event ID', async () => {
  const { state, recordVisit } = fixture({ responses: [new TypeError('offline'), 503, 200] })
  await recordVisit()
  assert.equal(state.requests.length, 3)
  assert.equal(state.eventIdsCreated, 1)
  assert.deepEqual(state.requests.map(request => JSON.parse(request.options.body)),
    [{ eventId: EVENT_ID }, { eventId: EVENT_ID }, { eventId: EVENT_ID }])
  await recordVisit()
  assert.equal(state.requests.length, 3)
})

test('each timed out attempt is aborted and retries remain bounded', async () => {
  const { state, recordVisit } = fixture({
    timeoutMs: 5,
    responses: [options => new Promise((_resolve, reject) => {
      options.signal.addEventListener('abort', () => reject(new Error('aborted')), { once: true })
    })],
  })
  await recordVisit()
  assert.equal(state.requests.length, 3)
  assert.ok(state.requests.every(request => request.options.signal.aborted))
  assert.equal(new Set(state.requests.map(request => request.options.body)).size, 1)
})

for (const status of [400, 401, 403, 429]) {
  test(`HTTP ${status} is silent and does not retry or clear authentication`, async () => {
    const { state, recordVisit } = fixture({ responses: [status] })
    await assert.doesNotReject(recordVisit())
    assert.equal(state.requests.length, 1)
    assert.equal(state.token, 'authenticated-token')
  })
}

test('exhausted network retries resolve silently and do not mutate authentication', async () => {
  const { state, recordVisit } = fixture({ responses: [new TypeError('offline')] })
  await assert.doesNotReject(recordVisit())
  await recordVisit()
  assert.equal(state.requests.length, 3)
  assert.equal(state.token, 'authenticated-token')
})

test('logout or account change stops retries for the old identity', async () => {
  const { state, recordVisit } = fixture({ responses: [() => {
    state.token = 'different-account-token'
    return { status: 503 }
  }] })
  await recordVisit()
  assert.equal(state.requests.length, 1)
  assert.equal(state.token, 'different-account-token')
})

test('missing randomness or unavailable settings never break application startup', async () => {
  let requests = 0
  const recordVisit = createVisitTracker({
    getToken: () => { throw new Error('storage unavailable') },
    getApiPrefix: () => '/api',
    createEventId: () => { throw new Error('crypto unavailable') },
    fetchImpl: async () => { requests += 1; return { status: 200 } },
  })
  await assert.doesNotReject(recordVisit())
  assert.equal(requests, 0)
})
