// Fixture-only server-favorites verification against a local Vite preview.
const assert = require('node:assert/strict')
const { chromium } = require('playwright')

async function main() {
  const browser = await chromium.launch({ headless:true, channel:'chrome' })
  try {
    const page = await browser.newPage({ viewport:{width:1280,height:900} })
    page.setDefaultTimeout(7000)
    const errors = [], writes = []
    let readEnabled = true, writeEnabled = true
    const makeId = index => (2094674091431800800n + BigInt(index)).toString()
    let favorites = Array.from({length:21}, (_, offset) => {
      const index = offset + 1, id = makeId(index)
      if (index === 21) return {
        jobPostId:id, favoritedAt:'2026-10-17T08:00:00', available:false,
        savedPositionName:'已下线采编岗位', savedCompanyName:'历史单位', job:null,
      }
      return {
        jobPostId:id, favoritedAt:'2026-10-17T08:00:00', available:true,
        savedPositionName:`岗位 ${index}`, savedCompanyName:'测试传媒',
        job:{
          id, positionName:`收藏岗位 ${index}`, companyName:'测试传媒',
          jobCategory:'MEDIA', workCities:['上海'], salaryDisplay:'薪资面议',
          jobTags:index === 1 ? ['BIG_COMPANY','COLLEGE_REFERRAL'] : [], favorited:true,
        },
      }
    })

    page.on('pageerror', error => errors.push(error.message))
    await page.addInitScript(() => localStorage.setItem('fusion-career-token','favorites-fixture'))
    await page.route(/^https:\/\/(?:cdn\.jsdelivr\.net|fonts\.googleapis\.com|fonts\.gstatic\.com)\//,
      route => route.request().resourceType() === 'stylesheet'
        ? route.fulfill({ contentType:'text/css', body:'' }) : route.abort())
    await page.route('**/api/**', async route => {
      const request = route.request()
      const url = new URL(request.url())
      const path = url.pathname.replace(/^\/api/,'')
      const reply = data => route.fulfill({ status:200, contentType:'application/json', body:JSON.stringify({ code:200, message:'success', data }) })
      if (path === '/user/me') return reply({ id:'1', realName:'测试同学', role:'NORMAL' })
      if (path === '/job/capabilities') return reply({
        favoritesReadEnabled:readEnabled, favoritesWriteEnabled:readEnabled && writeEnabled,
        labelsAdminEnabled:false, labelsPublicEnabled:true,
      })
      if (path === '/personal-space/profile') return reply({ userId:'1', realName:'测试同学', version:'1' })
      if (path === '/personal-space/resume') return reply({ userId:'1', version:'1' })
      if (path === '/user/resume/file/list') return reply([])
      if (path === '/user/resume/file/quota') return reply({ usedBytes:0, quotaBytes:30*1024*1024 })
      if (path === '/job/favorites' && request.method() === 'GET') {
        const pageNumber = Number(url.searchParams.get('page') || 1)
        const size = Number(url.searchParams.get('size') || 20)
        const start = (pageNumber - 1) * size
        return reply({
          list:favorites.slice(start,start+size), total:favorites.length,
          page:pageNumber, size, totalPages:Math.ceil(favorites.length/size),
        })
      }
      const match = path.match(/^\/job\/favorites\/(\d+)$/)
      if (match && request.method() === 'DELETE') {
        assert.equal(request.headers()['fusion-token'],'favorites-fixture')
        writes.push({ method:'DELETE', id:match[1] })
        favorites = favorites.filter(item => item.jobPostId !== match[1])
        return reply(null)
      }
      return route.fulfill({ status:500, contentType:'application/json', body:JSON.stringify({ code:500, message:`Unexpected ${request.method()} ${path}` }) })
    })

    const base = process.env.PREVIEW_URL || 'http://127.0.0.1:4179'
    await page.goto(base+'/#/favorites',{waitUntil:'domcontentloaded'})
    await page.getByText('共 21 个岗位',{exact:true}).waitFor()
    await page.getByText('大厂',{exact:true}).waitFor()
    await page.getByText('学院内推',{exact:true}).waitFor()
    await page.getByRole('button',{name:'收藏下一页'}).click()
    await page.getByText('已下线采编岗位',{exact:true}).waitFor()
    const tombstone = page.locator('.favorite-row.unavailable')
    assert.equal(await tombstone.getByRole('link').count(),0,'tombstone must not expose a detail link')
    await tombstone.getByRole('button',{name:/取消收藏/}).click()
    await page.getByText('共 20 个岗位',{exact:true}).waitFor()
    await page.getByText('收藏岗位 1',{exact:true}).waitFor()
    assert.match(page.url(),/tab=favorites/)
    assert.match(page.url(),/page=1/)
    assert.deepEqual(writes,[{method:'DELETE',id:makeId(21)}])

    writeEnabled = false
    await page.reload({waitUntil:'domcontentloaded'})
    await page.getByText('共 20 个岗位',{exact:true}).waitFor()
    assert.equal(await page.locator('.favorite-remove').count(),0,'read-only capability hides mutation controls')

    readEnabled = false
    await page.goto(base+'/?capability=off#/favorites',{waitUntil:'domcontentloaded'})
    await page.getByText('基本信息',{exact:true}).waitFor()
    await page.waitForFunction(() => location.hash.includes('tab=info'))
    assert.equal(await page.getByRole('button',{name:'我的收藏',exact:true}).count(),0,
      'disabled read capability hides the favorites navigation')
    assert.deepEqual(errors,[])
    console.log('Passed: server favorites, governed labels, tombstone privacy, pagination rollback, deletion and read-only capability.')
  } finally {
    await browser.close()
  }
}

main().catch(error => { console.error(error); process.exitCode = 1 })
