export const DISABLED_JOB_CAPABILITIES = Object.freeze({
  favoritesReadEnabled: false,
  favoritesWriteEnabled: false,
  labelsAdminEnabled: false,
  labelsPublicEnabled: false,
})

export const JOB_TAGS = Object.freeze([
  Object.freeze({ value: 'BIG_COMPANY', label: '大厂', badgeClass: 'badge-blue' }),
  Object.freeze({ value: 'COLLEGE_REFERRAL', label: '学院内推', badgeClass: 'badge-gold' }),
])

const JOB_TAG_VALUES = new Set(JOB_TAGS.map(item => item.value))

/** Capability values are security gates: only the literal boolean true enables one. */
export function normalizeJobCapabilities(value) {
  const favoritesReadEnabled = value?.favoritesReadEnabled === true
  return {
    favoritesReadEnabled,
    favoritesWriteEnabled: favoritesReadEnabled && value?.favoritesWriteEnabled === true,
    labelsAdminEnabled: value?.labelsAdminEnabled === true,
    labelsPublicEnabled: value?.labelsPublicEnabled === true,
  }
}

/** A failed capability probe must leave every feature closed without blocking ordinary job browsing. */
export async function loadJobCapabilities(readJson) {
  try {
    return normalizeJobCapabilities(await readJson('/job/capabilities'))
  } catch {
    return normalizeJobCapabilities(null)
  }
}

export function normalizeJobId(value) {
  if (typeof value === 'number') {
    return Number.isSafeInteger(value) && value > 0 ? String(value) : ''
  }
  if (typeof value !== 'string') return ''
  const id = value.trim()
  return id && /^\d+$/.test(id) && !/^0+$/.test(id) ? id : ''
}

export function readKnownJobTags(job) {
  const values = Array.isArray(job?.jobTags) ? job.jobTags : []
  const selected = new Set(values.filter(value => JOB_TAG_VALUES.has(value)))
  return JOB_TAGS.filter(item => selected.has(item.value))
}

export function normalizeFavoritePage(value) {
  if (value == null || typeof value !== 'object' || Array.isArray(value)) {
    throw new Error('收藏数据格式异常，请稍后重试')
  }
  if (!Array.isArray(value.list)) {
    throw new Error('收藏数据格式异常，请稍后重试')
  }
  const total = Number(value.total)
  const page = Number(value.page)
  const size = Number(value.size)
  const totalPages = Number(value.totalPages)
  if (!Number.isSafeInteger(total) || total < 0
      || !Number.isSafeInteger(page) || page < 1
      || !Number.isSafeInteger(size) || size < 1
      || !Number.isSafeInteger(totalPages) || totalPages < 0) {
    throw new Error('收藏分页数据格式异常，请稍后重试')
  }
  return {
    list: value.list.map(normalizeFavoriteRecord),
    total,
    page,
    size,
    totalPages,
  }
}

export function normalizeFavoriteRecord(value) {
  if (value == null || typeof value !== 'object' || Array.isArray(value)) {
    throw new Error('收藏记录格式异常，请稍后重试')
  }
  const jobPostId = normalizeJobId(value.jobPostId)
  if (!jobPostId) throw new Error('收藏记录缺少有效岗位编号')

  // Tombstones never expose a stray job object, even if a malformed response includes one.
  const available = value.available === true
  let job = null
  if (available) {
    if (value.job == null || typeof value.job !== 'object' || Array.isArray(value.job)
        || normalizeJobId(value.job.id) !== jobPostId) {
      throw new Error('收藏岗位数据不一致，请稍后重试')
    }
    job = { ...value.job, id: jobPostId, favorited: true }
  }
  return {
    jobPostId,
    favoritedAt: typeof value.favoritedAt === 'string' ? value.favoritedAt : '',
    available: available && job != null,
    savedPositionName: typeof value.savedPositionName === 'string' ? value.savedPositionName : '',
    savedCompanyName: typeof value.savedCompanyName === 'string' ? value.savedCompanyName : '',
    job,
  }
}

export async function loadJobFavorites(readJson, page = 1, size = 20) {
  const readPage = Number(page)
  const readSize = Number(size)
  if (!Number.isSafeInteger(readPage) || readPage < 1
      || !Number.isSafeInteger(readSize) || readSize < 1 || readSize > 100) {
    throw new Error('收藏分页参数无效')
  }
  return normalizeFavoritePage(await readJson(`/job/favorites?page=${readPage}&size=${readSize}`))
}

export async function writeJobFavorite(readJson, jobId, favorited) {
  const id = normalizeJobId(jobId)
  if (!id) throw new Error('岗位编号无效，无法收藏')
  await readJson(`/job/favorites/${encodeURIComponent(id)}`, {
    method: favorited === true ? 'PUT' : 'DELETE',
  })
  return favorited === true
}
