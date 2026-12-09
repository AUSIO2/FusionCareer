<template>
  <div class="campus-background">
    <div class="campus-backdrop" aria-hidden="true" />
    <UserNavbar />
    <main class="page">
      <div class="wrap feedback-wrap campus-glass">
        <header class="feedback-header">
          <div>
            <div class="section-label">USER FEEDBACK</div>
            <h1>用户反馈</h1>
            <p>告诉我们遇到的问题或希望改进的功能，并在这里跟踪处理进度。</p>
          </div>
          <RouterLink class="btn btn-secondary btn-sm" to="/home"><i class="ti ti-arrow-left" />返回岗位</RouterLink>
        </header>

        <div v-if="loadingCapabilities" class="card feedback-state">反馈功能加载中…</div>
        <div v-else-if="!capabilities.readEnabled" class="card feedback-state" role="alert">用户反馈功能暂未开放</div>
        <template v-else>
          <div class="feedback-tabs" role="tablist" aria-label="用户反馈功能">
            <button :class="['feedback-tab', tab==='submit'&&'active']" role="tab" :aria-selected="tab==='submit'" @click="setTab('submit')">
              <i class="ti ti-message-plus" />提交反馈
            </button>
            <button :class="['feedback-tab', tab==='mine'&&'active']" role="tab" :aria-selected="tab==='mine'" @click="setTab('mine')">
              <i class="ti ti-messages" />我的反馈
              <span v-if="unreadCount" class="feedback-badge">{{ unreadCount > 99 ? '99+' : unreadCount }}</span>
            </button>
          </div>

          <section v-if="tab==='submit'" role="tabpanel">
            <FeedbackComposer :capabilities="capabilities" @submitted="handleSubmitted" />
          </section>

          <section v-else class="feedback-mine" role="tabpanel">
            <div class="feedback-list-panel card">
              <div class="feedback-list-toolbar">
                <select v-model="filters.status" class="form-control" aria-label="反馈状态筛选" @change="searchFeedback">
                  <option value="">全部状态</option>
                  <option v-for="item in FEEDBACK_STATUSES" :key="item.value" :value="item.value">{{ item.label }}</option>
                </select>
                <button class="btn btn-secondary btn-sm" :disabled="listLoading" @click="loadFeedback">刷新</button>
              </div>
              <div v-if="listLoading" class="feedback-state">反馈加载中…</div>
              <div v-else-if="listError" class="feedback-state" role="alert">
                {{ listError }}<button class="btn btn-secondary btn-sm" @click="loadFeedback">重新加载</button>
              </div>
              <div v-else-if="!feedbackPage.list.length" class="feedback-state">暂无反馈记录</div>
              <button v-for="item in feedbackPage.list" v-else :key="item.id"
                :class="['feedback-list-item', selectedId===item.id&&'active']" @click="openFeedback(item.id)">
                <span class="feedback-list-head">
                  <strong>{{ item.title }}</strong>
                  <span :class="['feedback-status', `s-${item.status.toLowerCase()}`]">{{ statusLabel(item.status) }}</span>
                </span>
                <span class="feedback-list-meta">
                  {{ categoryLabel(item.category) }} · {{ formatTime(item.updatedAt) }}
                  <span v-if="item.unreadCount" class="feedback-unread">{{ item.unreadCount }} 条新进展</span>
                </span>
                <span class="feedback-list-preview">{{ item.contentPreview }}</span>
              </button>
              <div v-if="feedbackPage.totalPages>1" class="pagination feedback-pagination">
                <button class="page-btn" :disabled="feedbackPage.page<=1" @click="changePage(feedbackPage.page-1)"><i class="ti ti-chevron-left" /></button>
                <span>第 {{ feedbackPage.page }} / {{ feedbackPage.totalPages }} 页</span>
                <button class="page-btn" :disabled="feedbackPage.page>=feedbackPage.totalPages" @click="changePage(feedbackPage.page+1)"><i class="ti ti-chevron-right" /></button>
                <PageJump :current="feedbackPage.page" :total="feedbackPage.totalPages" @change="changePage" />
              </div>
            </div>

            <div class="feedback-detail-panel card">
              <div v-if="detailLoading" class="feedback-state">详情加载中…</div>
              <div v-else-if="detailError" class="feedback-state" role="alert">{{ detailError }}</div>
              <div v-else-if="!detail" class="feedback-state">选择一条反馈查看处理进度</div>
              <template v-else>
                <div class="feedback-detail-head">
                  <div>
                    <span class="feedback-id">#{{ detail.summary.id }}</span>
                    <h2>{{ detail.summary.title }}</h2>
                    <div class="feedback-detail-meta">{{ categoryLabel(detail.summary.category) }} · {{ formatTime(detail.summary.createdAt) }}</div>
                  </div>
                  <span :class="['feedback-status', `s-${detail.summary.status.toLowerCase()}`]">{{ statusLabel(detail.summary.status) }}</span>
                </div>
                <div class="feedback-original">{{ detail.content }}</div>
                <div v-if="detail.attachments?.length" class="feedback-attachments">
                  <button v-for="file in detail.attachments" :key="file.id" class="btn btn-secondary btn-sm" @click="openAttachment(file)">
                    <i class="ti ti-photo" />{{ file.originalName }}
                  </button>
                </div>

                <div class="feedback-thread">
                  <article v-for="message in detail.messages" :key="message.id" :class="['feedback-message', message.authorType==='ADMIN'&&'admin']">
                    <header><strong>{{ message.authorType==='ADMIN' ? '管理员' : '我' }}</strong><time>{{ formatTime(message.createdAt) }}</time></header>
                    <p>{{ message.content }}</p>
                  </article>
                  <div v-if="!detail.messages.length" class="feedback-thread-empty">管理员回复会显示在这里</div>
                </div>

                <form v-if="canReply" class="feedback-reply" @submit.prevent="sendReply">
                  <textarea v-model.trim="reply" class="form-control" maxlength="4000" placeholder="补充信息或回复管理员…" />
                  <button class="btn btn-primary btn-sm" :disabled="replying || !reply">{{ replying ? '发送中…' : '发送回复' }}</button>
                </form>
                <div class="feedback-actions">
                  <button v-if="detail.summary.status==='RESOLVED'" class="btn btn-primary btn-sm" @click="transition('close')">确认已解决</button>
                  <button v-if="['RESOLVED','CLOSED'].includes(detail.summary.status)" class="btn btn-secondary btn-sm" @click="transition('reopen')">仍有问题</button>
                  <button v-if="['PENDING','PROCESSING','WAITING_USER'].includes(detail.summary.status)" class="btn btn-ghost btn-sm" @click="transition('withdraw')">撤回反馈</button>
                </div>
              </template>
            </div>
          </section>
        </template>
      </div>
    </main>
  </div>
</template>

<script setup>
import { computed, onBeforeUnmount, onMounted, reactive, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import UserNavbar from '@/components/UserNavbar.vue'
import FeedbackComposer from '@/components/FeedbackComposer.vue'
import PageJump from '@/components/PageJump.vue'
import { apiDownloadBlob, apiJson } from '@/lib/api'
import { useToast } from '@/composables/useToast'
import {
  FEEDBACK_CATEGORIES,
  FEEDBACK_STATUSES,
  buildFeedbackQuery,
  feedbackLabel,
  normalizeFeedbackPage,
  strictFeedbackCapabilities,
} from '@/lib/feedback.mjs'

const route = useRoute()
const router = useRouter()
const toast = useToast()
const capabilities = ref(strictFeedbackCapabilities())
const loadingCapabilities = ref(true)
const tab = ref(route.query.tab === 'mine' ? 'mine' : 'submit')
const filters = reactive({ status:'' })
const feedbackPage = ref(normalizeFeedbackPage())
const listLoading = ref(false)
const listError = ref('')
const selectedId = ref('')
const detail = ref(null)
const detailLoading = ref(false)
const detailError = ref('')
const unreadCount = ref(0)
const reply = ref('')
const replying = ref(false)
let listRequest = 0
let detailRequest = 0
let alive = true

const canReply = computed(() => detail.value &&
  ['PENDING','PROCESSING','WAITING_USER'].includes(detail.value.summary.status))
const statusLabel = value => feedbackLabel(FEEDBACK_STATUSES, value)
const categoryLabel = value => feedbackLabel(FEEDBACK_CATEGORIES, value)
const formatTime = value => value ? String(value).replace('T',' ').slice(0,16) : '—'

async function loadCapabilities() {
  try {
    capabilities.value = strictFeedbackCapabilities(await apiJson('/feedback/capabilities'))
  } catch {
    capabilities.value = strictFeedbackCapabilities()
  } finally {
    loadingCapabilities.value = false
  }
}

async function loadUnread() {
  if (!capabilities.value.readEnabled) return
  try { unreadCount.value = Number((await apiJson('/feedback/unread-count'))?.count || 0) }
  catch { unreadCount.value = 0 }
}

async function loadFeedback() {
  if (!capabilities.value.readEnabled) return
  const request = ++listRequest
  listLoading.value = true; listError.value = ''
  try {
    const page = normalizeFeedbackPage(await apiJson(`/feedback?${buildFeedbackQuery(filters, feedbackPage.value.page)}`))
    if (!alive || request !== listRequest) return
    feedbackPage.value = page
    if (selectedId.value && !page.list.some(item => item.id === selectedId.value)) {
      selectedId.value = ''; detail.value = null
    }
  } catch (error) {
    if (!alive || request !== listRequest) return
    feedbackPage.value = normalizeFeedbackPage()
    listError.value = error?.message || '反馈列表加载失败'
  } finally {
    if (alive && request === listRequest) listLoading.value = false
  }
}

async function openFeedback(id) {
  const request = ++detailRequest
  selectedId.value = String(id); detailLoading.value = true; detailError.value = ''
  try {
    const value = await apiJson(`/feedback/${id}`)
    if (!alive || request !== detailRequest || selectedId.value !== String(id)) return
    detail.value = value
    await loadUnread()
    await loadFeedback()
  } catch (error) {
    if (!alive || request !== detailRequest) return
    detail.value = null; detailError.value = error?.message || '反馈详情加载失败'
  } finally {
    if (alive && request === detailRequest) detailLoading.value = false
  }
}

function setTab(value) {
  tab.value = value
  router.replace({ query:{ ...route.query, tab:value } })
  if (value === 'mine') { feedbackPage.value.page = 1; loadFeedback(); loadUnread() }
}

function searchFeedback() { feedbackPage.value.page = 1; loadFeedback() }
function changePage(page) { feedbackPage.value.page = page; selectedId.value = ''; detail.value = null; loadFeedback() }

function handleSubmitted(created) {
  tab.value = 'mine'
  router.replace({ query:{ ...route.query, tab:'mine' } })
  feedbackPage.value.page = 1
  loadFeedback().then(() => created?.summary?.id && openFeedback(created.summary.id))
}

async function sendReply() {
  if (!canReply.value || !reply.value || replying.value) return
  replying.value = true
  try {
    detail.value = await apiJson(`/feedback/${detail.value.summary.id}/messages`, {
      method:'POST', body:JSON.stringify({ expectedVersion:detail.value.summary.version, content:reply.value }),
    })
    reply.value = ''; toast.success('回复已发送'); await loadFeedback()
  } catch (error) {
    toast.error(error?.code === 409 ? '反馈状态已变化，请重新打开后再操作' : (error?.message || '回复失败'))
  } finally { replying.value = false }
}

async function transition(action) {
  if (!detail.value) return
  const id = detail.value.summary.id
  const method = action === 'withdraw' ? 'DELETE' : 'PUT'
  try {
    const suffix = action === 'withdraw' ? '' : `/${action}`
    const url = `/feedback/${id}${suffix}?expectedVersion=${detail.value.summary.version}`
    detail.value = await apiJson(url, { method })
    toast.success(action === 'close' ? '反馈已关闭' : action === 'reopen' ? '反馈已重新打开' : '反馈已撤回')
    await loadFeedback()
  } catch (error) {
    toast.error(error?.code === 409 ? '反馈状态已变化，请刷新后重试' : (error?.message || '操作失败'))
  }
}

async function openAttachment(file) {
  try {
    const blob = await apiDownloadBlob(`/feedback/${detail.value.summary.id}/attachments/${file.id}`)
    const url = URL.createObjectURL(blob)
    window.open(url, '_blank', 'noopener')
    setTimeout(() => URL.revokeObjectURL(url), 60_000)
  } catch (error) { toast.error(error?.message || '截图加载失败') }
}

onMounted(async () => {
  await loadCapabilities()
  if (capabilities.value.readEnabled) {
    await loadUnread()
    if (tab.value === 'mine') await loadFeedback()
  }
})
onBeforeUnmount(() => { alive = false; listRequest += 1; detailRequest += 1 })
</script>

<style scoped>
.feedback-wrap { max-width:1120px; }
.feedback-header { display:flex; align-items:flex-start; justify-content:space-between; gap:1rem; margin-bottom:1rem; }
.feedback-header h1 { font-size:1.65rem; margin:.2rem 0; }
.feedback-header p { color:var(--ink-2); font-size:.85rem; }
.feedback-tabs { display:flex; gap:.4rem; margin-bottom:1rem; }
.feedback-tab { border:1px solid var(--border); background:var(--bg-card); border-radius:var(--r-md); padding:.65rem 1rem; color:var(--ink-2); cursor:pointer; display:flex; align-items:center; gap:.4rem; }
.feedback-tab.active { color:var(--red); border-color:var(--red-border); background:var(--red-light); }
.feedback-badge,.feedback-unread { background:var(--red); color:#fff; border-radius:999px; padding:.1rem .4rem; font-size:.65rem; }
.feedback-state { padding:2rem; text-align:center; color:var(--ink-3); }
.feedback-state .btn { display:block; margin:.75rem auto 0; }
.feedback-mine { display:grid; grid-template-columns:minmax(300px,.85fr) minmax(0,1.35fr); gap:1rem; align-items:start; }
.feedback-list-panel,.feedback-detail-panel { min-height:360px; overflow:hidden; }
.feedback-list-toolbar { display:flex; gap:.5rem; padding:.8rem; border-bottom:1px solid var(--border); }
.feedback-list-toolbar .form-control { padding:.45rem .6rem; }
.feedback-list-item { width:100%; text-align:left; background:transparent; border:0; border-bottom:1px solid var(--border); padding:.85rem; cursor:pointer; display:grid; gap:.32rem; }
.feedback-list-item:hover,.feedback-list-item.active { background:var(--bg-soft); }
.feedback-list-item.active { box-shadow:inset 3px 0 var(--red); }
.feedback-list-head,.feedback-list-meta { display:flex; justify-content:space-between; align-items:center; gap:.5rem; }
.feedback-list-head strong { overflow:hidden; text-overflow:ellipsis; white-space:nowrap; }
.feedback-list-meta,.feedback-list-preview { color:var(--ink-3); font-size:.72rem; }
.feedback-list-preview { overflow:hidden; text-overflow:ellipsis; white-space:nowrap; }
.feedback-status { display:inline-flex; padding:.2rem .5rem; border-radius:999px; background:var(--bg-sunken); font-size:.68rem; white-space:nowrap; }
.s-pending,.s-waiting_user { color:#8a5a00; background:#fff4d6; }
.s-processing { color:#1558a6; background:#e9f2ff; }
.s-resolved,.s-closed { color:var(--green); background:#e9f8ef; }
.s-rejected,.s-withdrawn { color:var(--ink-3); }
.feedback-pagination { padding:.75rem; font-size:.72rem; }
.feedback-detail-panel { padding:1rem; }
.feedback-detail-head { display:flex; justify-content:space-between; gap:1rem; }
.feedback-detail-head h2 { font-size:1.15rem; margin:.2rem 0; }
.feedback-id,.feedback-detail-meta { color:var(--ink-3); font-size:.72rem; }
.feedback-original { white-space:pre-wrap; margin:1rem 0; padding:1rem; border-radius:var(--r-md); background:var(--bg-soft); line-height:1.65; }
.feedback-attachments { display:flex; flex-wrap:wrap; gap:.5rem; margin-bottom:1rem; }
.feedback-thread { display:grid; gap:.7rem; border-top:1px solid var(--border); padding-top:1rem; }
.feedback-message { max-width:88%; padding:.75rem; border-radius:var(--r-md); background:var(--bg-soft); }
.feedback-message.admin { margin-left:auto; background:var(--red-light); }
.feedback-message header { display:flex; justify-content:space-between; gap:1rem; font-size:.72rem; }
.feedback-message time { color:var(--ink-3); }
.feedback-message p { white-space:pre-wrap; margin:.4rem 0 0; line-height:1.55; }
.feedback-thread-empty { text-align:center; color:var(--ink-3); font-size:.76rem; padding:1rem; }
.feedback-reply { margin-top:1rem; display:grid; gap:.5rem; }
.feedback-reply textarea { min-height:90px; }
.feedback-reply .btn { justify-self:end; }
.feedback-actions { display:flex; gap:.5rem; flex-wrap:wrap; margin-top:1rem; }
@media (max-width:800px) { .feedback-mine { grid-template-columns:1fr; } }
@media (max-width:600px) { .feedback-header { flex-direction:column; } .feedback-tabs { display:grid; grid-template-columns:1fr 1fr; } }
</style>
