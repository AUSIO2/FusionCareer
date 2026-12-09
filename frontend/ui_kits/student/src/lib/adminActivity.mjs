const DAY_MS = 86400000
const SHANGHAI_OFFSET_MS = 8 * 60 * 60 * 1000
const COUNTS = ['visitCount', 'visitorCount', 'loginCount', 'loginUserCount']
const AI_COUNTS = [
  'userCount', 'sessionCount', 'roundCount', 'completedRoundCount',
  'cancelledRoundCount', 'failedRoundCount', 'unfinishedRoundCount',
]
const COHORTS = new Set(['STUDENT', 'ALL'])
const EVENT_TYPES = new Set(['LOGIN', 'VISIT'])
const USER_ROLES = new Set(['NORMAL', 'ADMIN', 'SUPERADMIN'])

function calendarDay(value) {
  const text = String(value ?? '').trim()
  const milliseconds = Date.parse(`${text}T00:00:00Z`)
  if (!/^\d{4}-\d{2}-\d{2}$/.test(text) || text.startsWith('0000-')
      || !Number.isFinite(milliseconds) || new Date(milliseconds).toISOString().slice(0, 10) !== text) {
    throw new Error('请输入有效日期')
  }
  return { text, milliseconds }
}

/** Inclusive calendar dates in Asia/Shanghai, independent of the browser timezone. */
export function adminActivityRange(days, now = new Date()) {
  if (![1, 7, 30].includes(days)) throw new Error('请选择今天、近 7 天或近 30 天')
  const milliseconds = new Date(now).getTime()
  if (!Number.isFinite(milliseconds)) throw new Error('当前时间无效')
  const to = new Date(milliseconds + SHANGHAI_OFFSET_MS).toISOString().slice(0, 10)
  const from = new Date(calendarDay(to).milliseconds - (days - 1) * DAY_MS).toISOString().slice(0, 10)
  return { from, to }
}

export function adminActivityLaunchRange(now = new Date()) {
  const milliseconds = new Date(now).getTime()
  if (!Number.isFinite(milliseconds)) throw new Error('当前时间无效')
  const from = '2026-10-16'
  const to = new Date(milliseconds + SHANGHAI_OFFSET_MS).toISOString().slice(0, 10)
  const days = (calendarDay(to).milliseconds - calendarDay(from).milliseconds) / DAY_MS + 1
  return days >= 1 && days <= 366 ? { from, to } : null
}

function positiveInteger(value, label, maximum = Number.MAX_SAFE_INTEGER) {
  const text = String(value ?? '').trim()
  const number = Number(text)
  if (!/^\d+$/.test(text) || !Number.isSafeInteger(number) || number < 1 || number > maximum) {
    throw new Error(`${label}无效`)
  }
  return number
}

/** eventType/page/size belong to the event list; omit extras for the summary. */
export function buildActivityQuery({ from, to, cohort = 'STUDENT' } = {}, extras = {}) {
  if (!String(from ?? '').trim() || !String(to ?? '').trim()) throw new Error('请填写开始日期和结束日期')
  const start = calendarDay(from)
  const end = calendarDay(to)
  if (end.milliseconds < start.milliseconds) throw new Error('结束日期不能早于开始日期')
  if ((end.milliseconds - start.milliseconds) / DAY_MS + 1 > 366) throw new Error('查询区间最多为 366 天')
  if (!COHORTS.has(cohort)) throw new Error('请选择有效的账号范围')
  const query = new URLSearchParams({ from: start.text, to: end.text, cohort })
  if (extras.eventType != null && extras.eventType !== '') {
    if (!EVENT_TYPES.has(extras.eventType)) throw new Error('请选择有效的记录类型')
    query.set('eventType', extras.eventType)
  }
  if (extras.page != null) query.set('page', String(positiveInteger(extras.page, '页码')))
  if (extras.size != null) query.set('size', String(positiveInteger(extras.size, '每页条数', 100)))
  return query
}

function count(value) {
  if (value == null || value === '' || typeof value === 'boolean') return null
  if (typeof value !== 'number' && (typeof value !== 'string' || !/^\d+$/.test(value))) return null
  const number = Number(value)
  return Number.isSafeInteger(number) && number >= 0 ? number : null
}

function counts(value, keys = COUNTS) {
  return Object.fromEntries(keys.map(key => [key, count(value?.[key])]))
}

const text = value => typeof value === 'string' ? value : ''

export function normalizeActivitySummary(raw) {
  const value = raw && typeof raw === 'object' && !Array.isArray(raw) ? raw : {}
  const ai = value.ai && typeof value.ai === 'object' && !Array.isArray(value.ai) ? value.ai : {}
  const history = value.history && typeof value.history === 'object' && !Array.isArray(value.history) ? value.history : {}
  const siteEntry = history.siteEntry && typeof history.siteEntry === 'object' && !Array.isArray(history.siteEntry)
    ? history.siteEntry : null
  return {
    from: text(value.from),
    to: text(value.to),
    cohort: COHORTS.has(value.cohort) ? value.cohort : '',
    ...counts(value),
    firstRecordedAt: text(value.firstRecordedAt) || null,
    daily: Array.isArray(value.daily) ? value.daily
      .filter(row => row && typeof row === 'object' && !Array.isArray(row))
      .map(row => ({ date: text(row.date), ...counts(row) })) : [],
    ai: {
      ...counts(ai, AI_COUNTS),
      firstRecordedAt: text(ai.firstRecordedAt) || null,
      daily: Array.isArray(ai.daily) ? ai.daily
        .filter(row => row && typeof row === 'object' && !Array.isArray(row))
        .map(row => ({ date: text(row.date), ...counts(row, AI_COUNTS) })) : [],
    },
    history: {
      collectionStartedAt: text(history.collectionStartedAt) || null,
      loginDetailsRecovered: typeof history.loginDetailsRecovered === 'boolean' ? history.loginDetailsRecovered : null,
      siteEntry: siteEntry ? {
        requestCount: count(siteEntry.requestCount),
        from: text(siteEntry.from),
        to: text(siteEntry.to),
        daily: Array.isArray(siteEntry.daily) ? siteEntry.daily
          .filter(row => row && typeof row === 'object' && !Array.isArray(row))
          .map(row => ({ date: text(row.date), from: text(row.from), to: text(row.to), requestCount: count(row.requestCount) })) : [],
      } : null,
      loginSnapshots: Array.isArray(history.loginSnapshots) ? history.loginSnapshots
        .filter(row => row && typeof row === 'object' && !Array.isArray(row))
        .map(row => ({
          cohort: COHORTS.has(row.cohort) ? row.cohort : '',
          from: text(row.from),
          to: text(row.to),
          loginCount: count(row.loginCount),
          loginUserCount: count(row.loginUserCount),
          capturedAt: text(row.capturedAt) || null,
          coverageStatus: text(row.coverageStatus) || null,
        })) : [],
      loginDailySnapshots: Array.isArray(history.loginDailySnapshots) ? history.loginDailySnapshots
        .filter(row => row && typeof row === 'object' && !Array.isArray(row))
        .map(row => ({
          date: text(row.date),
          loginUserCount: count(row.loginUserCount),
          capturedAt: text(row.capturedAt) || null,
          coverageStatus: text(row.coverageStatus) || null,
        })) : [],
    },
  }
}

export function activityRangeStartsBeforeCollection(summary) {
  try {
    const start = calendarDay(summary?.from).milliseconds - SHANGHAI_OFFSET_MS
    const collection = text(summary?.history?.collectionStartedAt).trim()
    const match = /^(\d{4}-\d{2}-\d{2})T(\d{2}):(\d{2}):(\d{2})(?:\.\d{1,9})?(Z|[+-]\d{2}:\d{2})?$/.exec(collection)
    if (!match || Number(match[2]) > 23 || Number(match[3]) > 59 || Number(match[4]) > 59) return false
    calendarDay(match[1])
    const collectedAt = Date.parse(match[5] ? collection : `${collection}+08:00`)
    return Number.isFinite(collectedAt) && start < collectedAt
  } catch {
    return false
  }
}

function identifier(value) {
  if (typeof value === 'string') return value
  return Number.isSafeInteger(value) && value >= 0 ? String(value) : ''
}

export function normalizeActivityPage(raw) {
  const value = raw && typeof raw === 'object' && !Array.isArray(raw) ? raw : {}
  const total = count(value.total) ?? 0
  const size = Math.max(1, count(value.size) ?? 20)
  const totalPages = Math.max(1, count(value.totalPages) ?? Math.ceil(total / size))
  return {
    list: Array.isArray(value.list) ? value.list
      .filter(row => row && typeof row === 'object' && !Array.isArray(row))
      .map(row => ({
        id: identifier(row.id),
        userId: identifier(row.userId),
        eventType: EVENT_TYPES.has(row.eventType) ? row.eventType : '',
        userRole: USER_ROLES.has(row.userRole) ? row.userRole : '',
        hasSchoolIdentity: row.hasSchoolIdentity === true,
        source: text(row.source),
        createdAt: text(row.createdAt),
      })) : [],
    total,
    page: Math.max(1, count(value.page) ?? 1),
    size,
    totalPages,
  }
}

function csvCell(value) {
  let valueText = value == null ? '' : String(value)
  if (/^[\s\u0000-\u001f]*[=+\-@]/.test(valueText) || /^[\t\r\n]/.test(valueText)) {
    valueText = "'" + valueText
  }
  return '"' + valueText.replaceAll('"', '""') + '"'
}

function inclusiveCalendarInterval(from, to = from) {
  try {
    const start = calendarDay(from)
    const end = calendarDay(to)
    if (start.milliseconds > end.milliseconds) return ['', '']
    const nextDay = new Date(end.milliseconds + DAY_MS).toISOString().split('T')[0]
    return [`${start.text}T00:00:00+08:00`, `${nextDay}T00:00:00+08:00`]
  } catch {
    return ['', '']
  }
}

export function activityCsv(raw) {
  const summary = normalizeActivitySummary(raw)
  const cohortLabels = { STUDENT: '学生端账号', ALL: '全部账号' }
  const historyCohortLabels = { STUDENT: '学生端账号（快照时身份）', ALL: '全部账号' }
  const cohortLabel = cohortLabels[summary.cohort] || ''
  const range = inclusiveCalendarInterval(summary.from, summary.to)
  const metrics = [
    ['visitCount', '访问次数', '次'],
    ['visitorCount', '访问人数', '人'],
    ['loginCount', '登录次数', '次'],
    ['loginUserCount', '登录人数', '人'],
  ]
  const aiMetrics = [
    ['userCount', 'AI使用人数', '人'],
    ['sessionCount', 'AI有效会话段', '段'],
    ['roundCount', 'AI对话轮次', '轮'],
    ['completedRoundCount', 'AI完成轮次', '轮'],
    ['cancelledRoundCount', 'AI取消轮次', '轮'],
    ['failedRoundCount', 'AI失败轮次', '轮'],
    ['unfinishedRoundCount', 'AI未完成轮次', '轮'],
  ]
  const rows = [
    ['统计层级', '账号范围', '开始时间（含）', '结束时间（不含）', '指标', '数值', '单位', '时区'],
    ...metrics.map(([key, label, unit]) => [
      '新记录汇总', cohortLabel, ...range, label, summary[key], unit, 'Asia/Shanghai',
    ]),
    ...aiMetrics.map(([key, label, unit]) => [
      '汇总', cohortLabel, ...range, label, summary.ai[key], unit, 'Asia/Shanghai',
    ]),
    ...summary.daily.flatMap(day => metrics.map(([key, label, unit]) => [
      '新记录按日', cohortLabel, ...inclusiveCalendarInterval(day.date), label, day[key], unit, 'Asia/Shanghai',
    ])),
    ...summary.ai.daily.flatMap(day => aiMetrics.map(([key, label, unit]) => [
      '按日', cohortLabel, ...inclusiveCalendarInterval(day.date), label, day[key], unit, 'Asia/Shanghai',
    ])),
    ...(summary.history.siteEntry ? [[
      '历史网站入口', '未关联账号', summary.history.siteEntry.from, summary.history.siteEntry.to,
      '留存日志入口请求', summary.history.siteEntry.requestCount, '次', 'Asia/Shanghai',
    ]] : []),
    ...(summary.history.siteEntry?.daily || []).map(day => [
      '历史网站入口按日', '未关联账号', day.from, day.to,
      '留存日志入口请求', day.requestCount, '次', 'Asia/Shanghai',
    ]),
    ...summary.history.loginSnapshots.flatMap(snapshot => [
      ['loginCount', '登录次数', '次'], ['loginUserCount', '登录人数', '人'],
    ].map(([key, label, unit]) => [
      snapshot.coverageStatus === 'PARTIAL' ? '历史登录快照（部分日志）' : '历史登录快照',
      historyCohortLabels[snapshot.cohort] || '', snapshot.from, snapshot.to,
      label, snapshot[key], unit, 'Asia/Shanghai',
    ])),
    ...summary.history.loginDailySnapshots.map(day => [
      day.coverageStatus === 'PARTIAL' ? '历史登录按日快照（部分日志）' : '历史登录按日快照',
      historyCohortLabels[summary.cohort] || '', ...inclusiveCalendarInterval(day.date),
      '登录人数', day.loginUserCount, '人', 'Asia/Shanghai',
    ]),
  ]
  return '\ufeff' + rows.map(row => row.map(csvCell).join(',')).join('\r\n') + '\r\n'
}
