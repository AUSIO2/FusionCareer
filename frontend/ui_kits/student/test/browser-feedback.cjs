// Fixture-only feedback workflow verification against a local Vite preview.
const assert = require('node:assert/strict')
const { chromium } = require('playwright')

async function main() {
  const browser = await chromium.launch({ headless:true, channel:'chrome' })
  try {
    const page = await browser.newPage({ viewport:{ width:1280, height:900 } })
    page.setDefaultTimeout(8000)
    const errors = [], writes = []
    let created = false
    const summary = {
      id:'9223372036854775000', submitterUserId:'7', submitterName:'测试管理员',
      submitterRole:'ADMIN', category:'ADMIN_CONSOLE_PROBLEM', title:'管理端筛选异常',
      contentPreview:'筛选后列表没有刷新', status:'PENDING', priority:'NORMAL',
      sourcePortal:'ADMIN_PORTAL', sourceModule:'管理后台', version:0, unreadCount:1,
      createdAt:'2026-10-17T19:00:00', updatedAt:'2026-10-17T19:00:00',
    }
    const detail = { summary, content:'筛选后列表没有刷新', contact:null, sourceRoute:'#/admin', attachments:[], messages:[], events:[] }
    const response = data => ({ status:200, contentType:'application/json', body:JSON.stringify({ code:200, message:'success', data }) })
    page.on('pageerror', error => errors.push(error.message))
    await page.addInitScript(() => localStorage.setItem('fusion-career-token','feedback-fixture'))
    await page.route(/^https:\/\/(?:cdn\.jsdelivr\.net|fonts\.googleapis\.com|fonts\.gstatic\.com)\//,
      route => route.request().resourceType() === 'stylesheet' ? route.fulfill({ contentType:'text/css', body:'' }) : route.abort())
    await page.route('**/api/**', async route => {
      const request = route.request(), url = new URL(request.url()), path = url.pathname.replace(/^\/api/,'')
      if (path === '/user/me') return route.fulfill(response({ id:'7', realName:'测试管理员', role:'ADMIN' }))
      if (path === '/user/profile/get') return route.fulfill(response({ realName:'测试管理员' }))
      if (path === '/feedback/capabilities') return route.fulfill(response({ readEnabled:true, writeEnabled:true, adminEnabled:true, attachmentsEnabled:true }))
      if (path === '/feedback/unread-count') return route.fulfill(response({ count:created ? 1 : 0 }))
      if (path === '/admin/feedback/unread-count') return route.fulfill(response({ count:created ? 1 : 0 }))
      if (path === '/job/capabilities') return route.fulfill(response({ favoritesReadEnabled:false, favoritesWriteEnabled:false, labelsAdminEnabled:false, labelsPublicEnabled:false }))
      if (path === '/feedback' && request.method() === 'POST') {
        writes.push({ method:'POST', contentType:request.headers()['content-type'] || '' })
        created = true
        return route.fulfill(response(detail))
      }
      if (path === '/feedback' && request.method() === 'GET') return route.fulfill(response({ list:created?[summary]:[], total:created?1:0, page:1, size:20, totalPages:created?1:0 }))
      if (path === `/feedback/${summary.id}`) return route.fulfill(response(detail))
      if (path === '/admin/feedback/list') return route.fulfill(response({ list:created?[summary]:[], total:created?1:0, page:1, size:20, totalPages:created?1:0 }))
      if (path.startsWith('/admin/job-post/list')) return route.fulfill(response({ list:[], total:0, page:1, size:20, totalPages:0 }))
      return route.fulfill({ status:404, contentType:'application/json', body:JSON.stringify({ code:404, message:`missing ${request.method()} ${path}`, data:null }) })
    })

    const base = process.env.PREVIEW_URL || 'http://127.0.0.1:4179'
    await page.goto(base+'/#/feedback',{waitUntil:'domcontentloaded'})
    await page.getByRole('heading',{name:'用户反馈'}).waitFor()
    await page.getByLabel('反馈类型').selectOption('SYSTEM_PROBLEM')
    await page.getByLabel(/标题/).fill('管理端筛选异常')
    await page.getByLabel(/详细描述/).fill('筛选后列表没有刷新')
    await page.getByRole('button',{name:'提交反馈',exact:true}).click()
    await page.getByRole('heading',{name:'管理端筛选异常'}).waitFor()
    assert.equal(writes.length,1)
    assert.match(writes[0].contentType,/multipart\/form-data/)
    assert.match(await page.locator('.feedback-top-link').innerText(),/用户反馈/)

    await page.goto(base+'/#/admin',{waitUntil:'domcontentloaded'})
    const feedbackButton = page.locator('.sidebar-feedback')
    await feedbackButton.waitFor()
    const bottomGap = await feedbackButton.evaluate(element => {
      const item = element.getBoundingClientRect(), parent = element.parentElement.getBoundingClientRect()
      return Math.round(parent.bottom - item.bottom)
    })
    assert.ok(bottomGap <= 20, `feedback entry should stay at sidebar bottom, gap=${bottomGap}`)
    await feedbackButton.click()
    await page.getByRole('heading',{name:'用户反馈'}).waitFor()
    await page.getByRole('tab',{name:'反馈管理'}).waitFor()
    await page.getByRole('tab',{name:'我要反馈'}).click()
    await page.getByLabel('反馈类型').selectOption('ADMIN_CONSOLE_PROBLEM')
    await page.getByRole('tab',{name:'我提交的'}).waitFor()
    assert.deepEqual(errors,[])
    console.log('Passed: client top-right feedback, multipart submission, long IDs, and admin bottom feedback module.')
  } finally {
    await browser.close()
  }
}

main().catch(error => { console.error(error); process.exitCode = 1 })
