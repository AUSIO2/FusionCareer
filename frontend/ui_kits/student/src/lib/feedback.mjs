export const FEEDBACK_CATEGORIES = Object.freeze([
  { value:'FEATURE_SUGGESTION', label:'功能建议' },
  { value:'JOB_INFORMATION_ERROR', label:'岗位信息错误' },
  { value:'SYSTEM_PROBLEM', label:'系统故障' },
  { value:'ACCOUNT_PROBLEM', label:'账号问题' },
  { value:'ADMIN_CONSOLE_PROBLEM', label:'管理后台问题', adminOnly:true },
  { value:'OTHER', label:'其他' },
])

export const FEEDBACK_STATUSES = Object.freeze([
  { value:'PENDING', label:'待处理' },
  { value:'PROCESSING', label:'处理中' },
  { value:'WAITING_USER', label:'等待补充' },
  { value:'RESOLVED', label:'已解决' },
  { value:'CLOSED', label:'已关闭' },
  { value:'REJECTED', label:'不予处理' },
  { value:'WITHDRAWN', label:'已撤回' },
])

export const FEEDBACK_PRIORITIES = Object.freeze([
  { value:'LOW', label:'低' },
  { value:'NORMAL', label:'普通' },
  { value:'HIGH', label:'高' },
  { value:'URGENT', label:'紧急' },
])

const CATEGORY_SET = new Set(FEEDBACK_CATEGORIES.map(item => item.value))
const STATUS_SET = new Set(FEEDBACK_STATUSES.map(item => item.value))
const PRIORITY_SET = new Set(FEEDBACK_PRIORITIES.map(item => item.value))

export function strictFeedbackCapabilities(value) {
  return Object.freeze({
    readEnabled:value?.readEnabled === true,
    writeEnabled:value?.readEnabled === true && value?.writeEnabled === true,
    adminEnabled:value?.readEnabled === true && value?.adminEnabled === true,
    attachmentsEnabled:value?.readEnabled === true && value?.writeEnabled === true
      && value?.attachmentsEnabled === true,
  })
}

export function feedbackLabel(options, value, fallback = '未知') {
  return options.find(item => item.value === value)?.label || fallback
}

export function normalizeFeedbackSummary(value) {
  if (!value || typeof value !== 'object') return null
  const id = typeof value.id === 'string' ? value.id : ''
  if (!/^\d+$/.test(id)) return null
  return {
    ...value,
    id,
    submitterUserId:typeof value.submitterUserId === 'string' ? value.submitterUserId : '',
    assigneeUserId:typeof value.assigneeUserId === 'string' ? value.assigneeUserId : '',
    category:CATEGORY_SET.has(value.category) ? value.category : 'OTHER',
    status:STATUS_SET.has(value.status) ? value.status : 'PENDING',
    priority:PRIORITY_SET.has(value.priority) ? value.priority : 'NORMAL',
    sourcePortal:value.sourcePortal === 'ADMIN_PORTAL' ? 'ADMIN_PORTAL' : 'USER_PORTAL',
    title:String(value.title || '').slice(0, 100),
    contentPreview:String(value.contentPreview || '').slice(0, 121),
    version:Number.isSafeInteger(Number(value.version)) && Number(value.version) >= 0
      ? Number(value.version) : 0,
    unreadCount:Number.isSafeInteger(Number(value.unreadCount)) && Number(value.unreadCount) > 0
      ? Number(value.unreadCount) : 0,
  }
}

export function normalizeFeedbackPage(value) {
  const page = Number(value?.page || 1)
  const size = Number(value?.size || 20)
  const total = Number(value?.total || 0)
  const totalPages = Number(value?.totalPages || 0)
  return {
    list:Array.isArray(value?.list) ? value.list.map(normalizeFeedbackSummary).filter(Boolean) : [],
    page:Number.isSafeInteger(page) && page > 0 ? page : 1,
    size:Number.isSafeInteger(size) && size > 0 ? size : 20,
    total:Number.isSafeInteger(total) && total >= 0 ? total : 0,
    totalPages:Number.isSafeInteger(totalPages) && totalPages >= 0 ? totalPages : 0,
  }
}

export function buildFeedbackQuery(filters = {}, page = 1, admin = false) {
  const params = new URLSearchParams({ page:String(Math.max(1, Number(page) || 1)), size:'20' })
  if (STATUS_SET.has(filters.status)) params.set('status', filters.status)
  if (!admin) return params
  if (CATEGORY_SET.has(filters.category)) params.set('category', filters.category)
  if (PRIORITY_SET.has(filters.priority)) params.set('priority', filters.priority)
  if (filters.sourcePortal === 'USER_PORTAL' || filters.sourcePortal === 'ADMIN_PORTAL') {
    params.set('sourcePortal', filters.sourcePortal)
  }
  const keyword = String(filters.keyword || '').trim().slice(0, 100)
  if (keyword) params.set('keyword', keyword)
  if (filters.onlyMine === true) params.set('onlyMine', 'true')
  return params
}

export function createFeedbackRequestId() {
  if (globalThis.crypto?.randomUUID) return globalThis.crypto.randomUUID()
  return `feedback_${Date.now().toString(36)}_${Math.random().toString(36).slice(2)}`
}

export function sanitizeFeedbackRoute(value) {
  const route = String(value || '')
  const query = route.indexOf('?')
  const cleaned = (query >= 0 ? route.slice(0, query) : route).slice(0, 256)
  return cleaned.startsWith('#/') || cleaned.startsWith('/') ? cleaned : ''
}

export function validateFeedbackFiles(files, attachmentsEnabled) {
  const list = Array.from(files || [])
  if (!list.length) return { ok:true, files:[] }
  if (!attachmentsEnabled) return { ok:false, message:'反馈截图功能暂未开放' }
  if (list.length > 3) return { ok:false, message:'最多上传 3 张截图' }
  let total = 0
  for (const file of list) {
    total += Number(file.size || 0)
    if (!['image/png','image/jpeg'].includes(file.type)) {
      return { ok:false, message:'截图仅支持 PNG、JPG 或 JPEG' }
    }
    if (!file.size || file.size > 5 * 1024 * 1024) {
      return { ok:false, message:'单张截图不能超过 5MB' }
    }
  }
  if (total > 10 * 1024 * 1024) return { ok:false, message:'截图总大小不能超过 10MB' }
  return { ok:true, files:list }
}
