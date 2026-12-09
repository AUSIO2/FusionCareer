const PARSE_FAILURE_STATUSES = new Set([
  'ALGORITHM_FAILED',
  'UPDATE_FAILED',
  // Kept for compatibility with the original resume parsing contract.
  'FAILED',
])

export function hasUnsavedFormDraft(current, snapshot) {
  return typeof snapshot === 'string'
    && snapshot.length > 0
    && JSON.stringify(current) !== snapshot
}

export function classifyResumeParseResult(result, updateRequested = true) {
  const status = String(result?.parseStatus || '').trim().toUpperCase()
  if (status === 'SUCCESS') return 'success'
  if (status === 'NO_FIELDS') return 'no-fields'
  if (PARSE_FAILURE_STATUSES.has(status)) return 'failure'
  if (!updateRequested && (!status || status === 'NOT_REQUESTED')) return 'uploaded'
  return 'failure'
}
