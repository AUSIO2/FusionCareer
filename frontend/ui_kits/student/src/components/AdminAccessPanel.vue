<template>
  <details class="admin-access card" :open="expanded" @toggle="expanded=$event.target.open">
    <summary><i class="ti ti-key" /> 管理能力授权（超级管理员）</summary>
    <p>可为当前账号或其他管理员配置权限。此入口独立校验 SUPERADMIN，当前账号尚未拥有管理 AI grant 时也可使用。</p>
    <form class="access-target" @submit.prevent="load"><label>目标用户 ID<input class="form-control" v-model="targetId" inputmode="numeric" aria-label="授权目标用户 ID" /></label><button class="btn btn-secondary btn-sm" :disabled="busy || !targetId">读取当前授权</button></form>
    <template v-if="loaded && loadedTarget===targetId">
      <p class="grant-version">当前授权版本 v{{ form.version }} · {{ form.enabled?'启用':'停用' }}</p>
      <label class="access-enabled"><input type="checkbox" v-model="form.enabled" :disabled="busy" />启用管理能力</label>
      <fieldset :disabled="busy"><legend>具体能力</legend><label v-for="permission in ADMIN_PERMISSION_OPTIONS" :key="permission.id"><input type="checkbox" v-model="form.permissions" :value="permission.id" />{{ permission.label }}</label></fieldset>
      <fieldset :disabled="busy"><legend>岗位范围</legend><label><input type="checkbox" v-model="form.global" />全域（全部来源与岗位类别）</label><div v-if="!form.global" class="bounded-scope"><div><strong>来源</strong><label v-for="source in sources" :key="source.id"><input type="checkbox" v-model="form.sourceTypes" :value="source.id" />{{ source.label }}</label></div><div><strong>类别</strong><label v-for="category in JOB_CATEGORIES" :key="category.value"><input type="checkbox" v-model="form.jobCategories" :value="category.value" />{{ category.label }}</label></div></div></fieldset>
      <label class="access-date">到期时间（上海时区，可留空）<input type="datetime-local" v-model="form.validUntil" class="form-control" :disabled="busy" /></label>
      <label class="access-reason">调整原因<textarea class="form-control" v-model="reason" rows="2" maxlength="1000" placeholder="说明本次授予、调整或停用原因" :disabled="busy" /></label>
      <button class="btn btn-primary btn-sm" :disabled="busy || !reason.trim()" @click="save">{{ busy?'正在处理…':'保存授权配置' }}</button>
      <small>保存采用当前授权版本校验；授权变化会使该用户的旧管理会话和结果失效。</small>
    </template>
    <p v-if="message" role="status" class="access-message">{{ message }}</p>
    <p v-if="error" role="alert" class="access-error">{{ error }}</p>
  </details>
</template>
<script setup>
import { onBeforeUnmount, reactive, ref, watch } from 'vue'
import { apiJson, getToken } from '@/lib/api'
import { ADMIN_PERMISSION_OPTIONS, buildGrantPayload, decimalId } from '@/lib/adminAi.mjs'
import { JOB_CATEGORIES } from '@/lib/jobBrowse.mjs'
const props=defineProps({currentUserId:{type:[String,Number],required:true},bootstrap:{type:Boolean,default:false}})
const emit=defineEmits(['changed'])
const expanded=ref(props.bootstrap)
const targetId=ref(String(props.currentUserId)),loadedTarget=ref(''),loaded=ref(false),busy=ref(false),reason=ref(''),error=ref(''),message=ref('')
const sources=[{id:'PLATFORM',label:'平台发布'},{id:'CRAWL',label:'采集岗位'}]
const form=reactive({version:'0',permissions:[],global:false,sourceTypes:[],jobCategories:[],enabled:false,validUntil:''})
const sourceNames={'1':'PLATFORM','2':'CRAWL'},categoryNames={'1':'ACADEMIC','2':'GOVERNMENT','3':'MEDIA','4':'ENTERPRISE','9':'OTHER'}
let generation=0
function localTime(value){if(!value)return '';const date=new Date(value);if(!Number.isFinite(date.getTime()))return '';return new Intl.DateTimeFormat('sv-SE',{timeZone:'Asia/Shanghai',year:'numeric',month:'2-digit',day:'2-digit',hour:'2-digit',minute:'2-digit',hourCycle:'h23'}).format(date).replace(' ','T')}
function apply(value){const local=localTime(value.validUntil);Object.assign(form,{version:String(value.version || '0'),permissions:value.permissions || [],global:value.scope?.global===true || value.scope?.type==='GLOBAL',sourceTypes:(value.scope?.sourceTypes || []).map(item=>sourceNames[String(item)] || String(item)),jobCategories:(value.scope?.jobCategories || []).map(item=>categoryNames[String(item)] || String(item)),enabled:value.enabled===true,validUntil:local,originalLocalTime:local,originalValidUntil:value.validUntil || null});loaded.value=true}
async function load(){
  if(busy.value)return
  const current=++generation,token=getToken();busy.value=true;error.value='';message.value='';loaded.value=false
  try{const id=decimalId(targetId.value,'用户编号');const value=await apiJson(`/admin/access/users/${id}/grant`);if(current!==generation||token!==getToken())return;loadedTarget.value=id;targetId.value=id;apply(value);reason.value=''}catch(e){if(current===generation)error.value=e.message}finally{if(current===generation)busy.value=false}
}
async function save(){
  if(busy.value||loadedTarget.value!==targetId.value)return
  const current=++generation,token=getToken();busy.value=true;error.value='';message.value=''
  try{const id=decimalId(targetId.value,'用户编号'),body=buildGrantPayload(form,reason.value);const value=await apiJson(`/admin/access/users/${id}/grant`,{method:'PUT',body:JSON.stringify(body)});if(current!==generation||token!==getToken())return;apply(value);reason.value='';message.value=`授权已保存，当前版本 v${form.version}`;emit('changed',{userId:id,grantVersion:form.version})}
  catch(e){if(current!==generation)return;error.value=[e.status,e.code].includes(409)?'授权已被其他操作更新；你的选择已保留，请重新读取当前授权后再调整。':e.message}
  finally{if(current===generation)busy.value=false}
}
watch(targetId,()=>{if(targetId.value!==loadedTarget.value){generation+=1;loaded.value=false;busy.value=false;error.value='';message.value=''}})
watch(()=>props.bootstrap,value=>{if(value)expanded.value=true})
onBeforeUnmount(()=>{generation+=1})
</script>
<style scoped>
.admin-access{padding:1rem;margin:1rem 0 1.5rem}.admin-access>summary{font-size:.9rem;font-weight:600;cursor:pointer}.admin-access p,.admin-access small{font-size:.76rem;line-height:1.7;color:var(--ink-3)}.access-target{display:flex;gap:.7rem;align-items:flex-end;flex-wrap:wrap;margin:1rem 0}.access-target label{display:grid;gap:.35rem;font-size:.76rem;min-width:220px}.admin-access fieldset{border:1px solid var(--border);border-radius:9px;padding:.8rem;margin:.8rem 0;display:flex;gap:.7rem;flex-wrap:wrap}.admin-access legend{font-size:.78rem}.admin-access fieldset label,.access-enabled{display:flex;align-items:center;gap:.35rem;font-size:.75rem}.bounded-scope{display:grid;width:100%;gap:.8rem}.bounded-scope>div{display:flex;gap:.7rem;flex-wrap:wrap;font-size:.75rem}.access-date,.access-reason{display:grid;gap:.4rem;font-size:.76rem;margin:.8rem 0;max-width:680px}.admin-access>small{display:block;margin-top:.7rem}.access-error{color:var(--red)!important}.access-message{color:var(--green,#23764b)!important}.grant-version{font-weight:600}
</style>
