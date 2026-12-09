<template>
  <div class="assistant-markdown" v-html="rendered" />
</template>

<script setup>
import { computed } from 'vue'
import { renderAssistantMarkdown } from '@/lib/assistantMarkdown.mjs'
const props = defineProps({ content: { type: String, default: '' } })
const rendered = computed(() => renderAssistantMarkdown(props.content))
</script>

<style scoped>
.assistant-markdown{white-space:normal;overflow-wrap:anywhere;min-width:0;font-size:13px;line-height:1.75}
.assistant-markdown :deep(> :first-child){margin-top:0}
.assistant-markdown :deep(> :last-child){margin-bottom:0}
.assistant-markdown :deep(p){margin:.55em 0}
.assistant-markdown :deep(h1),.assistant-markdown :deep(h2){font-size:15px;line-height:1.45;margin:1em 0 .55em;padding-bottom:.35em;border-bottom:1px solid var(--border);font-weight:650;color:var(--ink)}
.assistant-markdown :deep(h3),.assistant-markdown :deep(h4),.assistant-markdown :deep(h5),.assistant-markdown :deep(h6){font-size:14px;line-height:1.45;margin:1em 0 .45em;font-weight:650;color:var(--ink)}
.assistant-markdown :deep(ul),.assistant-markdown :deep(ol){padding-left:1.5em;margin:.55em 0}
.assistant-markdown :deep(ul){list-style:disc outside}
.assistant-markdown :deep(ol){list-style:decimal outside}
.assistant-markdown :deep(li){margin:.25em 0}
.assistant-markdown :deep(blockquote){margin:.6em 0;padding:.3em .75em;border-left:3px solid var(--border-mid);background:var(--bg-soft);color:var(--ink-2)}
.assistant-markdown :deep(a){color:var(--red);text-decoration:underline;text-underline-offset:2px}
.assistant-markdown :deep(a:focus-visible){outline:2px solid var(--red);outline-offset:2px}
.assistant-markdown :deep(code){font-family:ui-monospace,SFMono-Regular,Consolas,monospace;font-size:1em;background:rgba(0,0,0,.06);padding:.1em .3em;border-radius:4px}
.assistant-markdown :deep(pre){max-width:100%;overflow-x:auto;padding:.75em;background:#25262b;color:#f3f3f5;border-radius:8px;white-space:pre;tab-size:2}
.assistant-markdown :deep(pre code){background:none;padding:0;color:inherit}
.assistant-markdown :deep(table){display:block;max-width:100%;overflow-x:auto;border-collapse:collapse;margin:.7em 0;font-size:13px;overscroll-behavior-x:contain}
.assistant-markdown :deep(th),.assistant-markdown :deep(td){border:1px solid var(--border);padding:.5em .65em;min-width:7.5em;text-align:left;vertical-align:top}
.assistant-markdown :deep(th){background:var(--bg-soft);font-weight:600;color:var(--ink)}
.assistant-markdown :deep(hr){border:0;border-top:1px solid var(--border-mid);margin:1em 0}
</style>
