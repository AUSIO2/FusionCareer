<template>
  <RouterView />
  <AppToast />
  <AIAssistant />
</template>

<script setup>
import AppToast from '@/components/AppToast.vue'
import AIAssistant from '@/components/AIAssistant.vue'
</script>
