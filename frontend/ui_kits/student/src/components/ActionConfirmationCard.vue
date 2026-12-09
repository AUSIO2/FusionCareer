<template>
  <section class="action-card" aria-live="polite">
    <p v-if="loading">正在读取操作详情…</p>
    <template v-else-if="card">
      <strong>{{ card.title }}</strong><p>{{ card.reason }}</p>
      <dl v-for="(change, index) in card.changes" :key="index">
        <dt>{{ change.label }}</dt><dd><del>{{ change.beforeDisplay || '未填写' }}</del><span>→</span><ins>{{ change.afterDisplay || '清空' }}</ins></dd>
      </dl>
      <div v-if="card.requiresConfirmation && card.status === 'PENDING'" class="actions">
        <button class="btn btn-primary btn-sm" :disabled="busy" @click="decide('confirm')">确认修改</button>
        <button class="btn btn-secondary btn-sm" :disabled="busy" @click="decide('reject')">拒绝</button>
      </div>
      <small v-else>{{ statusLabels[card.status] || card.status }}</small>
    </template>
    <p v-if="error" class="error" role="alert">{{ error }} <button :disabled="loading" @click="load">刷新详情</button></p>
  </section>
</template>
<script setup>
import { onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { apiJson } from '@/lib/api'
const props = defineProps({ actionId: { type: [String, Number], required: true } })
const emit = defineEmits(['changed'])
const card = ref(null), error = ref(''), loading = ref(false), busy = ref(false)
const statusLabels = { APPLIED:'已应用', REJECTED:'已拒绝', SUPERSEDED:'已失效', CONFLICT:'资源已变化，请到变更历史处理冲突', FAILED:'执行失败' }
let sequence = 0
function applyStatus(status) {
  if (card.value && (status === 'PENDING' || Object.hasOwn(statusLabels, status))) {
    card.value = { ...card.value, status, requiresConfirmation:status === 'PENDING' }
  }
}
async function load() {
  const current = ++sequence; loading.value = true; error.value = ''
  try { const value = await apiJson(`/personal-space/actions/${props.actionId}/confirmation`); if (current === sequence) card.value = value }
  catch (e) { if (current === sequence) error.value = e.message }
  finally { if (current === sequence) loading.value = false }
}
async function decide(choice) {
  if (busy.value) return
  const actionId = String(props.actionId)
  busy.value = true
  try {
    const result = await apiJson(`/personal-space/actions/${actionId}/${choice}`, { method:'POST' })
    // The successful decision is authoritative even if refreshing details fails.
    sequence += 1
    applyStatus(result?.status)
    emit('changed', result)
    window.dispatchEvent(new CustomEvent('personal-space-action-changed', {
      detail:{ actionId, status:result?.status },
    }))
    window.dispatchEvent(new Event('personal-space-changed'))
    await load()
  } catch (e) { await load(); error.value = e.message }
  finally { busy.value = false }
}
function actionChanged(event) {
  const detail = event.detail
  if (String(detail?.actionId) !== String(props.actionId) || detail.status === card.value?.status) return
  sequence += 1
  applyStatus(detail.status)
  load()
}
onMounted(() => window.addEventListener('personal-space-action-changed', actionChanged))
onBeforeUnmount(() => {
  sequence += 1
  window.removeEventListener('personal-space-action-changed', actionChanged)
})
watch(() => props.actionId, load, { immediate:true })
</script>
<style scoped>
.action-card{margin:.65rem 0;padding:.9rem;border:1px solid var(--red-border);border-radius:12px;background:#fffaf8;font-size:.78rem}.action-card>p{margin:.4rem 0;color:var(--ink-2)}dl{margin:.55rem 0;padding-top:.45rem;border-top:1px solid var(--border)}dt{font-weight:600}dd{margin:.25rem 0;display:flex;gap:.5rem;flex-wrap:wrap;white-space:pre-wrap;overflow-wrap:anywhere}del{color:var(--ink-3);text-decoration:none}ins{text-decoration:none;color:var(--red)}.actions{display:flex;gap:.5rem;margin-top:.75rem}.error{color:var(--red)!important}.error button{border:0;background:transparent;color:inherit;text-decoration:underline}
</style>
