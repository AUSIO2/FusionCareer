// Fixture-only verification against a local Vite server. No production writes.
const assert = require('node:assert/strict')
const fs = require('node:fs')
const path = require('node:path')
const { chromium } = require('playwright')

async function main() {
  const output = process.env.VISUAL_OUTPUT || '/tmp/fusioncareer-resume-advice-visual'
  fs.mkdirSync(output, { recursive:true })
  const browser = await chromium.launch({ headless:true, channel:'chrome' })
  try {
    const page = await browser.newPage({ viewport:{width:1440,height:1000} })
    page.setDefaultTimeout(7000)
    const errors = [], requests = [], writes = []
    let messages = [], enabled = true, loadError = false
    const firstJob = '2094674091431800833', secondJob = '2094674091431800888'
    const files = [
      {id:'2094674091431800901',originalName:'编辑岗位定向简历（长文件名布局验收）.pdf',fileSize:65536},
      {id:'2094674091431800902',originalName:'新闻采编简历.docx',fileSize:1500000},
    ]
    page.on('pageerror', error => errors.push(error.message))
    await page.addInitScript(() => localStorage.setItem('fusion-career-token','resume-advice-test'))
    await page.route(/^https:\/\/(?:cdn\.jsdelivr\.net|fonts\.googleapis\.com|fonts\.gstatic\.com)\//, route => {
      if (route.request().resourceType() === 'stylesheet') {
        const cached = '/tmp/fusioncareer-preview-tabler.css'
        return route.fulfill({contentType:'text/css',body:route.request().url().includes('tabler-icons.min.css') && fs.existsSync(cached) ? fs.readFileSync(cached) : ''})
      }
      return route.abort()
    })
    await page.route('**/api/**', async route => {
      const url = new URL(route.request().url()), p = url.pathname.replace('/api','')
      const method = route.request().method()
      const reply = data => route.fulfill({json:{code:200,data}})
      if (method !== 'GET') writes.push(p)
      if (p === '/user/me') return reply({id:'1',realName:'测试同学',role:'NORMAL'})
      if (p === '/personal-space/assistant/capabilities') return reply({configured:true,readTools:enabled ? ['advise_resume'] : [],limits:{maxMessageChars:8000,maxAttachments:5}})
      if (p === '/personal-space/assistant/session') return reply({exists:!!messages.length,epoch:'1',activeRun:false})
      if (p === '/personal-space/assistant/messages') return reply({messages:[...messages].reverse(),hasMore:false})
      if (p === '/user/resume/file/list') {
        if (loadError) return route.fulfill({status:503,json:{code:503,message:'简历列表暂不可用'}})
        return reply(files)
      }
      if (p === '/user/resume/file/upload') {
        assert.equal(url.searchParams.get('updateProfile'),'false')
        const file = {id:'2094674091431800999',originalName:'新简历.pdf',fileSize:2048}
        files.unshift(file)
        return reply({file})
      }
      if (p === '/personal-space/assistant/messages/stream') {
        const request = route.request().postDataJSON();requests.push(request)
        const report = {
          status:'ok',jobId:request.jobId,jobVersion:'1',resumeVersion:'2',resumeSource:request.interaction.source,
          summary:'已有采编经历，建议补充作品链接并核实传播数据。',fitLevel:'mixed',
          requirements:[{requirementId:'r1',text:'能独立完成深度报道与跨平台内容制作',sourceField:'reqSkills',kind:'required',status:'partial',evidenceIds:['e1'],reason:'简历中有校报采访经历；尚未说明跨平台制作经验。',action:'补充本人负责的采访作品与实际分工。'},
            {requirementId:'r2',text:'熟悉视频剪辑和平台发布流程',sourceField:'reqSkills',kind:'preferred',status:'gap',evidenceIds:[],reason:'简历未提供相关内容。',action:'如有真实经历，可补充软件与作品；不要填写不存在的技能。'}],
          sectionSuggestions:[{priority:'high',section:'internship',issue:'分工与成果未写清楚',action:'按采访主题、本人职责、作品链接整理。',example:'若确由本人完成，可写“参与选题与采访，负责撰稿并附作品链接”。',evidenceIds:['e1'],needsUserConfirmation:true}],
          proofQuestions:[{question:'报道的作品链接与本人分工是什么？',whyItMatters:'用可核验材料说明职责。',relatedRequirementIds:['r1']}],
          warnings:['量化数据仅在属实时使用。'],safeguards:{resumeModified:false,needsUserVerification:true},
        }
        const id = String(requests.length * 2), runId = 'resume-run-' + id
        const assistant = {id,role:'ASSISTANT',status:'COMPLETED',runId,content:'## 修改建议\n\n1. 补充作品链接\n2. 明确本人分工\n\n- 核实传播数据\n\n| 要求 | 建议 |\n| --- | --- |\n| 采编能力 | 展示作品 |',presentation:{schemaVersion:1,resumeAdvice:report}}
        messages.push({id:id+'u',role:'USER',status:'COMPLETED',content:request.content,fileIds:request.fileIds},assistant)
        const event = (name,data) => 'event: '+name+'\ndata: '+JSON.stringify({runId,...data})+'\n\n'
        return route.fulfill({contentType:'text/event-stream',body:
          event('start',{userMessageId:id+'u',assistantMessageId:id})+
          event('tool_status',{callId:'advice-1',name:'advise_resume',status:'COMPLETED'})+
          event('resume_advice',{schemaVersion:1,type:'resume_advice',report})+
          event('delta',{seq:1,text:assistant.content})+event('done',{messageId:id})})
      }
      if (p.startsWith('/job/')) return reply({id:p.split('/').pop(),positionName:p.endsWith(firstJob) ? '新媒体采编实习生' : '品牌内容运营实习生',companyName:'测试传媒',status:'PUBLISHED',jobCategory:'MEDIA',workCities:['上海'],reqSkills:'采访与内容制作'})
      return reply({})
    })

    const base = process.env.PREVIEW_URL || 'http://127.0.0.1:4179'
    await page.goto(base+'/#/job/'+firstJob,{waitUntil:'domcontentloaded'})
    await page.getByRole('button',{name:'打开 AI 求职助手'}).click()
    const starter = page.locator('.resume-advice-starter')
    await starter.waitFor()
    await starter.getByRole('radio',{name:/简历文件/}).check()
    await starter.getByRole('button',{name:/编辑岗位定向简历/}).click()
    assert.equal(await starter.locator('.resume-file-card[aria-pressed=true]').count(),1)
    assert.match(await starter.textContent(),/PDF · 64 KB/)
    for (const width of [1440,1024,800,390,320]) {
      await page.setViewportSize({width,height:1000})
      const box = await page.locator('.ai-panel').boundingBox()
      assert.ok(box.x >= 0 && box.x + box.width <= width + 1,'picker panel stays in viewport')
      const pageGeometry = await page.evaluate(() => ({ width:innerWidth, scrollWidth:document.documentElement.scrollWidth,
        outside:[...document.querySelectorAll('body *')].filter(el=>el.getBoundingClientRect().right>innerWidth+1).slice(0,8).map(el=>({tag:el.tagName,class:el.className,right:el.getBoundingClientRect().right})) }))
      assert.ok(pageGeometry.scrollWidth <= width,'job detail page has no horizontal overflow: '+JSON.stringify(pageGeometry))
      const apply = await page.locator('.apply-sidebar').boundingBox()
      assert.ok(apply.x >= 0 && apply.x + apply.width <= width + 1,'application sidebar stays in viewport')
      assert.equal(await starter.evaluate(el => el.scrollWidth <= el.clientWidth),true,'picker has no horizontal overflow')
      await page.screenshot({path:path.join(output,'resume-picker-'+width+'.png'),fullPage:true})
    }
    await page.setViewportSize({width:1440,height:1000})
    await starter.getByRole('button',{name:'生成简历修改建议'}).click()
    await page.locator('.resume-advice-result').first().waitFor()
    await page.locator('.resume-advice-result').getByText('实习经历',{exact:true}).waitFor()
    assert.equal(requests[0].jobId,firstJob)
    assert.deepEqual(requests[0].fileIds,[files[0].id])
    assert.deepEqual(requests[0].interaction,{schemaVersion:1,type:'resume_advice',source:'file',fileIds:[files[0].id]})
    assert.equal(await page.locator('.ai-body .resume-advice-result').count(),0,'report belongs in results, not chat')
    assert.equal(await page.locator('.assistant-markdown ol').evaluate(el => getComputedStyle(el).listStyleType),'decimal')
    assert.equal(await page.locator('.assistant-markdown ul').evaluate(el => getComputedStyle(el).listStyleType),'disc')
    for (const width of [1440,1024,800,390,320]) {
      await page.setViewportSize({width,height:1000})
      const box = await page.locator('.assistant-results').boundingBox()
      assert.ok(box.x >= 0 && box.x + box.width <= width + 1,'report stays in viewport')
      assert.equal(await page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth),true,'detail page and report have no horizontal overflow')
      assert.equal(await page.locator('.resume-advice-result').evaluate(el => el.scrollWidth <= el.clientWidth),true,'only comparison table scrolls horizontally')
      await page.screenshot({path:path.join(output,'resume-result-'+width+'.png'),fullPage:true})
    }

    await page.setViewportSize({width:1440,height:1000})
    await page.reload({waitUntil:'domcontentloaded'})
    await page.getByRole('button',{name:'打开 AI 求职助手'}).click()
    await page.locator('.resume-advice-result').waitFor()
    assert.equal(requests.length,1,'history recovery does not rerun advice')
    await starter.getByRole('button',{name:'生成简历修改建议'}).click()
    await page.locator('.resume-advice-result').nth(1).waitFor()
    assert.deepEqual(requests[1].interaction,{schemaVersion:1,type:'resume_advice',source:'online'})
    assert.deepEqual(requests[1].fileIds,[])

    await page.getByRole('button',{name:'简历优化',exact:true}).click()
    await starter.getByRole('radio',{name:/简历文件/}).check()
    loadError = true
    await starter.getByRole('button',{name:'刷新',exact:true}).click()
    await starter.getByRole('alert').getByText('简历列表暂不可用').waitFor()
    loadError = false
    await starter.getByRole('button',{name:'刷新',exact:true}).click()
    await starter.locator('.resume-file-card').first().waitFor()
    await starter.locator('input[type=file]').setInputFiles({name:'新简历.pdf',mimeType:'application/pdf',buffer:Buffer.from('fixture file')})
    await starter.getByRole('button',{name:/新简历.pdf/}).waitFor()
    await starter.getByRole('button',{name:'生成简历修改建议'}).click()
    await page.locator('.resume-advice-result').nth(2).waitFor()
    assert.deepEqual(requests[2].fileIds,['2094674091431800999'])

    await page.getByRole('button',{name:'简历优化',exact:true}).click()
    await starter.getByRole('radio',{name:/简历文件/}).check()
    await starter.locator('.resume-file-card').first().click()
    await page.evaluate(id => {location.hash='/job/'+id},secondJob)
    await page.locator('.detail-layout').getByText('品牌内容运营实习生',{exact:true}).waitFor()
    await starter.getByRole('radio',{name:/我的在线简历/}).waitFor()
    assert.equal(await starter.getByRole('radio',{name:/我的在线简历/}).isChecked(),true,'changing job resets resume source selection')
    await starter.getByRole('button',{name:'生成简历修改建议'}).click()
    await page.locator('.resume-advice-result').nth(3).waitFor()
    assert.equal(requests[3].jobId,secondJob,'new run binds the newly opened job')
    assert.deepEqual(requests[3].fileIds,[])

    enabled = false
    await page.reload({waitUntil:'domcontentloaded'})
    await page.getByRole('button',{name:'打开 AI 求职助手'}).click()
    await page.locator('.resume-advice-result').first().waitFor()
    assert.equal(await page.getByRole('button',{name:'简历优化',exact:true}).count(),0,'capability hides structured entry')
    assert.equal(await starter.count(),0)
    assert.ok(writes.every(p => ['/personal-space/assistant/messages/stream','/user/resume/file/upload'].includes(p)), 'no profile/resume/apply mutation or independent advice endpoint')
    assert.deepEqual(errors,[])
    console.log('Passed: resume sources, formal upload, same Agent structured contract, SSE report, history, job change, capability gating, list markers and 5 viewport widths.')
  } finally { await browser.close() }
}
main().catch(error => {console.error(error);process.exit(1)})
