import assert from 'node:assert/strict'
import { filterOptions } from '../src/lib/filterOptions.mjs'
import {
  cityCodeForName,
  provinceCodeForName,
} from '../src/lib/regionCodes.mjs'

assert.deepEqual(filterOptions(['上海', '山东', '北京'], ' 山 '), ['山东'])
assert.deepEqual(filterOptions(['全部城市', '杭州'], ''), ['全部城市', '杭州'])
assert.equal(provinceCodeForName('辽宁'), provinceCodeForName('辽宁省'))
assert.equal(provinceCodeForName('北京'), '110000')
assert.equal(cityCodeForName('北京', '110000'), '110100')

console.log('region select smoke: ok')
