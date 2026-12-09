<template>
  <section class="admin-feedback">
    <div class="page-hd">
      <div><h1><i class="ti ti-message-report" />用户反馈</h1><p>处理客户端和管理端提交的问题，也可以反馈管理后台问题。</p></div>
    </div>

    <div v-if="!capabilities.readEnabled" class="card admin-feedback-state">反馈功能暂未开放</div>
    <template v-else>
      <div class="admin-feedback-tabs" role="tablist">
        <button v-for="item in tabs" :key="item.value" :class="['btn', tab===item.value?'btn-primary':'btn-secondary']"
          role="tab" :aria-selected="tab===item.value" @click="setTab(item.value)">{{ item.label }}</button>
      </div>

      <FeedbackComposer v-if="tab==='submit'" :capabilities="capabilities" source-portal="ADMIN_PORTAL"
        source-module="管理后台" @submitted="handleSubmitted" />

      <div v-else class="admin-feedback-grid">
        <div class="card admin-feedback-list">
          <form v-if="tab==='manage'" class="admin-feedback-filters" @submit.prevent="search">
            <input v-model.trim="filters.keyword" class="form-control" maxlength="100" placeholder="搜索标题或正文" />
            <select v-model="filters.status" class="form-control"><option value="">全部状态</option><option v-for="item in FEEDBACK_STATUSES" :key="item.value" :value="item.value">{{ item.label }}</option></select>
            <select v-model="filters.category" class="form-control"><option value="">全部类型</option><option v-for="item in FEEDBACK_CATEGORIES" :key="item.value" :value="item.value">{{ item.label }}</option></select>
            <select v-model="filters.sourcePortal" class="form-control"><option value="">全部来源</option><option value="USER_PORTAL">客户端</option><option value="ADMIN_PORTAL">管理端</option></select>
            <button class="btn btn-secondary btn-sm">筛选</button>
          </form>
          <div v-else class="admin-feedback-mine-head">我从管理端提交的反馈</div>

          <div v-if="loading" class="admin-feedback-state">反馈加载中…</div>
          <div v-else-if="error" class="admin-feedback-state" role="alert">{{ error }}<button class="btn btn-secondary btn-sm" @click="loadList">重试</button></div>
          <div v-else-if="!page.list.length" class="admin-feedback-state">暂无反馈</div>
          <button v-for="item in page.list" v-else :key="item.id" :class="['admin-feedback-row',selectedId===item.id&&'active']" @click="openDetail(item.id)">
            <span class="admin-feedback-row-head"><strong>{{ item.title }}</strong><span :class="['feedback-status',`s-${item.status.toLowerCase()}`]">{{ statusLabel(item.status) }}</span></span>
            <span class="admin-feedback-row-meta">
              {{ item.sourcePortal==='ADMIN_PORTAL'?'管理端':'客户端' }} · {{ item.submitterName || '未知用户' }} · {{ formatTime(item.updatedAt) }}
              <b v-if="item.unreadCount">{{ item.unreadCount }} 条新进展</b>
            </span>
          </button>
          <div v-if="page.totalPages>1" class="pagination admin-feedback-pages">
            <button class="page-btn" :disabled="page.page<=1" @click="changePage(page.page-1)"><i class="ti ti-chevron-left" /></button>
            <span>{{ page.page }} / {{ page.totalPages }}</span>
            <button class="page-btn" :disabled="page.page>=page.totalPages" @click="changePage(page.page+1)"><i class="ti ti-chevron-right" /></button>
          </div>
        </div>

        <div class="card admin-feedback-detail">
          <div v-if="detailLoading" class="admin-feedback-state">详情加载中…</div>
          <div v-else-if="detailError" class="admin-feedback-state" role="alert">{{ detailError }}</div>
          <div v-else-if="!detail" class="admin-feedback-state">选择一条反馈查看详情</div>
          <template v-else>
            <header class="admin-feedback-detail-head">
              <div><span>#{{ detail.summary.id }}</span><h2>{{ detail.summary.title }}</h2><p>{{ detail.summary.submitterName }} · {{ categoryLabel(detail.summary.category) }} · {{ formatTime(detail.summary.createdAt) }}</p></div>
              <span :class="['feedback-status',`s-${detail.summary.status.toLowerCase()}`]">{{ statusLabel(detail.summary.status) }}</span>
            </header>
            <dl class="admin-feedback-facts">
              <div><dt>来源</dt><dd>{{ detail.summary.sourcePortal==='ADMIN_PORTAL'?'管理端':'客户端' }}{{ detail.summary.sourceModule?` · ${detail.summary.sourceModule}`:'' }}</dd></div>
              <div><dt>处理人</dt><dd>{{ detail.summary.assigneeName || '尚未领取' }}</dd></div>
              <div v-if="detail.contact"><dt>联系方式</dt><dd>{{ detail.contact }}</dd></div>
            </dl>
            <div class="admin-feedback-original">{{ detail.content }}</div>
            <div v-if="detail.attachments?.length" class="admin-feedback-files">
              <button v-for="file in detail.attachments" :key="file.id" class="btn btn-secondary btn-sm" @click="openAttachment(file)"><i class="ti ti-photo" />{{ file.originalName }}</button>
            </div>

            <div v-if="tab==='manage'" class="admin-feedback-controls">
              <button class="btn btn-secondary btn-sm" :disabled="busy || !!detail.summary.assigneeUserId" @click="claim">{{ detail.summary.assigneeUserId?'已领取':'领取处理' }}</button>
              <select v-model="editStatus" class="form-control" aria-label="反馈状态"><option v-for="item in FEEDBACK_STATUSES.filter(i=>i.value!=='WITHDRAWN')" :key="item.value" :value="item.value">{{ item.label }}</option></select>
              <select v-model="editPriority" class="form-control" aria-label="反馈优先级"><option v-for="item in FEEDBACK_PRIORITIES" :key="item.value" :value="item.value">{{ item.label }}</option></select>
              <button class="btn btn-primary btn-sm" :disabled="busy" @click="saveStatus">保存状态</button>
            </div>

            <div class="admin-feedback-thread">
              <article v-for="message in detail.messages" :key="message.id" :class="['admin-feedback-message',message.internal&&'internal']">
                <header><strong>{{ message.internal?'内部备注':message.authorType==='ADMIN'?'管理员回复':'用户补充' }}</strong><time>{{ formatTime(message.createdAt) }}</time></header>
                <p>{{ message.content }}</p>
              </article>
            </div>

            <form v-if="tab==='manage' || ['PENDING','PROCESSING','WAITING_USER'].includes(detail.summary.status)" class="admin-feedback-reply" @submit.prevent="sendMessage(false)">
              <textarea v-model.trim="reply" class="form-control" maxlength="4000" :placeholder="tab==='manage'?'回复提交者…':'补充反馈信息…'" />
              <button class="btn btn-primary btn-sm" :disabled="busy || !reply">发送回复</button>
            </form>
            <form v-if="tab==='manage'" class="admin-feedback-reply internal" @submit.prevent="sendMessage(true)">
              <textarea v-model.trim="note" class="form-control" maxlength="1000" placeholder="添加仅管理员可见的内部备注…" />
              <button class="btn btn-secondary btn-sm" :disabled="busy || !note">添加内部备注</button>
            </form>
            <div v-if="tab==='mine'" class="admin-feedback-own-actions">
              <button v-if="detail.summary.status==='RESOLVED'" class="btn btn-primary btn-sm" @click="transitionOwn('close')">确认已解决</button>
              <button v-if="['RESOLVED','CLOSED'].includes(detail.summary.status)" class="btn btn-secondary btn-sm" @click="transitionOwn('reopen')">仍有问题</button>
              <button v-if="['PENDING','PROCESSING','WAITING_USER'].includes(detail.summary.status)" class="btn btn-ghost btn-sm" @click="transitionOwn('withdraw')">撤回反馈</button>
            </div>
          </template>
        </div>
      </div>
    </template>
  </section>
</template>

<script setup>
import { onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue'
import FeedbackComposer from '@/components/FeedbackComposer.vue'
import { apiDownloadBlob, apiJson } from '@/lib/api'
import { useToast } from '@/composables/useToast'
import {
  FEEDBACK_CATEGORIES, FEEDBACK_PRIORITIES, FEEDBACK_STATUSES,
  buildFeedbackQuery, feedbackLabel, normalizeFeedbackPage,
} from '@/lib/feedback.mjs'

const props = defineProps({ capabilities:{ type:Object, required:true } })
const emit = defineEmits(['unread'])
const toast = useToast()
const tabs = [
  { value:'manage', label:'反馈管理' },
  { value:'submit', label:'我要反馈' },
  { value:'mine', label:'我提交的' },
]
const tab = ref('manage')
const filters = reactive({ keyword:'', status:'', category:'', sourcePortal:'' })
const page = ref(normalizeFeedbackPage())
const loading = ref(false)
const error = ref('')
const selectedId = ref('')
const detail = ref(null)
const detailLoading = ref(false)
const detailError = ref('')
const editStatus = ref('PENDING')
const editPriority = ref('NORMAL')
const reply = ref('')
const note = ref('')
const busy = ref(false)
let listRequest = 0
let detailRequest = 0
let alive = true

const statusLabel = value => feedbackLabel(FEEDBACK_STATUSES, value)
const categoryLabel = value => feedbackLabel(FEEDBACK_CATEGORIES, value)
const formatTime = value => value ? String(value).replace('T',' ').slice(0,16) : '—'

async function loadList() {
  if (!props.capabilities.readEnabled) return
  const request = ++listRequest
  loading.value = true; error.value = ''
  try {
    const endpoint = tab.value === 'mine' ? '/feedback' : '/admin/feedback/list'
    const query = buildFeedbackQuery(filters, page.value.page, tab.value === 'manage')
    const value = normalizeFeedbackPage(await apiJson(`${endpoint}?${query}`))
    if (!alive || request !== listRequest) return
    page.value = value
  } catch (readError) {
    if (!alive || request !== listRequest) return
    page.value = normalizeFeedbackPage(); error.value = readError?.message || '反馈列表加载失败'
  } finally { if (alive && request === listRequest) loading.value = false }
}

async function loadUnread() {
  if (!props.capabilities.adminEnabled) return
  try { emit('unread', Number((await apiJson('/admin/feedback/unread-count'))?.count || 0)) }
  catch { emit('unread', 0) }
}

async function openDetail(id) {
  const request = ++detailRequest
  selectedId.value = String(id); detailLoading.value = true; detailError.value = ''
  try {
    const endpoint = tab.value === 'manage' ? `/admin/feedback/${id}` : `/feedback/${id}`
    const value = await apiJson(endpoint)
    if (!alive || request !== detailRequest || selectedId.value !== String(id)) return
    detail.value = value
    editStatus.value = value.summary.status
    editPriority.value = value.summary.priority
    await loadUnread(); await loadList()
  } catch (readError) {
    if (!alive || request !== detailRequest) return
    detail.value = null; detailError.value = readError?.message || '反馈详情加载失败'
  } finally { if (alive && request === detailRequest) detailLoading.value = false }
}

function setTab(value) {
  tab.value = value; page.value = normalizeFeedbackPage(); selectedId.value = ''; detail.value = null
  if (value !== 'submit') loadList()
}
function search() { page.value.page = 1; loadList() }
function changePage(value) { page.value.page = value; selectedId.value = ''; detail.value = null; loadList() }

function handleSubmitted(created) {
  tab.value = 'mine'; page.value.page = 1
  loadList().then(() => created?.summary?.id && openDetail(created.summary.id))
}

async function claim() {
  if (!detail.value || busy.value) return
  busy.value = true
  try {
    detail.value = await apiJson(`/admin/feedback/${detail.value.summary.id}/claim?expectedVersion=${detail.value.summary.version}`, { method:'PUT' })
    editStatus.value = detail.value.summary.status; toast.success('已领取反馈'); await loadList()
  } catch (readError) { toast.error(readError?.code===409?'反馈已被其他管理员更新':(readError?.message||'领取失败')) }
  finally { busy.value = false }
}

async function saveStatus() {
  if (!detail.value || busy.value) return
  busy.value = true
  try {
    detail.value = await apiJson(`/admin/feedback/${detail.value.summary.id}/status`, {
      method:'PUT', body:JSON.stringify({ expectedVersion:detail.value.summary.version, status:editStatus.value, priority:editPriority.value }),
    })
    toast.success('反馈状态已更新'); await loadList()
  } catch (readError) { toast.error(readError?.code===409?'反馈已变化，请重新打开后再操作':(readError?.message||'保存失败')) }
  finally { busy.value = false }
}

async function sendMessage(internal) {
  if (!detail.value || busy.value) return
  const content = internal ? note.value : reply.value
  if (!content) return
  busy.value = true
  try {
    const endpoint = tab.value === 'manage'
      ? `/admin/feedback/${detail.value.summary.id}/${internal?'notes':'messages'}`
      : `/feedback/${detail.value.summary.id}/messages`
    detail.value = await apiJson(endpoint, {
      method:'POST', body:JSON.stringify({ expectedVersion:detail.value.summary.version, content }),
    })
    if (internal) note.value = ''; else reply.value = ''
    toast.success(internal ? '内部备注已添加' : '回复已发送'); await loadList(); await loadUnread()
  } catch (readError) { toast.error(readError?.code===409?'反馈已变化，请重新打开后再操作':(readError?.message||'发送失败')) }
  finally { busy.value = false }
}

async function transitionOwn(action) {
  if (!detail.value || busy.value) return
  busy.value = true
  try {
    const suffix = action === 'withdraw' ? '' : `/${action}`
    detail.value = await apiJson(`/feedback/${detail.value.summary.id}${suffix}?expectedVersion=${detail.value.summary.version}`, {
      method:action === 'withdraw' ? 'DELETE' : 'PUT',
    })
    toast.success(action==='close'?'反馈已关闭':action==='reopen'?'反馈已重新打开':'反馈已撤回')
    await loadList()
  } catch (readError) { toast.error(readError?.code===409?'反馈已变化，请重新打开后再操作':(readError?.message||'操作失败')) }
  finally { busy.value = false }
}

async function openAttachment(file) {
  try {
    const prefix = tab.value === 'manage' ? '/admin/feedback' : '/feedback'
    const blob = await apiDownloadBlob(`${prefix}/${detail.value.summary.id}/attachments/${file.id}`)
    const url = URL.createObjectURL(blob); window.open(url, '_blank', 'noopener'); setTimeout(()=>URL.revokeObjectURL(url),60_000)
  } catch (readError) { toast.error(readError?.message || '截图加载失败') }
}

watch(() => props.capabilities.readEnabled, enabled => { if (enabled && tab.value !== 'submit') loadList() })
onMounted(() => { if (props.capabilities.readEnabled) { loadList(); loadUnread() } })
onBeforeUnmount(() => { alive = false; listRequest += 1; detailRequest += 1 })
</script>

<style scoped>
.admin-feedback-tabs { display:flex; gap:.5rem; margin-bottom:1rem; }
.admin-feedback-grid { display:grid; grid-template-columns:minmax(300px,.9fr) minmax(0,1.4fr); gap:1rem; align-items:start; }
.admin-feedback-list,.admin-feedback-detail { min-height:460px; overflow:hidden; }
.admin-feedback-filters { padding:.75rem; display:grid; grid-template-columns:1.3fr repeat(3,1fr) auto; gap:.45rem; border-bottom:1px solid var(--border); }
.admin-feedback-filters .form-control { min-width:0; padding:.45rem .55rem; }
.admin-feedback-mine-head { padding:.9rem; font-weight:600; border-bottom:1px solid var(--border); }
.admin-feedback-state { padding:2rem; color:var(--ink-3); text-align:center; }
.admin-feedback-state .btn { margin:.6rem auto 0; display:block; }
.admin-feedback-row { width:100%; border:0; border-bottom:1px solid var(--border); background:transparent; padding:.8rem; text-align:left; display:grid; gap:.35rem; cursor:pointer; }
.admin-feedback-row:hover,.admin-feedback-row.active { background:var(--bg-soft); }
.admin-feedback-row.active { box-shadow:inset 3px 0 var(--red); }
.admin-feedback-row-head,.admin-feedback-row-meta { display:flex; align-items:center; justify-content:space-between; gap:.5rem; }
.admin-feedback-row-head strong { white-space:nowrap; overflow:hidden; text-overflow:ellipsis; }
.admin-feedback-row-meta { color:var(--ink-3); font-size:.7rem; }
.admin-feedback-row-meta b { color:var(--red); }
.admin-feedback-pages { padding:.7rem; font-size:.72rem; }
.admin-feedback-detail { padding:1rem; }
.admin-feedback-detail-head { display:flex; justify-content:space-between; gap:1rem; }
.admin-feedback-detail-head span,.admin-feedback-detail-head p { color:var(--ink-3); font-size:.72rem; }
.admin-feedback-detail-head h2 { font-size:1.1rem; margin:.15rem 0; }
.feedback-status { padding:.2rem .5rem; border-radius:999px; background:var(--bg-sunken); font-size:.68rem; white-space:nowrap; }
.s-pending,.s-waiting_user { color:#8a5a00; background:#fff4d6; }.s-processing{color:#1558a6;background:#e9f2ff}.s-resolved,.s-closed{color:var(--green);background:#e9f8ef}
.admin-feedback-facts { display:flex; flex-wrap:wrap; gap:1rem; margin:.8rem 0; }
.admin-feedback-facts div { min-width:120px; }.admin-feedback-facts dt{font-size:.67rem;color:var(--ink-3)}.admin-feedback-facts dd{margin:.15rem 0 0;font-size:.8rem}
.admin-feedback-original { white-space:pre-wrap; padding:.85rem; background:var(--bg-soft); border-radius:var(--r-md); line-height:1.6; }
.admin-feedback-files,.admin-feedback-controls { display:flex; flex-wrap:wrap; gap:.5rem; margin-top:.75rem; }
.admin-feedback-controls .form-control { width:auto; min-width:120px; padding:.4rem .55rem; }
.admin-feedback-thread { display:grid; gap:.6rem; margin-top:1rem; border-top:1px solid var(--border); padding-top:1rem; }
.admin-feedback-message { padding:.7rem; border-radius:var(--r-md); background:var(--red-light); }.admin-feedback-message.internal{background:#fff8df;border:1px dashed #d6b55b}
.admin-feedback-message header{display:flex;justify-content:space-between;font-size:.7rem}.admin-feedback-message time{color:var(--ink-3)}.admin-feedback-message p{white-space:pre-wrap;margin:.35rem 0 0}
.admin-feedback-reply { margin-top:.8rem; display:grid; gap:.45rem; }.admin-feedback-reply textarea{min-height:80px}.admin-feedback-reply .btn{justify-self:end}.admin-feedback-reply.internal{padding-top:.8rem;border-top:1px dashed var(--border)}
.admin-feedback-own-actions { display:flex; flex-wrap:wrap; gap:.5rem; margin-top:.8rem; }
@media(max-width:1050px){.admin-feedback-grid{grid-template-columns:1fr}.admin-feedback-filters{grid-template-columns:1fr 1fr}}
</style>
