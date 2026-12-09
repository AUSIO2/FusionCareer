import test from 'node:test'
import assert from 'node:assert/strict'
import {
  ADMIN_JOB_PROVINCES,
  ADMIN_JOB_SORT_OPTIONS,
  ADMIN_RECRUIT_TYPES,
  DRAFT_JOB_SORT_OPTIONS,
  buildAdminDraftListParams,
  buildAdminJobListParams,
  canRestoreRecycledJob,
  isMergedDuplicateRecycleReason,
  normalizeAdminJobFilters,
  normalizeAdminJobSort,
  normalizeDraftJobSort,
} from '../src/lib/adminJobFilters.mjs'

test('empty admin filters request the first page without restricting job status', () => {
  assert.deepEqual(Object.fromEntries(buildAdminJobListParams({})), { page:'1', size:'20', sortBy:'NEWEST' })
})

test('draft requests support newest and both deadline directions', () => {
  assert.deepEqual(Object.fromEntries(buildAdminDraftListParams('', 'newest')), {
    page:'1', size:'20', status:'OFFLINE', sortBy:'NEWEST',
  })
  assert.deepEqual(Object.fromEntries(buildAdminDraftListParams(' 编辑 ', 'deadlineAsc', 3)), {
    page:'3', size:'20', status:'OFFLINE', sortBy:'DEADLINE',
    keyword:'编辑', fullText:'true',
  })
  assert.equal(buildAdminDraftListParams('', 'deadlineDesc').get('sortBy'), 'DEADLINE_DESC')
  assert.equal(normalizeDraftJobSort('unexpected'), 'newest')
  assert.deepEqual(DRAFT_JOB_SORT_OPTIONS.map(option => option.value),
    ['newest', 'deadlineAsc', 'deadlineDesc'])
})

test('admin filters combine keyword, region, category, recruit type and status', () => {
  assert.deepEqual(Object.fromEntries(buildAdminJobListParams({
    keyword:' 编辑 ', province:'广东', city:'深圳', category:'MEDIA',
    recruit:'DAILY_INTERNSHIP', status:'OFFLINE',
  }, 3)), {
    page:'3', size:'20', sortBy:'NEWEST', keyword:'编辑', fullText:'true', workProvince:'广东', workCity:'深圳',
    provinceCode:'440000', cityCode:'440300',
    jobCategory:'MEDIA', recruitType:'DAILY_INTERNSHIP', status:'OFFLINE',
  })
})

test('recommended status uses the backend published plus recommended contract', () => {
  const recommended = buildAdminJobListParams({ status:'RECOMMENDED', category:'ENTERPRISE' })
  assert.equal(recommended.get('status'), 'PUBLISHED')
  assert.equal(recommended.get('recommended'), 'true')
  assert.equal(recommended.get('jobCategory'), 'ENTERPRISE')
  assert.equal(buildAdminJobListParams({ status:'OFFLINE' }).has('recommended'), false)
})

test('invalid enums and a city from another province never reach the request', () => {
  assert.deepEqual(normalizeAdminJobFilters({
    province:'广东', city:'杭州', category:'unknown', recruit:'unknown', status:'unknown',
  }), {
    keyword:'', province:'广东', provinceCode:'440000', city:'', cityCode:'', category:'', recruit:'', status:'', sort:'newest',
  })
  assert.equal(buildAdminJobListParams({ province:'unknown', city:'深圳' }).has('workCity'), false)
  for (const page of [0, -1, 1.5, NaN, true, '2']) {
    assert.equal(buildAdminJobListParams({}, page).get('page'), '1')
  }
})

test('query construction does not mutate filters and bounds keyword length', () => {
  const input = Object.freeze({ keyword:'x'.repeat(250), province:'上海', city:'上海' })
  const result = buildAdminJobListParams(input)
  assert.equal(result.get('keyword').length, 200)
  assert.equal(input.keyword.length, 250)
})

test('admin options cover valid backend-only recruitment types and overseas locations', () => {
  assert.ok(ADMIN_RECRUIT_TYPES.some(item => item.value === 'CAMPUS_SCREENING'))
  assert.ok(ADMIN_RECRUIT_TYPES.some(item => item.value === 'BOTH_INTERNSHIP'))
  assert.ok(ADMIN_RECRUIT_TYPES.some(item => item.value === 'OTHER'))
  assert.ok(ADMIN_JOB_PROVINCES.海外.includes('新加坡'))
  const params = buildAdminJobListParams({
    province:'海外', city:'新加坡', recruit:'CAMPUS_SCREENING',
  })
  assert.equal(params.get('workProvince'), '海外')
  assert.equal(params.get('workCity'), '新加坡')
  assert.equal(params.has('provinceCode'), false)
  assert.equal(params.has('cityCode'), false)
  assert.equal(params.get('recruitType'), 'CAMPUS_SCREENING')
})

test('legacy suffix display values submit both names and stable codes', () => {
  const params = buildAdminJobListParams({ province:'辽宁省', city:'沈阳市' })
  assert.equal(params.get('workProvince'), '辽宁')
  assert.equal(params.get('provinceCode'), '210000')
  assert.equal(params.get('workCity'), '沈阳')
  assert.equal(params.get('cityCode'), '210100')
})

test('merged duplicate recycle reasons cannot be restored one row at a time', () => {
  assert.equal(isMergedDuplicateRecycleReason('重复岗位，已合并至岗位 123456'), true)
  assert.equal(canRestoreRecycledJob({ recycleReason:'重复岗位，已合并至岗位 123456' }), false)
  assert.equal(canRestoreRecycledJob({ recycleReason:'人工删除', restorable:false }), false)
  assert.equal(canRestoreRecycledJob({ recycleReason:'人工删除', restorable:true }), true)
  assert.equal(isMergedDuplicateRecycleReason('人工删除'), false)
  assert.equal(isMergedDuplicateRecycleReason('dedup-evidence:v1;keeper=123'), false)
})


test('both management views share full-text, category, recruitment and deadline ordering', () => {
  const input = { keyword:' 正文独有关键词 ', category:'MEDIA', recruit:'BOTH_INTERNSHIP', sort:'deadlineDesc' }
  const published = buildAdminJobListParams({ ...input, status:'PUBLISHED' }, 2)
  const draft = buildAdminJobListParams({ ...input, status:'OFFLINE' }, 2)
  for (const params of [published, draft]) {
    assert.equal(params.get('keyword'), '正文独有关键词')
    assert.equal(params.get('fullText'), 'true')
    assert.equal(params.get('jobCategory'), 'MEDIA')
    assert.equal(params.get('recruitType'), 'BOTH_INTERNSHIP')
    assert.equal(params.get('sortBy'), 'DEADLINE_DESC')
    assert.equal(params.get('page'), '2')
  }
  assert.equal(published.get('status'), 'PUBLISHED')
  assert.equal(draft.get('status'), 'OFFLINE')
  assert.equal(ADMIN_JOB_SORT_OPTIONS, DRAFT_JOB_SORT_OPTIONS)
  assert.equal(normalizeAdminJobSort('unexpected'), 'newest')
  assert.equal(buildAdminJobListParams({ sort:'deadlineAsc' }).get('sortBy'), 'DEADLINE')
})

test('query reset omits full-text matching and validates page size for either view', () => {
  for (const size of [0, -1, 1.5, NaN, true, '20']) {
    assert.equal(buildAdminJobListParams({}, 1, size).get('size'), '20')
  }
  assert.equal(buildAdminJobListParams({}, 1, 50).get('size'), '50')
  const reset = buildAdminJobListParams({ keyword:'   ', sort:'invalid' })
  assert.equal(reset.has('keyword'), false)
  assert.equal(reset.has('fullText'), false)
  assert.equal(reset.get('sortBy'), 'NEWEST')
  assert.equal(buildAdminDraftListParams(' ', 'deadlineDesc', 1, 50).get('status'), 'OFFLINE')
})
