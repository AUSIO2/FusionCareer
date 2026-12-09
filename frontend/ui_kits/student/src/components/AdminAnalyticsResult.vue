<template>
  <section class="analytics-result" aria-label="数据分析结果">
    <header><strong>分析结果</strong><small>{{ result.queryId || result.id }}</small></header>
    <p class="metric-context">{{ result.generatedAt || '' }} · {{ result.timezone || 'Asia/Shanghai' }} · 口径 {{ result.metricDefinitionVersion || result.definitionVersion || '服务端定义' }}</p>
    <p v-if="result.timeRange?.fromInclusive && result.timeRange?.toExclusive">事件／新增记录时间：{{ result.timeRange.fromInclusive }}（含）至 {{ result.timeRange.toExclusive }}（不含）</p>
    <div class="metric-totals"><article v-for="item in totals" :key="item.id"><small>{{ item.label }}</small><strong>{{ formatMetric(item.value) }}</strong></article></div>
    <div v-if="rows.length" class="metric-chart" role="img" aria-label="指标分布图，精确数值见下方表格"><div v-for="(row,index) in rows" :key="`${row.label}-${index}`"><span>{{ row.label }}</span><div class="bar-track"><i :style="{width:row.value==null?'0%':`${maximum?row.value/maximum*100:0}%`}" /></div><b>{{ row.value==null?'已隐藏':formatMetric(row.value) }}</b></div></div>
    <div v-if="rows.length" class="metric-table"><table class="data-table"><thead><tr><th>分组</th><th>指标值</th></tr></thead><tbody><tr v-for="(row,index) in rows" :key="index"><td>{{ row.label }}</td><td>{{ row.value==null?'已隐藏或不可用':formatMetric(row.value) }}</td></tr></tbody></table></div>
    <p v-if="result.nonAdditive" class="metric-warning">该指标允许岗位出现在多个分组，分组值不可直接相加。</p>
    <p v-if="result.coverageStartAt">历史覆盖起点：{{ result.coverageStartAt }}</p>
    <p v-if="result.completeness===false || result.completeness==='PARTIAL'" class="metric-warning">结果不完整，请结合服务端口径判断。</p>
    <ul v-if="result.warnings?.length"><li v-for="(warning,index) in result.warnings" :key="index">{{ typeof warning==='string'?warning:warning.message || warning.code }}</li></ul>
    <details><summary>查询条件与数据口径</summary><pre>{{ JSON.stringify(result.normalizedFilters || result.filters || {},null,2) }}</pre><p>隐藏或不可用的值不按 0 计算。结果是本次查询的冻结快照，刷新会重新查询当前数据。</p></details>
  </section>
</template>
<script setup>
import { computed } from 'vue'
import { chartRows, formatMetric, metricEntries } from '@/lib/adminAi.mjs'
const props=defineProps({result:{type:Object,required:true},labels:{type:Object,default:()=>({})}})
const rows=computed(()=>chartRows(props.result,props.labels))
const totals=computed(()=>metricEntries(props.result.totals,props.labels))
const maximum=computed(()=>Math.max(0,...rows.value.map(row=>row.value || 0)))
</script>
<style scoped>
.analytics-result{border:1px solid var(--border);border-radius:16px;padding:1.1rem;background:#fff;min-width:0}.analytics-result header{display:flex;justify-content:space-between;gap:1rem}.analytics-result small,.analytics-result p,.analytics-result li{font-size:.75rem;color:var(--ink-3);line-height:1.7}.metric-totals{display:grid;grid-template-columns:repeat(auto-fit,minmax(130px,1fr));gap:.65rem;margin:1rem 0}.metric-totals article{padding:1rem;background:var(--bg-soft);border-radius:10px}.metric-totals small,.metric-totals strong{display:block}.metric-totals strong{font-size:1.6rem;margin-top:.3rem}.metric-chart{display:grid;gap:.65rem;margin:1.25rem 0}.metric-chart>div{display:grid;grid-template-columns:minmax(60px,120px) 1fr auto;align-items:center;gap:.7rem;font-size:.75rem}.bar-track{height:12px;border-radius:8px;background:var(--bg-soft);overflow:hidden}.bar-track i{display:block;height:100%;background:var(--red);border-radius:8px}.metric-table{max-height:300px;overflow:auto}.metric-warning{color:var(--red)!important}details{margin-top:1rem;font-size:.75rem}pre{white-space:pre-wrap;overflow-wrap:anywhere}
</style>
