const assert=require('node:assert/strict')
const {chromium}=require('playwright')

async function main(){
  const browser=await chromium.launch({headless:true,channel:'chrome'})
  const page=await browser.newPage({viewport:{width:1440,height:1050}})
  page.setDefaultTimeout(6000)
  const errors=[],writes=[]
  let version='0',enabled=false,permissions=[],scope={},conflictOnce=true
  const grant=()=>({userId:'1',version,enabled,permissions,scope,validUntil:null})
  page.on('pageerror',error=>errors.push(error.message))
  await page.addInitScript(()=>localStorage.setItem('fusion-career-token','grant-bootstrap-test'))
  await page.route(/^https:\/\/(?:cdn\.jsdelivr\.net|fonts\.googleapis\.com|fonts\.gstatic\.com)\//,route=>route.request().resourceType()==='stylesheet'?route.fulfill({contentType:'text/css',body:''}):route.abort())
  await page.route('**/api/**',async route=>{
    const request=route.request(),path=new URL(request.url()).pathname.replace(/^\/api/,'')
    const reply=data=>route.fulfill({json:{code:200,data}})
    if(path==='/user/me')return reply({id:'1',role:'SUPERADMIN',realName:'超级管理员'})
    if(path==='/admin/ai/capabilities')return enabled?reply({enabled:true,configured:true,permissions,grantVersion:version}):route.fulfill({status:403,json:{code:403,message:'尚未配置管理AI授权'}})
    if(path==='/admin/access/users/1/grant'&&request.method()==='GET')return reply(grant())
    if(path==='/admin/access/users/1/grant'&&request.method()==='PUT'){
      const body=request.postDataJSON();writes.push(body)
      if(conflictOnce){conflictOnce=false;version='1';return route.fulfill({status:409,json:{code:409,message:'GRANT_VERSION_CONFLICT'}})}
      assert.equal(body.expectedGrantVersion,'1')
      assert.deepEqual(body.scope,{type:'GLOBAL'})
      assert.equal(body.actorId,undefined)
      assert.equal(body.role,undefined)
      version='2';enabled=body.enabled;permissions=body.permissions;scope=body.scope
      return reply(grant())
    }
    if(path==='/admin/ai/session')return reply({epoch:'2',activeRun:false})
    if(path==='/admin/ai/messages')return reply({messages:[],hasMore:false})
    if(path==='/admin/change-sets')return reply({items:[],total:0})
    if(path==='/admin/ai/analytics/catalog')return reply({metrics:[],dimensions:[]})
    return route.fulfill({status:404,json:{code:404,message:`Unexpected ${path}`}})
  })
  try{
    await page.goto((process.env.PREVIEW_URL||'http://127.0.0.1:4187')+'/#/admin/ai',{waitUntil:'domcontentloaded'})
    const panel=page.locator('.admin-access')
    await panel.getByText(/当前账号尚未拥有管理 AI grant 时也可使用/).waitFor()
    await panel.getByRole('button',{name:'读取当前授权'}).click()
    const fill=async()=>{
      await panel.getByRole('checkbox',{name:'启用管理能力',exact:true}).check()
      await panel.getByRole('checkbox',{name:'管理 AI 会话',exact:true}).check()
      await panel.getByRole('checkbox',{name:'岗位读取与筛选',exact:true}).check()
      await panel.getByRole('checkbox',{name:'操作单与审计读取',exact:true}).check()
      await panel.getByRole('checkbox',{name:'全域（全部来源与岗位类别）',exact:true}).check()
      await panel.getByPlaceholder('说明本次授予、调整或停用原因').fill('首次为本人启用管理能力')
    }
    await fill()
    await panel.getByRole('button',{name:'保存授权配置'}).click()
    await panel.getByText(/授权已被其他操作更新/).waitFor()
    assert.equal(await panel.getByRole('checkbox',{name:'管理 AI 会话',exact:true}).isChecked(),true,'CAS failure preserves current choices')
    await panel.getByRole('button',{name:'读取当前授权'}).click()
    await panel.getByText(/当前授权版本 v1/).waitFor()
    await fill()
    await panel.getByRole('button',{name:'保存授权配置'}).click()
    await panel.getByText('授权已保存，当前版本 v2').waitFor()
    await page.waitForFunction(()=>!document.querySelector('textarea[aria-label="管理 AI 消息"]').disabled)
    assert.equal(writes.length,2)
    assert.equal(writes[0].expectedGrantVersion,'0')
    assert.equal(writes[1].expectedGrantVersion,'1')
    assert.deepEqual(errors,[])
    console.log('Passed: SUPERADMIN bootstrap without an AI grant, CAS conflict preservation, explicit GLOBAL scope, same-user grant configuration and capability reload.')
  }finally{await browser.close()}
}
main().catch(error=>{console.error(error);process.exit(1)})
