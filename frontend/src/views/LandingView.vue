<script setup lang="ts">
/**
 * 系统着陆页（公开）。
 *
 * 设计决策由固定种子的随机抽取确定（seed = 20261211）：
 *   色板：墨绿档案   #f2f4ee / #141a16 / #2f5d46 / #c2703d
 *   字体：全宋（标题与正文均用衬线）
 *   版式：居中窄栏
 *   装饰：手绘下划线
 *   动效：逐字
 *   主视觉：竖排标题
 * 页面视觉样式限定在本组件内，外层全宽布局和登录页入口样式由 app.css 提供。
 */
import { computed } from 'vue'
import BrandMark from '@/components/BrandMark.vue'

const TITLE = '把裁判说理拆成可检验的结构'
const titleColumns = ['把裁判说理', '拆成可检验的结构']
const titleChars = computed(() =>
  titleColumns.map((column, columnIndex) => ({
    column: [...column],
    offset: titleColumns.slice(0, columnIndex).reduce((sum, item) => sum + [...item].length, 0)
  }))
)

const steps = [
  {
    no: '01',
    name: '切割',
    text: '按句号、分号把裁判理由切成可标注片段，边界精确到 Unicode 码点，不丢一个字。'
  },
  {
    no: '02',
    name: '标注',
    text: '为每个片段指定要素类型，再用支持、攻击、合并、匹配、独立五种关系组成结构。'
  },
  {
    no: '03',
    name: '裁定',
    text: '两位标注员独立完成，差异按边界、要素、关系逐条暴露，指定裁定者采纳或重标。'
  },
  {
    no: '04',
    name: '成果',
    text: '结构、表达式与图示由服务端同一次投影生成，导出 JSON 与 SVG，进入教学与复核。'
  }
]

const rules = [
  { k: '双人独立', v: '两位标注员的切割、要素与关系互相不可见，直到各自提交完成。' },
  { k: '严格大于 80%', v: '统一切割必须由已确认口径的一致性指标通过门槛，正好 0.80 不放行。' },
  { k: '决定可追溯', v: '提交快照不可变；裁定可以撤销，但只追加记录，不删除历史。' }
]

const teaching = [
  '以已审核发布的示范为教材，按片段计划建课',
  '学生在固定切割上独立试标，提交前看不到标准答案',
  '教师按题目维度逐项反馈，未提交的学生不产生成绩'
]
</script>

<template>
  <div class="landing">
    <header class="l-top">
      <router-link class="l-brand" to="/welcome" aria-label="返回系统介绍">
        <BrandMark :size="24" />
        <span class="l-brand-name">法律论证标注与教学支持系统</span>
      </router-link>
      <nav class="l-nav" aria-label="页面导览">
        <a href="#flow">流程</a>
        <a href="#structure">结构</a>
        <a href="#rules">规则</a>
        <router-link class="l-nav-enter" to="/login">进入系统</router-link>
      </nav>
    </header>

    <div class="l-main">
      <section class="l-hero" aria-labelledby="hero-title">
        <p class="l-eyebrow">南京大学《软件工程与计算 2》课程小组项目 · 指南 v1.2</p>
        <div class="l-hero-grid">
          <h1 id="hero-title" class="l-title">
            <span class="l-sr">{{ TITLE }}</span>
            <span aria-hidden="true" class="l-title-visual">
              <span v-for="(line, columnIndex) in titleChars" :key="columnIndex" class="l-line">
                <span
                  v-for="(ch, index) in line.column"
                  :key="`${columnIndex}-${index}`"
                  class="l-char"
                  :style="{ '--i': line.offset + index }"
                  >{{ ch }}</span
                >
              </span>
            </span>
          </h1>

          <div class="l-hero-copy">
            <p class="l-lead">
              面向中文裁判文书说理部分的人工标注系统。它不做自动裁判，也不猜结构：
              它把<em class="l-mark"
                >说理拆成结构<svg
                  class="l-underline"
                  viewBox="0 0 200 14"
                  preserveAspectRatio="none"
                  aria-hidden="true"
                >
                  <path d="M3 9 C 38 3, 72 13, 108 7 S 172 4, 197 8" />
                </svg></em
              >，再用双人独立标注、人工裁定与不可变快照，让每一步结论都能被复核。
            </p>

            <div class="l-actions">
              <router-link class="l-btn l-btn-solid" to="/login">进入系统</router-link>
              <a class="l-btn l-btn-line" href="#flow">先看它怎么工作</a>
            </div>

            <p class="l-note">演示环境预置管理员、标注员、裁定者与教师等 7 个角色账号。</p>
          </div>
        </div>

        <dl class="l-stats">
          <div><dt>5</dt><dd>种论证关系：支持、攻击、合并、匹配、独立</dd></div>
          <div><dt>2</dt><dd>份独立提交才允许进入裁定</dd></div>
          <div><dt>1</dt><dd>份不可变快照对应一次最终结果</dd></div>
        </dl>
      </section>

      <section id="flow" class="l-section" aria-labelledby="flow-title">
        <div class="l-sec-head">
          <span class="l-no">01</span>
          <h2 id="flow-title">一条主流程</h2>
        </div>
        <ol class="l-flow">
          <li v-for="step in steps" :key="step.no">
            <span class="l-flow-no">{{ step.no }}</span>
            <h3>{{ step.name }}</h3>
            <p>{{ step.text }}</p>
          </li>
        </ol>
      </section>

      <section id="structure" class="l-section" aria-labelledby="structure-title">
        <div class="l-sec-head">
          <span class="l-no">02</span>
          <h2 id="structure-title">结构是可计算的对象</h2>
        </div>
        <div class="l-split">
          <figure class="l-figure">
            <svg viewBox="0 0 340 200" role="img" aria-label="示例论证图：P1 支持 P2，P3 攻击 P2">
              <defs>
                <marker id="arrow" viewBox="0 0 10 10" refX="9" refY="5" markerWidth="7" markerHeight="7" orient="auto">
                  <path d="M0 0 L10 5 L0 10 z" fill="currentColor" />
                </marker>
              </defs>
              <g class="l-graph">
                <rect x="18" y="24" width="96" height="44" rx="2" />
                <text x="66" y="51">P1 合同有效</text>

                <rect x="214" y="24" width="108" height="44" rx="2" />
                <text x="268" y="51">P2 应负违约责任</text>

                <rect x="116" y="132" width="108" height="44" rx="2" />
                <text x="170" y="159">P3 已过时效</text>

                <path class="edge-s" d="M114 46 H 208" marker-end="url(#arrow)" />
                <text class="edge-label" x="161" y="38">S 支持</text>

                <path class="edge-a" d="M170 132 V 96 Q 170 76 190 76 H 240 V 72" marker-end="url(#arrow)" />
                <text class="edge-label" x="196" y="118">A 攻击</text>
              </g>
            </svg>
            <figcaption>P1 支持 P2；P3 攻击 P2。节点是片段，边是关系。</figcaption>
          </figure>

          <div class="l-readings">
            <p class="l-readings-title">同一份结构，三种读法：</p>
            <pre class="l-code"><code>S(P1,P2)
A(P3,P2)</code></pre>
            <p class="l-note">
              页面上的图示与导出的 SVG 使用同一份坐标，不会各画各的；
              差异比较也基于这棵树，而不是比较两张截图。
            </p>
          </div>
        </div>
      </section>

      <section id="rules" class="l-section" aria-labelledby="rules-title">
        <div class="l-sec-head">
          <span class="l-no">03</span>
          <h2 id="rules-title">系统不替你下结论</h2>
        </div>
        <dl class="l-rules">
          <div v-for="rule in rules" :key="rule.k">
            <dt>{{ rule.k }}</dt>
            <dd>{{ rule.v }}</dd>
          </div>
        </dl>
      </section>

      <section id="teaching" class="l-section" aria-labelledby="teaching-title">
        <div class="l-sec-head">
          <span class="l-no">04</span>
          <h2 id="teaching-title">从示范到课堂</h2>
        </div>
        <p class="l-teach-intro">
          正式标注沉淀下来的结构，同时也是教学材料：先看已发布的示范，再在同样的切割上自己标一遍。
        </p>
        <ol class="l-teach">
          <li v-for="(item, index) in teaching" :key="item">
            <span class="l-teach-no">{{ String(index + 1).padStart(2, '0') }}</span>
            <p>{{ item }}</p>
          </li>
        </ol>
      </section>

      <section class="l-cta" aria-labelledby="cta-title">
        <h2 id="cta-title">从一份判决书开始。</h2>
        <p>导入文书、确认理由范围、分配两位标注员，剩下的流程由系统约束。</p>
        <router-link class="l-btn l-btn-invert" to="/login">进入系统</router-link>
      </section>
    </div>

    <footer class="l-foot">
      <span>法律论证标注与教学支持系统 · 课程交付版</span>
      <span class="l-foot-meta">指南 v1.2 修订版 · 本页为系统介绍，数据来自演示环境</span>
    </footer>
  </div>
</template>

<style scoped>
.landing {
  --paper: #f2f4ee;
  --paper-raise: #f7f8f3;
  --ink: #141a16;
  --ink-2: #3c453e;
  --accent: #2f5d46;
  --accent-soft: #dfe8df;
  --second: #c2703d;
  --line: #ccd3c4;
  --serif: 'Noto Serif SC', 'Source Han Serif SC', 'STZhongsong', 'Songti SC', 'STSong',
    'SimSun', Georgia, serif;
  --mono: 'Cascadia Mono', 'SF Mono', Consolas, Menlo, monospace;

  min-height: 100vh;
  background: var(--paper);
  background-image:
    radial-gradient(circle at 18% 8%, rgba(47, 93, 70, 0.06), transparent 42%),
    radial-gradient(circle at 82% 0%, rgba(194, 112, 61, 0.05), transparent 38%);
  color: var(--ink);
  font-family: var(--serif);
  overflow-x: hidden;
}

/* ── 顶栏 ───────────────────────────────────────────── */
.l-top {
  position: sticky;
  top: 0;
  z-index: 20;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 24px;
  padding: 14px clamp(20px, 5vw, 56px);
  background: rgba(242, 244, 238, 0.9);
  backdrop-filter: blur(6px);
  border-bottom: 1px solid var(--line);
}

.l-brand {
  display: inline-flex;
  align-items: center;
  gap: 10px;
  color: var(--ink);
  text-decoration: none;
  min-width: 0;
}

.l-brand-name {
  font-size: 14px;
  letter-spacing: 0.04em;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.l-nav {
  display: flex;
  align-items: center;
  gap: clamp(12px, 2vw, 28px);
  font-size: 14px;
}

.l-nav a {
  color: var(--ink-2);
  text-decoration: none;
  border-bottom: 1px solid transparent;
  padding-bottom: 2px;
  transition: color 160ms ease, border-color 160ms ease;
}

.l-nav a:hover,
.l-nav a:focus-visible {
  color: var(--ink);
  border-color: var(--ink);
}

.l-nav-enter {
  padding: 7px 16px;
  border: 1px solid var(--ink) !important;
  border-radius: 999px;
  color: var(--ink) !important;
}

.l-nav-enter:hover {
  background: var(--ink);
  color: var(--paper) !important;
}

/* ── 主体 ───────────────────────────────────────────── */
.l-main {
  width: min(760px, calc(100% - 40px));
  margin: 0 auto;
  padding: clamp(48px, 9vh, 104px) 0 0;
}

.l-sr {
  position: absolute;
  width: 1px;
  height: 1px;
  overflow: hidden;
  clip-path: inset(50%);
  white-space: nowrap;
}

/* ── 首屏 ───────────────────────────────────────────── */
.l-eyebrow {
  margin: 0 0 clamp(28px, 5vh, 52px);
  font-size: 13px;
  letter-spacing: 0.18em;
  color: var(--accent);
  display: flex;
  align-items: center;
  gap: 12px;
}

.l-eyebrow::before {
  content: '';
  width: 36px;
  height: 1px;
  background: var(--accent);
  display: inline-block;
}

.l-hero-grid {
  display: grid;
  grid-template-columns: auto minmax(0, 1fr);
  gap: clamp(24px, 5vw, 56px);
  align-items: start;
}

.l-title {
  margin: 0;
  padding: 0 clamp(14px, 2vw, 26px) 0 0;
  border-right: 1px solid var(--line);
  font-weight: 600;
  font-size: clamp(30px, 3.6vw, 46px);
}

.l-title-visual {
  display: flex;
  flex-direction: row-reverse;
  align-items: flex-start;
  gap: clamp(10px, 1.6vw, 20px);
}

.l-line {
  writing-mode: vertical-rl;
  text-orientation: upright;
  white-space: nowrap;
  line-height: 1.04;
  letter-spacing: 0.1em;
}

.l-char {
  display: inline-block;
  animation: char-in 620ms cubic-bezier(0.2, 0.7, 0.2, 1) both;
  animation-delay: calc(var(--i) * 62ms);
}

@keyframes char-in {
  from {
    opacity: 0;
    transform: translateY(-10px);
  }
  to {
    opacity: 1;
    transform: translateY(0);
  }
}

.l-hero-copy {
  padding-top: clamp(4px, 1vh, 18px);
}

.l-lead {
  margin: 0 0 30px;
  font-size: clamp(17px, 1.5vw, 19px);
  line-height: 2;
  color: var(--ink);
  max-width: 34em;
}

.l-mark {
  position: relative;
  font-style: normal;
  white-space: nowrap;
}

.l-underline {
  position: absolute;
  left: -2px;
  right: -2px;
  bottom: -0.42em;
  width: calc(100% + 4px);
  height: 10px;
  color: var(--second);
  overflow: visible;
}

.l-underline path {
  fill: none;
  stroke: currentColor;
  stroke-width: 2.4;
  stroke-linecap: round;
  stroke-dasharray: 230;
  stroke-dashoffset: 230;
  animation: draw 1s ease-out 0.9s forwards;
}

@keyframes draw {
  to {
    stroke-dashoffset: 0;
  }
}

.l-actions {
  display: flex;
  flex-wrap: wrap;
  gap: 14px;
  align-items: center;
}

.l-btn {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  padding: 12px 24px;
  font-family: var(--serif);
  font-size: 15px;
  letter-spacing: 0.06em;
  text-decoration: none;
  border-radius: 2px;
  border: 1px solid var(--ink);
  transition: transform 140ms ease, background-color 160ms ease, color 160ms ease;
}

.l-btn:hover {
  transform: translateY(-1px);
}

.l-btn:focus-visible {
  outline: 2px solid var(--accent);
  outline-offset: 3px;
}

.l-btn-solid {
  background: var(--ink);
  color: var(--paper);
}

.l-btn-solid:hover {
  background: var(--accent);
  border-color: var(--accent);
}

.l-btn-line {
  background: transparent;
  color: var(--ink);
}

.l-btn-line:hover {
  background: var(--ink);
  color: var(--paper);
}

.l-btn-invert {
  background: var(--paper);
  color: var(--accent);
  border-color: var(--paper);
}

.l-btn-invert:hover {
  background: transparent;
  color: var(--paper);
}

.l-note {
  margin: 18px 0 0;
  font-size: 13.5px;
  line-height: 1.9;
  color: #5c665d;
}

.l-stats {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 20px;
  margin: clamp(44px, 8vh, 76px) 0 0;
  padding-top: 26px;
  border-top: 1px solid var(--line);
}

.l-stats div {
  display: flex;
  gap: 12px;
  align-items: baseline;
}

.l-stats dt {
  font-size: clamp(28px, 3vw, 38px);
  line-height: 1;
  color: var(--accent);
  font-variant-numeric: tabular-nums;
}

.l-stats dd {
  margin: 0;
  font-size: 13px;
  line-height: 1.8;
  color: var(--ink-2);
}

/* ── 分区 ───────────────────────────────────────────── */
.l-section {
  margin-top: clamp(64px, 11vh, 116px);
  padding-top: clamp(32px, 5vh, 44px);
  border-top: 1px solid var(--line);
  scroll-margin-top: 80px;
}

.l-sec-head {
  display: flex;
  align-items: baseline;
  gap: 18px;
  margin-bottom: 34px;
}

.l-no {
  font-size: 12px;
  letter-spacing: 0.2em;
  color: var(--second);
  font-variant-numeric: tabular-nums;
}

.l-sec-head h2 {
  margin: 0;
  font-size: clamp(23px, 2.4vw, 29px);
  font-weight: 600;
  letter-spacing: 0.04em;
}

.l-flow {
  list-style: none;
  margin: 0;
  padding: 0;
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 22px;
}

.l-flow li {
  border-top: 2px solid var(--accent);
  padding-top: 14px;
}

.l-flow-no {
  font-size: 13px;
  letter-spacing: 0.18em;
  color: var(--accent);
  font-variant-numeric: tabular-nums;
}

.l-flow h3 {
  margin: 8px 0 10px;
  font-size: 17px;
  letter-spacing: 0.08em;
}

.l-flow p {
  margin: 0;
  font-size: 13.5px;
  line-height: 1.95;
  color: var(--ink-2);
}

/* ── 结构 ───────────────────────────────────────────── */
.l-split {
  display: grid;
  grid-template-columns: minmax(0, 1.05fr) minmax(0, 1fr);
  gap: clamp(20px, 4vw, 40px);
  align-items: start;
}

.l-figure {
  margin: 0;
  padding: 16px;
  border: 1px solid var(--line);
  background: var(--paper-raise);
}

.l-figure svg {
  display: block;
  width: 100%;
  height: auto;
  color: var(--ink);
}

.l-graph rect {
  fill: none;
  stroke: var(--line);
  stroke-width: 1.4;
}

.l-graph text {
  font-family: var(--serif);
  font-size: 12px;
  fill: var(--ink);
  text-anchor: middle;
}

.l-graph .edge-s {
  fill: none;
  stroke: var(--accent);
  stroke-width: 1.8;
}

.l-graph .edge-a {
  fill: none;
  stroke: var(--second);
  stroke-width: 1.6;
  stroke-dasharray: 6 5;
}

.l-graph .edge-label {
  font-size: 11px;
  fill: var(--ink-2);
}

.l-figure figcaption {
  margin-top: 12px;
  padding-top: 10px;
  border-top: 1px dashed var(--line);
  font-size: 12.5px;
  line-height: 1.8;
  color: var(--ink-2);
}

.l-readings-title {
  margin: 0 0 12px;
  font-size: 14px;
  letter-spacing: 0.06em;
  color: var(--ink-2);
}

.l-code {
  margin: 0 0 16px;
  padding: 16px 18px;
  background: var(--ink);
  color: #e8ede6;
  border-radius: 2px;
  font-family: var(--mono);
  font-size: 14px;
  line-height: 1.9;
  overflow-x: auto;
}

.l-code code {
  font-family: inherit;
}

/* ── 规则 ───────────────────────────────────────────── */
.l-rules {
  margin: 0;
  display: grid;
  gap: 0;
}

.l-rules div {
  display: grid;
  grid-template-columns: minmax(0, 160px) minmax(0, 1fr);
  gap: 24px;
  padding: 20px 0 20px 18px;
  border-left: 2px solid var(--accent-soft);
  border-bottom: 1px solid var(--line);
}

.l-rules div:first-child {
  border-top: 1px solid var(--line);
}

.l-rules dt {
  font-size: 16px;
  letter-spacing: 0.06em;
}

.l-rules dd {
  margin: 0;
  font-size: 14px;
  line-height: 1.95;
  color: var(--ink-2);
}

/* ── 教学 ───────────────────────────────────────────── */
.l-teach-intro {
  margin: -12px 0 26px;
  font-size: 15px;
  line-height: 2;
  color: var(--ink-2);
  max-width: 36em;
}

.l-teach {
  list-style: none;
  margin: 0;
  padding: 0;
  display: grid;
  gap: 14px;
}

.l-teach li {
  display: flex;
  gap: 18px;
  align-items: baseline;
  padding: 14px 0;
  border-bottom: 1px dashed var(--line);
}

.l-teach-no {
  font-size: 12px;
  letter-spacing: 0.18em;
  color: var(--second);
  font-variant-numeric: tabular-nums;
}

.l-teach p {
  margin: 0;
  font-size: 14.5px;
  line-height: 1.9;
}

/* ── 收尾 ───────────────────────────────────────────── */
.l-cta {
  margin: clamp(72px, 12vh, 120px) 0 0;
  padding: clamp(40px, 7vh, 64px) clamp(28px, 5vw, 52px);
  background: var(--accent);
  color: var(--paper);
}

.l-cta h2 {
  margin: 0 0 14px;
  font-size: clamp(24px, 2.8vw, 32px);
  font-weight: 600;
  letter-spacing: 0.05em;
}

.l-cta p {
  margin: 0 0 28px;
  font-size: 15px;
  line-height: 1.95;
  color: #dfe9e1;
  max-width: 34em;
}

.l-foot {
  width: min(760px, calc(100% - 40px));
  margin: 0 auto;
  padding: 40px 0 56px;
  display: flex;
  flex-wrap: wrap;
  gap: 8px 24px;
  justify-content: space-between;
  font-size: 12.5px;
  color: #6a736b;
  border-top: 1px solid var(--line);
}

.l-foot-meta {
  color: #7d857e;
}

/* ── 响应式 ─────────────────────────────────────────── */
@media (max-width: 860px) {
  .l-hero-grid {
    grid-template-columns: 1fr;
  }

  .l-title {
    padding: 0 0 18px;
    border-right: none;
    border-bottom: 1px solid var(--line);
    font-size: clamp(28px, 6.4vw, 38px);
    letter-spacing: 0.06em;
  }

  .l-title-visual {
    flex-direction: column;
    gap: 4px;
  }

  .l-line {
    writing-mode: horizontal-tb;
    text-orientation: mixed;
    white-space: normal;
  }

  .l-stats {
    grid-template-columns: 1fr;
  }

  .l-flow {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }

  .l-split {
    grid-template-columns: 1fr;
  }

  .l-rules div {
    grid-template-columns: 1fr;
    gap: 8px;
  }
}

@media (max-width: 560px) {
  .l-flow {
    grid-template-columns: 1fr;
  }

  .l-nav a:not(.l-nav-enter) {
    display: none;
  }

  .l-brand-name {
    display: none;
  }
}

@media (prefers-reduced-motion: reduce) {
  .l-char,
  .l-underline path {
    animation: none;
    opacity: 1;
    stroke-dashoffset: 0;
  }

  .l-btn {
    transition: none;
  }
}
</style>
