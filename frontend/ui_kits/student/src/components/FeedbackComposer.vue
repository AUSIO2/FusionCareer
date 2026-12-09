<template>
  <form class="feedback-composer card" @submit.prevent="submitFeedback">
    <div class="feedback-form-grid">
      <label class="form-group">
        <span class="form-label">反馈类型 <span class="req">*</span></span>
        <select v-model="form.category" class="form-control" required>
          <option value="" disabled>请选择</option>
          <option v-for="item in availableCategories" :key="item.value" :value="item.value">{{ item.label }}</option>
        </select>
      </label>
      <label class="form-group">
        <span class="form-label">联系方式（可选）</span>
        <input v-model.trim="form.contact" class="form-control" maxlength="128" placeholder="邮箱或手机号，仅用于联系处理" />
      </label>
      <label class="form-group feedback-span-2">
        <span class="form-label">标题 <span class="req">*</span></span>
        <input v-model.trim="form.title" class="form-control" maxlength="100" required placeholder="请简要描述问题" />
        <span class="feedback-counter">{{ form.title.length }}/100</span>
      </label>
      <label class="form-group feedback-span-2">
        <span class="form-label">详细描述 <span class="req">*</span></span>
        <textarea v-model.trim="form.content" class="form-control feedback-content" maxlength="4000" required
          placeholder="请说明发生了什么、期望结果以及复现步骤。请勿填写密码等敏感信息。" />
        <span class="feedback-counter">{{ form.content.length }}/4000</span>
      </label>
    </div>

    <div v-if="capabilities.attachmentsEnabled" class="feedback-files">
      <div class="form-label">截图（可选，最多 3 张，每张不超过 5MB）</div>
      <input ref="fileInput" class="feedback-file-input" type="file" accept="image/png,image/jpeg" multiple
        aria-label="选择反馈截图" @change="selectFiles" />
      <div v-if="previews.length" class="feedback-preview-grid">
        <figure v-for="(preview,index) in previews" :key="preview.url" class="feedback-preview">
          <img :src="preview.url" :alt="preview.file.name" />
          <figcaption>{{ preview.file.name }}</figcaption>
          <button type="button" class="btn btn-ghost btn-sm" :aria-label="`移除截图 ${preview.file.name}`" @click="removeFile(index)">移除</button>
        </figure>
      </div>
    </div>

    <div class="feedback-submit-row">
      <span class="feedback-privacy"><i class="ti ti-shield-lock" />反馈仅提交者和管理员可见</span>
      <button class="btn btn-primary" type="submit" :disabled="submitting || !capabilities.writeEnabled">
        {{ submitting ? '提交中…' : '提交反馈' }}
      </button>
    </div>
  </form>
</template>

<script setup>
import { computed, onBeforeUnmount, reactive, ref } from 'vue'
import { apiForm } from '@/lib/api'
import { useToast } from '@/composables/useToast'
import {
  FEEDBACK_CATEGORIES,
  createFeedbackRequestId,
  sanitizeFeedbackRoute,
  validateFeedbackFiles,
} from '@/lib/feedback.mjs'

const props = defineProps({
  capabilities:{ type:Object, required:true },
  sourcePortal:{ type:String, default:'USER_PORTAL' },
  sourceModule:{ type:String, default:'' },
})
const emit = defineEmits(['submitted'])
const toast = useToast()
const form = reactive({ category:'', title:'', content:'', contact:'' })
const files = ref([])
const previews = ref([])
const fileInput = ref(null)
const submitting = ref(false)
let requestId = createFeedbackRequestId()

const availableCategories = computed(() => FEEDBACK_CATEGORIES.filter(item =>
  props.sourcePortal === 'ADMIN_PORTAL' || !item.adminOnly))

function releasePreviews() {
  previews.value.forEach(item => URL.revokeObjectURL(item.url))
  previews.value = []
}

function selectFiles(event) {
  const result = validateFeedbackFiles(event.target.files, props.capabilities.attachmentsEnabled)
  if (!result.ok) {
    toast.error(result.message)
    event.target.value = ''
    return
  }
  releasePreviews()
  files.value = result.files
  previews.value = result.files.map(file => ({ file, url:URL.createObjectURL(file) }))
}

function removeFile(index) {
  URL.revokeObjectURL(previews.value[index].url)
  files.value = files.value.filter((_,itemIndex) => itemIndex !== index)
  previews.value = previews.value.filter((_,itemIndex) => itemIndex !== index)
  if (fileInput.value) fileInput.value.value = ''
}

async function submitFeedback() {
  if (!props.capabilities.writeEnabled || submitting.value) return
  if (!form.category || !form.title.trim() || !form.content.trim()) {
    toast.error('请完整填写反馈类型、标题和详细描述')
    return
  }
  const validated = validateFeedbackFiles(files.value, props.capabilities.attachmentsEnabled)
  if (!validated.ok) { toast.error(validated.message); return }
  submitting.value = true
  try {
    const payload = {
      requestId,
      category:form.category,
      title:form.title.trim(),
      content:form.content.trim(),
      contact:form.contact.trim() || null,
      sourcePortal:props.sourcePortal,
      sourceModule:props.sourceModule || null,
      sourceRoute:sanitizeFeedbackRoute(location.hash || location.pathname),
    }
    const body = new FormData()
    body.append('payload', new Blob([JSON.stringify(payload)], { type:'application/json' }))
    validated.files.forEach(file => body.append('files', file, file.name))
    const created = await apiForm('/feedback', body)
    toast.success('反馈已提交，我们会尽快处理')
    form.category = ''; form.title = ''; form.content = ''; form.contact = ''
    files.value = []; releasePreviews()
    if (fileInput.value) fileInput.value.value = ''
    requestId = createFeedbackRequestId()
    emit('submitted', created)
  } catch (error) {
    toast.error(error?.message || '反馈提交失败，请稍后重试')
  } finally {
    submitting.value = false
  }
}

onBeforeUnmount(releasePreviews)
</script>

<style scoped>
.feedback-composer { padding:1.2rem; }
.feedback-form-grid { display:grid; grid-template-columns:1fr 1fr; gap:1rem; }
.feedback-span-2 { grid-column:1 / -1; }
.feedback-content { min-height:180px; resize:vertical; }
.feedback-counter { align-self:flex-end; font-size:.7rem; color:var(--ink-3); margin-top:.25rem; }
.feedback-files { margin-top:1rem; padding-top:1rem; border-top:1px solid var(--border); }
.feedback-file-input { margin-top:.5rem; }
.feedback-preview-grid { display:grid; grid-template-columns:repeat(3,minmax(0,1fr)); gap:.75rem; margin-top:.75rem; }
.feedback-preview { margin:0; padding:.55rem; border:1px solid var(--border); border-radius:var(--r-md); background:var(--bg-soft); }
.feedback-preview img { width:100%; height:110px; object-fit:cover; border-radius:var(--r-sm); }
.feedback-preview figcaption { overflow:hidden; text-overflow:ellipsis; white-space:nowrap; font-size:.72rem; margin:.35rem 0; }
.feedback-submit-row { display:flex; align-items:center; justify-content:space-between; gap:1rem; margin-top:1rem; }
.feedback-privacy { color:var(--ink-3); font-size:.75rem; }
@media (max-width:700px) {
  .feedback-form-grid { grid-template-columns:1fr; }
  .feedback-span-2 { grid-column:auto; }
  .feedback-preview-grid { grid-template-columns:1fr 1fr; }
  .feedback-submit-row { align-items:stretch; flex-direction:column; }
}
</style>
