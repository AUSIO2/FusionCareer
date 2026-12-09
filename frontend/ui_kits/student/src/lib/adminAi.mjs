export const ADMIN_AI_ROOT = '/admin/ai'
export const ADMIN_CHANGE_ROOT = '/admin/change-sets'
export const ADMIN_SKILLS = [
  { id:'admin_content_screening', wireId:'screening', label:'内容筛选', description:'固定候选，查看规则、建议与证据' },
  { id:'admin_publication_proposal', wireId:'publication_proposal', label:'发布与撤回', description:'固定清单，单人确认后执行' },
  { id:'admin_data_analysis', wireId:'analytics', label:'数据分析', description:'读取有明确口径的聚合结果' },
]
export const ADMIN_PERMISSION_OPTIONS = [
  ['admin.ai.use','管理 AI 会话'],['admin.job.read','岗位读取与筛选'],['admin.job.content.write','人工内容编辑与回收恢复'],
  ['admin.job.import.publish','人工导入直接发布'],['admin.analysis.job.read','岗位数据分析'],
  ['admin.analysis.application.read','投递聚合分析'],['admin.analysis.favorite.read','收藏聚合分析'],
  ['admin.job.publish.propose','创建发布提案'],['admin.job.unpublish.propose','创建撤回提案'],
  ['admin.job.publish.approve','单人确认发布'],['admin.job.unpublish.approve','单人确认撤回'],['admin.change.read','操作单与审计读取'],
].map(([id,label])=>({id,label}))

export function buildGrantPayload(grant, reason) {
  if (!String(reason || '').trim()) throw new Error('请填写授权调整原因')
  const permissions=[...new Set(grant.permissions || [])]
  if (permissions.some(id=>!ADMIN_PERMISSION_OPTIONS.some(option=>option.id===id))) throw new Error('包含未识别的权限，请刷新授权配置')
  if (!grant.global && (!grant.sourceTypes?.length || !grant.jobCategories?.length)) throw new Error('请选择岗位来源和类别，或明确选择全域')
  let validUntil=null
  if(grant.validUntil){
    if(grant.originalValidUntil && grant.validUntil===grant.originalLocalTime)validUntil=grant.originalValidUntil
    else{const date=new Date(`${grant.validUntil}+08:00`);if(!Number.isFinite(date.getTime()))throw new Error('授权到期时间格式错误');validUntil=date.toISOString()}
  }
  return {expectedGrantVersion:decimalId(grant.version,'授权版本',true),permissions,
    scope:grant.global?{type:'GLOBAL'}:{sourceTypes:[...grant.sourceTypes],jobCategories:[...grant.jobCategories]},
    enabled:grant.enabled===true,validUntil,reason:String(reason).trim()}
}
export const CHANGE_STATUS_LABELS = {
  PENDING_REVIEW:'待确认', APPLIED:'已执行', REJECTED:'已拒绝', CANCELLED:'已取消',
  EXPIRED:'已到期', STALE:'数据或权限已变化，请重新提案',
}
export const JOB_STATUS_LABELS = { OFFLINE:'未发布', PUBLISHED:'发布中', EXPIRED:'已截止', RECYCLED:'回收站',0:'未发布',1:'发布中',2:'已截止',3:'回收站' }
export function normalizeJobStatus(value) {return ({0:'OFFLINE',1:'PUBLISHED',2:'EXPIRED',3:'RECYCLED'})[value] || (['OFFLINE','PUBLISHED','EXPIRED','RECYCLED'].includes(value)?value:'')}

export function decimalId(value, label = '编号', allowZero = false) {
  if (typeof value === 'number' && !Number.isSafeInteger(value)) throw new Error(`${label}精度丢失，请刷新数据`)
  const text = String(value ?? '')
  if (!(allowZero ? /^(0|[1-9]\d*)$/ : /^[1-9]\d*$/).test(text)) throw new Error(`${label}缺失或格式错误，请刷新数据`)
  return text
}

export function hasAdminPermission(capabilities, permission) {
  return Array.isArray(capabilities?.permissions) && capabilities.permissions.includes(permission)
}

export function buildPublicationProposal(command, jobs, reason, key, screeningSetId = null) {
  if (!['PUBLISH','UNPUBLISH'].includes(command)) throw new Error('不支持的岗位状态操作')
  if (!Array.isArray(jobs) || !jobs.length || jobs.length > 100) throw new Error('每个操作单请选择 1～100 个岗位')
  const expectedStatus = command === 'PUBLISH' ? 'OFFLINE' : 'PUBLISHED'
  const seen = new Set()
  const items = jobs.map(job => {
    const jobId = decimalId(job.jobId ?? job.id, '岗位编号')
    if (seen.has(jobId)) throw new Error('操作清单包含重复岗位')
    seen.add(jobId)
    if (job.stale || normalizeJobStatus(job.status) !== expectedStatus) throw new Error('岗位状态或版本已变化，请刷新清单')
    return { jobId, expectedVersion:decimalId(job.version ?? job.expectedVersion, '岗位版本', true) }
  }).sort((a,b) => a.jobId.length - b.jobId.length || a.jobId.localeCompare(b.jobId))
  const text = String(reason || '').trim()
  if (!text || text.length > 1000) throw new Error('请填写 1～1000 字的操作原因')
  if (!key) throw new Error('操作请求编号缺失')
  return { command, items, reason:text, idempotencyKey:key,
    ...(screeningSetId ? {screeningSetId:decimalId(screeningSetId,'筛选集编号')} : {}) }
}

export function buildAnalyticsQuery({ metrics, dimensions = [], filters = {}, from = '', to = '', requestId }) {
  if (!Array.isArray(metrics) || !metrics.length || metrics.length > 6) throw new Error('请选择 1～6 个指标')
  if (!Array.isArray(dimensions) || dimensions.length > 2) throw new Error('最多选择两个分组维度')
  const start=String(from || '').trim(),end=String(to || '').trim()
  if (!start && !end && metrics.includes('created_jobs')) throw new Error('新增记录指标需要填写开始日期和结束日期')
  if (Boolean(start)!==Boolean(end)) throw new Error('开始日期和结束日期需要同时填写')
  if (start && end) {
    const day=value=>{
      const milliseconds=Date.parse(`${value}T00:00:00Z`)
      if (!/^[0-9]{4}-[0-9]{2}-[0-9]{2}$/.test(value) || value.slice(0,4)==='0000'
          || !Number.isFinite(milliseconds) || new Date(milliseconds).toISOString().slice(0,10)!==value) throw new Error('请输入有效日期')
      return milliseconds
    }
    const days=(day(end)-day(start))/86400000
    if (days<=0) throw new Error('结束日期不包含在范围内，必须晚于开始日期')
    if (days>366) throw new Error('查询时间区间不能超过 366 天')
  }
  return {metrics:[...metrics],dimensions:[...dimensions],filters:{...filters},requestId,
    ...(start?{from:start,to:end}:{})}
}

export function applyAdminAssistantEvent(message, event, data = {}) {
  if (data.runId && message.runId && data.runId !== message.runId) return
  if (event === 'delta') {
    if (data.snapshot) { message.content = data.text || ''; message.lastSeq = data.seq || 0 }
    else if (!data.seq || data.seq > (message.lastSeq || 0)) {
      message.content = (message.content || '') + (data.text || ''); message.lastSeq = data.seq || 0
    }
    message.status = 'STREAMING'
  }
  const types = { screening_reference:'screening', analytics_reference:'analytics', change_set_reference:'change' }
  if (types[event]) {
    let id
    try { id = decimalId(data.refId ?? data.id ?? data.changeSetId ?? data.screeningSetId ?? data.queryId) } catch { return }
    const refs = message.references || []
    const type = types[event]
    if (!refs.some(ref => ref.type === type && ref.id === id)) message.references = [...refs,{type,id}]
  }
  if (event === 'done' || event === 'run_completed') {
    message.status = 'COMPLETED'
    if (typeof data.content === 'string') message.content = data.content
  }
  if (['error','run_failed','cancelled'].includes(event)) {
    message.status = event === 'cancelled' ? 'CANCELLED' : 'FAILED'
    message.errorMessage = data.message || (event === 'cancelled' ? '已停止生成，已有提案仍保留' : '本轮推理未完成')
    // A disconnected conversation does not revoke already persisted references.
  }
}

export function listItems(value) {
  if (Array.isArray(value)) return value
  return Array.isArray(value?.items) ? value.items : []
}

export function formatMetric(value) {
  if (value == null || (typeof value === 'object' && value.suppressed)) return '已隐藏或不可用'
  const number = typeof value === 'object' ? value.value : value
  if (number == null) return '已隐藏或不可用'
  return typeof number === 'number' ? number.toLocaleString('zh-CN') : String(number)
}

export function metricEntries(totals, labels = {}) {
  const output=[]
  for(const [key,value] of Object.entries(totals || {})) {
    if(value && typeof value==='object' && !Object.hasOwn(value,'value') && !value.suppressed) {
      for(const [part,count] of Object.entries(value)) output.push({id:`${key}:${part}`,label:`${labels[key] || key} · ${JOB_STATUS_LABELS[part] || part}`,value:count})
    } else output.push({id:key,label:labels[key] || key,value})
  }
  return output
}

export function chartRows(result, labels = {}) {
  const buckets = Array.isArray(result?.buckets) ? result.buckets : []
  return buckets.flatMap((bucket,index) => {
    const bucketLabel=String(bucket.label ?? bucket.key ?? (Object.values(bucket.dimensions || {}).join(' / ') || index+1))
    const values=Object.hasOwn(bucket,'value')?{value:bucket.value}:bucket.values || bucket.metrics || {}
    const entries=metricEntries(values,labels)
    return entries.map(entry=>{
      const raw=typeof entry.value==='object'?entry.value?.value:entry.value
      const value=entry.value?.suppressed || raw==null?null:Number(raw)
      return {label:entries.length===1 && !entry.id.includes(':')?bucketLabel:`${bucketLabel} · ${entry.label}`,
        value:Number.isFinite(value)&&value>=0?value:null}
    })
  })
}
