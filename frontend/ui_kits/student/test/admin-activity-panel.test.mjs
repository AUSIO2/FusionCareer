import test from 'node:test'
import assert from 'node:assert/strict'
import { readFile } from 'node:fs/promises'
import { parse, compileScript, compileTemplate } from '@vue/compiler-sfc'
import { computed, reactive, ref } from 'vue'
import * as activity from '../src/lib/adminActivity.mjs'

const source = await readFile(new URL('../src/components/AdminActivityPanel.vue', import.meta.url), 'utf8')
const descriptor = parse(source).descriptor
const compiled = compileScript(descriptor, { id:'admin-activity-test' })
const settle = async () => { for (let i = 0; i < 12; i += 1) await Promise.resolve() }

function setup() {
  let token = 'superadmin-fixture'
  const requests = [], mounted = [], unmounted = [], downloads = [], blobs = []
  const listeners = new Map()
  const modules = {
    vue: { computed, reactive, ref, onMounted:fn => mounted.push(fn), onBeforeUnmount:fn => unmounted.push(fn) },
    '@/lib/api': {
      getToken: () => token,
      apiJson: path => new Promise((resolve, reject) => requests.push({ path, resolve, reject })),
    },
    '@/lib/adminActivity.mjs': activity,
  }
  const executable = compiled.content.replace(/import\s+([\s\S]*?)\s+from\s+(['"])([^'"]+)\2\s*;?/g,
    (_match, binding, _quote, specifier) => {
      if (specifier.endsWith('.vue')) return `const ${binding.trim()} = {};\n`
      assert.ok(Object.hasOwn(modules, specifier), `Unexpected dependency ${specifier}`)
      return `const ${binding.trim().replace(/\bas\b/g, ':')} = __modules[${JSON.stringify(specifier)}];\n`
    }).replace('export default', 'return')
  const browserWindow = {
    addEventListener: (event, callback) => listeners.set(event, callback),
    removeEventListener: event => listeners.delete(event),
  }
  const document = { createElement:() => ({ click() { downloads.push({ href:this.href, download:this.download }) } }) }
  const urls = { createObjectURL:blob => { blobs.push(blob); return 'blob:fixture' }, revokeObjectURL() {} }
  const component = new Function('__modules', 'window', 'document', 'URL', 'Blob', 'setTimeout', executable)(
    modules, browserWindow, document, urls, Blob, fn => fn())
  const state = component.setup({}, { expose() {} })
  return { state, requests, listeners, downloads, blobs,
    mount:() => mounted.forEach(fn => fn()),
    unmount:() => unmounted.forEach(fn => fn()),
    changeIdentity(value) { token = value; listeners.get('fusion-auth-change')?.({ type:'fusion-auth-change' }) },
  }
}

function summary(visitCount = '123') {
  return { from:'2026-11-18', to:'2026-11-24', cohort:'STUDENT', visitCount, visitorCount:'19',
    loginCount:'21', loginUserCount:'17', firstRecordedAt:'2026-10-22T10:00:00',
    daily:[{ date:'2026-11-24', visitCount:'10', visitorCount:'9', loginCount:'4', loginUserCount:'3' }],
    ai:{ userCount:'20', sessionCount:'22', roundCount:'71', completedRoundCount:'67',
      cancelledRoundCount:'2', failedRoundCount:'1', unfinishedRoundCount:'1', firstRecordedAt:'2026-10-16T10:10:00',
      daily:[{ date:'2026-11-24', userCount:'3', sessionCount:'4', roundCount:'8', completedRoundCount:'5',
        cancelledRoundCount:'1', failedRoundCount:'1', unfinishedRoundCount:'1' }] },
    history:{ collectionStartedAt:'2026-11-24T20:38:25.906', loginDetailsRecovered:false,
      siteEntry:{ requestCount:'1240', from:'2026-10-18T23:19:10', to:'2026-11-24T11:36:29.297000',
        daily:[{ date:'2026-11-23', requestCount:'6', from:'2026-11-23T00:00:00', to:'2026-11-24T00:00:00' }] },
      loginSnapshots:[{ cohort:'STUDENT', from:'2026-10-16T00:00:00', to:'2026-11-24T11:36:29.297000',
        loginCount:'225', loginUserCount:'155', capturedAt:'2026-11-24T11:36:29.297000', coverageStatus:'PARTIAL' }],
      loginDailySnapshots:[{ date:'2026-11-23', loginUserCount:'2', capturedAt:'2026-11-24T11:36:29.297000', coverageStatus:'PARTIAL' }] } }
}
function events(page = 1) {
  return { list:[{ id:'9223372036854775806', userId:'9223372036854775805', eventType:'VISIT',
    userRole:'NORMAL', hasSchoolIdentity:true, source:'WEB', createdAt:'2026-11-24T09:00:00' }],
    total:'41', page, size:20, totalPages:3 }
}
const params = request => new URL(request.path, 'http://fixture').searchParams

test('activity panel script and template compile', () => {
  assert.deepEqual(compileTemplate({ source:descriptor.template.content, filename:'AdminActivityPanel.vue',
    id:'admin-activity-test', compilerOptions:{ bindingMetadata:compiled.bindings } }).errors, [])
})

test('mount loads the inclusive Shanghai seven-day summary and first details page', async () => {
  const app = setup(); app.mount()
  assert.equal(app.requests.length, 2)
  const range = activity.adminActivityRange(7)
  assert.deepEqual(Object.fromEntries(params(app.requests[0])), { ...range, cohort:'STUDENT' })
  assert.deepEqual(Object.fromEntries(params(app.requests[1])), { ...range, cohort:'STUDENT', page:'1', size:'20' })
  assert.equal(app.state.summary.value, null)
  assert.equal(app.state.summaryLoading.value, true)
  app.requests[0].resolve(summary()); app.requests[1].resolve(events())
  await settle()
  assert.equal(app.state.summary.value.visitCount, 123)
  assert.equal(app.state.summary.value.ai.userCount, 20)
  assert.equal(app.state.summary.value.ai.sessionCount, 22)
  assert.equal(app.state.summary.value.ai.roundCount, 71)
  assert.equal(app.state.summary.value.ai.firstRecordedAt, '2026-10-16T10:10:00')
  assert.equal(app.state.summary.value.firstRecordedAt, '2026-10-22T10:00:00')
  assert.equal(app.state.events.value.total, 41)
  assert.equal(app.state.events.value.list[0].userId, '9223372036854775805')
  assert.equal(app.state.summaryLoading.value, false)
})

test('event type only filters details and paging preserves submitted dates', async () => {
  const app = setup(); app.mount()
  app.requests[0].resolve(summary()); app.requests[1].resolve(events())
  await settle()
  app.state.filters.from = '2026-01-01'
  app.state.eventType.value = 'LOGIN'
  app.state.changeEventType()
  assert.equal(app.requests.length, 3)
  assert.ok(app.requests[2].path.startsWith('/admin/activity/events?'))
  assert.equal(params(app.requests[2]).get('eventType'), 'LOGIN')
  assert.notEqual(params(app.requests[2]).get('from'), '2026-01-01')
  app.requests[2].resolve(events()); await settle()
  app.state.changePage(2)
  assert.equal(params(app.requests[3]).get('page'), '2')
  assert.equal(params(app.requests[3]).get('eventType'), 'LOGIN')
  assert.equal(app.state.summary.value.visitCount, 123)
  assert.equal(app.state.summary.value.ai.roundCount, 71)
  app.requests[3].resolve(events(2)); await settle()
})

test('launch shortcut uses October 16 through Shanghai today only within the supported range', async () => {
  const app = setup()
  const expected = activity.adminActivityLaunchRange()
  app.state.applyLaunchRange()
  if (!expected) {
    assert.equal(app.state.launchRange.value, null)
    assert.equal(app.requests.length, 0)
    return
  }
  assert.deepEqual(Object.fromEntries(params(app.requests[0])), { ...expected, cohort:'STUDENT' })
  assert.equal(params(app.requests[0]).get('from'), '2026-10-16')
  app.requests[0].resolve(summary()); app.requests[1].resolve(events()); await settle()
})

test('an omitted AI response keeps all AI metrics unavailable rather than zero', async () => {
  const app = setup(); app.mount()
  const value = summary(); delete value.ai
  app.requests[0].resolve(value); app.requests[1].resolve(events()); await settle()
  for (const metric of [...app.state.aiMetrics, ...app.state.aiStatuses]) {
    assert.equal(app.state.summary.value.ai[metric.key], null)
    assert.equal(app.state.formatCount(app.state.summary.value.ai[metric.key]), '—')
  }
  assert.deepEqual(app.state.summary.value.ai.daily, [])
})

test('historical observations keep their own ranges and never inflate new-record metrics', async () => {
  const app = setup(); app.mount()
  app.requests[0].resolve(summary('7')); app.requests[1].resolve(events()); await settle()
  assert.equal(app.state.summary.value.visitCount, 7)
  assert.equal(app.state.summary.value.history.siteEntry.requestCount, 1240)
  assert.equal(app.state.summary.value.history.siteEntry.from, '2026-10-18T23:19:10')
  assert.equal(app.state.summary.value.history.loginSnapshots[0].from, '2026-10-16T00:00:00')
  assert.equal(app.state.summary.value.history.loginSnapshots[0].to, '2026-11-24T11:36:29.297000')
  assert.equal(app.state.startsBeforeCollection.value, true)
  assert.equal(app.state.formatHistoryCount(null), '未留存')
})

test('ALL historical login UV remains unavailable and missing history is not invented', async () => {
  const app = setup(); app.mount()
  const value = summary()
  value.cohort = 'ALL'
  value.history.loginSnapshots = [{ cohort:'ALL', from:'2026-10-16T00:00:00', to:'2026-11-24T11:36:29.297000',
    loginCount:'261', loginUserCount:null, capturedAt:'2026-11-24T11:36:29.297000', coverageStatus:'PARTIAL' }]
  app.requests[0].resolve(value); app.requests[1].resolve(events()); await settle()
  assert.equal(app.state.summary.value.history.loginSnapshots[0].loginUserCount, null)
  app.state.refresh()
  const withoutHistory = summary(); delete withoutHistory.history
  app.requests[2].resolve(withoutHistory); app.requests[3].resolve(events()); await settle()
  assert.equal(app.state.summary.value.history.collectionStartedAt, null)
  assert.equal(app.state.summary.value.history.siteEntry, null)
  assert.equal(app.state.startsBeforeCollection.value, false)
})

test('date validation stays inline and query resets details to page one', async () => {
  const app = setup()
  app.state.filters.from = '2026-02-30'
  app.state.query()
  assert.match(app.state.formError.value, /有效日期/)
  assert.equal(app.requests.length, 0)
  Object.assign(app.state.filters, { from:'2026-11-01', to:'2026-11-24', cohort:'ALL' })
  app.state.events.value = activity.normalizeActivityPage(events(3))
  app.state.query()
  assert.equal(app.state.formError.value, '')
  assert.equal(params(app.requests[0]).get('cohort'), 'ALL')
  assert.equal(params(app.requests[1]).get('page'), '1')
  app.requests[0].resolve({ ...summary(), cohort:'ALL' }); app.requests[1].resolve(events())
  await settle()
  Object.assign(app.state.filters, { from:'2020-01-01', to:'2026-01-01' })
  app.state.refresh()
  assert.equal(params(app.requests[2]).get('from'), '2026-11-01', 'refresh keeps applied filters')
  app.requests[2].resolve(summary()); app.requests[3].resolve(events()); await settle()
})

test('a newer query wins over late summary and detail responses', async () => {
  const app = setup(); app.mount()
  Object.assign(app.state.filters, { from:'2026-11-24', to:'2026-11-24', cohort:'ALL' })
  app.state.query()
  app.requests[2].resolve({ ...summary('8'), cohort:'ALL' }); app.requests[3].resolve(events(2))
  await settle()
  app.requests[0].resolve(summary('900')); app.requests[1].resolve(events(1))
  await settle()
  assert.equal(app.state.summary.value.visitCount, 8)
  assert.equal(app.state.summary.value.cohort, 'ALL')
  assert.equal(app.state.events.value.page, 2)
})

test('unmount prevents pending results from replacing state and removes identity listeners', async () => {
  const app = setup(); app.mount(); app.unmount()
  app.requests[0].resolve(summary()); app.requests[1].resolve(events())
  await settle()
  assert.equal(app.state.summary.value, null)
  assert.deepEqual(app.state.events.value.list, [])
  assert.equal(app.listeners.size, 0)
})

test('failed reads expose errors instead of zero metric cards or successful empty records', async () => {
  const app = setup(); app.mount()
  app.requests[0].reject(new Error('统计读取失败')); app.requests[1].reject(new Error('记录读取失败'))
  await settle()
  assert.equal(app.state.summary.value, null)
  assert.equal(app.state.formatCount(null), '—')
  assert.equal(app.state.summaryError.value, '统计读取失败')
  assert.equal(app.state.eventsError.value, '记录读取失败')
  assert.equal(app.state.busy.value, false)
})

test('identity change clears results and ignores responses belonging to the previous account', async () => {
  const app = setup(); app.mount()
  app.changeIdentity('another-account')
  app.requests[0].resolve(summary()); app.requests[1].resolve(events()); await settle()
  assert.equal(app.state.summary.value, null)
  assert.deepEqual(app.state.events.value.list, [])
  assert.match(app.state.summaryError.value, /登录身份已变化/)
})

test('CSV export uses the displayed summary rather than unsubmitted filters', async () => {
  const app = setup(); app.mount()
  app.requests[0].resolve(summary()); app.requests[1].resolve(events()); await settle()
  app.state.filters.from = '2026-01-01'
  app.state.exportCsv()
  assert.equal(app.downloads[0].download, '使用统计-2026-11-18-2026-11-24.csv')
  const bytes = new Uint8Array(await app.blobs[0].arrayBuffer())
  assert.deepEqual([...bytes.slice(0, 3)], [0xef, 0xbb, 0xbf])
  const text = await app.blobs[0].text()
  assert.match(text, /2026-11-18/)
  assert.match(text, /访问次数/)
  assert.match(text, /123/)
  assert.doesNotMatch(text, /2026-01-01/)
  const lines = text.trimEnd().split('\r\n')
  assert.equal(lines[0], '"统计层级","账号范围","开始时间（含）","结束时间（不含）","指标","数值","单位","时区"')
  assert.equal(lines.length, 28, 'current Web/AI rows and five separate historical observation rows')
  assert.ok(lines.every(line => /^"(?:[^"]|"")*"(?:,"(?:[^"]|"")*"){7}$/.test(line)))
  assert.doesNotMatch(text, /首条记录/)
  assert.match(text, /"AI对话轮次","71","轮"/)
  assert.match(text, /"AI有效会话段","22","段"/)
  assert.match(text, /"2026-11-18T00:00:00\+08:00","2026-11-25T00:00:00\+08:00"/)
  assert.match(text, /"未关联账号"/)
  assert.match(text, /2026-10-16T00:00:00/)
  assert.match(text, /2026-11-24T11:36:29.297000/)
})
