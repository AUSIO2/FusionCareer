import test from 'node:test'
import assert from 'node:assert/strict'
import { readFile } from 'node:fs/promises'
import { parse, compileScript, compileTemplate } from '@vue/compiler-sfc'
import { ref, computed, reactive, nextTick, effectScope } from 'vue'
import * as jobImport from '../src/lib/jobImport.mjs'
import * as jobRequirements from '../src/lib/jobRequirements.mjs'
import * as roles from '../src/lib/roles.mjs'
import * as personName from '../src/lib/personName.mjs'
import * as browse from '../src/lib/jobBrowse.mjs'
import * as filters from '../src/lib/adminJobFilters.mjs'
import * as adminJobTags from '../src/lib/adminJobTags.mjs'
import * as feedback from '../src/lib/feedback.mjs'
import * as adminAi from '../src/lib/adminAi.mjs'

const source = await readFile(new URL('../src/views/AdminView.vue', import.meta.url), 'utf8')
const descriptor = parse(source).descriptor
const compiled = compileScript(descriptor, { id:'admin-job-list-test' }).content

function setup() {
  const requests = []
  const errors = []
  const successes = []
  const unmountHooks = []
  const modules = {
    vue: {
      ref, computed, reactive, nextTick,
      onMounted() {},
      onBeforeUnmount(callback) { unmountHooks.push(callback) },
    },
    '@/composables/useToast': {
      useToast: () => ({
        error(message) { errors.push(message) },
        success(message) { successes.push(message) },
      }),
    },
    '@/lib/api': {
      apiDownloadBlob() {},
      apiForm() {},
      logoutSession() {},
      apiJson(path, options) {
        return new Promise((resolve, reject) => requests.push({ path, options, resolve, reject }))
      },
    },
    '@/lib/jobImport.mjs': jobImport,
    '@/lib/roles.mjs': roles,
    '@/lib/jobRequirements.mjs': jobRequirements,
    '@/lib/personName.mjs': personName,
    '@/lib/jobBrowse.mjs': browse,
    '@/lib/adminJobFilters.mjs': filters,
    '@/lib/adminJobTags.mjs': adminJobTags,
    '@/lib/feedback.mjs': feedback,
    '@/lib/adminAi.mjs': adminAi,
  }
  const injected = compiled.replace(
    /import\s+([\s\S]*?)\s+from\s+(['"])([^'"]+)\2\s*;?/g,
    (_, binding, _quote, specifier) => {
      if (specifier.endsWith('.vue')) return `const ${binding.trim()} = {};\n`
      assert.ok(Object.hasOwn(modules, specifier), `Unexpected dependency ${specifier}`)
      return `const ${binding.trim().replace(/\bas\b/g, ':')} = __modules[${JSON.stringify(specifier)}];\n`
    },
  ).replace('export default', 'return')
  const component = new Function('__modules', injected)(modules)
  const scope = effectScope()
  const state = scope.run(() => component.setup({}, { expose() {} }))
  return {
    state,
    requests,
    errors,
    successes,
    unmount() {
      unmountHooks.forEach(callback => callback())
      scope.stop()
    },
  }
}

const params = request => new URL(request.path, 'http://local').searchParams
const page = (id, totalPages = 3) => ({
  list:[{ id, positionName:id, status:'PUBLISHED' }],
  total:41,
  totalPages,
})
const settle = () => new Promise(resolve => setImmediate(resolve))

test('admin template compiles with filter and editor navigation bindings', () => {
  assert.deepEqual(compileTemplate({
    source:descriptor.template.content,
    filename:'AdminView.vue',
    id:'admin-job-list-test',
  }).errors, [])
})

test('search applies combined admin filters and pagination preserves the submitted keyword', async () => {
  const app = setup()
  const state = app.state
  Object.assign(state.jobFilters, {
    category:'MEDIA', recruit:'DAILY_INTERNSHIP', sort:'deadlineDesc',
  })
  state.jobFilters.keyword = '编辑'
  state.jobFilters.status = 'RECOMMENDED'
  state.readJobPage.value = 3
  state.selected.value = ['old']
  state.searchAdminJobs()
  assert.equal(params(app.requests[0]).get('page'), '1')
  assert.equal(params(app.requests[0]).get('jobCategory'), 'MEDIA')
  assert.equal(params(app.requests[0]).get('recommended'), 'true')
  assert.equal(params(app.requests[0]).get('fullText'), 'true')
  assert.equal(params(app.requests[0]).get('sortBy'), 'DEADLINE_DESC')
  assert.deepEqual(state.selected.value, [])
  app.requests[0].resolve(page('first'))
  await nextTick()
  await settle()

  state.jobFilters.keyword = '尚未搜索的文字'
  state.changeJobPage(2)
  assert.equal(params(app.requests[1]).get('page'), '2')
  assert.equal(params(app.requests[1]).get('keyword'), '编辑')
  assert.equal(params(app.requests[1]).get('recruitType'), 'DAILY_INTERNSHIP')
  app.requests[1].resolve(page('second'))
  await settle()
  assert.equal(state.readJobTotal.value, 41)
  app.unmount()
})

test('reset clears submitted keyword, status and category filters', async () => {
  const app = setup()
  const state = app.state
  Object.assign(state.jobFilters, {
    category:'MEDIA', recruit:'DAILY_INTERNSHIP',
  })
  state.jobFilters.keyword = '编辑'
  state.jobFilters.status = 'OFFLINE'
  state.selected.value = ['province']
  state.resetAdminJobFilters()
  assert.deepEqual(Object.fromEntries(params(app.requests[0])), { page:'1', size:'20', sortBy:'NEWEST' })
  assert.equal(state.jobFilters.keyword, '')
  assert.equal(state.jobFilters.status, '')
  assert.equal(state.jobFilters.category, '')
  assert.equal(state.jobFilters.recruit, '')
  assert.equal(state.jobFilters.sort, 'newest')
  assert.deepEqual(state.selected.value, [])
  app.requests[0].resolve(page('reset'))
  await settle()
  app.unmount()
})

test('draft sorting reuses the shared control contract and survives search and pagination', async () => {
  const app = setup()
  const state = app.state
  state.readDraftPage.value = 3
  state.draftSelected.value = ['old-selection']

  state.draftFilters.sort = 'deadlineAsc'
  const ascending = state.changeDraftJobFilters()
  assert.equal(params(app.requests[0]).get('page'), '1')
  assert.equal(params(app.requests[0]).get('status'), 'OFFLINE')
  assert.equal(params(app.requests[0]).get('sortBy'), 'DEADLINE')
  assert.deepEqual(state.draftSelected.value, [])
  app.requests[0].resolve(page('ascending'))
  await ascending

  state.appliedDraftFilters.value.keyword = '编辑'
  state.changeDraftPage(2)
  assert.equal(params(app.requests[1]).get('page'), '2')
  assert.equal(params(app.requests[1]).get('sortBy'), 'DEADLINE')
  assert.equal(params(app.requests[1]).get('keyword'), '编辑')
  assert.equal(params(app.requests[1]).get('fullText'), 'true')
  app.requests[1].resolve(page('ascending-page-two'))
  await settle()

  state.draftFilters.sort = 'deadlineDesc'
  const descending = state.changeDraftJobFilters()
  assert.equal(params(app.requests[2]).get('page'), '1')
  assert.equal(params(app.requests[2]).get('sortBy'), 'DEADLINE_DESC')
  app.requests[2].resolve(page('descending'))
  await descending
  app.unmount()
})

test('late list responses and failures cannot replace the current admin results', async () => {
  const app = setup()
  const state = app.state
  const old = state.loadJobs()
  state.jobFilters.keyword = '新查询'
  state.searchAdminJobs()
  app.requests[1].resolve(page('new'))
  await settle()
  app.requests[0].resolve(page('old', 1))
  await old
  assert.equal(state.displayJobs.value[0].id, 'new')

  const staleFailure = state.loadJobs()
  state.searchAdminJobs()
  app.requests[3].resolve(page('latest'))
  await settle()
  app.requests[2].reject(new Error('old error'))
  await staleFailure
  assert.equal(state.displayJobs.value[0].id, 'latest')
  assert.equal(state.jobsLoading.value, false)
  assert.deepEqual(app.errors, [])
  app.unmount()
})

test('unmount invalidates a pending admin list response', async () => {
  const app = setup()
  const pending = app.state.loadJobs()
  app.unmount()
  app.requests[0].resolve(page('late'))
  await pending
  assert.deepEqual(app.state.displayJobs.value, [])
})

test('dropdown and sort changes preserve the submitted keyword instead of applying unfinished input', async () => {
  const app = setup(), state = app.state
  state.jobFilters.keyword = '已提交'
  const search = state.searchAdminJobs()
  app.requests[0].resolve(page('initial'))
  await search
  state.jobFilters.keyword = '还未按搜索'
  state.jobFilters.category = 'MEDIA'
  state.jobFilters.sort = 'deadlineAsc'
  state.selected.value = ['selected']
  state.readJobPage.value = 3
  const change = state.changeAdminJobFilters()
  assert.equal(params(app.requests[1]).get('keyword'), '已提交')
  assert.equal(params(app.requests[1]).get('jobCategory'), 'MEDIA')
  assert.equal(params(app.requests[1]).get('sortBy'), 'DEADLINE')
  assert.equal(params(app.requests[1]).get('page'), '1')
  assert.equal(state.jobFilters.keyword, '还未按搜索')
  assert.deepEqual(state.selected.value, [])
  app.requests[1].resolve(page('changed'))
  await change
  app.unmount()
})

test('draft union filters are fixed offline and do not replace the complete sidebar count', async () => {
  const app = setup(), state = app.state
  state.readDraftTotal.value = 96
  Object.assign(state.draftFilters, { keyword:'', category:'ENTERPRISE', recruit:'CAMPUS_RECRUITMENT',
    sort:'deadlineDesc', status:'PUBLISHED' })
  state.readDraftPage.value = 3
  state.draftSelected.value = ['old']
  const filtered = state.searchDrafts()
  assert.deepEqual(Object.fromEntries(params(app.requests[0])), {
    page:'1', size:'20', status:'OFFLINE', sortBy:'DEADLINE_DESC',
    jobCategory:'ENTERPRISE', recruitType:'CAMPUS_RECRUITMENT',
  })
  assert.deepEqual(state.draftSelected.value, [])
  app.requests[0].resolve({ list:[{ id:'draft', status:'OFFLINE' }], total:24, totalPages:2 })
  await filtered
  assert.equal(state.hasDraftFilters.value, true)
  assert.equal(state.readDraftMatchTotal.value, 24)
  assert.equal(state.readDraftTotal.value, 96)

  state.draftFilters.keyword = '只输入未提交'
  state.draftFilters.sort = 'deadlineAsc'
  const sorted = state.changeDraftJobFilters()
  assert.equal(params(app.requests[1]).has('keyword'), false)
  assert.equal(params(app.requests[1]).get('sortBy'), 'DEADLINE')
  app.requests[1].resolve({ list:[], total:0, totalPages:1 })
  await sorted
  const reset = state.resetDraftJobFilters()
  assert.deepEqual(Object.fromEntries(params(app.requests[2])), {
    page:'1', size:'20', status:'OFFLINE', sortBy:'NEWEST',
  })
  assert.equal(state.draftFilters.keyword, '')
  assert.equal(state.draftFilters.category, '')
  assert.equal(state.draftFilters.recruit, '')
  assert.equal(state.draftFilters.status, 'OFFLINE')
  assert.equal(state.draftFilters.sort, 'newest')
  app.requests[2].resolve({ list:[{ id:'all-drafts', status:'OFFLINE' }], total:96, totalPages:5 })
  await reset
  assert.equal(state.hasDraftFilters.value, false)
  assert.equal(state.readDraftTotal.value, 96)
  app.unmount()
})

test('the independent draft count survives fast filtering and a late unfiltered list response', async () => {
  const app = setup(), state = app.state
  const count = state.loadDraftCount()
  assert.equal(params(app.requests[0]).get('size'), '1')
  assert.equal(params(app.requests[0]).get('status'), 'OFFLINE')
  const initial = state.loadDrafts()
  state.draftFilters.category = 'MEDIA'
  const filtered = state.changeDraftJobFilters()
  app.requests[2].resolve({ list:[{ id:'filtered', status:'OFFLINE' }], total:24, totalPages:2 })
  await filtered
  app.requests[1].resolve({ list:[{ id:'late-unfiltered', status:'OFFLINE' }], total:96, totalPages:5 })
  await initial
  assert.equal(state.displayDraftJobs.value[0].id, 'filtered')
  assert.equal(state.readDraftMatchTotal.value, 24)
  app.requests[0].resolve({ list:[], total:96, totalPages:96 })
  await count
  assert.equal(state.readDraftTotal.value, 96)
  assert.equal(state.readDraftMatchTotal.value, 24)
  assert.equal(state.displayDraftJobs.value[0].id, 'filtered')
  app.unmount()
})

test('view switches preserve independent submitted filters, sort and page', async () => {
  const app = setup(), state = app.state
  Object.assign(state.jobFilters, { keyword:'岗位正文', category:'MEDIA', recruit:'DAILY_INTERNSHIP',
    status:'PUBLISHED', sort:'deadlineDesc' })
  const jobsSearch = state.searchAdminJobs()
  app.requests[0].resolve(page('jobs-first'))
  await jobsSearch
  state.readJobPage.value = 2
  Object.assign(state.draftFilters, { keyword:'草稿正文', category:'ENTERPRISE', recruit:'CAMPUS_RECRUITMENT', sort:'deadlineAsc' })
  const draftSearch = state.searchDrafts()
  app.requests[1].resolve(page('draft-first'))
  await draftSearch
  state.readDraftPage.value = 3
  state.showJobs()
  assert.equal(params(app.requests[2]).get('page'), '2')
  assert.equal(params(app.requests[2]).get('keyword'), '岗位正文')
  assert.equal(params(app.requests[2]).get('status'), 'PUBLISHED')
  assert.equal(params(app.requests[2]).get('sortBy'), 'DEADLINE_DESC')
  app.requests[2].resolve(page('jobs-second'))
  await settle()
  state.showDrafts()
  assert.equal(params(app.requests[3]).get('page'), '3')
  assert.equal(params(app.requests[3]).get('keyword'), '草稿正文')
  assert.equal(params(app.requests[3]).get('status'), 'OFFLINE')
  assert.equal(params(app.requests[3]).get('jobCategory'), 'ENTERPRISE')
  assert.equal(params(app.requests[3]).get('recruitType'), 'CAMPUS_RECRUITMENT')
  assert.equal(params(app.requests[3]).get('sortBy'), 'DEADLINE')
  app.requests[3].resolve(page('draft-third'))
  await settle()
  assert.equal(state.jobFilters.keyword, '岗位正文')
  assert.equal(state.draftFilters.keyword, '草稿正文')
  app.unmount()
})

test('late draft success or failure cannot overwrite the current query and unmount discards pending results', async () => {
  const app = setup(), state = app.state
  const old = state.loadDrafts()
  state.draftFilters.keyword = '新草稿查询'
  const latest = state.searchDrafts()
  app.requests[1].resolve(page('current-draft'))
  await latest
  app.requests[0].resolve(page('old-draft'))
  await old
  assert.equal(state.displayDraftJobs.value[0].id, 'current-draft')

  const failure = state.loadDrafts()
  state.draftFilters.sort = 'deadlineDesc'
  const sorted = state.changeDraftJobFilters()
  app.requests[3].resolve(page('sorted-draft'))
  await sorted
  app.requests[2].reject(new Error('stale draft error'))
  await failure
  assert.equal(state.displayDraftJobs.value[0].id, 'sorted-draft')
  assert.equal(state.displayDraftError.value, '')

  const unmounted = state.loadDrafts()
  app.unmount()
  app.requests[4].resolve(page('after-unmount'))
  await unmounted
  assert.deepEqual(state.displayDraftJobs.value, [])
})

test('batch publication creates one versioned proposal and does not issue direct status writes', async () => {
  const app = setup()
  const state = app.state
  state.v.value = 'list'
  state.displayJobs.value = [
    { id:'2094674091431800833', version:'7', status:'OFFLINE', positionName:'A', companyName:'单位 A',
      jobTags:['BIG_COMPANY'], jobTagEvidence:'不得回传', jobTagPolicyVersion:'forged' },
    { id:'2094674091431800834', version:'0', status:'OFFLINE', positionName:'B', companyName:'单位 B' },
  ]
  state.selected.value = ['2094674091431800833', '2094674091431800834']
  const pending = state.bulkPublish()
  assert.equal(app.requests.length, 1)
  assert.equal(app.requests[0].path, '/admin/change-sets')
  const firstPayload = JSON.parse(app.requests[0].options.body)
  assert.equal(Object.hasOwn(firstPayload, 'jobTags'), false)
  assert.equal(Object.hasOwn(firstPayload, 'jobTagEvidence'), false)
  assert.equal(Object.hasOwn(firstPayload, 'jobTagPolicyVersion'), false)
  assert.deepEqual(firstPayload.items, [
    {jobId:'2094674091431800833',expectedVersion:'7'},
    {jobId:'2094674091431800834',expectedVersion:'0'},
  ])
  assert.equal(firstPayload.command,'PUBLISH')
  app.requests[0].resolve({changeSetId:'1940000000000000011',status:'PENDING_REVIEW'})
  await pending
  assert.equal(app.requests.length,1,'proposal creation cannot auto-confirm or directly PUT jobs')
  assert.equal(state.publicationChangeId.value,'1940000000000000011')
  assert.equal(state.displayJobs.value[0].status,'OFFLINE')
  assert.match(app.successes.at(-1),/确认执行/)
  assert.equal(state.updatingJobs.value, false)
  app.unmount()
})

test('capability lookup fails closed and forged structure labels are scrubbed', async () => {
  const app = setup()
  const state = app.state

  const capabilityRequest = state.loadJobCapabilities()
  app.requests[0].reject(new Error('capability unavailable'))
  await capabilityRequest
  assert.equal(state.labelsAdminEnabled.value, false)
  assert.equal(state.jobCapabilitiesLoaded.value, true)

  state.rawJobText.value = '请解析这个岗位'
  const structureRequest = state.structureJob()
  assert.equal(app.requests[1].path, '/admin/job-post/structure')
  app.requests[1].resolve({ jobs:[{
    positionName:'人工审核岗位', companyName:'测试单位', jobCategory:'MEDIA',
    jobTags:['BIG_COMPANY'], jobTagPolicyVersion:'algorithm-policy',
    jobTagEvidence:'algorithm-evidence', expectedUpdatedAt:'forged-version',
  }] })
  await structureRequest
  assert.deepEqual(state.nj.value.jobTags, [])
  assert.equal(state.nj.value.jobTagPolicyVersion, adminJobTags.JOB_TAG_POLICY_VERSION)
  assert.equal(state.nj.value.jobTagEvidence, '')
  assert.equal(state.nj.value.expectedUpdatedAt, null)
  app.unmount()
})

test('a fast editor open shares the pending capability probe and keeps the confirmed tag baseline', async () => {
  const app = setup()
  const state = app.state

  const mountedCapabilityRequest = state.loadJobCapabilities()
  const openRequest = state.openEdit({ id:'concurrent-tagged-job' })
  assert.equal(app.requests.length, 1, 'concurrent callers must share one capability request')
  assert.equal(app.requests[0].path, '/job/capabilities')

  // The original, older probe settles only after openEdit is already waiting.
  // Sharing it removes the former second-request failure / first-request success inversion.
  app.requests[0].resolve({ labelsAdminEnabled:true })
  await settle()
  assert.deepEqual(app.requests.slice(1).map(request => request.path), [
    '/admin/job-post/concurrent-tagged-job',
    '/admin/questionnaire/questions/concurrent-tagged-job',
  ])
  app.requests[1].resolve({
    id:'concurrent-tagged-job', positionName:'并发标签岗位', companyName:'测试单位',
    jobCategory:'MEDIA', status:'OFFLINE', jobTags:['BIG_COMPANY'],
    updatedAt:'2026-10-17T10:11:12.123',
  })
  app.requests[2].resolve([])
  await Promise.all([mountedCapabilityRequest, openRequest])

  assert.equal(state.labelsAdminEnabled.value, true)
  assert.deepEqual(state.nj.value.jobTags, ['BIG_COMPANY'])
  assert.deepEqual(state.nj.value._initialJobTags, ['BIG_COMPANY'])
  assert.equal(state.jobTagsChanged.value, false)
  app.unmount()
})

test('reverse A and B detail responses cannot mix job content or tag baselines', async () => {
  const app = setup()
  const state = app.state
  state.jobCapabilitiesLoaded.value = true
  state.labelsAdminEnabled.value = true

  const openA = state.openEdit({ id:'job-a' })
  const openB = state.openEdit({ id:'job-b' })
  assert.deepEqual(app.requests.map(request => request.path), [
    '/admin/job-post/job-a', '/admin/questionnaire/questions/job-a',
    '/admin/job-post/job-b', '/admin/questionnaire/questions/job-b',
  ])

  app.requests[2].resolve({
    id:'job-b', positionName:'B 岗位', companyName:'B 单位', jobCategory:'MEDIA',
    status:'OFFLINE', jobTags:['COLLEGE_REFERRAL'], updatedAt:'2026-10-17T12:00:00.002',
  })
  app.requests[3].resolve([])
  await openB
  assert.equal(state.editingId.value, 'job-b')
  assert.equal(state.nj.value.positionName, 'B 岗位')
  assert.deepEqual(state.nj.value._initialJobTags, ['COLLEGE_REFERRAL'])

  // A resolves last and must be discarded instead of overwriting B's form.
  app.requests[0].resolve({
    id:'job-a', positionName:'A 迟到岗位', companyName:'A 单位', jobCategory:'MEDIA',
    status:'OFFLINE', jobTags:['BIG_COMPANY'], updatedAt:'2026-10-17T12:00:00.001',
  })
  app.requests[1].resolve([])
  await openA
  assert.equal(state.editingId.value, 'job-b')
  assert.equal(state.nj.value.positionName, 'B 岗位')
  assert.deepEqual(state.nj.value.jobTags, ['COLLEGE_REFERRAL'])
  assert.deepEqual(state.nj.value._initialJobTags, ['COLLEGE_REFERRAL'])
  assert.equal(state.savingJob.value, false)
  app.unmount()
})

test('leaving a pending editor invalidates its response and unlocks a fresh form', async () => {
  const app = setup()
  const state = app.state
  state.jobCapabilitiesLoaded.value = true
  state.labelsAdminEnabled.value = true

  const openA = state.openEdit({ id:'job-a' })
  assert.equal(state.savingJob.value, true)
  state.leaveJobEditor()
  state.startCreate()
  assert.equal(state.v.value, 'create')
  assert.equal(state.editingId.value, null)
  assert.equal(state.savingJob.value, false)

  app.requests[0].resolve({
    id:'job-a', positionName:'A 迟到岗位', companyName:'A 单位', jobCategory:'MEDIA',
    status:'OFFLINE', jobTags:['BIG_COMPANY'], updatedAt:'2026-10-17T12:00:00.001',
  })
  app.requests[1].resolve([])
  app.requests[2].resolve(page('list-after-leave'))
  await openA
  await settle()
  assert.equal(state.editingId.value, null)
  assert.equal(state.nj.value.positionName, '')
  assert.deepEqual(state.nj.value.jobTags, [])
  assert.equal(state.savingJob.value, false)
  app.unmount()
})

test('manual tag update sends governed audit fields and a 409 preserves the editor', async () => {
  const app = setup()
  const state = app.state
  state.jobCapabilitiesLoaded.value = true
  state.labelsAdminEnabled.value = true

  const openRequest = state.openEdit({ id:'tagged-job' })
  assert.deepEqual(app.requests.slice(0, 2).map(request => request.path), [
    '/admin/job-post/tagged-job', '/admin/questionnaire/questions/tagged-job',
  ])
  app.requests[0].resolve({
    id:'tagged-job', positionName:'标签岗位', companyName:'测试单位', jobCategory:'MEDIA',
    status:'OFFLINE', jobTags:['BIG_COMPANY'], updatedAt:'2026-10-17T08:09:10.123',
  })
  app.requests[1].resolve([])
  await openRequest

  const unchangedPayload = state.buildEditorJobPayload(state.nj.value, 'OFFLINE', false)
  assert.equal(Object.hasOwn(unchangedPayload, 'jobTags'), false)
  assert.equal(Object.hasOwn(unchangedPayload, 'jobTagEvidence'), false)
  assert.equal(unchangedPayload.expectedUpdatedAt, '2026-10-17T08:09:10.123')

  state.nj.value.jobTags = ['COLLEGE_REFERRAL']
  state.nj.value.jobTagEvidence = '  学院就业中心人工复核  '
  const saveRequest = state.saveDraft()
  assert.equal(app.requests[2].path, '/admin/job-post/tagged-job')
  const payload = JSON.parse(app.requests[2].options.body)
  assert.deepEqual(payload.jobTags, ['COLLEGE_REFERRAL'])
  assert.equal(payload.jobTagPolicyVersion, adminJobTags.JOB_TAG_POLICY_VERSION)
  assert.equal(payload.jobTagEvidence, '学院就业中心人工复核')
  assert.equal(payload.expectedUpdatedAt, '2026-10-17T08:09:10.123')

  const conflict = Object.assign(new Error('岗位已更新'), { code:409, status:409 })
  app.requests[2].reject(conflict)
  await saveRequest
  assert.equal(app.requests.length, 3, 'conflicts must not retry or refresh over the editor')
  assert.deepEqual(state.nj.value.jobTags, ['COLLEGE_REFERRAL'])
  assert.equal(state.nj.value.jobTagEvidence, '  学院就业中心人工复核  ')
  assert.match(app.errors.at(-1), /当前表单已保留/)
  app.unmount()
})
