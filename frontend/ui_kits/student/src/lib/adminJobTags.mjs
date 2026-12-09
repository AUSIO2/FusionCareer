export const JOB_TAG_POLICY_VERSION = 'fusioncareer-job-tags-v1'

export const ADMIN_JOB_TAG_OPTIONS = Object.freeze([
  Object.freeze({
    value: 'BIG_COMPANY',
    label: '大厂',
    description: '仅在符合当期人工审核规则时勾选',
  }),
  Object.freeze({
    value: 'COLLEGE_REFERRAL',
    label: '学院推荐',
    description: '仅在学院或就业中心明确确认时勾选',
  }),
])

const ALLOWED_JOB_TAGS = new Set(ADMIN_JOB_TAG_OPTIONS.map(readOption => readOption.value))
const MAX_POLICY_VERSION_CHARS = 64
const MAX_EVIDENCE_CHARS = 512

function codePointLength(readValue) {
  return [...String(readValue ?? '')].length
}

export function normalizeAdminJobTags(readTags) {
  if (!Array.isArray(readTags)) return []
  return [...new Set(readTags
    .map(readTag => String(readTag ?? '').trim())
    .filter(readTag => ALLOWED_JOB_TAGS.has(readTag)))]
    .sort((left, right) => left.localeCompare(right))
}

export function adminJobTagsChanged(readTags, readBaselineTags) {
  const readNext = normalizeAdminJobTags(readTags)
  const readBaseline = normalizeAdminJobTags(readBaselineTags)
  return readNext.length !== readBaseline.length
    || readNext.some((readTag, readIndex) => readTag !== readBaseline[readIndex])
}

/**
 * Build the governed tag mutation only for an explicit administrator change.
 * Omitted means retain, while an explicit empty array means clear existing tags.
 */
export function buildAdminJobTagPatch({
  enabled,
  tags,
  baselineTags,
  policyVersion = JOB_TAG_POLICY_VERSION,
  evidence,
  expectedUpdatedAt,
  creating = false,
} = {}) {
  if (!enabled) return {}
  const readTags = normalizeAdminJobTags(tags)
  const readChanged = creating
    ? readTags.length > 0
    : adminJobTagsChanged(readTags, baselineTags)
  if (!readChanged) return {}

  const readPolicyVersion = String(policyVersion ?? '').trim()
  if (!readPolicyVersion) throw new Error('标签规则版本不能为空')
  if (codePointLength(readPolicyVersion) > MAX_POLICY_VERSION_CHARS) {
    throw new Error(`标签规则版本最多 ${MAX_POLICY_VERSION_CHARS} 个字符`)
  }
  const readEvidence = String(evidence ?? '').trim()
  if (!readEvidence) throw new Error('请填写本次人工标签的核验依据')
  if (codePointLength(readEvidence) > MAX_EVIDENCE_CHARS) {
    throw new Error(`标签核验依据最多 ${MAX_EVIDENCE_CHARS} 个字符`)
  }
  if (!creating && !expectedUpdatedAt) {
    throw new Error('岗位版本已失效，请重新打开编辑页后再提交')
  }

  return {
    jobTags: readTags,
    jobTagPolicyVersion: readPolicyVersion,
    jobTagEvidence: readEvidence,
    ...(creating ? {} : { expectedUpdatedAt }),
  }
}

