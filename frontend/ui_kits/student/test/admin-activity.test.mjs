import test from 'node:test'
import assert from 'node:assert/strict'
import {
  activityCsv, activityRangeStartsBeforeCollection, adminActivityLaunchRange, adminActivityRange, buildActivityQuery,
  normalizeActivityPage, normalizeActivitySummary,
} from '../src/lib/adminActivity.mjs'

test('preset ranges use inclusive Beijing dates across UTC midnight and year boundaries', () => {
  const now = new Date('2026-12-31T16:30:00Z')
  assert.deepEqual(adminActivityRange(1, now), { from: '2027-01-01', to: '2027-01-01' })
  assert.deepEqual(adminActivityRange(7, now), { from: '2026-12-26', to: '2027-01-01' })
  assert.deepEqual(adminActivityRange(30, now), { from: '2026-12-03', to: '2027-01-01' })
  assert.deepEqual(adminActivityRange(7, new Date('2026-11-24T15:59:59Z')), {
    from: '2026-11-18', to: '2026-11-24',
  })
  assert.throws(() => adminActivityRange(15, now), /今天、近 7 天或近 30 天/)
})

test('launch range uses Beijing today and only appears within the inclusive 366-day limit', () => {
  assert.equal(adminActivityLaunchRange(new Date('2026-10-15T15:59:59Z')), null)
  assert.deepEqual(adminActivityLaunchRange(new Date('2026-10-15T16:00:00Z')), {
    from: '2026-10-16', to: '2026-10-16',
  })
  assert.deepEqual(adminActivityLaunchRange(new Date('2026-11-23T16:00:00Z')), {
    from: '2026-10-16', to: '2026-11-24',
  })
  const last = adminActivityLaunchRange(new Date('2027-10-16T15:59:59Z'))
  assert.deepEqual(last, { from: '2026-10-16', to: '2027-10-16' })
  assert.doesNotThrow(() => buildActivityQuery(last))
  assert.equal(adminActivityLaunchRange(new Date('2027-10-16T16:00:00Z')), null)
})

test('same-day summary query includes its entire selected day and has no detail filters', () => {
  const query = buildActivityQuery({ from: '2026-11-24', to: '2026-11-24' })
  assert.deepEqual(Object.fromEntries(query), {
    from: '2026-11-24', to: '2026-11-24', cohort: 'STUDENT',
  })
})

test('detail type and paging are added only through event query extras', () => {
  const filters = { from: '2026-11-01', to: '2026-11-24', cohort: 'ALL', eventType: 'LOGIN' }
  assert.equal(buildActivityQuery(filters).has('eventType'), false)
  assert.deepEqual(Object.fromEntries(buildActivityQuery(filters, { eventType: 'LOGIN', page: 2, size: 20 })), {
    from: '2026-11-01', to: '2026-11-24', cohort: 'ALL', eventType: 'LOGIN', page: '2', size: '20',
  })
  assert.equal(buildActivityQuery(filters, { eventType: '' }).has('eventType'), false)
  assert.deepEqual(filters, { from: '2026-11-01', to: '2026-11-24', cohort: 'ALL', eventType: 'LOGIN' })
})

test('range validation rejects missing, impossible, reversed dates and more than 366 inclusive days', () => {
  assert.throws(() => buildActivityQuery({ from: '2026-11-24' }), /填写开始日期和结束日期/)
  for (const from of ['2026-02-29', '2026-02-30', '0000-01-01', '2026-2-01', 'not-a-date']) {
    assert.throws(() => buildActivityQuery({ from, to: '2026-11-24' }), /有效日期/)
  }
  assert.throws(() => buildActivityQuery({ from: '2026-11-25', to: '2026-11-24' }), /不能早于/)
  assert.doesNotThrow(() => buildActivityQuery({ from: '2024-01-01', to: '2024-12-31' }))
  assert.throws(() => buildActivityQuery({ from: '2024-01-01', to: '2025-01-01' }), /366/)
  assert.doesNotThrow(() => buildActivityQuery({ from: '2026-01-01', to: '2027-01-01' }))
  assert.throws(() => buildActivityQuery({ from: '2026-01-01', to: '2027-01-02' }), /366/)
})

test('query rejects unsupported scopes/types and invalid pagination instead of sending them', () => {
  const range = { from: '2026-11-01', to: '2026-11-24' }
  assert.throws(() => buildActivityQuery({ ...range, cohort: 'ADMIN' }), /账号范围/)
  assert.throws(() => buildActivityQuery(range, { eventType: 'ALL' }), /记录类型/)
  for (const page of [0, -1, 1.5, '', '1e2', Infinity]) {
    assert.throws(() => buildActivityQuery(range, { page }), /页码/)
  }
  assert.throws(() => buildActivityQuery(range, { size: 101 }), /每页条数/)
})

test('summary preserves real zero but keeps missing, null, invalid and unsafe counts unavailable', () => {
  const result = normalizeActivitySummary({
    from: '2026-11-01', to: '2026-11-24', cohort: 'STUDENT',
    visitCount: 0, visitorCount: null, loginCount: '7', loginUserCount: false,
    daily: [{ date: '2026-11-01', visitCount: 0, loginCount: -1 }, null],
  })
  assert.equal(result.visitCount, 0)
  assert.equal(result.visitorCount, null)
  assert.equal(result.loginCount, 7)
  assert.equal(result.loginUserCount, null)
  assert.equal(result.firstRecordedAt, null)
  assert.deepEqual(result.daily, [{
    date: '2026-11-01', visitCount: 0, visitorCount: null, loginCount: null, loginUserCount: null,
  }])
  assert.equal(normalizeActivitySummary().visitCount, null)
  assert.equal(normalizeActivitySummary({ visitCount: '9007199254740993' }).visitCount, null)
  assert.equal(normalizeActivitySummary({ visitCount: ' ' }).visitCount, null)
})

test('AI summary normalizes string counts and preserves sparse daily records without zero-filling', () => {
  const result = normalizeActivitySummary({ ai: {
    userCount: '20', sessionCount: '22', roundCount: '71', completedRoundCount: '69',
    cancelledRoundCount: '2', failedRoundCount: '0', unfinishedRoundCount: null,
    firstRecordedAt: '2026-10-16T12:00:00',
    daily: [
      { date: '2026-10-16', userCount: '1', sessionCount: '2', roundCount: '3',
        completedRoundCount: '2', cancelledRoundCount: '0', failedRoundCount: '1', unfinishedRoundCount: '0' },
      { date: '2026-11-24', userCount: '0', roundCount: null },
    ],
  } }).ai
  assert.deepEqual(Object.fromEntries(Object.entries(result).filter(([key]) => key.endsWith('Count'))), {
    userCount: 20, sessionCount: 22, roundCount: 71, completedRoundCount: 69,
    cancelledRoundCount: 2, failedRoundCount: 0, unfinishedRoundCount: null,
  })
  assert.equal(result.firstRecordedAt, '2026-10-16T12:00:00')
  assert.deepEqual(result.daily.map(row => row.date), ['2026-10-16', '2026-11-24'])
  assert.equal(result.daily[0].unfinishedRoundCount, 0)
  assert.equal(result.daily[1].userCount, 0)
  assert.equal(result.daily[1].sessionCount, null)
  assert.equal(result.daily[1].roundCount, null)
})

test('missing or unqueried AI summary always has seven unavailable counts and empty daily records', () => {
  const expected = {
    userCount: null, sessionCount: null, roundCount: null, completedRoundCount: null,
    cancelledRoundCount: null, failedRoundCount: null, unfinishedRoundCount: null,
    firstRecordedAt: null, daily: [],
  }
  for (const raw of [undefined, {}, { ai: null }, { ai: [] }, { ai: {} }]) {
    assert.deepEqual(normalizeActivitySummary(raw).ai, expected)
  }
  assert.equal(normalizeActivitySummary({ ai: { roundCount: '9007199254740993' } }).ai.roundCount, null)
})

test('history normalization preserves original windows and keeps unassociated requests separate from account counts', () => {
  const result = normalizeActivitySummary({
    from: '2026-11-01', to: '2026-11-03', cohort: 'STUDENT',
    visitCount: '5', visitorCount: '3', loginCount: '3', loginUserCount: '2',
    history: {
      collectionStartedAt: '2026-11-24T20:38:25.906',
      loginDetailsRecovered: false,
      siteEntry: {
        requestCount: '1240', from: '2026-11-02T08:10:11+08:00', to: '2026-11-03T12:30:40+08:00',
        daily: [{ date: '2026-11-02', requestCount: '1000' }, { date: '2026-11-03', requestCount: '240' }],
      },
      loginSnapshots: [{
        cohort: 'STUDENT', from: '2026-10-16T00:00:00+08:00', to: '2026-11-15T00:00:00+08:00',
        loginCount: null, loginUserCount: '147', capturedAt: '2026-11-24T11:36:29.297+08:00', coverageStatus: 'PARTIAL',
      }],
      loginDailySnapshots: [{ date: '2026-11-02', loginUserCount: '33', capturedAt: '2026-11-24T11:36:29.297+08:00', coverageStatus: 'PARTIAL' }],
    },
  })
  assert.equal(result.visitCount, 5)
  assert.equal(result.visitorCount, 3)
  assert.equal(result.loginCount, 3)
  assert.equal(result.loginUserCount, 2)
  assert.equal(result.history.siteEntry.requestCount, 1240)
  assert.equal(result.history.siteEntry.from, '2026-11-02T08:10:11+08:00')
  assert.deepEqual(result.history.siteEntry.daily, [
    { date: '2026-11-02', from: '', to: '', requestCount: 1000 },
    { date: '2026-11-03', from: '', to: '', requestCount: 240 },
  ])
  assert.deepEqual(result.history.loginSnapshots[0], {
    cohort: 'STUDENT', from: '2026-10-16T00:00:00+08:00', to: '2026-11-15T00:00:00+08:00',
    loginCount: null, loginUserCount: 147, capturedAt: '2026-11-24T11:36:29.297+08:00', coverageStatus: 'PARTIAL',
  })
  assert.equal(result.history.loginDetailsRecovered, false)
  assert.equal(result.history.loginDailySnapshots[0].loginUserCount, 33)
  assert.equal(result.history.loginDailySnapshots[0].coverageStatus, 'PARTIAL')
})

test('absent history has no invented collection timestamp and unknown historical counts remain null', () => {
  const expected = { collectionStartedAt: null, loginDetailsRecovered: null, siteEntry: null, loginSnapshots: [], loginDailySnapshots: [] }
  for (const value of [undefined, {}, { history: null }, { history: [] }]) {
    assert.deepEqual(normalizeActivitySummary(value).history, expected)
  }
  const result = normalizeActivitySummary({ history: {
    siteEntry: {}, loginSnapshots: [{}], loginDailySnapshots: [{ date: '2026-10-16' }],
  } }).history
  assert.equal(result.siteEntry.requestCount, null)
  assert.equal(result.loginSnapshots[0].loginCount, null)
  assert.equal(result.loginSnapshots[0].loginUserCount, null)
  assert.equal(result.loginDailySnapshots[0].loginUserCount, null)
  assert.equal(result.loginSnapshots[0].coverageStatus, null)
  assert.equal(result.loginDailySnapshots[0].coverageStatus, null)
  assert.equal(result.collectionStartedAt, null)
  assert.equal(result.loginDetailsRecovered, null)
  assert.equal(normalizeActivitySummary({ history: { loginDetailsRecovered: true } }).history.loginDetailsRecovered, true)
})

test('collection comparison uses Shanghai midnight and validates both dates and timestamps', () => {
  const history = { collectionStartedAt: '2026-11-24T20:38:25.906' }
  assert.equal(activityRangeStartsBeforeCollection({ from: '2026-11-24', history }), true)
  assert.equal(activityRangeStartsBeforeCollection({ from: '2026-11-25', history }), false)
  assert.equal(activityRangeStartsBeforeCollection({ from: '2026-11-24', history: { collectionStartedAt: '2026-11-24T00:00:00+08:00' } }), false)
  assert.equal(activityRangeStartsBeforeCollection({ from: '2026-11-24', history: { collectionStartedAt: '2026-11-23T16:00:00Z' } }), false)
  assert.equal(activityRangeStartsBeforeCollection({ from: '2026-11-24', history: { collectionStartedAt: '2026-11-23T16:00:00.001Z' } }), true)
  for (const value of [undefined, {}, { from: '2026-11-24' }, { from: '2026-02-30', history },
    { from: '2026-11-24', history: { collectionStartedAt: 'invalid' } },
    { from: '2026-02-01', history: { collectionStartedAt: '2026-02-30T12:00:00' } },
    { from: '2026-11-24', history: { collectionStartedAt: '2026-11-24T24:00:00' } }]) {
    assert.equal(activityRangeStartsBeforeCollection(value), false)
  }
})

test('event page preserves 64-bit string IDs and avoids inventing identities from unsafe numbers', () => {
  const result = normalizeActivityPage({
    list: [{
      id: '9007199254740993', userId: '9007199254740995', eventType: 'LOGIN',
      userRole: 'SUPERADMIN', hasSchoolIdentity: true, source: 'LIVE', createdAt: '2026-11-24T11:00:00',
    }, { id: 9007199254740992, userId: 123, eventType: 'UNKNOWN', userRole: 'UNKNOWN', hasSchoolIdentity: 'true' }],
    total: '21', page: 2, size: 20, totalPages: 2,
  })
  assert.equal(result.list[0].id, '9007199254740993')
  assert.equal(result.list[0].userId, '9007199254740995')
  assert.equal(result.list[0].userRole, 'SUPERADMIN')
  assert.equal(result.list[1].id, '')
  assert.equal(result.list[1].userId, '123')
  assert.equal(result.list[1].eventType, '')
  assert.equal(result.list[1].userRole, '')
  assert.equal(result.list[1].hasSchoolIdentity, false)
  assert.equal(result.total, 21)
  assert.equal(result.page, 2)
  assert.equal(result.totalPages, 2)
  assert.deepEqual(normalizeActivityPage().list, [])
})

function parseCsv(input) {
  const source = input.replace(/^\ufeff/, '')
  const rows = []
  let row = [], field = '', quoted = false
  for (let index = 0; index < source.length; index += 1) {
    const character = source[index]
    if (character === '"') {
      if (quoted && source[index + 1] === '"') { field += '"'; index += 1 }
      else quoted = !quoted
    } else if (character === ',' && !quoted) {
      row.push(field); field = ''
    } else if ((character === '\r' || character === '\n') && !quoted) {
      if (character === '\r' && source[index + 1] === '\n') index += 1
      row.push(field); rows.push(row); row = []; field = ''
    } else field += character
  }
  assert.equal(quoted, false, 'CSV fields must close their quotes')
  if (field || row.length) { row.push(field); rows.push(row) }
  return rows
}

test('CSV has a BOM and fixed eight-column summary and daily records with blank null counts', () => {
  const summary = {
    from: '2026-11-01', to: '2026-11-24', cohort: 'STUDENT', visitCount: 12, visitorCount: 6,
    loginCount: 8, loginUserCount: null, firstRecordedAt: 'do-not-export-first-record',
    daily: [
      { date: '2026-11-23', visitCount: 12, visitorCount: 6, loginCount: 6, loginUserCount: null },
      { date: '2026-11-24', visitCount: 0, visitorCount: 0, loginCount: 2, loginUserCount: 1 },
    ],
  }
  const csv = activityCsv(summary)
  const rows = parseCsv(csv)
  assert.equal(csv.charCodeAt(0), 0xfeff)
  assert.equal(rows.length, 1 + 11 + 4 * summary.daily.length)
  assert.ok(rows.every(row => row.length === 8))
  assert.deepEqual(rows[0], ['统计层级', '账号范围', '开始时间（含）', '结束时间（不含）', '指标', '数值', '单位', '时区'])
  assert.deepEqual(rows[1], ['新记录汇总', '学生端账号', '2026-11-01T00:00:00+08:00', '2026-11-25T00:00:00+08:00', '访问次数', '12', '次', 'Asia/Shanghai'])
  assert.deepEqual(rows[4], ['新记录汇总', '学生端账号', '2026-11-01T00:00:00+08:00', '2026-11-25T00:00:00+08:00', '登录人数', '', '人', 'Asia/Shanghai'])
  assert.deepEqual(rows[15], ['新记录按日', '学生端账号', '2026-11-23T00:00:00+08:00', '2026-11-24T00:00:00+08:00', '登录人数', '', '人', 'Asia/Shanghai'])
  assert.deepEqual(rows[16], ['新记录按日', '学生端账号', '2026-11-24T00:00:00+08:00', '2026-11-25T00:00:00+08:00', '访问次数', '0', '次', 'Asia/Shanghai'])
  assert.deepEqual(rows.slice(1, 5).map(row => [row[4], row[6]]), [
    ['访问次数', '次'], ['访问人数', '人'], ['登录次数', '次'], ['登录人数', '人'],
  ])
  assert.equal(csv.includes('do-not-export-first-record'), false)
  assert.ok(csv.endsWith('\r\n'))
})

test('CSV without AI data or daily records includes eleven summary rows with unknown counts blank', () => {
  const rows = parseCsv(activityCsv({ from: '2026-11-24', to: '2026-11-24', cohort: 'ALL', daily: [] }))
  assert.equal(rows.length, 12)
  assert.ok(rows.every(row => row.length === 8))
  assert.ok(rows.slice(1).every(row => row[1] === '全部账号' && row[5] === ''))
  assert.ok(rows.slice(1, 5).every(row => row[0] === '新记录汇总'))
  assert.ok(rows.slice(5).every(row => row[0] === '汇总'))
  assert.deepEqual(rows.slice(5).map(row => [row[4], row[6]]), [
    ['AI使用人数', '人'], ['AI有效会话段', '段'], ['AI对话轮次', '轮'], ['AI完成轮次', '轮'],
    ['AI取消轮次', '轮'], ['AI失败轮次', '轮'], ['AI未完成轮次', '轮'],
  ])
})

test('CSV contains seven AI summary metrics and seven rows per sparse AI date', () => {
  const summary = {
    from: '2026-10-16', to: '2026-11-24', cohort: 'STUDENT',
    daily: [{ date: '2026-11-24', visitCount: '5', visitorCount: '3', loginCount: '2', loginUserCount: '1' }],
    ai: {
      userCount: '20', sessionCount: '22', roundCount: '71', completedRoundCount: '69',
      cancelledRoundCount: '2', failedRoundCount: '0', unfinishedRoundCount: null,
      daily: [
        { date: '2026-10-16', userCount: '1', sessionCount: '2', roundCount: '3',
          completedRoundCount: '2', cancelledRoundCount: '1', failedRoundCount: '0', unfinishedRoundCount: null },
        { date: '2026-11-24', userCount: '0', sessionCount: '0', roundCount: '0',
          completedRoundCount: '0', cancelledRoundCount: '0', failedRoundCount: '0', unfinishedRoundCount: '0' },
      ],
    },
  }
  const rows = parseCsv(activityCsv(summary))
  assert.equal(rows.length, 1 + 11 + 4 * summary.daily.length + 7 * summary.ai.daily.length)
  assert.ok(rows.every(row => row.length === 8))
  assert.deepEqual(rows[5], ['汇总', '学生端账号', '2026-10-16T00:00:00+08:00', '2026-11-25T00:00:00+08:00', 'AI使用人数', '20', '人', 'Asia/Shanghai'])
  assert.deepEqual(rows[11], ['汇总', '学生端账号', '2026-10-16T00:00:00+08:00', '2026-11-25T00:00:00+08:00', 'AI未完成轮次', '', '轮', 'Asia/Shanghai'])
  assert.deepEqual(rows[16], ['按日', '学生端账号', '2026-10-16T00:00:00+08:00', '2026-10-17T00:00:00+08:00', 'AI使用人数', '1', '人', 'Asia/Shanghai'])
  assert.deepEqual(rows[22], ['按日', '学生端账号', '2026-10-16T00:00:00+08:00', '2026-10-17T00:00:00+08:00', 'AI未完成轮次', '', '轮', 'Asia/Shanghai'])
  assert.deepEqual(rows.at(-1), ['按日', '学生端账号', '2026-11-24T00:00:00+08:00', '2026-11-25T00:00:00+08:00', 'AI未完成轮次', '0', '轮', 'Asia/Shanghai'])
})

test('CSV converts inclusive calendar dates to real Shanghai half-open intervals across leap days and years', () => {
  const rows = parseCsv(activityCsv({
    from: '2024-02-28', to: '2024-02-29', cohort: 'ALL',
    daily: [{ date: '2024-02-29', visitCount: 1 }],
    ai: { daily: [{ date: '2026-12-31', roundCount: 1 }] },
  }))
  assert.deepEqual(rows[1].slice(2, 4), ['2024-02-28T00:00:00+08:00', '2024-03-01T00:00:00+08:00'])
  assert.deepEqual(rows[12].slice(2, 4), ['2024-02-29T00:00:00+08:00', '2024-03-01T00:00:00+08:00'])
  assert.deepEqual(rows[16].slice(2, 4), ['2026-12-31T00:00:00+08:00', '2027-01-01T00:00:00+08:00'])
  const invalid = parseCsv(activityCsv({ from: '2026-02-30', to: '2026-03-02' }))
  assert.deepEqual(invalid[1].slice(2, 4), ['', ''])
})

test('CSV separates unassociated entries and partial login snapshots with original windows and snapshot cohorts', () => {
  const rows = parseCsv(activityCsv({
    from: '2026-11-02', to: '2026-11-03', cohort: 'ALL', visitCount: 5, loginUserCount: 2,
    history: {
      collectionStartedAt: '2026-11-24T20:38:25.906',
      siteEntry: { requestCount: '53', from: '2026-11-02T08:01:02+08:00', to: '2026-11-03T19:04:05+08:00',
        daily: [{ date: '2026-11-02', from: '2026-11-02T08:01:02+08:00', to: '2026-11-03T00:00:00+08:00', requestCount: '53' },
          { date: '2026-11-03', requestCount: null }] },
      loginSnapshots: [
        { cohort: 'STUDENT', from: '2026-10-16T00:00:00+08:00', to: '2026-11-15T00:00:00+08:00',
          loginCount: null, loginUserCount: '147', capturedAt: 'do-not-export-capture-time', coverageStatus: 'PARTIAL' },
        { cohort: 'ALL', from: '2026-10-16T00:00:00+08:00', to: '2026-11-24T11:36:29.297+08:00',
          loginCount: '261', loginUserCount: null, coverageStatus: 'PARTIAL' },
      ],
      loginDailySnapshots: [
        { date: '2026-11-02', loginUserCount: '40', capturedAt: 'do-not-export-capture-time', coverageStatus: 'PARTIAL' },
        { date: '2026-11-03', loginUserCount: null, coverageStatus: 'PARTIAL' },
      ],
    },
  }))
  assert.equal(rows.length, 12 + 1 + 2 + 2 * 2 + 2)
  assert.ok(rows.every(row => row.length === 8))
  assert.equal(rows[1][5], '5')
  assert.equal(rows[4][5], '2')
  assert.deepEqual(rows[12], ['历史网站入口', '未关联账号', '2026-11-02T08:01:02+08:00', '2026-11-03T19:04:05+08:00', '留存日志入口请求', '53', '次', 'Asia/Shanghai'])
  assert.deepEqual(rows[13], ['历史网站入口按日', '未关联账号', '2026-11-02T08:01:02+08:00', '2026-11-03T00:00:00+08:00', '留存日志入口请求', '53', '次', 'Asia/Shanghai'])
  assert.deepEqual(rows[14].slice(2, 4), ['', ''])
  assert.equal(rows[14][5], '')
  assert.deepEqual(rows[15], ['历史登录快照（部分日志）', '学生端账号（快照时身份）', '2026-10-16T00:00:00+08:00', '2026-11-15T00:00:00+08:00', '登录次数', '', '次', 'Asia/Shanghai'])
  assert.equal(rows[16][5], '147')
  assert.deepEqual(rows[17], ['历史登录快照（部分日志）', '全部账号', '2026-10-16T00:00:00+08:00', '2026-11-24T11:36:29.297+08:00', '登录次数', '261', '次', 'Asia/Shanghai'])
  assert.equal(rows[18][5], '')
  assert.deepEqual(rows.at(-2), ['历史登录按日快照（部分日志）', '全部账号', '2026-11-02T00:00:00+08:00', '2026-11-03T00:00:00+08:00', '登录人数', '40', '人', 'Asia/Shanghai'])
  assert.equal(rows.at(-1)[5], '')
  assert.equal(rows.flat().includes('do-not-export-capture-time'), false)
})

test('historical site daily CSV preserves partial first and last observations and never fills missing boundaries', () => {
  const summary = {
    from: '2026-10-16', to: '2026-11-24', cohort: 'STUDENT',
    history: { siteEntry: {
      requestCount: '8', from: '2026-10-18T23:19:10+08:00', to: '2026-11-24T20:38:25.906+08:00',
      daily: [
        { date: '2026-10-18', from: '2026-10-18T23:19:10+08:00', to: '2026-10-19T00:00:00+08:00', requestCount: '2' },
        { date: '2026-10-19', requestCount: '1' },
        { date: '2026-11-24', from: '2026-11-24T00:00:00+08:00', to: '2026-11-24T20:38:25.906+08:00', requestCount: '5' },
      ],
    } },
  }
  const normalized = normalizeActivitySummary(summary).history.siteEntry
  assert.equal(normalized.daily[0].from, '2026-10-18T23:19:10+08:00')
  assert.equal(normalized.daily[2].to, '2026-11-24T20:38:25.906+08:00')
  assert.deepEqual([normalized.daily[1].from, normalized.daily[1].to], ['', ''])
  const rows = parseCsv(activityCsv(summary))
  const historyRows = rows.filter(row => row[0].startsWith('历史网站入口'))
  assert.equal(historyRows.length, 4)
  assert.ok(historyRows.every(row => row[4] === '留存日志入口请求'))
  assert.deepEqual(historyRows[0].slice(2, 4), ['2026-10-18T23:19:10+08:00', '2026-11-24T20:38:25.906+08:00'])
  assert.deepEqual(historyRows[1].slice(2, 4), ['2026-10-18T23:19:10+08:00', '2026-10-19T00:00:00+08:00'])
  assert.deepEqual(historyRows[2].slice(2, 4), ['', ''])
  assert.deepEqual(historyRows[3].slice(2, 4), ['2026-11-24T00:00:00+08:00', '2026-11-24T20:38:25.906+08:00'])
})

test('historical daily login scope follows summary cohort and distinguishes snapshot-time student identity', () => {
  const rows = parseCsv(activityCsv({
    from: '2026-11-24', to: '2026-11-24', cohort: 'STUDENT',
    history: { loginDailySnapshots: [{ date: '2026-11-24', loginUserCount: '2', coverageStatus: 'PARTIAL' }] },
  }))
  assert.deepEqual(rows.at(-1), ['历史登录按日快照（部分日志）', '学生端账号（快照时身份）',
    '2026-11-24T00:00:00+08:00', '2026-11-25T00:00:00+08:00', '登录人数', '2', '人', 'Asia/Shanghai'])
})

test('CSV escapes quotes and neutralizes formula-like original snapshot text without changing its window', () => {
  const summary = {
    from: '2026-11-24', to: '2026-11-24', cohort: 'ALL',
    history: {
      siteEntry: { from: '=DANGEROUS()', to: 'text,"quoted"\nvalue', requestCount: 1 },
      loginSnapshots: [
        { cohort: 'ALL', from: '  +SUM(1,2)', to: '@formula', loginCount: 1 },
        { cohort: 'ALL', from: '\t=hidden', to: '2026-11-25T00:00:00+08:00', loginCount: 1 },
      ],
    },
  }
  const csv = activityCsv(summary)
  const rows = parseCsv(csv)
  assert.equal(rows.length, 12 + 1 + 2 * summary.history.loginSnapshots.length)
  assert.ok(rows.every(row => row.length === 8))
  assert.equal(rows[12][2], "'=DANGEROUS()")
  assert.equal(rows[12][3], 'text,"quoted"\nvalue')
  assert.equal(rows[13][2], "'  +SUM(1,2)")
  assert.equal(rows[13][3], "'@formula")
  assert.ok(csv.includes('"\'=DANGEROUS()"'))
  assert.ok(csv.includes('"\'  +SUM(1,2)"'))
  assert.ok(csv.includes('"\'@formula"'))
  assert.ok(csv.includes('"\'\t=hidden"'))
  assert.ok(csv.includes('"text,""quoted""\nvalue"'))
})
