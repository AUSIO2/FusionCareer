import { JOB_CATEGORIES, RECRUIT_TYPES, normalizeBrowseState } from './jobBrowse.mjs'
import { REGION_CITY_MAP } from './profilePreferences.mjs'
import {
  cityCodeForName,
  cityOptionForCode,
  normalizeCityCode,
  normalizeProvinceCode,
  provinceCodeForName,
  provinceOptionForCode,
} from './regionCodes.mjs'

const STATUSES = ['', 'PUBLISHED', 'RECOMMENDED', 'OFFLINE', 'EXPIRED']
const EXTRA_RECRUIT_TYPES = [
  { value: 'CAMPUS_SCREENING', label: '应届生摸排' },
  { value: 'BOTH_INTERNSHIP', label: '大/小实习均可' },
  { value: 'OTHER', label: '其他' },
]

export const ADMIN_JOB_PROVINCES = {
  ...REGION_CITY_MAP,
  海外: ['东京', '纽约', '伦敦', '新加坡', '首尔', '巴黎', '悉尼'],
}

export const ADMIN_RECRUIT_TYPES = [
  ...RECRUIT_TYPES,
  ...EXTRA_RECRUIT_TYPES,
]

export const ADMIN_JOB_SORT_OPTIONS = [
  { value:'newest', label:'最新入库', hint:'入库时间从新到旧' },
  { value:'deadlineAsc', label:'截止日升序', hint:'投递截止日期从早到晚' },
  { value:'deadlineDesc', label:'截止日降序', hint:'投递截止日期从晚到早' },
]

export function normalizeAdminJobSort(value) {
  const readValue = first(value)
  return ADMIN_JOB_SORT_OPTIONS.some(option => option.value === readValue)
    ? readValue : 'newest'
}

// Keep the former draft API for existing callers; both views share one query contract.
export const DRAFT_JOB_SORT_OPTIONS = ADMIN_JOB_SORT_OPTIONS
export const normalizeDraftJobSort = normalizeAdminJobSort

export function buildAdminDraftListParams(keyword, sort, page = 1, size = 20) {
  return buildAdminJobListParams({ keyword, sort, status:'OFFLINE' }, page, size)
}

export function isMergedDuplicateRecycleReason(reason) {
  return /^重复岗位，已合并至岗位 \d+$/.test(String(reason ?? '').trim())
}

export function canRestoreRecycledJob(job = {}) {
  return job.restorable !== false && !isMergedDuplicateRecycleReason(job.recycleReason)
}

const first = value => String((Array.isArray(value) ? value[0] : value) ?? '').trim()
const option = (value, choices) => choices.some(item => item.value === first(value)) ? first(value) : ''

export function normalizeAdminJobFilters(input = {}) {
  const browse = normalizeBrowseState(input)
  const rawProvince = first(input.province)
  const provinceOptions = Object.keys(ADMIN_JOB_PROVINCES)
  const requestedProvinceCode = normalizeProvinceCode(input.provinceCode)
  const provinceCode = requestedProvinceCode || provinceCodeForName(rawProvince)
  const province = provinceOptionForCode(provinceOptions, provinceCode)
    || (Object.hasOwn(ADMIN_JOB_PROVINCES, rawProvince) ? rawProvince : '')
  const cityOptions = ADMIN_JOB_PROVINCES[province] || []
  const rawCity = first(input.city)
  const requestedCityCode = normalizeCityCode(input.cityCode, provinceCode)
  const namedCityCode = cityCodeForName(rawCity, provinceCode)
  const city = cityOptions.includes(rawCity)
    ? rawCity
    : cityOptionForCode(cityOptions, requestedCityCode || namedCityCode, provinceCode)
  const cityCode = city ? cityCodeForName(city, provinceCode) : ''
  return {
    keyword: browse.keyword,
    province,
    provinceCode: province ? provinceCode : '',
    city,
    cityCode,
    category: option(input.category, JOB_CATEGORIES),
    recruit: option(input.recruit, ADMIN_RECRUIT_TYPES),
    status: STATUSES.includes(first(input.status)) ? first(input.status) : '',
    sort: normalizeAdminJobSort(input.sort),
  }
}

export function buildAdminJobListParams(input, page = 1, size = 20) {
  const filters = normalizeAdminJobFilters(input)
  const params = new URLSearchParams({
    page: String(Number.isSafeInteger(page) && page > 0 ? page : 1),
    size: String(Number.isSafeInteger(size) && size > 0 ? size : 20),
    sortBy: filters.sort === 'deadlineAsc'
      ? 'DEADLINE' : filters.sort === 'deadlineDesc' ? 'DEADLINE_DESC' : 'NEWEST',
  })
  const fields = {
    keyword: 'keyword',
    province: 'workProvince',
    city: 'workCity',
    category: 'jobCategory',
    recruit: 'recruitType',
  }
  for (const [key, field] of Object.entries(fields)) {
    if (filters[key]) params.set(field, filters[key])
  }
  if (filters.keyword) params.set('fullText', 'true')
  if (filters.provinceCode) params.set('provinceCode', filters.provinceCode)
  if (filters.cityCode) params.set('cityCode', filters.cityCode)
  if (filters.status === 'RECOMMENDED') {
    params.set('status', 'PUBLISHED')
    params.set('recommended', 'true')
  } else if (filters.status) {
    params.set('status', filters.status)
  }
  return params
}
