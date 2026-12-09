// Route-reuse and pending-request regression tests; every API request is a fixture.
const assert = require('node:assert/strict')
const { chromium } = require('playwright')

async function main() {
  const browser = await chromium.launch({headless:true,channel:'chrome'})
  try {
    const page = await browser.newPage({viewport:{width:1440,height:1000}})
    page.setDefaultTimeout(6000)
    const errors = [], posted = [], favoriteWrites = []
    const ids = {A:'2094674091431800833',B:'2094674091431800888'}
    const names = {A:'岗位 A：采编实习',B:'岗位 B：品牌运营'}
    const holds = new Map()
    page.on('pageerror',error=>errors.push(error.message))
    await page.addInitScript(()=>localStorage.setItem('fusion-career-token','job-route-fixture'))
    await page.route(/^https:\/\/(?:cdn\.jsdelivr\.net|fonts\.googleapis\.com|fonts\.gstatic\.com)\//,route=>route.abort())
    const fixtureQuestion = key => ({id:key==='A' ? '501' : '502',questionType:'TEXT',title:key+'岗位问卷',required:true,sortOrder:0})
    const fixtureBundle = key => ({expired:false,questions:[fixtureQuestion(key),{id:'601',questionType:'FILE_UPLOAD',title:'简历附件',required:false,sortOrder:1}]})
    const fixtureAnswers = key => ({submissionStatus:'DRAFT',answers:JSON.stringify([{questionId:key==='A' ? '501' : '502',value:key+'原答案'}])})
    await page.route('**/api/**',async route=>{
      const p = new URL(route.request().url()).pathname.replace('/api','')
      const reply = data => route.fulfill({json:{code:200,data}})
      const hold = holds.get(p)
      if (hold && !hold.used) {
        hold.used=true
        hold.started()
        return reply(await hold.promise)
      }
      if (p==='/user/me') return reply({id:'1',role:'NORMAL',realName:'测试同学'})
      if (p==='/job/capabilities') return reply({
        favoritesReadEnabled:true, favoritesWriteEnabled:true,
        labelsAdminEnabled:false, labelsPublicEnabled:true,
      })
      if (/^\/job\/favorites\/\d+$/.test(p)) {
        favoriteWrites.push({ path:p, method:route.request().method() })
        return reply(null)
      }
      if (p==='/user/resume/file/list') return reply([{id:'901',originalName:'当前简历.docx'}])
      if (p.startsWith('/job/')) {
        const key = p.endsWith(ids.A) ? 'A' : 'B'
        return reply({id:ids[key],positionName:names[key],companyName:'测试单位',status:'PUBLISHED',sourceUrl:'',workCities:['上海'],jobTags:['BIG_COMPANY'],favorited:false})
      }
      if (p.startsWith('/questionnaire/questions/')) return reply(fixtureBundle(p.endsWith(ids.A) ? 'A' : 'B'))
      if (p.startsWith('/questionnaire/my/')) return reply(fixtureAnswers(p.endsWith(ids.A) ? 'A' : 'B'))
      if (p==='/questionnaire/draft' || p==='/questionnaire/submit') {
        posted.push({path:p,...route.request().postDataJSON()})
        return reply({})
      }
      if (p==='/questionnaire/upload') return reply({id:'999',originalName:'旧岗位上传.pdf'})
      return reply({})
    })
    function holdNext(p) {
      let release, started
      const promise = new Promise(resolve=>{release=resolve})
      const ready = new Promise(resolve=>{started=resolve})
      holds.set(p,{promise,started,used:false})
      return {ready,release}
    }
    const base = process.env.PREVIEW_URL || 'http://127.0.0.1:4179'
    async function navigate(key) {
      await page.evaluate(id=>{location.hash='/job/'+id},ids[key])
      await page.locator('.detail-layout').getByText(names[key],{exact:true}).waitFor()
      await page.getByRole('button',{name:'立即投递',exact:true}).waitFor()
    }
    async function open(key) {
      await page.getByRole('button',{name:'立即投递',exact:true}).click()
      const input = page.locator('.apply-modal .aq-item').filter({hasText:key+'岗位问卷'}).locator('input.form-control')
      await input.waitFor()
      await page.waitForFunction(() => !document.querySelector('.apply-modal-foot button:last-child')?.disabled)
      return input
    }
    async function releaseAndWait(p,hold,data) {
      const response = page.waitForResponse(r=>new URL(r.url()).pathname.replace('/api','')===p)
      hold.release(data)
      await response
      // Let the completed fetch callbacks and Vue's next render settle.
      await page.waitForTimeout(50)
    }

    const delayedJob = holdNext('/job/'+ids.A)
    await page.goto(base+'/#/job/'+ids.A,{waitUntil:'domcontentloaded'})
    await delayedJob.ready
    await navigate('B')
    await navigate('A')
    await releaseAndWait('/job/'+ids.A,delayedJob,{id:ids.A,positionName:'岗位 A：过期响应',sourceUrl:'',companyName:'旧单位'})
    await page.locator('.detail-layout').getByText(names.A,{exact:true}).waitFor()
    assert.equal(await page.locator('.detail-layout').getByText('岗位 A：过期响应',{exact:true}).count(),0,'late response does not replace a newer load even after returning to the same job ID')
    await navigate('B')

    const delayedBundle = holdNext('/questionnaire/questions/'+ids.A)
    await page.evaluate(id=>{location.hash='/job/'+id},ids.A)
    await delayedBundle.ready
    await navigate('B')
    await releaseAndWait('/questionnaire/questions/'+ids.A,delayedBundle,{expired:true,questions:[],questionnaireDeadline:'旧截止时间'})
    let input = await open('B')
    assert.equal(await input.inputValue(),'B原答案','new job loads its own answer and remains open despite old expiry')
    await page.locator('.apply-modal-foot').getByRole('button',{name:'取消',exact:true}).click()

    const delayedMy = holdNext('/questionnaire/my/'+ids.A)
    await page.evaluate(id=>{location.hash='/job/'+id},ids.A)
    await delayedMy.ready
    await navigate('B')
    await releaseAndWait('/questionnaire/my/'+ids.A,delayedMy,{submissionStatus:'SUBMITTED',answers:'[]'})
    assert.equal(await page.getByText('投递成功！',{exact:true}).count(),0,'old submitted state does not mark the new job submitted')

    await navigate('A')
    input = await open('A')
    await input.fill('A新答案')
    const delayedDraft = holdNext('/questionnaire/draft')
    const draftRequest = page.waitForRequest(r=>new URL(r.url()).pathname==='/api/questionnaire/draft')
    await page.locator('.apply-modal-foot').getByRole('button',{name:'存草稿',exact:true}).click()
    const draftBody = (await draftRequest).postDataJSON()
    await delayedDraft.ready
    assert.equal(draftBody.jobPostId,ids.A)
    assert.equal(JSON.parse(draftBody.answers).find(row=>row.questionId==='501').value,'A新答案')
    await navigate('B')
    input = await open('B')
    await input.fill('B新页面填写')
    await releaseAndWait('/questionnaire/draft',delayedDraft,{})
    assert.equal(await input.inputValue(),'B新页面填写')
    assert.equal(await page.locator('.apply-modal').count(),1,'old draft callback does not close the new job form')

    const delayedSubmit = holdNext('/questionnaire/submit')
    const submitRequest = page.waitForRequest(r=>new URL(r.url()).pathname==='/api/questionnaire/submit')
    await page.locator('.apply-modal-foot').getByRole('button',{name:'确认投递',exact:true}).click()
    const submitBody = (await submitRequest).postDataJSON()
    await delayedSubmit.ready
    assert.equal(submitBody.jobPostId,ids.B)
    assert.equal(JSON.parse(submitBody.answers).find(row=>row.questionId==='502').value,'B新页面填写')
    await navigate('A')
    input = await open('A')
    await input.fill('A当前填写')
    await releaseAndWait('/questionnaire/submit',delayedSubmit,{})
    assert.equal(await input.inputValue(),'A当前填写')
    assert.equal(await page.getByText('投递成功！',{exact:true}).count(),0)
    assert.equal(await page.locator('.apply-modal').count(),1,'old submit callback does not alter the new job form')

    const delayedUpload = holdNext('/questionnaire/upload')
    await page.locator('.apply-modal input[type=file]').setInputFiles({name:'旧岗位上传.pdf',mimeType:'application/pdf',buffer:Buffer.from('fixture')})
    await delayedUpload.ready
    await navigate('B')
    input = await open('B')
    await input.fill('B上传期间的新答案')
    await releaseAndWait('/questionnaire/upload',delayedUpload,{id:'999',originalName:'旧岗位上传.pdf'})
    assert.equal(await page.locator('.resume-picker-current').count(),0,'old upload cannot populate the new job file question')
    assert.equal(await input.inputValue(),'B上传期间的新答案')

    await page.locator('.apply-modal-foot').getByRole('button',{name:'取消',exact:true}).click()
    await navigate('A')
    const delayedModal = holdNext('/questionnaire/questions/'+ids.A)
    await page.getByRole('button',{name:'立即投递',exact:true}).click()
    await delayedModal.ready
    await navigate('B')
    input = await open('B')
    await releaseAndWait('/questionnaire/questions/'+ids.A,delayedModal,{expired:false,questions:[{...fixtureQuestion('A'),title:'旧岗位延迟问卷'}]})
    assert.equal(await page.getByText('旧岗位延迟问卷',{exact:true}).count(),0)
    assert.equal(await input.inputValue(),'B原答案')

    // Same-route ordinary save/submit still use the existing endpoints and close the form.
    await input.fill('B正常草稿')
    await page.locator('.apply-modal-foot').getByRole('button',{name:'存草稿',exact:true}).click()
    await page.locator('.apply-modal').waitFor({state:'hidden'})
    input = await open('B')
    await input.fill('B正常投递')
    await page.locator('.apply-modal-foot').getByRole('button',{name:'确认投递',exact:true}).click()
    await page.locator('.apply-modal').waitFor({state:'hidden'})
    await page.locator('.apply-sidebar').getByText('投递成功！',{exact:true}).waitFor()
    assert.equal(posted.at(-1).jobPostId,ids.B)
    await page.getByRole('button',{name:`收藏岗位：${names.B}`}).click()
    await page.getByRole('button',{name:`取消收藏：${names.B}`}).waitFor()
    assert.deepEqual(favoriteWrites.at(-1), {path:`/job/favorites/${ids.B}`,method:'PUT'})
    await page.getByText('大厂',{exact:true}).waitFor()
    assert.deepEqual(errors,[])
    console.log('Passed: reused job route, late job/questionnaire/status responses, cross-route draft/submit/upload callbacks, and ordinary apply endpoints.')
  } finally { await browser.close() }
}
main().catch(error=>{console.error(error);process.exit(1)})
