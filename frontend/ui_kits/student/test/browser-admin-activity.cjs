// Local preview only. All APIs are fixtures, and requests to other origins are blocked.
const assert = require('node:assert/strict')
const fs = require('node:fs')
const path = require('node:path')
const { chromium } = require('playwright')

function parseCsv(text) {
  const rows = []
  let row = [], cell = '', quoted = false
  const value = text.replace(/^\ufeff/, '')
  for (let index = 0; index < value.length; index += 1) {
    const char = value[index]
    if (char === '"') {
      if (quoted && value[index + 1] === '"') { cell += '"'; index += 1 }
      else quoted = !quoted
    } else if (!quoted && char === ',') { row.push(cell); cell = '' }
    else if (!quoted && (char === '\r' || char === '\n')) {
      if (char === '\r' && value[index + 1] === '\n') index += 1
      row.push(cell); rows.push(row); row = []; cell = ''
    } else cell += char
  }
  assert.equal(quoted, false, 'CSV quotes must be balanced')
  if (row.length || cell) { row.push(cell); rows.push(row) }
  return rows
}

function historyFixture(from, to, cohort) {
  const nextDay = date => new Date(Date.parse(`${date}T00:00:00Z`) + 86400000).toISOString().slice(0,10)
  const start = `${from}T00:00:00`, end = `${nextDay(to)}T00:00:00`
  const capturedAt = '2026-11-24T11:36:29.297000'
  const entries = [
    { date:'2026-10-18', requestCount:2, from:'2026-10-18T23:19:10', to:'2026-10-19T00:00:00' },
    { date:'2026-11-18', requestCount:1232, from:'2026-11-18T10:20:00', to:'2026-11-19T00:00:00' },
    { date:'2026-11-23', requestCount:6, from:'2026-11-23T08:30:00', to:'2026-11-24T00:00:00' },
    { date:'2026-11-24', requestCount:0, from:'2026-11-24T00:00:00', to:'2026-11-24T20:38:25.906' },
  ].filter(row => row.date >= from && row.date <= to)
  const snapshots = cohort === 'STUDENT' ? [
    { from:'2026-10-16T00:00:00', to:'2026-10-31T00:00:00', loginCount:null, loginUserCount:'98' },
    { from:'2026-10-16T00:00:00', to:'2026-11-15T00:00:00', loginCount:null, loginUserCount:'147' },
    { from:'2026-10-16T00:00:00', to:capturedAt, loginCount:'225', loginUserCount:'155' },
  ] : [{ from:'2026-10-16T00:00:00', to:capturedAt, loginCount:'261', loginUserCount:null }]
  return {
    collectionStartedAt:'2026-11-24T20:38:25.906', loginDetailsRecovered:false,
    siteEntry:entries.length ? { requestCount:String(entries.reduce((sum,row)=>sum+row.requestCount,0)),
      from:entries[0].from, to:entries.at(-1).to,
      daily:entries.map(row=>({ date:row.date, requestCount:String(row.requestCount), from:row.from, to:row.to })) } : null,
    loginSnapshots:snapshots.filter(row=>row.from<end && row.to>start)
      .map(row=>({ ...row, cohort, capturedAt, coverageStatus:'PARTIAL' })),
    loginDailySnapshots:cohort === 'STUDENT' && from <= '2026-11-23' && to >= '2026-11-23'
      ? [{ date:'2026-11-23', loginUserCount:'2', capturedAt, coverageStatus:'PARTIAL' }] : [],
  }
}

async function main() {
  const base = process.env.PREVIEW_URL || 'http://127.0.0.1:4187'
  assert.ok(['127.0.0.1', 'localhost'].includes(new URL(base).hostname), 'preview must be local')
  const output = process.env.ACTIVITY_SCREENSHOT_DIR || '/tmp/fusioncareer-admin-activity-qa'
  fs.mkdirSync(output, { recursive:true })
  const browser = await chromium.launch({ headless:true, channel:'chrome' })
  const errors = [], requests = []
  const state = { empty:false, fail:false, omitAi:false }
  async function fixturePage(role) {
    const page = await browser.newPage({ viewport:{ width:1440, height:1000 } })
    page.setDefaultTimeout(7000)
    page.on('pageerror', error => errors.push(error.message))
    await page.addInitScript(() => localStorage.setItem('fusion-career-token', 'activity-fixture-only'))
    await page.route('**/*', async route => {
      const url = new URL(route.request().url())
      if (url.origin !== new URL(base).origin) return route.abort()
      if (!url.pathname.startsWith('/api/')) return route.continue()
      const endpoint = url.pathname.slice(4)
      const reply = data => route.fulfill({ status:200, json:{ code:200, message:'success', data } })
      if (endpoint === '/user/me') return reply({ id:'101', role, realName:'测试数据账号', studentId:'fixture' })
      if (endpoint === '/user/profile/get') return reply({ realName:'测试数据账号' })
      if (endpoint === '/admin/activity/summary' || endpoint === '/admin/activity/events') {
        requests.push({ endpoint, params:Object.fromEntries(url.searchParams) })
        if (state.fail) return route.fulfill({ status:500, json:{ code:500, message:'统计服务暂时不可用' } })
        if (endpoint.endsWith('/summary')) {
          const from = url.searchParams.get('from'), to = url.searchParams.get('to')
          const hasNew = !state.empty && from <= '2026-11-24' && to >= '2026-11-24'
          return reply({ from, to, cohort:url.searchParams.get('cohort'),
            visitCount:hasNew?'7':'0', visitorCount:hasNew?'4':'0',
            loginCount:hasNew?'45':'0', loginUserCount:hasNew?'3':'0',
            firstRecordedAt:hasNew?'2026-11-24T20:39:00':null,
            daily:hasNew?[{ date:'2026-11-24', visitCount:'7', visitorCount:'4', loginCount:'45', loginUserCount:'3' }]:[],
            history:historyFixture(from, to, url.searchParams.get('cohort')),
            ai:state.omitAi?undefined:{
              userCount:state.empty?'0':'20', sessionCount:state.empty?'0':'22', roundCount:state.empty?'0':'71',
              completedRoundCount:state.empty?'0':'67', cancelledRoundCount:state.empty?'0':'2',
              failedRoundCount:state.empty?'0':'1', unfinishedRoundCount:state.empty?'0':'1',
              firstRecordedAt:state.empty?null:'2026-10-16T10:10:00',
              daily:state.empty?[]:[
                { date:from, userCount:'17', sessionCount:'18', roundCount:'63', completedRoundCount:'62', cancelledRoundCount:'1', failedRoundCount:'0', unfinishedRoundCount:'0' },
                { date:to, userCount:'3', sessionCount:'4', roundCount:'8', completedRoundCount:'5', cancelledRoundCount:'1', failedRoundCount:'1', unfinishedRoundCount:'1' },
              ],
            },
          })
        }
        const pageNumber = Number(url.searchParams.get('page'))
        const allEvents = state.empty ? [] : Array.from({ length:52 }, (_, offset) => {
          const eventType = offset < 7 ? 'VISIT' : 'LOGIN'
          return { id:String(9223372036854700000n + BigInt(offset)),
            userId:String(9223372036854775000n + BigInt(eventType==='VISIT' ? offset%4 : (offset-7)%3)), eventType,
            userRole:'NORMAL', hasSchoolIdentity:true, source:eventType==='LOGIN'?'SSO':'WEB',
            createdAt:offset===0?'2026-11-24T20:39:00':`2026-11-24T21:${String(offset).padStart(2,'0')}:00` }
        })
        const filtered = allEvents.filter(row => !url.searchParams.get('eventType') || row.eventType === url.searchParams.get('eventType'))
          .sort((a,b)=>b.createdAt.localeCompare(a.createdAt))
        return reply({ list:filtered.slice((pageNumber-1)*20,pageNumber*20), total:String(filtered.length), page:pageNumber, size:20, totalPages:Math.max(1,Math.ceil(filtered.length/20)) })
      }
      if (endpoint.startsWith('/admin/job-post')) return reply({ list:[], total:0, totalPages:1 })
      return reply({})
    })
    return page
  }
  try {
    const page = await fixturePage('SUPERADMIN')
    await page.goto(base + '/#/admin', { waitUntil:'domcontentloaded' })
    await page.getByRole('button', { name:'使用统计', exact:true }).click()
    const panel = page.locator('.admin-activity')
    await panel.locator('[data-metric="visitCount"] .stat-num').getByText('7', { exact:true }).waitFor()
    await panel.getByText('共 52 条', { exact:true }).waitFor()
    const firstSummary = requests.find(item => item.endpoint.endsWith('/summary'))
    assert.equal(firstSummary.params.cohort, 'STUDENT')
    assert.equal((Date.parse(firstSummary.params.to)-Date.parse(firstSummary.params.from))/86400000, 6)
    assert.equal(firstSummary.params.eventType, undefined)
    await panel.locator('[data-ai-metric="userCount"] .stat-num').getByText('20', { exact:true }).waitFor()
    assert.equal(await panel.locator('[data-ai-metric="sessionCount"] .stat-num').textContent(), '22')
    assert.equal(await panel.locator('[data-ai-metric="roundCount"] .stat-num').textContent(), '71')
    assert.match(await panel.locator('[data-ai-status="completedRoundCount"] dd').textContent(), /67\s*轮/)
    await panel.getByText('首条新记录：2026-11-24 20:39:00', { exact:true }).waitFor()
    await panel.getByText('采集起点：2026-11-24 20:38:25.906（北京时间）', { exact:true }).waitFor()
    await panel.getByRole('note').getByText('所选区间早于采集起点，本区只包含采集后的新记录；历史统计见上方。', { exact:true }).waitFor()
    await panel.getByText('智能体首条记录：2026-10-16 10:10:00', { exact:true }).waitFor()
    await panel.locator('.activity-ai-daily > summary').click()
    assert.equal(await panel.locator('.activity-ai-daily[open] tbody tr').count(), 2)

    const today = new Date(Date.now() + 8 * 3600000).toISOString().slice(0,10)
    const launchDays = (Date.parse(today) - Date.parse('2026-10-16')) / 86400000 + 1
    if (launchDays >= 1 && launchDays <= 366) {
      await panel.getByRole('button', { name:'上线至今', exact:true }).click()
      await page.waitForFunction(() => !document.querySelector('.activity-event-filter select').disabled)
      assert.equal(requests.filter(item=>item.endpoint.endsWith('/summary')).at(-1).params.from, '2026-10-16')
      assert.equal(requests.filter(item=>item.endpoint.endsWith('/summary')).at(-1).params.to, today)
      await panel.locator('[data-history-metric="siteEntry"]').getByText('1,240', { exact:true }).waitFor()
      assert.equal(await panel.locator('[data-metric="visitCount"] .stat-num').textContent(), '7')
      assert.equal(await panel.locator('.activity-history-login-table tbody tr').count(), 3)
      assert.equal(await panel.locator('.activity-history-login-table').getByText('未留存', { exact:true }).count(), 2)
    } else assert.equal(await panel.getByRole('button', { name:'上线至今', exact:true }).count(), 0)

    const summaryCount = () => requests.filter(item => item.endpoint.endsWith('/summary')).length
    const beforeType = summaryCount()
    await panel.getByLabel('记录类型').selectOption('LOGIN')
    await page.waitForFunction(() => !document.querySelector('.activity-event-filter select').disabled)
    assert.equal(summaryCount(), beforeType)
    assert.equal(requests.at(-1).params.eventType, 'LOGIN')
    await panel.getByRole('button', { name:'下一页记录' }).click()
    await panel.getByText('第 2 / 3 页', { exact:true }).waitFor()
    assert.equal(requests.at(-1).params.page, '2')
    assert.equal(requests.at(-1).params.eventType, 'LOGIN')

    await panel.getByLabel('开始日期（含当天）').fill('2026-11-25')
    await panel.getByLabel('结束日期（含当天）').fill('2026-11-24')
    const beforeInvalid = requests.length
    await panel.getByRole('button', { name:'查询', exact:true }).click()
    await panel.getByRole('alert').getByText('结束日期不能早于开始日期', { exact:true }).waitFor()
    assert.equal(requests.length, beforeInvalid)
    await panel.getByLabel('开始日期（含当天）').fill('2026-11-18')
    await panel.getByLabel('账号范围').selectOption('ALL')
    await panel.getByRole('button', { name:'查询', exact:true }).click()
    await panel.getByText('第 1 / 3 页', { exact:true }).waitFor()
    assert.equal(requests.filter(item=>item.endpoint.endsWith('/summary')).at(-1).params.cohort, 'ALL')

    const downloadPromise = page.waitForEvent('download')
    await panel.getByRole('button', { name:'导出 CSV', exact:true }).click()
    const download = await downloadPromise
    const csvPath = path.join(output, 'activity-summary.csv')
    await download.saveAs(csvPath)
    const csv = fs.readFileSync(csvPath)
    assert.deepEqual([...csv.subarray(0,3)], [0xef,0xbb,0xbf])
    assert.match(csv.toString('utf8'), /访问次数/)
    assert.match(csv.toString('utf8'), /留存日志入口请求/)
    assert.match(csv.toString('utf8'), /全部账号/)
    const csvRows = parseCsv(csv.toString('utf8'))
    assert.deepEqual(csvRows[0], ['统计层级','账号范围','开始时间（含）','结束时间（不含）','指标','数值','单位','时区'])
    assert.equal(csvRows.length, 36, 'new-record, AI and separately scoped historical observations including a partial zero-request day')
    assert.ok(csvRows.every(row => row.length === 8), 'every CSV row has exactly eight columns')
    assert.deepEqual(csvRows[1], ['新记录汇总','全部账号','2026-11-18T00:00:00+08:00','2026-11-25T00:00:00+08:00','访问次数','7','次','Asia/Shanghai'])
    assert.equal(csvRows.filter(row => row[0] === '新记录汇总').length, 4)
    assert.equal(csvRows.filter(row => row[0] === '汇总').length, 7)
    assert.equal(csvRows.filter(row => row[0] === '汇总' && row[4].startsWith('AI')).length, 7)
    assert.equal(csvRows.filter(row => row[0] === '新记录按日').length, 4)
    assert.equal(csvRows.filter(row => row[0] === '按日').length, 14)
    assert.equal(csvRows.filter(row => row[0] === '按日' && row[4].startsWith('AI')).length, 14)
    assert.ok(csvRows.filter(row => row[0] === '按日' || row[0] === '新记录按日').every(row => Date.parse(row[3])-Date.parse(row[2])===86400000))
    assert.deepEqual(csvRows.find(row => row[0] === '汇总' && row[4] === 'AI对话轮次'),
      ['汇总','全部账号','2026-11-18T00:00:00+08:00','2026-11-25T00:00:00+08:00','AI对话轮次','71','轮','Asia/Shanghai'])
    assert.deepEqual(csvRows.find(row => row[0] === '历史网站入口'),
      ['历史网站入口','未关联账号','2026-11-18T10:20:00','2026-11-24T20:38:25.906','留存日志入口请求','1238','次','Asia/Shanghai'])
    assert.deepEqual(csvRows.find(row => row[0] === '历史网站入口按日' && row[2] === '2026-11-18T10:20:00'),
      ['历史网站入口按日','未关联账号','2026-11-18T10:20:00','2026-11-19T00:00:00','留存日志入口请求','1232','次','Asia/Shanghai'])
    assert.deepEqual(csvRows.find(row => row[0] === '历史网站入口按日' && row[2] === '2026-11-24T00:00:00'),
      ['历史网站入口按日','未关联账号','2026-11-24T00:00:00','2026-11-24T20:38:25.906','留存日志入口请求','0','次','Asia/Shanghai'])
    assert.deepEqual(csvRows.find(row => row[0] === '历史登录快照（部分日志）' && row[4] === '登录人数'),
      ['历史登录快照（部分日志）','全部账号','2026-10-16T00:00:00','2026-11-24T11:36:29.297000','登录人数','','人','Asia/Shanghai'])
    if (process.env.ACTIVITY_CSV_ONLY === '1') {
      assert.deepEqual(errors, [])
      const result = { status:'passed', provider:'local fixture only', productionRequests:0,
        checks:['download BOM','eight-column rectangular CSV','new-record and AI metrics','unassociated site entry scope','original partial snapshot interval','blank unavailable historical UV'],
        csvRows:csvRows.length, csvColumns:8 }
      fs.writeFileSync(path.join(output, 'browser-csv-result.json'), JSON.stringify(result,null,2)+'\n')
      console.log(JSON.stringify(result))
      return
    }
    await panel.getByLabel('账号范围').selectOption('STUDENT')
    await panel.getByRole('button', { name:'上线至今', exact:true }).click()
    await panel.locator('[data-history-metric="siteEntry"]').getByText('1,240', { exact:true }).waitFor()
    await panel.locator('.activity-history-details > summary').first().click()
    await panel.locator('.activity-history-daily > summary').click()
    await panel.locator('.activity-heading p').evaluate(node => { node.textContent += ' · 本地测试数据（非生产统计）' })
    await page.evaluate(() => window.scrollTo({ top:0, behavior:'instant' }))
    await page.screenshot({ path:path.join(output, 'activity-desktop.png'), fullPage:true })

    await page.setViewportSize({ width:390, height:844 })
    await panel.getByRole('heading', { name:'使用统计', exact:true }).scrollIntoViewIfNeeded()
    assert.ok(await page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth + 1), 'narrow viewport must not overflow horizontally')
    for (const field of ['开始日期（含当天）','结束日期（含当天）','账号范围']) {
      const box = await panel.getByLabel(field).boundingBox()
      assert.ok(box.x >= 0 && box.x + box.width <= 391, `${field} stays in viewport`)
    }
    for (const key of ['userCount','sessionCount','roundCount']) {
      const box = await panel.locator(`[data-ai-metric="${key}"]`).boundingBox()
      assert.ok(box.x >= 0 && box.x + box.width <= 391, 'AI card stays in narrow viewport')
    }
    await page.evaluate(() => window.scrollTo({ top:0, behavior:'instant' }))
    await page.screenshot({ path:path.join(output, 'activity-mobile.png'), fullPage:true })

    state.empty = true
    await panel.getByRole('button', { name:'刷新', exact:true }).click()
    await panel.getByText('所选日期暂无记录', { exact:true }).waitFor()
    await panel.getByText('首条新记录：暂无记录', { exact:true }).waitFor()
    await panel.getByText('智能体首条记录：暂无记录', { exact:true }).waitFor()
    await panel.getByText('所选日期暂无智能体记录', { exact:true }).waitFor()
    assert.equal(await panel.locator('[data-metric="visitCount"] .stat-num').textContent(), '0')
    assert.equal(await panel.locator('[data-history-metric="siteEntry"]').textContent(), '1,240', 'history does not become zero with an empty new-record query')
    assert.equal(await panel.locator('[data-ai-metric="roundCount"] .stat-num').textContent(), '0')
    state.omitAi = true; state.empty = false
    await panel.getByRole('button', { name:'刷新', exact:true }).click()
    await page.waitForFunction(() => !document.querySelector('.activity-event-filter select').disabled)
    assert.equal(await panel.locator('[data-ai-metric="roundCount"] .stat-num').textContent(), '—')
    state.fail = true
    await panel.getByRole('button', { name:'刷新', exact:true }).click()
    await panel.getByText('统计加载失败', { exact:true }).waitFor()
    assert.equal(await panel.locator('[data-metric="visitCount"] .stat-num').textContent(), '—')
    assert.equal(await panel.locator('[data-ai-metric="roundCount"] .stat-num').textContent(), '—')

    const ordinaryAdmin = await fixturePage('ADMIN')
    await ordinaryAdmin.goto(base + '/#/admin', { waitUntil:'domcontentloaded' })
    await ordinaryAdmin.getByRole('button', { name:'岗位列表', exact:true }).waitFor()
    assert.equal(await ordinaryAdmin.getByRole('button', { name:'使用统计', exact:true }).count(), 0)
    assert.deepEqual(errors, [])
    const result = { status:'passed', provider:'local fixture only', productionRequests:0,
      viewports:[1440,390], screenshots:['activity-desktop.png','activity-mobile.png'],
      checks:['SUPERADMIN entry','seven-day default','detail-only type filter','pagination','inline dates',
        'cohort query','AI seven metrics','independent first records','AI daily table','launch shortcut',
        'historical entries not added to student visits','original partial login snapshot ranges','unavailable ALL historical UV',
        'explicit collection start','eight-column history/new-record/AI CSV','responsive layout','empty state',
        'unknown AI is not zero','failure is not zero','ADMIN entry hidden'],
      screenshotData:'synthetic fixtures; visibly marked as non-production test data',
      requestCount:requests.length }
    fs.writeFileSync(path.join(output, 'browser-result.json'), JSON.stringify(result,null,2)+'\n')
    console.log(JSON.stringify(result))
  } finally { await browser.close() }
}

main().catch(error => { console.error(error); process.exitCode = 1 })
