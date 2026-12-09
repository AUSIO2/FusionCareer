import test from 'node:test'
import assert from 'node:assert/strict'
import { readFile } from 'node:fs/promises'
import {
  buildFeedbackQuery,
  normalizeFeedbackPage,
  normalizeFeedbackSummary,
  sanitizeFeedbackRoute,
  strictFeedbackCapabilities,
  validateFeedbackFiles,
} from '../src/lib/feedback.mjs'

test('feedback capabilities fail closed and require literal booleans', () => {
  assert.deepEqual(strictFeedbackCapabilities({ readEnabled:'true', writeEnabled:true }), {
    readEnabled:false, writeEnabled:false, adminEnabled:false, attachmentsEnabled:false,
  })
  assert.deepEqual(strictFeedbackCapabilities({
    readEnabled:true, writeEnabled:true, adminEnabled:true, attachmentsEnabled:true,
  }), {
    readEnabled:true, writeEnabled:true, adminEnabled:true, attachmentsEnabled:true,
  })
})

test('feedback IDs remain strings and unknown enums are normalized', () => {
  assert.equal(normalizeFeedbackSummary({ id:9223372036854775000 }), null)
  const value = normalizeFeedbackSummary({
    id:'9223372036854775000', category:'FORGED', status:'FORGED', priority:'FORGED',
  })
  assert.equal(value.id, '9223372036854775000')
  assert.equal(value.category, 'OTHER')
  assert.equal(value.status, 'PENDING')
  assert.equal(value.priority, 'NORMAL')
})

test('feedback list query validates filters and bounds keyword', () => {
  const query = buildFeedbackQuery({
    status:'PROCESSING', category:'SYSTEM_PROBLEM', priority:'HIGH',
    sourcePortal:'ADMIN_PORTAL', keyword:' x '.repeat(80), onlyMine:true,
  }, 2, true)
  assert.equal(query.get('page'), '2')
  assert.equal(query.get('status'), 'PROCESSING')
  assert.equal(query.get('category'), 'SYSTEM_PROBLEM')
  assert.equal(query.get('priority'), 'HIGH')
  assert.equal(query.get('sourcePortal'), 'ADMIN_PORTAL')
  assert.equal(query.get('onlyMine'), 'true')
  assert.equal(query.get('keyword').length, 100)
  assert.deepEqual(normalizeFeedbackPage({ list:[{ id:'1' }], totalPages:-1 }).list.map(item => item.id), ['1'])
})

test('feedback route drops query data and files are limited', () => {
  assert.equal(sanitizeFeedbackRoute('#/admin?token=secret'), '#/admin')
  assert.equal(sanitizeFeedbackRoute('https://outside.example/'), '')
  const png = { name:'one.png', type:'image/png', size:1024 }
  assert.equal(validateFeedbackFiles([png], true).ok, true)
  assert.equal(validateFeedbackFiles([png], false).ok, false)
  assert.equal(validateFeedbackFiles(Array(4).fill(png), true).ok, false)
})

test('feedback entry placement matches client and admin requirements', async () => {
  const navbar = await readFile(new URL('../src/components/UserNavbar.vue', import.meta.url), 'utf8')
  const admin = await readFile(new URL('../src/views/AdminView.vue', import.meta.url), 'utf8')
  const router = await readFile(new URL('../src/router/index.js', import.meta.url), 'utf8')
  assert.match(navbar, /class="feedback-top-link"/)
  assert.match(navbar, />用户反馈</)
  assert.match(admin, /sidebar-feedback/)
  assert.match(admin, /margin-top:auto/)
  assert.match(router, /path: '\/feedback'/)
})
