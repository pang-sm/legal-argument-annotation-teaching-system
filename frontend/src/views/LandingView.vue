<script setup lang="ts">
import { ref } from 'vue'
import { useLandingMotion } from '@/composables/useLandingMotion'

const sections = [
  ['cover', '首页', 'LEGAL ARGUMENTATION', '层叠文书构成的蓝白法律符号', 'center'],
  ['ink', '文书标注', 'ANNOTATION', '文书与钢笔', '0 0'],
  ['logic', '论证关系', 'REASONING', '金色天平', '0 100%'],
  ['judge', '多人裁定', 'ADJUDICATION', '白色法槌', '100% 0'],
  ['teach', '教学研习', 'LEARNING', '翻开的法典', '100% 100%']
]
const examples = [
  ['事实', '借款期限已届满，乙仍未还款。', '这句话描述已经发生的事情。'],
  ['规则', '借款人应按约定期限返还借款。', '这句话说明判断所依据的规则。'],
  ['结论', '乙应向甲返还借款。', '把规则用于本案事实，得出这一判断。']
]
const selected = ref(examples.map(() => false))
const example = ref(0)
const compare = ref(false)

// 民法典节选 https://www.court.gov.cn/zixun/xiangqing/233181.html
const passages = [
 ['第六百七十五条','借款人应当按照约定的期限返还借款。'],
 ['第四百六十五条','依法成立的合同，受法律保护。'],
 ['第六百七十四条','借款人应当按照约定的期限支付利息。'],
 ['第六百七十二条','贷款人按照约定可以检查、监督借款的使用情况。']
]
// 后六项为要旨，在页面上与节选区分。
passages.push(
  ['第五条','依自己的意愿决定民事法律关系。'],
  ['第六条','公平划分各方的权利与义务。'],
  ['第七条','遵循诚信原则，信守承诺。'],
  ['第八条','遵守法律与公序良俗。'],
  ['第九条','节约资源，保护生态环境。'],
  ['第十条','处理民事纠纷，先看法律规定。']
)
const margins = [
 [[31,14],[92,32,1],[40,79],[2,39,1],[42,30,1],[73,17],[72,81],[28,48]],
 [[40,14],[4,23,1],[56,81],[94,35,1],[54,29,1],[12,17],[71,13],[38,69]],
 [[28,14],[93,24,1],[35,78],[2,40,1],[50,32,1],[70,15],[71,82],[13,60]],
 [[41,14],[3,29,1],[29,81],[95,27,1],[48,36,1],[13,17],[72,15],[7,76]],
 [[60,14],[94,28,1],[34,82],[2,36,1],[29,44,1],[11,47],[70,41],[51,18]]
]
const tags = ['自愿原则', '公平原则', '诚信原则', '公序良俗', '绿色原则', '法律适用']
const notes = margins.map((row, i) => [
  ...row, [22, 16], [81, 23, 1], [25, 82], [54, 67], [9, 49, 1], [78, 82],
  [59, 25], [63, 56], [36, 40], [16, 70], [87, 64], [48, 15]
].map(([x, y, vertical], j) => {
  const k = (i * 3 + j) % passages.length
  const n = (i + j - 8) % tags.length
  const short = j >= 8 && j < 18
  return {
    x, y, vertical, short,
    heading: short ? '' : '民法典　' + passages[k][0] + (k >= 4 ? ' · 要旨' : ' · 节选'),
    text: short ? '§ ' + (n + 5) + '　' + tags[n] : passages[k][1],
    style: { '--period': (10 + j * 2) + 's', '--delay': -(i + j * 5 + 2) + 's' }
  }
}))

const { viewport, index, go, ripple, ripples } = useLandingMotion(notes)
</script>

<template>
  <div class="landing" @click="ripple">
    <header>
      <button class="logo" @click="go(0)">
        <svg viewBox="0 0 48 48" fill="none" stroke="currentColor" stroke-width="2"><path d="M24 3 44 14v21L24 46 4 35V14Z M24 11v25m-9 0h18M10 18l14-3 14 3"/><path stroke="#aa8142" d="m15 18-5 10q5 5 10 0Zm18 0-5 10q5 5 10 0Z"/></svg>
        法律论证标注与教学支持系统
      </button>
      <nav aria-label="系统介绍">
        <button v-for="([id, label], i) in sections.slice(1)" :key="id" :class="{ on: index === i + 1 }"
          :aria-current="index === i + 1 ? 'page' : undefined" @click="go(i + 1)">{{ label }}</button>
      </nav>
      <router-link class="enter" to="/login">进入系统　↗</router-link>
    </header>

    <div ref="viewport" class="pages">
      <section v-for="([id, label, title, alt, position], i) in sections" :id="id" :key="id" :aria-label="label">
        <div class="meta">0{{ i + 1 }}　/　{{ title }}</div>
        <div class="folio" aria-hidden="true">＋</div>
        <div class="mist" aria-hidden="true"><div class="pic" :style="{ backgroundPosition: position }" /></div>
        <div class="margin-text" aria-hidden="true">
          <div v-for="(note, j) in notes[i]" :key="j" :class="{ vertical: note.vertical, short: note.short }"
            :style="note.style">
            <span><small v-if="note.heading">{{ note.heading }}</small>{{ note.text }}</span>
          </div>
        </div>
        <figure role="img" :aria-label="alt"><div class="pic" :style="{ backgroundPosition: position }" /></figure>

        <template v-if="id === 'cover'">
          <h1><span>字里<small>between the lines</small></span><span>行<b class="split">间</b><em>，</em></span><span>自有<i>逻辑</i><em>。</em></span></h1>
          <div class="desc">
            从裁判文书中找出事实与规则，读懂结论从何而来。<br />
            <button class="try" @click="go(1)">试标一段 <svg viewBox="0 0 56 14" aria-hidden="true"><path d="M0 7H54L46 1M54 7L46 13"/></svg></button>
          </div>
        </template>
        <template v-else-if="id === 'ink'">
          <h2><span>落笔处，</span><span>见<b class="split">分</b>寸。</span></h2>
          <div class="desc">
            点击句子，标记待分析的片段。
            <div id="sample">
              <button v-for="([key, sentence], j) in examples" :key="key" :class="{ selected: selected[j] }"
                :aria-pressed="selected[j]" @click="selected[j] = !selected[j]">{{ sentence }}</button>
            </div>
            <button class="action" @click="go(2)">查看论证关系 ↘</button>
          </div>
        </template>
        <template v-else-if="id === 'logic'">
          <h2><span>事实<em> × </em><b class="split">规则</b></span><span>→ <strong>结论</strong></span></h2>
          <div class="desc">
            <div class="keys">
              <button v-for="([key], j) in examples" :key="key" :class="{ on: example === j }"
                :aria-pressed="example === j" @click="example = j">{{ key }}</button>
            </div>
            <div class="example" aria-live="polite">{{ examples[example][1] }}<br />{{ examples[example][2] }}</div>
          </div>
        </template>
        <template v-else-if="id === 'judge'">
          <h2><span>有分歧？</span><span>逐条<b class="split">裁</b>。</span></h2>
          <div class="desc">
            比较多份标注，定位切割、要素与关系的差异。<br />记录裁定理由，复核后再确认。<br />
            <button id="compare" class="action" :aria-expanded="compare" aria-controls="difference"
              @click="compare = !compare">{{ compare ? '收起示例 ↑' : '查看分歧示例 ↗' }}</button>
            <div id="difference" aria-live="polite">
              <template v-if="compare">“乙仍未还款”是事实还是结论？对照上下文，核实它描述的是行为，还是裁判判断。</template>
            </div>
          </div>
        </template>
        <template v-else>
          <h2><span>先看示范<em>，</em></span><span>再试一<b class="split">笔</b>。</span></h2>
          <div class="desc">
            教师拆解案例，学生独立试标。<br />回到原文，检验自己的推理。<br />
            <router-link class="enter" to="/login">登录教学系统 ↗</router-link>
          </div>
        </template>
      </section>
    </div>

    <footer>
      <div>
        <span id="counter">0{{ index + 1 }} / 05</span>
        <div id="ticks">
          <button v-for="([id], i) in sections" :key="id" :class="{ on: i === index }"
            :aria-label="'第' + (i + 1) + '页'" @click="go(i)" />
        </div>
      </div>
      <span>上下拖动或滚动浏览</span>
      <div>
        <button id="prev" aria-label="上一页" @click="go(index - 1)">↑</button>
        <button id="next" :aria-label="index === 4 ? '返回首页' : '下一页'"
          @click="go(index === 4 ? 0 : index + 1)">{{ index === 4 ? '↥' : '↓' }}</button>
      </div>
    </footer>
    <i v-for="spot in ripples" :key="spot.id" class="ripple" aria-hidden="true"
      :style="{ left: spot.x + 'px', top: spot.y + 'px' }" @animationend="ripples = ripples.filter(item => item !== spot)" />
  </div>
</template>

<style scoped src="./landing.css"></style>
