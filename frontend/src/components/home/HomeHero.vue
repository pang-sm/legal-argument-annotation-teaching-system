<script setup lang="ts">
import { computed, ref } from 'vue'
import { hasRole, session } from '@/stores/session'
import { accountRoleLabel } from '@/utils/presentation'
import AuthMarginalia from '../AuthMarginalia.vue'

defineProps<{ summary?: string; action?: string; to?: string; taskList?: boolean }>()
defineEmits<{ visit: [] }>()
const margin = ref<InstanceType<typeof AuthMarginalia>>()
const scenes = [
  ['逐句研读，', '标出脉络。', '0 0', 'min(50vw,76vh)', '5%', '49%'],
  ['对照分歧，', '落下裁定。', '100% 0', 'min(46vw,66vh)', '6%', '54%'],
  ['整理卷宗，', '发起协作。', 'center', 'min(46vw,44vh)', '14%', '51%'],
  ['拆解案例，', '启发思考。', '0 100%', 'min(42vw,56vh)', '9%', '52%'],
  ['循着示范，', '独立求证。', '100% 100%', 'min(47vw,61vh)', '5%', '45%'],
  ['核对权限，', '维护规则。', 'center', 'min(46vw,51vh)', '10%', '42%'],
  ['从一份文书，', '开始研习。', '100% 100%', 'min(45vw,56vh)', '10%', '54%'],
  ['从标注，', '到讲授。', '0 0', 'min(49vw,65vh)', '8%', '40%']
]
// 多角色只影响首屏插画，具体资源权限由任务和会话决定。
const index = computed(() => {
  if (hasRole('CREATOR')) return 2
  if (hasRole('ADJUDICATOR')) return 1
  if (hasRole('ANNOTATOR')) return hasRole('TEACHER') ? 7 : 0
  if (hasRole('TEACHER')) return 3
  if (hasRole('STUDENT')) return 4
  return hasRole('ADMIN') ? 5 : 6
})
const scene = computed(() => scenes[index.value])
function follow(e: PointerEvent) {
  if (e.pointerType === 'touch' || window.matchMedia?.('(prefers-reduced-motion: reduce)').matches) return
  const hero = e.currentTarget as HTMLElement
  const rect = hero.getBoundingClientRect()
  const x = e.clientX - rect.left
  const y = e.clientY - rect.top
  margin.value?.move({ x, y })
  hero.style.setProperty('--px', (x / rect.width - .5) * 18 + 'px')
  hero.style.setProperty('--py', (y / rect.height - .5) * 15 + 'px')
  hero.style.setProperty('--angle', 155 + (x / rect.width - .5) * 32 + 'deg')
}
</script>

<template>
  <div class="page-head hero" :class="{ ledger: taskList }" @pointermove="follow" @pointerleave="margin?.clear()">
    <div v-if="!$slots.default" :key="index" class="art" :class="{ symbol: scene[2] === 'center' }"
      :style="{ '--pos': scene[2], '--size': scene[3], '--right': scene[4], '--top': scene[5] }" aria-hidden="true">
      <div class="photo"></div><div class="photo sharp"></div>
    </div>
    <svg viewBox="0 0 1440 400" preserveAspectRatio="none" aria-hidden="true">
      <g fill="none" stroke-width=".68">
        <path v-for="i in 36" :key="i" :stroke="i % 8 ? '#486e702e' : '#b38b5780'"
          :d="`M-50 ${285+i*4} C280 ${520-i*9} 500 ${35+i*11} 820 ${314+i} S1290 ${380-i*9} 1500 ${55+i*6}`" />
      </g>
    </svg>
    <AuthMarginalia ref="margin" />
    <slot v-if="$slots.default" />
    <section v-else>
      <div class="kicker"><strong>{{ session.user?.displayName }}</strong><i></i>{{ session.user?.roles.map(accountRoleLabel).join(' / ') || '普通用户' }}</div>
      <h1 v-if="taskList">我的<em>任务</em></h1>
      <h1 v-else><b>{{ scene[0] }}<sup>§ 0{{ index + 1 }}</sup></b><em>{{ scene[1] }}</em></h1>
      <p>{{ summary }}</p>
      <router-link v-if="to" class="primary" :to="to" @click="$emit('visit')">{{ action }}<span>↗</span></router-link>
    </section>
  </div>
</template>

<style scoped>
.hero.page-head {
  display:flex; align-items:center; position:relative; isolation:isolate; overflow:hidden;
  background:linear-gradient(114deg,#f8f7f1,white 41%,#edf2f2);
  padding:27px 6.5%; min-height:clamp(325px,40vh,480px); margin:0; border:0;
}
.art { position:absolute; inset:0 0 0 auto; z-index:-3; width:70%; mask-image:linear-gradient(90deg,transparent,#000 39%); animation:reveal .85s ease-out }
.photo { position:absolute; inset:0; background:url('../../assets/auth-scenes.png') var(--pos)/200% 200%; opacity:.36; filter:blur(26px) }
.photo.sharp { inset:var(--top) var(--right) auto auto; width:var(--size); aspect-ratio:1; translate:var(--px,0px) calc(-50% + var(--py,0px)); filter:none; opacity:1; mask-image:linear-gradient(90deg,transparent,#000 17%,#000 83%,transparent); transition:translate .7s ease-out }
.symbol .photo { background:url('../../assets/landing-cover.png') center/contain no-repeat; filter:saturate(.45); mix-blend-mode:multiply }
.symbol .photo:not(.sharp) { filter:blur(40px); opacity:.13 }
svg, .hero::after { position:absolute; inset:0; pointer-events:none; z-index:-2; width:100%; height:100% }
svg { mask-image:linear-gradient(80deg,#0003,transparent 29%,black 55%) }
g { animation:drift 11s ease-in-out infinite alternate; transform-origin:center }
.hero::after { content:''; background:linear-gradient(90deg,#ffffff30,#ffffff99 29%,transparent 65%),linear-gradient(0deg,white,transparent 22%) }
section { max-width:55%; animation:reveal .55s ease-out }
.kicker { display:flex; align-items:center; gap:15px; color:#705234; letter-spacing:2px; font-size:13px }
.kicker strong { font:600 clamp(28px,2.3vw,44px) SimSun,serif; color:#182b27; letter-spacing:1px }
.kicker i { height:1px; width:42px; background:#bda17b }
.hero h1 { font-size:clamp(39px,3.7vw,74px); margin:13px 0; color:#203a32 }
h1 b { display:block; font:600 .93em/1.16 'Songti SC',SimSun,serif; letter-spacing:.025em }
sup { vertical-align:top; border-top:1px solid #af885e; font:normal 15px/1.6 Georgia; letter-spacing:.08em; color:#885831; margin-left:14px }
em { display:block; font:500 1.04em/1.18 KaiTi,serif; margin:.05em 0 0 .85em; letter-spacing:.015em; width:max-content; color:transparent; background:linear-gradient(var(--angle,155deg),#154b3e 47%,#975d34 48%,#775135 70%,#152a24 71%); background-clip:text }
.hero p { margin:0; color:#40534b; font:15px/1.7 'Microsoft YaHei',sans-serif }
.primary { display:inline-flex; align-items:center; gap:22px; padding:10px 23px; border-radius:28px; background:#174d42; color:white; margin-top:14px; font-size:14px }
.primary span { transition:translate .3s }
.primary:hover span { translate:4px -3px }
.primary:hover { background:#276556 }
@keyframes drift { to { transform:translateY(-19px) rotate(2deg) } }
@keyframes reveal { from { opacity:0; transform:translateY(12px) } }
@media(max-width:975px) { .hero :deep(.margins) { display:none } section { max-width:68% } }
@media(max-width:700px) {
  .hero.page-head { min-height:285px; padding:24px 5% }
  .hero h1 { font-size:clamp(29px,7vw,38px) }
  .kicker { flex-wrap:wrap; gap:6px; font-size:12px; letter-spacing:0 }
  .kicker strong { font-size:24px }
  .kicker i { width:18px }
  .hero p { font-size:13px }
  section { max-width:82% }
  .photo.sharp { width:76vw; right:-26%; opacity:.72 }
  .art { mask-image:linear-gradient(90deg,transparent 10%,#000 78%) }
}
.hero.ledger { min-height:clamp(230px,27vh,320px); padding:24px 6% }
.ledger .kicker strong { font-size:21px }
.ledger h1 { font:500 clamp(40px,4vw,70px)/1.15 SimSun,serif; margin:9px 0; color:#19483d }
.ledger h1::after { content:''; display:inline-block; vertical-align:top; margin-left:9px; width:.23em; height:.55em; background:linear-gradient(#c48d52,#965d36); clip-path:polygon(0 0,100% 0,100% 100%,50% 78%,0 100%) }
.ledger em { display:inline; margin:0; font:700 1em 'Microsoft YaHei',sans-serif }
.ledger p { font-size:14px }
.ledger .primary { padding:7px 19px; margin-top:10px }
@media(prefers-reduced-motion:reduce) { .art, section, g { animation:none } }
</style>
