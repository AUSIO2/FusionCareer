import test from 'node:test'
import assert from 'node:assert/strict'
import { readFile } from 'node:fs/promises'
import { parse, compileScript } from '@vue/compiler-sfc'
import { ref, reactive, computed } from 'vue'
import { compactPages } from '../src/lib/pagination.mjs'
import { formatCities } from '../src/lib/jobRequirements.mjs'
import * as jobBrowse from '../src/lib/jobBrowse.mjs'
import * as jobFeatures from '../src/lib/jobFeatures.mjs'

const source = await readFile(new URL('../src/views/HomeView.vue', import.meta.url), 'utf8')
const { descriptor, errors } = parse(source)
assert.deepEqual(errors, [])
const compiled = compileScript(descriptor, { id:'home-lifecycle-test' }).content

function deferred() {
  let resolve, reject
  const promise = new Promise((accept, fail) => { resolve = accept; reject = fail })
  return { promise, resolve, reject }
}

async function settle() {
  for (let index = 0; index < 12; index += 1) await Promise.resolve()
}

let fixtureId = 0
function setup({ snapshot = null, deferCapabilities = false, capabilities = null } = {}) {
  const id = `home-lifecycle:${fixtureId++}`
  const user = { id, studentId:id, role:'NORMAL' }
  const calls = { requests:[], routeWrites:[], snapshots:[], windowScrolls:[], listScrolls:[] }
  const hooks = { mounted:[], unmounted:[], leave:[], watchers:[] }
  const route = { path:'/home', query:{} }
  let token = 'token-a'
  const values = new Map()
  const storage = {
    getItem(key) { return values.get(key) ?? null },
    setItem(key, value) { values.set(key, String(value)) },
  }
  if (snapshot) jobBrowse.saveBrowseSnapshot(snapshot.state, snapshot.scrollY, id, storage)
  const listeners = new Map()
  const browserWindow = {
    scrollY:120,
    addEventListener(name, handler) { listeners.set(name, handler) },
    removeEventListener(name, handler) { if (listeners.get(name) === handler) listeners.delete(name) },
    scrollTo(options) { calls.windowScrolls.push(options) },
  }
  const modules = {
    vue: {
      ref, reactive, computed,
      watch(sourceValue, callback) { hooks.watchers.push({ source:sourceValue, callback }); return () => {} },
      onMounted(callback) { hooks.mounted.push(callback) },
      onUnmounted(callback) { hooks.unmounted.push(callback) },
      nextTick: () => Promise.resolve(),
    },
    'vue-router': {
      useRoute: () => route,
      useRouter: () => ({ replace(target) { calls.routeWrites.push(target); return Promise.resolve() } }),
      onBeforeRouteLeave(callback) { hooks.leave.push(callback) },
    },
    '@/components/UserNavbar.vue': { default:{} },
    '@/components/RegionSelect.vue': { default:{} },
    '@/components/JobCategoryIcon.vue': { default:{} },
    '@/components/JobSortControl.vue': { default:{} },
    '@/components/PageJump.vue': { default:{} },
    '@/lib/api': {
      getToken: () => token,
      apiJson(path) {
        if (path === '/job/capabilities' && !deferCapabilities) {
          return Promise.resolve(capabilities || jobFeatures.DISABLED_JOB_CAPABILITIES)
        }
        const request = { path, ...deferred() }
        calls.requests.push(request)
        return request.promise
      },
    },
    '@/lib/pagination.mjs': { compactPages },
    '@/lib/jobRequirements.mjs': { formatCities },
    '@/lib/jobFeatures.mjs': jobFeatures,
    '@/composables/useToast': { useToast:() => ({ success() {}, error() {} }) },
    '@/lib/jobBrowse.mjs': {
      ...jobBrowse,
      readBrowseSnapshot(owner) { return jobBrowse.readBrowseSnapshot(owner, storage) },
      saveBrowseSnapshot(state, scrollY, owner) {
        calls.snapshots.push({ state:jobBrowse.normalizeBrowseState(state), scrollY, owner })
        jobBrowse.saveBrowseSnapshot(state, scrollY, owner, storage)
      },
    },
  }
  const injected = compiled
    .replaceAll('import.meta.env.DEV', 'false')
    .replaceAll('import.meta.env.VITE_DISABLE_JOB_MOCK', JSON.stringify('1'))
    .replace(/import\s+([\s\S]*?)\s+from\s+(['"])([^'"]+)\2\s*;?/g, (_, binding, _quote, specifier) => {
      assert.ok(Object.hasOwn(modules, specifier), `Missing dependency stub: ${specifier}`)
      const name = binding.trim()
      return name.startsWith('{')
        ? `const ${name.replace(/\bas\b/g, ':')} = __modules[${JSON.stringify(specifier)}];\n`
        : `const ${name} = __modules[${JSON.stringify(specifier)}].default;\n`
    })
    .replace('export default', 'return')
  const component = new Function('__modules', 'window', injected)(modules, browserWindow)
  const state = component.setup({}, { expose() {} })
  state.listStartRef.value = { scrollIntoView(options) { calls.listScrolls.push(options) } }
  return {
    state, calls, route, user, listeners,
    mount() { hooks.mounted.forEach(callback => callback()) },
    unmount() { hooks.unmounted.forEach(callback => callback()) },
    setToken(value) { token = value },
  }
}

const listPage = (total = 1) => ({
  list:[{ id:'2094674091431800833', positionName:'岗位 A', companyName:'单位 A', workCity:'上海' }],
  total,
})

test('late identity response after Home unmount cannot start list requests', async () => {
  const app = setup()
  app.mount()
  assert.equal(app.calls.requests[0].path, '/user/me')
  app.unmount()
  app.route.path = '/profile'
  app.calls.requests[0].resolve(app.user)
  await settle()
  assert.equal(app.calls.requests.length, 1)
  assert.deepEqual(app.state.jobs.value, [])
  assert.deepEqual(app.calls.routeWrites, [])
  assert.equal(app.listeners.has('focus'), false)
})

test('late capability response after Home unmount cannot start list requests', async () => {
  const app = setup({ deferCapabilities:true })
  app.mount()
  app.calls.requests[0].resolve(app.user)
  await settle()
  assert.equal(app.calls.requests[1].path, '/job/capabilities')
  app.unmount()
  app.calls.requests[1].resolve({
    favoritesReadEnabled:true, favoritesWriteEnabled:true, labelsPublicEnabled:true,
  })
  await settle()
  assert.equal(app.calls.requests.length, 2)
  assert.deepEqual(app.state.jobs.value, [])
})

test('identity response from an old token cannot attach to a new session', async () => {
  const app = setup()
  app.mount()
  app.setToken('token-b')
  app.calls.requests[0].resolve(app.user)
  await settle()
  assert.equal(app.calls.requests.length, 1)
  assert.match(app.state.displayJobError.value, /登录身份已变化/)
  assert.equal(app.state.loading.value, false)
  app.unmount()
})

test('late list response after unmount cannot mutate jobs or scroll the new route', async () => {
  const app = setup()
  app.mount()
  app.calls.requests[0].resolve(app.user)
  await settle()
  assert.match(app.calls.requests[1].path, /^\/job\/list\?/)
  app.unmount()
  app.route.path = '/job/new-job'
  app.calls.requests[1].resolve(listPage())
  await settle()
  assert.deepEqual(app.state.jobs.value, [])
  assert.deepEqual(app.calls.windowScrolls, [])
  assert.deepEqual(app.calls.listScrolls, [])
  assert.equal(app.calls.requests.length, 2)
})

test('account snapshot restores filters, page and scroll before loading recommendations', async () => {
  const restored = jobBrowse.normalizeBrowseState({ keyword:'记者', category:'MEDIA', page:2 })
  const app = setup({ snapshot:{ state:restored, scrollY:640 } })
  app.mount()
  app.calls.requests[0].resolve(app.user)
  await settle()
  const listRequest = app.calls.requests[1]
  const params = new URL(listRequest.path, 'http://local').searchParams
  assert.equal(params.get('keyword'), '记者')
  assert.equal(params.get('jobCategory'), 'MEDIA')
  assert.equal(params.get('page'), '2')
  listRequest.resolve(listPage(30))
  await settle()
  assert.deepEqual(app.calls.windowScrolls, [{ top:640 }])
  assert.equal(app.state.filters.page, 2)
  assert.equal(app.state.filters.category, 'MEDIA')
  assert.ok(app.calls.routeWrites.some(write => write.query.page === '2' && write.query.keyword === '记者'))
  const recommendation = app.calls.requests.find(request => request.path.includes('recommended=true'))
  recommendation?.resolve({ list:[], total:0 })
  await settle()
  app.unmount()
})
