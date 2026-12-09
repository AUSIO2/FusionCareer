<template>
  <main class="admin-ai-page">
    <header class="workspace-header"><div><RouterLink to="/admin" class="back-link">← 返回管理后台</RouterLink><h1><i class="ti ti-sparkles" /> 管理 AI 工作区</h1><p>内容筛选、发布提案和数据分析共用一个管理会话。</p></div><button class="btn btn-secondary btn-sm" :disabled="state.loading" @click="reload">刷新能力与状态</button></header>
    <p v-if="state.loading" class="workspace-notice">正在读取管理权限和会话…</p>
    <p v-if="state.error" role="alert" class="workspace-error">{{ state.error }}</p>
    <p v-if="state.capabilities && !canUse" class="workspace-notice">当前账号尚未开放管理 AI。权限由后端校验，页面不会自行扩大访问范围。</p>
    <AdminAccessPanel v-if="currentUser?.role==='SUPERADMIN'" :current-user-id="currentUser.id"
      :bootstrap="!state.capabilities" @changed="reload" />
    <div class="admin-ai-layout">
      <section class="workspace-chat card" aria-label="管理 AI 对话">
        <header><strong>管理助手</strong><small>{{ state.busy ? '正在处理' : 'AI 只创建提案，岗位变更由你确认' }}</small></header>
        <div class="skill-pills"><button v-for="skill in ADMIN_SKILLS" :key="skill.id" :class="{active:activeSkill===skill.id}" @click="activeSkill=skill.id">{{ skill.label }}</button></div>
        <div ref="chatBody" class="chat-messages" aria-live="polite"><button v-if="state.hasMore" class="btn btn-ghost btn-sm" :disabled="state.busy" @click="older">查看更早消息</button><p v-if="!state.messages.length" class="empty-note">例如：“筛选企业类未发布岗位，说明发布建议和证据”。提案不会在聊天中自动执行。</p>
          <article v-for="message in state.messages" :key="message.id" :class="['chat-message',message.role==='USER'&&'user-message']"><AssistantMarkdown v-if="message.role==='ASSISTANT' && message.content" :content="message.content" /><p v-else>{{ message.content || message.errorMessage || '正在处理…' }}</p><div class="message-references"><button v-for="reference in references(message)" :key="`${reference.type}:${reference.id || reference.refId}`" @click="openReference(reference)">{{ referenceLabel(reference.type) }} · {{ reference.id || reference.refId }}</button></div></article>
          <p v-if="state.busy" class="empty-note">{{ activeTool || '正在生成回复…' }}</p>
        </div>
        <form class="chat-composer" @submit.prevent="submit"><textarea v-model="input" rows="3" maxlength="8000" aria-label="管理 AI 消息" placeholder="描述筛选、发布提案或统计需求…" :disabled="!canUse" @keydown.enter.exact.prevent="submit" /><div><small>停止生成不会取消已有业务提案</small><button v-if="state.busy" type="button" class="btn btn-secondary btn-sm" @click="stop">停止生成</button><button v-else class="btn btn-primary btn-sm" :disabled="!canUse || !input.trim()">发送</button></div></form>
      </section>
      <section class="workspace-results" aria-label="管理 AI 结构化结果">
        <nav class="result-tabs"><button v-for="skill in ADMIN_SKILLS" :key="skill.id" :class="{active:activeSkill===skill.id}" @click="activeSkill=skill.id">{{ skill.label }}</button></nav>
        <p v-if="error" role="alert" class="workspace-error">{{ error }}</p>
        <section v-if="activeSkill==='admin_content_screening'" class="screening-panel">
          <form class="card filter-panel" @submit.prevent="createScreening"><h2>固定筛选候选</h2><div class="filter-fields"><label>关键词<input v-model="filters.keyword" class="form-control" maxlength="200" placeholder="公司、岗位或公开正文" /></label><label>岗位状态<select v-model="filters.status" class="form-control"><option value="OFFLINE">未发布</option><option value="PUBLISHED">发布中</option></select></label><label>来源<select v-model="filters.sourceType" class="form-control"><option value="">授权范围内全部</option><option value="PLATFORM">平台发布</option><option value="CRAWL">采集岗位</option></select></label><label>岗位类别<select v-model="filters.jobCategory" class="form-control"><option value="">授权范围内全部</option><option v-for="category in JOB_CATEGORIES" :key="category.value" :value="category.value">{{ category.label }}</option></select></label></div><p>候选冻结后新增的匹配岗位不会自动加入本次提案。一次最多冻结 500 条，每单选择不超过 100 条。</p><button class="btn btn-primary btn-sm" :disabled="panelBusy || !canRead">{{ panelBusy ? '正在读取…' : '生成候选清单' }}</button></form>
          <section v-if="screening" class="card screening-results"><header><div><h2>候选 {{ screening.totalMatched ?? screening.itemCount }} 条</h2><small>筛选集 {{ screening.id || screening.screeningSetId }} · 已评估 {{ screening.evaluatedCount ?? 0 }} 条</small></div><button class="btn btn-ghost btn-sm" :disabled="panelBusy" @click="loadScreeningItems">刷新当前状态</button></header><p class="empty-note">筛选理由用于参考；请核对内容和版本后选择。未评估项不会描述为 AI 已通过。</p><div class="candidate-table"><table class="data-table"><thead><tr><th>选择</th><th>岗位与公司</th><th>状态／版本</th><th>检查与建议</th></tr></thead><tbody><tr v-for="item in candidates" :key="item.jobId"><td><input type="checkbox" :disabled="item.stale || !validVersion(item.version)" :checked="selected.includes(String(item.jobId))" :aria-label="`选择 ${item.positionName || item.snapshot?.positionName || item.jobId}`" @change="toggleCandidate(item)" /></td><td><strong>{{ item.positionName || item.snapshot?.positionName }}</strong><small>{{ item.companyName || item.snapshot?.companyName }}</small><details><summary>内容与证据</summary><p class="snapshot-text">{{ item.snapshot?.jobDesc || '未提供正文' }}</p><ul><li v-for="(evidence,index) in item.findings?.evidence || []" :key="index">{{ evidence.quote }}</li></ul></details></td><td>{{ JOB_STATUS_LABELS[item.status] || item.status }}<small>v{{ item.version }}</small><span v-if="item.stale" class="stale">已变化，请重新筛选</span></td><td><span v-if="item.ruleErrors?.length" class="stale">{{ item.ruleErrors.join('；') }}</span><span>{{ item.findings?.reason || item.findings?.decision || '尚未评估' }}</span></td></tr></tbody></table></div><div class="candidate-paging"><button class="btn btn-ghost btn-sm" :disabled="candidatePage<=1 || panelBusy" @click="changeCandidatePage(-1)">上一页</button><span>第 {{ candidatePage }} 页</span><button class="btn btn-ghost btn-sm" :disabled="candidatePage*100>=Number(screening.itemCount ?? screening.totalMatched) || panelBusy" @click="changeCandidatePage(1)">下一页</button></div><div class="proposal-controls"><label>操作原因<textarea v-model="proposalReason" class="form-control" rows="2" maxlength="1000" placeholder="填写人工选择依据" /></label><p>已选 {{ selected.length }} 条 · 单人确认 · {{ filters.status==='OFFLINE'?'发布':'撤回' }}</p><button class="btn btn-primary btn-sm" :disabled="panelBusy || !selected.length || !canPropose(screeningCommand)" @click="proposeSelected">创建{{ screeningCommand==='PUBLISH'?'发布':'撤回' }}提案</button></div></section>
        </section>
        <section v-if="activeSkill==='admin_publication_proposal'" class="publication-panel"><div class="card recent-changes"><header><h2>管理操作单</h2><button class="btn btn-ghost btn-sm" :disabled="panelBusy" @click="loadChanges">刷新</button></header><p>可确认本人提案。导入产生的已执行操作单也在这里查看和发起下线补偿。</p><div class="change-links"><button v-for="change in changes" :key="change.changeSetId || change.id" :class="{active:String(change.changeSetId || change.id)===currentChangeId}" @click="currentChangeId=String(change.changeSetId || change.id)">{{ change.command }} · {{ CHANGE_STATUS_LABELS[change.status] || change.status }}<small>{{ change.changeSetId || change.id }}</small></button></div><p v-if="!changes.length" class="empty-note">暂无当前范围内操作单</p></div><AdminChangeSetCard v-if="currentChangeId" :key="currentChangeId" :change-set-id="currentChangeId" :capabilities="state.capabilities" @changed="changeApplied" @proposed="changeProposed" /></section>
        <section v-if="activeSkill==='admin_data_analysis'" class="analysis-panel"><form class="card analytics-controls" @submit.prevent="queryMetrics"><h2>受控数据分析</h2><p>使用服务端注册指标和维度；不以创建时间代算历史投递量，也不把现存收藏当累计收藏。</p><fieldset><legend>指标（最多 6 项）</legend><label v-for="metric in catalog.metrics || []" :key="metric.id"><input type="checkbox" :value="metric.id" v-model="metricIds" />{{ metric.label || metric.name || metric.id }}</label></fieldset><label>分组维度<select class="form-control" v-model="dimension"><option value="">不分组</option><option v-for="item in catalog.dimensions || []" :key="item.id" :value="item.id">{{ item.label || item.name || item.id }}</option></select></label>
          <div class="analysis-date-range"><label>开始日期（含）<input class="form-control" type="date" v-model="analysisFrom" :required="metricIds.includes('created_jobs')" /></label><label>结束日期（不含）<input class="form-control" type="date" v-model="analysisTo" :required="metricIds.includes('created_jobs')" /></label></div>
          <p>日期仅作用于新增记录、发布／下线事件；其他指标仍是当前存量。新增记录必须填写完整区间，事件指标可不指定，最长 366 天。</p>
          <button class="btn btn-primary btn-sm" :disabled="panelBusy || !metricIds.length || metricIds.length>6">{{ panelBusy ? '计算中…' : '查询当前数据' }}</button></form><AdminAnalyticsResult v-if="analytics" :result="analytics" :labels="metricLabels" /></section>
      </section>
    </div>
  </main>
</template>

<script setup>
import { computed, nextTick, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue'
import { apiJson, getToken } from '@/lib/api'
import { useAdminAssistant } from '@/composables/useAdminAssistant'
import AssistantMarkdown from '@/components/AssistantMarkdown.vue'
import AdminChangeSetCard from '@/components/AdminChangeSetCard.vue'
import AdminAnalyticsResult from '@/components/AdminAnalyticsResult.vue'
import AdminAccessPanel from '@/components/AdminAccessPanel.vue'
import { ADMIN_AI_ROOT, ADMIN_CHANGE_ROOT, ADMIN_SKILLS, CHANGE_STATUS_LABELS, JOB_STATUS_LABELS, buildAnalyticsQuery, buildPublicationProposal, decimalId, hasAdminPermission, listItems, normalizeJobStatus } from '@/lib/adminAi.mjs'
import { JOB_CATEGORIES } from '@/lib/jobBrowse.mjs'
const assistant=useAdminAssistant(),{state}=assistant
const activeSkill=ref(ADMIN_SKILLS[0].id),input=ref(''),error=ref(''),panelBusy=ref(false),chatBody=ref(null)
const currentUser=ref(null)
const filters=reactive({keyword:'',status:'OFFLINE',sourceType:'',jobCategory:''})
const screening=ref(null),candidates=ref([]),selected=ref([]),proposalReason=ref(''),candidatePage=ref(1),candidateMap=new Map()
const changes=ref([]),currentChangeId=ref(''),catalog=ref({metrics:[],dimensions:[]}),metricIds=ref([]),dimension=ref(''),analytics=ref(null)
const analysisFrom=ref(''),analysisTo=ref('')
let generation=0,proposalKey=null
const canUse=computed(()=>state.capabilities?.enabled===true && state.capabilities?.configured===true && hasAdminPermission(state.capabilities,'admin.ai.use'))
const canRead=computed(()=>hasAdminPermission(state.capabilities,'admin.job.read'))
const screeningCommand=computed(()=>normalizeJobStatus(candidates.value[0]?.status)==='PUBLISHED'?'UNPUBLISH':'PUBLISH')
const activeTool=computed(()=>Object.values(state.tools).some(tool=>tool.status==='RUNNING')?'正在调用管理工具…':'')
const metricLabels=computed(()=>Object.fromEntries((catalog.value.metrics || []).map(item=>[item.id,item.label || item.name || item.id])))
function canPropose(command){return state.capabilities?.proposeEnabled===true && hasAdminPermission(state.capabilities,`admin.job.${command==='UNPUBLISH'?'unpublish':'publish'}.propose`)}
function validVersion(value){try{decimalId(value,'版本',true);return true}catch{return false}}
function clearResults(){generation+=1;screening.value=null;candidates.value=[];selected.value=[];candidateMap.clear();changes.value=[];currentChangeId.value='';analytics.value=null;catalog.value={metrics:[],dimensions:[]};metricIds.value=[];analysisFrom.value='';analysisTo.value='';proposalKey=null;panelBusy.value=false}
function reportError(value){if([401,403].includes(value.status)||[401,403].includes(value.code)){clearResults();state.messages=[];state.capabilities=null}error.value=value.message}
async function reload(){const token=getToken();clearResults();try{const user=await apiJson('/user/me');if(token!==getToken())return;currentUser.value=user}catch(e){reportError(e);return}await assistant.initialize();if(state.capabilities){await Promise.allSettled([loadChanges(),loadCatalog()])}}
async function submit(){const text=input.value;if(!text.trim()||state.busy||!canUse.value)return;input.value='';await assistant.send(text,activeSkill.value)}
async function stop(){try{await assistant.cancel()}catch(e){error.value=e.message}}
async function older(){try{await assistant.older()}catch(e){error.value=e.message}}
function references(message){return message.references || message.presentation?.references || message.typedRefs || message.dependencies?.refs || []}
function referenceLabel(type){return {screening:'筛选清单',screening_reference:'筛选清单',analytics:'分析结果',query:'分析结果',analytics_reference:'分析结果',change:'待确认操作单',change_set_reference:'待确认操作单'}[type] || '查看结果'}
async function openReference(reference){
  const current=generation;error.value=''
  try{
    const id=decimalId(reference.id || reference.refId)
    if(['change','change_set_reference'].includes(reference.type)){currentChangeId.value=id;activeSkill.value='admin_publication_proposal';await loadChanges()}
    else if(['screening','screening_reference'].includes(reference.type)){const value=await apiJson(`${ADMIN_AI_ROOT}/screening-sets/${id}`);if(current!==generation)return;screening.value=value;candidatePage.value=1;selected.value=[];candidateMap.clear();activeSkill.value='admin_content_screening';await loadScreeningItems()}
    else if(['analytics','query','analytics_reference'].includes(reference.type)){const value=await apiJson(`${ADMIN_AI_ROOT}/analytics/queries/${id}`);if(current!==generation)return;analytics.value=value;activeSkill.value='admin_data_analysis'}
  }catch(e){reportError(e)}
}
async function createScreening(){
  if(panelBusy.value||!canRead.value)return
  const current=generation;panelBusy.value=true;error.value=''
  try{const normalized=Object.fromEntries(Object.entries(filters).filter(([,value])=>value!==''));const value=await apiJson(`${ADMIN_AI_ROOT}/screening-sets`,{method:'POST',body:JSON.stringify({filters:normalized,requestId:crypto.randomUUID()})});if(current!==generation)return;screening.value=value;candidatePage.value=1;selected.value=[];candidateMap.clear();proposalKey=null;await loadScreeningItems()}
  catch(e){if(current===generation)reportError(e)}finally{if(current===generation)panelBusy.value=false}
}
async function loadScreeningItems(){
  if(!screening.value)return
  const current=generation,id=screening.value.id || screening.value.screeningSetId
  const value=await apiJson(`${ADMIN_AI_ROOT}/screening-sets/${id}/items?page=${candidatePage.value}&size=100`)
  if(current!==generation||String(screening.value?.id || screening.value?.screeningSetId)!==String(id))return
  candidates.value=listItems(value)
  for(const item of candidates.value)candidateMap.set(String(item.jobId),item)
}
async function changeCandidatePage(delta){candidatePage.value+=delta;panelBusy.value=true;try{await loadScreeningItems()}catch(e){candidatePage.value-=delta;reportError(e)}finally{panelBusy.value=false}}
function toggleCandidate(item){const id=String(item.jobId);if(selected.value.includes(id))selected.value=selected.value.filter(value=>value!==id);else if(selected.value.length<100)selected.value.push(id);else error.value='每个操作单最多选择 100 个岗位';proposalKey=null}
async function proposeSelected(){
  if(panelBusy.value)return
  panelBusy.value=true;error.value=''
  try{proposalKey ||= crypto.randomUUID();const body=buildPublicationProposal(screeningCommand.value,selected.value.map(id=>candidateMap.get(id)),proposalReason.value,proposalKey,screening.value.id || screening.value.screeningSetId);const value=await apiJson(ADMIN_CHANGE_ROOT,{method:'POST',body:JSON.stringify(body)});proposalKey=null;changeProposed(value)}catch(e){reportError(e)}finally{panelBusy.value=false}
}
async function loadChanges(){
  if(!hasAdminPermission(state.capabilities,'admin.change.read'))return
  const current=generation
  try{const value=await apiJson(`${ADMIN_CHANGE_ROOT}?page=1&size=20`);if(current===generation)changes.value=listItems(value)}catch(e){if(current===generation)reportError(e)}
}
function changeProposed(value){const id=value.changeSetId || value.id;if(!id)return;currentChangeId.value=String(id);activeSkill.value='admin_publication_proposal';changes.value=[value,...changes.value.filter(item=>String(item.changeSetId || item.id)!==String(id))]}
async function changeApplied(){await loadChanges();if(screening.value){try{await loadScreeningItems()}catch(e){error.value=e.message}}}
async function loadCatalog(){
  if(!['job','application','favorite'].some(domain=>hasAdminPermission(state.capabilities,`admin.analysis.${domain}.read`)))return
  const current=generation
  try{const value=await apiJson(`${ADMIN_AI_ROOT}/analytics/catalog`);if(current!==generation)return;catalog.value=value;metricIds.value=(value.metrics || []).slice(0,1).map(metric=>metric.id)}catch(e){if(current===generation)reportError(e)}
}
async function queryMetrics(){
  if(panelBusy.value)return
  const current=generation;panelBusy.value=true;error.value=''
  try{const body=buildAnalyticsQuery({metrics:metricIds.value,dimensions:dimension.value?[dimension.value]:[],filters:{},from:analysisFrom.value,to:analysisTo.value,requestId:crypto.randomUUID()});const value=await apiJson(`${ADMIN_AI_ROOT}/analytics/queries`,{method:'POST',body:JSON.stringify(body)});if(current===generation)analytics.value=value}catch(e){if(current===generation){reportError(e);analytics.value=null}}finally{if(current===generation)panelBusy.value=false}
}
function authChanged(){clearResults();currentUser.value=null;input.value=''}
watch(()=>state.capabilities?.grantVersion,(next,previous)=>{if(previous!=null&&next!==previous)clearResults()})
watch(()=>state.messages.map(message=>message.content).join(''),async()=>{await nextTick();const body=chatBody.value;if(body&&body.scrollHeight-body.scrollTop-body.clientHeight<220)body.scrollTop=body.scrollHeight})
onMounted(()=>{window.addEventListener('fusion-auth-change',authChanged);window.addEventListener('storage',authChanged);reload()})
onBeforeUnmount(()=>{generation+=1;assistant.dispose();window.removeEventListener('fusion-auth-change',authChanged);window.removeEventListener('storage',authChanged)})
</script>

<style scoped>
.analysis-date-range{display:grid;grid-template-columns:repeat(2,minmax(0,1fr));gap:.75rem;margin-top:1rem}.analysis-date-range label{display:grid;gap:.4rem;font-size:.75rem}@media(max-width:480px){.analysis-date-range{grid-template-columns:1fr}}
.admin-ai-page{max-width:1600px;margin:0 auto;padding:2rem 2.5rem;color:var(--ink);min-height:100vh}.workspace-header{display:flex;justify-content:space-between;gap:1rem;align-items:center;margin-bottom:1.5rem}.back-link{font-size:.8rem;color:var(--red)}h1{font-size:1.55rem;margin:.7rem 0}h1 i{color:var(--red)}.workspace-header p,.empty-note,.filter-panel p,.recent-changes p,.analytics-controls p{font-size:.78rem;line-height:1.7;color:var(--ink-3)}.admin-ai-layout{display:grid;grid-template-columns:minmax(300px,.8fr) minmax(0,1.6fr);gap:1.4rem;align-items:start}.workspace-chat{position:sticky;top:1rem;display:flex;flex-direction:column;height:calc(100vh - 185px);min-height:500px;overflow:hidden}.workspace-chat>header{padding:1rem;display:flex;flex-direction:column;gap:.35rem;border-bottom:1px solid var(--border)}.workspace-chat>header small{font-size:.72rem;color:var(--ink-3)}.skill-pills,.result-tabs{display:flex;gap:.35rem;padding:.75rem;flex-wrap:wrap}.skill-pills button,.result-tabs button{border:1px solid var(--border);border-radius:9px;background:white;padding:.45rem .7rem;font-size:.76rem;color:var(--ink-2);cursor:pointer}.skill-pills button.active,.result-tabs button.active{background:var(--red-light);border-color:var(--red-border);color:var(--red)}.result-tabs{padding:0 0 1rem}.chat-messages{padding:1rem;overflow:auto;flex:1;min-height:160px}.chat-message{padding:.8rem;border-radius:12px;background:var(--bg-soft);margin-bottom:.8rem;font-size:.8rem;overflow-wrap:anywhere}.chat-message p{white-space:pre-wrap;margin:0;line-height:1.7}.user-message{background:var(--red-light);margin-left:1rem}.message-references{display:flex;gap:.4rem;flex-wrap:wrap;margin-top:.65rem}.message-references button{font-size:.68rem;padding:.35rem .5rem;background:white;border:1px solid var(--border);border-radius:8px;cursor:pointer;overflow-wrap:anywhere}.chat-composer{padding:.85rem;border-top:1px solid var(--border)}.chat-composer textarea{width:100%;resize:vertical;border:1px solid var(--border);border-radius:9px;padding:.65rem;font:inherit;font-size:.8rem}.chat-composer>div{display:flex;justify-content:space-between;gap:.5rem;align-items:center;margin-top:.5rem}.chat-composer small{font-size:.65rem;color:var(--ink-3)}.workspace-results{min-width:0}.workspace-notice,.workspace-error{padding:.85rem;border:1px solid var(--border);border-radius:10px;background:var(--bg-soft);font-size:.8rem}.workspace-error{color:var(--red);background:var(--red-light)}.filter-panel,.screening-results,.recent-changes,.analytics-controls{padding:1.1rem;margin-bottom:1rem}h2{font-size:1rem;margin:0 0 .8rem}.filter-fields{display:grid;grid-template-columns:repeat(2,minmax(0,1fr));gap:.8rem}.filter-fields label,.proposal-controls label,.analytics-controls>label{display:grid;gap:.35rem;font-size:.75rem}.screening-results>header,.recent-changes>header{display:flex;justify-content:space-between;gap:1rem}.screening-results small{display:block;font-size:.7rem;color:var(--ink-3)}.candidate-table{overflow:auto;max-height:520px}.candidate-table td{vertical-align:top;font-size:.74rem}.candidate-table strong{display:block}.snapshot-text{max-width:430px;white-space:pre-wrap;line-height:1.7}.stale{display:block;color:var(--red);font-size:.7rem}.candidate-paging{display:flex;align-items:center;justify-content:center;gap:.7rem;font-size:.75rem;margin:.6rem 0}.proposal-controls{padding-top:.8rem;border-top:1px solid var(--border);font-size:.78rem}.proposal-controls textarea{width:100%}.publication-panel,.analysis-panel{display:grid;gap:1rem}.change-links{display:grid;gap:.4rem}.change-links button{text-align:left;border:1px solid var(--border);border-radius:9px;padding:.7rem;background:white;cursor:pointer;font-size:.78rem}.change-links button.active{border-color:var(--red-border);background:var(--red-light)}.change-links small{display:block;color:var(--ink-3);margin-top:.3rem}.analytics-controls fieldset{border:0;padding:0;margin:1rem 0;display:flex;flex-wrap:wrap;gap:.7rem}.analytics-controls legend{font-size:.76rem;margin-bottom:.7rem}.analytics-controls fieldset label{display:flex;align-items:center;gap:.35rem;font-size:.75rem}.analytics-controls>button{margin-top:1rem}@media(max-width:1000px){.admin-ai-page{padding:1.2rem}.admin-ai-layout{grid-template-columns:1fr}.workspace-chat{position:static;height:600px;min-height:420px}}@media(max-width:480px){.admin-ai-page{padding:.85rem}.workspace-header{align-items:flex-start;flex-direction:column}.filter-fields{grid-template-columns:1fr}.workspace-chat{height:520px}.chat-composer>div{align-items:flex-end}.workspace-header h1{font-size:1.25rem}}
</style>
