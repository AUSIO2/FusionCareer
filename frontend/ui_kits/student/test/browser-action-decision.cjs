const assert = require('node:assert/strict')
const fs = require('node:fs')
const { chromium } = require('playwright')

async function main() {
  const browser = await chromium.launch({ headless:true, channel:'chrome',
    args:process.env.PREVIEW_HOST_RESOLVER_RULES ? [`--host-resolver-rules=${process.env.PREVIEW_HOST_RESOLVER_RULES}`] : [] })
  try {
    const page = await browser.newPage({ viewport:{width:1440,height:1000} })
    page.setDefaultTimeout(5000)
    const errors = [], sent = []
    let status = 'PENDING', failDetails = false
    page.on('pageerror', error => errors.push(error.message))
    await page.addInitScript(() => localStorage.setItem('fusion-career-token','action-decision-test'))
    await page.route(/^https:\/\/(?:cdn\.jsdelivr\.net|fonts\.googleapis\.com|fonts\.gstatic\.com)\//, route => {
      if (route.request().resourceType() === 'stylesheet') {
        const cached = '/tmp/fusioncareer-preview-tabler.css'
        const body = route.request().url().includes('tabler-icons.min.css') && fs.existsSync(cached)
          ? fs.readFileSync(cached) : ''
        return route.fulfill({contentType:'text/css',body})
      }
      return route.abort()
    })
    const messages = [1,2].map(id => ({id:String(id),role:'ASSISTANT',status:'COMPLETED',
      content:'旧回复：提案等待确认',presentation:{actionIds:['41']},fileIds:[]}))
    await page.route('**/api/**', async route => {
      const path = new URL(route.request().url()).pathname.replace('/api','')
      const reply = data => route.fulfill({json:{code:200,data}})
      if (path === '/user/me') return reply({id:'1',role:'NORMAL',realName:'测试同学'})
      if (path === '/personal-space/assistant/capabilities') return reply({configured:true,writeEnabled:true})
      if (path === '/personal-space/assistant/session') return reply({exists:true,epoch:'1',activeRun:false})
      if (path === '/personal-space/assistant/messages') return reply({messages:[...messages].reverse(),hasMore:false})
      if (path === '/personal-space/actions/41/confirmation') {
        if (failDetails) return route.fulfill({status:503,json:{code:503,message:'详情暂时不可用'}})
        return reply({actionId:'41',title:'更新专业',status,requiresConfirmation:status==='PENDING',changes:[]})
      }
      if (path === '/personal-space/actions/41/reject') {
        status='REJECTED'; failDetails=true
        return reply({id:'41',status})
      }
      if (path === '/personal-space/assistant/messages/stream') {
        sent.push(route.request().postDataJSON())
        return route.fulfill({contentType:'text/event-stream',body:'event: done\ndata: {"messageId":"3"}\n\n'})
      }
      if (path === '/job/list') return reply({list:[],total:0})
      return reply({})
    })
    await page.goto((process.env.PREVIEW_URL || 'http://127.0.0.1:4179')+'/#/home', {waitUntil:'domcontentloaded',timeout:15000})
    await page.getByRole('button',{name:'打开 AI 求职助手'}).click()
    await page.locator('.action-card').nth(1).getByRole('button',{name:'拒绝',exact:true}).waitFor()
    await page.locator('.action-card').first().getByRole('button',{name:'拒绝',exact:true}).click()
    await page.locator('.action-card').first().getByText('已拒绝',{exact:true}).waitFor()
    await page.locator('.action-card').nth(1).getByText('已拒绝',{exact:true}).waitFor()
    assert.equal(await page.locator('.action-card').getByRole('button',{name:'确认修改',exact:true}).count(),0,
      'all copies leave pending even when details refresh fails')
    assert.equal(sent.length,0,'rejecting a card must not send an automatic chat message')
    failDetails=false
    await page.reload({waitUntil:'domcontentloaded'})
    await page.getByRole('button',{name:'打开 AI 求职助手'}).click()
    await page.locator('.action-card').first().getByText('已拒绝',{exact:true}).waitFor()
    assert.equal(await page.locator('.action-card').getByRole('button',{name:'确认修改',exact:true}).count(),0)
    assert.deepEqual(errors,[])
    console.log('Passed: rejection, duplicated cards, failed detail refresh, no automatic chat, reload recovery.')
  } finally { await browser.close() }
}
main().catch(error => { console.error(error); process.exit(1) })
