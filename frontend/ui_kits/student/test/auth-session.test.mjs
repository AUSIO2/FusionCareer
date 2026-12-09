import test from 'node:test'
import assert from 'node:assert/strict'
import { readFile } from 'node:fs/promises'

const apiSource = await readFile(new URL('../src/lib/api.js', import.meta.url), 'utf8')
let moduleId = 0
const moduleUrl = source => `data:text/javascript;base64,${Buffer.from(source).toString('base64')}#${moduleId++}`

async function apiHarness(t) {
  const key = `__apiTest${moduleId++}`
  const harness = { token: 'token-a', requests: [], errors: [], location: { hash: '#/jobs' } }
  globalThis[key] = harness
  t.after(() => delete globalThis[key])
  const executable = `
    const harness = globalThis[${JSON.stringify(key)}];
    const localStorage = {
      getItem: () => harness.token,
      setItem: (_, token) => { harness.token = token; },
      removeItem: () => { harness.token = ''; },
    };
    const window = {
      location: harness.location,
      dispatchEvent: () => {},
    };
    const useToast = () => ({ error: message => harness.errors.push(message) });
    const finishLogoutNavigation = () => {};
    const fetch = (url, options) => new Promise(resolve => harness.requests.push({ url, options, resolve }));
    ${apiSource
      .replace("import { useToast } from '@/composables/useToast'", '')
      .replace("import { finishLogoutNavigation } from './logout.mjs'", '')
      .replace('import.meta.env.VITE_API_BASE', 'undefined')}
  `
  return { harness, api: await import(moduleUrl(executable)) }
}

for (const method of ['apiFetch', 'apiDownloadBlob']) {
  test(`${method} preserves a new token when an old request returns 401`, async t => {
    const { harness, api } = await apiHarness(t)
    const pending = api[method]('/test')
    const rejected = assert.rejects(pending, error => error.code === 401)
    assert.equal(harness.requests[0].options.headers.get('Fusion-Token'), 'token-a')
    harness.token = 'token-b'
    harness.requests[0].resolve(new Response(JSON.stringify({ code: 401 }), {
      status: 401,
      headers: { 'Content-Type': 'application/json' },
    }))
    await rejected
    assert.equal(harness.token, 'token-b')
    assert.equal(harness.location.hash, '#/jobs')
    assert.deepEqual(harness.errors, [])
  })

  test(`${method} clears the token belonging to the expired request`, async t => {
    const { harness, api } = await apiHarness(t)
    const pending = api[method]('/test')
    const rejected = assert.rejects(pending, error => error.code === 401)
    harness.requests[0].resolve(new Response(JSON.stringify({ code: 401 }), {
      status: 401,
      headers: { 'Content-Type': 'application/json' },
    }))
    await rejected
    assert.equal(harness.token, '')
    assert.equal(harness.location.hash, '#/login')
    assert.deepEqual(harness.errors, ['登录已过期，请重新登录'])
  })
}
