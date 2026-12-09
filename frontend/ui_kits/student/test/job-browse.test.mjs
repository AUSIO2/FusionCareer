import test from 'node:test'
import assert from 'node:assert/strict'
import {
  normalizeBrowseState,
  hasBrowseQuery,
  browseStateToQuery,
  sameBrowseState,
  browseFilterKey,
  buildJobListParams,
  parsePageTarget,
  saveBrowseSnapshot,
  readBrowseSnapshot,
} from '../src/lib/jobBrowse.mjs'

const fullState = {
  keyword: '传媒 & AI/产品',
  province: '江苏',
  provinceCode: '320000',
  city: '盐城',
  cityCode: '320900',
  category: 'ENTERPRISE',
  recruit: 'BIG_INTERNSHIP',
  duration: 'THREE_TO_SIX_MONTHS',
  days: 'THREE_TO_FOUR_DAYS',
  mode: 'HYBRID',
  tags: [],
  sort: 'deadline',
  page: 8,
}

function makeStorage() {
  const values = new Map()
  return {
    values,
    getItem(key) { return values.get(key) ?? null },
    setItem(key, value) { values.set(key, String(value)) },
  }
}

test('shareable job list state round trips through the URL', () => {
  const query = browseStateToQuery(fullState)
  const restored = normalizeBrowseState(Object.fromEntries(new URLSearchParams(query)))
  assert.deepEqual(restored, fullState)
  assert.equal(hasBrowseQuery({ campaign: 'fall' }), false)
  assert.equal(hasBrowseQuery({ page: '8' }), true)
  assert.equal(sameBrowseState(fullState, restored), true)
})

test('invalid filters and pages never reach the backend', () => {
  const restored = normalizeBrowseState({
    keyword: '  ' + 'a'.repeat(250) + '  ',
    province: '__proto__',
    city: '深圳',
    category: 'ADMIN',
    recruit: 'FULL_TIME',
    duration: '3-6',
    days: '3',
    mode: 'BOTH',
    sort: 'salary; DROP TABLE job',
    page: String(Number.MAX_SAFE_INTEGER + 1),
  })
  assert.deepEqual(restored, {
    keyword: 'a'.repeat(200), province: '', provinceCode: '', city: '', cityCode: '', category: '', recruit: '',
    duration: '', days: '', mode: '', tags: [], sort: 'newest', page: 1,
  })
  assert.equal(normalizeBrowseState({ province: '江苏', city: '深圳' }).city, '')
  assert.equal(normalizeBrowseState({ province: '浙江', city: '台州' }).city, '台州')
  assert.deepEqual(normalizeBrowseState({ province: '辽宁省', city: '沈阳市' }), {
    keyword:'', province:'辽宁', provinceCode:'210000', city:'沈阳', cityCode:'210100',
    category:'', recruit:'', duration:'', days:'', mode:'', tags:[], sort:'newest', page:1,
  })
  for (const page of ['', '-1', '0', '1.5', 'NaN', 'Infinity', null]) {
    assert.equal(normalizeBrowseState({ page }).page, 1)
  }
})

test('changing a filter resets pagination identity but sort and page do not', () => {
  assert.equal(browseFilterKey(fullState), browseFilterKey({ ...fullState, page: 1, sort: 'newest' }))
  assert.notEqual(browseFilterKey(fullState), browseFilterKey({ ...fullState, city: '南京' }))
  assert.notEqual(browseFilterKey(fullState), browseFilterKey({ ...fullState, keyword: '记者' }))
})

test('backend params use validated structured fields and omit unsafe salary filters', () => {
  assert.deepEqual(Object.fromEntries(buildJobListParams(fullState)), {
    page: '8',
    size: '10',
    sortBy: 'DEADLINE',
    keyword: '传媒 & AI/产品',
    workProvince: '江苏',
    workCity: '盐城',
    provinceCode: '320000',
    cityCode: '320900',
    jobCategory: 'ENTERPRISE',
    recruitType: 'BIG_INTERNSHIP',
    workPeriodType: 'THREE_TO_SIX_MONTHS',
    workDurationType: 'THREE_TO_FOUR_DAYS',
    workMode: 'HYBRID',
  })
  const campus = buildJobListParams({ ...fullState, recruit: 'CAMPUS_RECRUITMENT' })
  assert.equal(campus.has('workPeriodType'), false)
  assert.equal(campus.has('workDurationType'), false)
  assert.equal(campus.has('workMode'), false)
  assert.equal(campus.has('salaryMin'), false)
  assert.equal(campus.has('salaryMax'), false)
})

test('governed tags round trip in stable order and only reach the backend when enabled', () => {
  const tagged = normalizeBrowseState({
    tags:['COLLEGE_REFERRAL, UNKNOWN', 'BIG_COMPANY', 'BIG_COMPANY'],
    page:2,
  })
  assert.deepEqual(tagged.tags, ['BIG_COMPANY', 'COLLEGE_REFERRAL'])
  assert.equal(browseStateToQuery(tagged).tags, 'BIG_COMPANY,COLLEGE_REFERRAL')
  assert.throws(() => buildJobListParams(tagged), /标签暂不可用/)
  assert.equal(buildJobListParams(tagged, 10, { jobTagsEnabled:true }).get('jobTags'),
    'BIG_COMPANY,COLLEGE_REFERRAL')
})

test('page jumps reject blank, fractional and out-of-range input', () => {
  assert.equal(parsePageTarget('1', 40), 1)
  assert.equal(parsePageTarget(' 40 ', 40), 40)
  for (const value of [undefined, null, '', ' ', 0, -1, 1.5, 41, 'NaN', 'Infinity']) {
    assert.equal(parsePageTarget(value, 40), null)
  }
})

test('session snapshots restore state and scroll without crossing accounts', () => {
  const storage = makeStorage()
  saveBrowseSnapshot(fullState, 642, 'student-a', storage)
  assert.deepEqual(readBrowseSnapshot('student-a', storage), { state: fullState, scrollY: 642 })
  assert.equal(readBrowseSnapshot('student-b', storage), null)
  saveBrowseSnapshot({ keyword: '新闻', page: 3 }, 125, 'student-b', storage)
  assert.equal(readBrowseSnapshot('student-a', storage).state.page, 8)
  assert.equal(readBrowseSnapshot('student-b', storage).state.page, 3)
})

test('blocked session storage degrades to same-tab memory', () => {
  const storage = {
    getItem() { throw new Error('blocked') },
    setItem() { throw new Error('blocked') },
  }
  assert.doesNotThrow(() => saveBrowseSnapshot(fullState, 401, 'blocked-a', storage))
  assert.deepEqual(readBrowseSnapshot('blocked-a', storage), { state: fullState, scrollY: 401 })
  assert.equal(readBrowseSnapshot('blocked-b', storage), null)
})
