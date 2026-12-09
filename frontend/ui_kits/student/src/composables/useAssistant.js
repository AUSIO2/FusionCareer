import { reactive } from 'vue'
import { apiJson, apiStream, getToken } from '@/lib/api'
import { applyAssistantEvent, consumeSse } from '@/lib/assistantProtocol.mjs'

const ROOT = '/personal-space/assistant'
const state = reactive({ messages: [], session: null, capabilities: null, busy: false,
  loading: false, error: '', tools: {}, hasMore: false, nextId: null })
let generation = 0, controller, accountToken = '', recoveryTimer, recoveryBusy = false

function resetLocal() {
  generation += 1
  controller?.abort(); controller = null
  clearInterval(recoveryTimer); recoveryTimer = null
  Object.assign(state, { messages: [], session: null, capabilities: null, busy: false,
    loading: false, error: '', tools: {}, hasMore: false, nextId: null })
  accountToken = getToken()
}

async function refresh() {
  const current = generation
  const [session, page] = await Promise.all([
    apiJson(`${ROOT}/session`), apiJson(`${ROOT}/messages?size=20`),
  ])
  if (current !== generation) return
  state.session = session
  state.messages = [...(page.messages || [])].reverse()
  state.hasMore = page.hasMore; state.nextId = page.nextBeforeId
  state.busy = !!session.activeRun
  if (state.busy && !controller && !recoveryTimer) {
    recoveryTimer = setInterval(async () => {
      if (recoveryBusy) return
      recoveryBusy = true
      try { await refresh() } catch (error) { state.error = error.message }
      finally { recoveryBusy = false }
    }, 2000)
  }
  if (!state.busy) { clearInterval(recoveryTimer); recoveryTimer = null }
}

async function initialize() {
  if (accountToken !== getToken()) resetLocal()
  if (!getToken() || state.loading) return
  const current = generation
  state.loading = true; state.error = ''
  try {
    const capabilities = await apiJson(`${ROOT}/capabilities`)
    if (current !== generation) return
    state.capabilities = capabilities
    await refresh()
  } catch (error) { if (current === generation) state.error = error.message }
  finally { if (current === generation) state.loading = false }
}

async function older() {
  if (!state.hasMore || state.busy) return
  const current = generation
  const page = await apiJson(`${ROOT}/messages?size=20&beforeId=${encodeURIComponent(state.nextId)}`)
  if (current !== generation) return
  const known = new Set(state.messages.map(m => String(m.id)))
  state.messages.unshift(...(page.messages || []).reverse().filter(m => !known.has(String(m.id))))
  state.hasMore = page.hasMore; state.nextId = page.nextBeforeId
}

async function send(content, { fileIds = [], interaction = null, jobId = null } = {}) {
  if (state.busy || !content.trim()) return false
  if (accountToken !== getToken()) { resetLocal(); await initialize() }
  const current = generation, requestId = crypto.randomUUID()
  const request = { clientRequestId: requestId, content: content.trim(), fileIds, interaction, jobId }
  const user = { id: `local-${requestId}`, role: 'USER', status: 'COMPLETED', content: request.content, fileIds }
  const assistant = reactive({ id: `reply-${requestId}`, role: 'ASSISTANT', status: 'PENDING', content: '', presentation: {} })
  state.messages.push(user, assistant)
  state.busy = true; state.error = ''; state.tools = {}
  const abort = new AbortController(); controller = abort
  let terminal = false
  try {
    const response = await apiStream(`${ROOT}/messages/stream`, request, abort.signal)
    await consumeSse(response, (event, data) => {
      if (current !== generation) return
      if (event === 'start') {
        user.id = String(data.userMessageId); assistant.id = String(data.assistantMessageId)
        assistant.runId = data.runId
      }
      if (event === 'tool_status') state.tools[data.callId] = { name: data.name, status: data.status }
      applyAssistantEvent(assistant, event, data)
      if (['done', 'error', 'cancelled'].includes(event)) terminal = true
      if (event === 'error') state.error = data.message
    })
    if (!terminal && !abort.signal.aborted) state.error = '连接中断，正在读取服务端运行状态'
  } catch (error) {
    if (current === generation && !abort.signal.aborted) state.error = error.message
  } finally {
    if (current === generation) {
      controller = null
      try { await refresh() } catch (error) { state.busy = false; state.error ||= error.message }
    }
  }
  return true
}

async function cancel() {
  await apiJson(`${ROOT}/run/cancel`, { method: 'POST' })
  controller?.abort(); controller = null
  await refresh()
}

async function clear(reset = false) {
  const path = reset ? '/session' : '/session/clear'
  await apiJson(`${ROOT}${path}`, { method: reset ? 'DELETE' : 'POST' })
  resetLocal(); await initialize()
}

if (typeof window !== 'undefined') {
  window.addEventListener('fusion-auth-change', () => { if (accountToken !== getToken()) resetLocal() })
  window.addEventListener('storage', () => { if (accountToken !== getToken()) resetLocal() })
}

export function useAssistant() { return { state, initialize, send, cancel, clear, older, refresh } }
