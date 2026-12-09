const assert = require('node:assert/strict')
const { chromium } = require('playwright')

async function main() {
  const browser=await chromium.launch({headless:true,channel:'chrome'})
  const page=await browser.newPage({viewport:{width:1440,height:1050}})
  page.setDefaultTimeout(6000)
  const errors=[],requests=[]
  let state='PENDING_REVIEW',grantVersion='1',approvalLost=true,approvalCount=0,imported=false,importLost=true
  const importKeys=[]
  const jobs=[{jobId:'2094674091431800833',version:'7',status:0,positionName:'编辑',companyName:'测试传媒',snapshot:{positionName:'编辑',companyName:'测试传媒',jobDesc:'维护内容并核实来源',applicationDeadline:'2027-01-01'},ruleErrors:[],stale:false}]
  const permissions=['admin.ai.use','admin.job.read','admin.job.publish.propose','admin.job.unpublish.propose',
    'admin.job.publish.approve','admin.job.unpublish.approve','admin.change.read','admin.analysis.job.read']
  const change=()=>({changeSetId:'101',id:'101',command:'PUBLISH',status:state,planHash:'hash-bound-101',
    reason:'人工检查内容和来源',proposedBy:'1',itemCount:1,expiresAt:'2026-10-22T23:59:00+08:00',
    items:[{jobId:jobs[0].jobId,expectedVersion:'7',appliedVersion:state==='APPLIED'?'8':null,beforeStatus:'OFFLINE',afterStatus:'PUBLISHED',snapshot:jobs[0].snapshot}]})
  page.on('pageerror',error=>errors.push(error.message))
  await page.addInitScript(()=>localStorage.setItem('fusion-career-token','admin-ai-local-test'))
  await page.route(/^https:\/\/(?:cdn\.jsdelivr\.net|fonts\.googleapis\.com|fonts\.gstatic\.com)\//,route=>
    route.request().resourceType()==='stylesheet'?route.fulfill({contentType:'text/css',body:''}):route.abort())
  await page.route('**/api/**',async route=>{
    const request=route.request(),url=new URL(request.url()),path=url.pathname.replace(/^\/api/,'')
    requests.push({path,method:request.method(),body:request.postData()})
    const reply=data=>route.fulfill({json:{code:200,message:'success',data}})
    if(path==='/user/me')return reply({id:'1',role:'ADMIN',realName:'管理员'})
    if(path==='/user/profile/get')return reply({realName:'管理员'})
    if(path==='/job/capabilities'||path==='/feedback/capabilities')return reply({})
    if(path==='/admin/job-post/list')return reply({list:imported?[{...jobs[0],id:jobs[0].jobId,status:'PUBLISHED',version:'0'}]:[],total:imported?1:0,totalPages:1})
    if(path==='/admin/job-post/import'){
      importKeys.push(request.headers()['idempotency-key'])
      assert.ok(importKeys.at(-1),'file import must include a stable idempotency key')
      imported=true
      if(importLost){importLost=false;return route.abort('failed')}
      return reply({changeSetId:'102',successCount:1,items:[{jobId:jobs[0].jobId,version:'0'}]})
    }
    if(path==='/admin/change-sets/102')return reply({...change(),changeSetId:'102',id:'102',command:'IMPORT_PUBLISH',status:'APPLIED',items:[{...change().items[0],expectedVersion:null,appliedVersion:'0',beforeStatus:null}]})
    if(path==='/admin/ai/capabilities')return reply({enabled:true,configured:true,proposeEnabled:true,applyEnabled:true,permissions,grantVersion,limits:{maxBatchItems:100}})
    if(path==='/admin/ai/session')return reply({epoch:'1',activeRun:false})
    if(path==='/admin/ai/messages')return reply({messages:[],hasMore:false})
    if(path==='/admin/ai/messages/stream'){
      assert.equal(request.postDataJSON().skillId,'analytics')
      const event=(type,data)=>`event: ${type}\ndata: ${JSON.stringify({runId:'admin-run',...data})}\n\n`
      return route.fulfill({contentType:'text/event-stream',body:event('start',{userMessageId:'301',assistantMessageId:'302'})+event('analytics_reference',{type:'analytics_reference',refId:'201'})+event('delta',{seq:1,text:'已读取授权范围的数据。'})+event('done',{content:'已读取授权范围的数据。'})})
    }
    if(path==='/admin/ai/screening-sets')return reply({id:'51',screeningSetId:'51',totalMatched:1,itemCount:1,evaluatedCount:0})
    if(path==='/admin/ai/screening-sets/51/items')return reply({items:jobs,total:1,page:1,size:100})
    if(path==='/admin/change-sets'&&request.method()==='GET')return reply({items:[change()],total:1,page:1,size:20})
    if(path==='/admin/change-sets'&&request.method()==='POST'){
      const body=request.postDataJSON()
      assert.equal(body.command,'PUBLISH')
      assert.deepEqual(body.items,[{jobId:jobs[0].jobId,expectedVersion:'7'}])
      assert.ok(body.idempotencyKey)
      return reply(change())
    }
    if(path==='/admin/change-sets/101')return reply(change())
    if(path==='/admin/change-sets/101/approvals'){
      const body=request.postDataJSON();approvalCount++
      assert.equal(body.planHash,'hash-bound-101')
      assert.equal(body.decision,'APPROVE')
      assert.ok(body.idempotencyKey)
      assert.equal(body.reviewerId,undefined,'reviewer identity must come from the session')
      state='APPLIED'
      if(approvalLost){approvalLost=false;return route.abort('failed')}
      return reply(change())
    }
    if(path==='/admin/change-sets/101/events')return reply({items:[{id:'1',eventType:'APPLIED',createdAt:'2026-10-22T12:00:00Z'}]})
    if(path==='/admin/ai/analytics/catalog')return reply({metrics:[{id:'visible_jobs',label:'有效可见岗位'}],dimensions:[{id:'job_category',label:'岗位类别'}]})
    if(path==='/admin/ai/analytics/queries')return reply({queryId:'201',metricDefinitionVersion:'1',timezone:'Asia/Shanghai',generatedAt:'2026-10-22T12:00:00Z',totals:{visible_jobs:7},buckets:[{label:'企业',values:{visible_jobs:5}},{label:'小群体',values:{visible_jobs:{suppressed:true,value:2}}}],nonAdditive:false})
    return route.fulfill({status:404,json:{code:404,message:`Unexpected ${request.method()} ${path}`}})
  })
  try{
    await page.goto((process.env.PREVIEW_URL || 'http://127.0.0.1:4187')+'/#/admin/ai',{waitUntil:'domcontentloaded'})
    await page.getByRole('heading',{name:'管理 AI 工作区'}).waitFor()
    await page.getByRole('button',{name:'生成候选清单'}).click()
    await page.getByRole('checkbox',{name:'选择 编辑'}).check()
    await page.getByPlaceholder('填写人工选择依据').fill('人工检查内容和来源')
    await page.getByRole('button',{name:'创建发布提案'}).click()
    const card=page.locator('.admin-change-card')
    await card.getByRole('checkbox',{name:/已核对本单全部/}).check()
    await card.getByRole('button',{name:'确认并执行',exact:true}).click()
    await card.getByText('已执行',{exact:true}).waitFor()
    assert.equal(approvalCount,1,'lost approval response is recovered by reading the same change set')
    assert.equal(await card.getByRole('button',{name:'确认并执行',exact:true}).count(),0)
    assert.equal(requests.filter(request=>request.method==='PUT'&&request.path.startsWith('/admin/job-post')).length,0)
    await page.locator('.result-tabs').getByRole('button',{name:'数据分析',exact:true}).click()
    await page.getByRole('button',{name:'查询当前数据'}).click()
    await page.getByLabel('数据分析结果').getByText('7',{exact:true}).waitFor()
    assert.match(await page.locator('.metric-table').textContent(),/已隐藏或不可用/)
    assert.equal(await page.locator('.metric-table').getByText('2',{exact:true}).count(),0,'suppressed values must not be rendered')
    await page.getByRole('textbox',{name:'管理 AI 消息'}).fill('汇总当前有效岗位')
    await page.getByRole('button',{name:'发送',exact:true}).click()
    await page.waitForFunction(()=>!document.querySelector('.chat-composer button')?.textContent.includes('停止生成'))
    assert.equal(requests.filter(request=>request.path.startsWith('/personal-space')).length,0,'management never reads the student session')
    for(const width of [1440,390]){
      await page.setViewportSize({width,height:1050})
      const bounds=await page.locator('.admin-ai-page').boundingBox()
      assert.ok(bounds.x>=0&&bounds.x+bounds.width<=width+1,`workspace fits ${width}px`)
    }
    grantVersion='2'
    await page.getByRole('button',{name:'刷新能力与状态'}).click()
    await page.getByRole('button',{name:'查询当前数据'}).waitFor()
    assert.equal(await page.getByLabel('数据分析结果').count(),0,'capability refresh discards prior scoped analytics')
    await page.goto((process.env.PREVIEW_URL || 'http://127.0.0.1:4187')+'/#/admin',{waitUntil:'domcontentloaded'})
    await page.getByRole('button',{name:'新建岗位',exact:true}).click()
    await page.locator('input[type=file][accept=".xlsx,.xls"]').setInputFiles({name:'岗位导入.xlsx',mimeType:'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet',buffer:Buffer.from('fixture workbook')})
    await page.getByRole('button',{name:'上传并导入',exact:true}).click()
    await page.getByRole('button',{name:'上传并导入',exact:true}).waitFor()
    await page.getByRole('button',{name:'上传并导入',exact:true}).click()
    await page.getByRole('dialog',{name:'岗位操作确认'}).locator('.admin-change-card').getByText('已执行',{exact:true}).waitFor()
    assert.equal(importKeys.length,2)
    assert.equal(importKeys[0],importKeys[1],'import response-loss retry must preserve the same intent key')
    assert.equal(requests.filter(request=>request.path==='/admin/change-sets/102/approvals').length,0,'manual import remains direct publication without a second approval')
    assert.deepEqual(errors,[])
    console.log('Passed: management state isolation, frozen publication proposal, own confirmation, lost-response recovery, hidden metrics, capability reset, responsive layout, and direct import with stable-key retry.')
  }finally{await browser.close()}
}
main().catch(error=>{console.error(error);process.exit(1)})
