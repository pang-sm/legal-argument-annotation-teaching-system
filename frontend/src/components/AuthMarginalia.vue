<script setup lang="ts">
import { onMounted, onUnmounted, ref } from 'vue'

const positions = [
  [48, 15], [2, 27, 1], [73, 79], [94, 26, 1], [47, 41, 1], [70, 14],
  [48, 78], [87, 36, 1], [29, 14], [55, 31], [65, 64], [41, 33, 1], [18, 79],
  [67, 34, 1], [51, 57], [56, 22], [62, 48], [82, 59], [37, 67], [46, 88],
  [7, 16], [76, 68], [58, 73], [92, 51, 1], [48, 32], [75, 25], [84, 17, 1]
]
const passages = [
  ['第六百七十五条', '借款人应当按照约定的期限返还借款。'],
  ['第四百六十五条', '依法成立的合同，受法律保护。'],
  ['第六百七十四条', '借款人应当按照约定的期限支付利息。'],
  ['第六百七十二条', '贷款人按照约定可以检查、监督借款的使用情况。'],
  ['第五条', '依自己的意愿决定民事法律关系。'],
  ['第六条', '公平划分各方的权利与义务。'],
  ['第七条', '遵循诚信原则，信守承诺。'],
  ['第八条', '遵守法律与公序良俗。'],
  ['第九条', '节约资源，保护生态环境。'],
  ['第十条', '处理民事纠纷，先看法律规定。']
]
const principles = ['自愿原则', '公平原则', '诚信原则', '公序良俗', '绿色原则', '法律适用']
const captions = positions.map(([x, y, vertical], i) => {
  const k = i % passages.length
  const p = (i - 15) % principles.length
  return {
    x, y, vertical,
    heading: i < 15 ? '民法典　' + passages[k][0] + (k < 4 ? ' · 节选' : ' · 要旨') : '',
    text: i < 15 ? passages[k][1] : '§ ' + (p + 5) + '　' + principles[p]
  }
})

const layer = ref<HTMLElement>()
let observer: ResizeObserver | undefined
let frame = 0
let point: { x: number; y: number } | null = null
type Bounds = { el: HTMLElement; left: number; top: number; width: number; height: number }
let visible: Bounds[] = []

// 使用未变换的排版位置计算距离，避免文字跟随指针时反复触发自身。
function layout() {
  const area = layer.value!
  const box = area.getBoundingClientRect()
  const zones = Array.from(area.parentElement!.querySelectorAll('header, section, footer'),
    el => el.getBoundingClientRect())
  const occupied: DOMRect[] = []
  const bounds = Array.from(area.querySelectorAll<HTMLElement>('.passage'), el => ({
    el, left: el.offsetLeft, top: el.offsetTop, width: el.offsetWidth, height: el.offsetHeight
  }))
  visible = bounds.filter(({ el, left, top, width, height }) => {
    const rect = new DOMRect(box.left + left, box.top + top, width, height)
    const hits = (r: DOMRect, pad: number) => rect.left < r.right + pad && rect.right > r.left - pad
      && rect.top < r.bottom + pad && rect.bottom > r.top - pad
    const hide = !width || rect.right > box.right - 10
      || zones.some(r => hits(r, 15)) || occupied.some(r => hits(r, 12))
    el.style.visibility = hide ? 'hidden' : 'visible'
    if (hide) reset(el)
    else occupied.push(rect)
    return !hide
  })
  update()
}

function reset(el: HTMLElement) {
  if (!el.classList.contains('near')) return
  el.classList.remove('near')
  for (const key of ['--strength', '--dx', '--dy']) el.style.removeProperty(key)
}

function update() {
  for (const { el, left, top, width, height } of visible) {
    if (!point) { reset(el); continue }
    const dx = point.x - left
    const dy = point.y - top
    const gap = Math.hypot(Math.max(0, -dx, dx - width), Math.max(0, -dy, dy - height))
    if (gap > 155) { reset(el); continue }

    const t = 1 - gap / 155
    const strength = t * t * (3 - 2 * t)
    const vertical = height > width
    const cross = vertical ? dx - width / 2 : dy - height / 2
    const along = vertical ? dy - height / 2 : dx - width / 2
    const follow = 12 * Math.tanh(along / 80) * strength
    const avoid = (cross >= 0 ? -15 : 15) * Math.exp(-Math.abs(cross) / 45) * strength
    el.classList.add('near')
    el.style.setProperty('--strength', String(strength))
    el.style.setProperty('--dx', (vertical ? avoid : follow) + 'px')
    el.style.setProperty('--dy', (vertical ? follow : avoid) + 'px')
  }
}

function move(next: typeof point) {
  point = next
  layer.value?.classList.add('interactive')
  if (!frame) frame = requestAnimationFrame(() => {
    frame = 0
    update()
  })
}
function clear() { move(null) }
defineExpose({ move, clear })

onMounted(() => {
  const root = layer.value!.parentElement!
  if (typeof ResizeObserver !== 'undefined') {
    observer = new ResizeObserver(layout)
    observer.observe(root)
    root.querySelectorAll('header, section, footer').forEach(el => observer!.observe(el))
  }
  layout()
  window.addEventListener('scroll', clear)
  window.addEventListener('resize', clear)
})
onUnmounted(() => {
  observer?.disconnect()
  if (frame) cancelAnimationFrame(frame)
  window.removeEventListener('scroll', clear)
  window.removeEventListener('resize', clear)
})
</script>

<template>
  <div ref="layer" class="margins" aria-hidden="true">
    <div v-for="(item, i) in captions" :key="i" class="passage" :class="{ vertical: item.vertical }"
      :style="{ left: item.x + '%', top: item.y + '%' }">
      <span :style="{ animationDuration: (10 + i * 2) + 's', animationDelay: -(i * 5 + 2) + 's' }">
        <small v-if="item.heading">{{ item.heading }}</small>{{ item.text }}
      </span>
    </div>
  </div>
</template>

<style scoped>
.margins { position: absolute; inset: 0; z-index: -1; overflow: hidden; pointer-events: none; }
.passage {
  --strength: 0;
  --base: .105;
  position: absolute;
  white-space: nowrap;
  font: clamp(12px, .96vw, 17px)/1.9 SimSun, serif;
  letter-spacing: .13em;
  color: #184a3b;
  opacity: calc(var(--base) + .74 * var(--strength));
  filter: blur(calc(.42px * (1 - var(--strength))));
  translate: var(--dx, 0px) var(--dy, 0px);
  transition: opacity 1.55s, filter 1.3s, translate 1.1s cubic-bezier(.2, .65, .25, 1);
  text-shadow: 0 0 5px white;
}
.margins:not(.interactive) .passage { opacity: .1; }
.passage:nth-child(even) { color: #704425; font-size: clamp(11px, .86vw, 15px); }
.passage:nth-child(n+5) { --base: .08; font-size: clamp(11px, .82vw, 15px); color: #354039; }
small { display: block; margin-top: 6px; color: #627489; font: italic 1em Georgia, SimSun, serif; letter-spacing: .18em; }
.vertical { writing-mode: vertical-rl; }
.passage.near {
  transition-duration: .28s, .32s, .36s;
  text-shadow: 0 0 4px white, 0 0 9px white, 0 0 14px white;
}
span { display: block; animation: drift ease-in-out infinite alternate; }
.near span { animation-play-state: paused; }
@keyframes drift {
  from { transform: translate(-7px, 10px); }
  to { transform: translate(8px, -12px); }
}
@media (max-width: 1100px) {
  .passage:is(:nth-child(1), :nth-child(2), :nth-child(5), :nth-child(7)) { display: none; }
}
@media (prefers-reduced-motion: reduce) {
  .passage { translate: none; transition: none; }
  span { animation: none; }
}
</style>
