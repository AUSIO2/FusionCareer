function identifierKey(value) {
  return String(value ?? '').normalize('NFKC').replace(/\s+/gu, '').toLowerCase()
}

// Account identifiers remain useful, but must never stand in for a person's name.
export function normalizePersonName(value, studentId = '') {
  if (typeof value !== 'string') return ''
  const name = value.trim()
  const key = identifierKey(name)
  if (!key || key === 'null' || key === 'undefined' || /^\d+$/u.test(key)) return ''
  if (studentId != null && key === identifierKey(studentId)) return ''
  return name
}

export function personName(user, fallback = '未填写姓名') {
  return normalizePersonName(user?.realName, user?.studentId)
    || normalizePersonName(user?.username, user?.studentId)
    || fallback
}

export function personLabel(user) {
  const name = personName(user, '用户')
  const id = String(user?.studentId ?? '').trim()
  return id && !['null', 'undefined'].includes(identifierKey(id))
    ? `${name}（学工号：${id}）`
    : name
}
