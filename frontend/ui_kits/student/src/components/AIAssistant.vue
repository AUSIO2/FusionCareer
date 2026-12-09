<template>
  <div v-if="visible" class="ai-layer">
    <Transition name="ai-panel">
      <div v-if="open" :class="['assistant-workspace', resultMessages.length && 'has-results', hasResumeAdvice && 'has-resume-advice']" :style="panelStyle">
      <section class="ai-panel" role="region" aria-label="AI 求职助手">
        <header><div class="ai-brand"><span><i class="ti ti-sparkles" /></span><div><strong>复新 AI</strong><small>你的求职与简历助手</small></div></div><button type="button" aria-label="关闭助手面板" @click="open=false"><i class="ti ti-x" /></button></header>
        <nav class="assistant-nav"><button v-if="canRecommend && isJobList" :class="{active:showPreferences}" @click="showPreferences=!showPreferences">岗位匹配</button><button v-if="canAdviseResume && isJobDetail" :class="{active:showResumeAdvisor}" @click="showResumeAdvisor=!showResumeAdvisor">简历优化</button><RouterLink to="/profile?tab=space" @click="open=false">记忆与变更</RouterLink><button :disabled="state.busy" @click="clearOpen=!clearOpen">清空对话</button></nav>
        <div v-if="clearOpen" class="clear-confirm">清空对话会保留记忆和修改历史。<button @click="clearConversation">确认清空</button><button @click="clearOpen=false">取消</button></div>
        <div v-if="isJobDetail" class="ai-context"><i class="ti ti-briefcase" /> 已锁定当前岗位，可进行简历匹配与修改建议</div>
        <div ref="body" class="ai-body" aria-live="polite" aria-relevant="additions text">
          <RecommendationPreferences v-if="showPreferences && canRecommend" :disabled="state.busy" @submit="recommend" />
          <ResumeAdviceStarter v-if="showResumeAdvisor && canAdviseResume && isJobDetail" :key="String(route.params.id)" :disabled="state.busy || !state.capabilities?.configured" @submit="adviseResume" />
          <p v-if="state.loading" class="assistant-muted">正在恢复对话…</p>
          <p v-if="state.capabilities?.configured===false" class="assistant-muted">助手服务尚未就绪，请稍后再试。</p>
          <div v-else-if="!state.messages.length" class="ai-welcome"><strong>你好，我是你的求职助手</strong><span>可以帮你查找岗位、了解投递进度，或整理简历。涉及修改时会先请你确认。</span></div>
          <button v-if="state.hasMore" class="history-button" :disabled="state.busy" @click="loadOlder">查看更早消息</button>
          <article v-for="message in state.messages" :key="message.id" :class="['assistant-message-row', message.role==='USER' && 'user-row']">
            <div class="message-bubble"><AssistantMarkdown v-if="message.role==='ASSISTANT' && message.content" :content="message.content" /><template v-else>{{ message.content || (['PENDING','STREAMING'].includes(message.status) ? '正在处理…' : message.errorMessage || statusLabel(message.status)) }}</template></div>
            <small v-if="message.fileIds?.length">已附 {{ message.fileIds.length }} 个文件</small>
            <button v-if="hasResults(message)" type="button" class="result-reference" @click="focusResults(message.id)">查看本轮结果 <i class="ti ti-arrow-right" /></button>
          </article>
          <div v-if="state.busy" class="tool-state"><i class="ti ti-loader-2" />{{ currentTool || '正在生成回复…' }}</div>
          <div v-if="state.error" role="alert" class="recommend-error">{{ state.error }}<button @click="reload">刷新状态</button></div>
        </div>
        <form class="assistant-composer" @submit.prevent="submit">
          <div v-if="selectedFiles.length" class="attachment-list"><button v-for="file in selectedFiles" :key="file.id" type="button" @click="selectedFiles=selectedFiles.filter(f=>f.id!==file.id)">{{ file.originalName }} ×</button></div>
          <textarea v-model="input" :maxlength="state.capabilities?.limits?.maxMessageChars || 8000" :disabled="state.capabilities?.configured===false" placeholder="告诉我你想解决的问题…" aria-label="发送给助手的消息" @keydown.enter.exact.prevent="submit" />
          <div class="composer-actions"><button type="button" :disabled="uploading || state.busy" @click="fileInput?.click()"><i class="ti ti-paperclip" /> {{ uploading ? '上传中…' : '附加文件' }}</button><span>Enter 发送 · Shift+Enter 换行</span><button v-if="state.busy" type="button" @click="stop">停止</button><button v-else type="submit" :disabled="!input.trim() || uploading || !state.capabilities?.configured" aria-label="发送消息"><i class="ti ti-arrow-up" /></button></div>
          <input ref="fileInput" type="file" hidden accept=".pdf,.docx,.png,.jpg,.jpeg" @change="upload" />
        </form>
        <footer>AI 建议仅供参考，请结合实际情况判断</footer>
      </section>
      <aside v-if="resultMessages.length" class="assistant-results" aria-label="助手返回的卡片">
        <header><strong>助手结果</strong><small>{{ hasResumeAdvice ? '岗位、简历建议与修改记录' : '岗位与修改记录' }}</small></header>
        <div class="results-body">
          <section v-for="(message, index) in resultMessages" :id="resultElementId(message.id)" :key="message.id" class="result-group" tabindex="-1">
            <h3>{{ index===0 ? '最近一轮' : '历史结果' }}</h3>
            <div v-if="message.presentation?.jobs" class="recommend-list"><JobResultCard v-for="job in message.presentation.jobs" :key="job.id" :job="job" /><p v-if="!message.presentation.jobs.length">没有找到符合条件的岗位，可以调整偏好再试。</p><small v-if="message.presentation.degraded">本次按规则匹配排序</small></div>
            <ResumeAdviceResult v-if="resumeReport(message)" :report="resumeReport(message)" />
            <ActionConfirmationCard v-for="id in message.presentation?.actionIds || []" :key="id" :action-id="id" />
          </section>
        </div>
      </aside>
      </div>
    </Transition>
    <button class="ai-ball" :class="{dragging}" :style="ballStyle" type="button" aria-label="打开 AI 求职助手" :aria-expanded="open" @pointerdown="startDrag" @click="clickLauncher"><span /><i class="ti ti-sparkles" /><b>AI</b></button>
  </div>
</template>
<script setup>
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { apiForm, getToken } from '@/lib/api'
import { useToast } from '@/composables/useToast'
import { useAssistant } from '@/composables/useAssistant'
import RecommendationPreferences from './RecommendationPreferences.vue'
import ResumeAdviceStarter from './ResumeAdviceStarter.vue'
import ResumeAdviceResult from './ResumeAdviceResult.vue'
import JobResultCard from './JobResultCard.vue'
import ActionConfirmationCard from './ActionConfirmationCard.vue'
import AssistantMarkdown from './AssistantMarkdown.vue'
const route = useRoute(), toast = useToast()
const { state, initialize, send, cancel, clear, older } = useAssistant()
const open = ref(false), showPreferences = ref(false), showResumeAdvisor = ref(false), clearOpen = ref(false), input = ref(''), body = ref(null)
const selectedFiles = ref([]), uploading = ref(false), fileInput = ref(null)
const dragging = ref(false), position = ref(null), visible = computed(() => !route.path.startsWith('/login') && !route.path.startsWith('/admin'))
const canRecommend = computed(() => state.capabilities?.readTools?.includes('recommend_jobs'))
const canAdviseResume = computed(() => state.capabilities?.configured && state.capabilities?.readTools?.includes('advise_resume'))
const isJobList = computed(() => route.path === '/home')
const isJobDetail = computed(() => route.path.startsWith('/job/') && !!route.params.id)
const ballStyle = computed(() => position.value ? { left:`${position.value.x}px`, top:`${position.value.y}px`, right:'auto', bottom:'auto' } : {})
const resultMessages = computed(() => state.messages.filter(hasResults).slice().reverse())
const hasResumeAdvice = computed(() => resultMessages.value.some(message => resumeReport(message)))
const panelStyle = computed(() => position.value ? { left:`${Math.max(12,Math.min(window.innerWidth-(hasResumeAdvice.value ? 1052 : resultMessages.value.length ? 808 : 432),position.value.x-350))}px`, right:'auto' } : {})
function resumeReport(message) { const value=message.presentation?.resumeAdvice; return value && typeof value==='object' ? (value.report || value) : null }
function hasResults(message) { return Array.isArray(message.presentation?.jobs) || message.presentation?.actionIds?.length > 0 || !!resumeReport(message) }
function resultElementId(id) { return `assistant-result-${id}` }
function focusResults(id) { const element=document.getElementById(resultElementId(id)); element?.scrollIntoView({block:'nearest',behavior:'smooth'}); element?.focus({preventScroll:true}) }
const toolLabels = { advise_resume:'正在分析岗位与简历', recommend_jobs:'正在匹配岗位', search_jobs:'正在查找岗位', analyze_resume_file:'正在只读解析简历', parse_resume_file:'正在解析简历', get_job:'正在读取当前岗位', get_my_profile:'正在读取你的资料', get_my_resume:'正在读取简历' }
const currentTool = computed(() => { const tool=Object.values(state.tools).find(t=>t.status==='RUNNING'); return tool ? toolLabels[tool.name] || '正在处理你的请求' : '' })
let moved = false, cleanupDrag = null
function statusLabel(status) { return {FAILED:'本轮回答未完成',CANCELLED:'已停止生成'}[status] || '' }
function activateRouteCapability() {
  showPreferences.value = isJobList.value && canRecommend.value
  showResumeAdvisor.value = isJobDetail.value && canAdviseResume.value
}
function clickLauncher() {
  if (!moved) {
    const willOpen = !open.value
    open.value = willOpen
    if (willOpen) activateRouteCapability()
  }
  moved=false
}
function startDrag(event) {
  if (event.button !== 0) return
  cleanupDrag?.(); moved=false
  const rect=event.currentTarget.getBoundingClientRect(), start={x:event.clientX,y:event.clientY}
  const move=e=>{ const dx=e.clientX-start.x,dy=e.clientY-start.y; if(Math.hypot(dx,dy)>5){moved=true;dragging.value=true;position.value={x:Math.max(8,Math.min(window.innerWidth-64,rect.left+dx)),y:Math.max(72,Math.min(window.innerHeight-64,rect.top+dy))}} }
  const end=()=>{ dragging.value=false; cleanupDrag?.(); if(moved) try{localStorage.setItem('fusion-career-ai-position',JSON.stringify(position.value))}catch{} }
  cleanupDrag=()=>{window.removeEventListener('pointermove',move);window.removeEventListener('pointerup',end);window.removeEventListener('pointercancel',end)}
  window.addEventListener('pointermove',move);window.addEventListener('pointerup',end,{once:true});window.addEventListener('pointercancel',end,{once:true})
}
async function submit() {
  if (state.busy || uploading.value || !input.value.trim()) return
  const text=input.value;input.value=''
  const files=selectedFiles.value;selectedFiles.value=[]
  await send(text,{fileIds:files.map(f=>String(f.id)),jobId:route.params.id ? String(route.params.id) : null})
}
async function recommend(value) { showPreferences.value=false; await send(value.content,{interaction:value.interaction}) }
async function adviseResume(value) {
  if (!canAdviseResume.value || !isJobDetail.value || state.busy) return
  showResumeAdvisor.value=false
  await send(value.content,{fileIds:value.fileIds,jobId:String(route.params.id),interaction:value.interaction})
}
async function stop(){try{await cancel()}catch(e){toast.error(e.message)}}
async function reload(){await initialize()}
async function loadOlder(){try{await older()}catch(e){toast.error(e.message)}}
async function clearConversation(){try{await clear();clearOpen.value=false;selectedFiles.value=[]}catch(e){toast.error(e.message)}}
async function upload(event) {
  const file=event.target.files?.[0];event.target.value='';if(!file)return
  if(selectedFiles.value.length >= (state.capabilities?.limits?.maxAttachments || 5)){toast.error('附件数量已达上限');return}
  if(file.size>20*1024*1024){toast.error('文件不能超过 20 MB');return}
  const token=getToken(), form=new FormData();form.append('file',file);uploading.value=true
  try {const result=await apiForm('/user/resume/file/upload?updateProfile=false',form);if(token===getToken())selectedFiles.value.push(result.file || result);window.dispatchEvent(new Event('personal-space-changed'))}
  catch(e){toast.error(e.message)}finally{uploading.value=false}
}
function clearPrivateDraft(){input.value='';selectedFiles.value=[];open.value=false;clearOpen.value=false;showPreferences.value=false;showResumeAdvisor.value=false}
function storageChanged(event){if(event.key==='fusion-career-token')clearPrivateDraft()}
watch(open,async value=>{if(value){await initialize();activateRouteCapability();await nextTick();body.value?.scrollTo({top:showPreferences.value || showResumeAdvisor.value ? 0 : body.value.scrollHeight})}})
watch([showPreferences,showResumeAdvisor],async values=>{if(values.some(Boolean)){await nextTick();body.value?.scrollTo({top:0})}})
watch(()=>route.fullPath,()=>{showPreferences.value=false;showResumeAdvisor.value=false;if(open.value)activateRouteCapability()})
watch(visible,value=>{if(!value)open.value=false})
watch(()=>state.messages.map(m=>m.content).join(''),async()=>{await nextTick();if(body.value && body.value.scrollHeight-body.value.scrollTop-body.value.clientHeight<180)body.value.scrollTop=body.value.scrollHeight})
onMounted(()=>{try{const saved=JSON.parse(localStorage.getItem('fusion-career-ai-position'));if(saved&&Number.isFinite(saved.x)&&Number.isFinite(saved.y))position.value={x:Math.max(8,Math.min(window.innerWidth-64,saved.x)),y:Math.max(72,Math.min(window.innerHeight-64,saved.y))}}catch{};window.addEventListener('fusion-auth-change',clearPrivateDraft)})
onMounted(()=>window.addEventListener('storage',storageChanged))
onBeforeUnmount(()=>{cleanupDrag?.();window.removeEventListener('fusion-auth-change',clearPrivateDraft);window.removeEventListener('storage',storageChanged)})
</script>
<style scoped>
.assistant-workspace{pointer-events:auto;position:fixed;right:26px;bottom:98px;display:flex;align-items:stretch;gap:12px;width:min(420px,calc(100vw - 52px));max-height:min(760px,calc(100dvh - 120px))}
.assistant-workspace.has-results{width:min(796px,calc(100vw - 52px))}
.assistant-workspace.has-resume-advice{width:min(1040px,calc(100vw - 52px))}
.assistant-workspace .ai-panel{position:relative;inset:auto;flex:0 1 420px;min-width:0;width:420px;max-height:inherit}
.assistant-results{display:flex;flex:1;min-width:0;flex-direction:column;overflow:hidden;border:1px solid var(--border);border-radius:20px;background:#fff;box-shadow:0 22px 65px rgba(38,22,25,.16)}
.assistant-results>header{display:flex;flex-direction:column;gap:.2rem;padding:1rem;border-bottom:1px solid var(--border)}
.assistant-results>header strong{font-size:.9rem}.assistant-results>header small{font-size:.7rem;color:var(--ink-3)}
.results-body{padding:.85rem;overflow-y:auto;overscroll-behavior:contain}.result-group{margin-bottom:1.1rem;scroll-margin-top:.5rem}.result-group:focus-visible{outline:2px solid var(--red);outline-offset:3px}.result-group h3{font-size:.72rem;font-weight:500;color:var(--ink-3);margin:0 0 .5rem}
.result-reference{margin-top:.35rem;padding:.25rem 0;border:0;background:transparent;color:var(--red);font-size:.72rem;cursor:pointer}
@media(max-width:760px){.assistant-workspace{left:12px!important;right:12px!important;bottom:86px;width:auto!important;max-height:calc(100dvh - 110px);flex-direction:column;gap:8px}.assistant-workspace .ai-panel{left:auto!important;right:auto!important;bottom:auto;width:100%;flex:1 1 auto;max-height:calc(100dvh - 110px)}.assistant-workspace.has-results .ai-panel{max-height:calc((100dvh - 130px)*.62)}.assistant-results{flex:0 1 auto;max-height:calc((100dvh - 130px)*.38)}.assistant-results>header{padding:.55rem .85rem}.assistant-results>header small{display:none}}
.ai-layer{position:fixed;inset:0;z-index:180;pointer-events:none}.ai-ball{pointer-events:auto;position:fixed;right:26px;bottom:28px;width:58px;height:58px;display:grid;place-items:center;border:1px solid rgba(255,255,255,.52);border-radius:50%;color:#fff;background:linear-gradient(145deg,#b92845,#84162a);box-shadow:0 10px 30px rgba(126,19,39,.3),inset 0 1px 1px rgba(255,255,255,.35);cursor:grab;touch-action:none;user-select:none;overflow:hidden}.ai-ball.dragging{cursor:grabbing;transform:scale(1.04)}.ai-ball>span{position:absolute;width:42px;height:42px;left:-10px;top:-12px;border-radius:50%;background:rgba(255,255,255,.2);filter:blur(3px)}.ai-ball>i{position:relative;z-index:1;font-size:1.4rem;transform:translateY(-5px)}.ai-ball>b{position:absolute;z-index:1;bottom:8px;font-size:.58rem;letter-spacing:.08em}.ai-panel{pointer-events:auto;position:fixed;right:26px;bottom:98px;width:min(420px,calc(100vw - 24px));max-height:min(760px,calc(100dvh - 120px));display:flex;flex-direction:column;overflow:hidden;background:rgba(255,255,255,.98);border:1px solid rgba(164,31,51,.16);border-radius:20px;box-shadow:0 22px 65px rgba(38,22,25,.2)}.ai-panel>header{display:flex;justify-content:space-between;align-items:center;padding:.9rem 1rem;color:#fff;background:linear-gradient(120deg,#8f192f,#b52b47)}.ai-brand{display:flex;align-items:center;gap:.65rem}.ai-brand>span{width:34px;height:34px;display:grid;place-items:center;border-radius:11px;background:rgba(255,255,255,.16)}.ai-brand>div{display:flex;flex-direction:column}.ai-brand strong{font-size:.9rem}.ai-brand small{margin-top:.1rem;color:rgba(255,255,255,.76);font-size:.65rem}.ai-panel>header>button{border:0;background:transparent;color:#fff;font-size:1rem;cursor:pointer}.ai-context{padding:.45rem .9rem;color:#7e182c;background:#fbf0f2;font-size:.7rem}.ai-body{padding:1rem;overflow-y:auto;min-height:110px;overscroll-behavior:contain}.ai-welcome{display:flex;flex-direction:column;gap:.5rem;margin:1rem 0}.ai-welcome strong{font-size:.9rem}.ai-welcome span{font-size:.78rem;line-height:1.6;color:var(--ink-3)}.ai-panel>footer{padding:.45rem;color:var(--ink-4);font-size:.65rem;text-align:center}.ai-panel-enter-active,.ai-panel-leave-active{transition:opacity .18s,transform .18s}.ai-panel-enter-from,.ai-panel-leave-to{opacity:0;transform:translateY(8px) scale(.98)}
.assistant-nav{display:flex;gap:.75rem;align-items:center;padding:.55rem 1rem;border-bottom:1px solid var(--border);font-size:.73rem}.assistant-nav button,.assistant-nav a,.history-button{background:transparent;border:0;color:var(--ink-2);cursor:pointer}.assistant-nav .active{color:var(--red)}.assistant-message-row{margin:.9rem 0}.message-bubble{padding:.65rem .8rem;border:1px solid var(--border);border-radius:4px 12px 12px;background:var(--bg-soft);font-size:.82rem;line-height:1.65;white-space:pre-wrap;overflow-wrap:anywhere}.user-row{margin-left:12%}.user-row .message-bubble{background:var(--red);color:#fff;border-radius:12px 4px 12px 12px}.assistant-message-row>small{color:var(--ink-3);font-size:.68rem}.recommend-list{display:grid;gap:.5rem;margin-top:.6rem}.tool-state,.assistant-muted{font-size:.76rem;color:var(--ink-3);padding:.6rem}.tool-state i{display:inline-block;margin-right:.4rem;animation:spin .9s linear infinite}.recommend-error{padding:.65rem;border:1px solid var(--red-border);border-radius:10px;color:var(--red);font-size:.75rem}.recommend-error button{background:transparent;border:0;color:inherit;text-decoration:underline}.assistant-composer{padding:.7rem .85rem;border-top:1px solid var(--border);background:#fff}.assistant-composer textarea{width:100%;min-height:70px;max-height:160px;resize:vertical;border:1px solid var(--border-mid);border-radius:12px;padding:.65rem;font:inherit;font-size:.82rem}.composer-actions{display:flex;align-items:center;gap:.4rem;margin-top:.35rem}.composer-actions button{border:0;border-radius:8px;padding:.4rem .55rem;color:var(--red);background:var(--red-light);cursor:pointer}.composer-actions span{flex:1;font-size:.61rem;color:var(--ink-4)}.composer-actions button:disabled{opacity:.45;cursor:default}.attachment-list{display:flex;flex-wrap:wrap;gap:.3rem;margin-bottom:.4rem}.attachment-list button{max-width:100%;overflow:hidden;text-overflow:ellipsis;white-space:nowrap;border:0;border-radius:12px;background:var(--bg-soft);padding:.25rem .5rem;font-size:.7rem}.clear-confirm{padding:.6rem;background:var(--red-light);font-size:.75rem}.clear-confirm button{margin-left:.4rem;color:var(--red);border:0;background:transparent;cursor:pointer}@keyframes spin{to{transform:rotate(360deg)}}@media(max-width:520px){.ai-ball{right:16px;bottom:18px}.ai-panel{left:12px!important;right:12px!important;bottom:86px;width:auto;max-height:calc(100dvh - 110px)}.composer-actions span{display:none}.composer-actions{justify-content:space-between}}@media(prefers-reduced-motion:reduce){.ai-panel-enter-active,.ai-panel-leave-active{transition:none}.tool-state i{animation:none}}
</style>
