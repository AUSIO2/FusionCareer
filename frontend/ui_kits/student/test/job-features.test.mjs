import test from 'node:test'
import assert from 'node:assert/strict'
import {
  loadJobCapabilities,
  loadJobFavorites,
  normalizeFavoritePage,
  normalizeJobCapabilities,
  normalizeJobId,
  readKnownJobTags,
  writeJobFavorite,
} from '../src/lib/jobFeatures.mjs'

test('capabilities fail closed and require literal booleans', async () => {
  assert.deepEqual(normalizeJobCapabilities({
    favoritesReadEnabled: 'true',
    favoritesWriteEnabled: true,
    labelsAdminEnabled: 1,
    labelsPublicEnabled: false,
  }), {
    favoritesReadEnabled: false,
    favoritesWriteEnabled: false,
    labelsAdminEnabled: false,
    labelsPublicEnabled: false,
  })
  assert.deepEqual(normalizeJobCapabilities({
    favoritesReadEnabled: true,
    favoritesWriteEnabled: true,
    labelsAdminEnabled: true,
    labelsPublicEnabled: true,
  }), {
    favoritesReadEnabled: true,
    favoritesWriteEnabled: true,
    labelsAdminEnabled: true,
    labelsPublicEnabled: true,
  })
  assert.deepEqual(await loadJobCapabilities(async () => { throw new Error('offline') }),
    normalizeJobCapabilities(null))
})

test('job IDs remain strings and unsafe numeric IDs are rejected', () => {
  assert.equal(normalizeJobId('2094674091431800833'), '2094674091431800833')
  assert.equal(normalizeJobId(42), '42')
  assert.equal(normalizeJobId(2094674091431800833), '')
  assert.equal(normalizeJobId('job-1'), '')
  assert.equal(normalizeJobId('0'), '')
})

test('known governed tags are ordered, deduplicated and unknown values ignored', () => {
  assert.deepEqual(readKnownJobTags({
    jobTags: ['COLLEGE_REFERRAL', 'UNKNOWN', 'BIG_COMPANY', 'BIG_COMPANY'],
  }), [
    { value:'BIG_COMPANY', label:'大厂', badgeClass:'badge-blue' },
    { value:'COLLEGE_REFERRAL', label:'学院内推', badgeClass:'badge-gold' },
  ])
  assert.deepEqual(readKnownJobTags({ jobTags:'BIG_COMPANY' }), [])
})

test('favorite tombstones discard stray live job data', () => {
  const page = normalizeFavoritePage({
    list:[{
      jobPostId:'2094674091431800833', available:false,
      savedPositionName:'旧岗位', savedCompanyName:'旧单位',
      job:{ id:'2094674091431800833', positionName:'不应泄露' },
    }],
    total:1, page:1, size:20, totalPages:1,
  })
  assert.equal(page.list[0].available, false)
  assert.equal(page.list[0].job, null)
  assert.equal(page.list[0].savedPositionName, '旧岗位')
})

test('available favorite requires a matching string job ID', () => {
  assert.throws(() => normalizeFavoritePage({
    list:[{ jobPostId:'11', available:true, job:{ id:'12' } }],
    total:1, page:1, size:20, totalPages:1,
  }), /数据不一致/)
})

test('favorite API helpers use server endpoints and preserve IDs', async () => {
  const calls = []
  const readJson = async (path, options) => {
    calls.push({ path, options })
    if (path.startsWith('/job/favorites?')) {
      return { list:[], total:0, page:2, size:20, totalPages:0 }
    }
    return null
  }
  const page = await loadJobFavorites(readJson, 2, 20)
  assert.equal(page.page, 2)
  await writeJobFavorite(readJson, '2094674091431800833', true)
  await writeJobFavorite(readJson, '2094674091431800833', false)
  assert.deepEqual(calls.map(call => [call.path, call.options?.method]), [
    ['/job/favorites?page=2&size=20', undefined],
    ['/job/favorites/2094674091431800833', 'PUT'],
    ['/job/favorites/2094674091431800833', 'DELETE'],
  ])
})
