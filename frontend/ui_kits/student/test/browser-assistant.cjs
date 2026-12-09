// Run against a local Vite server with Playwright available via NODE_PATH.
const assert = require('node:assert/strict')
const fs = require('node:fs')
const path = require('node:path')
const { chromium } = require('playwright')

async function main() {
  const output = process.env.VISUAL_OUTPUT || '/tmp/fusioncareer-assistant-visual'
  fs.mkdirSync(output, { recursive:true })
  const browser = await chromium.launch({headless:true,channel:'chrome'})
  const page = await browser.newPage({viewport:{width:1440,height:1000}})
  const errors = [], requests = []
  page.on('pageerror', e => errors.push(e.message))
  await page.addInitScript(() => localStorage.setItem('fusion-career-token','visual-test-token'))
  await page.route(/^https:\/\/(?:cdn\.jsdelivr\.net|fonts\.googleapis\.com|fonts\.gstatic\.com)\//, route => {
    // An aborted CSS @import makes Chrome reject Vite's lazy-route stylesheet.
    // Isolate third-party fonts without breaking the application's own CSS load.
    if (route.request().resourceType() === 'stylesheet') {
      const cached = '/tmp/fusioncareer-preview-tabler.css'
      const body = route.request().url().includes('tabler-icons.min.css') && fs.existsSync(cached)
        ? fs.readFileSync(cached) : ''
      return route.fulfill({contentType:'text/css',body})
    }
    return route.abort()
  })
  let messages = []
  const job={id:'2094674091431800833',positionName:'新媒体编辑（验收）',companyName:'测试传媒',jobCategory:'MEDIA',workCities:['上海','杭州'],workCity:'上海',available:true,labels:['学院推荐'],status:'PUBLISHED'}
  const deletedJob={id:'2094674091431800888',positionName:'岗位已删除、下线或截止',available:false}
  const card={schemaVersion:1,type:'job_results',jobs:[job,deletedJob],method:'rules',actionIds:['41']}
  let actionStatus='PENDING'
  await page.route('**/api/**', async route => {
    const url=new URL(route.request().url()), p=url.pathname.replace('/api',''), method=route.request().method()
    const reply = data => route.fulfill({status:200,contentType:'application/json',body:JSON.stringify({code:200,message:'success',data})})
    if(p==='/user/me')return reply({id:'1',realName:'测试同学',username:'测试同学',role:'NORMAL'})
    if(p==='/personal-space/assistant/capabilities')return reply({configured:true,writeEnabled:true,readTools:['search_jobs','recommend_jobs'],writeTools:['propose_profile_patch'],limits:{maxMessageChars:8000,maxAttachments:5}})
    if(p==='/personal-space/assistant/session')return reply({exists:messages.length>0,epoch:'1',activeRun:false})
    if(p==='/personal-space/assistant/messages')return reply({messages:[...messages].reverse(),hasMore:false,nextBeforeId:null})
    if(p==='/personal-space/assistant/messages/stream'){
      const request=route.request().postDataJSON();requests.push(request)
      const user={id:'1001',role:'USER',status:'COMPLETED',content:request.content,fileIds:[]}
      const assistant={id:'1002',role:'ASSISTANT',status:'COMPLETED',runId:'run-test',content:'根据你的偏好找到以下岗位。',presentation:card}
      messages=[user,assistant]
      const event=(name,data)=>`event: ${name}\ndata: ${JSON.stringify({runId:'run-test',...data})}\n\n`
      return route.fulfill({status:200,contentType:'text/event-stream',body:
        event('start',{userMessageId:'1001',assistantMessageId:'1002'})+
        event('tool_status',{callId:'call-1',name:'recommend_jobs',status:'COMPLETED'})+
        event('job_results',{presentation:card})+event('delta',{seq:1,text:assistant.content})+event('done',{messageId:'1002'})})
    }
    if(p==='/personal-space/actions/41/confirmation')return reply({actionId:'41',title:'更新求职意向',reason:'根据你的明确要求',status:actionStatus,requiresConfirmation:actionStatus==='PENDING',changes:[{label:'意向城市',beforeDisplay:'北京',afterDisplay:'上海'}]})
    if(p==='/personal-space/actions/41/confirm'){actionStatus='APPLIED';return reply({id:'41',status:actionStatus})}
    if(p==='/personal-space/memory')return reply({version:'0',entries:{targetCities:{value:['上海']}}})
    if(p==='/personal-space/actions')return reply({actions:[{id:'41',reason:'更新求职意向',status:actionStatus,items:[],createdAt:'2026-09-30T10:00:00'}],hasMore:false})
    if(p==='/personal-space/documents/deleted')return reply({files:[{id:'5',originalName:'旧简历.pdf'}]})
    if(p==='/personal-space/profile')return reply({version:'0',realName:'测试同学',intentionOrder:'新闻媒体',intentionCity:'["上海"]'})
    if(p==='/personal-space/resume')return reply({version:'0',personalIntro:'新闻专业学生'})
    if(p==='/user/resume/file/list')return reply([])
    if(p==='/user/resume/file/quota')return reply({usedBytes:0,quotaBytes:30000000})
    if(p==='/job/list')return reply({list:[job],page:1,size:20,total:1,totalPages:1})
    if(p.startsWith('/job/'))return reply(job)
    if(p==='/personal-space/assistant/session/clear'){messages=[];return reply({epoch:'2',activeRun:false})}
    if(method==='GET')return reply({})
    throw new Error(`Unexpected request ${method} ${p}`)
  })
  await page.goto((process.env.PREVIEW_URL || 'http://127.0.0.1:4179')+'/#/home',{waitUntil:'domcontentloaded'})
  await page.getByRole('button',{name:'打开 AI 求职助手'}).click()
  await page.getByRole('button',{name:'岗位匹配',exact:true}).waitFor()
  await page.locator('.preferences').waitFor()
  await page.locator('.preferences').getByRole('button',{name:'新闻媒体',exact:true}).click()
  await page.getByRole('combobox',{name:'选择意向城市'}).click()
  await page.getByRole('button',{name:'选择 上海',exact:true}).click()
  await page.keyboard.press('Escape')
  await page.getByRole('button',{name:'为我推荐岗位'}).click()
  await page.locator('.recommend-card').getByText(job.positionName).waitFor()
  const deletedCard=page.locator('.recommend-card').filter({hasText:deletedJob.positionName})
  await deletedCard.getByText('该岗位已删除、下线或截止').waitFor()
  assert.match(await deletedCard.getByRole('link',{name:/查看状态/}).getAttribute('href'),new RegExp(`/job/${deletedJob.id}$`))
  assert.equal(await page.locator('.ai-body .recommend-card, .ai-body .action-card').count(),0,'cards belong outside the conversation')
  await page.getByRole('button',{name:/查看本轮结果/}).click()
  assert.deepEqual(requests[0].interaction.preferences.jobCategories,['MEDIA'])
  assert.deepEqual(requests[0].interaction.preferences.workCities,['上海'])
  assert.equal(requests[0].fileIds.length,0)
  for(const width of [1440,1024,390,320]){
    await page.setViewportSize({width,height:1000})
    const box=await page.locator('.ai-panel').boundingBox()
    assert.ok(box.x>=0&&box.x+box.width<=width+1,`panel overflow at ${width}`)
    const results=await page.locator('.assistant-results').boundingBox()
    assert.ok(results.x>=0&&results.x+results.width<=width+1,`results overflow at ${width}`)
    if(width>760) assert.ok(results.x>=box.x+box.width,'results must appear to the right of chat')
    else assert.ok(results.y>=box.y+box.height,'mobile results must appear below chat')
    await page.screenshot({path:path.join(output,`assistant-${width}.png`),fullPage:true})
  }
  await page.setViewportSize({width:1440,height:1000})
  await page.reload()
  await page.getByRole('button',{name:'打开 AI 求职助手'}).click()
  await page.locator('.recommend-card').getByText(job.positionName).waitFor()
  assert.equal(requests.length,1,'refresh must not repeat the recommendation')
  await page.getByRole('button',{name:'确认修改',exact:true}).click()
  await page.locator('.action-card').getByText('已应用',{exact:true}).waitFor()
  await page.getByRole('link',{name:'记忆与变更'}).click()
  await page.getByRole('heading',{name:'助手记忆'}).waitFor()
  await page.getByText('旧简历.pdf',{exact:true}).waitFor()
  await page.screenshot({path:path.join(output,'personal-space.png'),fullPage:true})
  assert.deepEqual(errors,[])
  await browser.close()
  console.log('Passed: visual selection, formal request contract, SSE cards, history recovery, confirmation, personal space, and 4 viewport widths.')
}
main().catch(error=>{console.error(error);process.exit(1)})
