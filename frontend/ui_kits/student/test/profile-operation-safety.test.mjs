import test from 'node:test'
import assert from 'node:assert/strict'
import {
  classifyResumeParseResult,
  hasUnsavedFormDraft,
} from '../src/lib/profileOperationSafety.mjs'

test('unsaved profile and resume drafts are detected against the loaded snapshot', () => {
  const loaded = { major: '新闻学', remark: '' }
  const snapshot = JSON.stringify(loaded)

  assert.equal(hasUnsavedFormDraft(loaded, snapshot), false)
  assert.equal(hasUnsavedFormDraft({ ...loaded, major: '传播学' }, snapshot), true)
  assert.equal(hasUnsavedFormDraft(loaded, ''), false)
})

test('resume parsing handles every deployed and legacy result status explicitly', () => {
  assert.equal(classifyResumeParseResult({ parseStatus: 'SUCCESS' }), 'success')
  assert.equal(classifyResumeParseResult({ parseStatus: 'NO_FIELDS' }), 'no-fields')
  assert.equal(classifyResumeParseResult({ parseStatus: 'ALGORITHM_FAILED' }), 'failure')
  assert.equal(classifyResumeParseResult({ parseStatus: 'UPDATE_FAILED' }), 'failure')
  assert.equal(classifyResumeParseResult({ parseStatus: 'FAILED' }), 'failure')
  assert.equal(classifyResumeParseResult({ parseStatus: 'NOT_REQUESTED' }, false), 'uploaded')
  assert.equal(classifyResumeParseResult({}, false), 'uploaded')
  assert.equal(classifyResumeParseResult({ parseStatus: 'UNKNOWN' }), 'failure')
  assert.equal(classifyResumeParseResult({ parseStatus: 'NOT_REQUESTED' }), 'failure')
})
