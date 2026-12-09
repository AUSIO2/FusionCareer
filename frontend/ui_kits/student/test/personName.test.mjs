import assert from 'node:assert/strict'
import test from 'node:test'
import { normalizePersonName, personLabel, personName } from '../src/lib/personName.mjs'

test('real names take priority over account usernames', () => {
  assert.equal(personName({ realName: ' 张同学 ', username: '202600001', studentId: '202600001' }), '张同学')
  assert.equal(personName({ realName: 'Jane Smith', username: 'visitor-1', studentId: 'visitor-1' }), 'Jane Smith')
})

test('account identifiers are not presented as names', () => {
  for (const name of ['202600001', ' ２０２６００００１ ', '2026 00001', 'null', 'undefined', 202600001]) {
    assert.equal(normalizePersonName(name, '202600001'), '')
  }
  assert.equal(personName({ realName: 'VISITOR-01', username: 'visitor-01', studentId: 'visitor-01' }), '未填写姓名')
  assert.equal(personName({ username: '202600001', studentId: '202600001' }, '管理员'), '管理员')
})

test('legacy actual names remain usable without profile records', () => {
  assert.equal(personName({ username: '王老师', studentId: '202600002' }), '王老师')
  assert.equal(personName({ realName: '202600002', username: '陈同学', studentId: '202600002' }), '陈同学')
  assert.equal(personName(null), '未填写姓名')
})

test('confirmation labels identify the account explicitly instead of calling an ID a name', () => {
  assert.equal(personLabel({ realName: '李老师', studentId: '202600003' }), '李老师（学工号：202600003）')
  assert.equal(personLabel({ username: '202600003', studentId: '202600003' }), '用户（学工号：202600003）')
})
