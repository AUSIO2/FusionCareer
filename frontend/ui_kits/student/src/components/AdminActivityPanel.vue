<template>
  <section class="admin-activity" aria-labelledby="activity-title">
    <div class="page-hd activity-heading">
      <div><h1 id="activity-title"><i class="ti ti-chart-bar" />使用统计</h1><p>北京时间 · 查看访问、登录与智能体使用情况</p></div>
      <div class="page-hd-actions">
        <button type="button" class="btn btn-secondary btn-sm" :disabled="busy" @click="refresh">刷新</button>
        <button type="button" class="btn btn-primary btn-sm" :disabled="summaryLoading || !summary" @click="exportCsv">导出 CSV</button>
      </div>
    </div>

    <form class="card activity-filters" @submit.prevent="query">
      <div class="activity-filter-fields">
        <label>开始日期（含当天）<input v-model="filters.from" class="form-control" type="date" /></label>
        <label>结束日期（含当天）<input v-model="filters.to" class="form-control" type="date" /></label>
        <label>账号范围<select v-model="filters.cohort" class="form-control"><option value="STUDENT">学生端账号</option><option value="ALL">全部账号</option></select></label>
        <button class="btn btn-primary" :disabled="busy">查询</button>
      </div>
      <div class="activity-presets" aria-label="快捷日期范围">
        <button v-for="item in presets" :key="item.days" type="button" class="btn btn-ghost btn-sm" :disabled="busy" @click="applyPreset(item.days)">{{ item.label }}</button>
        <button v-if="launchRange" type="button" class="btn btn-ghost btn-sm" :disabled="busy" @click="applyLaunchRange">上线至今</button>
        <span>最多查询 366 天</span>
      </div>
      <p v-if="formError" class="activity-error" role="alert">{{ formError }}</p>
    </form>

    <div v-if="summaryError" class="card activity-state activity-error" role="alert">{{ summaryError }}<button type="button" class="btn btn-secondary btn-sm" @click="loadSummary">重试汇总</button></div>
    <section v-if="summary && !summaryLoading" class="activity-history" aria-label="已保存的历史统计">
      <section v-if="summary.history.siteEntry" class="card activity-table-card" aria-labelledby="history-entry-title">
        <header class="activity-table-heading"><h2 id="history-entry-title">历史留存日志入口请求（未关联账号）</h2></header>
        <div class="activity-history-overview">
          <div><strong data-history-metric="siteEntry">{{ formatCount(summary.history.siteEntry.requestCount) }}</strong><span>次入口请求</span></div>
          <p>留存日志范围：{{ formatHistoryTime(summary.history.siteEntry.from) }}（含）至 {{ formatHistoryTime(summary.history.siteEntry.to) }}（不含）</p>
          <p>身份不可识别，独立于所选账号范围，不计入下方账号访问统计。</p>
        </div>
        <details class="activity-history-details">
          <summary>留存日志入口按日统计</summary>
          <div class="activity-table-scroll" tabindex="0" aria-label="留存日志入口按日统计表格"><table class="data-table activity-history-entry-table">
            <thead><tr><th>日期</th><th>留存日志开始（含）</th><th>留存日志结束（不含）</th><th>入口请求次数（未关联账号）</th></tr></thead>
            <tbody><tr v-if="!summary.history.siteEntry.daily.length"><td colspan="4" class="activity-state">暂无按日统计</td></tr><tr v-for="day in summary.history.siteEntry.daily" v-else :key="day.date"><td>{{ day.date }}</td><td>{{ formatHistoryTime(day.from) }}</td><td>{{ formatHistoryTime(day.to) }}</td><td>{{ formatCount(day.requestCount) }}</td></tr></tbody>
          </table></div>
        </details>
      </section>

      <section v-if="summary.history.loginSnapshots.length" class="card activity-table-card" aria-labelledby="history-login-title">
        <header class="activity-table-heading"><h2 id="history-login-title">已保存的历史登录统计</h2></header>
        <p class="activity-history-note">快照来自当时留存的部分日志，保留原统计区间，未与下方新记录相加。学生端账号按快照抓取时身份分类。</p>
        <div class="activity-table-scroll" tabindex="0" aria-label="已保存的历史登录统计表格"><table class="data-table activity-history-login-table">
          <thead><tr><th>账号范围</th><th>开始时间（含）</th><th>结束时间（不含）</th><th>留存日志登录次数</th><th>留存日志登录人数</th><th>快照保存时间</th></tr></thead>
          <tbody><tr v-for="(item,index) in summary.history.loginSnapshots" :key="`${item.cohort}-${item.from}-${item.to}-${index}`"><td>{{ cohortLabel(item.cohort) }}</td><td>{{ formatHistoryTime(item.from) }}</td><td>{{ formatHistoryTime(item.to) }}</td><td>{{ formatHistoryCount(item.loginCount) }}</td><td>{{ formatHistoryCount(item.loginUserCount) }}</td><td>{{ formatHistoryTime(item.capturedAt) }}</td></tr></tbody>
        </table></div>
      </section>

      <details v-if="summary.history.loginDailySnapshots.length" class="card activity-table-card activity-history-details activity-history-daily">
        <summary>已保存的历史每日登录人数</summary>
        <p class="activity-history-note">账号范围：{{ cohortLabel(summary.cohort) }}</p>
        <div class="activity-table-scroll" tabindex="0" aria-label="历史每日登录人数表格"><table class="data-table">
          <thead><tr><th>日期</th><th>留存日志登录人数</th><th>快照保存时间</th></tr></thead>
          <tbody><tr v-for="(item,index) in summary.history.loginDailySnapshots" :key="`${item.date}-${index}`"><td>{{ item.date }}</td><td>{{ formatHistoryCount(item.loginUserCount) }}</td><td>{{ formatHistoryTime(item.capturedAt) }}</td></tr></tbody>
        </table></div>
      </details>
      <p v-if="!summary.history.siteEntry && !summary.history.loginSnapshots.length && !summary.history.loginDailySnapshots.length" class="activity-context">所选范围暂无已保存的历史统计。</p>
    </section>

    <h2 class="activity-section-title">新采集的访问与登录记录</h2>
    <p v-if="summary && !summaryLoading" class="activity-context activity-collection-start">采集起点：{{ formatHistoryTime(summary.history.collectionStartedAt) }}（北京时间）</p>
    <p v-if="summary && !summaryLoading && startsBeforeCollection" class="activity-collection-note" role="note">所选区间早于采集起点，本区只包含采集后的新记录；历史统计见上方。</p>
    <div class="stat-row activity-stats" :aria-busy="summaryLoading">
      <article v-for="metric in metrics" :key="metric.key" class="stat-card" :data-metric="metric.key">
        <div class="stat-label">{{ metric.label }}</div>
        <div class="stat-num">{{ summaryLoading ? '…' : formatCount(summary?.[metric.key]) }}</div>
        <div class="stat-sub">{{ metric.unit }}</div>
      </article>
    </div>
    <p v-if="summary && !summaryLoading" class="activity-context">
      {{ summary.from }} 至 {{ summary.to }} · {{ summary.cohort === 'ALL' ? '全部账号' : '学生端账号' }}
      <span>首条新记录：{{ summary.firstRecordedAt ? formatTime(summary.firstRecordedAt) : '暂无记录' }}</span>
    </p>

    <section class="card activity-table-card" aria-labelledby="activity-daily-title">
      <header class="activity-table-heading"><h2 id="activity-daily-title">新采集的访问与登录按日统计</h2></header>
      <div class="activity-table-scroll" tabindex="0" aria-label="访问与登录按日统计表格">
        <table class="data-table">
          <thead><tr><th>日期</th><th>访问次数</th><th>访问人数</th><th>登录次数</th><th>登录人数</th></tr></thead>
          <tbody>
            <tr v-if="summaryLoading"><td colspan="5" class="activity-state">统计加载中…</td></tr>
            <tr v-else-if="summaryError"><td colspan="5" class="activity-state">统计加载失败</td></tr>
            <tr v-else-if="!summary?.daily?.length"><td colspan="5" class="activity-state">所选日期暂无记录</td></tr>
            <tr v-for="day in summary.daily" v-else :key="day.date"><td>{{ day.date }}</td><td>{{ formatCount(day.visitCount) }}</td><td>{{ formatCount(day.visitorCount) }}</td><td>{{ formatCount(day.loginCount) }}</td><td>{{ formatCount(day.loginUserCount) }}</td></tr>
          </tbody>
        </table>
      </div>
    </section>

    <section class="activity-ai" aria-labelledby="activity-ai-title">
      <h2 id="activity-ai-title" class="activity-section-title">智能体使用</h2>
      <div class="stat-row activity-ai-stats" :aria-busy="summaryLoading">
        <article v-for="metric in aiMetrics" :key="metric.key" class="stat-card" :data-ai-metric="metric.key">
          <div class="stat-label">{{ metric.label }}</div>
          <div class="stat-num">{{ summaryLoading ? '…' : formatCount(summary?.ai?.[metric.key]) }}</div>
          <div class="stat-sub">{{ metric.unit }}</div>
        </article>
      </div>
      <dl class="activity-ai-status" :aria-busy="summaryLoading">
        <div v-for="metric in aiStatuses" :key="metric.key" :data-ai-status="metric.key"><dt>{{ metric.label }}</dt><dd>{{ summaryLoading ? '…' : formatCount(summary?.ai?.[metric.key]) }} <span>轮</span></dd></div>
      </dl>
      <p v-if="summary && !summaryLoading" class="activity-context">智能体首条记录：{{ summary.ai.firstRecordedAt ? formatTime(summary.ai.firstRecordedAt) : '暂无记录' }}</p>
      <details class="card activity-table-card activity-ai-daily">
        <summary>智能体按日统计</summary>
        <div class="activity-table-scroll" tabindex="0" aria-label="智能体按日统计表格">
          <table class="data-table activity-ai-table">
            <thead><tr><th>日期</th><th>使用人数</th><th>有效会话段</th><th>对话轮次</th><th>完成</th><th>取消</th><th>失败</th><th>未完成</th></tr></thead>
            <tbody>
              <tr v-if="summaryLoading"><td colspan="8" class="activity-state">智能体统计加载中…</td></tr>
              <tr v-else-if="summaryError"><td colspan="8" class="activity-state">智能体统计加载失败</td></tr>
              <tr v-else-if="!summary?.ai?.daily?.length"><td colspan="8" class="activity-state">所选日期暂无智能体记录</td></tr>
              <tr v-for="day in summary.ai.daily" v-else :key="day.date"><td>{{ day.date }}</td><td>{{ formatCount(day.userCount) }}</td><td>{{ formatCount(day.sessionCount) }}</td><td>{{ formatCount(day.roundCount) }}</td><td>{{ formatCount(day.completedRoundCount) }}</td><td>{{ formatCount(day.cancelledRoundCount) }}</td><td>{{ formatCount(day.failedRoundCount) }}</td><td>{{ formatCount(day.unfinishedRoundCount) }}</td></tr>
            </tbody>
          </table>
        </div>
      </details>
    </section>

    <section class="card activity-table-card" aria-labelledby="activity-events-title">
      <header class="activity-table-heading">
        <h2 id="activity-events-title">新采集的访问与登录明细</h2>
        <label class="activity-event-filter">记录类型<select v-model="eventType" class="form-control" :disabled="eventsLoading" @change="changeEventType"><option value="">全部类型</option><option value="VISIT">访问</option><option value="LOGIN">登录</option></select></label>
      </header>
      <div class="activity-table-scroll" tabindex="0" aria-label="新采集的访问与登录记录表格">
        <table class="data-table activity-events-table">
          <thead><tr><th>时间</th><th>类型</th><th>用户 ID</th><th>角色</th><th>来源</th></tr></thead>
          <tbody>
            <tr v-if="eventsLoading"><td colspan="5" class="activity-state">记录加载中…</td></tr>
            <tr v-else-if="eventsError"><td colspan="5" class="activity-state activity-error" role="alert">{{ eventsError }}<button type="button" class="btn btn-secondary btn-sm" @click="loadEvents(events.page)">重试记录</button></td></tr>
            <tr v-else-if="!events.list.length"><td colspan="5" class="activity-state">所选条件暂无新记录</td></tr>
            <tr v-for="item in events.list" v-else :key="item.id"><td>{{ formatTime(item.createdAt) }}</td><td><span :class="['badge',item.eventType === 'LOGIN' ? 'badge-green' : 'badge-gray']">{{ eventLabels[item.eventType] || item.eventType }}</span></td><td class="activity-user-id">{{ item.userId || '—' }}</td><td>{{ roleLabels[item.userRole] || item.userRole || '—' }}</td><td>{{ sourceLabels[item.source] || item.source || '—' }}</td></tr>
          </tbody>
        </table>
      </div>
      <div v-if="!eventsLoading && !eventsError" class="pagination activity-pagination">
        <span class="activity-record-total">共 {{ formatCount(events.total) }} 条</span>
        <button type="button" class="page-btn" aria-label="上一页记录" :disabled="events.page <= 1" @click="changePage(events.page - 1)"><i class="ti ti-chevron-left" /></button>
        <span>第 {{ events.page }} / {{ events.totalPages }} 页</span>
        <button type="button" class="page-btn" aria-label="下一页记录" :disabled="events.page >= events.totalPages" @click="changePage(events.page + 1)"><i class="ti ti-chevron-right" /></button>
        <PageJump :current="events.page" :total="events.totalPages" @change="changePage" />
      </div>
    </section>
  </section>
</template>

<script setup>
import { computed, onBeforeUnmount, onMounted, reactive, ref } from 'vue'
import { apiJson, getToken } from '@/lib/api'
import PageJump from '@/components/PageJump.vue'
import { activityCsv, activityRangeStartsBeforeCollection, adminActivityLaunchRange, adminActivityRange, buildActivityQuery, normalizeActivityPage, normalizeActivitySummary } from '@/lib/adminActivity.mjs'

const presets = [{ days:1, label:'今天' }, { days:7, label:'近 7 天' }, { days:30, label:'近 30 天' }]
const launchRange = ref(adminActivityLaunchRange())
const metrics = [
  { key:'visitCount', label:'访问次数', unit:'次' },
  { key:'visitorCount', label:'访问人数', unit:'人' },
  { key:'loginCount', label:'登录次数', unit:'次' },
  { key:'loginUserCount', label:'登录人数', unit:'人' },
]
const aiMetrics = [
  { key:'userCount', label:'使用人数', unit:'人' },
  { key:'sessionCount', label:'有效会话段', unit:'段' },
  { key:'roundCount', label:'对话轮次', unit:'轮' },
]
const aiStatuses = [
  { key:'completedRoundCount', label:'完成' },
  { key:'cancelledRoundCount', label:'取消' },
  { key:'failedRoundCount', label:'失败' },
  { key:'unfinishedRoundCount', label:'未完成' },
]
const eventLabels = { VISIT:'访问', LOGIN:'登录' }
const roleLabels = { NORMAL:'普通用户', ADMIN:'管理员', SUPERADMIN:'超级管理员' }
const sourceLabels = { WEB:'网页访问', SSO:'统一身份认证', MOCK:'模拟登录', LOG_IMPORT:'历史日志' }
const filters = reactive({ ...adminActivityRange(7), cohort:'STUDENT' })
const appliedFilters = ref({ ...filters })
const formError = ref('')
const summary = ref(null)
const summaryLoading = ref(false)
const summaryError = ref('')
const events = ref(normalizeActivityPage({ list:[], total:0, page:1, size:20, totalPages:1 }))
const eventsLoading = ref(false)
const eventsError = ref('')
const eventType = ref('')
const busy = computed(() => summaryLoading.value || eventsLoading.value)
const startsBeforeCollection = computed(() => activityRangeStartsBeforeCollection(summary.value))
let alive = true
let summaryRequest = 0
let eventsRequest = 0
let identityToken = getToken()

const formatCount = value => value == null ? '—' : Number(value).toLocaleString('zh-CN')
const formatTime = value => value ? String(value).replace('T', ' ').slice(0, 19) : '—'
const formatHistoryTime = value => value ? String(value).replace('T', ' ') : '未提供'
const formatHistoryCount = value => value == null ? '未留存' : formatCount(value)
const cohortLabel = value => ({ STUDENT:'学生端账号', ALL:'全部账号' }[value] || '未提供')

async function loadSummary() {
  const request = ++summaryRequest
  const token = getToken()
  summaryLoading.value = true; summaryError.value = ''; summary.value = null
  try {
    const query = buildActivityQuery(appliedFilters.value)
    const result = normalizeActivitySummary(await apiJson(`/admin/activity/summary?${query}`))
    if (alive && request === summaryRequest && token === getToken()) summary.value = result
  } catch (error) {
    if (alive && request === summaryRequest && token === getToken()) summaryError.value = error?.message || '统计加载失败，请重试'
  } finally {
    if (alive && request === summaryRequest && token === getToken()) summaryLoading.value = false
  }
}

async function loadEvents(page = 1) {
  const request = ++eventsRequest
  const token = getToken()
  eventsLoading.value = true; eventsError.value = ''
  try {
    const query = buildActivityQuery(appliedFilters.value, { eventType:eventType.value, page, size:20 })
    const result = normalizeActivityPage(await apiJson(`/admin/activity/events?${query}`))
    if (alive && request === eventsRequest && token === getToken()) events.value = result
  } catch (error) {
    if (alive && request === eventsRequest && token === getToken()) eventsError.value = error?.message || '记录加载失败，请重试'
  } finally {
    if (alive && request === eventsRequest && token === getToken()) eventsLoading.value = false
  }
}

function query() {
  try { buildActivityQuery(filters) } catch (error) { formError.value = error.message; return }
  formError.value = ''
  appliedFilters.value = { ...filters }
  return refresh()
}

function refresh() {
  return Promise.all([loadSummary(), loadEvents(1)])
}

function applyPreset(days) {
  Object.assign(filters, adminActivityRange(days))
  return query()
}

function applyLaunchRange() {
  launchRange.value = adminActivityLaunchRange()
  if (!launchRange.value) return
  Object.assign(filters, launchRange.value)
  return query()
}

function changeEventType() { return loadEvents(1) }
function changePage(page) {
  if (eventsLoading.value || page < 1 || page > events.value.totalPages || page === events.value.page) return
  return loadEvents(page)
}

function exportCsv() {
  if (!summary.value || summaryLoading.value) return
  const blob = new Blob([activityCsv(summary.value)], { type:'text/csv;charset=utf-8' })
  const url = URL.createObjectURL(blob)
  const link = document.createElement('a')
  link.href = url
  link.download = `使用统计-${summary.value.from}-${summary.value.to}.csv`
  link.click()
  setTimeout(() => URL.revokeObjectURL(url), 1000)
}

function authChanged(event) {
  if (event?.type === 'storage' && event.key && event.key !== 'fusion-career-token') return
  const token = getToken()
  if (token === identityToken) return
  identityToken = token; summaryRequest += 1; eventsRequest += 1
  summary.value = null
  events.value = normalizeActivityPage({ list:[], total:0, page:1, size:20, totalPages:1 })
  summaryLoading.value = false; eventsLoading.value = false
  summaryError.value = '登录身份已变化，请刷新统计'
  eventsError.value = '登录身份已变化，请刷新统计'
}

onMounted(() => {
  window.addEventListener('fusion-auth-change', authChanged)
  window.addEventListener('storage', authChanged)
  refresh()
})
onBeforeUnmount(() => {
  alive = false; summaryRequest += 1; eventsRequest += 1
  window.removeEventListener('fusion-auth-change', authChanged)
  window.removeEventListener('storage', authChanged)
})
</script>

<style scoped>
.admin-activity { min-width:0; }
.activity-heading { flex-wrap:wrap; }
.activity-filters { padding:1rem; margin-bottom:1rem; }
.activity-filter-fields { display:grid; grid-template-columns:minmax(155px,1fr) minmax(155px,1fr) minmax(150px,1fr) auto; gap:.75rem; align-items:end; }
.activity-filter-fields label { display:grid; gap:.4rem; min-width:0; font-size:.75rem; color:var(--ink-2); }
.activity-filter-fields .form-control { width:100%; min-width:0; }
.activity-presets { display:flex; flex-wrap:wrap; gap:.25rem; align-items:center; margin-top:.6rem; }
.activity-presets span { margin-left:auto; font-size:.7rem; color:var(--ink-3); }
.activity-error { color:var(--red); font-size:.8rem; }
.activity-filters .activity-error { margin-top:.5rem; }
.activity-stats { grid-template-columns:repeat(4,minmax(0,1fr)); margin-bottom:.75rem; }
.activity-stats .stat-num { overflow-wrap:anywhere; }
.activity-history-overview { padding:1rem; }
.activity-history-overview>div { display:flex; align-items:baseline; gap:.5rem; }
.activity-history-overview strong { font-size:1.7rem; font-variant-numeric:tabular-nums; }
.activity-history-overview span,.activity-history-overview p,.activity-history-note { font-size:.75rem; color:var(--ink-2); line-height:1.8; }
.activity-history-overview p { margin:.4rem 0 0; overflow-wrap:anywhere; }
.activity-history-note { margin:0; padding:.65rem 1rem; }
.activity-history-details>summary { padding:.85rem 1rem; font-size:.83rem; font-weight:500; cursor:pointer; }
.activity-history-details>summary:focus-visible { outline:2px solid var(--red); outline-offset:-2px; }
.activity-history-details[open]>summary { border-bottom:1px solid var(--border); }
.activity-history-overview+.activity-history-details { border-top:1px solid var(--border); }
.activity-history-login-table { min-width:1000px!important; }
.activity-history-entry-table { min-width:850px!important; }
.activity-collection-start { margin-top:-.25rem; }
.activity-collection-note { margin:0 0 .9rem; padding:.75rem 1rem; border-left:3px solid var(--gold); background:var(--bg-soft); color:var(--ink-2); font-size:.8rem; line-height:1.7; }
.activity-section-title { margin:1.2rem 0 .75rem; font-size:.95rem; font-weight:600; }
.activity-ai { min-width:0; }
.activity-ai-stats { grid-template-columns:repeat(3,minmax(0,1fr)); margin-bottom:.7rem; }
.activity-ai-stats .stat-num { overflow-wrap:anywhere; }
.activity-ai-status { display:grid; grid-template-columns:repeat(4,minmax(0,1fr)); gap:.5rem; margin:0 0 .75rem; padding:.9rem 1rem; border:1px solid var(--border); border-radius:var(--r-lg); background:var(--bg-card); }
.activity-ai-status>div { display:flex; align-items:baseline; justify-content:space-between; gap:.5rem; padding:0 .4rem; }
.activity-ai-status dt,.activity-ai-status dd span { font-size:.73rem; font-weight:400; color:var(--ink-3); }
.activity-ai-status dd { margin:0; font-size:1rem; font-weight:600; font-variant-numeric:tabular-nums; }
.activity-ai-daily>summary { padding:.9rem 1rem; font-size:.9rem; font-weight:600; cursor:pointer; }
.activity-ai-daily[open]>summary { border-bottom:1px solid var(--border); }
.activity-ai-daily>summary:focus-visible { outline:2px solid var(--red); outline-offset:-2px; }
.activity-ai-table { min-width:800px!important; }
.activity-context { display:flex; flex-wrap:wrap; gap:.4rem 1rem; color:var(--ink-3); font-size:.73rem; margin-bottom:1rem; }
.activity-context span { margin-left:auto; }
.activity-table-card { margin-bottom:1rem; overflow:hidden; }
.activity-table-heading { display:flex; align-items:center; justify-content:space-between; flex-wrap:wrap; gap:.6rem; padding:.9rem 1rem; border-bottom:1px solid var(--border); }
.activity-table-heading h2 { font-size:.9rem; font-weight:600; margin:0; }
.activity-table-scroll { width:100%; overflow:auto; }
.activity-table-scroll:focus-visible { outline:2px solid var(--red); outline-offset:-2px; }
.activity-table-scroll table { min-width:540px; font-variant-numeric:tabular-nums; }
.activity-table-scroll td { white-space:nowrap; }
.activity-events-table { min-width:700px!important; }
.activity-user-id { font-family:monospace; }
.activity-state { padding:1.3rem!important; text-align:center; color:var(--ink-3); }
.activity-state.activity-error { color:var(--red); margin-bottom:1rem; }
.activity-state .btn { margin-left:.6rem; }
.activity-event-filter { display:flex; align-items:center; gap:.5rem; color:var(--ink-2); font-size:.75rem; }
.activity-event-filter select { width:auto; min-width:110px; padding:.4rem .6rem; }
.activity-pagination { flex-wrap:wrap; gap:.5rem; padding:.75rem 1rem; border-top:1px solid var(--border); font-size:.75rem; color:var(--ink-3); }
.activity-record-total { margin-right:auto; }
@media(max-width:1000px) { .activity-filter-fields { grid-template-columns:repeat(2,minmax(0,1fr)); } }
@media(max-width:560px) {
  .activity-heading .page-hd-actions { width:100%; }
  .activity-heading .page-hd-actions .btn { flex:1; }
  .activity-stats { grid-template-columns:repeat(2,minmax(0,1fr)); gap:.6rem; }
  .activity-stats .stat-card { padding:.85rem; }
  .activity-ai-stats { gap:.5rem; }
  .activity-ai-stats .stat-card { padding:.75rem; }
  .activity-ai-stats .stat-label { font-size:.7rem; }
  .activity-ai-stats .stat-num { font-size:1.4rem; }
  .activity-ai-status { grid-template-columns:repeat(2,minmax(0,1fr)); gap:.6rem; }
  .activity-context { display:block; line-height:1.8; }
  .activity-context span { display:block; }
  .activity-presets span { width:100%; margin:.2rem 0 0; }
  .activity-pagination :deep(.page-jump) { flex-basis:100%; margin-left:0; }
}
</style>
