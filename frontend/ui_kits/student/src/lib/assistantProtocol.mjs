/** Incremental SSE parser. Event payloads are data, never HTML or executable instructions. */
export function createSseParser(consume) {
  let pending = '', event = 'message', data = []
  function line(value) {
    if (value === '') {
      if (data.length) consume(event, JSON.parse(data.join('\n')))
      event = 'message'; data = []; return
    }
    if (value.startsWith(':')) return
    const colon = value.indexOf(':')
    const field = colon < 0 ? value : value.slice(0, colon)
    let text = colon < 0 ? '' : value.slice(colon + 1)
    if (text.startsWith(' ')) text = text.slice(1)
    if (field === 'event') event = text
    if (field === 'data') data.push(text)
  }
  return {
    feed(chunk) {
      pending += chunk
      let end
      while ((end = pending.indexOf('\n')) >= 0) {
        line(pending.slice(0, end).replace(/\r$/, ''))
        pending = pending.slice(end + 1)
      }
    },
    finish() { if (pending) line(pending.replace(/\r$/, '')); line(''); pending = '' },
  }
}

export async function consumeSse(response, consume) {
  const reader = response.body.getReader(), decoder = new TextDecoder()
  const parser = createSseParser(consume)
  try {
    while (true) {
      const { done, value } = await reader.read()
      if (done) break
      parser.feed(decoder.decode(value, { stream: true }))
    }
    parser.feed(decoder.decode()); parser.finish()
  } finally { reader.releaseLock() }
}

export function applyAssistantEvent(message, event, data) {
  if (data.runId && message.runId && data.runId !== message.runId) return
  if (event === 'delta') {
    if (data.snapshot) { message.content = data.text || ''; message.lastSeq = data.seq || 0 }
    else if (!data.seq || data.seq > (message.lastSeq || 0)) {
      message.content += data.text || ''; message.lastSeq = data.seq || 0
    }
    message.status = 'STREAMING'
  }
  if (event === 'job_results') message.presentation = data.presentation || {}
  if (event === 'resume_advice') {
    const report = data.presentation?.resumeAdvice || data.presentation?.report || data.report
    if (report && typeof report === 'object') message.presentation = { ...(message.presentation || {}), resumeAdvice: report }
  }
  if (event === 'action_proposed') {
    const previous = message.presentation || {}
    message.presentation = { ...previous, actionIds: [...new Set([...(previous.actionIds || []), String(data.actionId)])] }
  }
  if (event === 'done') message.status = 'COMPLETED'
  if (event === 'cancelled' || event === 'error') {
    message.status = event === 'cancelled' ? 'CANCELLED' : 'FAILED'
    message.presentation = {}; message.content = ''
    message.errorMessage = data.message || (event === 'cancelled' ? '已停止生成' : '本轮回答未完成')
  }
}
