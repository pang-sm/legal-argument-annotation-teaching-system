import { onMounted, onUnmounted, ref } from 'vue'

type Point = { x: number; y: number }
type Motion = { start: number; end: number; time: number; duration: number; speed: number }
type Drag = { id: number; y: number; start: number; index: number; lastY: number; time: number; v: number }

// 按原型的 14px 网格，为每条文字寻找距离设计坐标最近的空位。
function arrange(page: HTMLElement, i: number, items: HTMLElement[], anchors: Point[]) {
  const width = page.clientWidth
  const height = page.clientHeight
  const figure = page.querySelector('figure')!
  const size = figure.offsetWidth
  const boxes: number[][] = []
  function reserve(x: number, y: number, w: number, h: number, pad: number) {
    boxes.push([x - pad, y - pad, x + w + pad, y + h + pad])
  }
  const radius = [.36, .39, .42, .41, .40][i] * size
  reserve(figure.offsetLeft - radius, figure.offsetTop - size * .49, radius * 2, size * .98, 26)
  page.querySelectorAll<HTMLElement>('h1,h2,.desc,.meta,.folio').forEach(el => {
    if (i >= 3 && el.matches('h2')) {
      el.querySelectorAll('span').forEach(line => {
        reserve(el.offsetLeft + line.offsetLeft, el.offsetTop + line.offsetTop,
          line.offsetWidth, line.offsetHeight, i === 3 ? 43 : 28)
      })
    } else reserve(el.offsetLeft, el.offsetTop, el.offsetWidth, el.offsetHeight, 28)
  })
  const dims = items.map(el => [el.offsetWidth, el.offsetHeight])
  items.forEach((el, j) => {
    const [w, h] = dims[j]
    const anchor = anchors[j]
    let best = Infinity
    let point: Point | undefined
    for (let y = height * .09 + 25; y + h < height * .92 - 25; y += 14) {
      for (let x = 22; x + w < width - 22; x += 14) {
        const score = (x - width * anchor.x / 100) ** 2 + (y - height * anchor.y / 100) ** 2
        if (score >= best || boxes.some(([l, t, r, b]) => x < r && x + w > l && y < b && y + h > t)) continue
        best = score
        point = { x, y }
      }
    }
    el.style.visibility = point ? 'visible' : 'hidden'
    if (!point) return
    el.style.left = point.x + 'px'
    el.style.top = point.y + 'px'
    reserve(point.x, point.y, w, h, 17)
  })
}

function followPointer(items: HTMLElement[], pointer: Point | null) {
  const values = items.map(el => {
    if (!pointer || el.style.visibility === 'hidden') return null
    const w = el.offsetWidth
    const h = el.offsetHeight
    const dx = pointer.x - el.offsetLeft
    const dy = pointer.y - el.offsetTop
    const gap = Math.hypot(Math.max(0, -dx, dx - w), Math.max(0, -dy, dy - h))
    if (gap > 155) return null
    const t = 1 - gap / 155
    const strength = t * t * (3 - 2 * t)
    const vertical = h > w
    const cross = vertical ? dx - w / 2 : dy - h / 2
    const along = vertical ? dy - h / 2 : dx - w / 2
    const follow = 12 * Math.tanh(along / 80) * strength
    const avoid = (cross >= 0 ? -15 : 15) * Math.exp(-Math.abs(cross) / 45) * strength
    return { strength, x: vertical ? avoid : follow, y: vertical ? follow : avoid }
  })
  items.forEach((el, j) => {
    const state = values[j]
    const q = state?.strength ?? 0
    el.classList.toggle('near', !!state)
    el.style.setProperty('--alpha', ((j < 4 ? .105 : .08) + .74 * q).toFixed(3))
    el.style.setProperty('--blur', .42 * (1 - q) + 'px')
    el.style.setProperty('--dx', (state?.x ?? 0) + 'px')
    el.style.setProperty('--dy', (state?.y ?? 0) + 'px')
  })
}

export function useLandingMotion(anchors: Point[][]) {
  const viewport = ref<HTMLElement>()
  const index = ref(0)
  const ripples = ref<(Point & { id: number })[]>([])
  const reduce = window.matchMedia?.('(prefers-reduced-motion: reduce)')
  const listeners = new AbortController()
  const { signal } = listeners
  let pages: HTMLElement[][] = []
  let sections: HTMLElement[] = []
  let observer: ResizeObserver | undefined
  let motion: Motion | null = null
  let drag: Drag | null = null
  let pointer: Point | null = null
  let frame = 0
  let lastFrame = 0
  let serial = 0
  let x = 0, y = 0, tx = 0, ty = 0
  const clamp = (n: number) => Math.max(0, Math.min(anchors.length - 1, n))

  function ripple(e: MouseEvent) {
    if (e.detail && !reduce?.matches) ripples.value.push({ id: ++serial, x: e.clientX, y: e.clientY })
  }

  function requestPaint() {
    if (!frame && typeof requestAnimationFrame === 'function') frame = requestAnimationFrame(paint)
  }

  function stop() {
    motion = null
    viewport.value?.classList.remove('moving')
  }

  function paint(now: number) {
    frame = 0
    const main = viewport.value!
    const height = main.clientHeight
    if (!height) return
    const dt = Math.min(50, now - lastFrame)
    lastFrame = now
    if (motion) {
      const { start, end, time, duration, speed } = motion
      const u = reduce?.matches ? 1 : Math.min(1, Math.max(0, (now - time) / duration))
      // Hermite 插值保留松开鼠标时的速度，落到目标屏时速度归零。
      main.scrollTop = start + (end - start) * u * u * (3 - 2 * u) + speed * duration * u * (1 - u) ** 2
      if (u === 1) stop()
    }
    const top = main.scrollTop
    const next = clamp(Math.round(top / height))
    if (next !== index.value) {
      for (const el of pages[index.value]) {
        el.classList.remove('near')
        for (const key of ['--alpha', '--dx', '--dy', '--blur']) el.style.removeProperty(key)
      }
      index.value = next
    }
    const settled = !drag && !motion && Math.abs(top - next * height) < 4
    followPointer(pages[next], settled ? pointer : null)
    if (reduce?.matches) return
    const ease = 1 - Math.exp(-dt / 115)
    x += (tx - x) * ease
    y += (ty - y) * ease
    sections.forEach(({ style }, i) => {
      const offset = top - i * height
      if (Math.abs(offset) > height + 2) return
      style.setProperty('--imageY', offset * .24 + 'px')
      style.setProperty('--titleY', -offset * .085 + 'px')
      style.setProperty('--copyY', offset * .08 + 'px')
      style.setProperty('--pan', x * 15 + 'px')
      style.setProperty('--lift', y * 12 + 'px')
      style.setProperty('--turn', (x * 13 - y * 6).toFixed(2) + 'deg')
      style.setProperty('--cutX', 50 + x * 45 + '%')
      style.setProperty('--cutY', 50 + y * 39 + x * 9 + '%')
    })
    if (motion || Math.abs(x - tx) + Math.abs(y - ty) > .001) requestPaint()
  }

  function go(n: number, v = 0) {
    const main = viewport.value!
    const start = main.scrollTop
    const end = clamp(n) * main.clientHeight
    const dist = end - start
    if (reduce?.matches || Math.abs(dist) < 1) {
      stop()
      main.scrollTop = end
      index.value = clamp(n)
    } else {
      const duration = Math.min(920, 360 + Math.abs(dist) / main.clientHeight * 400)
      const speed = Math.sign(dist) * Math.max(0, Math.min(Math.sign(dist) * v, 2.6 * Math.abs(dist) / duration))
      main.classList.add('moving')
      motion = { start, end, time: performance.now(), duration, speed }
    }
    requestPaint()
  }

  function release(e: PointerEvent) {
    if (!drag || drag.id !== e.pointerId) return
    const d = drag
    drag = null
    viewport.value!.classList.remove('drag')
    const v = e.timeStamp - d.time < 90 ? d.v : 0
    const distance = d.y - e.clientY
    const advance = Math.abs(distance) > 65 || (Math.abs(distance) > 14 && Math.abs(v) > .55)
    go(e.type === 'pointerup' && advance ? d.index + Math.sign(distance) : d.index, v)
  }

  function clearPointer() {
    pointer = null
    tx = ty = 0
    requestPaint()
  }

  onMounted(() => {
    const main = viewport.value!
    sections = Array.from(main.querySelectorAll('section'))
    pages = sections.map(section => Array.from(section.querySelectorAll<HTMLElement>('.margin-text > div')))
    function layout(section: HTMLElement, i: number) {
      arrange(section, i, pages[i], anchors[i])
    }
    if (typeof ResizeObserver !== 'undefined') {
      observer = new ResizeObserver(entries => {
        const affected = new Set(entries.map(entry => entry.target.closest('section')))
        sections.forEach((section, i) => { if (affected.has(section)) layout(section, i) })
      })
      main.querySelectorAll('section, figure, h1, h2, .desc').forEach(el => observer!.observe(el))
    }
    document.fonts?.ready.then(() => { if (!signal.aborted) sections.forEach(layout) })
    main.addEventListener('scroll', requestPaint, { signal, passive: true })
    main.addEventListener('wheel', () => { if (motion) stop() }, { signal, passive: true })
    window.addEventListener('resize', () => {
      stop()
      main.scrollTop = index.value * main.clientHeight
      requestPaint()
    }, { signal })
    document.addEventListener('keydown', e => {
      if (e.altKey || e.metaKey || e.ctrlKey) return
      const i = index.value
      const keys: Record<string, number> = {
        ArrowUp: i - 1, ArrowDown: i + 1, PageDown: i + 1, PageUp: i - 1, Home: 0, End: anchors.length - 1
      }
      if (Object.hasOwn(keys, e.key)) {
        e.preventDefault()
        go(keys[e.key])
      }
    }, { signal })
    main.addEventListener('pointerdown', e => {
      if (e.button || e.pointerType === 'touch' || (e.target as Element).closest('button,a')) return
      motion = null
      drag = { id: e.pointerId, y: e.clientY, start: main.scrollTop, index: index.value,
        lastY: e.clientY, time: e.timeStamp, v: 0 }
      main.setPointerCapture(e.pointerId)
      main.classList.add('drag', 'moving')
    }, { signal })
    document.addEventListener('pointermove', e => {
      pointer = e.pointerType === 'touch' ? null : { x: e.clientX, y: e.clientY }
      if (pointer && !reduce?.matches) {
        tx = 2 * pointer.x / innerWidth - 1
        ty = 2 * pointer.y / innerHeight - 1
      }
      if (drag && drag.id === e.pointerId) {
        const dt = e.timeStamp - drag.time
        if (dt > 0) drag.v = .55 * drag.v + .45 * (drag.lastY - e.clientY) / dt
        drag.time = e.timeStamp
        drag.lastY = e.clientY
        main.scrollTop = drag.start + drag.y - e.clientY
      }
      requestPaint()
    }, { signal })
    document.documentElement.addEventListener('pointerleave', clearPointer, { signal })
    window.addEventListener('blur', clearPointer, { signal })
    main.addEventListener('pointerup', release, { signal })
    main.addEventListener('pointercancel', release, { signal })
    main.addEventListener('lostpointercapture', release, { signal })
    requestPaint()
  })

  onUnmounted(() => {
    listeners.abort()
    observer?.disconnect()
    if (frame) cancelAnimationFrame(frame)
  })

  return { viewport, index, go, ripple, ripples }
}
