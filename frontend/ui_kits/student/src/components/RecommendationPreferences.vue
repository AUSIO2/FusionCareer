<template>
  <form class="preferences" @submit.prevent="submit">
    <label>就业方向 <small>可多选，留空表示不限</small></label>
    <div class="recommend-options"><button v-for="option in CATEGORY_OPTIONS" :key="option.value" type="button" :class="{selected:categories.includes(option.value)}" :aria-pressed="categories.includes(option.value)" @click="toggle(option.value)">{{ option.label }}</button></div>
    <label>意向城市</label>
    <MultiLevelTagPicker v-model="cities" :options="CITY_INTENTION_OPTIONS" :select-parents="false" menu-title="选择意向城市" placeholder="不限城市" />
    <label>招聘类型<select v-model="recruitType" class="form-control"><option value="">不限</option><option v-for="(label,value) in recruits" :key="value" :value="value">{{ label }}</option></select></label>
    <label>方向或技能<input v-model="keywords" class="form-control" placeholder="如：新媒体、视频剪辑" maxlength="1000" /></label>
    <button class="btn btn-primary" :disabled="disabled" type="submit"><i class="ti ti-sparkles" /> 为我推荐岗位</button>
  </form>
</template>
<script setup>
import { ref } from 'vue'
import MultiLevelTagPicker from './MultiLevelTagPicker.vue'
import { CATEGORY_OPTIONS, CITY_INTENTION_OPTIONS, parsePreferenceList } from '@/lib/profilePreferences.mjs'
defineProps({ disabled:Boolean })
const emit = defineEmits(['submit'])
const categories = ref([]), cities = ref([]), recruitType = ref(''), keywords = ref('')
const recruits = { BIG_INTERNSHIP:'大实习', SMALL_INTERNSHIP:'小实习', DAILY_INTERNSHIP:'日常实习', CAMPUS_RECRUITMENT:'应届生招聘', CAMPUS_SCREENING:'应届生摸排', BOTH_INTERNSHIP:'大/小实习均可', OTHER:'其他' }
function toggle(value) { categories.value = categories.value.includes(value) ? categories.value.filter(v => v !== value) : [...categories.value,value] }
function submit() {
  const preferences = { jobCategories:categories.value, workCities:cities.value, keywords:parsePreferenceList(keywords.value) }
  if (recruitType.value) preferences.recruitType = recruitType.value
  const labels = CATEGORY_OPTIONS.filter(o => categories.value.includes(o.value)).map(o => o.label)
  const content = `请帮我推荐岗位。就业方向：${labels.join('、') || '不限'}；城市：${cities.value.join('、') || '不限'}；招聘类型：${recruits[recruitType.value] || '不限'}；方向或技能：${keywords.value || '无特别要求'}。`
  emit('submit', { content, interaction:{ schemaVersion:1, type:'job_recommendation', preferences } })
}
</script>
<style scoped>
.preferences{padding:.8rem;background:var(--bg-soft);border-radius:12px;border:1px solid var(--border);display:grid;gap:.65rem}.preferences label{font-size:.75rem;color:var(--ink-2);display:grid;gap:.3rem}.preferences small{color:var(--ink-3)}.recommend-options{display:flex;flex-wrap:wrap;gap:.38rem}.recommend-options button{padding:.36rem .58rem;border:1px solid var(--border-mid);border-radius:999px;color:var(--ink-2);background:#fff;font-size:.75rem;cursor:pointer}.recommend-options button.selected{color:var(--red);border-color:var(--red-border);background:var(--red-light)}
</style>
