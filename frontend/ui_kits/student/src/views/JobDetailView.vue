<template>
  <div>
    <UserNavbar />
    <div class="wrap" style="padding-top:1.25rem;padding-bottom:2.5rem">
      <nav style="display:flex;align-items:center;gap:.4rem;font-size:.8rem;color:var(--ink-2);margin-bottom:1.1rem">
        <RouterLink :to="detailBack.to" style="color:var(--red);cursor:pointer">{{ detailBack.label }}</RouterLink>
        <i class="ti ti-chevron-right" style="font-size:.75rem"></i>
        <span v-if="job">{{ job.positionName }} · {{ job.companyName }}</span>
      </nav>
      <div v-if="loading" style="text-align:center;padding:4rem;color:var(--ink-3)">
        <i class="ti ti-loader-2" style="font-size:1.5rem"></i> 加载中…
      </div>
      <div v-else-if="displayJobError" role="alert" style="text-align:center;padding:4rem 0;color:var(--ink-3)">
        <div style="margin-bottom:.75rem">{{ displayJobError }}</div>
        <button class="btn btn-secondary btn-sm" @click="fetchJob">重新加载</button>
      </div>
      <div v-else-if="job" class="detail-layout">
        <div>
          <!-- 公司头部 -->
          <div class="card card-p" style="margin-bottom:1rem">
            <div class="detail-heading">
              <JobCategoryIcon :category="job.jobCategory" :size="52" />
              <div class="detail-heading-copy">
                <div style="font-size:1.15rem;font-weight:700;color:var(--ink);margin-bottom:.2rem">{{ job.positionName }}</div>
                <div style="font-size:.867rem;color:var(--ink-2)">{{ job.companyName }}</div>
                <div v-if="visibleJobTags.length" class="detail-job-tags">
                  <span v-for="tag in visibleJobTags" :key="tag.value" :class="['badge', tag.badgeClass]">{{ tag.label }}</span>
                </div>
              </div>
              <button v-if="jobCapabilities.favoritesReadEnabled" type="button"
                :class="['detail-favorite', job.favorited && 'active']"
                :aria-pressed="job.favorited === true"
                :aria-label="`${job.favorited ? '取消收藏' : '收藏岗位'}：${job.positionName}`"
                :title="jobCapabilities.favoritesWriteEnabled ? '' : '收藏暂不可修改'"
                :disabled="!jobCapabilities.favoritesWriteEnabled || favoriteBusy"
                @click="toggleCurrentFavorite">
                <i :class="['ti', job.favorited ? 'ti-heart-filled' : 'ti-heart']" aria-hidden="true" />
                {{ favoriteBusy ? '处理中…' : (job.favorited ? '已收藏' : '收藏岗位') }}
              </button>
            </div>
          </div>
          <!-- 基本信息 -->
          <div class="card card-p">
            <div class="ds-title"><i class="ti ti-info-circle"></i>基本信息</div>
            <div class="info-grid">
              <div v-if="cityLabel" class="info-item"><i class="ti ti-map-pin"></i>{{ cityLabel }}</div>
              <div v-if="job.salaryDisplay" class="info-item"><i class="ti ti-coin"></i>{{ job.salaryDisplay }}</div>
              <div v-if="job.workMode" class="info-item"><i class="ti ti-building"></i>{{ workModeLabel }}</div>
              <div v-if="job.workStartDate || job.workEndDate" class="info-item"><i class="ti ti-calendar-event"></i>工作日期 {{ workPeriod }}</div>
              <div v-if="job.recruitType" class="info-item"><i class="ti ti-users"></i>{{ recruitLabel }}</div>
            </div>
            <div class="divider"></div>
            <div v-if="job.jobDesc">
              <div class="ds-title"><i class="ti ti-file-description"></i>岗位描述</div>
              <p style="font-size:.833rem;color:var(--ink-2);line-height:1.8;white-space:pre-wrap">{{ job.jobDesc }}</p>
              <div class="divider"></div>
            </div>
            <div v-if="eduLabel || job.reqMajor || job.reqSkills || job.reqOther">
              <div class="ds-title"><i class="ti ti-checklist"></i>岗位要求</div>
              <ul style="padding-left:1.25rem">
                <li v-if="eduLabel" style="font-size:.833rem;color:var(--ink-2);line-height:1.9;list-style:disc">学历要求：{{ eduLabel }}</li>
                <li v-if="job.reqMajor"    style="font-size:.833rem;color:var(--ink-2);line-height:1.9;list-style:disc">专业要求：{{ job.reqMajor }}</li>
                <li v-if="job.reqSkills"   style="font-size:.833rem;color:var(--ink-2);line-height:1.9;list-style:disc">技能要求：{{ job.reqSkills }}</li>
                <li v-if="job.reqOther"    style="font-size:.833rem;color:var(--ink-2);line-height:1.9;list-style:disc">其他要求：{{ job.reqOther }}</li>
              </ul>
            </div>
          </div>
        </div>

        <!-- 投递侧边栏 -->
        <div class="apply-sidebar">
          <div class="card card-p">
            <div style="font-size:.867rem;font-weight:600;color:var(--ink);margin-bottom:1rem;display:flex;align-items:center;gap:.4rem">
              <i class="ti ti-send" style="color:var(--red)"></i> 简历投递
            </div>
            <div style="font-size:.773rem;color:var(--ink-2);margin-bottom:1rem;display:flex;align-items:center;gap:.4rem">
              <i class="ti ti-calendar-due" style="color:var(--ink-3)"></i>
              投递截止：{{ jobDeadline || '未设置' }}
            </div>
            <!-- 外部投递 -->
            <template v-if="job.sourceUrl">
              <div style="font-size:.75rem;color:var(--ink-3);margin-bottom:.75rem;line-height:1.5">
                <i class="ti ti-info-circle" style="vertical-align:-1px"></i> 该岗位通过官网投递，点击后将跳转至招聘平台
              </div>
              <a :href="job.sourceUrl" target="_blank" rel="noopener" class="btn btn-primary" style="width:100%;display:flex;align-items:center;justify-content:center;gap:.4rem;text-decoration:none">
                <i class="ti ti-external-link"></i> 前往官网投递
              </a>
            </template>
            <!-- 平台内投递 -->
            <template v-else>
              <div v-if="submitted" style="text-align:center;padding:.75rem 0">
                <i class="ti ti-circle-check" style="font-size:2rem;color:#1e6636;display:block;margin-bottom:.4rem"></i>
                <div style="font-size:.83rem;font-weight:600;color:var(--ink)">投递成功！</div>
                <div style="font-size:.75rem;color:var(--ink-3);margin-top:.25rem">学院老师将在审核后联系你</div>
              </div>
              <button v-else type="button" class="btn btn-primary" style="width:100%" @click="openApply">
                <i class="ti ti-send"></i> 立即投递
              </button>
            </template>
          </div>
        </div>
      </div>

      <div v-else style="text-align:center;padding:4rem 0;color:var(--ink-3)">
        <i class="ti ti-mood-sad" style="font-size:2rem;display:block;margin-bottom:.5rem"></i>
        岗位不存在或已下线
      </div>
    </div>

    <!-- 投递问卷 Modal -->
    <div v-if="showApply" class="modal-mask" @click.self="showApply=false">
      <div class="apply-modal">
        <div class="apply-modal-head">
          <div>
            <div style="font-weight:600;font-size:.95rem;color:var(--ink)">投递问卷</div>
            <div v-if="job" style="font-size:.75rem;color:var(--ink-3);margin-top:2px">{{ job.positionName }} · {{ job.companyName }}</div>
          </div>
          <button class="icon-btn" @click="showApply=false"><i class="ti ti-x"></i></button>
        </div>
        <div class="apply-modal-body">
          <div v-if="applyLoading" role="status" style="text-align:center;padding:1rem;color:var(--ink-3)">正在加载投递问卷…</div>
          <div v-for="(q, qi) in questions" :key="q.id" class="aq-item">
            <div class="aq-label">{{ qi+1 }}. {{ q.title }}<span v-if="q.required" style="color:var(--red)"> *</span></div>
            <input v-if="q.type==='TEXT'" class="form-control" v-model="answers[q.id]" :placeholder="q.placeholder || '请填写'" />
            <textarea v-else-if="q.type==='TEXTAREA'" class="form-control" style="min-height:80px" v-model="answers[q.id]" :placeholder="q.placeholder || '请填写'"></textarea>
            <div v-else-if="q.type==='RADIO'" style="display:flex;flex-wrap:wrap;gap:.4rem;margin-top:.35rem">
              <label v-for="opt in q.options" :key="opt" class="aq-opt" :class="{selected: answers[q.id]===opt}" @click="answers[q.id]=opt">
                <i :class="answers[q.id]===opt ? 'ti ti-circle-filled' : 'ti ti-circle'"></i>{{ opt }}
              </label>
            </div>
            <div v-else-if="q.type==='CHECKBOX'" style="display:flex;flex-wrap:wrap;gap:.4rem;margin-top:.35rem">
              <label v-for="opt in q.options" :key="opt" class="aq-opt" :class="{selected: (answers[q.id]||[]).includes(opt)}" @click="toggleCheck(q.id, opt)">
                <i :class="(answers[q.id]||[]).includes(opt) ? 'ti ti-checkbox' : 'ti ti-square'"></i>{{ opt }}
              </label>
            </div>
            <div v-else-if="q.type==='FILE_UPLOAD'" class="resume-picker">
              <div v-if="fileAnswers[q.id]" class="resume-picker-current">
                <i class="ti ti-file-check" style="color:#1e6636"></i>
                <span>{{ fileAnswers[q.id].name }}</span>
                <button type="button" class="resume-picker-clear" @click="clearFileAnswer(q.id)" title="取消选择"><i class="ti ti-x" /></button>
              </div>
              <div class="resume-picker-opts">
                <div class="resume-picker-section-label">从我的简历选择</div>
                <div v-for="r in resumeFiles" :key="r.id"
                  class="resume-picker-item"
                  :class="{ selected: fileAnswers[q.id]?.id === r.id }"
                  @click="pickResumeFile(q.id, r)"
                >
                  <i :class="['ti', resumeFileIcon(r)]" />
                  <span>{{ r.originalName }}</span>
                  <i v-if="fileAnswers[q.id]?.id === r.id" class="ti ti-circle-check-filled" style="color:var(--red);margin-left:auto" />
                </div>
                <div class="resume-picker-section-label" style="margin-top:.6rem">或上传本地文件（≤20MB）</div>
                <div class="resume-picker-item resume-picker-upload" @click="triggerFile(q.id)">
                  <input type="file" style="display:none" :ref="el => { fileRefs[q.id] = el }" accept=".pdf,.docx,.jpg,.jpeg,.png" @change="e => handleFile(q.id, e)" />
                  <i class="ti ti-cloud-upload" />
                  <span>点击上传（PDF / 图片）</span>
                </div>
              </div>
            </div>
          </div>
        </div>
        <div class="apply-modal-foot">
          <button class="btn btn-secondary btn-sm" @click="showApply=false">取消</button>
          <button type="button" class="btn btn-secondary btn-sm" :disabled="applyLoading || applySaving" @click="saveApplyDraft"><i class="ti ti-device-floppy"></i>存草稿</button>
          <button class="btn btn-primary btn-sm" :disabled="applyLoading || applySaving" @click="submitApply"><i class="ti ti-send"></i>确认投递</button>
        </div>
      </div>
    </div>
  </div>
</template>

<script setup>
import { ref, computed, onBeforeUnmount, watch } from 'vue'
import { useRoute } from 'vue-router'
import UserNavbar from '@/components/UserNavbar.vue'
import JobCategoryIcon from '@/components/JobCategoryIcon.vue'
import { useToast } from '@/composables/useToast'
import { apiJson, getToken } from '@/lib/api'
import { formatCities, formatEducation } from '@/lib/jobRequirements.mjs'
import {
  DISABLED_JOB_CAPABILITIES,
  loadJobCapabilities,
  normalizeJobId,
  readKnownJobTags,
  writeJobFavorite,
} from '@/lib/jobFeatures.mjs'
import {
  loadQuestionnaireBundle,
  loadMyAnswerRecord,
  loadResumeFileList,
  applyParsedToDetailForm,
  validateRequiredAnswers,
  submitQuestionnaire,
  saveDraftQuestionnaire,
  uploadQuestionnaireFile,
  validateQuestionnaireUploadFile,
  resumeFileIconByName,
} from '@/composables/useQuestionnaireForm'

function resumeFileIcon(r) {
  return resumeFileIconByName(r?.originalName)
}

const route = useRoute()
const toast = useToast()
const allowMockFallback = import.meta.env.DEV && import.meta.env.VITE_DISABLE_JOB_MOCK !== '1'

const job = ref(null)
const jobCapabilities = ref({ ...DISABLED_JOB_CAPABILITIES })
const favoriteBusy = ref(false)
const loading = ref(true)
const displayJobError = ref('')
const showApply = ref(false)
const submitted = ref(false)
const answers = ref({})
/** 文件题：questionId -> { id, name }（id 为 resume_file_id，提交进 answers JSON） */
const fileAnswers = ref({})
const fileRefs = {}
const resumeFiles = ref([])
const questions = ref([])
const questionnaireExpired = ref(false)
const questionnaireDeadline = ref('')
const applyLoading = ref(false)
const applySaving = ref(false)
let jobGeneration = 0, applyGeneration = 0, disposed = false

function jobContext() { return { id:String(route.params.id), generation:jobGeneration, token:getToken() } }
function isCurrentJob(context) {
  return !disposed && context.generation===jobGeneration
    && context.id===String(route.params.id) && context.token===getToken()
}
function isCurrentApply(context, generation) { return isCurrentJob(context) && String(job.value?.id)===context.id && generation===applyGeneration && showApply.value }

const MOCK = [
  { id: 1,  positionName: '新媒体编辑记者',      companyName: '新华社',     workCity: '上海', workEndDate: '2025-06-30', salaryDisplay: '面议',       workMode: 'OFFLINE', recruitType: 'CAMPUS_RECRUITMENT', sourceUrl: '',                           jobDesc: '负责新媒体平台日常内容编辑与发布，参与重大新闻报道策划，独立完成文字、图片、短视频等多形态内容生产。要求文字功底扎实，对新闻有热情，能适应快节奏工作环境。', reqEduLevel: 'ACADEMIC_MASTER',    reqMajor: '新闻传播学、中文',     reqSkills: '熟练使用各类新媒体工具，有校媒经历优先',       reqOther: '实习期不少于3个月，每周5天' },
  { id: 2,  positionName: '内容运营实习生',       companyName: '腾讯新闻',   workCity: '深圳', workEndDate: '2025-07-10', salaryDisplay: '200元/天',   workMode: 'OFFLINE', recruitType: 'BIG_INTERNSHIP',       sourceUrl: '',                           jobDesc: '协助内容团队进行选题策划、内容分发与用户运营，参与数据分析和竞品研究，支持日常运营工作。',                                                               reqEduLevel: 'UNDERGRADUATE',       reqMajor: '新闻、传播、中文、市场营销', reqSkills: '有一定数据分析能力，熟悉微信、微博等平台运营规则' },
  { id: 3,  positionName: '企业公关传播实习',     companyName: '字节跳动',   workCity: '上海', workEndDate: '2025-07-15', salaryDisplay: '250元/天',   workMode: 'HYBRID',  recruitType: 'DAILY_INTERNSHIP',     sourceUrl: 'https://job.bytedance.com/1', jobDesc: '协助企业公关团队处理媒体关系，参与品牌传播活动策划，撰写新闻稿和品牌故事，维护媒体资源库。',                                                               reqEduLevel: 'UNDERGRADUATE',       reqMajor: '新闻传播、公共关系、中文', reqSkills: '有媒体实习经历或校媒经验优先，英文读写能力良好' },
  { id: 4,  positionName: '数据新闻记者',         companyName: '澎湃新闻',   workCity: '上海', workEndDate: '2025-06-20', salaryDisplay: '面议',       workMode: 'OFFLINE', recruitType: 'CAMPUS_RECRUITMENT', sourceUrl: 'https://job.thepaper.cn/2',   jobDesc: '独立负责数据新闻选题挖掘与报道，熟练使用数据可视化工具，能将复杂数据转化为易读的新闻故事。',                                                               reqEduLevel: 'ACADEMIC_MASTER',    reqMajor: '新闻传播、统计学、计算机相关', reqSkills: 'Python/R数据分析，D3.js或Tableau等可视化工具' },
  { id: 5,  positionName: '新媒体编辑（人民网）', companyName: '人民日报社', workCity: '北京', workEndDate: '2025-07-01', salaryDisplay: '面议',       workMode: 'OFFLINE', recruitType: 'CAMPUS_RECRUITMENT', sourceUrl: '',                           jobDesc: '负责人民网新媒体平台内容编辑、策划与推送，参与重要议题报道，承担一定的采访任务。',                                                                         reqEduLevel: 'ACADEMIC_MASTER',    reqMajor: '新闻传播学',           reqSkills: '文字表达能力突出，政治敏锐度强',               reqOther: '党员优先' },
  { id: 7,  positionName: '融媒体内容策划',       companyName: '央视新闻',   workCity: '北京', workEndDate: '2025-07-15', salaryDisplay: '面议',       workMode: 'OFFLINE', recruitType: 'CAMPUS_RECRUITMENT', sourceUrl: '',                           jobDesc: '参与融媒体内容策划与制作，结合电视、网络、社交媒体等多平台特点，创作符合年轻受众口味的新闻产品。',                                                           reqEduLevel: 'ACADEMIC_MASTER',    reqMajor: '新闻传播、广播电视',   reqSkills: '有短视频制作或直播经验者优先' },
  { id: 8,  positionName: '财经记者（校招）',     companyName: '财新传媒',   workCity: '上海', workEndDate: '2025-08-01', salaryDisplay: '面议',       workMode: 'OFFLINE', recruitType: 'CAMPUS_RECRUITMENT', sourceUrl: '',                           jobDesc: '负责财经领域深度报道，包括宏观经济、资本市场、产业链等方向，具备较强的独立调查和分析能力。',                                                               reqEduLevel: 'ACADEMIC_MASTER',    reqMajor: '新闻传播、经济学、金融学', reqSkills: '英文能力强，有财经类实习经历优先' },
  { id: 9,  positionName: '深度报道记者',         companyName: '南方周末',   workCity: '广州', workEndDate: '2025-07-20', salaryDisplay: '面议',       workMode: 'OFFLINE', recruitType: 'CAMPUS_RECRUITMENT', sourceUrl: '',                           jobDesc: '聚焦社会议题的深度调查报道，具备强烈的新闻责任感和独立思考能力。',                                                                                         reqEduLevel: 'ACADEMIC_MASTER',    reqMajor: '新闻传播学、社会学',   reqSkills: '有调查报道经历者优先' },
  { id: 10, positionName: '科技线记者实习',       companyName: '界面新闻',   workCity: '上海', workEndDate: '2025-06-28', salaryDisplay: '180元/天',   workMode: 'HYBRID',  recruitType: 'DAILY_INTERNSHIP',     sourceUrl: '',                           jobDesc: '跟进科技行业动态，撰写科技公司报道和产品评测，维护科技领域信息源。',                                                                                       reqEduLevel: 'UNDERGRADUATE',       reqMajor: '新闻传播、计算机、理工科相关', reqSkills: '对科技行业有浓厚兴趣' },
  { id: 11, positionName: '视频新闻编辑',         companyName: '第一财经',   workCity: '上海', workEndDate: '2025-07-30', salaryDisplay: '面议',       workMode: 'OFFLINE', recruitType: 'CAMPUS_RECRUITMENT', sourceUrl: '',                           jobDesc: '负责财经视频内容的策划与制作，包括短视频脚本撰写、拍摄协调和后期剪辑。',                                                                                   reqEduLevel: 'UNDERGRADUATE',       reqMajor: '新闻传播、广播电视、数字媒体', reqSkills: 'Premiere/Final Cut等剪辑软件' },
  { id: 12, positionName: '政务新媒体运营实习',   companyName: '网易新闻',   workCity: '杭州', workEndDate: '2025-07-05', salaryDisplay: '200元/天',   workMode: 'OFFLINE', recruitType: 'SMALL_INTERNSHIP',     sourceUrl: '',                           jobDesc: '协助政务新媒体账号内容运营，包括选题策划、文案撰写和数据复盘。',                                                                                           reqEduLevel: 'UNDERGRADUATE',       reqMajor: '新闻传播、公共管理、中文', reqSkills: '文案能力强' },
  { id: 13, positionName: '国际传播编辑',         companyName: '光明日报',   workCity: '北京', workEndDate: '2025-08-10', salaryDisplay: '面议',       workMode: 'OFFLINE', recruitType: 'CAMPUS_RECRUITMENT', sourceUrl: '',                           jobDesc: '负责光明日报国际版及海外平台内容编辑，参与中国故事的对外传播。',                                                                                             reqEduLevel: 'ACADEMIC_MASTER',    reqMajor: '新闻传播、外语类',     reqSkills: '英文写作能力强，有海外学习/生活经历优先' },
]

const WORK_MODE_MAP = { ONLINE: '线上', OFFLINE: '线下', HYBRID: '线上线下均可' }
const RECRUIT_MAP = { BIG_INTERNSHIP: '大实习', SMALL_INTERNSHIP: '小实习', DAILY_INTERNSHIP: '日常实习', CAMPUS_RECRUITMENT: '应届生招聘', CAMPUS_SCREENING: '应届生摸排', OTHER: '其他' }

const workModeLabel = computed(() => (job.value ? (WORK_MODE_MAP[job.value.workMode] || '') : ''))
const detailBack = computed(() => {
  if (route.query.from !== 'favorites') return { to:'/home', label:'岗位列表' }
  const page = Number(Array.isArray(route.query.page) ? route.query.page[0] : route.query.page)
  const query = { tab:'favorites' }
  if (Number.isSafeInteger(page) && page > 1) query.page = String(page)
  return { to:{ path:'/profile', query }, label:'我的收藏' }
})
const visibleJobTags = computed(() => jobCapabilities.value.labelsPublicEnabled
  ? readKnownJobTags(job.value) : [])
const cityLabel = computed(() => formatCities(job.value || {}))
const eduLabel = computed(() => formatEducation(job.value || {}))
const recruitLabel = computed(() => (job.value ? (RECRUIT_MAP[job.value.recruitType] || '') : ''))
const jobDeadline = computed(() => (job.value?.applicationDeadline || '').slice(0, 10))
const workPeriod = computed(() => {
  const start = (job.value?.workStartDate || '').slice(0, 10)
  const end = (job.value?.workEndDate || '').slice(0, 10)
  return [start, end].filter(Boolean).join(' 至 ')
})

async function toggleCurrentFavorite() {
  if (!job.value || favoriteBusy.value || !jobCapabilities.value.favoritesWriteEnabled) return
  const context = jobContext()
  const id = normalizeJobId(job.value.id)
  if (!id || id !== context.id) return
  const desired = job.value.favorited !== true
  favoriteBusy.value = true
  try {
    await writeJobFavorite(apiJson, id, desired)
    if (!isCurrentJob(context) || normalizeJobId(job.value?.id) !== id) return
    job.value.favorited = desired
    toast.success(desired ? '已加入收藏' : '已取消收藏')
  } catch (error) {
    if (isCurrentJob(context)) {
      if (error?.code === 403 || error?.status === 403) {
        jobCapabilities.value = { ...jobCapabilities.value, favoritesWriteEnabled:false }
      }
      toast.error(error?.message || '收藏操作失败，请重试')
    }
  } finally {
    if (isCurrentJob(context)) favoriteBusy.value = false
  }
}

function applyQuestionnaireMeta(data) {
  questionnaireExpired.value = !!data?.expired
  questionnaireDeadline.value = data?.questionnaireDeadline || ''
}

function openApply() {
  if (loading.value || String(job.value?.id) !== String(route.params.id)) return
  if (questionnaireExpired.value) {
    toast.error('问卷已截止，无法投递')
    return
  }
  showApply.value = true
}

const MOCK_QUESTIONS_FALLBACK = [
  { id: 1001, title: '姓名', type: 'TEXT', required: true, placeholder: '请填写真实姓名', options: [] },
  { id: 1002, title: '年级', type: 'RADIO', required: true, options: ['2021级', '2022级', '2023级', '2024级'] },
  { id: 1003, title: '期望实习时长', type: 'CHECKBOX', required: true, options: ['3个月以内', '3-6个月', '6个月以上'] },
  { id: 1004, title: '请简述您的相关经历', type: 'TEXTAREA', required: true, placeholder: '如：曾在XX媒体实习，负责……', options: [] },
  { id: 1005, title: '您对该岗位最感兴趣的方向', type: 'TEXTAREA', required: false, placeholder: '简要说明', options: [] },
  { id: 1006, title: '个人简历', type: 'FILE_UPLOAD', required: true, options: [] },
]

function resetApplyForm() {
  answers.value = {}
  fileAnswers.value = {}
}

async function loadResumeFiles(context, generation) {
  const files = await loadResumeFileList()
  if (isCurrentApply(context, generation)) resumeFiles.value = files
}

async function loadQuestions(context, generation) {
  try {
    const bundle = await loadQuestionnaireBundle(context.id)
    if (!isCurrentApply(context, generation)) return
    applyQuestionnaireMeta(bundle)
    questions.value = bundle.questions
  } catch (e) {
    if (!isCurrentApply(context, generation)) return
    if (allowMockFallback) {
      questions.value = MOCK_QUESTIONS_FALLBACK
      questionnaireExpired.value = false
      questionnaireDeadline.value = ''
    } else {
      questions.value = []
      toast.error(e?.message || '加载问卷失败')
    }
  }
}

async function loadMyAnswer(context, generation) {
  const resp = await loadMyAnswerRecord(context.id)
  if (!isCurrentApply(context, generation)) return
  if (resp?.answers) {
    applyParsedToDetailForm(
      questions.value,
      resp.answers,
      resumeFiles.value,
      answers.value,
      fileAnswers.value
    )
  }
}

watch(showApply, async (open) => {
  const generation = ++applyGeneration, context = jobContext()
  applyLoading.value = false
  applySaving.value = false
  if (!open || !job.value?.id || job.value.sourceUrl || String(job.value.id)!==context.id) return
  if (questionnaireExpired.value) {
    showApply.value = false
    toast.error('问卷已截止，无法投递或修改')
    return
  }
  resetApplyForm()
  questions.value = []
  resumeFiles.value = []
  applyLoading.value = true
  try {
    await loadResumeFiles(context, generation)
    if (!isCurrentApply(context, generation)) return
    await loadQuestions(context, generation)
    if (!isCurrentApply(context, generation)) return
    await loadMyAnswer(context, generation)
  } catch (readError) {
    if (!isCurrentApply(context, generation)) return
    showApply.value = false
    toast.error(readError?.message || '加载投递失败')
  } finally {
    if (isCurrentApply(context, generation)) applyLoading.value = false
  }
})

function toggleCheck(qid, opt) {
  if (!answers.value[qid]) answers.value[qid] = []
  const idx = answers.value[qid].indexOf(opt)
  if (idx === -1) answers.value[qid].push(opt)
  else answers.value[qid].splice(idx, 1)
}

function triggerFile(qid) {
  fileRefs[qid]?.click?.()
}

function pickResumeFile(qid, r) {
  fileAnswers.value = { ...fileAnswers.value, [qid]: { id: r.id, name: r.originalName } }
}

function clearFileAnswer(qid) {
  const next = { ...fileAnswers.value }
  delete next[qid]
  fileAnswers.value = next
}

async function handleFile(qid, e) {
  const context = jobContext(), generation = applyGeneration
  const f = e.target.files?.[0]
  if (e.target) e.target.value = ''
  if (!f || !isCurrentApply(context, generation)) return
  const uploadErr = validateQuestionnaireUploadFile(f)
  if (uploadErr) {
    toast.error(uploadErr)
    return
  }
  try {
    const rf = await uploadQuestionnaireFile(f)
    if (!isCurrentApply(context, generation)) return
    fileAnswers.value = { ...fileAnswers.value, [qid]: { id: rf.id, name: rf.originalName } }
    toast.success('附件已上传')
  } catch (err) {
    if (!isCurrentApply(context, generation)) return
    toast.error(err?.message || '上传失败')
  }
}

async function saveApplyDraft() {
  if (applyLoading.value || applySaving.value) return
  const context = jobContext(), generation = applyGeneration
  if (!isCurrentApply(context, generation)) return
  if (!questions.value.length) {
    toast.error('该岗位暂无问卷题目')
    return
  }
  applySaving.value = true
  try {
    await saveDraftQuestionnaire(context.id, questions.value, answers.value, fileAnswers.value)
    if (!isCurrentApply(context, generation)) return
    showApply.value = false
    toast.success('草稿已保存')
  } catch (e) {
    if (!isCurrentApply(context, generation)) return
    toast.error(e?.message || '保存草稿失败')
  } finally {
    if (isCurrentApply(context, generation)) applySaving.value = false
  }
}

async function submitApply() {
  if (applyLoading.value || applySaving.value) return
  const context = jobContext(), generation = applyGeneration
  if (!isCurrentApply(context, generation)) return
  if (!questions.value.length) {
    toast.error('该岗位暂无问卷题目')
    return
  }
  const errMsg = validateRequiredAnswers(questions.value, answers.value, fileAnswers.value)
  if (errMsg) {
    toast.error(errMsg)
    return
  }
  applySaving.value = true
  try {
    await submitQuestionnaire(context.id, questions.value, answers.value, fileAnswers.value)
    if (!isCurrentApply(context, generation)) return
    showApply.value = false
    submitted.value = true
    toast.success('投递成功！')
  } catch (e) {
    if (!isCurrentApply(context, generation)) return
    toast.error(e?.message || '提交失败')
  } finally {
    if (isCurrentApply(context, generation)) applySaving.value = false
  }
}

async function fetchJob() {
  const context = { id:String(route.params.id), generation:++jobGeneration, token:getToken() }
  applyGeneration += 1
  loading.value = true
  displayJobError.value = ''
  job.value = null
  jobCapabilities.value = { ...DISABLED_JOB_CAPABILITIES }
  favoriteBusy.value = false
  showApply.value = false
  submitted.value = false
  applyLoading.value = false
  applySaving.value = false
  resetApplyForm()
  questions.value = []
  resumeFiles.value = []
  for (const key of Object.keys(fileRefs)) delete fileRefs[key]
  questionnaireExpired.value = false
  questionnaireDeadline.value = ''
  try {
    const [readJob, readCapabilities] = await Promise.all([
      apiJson(`/job/${context.id}`),
      loadJobCapabilities(apiJson),
    ])
    if (!isCurrentJob(context)) return
    const readJobId = normalizeJobId(readJob?.id)
    if (!readJobId || readJobId !== context.id) throw new Error('岗位数据格式异常，请稍后重试')
    jobCapabilities.value = readCapabilities
    job.value = {
      ...readJob,
      id: readJobId,
      favorited: readCapabilities.favoritesReadEnabled && readJob.favorited === true,
    }
    if (job.value && !job.value.sourceUrl) {
      try {
        const bundle = await loadQuestionnaireBundle(context.id)
        if (!isCurrentJob(context)) return
        applyQuestionnaireMeta(bundle)
      } catch (readError) {
        if (!isCurrentJob(context)) return
        questionnaireExpired.value = false
        questionnaireDeadline.value = job.value?.applicationDeadline || ''
        toast.error(readError?.message || '问卷信息加载失败')
      }
      try {
        const my = await loadMyAnswerRecord(context.id)
        if (!isCurrentJob(context)) return
        submitted.value =
          my?.submissionStatus === 'SUBMITTED' || my?.submissionStatus === 'REVIEWED'
      } catch (readError) {
        if (!isCurrentJob(context)) return
        submitted.value = false
        toast.error(readError?.message || '投递状态加载失败')
      }
    }
  } catch (e) {
    if (!isCurrentJob(context)) return
    const id = Number(context.id)
    job.value = null
    if (allowMockFallback) {
      job.value = MOCK.find(m => m.id === id) || null
    } else {
      displayJobError.value = e?.message || '岗位加载失败'
    }
  } finally {
    if (isCurrentJob(context)) loading.value = false
  }
}

watch(() => route.params.id, fetchJob, { immediate:true })
onBeforeUnmount(() => { disposed = true; jobGeneration += 1; applyGeneration += 1 })
</script>

<style scoped>
.detail-heading { display:flex; align-items:center; gap:1rem; }
.detail-heading-copy { flex:1; min-width:0; }
.detail-job-tags { display:flex; flex-wrap:wrap; gap:.35rem; margin-top:.45rem; }
.detail-favorite {
  min-height:36px; display:inline-flex; align-items:center; justify-content:center; gap:.35rem;
  margin-left:auto; padding:.35rem .7rem; flex-shrink:0;
  border:1px solid var(--border); border-radius:var(--r-full);
  color:var(--ink-2); background:var(--bg-card); font-size:.8rem;
  transition:all var(--t);
}
.detail-favorite:hover:not(:disabled),.detail-favorite.active {
  color:var(--red); border-color:var(--red-border); background:var(--red-light);
}
.detail-favorite:disabled { opacity:.55; cursor:not-allowed; }
.detail-favorite:focus-visible { outline:3px solid var(--red-border); outline-offset:2px; }
.detail-layout { display:grid; grid-template-columns:minmax(0,1fr) 295px; gap:1.5rem; align-items:start; }
.detail-layout > div { min-width:0; }
.apply-sidebar { position:sticky; top:calc(var(--nav-h) + 1rem); }
@media (max-width:760px) {
  .detail-heading { align-items:flex-start; flex-wrap:wrap; }
  .detail-heading-copy { flex:1 1 calc(100% - 70px); }
  .detail-favorite { width:100%; margin-left:0; }
  .detail-layout { grid-template-columns:minmax(0,1fr); }
  .apply-sidebar { position:static; }
}
.ds-title { font-size:.867rem; font-weight:600; color:var(--ink); margin-bottom:.65rem; display:flex; align-items:center; gap:.4rem; }
.ds-title i { color:var(--red); }
.info-grid { display:grid; grid-template-columns:1fr 1fr; gap:.4rem .75rem; margin-bottom:1rem; }
.info-item { display:flex; align-items:center; gap:.35rem; font-size:.8rem; color:var(--ink-2); }
.info-item i { color:var(--ink-3); font-size:13px; flex-shrink:0; }
.modal-mask { position:fixed; inset:0; background:rgba(28,26,24,.45); display:flex; align-items:center; justify-content:center; z-index:200; }
.apply-modal { background:var(--bg-card); border-radius:16px; width:min(560px,92vw); max-height:85vh; display:flex; flex-direction:column; box-shadow:0 16px 48px rgba(28,26,24,.18); }
.apply-modal-head { display:flex; align-items:center; justify-content:space-between; padding:.875rem 1.1rem; border-bottom:1px solid var(--border); flex-shrink:0; }
.apply-modal-body { flex:1; overflow-y:auto; padding:1rem 1.1rem; display:flex; flex-direction:column; gap:1rem; }
.apply-modal-foot { display:flex; justify-content:flex-end; gap:.5rem; padding:.75rem 1.1rem; border-top:1px solid var(--border); flex-shrink:0; }
.aq-item { display:flex; flex-direction:column; gap:.35rem; }
.aq-label { font-size:.8rem; font-weight:600; color:var(--ink-2); }
.aq-opt { display:inline-flex; align-items:center; gap:.3rem; padding:.25rem .65rem; border-radius:9999px; border:1px solid var(--border-mid); font-size:.78rem; color:var(--ink-2); cursor:pointer; transition:all .15s; }
.aq-opt.selected { background:var(--red-light); color:var(--red); border-color:var(--red-border); font-weight:500; }
.aq-opt i { font-size:12px; }
.aq-upload { display:flex; align-items:center; gap:.5rem; padding:.65rem .875rem; border:1.5px dashed var(--border-mid); border-radius:10px; cursor:pointer; }
.resume-picker { border:1px solid var(--border); border-radius:var(--r-lg); overflow:hidden; }
.resume-picker-current { display:flex; align-items:center; gap:.5rem; padding:.5rem .85rem; background:#f0faf3; border-bottom:1px solid var(--border); font-size:.8rem; color:var(--ink); }
.resume-picker-current span { flex:1; min-width:0; }
.resume-picker-clear { background:none; border:none; cursor:pointer; color:var(--ink-3); padding:2px 4px; border-radius:4px; line-height:1; }
.resume-picker-clear:hover { color:var(--red); }
.resume-picker-opts { padding:.6rem .75rem; display:flex; flex-direction:column; gap:.3rem; }
.resume-picker-section-label { font-size:.7rem; font-weight:600; color:var(--ink-3); letter-spacing:.04em; text-transform:uppercase; margin-bottom:.15rem; }
.resume-picker-item { display:flex; align-items:center; gap:.5rem; padding:.5rem .7rem; border:1px solid var(--border); border-radius:var(--r-md); font-size:.8rem; color:var(--ink-2); cursor:pointer; transition:all var(--t); }
.resume-picker-item:hover { border-color:var(--red-border); background:var(--red-light); color:var(--ink); }
.resume-picker-item.selected { border-color:var(--red-border); background:var(--red-light); color:var(--ink); }
.resume-picker-upload { border-style:dashed; color:var(--ink-3); }
.resume-picker-upload:hover { color:var(--red); }
.icon-btn { width:28px; height:28px; border-radius:6px; border:1px solid var(--border); background:var(--bg-card); color:var(--ink-3); display:inline-flex; align-items:center; justify-content:center; cursor:pointer; font-size:13px; }
</style>
