import test from 'node:test'
import assert from 'node:assert/strict'
import {
  ADMIN_JOB_TAG_OPTIONS,
  JOB_TAG_POLICY_VERSION,
  adminJobTagsChanged,
  buildAdminJobTagPatch,
  normalizeAdminJobTags,
} from '../src/lib/adminJobTags.mjs'

test('tag options are the two governed manual labels', () => {
  assert.deepEqual(ADMIN_JOB_TAG_OPTIONS.map(readOption => readOption.value), [
    'BIG_COMPANY', 'COLLEGE_REFERRAL',
  ])
})

test('normalization only keeps known unique labels in stable order', () => {
  assert.deepEqual(normalizeAdminJobTags([
    'COLLEGE_REFERRAL', 'UNKNOWN', 'BIG_COMPANY', 'COLLEGE_REFERRAL', null,
  ]), ['BIG_COMPANY', 'COLLEGE_REFERRAL'])
  assert.equal(adminJobTagsChanged(['BIG_COMPANY'], ['BIG_COMPANY']), false)
  assert.equal(adminJobTagsChanged([], ['BIG_COMPANY']), true)
})

test('disabled, unchanged and untagged create flows omit the governed patch', () => {
  assert.deepEqual(buildAdminJobTagPatch({
    enabled:false, tags:['BIG_COMPANY'], baselineTags:[], evidence:'不应进入请求',
  }), {})
  assert.deepEqual(buildAdminJobTagPatch({
    enabled:true, tags:['BIG_COMPANY'], baselineTags:['BIG_COMPANY'], evidence:'',
  }), {})
  assert.deepEqual(buildAdminJobTagPatch({
    enabled:true, creating:true, tags:[], baselineTags:[], evidence:'',
  }), {})
})

test('create, update and explicit clear produce the three-state API contract', () => {
  assert.deepEqual(buildAdminJobTagPatch({
    enabled:true,
    creating:true,
    tags:['COLLEGE_REFERRAL', 'BIG_COMPANY'],
    evidence:'  学院就业中心人工确认  ',
  }), {
    jobTags:['BIG_COMPANY', 'COLLEGE_REFERRAL'],
    jobTagPolicyVersion:JOB_TAG_POLICY_VERSION,
    jobTagEvidence:'学院就业中心人工确认',
  })

  assert.deepEqual(buildAdminJobTagPatch({
    enabled:true,
    tags:[],
    baselineTags:['BIG_COMPANY'],
    evidence:'复核后不再符合大厂标准',
    expectedUpdatedAt:'2026-10-17T08:09:10.123',
  }), {
    jobTags:[],
    jobTagPolicyVersion:JOB_TAG_POLICY_VERSION,
    jobTagEvidence:'复核后不再符合大厂标准',
    expectedUpdatedAt:'2026-10-17T08:09:10.123',
  })
})

test('changed tags require evidence and an untouched server version on update', () => {
  assert.throws(() => buildAdminJobTagPatch({
    enabled:true, tags:['BIG_COMPANY'], baselineTags:[], evidence:'   ',
    expectedUpdatedAt:'2026-10-17T08:09:10.123',
  }), /核验依据/)
  assert.throws(() => buildAdminJobTagPatch({
    enabled:true, tags:['BIG_COMPANY'], baselineTags:[], evidence:'人工确认',
  }), /岗位版本/)
  assert.throws(() => buildAdminJobTagPatch({
    enabled:true, creating:true, tags:['BIG_COMPANY'], policyVersion:'v'.repeat(65), evidence:'人工确认',
  }), /64/)
  assert.throws(() => buildAdminJobTagPatch({
    enabled:true, creating:true, tags:['BIG_COMPANY'], evidence:'依'.repeat(513),
  }), /512/)
})

