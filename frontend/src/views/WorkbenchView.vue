<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRoute } from 'vue-router'
import { api, errorMessage } from '@/api/client'
import type { RuleSet, TaskView } from '@/api/types'
import GraphCanvas from '@/components/GraphCanvas.vue'
import LabelBadge from '@/components/LabelBadge.vue'
import { toastError } from '@/stores/toast'
import { useSegmentationProposal } from '@/composables/useSegmentationProposal'
import { useAnnotationDraft } from '@/composables/useAnnotationDraft'

type Stage = 'segment' | 'element' | 'relation' | 'graph'
const route = useRoute()
const taskId = String(route.params.id)
const task = ref<TaskView | null>(null)
const ruleSet = ref<RuleSet | null>(null)
const stage = ref<Stage>('segment')
const loading = ref(true)
const busy = ref(false)
const error = ref('')

const { proposal, spans, selectedSpanIndex, splitMode, proposalDirty, canEditProposal, splitCandidates,
  loadProposal, spanText, spanLength, selectSpan, mergeWithNext, mergeWithPrevious, splitAt, resetSpans, saveProposal, submitProposal
} = useSegmentationProposal(taskId, task, busy, refreshTask)
const { draft, elements, relations, roots, selectedSegmentId, highlightRelation, draftDirty, builderKind, builderMembers,
  propositionLabels, nonPropositionLabels, segments, selectedSegment, selectedLabel, currentKindDef, builderHint, memberRequirement,
  labelHelp, validityBanner, canEdit, loadDraft, setLabel, clearLabel, setPropositionText, addMember, removeMember, memberLabel,
  addRelation, removeRelation, toggleRoot, relationExpression, saveDraft, submitAnnotation, restartDraft, selectSegment
} = useAnnotationDraft(taskId, task, ruleSet, busy, refreshTask)

const stageEnabled = computed(() => ({
  element: Boolean(task.value?.unifiedConfirmed),
  relation: Boolean(task.value?.unifiedConfirmed),
  graph: Boolean(task.value?.unifiedConfirmed)
}))

async function refreshTask() {
  task.value = await api.get<TaskView>(`/tasks/${taskId}`)
  if (task.value.unifiedConfirmed && !draft.value) await loadDraft()
}
async function loadAll() {
  loading.value = true
  error.value = ''
  try {
    await refreshTask()
    ruleSet.value = await api.get<RuleSet>(`/guides/${task.value!.guideVersionId}`)
    if (task.value!.canAnnotate) await loadProposal()
  } catch (e) {
    error.value = errorMessage(e)
    toastError(error.value)
  } finally {
    loading.value = false
  }
}
onMounted(loadAll)
</script>
<template>
  <div v-if="loading" class="empty">加载中…</div>
  <div v-else-if="error" class="alert alert-error">{{ error }}</div>
  <template v-else-if="task">
    <div class="wb-toolbar">
      <div class="wb-title">
        <b>{{ task.kind === 'DEMO' ? 'DEMO' : '正式' }}</b>
        <span>{{ task.name }}</span>
        <em>
          指南 {{ task.guideVersionCode }} · 我的身份 {{ task.myRole }}
          <template v-if="proposal"> · 我的切割提案修订号 {{ proposal.revision }}</template>
          <template v-if="draft"> · 草稿修订号 {{ draft.revision }}</template>
        </em>
      </div>

      <div class="stage-tabs">
        <button class="stage-tab" :class="{ on: stage === 'segment' }" @click="stage = 'segment'">① 文本切割</button>
        <button class="stage-tab" :class="{ on: stage === 'element' }" :disabled="!stageEnabled.element" @click="stage = 'element'">② 要素类型</button>
        <button class="stage-tab" :class="{ on: stage === 'relation' }" :disabled="!stageEnabled.relation" @click="stage = 'relation'">③ 关系标注</button>
        <button class="stage-tab" :class="{ on: stage === 'graph' }" :disabled="!stageEnabled.graph" @click="stage = 'graph'">④ 图示审查</button>
      </div>

      <span class="spacer"></span>

      <template v-if="stage === 'segment'">
        <button class="btn btn-ghost sm" :disabled="!canEditProposal" @click="saveProposal">保存切割</button>
        <button class="btn btn-primary sm" :disabled="!canEditProposal" @click="submitProposal">提交切割提案</button>
      </template>
      <template v-else>
        <button class="btn btn-ghost sm" :disabled="busy || !canEdit" @click="saveDraft">保存草稿</button>
        <button class="btn btn-primary sm" :disabled="busy || !canEdit" @click="submitAnnotation">提交独立结果</button>
      </template>
    </div>

    <div v-if="proposalDirty || draftDirty" class="alert alert-info">
      <span v-if="proposalDirty">个人切割提案有未保存修改。</span>
      <span v-if="draftDirty">要素与关系草稿有未保存修改。</span>
    </div>
    <div v-if="validityBanner" class="alert alert-warn">
      {{ validityBanner }}
      <button v-if="draft?.staleSegmentation && task.canAnnotate" class="btn btn-ghost sm" :disabled="busy" @click="restartDraft">基于当前切割建立空白草稿</button>
    </div>
    <div v-if="!task.unifiedConfirmed" class="alert alert-info">
      本任务尚未确认统一切割。标注员先提交个人切割提案，由指定裁定者确认统一版本后，才能进入要素、关系与图示阶段。
    </div>
    <div v-if="draft && draft.submitted" class="alert alert-ok">
      本人在当前统一切割上已提交独立结果；仍可继续修订草稿并再次提交，历史提交不会被覆盖。
    </div>

    <div class="wb">
      <!-- 左栏：原文与片段 -->
      <section class="wb-col wb-left">
        <div class="wb-head">
          <b>左侧 · 原文与片段</b>
          <span>点击片段同步中间编辑对象与右侧图示</span>
        </div>
        <div class="wb-body">
          <template v-if="stage !== 'segment' && task.unifiedConfirmed && segments.length">
            <div class="wb-block">
              <h4>裁判理由原文 <router-link class="mini-link" to="/guide">切割规则</router-link></h4>
              <div class="text-frame">
                <span
                  v-for="segment in segments"
                  :key="segment.segmentId"
                  class="tseg"
                  :class="{ on: segment.segmentId === selectedSegmentId }"
                  @click="selectSegment(segment.segmentId)"
                >
                  <i>P{{ segment.ordinal }}</i>{{ segment.quote }}
                </span>
              </div>
            </div>
            <div class="wb-block">
              <h4>要素列表</h4>
              <div class="seg-list">
                <div
                  v-for="segment in segments"
                  :key="segment.segmentId"
                  class="seg-item"
                  :class="{ on: segment.segmentId === selectedSegmentId }"
                  @click="selectSegment(segment.segmentId)"
                >
                  <div class="si-head">
                    <b>P{{ segment.ordinal }}</b>
                    <LabelBadge :code="elements.find((e) => e.segmentId === segment.segmentId)?.labelCode" />
                    <span class="len">{{ segment.endCp - segment.startCp }} 码点</span>
                  </div>
                  <p>{{ segment.quote }}</p>
                </div>
              </div>
            </div>
          </template>
          <template v-else>
            <div class="wb-block">
              <h4>裁判理由原文（我的切割提案）</h4>
              <div class="text-frame">
                <span
                  v-for="(span, index) in spans"
                  :key="index"
                  class="tseg"
                  :class="{ on: selectedSpanIndex === index }"
                  @click="selectSpan(index)"
                >
                  <i>P{{ index + 1 }}</i>{{ spanText(span.startCp, span.endCp) }}
                </span>
              </div>
            </div>
          </template>
        </div>
      </section>

      <!-- 中栏 -->
      <section class="wb-col wb-mid">
        <div class="wb-head">
          <b>中间 · 标注操作</b>
          <span>
            <template v-if="stage === 'segment'">按指南 §2.3 以句号、分号为第一次切割单位</template>
            <template v-else-if="stage === 'element'">选择片段后给出要素类型与命题表达</template>
            <template v-else-if="stage === 'relation'">先支持，再组合/匹配，同步处理同一与反对</template>
            <template v-else>核对表达式、图示与警告后提交</template>
          </span>
        </div>
        <div class="wb-body">
          <!-- 阶段 1：切割 -->
          <template v-if="stage === 'segment'">
            <div class="rule-inline">
              <p>句号/分号为第一次切割；逗号子句中同性质且无明显支持或反对关系时可合并为一个要素。过渡语与后方第一个要素合并。</p>
            </div>
            <div class="row" style="margin: 8px 0">
              <span class="note">共 {{ spans.length }} 个片段 · 覆盖 {{ spans.length ? spans[spans.length - 1].endCp : 0 }} / {{ proposal?.reasonLengthCp }} 码点</span>
              <span class="spacer"></span>
              <button class="btn-mini" :disabled="!canEditProposal" @click="resetSpans">恢复为整段</button>
            </div>

            <div v-for="(span, index) in spans" :key="index" class="seg-item" :class="{ on: selectedSpanIndex === index }" @click="selectSpan(index)">
              <div class="si-head">
                <b>P{{ index + 1 }}</b>
                <span class="len">{{ spanLength(span.startCp, span.endCp) }} 码点</span>
              </div>
              <p>{{ spanText(span.startCp, span.endCp) }}</p>
              <div v-if="selectedSpanIndex === index && canEditProposal" class="row tight mt-sm">
                <button class="btn-mini" :disabled="index === 0" @click.stop="mergeWithPrevious(index)">与上一段合并</button>
                <button class="btn-mini" :disabled="index === spans.length - 1" @click.stop="mergeWithNext(index)">与下一段合并</button>
                <button class="btn-mini" @click.stop="splitMode = !splitMode">{{ splitMode ? '取消拆分' : '在此段拆分' }}</button>
              </div>

              <div v-if="selectedSpanIndex === index && splitMode" class="builder mt-sm">
                <p class="note">选择拆分位置（按标点候选）：</p>
                <div v-if="splitCandidates.length === 0" class="note">该片段内没有可用标点候选。</div>
                <button
                  v-for="candidate in splitCandidates"
                  :key="candidate.offset"
                  class="split-opt btn-ghost"
                  style="display: block; width: 100%; text-align: left; margin-bottom: 5px; padding: 6px 9px; border: 1px solid var(--line-2); border-radius: 5px; background: #fff; cursor: pointer; font-size: 12.5px"
                  @click.stop="splitAt(candidate.offset)"
                >
                  <b>{{ candidate.label }}</b> · {{ candidate.preview }}
                </button>
              </div>
            </div>

            <div class="row mt">
              <button class="btn btn-ghost sm" :disabled="busy || !canEditProposal" @click="saveProposal">保存草案</button>
              <button class="btn btn-primary sm" :disabled="busy || !canEditProposal || proposal?.state === 'SUBMITTED'" @click="submitProposal">
                提交切割提案
              </button>
              <span v-if="proposal?.state === 'SUBMITTED'" class="pill pill-ok">已提交，等待裁定</span>
            </div>
          </template>

          <!-- 阶段 2：要素 -->
          <template v-else-if="stage === 'element'">
            <div v-if="!selectedSegment" class="empty">请在左侧选择一个片段。</div>
            <template v-else>
              <div class="info-box" style="margin-bottom: 12px">
                <div class="row">
                  <b style="color: var(--accent)">P{{ selectedSegment.ordinal }}</b>
                  <span class="spacer"></span>
                  <button v-if="canEdit" class="btn-mini" @click="clearLabel">清除标注</button>
                </div>
                <p style="margin-top: 6px">{{ selectedSegment.quote }}</p>
              </div>

              <h4>命题（真值可判断）</h4>
              <div class="tag-pane">
                <button
                  v-for="label in propositionLabels"
                  :key="label.code"
                  class="tag-btn"
                  :class="{ on: selectedLabel?.labelCode === label.code }"
                  :disabled="!canEdit"
                  @click="setLabel(label.code)"
                >
                  <code>{{ label.code }}</code>
                  <span>{{ label.definition.slice(0, 14) }}</span>
                </button>
              </div>

              <h4>非论证成分</h4>
              <div class="tag-pane">
                <button
                  v-for="label in nonPropositionLabels"
                  :key="label.code"
                  class="tag-btn np"
                  :class="{ on: selectedLabel?.labelCode === label.code }"
                  :disabled="!canEdit"
                  @click="setLabel(label.code)"
                >
                  <code>{{ label.code }}</code>
                  <span>{{ label.definition.slice(0, 14) }}</span>
                </button>
              </div>

              <div v-if="labelHelp" class="rule-inline">
                <p><b>{{ labelHelp.code }}</b>：{{ labelHelp.definition }}</p>
                <p class="note">一般规范判断必须选择具体子类型；能归入 GM-L 至 GM-M 时不使用 GM-O。</p>
              </div>

              <label class="fld mt">
                提取的命题表达（原文非陈述句时填写，不改变证据文本）
                <textarea
                  :value="selectedLabel?.propositionText ?? ''"
                  rows="2"
                  :disabled="!canEdit"
                  placeholder="例如：双方签订的租赁合同于 2021 年 6 月 30 日到期后继续有效"
                  @input="setPropositionText(($event.target as HTMLTextAreaElement).value)"
                ></textarea>
              </label>

              <div class="row mt">
                <button class="btn btn-ghost sm" :disabled="busy || !canEdit" @click="saveDraft">保存草稿</button>
                <span class="note">已标注 {{ elements.filter((e) => e.labelCode).length }} / {{ segments.length }} 个片段</span>
              </div>
            </template>
          </template>

          <!-- 阶段 3：关系 -->
          <template v-else-if="stage === 'relation'">
            <div class="builder">
              <div class="kind-row">
                <button
                  v-for="kind in (['S', 'A', 'J', 'M', 'I'] as const)"
                  :key="kind"
                  class="kind-btn"
                  :class="{ on: builderKind === kind }"
                  @click="builderKind = kind"
                >
                  <b>{{ kind }}</b>
                  <em>{{ { S: '支持', A: '反对', J: '组合', M: '匹配', I: '同一' }[kind] }}</em>
                </button>
              </div>
              <p class="note">{{ builderHint }}</p>

              <div class="row tight mt-sm">
                <select class="btn-mini" style="min-width: 190px" @change="addMember('segment', ($event.target as HTMLSelectElement).value); ($event.target as HTMLSelectElement).value = ''">
                  <option value="">添加命题片段…</option>
                  <option v-for="segment in segments" :key="segment.segmentId" :value="segment.segmentId">
                    P{{ segment.ordinal }} · {{ elements.find((e) => e.segmentId === segment.segmentId)?.labelCode ?? '未标注' }}
                  </option>
                </select>
                <select class="btn-mini" style="min-width: 190px" @change="addMember('relation', ($event.target as HTMLSelectElement).value); ($event.target as HTMLSelectElement).value = ''">
                  <option value="">添加子关系…</option>
                  <option v-for="relation in relations" :key="relation.id" :value="relation.id">
                    {{ relationExpression(relation) }}
                  </option>
                </select>
              </div>

              <div class="member-list">
                <div v-for="(member, index) in builderMembers" :key="`${member.type}-${member.id}`" class="member-row">
                  <b>{{ index + 1 }}</b>
                  <span>{{ memberLabel(member) }}</span>
                  <span class="spacer"></span>
                  <button class="btn-mini" @click="removeMember(index)">移除</button>
                </div>
                <div v-if="builderMembers.length === 0" class="note">尚未选择参数。S/A/M 需要两个参数，J/I 至少两个。</div>
              </div>

              <div class="row">
                <button class="btn btn-primary sm" :disabled="!canEdit || builderMembers.length < memberRequirement" @click="addRelation">
                  添加 {{ builderKind }} 关系
                </button>
                <span class="note">共 {{ relations.length }} 个关系节点</span>
              </div>
            </div>

            <h4 class="mt">当前关系</h4>
            <div class="rel-list">
              <div v-if="relations.length === 0" class="empty">尚无关系。无关系也可以提交，系统不强迫编造关系。</div>
              <div
                v-for="relation in relations"
                :key="relation.id"
                class="rel-row"
                :class="{ on: highlightRelation === relation.id }"
                @click="highlightRelation = relation.id"
              >
                <div class="rr-head">
                  <span class="rel-badge">{{ relation.kind }}</span>
                  <span class="note">{{ { S: '支持', A: '反对', J: '组合', M: '匹配', I: '同一' }[relation.kind] }}</span>
                  <span class="spacer"></span>
                  <button class="btn-mini" :disabled="!canEdit" @click.stop="toggleRoot(relation.id)">
                    {{ roots.includes(relation.id) ? '从根列表移除' : '加入根列表' }}
                  </button>
                  <button class="btn-mini" :disabled="!canEdit" @click.stop="removeRelation(relation.id)">删除</button>
                </div>
                <code>{{ relationExpression(relation) }}</code>
              </div>
            </div>

            <div class="row mt">
              <button class="btn btn-ghost sm" :disabled="busy || !canEdit" @click="saveDraft">保存草稿</button>
              <span class="note">根关系 {{ roots.length }} 个（图中展示的顶层结构）</span>
            </div>
          </template>

          <!-- 阶段 4：图示审查 -->
          <template v-else>
            <div class="row">
              <h4 style="margin: 0">结构检查</h4>
              <span class="spacer"></span>
              <button class="btn btn-ghost sm" :disabled="busy || !canEdit" @click="saveDraft">保存并重新校验</button>
            </div>

            <div v-if="draft?.warnings?.length" class="mt">
              <div v-for="(warning, index) in draft.warnings" :key="index" class="alert alert-warn">
                <b>{{ warning.code }}<template v-if="warning.guideSection"> · {{ warning.guideSection }}</template></b>
                {{ warning.message }}
              </div>
            </div>
            <div v-else-if="draftDirty" class="alert alert-info">当前修改尚未保存，表达式、图示与校验结果仍对应上次保存的草稿。</div>
            <div v-else class="alert alert-ok">结构校验通过：引用、参数数量、重复与循环引用均未发现问题。</div>

            <h4 class="mt">形式化表达式</h4>
            <div class="expr-panel">
              <div v-if="!draft?.expressions?.length" class="note">尚无根关系，表达式为空。</div>
              <code v-for="(expression, index) in draft?.expressions" :key="index">{{ expression }}</code>
            </div>

            <h4 class="mt">要素完成度</h4>
            <div class="seg-list" style="max-height: 220px">
              <div v-for="segment in segments" :key="segment.segmentId" class="seg-item" :class="{ on: segment.segmentId === selectedSegmentId }" @click="selectSegment(segment.segmentId)">
                <div class="si-head">
                  <b>P{{ segment.ordinal }}</b>
                  <LabelBadge :code="elements.find((e) => e.segmentId === segment.segmentId)?.labelCode" />
                  <span class="len">{{ segment.endCp - segment.startCp }} 码点</span>
                </div>
              </div>
            </div>

            <div class="row mt">
              <button class="btn btn-primary" :disabled="busy || !canEdit" @click="submitAnnotation">提交独立结果</button>
              <span class="note">提交后生成不可覆盖的快照，仅供本任务指定裁定者读取。</span>
            </div>
          </template>
        </div>
      </section>

      <!-- 右栏：图示 -->
      <section class="wb-col wb-right">
        <div class="wb-head">
          <b>右侧 · 论证图示与关系结构</b>
          <span>命题为矩形、关系为圆形；点击图元定位原文</span>
        </div>
        <div class="wb-body">
          <GraphCanvas
            :graph="draft?.graph"
            :highlight="highlightRelation"
            :selected-segment-id="selectedSegmentId"
            @select-segment="selectSegment"
            @select-relation="(ids) => (highlightRelation = ids[0] ?? null)"
          />
          <div class="legend">
            <span><b>S</b>实心圆 ● 支持</span>
            <span><b>A</b>空心圆 ○ 反对</span>
            <span><b>J</b>带“+”圆 ⊕ 无向</span>
            <span><b>M</b>带“+”圆 ⊕ 有向</span>
            <span><b>I</b>矩形内 “/”</span>
          </div>

          <div v-if="currentKindDef" class="rule-inline mt">
            <p>已选关系 <b>{{ currentKindDef.kind }}</b>：{{ relationExpression(currentKindDef) }}</p>
            <p class="note">P 序号仅用于显示；服务端关系引用始终使用片段稳定 ID。</p>
          </div>

          <h4 class="mt">规范图示说明</h4>
          <p class="note">
            命题节点只显示序号，不显示类型；类型在左侧列表中显示。M(J(…), pg) 的组合与匹配合并为一个“+”节点；
            S(M(ps,pg), pj) 的支持边自被匹配的一般判断节点引出。图示只是结构的派生结果，不写回语义结构。
          </p>
        </div>
      </section>
    </div>

    <div class="row mt">
      <router-link class="btn btn-ghost sm" :to="`/tasks/${taskId}/result`">查看成果与导出</router-link>
      <router-link class="btn btn-ghost sm" to="/tasks">返回任务列表</router-link>
    </div>
  </template>
</template>
