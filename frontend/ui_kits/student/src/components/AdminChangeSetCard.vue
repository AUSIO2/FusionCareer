<template>
  <section class="admin-change-card" aria-live="polite">
    <header><div><small>管理操作单 · {{ changeSetId }}</small><h3>{{ commandLabel }}</h3></div><span class="badge" :class="card?.status==='APPLIED' ? 'badge-green' : 'badge-gray'">{{ statusLabel }}</span></header>
    <p v-if="loading">正在读取固定清单和执行状态…</p>
    <template v-if="card">
      <p>{{ card.reason }}</p>
      <dl class="change-meta"><div><dt>目标</dt><dd>{{ card.itemCount ?? items.length }} 条 · 全成全败</dd></div><div><dt>有效期</dt><dd>{{ card.expiresAt || '已执行记录' }}</dd></div></dl>
      <p class="change-note">{{ card.command==='IMPORT_PUBLISH' ? '人工导入已直接发布；回退会下线岗位，保留导入记录。' : '单名管理员可确认本人提案。发布／下线只改变后续可见状态，历史投递和收藏保留。' }}</p>
      <div class="change-table-wrap"><table class="data-table"><thead><tr><th>岗位与公司</th><th>状态变化</th><th>版本</th></tr></thead><tbody>
        <tr v-for="item in items" :key="item.jobId"><td><strong>{{ item.snapshot?.positionName || item.positionName || item.jobId }}</strong><small>{{ item.snapshot?.companyName || item.companyName }}</small><details v-if="item.snapshot"><summary>查看内容快照</summary><p class="snapshot-text">{{ item.snapshot.jobDesc || '未填写岗位职责' }}</p><p class="snapshot-text">{{ item.snapshot.reqOther || '' }}</p><small>截止：{{ item.snapshot.applicationDeadline || '未填写' }}</small></details></td><td>{{ jobStatus(item.beforeStatus) }} → {{ jobStatus(item.afterStatus) }}</td><td>{{ item.expectedVersion ?? '新建' }}<span v-if="item.appliedVersion!=null"> → {{ item.appliedVersion }}</span></td></tr>
      </tbody></table></div>
      <details class="plan-hash"><summary>审核绑定信息</summary><code>{{ card.planHash }}</code><p>本次确认仅执行上面固定的 ID、内容与版本；不会重新筛选扩大目标。</p></details>
      <template v-if="card.status==='PENDING_REVIEW'">
        <label v-if="canApprove" class="review-check"><input type="checkbox" v-model="reviewedAll" :disabled="busy || !completeItems" />已核对本单全部 {{ card.itemCount ?? items.length }} 个岗位及内容</label>
        <textarea v-model="comment" class="form-control" rows="2" maxlength="1000" placeholder="确认备注；拒绝时请填写原因" aria-label="操作单确认备注" />
        <div class="change-actions"><button v-if="canApprove" class="btn btn-primary btn-sm" :disabled="busy || !reviewedAll || !completeItems" @click="decide('APPROVE')">{{ busy ? '正在核对执行…' : '确认并执行' }}</button><button v-if="canApprove" class="btn btn-secondary btn-sm" :disabled="busy || !comment.trim()" @click="decide('REJECT')">拒绝</button><button class="btn btn-ghost btn-sm" :disabled="busy" @click="cancel">取消待审单</button></div>
        <small v-if="!canApprove">当前权限未开放此动作的确认能力，可刷新能力后重试。</small>
      </template>
      <div v-if="card.status==='APPLIED'" class="change-actions"><button v-if="canRevert" class="btn btn-secondary btn-sm" :disabled="busy" @click="previewRevert">检查回退条件</button><button class="btn btn-ghost btn-sm" :disabled="busy" @click="showEvents">查看审计</button></div>
      <section v-if="revertPreview" class="revert-preview"><strong>回退预览</strong><p>回退将创建新的待确认操作单。后续修改导致版本变化时，请基于最新内容重新提案。</p><p v-if="revertConflict" role="alert">{{ revertConflict }}</p><button v-else class="btn btn-secondary btn-sm" :disabled="busy" @click="proposeRevert">创建回退提案</button></section>
      <ol v-if="events.length" class="event-list"><li v-for="(event,index) in events" :key="event.id || index">{{ event.createdAt }} · {{ event.eventType || event.type }} <span>{{ event.note || event.message || '' }}</span></li></ol>
    </template>
    <p v-if="error" role="alert" class="change-error">{{ error }}</p>
    <button class="btn btn-ghost btn-sm" :disabled="loading || busy" @click="load">刷新服务端状态</button>
  </section>
</template>

<script setup>
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { apiJson, getToken } from '@/lib/api'
import { ADMIN_AI_ROOT, ADMIN_CHANGE_ROOT, CHANGE_STATUS_LABELS, JOB_STATUS_LABELS, decimalId, hasAdminPermission, listItems } from '@/lib/adminAi.mjs'
const props = defineProps({ changeSetId:{type:[String,Number],required:true}, capabilities:{type:Object,default:null} })
const emit = defineEmits(['changed','proposed'])
const card=ref(null), items=ref([]), error=ref(''), loading=ref(false), busy=ref(false), reviewedAll=ref(false), comment=ref(''), ownCapabilities=ref(null)
const revertPreview=ref(null), events=ref([])
const keys=new Map(); let generation=0,accountToken=getToken()
const capabilities=computed(()=>props.capabilities || ownCapabilities.value)
const statusLabel=computed(()=>CHANGE_STATUS_LABELS[card.value?.status] || card.value?.status || '读取中')
const commandLabel=computed(()=>({PUBLISH:'发布岗位',UNPUBLISH:'撤回岗位',IMPORT_PUBLISH:'导入并发布',REVERT:'回退岗位操作'})[card.value?.command] || '岗位变更')
const effectiveCommand=computed(()=>card.value?.inverseCommand || card.value?.command)
const canApprove=computed(()=>capabilities.value?.applyEnabled===true && hasAdminPermission(capabilities.value,`admin.job.${effectiveCommand.value==='UNPUBLISH'?'unpublish':'publish'}.approve`))
const canRevert=computed(()=>hasAdminPermission(capabilities.value,`admin.job.${effectiveCommand.value==='UNPUBLISH'?'publish':'unpublish'}.propose`))
const completeItems=computed(()=>items.value.length>0 && items.value.length===Number(card.value?.itemCount ?? items.value.length))
const revertConflict=computed(()=>{
  const preview=revertPreview.value
  if (!preview) return ''
  if (preview.canRevert===false || preview.conflicts?.length || listItems(preview).some(item=>item.canRevert===false || item.conflict || item.stale)) return '当前版本或领域条件发生变化，本单不支持直接回退；请重新选择最新岗位创建提案。'
  if (!listItems(preview).length) return '没有可回退的岗位。'
  return ''
})
function jobStatus(status) { return status==null?'新建':JOB_STATUS_LABELS[status] || status }
function requestKey(action) { const key=`${props.changeSetId}:${card.value?.planHash}:${action}`; if(!keys.has(key)) keys.set(key,crypto.randomUUID()); return keys.get(key) }
function notify(result) {
  card.value={...card.value,...result}; reviewedAll.value=false
  emit('changed',result)
  window.dispatchEvent(new CustomEvent('admin-change-set-changed',{detail:{id:String(props.changeSetId),status:result.status}}))
}
async function load() {
  const current=++generation; loading.value=true; error.value=''
  try {
    if (!props.capabilities) ownCapabilities.value=await apiJson(`${ADMIN_AI_ROOT}/capabilities`)
    const value=await apiJson(`${ADMIN_CHANGE_ROOT}/${decimalId(props.changeSetId)}`)
    const rows=value.items || listItems(await apiJson(`${ADMIN_CHANGE_ROOT}/${props.changeSetId}/items?page=1&size=100`))
    if(current!==generation)return
    card.value=value; items.value=rows; reviewedAll.value=false
  } catch(e) {
    if(current!==generation)return
    if([401,403,404].includes(e.status)||[401,403,404].includes(e.code)){card.value=null;items.value=[]}
    error.value=e.message
  } finally {if(current===generation)loading.value=false}
}
async function decide(decision) {
  if(busy.value || !canApprove.value || (decision==='APPROVE' && (!reviewedAll.value || !completeItems.value)))return
  const token=getToken()
  busy.value=true;error.value=''
  try {
    const result=await apiJson(`${ADMIN_CHANGE_ROOT}/${props.changeSetId}/approvals`,{method:'POST',body:JSON.stringify({planHash:card.value.planHash,decision,comment:comment.value.trim(),idempotencyKey:requestKey(decision)})})
    if(token!==getToken())return
    notify(result)
  } catch(e) {
    if(token!==getToken())return
    await load()
    if(card.value?.status==='APPLIED')notify(card.value)
    else error.value=`${e.message}；请先核对当前状态，重复确认会使用同一请求编号。`
  } finally {busy.value=false}
}
async function cancel() {
  if(busy.value)return
  busy.value=true;error.value=''
  try {notify(await apiJson(`${ADMIN_CHANGE_ROOT}/${props.changeSetId}/cancel`,{method:'POST',body:JSON.stringify({expectedPlanHash:card.value.planHash,reason:'管理员取消待审提案',idempotencyKey:requestKey('CANCEL')})}))}
  catch(e){await load();error.value=e.message}finally{busy.value=false}
}
async function previewRevert() {
  busy.value=true;error.value=''
  try {revertPreview.value=await apiJson(`${ADMIN_CHANGE_ROOT}/${props.changeSetId}/revert-preview`)}catch(e){error.value=e.message}finally{busy.value=false}
}
async function proposeRevert() {
  if(busy.value || revertConflict.value)return
  busy.value=true;error.value=''
  try {
    const rows=listItems(revertPreview.value).map(item=>({jobId:decimalId(item.jobId),expectedVersion:decimalId(item.currentVersion,'当前岗位版本',true)}))
    const result=await apiJson(`${ADMIN_CHANGE_ROOT}/${props.changeSetId}/revert-proposals`,{method:'POST',body:JSON.stringify({items:rows,reason:`回退操作单 ${props.changeSetId}`,idempotencyKey:requestKey('REVERT')})})
    revertPreview.value=null;emit('proposed',result)
  }catch(e){error.value=e.message}finally{busy.value=false}
}
async function showEvents(){try{events.value=listItems(await apiJson(`${ADMIN_CHANGE_ROOT}/${props.changeSetId}/events?page=1&size=100`))}catch(e){error.value=e.message}}
function changed(event){if(String(event.detail?.id)===String(props.changeSetId) && event.detail?.status!==card.value?.status)load()}
function authChanged(){if(accountToken===getToken())return;accountToken=getToken();generation+=1;card.value=null;items.value=[];ownCapabilities.value=null;revertPreview.value=null;events.value=[];reviewedAll.value=false;keys.clear();if(accountToken)load()}
onMounted(()=>{window.addEventListener('admin-change-set-changed',changed);window.addEventListener('fusion-auth-change',authChanged);window.addEventListener('storage',authChanged)})
onBeforeUnmount(()=>{generation+=1;window.removeEventListener('admin-change-set-changed',changed);window.removeEventListener('fusion-auth-change',authChanged);window.removeEventListener('storage',authChanged)})
watch(()=>props.changeSetId,()=>{card.value=null;items.value=[];revertPreview.value=null;events.value=[];keys.clear();load()},{immediate:true})
</script>

<style scoped>
.admin-change-card{padding:1.1rem;border:1px solid var(--border);border-radius:16px;background:#fff;min-width:0}.admin-change-card header{display:flex;justify-content:space-between;gap:1rem;align-items:flex-start}.admin-change-card h3{margin:.3rem 0;font-size:1rem}.admin-change-card p,.admin-change-card small{font-size:.78rem;line-height:1.7;color:var(--ink-3)}.change-meta{display:flex;gap:2rem;font-size:.75rem}.change-meta div{display:flex;gap:.5rem}.change-meta dd{margin:0}.change-note{padding:.65rem;background:var(--bg-soft);border-radius:8px}.change-table-wrap{max-height:360px;overflow:auto;margin:.8rem 0}.change-table-wrap table{font-size:.75rem}.change-table-wrap td{vertical-align:top}.change-table-wrap strong,.change-table-wrap small{display:block}.snapshot-text{white-space:pre-wrap;max-width:520px}.review-check{display:flex;align-items:center;gap:.5rem;font-size:.8rem;margin:1rem 0}.change-actions{display:flex;gap:.5rem;flex-wrap:wrap;margin:.8rem 0}.change-error{color:var(--red)!important}.plan-hash{font-size:.73rem;margin:.7rem 0}.plan-hash code{display:block;overflow-wrap:anywhere;margin:.5rem 0}.revert-preview{padding:.75rem;background:var(--bg-soft);border-radius:8px}.event-list{font-size:.73rem;padding-left:1.3rem}.event-list li{margin:.4rem 0}textarea{width:100%}
</style>
