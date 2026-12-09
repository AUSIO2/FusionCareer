<template>
  <section class="resume-advice-starter" aria-label="选择用于简历优化的简历">
    <div class="starter-title"><i class="ti ti-file-search" />针对当前岗位优化简历</div>
    <p>分析只生成修改建议，不会覆盖原简历或进行投递。</p>
    <div class="resume-sources">
      <label class="resume-source" :class="{ selected: source==='online' }">
        <input v-model="source" type="radio" value="online" :disabled="disabled || uploading" />
        <span><strong>我的在线简历</strong><small>个人中心简历正文</small></span>
      </label>
      <label class="resume-source" :class="{ selected: source==='file' }">
        <input v-model="source" type="radio" value="file" :disabled="disabled || uploading" />
        <span><strong>简历文件</strong><small>选择文件或上传</small></span>
      </label>
    </div>
    <div v-if="source==='file'" class="file-source-controls">
      <div class="resume-source-title">
        <strong>已上传的简历</strong>
        <button type="button" :disabled="disabled || loading || uploading" @click="loadFiles"><i class="ti ti-refresh" />刷新</button>
      </div>
      <div v-if="loading" class="resume-files-state" role="status"><i class="ti ti-loader-2" />正在加载简历…</div>
      <div v-else-if="files.length" class="resume-file-grid">
        <button v-for="file in files" :key="file.id" type="button"
          :class="['resume-file-card', selectedFileId===String(file.id) && 'selected']"
          :aria-pressed="selectedFileId===String(file.id)" :title="file.originalName"
          :disabled="disabled || uploading" @click="selectFile(file)">
          <span class="resume-file-icon"><i :class="['ti', resumeFileIconByName(file.originalName)]" /></span>
          <span class="resume-file-copy"><strong>{{ file.originalName || '简历文件' }}</strong><small>{{ fileMeta(file) }}</small></span>
          <i v-if="selectedFileId===String(file.id)" class="ti ti-circle-check-filled resume-selected-mark" />
        </button>
      </div>
      <div v-else class="resume-files-state"><i class="ti ti-file-off" />暂无简历文件</div>
      <button type="button" class="resume-upload" :disabled="disabled || loading || uploading" @click="fileInput?.click()">
        <span class="resume-upload-icon"><i :class="['ti', uploading ? 'ti-loader-2' : 'ti-cloud-upload']" /></span>
        <span><strong>{{ uploading ? '上传中…' : '上传新文件' }}</strong><small>PDF、DOCX、JPG、PNG，最大 20&nbsp;MB</small></span>
        <i class="ti ti-chevron-right" />
      </button>
      <p class="upload-storage-hint">新文件会保存到个人中心的简历附件中。</p>
      <input ref="fileInput" type="file" hidden accept=".pdf,.docx,.png,.jpg,.jpeg" @change="upload" />
    </div>
    <div v-if="error" class="starter-error" role="alert">{{ error }}</div>
    <button type="button" class="btn btn-primary analyze-button"
      :disabled="disabled || uploading || (source==='file' && (loading || !selectedFileId))" @click="submit">
      <i class="ti ti-file-search" />生成简历修改建议
    </button>
  </section>
</template>

<script setup>
import { onBeforeUnmount, onMounted, ref } from 'vue'
import { apiForm, getToken } from '@/lib/api'
import { loadResumeFileList, resumeFileIconByName, validateQuestionnaireUploadFile } from '@/composables/useQuestionnaireForm'

const props = defineProps({ disabled:Boolean })
const emit = defineEmits(['submit'])
const source = ref('online')
const files = ref([])
const selectedFileId = ref('')
const loading = ref(false)
const uploading = ref(false)
const error = ref('')
const fileInput = ref(null)
let loadSequence = 0, disposed = false

function fileMeta(file) {
  const extension = String(file.originalName || '').split('.').pop().toUpperCase()
  const bytes = Number(file.fileSize || file.size || 0)
  const size = bytes > 0 ? (bytes >= 1024 * 1024 ? (bytes / 1024 / 1024).toFixed(1) + ' MB' : Math.max(1, Math.round(bytes / 1024)) + ' KB') : ''
  return [extension, size].filter(Boolean).join(' · ')
}

function selectFile(file) {
  if (props.disabled || uploading.value) return
  selectedFileId.value = String(file.id)
  error.value = ''
}

async function loadFiles() {
  const sequence = ++loadSequence, token = getToken()
  loading.value = true
  error.value = ''
  try {
    const result = await loadResumeFileList()
    if (disposed || sequence !== loadSequence || token !== getToken()) return
    files.value = Array.isArray(result) ? result : []
    if (!files.value.some(file => String(file.id) === selectedFileId.value)) selectedFileId.value = ''
  } catch (readError) {
    if (!disposed && sequence === loadSequence && token === getToken()) error.value = readError?.message || '加载简历文件失败'
  } finally {
    if (!disposed && sequence === loadSequence) loading.value = false
  }
}

async function upload(event) {
  const file = event.target.files?.[0]
  event.target.value = ''
  if (!file || props.disabled || loading.value || uploading.value) return
  const readError = validateQuestionnaireUploadFile(file)
  if (readError) { error.value = readError; return }
  const form = new FormData(), token = getToken()
  form.append('file', file)
  uploading.value = true
  error.value = ''
  try {
    const result = await apiForm('/user/resume/file/upload?updateProfile=false', form)
    if (token !== getToken()) return
    window.dispatchEvent(new Event('personal-space-changed'))
    if (disposed) return
    const uploaded = result.file || result
    if (!uploaded.id) throw new Error('上传结果缺少文件信息，请刷新后重试')
    files.value = [uploaded, ...files.value.filter(item => String(item.id) !== String(uploaded.id))]
    source.value = 'file'
    selectedFileId.value = String(uploaded.id)
  } catch (readError) {
    if (!disposed && token === getToken()) error.value = readError?.message || '上传失败'
  } finally {
    if (!disposed) uploading.value = false
  }
}

function submit() {
  const usingFile = source.value === 'file'
  if (props.disabled || uploading.value || (usingFile && (loading.value || !selectedFileId.value))) return
  const fileIds = usingFile ? [selectedFileId.value] : []
  emit('submit', {
    content: usingFile ? '请针对当前岗位分析这份简历文件，给出修改建议。' : '请针对当前岗位分析我的在线简历，给出修改建议。',
    fileIds,
    interaction: { schemaVersion:1, type:'resume_advice', source:source.value, ...(usingFile ? { fileIds } : {}) },
  })
}

onMounted(loadFiles)
onBeforeUnmount(() => { disposed = true; loadSequence += 1 })
</script>

<style scoped>
.resume-advice-starter{padding:.9rem .85rem 1rem;background:var(--bg-soft);border:1px solid var(--border);border-radius:10px;display:grid;gap:.7rem;font-size:13px}
.starter-title{display:flex;align-items:center;gap:.4rem;color:var(--ink);font-size:14px;font-weight:600}.starter-title i{color:var(--red)}
.resume-advice-starter>p{margin:0;color:var(--ink-3);font-size:13px;line-height:1.55}
.resume-sources{display:grid;grid-template-columns:repeat(2,minmax(0,1fr));gap:.45rem}.resume-source{display:flex;align-items:flex-start;gap:.5rem;padding:.65rem;border:1px solid var(--border);border-radius:8px;background:#fff;cursor:pointer;min-width:0}
.resume-source.selected{border-color:var(--red-border);background:var(--red-light)}.resume-source input{margin-top:.2rem;accent-color:var(--red)}
.resume-source span{display:flex;flex-direction:column;gap:.15rem}.resume-source strong{font-size:13px;color:var(--ink)}.resume-source small{font-size:13px;color:var(--ink-3)}
.file-source-controls{display:grid;gap:.55rem;min-width:0}.resume-source-title{display:flex;align-items:center;justify-content:space-between;gap:.5rem}.resume-source-title strong{font-size:13px;color:var(--ink-2)}
.resume-source-title>button{display:flex;align-items:center;gap:.25rem;padding:.2rem;border:0;background:transparent;color:var(--ink-3);font-size:13px}
.resume-file-grid{display:grid;grid-template-columns:repeat(2,minmax(0,1fr));gap:.45rem}.resume-file-card{position:relative;display:grid;grid-template-columns:28px minmax(0,1fr) 14px;align-items:center;gap:.4rem;min-width:0;padding:.6rem .45rem;border:1px solid var(--border);border-radius:8px;background:white;text-align:left}
.resume-file-card.selected{border-color:var(--red);background:var(--red-light)}.resume-file-icon{width:28px;height:32px;display:grid;place-items:center;border-radius:6px;background:var(--bg-soft);color:var(--red);font-size:1.05rem}.resume-file-copy{min-width:0;display:flex;flex-direction:column;gap:.2rem}.resume-file-copy strong{overflow:hidden;text-overflow:ellipsis;white-space:nowrap;font-size:13px;color:var(--ink);font-weight:500}.resume-file-copy small{font-size:13px;color:var(--ink-3)}.resume-selected-mark{color:var(--red);font-size:14px}
.resume-files-state{display:flex;align-items:center;justify-content:center;gap:.45rem;min-height:62px;padding:.7rem;border:1px dashed var(--border-mid);border-radius:8px;color:var(--ink-3);font-size:13px}.resume-upload{display:grid;grid-template-columns:30px minmax(0,1fr) 14px;align-items:center;gap:.5rem;min-width:0;padding:.65rem;border:1px dashed var(--border-mid);border-radius:8px;background:#fff;text-align:left}.resume-upload-icon{display:grid;place-items:center;width:30px;height:32px;color:var(--red);font-size:1.2rem}.resume-upload>span:nth-child(2){display:flex;flex-direction:column;gap:.2rem;min-width:0}.resume-upload strong{font-size:13px;color:var(--ink)}.resume-upload small,.upload-storage-hint{font-size:13px;color:var(--ink-3);line-height:1.5}.upload-storage-hint{margin:0}.resume-upload>i{color:var(--ink-3)}
.starter-error{font-size:13px;color:var(--red);overflow-wrap:anywhere}.analyze-button{width:100%;justify-content:center;margin-top:.2rem;min-height:40px;font-size:13px}
.resume-advice-starter button:disabled{opacity:.5;cursor:default}.resume-advice-starter button:focus-visible{outline:2px solid var(--red);outline-offset:2px}
@media(max-width:760px){.resume-file-grid,.resume-sources{grid-template-columns:1fr}.resume-advice-starter{padding:.85rem .75rem 1rem}}
</style>
