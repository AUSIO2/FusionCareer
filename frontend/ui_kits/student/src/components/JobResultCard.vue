<template>
  <article class="recommend-card" :class="{ unavailable: job.available === false }">
    <div><strong>{{ job.positionName }}</strong><span v-for="label in job.labels || []" :key="label">{{ label }}</span></div>
    <p>{{ job.companyName }}<template v-if="city"> · {{ city }}</template></p>
    <p v-if="job.available === false">该岗位已删除、下线或截止</p>
    <RouterLink :to="`/job/${job.id}`" target="_blank" rel="noopener noreferrer" class="job-link">
      {{ job.available === false ? '查看状态' : '查看岗位' }} <i class="ti ti-external-link" />
    </RouterLink>
  </article>
</template>
<script setup>
import { computed } from 'vue'
const props = defineProps({ job: { type: Object, required: true } })
const city = computed(() => props.job.workCities?.join('、') || props.job.workCity || '')
</script>
<style scoped>
.recommend-card{position:relative;padding:.8rem;border:1px solid var(--border);border-radius:12px;background:#fff;text-align:left}.recommend-card:hover{border-color:var(--red-border);box-shadow:0 6px 18px rgba(0,0,0,.06)}.recommend-card>div{display:flex;align-items:center;gap:.35rem;flex-wrap:wrap}.recommend-card strong{flex:1;color:var(--ink);font-size:.85rem;overflow-wrap:anywhere}.recommend-card span{padding:.15rem .35rem;border-radius:999px;color:#2f7746;background:#edf8f0;font-size:.65rem}.recommend-card p{margin:.3rem 0;color:var(--ink-3);font-size:.75rem}.job-link{display:inline-flex;gap:.35rem;align-items:center;color:var(--red);font-size:.75rem;margin-top:.3rem}.unavailable{opacity:.65}
</style>
