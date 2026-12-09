<template>
  <article class="resume-advice-result" aria-label="简历修改建议">
    <header class="advice-result-head">
      <div><h2>简历修改建议</h2><span>{{ report.resumeSource==='file' ? '简历文件' : '在线简历' }}</span></div>
      <RouterLink v-if="report.jobId && report.available!==false" :to="'/job/'+encodeURIComponent(report.jobId)">对应岗位 <i class="ti ti-chevron-right" /></RouterLink>
    </header>
    <p v-if="report.available===false" class="advice-secondary">对应岗位已下线或截止，以下为历史建议。</p>
    <p v-else-if="report.stale" class="advice-secondary">岗位或简历已有变化，以下为历史建议；请重新分析当前版本。</p>
    <p v-if="report.summary" class="advice-summary">{{ report.summary }}</p>
    <p v-else-if="report.status==='needs_resume'" class="advice-summary">请补充简历内容后重新生成建议。</p>

    <section v-if="report.requirements?.length">
      <h3>岗位要求对照</h3>
      <div class="advice-table-wrap" tabindex="0" role="region" aria-label="岗位要求对照表，可横向滚动">
        <table>
          <thead><tr><th>岗位要求</th><th>体现情况</th><th>简历依据</th><th>修改建议</th></tr></thead>
          <tbody><tr v-for="(item,index) in report.requirements" :key="item.requirementId || index">
            <td>{{ item.text }}</td><td>{{ statusLabels[item.status] || '待确认' }}</td>
            <td>{{ item.reason || '—' }}</td><td>{{ item.action || '—' }}</td>
          </tr></tbody>
        </table>
      </div>
    </section>

    <section v-if="report.sectionSuggestions?.length">
      <h3>修改顺序与内容</h3>
      <ol class="section-suggestions">
        <li v-for="(item,index) in report.sectionSuggestions" :key="index">
          <div class="suggestion-heading"><strong>{{ sectionLabels[item.section] || '其他内容' }}</strong><span>{{ priorityLabels[item.priority] }}</span></div>
          <p v-if="item.issue">{{ item.issue }}</p>
          <p v-if="item.action">{{ item.action }}</p>
          <blockquote v-if="item.example"><span>改写示例，请核实后使用</span><p>{{ item.example }}</p></blockquote>
        </li>
      </ol>
    </section>

    <section v-if="report.proofQuestions?.length">
      <h3>待确认事项</h3>
      <ul class="proof-questions"><li v-for="(item,index) in report.proofQuestions" :key="index">
        <p>{{ item.question }}</p><p v-if="item.whyItMatters" class="advice-secondary">{{ item.whyItMatters }}</p>
      </li></ul>
    </section>
    <ul v-if="report.warnings?.length" class="advice-warnings"><li v-for="(warning,index) in report.warnings" :key="index">{{ warning }}</li></ul>
    <p class="advice-readonly">本轮仅生成建议，未修改简历。请核实经历与数据后使用。</p>
  </article>
</template>

<script setup>
defineProps({ report:{ type:Object, required:true } })
const statusLabels = { matched:'已体现', partial:'部分体现', gap:'未体现' }
const priorityLabels = { high:'优先修改', medium:'随后完善', low:'可进一步优化' }
const sectionLabels = { internship:'实习经历', projects:'项目经历', campus:'校园经历', awards:'获奖情况', skills:'技能特长', education:'教育经历', summary:'个人简介', other:'其他内容' }
</script>

<style scoped>
.resume-advice-result{min-width:0;padding:.85rem .8rem 1rem;border:1px solid var(--border);border-radius:10px;background:#fff;color:var(--ink-2);font-size:13px;line-height:1.7;overflow-wrap:anywhere}
.advice-result-head{display:flex;align-items:center;justify-content:space-between;gap:.7rem;padding-bottom:.6rem;border-bottom:1px solid var(--border)}.advice-result-head h2{font-size:15px;color:var(--ink);margin:0}.advice-result-head span{font-size:13px;color:var(--ink-3)}.advice-result-head a{flex-shrink:0;color:var(--red);font-size:13px}
.advice-summary{margin:.75rem 0;white-space:pre-wrap}.resume-advice-result section{margin-top:1rem}.resume-advice-result h3{font-size:14px;color:var(--ink);margin:0 0 .5rem;font-weight:600}
.advice-table-wrap{max-width:100%;overflow-x:auto;border:1px solid var(--border);border-radius:7px;overscroll-behavior-x:contain}.advice-table-wrap:focus-visible{outline:2px solid var(--red);outline-offset:2px}.advice-table-wrap table{width:100%;min-width:540px;border-collapse:collapse;table-layout:fixed;font-size:13px}.advice-table-wrap th,.advice-table-wrap td{padding:.55rem .65rem;text-align:left;vertical-align:top;border-right:1px solid var(--border);border-bottom:1px solid var(--border)}.advice-table-wrap th{background:var(--bg-soft);color:var(--ink);font-weight:600}.advice-table-wrap th:nth-child(2){width:85px}.advice-table-wrap th:last-child,.advice-table-wrap td:last-child{border-right:0}.advice-table-wrap tbody tr:last-child td{border-bottom:0}.advice-table-wrap tr:nth-child(even) td{background:var(--bg-soft)}
.section-suggestions{list-style:decimal outside;padding-left:1.3rem}.section-suggestions>li{padding-left:.2rem;margin:.7rem 0}.suggestion-heading{display:flex;flex-wrap:wrap;align-items:center;gap:.5rem}.suggestion-heading strong{color:var(--ink);font-weight:600}.suggestion-heading span{font-size:13px;color:var(--ink-3)}.section-suggestions p{margin:.25rem 0;white-space:pre-wrap}.section-suggestions blockquote{margin:.5rem 0;padding:.5rem .65rem;border-left:3px solid var(--border-mid);background:var(--bg-soft)}.section-suggestions blockquote>span{font-size:13px;color:var(--ink-3)}
.proof-questions,.advice-warnings{list-style:disc outside;padding-left:1.3rem}.proof-questions li,.advice-warnings li{margin:.5rem 0}.advice-secondary,.advice-warnings{color:var(--ink-3)}.advice-readonly{padding-top:.7rem;margin-top:1rem;border-top:1px solid var(--border);color:var(--ink-3);font-size:13px}
</style>
