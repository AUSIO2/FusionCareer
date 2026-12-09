import test from 'node:test'
import assert from 'node:assert/strict'
import {
  cityCodeForName,
  provinceCodeForName,
  resolveJobRegionCodes,
} from '../src/lib/regionCodes.mjs'

test('province suffix aliases share one identity without changing display text', () => {
  assert.equal(provinceCodeForName('辽宁'), '210000')
  assert.equal(provinceCodeForName('辽宁省'), '210000')
  const job = { workProvince:'辽宁省', workCities:['沈阳'] }
  assert.deepEqual(resolveJobRegionCodes(job), {
    provinceCode:'210000', cityCodes:['210100'],
  })
  assert.equal(job.workProvince, '辽宁省')
})

test('municipalities keep separate province and prefecture codes', () => {
  assert.equal(provinceCodeForName('北京'), '110000')
  assert.equal(cityCodeForName('北京市', '北京'), '110100')
  assert.deepEqual(resolveJobRegionCodes({
    workProvince:'北京', workCities:['北京'],
  }), { provinceCode:'110000', cityCodes:['110100'] })
})

test('multiple displayed cities retain order and receive aligned codes', () => {
  assert.deepEqual(resolveJobRegionCodes({
    workProvince:'辽宁',
    workCities:['沈阳', '大连', '鞍山'],
  }), {
    provinceCode:'210000',
    cityCodes:['210100', '210200', '210300'],
  })
})

test('nationwide, overseas and unknown concepts never fabricate codes', () => {
  for (const workProvince of ['全国', '海外', '未知']) {
    assert.deepEqual(resolveJobRegionCodes({ workProvince, workCities:['北京'] }), {
      provinceCode:'', cityCodes:[],
    })
  }
})

test('partial city resolution withholds the whole code array for legacy compatibility', () => {
  assert.deepEqual(resolveJobRegionCodes({
    workProvince:'云南', workCities:['昆明', '大理'],
  }), { provinceCode:'530000', cityCodes:[] })
})
