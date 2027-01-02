<script setup lang="ts">
import { ref, watch } from 'vue'
import { session } from '@/stores/session'
import HomeIcon from './HomeIcon.vue'

const props = defineProps<{
  taskList?: boolean
  groups: { label: string; items: { label: string; to: string; icon: string; active: boolean }[] }[]
  roles: string
}>()
defineEmits<{ logout: [] }>()
const open = ref(false)
watch(() => props.taskList, taskList => {
  open.value = false
  if (!taskList && location.hash === '#home-application') requestAnimationFrame(apply)
}, { flush: 'post' })
const toggle = ref<HTMLButtonElement>()
function close() {
  open.value = false
  toggle.value?.focus()
}
function apply() {
  const panel = document.querySelector<HTMLDetailsElement>('#home-application')
  if (!panel) return
  panel.open = true
  open.value = false
  panel.scrollIntoView({ block: 'center' })
  panel.querySelector('summary')?.focus({ preventScroll: true })
}
</script>

<template>
  <div class="home-chrome" :class="{ expanded: open }" @keydown.esc="close">
    <header>
      <button ref="toggle" aria-controls="home-nav" :aria-expanded="open" aria-label="展开或收起导航" @click="open = !open">
        <HomeIcon name="menu" />
      </button>
      <router-link to="/" class="wordmark">
        <svg viewBox="0 0 48 48" fill="none" stroke="currentColor" stroke-width="2" aria-hidden="true">
          <path d="M24 3 44 14v21L24 46 4 35V14Z M24 11v25m-9 0h18M10 18l14-3 14 3" />
          <path stroke="#aa8142" d="m15 18-5 10q5 5 10 0Zm18 0-5 10q5 5 10 0Z" />
        </svg>
        法律论证标注与教学支持系统
      </router-link>
      <small v-if="session.error" role="alert">{{ session.error }}</small>
      <template v-if="session.user">
        <span class="identity">{{ roles }}</span>
        <b>{{ session.user.displayName.slice(0, 1) }}</b>
        <strong>{{ session.user.displayName }}</strong>
      </template>
      <router-link v-else to="/login">重新登录</router-link>
    </header>
    <div v-if="open" class="shade" @click="close"></div>
    <nav id="home-nav" aria-label="主导航">
      <div v-for="group in groups" :key="group.label">
        <small>{{ group.label }}</small>
        <router-link v-for="item in group.items" :key="item.to" :to="item.to" :aria-label="item.label"
          :target="item.to === '/guide' && !item.active ? '_blank' : undefined" rel="noopener"
          :title="item.label" :aria-current="item.active ? 'page' : undefined" @click="open = false">
          <HomeIcon :name="item.icon" /><span>{{ item.label }}</span>
        </router-link>
      </div>
      <div class="foot">
        <router-link v-if="session.user && taskList" to="/#home-application" title="角色自助申请" aria-label="角色自助申请">
          <HomeIcon name="users" /><span>角色自助申请</span>
        </router-link>
        <button v-else-if="session.user" title="角色自助申请" aria-label="角色自助申请" @click="apply">
          <HomeIcon name="users" /><span>角色自助申请</span>
        </button>
        <button v-if="session.user" title="退出登录" aria-label="退出登录" @click="$emit('logout')">
          <HomeIcon name="exit" /><span>退出登录</span>
        </button>
      </div>
    </nav>
  </div>
</template>

<style scoped>
.home-chrome { height:70px; color:#182b27; font:15px/1.6 'Microsoft YaHei',sans-serif }
:global(.home-chrome + .app-stage) { padding-left:72px; min-height:calc(100vh - 70px); transition:padding .4s }
header, nav { position:fixed; z-index:30; background:#fffffff7; backdrop-filter:blur(16px); display:flex }
header { inset:0 0 auto; height:70px; padding:0 3vw 0 16px; gap:14px; align-items:center; border-bottom:1px solid #dde4df }
a, button { display:flex; align-items:center; color:inherit; gap:12px; border:0; background:none; font:inherit; cursor:pointer }
button { justify-content:center; height:40px; width:40px; padding:0; border-radius:10px }
button:hover, nav a:hover, nav a[aria-current] { background:#e8f0eb; color:#174d42 }
.wordmark { margin-right:auto; font-size:16px; font-weight:600; letter-spacing:1px }
.wordmark svg { width:37px; flex:none; color:#1c3449 }
.identity { color:#596c64; font-size:14px; border-right:1px solid #dde4df; padding-right:20px }
b { display:grid; place-items:center; background:#e4ede8; width:42px; height:42px; border-radius:50%; color:#174d42 }
b, strong { font:600 21px SimSun,serif }
strong { white-space:nowrap; overflow:hidden; text-overflow:ellipsis; max-width:18vw }
nav { inset:70px auto 0 0; flex-direction:column; overflow:auto; gap:4px; padding:12px; width:72px; border-right:1px solid #dde4df; transition:width .4s }
nav a, nav button { height:46px; width:100%; padding:0 13px; gap:16px; justify-content:flex-start; white-space:nowrap; overflow:hidden; border-radius:10px; margin:3px 0 }
nav :deep(svg) { flex:none }
nav small { color:#697b73; display:block; padding:0 12px; white-space:nowrap; font-size:12px }
nav small, nav span { visibility:hidden }
.expanded nav { width:216px }
.expanded nav small, .expanded nav span { visibility:visible }
.foot { margin-top:auto; border-top:1px solid #dde4df; padding-top:12px }
@media(min-width:1191px) { :global(.home-chrome.expanded + .app-stage) { padding-left:216px } }
@media(max-width:1190px) {
  .shade { position:fixed; inset:70px 0 0; background:#12332622; z-index:29 }
}
@media(max-width:800px) {
  :global(.home-chrome + .app-stage) { padding:0 }
  .home-chrome:not(.expanded) nav, .identity, strong { display:none }
  header { gap:6px; padding:0 8px }
  .wordmark { font-size:13px; letter-spacing:0; gap:5px }
  .wordmark svg { width:30px }
  b { flex:none; width:35px; height:35px; font-size:17px }
}
@media(prefers-reduced-motion:reduce) { nav, :global(.home-chrome + .app-stage) { transition:none } }
</style>
