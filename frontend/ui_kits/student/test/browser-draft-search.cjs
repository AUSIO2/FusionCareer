// Local Vite server + Playwright through NODE_PATH; requests are fixture-only.
const assert = require('node:assert/strict')
const fs = require('node:fs')
const { chromium } = require('playwright')

async function main() {
  const browser = await chromium.launch({ headless:true, channel:'chrome',
    args:process.env.PREVIEW_HOST_RESOLVER_RULES ? [`--host-resolver-rules=${process.env.PREVIEW_HOST_RESOLVER_RULES}`] : [] })
  try {
    const page = await browser.newPage({ viewport:{ width:1440, height:1000 } })
    page.setDefaultTimeout(5000)
    const errors = [], requests = []
    let releaseSlow
    page.on('pageerror', error => errors.push(error.message))
    await page.addInitScript(() => localStorage.setItem('fusion-career-token', 'draft-test-token'))
    await page.route(/^https:\/\/(?:cdn\.jsdelivr\.net|fonts\.googleapis\.com|fonts\.gstatic\.com)\//, route => {
      if (route.request().resourceType() === 'stylesheet') {
        const cached = '/tmp/fusioncareer-preview-tabler.css'
        const body = route.request().url().includes('tabler-icons.min.css') && fs.existsSync(cached)
          ? fs.readFileSync(cached) : ''
        return route.fulfill({contentType:'text/css',body})
      }
      return route.abort()
    })
    const jobs = Array.from({ length:48 }, (_, index) => ({
      id:String(index + 1), positionName:`草稿岗位 ${index + 1}`, companyName:'示例公司',
      jobDesc:index >= 20 ? '负责视频剪辑与内容制作' : '负责文字编辑',
      status:'OFFLINE', jobCategory:'MEDIA', jobSubCategory:'REGIONAL_MEDIA', workCities:['上海'],
      applicationDeadline:new Date(Date.UTC(2026, 10, 1 + index)).toISOString().slice(0, 10),
    }))
    await page.route('**/api/**', async route => {
      const url = new URL(route.request().url())
      const path = url.pathname.replace('/api', '')
      const reply = data => route.fulfill({ json:{ code:200, data } })
      if (path === '/user/me') return reply({ id:'1', role:'ADMIN', realName:'测试管理员' })
      if (path === '/admin/job-post/list') {
        requests.push(url)
        if (url.searchParams.get('keyword') === '慢查询') {
          await new Promise(resolve => { releaseSlow = resolve })
          return reply({ list:[{ ...jobs[0], positionName:'过期搜索结果' }], total:1, totalPages:1 })
        }
        const keyword = url.searchParams.get('keyword') || ''
        let matches = url.searchParams.get('status') === 'OFFLINE'
          ? jobs.filter(job => [job.positionName, job.companyName, job.jobDesc].some(text => text.includes(keyword))) : []
        const sortBy = url.searchParams.get('sortBy')
        if (sortBy === 'DEADLINE') {
          matches = [...matches].sort((left, right) => left.applicationDeadline.localeCompare(right.applicationDeadline))
        } else if (sortBy === 'DEADLINE_DESC') {
          matches = [...matches].sort((left, right) => right.applicationDeadline.localeCompare(left.applicationDeadline))
        }
        const number = Number(url.searchParams.get('page') || 1)
        const size = Number(url.searchParams.get('size') || 20)
        return reply({ list:matches.slice((number - 1)*size, number*size), total:matches.length,
          totalPages:Math.max(1, Math.ceil(matches.length/size)) })
      }
      return reply({})
    })
    await page.goto((process.env.PREVIEW_URL || 'http://127.0.0.1:4179') + '/#/admin',
      { waitUntil:'domcontentloaded', timeout:15000 })
    const sidebar = page.getByRole('button', { name:/草稿箱/ })
    await sidebar.click()
    const section = page.locator('.draft-search').locator('..')
    const input = page.getByRole('searchbox', { name:'草稿全文搜索' })
    await section.getByText('草稿岗位 1', { exact:true }).waitFor()
    const firstRow = section.locator('tbody tr').first()
    await firstRow.getByText('新闻媒体',{exact:true}).waitFor()
    await firstRow.getByText('地区主流媒体',{exact:true}).waitFor()
    await firstRow.getByText('上海',{exact:true}).waitFor()
    assert.equal(await section.locator('.draft-table-wrap').evaluate(el => getComputedStyle(el).overflowX),'auto')
    await section.getByRole('button', { name:'截止日降序', exact:true }).click()
    await section.getByText('草稿岗位 48', { exact:true }).waitFor()
    assert.equal(requests.at(-1).searchParams.get('sortBy'), 'DEADLINE_DESC')
    await section.getByRole('button', { name:'截止日升序', exact:true }).click()
    await section.getByText('草稿岗位 1', { exact:true }).waitFor()
    assert.equal(requests.at(-1).searchParams.get('sortBy'), 'DEADLINE')
    await input.fill('视频剪辑')
    await input.press('Enter')
    await section.getByText('草稿岗位 21', { exact:true }).waitFor()
    assert.equal(requests.at(-1).searchParams.get('status'), 'OFFLINE')
    assert.equal(requests.at(-1).searchParams.get('fullText'), 'true')
    assert.match(await sidebar.textContent(), /48/, 'sidebar retains the whole draft count')
    await section.getByText('匹配 28 条草稿', { exact:true }).waitFor()
    const jump = section.getByRole('spinbutton')
    await jump.fill('2')
    await jump.press('Enter')
    await section.getByText('草稿岗位 41', { exact:true }).waitFor()
    assert.equal(requests.at(-1).searchParams.get('keyword'), '视频剪辑')
    assert.equal(requests.at(-1).searchParams.get('page'), '2')
    await section.locator('tbody input[type=checkbox]').first().check()
    await input.fill('不存在')
    await input.press('Enter')
    await section.getByText('没有找到匹配的草稿').waitFor()
    assert.equal(requests.at(-1).searchParams.get('page'), '1', 'new query resets pagination')
    await section.getByRole('button', { name:'查看全部草稿' }).click()
    await section.getByText('草稿岗位 1', { exact:true }).waitFor()
    assert.equal(requests.at(-1).searchParams.has('keyword'), false)
    assert.equal(requests.at(-1).searchParams.has('fullText'), false)
    assert.equal(await section.locator('tbody input[type=checkbox]:checked').count(), 0,
      'changing search clears hidden bulk selections')
    const slowRequest = page.waitForRequest(request => new URL(request.url()).searchParams.get('keyword') === '慢查询')
    await input.fill('慢查询')
    await input.press('Enter')
    await slowRequest
    await input.fill('视频剪辑')
    await input.press('Enter')
    await section.getByText('草稿岗位 21', { exact:true }).waitFor()
    const slowResponse = page.waitForResponse(response => new URL(response.url()).searchParams.get('keyword') === '慢查询')
    releaseSlow()
    await slowResponse
    await page.waitForTimeout(50)
    assert.equal(await section.getByText('过期搜索结果', { exact:true }).count(), 0,
      'late results do not overwrite the latest search')
    await section.getByText('匹配 28 条草稿', { exact:true }).waitFor()
    assert.deepEqual(errors, [])
    console.log('Passed: shared deadline sorting, whole-draft search, paging, counts, bulk selections, stale-response guard.')
  } finally {
    await browser.close()
  }
}
main().catch(error => { console.error(error); process.exit(1) })
