# 专业产品体验与交互设计优化验收报告

日期：2026-12-27（Asia/Shanghai）  
分支：`feat/workflow-and-professional-ux`

---

## 1. 基准版本

- **基准主分支**：`origin/main`
- **基准 Commit SHA**：`e979e1046092590602d7a042508a48cbb96183a7`（`Merge pull request #11 from pang-sm/refactor/auth-ui`）
- **协作边界遵守**：未修改 `backend/**`、数据库迁移、API 请求协议、认证/会话/CSRF 机制、角色授权、业务状态机、幂等键、乐观锁、评分算法、关系规范化算法、Unicode 码点换算与既有业务 composable 核心实现；未合并 Codex 分支或直接提交 `main`。

---

## 2. 修改页面及组件清单

### 新增展示组件与纯展示逻辑

| 文件 | 职责 |
| --- | --- |
| `frontend/src/utils/taskWorkflow.ts` | 基于真实 `TaskView` 与工作台实时上下文推导正式任务与示范任务的全流程阶段状态、阻断原因、角色职责与下一步引导（无虚构进度百分比） |
| `frontend/src/components/TaskWorkflowProgress.vue` | 任务全流程阶段导览条 + 当前任务摘要条（区分已完成 `✓` / 当前阶段 `●` / 待处理 `○` / 受阻 `!` / 已退回或失效 `↺` / 不适用 `—`） |
| `frontend/src/components/DecisionProgress.vue` | 差异裁定进度条、筛选器（全部 / 仅看分歧片段 / 仅看未裁定）及逐项分歧导航（上一处分歧 / 下一处分歧 / 返回当前片段） |
| `frontend/src/components/DecisionHistoryTimeline.vue` | 结构化裁定历史时间线，支持按真实有效性筛选（全部 / 当前有效 / 撤销与失效 / 历史比较轮）并收纳技术字段 |
| `frontend/src/components/ReviewStatusPanel.vue` | 最终确认核验清单面板，明确区分已满足 / 待完善 / 阻断项、提供一键跳转返回对应处理页，并汇总当前阻断原因 |
| `frontend/src/components/TeachingFeedbackSummary.vue` | 学生独立试标分项反馈概览：要素/关系分维一致率、误标与漏标（未作答）分布统计与多维筛选 |
| `frontend/src/components/TeachingSummaryHotspots.vue` | 教师活动汇总页班级作答覆盖与高频差异/漏标题目热点（基于真实 `SummaryView.rows` 与 `formerRows` 计算） |

### 既有页面局部体验优化（仅更新模板、局部 UI 状态与 scoped 样式）

- `frontend/src/views/HomeView.vue`：集成 `TaskWorkflowProgress`；优化待处理事项对正式任务待提交人数、示范待提审/待发布状态的真实提示。
- `frontend/src/views/TaskListView.vue`：集成 `TaskWorkflowProgress`；修复筛选栏阶段下拉框占满整行宽度的问题，改为紧凑横向对齐栏。
- `frontend/src/views/AdjudicationView.vue`：集成 `DecisionProgress`、`ReviewStatusPanel`、`DecisionHistoryTimeline` 与 `TaskWorkflowProgress`；收紧顶部多条提示带间距；突出分歧行与弱化各方一致行；增加关系目标待处理上下跳转与证据片段点击联动；在「图示与最终确认」页补齐点击图示命题节点后的原文证据与当前裁定标签联动画板；明确提示需要填写裁定理由的操作。
- `frontend/src/views/WorkbenchView.vue` & `frontend/src/views/workbench.css`：降低关系标注阶段三栏折行断点（`1439px → 1240px`），确保 `1366×768` 下左栏速查、中栏关系构建、右栏论证图三栏同屏并排；新增未完成关系实时方向预览与缺参提示；新增要素阶段「下一未标」快捷跳转、指南章节直达链接、片段结构警告/未标状态区分及关系卡片「定位 P#」联动滚动；在「任务详情」收纳中呈现全流程进度。
- `frontend/src/views/ResultView.vue`：顶部增加紧凑 `TaskWorkflowProgress`（解决新建任务跳转至成果页时无快照缺乏指引的问题）；将溯源中的人工裁定记录升级为结构化时间线排版。
- `frontend/src/views/AttemptView.vue` & `frontend/src/styles/teaching.css`：集成 `TeachingFeedbackSummary`；在每条差异项明确标注「误标 / 漏标（未作答）」；在每条引用原文旁增加「定位原文」按钮，一键展开只读作答快照并高亮定位至对应片段。
- `frontend/src/views/ActivityView.vue`：在「学生试标汇总」中集成 `TeachingSummaryHotspots`，帮助教师快速识别课堂重点讲评题目。

### 新增自动化测试

- `frontend/src/utils/taskWorkflow.spec.ts`（5 项测试）
- `frontend/src/components/WorkflowAndUxComponents.spec.ts`（6 项测试）

---

## 3. 修改前存在的具体体验问题（基于真实运行系统与基线截图发现）

1. **任务全流程不透明**：修改前首页与「我的任务」仅显示 4 个静态小圆点（`统一切割 / 独立提交 / 裁定 / 最终成果`），无法区分正式任务与示范任务的不同流程，不表达条件性的专家复核、审核退回或来源失效状态，也不说明操作受阻原因及本人职责。
2. **任务列表筛选栏排版失衡**：修改前 `TaskListView` 中「任务阶段」下拉框在桌面端拉伸至整行宽（约 1000px），与左侧任务类型标签组上下分离，占用多余纵向空间。
3. **裁定工作台首屏信息密度受挤压且缺少高效分歧导航**：修改前 `AdjudicationView` 顶部堆叠了复核提示、裁定理由条、比较轮条、自动差异报告条、结构化指标条共 5 层横条，导致 `1440×900` 下首屏仅能看到 `P1` 单行；缺少「仅看未裁定」「上一处/下一处分歧」「返回当前片段」的高效差异处理工具。
4. **图示与最终确认联动不足、阻断指引缺位**：修改前在裁定工作台「图示与最终确认」页点击论证图命题节点仅更新状态变量，页面未展示所选片段原文与裁定标签；核验清单未对未满足项提供直接返回对应页签的处理入口，也未集中汇总当前阻止点击最终确认的全部原因。
5. **裁定历史难以检索有效记录**：修改前裁定历史以原始表格堆叠展示，撤销记录、历史比较轮决定与当前有效决定混杂，缺乏按有效性筛选与时间线阅读节奏。
6. **`1366×768` 下关系标注工作台三栏过早折行**：修改前 `workbench.css` 在 `<= 1439px` 即折叠为两栏，导致 `1366×768` 笔记本屏幕下「论证图示」被挤至底部，标注员无法一边构建关系一边核对图示；同时构建器在仅选 1 个参数时缺少直观的方向预览与未完成提醒。
7. **教学反馈缺少错漏分布与原文定位**：修改前学生分项反馈仅平铺所有题目，未区分要素题与关系题成绩、未区分误标与漏标（未作答）、无法筛选错题或从反馈直接定位原文快照；教师汇总页需要逐位展开学生明细才能看出高频错误题目。
8. **新建任务后落入空成果页缺乏引导**：创建任务后路由跳转至 `/tasks/:id/result`，修改前页面仅显示「尚无提交或最终结果」，未说明当前处于什么阶段及后续流转路径。

---

## 4. 对应解决方案

1. **任务全流程可视化**：新增 `taskWorkflow.ts` 与 `TaskWorkflowProgress.vue`，严格按正式任务（7 阶段，含条件性专家复核）与示范任务（5 阶段，含提交审核与审核发布）建模，用符号 + 文字双重编码呈现 6 类状态，并输出真实阻断说明、当前角色职责与下一步建议，接入首页、我的任务、标注工作台、裁定工作台与成果归档页。
2. **差异裁定工作台提效**：新增 `DecisionProgress.vue` 提供进度概览、「仅看分歧片段」「仅看未裁定」筛选及「上一处分歧 / 下一处分歧 / 返回当前片段」定位（滚动居中并高亮行，绝不误触发裁定）；弱化各方一致行权重、突出分歧待裁行；新增 `ReviewStatusPanel.vue` 提供核验状态徽章、一键跳转对应页签与阻断摘要；在图示页新增所选命题原文及裁定标签联动预览框；适度收紧上下文条间距。
3. **标注工作台 1366×768 三栏适配与防错提示**：将三栏折行阈值由 `1439px` 下调至 `1240px`，在 `1366×768` 下实测左/中/右三栏（323px / 518px / 450px）并排且横向溢出为 0；增加未完成关系方向实时预览（如 `S：P1（SF） → 待选槽位 2`）、要素阶段「下一未标」跳转、标签释义区「查阅指南章节 ↗」、片段列表结构提示/未标状态区分及关系卡片「定位 P#」联动。
4. **裁定历史时间线与追溯**：新增 `DecisionHistoryTimeline.vue`，以纵向时间线展示时间、动作、目标、来源、理由与有效性状态，提供「全部 / 当前有效 / 撤销与失效 / 历史比较轮」筛选，技术编号收纳至可展开详情；成果页溯源同步采用时间线层次展示。
5. **教学反馈与教师讲评提效**：新增 `TeachingFeedbackSummary.vue` 与 `TeachingSummaryHotspots.vue`，在不修改评分算法和规则的前提下，按真实反馈数据展示要素/关系分维得分、误标与漏标计数、错题/漏标/题型筛选、单题「定位原文」一键展开高亮快照，以及教师端高频错漏题目榜单。

---

## 5. 关键设计决策及理由

- **延续「素宣研读」学术视觉语言**：所有新增组件严格复用 `tokens.css` 既有的纸面色（`--surface` / `--surface-2`）、松烟墨与黛青玉主色、低饱和语义色及 `>= 14px` 字号底线，不引入外部组件库、无装饰渐变或重阴影卡片堆叠。
- **不依赖纯颜色传达业务状态**：所有流程阶段（`✓` / `●` / `○` / `!` / `↺` / `—`）、要素裁定状态（`分歧待裁` / `分歧已裁` / `各方一致 · 待裁`）、核验清单（`已满足` / `待完善` / `阻断项`）与教学反馈（`误标` / `漏标 / 未作答`）均同时配备文字标签与视觉符号。
- **宁缺毋滥、严守真实数据边界**：不计算虚构百分比，不将待复核或未确认图示的阶段标为完成；当待专家复核存在但比较轮仍有效时，仅将「专家复核」与「最终成果与导出」标为受阻，保持「冻结轮与差异裁定」为进行中，与服务端真实状态机一致；不生成虚假的「学习趋势图」。
- **零侵入既有测试契约与协作边界**：保留 `taskStages()`、`TaskListView` 唯一主入口链接文本、`WorkbenchView` 阶段按钮纯文本、`AttemptView` `.feedback-item-head .chip` 结构与 `.alert-ok` 缺省约束，确保全部 191 项既有自动化测试零修改全部通过。

---

## 6. 已完成的交互功能

- 正式任务 / 示范任务差异化全流程阶段导览与阻断说明（含专家复核阻断、比较轮失效阻断、示范退回状态）。
- 任务列表紧凑横向筛选栏（任务性质 + 任务阶段）。
- 要素裁定：已裁/分歧/未裁实时统计、仅看分歧筛选、仅看未裁定筛选、上一处/下一处分歧跳转定位、返回当前片段、点击行锁定焦点。
- 关系裁定：待处理关系目标上一处/下一处跳转、点击证据 `P#` 胶囊联动选中片段。
- 图示与最终确认：点击论证图命题节点联动展示原文与裁定标签并提供跳转要素裁定；核验清单未满足项一键返回要素/关系/复核页签；阻断原因集中说明。
- 裁定历史时间线：按全部 / 当前有效 / 撤销与失效 / 历史比较轮筛选，技术详情按需展开。
- 标注工作台：`1366×768` 三栏同屏关系标注与论证图检视、未完成关系方向预览与缺参提醒、要素阶段「下一未标」跳转、释义区直达对应指南章节、关系卡片一键定位引用片段。
- 教学反馈：学生端要素/关系分维得分、误标与漏标统计、多维筛选与「定位原文」快照高亮；教师端高频错漏题目汇总。

---

## 7. 各视口检查结果（真实 Chromium 实测）

环境：本机真实 Embedded PostgreSQL 16.6 + 未修改 Spring Boot 后端（21 个 Flyway 迁移与演示数据）+ Vite 前端（`VITE_SHOW_DEMO_ACCOUNTS=true`），使用本机 Playwright Chromium 逐视口渲染与样式扫描。

| 视口 | 我的任务（横向溢出） | 裁定工作台（横向溢出） | 标注工作台（横向溢出） | 教学反馈（横向溢出） | 关键布局实测结论 |
| --- | ---: | ---: | ---: | ---: | --- |
| 1920 × 1080 | 0px | 0px | 0px | 0px | 三栏与宽表舒展、无遮挡无异常空白 |
| 1440 × 900 | 0px | 0px | 0px | 0px | 筛选栏对齐、流程进度清晰、反馈概览与列表首屏可读 |
| 1366 × 768 | 0px | 0px | 0px | 0px | 关系标注三栏实测同屏并排（左 `323px` / 中 `518px` / 右 `450px`，`y=289` 对齐），操作按钮可达 |
| 1280 × 800 | 0px | 0px | 0px | 0px | 关系标注三栏保持并排且无挤出可视区 |
| 1024 × 768 | 0px | 0px | 0px | 0px | 自动切换为合理两栏/折叠布局，无横向滚动 |
| 390 × 844 | 0px | 0px | 0px | 0px | 移动端工作台分区切换正常，裁定卡片堆叠清晰，无弹窗或文字截断 |

- **页面脚本异常（`pageerror`）**：全流程 **0 条**。

---

## 8. 各角色检查结果（真实演示账号实测）

| 角色 / 账号 | 检查页面与流程 | 结果 |
| --- | --- | --- |
| 系统管理员（`admin`） | `/admin/users`、`/admin/guides`、`/admin/metrics`（确认 `BOUNDARY_JACCARD_V1`） | 通过，0 溢出，0 报错 |
| 任务创建者（`creator`） | `/documents`、`/tasks/:id/result`（含任务流程摘要与示范成果导出区）、提交示范审核 | 通过，0 溢出，0 报错 |
| 标注员 A（`annotator_a`） | `/tasks`、`/tasks/:id/workbench`（切割提案提交、要素标注、关系标注未完成预览与 1366 三栏、论证图） | 通过，0 溢出，0 报错 |
| 标注员 B（`annotator_b`） | `/tasks`（独立提交后双人分歧制造与盲标隔离） | 通过，0 溢出，0 报错 |
| 裁定者（`adjudicator`） | `/`、`/tasks`、`/tasks/:id/adjudication`（统一切割、冻结比较轮、分歧跳转、未裁筛选、采纳/重标/撤销历史时间线、关系裁定、图示联动、核验清单跳转专家复核、发布示范） | 通过，0 溢出，0 报错 |
| 教师（`adjudicator`） | `/activities`、`/activities/:id`（基于已发布示范建课、发布标准答案、学生试标汇总与班级高频错漏热点） | 通过，0 溢出，0 报错 |
| 学生 A（`student_a`） | `/attempt/:id`（提交试标后查看分维得分、误标/漏标分布、仅看差异/漏标筛选、「定位原文」展开高亮快照） | 通过，0 溢出，0 报错 |
| 学生 B（`student_b`） | `/attempt/:id`（未提交对照态，确认不泄露标准答案且编辑操作区清晰） | 通过，0 溢出，0 报错 |
| 未授权普通用户（`newuser`） | `/`（角色自助申请默认展开）、`/demo`（已发布示范学习）、`/guide`（指南研读） | 通过，0 溢出，0 报错 |

---

## 9. 功能回归与构建结果

| 检查项 | 命令 | 结果 |
| --- | --- | --- |
| TypeScript 类型检查 | `npm run typecheck`（`vue-tsc --noEmit`） | 通过（0 错误） |
| 前端单元测试与组件回归 | `npm test`（`vitest run`） | **40 个测试文件、202 项全部通过**（保留全部 191 项既有测试 + 新增 11 项工作流与 UX 组件测试） |
| 前端生产构建 | `npm run build` | 通过（`vite build` 0 错误） |
| 空白与格式检查 | `git diff --check` | 通过（无尾随空格或冲突标记） |

---

## 10. 需要后端补充的数据或接口（降级记录）

当前所有新增界面均严格基于现有真实接口运行，未推测不存在的后端状态；若后续迭代希望进一步增强列表页与追溯页的信息完备度，建议后端补充以下只读字段/接口：

1. **`GET /api/v1/tasks` 列表摘要补充阶段与阻断状态字段**：
   - `segmentationProposalSubmittedCount`（已提交切割提案人数，用于在未统一切割前区分“等待标注员提交提案”与“提案已齐、待裁定者统一”）
   - `comparisonRoundState`（`NONE` / `FROZEN` / `BLOCKED`，用于在任务列表直接标识比较轮来源失效阻断）
   - `graphConfirmed`（布尔值，用于在列表摘要区分“裁定中”与“图示已复核待最终确认”）
   - `myProposalState` / `myDraftSubmitted`（当前标注员个人提交状态，便于首页与任务列表对标注员精确提示“已提交待他人”还是“草稿待提交”）
2. **裁定决定记录补充操作人显示名**：
   - `DecisionView.decidedByName`（目前仅返回 `decidedBy` UUID，界面已将其收纳至「决定记录详情」避免直接暴露 UUID）。
3. **统一任务审计事件时间线接口（可选）**：
   - 如 `GET /api/v1/tasks/{id}/timeline`（按当前用户授权范围过滤，绝不泄露盲标期间他人草稿），用于在同一时间线串联文书创建、统一切割变更、比较轮冻结、裁定决定、专家复核与最终确认事件。

---

## 11. 与 Codex 分支可能发生冲突的文件

Codex 正在并行推进后端与可靠性修复分支（`fix/core-reliability-and-regression`）。本分支未改动 `backend/**`、`frontend/src/api/**`、`frontend/src/composables/**`、`frontend/src/stores/**` 与 `frontend/src/styles/app.css`，可能产生合并冲突的共享视图文件仅限以下页面（本分支改动均高度聚焦于模板展示块、新增展示组件导入与 scoped 样式）：

- `frontend/src/views/AdjudicationView.vue`（引入 `DecisionProgress`、`ReviewStatusPanel`、`DecisionHistoryTimeline`、`TaskWorkflowProgress` 及局部纯 UI 筛选/定位状态）
- `frontend/src/views/WorkbenchView.vue` & `frontend/src/views/workbench.css`（三栏断点调整、未完成关系预览与片段定位纯 UI 状态）
- `frontend/src/views/TaskListView.vue`、`frontend/src/views/HomeView.vue`、`frontend/src/views/ResultView.vue`（引入 `TaskWorkflowProgress` 及列表筛选栏布局）
- `frontend/src/views/AttemptView.vue`、`frontend/src/views/ActivityView.vue`、`frontend/src/styles/teaching.css`（引入 `TeachingFeedbackSummary` 与 `TeachingSummaryHotspots`）

---

## 12. 尚未解决的问题与未验证范围

1. **内置 AUIT WebView 宿主超时**：本机 IDE 内置 WebView 宿主在 `/login` 页执行脚本时出现 `1m0s` 超时（与基线历史报告记录一致），因此完整 6 视口 × 8 角色真实浏览器验收改由本机已安装的 Playwright Chromium 引擎驱动同一真实前后端完成。
2. **跨浏览器与辅助技术未验证范围**：macOS Safari、Firefox、真实移动物理触屏设备及完整读屏软件（NVDA / VoiceOver）流转未在本机环境实测，标注为**未验证**。
3. **任务列表级细粒度子阶段信息**：在后端尚未补充第 10 节所列列表摘要字段前，`TaskListView` 与 `HomeView` 对「是否已有足够切割提案」「比较轮是否已冻结或来源失效」采取保守降级展示，进入工作台后自动呈现完整实时状态。
4. **既有单测控制台警告**：`DocumentScope.spec.ts` 运行时仍输出基线既有的 `Failed to resolve component: router-link` Vue 警告（测试断言全部通过，未改动该基线测试文件）。
