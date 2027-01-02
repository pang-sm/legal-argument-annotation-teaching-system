<script setup lang="ts">
import { computed, h, watch, nextTick, onMounted, onUnmounted, ref } from 'vue'
import { api, errorMessage } from '@/api/client'
import type { GuideVersion, PageView, RuleSet } from '@/api/types'
import LabelBadge from '@/components/LabelBadge.vue'
import LoadError from '@/components/LoadError.vue'
import { toastError } from '@/stores/toast'
import { groupLabelsByGuide } from '@/utils/labelGuide'

const requestedVersion = new URLSearchParams(window.location.search).get('version')
const ruleSet = ref<RuleSet | null>(null)
const loading = ref(true)
const error = ref('')
const loaded = ref(false)
const tocOpen = ref(window.innerWidth > 1020)
const labelFilter = ref<'ALL' | 'PROP' | 'NP'>('ALL')
const activeKey = ref<string>('')
let observer: IntersectionObserver | null = null
const history = ref<GuideVersion[]>([])
const historyPage = ref(1)
const historyTotal = ref(0)
const historyLoading = ref(false)
const historyError = ref('')
const historyLoaded = ref(false)

async function loadHistory() {
  historyLoading.value = true
  try {
    const result = await api.get<PageView<GuideVersion>>(
      `/guides?state=ARCHIVED&page=${historyPage.value}&pageSize=20`)
    history.value = result.items
    historyTotal.value = result.total
    historyLoaded.value = true
    historyError.value = ''
  } catch (e) {
    historyError.value = errorMessage(e)
  } finally {
    historyLoading.value = false
  }
}

const historyDialog = ref<HTMLDialogElement>()
function openHistory() {
  historyDialog.value?.showModal()
  if (!historyLoaded.value && !historyLoading.value) void loadHistory()
}

const size = ref(18)
const query = ref('')
const keyword = computed(() => query.value.trim().toLowerCase())
const matches = (value: string) => value.toLowerCase().includes(keyword.value)

// Create text nodes even when imported definitions contain HTML-like text.
function Highlight({ value }: { value: string }) {
  const q = keyword.value
  if (!q) return value
  const parts = []
  const lower = value.toLowerCase()
  let start = 0
  for (let i = lower.indexOf(q); i >= 0; i = lower.indexOf(q, start)) {
    parts.push(value.slice(start, i), h('mark', value.slice(i, i + q.length)))
    start = i + q.length
  }
  return [...parts, value.slice(start)]
}

const orderedLabels = computed(() =>
  groupLabelsByGuide(ruleSet.value?.labels ?? []).flatMap((group) => group.labels)
)
const filteredLabels = computed(() => orderedLabels.value.filter(label => {
  if (labelFilter.value !== 'ALL' && label.proposition !== (labelFilter.value === 'PROP')) return false
  return [label.code, label.definition, label.proposition ? '命题 ' + label.baseType : '非命题'].some(matches)
}))

const names: Record<string, string> = { S: '支持', J: '组合', M: '匹配', A: '反对', I: '同一' }
const selected = ref('')
const rules = computed(() => {
  if (ruleSet.value?.relationRules?.length) return ruleSet.value.relationRules
  // Earlier versions store the definitions only in the relations chapter.
  const body = ruleSet.value?.sections.find(s => s.sectionKey === 'relations')?.body ?? ''
  const seen = new Set<string>()
  return body.split(/\r?\n/).flatMap(line => {
    const match = line.match(/^\s*(\S+?)关系\s*([SJMAI])\s*[：:]\s*(.+)$/)
    if (!match || names[match[2]] !== match[1] || seen.has(match[2])) return []
    const [, , code, definition] = match
    seen.add(code)
    return [{ code, definition, ordered: /有方向|有序|方向为/.test(definition),
      minimumArguments: undefined, maximumArguments: undefined }]
  })
})
const displayedRules = computed(() => rules.value.filter(r =>
  [r.code, names[r.code] ?? '', r.definition].some(matches)))
const rule = computed(() => displayedRules.value.find(r => r.code === selected.value) ?? displayedRules.value[0])
const example = [
  '教学补例 · 假设双方约定，交付并验收通过后才可请款。',
  'p1　甲方已交付咨询报告。\np2　乙方已验收通过。\np3　甲方已满足约定的请款条件。',
  'S(J(p1, p2), p3)　先组合，再支持。只完成交付或只确认验收，都不能单独满足两个条件。'
]
const showExample = computed(() => ['S', 'J'].every(code => rules.value.some(r => r.code === code)))

// Keep imported content intact, including versions that already supply a dictionary.
const chapters = computed(() => {
  const list = (ruleSet.value?.sections ?? []).map(({ sectionKey, title, body }) => ({ sectionKey, title, body }))
  if (rules.value.length && !list.some(s => s.sectionKey === 'relations')) {
    list.push({ sectionKey: 'relations', title: '关系规则', body: '' })
  }
  if (list.every(s => /^\d/.test(s.title))) {
    list.sort((a, b) => a.title.split(' ')[0].localeCompare(b.title.split(' ')[0], 'zh', { numeric: true }))
  }
  if (!list.some(s => s.sectionKey === 'label-dictionary')) {
    const index = list.findIndex(s => s.sectionKey === 'relations')
    list.splice(index < 0 ? list.length : index, 0, { sectionKey: 'label-dictionary', title: '§ 要素标签释义', body: '' })
  }
  return list.map(s => {
    const prefix = s.title.match(/^([\d.—–-]+|§)\s+/)
    return { ...s, number: prefix?.[1] ?? '', name: s.title.slice(prefix?.[0].length ?? 0) }
  })
})
const demo = computed(() => chapters.value.find(s => s.sectionKey === 'demo-case'))
const visible = computed(() => chapters.value.filter(s =>
  matches(s.title) || matches(s.body)
  || (s.sectionKey === 'label-dictionary' && filteredLabels.value.length)
  || (s.sectionKey === 'relations' && displayedRules.value.length)
  || (s.sectionKey === 'demo-case' && showExample.value && example.some(matches))
))

function setAnchor(key = '') {
  window.history.replaceState(window.history.state, '', location.pathname + location.search +
    (key ? '#guide-' + encodeURIComponent(key) : ''))
}

watch(query, async () => {
  labelFilter.value = 'ALL'
  activeKey.value = visible.value[0]?.sectionKey ?? ''
  setAnchor()
  if (window.scrollY) window.scrollTo(0, 0)
  await nextTick()
  setupObserver()
})

async function jump(key: string, reset = false) {
  if (reset) query.value = ''
  if (window.innerWidth <= 1020) tocOpen.value = false
  await nextTick()
  setAnchor(key)
  activeKey.value = key
  document.getElementById('guide-' + key)?.scrollIntoView?.({ block: 'start' })
}

watch(activeKey, () => {
  const link = document.querySelector<HTMLElement>('#toc .on')
  const sidebar = link?.closest<HTMLElement>('.guide-sidebar')
  if (!link || !sidebar || window.innerWidth <= 1020) return
  const box = sidebar.getBoundingClientRect()
  const item = link.getBoundingClientRect()
  if (item.bottom > box.bottom) sidebar.scrollTop += item.bottom - box.bottom
  if (item.top < box.top) sidebar.scrollTop -= box.top - item.top
}, { flush: 'post' })

function setupObserver() {
  observer?.disconnect()
  if (typeof IntersectionObserver === 'undefined') return
  observer = new IntersectionObserver(
    (entries) => {
      const visible = entries
        .filter((e) => e.isIntersecting)
        .sort((a, b) => a.boundingClientRect.top - b.boundingClientRect.top)
      if (visible[0]?.target.id) {
        activeKey.value = visible[0].target.id.replace(/^guide-/, '')
      }
    },
    { rootMargin: '-12% 0px -70% 0px', threshold: 0 }
  )
  document.querySelectorAll<HTMLElement>('#paper .chapter').forEach((el) => observer?.observe(el))
}

async function load() {
  loading.value = true
  try {
    ruleSet.value = await api.get<RuleSet>(requestedVersion ? `/guides/${encodeURIComponent(requestedVersion)}` : '/guides/active')
    loaded.value = true
    error.value = ''
    activeKey.value = visible.value[0]?.sectionKey ?? ''
    loading.value = false
    await nextTick()
    setupObserver()
    if (window.location.hash.startsWith('#guide-')) {
      const target = chapters.value.find(s => '#guide-' + encodeURIComponent(s.sectionKey) === window.location.hash)
      if (target) {
        activeKey.value = target.sectionKey
        document.getElementById('guide-' + target.sectionKey)?.scrollIntoView?.({ block: 'start' })
      }
    }
  } catch (e) {
    error.value = errorMessage(e)
    toastError(error.value)
  } finally {
    loading.value = false
  }
}

onMounted(load)
onUnmounted(() => observer?.disconnect())
</script>

<template>
  <div class="guide-reader">
    <div class="reader">
      <div class="mast">
        <div class="actions">
          <h1>标注指南</h1>
          <span v-if="ruleSet" class="edition">{{ requestedVersion ? '指定版本' : '当前生效' }} · {{ ruleSet.versionCode }}</span>
        </div>
        <div class="actions">
          <a v-if="requestedVersion" href="/guide">返回当前版本</a>
          <button @click="openHistory">历史版本</button>
          <button aria-label="切换正文字号" @click="size = size === 20 ? 16 : size + 2">Aa　{{ size }}</button>
        </div>
      </div>
      <dialog ref="historyDialog" aria-label="历史版本">
        <h2>历史版本</h2>
        <p v-if="historyLoading" class="note">加载中…</p>
        <LoadError :error="historyError" :stale="historyLoaded" :loading="historyLoading" @retry="loadHistory" />
        <p v-if="historyLoaded && !historyError && !history.length" class="note">暂无历史归档版本。</p>
        <ul v-if="history.length">
          <li v-for="version in history" :key="version.id">
            <a :href="`/guide?version=${version.id}`" :aria-current="requestedVersion === version.id ? 'page' : undefined">{{ version.versionCode }}</a>
          </li>
        </ul>
        <nav v-if="historyTotal > 20" class="row tight" aria-label="指南历史分页">
          <button type="button" class="btn-mini" :disabled="historyLoading || historyPage === 1" @click="historyPage--; loadHistory()">上一页</button>
          <button type="button" class="btn-mini" :disabled="historyLoading || historyPage * 20 >= historyTotal" @click="historyPage++; loadHistory()">下一页</button>
        </nav>
        <form method="dialog"><button>关闭</button></form>
      </dialog>
      <LoadError :error="error" :stale="loaded" :loading="loading" @retry="load" />

      <div v-if="loading" class="empty">加载中…</div>
      <div v-else-if="!error && !ruleSet" class="empty">尚未启用指南版本，请联系管理员导入并启用。</div>
      <div v-else-if="ruleSet && (!error || loaded)" class="layout">
        <aside class="index guide-sidebar">
          <label class="find"><svg width="18" height="18" viewBox="0 0 24 24" stroke="currentColor" stroke-width="2" fill="none"><circle cx="10" cy="10" r="7"/><path d="M15 15l7 7"/></svg><input type="search" v-model="query" placeholder="检索本版全文" aria-label="检索本版全文"></label>
          <div id="status" role="status">{{ keyword ? '匹配 ' + visible.length + ' 个章节' : '' }}</div>
          <details :open="tocOpen" @toggle="tocOpen = ($event.target as HTMLDetailsElement).open">
            <summary>指南目录</summary>
            <div id="toc">
              <a v-for="s in visible" :key="s.sectionKey" :href="'#guide-' + s.sectionKey"
                :class="{ on: activeKey === s.sectionKey }" :aria-current="activeKey === s.sectionKey ? 'location' : undefined"
                @click.prevent="jump(s.sectionKey)">
                <em v-if="s.number">{{ s.number }}</em>{{ s.name.replace(/（.*?）/g, '') }}
              </a>
            </div>
          </details>
        </aside>
        <div style="min-width:0">
          <div class="jump">
            <a @click.prevent="jump('label-dictionary', true)" href="#guide-label-dictionary"><small>01 / {{ orderedLabels.length }} 项</small><b>要素标签</b><svg viewBox="0 0 90 65" fill="none" stroke="currentColor"><path d="M23 10h47v42H23zM17 16v42h47M32 21h29M32 30h29M32 39h18"/><path d="M54 10v15l5-4 5 4V10" fill="currentColor"/></svg></a>
            <a v-if="chapters.some(s => s.sectionKey === 'relations')" @click.prevent="jump('relations', true)" href="#guide-relations"><small>02 / {{ rules.length }} 类</small><b>关系规则</b><svg viewBox="0 0 90 65" fill="none" stroke="currentColor"><circle cx="20" cy="13" r="8"/><circle cx="20" cy="51" r="8"/><circle cx="49" cy="32" r="9"/><path d="M27 17l14 10M27 47l14-10M58 32h24l-6-5m6 5-6 5M44 32h10m-5-5v10"/></svg></a>
            <a v-if="demo" @click.prevent="jump('demo-case', true)" href="#guide-demo-case"><small>03 / § {{ demo.number }}</small><b>案例图示</b><svg viewBox="0 0 90 65" fill="none" stroke="currentColor"><path d="M10 5h24v15H10zM56 5h24v15H56zM22 20v12h46V20M45 32v14m-5-5 5 5 5-5M33 46h24v14H33z"/><circle cx="45" cy="32" r="4" fill="currentColor"/></svg></a>
          </div>
          <article id="paper" :style="{ '--size': size + 'px' }">
            <div v-if="!visible.length" class="chapter filters">
              没有找到匹配内容。<button @click="query = ''">清空检索</button>
            </div>
            <section v-for="s in visible" :id="'guide-' + s.sectionKey" :key="s.sectionKey" class="chapter">
              <h2><i v-if="s.number">{{ s.number }}</i><Highlight :value="s.name" /></h2>
              <figure v-if="s.sectionKey === 'relations' && rule">
                <div class="filters">
                  <button v-for="r in displayedRules" :key="r.code" :aria-pressed="r.code === rule.code"
                    @click="selected = r.code">{{ r.code }}　{{ names[r.code] }}</button>
                </div>
                <svg v-if="names[rule.code] && (rule.minimumArguments ?? 2) <= 2 && (rule.maximumArguments ?? 2) >= 2"
                  viewBox="0 0 360 72" style="max-height:110px" fill="none" stroke="#225745" stroke-width="1.6"
                  role="img" :aria-label="names[rule.code]">
                  <g v-if="rule.code === 'I'"><rect x="74" y="12" width="212" height="48"/><path d="M188 20l-16 32"/></g>
                  <g v-else>
                    <path d="M62 15h70v42H62zM228 15h70v42h-70zM132 36h34m28 0h34"/>
                    <path v-if="rule.ordered" d="M220 30l8 6-8 6"/>
                    <circle cx="180" cy="36" r="14" :fill="rule.code === 'S' ? '#225745' : 'white'"/>
                    <path v-if="['J','M'].includes(rule.code)" d="M172 36h16m-8-8v16"/>
                  </g>
                  <g font-size="19" text-anchor="middle" fill="#225745" stroke="none">
                    <text x="101" y="42">p1</text><text x="259" y="42">p2</text>
                  </g>
                </svg>
                <figcaption><span v-if="rule.minimumArguments != null">{{ rule.ordered ? '有向' : '无向' }} · {{ rule.maximumArguments == null ? '至少 ' + rule.minimumArguments
                  : rule.minimumArguments === rule.maximumArguments ? rule.minimumArguments : rule.minimumArguments + '–' + rule.maximumArguments }}
                  个参数　｜　</span><Highlight :value="rule.definition" /></figcaption>
              </figure>
              <p v-for="(paragraph, i) in s.body.split('\n\n').filter(Boolean)" :key="i"><Highlight :value="paragraph" /></p>
              <template v-if="s.sectionKey === 'label-dictionary'">
                <div v-if="!keyword" class="filters">
                  <button v-for="(name, key) in { ALL: '全部', PROP: '命题', NP: '非命题' }" :key="key"
                    :aria-pressed="labelFilter === key" @click="labelFilter = key">{{ name }}</button>
                </div>
                <div class="note">共 {{ filteredLabels.length }} 个标签</div>
                <table aria-label="要素标签释义">
                  <tbody>
                    <tr v-for="label in filteredLabels" :key="label.code" class="term">
                      <th scope="row"><LabelBadge :code="label.code" />
                        <small>{{ label.proposition ? '命题 · ' + label.baseType : '非命题' }}</small>
                      </th>
                      <td><p><Highlight :value="label.definition" /></p></td>
                    </tr>
                  </tbody>
                </table>
              </template>
              <figure v-if="s.sectionKey === 'demo-case' && showExample">
                <figcaption><Highlight :value="example[0]" /></figcaption>
                <p><Highlight :value="example[1]" /></p>
                <svg viewBox="0 0 460 146" role="img" aria-label="p1 与 p2 组合，共同支持 p3" fill="none" stroke="#225745" stroke-width="1.8">
                <path d="M12 10h75v46H12zM12 90h75v46H12zM370 50h75v46h-75zM87 33H130L177 65M87 113h43l47-32M207 73H368l-10-7m10 7-10 7"/>
                <circle cx="191" cy="73" r="16"/><path d="M182 73h18m-9-9v18"/><circle cx="288" cy="73" r="8" fill="#225745"/>
                <g fill="#214e43" stroke="none" font-size="22" text-anchor="middle"><text x="49" y="40">p1</text><text x="49" y="120">p2</text><text x="407" y="80">p3</text><text x="191" y="117" font-size="16">组合 J</text><text x="288" y="48" font-size="16">支持 S</text></g></svg>
                <figcaption><Highlight :value="example[2]" /></figcaption>
              </figure>
            </section>
          </article>
        </div>
      </div>
    </div>
  </div>
</template>

<style scoped>
.guide-reader {
  --pine:#155343;
  --gold:#956030;
  --song:var(--font-serif);
  --line:#dbdfd5;
  --muted:#596f65;
  background:#f7f8f5;
  min-height:calc(100vh - 70px);
  color:#182b27;
  font:15px/1.6 'Microsoft YaHei',sans-serif;
}
button,input { color:inherit; font:inherit }
button { cursor:pointer }
a { color:var(--pine) }
#toc a,.jump a { text-decoration:none }
#toc a { color:inherit }
#toc a:hover { background:#edf2ec }
.jump a { transition:transform .2s }
.jump a:hover { transform:translateY(-3px) }
table { width:100%; border-collapse:collapse; table-layout:fixed }
th { text-align:left; font-weight:400 }
dialog form { text-align:right; margin-top:16px }
dialog li { padding:6px }
.reader{max-width:1380px;margin:auto;padding:28px 4vw 90px}
.mast,.actions,.jump,.find,.filters{display:flex;align-items:center;gap:12px;flex-wrap:wrap}
.mast{justify-content:space-between;margin-bottom:24px}
h1,h2,.jump b{font-family:var(--song);color:#163f35;margin:0}
h1{font-size:36px;letter-spacing:4px}
.actions button,.filters button,dialog button,.mast button{font-size:14px;padding:6px 12px;border-radius:7px;border:1px solid var(--line);background:white}
.actions button:hover,.filters button[aria-pressed=true]{color:white;background:var(--pine)}
.edition{font:14px Georgia,SimSun,serif;color:#86582c;background:#f6efdf;padding:5px 10px;border-radius:5px}
.layout{display:grid;grid-template-columns:245px minmax(0,1fr);gap:28px;align-items:start}
.index{position:sticky;top:88px;max-height:calc(100vh - 104px);overflow:auto;scrollbar-width:thin}
.find{background:white;border:1px solid #c8d6cf;border-radius:9px;padding:10px 12px;gap:8px;flex-wrap:nowrap}
.find:focus-within{border-color:var(--pine)}
.find input[type=search]{min-width:0;width:100%;min-height:24px;height:24px;padding:0;border:none;outline:none;background:none;font-size:14px}
summary{cursor:pointer;font-weight:bold;padding:18px 4px 10px}
#toc a{display:block;padding:7px 10px;font-size:14px;border-left:2px solid transparent}
#toc a.on{background:#e4eee7;border-color:var(--pine);color:var(--pine);font-weight:bold}
#toc em{display:inline-block;width:47px;white-space:nowrap;overflow:hidden;text-overflow:ellipsis;vertical-align:bottom;font:italic 15px Georgia;color:var(--gold)}
.jump{display:grid;grid-template-columns:repeat(3,1fr);margin-bottom:18px}
.jump a{padding:18px;background:#e7eee8;border-radius:10px;color:#385b51;position:relative}
.jump a:nth-child(2){background:#f3eddf;color:#845c34}
.jump a[href="#guide-demo-case"]{background:#e6edf0;color:#415e72}
.jump b{display:block;font-size:21px;color:inherit}
.jump small{font:italic 15px Georgia;display:block;margin-bottom:7px}
.jump svg{position:absolute;right:14px;top:20%;width:32%;height:60%;opacity:.65}
#paper{background:white;border:1px solid var(--line);border-radius:12px;padding:0 clamp(18px,4vw,68px);--size:18px}
.chapter{padding:34px 0;scroll-margin-top:8px;border-bottom:1px solid var(--line)}
.chapter:last-child{border:0}
h2{font-size:25px;line-height:1.5;margin-bottom:16px}
h2 i{font:italic 26px Georgia;color:#986c38;margin-right:14px}
.chapter p{font:var(--size)/1.95 var(--song);letter-spacing:.035em;margin:14px 0 0;white-space:pre-line;overflow-wrap:anywhere}
.chapter p:first-of-type{margin-top:0}
.note,#status{font-size:14px;color:var(--muted);margin:12px 0}
.term{display:grid;grid-template-columns:90px 1fr;gap:14px;border-top:1px dashed #d5dcd6;padding:18px 0}
.term small{display:block;margin-top:6px;color:var(--muted)}
figure{margin:18px 0;background:#f4f7f4;padding:16px;border-radius:10px}
figure svg{width:100%;max-height:200px}
figcaption{font:17px/1.8 KaiTi,STKaiti,var(--song);color:#285448}
:deep(mark){background:#ffe69d}
dialog{width:min(420px,92vw);border:none;border-radius:14px;padding:28px}
dialog::backdrop{background:#122f2955}
@media(max-width:1020px){.layout{grid-template-columns:1fr;gap:14px}.index{position:static;max-height:50vh}.jump svg{display:none}}
@media(max-width:760px){.reader{padding:18px 12px}.mast{gap:8px;margin-bottom:12px}h1{font-size:28px}.jump{gap:6px}.jump a{padding:10px 6px;text-align:center}.jump b{font-size:16px}.jump small{font-size:12px}.chapter{padding:22px 0}.term{grid-template-columns:1fr;gap:6px}.term small{display:inline;margin-left:10px}h2{font-size:22px}.actions{gap:6px}}
@media(prefers-reduced-motion:reduce){.jump a:hover{transform:none}}
</style>
