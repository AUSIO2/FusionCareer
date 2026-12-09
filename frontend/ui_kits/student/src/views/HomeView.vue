<template>
  <div class="campus-background">
    <div class="campus-backdrop" aria-hidden="true" />
    <UserNavbar />

    <main class="page">
      <div class="wrap campus-glass">

        <!-- 推荐轮播 -->
        <div class="card card-p" style="margin-bottom:1rem">
          <div style="display:flex;align-items:center;justify-content:space-between;margin-bottom:.75rem">
            <div class="section-label">★ 学院本周推荐岗位</div>
            <div style="display:flex;gap:.25rem">
              <button class="btn btn-secondary btn-sm btn-icon" @click="slide(-1)"><i class="ti ti-chevron-left" /></button>
              <button class="btn btn-secondary btn-sm btn-icon" @click="slide(1)"><i class="ti ti-chevron-right" /></button>
            </div>
          </div>
          <div class="carousel-wrap">
            <div class="carousel-track" :style="{transform:`translateX(${offset}px)`}">
              <div v-for="j in featured" :key="j.id" class="carousel-card" @click="router.push('/job/'+j.id)">
                <div style="font-size:.7rem;color:var(--ink-2);margin-bottom:.25rem">{{ j.company }}</div>
                <div style="font-size:.833rem;font-weight:600;color:var(--ink);line-height:1.3">{{ j.title }}</div>
              </div>
            </div>
          </div>
        </div>

        <!-- 搜索栏 -->
        <div class="search-bar" style="margin-bottom:.875rem">
          <i class="ti ti-search" style="color:var(--ink-3)" />
          <input class="search-input" v-model="filters.keyword" maxlength="200" placeholder="搜索岗位、公司、行业关键词…" @keyup.enter="loadJobs" />
          <div class="search-sep" />
          <button class="btn btn-primary btn-sm" @click="loadJobs">搜索</button>
          <template v-if="jobCapabilities.favoritesReadEnabled">
            <div class="search-sep" />
            <RouterLink class="btn btn-secondary btn-sm favorites-link" to="/favorites">
              <i class="ti ti-heart" aria-hidden="true" />我的收藏
            </RouterLink>
          </template>
        </div>

        <!-- ══ 筛选面板 ══ -->
        <div class="filter-panel">

          <!-- 行 1：地区 ＋ 岗位类型 -->
          <div class="frow">
            <div class="fcell fcell-loc">
              <span class="flabel">地区</span>
              <RegionSelect
                v-model:province="filters.province"
                v-model:province-code="filters.provinceCode"
                v-model:city="filters.city"
                v-model:city-codes="selectedCityCodes"
                @change="loadJobs"
              />
            </div>

            <div class="fcell-div" />

            <div class="fcell fcell-grow">
              <span class="flabel">岗位类型</span>
              <div class="pill-group">
                <button v-for="t in JOB_CATEGORIES" :key="t.value"
                  :class="['pill', filters.category === t.value && 'active']"
                  @click="toggleFilter('category', t.value)">{{ t.label }}</button>
              </div>
            </div>
          </div>

          <!-- 行 2：招聘类型 -->
          <div class="frow frow-sep">
            <div class="fcell fcell-label-inline">
              <span class="flabel">招聘类型</span>
            </div>
            <div class="pill-group">
              <button v-for="t in RECRUIT_TYPES" :key="t.value"
                :class="['pill', filters.recruit === t.value && 'active']"
                @click="toggleFilter('recruit', t.value)">{{ t.label }}</button>
            </div>
          </div>

          <!-- 行 3：岗位标签（仅能力明确开放时展示） -->
          <div v-if="jobCapabilities.labelsPublicEnabled" class="frow frow-sep">
            <div class="fcell fcell-label-inline">
              <span class="flabel">岗位标签</span>
            </div>
            <div class="pill-group">
              <button v-for="tag in JOB_TAGS" :key="tag.value"
                :class="['pill', filters.tags.includes(tag.value) && 'active']"
                :aria-pressed="filters.tags.includes(tag.value)"
                @click="toggleTag(tag.value)">{{ tag.label }}</button>
            </div>
          </div>

          <!-- 二级（仅大实习 / 小实习） -->
          <Transition name="l2-fade">
            <div v-if="showL2" class="frow frow-l2">
              <div class="l2-block">
                <span class="flabel">时长</span>
                <select class="filter-select" v-model="filters.duration" @change="loadJobs">
                  <option value="">不限</option>
                  <option v-for="item in DURATIONS" :key="item.value" :value="item.value">{{ item.label }}</option>
                </select>
              </div>

              <div class="l2-vdiv" />

              <div class="l2-block">
                <span class="flabel">每周天数</span>
                <div class="pill-group">
                  <button v-for="item in WEEKLY_DAYS" :key="item.value"
                    :class="['pill pill-sm', filters.days === item.value && 'active']"
                    @click="toggleFilter('days', item.value)">{{ item.label }}</button>
                </div>
              </div>

              <div class="l2-vdiv" />

              <div class="l2-block">
                <span class="flabel">实习形式</span>
                <div class="pill-group">
                  <button v-for="item in WORK_MODES" :key="item.value"
                    :class="['pill pill-sm', filters.mode === item.value && 'active']"
                    @click="toggleFilter('mode', item.value)">{{ item.label }}</button>
                </div>
              </div>
            </div>
          </Transition>

          <!-- 已选 chips -->
          <div v-if="activeChips.length" class="chips-row">
            <span v-for="chip in activeChips" :key="chip.key" class="chip">
              {{ chip.label }}<button class="chip-x" @click="clearFilter(chip.key)">×</button>
            </span>
            <button v-if="activeChips.length > 1" class="chips-clear" @click="clearAll">清除全部</button>
          </div>

        </div><!-- /filter-panel -->

        <!-- 数量 + 排序 -->
        <div ref="listStartRef" class="list-bar">
          <span class="list-count">共 <strong>{{ total }}</strong> 个岗位</span>
          <JobSortControl :model-value="filters.sort" :options="PUBLIC_JOB_SORT_OPTIONS"
            aria-label="已发布岗位排序" @update:model-value="setSort" />
        </div>

        <!-- 加载 -->
        <div v-if="loading" style="text-align:center;padding:2rem;color:var(--ink-3)">加载中…</div>

        <div v-else-if="displayJobError" role="alert" style="text-align:center;padding:2rem;color:var(--ink-3)">
          <div style="margin-bottom:.75rem">{{ displayJobError }}</div>
          <button class="btn btn-secondary btn-sm" @click="retryJobs">重新加载</button>
        </div>

        <!-- 岗位列表 -->
        <div v-else style="display:flex;flex-direction:column;gap:.35rem">
          <article v-for="j in jobs" :key="j.id" class="job-card">
            <RouterLink class="job-card-main" :to="'/job/'+j.id">
              <JobCategoryIcon :category="j.category" />
              <div style="flex:1;min-width:0">
                <div style="display:flex;align-items:center;gap:.45rem;margin-bottom:.25rem;flex-wrap:wrap">
                  <span class="job-title">{{ j.title }}</span>
                  <span v-if="j.recruit" class="badge badge-gray">{{ j.recruit }}</span>
                </div>
                <div class="job-meta">
                  <span>{{ j.company }}</span>
                  <span>{{ j.city }}</span>
                  <span>{{ j.jobtype }}</span>
                </div>
                <div v-if="j.tags.length || j.l2tags.length" class="job-l2tags">
                  <span v-for="tag in j.tags" :key="tag.value" :class="['badge', tag.badgeClass]">{{ tag.label }}</span>
                  <span v-for="tag in j.l2tags" :key="tag" class="badge badge-gray">{{ tag }}</span>
                </div>
              </div>
            </RouterLink>
            <div class="job-card-actions">
              <span v-if="j.dl" class="job-dl">截止 {{ j.dl }}</span>
              <button v-if="jobCapabilities.favoritesReadEnabled" type="button"
                :class="['job-favorite-btn', j.favorited && 'active']"
                :aria-pressed="j.favorited"
                :aria-label="`${j.favorited ? '取消收藏' : '收藏岗位'}：${j.title}`"
                :title="jobCapabilities.favoritesWriteEnabled ? '' : '收藏暂不可修改'"
                :disabled="!jobCapabilities.favoritesWriteEnabled || favoriteBusyIds.includes(j.id)"
                @click="toggleJobFavorite(j)">
                <i :class="['ti', j.favorited ? 'ti-heart-filled' : 'ti-heart']" aria-hidden="true" />
                <span>{{ favoriteBusyIds.includes(j.id) ? '处理中…' : (j.favorited ? '已收藏' : '收藏') }}</span>
              </button>
            </div>
          </article>

          <div v-if="!jobs.length" style="text-align:center;padding:2.5rem;color:var(--ink-3);font-size:var(--fs-md)">
            暂无符合条件的岗位
          </div>
        </div>

        <!-- 分页 -->
        <div v-if="!loading && !displayJobError && jobs.length" class="pagination">
          <button class="page-btn" :disabled="filters.page === 1" aria-label="上一页" @click="goPage(filters.page - 1)">
            <i class="ti ti-chevron-left" />
          </button>
          <template v-for="item in paginationItems" :key="item">
            <span v-if="typeof item === 'string'" class="page-ellipsis">…</span>
            <button v-else :class="['page-btn', item === filters.page && 'active']"
              :aria-current="item === filters.page ? 'page' : undefined" @click="goPage(item)">{{ item }}</button>
          </template>
          <button class="page-btn" :disabled="filters.page === totalPages" aria-label="下一页" @click="goPage(filters.page + 1)">
            <i class="ti ti-chevron-right" />
          </button>
          <PageJump :current="filters.page" :total="totalPages" @change="goPage" />
        </div>

      </div>
    </main>
  </div>
</template>

<script setup>
import { ref, reactive, computed, watch, onMounted, onUnmounted, nextTick } from 'vue'
import { useRoute, useRouter, onBeforeRouteLeave } from 'vue-router'
import UserNavbar from '@/components/UserNavbar.vue'
import RegionSelect from '@/components/RegionSelect.vue'
import JobCategoryIcon from '@/components/JobCategoryIcon.vue'
import JobSortControl from '@/components/JobSortControl.vue'
import PageJump from '@/components/PageJump.vue'
import { apiJson, getToken } from '@/lib/api'
import { useToast } from '@/composables/useToast'
import { compactPages } from '@/lib/pagination.mjs'
import { formatCities } from '@/lib/jobRequirements.mjs'
import {
  DISABLED_JOB_CAPABILITIES,
  JOB_TAGS,
  loadJobCapabilities,
  normalizeJobId,
  readKnownJobTags,
  writeJobFavorite,
} from '@/lib/jobFeatures.mjs'
import {
  JOB_CATEGORIES, RECRUIT_TYPES, DURATIONS, WEEKLY_DAYS, WORK_MODES,
  normalizeBrowseState, browseFilterKey, hasBrowseQuery, browseStateToQuery,
  sameBrowseState, buildJobListParams, parsePageTarget,
  readBrowseSnapshot, saveBrowseSnapshot,
} from '@/lib/jobBrowse.mjs'

const router = useRouter()
const route = useRoute()
const toast = useToast()
const allowMockFallback = import.meta.env.DEV && import.meta.env.VITE_DISABLE_JOB_MOCK !== '1'
const filters = reactive(normalizeBrowseState())
const PUBLIC_JOB_SORT_OPTIONS = [
  { value:'newest', label:'最新发布', hint:'发布时间从新到旧' },
  { value:'deadline', label:'结束时间', hint:'投递结束时间从早到晚' },
]
const jobCapabilities = ref({ ...DISABLED_JOB_CAPABILITIES })
const favoriteBusyIds = ref([])
const selectedCityCodes = computed({
  get: () => filters.cityCode ? [filters.cityCode] : [],
  set: codes => { filters.cityCode = codes?.[0] || '' },
})
const offset = ref(0)
const listStartRef = ref(null)
const CARD_W = 208
const featured = ref([])
function slide(dir) {
  const min = -(Math.max(featured.value.length - 3, 0)) * CARD_W
  offset.value = Math.max(Math.min(offset.value - dir * CARD_W, 0), min)
}

async function fetchFeatured() {
  if (disposed || !ready) return
  const readRequestId = ++featuredRequestId
  const readToken = getToken()
  try {
    const readPage = await apiJson('/job/list?page=1&size=20&recommended=true')
    if (disposed || readRequestId !== featuredRequestId || getToken() !== readToken) return
    featured.value = (readPage?.list || readPage?.records || []).map(readJob => ({
      id: readJob.id,
      company: readJob.companyName,
      title: readJob.positionName,
    }))
  } catch {
    if (disposed || readRequestId !== featuredRequestId || getToken() !== readToken) return
    featured.value = allowMockFallback
      ? MOCK.filter(readJob => readJob.rec).map(readJob => ({
          id: readJob.id, company: readJob.company, title: readJob.title,
        }))
      : []
  }
  offset.value = 0
}

// ── 一级筛选 ──
const labelFor = (value, options) => options.find(item => item.value === value)?.label || ''

// 仅大实习/小实习展示二级
const showL2 = computed(() => filters.recruit === 'BIG_INTERNSHIP' || filters.recruit === 'SMALL_INTERNSHIP')

const JOB_CATEGORY_TO_API = {
  新闻媒体: 'MEDIA',
  企业公司: 'ENTERPRISE',
  党政机关: 'GOVERNMENT',
  学术教职: 'ACADEMIC',
  其他: 'OTHER',
}
const JOB_CATEGORY_LABEL = Object.fromEntries(
  Object.entries(JOB_CATEGORY_TO_API).map(([label, value]) => [value, label])
)

const PERIOD_LABEL = { LESS_THAN_THREE_MONTHS:'3个月以内', THREE_TO_SIX_MONTHS:'3–6个月', MORE_THAN_SIX_MONTHS:'6个月以上' }
const DAYS_LABEL = { ONE_TO_TWO_DAYS:'1–2天/周', THREE_TO_FOUR_DAYS:'3–4天/周', FIVE_DAYS:'5天/周' }

// ── Chips ──
const activeChips = computed(() => [
  { key:'province', label:filters.province },
  { key:'city', label:filters.city },
  { key:'category', label:labelFor(filters.category, JOB_CATEGORIES) },
  { key:'recruit', label:labelFor(filters.recruit, RECRUIT_TYPES) },
  { key:'duration', label:filters.duration ? `时长：${labelFor(filters.duration, DURATIONS)}` : '' },
  { key:'days', label:filters.days ? `${labelFor(filters.days, WEEKLY_DAYS)}/周` : '' },
  { key:'mode', label:labelFor(filters.mode, WORK_MODES) },
  ...filters.tags.map(tag => ({ key:`tag:${tag}`, label:labelFor(tag, JOB_TAGS) })),
].filter(chip => chip.label))

function toggleFilter(key, value) {
  filters[key] = filters[key] === value ? '' : value
  if (key === 'recruit' && !showL2.value) {
    filters.duration = ''
    filters.days = ''
    filters.mode = ''
  }
  loadJobs()
}

function toggleTag(tag) {
  if (!jobCapabilities.value.labelsPublicEnabled) return
  filters.tags = filters.tags.includes(tag)
    ? filters.tags.filter(value => value !== tag)
    : [...filters.tags, tag]
  loadJobs()
}

function clearFilter(key) {
  if (key.startsWith('tag:')) filters.tags = filters.tags.filter(tag => tag !== key.slice(4))
  else filters[key] = ''
  if (key === 'province') {
    filters.provinceCode = ''
    filters.city = ''
    filters.cityCode = ''
  }
  if (key === 'city') filters.cityCode = ''
  if (key === 'recruit') {
    filters.duration = ''
    filters.days = ''
    filters.mode = ''
  }
  loadJobs()
}

function clearAll() {
  Object.assign(filters, normalizeBrowseState({ sort: filters.sort }))
  loadJobs()
}

// ── List ──
const jobs       = ref([])
const total      = ref(0)
const pageSize   = 10
const loading    = ref(true)
const displayJobError = ref('')
const totalPages = computed(() => Math.max(1, Math.ceil(total.value / pageSize)))
const paginationItems = computed(() => compactPages(filters.page, totalPages.value))

function setSort(sort) {
  if (filters.sort === sort) return
  filters.sort = sort
  filters.page = 1
  restoreScroll = null
  loadJobs()
}
function goPage(value) {
  const nextPage = parsePageTarget(value, totalPages.value)
  if (nextPage == null || nextPage === filters.page) return
  filters.page = nextPage
  restoreScroll = null
  scrollToList = true
  loadJobs()
}
function fmtDate(s) { return s ? s.slice(5,10) : '' }

function recruitLabel(t) {
  const m = { BIG_INTERNSHIP:'大实习', SMALL_INTERNSHIP:'小实习', DAILY_INTERNSHIP:'日常实习', CAMPUS_RECRUITMENT:'应届招聘', CAMPUS_SCREENING:'应届招聘', OTHER:'' }
  return m[t] || ''
}

function workModeLabel(mode) {
  return { ONLINE:'线上', OFFLINE:'线下', HYBRID:'线上线下均可' }[mode] || ''
}

const MOCK = [
  { id:1,  abbr:'新', title:'新媒体编辑记者',        company:'新华社',         city:'上海', province:'上海', jobtype:'新闻媒体', recruit:'应届招聘', duration:'',         days:'',   salary:'',            mode:'',          dl:'07-01', pub:'05-20', rec:true  },
  { id:2,  abbr:'腾', title:'内容运营实习生',         company:'腾讯新闻',       city:'深圳', province:'广东', jobtype:'企业公司', recruit:'大实习',   duration:'3–6个月', days:'5天', salary:'150–200元/天',  mode:'线下',       dl:'07-10', pub:'05-14', rec:false },
  { id:3,  abbr:'字', title:'企业公关传播实习',       company:'字节跳动',       city:'上海', province:'上海', jobtype:'企业公司', recruit:'大实习',   duration:'3–6个月', days:'5天', salary:'200元/天以上',  mode:'线下',       dl:'07-15', pub:'05-13', rec:false },
  { id:4,  abbr:'澎', title:'数据新闻记者',           company:'澎湃新闻',       city:'上海', province:'上海', jobtype:'新闻媒体', recruit:'应届招聘', duration:'',         days:'',   salary:'',            mode:'',          dl:'06-20', pub:'05-12', rec:false },
  { id:5,  abbr:'人', title:'新媒体编辑（人民网）',   company:'人民日报社',     city:'北京', province:'北京', jobtype:'新闻媒体', recruit:'应届招聘', duration:'',         days:'',   salary:'',            mode:'',          dl:'07-01', pub:'05-18', rec:true  },
  { id:6,  abbr:'宣', title:'新闻宣传岗位',           company:'上海市委宣传部', city:'上海', province:'上海', jobtype:'党政机关', recruit:'应届招聘', duration:'',         days:'',   salary:'',            mode:'',          dl:'06-15', pub:'05-09', rec:false },
  { id:7,  abbr:'央', title:'融媒体内容策划',         company:'央视新闻',       city:'北京', province:'北京', jobtype:'新闻媒体', recruit:'应届招聘', duration:'',         days:'',   salary:'',            mode:'',          dl:'07-15', pub:'05-15', rec:true  },
  { id:8,  abbr:'财', title:'财经记者（校招）',       company:'财新传媒',       city:'上海', province:'上海', jobtype:'新闻媒体', recruit:'应届招聘', duration:'',         days:'',   salary:'',            mode:'',          dl:'08-01', pub:'05-10', rec:false },
  { id:9,  abbr:'复', title:'新闻传播学助理研究员',   company:'复旦大学',       city:'上海', province:'上海', jobtype:'学术教职', recruit:'应届招聘', duration:'',         days:'',   salary:'',            mode:'',          dl:'07-30', pub:'05-07', rec:false },
  { id:10, abbr:'界', title:'科技线记者实习',         company:'界面新闻',       city:'上海', province:'上海', jobtype:'新闻媒体', recruit:'日常实习', duration:'3个月以内', days:'1–2天', salary:'100–150元/天',  mode:'线下',       dl:'06-28', pub:'05-06', rec:false },
  { id:11, abbr:'彭', title:'彭博驻华实习记者',       company:'Bloomberg',      city:'北京', province:'北京', jobtype:'新闻媒体', recruit:'小实习',   duration:'3–6个月', days:'5天', salary:'200元/天以上',  mode:'线下',       dl:'07-20', pub:'05-04', rec:false },
  { id:12, abbr:'路', title:'路透社多媒体实习',       company:'Reuters',        city:'香港', province:'海外', jobtype:'新闻媒体', recruit:'小实习',   duration:'3–6个月', days:'3–4天', salary:'200元/天以上',  mode:'线上线下均可', dl:'08-15', pub:'05-02', rec:false },
]

let previousFilterKey = ''
let jobsRequestId = 0
let featuredRequestId = 0
let identityRequestId = 0
let owner = ''
let identityToken = ''
let ready = false
let disposed = false
let restoreScroll = null
let scrollToList = false
const favoriteMutationSequences = new Map()

function persistBrowseState(scrollY = window.scrollY) {
  if (!ready || disposed || route.path !== '/home' || getToken() !== identityToken) return
  saveBrowseSnapshot(filters, scrollY, owner)
  router.replace({ path: '/home', query: browseStateToQuery(filters) }).catch(() => {})
}

function restoreBrowseState() {
  const snapshot = readBrowseSnapshot(owner)
  const state = hasBrowseQuery(route.query)
    ? normalizeBrowseState(route.query)
    : snapshot?.state || normalizeBrowseState()
  Object.assign(filters, state)
  previousFilterKey = browseFilterKey(filters)
  restoreScroll = snapshot && sameBrowseState(state, snapshot.state) ? snapshot.scrollY : null
}

function mapJob(j) {
  const id = normalizeJobId(j?.id)
  if (!id) throw new Error('岗位数据缺少有效编号')
  return {
    id,
    category: j.jobCategory || 'OTHER',
    title: j.positionName,
    company: j.companyName,
    city: formatCities(j),
    province: j.workProvince || '',
    jobtype: JOB_CATEGORY_LABEL[j.jobCategory] || '其他',
    recruit: recruitLabel(j.recruitType),
    duration: j.workPeriodType || '',
    days: j.workDurationType || '',
    salary: j.salaryDisplay || '',
    mode: workModeLabel(j.workMode),
    dl: fmtDate(j.applicationDeadline),
    pub: (j.createdAt && String(j.createdAt).slice(0, 10)) || '',
    rec: false,
    favorited: jobCapabilities.value.favoritesReadEnabled && j.favorited === true,
    tags: jobCapabilities.value.labelsPublicEnabled ? readKnownJobTags(j) : [],
    l2tags: [PERIOD_LABEL[j.workPeriodType], DAYS_LABEL[j.workDurationType], j.salaryDisplay, workModeLabel(j.workMode)].filter(Boolean),
  }
}

function loadMockJobs() {
  let fallback = [...MOCK]
  if (filters.keyword) fallback = fallback.filter(job => job.title.includes(filters.keyword) || job.company.includes(filters.keyword))
  if (filters.city) fallback = fallback.filter(job => job.city === filters.city)
  else if (filters.province) fallback = fallback.filter(job => job.province === filters.province)
  if (filters.category) fallback = fallback.filter(job => job.jobtype === labelFor(filters.category, JOB_CATEGORIES))
  if (filters.recruit) fallback = fallback.filter(job => job.recruit === labelFor(filters.recruit, RECRUIT_TYPES))
  if (filters.duration) fallback = fallback.filter(job => job.duration === labelFor(filters.duration, DURATIONS))
  if (filters.days) fallback = fallback.filter(job => job.days === labelFor(filters.days, WEEKLY_DAYS))
  if (filters.mode) fallback = fallback.filter(job => job.mode === labelFor(filters.mode, WORK_MODES))
  if (filters.sort === 'deadline') fallback.sort((left, right) => left.dl.localeCompare(right.dl))
  else fallback.sort((left, right) => right.pub.localeCompare(left.pub))
  total.value = fallback.length
  const start = (filters.page - 1) * pageSize
  jobs.value = fallback.slice(start, start + pageSize).map(job => ({
    ...job,
    id: String(job.id),
    category: JOB_CATEGORY_TO_API[job.jobtype] || 'OTHER',
    favorited: false,
    tags: [],
    l2tags: [job.duration, job.days, job.salary, job.mode].filter(Boolean),
  }))
}

async function toggleJobFavorite(job) {
  const id = normalizeJobId(job?.id)
  if (!id || disposed || !jobCapabilities.value.favoritesWriteEnabled
      || favoriteBusyIds.value.includes(id) || getToken() !== identityToken) return
  const desired = job.favorited !== true
  const readToken = identityToken
  const sequence = (favoriteMutationSequences.get(id) || 0) + 1
  favoriteMutationSequences.set(id, sequence)
  favoriteBusyIds.value = [...favoriteBusyIds.value, id]
  try {
    await writeJobFavorite(apiJson, id, desired)
    if (disposed || getToken() !== readToken
        || favoriteMutationSequences.get(id) !== sequence) return
    const current = jobs.value.find(item => item.id === id)
    if (current) current.favorited = desired
    toast.success(desired ? '已加入收藏' : '已取消收藏')
  } catch (error) {
    if (!disposed && getToken() === readToken
        && favoriteMutationSequences.get(id) === sequence) {
      if (error?.code === 403 || error?.status === 403) {
        jobCapabilities.value = { ...jobCapabilities.value, favoritesWriteEnabled:false }
      }
      toast.error(error?.message || '收藏操作失败，请重试')
    }
  } finally {
    if (favoriteMutationSequences.get(id) === sequence) {
      favoriteBusyIds.value = favoriteBusyIds.value.filter(value => value !== id)
    }
  }
}

async function loadJobs() {
  if (!ready || disposed || route.path !== '/home') return
  if (getToken() !== identityToken) {
    ready = false
    jobCapabilities.value = { ...DISABLED_JOB_CAPABILITIES }
    favoriteBusyIds.value = []
    displayJobError.value = '登录身份已变化，请重新加载'
    loading.value = false
    return
  }
  Object.assign(filters, normalizeBrowseState(filters))
  const readFilterKey = browseFilterKey(filters)
  if (readFilterKey !== previousFilterKey) {
    filters.page = 1
    previousFilterKey = readFilterKey
    restoreScroll = null
  }
  const readRequestId = ++jobsRequestId
  loading.value = true
  displayJobError.value = ''
  persistBrowseState(restoreScroll ?? 0)
  try {
    const params = buildJobListParams(filters, pageSize, {
      jobTagsEnabled: jobCapabilities.value.labelsPublicEnabled,
    })
    const pageResult = await apiJson(`/job/list?${params}`)
    if (readRequestId !== jobsRequestId || disposed) return
    if (getToken() !== identityToken) throw new Error('登录身份已变化，请重新加载')
    const records = Array.isArray(pageResult?.list)
      ? pageResult.list
      : Array.isArray(pageResult?.records) ? pageResult.records : null
    const readTotal = Number(pageResult?.total ?? records?.length)
    if (!records || !Number.isSafeInteger(readTotal) || readTotal < 0) {
      throw new Error('岗位数据格式异常，请稍后重试')
    }
    total.value = readTotal
    if (filters.page > totalPages.value) {
      filters.page = totalPages.value
      persistBrowseState(0)
      await loadJobs()
      return
    }
    jobs.value = records.map(mapJob)
    await nextTick()
    if (readRequestId !== jobsRequestId || disposed || getToken() !== identityToken) return
    if (restoreScroll != null) {
      window.scrollTo({ top: restoreScroll })
      restoreScroll = null
    } else if (scrollToList) {
      listStartRef.value?.scrollIntoView({ block: 'start' })
      scrollToList = false
    }
  } catch (error) {
    if (readRequestId !== jobsRequestId || disposed) return
    if (getToken() !== identityToken) {
      ready = false
      displayJobError.value = '登录身份已变化，请重新加载'
      jobs.value = []
      total.value = 0
      return
    }
    if (!allowMockFallback) {
      displayJobError.value = error?.message || '加载岗位失败'
      jobs.value = []
      total.value = 0
      return
    }
    loadMockJobs()
  } finally {
    if (!disposed && readRequestId === jobsRequestId) loading.value = false
  }
}

async function initialize() {
  if (disposed) return
  const readIdentityRequest = ++identityRequestId
  const readToken = getToken()
  ++jobsRequestId
  ready = false
  jobCapabilities.value = { ...DISABLED_JOB_CAPABILITIES }
  favoriteBusyIds.value = []
  loading.value = true
  displayJobError.value = ''
  try {
    const user = await apiJson('/user/me')
    if (disposed || readIdentityRequest !== identityRequestId) return
    if (getToken() !== readToken) throw new Error('登录身份已变化，请重新加载')
    const readUserId = typeof user?.id === 'number' && !Number.isSafeInteger(user.id)
      ? user?.studentId : user?.id ?? user?.studentId
    owner = String(readUserId ?? '').trim()
    if (!owner) throw new Error('无法确认当前账号，请重新登录')
    identityToken = readToken
    const readCapabilities = await loadJobCapabilities(apiJson)
    if (disposed || readIdentityRequest !== identityRequestId) return
    if (getToken() !== readToken) throw new Error('登录身份已变化，请重新加载')
    jobCapabilities.value = readCapabilities
    restoreBrowseState()
    if (!readCapabilities.labelsPublicEnabled && filters.tags.length) {
      filters.tags = []
      previousFilterKey = browseFilterKey(filters)
      restoreScroll = null
    }
    ready = true
    await loadJobs()
    if (!disposed && readIdentityRequest === identityRequestId) fetchFeatured()
  } catch (error) {
    if (disposed || readIdentityRequest !== identityRequestId) return
    displayJobError.value = error?.message || '加载账户失败，请重试'
    loading.value = false
  }
}

function retryJobs() {
  if (ready) loadJobs()
  else initialize()
}

watch(() => route.query, query => {
  if (!ready || route.path !== '/home') return
  const state = normalizeBrowseState(query)
  if (!jobCapabilities.value.labelsPublicEnabled && state.tags.length) {
    state.tags = []
    router.replace({ path:'/home', query:browseStateToQuery(state) }).catch(() => {})
  }
  if (sameBrowseState(state, filters)) return
  Object.assign(filters, state)
  previousFilterKey = browseFilterKey(filters)
  restoreScroll = null
  loadJobs()
})

onBeforeRouteLeave(() => {
  if (ready && getToken() === identityToken) saveBrowseSnapshot(filters, window.scrollY, owner)
})

onMounted(() => {
  initialize()
  window.addEventListener('focus', fetchFeatured)
})
onUnmounted(() => {
  disposed = true
  ++identityRequestId
  ++jobsRequestId
  ++featuredRequestId
  window.removeEventListener('focus', fetchFeatured)
})
</script>

<style scoped>
/* ── Section label ── */
.section-label { font-size:.773rem; font-weight:600; color:var(--ink-2); letter-spacing:.02em; }

/* ── Sort ── */
.list-bar { display:flex; align-items:center; justify-content:space-between; margin-bottom:.6rem; scroll-margin-top:calc(var(--nav-h) + 1rem); }
.list-count { font-size:var(--fs-sm); color:var(--ink-3); }

/* ══ Filter Panel ══ */
.filter-panel {
  background: var(--bg-card);
  border: 1px solid var(--border);
  border-radius: var(--r-xl);
  box-shadow: var(--shadow-sm);
  overflow: hidden;
  margin-bottom: 1rem;
}

/* 通用行 */
.frow {
  display: flex;
  align-items: center;
  gap: 0;
  padding: .7rem 1.25rem;
}
.frow-sep {
  border-top: 1px solid var(--border);
}
.frow-l2 {
  border-top: 1px solid var(--border);
  background: var(--bg-soft);
  gap: 0;
  flex-wrap: wrap;
}

/* 地区列（固定宽度） */
.fcell-loc {
  display: flex;
  flex-direction: column;
  gap: .28rem;
  flex-shrink: 0;
}
/* 可伸展列 */
.fcell-grow {
  display: flex;
  flex-direction: column;
  gap: .28rem;
  flex: 1;
}
/* 行内标签（招聘类型行） */
.fcell-label-inline {
  flex-shrink: 0;
  margin-right: .75rem;
}

/* 竖分割线 */
.fcell-div {
  width: 1px; background: var(--border);
  align-self: stretch; margin: 0 1.1rem; flex-shrink: 0;
}

/* 标签 */
.flabel {
  font-size: .67rem; font-weight: 700; color: var(--ink-3);
  letter-spacing: .07em; text-transform: uppercase; white-space: nowrap;
  line-height: 1;
}

/* Pills */
.pill-group { display: flex; gap: .25rem; flex-wrap: wrap; align-items: center; }
.pill {
  padding: .25rem .75rem;
  border-radius: var(--r-full);
  font-size: .773rem; font-weight: 500;
  border: 1px solid var(--border-mid);
  background: transparent; color: var(--ink-2);
  transition: all var(--t); white-space: nowrap; cursor: pointer;
  line-height: 1.5;
}
.pill:hover { border-color: var(--red-border); background: var(--red-light); color: var(--red); }
.pill.active { background: var(--red); color: #fff; border-color: var(--red); box-shadow: 0 1px 4px rgba(155,35,53,.25); }
.pill-sm { padding: .2rem .65rem; font-size: .75rem; }

.filter-select {
  height: 30px; padding: 0 1.6rem 0 .65rem;
  border: 1px solid var(--border-mid); border-radius: var(--r-md);
  background: var(--bg-soft); color: var(--ink-2); font-size: .773rem;
  outline: none; appearance: none; cursor: pointer; font-family: var(--font-sans);
  background-image: url("data:image/svg+xml,%3Csvg xmlns='http://www.w3.org/2000/svg' width='12' height='12' viewBox='0 0 24 24' fill='none' stroke='%238C8880' stroke-width='2'%3E%3Cpath d='M6 9l6 6 6-6'/%3E%3C/svg%3E");
  background-repeat: no-repeat; background-position: right .5rem center;
  transition: all var(--t);
}
.filter-select:hover { background-color: var(--bg-card); border-color: var(--border-mid); }
.filter-select:focus { border-color: var(--red-border); color: var(--ink); outline: none; }

/* ── 二级 ── */
.l2-block {
  display: flex; flex-direction: column; gap: .28rem;
  padding: .65rem 1.25rem;
}
.l2-vdiv {
  width: 1px; background: var(--border);
  align-self: stretch; flex-shrink: 0;
}

/* L2 transition */
.l2-fade-enter-active { transition: opacity .22s ease, transform .22s ease; }
.l2-fade-leave-active { transition: opacity .15s ease; }
.l2-fade-enter-from   { opacity: 0; transform: translateY(-6px); }
.l2-fade-leave-to     { opacity: 0; }

/* ── Chips ── */
.chips-row {
  display: flex; align-items: center; gap: .3rem; flex-wrap: wrap;
  padding: .55rem 1.25rem;
  border-top: 1px solid var(--border);
  background: var(--bg-soft);
}
.chip {
  display: inline-flex; align-items: center; gap: .15rem;
  padding: .15rem .5rem .15rem .6rem;
  border-radius: var(--r-full); font-size: .7rem; font-weight: 500;
  background: var(--red-light); color: var(--red); border: 1px solid var(--red-border);
}
.chip-x {
  border: none; background: none; color: var(--red); opacity: .5;
  cursor: pointer; font-size: .9rem; padding: 0; line-height: 1;
  transition: opacity var(--t); margin-left: 1px;
}
.chip-x:hover { opacity: 1; }
.chips-clear {
  font-size: .7rem; color: var(--ink-3); border: none; background: none;
  cursor: pointer; text-decoration: underline; text-underline-offset: 2px;
  transition: color var(--t); padding: 0 .2rem; margin-left: .1rem;
}
.chips-clear:hover { color: var(--red); }

/* ── Job card ── */
.job-card {
  display:flex; align-items:center; gap:.875rem;
  background:var(--bg-card); border:1px solid var(--border);
  border-radius:var(--r-lg); padding:.75rem 1rem;
  color:inherit; transition:all var(--t);
}
.job-card:hover { box-shadow:var(--shadow-md); border-color:var(--border-mid); transform:translateY(-1px); }
.job-card-main {
  display:flex; align-items:center; gap:.875rem; flex:1; min-width:0;
  color:inherit; text-decoration:none;
}
.job-card-actions {
  display:flex; flex-direction:column; align-items:flex-end; gap:.45rem; flex-shrink:0;
}
.job-favorite-btn {
  display:inline-flex; align-items:center; gap:.3rem; min-height:30px; padding:.25rem .55rem;
  border:1px solid var(--border-mid); border-radius:var(--r-full);
  background:var(--bg-card); color:var(--ink-2); font-size:.7rem; white-space:nowrap;
  transition:all var(--t);
}
.job-favorite-btn.active,
.job-favorite-btn:hover:not(:disabled) { color:var(--red); border-color:var(--red-border); background:var(--red-light); }
.job-favorite-btn:disabled { opacity:.55; cursor:not-allowed; }
.job-favorite-btn:focus-visible { outline:3px solid var(--red-border); outline-offset:2px; }
.favorites-link { text-decoration:none; }
.job-logo {
  width:36px; height:36px; border-radius:var(--r-md); flex-shrink:0;
  background:var(--red-light); color:var(--red);
  font-size:var(--fs-xl); font-weight:700; font-family:var(--font-serif);
  display:flex; align-items:center; justify-content:center;
}
.job-title { font-size:.867rem; font-weight:600; color:var(--ink); }
.job-meta { display:flex; gap:.75rem; flex-wrap:wrap; }
.job-meta span { font-size:.75rem; color:var(--ink-2); }
.job-l2tags { display:flex; gap:.25rem; flex-wrap:wrap; margin-top:.25rem; }
.job-dl { font-size:.7rem; color:var(--ink-3); white-space:nowrap; flex-shrink:0; }
.page-btn:disabled { opacity:.4; cursor:not-allowed; }
.page-ellipsis { width:20px; text-align:center; color:var(--ink-3); }
@media (max-width:700px) {
  .job-card { align-items:flex-start; flex-wrap:wrap; }
  .job-card-main { flex-basis:100%; align-items:flex-start; }
  .job-card-actions { width:100%; flex-direction:row; align-items:center; justify-content:space-between; }
  .search-bar .favorites-link { flex:1 1 100%; }
  .search-bar .search-sep:last-of-type { display:none; }
}
</style>
