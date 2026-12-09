import test from 'node:test'
import assert from 'node:assert/strict'
import { readFile } from 'node:fs/promises'
import { parse, compileScript, compileTemplate } from '@vue/compiler-sfc'
import { reactive } from 'vue'
import * as protocol from '../src/lib/assistantProtocol.mjs'
import * as adminAi from '../src/lib/adminAi.mjs'
import {
  applyAdminAssistantEvent, buildAnalyticsQuery, buildPublicationProposal, buildGrantPayload, chartRows, decimalId, formatMetric,
  hasAdminPermission, metricEntries,
} from '../src/lib/adminAi.mjs'

test('management proposal freezes string IDs and versions without changing job content', () => {
  const jobs=[{id:'2094674091431800833',version:'0',status:'OFFLINE',positionName:'编辑'},
    {jobId:'10',version:'9',status:'OFFLINE'}]
  const original=JSON.stringify(jobs)
  const body=buildPublicationProposal('PUBLISH',jobs,' 人工核对发布 ','request-1','22')
  assert.deepEqual(body.items,[{jobId:'10',expectedVersion:'9'},{jobId:'2094674091431800833',expectedVersion:'0'}])
  assert.equal(body.command,'PUBLISH')
  assert.equal(body.screeningSetId,'22')
  assert.equal(body.reason,'人工核对发布')
  assert.equal(body.status,undefined)
  assert.equal(JSON.stringify(jobs),original)
  assert.equal(buildPublicationProposal('PUBLISH',[{id:'10',status:0,version:'1'}],'依据','key').items[0].expectedVersion,'1')
})

test('management proposals reject stale, duplicate, oversized or non-versioned targets', () => {
  const item={id:'1',status:'OFFLINE',version:'0'}
  assert.throws(()=>buildPublicationProposal('PUBLISH',[{...item,version:undefined}],'依据','key'),/岗位版本/)
  assert.throws(()=>buildPublicationProposal('PUBLISH',[{...item,stale:true}],'依据','key'),/已变化/)
  assert.throws(()=>buildPublicationProposal('PUBLISH',[item,item],'依据','key'),/重复岗位/)
  assert.throws(()=>buildPublicationProposal('PUBLISH',Array(101).fill(item),'依据','key'),/1～100/)
  assert.throws(()=>buildPublicationProposal('UNPUBLISH',[item],'依据','key'),/状态/)
  assert.throws(()=>decimalId(2094674091431800833),/精度丢失/)
})

test('management stream keeps persisted references after cancellation and ignores old runs', () => {
  const message={runId:'new',content:'',references:[]}
  applyAdminAssistantEvent(message,'change_set_reference',{runId:'old',refId:'123'})
  assert.equal(message.references.length,0)
  applyAdminAssistantEvent(message,'change_set_reference',{runId:'new',refId:'2094674091431800833'})
  applyAdminAssistantEvent(message,'change_set_reference',{runId:'new',refId:'2094674091431800833'})
  applyAdminAssistantEvent(message,'delta',{seq:1,text:'已生成提案'})
  applyAdminAssistantEvent(message,'delta',{seq:1,text:'重复'})
  applyAdminAssistantEvent(message,'cancelled',{message:'已停止'})
  assert.equal(message.references.length,1)
  assert.equal(message.references[0].id,'2094674091431800833')
  assert.equal(message.content,'已生成提案')
  assert.equal(message.status,'CANCELLED')
})

test('permissions fail closed and hidden metrics remain unavailable rather than zero', () => {
  assert.equal(hasAdminPermission({role:'SUPERADMIN'},'admin.job.publish.approve'),false)
  assert.equal(hasAdminPermission({permissions:['admin.job.publish.approve']},'admin.job.publish.approve'),true)
  assert.equal(formatMetric(null),'已隐藏或不可用')
  assert.equal(formatMetric({value:3,suppressed:true}),'已隐藏或不可用')
  assert.deepEqual(chartRows({buckets:[{label:'隐藏',values:{people:{suppressed:true,value:3}}},{label:'零',values:{people:0}}]}),[
    {label:'隐藏',value:null},{label:'零',value:0},
  ])
})

test('grant changes require a read version and explicit scope, and serialize Shanghai expiry correctly',()=>{
  assert.throws(()=>buildGrantPayload({version:'0',permissions:[],global:false,sourceTypes:[],jobCategories:[]},'首次配置'),/来源和类别/)
  const body=buildGrantPayload({version:'0',permissions:['admin.ai.use','admin.ai.use'],global:true,enabled:true,validUntil:'2026-11-01T12:00'},'首次配置')
  assert.equal(body.expectedGrantVersion,'0')
  assert.deepEqual(body.permissions,['admin.ai.use'])
  assert.deepEqual(body.scope,{type:'GLOBAL'})
  assert.equal(body.validUntil,'2026-11-01T04:00:00.000Z')
  assert.equal(body.enabled,true)
})

test('status distributions preserve individual counts without inventing a total',()=>{
  assert.deepEqual(metricEntries({jobs_by_status:{OFFLINE:3,PUBLISHED:7}},{jobs_by_status:'岗位状态'}),[
    {id:'jobs_by_status:OFFLINE',label:'岗位状态 · 未发布',value:3},
    {id:'jobs_by_status:PUBLISHED',label:'岗位状态 · 发布中',value:7},
  ])
})

test('created-job analysis requires an inclusive start and exclusive end date',()=>{
  assert.throws(()=>buildAnalyticsQuery({metrics:['created_jobs'],requestId:'one'}),/需要填写/)
  const query=buildAnalyticsQuery({metrics:['created_jobs','visible_jobs'],from:'2026-10-01',to:'2026-11-01',requestId:'one'})
  assert.equal(query.from,'2026-10-01')
  assert.equal(query.to,'2026-11-01')
  assert.equal(query.timeRange,undefined)
  assert.deepEqual(query.metrics,['created_jobs','visible_jobs'])
})

test('analytics validates calendar dates, ordering, complete bounds and the 366-day budget',()=>{
  const base={metrics:['publish_events'],requestId:'one'}
  assert.throws(()=>buildAnalyticsQuery({...base,from:'2026-10-01'}),/同时填写/)
  assert.throws(()=>buildAnalyticsQuery({...base,from:'2026-02-30',to:'2026-03-02'}),/有效日期/)
  assert.throws(()=>buildAnalyticsQuery({...base,from:'2026-10-02',to:'2026-10-02'}),/必须晚于/)
  assert.throws(()=>buildAnalyticsQuery({...base,from:'2026-10-03',to:'2026-10-02'}),/必须晚于/)
  assert.throws(()=>buildAnalyticsQuery({...base,from:'2026-01-01',to:'2027-01-03'}),/366/)
  const query=buildAnalyticsQuery(base)
  assert.equal(query.from,undefined,'event queries may omit a range')
  assert.equal(query.to,undefined)
  assert.deepEqual(buildAnalyticsQuery({metrics:['visible_jobs'],requestId:'two'}).metrics,['visible_jobs'])
})

async function assistantFixture() {
  let token='first-account'
  const requests=[],listeners=new Map()
  const fakeWindow={
    addEventListener(type,callback){const group=listeners.get(type)||new Set();group.add(callback);listeners.set(type,group)},
    removeEventListener(type,callback){listeners.get(type)?.delete(callback)},
  }
  const modules={vue:{reactive},'@/lib/assistantProtocol.mjs':protocol,'@/lib/adminAi.mjs':adminAi,
    '@/lib/api':{getToken:()=>token,apiStream(){throw new Error('unexpected stream')},apiJson(path){return new Promise((resolve,reject)=>requests.push({path,resolve,reject}))}}}
  const source=await readFile(new URL('../src/composables/useAdminAssistant.js',import.meta.url),'utf8')
  const executable=source.replace(/import\s+\{([^}]+)\}\s+from\s+['"]([^'"]+)['"]/g,
    (_,names,path)=>`const {${names}}=__modules[${JSON.stringify(path)}]`)
    .replace('export function useAdminAssistant','function useAdminAssistant')
  const create=new Function('__modules','window',`${executable}; return useAdminAssistant`)(modules,fakeWindow)
  return {create,requests,listeners,changeToken(next){token=next;for(const callback of listeners.get('fusion-auth-change') || [])callback()}}
}

test('management assistant instances have independent state and clear it on account changes',async()=>{
  const fixture=await assistantFixture(),first=fixture.create(),second=fixture.create()
  first.state.messages.push({id:'1',content:'restricted result'})
  assert.equal(second.state.messages.length,0)
  fixture.changeToken('second-account')
  assert.equal(first.state.messages.length,0)
  assert.equal(second.state.messages.length,0)
  first.dispose();second.dispose()
  assert.equal(fixture.listeners.get('fusion-auth-change').size,0)
})

test('late capability responses from an old account never restore its management messages',async()=>{
  const fixture=await assistantFixture(),assistant=fixture.create()
  const pending=assistant.initialize()
  assert.equal(fixture.requests.length,1)
  fixture.changeToken('new-account')
  fixture.requests[0].resolve({configured:true,permissions:['admin.ai.use'],grantVersion:'old'})
  await pending
  assert.equal(assistant.state.capabilities,null)
  assert.equal(fixture.requests.length,1,'old capability response must not trigger old session reads')
  assert.equal(assistant.state.loading,false)
  assistant.dispose()
})

for(const name of ['AdminAiView','AdminChangeSetCard','AdminAnalyticsResult','AdminAccessPanel']) {
  test(`${name} script and template compile`,async()=>{
    const folder=name.endsWith('View')?'views':'components'
    const source=await readFile(new URL(`../src/${folder}/${name}.vue`,import.meta.url),'utf8')
    const descriptor=parse(source).descriptor
    const script=compileScript(descriptor,{id:`test-${name}`})
    const result=compileTemplate({source:descriptor.template.content,filename:`${name}.vue`,id:`test-${name}`,compilerOptions:{bindingMetadata:script.bindings}})
    assert.deepEqual(result.errors,[])
  })
}
