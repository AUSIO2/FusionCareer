<template>
  <form :class="['card', 'admin-job-query-toolbar', isDraft ? 'draft-search' : 'admin-job-filters']"
    role="search" :aria-label="isDraft ? '草稿筛选' : '岗位筛选'" @submit.prevent="emit('submit')">
    <div class="query-search-row">
      <label class="query-keyword" :for="`${prefix}-keyword`">关键词
        <input :id="`${prefix}-keyword`" type="search" class="form-control"
          :value="modelValue.keyword || ''" maxlength="200"
          :aria-label="isDraft ? '草稿全文搜索' : '岗位全文搜索'"
          placeholder="搜索岗位、公司、正文、要求、来源链接或备注…"
          @input="update('keyword', $event.target.value)" />
      </label>
      <div class="query-actions">
        <button type="submit" class="btn btn-primary btn-sm"><i class="ti ti-search" aria-hidden="true" />搜索</button>
        <button type="button" class="btn btn-secondary btn-sm" @click="emit('reset')">重置筛选</button>
      </div>
    </div>
    <div class="query-controls-row">
      <div class="query-filters-grid">
        <label :for="`${prefix}-category`">岗位类型
          <select :id="`${prefix}-category`" class="form-control" aria-label="岗位类型" :value="modelValue.category || ''"
            @change="change('category', $event.target.value)">
            <option value="">全部岗位类型</option>
            <option v-for="item in JOB_CATEGORIES" :key="item.value" :value="item.value">{{ item.label }}</option>
          </select>
        </label>
        <label :for="`${prefix}-recruit`">招聘类型
          <select :id="`${prefix}-recruit`" class="form-control" aria-label="招聘类型" :value="modelValue.recruit || ''"
            @change="change('recruit', $event.target.value)">
            <option value="">全部招聘类型</option>
            <option v-for="item in ADMIN_RECRUIT_TYPES" :key="item.value" :value="item.value">{{ item.label }}</option>
          </select>
        </label>
        <label v-if="!isDraft" :for="`${prefix}-status`">岗位状态
          <select :id="`${prefix}-status`" class="form-control" aria-label="岗位状态" :value="modelValue.status || ''"
            @change="change('status', $event.target.value)">
            <option value="">全部状态</option>
            <option value="PUBLISHED">发布中</option>
            <option value="RECOMMENDED">推荐中</option>
            <option value="OFFLINE">未发布</option>
            <option value="EXPIRED">已截止</option>
          </select>
        </label>
        <div v-else class="query-fixed-status">
          <span>岗位状态</span><span class="query-status-value">未发布</span>
        </div>
      </div>
      <JobSortControl class="query-sort" :model-value="normalizeAdminJobSort(modelValue.sort)"
        :options="ADMIN_JOB_SORT_OPTIONS" :aria-label="isDraft ? '草稿岗位排序' : '岗位排序'"
        @update:model-value="change('sort', $event)" />
    </div>
  </form>
</template>

<script setup>
import { computed } from 'vue'
import JobSortControl from './JobSortControl.vue'
import { JOB_CATEGORIES } from '@/lib/jobBrowse.mjs'
import { ADMIN_RECRUIT_TYPES, ADMIN_JOB_SORT_OPTIONS, normalizeAdminJobSort } from '@/lib/adminJobFilters.mjs'

const props = defineProps({
  modelValue: { type:Object, default:() => ({}) },
  context: { type:String, default:'jobs', validator:value => ['jobs', 'drafts'].includes(value) },
})
const emit = defineEmits(['update:modelValue', 'submit', 'change', 'reset'])
const isDraft = computed(() => props.context === 'drafts')
const prefix = computed(() => isDraft.value ? 'admin-draft' : 'admin-job')

function update(field, value) {
  emit('update:modelValue', {
    ...props.modelValue,
    [field]:value,
    ...(isDraft.value ? { status:'OFFLINE' } : {}),
  })
}

function change(field, value) {
  update(field, value)
  emit('change')
}
</script>

<style scoped>
.admin-job-query-toolbar { padding:1rem; margin-bottom:1.1rem; min-width:0; }
.query-search-row { display:flex; align-items:flex-end; gap:.625rem; min-width:0; }
.query-keyword { flex:1 1 240px; min-width:0; }
.query-actions { display:flex; gap:.5rem; flex-shrink:0; padding-bottom:1px; }
.query-controls-row { display:flex; align-items:flex-end; flex-wrap:wrap; gap:1rem; margin-top:.875rem; min-width:0; }
.query-filters-grid { display:grid; grid-template-columns:repeat(3,minmax(110px,1fr)); flex:1 1 430px; gap:.75rem; min-width:0; }
label, .query-fixed-status { display:flex; flex-direction:column; gap:.35rem; min-width:0; font-size:.773rem; color:var(--ink-2); }
.form-control { width:100%; min-width:0; }
.query-status-value { display:flex; align-items:center; min-height:36px; padding:.5rem .75rem; border:1px solid var(--border); border-radius:var(--r-md); background:var(--bg-soft); color:var(--ink-3); }
.query-sort { margin-left:auto; min-width:0; padding-bottom:.1rem; }
@media (max-width:640px) {
  .query-search-row { flex-wrap:wrap; }
  .query-keyword { flex-basis:100%; }
  .query-actions { width:100%; }
  .query-filters-grid { grid-template-columns:repeat(2,minmax(0,1fr)); flex-basis:100%; }
  .query-sort { width:100%; margin-left:0; }
}
</style>
