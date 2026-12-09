<template>
  <div class="sort-area">
    <div class="sort-toggle" role="group" :aria-label="ariaLabel">
      <button v-for="option in options" :key="option.value" type="button"
        :class="['sort-btn', modelValue===option.value && 'active']"
        :aria-pressed="modelValue===option.value"
        @click="selectSort(option.value)">
        {{ option.label }}
      </button>
    </div>
    <span v-if="activeHint" class="sort-hint" aria-live="polite">{{ activeHint }}</span>
  </div>
</template>

<script setup>
import { computed } from 'vue'

const props = defineProps({
  modelValue: { type:String, required:true },
  options: { type:Array, required:true },
  ariaLabel: { type:String, default:'岗位排序' },
})
const emit = defineEmits(['update:modelValue'])

const activeHint = computed(() => (
  props.options.find(option => option.value === props.modelValue)?.hint || ''
))

function selectSort(nextValue) {
  if (nextValue === props.modelValue) return
  emit('update:modelValue', nextValue)
}
</script>

<style scoped>
.sort-area { display:flex; flex-direction:column; align-items:center; gap:.2rem; }
.sort-toggle { display:flex; background:var(--bg-soft); border:1px solid var(--border); border-radius:var(--r-full); padding:2px; gap:2px; flex-wrap:wrap; justify-content:center; }
.sort-btn { padding:.24rem .7rem; border-radius:var(--r-full); font-size:.75rem; font-weight:500; color:var(--ink-3); background:none; border:none; cursor:pointer; transition:all var(--t); white-space:nowrap; }
.sort-btn:hover { color:var(--ink); }
.sort-btn.active { background:var(--bg-card); color:var(--ink); box-shadow:0 1px 3px rgba(0,0,0,.1); font-weight:600; }
.sort-hint { width:100%; text-align:center; font-size:.67rem; color:var(--ink-3); }
</style>
