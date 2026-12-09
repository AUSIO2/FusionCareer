// Real browser against the built frontend; every API response is an in-memory fixture.
const assert = require('node:assert/strict')
const fs = require('node:fs')
const path = require('node:path')
const { chromium } = require('playwright')

const output = process.env.QUERY_SCREENSHOT_DIR || '/tmp/fusioncareer-admin-query-qa'
const jobs = []
for (const status of ['PUBLISHED', 'OFFLINE']) {
  for (const category of ['MEDIA', 'ENTERPRISE']) {
    for (const recruit of ['DAILY_INTERNSHIP', 'CAMPUS_RECRUITMENT']) {
      for (let index = 1; index <= 24; index++) jobs.push({
        id:String(1000 + jobs.length), version:'0', status, sourceType:'PLATFORM',
        positionName:`${status === 'OFFLINE' ? '草稿' : '发布'}-${category}-${recruit}-${String(index).padStart(2, '0')}`,
        companyName:category === 'MEDIA' ? '示例传媒' : '示例企业',
        jobDesc:`${status === 'OFFLINE' ? '草稿正文' : '发布正文'}命中；工作包含视频剪辑及素材核验`,
        jobCategory:category, recruitType:recruit,
        jobSubCategory:category === 'MEDIA' ? 'REGIONAL_MEDIA' : 'PRIVATE_ENTERPRISE',
        recommended:index % 2 === 0, workCities:['上海'],
        createdAt:`2026-10-${String(index).padStart(2, '0')}T10:00:00`,
        applicationDeadline:index <= 2 ? null : `2026-11-${String(index).padStart(2, '0')}`,
      })
    }
  }
}

function queryRows(params) {
  let rows = jobs.filter(job => {
    if (params.get('status') && job.status !== params.get('status')) return false
    if (params.get('recommended') === 'true' && !job.recommended) return false
    if (params.get('jobCategory') && job.jobCategory !== params.get('jobCategory')) return false
    if (params.get('recruitType') && job.recruitType !== params.get('recruitType')) return false
    const keyword = params.get('keyword') || ''
    const fields = params.get('fullText') === 'true'
      ? [job.positionName, job.companyName, job.jobDesc] : [job.positionName, job.companyName]
    return fields.some(text => text.includes(keyword))
  })
  rows = [...rows].sort((a, b) => {
    if (params.get('sortBy')?.startsWith('DEADLINE')) {
      if (!a.applicationDeadline && b.applicationDeadline) return 1
      if (a.applicationDeadline && !b.applicationDeadline) return -1
      const order = (a.applicationDeadline || '').localeCompare(b.applicationDeadline || '')
      if (order) return params.get('sortBy') === 'DEADLINE_DESC' ? -order : order
    }
    return b.createdAt.localeCompare(a.createdAt) || Number(b.id) - Number(a.id)
  })
  const page = Number(params.get('page') || 1), size = Number(params.get('size') || 20)
  return { list:rows.slice((page - 1) * size, page * size), total:rows.length,
    totalPages:Math.max(1, Math.ceil(rows.length / size)) }
}

async function main() {
  fs.mkdirSync(output, { recursive:true })
  const browser = await chromium.launch({ channel:'chrome', headless:true })
  let page
  const requests = [], errors = []
  try {
    page = await browser.newPage({ viewport:{ width:1440, height:1050 } })
    page.setDefaultTimeout(6000)
    let releaseSlow
    page.on('pageerror', error => errors.push(error.message))
    await page.addInitScript(() => localStorage.setItem('fusion-career-token', 'query-fixture-only'))
    await page.route(/^https:\/\/(?:cdn\.jsdelivr\.net|fonts\.googleapis\.com|fonts\.gstatic\.com)\//,
      route => route.request().resourceType() === 'stylesheet'
        ? route.fulfill({contentType:'text/css',body:''}) : route.abort())
    await page.route('**/api/**', async route => {
      const url = new URL(route.request().url()), pathname = url.pathname.replace(/^\/api/, '')
      const reply = data => route.fulfill({ json:{ code:200, data } })
      if (pathname === '/user/me') return reply({ id:'1', role:'ADMIN', realName:'查询验收管理员' })
      if (pathname === '/user/profile/get') return reply({ realName:'查询验收管理员' })
      if (pathname !== '/admin/job-post/list') return reply({})
      requests.push(url)
      if (url.searchParams.get('keyword') === '慢查询') {
        await new Promise(resolve => { releaseSlow = resolve })
        return reply({ list:[{ ...jobs[0], positionName:'迟到的过期结果' }], total:1, totalPages:1 })
      }
      return reply(queryRows(url.searchParams))
    })

    const latest = () => [...requests].reverse().find(url => url.searchParams.get('size') === '20').searchParams
    const requestAfter = async action => {
      const pending = page.waitForResponse(response => {
        const url = new URL(response.url())
        return url.pathname.endsWith('/admin/job-post/list') && url.searchParams.get('size') === '20'
      })
      pending.catch(() => {})
      await action()
      const response = await pending
      const first = (await response.json()).data?.list?.[0]?.positionName
      if (first) await page.getByText(first, { exact:true }).first().waitFor()
    }
    const section = form => form.locator('..')
    const firstTitle = async form => (await section(form).locator('tbody tr').first().locator('td').nth(1).textContent()).trim()
    const assertUnselected = async form => assert.equal(await section(form).locator('tbody input:checked').count(), 0)
    const jump = async (form, number) => requestAfter(async () => {
      await section(form).getByRole('spinbutton').fill(String(number))
      await section(form).getByRole('spinbutton').press('Enter')
    })
    const reset = form => requestAfter(() => form.getByRole('button', { name:'重置筛选', exact:true }).click())
    const select = (form, label, value) => requestAfter(() => form.getByLabel(label, { exact:true }).selectOption(value))
    const sort = (form, name) => requestAfter(() => form.getByRole('button', { name, exact:true }).click())

    await page.goto((process.env.PREVIEW_URL || 'http://127.0.0.1:4179') + '/#/admin', { waitUntil:'domcontentloaded' })
    let form = page.getByRole('search', { name:'岗位筛选', exact:true })
    await form.waitFor()
    await section(form).locator('tbody input').first().waitFor()
    await select(form, '岗位状态', 'PUBLISHED')
    await select(form, '岗位类型', 'MEDIA')
    await select(form, '招聘类型', 'DAILY_INTERNSHIP')
    let input = form.getByRole('searchbox', { name:'岗位全文搜索', exact:true })
    await input.fill('发布正文')
    await requestAfter(() => input.press('Enter'))
    assert.equal(latest().get('fullText'), 'true')
    assert.equal(latest().get('jobCategory'), 'MEDIA')
    assert.equal(latest().get('recruitType'), 'DAILY_INTERNSHIP')
    assert.equal(latest().get('status'), 'PUBLISHED')
    await input.fill('尚未提交')
    await sort(form, '截止日升序')
    assert.equal(latest().get('keyword'), '发布正文', 'sorting must retain the submitted keyword')
    await input.fill('发布正文')
    await section(form).getByText('发布-MEDIA-DAILY_INTERNSHIP-03', { exact:true }).waitFor()
    assert.equal(await firstTitle(form), '发布-MEDIA-DAILY_INTERNSHIP-03')
    await section(form).locator('tbody input').first().check()
    await sort(form, '截止日降序')
    await section(form).getByText('发布-MEDIA-DAILY_INTERNSHIP-24', { exact:true }).waitFor()
    await assertUnselected(form)
    assert.equal(latest().get('page'), '1')
    await jump(form, 2)
    assert.equal(latest().get('keyword'), '发布正文')
    assert.equal(latest().get('sortBy'), 'DEADLINE_DESC')
    assert.equal(latest().get('page'), '2')
    const publishedPageTwo = await firstTitle(form)
    await page.screenshot({ path:path.join(output, 'jobs-desktop.png'), fullPage:true })

    await requestAfter(() => page.getByRole('button', { name:/^草稿箱/ }).click())
    form = page.getByRole('search', { name:'草稿筛选', exact:true })
    await form.waitFor()
    const draftStatus = form.getByLabel('岗位状态', { exact:true })
    if (await draftStatus.count()) {
      assert.equal(await draftStatus.isDisabled(), true)
      assert.equal(await draftStatus.inputValue(), 'OFFLINE')
    }
    assert.equal(latest().get('status'), 'OFFLINE')
    await select(form, '岗位类型', 'ENTERPRISE')
    assert.match(await page.getByRole('button', { name:/^草稿箱/ }).textContent(), /96/,
      'category-only filtering must not replace the total draft badge')
    await select(form, '招聘类型', 'CAMPUS_RECRUITMENT')
    input = form.getByRole('searchbox', { name:'草稿全文搜索', exact:true })
    await input.fill('草稿正文')
    await requestAfter(() => input.press('Enter'))
    assert.equal(latest().get('fullText'), 'true')
    assert.equal(latest().get('status'), 'OFFLINE')
    assert.equal(latest().get('jobCategory'), 'ENTERPRISE')
    assert.equal(latest().get('recruitType'), 'CAMPUS_RECRUITMENT')
    await sort(form, '截止日升序')
    await section(form).getByText('草稿-ENTERPRISE-CAMPUS_RECRUITMENT-03', { exact:true }).waitFor()
    await jump(form, 2)
    assert.equal(latest().get('page'), '2')
    assert.equal(latest().get('keyword'), '草稿正文')
    const draftPageTwo = await firstTitle(form)

    await requestAfter(() => page.getByRole('button', { name:'岗位列表', exact:true }).click())
    form = page.getByRole('search', { name:'岗位筛选', exact:true })
    assert.equal(await form.getByRole('searchbox').inputValue(), '发布正文')
    assert.equal(await form.getByLabel('岗位类型', { exact:true }).inputValue(), 'MEDIA')
    assert.equal(await form.getByLabel('招聘类型', { exact:true }).inputValue(), 'DAILY_INTERNSHIP')
    assert.equal(await form.getByLabel('岗位状态', { exact:true }).inputValue(), 'PUBLISHED')
    assert.equal(latest().get('page'), '2')
    assert.equal(await firstTitle(form), publishedPageTwo)
    await section(form).locator('tbody input').first().check()
    await select(form, '招聘类型', 'CAMPUS_RECRUITMENT')
    assert.equal(latest().get('page'), '1')
    await assertUnselected(form)
    await reset(form)
    for (const field of ['keyword', 'jobCategory', 'recruitType', 'status', 'fullText']) assert.equal(latest().has(field), false)
    assert.equal(latest().get('sortBy'), 'NEWEST')
    assert.equal(await form.getByRole('searchbox').inputValue(), '')
    await select(form, '岗位状态', 'RECOMMENDED')
    assert.equal(latest().get('status'), 'PUBLISHED')
    assert.equal(latest().get('recommended'), 'true')
    await reset(form)

    await requestAfter(() => page.getByRole('button', { name:/^草稿箱/ }).click())
    form = page.getByRole('search', { name:'草稿筛选', exact:true })
    assert.equal(await form.getByRole('searchbox').inputValue(), '草稿正文')
    assert.equal(latest().get('page'), '2')
    assert.equal(latest().get('sortBy'), 'DEADLINE')
    assert.equal(await firstTitle(form), draftPageTwo)
    await section(form).locator('tbody input').first().check()
    await select(form, '岗位类型', 'MEDIA')
    assert.equal(latest().get('page'), '1')
    await assertUnselected(form)
    await reset(form)
    assert.equal(latest().get('status'), 'OFFLINE')
    for (const field of ['keyword', 'jobCategory', 'recruitType', 'fullText']) assert.equal(latest().has(field), false)
    assert.equal(latest().get('sortBy'), 'NEWEST')
    await page.screenshot({ path:path.join(output, 'drafts-desktop.png'), fullPage:true })

    input = form.getByRole('searchbox', { name:'草稿全文搜索', exact:true })
    const slowRequest = page.waitForRequest(request => new URL(request.url()).searchParams.get('keyword') === '慢查询')
    await input.fill('慢查询'); await input.press('Enter'); await slowRequest
    await input.fill('草稿正文')
    await requestAfter(() => input.press('Enter'))
    const slowResponse = page.waitForResponse(response => new URL(response.url()).searchParams.get('keyword') === '慢查询')
    releaseSlow(); await slowResponse
    await page.waitForTimeout(30)
    assert.equal(await section(form).getByText('迟到的过期结果', { exact:true }).count(), 0)

    await page.setViewportSize({ width:760, height:900 })
    await page.screenshot({ path:path.join(output, 'drafts-tablet-760.png'), fullPage:true })
    const tablet = await form.evaluate(el => ({ width:el.getBoundingClientRect().width, scroll:el.scrollWidth, right:el.getBoundingClientRect().right, viewport:window.innerWidth }))
    assert.ok(tablet.scroll <= tablet.width + 1 && tablet.right <= tablet.viewport + 1, '760px toolbar boundary must fit')
    await page.setViewportSize({ width:375, height:900 })
    await page.screenshot({ path:path.join(output, 'drafts-mobile.png'), fullPage:true })
    const draftBounds = await form.evaluate(el => ({ width:el.getBoundingClientRect().width, scroll:el.scrollWidth,
      right:el.getBoundingClientRect().right, viewport:window.innerWidth }))
    assert.ok(draftBounds.scroll <= draftBounds.width + 1, 'draft toolbar must not overflow horizontally')
    assert.ok(draftBounds.right <= draftBounds.viewport + 1, 'draft toolbar must fit the mobile viewport')
    await requestAfter(() => page.getByRole('button', { name:'岗位列表', exact:true }).click())
    form = page.getByRole('search', { name:'岗位筛选', exact:true })
    await page.screenshot({ path:path.join(output, 'jobs-mobile.png'), fullPage:true })
    const jobBounds = await form.evaluate(el => ({ width:el.getBoundingClientRect().width, scroll:el.scrollWidth,
      right:el.getBoundingClientRect().right, viewport:window.innerWidth }))
    assert.ok(jobBounds.scroll <= jobBounds.width + 1, 'job toolbar must not overflow horizontally')
    assert.ok(jobBounds.right <= jobBounds.viewport + 1, 'job toolbar must fit the mobile viewport')
    assert.deepEqual(errors, [])
    for (const name of ['failure.json', 'failure.png']) fs.rmSync(path.join(output, name), { force:true })
    fs.writeFileSync(path.join(output, 'result.json'), JSON.stringify({ passed:true,
      fixtureJobs:jobs.length, fixtureOnly:true, requests:requests.length,
      checks:['combined_filters_both_views','full_text_both_views','three_sort_modes','null_deadlines_last_fixture',
        'pagination_and_independent_view_state','reset_all_conditions','selection_clear_on_filter_and_sort',
        'draft_total_badge','late_response_guard','375px_and_760px_toolbar_layout'], screenshots:fs.readdirSync(output).filter(name => name.endsWith('.png')) }, null, 2))
    console.log(`Passed: shared admin query controls, union filters/sorts, independent pages, reset, stale response and mobile layout. Screenshots: ${output}`)
  } catch (error) {
    fs.writeFileSync(path.join(output, 'failure.json'), JSON.stringify({ message:error.message, errors, requests:requests.map(url => url.toString()), text:page ? await page.locator('body').innerText() : '' }, null, 2))
    if (page) await page.screenshot({ path:path.join(output, 'failure.png'), fullPage:true })
    throw error
  } finally { await browser.close() }
}

main().catch(error => { console.error(error); process.exit(1) })
