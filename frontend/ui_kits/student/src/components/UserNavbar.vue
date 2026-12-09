<template>
  <nav class="navbar">
    <div class="navbar-inner">
      <RouterLink class="brand" to="/home">
        <img class="brand-mark" src="/brand/fudan-seal-red.svg" alt="复旦大学校徽" width="32" height="32" />
        <div>
          <div class="brand-zh">复新生涯</div>
          <div class="brand-en">FusionCareer</div>
        </div>
      </RouterLink>
      <div class="nav-links">
        <RouterLink class="nav-link" to="/home"><i class="ti ti-briefcase" /> 岗位</RouterLink>
        <RouterLink class="nav-link" to="/profile"><i class="ti ti-user" /> 个人中心</RouterLink>
      </div>
      <div class="nav-right">
        <RouterLink v-if="feedbackCapabilities.readEnabled" class="feedback-top-link" to="/feedback">
          <i class="ti ti-message-report" />
          <span>用户反馈</span>
          <b v-if="feedbackUnread">{{ feedbackUnread > 99 ? '99+' : feedbackUnread }}</b>
        </RouterLink>
        <RouterLink class="nav-avatar" to="/profile" title="个人中心">{{ navInitial }}</RouterLink>
        <a href="#/login" class="nav-logout" title="退出登录" @click.prevent="onLogout"><i class="ti ti-logout" /></a>
      </div>
    </div>
  </nav>
</template>

<script setup>
import { ref, onMounted, computed } from 'vue'
import { apiJson, logoutSession } from '@/lib/api'
import { personName } from '@/lib/personName.mjs'
import { strictFeedbackCapabilities } from '@/lib/feedback.mjs'

const profileName = ref('')
const feedbackCapabilities = ref(strictFeedbackCapabilities())
const feedbackUnread = ref(0)

const navInitial = computed(() => {
  const n = profileName.value?.trim()
  return n ? n.charAt(0) : '我'
})

onMounted(async () => {
  await Promise.all([
    (async () => {
      try {
        const user = await apiJson('/user/me')
        profileName.value = personName(user, '')
      } catch { profileName.value = '' }
    })(),
    (async () => {
      try {
        feedbackCapabilities.value = strictFeedbackCapabilities(await apiJson('/feedback/capabilities'))
        if (feedbackCapabilities.value.readEnabled) {
          feedbackUnread.value = Number((await apiJson('/feedback/unread-count'))?.count || 0)
        }
      } catch {
        feedbackCapabilities.value = strictFeedbackCapabilities()
        feedbackUnread.value = 0
      }
    })(),
  ])
})

async function onLogout() {
  await logoutSession()
}
</script>

<style scoped>
.nav-logout {
  display: flex;
  align-items: center;
  justify-content: center;
  color: var(--ink-3);
  font-size: 1rem;
  padding: 4px;
  border-radius: var(--r-sm);
  text-decoration: none;
  transition: color var(--t);
}
.nav-logout:hover { color: var(--ink); }
.feedback-top-link {
  display:flex; align-items:center; gap:.32rem; color:var(--ink-2); text-decoration:none;
  font-size:.78rem; padding:.35rem .55rem; border-radius:var(--r-md); white-space:nowrap;
}
.feedback-top-link:hover,.feedback-top-link.router-link-active { color:var(--red); background:var(--red-light); }
.feedback-top-link b { min-width:17px; height:17px; padding:0 3px; border-radius:999px; background:var(--red); color:#fff; display:inline-flex; align-items:center; justify-content:center; font-size:.6rem; }
@media (max-width:700px) {
  .navbar-inner { gap:.6rem; padding:0 1rem; }
  .brand { gap:.45rem; }
  .brand-mark { width:28px; height:28px; flex-basis:28px; }
  .brand-zh { font-size:.867rem; }
  .brand-en { font-size:.46rem; }
  .nav-links { min-width:0; gap:0; }
  .nav-link { gap:.25rem; padding:.35rem .45rem; font-size:.8rem; }
  .nav-right { flex-shrink:0; gap:.25rem; }
  .feedback-top-link { padding:.32rem .4rem; }
  .nav-avatar { width:28px; height:28px; font-size:.8rem; }
  .nav-logout { padding:3px; font-size:.867rem; }
}
@media (max-width:380px) {
  .navbar-inner { gap:.4rem; padding:0 .65rem; }
  .brand { gap:.35rem; }
  .brand-mark { width:26px; height:26px; flex-basis:26px; }
  .brand-zh { font-size:.8rem; }
  .brand-en { font-size:.43rem; letter-spacing:.08em; }
  .nav-link { padding:.35rem .28rem; }
  .feedback-top-link span { display:none; }
  .nav-avatar { width:26px; height:26px; }
}
</style>
