<template>
  <div class="space-tools">
    <section class="card card-p">
      <h2><i class="ti ti-brain" /> 助手记忆</h2><p class="hint">这些偏好属于你的个人空间，清空对话不会删除它们。</p>
      <div v-for="(definition,key) in memoryFields" :key="key" class="memory-row">
        <label :for="`memory-${key}`">{{ definition.label }}</label><input :id="`memory-${key}`" v-model="memoryDraft[key]" class="form-control" :placeholder="definition.list ? '多项用逗号分隔' : '尚未设置'" maxlength="1000" />
        <button class="btn btn-secondary btn-sm" :disabled="busy" @click="saveMemory(key)">保存</button><button v-if="memory.entries?.[key]" class="btn btn-ghost btn-sm" :disabled="busy" @click="deleteMemory(key)">删除</button>
      </div>
      <button class="btn btn-ghost btn-sm" :disabled="busy" @click="clearMemoryOpen=!clearMemoryOpen">清空全部记忆</button>
      <div v-if="clearMemoryOpen" class="confirm-line">清空后助手将不再使用这些偏好。<button class="btn btn-secondary btn-sm" @click="clearMemory">确认清空</button></div>
    </section>
    <section class="card card-p">
      <h2><i class="ti ti-history" /> 修改历史</h2>
      <p v-if="!actions.length" class="hint">暂无修改记录</p>
      <article v-for="action in actions" :key="action.id" class="history-row">
        <div><strong>{{ action.reason || '个人空间更新' }}</strong><small>{{ action.createdAt?.replace('T',' ') }} · {{ statuses[action.status] || action.status }}</small></div>
        <div class="history-actions"><button class="btn btn-secondary btn-sm" @click="selectedAction=String(action.id)">查看详情</button><button v-if="action.status==='APPLIED'" class="btn btn-secondary btn-sm" :disabled="busy" @click="revert(action)">回退此修改</button></div>
        <ActionConfirmationCard v-if="selectedAction===String(action.id)" :action-id="action.id" @changed="load" />
      </article>
      <button v-if="hasMore" class="btn btn-secondary btn-sm" @click="loadMore">更多历史</button>
      <ActionConfirmationCard v-if="revertId" :action-id="revertId" @changed="load" />
      <div v-if="conflictAction" class="conflict-panel">
        <strong>资源已变化，请选择要回退的字段</strong><p class="hint">只回退明确勾选的内容。将生成新的待确认提案。</p>
        <div v-for="item in conflictAction.items" :key="item.id">
          <label v-for="field in item.changedFields" :key="field"><input v-model="conflictFields" type="checkbox" :value="`${item.id}:${field}`" /> {{ item.resourceType }} · {{ field }}</label>
          <label v-if="['RESUME_FILE','QUESTIONNAIRE_ANSWER'].includes(item.resourceType)"><input v-model="forceItems" type="checkbox" :value="String(item.id)" /> 同时回退此资源的存在/提交状态</label>
        </div>
        <button class="btn btn-primary btn-sm" :disabled="busy || (!conflictFields.length && !forceItems.length)" @click="resolveConflict">生成回退提案</button>
        <button class="btn btn-ghost btn-sm" @click="conflictAction=null">取消</button>
      </div>
    </section>
    <section class="card card-p"><h2><i class="ti ti-recycle" /> 文件回收站</h2><p v-if="!deleted.length" class="hint">回收站为空</p><div v-for="file in deleted" :key="file.id" class="deleted-file"><span>{{ file.originalName }}</span><button class="btn btn-secondary btn-sm" :disabled="busy" @click="restore(file.id)">恢复</button></div></section>
    <section class="card card-p"><h2>对话管理</h2><p class="hint">重置对话将清除消息，保留个人资料、记忆和已应用的修改历史。</p><button class="btn btn-secondary btn-sm" @click="resetOpen=!resetOpen">重置助手对话</button><div v-if="resetOpen" class="confirm-line"><button class="btn btn-primary btn-sm" :disabled="busy" @click="resetAssistant">确认重置</button></div></section>
    <p v-if="error" class="error" role="alert">{{ error }} <button @click="load">刷新</button></p>
  </div>
</template>
<script setup>
import { onMounted, ref } from 'vue'
import { apiJson } from '@/lib/api'
import { parsePreferenceList } from '@/lib/profilePreferences.mjs'
import { useAssistant } from '@/composables/useAssistant'
import ActionConfirmationCard from './ActionConfirmationCard.vue'
const memory=ref({version:'0',entries:{}}),memoryDraft=ref({}),actions=ref([]),deleted=ref([]),error=ref(''),busy=ref(false)
const hasMore=ref(false),nextId=ref(null),selectedAction=ref(''),revertId=ref(''),conflictAction=ref(null),conflictFields=ref([]),forceItems=ref([]),clearMemoryOpen=ref(false),resetOpen=ref(false)
const statuses={PENDING:'待确认',APPLIED:'已应用',REJECTED:'已拒绝',SUPERSEDED:'已失效',CONFLICT:'存在冲突',FAILED:'失败'}
const memoryFields={responseStyle:{label:'回复风格'},currentGoal:{label:'当前目标'},targetCities:{label:'目标城市',list:true},targetIndustries:{label:'目标行业',list:true},preferredWorkModes:{label:'工作方式',list:true},temporaryConstraints:{label:'临时要求',list:true}}
async function load(){error.value='';try{const[m,a,d]=await Promise.all([apiJson('/personal-space/memory'),apiJson('/personal-space/actions'),apiJson('/personal-space/documents/deleted')]);memory.value=m;actions.value=a.actions||[];hasMore.value=a.hasMore;nextId.value=a.nextBeforeId;deleted.value=d.files||[];memoryDraft.value=Object.fromEntries(Object.keys(memoryFields).map(k=>[k,Array.isArray(m.entries?.[k]?.value)?m.entries[k].value.join('、'):m.entries?.[k]?.value||'']))}catch(e){error.value=e.message}}
async function mutate(fn){busy.value=true;error.value='';try{await fn();await load();window.dispatchEvent(new Event('personal-space-changed'))}catch(e){error.value=e.message}finally{busy.value=false}}
function saveMemory(key){return mutate(()=>apiJson(`/personal-space/memory/${key}`,{method:'PUT',body:JSON.stringify({expectedVersion:memory.value.version,value:memoryFields[key].list?parsePreferenceList(memoryDraft.value[key]):memoryDraft.value[key]})}))}
function deleteMemory(key){return mutate(()=>apiJson(`/personal-space/memory/${key}?expectedVersion=${memory.value.version}`,{method:'DELETE'}))}
function clearMemory(){return mutate(async()=>{await apiJson(`/personal-space/memory?expectedVersion=${memory.value.version}`,{method:'DELETE'});clearMemoryOpen.value=false})}
function restore(id){return mutate(()=>apiJson(`/personal-space/documents/${id}/restore`,{method:'POST'}))}
async function loadMore(){try{const page=await apiJson(`/personal-space/actions?beforeId=${nextId.value}`);actions.value.push(...page.actions);hasMore.value=page.hasMore;nextId.value=page.nextBeforeId}catch(e){error.value=e.message}}
async function revert(action){busy.value=true;error.value='';conflictAction.value=null;try{const result=await apiJson(`/personal-space/actions/${action.id}/revert`,{method:'POST'});revertId.value=String(result.id);await load()}catch(e){error.value=e.message;if(e.code===409){conflictAction.value=action;conflictFields.value=[];forceItems.value=[]}}finally{busy.value=false}}
async function resolveConflict(){const selections=conflictAction.value.items.map(item=>({resourceType:item.resourceType,resourceKey:item.resourceKey,fields:item.changedFields.filter(f=>conflictFields.value.includes(`${item.id}:${f}`)),forceResourceState:forceItems.value.includes(String(item.id))})).filter(i=>i.fields.length||i.forceResourceState);await mutate(async()=>{const result=await apiJson(`/personal-space/actions/${conflictAction.value.id}/revert/resolve`,{method:'POST',body:JSON.stringify({selections})});revertId.value=String(result.id);conflictAction.value=null})}
function resetAssistant(){return mutate(async()=>{await useAssistant().clear(true);resetOpen.value=false})}
onMounted(load)
</script>
<style scoped>
.space-tools{display:grid;gap:1rem}.card-p{padding:1.25rem}h2{font-size:1.05rem;margin-bottom:.8rem}h2 i{color:var(--red);margin-right:.4rem}.hint,small{font-size:.78rem;color:var(--ink-3);line-height:1.6}.memory-row{display:flex;align-items:center;gap:.5rem;flex-wrap:wrap;margin:.7rem 0}.memory-row>label{width:80px;font-size:.8rem}.memory-row>input{flex:1;min-width:160px}.history-row{padding:.8rem 0;border-bottom:1px solid var(--border)}.history-row strong,.history-row small{display:block}.history-row strong{font-size:.85rem}.history-actions{display:flex;gap:.4rem;margin-top:.45rem}.deleted-file{display:flex;align-items:center;justify-content:space-between;gap:.5rem;margin:.7rem 0;overflow-wrap:anywhere}.deleted-file span{min-width:0;font-size:.85rem}.error{color:var(--red)}.conflict-panel,.confirm-line{padding:.75rem;margin-top:.6rem;background:var(--red-light);border-radius:10px;font-size:.8rem}.conflict-panel label{display:block;margin:.35rem 0}@media(max-width:520px){.memory-row>label{width:100%}.memory-row>input{min-width:0;width:100%;flex-basis:100%}}
</style>
