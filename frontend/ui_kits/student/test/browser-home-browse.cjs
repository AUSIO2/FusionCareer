// Fixture-only verification against a local Vite preview. No production writes.
const assert = require('node:assert/strict')
const fs = require('node:fs')
const { chromium } = require('playwright')

async function main() {
  const output = process.env.VISUAL_OUTPUT || '/tmp/fusioncareer-home-browse-visual'
  fs.mkdirSync(output, { recursive:true })
  const browser = await chromium.launch({ headless:true, channel:'chrome' })
  try {
    const page = await browser.newPage({ viewport:{ width:1440, height:1000 } })
    page.setDefaultTimeout(7000)
    const requests = [], favoriteWrites = [], errors = []
    let favorited = false
    page.on('pageerror', error => errors.push(error.message))
    await page.addInitScript(() => localStorage.setItem('fusion-career-token', 'home-browse-fixture'))
    await page.route(/^https:\/\/(?:cdn\.jsdelivr\.net|fonts\.googleapis\.com|fonts\.gstatic\.com)\//, route => {
      if (route.request().resourceType() === 'stylesheet') return route.fulfill({ status:200, contentType:'text/css', body:'' })
      return route.abort()
    })
    await page.route('**/api/**', async route => {
      const url = new URL(route.request().url())
      if (url.pathname === '/api/user/me') {
        return route.fulfill({ status:200, contentType:'application/json', body:JSON.stringify({
          code:200, message:'success', data:{ id:'9007199254740993', studentId:'fixture-user', role:'NORMAL' },
        }) })
      }
      if (url.pathname === '/api/job/capabilities') {
        return route.fulfill({ status:200, contentType:'application/json', body:JSON.stringify({
          code:200, message:'success', data:{
            favoritesReadEnabled:true, favoritesWriteEnabled:true,
            labelsAdminEnabled:false, labelsPublicEnabled:true,
          },
        }) })
      }
      if (/^\/api\/job\/favorites\/\d+$/.test(url.pathname)) {
        favoriteWrites.push({ path:url.pathname, method:route.request().method() })
        favorited = route.request().method() === 'PUT'
        return route.fulfill({ status:200, contentType:'application/json', body:JSON.stringify({ code:200, message:'success', data:null }) })
      }
      if (url.pathname === '/api/job/list') {
        requests.push(Object.fromEntries(url.searchParams))
        const recommended = url.searchParams.get('recommended') === 'true'
        const pageNumber = Number(url.searchParams.get('page') || 1)
        const list = recommended ? [{
          id:'featured-1', positionName:'学院推荐岗位', companyName:'示例单位', recommended:true,
        }] : [{
          id:`209467409143180083${pageNumber}`, positionName:`新闻编辑岗位 ${pageNumber}`, companyName:'测试传媒',
          workProvince:'上海', workCities:['上海','杭州'], jobCategory:'MEDIA', recruitType:'BIG_INTERNSHIP',
          workPeriodType:'THREE_TO_SIX_MONTHS', workDurationType:'ONE_TO_TWO_DAYS', workMode:'HYBRID',
          salaryDisplay:'薪资面议', applicationDeadline:'2026-12-31', createdAt:'2026-10-16T08:00:00',
          jobTags:['BIG_COMPANY','COLLEGE_REFERRAL'], favorited,
        }]
        return route.fulfill({ status:200, contentType:'application/json', body:JSON.stringify({
          code:200, message:'success', data:{ list, total:recommended ? 1 : 21, totalPages:recommended ? 1 : 3 },
        }) })
      }
      return route.fulfill({ status:404, contentType:'application/json', body:JSON.stringify({ code:404, message:'fixture route missing', data:null }) })
    })

    const base = process.env.PREVIEW_URL || 'http://127.0.0.1:4179'
    await page.goto(base + '/#/home', { waitUntil:'domcontentloaded' })
    await page.getByText('共 21 个岗位').waitFor()
    assert.equal(await page.getByText('薪资', { exact:true }).count(), 0, 'unsafe numeric salary filter must stay hidden')
    await page.getByText('大厂', { exact:true }).first().waitFor()
    await page.getByText('学院内推', { exact:true }).first().waitFor()
    await page.getByRole('button', { name:/收藏岗位：新闻编辑岗位 1/ }).click()
    await page.getByRole('button', { name:/取消收藏：新闻编辑岗位 1/ }).waitFor()
    assert.deepEqual(favoriteWrites.at(-1), { path:'/api/job/favorites/2094674091431800831', method:'PUT' })

    await page.getByRole('button', { name:'大厂', exact:true }).click()
    assert.equal(requests.at(-1).jobTags, 'BIG_COMPANY')

    await page.getByRole('button', { name:'新闻媒体', exact:true }).click()
    await page.waitForFunction(() => location.hash.includes('category=MEDIA'))
    assert.equal(requests.at(-1).jobCategory, 'MEDIA')
    assert.equal(requests.at(-1).page, '1')

    await page.getByRole('button', { name:'大实习', exact:true }).click()
    await page.getByRole('button', { name:'1–2天', exact:true }).click()
    assert.equal(requests.at(-1).workDurationType, 'ONE_TO_TWO_DAYS')

    await page.getByRole('button', { name:'结束时间', exact:true }).click()
    await page.getByText('投递结束时间从早到晚', { exact:true }).waitFor()
    assert.equal(requests.at(-1).sortBy, 'DEADLINE')

    const jump = page.getByLabel('跳转页码')
    await jump.fill('1.5')
    await page.getByRole('button', { name:'跳转', exact:true }).click()
    await page.getByRole('alert').getByText('请输入 1 至 3 之间的整数页码').waitFor()
    await jump.fill('3')
    await page.getByRole('button', { name:'跳转', exact:true }).click()
    await page.waitForFunction(() => location.hash.includes('page=3'))
    await page.getByText('新闻编辑岗位 3', { exact:true }).waitFor()
    assert.equal(requests.at(-1).page, '3')

    await page.screenshot({ path:`${output}/home-1440.png`, fullPage:true })
    await page.setViewportSize({ width:390, height:1000 })
    await page.evaluate(() => window.scrollTo(0, 0))
    await page.screenshot({ path:`${output}/home-390.png` })
    await page.locator('.list-bar').scrollIntoViewIfNeeded()
    await page.screenshot({ path:`${output}/home-390-list.png` })
    assert.deepEqual(errors, [])
    console.log('Passed: shareable filters, backend enums, salary removal, sort copy, strict page jump, and desktop/mobile rendering.')
  } finally {
    await browser.close()
  }
}

main().catch(error => { console.error(error); process.exitCode = 1 })
