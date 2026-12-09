import test from 'node:test'
import assert from 'node:assert/strict'
import {
  formatCities,
  formatEducation,
  jobRegionCodePayload,
  normalizeJobRequirements,
} from '../src/lib/jobRequirements.mjs'

test('normalizes multi-value job requirements and preserves legacy fields', () => {
  const job = normalizeJobRequirements({
    reqEduLevels: ['ACADEMIC_MASTER', 'PROFESSIONAL_MASTER'],
    workCities: ['上海', '北京'],
  })
  assert.equal(job.reqEduLevel, 'ACADEMIC_MASTER')
  assert.equal(job.workCity, '上海')
  assert.deepEqual(job.cityCodes, ['310100', '110100'])
  assert.equal(job.provinceCode, '')
  assert.equal(formatEducation(job), '学术硕士研究生、专业硕士研究生')
  assert.equal(formatCities(job), '上海、北京')
})

test('reads existing singular requirements without changing their meaning', () => {
  const job = normalizeJobRequirements({ reqEduLevel: 'DOCTORAL', workCity: '广州' })
  assert.deepEqual(job.reqEduLevels, ['DOCTORAL'])
  assert.deepEqual(job.workCities, ['广州'])
  assert.deepEqual(job.cityCodes, ['440100'])
  assert.equal(formatEducation({ reqEduLevel: 'BACHELOR' }), '本科生')
})

test('admin payload sends complete multi-city codes and leaves special regions uncoded', () => {
  assert.deepEqual(jobRegionCodePayload({
    workProvince:'辽宁省', workCities:['沈阳', '大连'],
  }), { provinceCode:'210000', cityCodes:['210100', '210200'] })
  assert.deepEqual(jobRegionCodePayload({
    workProvince:'海外', workCities:['新加坡'],
  }), { provinceCode:null, cityCodes:null })
})
