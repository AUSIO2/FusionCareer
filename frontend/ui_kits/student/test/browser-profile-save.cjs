// Fixture-only regression against the local Vite preview; all API calls are intercepted.
const assert = require('node:assert/strict')
const { chromium } = require('playwright')

async function main() {
  const browser = await chromium.launch({ headless:true, channel:'chrome' })
  try {
    const page = await browser.newPage({ viewport:{width:1440,height:1000} })
    page.setDefaultTimeout(7000)
    const errors = [], unexpected = [], patches = []
    const data = {
      profile:{userId:'1',realName:'测试同学',major:'新闻学',phone:'13800000000',version:'7'},
      resume:{userId:'1',personalIntro:'已保存的简介',education:'复旦大学',remark:'已有备注',version:'11'},
    }
    let failFiles = false, failSave = null, holdPatch = null
    page.on('pageerror', error => errors.push(error.message))
    await page.addInitScript(() => localStorage.setItem('fusion-career-token','profile-save-test'))
    await page.route(/^https:\/\/(?:cdn\.jsdelivr\.net|fonts\.googleapis\.com|fonts\.gstatic\.com)\//,
      route => route.request().resourceType() === 'stylesheet'
        ? route.fulfill({contentType:'text/css',body:''}) : route.abort())
    await page.route('**/api/**', async route => {
      const request = route.request()
      const path = new URL(request.url()).pathname.replace(/^\/api/,'')
      const reply = value => route.fulfill({json:{code:200,data:value}})
      if (request.method() === 'GET') {
        if (path === '/user/me') return reply({id:'1',realName:'测试同学',role:'NORMAL'})
        if (path === '/job/capabilities') return reply({
          favoritesReadEnabled:false, favoritesWriteEnabled:false,
          labelsAdminEnabled:false, labelsPublicEnabled:false,
        })
        if (path === '/feedback/capabilities') return reply({
          readEnabled:false, writeEnabled:false, adminEnabled:false, attachmentsEnabled:false,
        })
        if (path === '/personal-space/profile') return reply(data.profile)
        if (path === '/personal-space/resume') return reply(data.resume)
        if (path === '/user/resume/file/list') return failFiles
          ? route.fulfill({status:503,json:{code:503,message:'附件加载失败'}}) : reply([])
        if (path === '/user/resume/file/quota') return reply({usedBytes:0,quotaBytes:30*1024*1024})
      }
      if (request.method() === 'PATCH' && ['/personal-space/profile','/personal-space/resume'].includes(path)) {
        const resource = path.split('/').pop(), patch = request.postDataJSON()
        patches.push({resource,...patch})
        assert.equal(request.headers()['fusion-token'],'profile-save-test')
        assert.deepEqual(Object.keys(patch).sort(),['clear','expectedVersion','set'])
        assert.ok(Object.keys(patch.set).length || patch.clear.length,'empty patches must stay in the browser')
        assert.equal(String(patch.expectedVersion),data[resource].version,'version follows the last server response')
        if (holdPatch) {
          const pending = holdPatch
          holdPatch = null
          await pending
        }
        if (failSave === resource) {
          failSave = null
          return route.fulfill({status:503,json:{code:503,message:'本次保存暂时失败'}})
        }
        for (const [key,value] of Object.entries(patch.set)) {
          data[resource][key] = key === 'intentionCity' ? JSON.stringify(value) : value
        }
        patch.clear.forEach(key => { data[resource][key] = null })
        data[resource].version = String(Number(data[resource].version)+1)
        return reply(data[resource])
      }
      unexpected.push(request.method()+' '+path)
      return route.fulfill({status:500,json:{code:500,message:'Unexpected fixture request'}})
    })

    const base = process.env.PREVIEW_URL || 'http://127.0.0.1:4179'
    const field = label => page.locator('.profile-page .form-group')
      .filter({has:page.getByText(label,{exact:true})}).locator('input, textarea, select')
    const button = name => page.getByRole('button',{name,exact:true})
    const switchTab = async name => { await button(name).click() }
    const save = async (resource, name) => {
      const response = page.waitForResponse(value => value.url().endsWith('/personal-space/'+resource)
        && value.request().method() === 'PATCH')
      await button(name).click()
      await response
      await button(name).waitFor()
    }
    const unchanged = async (name, message) => {
      const before = patches.length
      await button(name).click()
      await page.getByText(message,{exact:true}).waitFor()
      assert.equal(patches.length,before,'saving an unchanged form makes no request')
    }

    await page.goto(base+'/#/profile',{waitUntil:'domcontentloaded'})
    await field('专业').waitFor()
    assert.equal(await field('专业').inputValue(),'新闻学')
    await field('专业').fill('传播学')
    await save('profile','保存')
    assert.deepEqual(patches.at(-1),{resource:'profile',expectedVersion:'7',set:{major:'传播学'},clear:[]})
    await page.reload({waitUntil:'domcontentloaded'})
    await field('专业').waitFor()
    assert.equal(await field('专业').inputValue(),'传播学','profile persists after reload')
    await unchanged('保存','资料暂无修改')

    await switchTab('我的简历')
    await unchanged('保存简历正文','简历正文暂无修改')
    await field('个人简介').fill('更新后的在线简介')
    await save('resume','保存简历正文')
    assert.deepEqual(patches.at(-1),{resource:'resume',expectedVersion:'11',set:{personalIntro:'更新后的在线简介'},clear:[]})
    await page.reload({waitUntil:'domcontentloaded'})
    await field('个人简介').waitFor()
    assert.equal(await field('个人简介').inputValue(),'更新后的在线简介','resume persists after reload')
    await unchanged('保存简历正文','简历正文暂无修改')

    for (const scenario of [
      {tab:'我的资料',resource:'profile',label:'专业',value:'政治传播学',name:'保存'},
      {tab:'我的简历',resource:'resume',label:'个人简介',value:'连续点击后的简介',name:'保存简历正文'},
    ]) {
      await switchTab(scenario.tab)
      await field(scenario.label).fill(scenario.value)
      let release
      holdPatch = new Promise(resolve => { release = resolve })
      const before = patches.length
      const sent = page.waitForRequest(request => request.url().endsWith('/personal-space/'+scenario.resource)
        && request.method() === 'PATCH')
      // Same-turn clicks exercise both native disabling and the handler's in-flight guard.
      await button(scenario.name).evaluate(element => {
        element.click()
        element.click()
        element.dispatchEvent(new MouseEvent('click',{bubbles:true}))
      })
      await sent
      await button('保存中…').waitFor()
      assert.equal(await button('保存中…').isDisabled(),true)
      assert.equal(await field(scenario.label).isDisabled(),true,'the submitted form cannot change in flight')
      assert.equal(await button('取消').isDisabled(),true)
      assert.equal(patches.length,before+1,'continuous clicks send only one PATCH')
      release()
      await button(scenario.name).waitFor()
      assert.equal(patches.length,before+1)
      await unchanged(scenario.name,scenario.resource === 'profile' ? '资料暂无修改' : '简历正文暂无修改')
    }

    await field('个人简介').fill('尚未提交的简历草稿')
    await switchTab('我的资料')
    await field('专业').fill('保存资料保留简历草稿')
    await save('profile','保存')
    await switchTab('我的简历')
    assert.equal(await field('个人简介').inputValue(),'尚未提交的简历草稿','saving profile preserves the resume draft')
    assert.equal(data.resume.personalIntro,'连续点击后的简介','the resume draft remains unsaved')
    await save('resume','保存简历正文')
    assert.equal(data.resume.personalIntro,'尚未提交的简历草稿')

    await switchTab('我的资料')
    await field('专业').fill('尚未提交的资料草稿')
    await switchTab('我的简历')
    await field('备注').fill('保存简历保留资料草稿')
    await save('resume','保存简历正文')
    await switchTab('我的资料')
    assert.equal(await field('专业').inputValue(),'尚未提交的资料草稿','saving resume preserves the profile draft')
    assert.equal(data.profile.major,'保存资料保留简历草稿','the profile draft remains unsaved')
    await save('profile','保存')
    assert.equal(data.profile.major,'尚未提交的资料草稿')

    for (const scenario of [
      {tab:'我的资料',resource:'profile',label:'专业',key:'major',value:'失败后重试的资料',name:'保存'},
      {tab:'我的简历',resource:'resume',label:'备注',key:'remark',value:'失败后重试的简历',name:'保存简历正文'},
    ]) {
      await switchTab(scenario.tab)
      const version = data[scenario.resource].version, before = data[scenario.resource][scenario.key]
      await field(scenario.label).fill(scenario.value)
      failSave = scenario.resource
      await save(scenario.resource,scenario.name)
      await page.getByText('本次保存暂时失败',{exact:true}).waitFor()
      assert.equal(await field(scenario.label).inputValue(),scenario.value,'failed saves preserve the draft')
      assert.equal(await field(scenario.label).isDisabled(),false,'failed saves unlock the form')
      assert.equal(data[scenario.resource][scenario.key],before)
      await save(scenario.resource,scenario.name)
      assert.equal(patches.at(-1).expectedVersion,version,'retry uses the unchanged server version')
      assert.equal(data[scenario.resource][scenario.key],scenario.value)
    }

    await switchTab('我的资料')
    await field('手机号').fill('')
    await save('profile','保存')
    assert.deepEqual(patches.at(-1).set,{})
    assert.deepEqual(patches.at(-1).clear,['phone'])
    assert.equal(data.profile.phone,null)
    await switchTab('我的简历')
    await field('备注').fill('')
    await save('resume','保存简历正文')
    assert.deepEqual(patches.at(-1).set,{})
    assert.deepEqual(patches.at(-1).clear,['remark'])
    assert.equal(data.resume.remark,null)
    await page.reload({waitUntil:'domcontentloaded'})
    await field('备注').waitFor()
    assert.equal(await field('备注').inputValue(),'','cleared resume text remains empty after reload')
    await switchTab('我的资料')
    assert.equal(await field('手机号').inputValue(),'','cleared profile text remains empty after reload')

    failFiles = true
    await page.goto(base+'/#/profile?tab=resume',{waitUntil:'domcontentloaded'})
    await page.reload({waitUntil:'domcontentloaded'})
    await page.getByRole('alert').getByText('附件加载失败',{exact:true}).waitFor()
    assert.equal(await button('保存简历正文').count(),0,'failed initial loading exposes no resume save action')
    assert.equal(await page.locator('.resume-textarea').count(),0,'failed initial loading exposes no empty resume form')
    failFiles = false
    await page.getByRole('alert').getByRole('button',{name:'重新加载'}).click()
    await field('个人简介').waitFor()
    assert.equal(await field('个人简介').inputValue(),data.resume.personalIntro)
    await field('技能特长').fill('重载恢复后可保存')
    await save('resume','保存简历正文')
    assert.equal(data.resume.skills,'重载恢复后可保存')

    assert.deepEqual(unexpected,[],'all requests use the formal profile/resume interfaces')
    assert.deepEqual(errors,[],'no browser runtime errors')
    console.log('Passed: versioned profile/resume saves and reloads, no-op saves, duplicate-click guards, drafts preserved in both directions, failed saves and retry, clear fields, failed load and recovery.')
  } finally { await browser.close() }
}

main().catch(error => { console.error(error); process.exit(1) })
