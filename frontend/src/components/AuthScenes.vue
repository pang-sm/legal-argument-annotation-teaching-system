<script setup lang="ts">
import { onMounted, onUnmounted, ref } from 'vue'
import AuthMarginalia from './AuthMarginalia.vue'

const props = defineProps<{ busy: boolean }>()
const topics = ['文书标注', '论证裁定', '教学示范', '独立研习']
const root = ref<HTMLElement>()
const waveGroup = ref<SVGGElement>()
const current = ref(0)
const backwards = ref(false)
const motion = window.matchMedia?.('(prefers-reduced-motion: reduce)')
const playing = ref(!motion?.matches)
const formActive = ref(false)
const marginalia = ref<InstanceType<typeof AuthMarginalia>>()

let timer: number | undefined
let drag: { id: number; start: number } | undefined
function schedule() {
  window.clearInterval(timer)
  if (!playing.value) return
  timer = window.setInterval(() => {
    if (!props.busy && !document.hidden && !formActive.value && !drag) select(current.value + 1)
  }, 6500)
}

function select(index: number) {
  backwards.value = index < current.value
  current.value = (index + topics.length) % topics.length
  schedule()
}

function toggle() {
  playing.value = !playing.value
  schedule()
}

function onKey(event: KeyboardEvent) {
  if (event.altKey || event.ctrlKey || event.metaKey || event.target instanceof HTMLInputElement) return
  if (event.key === 'ArrowLeft' || event.key === 'ArrowRight') {
    event.preventDefault()
    select(current.value + (event.key === 'ArrowLeft' ? -1 : 1))
  }
}

function startDrag(event: PointerEvent) {
  marginalia.value?.clear()
  if (!event.isPrimary || event.button !== 0 || (event.target as Element).closest('button, a, form, details')) return
  root.value?.setPointerCapture(event.pointerId)
  drag = { id: event.pointerId, start: event.clientX }
}

function endDrag(event: PointerEvent) {
  if (!drag || drag.id !== event.pointerId) return
  const distance = event.clientX - drag.start
  drag = undefined
  if (Math.abs(distance) > 60) select(current.value - Math.sign(distance))
}

function cancelDrag() {
  drag = undefined
}

// 坐标沿用原型的 1440 × 900 画布。只更新 SVG 路径，避免逐帧重绘表单。
const pointer = { x: 720, y: 650, strength: 0 }
const target = { ...pointer }
let frame = 0
let previous = 0
let phase = 0
function follow(event: PointerEvent) {
  const rect = root.value!.getBoundingClientRect()
  const x = event.clientX - rect.left
  const y = event.clientY - rect.top
  const touch = event.pointerType === 'touch'
  if (touch || drag || (event.target as Element).closest('header, section, footer')) marginalia.value?.clear()
  else marginalia.value?.move({ x, y })
  if (touch || motion?.matches) return
  target.x = x * 1440 / rect.width
  target.y = y * 900 / rect.height
  target.strength = 1
}

function leave() {
  marginalia.value?.clear()
  target.strength = 0
}

function draw() {
  const dy = 155 * Math.tanh((pointer.y - 680) / 270)
  waveGroup.value?.querySelectorAll('path').forEach((line, i) => {
    const q = i / 36
    const a = Math.sin(phase + q * 3)
    const b = Math.cos(phase * .78 + q * 4)
    const pull = (x: number) => dy * pointer.strength * Math.exp(-(((pointer.x - x) / 320) ** 2))
      * (.76 + .24 * Math.cos(4 * q + phase))
    line.setAttribute('d', [
      'M-30', 680 + q * 155 + 40 * a + pull(0),
      'C350', 960 - 290 * q + 70 * b + pull(350),
      600, 525 + 240 * q + 65 * a + pull(600),
      960, 685 + 75 * b + pull(960),
      'S1290', 300 + 470 * q + 120 * a + pull(1290),
      1510, 245 + 340 * q + 130 * b + pull(1510)
    ].join(' '))
    if (i % 9 === 0) line.setAttribute('stroke-dashoffset', String(-phase * 230))
  })
}

function animate(now: number) {
  const elapsed = Math.min(now - previous, 100)
  previous = now
  if (!drag && !document.hidden) {
    const easing = 1 - Math.exp(-elapsed / 145)
    for (const key of ['x', 'y', 'strength'] as const) pointer[key] += (target[key] - pointer[key]) * easing
    phase += elapsed * .0011
    draw()
  }
  frame = requestAnimationFrame(animate)
}

function applyMotion() {
  playing.value = !motion?.matches
  schedule()
  if (frame) cancelAnimationFrame(frame)
  if (playing.value && typeof requestAnimationFrame === 'function') frame = requestAnimationFrame(animate)
}

onMounted(() => {
  draw()
  applyMotion()
  motion?.addEventListener('change', applyMotion)
  window.addEventListener('keydown', onKey)
  window.addEventListener('blur', leave)
})
onUnmounted(() => {
  window.clearInterval(timer)
  if (frame) cancelAnimationFrame(frame)
  motion?.removeEventListener('change', applyMotion)
  window.removeEventListener('keydown', onKey)
  window.removeEventListener('blur', leave)
})
</script>

<template>
  <div ref="root" class="auth-scenes" @pointerdown="startDrag" @pointerup="endDrag"
    @lostpointercapture="cancelDrag" @pointermove="follow" @pointerleave="leave" @pointercancel="leave"
    @focusin="formActive = !!($event.target as Element).closest('form')" @focusout="formActive = false">
    <div class="art" :class="{ backwards }" aria-hidden="true">
      <Transition name="slide">
        <div :key="current" class="scene"
          :style="{ backgroundPosition: (current % 2) * 100 + '% ' + Math.floor(current / 2) * 100 + '%' }" />
      </Transition>
    </div>
    <AuthMarginalia ref="marginalia" />
    <svg class="waves" viewBox="0 0 1440 900" preserveAspectRatio="none" aria-hidden="true">
      <g ref="waveGroup" fill="none">
        <path v-for="n in 37" :key="n" :stroke="(n-1) % 6 ? '#437ba45c' : '#b27a28ae'"
          :stroke-width="(n-1) % 9 === 0 ? 2 : (n-1) % 6 ? .8 : 1.5"
          :stroke-dasharray="(n-1) % 9 === 0 ? '75 230' : undefined" />
      </g>
    </svg>
    <slot />
    <footer>
      <nav aria-label="切换业务场景">
        <button v-for="(topic, i) in topics" :key="topic" type="button" :aria-pressed="current === i" @click="select(i)">
          <i>0{{ i + 1 }}</i>{{ topic }}
        </button>
      </nav>
      <button type="button" class="play" :aria-label="playing ? '暂停轮播' : '自动轮播'" @click="toggle">
        {{ playing ? 'Ⅱ' : '▶' }}
      </button>
      <div class="controls">
        <span class="caption">{{ topics[current] }}</span>
        <span class="count">0{{ current + 1 }} / 04</span>
        <button type="button" aria-label="上一业务场景" @click="select(current - 1)">←</button>
        <button type="button" aria-label="下一业务场景" @click="select(current + 1)">→</button>
      </div>
    </footer>
  </div>
</template>

<style scoped>
.auth-scenes {
  position: relative;
  isolation: isolate;
  display: flex;
  flex-direction: column;
  min-height: max(690px, 100svh);
  padding: 0 6vw;
  overflow: hidden;
  background: white;
  color: #192e40;
  font: 15px "Microsoft YaHei", sans-serif;
  touch-action: pan-y pinch-zoom;
}
.art, .art::after, .scene, .waves {
  position: absolute;
  inset: 0;
  pointer-events: none;
}
.art { z-index: -3; overflow: hidden; --shift: 100%; }
.art.backwards { --shift: -100%; }
.scene {
  background: url('../assets/auth-scenes.png') no-repeat;
  background-size: 200% 200%;
  overflow: hidden;
  transition: transform .85s cubic-bezier(.2, .7, .25, 1);
}
.slide-enter-from { transform: translateX(var(--shift)); }
.slide-leave-to { transform: translateX(calc(-1 * var(--shift))); }
.scene::before, .scene::after { content: ''; position: absolute; background: inherit; }
.scene::before { inset: -4%; filter: blur(24px); }
.scene::after {
  right: -3vw;
  top: 50%;
  width: max(68vw, 100svh);
  aspect-ratio: 1;
  transform: translateY(-50%);
  mask-image: linear-gradient(90deg, transparent, black 25%);
}
.art::after {
  content: '';
  background: linear-gradient(100deg, #fff 3%, #fffffff0 30%, #ffffffa8 43%, transparent 65%),
    linear-gradient(0deg, #fffffff5, transparent 22%, transparent 85%, #ffffffad);
}
.waves {
  width: 100%;
  height: 100%;
  z-index: -1;
  mask-image: linear-gradient(100deg, #0001 25%, #000 56%);
}
footer, nav, .controls, nav button { display: flex; align-items: center; }
footer { gap: 24px; padding: 18px 0 24px; user-select: none; }
.signup footer { padding: 10px 0 18px; }
nav { gap: 3vw; }
button {
  cursor: pointer;
  border: 0;
  padding: 0;
  color: inherit;
  background: transparent;
  font: inherit;
}
nav button {
  gap: 10px;
  min-width: 8vw;
  padding: 14px 0;
  color: #546476;
  font-size: 17px;
  border-bottom: 2px solid #8392a44a;
  white-space: nowrap;
}
nav i { font: italic 16px Georgia, serif; color: #89704b; }
nav button[aria-pressed=true] { border-color: #aa792c; color: #142a40; font-weight: bold; }
.play { margin-left: auto; background: #1c3449; color: white; width: 40px; height: 40px; border-radius: 50%; flex: none; }
.controls { gap: 10px; background: #ffffffa8; border-radius: 50px; padding: 6px 8px 6px 20px; }
.caption { font: italic 21px KaiTi, serif; letter-spacing: 2px; color: #805c27; margin-right: 6px; }
.count { font: 16px Georgia, serif; letter-spacing: 1px; margin-right: 14px; }
.controls button { border: 1px solid #a5b3be; width: 42px; height: 42px; border-radius: 50%; font-size: 19px; }
.controls button:hover { background: #e3edf4; }
@media (max-width: 1120px) {
  .caption { display: none; }
  footer, nav { gap: 14px; }
}
@media (prefers-reduced-motion: reduce) {
  .scene, .scene::after { animation: none; transition: none; }
}
@media (max-width: 820px) {
  footer { flex-wrap: wrap; gap: 6px 14px; padding: 8px 0 16px; }
  nav { flex: 0 0 100%; justify-content: space-between; gap: 4px; }
  nav button { min-width: max-content; gap: 4px; font-size: 14px; }
  nav i { font-size: 12px; }
  .controls { gap: 8px; padding: 2px 4px 2px 14px; }
  .art { opacity: .48; }
}
@media (max-width: 370px) {
  nav i { display: none; }
}
</style>
