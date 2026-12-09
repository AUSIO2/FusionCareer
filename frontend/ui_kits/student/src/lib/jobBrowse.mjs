import { REGION_CITY_MAP } from './profilePreferences.mjs'
import {
  cityCodeForName,
  cityOptionForCode,
  normalizeCityCode,
  normalizeProvinceCode,
  provinceCodeForName,
  provinceOptionForCode,
} from './regionCodes.mjs'
import { JOB_TAGS } from './jobFeatures.mjs'

export const JOB_CATEGORIES = [
  { value: 'MEDIA', label: '新闻媒体' },
  { value: 'ENTERPRISE', label: '企业公司' },
  { value: 'GOVERNMENT', label: '党政机关' },
  { value: 'ACADEMIC', label: '学术教职' },
  { value: 'OTHER', label: '其他' },
]

export const RECRUIT_TYPES = [
  { value: 'BIG_INTERNSHIP', label: '大实习' },
  { value: 'SMALL_INTERNSHIP', label: '小实习' },
  { value: 'DAILY_INTERNSHIP', label: '日常实习' },
  { value: 'CAMPUS_RECRUITMENT', label: '应届招聘' },
]

export const DURATIONS = [
  { value: 'LESS_THAN_THREE_MONTHS', label: '3个月以内' },
  { value: 'THREE_TO_SIX_MONTHS', label: '3–6个月' },
  { value: 'MORE_THAN_SIX_MONTHS', label: '6个月以上' },
]

export const WEEKLY_DAYS = [
  { value: 'ONE_TO_TWO_DAYS', label: '1–2天' },
  { value: 'THREE_TO_FOUR_DAYS', label: '3–4天' },
  { value: 'FIVE_DAYS', label: '5天' },
]

export const WORK_MODES = [
  { value: 'HYBRID', label: '线上线下均可' },
  { value: 'OFFLINE', label: '线下' },
  { value: 'ONLINE', label: '线上' },
]

const FILTER_KEYS = [
  'keyword', 'province', 'provinceCode', 'city', 'cityCode',
  'category', 'recruit', 'duration', 'days', 'mode', 'tags',
]
const QUERY_KEYS = [...FILTER_KEYS, 'sort', 'page']
const memorySnapshots = new Map()

const first = value => String((Array.isArray(value) ? value[0] : value) ?? '').trim()
const option = (value, choices) => choices.some(item => item.value === first(value)) ? first(value) : ''

function normalizeBrowseRegion(input) {
  const provinceOptions = Object.keys(REGION_CITY_MAP)
  const rawProvince = first(input.province)
  const requestedProvinceCode = normalizeProvinceCode(input.provinceCode)
  const namedProvinceCode = provinceCodeForName(rawProvince)
  const provinceCode = requestedProvinceCode || namedProvinceCode
  const province = provinceOptionForCode(provinceOptions, provinceCode)
  if (!province) return { province: '', provinceCode: '', city: '', cityCode: '' }

  const cityOptions = REGION_CITY_MAP[province] || []
  const rawCity = first(input.city)
  const requestedCityCode = normalizeCityCode(input.cityCode, provinceCode)
  const namedCityCode = cityCodeForName(rawCity, provinceCode)
  const city = cityOptions.includes(rawCity)
    ? rawCity
    : cityOptionForCode(cityOptions, requestedCityCode || namedCityCode, provinceCode)
  const cityCode = city
    ? cityCodeForName(city, provinceCode)
    : ''
  return { province, provinceCode, city, cityCode }
}

export function parsePageTarget(value, total) {
  if (value == null || String(value).trim() === '') return null
  const page = Number(value)
  const limit = Number(total)
  return Number.isSafeInteger(page) && page >= 1
    && Number.isSafeInteger(limit) && limit >= 1 && page <= limit
    ? page : null
}

export function normalizeBrowseState(input = {}) {
  const { province, provinceCode, city, cityCode } = normalizeBrowseRegion(input)
  const page = Number(first(input.page))
  const rawTags = Array.isArray(input.tags)
    ? input.tags.flatMap(value => String(value).split(','))
    : first(input.tags).split(',')
  const normalizedTags = rawTags.map(value => value.trim()).filter(Boolean)
  const recruit = option(input.recruit, RECRUIT_TYPES)
  const isInternship = recruit === 'BIG_INTERNSHIP' || recruit === 'SMALL_INTERNSHIP'
  return {
    keyword: first(input.keyword).slice(0, 200),
    province,
    provinceCode,
    city,
    cityCode,
    category: option(input.category, JOB_CATEGORIES),
    recruit,
    duration: isInternship ? option(input.duration, DURATIONS) : '',
    days: isInternship ? option(input.days, WEEKLY_DAYS) : '',
    mode: isInternship ? option(input.mode, WORK_MODES) : '',
    tags: JOB_TAGS.filter(item => normalizedTags.includes(item.value)).map(item => item.value),
    sort: first(input.sort) === 'deadline' ? 'deadline' : 'newest',
    page: Number.isSafeInteger(page) && page > 0 ? page : 1,
  }
}

export function hasBrowseQuery(query = {}) {
  return QUERY_KEYS.some(key => Object.hasOwn(query, key))
}

export function browseStateToQuery(input) {
  const state = normalizeBrowseState(input)
  const query = { sort: state.sort, page: String(state.page) }
  for (const key of FILTER_KEYS) {
    const value = key === 'tags' ? state.tags.join(',') : state[key]
    if (value) query[key] = value
  }
  return query
}

export function browseFilterKey(input) {
  const state = normalizeBrowseState(input)
  return JSON.stringify(FILTER_KEYS.map(key => state[key]))
}

export function sameBrowseState(left, right) {
  return JSON.stringify(browseStateToQuery(left)) === JSON.stringify(browseStateToQuery(right))
}

export function buildJobListParams(input, size = 10, { jobTagsEnabled = false } = {}) {
  const state = normalizeBrowseState(input)
  if (state.tags.length && jobTagsEnabled !== true) {
    throw new Error('选中的岗位标签暂不可用，请清除标签后重试')
  }
  const params = new URLSearchParams({
    page: String(state.page),
    size: String(size),
    sortBy: state.sort === 'deadline' ? 'DEADLINE' : 'NEWEST',
  })
  const fields = {
    keyword: 'keyword',
    province: 'workProvince',
    city: 'workCity',
    category: 'jobCategory',
    recruit: 'recruitType',
    duration: 'workPeriodType',
    days: 'workDurationType',
    mode: 'workMode',
  }
  for (const [key, field] of Object.entries(fields)) {
    if (state[key]) params.set(field, state[key])
  }
  if (state.provinceCode) params.set('provinceCode', state.provinceCode)
  if (state.cityCode) params.set('cityCode', state.cityCode)
  if (state.tags.length) params.set('jobTags', state.tags.join(','))
  return params
}

function snapshotKey(userId) {
  if (typeof userId === 'number' && !Number.isSafeInteger(userId)) return ''
  const id = first(userId)
  return id ? `fusion-career-browse:v1:${encodeURIComponent(id)}` : ''
}

function readSessionStorage(storage) {
  try {
    return storage === undefined ? globalThis.sessionStorage : storage
  } catch {
    return null
  }
}

export function saveBrowseSnapshot(state, scrollY, userId, storage) {
  const key = snapshotKey(userId)
  if (!key) return
  const position = Number(scrollY)
  const snapshot = {
    state: normalizeBrowseState(state),
    scrollY: Number.isFinite(position) ? Math.max(0, position) : 0,
  }
  memorySnapshots.set(key, snapshot)
  try {
    readSessionStorage(storage)?.setItem(key, JSON.stringify(snapshot))
  } catch {
    // URL and same-tab memory still preserve navigation state.
  }
}

export function readBrowseSnapshot(userId, storage) {
  const key = snapshotKey(userId)
  if (!key) return null
  let snapshot
  try {
    snapshot = JSON.parse(readSessionStorage(storage)?.getItem(key) || 'null')
  } catch {
    // Fall back to same-tab memory.
  }
  snapshot ||= memorySnapshots.get(key)
  if (!snapshot?.state) return null
  const scrollY = Number(snapshot.scrollY)
  return {
    state: normalizeBrowseState(snapshot.state),
    scrollY: Number.isFinite(scrollY) ? Math.max(0, scrollY) : 0,
  }
}
