import test from 'node:test'
import assert from 'node:assert/strict'
import { createSseParser, consumeSse, applyAssistantEvent } from '../src/lib/assistantProtocol.mjs'
import { buildSpacePatch, parsePreferenceList } from '../src/lib/profilePreferences.mjs'

test('SSE preserves Chinese and long IDs across arbitrary byte boundaries', async () => {
  const bytes = new TextEncoder().encode('event: start\r\ndata: {"userMessageId":"2094674091431800833"}\r\n\r\nevent: delta\ndata: {"text":"推荐岗位"}\n\nevent: done\ndata: {}\n\n')
  const response = new Response(new ReadableStream({start(controller) {for(const b of bytes) controller.enqueue(Uint8Array.of(b));controller.close()}}))
  const events = []
  await consumeSse(response, (event, data) => events.push([event, data]))
  assert.equal(events[0][1].userMessageId, '2094674091431800833')
  assert.equal(events[1][1].text, '推荐岗位')
  assert.equal(events[2][0], 'done')
})

test('SSE supports comments and multiline JSON data', () => {
  const events=[], parser=createSseParser((e,d)=>events.push([e,d]))
  parser.feed(': keepalive\nevent: job_results\ndata: {"presentation":\ndata: {"jobs":[]}}\n\n');parser.finish()
  assert.deepEqual(events,[['job_results',{presentation:{jobs:[]}}]])
})

test('message replay replaces text, duplicate sequence is ignored and failed cards disappear', () => {
  const message={runId:'r',content:'hello',status:'PENDING'}
  applyAssistantEvent(message,'delta',{runId:'r',text:'world',seq:1,snapshot:true})
  applyAssistantEvent(message,'delta',{runId:'r',text:'duplicate',seq:1})
  applyAssistantEvent(message,'delta',{runId:'old',text:'old',seq:2})
  assert.equal(message.content,'world')
  applyAssistantEvent(message,'job_results',{runId:'r',presentation:{jobs:[{id:'1'}]}})
  applyAssistantEvent(message,'error',{runId:'r',message:'超时'})
  assert.deepEqual(message.presentation,{})
  assert.equal(message.status,'FAILED')
})

test('versioned profile edits send only changed fields and city arrays', () => {
  const before={realName:'张同学',intentionCity:'["上海"]',intentionOrder:'新闻媒体'}
  const next={...before,intentionCity:'["上海","杭州"]',realName:''}
  assert.deepEqual(buildSpacePatch(next,before,'9',Object.keys(before)),{
    expectedVersion:'9',set:{intentionCity:['上海','杭州']},clear:['realName'],
  })
  assert.deepEqual(parsePreferenceList('["未知旧值","上海"]'),['未知旧值','上海'])
  assert.throws(()=>buildSpacePatch({intentionOrder:'字'.repeat(65)},{},'1',['intentionOrder']),/64/)
})

test('resume advice shares the run and preserves other presentation fields', () => {
  const report={status:'ok',jobId:'2094674091431800833',resumeSource:'file',summary:'补充作品链接',requirements:[]}
  const message={runId:'r',content:'',presentation:{jobs:[{id:'1'}],actionIds:['41']}}
  applyAssistantEvent(message,'resume_advice',{runId:'old',report})
  assert.equal(message.presentation.resumeAdvice,undefined)
  applyAssistantEvent(message,'resume_advice',{runId:'r',schemaVersion:1,type:'resume_advice',report})
  assert.equal(message.presentation.resumeAdvice,report)
  assert.deepEqual(message.presentation.jobs,[{id:'1'}])
  assert.deepEqual(message.presentation.actionIds,['41'])
  const replay={...report,summary:'历史建议'}
  applyAssistantEvent(message,'resume_advice',{runId:'r',presentation:{resumeAdvice:replay}})
  assert.equal(message.presentation.resumeAdvice,replay)
  applyAssistantEvent(message,'cancelled',{runId:'r'})
  assert.deepEqual(message.presentation,{})
})
