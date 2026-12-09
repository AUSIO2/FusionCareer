import { reactive } from 'vue'
import { apiJson, apiStream, getToken } from '@/lib/api'
import { consumeSse } from '@/lib/assistantProtocol.mjs'
import { ADMIN_AI_ROOT, ADMIN_SKILLS, applyAdminAssistantEvent } from '@/lib/adminAi.mjs'

// Each management workspace owns its state; student history is never imported.
export function useAdminAssistant() {
  const state = reactive({ capabilities:null, session:null, messages:[], loading:false, busy:false,
    error:'', tools:{}, hasMore:false, nextBeforeId:null })
  let generation = 0, controller = null, accountToken = getToken(), timer = null, recoveryBusy = false
  function reset() {
    generation += 1; controller?.abort(); controller = null; clearInterval(timer); timer = null
    accountToken = getToken()
    Object.assign(state,{capabilities:null,session:null,messages:[],loading:false,busy:false,error:'',tools:{},hasMore:false,nextBeforeId:null})
  }
  async function refresh() {
    const current = generation
    const [session,page] = await Promise.all([apiJson(`${ADMIN_AI_ROOT}/session`),apiJson(`${ADMIN_AI_ROOT}/messages?size=20`)])
    if (current !== generation) return
    state.session = session; state.messages = [...(page.messages || [])].reverse()
    state.hasMore = page.hasMore === true; state.nextBeforeId = page.nextBeforeId
    state.busy = !!session.activeRun
    if (!state.busy) { clearInterval(timer); timer = null }
    else if (!controller && !timer) timer = setInterval(async () => {
      if (recoveryBusy) return
      recoveryBusy = true
      try { await refresh() } catch (error) { state.error = error.message }
      finally { recoveryBusy = false }
    },2000)
  }
  async function initialize() {
    if (accountToken !== getToken()) reset()
    if (!getToken() || state.loading) return
    let current = generation; state.loading = true; state.error = ''
    try {
      const capabilities = await apiJson(`${ADMIN_AI_ROOT}/capabilities`)
      if (current !== generation) return
      if (state.capabilities && state.capabilities.grantVersion !== capabilities.grantVersion) {
        reset(); current = generation; state.loading = true
      }
      state.capabilities = capabilities
      await refresh()
    } catch (error) { if (current === generation) state.error = error.message }
    finally { if (current === generation) state.loading = false }
  }
  async function send(content, skillId) {
    if (!content.trim() || state.busy) return
    if (accountToken !== getToken()) { reset(); await initialize(); return }
    const current = generation, requestId = crypto.randomUUID()
    const request = {clientRequestId:requestId,content:content.trim(),skillId:ADMIN_SKILLS.find(skill=>skill.id===skillId)?.wireId || skillId}
    const user = {id:`local-${requestId}`,role:'USER',content:request.content,status:'COMPLETED'}
    const assistant = reactive({id:`reply-${requestId}`,role:'ASSISTANT',content:'',status:'PENDING',references:[]})
    state.messages.push(user,assistant); state.busy = true; state.error = ''; state.tools = {}
    const abort = new AbortController(); controller = abort
    try {
      const response = await apiStream(`${ADMIN_AI_ROOT}/messages/stream`,request,abort.signal)
      await consumeSse(response,(event,data) => {
        if (current !== generation || abort.signal.aborted) return
        if (event === 'start') {
          user.id = String(data.userMessageId || user.id); assistant.id = String(data.assistantMessageId || assistant.id)
          assistant.runId = data.runId
        }
        if (event === 'tool_status') state.tools[data.callId] = {name:data.name,status:data.status}
        applyAdminAssistantEvent(assistant,event,data)
      })
    } catch (error) {
      if (current === generation && !abort.signal.aborted) state.error = `${error.message}；正在核对服务端状态`
    } finally {
      if (current === generation) {
        controller = null
        try { await refresh() } catch (error) { state.busy = false; state.error ||= error.message }
      }
    }
  }
  async function cancel() {
    await apiJson(`${ADMIN_AI_ROOT}/run/cancel`,{method:'POST'})
    controller?.abort(); controller = null; await refresh()
  }
  async function older() {
    if (!state.hasMore || state.busy) return
    const current = generation
    const page = await apiJson(`${ADMIN_AI_ROOT}/messages?size=20&beforeId=${encodeURIComponent(state.nextBeforeId)}`)
    if (current !== generation) return
    const known = new Set(state.messages.map(m=>String(m.id)))
    state.messages.unshift(...(page.messages || []).reverse().filter(m=>!known.has(String(m.id))))
    state.hasMore = page.hasMore === true; state.nextBeforeId = page.nextBeforeId
  }
  function authChanged() { if (accountToken !== getToken()) reset() }
  window.addEventListener('fusion-auth-change',authChanged); window.addEventListener('storage',authChanged)
  function dispose() {
    reset(); window.removeEventListener('fusion-auth-change',authChanged); window.removeEventListener('storage',authChanged)
  }
  return {state,initialize,send,cancel,refresh,older,dispose}
}
