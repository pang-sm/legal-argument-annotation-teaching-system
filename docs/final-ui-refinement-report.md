# 生产页面局部精简与用户体验收尾报告

日期：2026-12-10（Asia/Shanghai）。  
基线：已合并 PR #2 的最新 `main`（`40919ec12d4b9ebf396f271b2039fc622473c420`）。  
工作分支：`feat/final-ui-refinement`（独立工作树实施，未改动 `main`，未触碰后端与 API 契约，未触碰协作边界内的 5 个视图文件）。

---

## 一、实施摘要与设计守则

本轮为局部精简与用户体验收尾，延续既有暖白底色、藏青主色、石墨灰字色与论证语义色体系，不进行全站重构，严格守住可读性底线：

- 常规文字与控件标签最低 **14px**，正文 **16px**，法律原文与指南 **17–18px**，工作台当前证据保持 **18px**。
- 不通过缩小字体换取信息密度；不删减真实指南释义；不硬编码不准确的标签简称。
- 不修改全局样式文件（`tokens.css` / `app.css` / `production.css` / `teaching.css`），所有视觉微调均采用页面级 `<style scoped>` 或局部样式（`workbench.css`），杜绝间接影响协作开发中的其他页面。

---

## 二、核心改动清单

### 1. 要素标注工作台（`WorkbenchView.vue`、`workbench.css`、`utils/labelGuide.ts`）

- **15 类标签按真实指南分类与规定顺序排列**：新增 `frontend/src/utils/labelGuide.ts`，修正后端按 `code` 排序受数据库区域排序规则影响导致页面呈现乱序（原为 `GM-I, GF, SM, GM-U, SM-C, SF, GM-O, GM-M, GM-L, JG, JD, SS, IS, Non-O, AS`）的问题，严格按《指南 v1.2 修订版》§4.1、§4.2、§4.2.3、§4.2.4 分组与规定顺序渲染：
  - **事实判断**：`SF`、`GF`
  - **个别规范判断**：`SM`、`SM-C`
  - **一般规范判断（须选具体子类型）**：`GM-L`、`GM-I`、`GM-U`、`GM-M`、`GM-O`
  - **非论证成分**：`IS`、`AS`、`SS`、`JG`、`JD`、`Non-O`
- **精简标签按钮与准确中文名**：标签按钮展示代码（15px 等宽）与从绑定指南真实 `definition` 自动提取的准确中文名称（14px），不再把整段长定义铺满每个按钮卡片；桌面端 1440×900 / 1920×1080 下全部 15 个标签与独立完整释义区可同屏呈现。
- **独立完整释义区、键盘操作与按需查阅**：
  - 在标签区下方提供独立 `.label-definition-panel`，完整展示当前选中标签的未截断指南释义，并将内部 `sectionKey` 解析为绑定指南的真实中文章节标题（如 `4.2 命题要素类型`）。
  - 支持方向键（`ArrowLeft` / `ArrowRight` / `ArrowUp` / `ArrowDown`）、`Home` / `End` 在 15 类标签间移动焦点并实时预览目标标签完整释义（标注“正在预览释义 · 回车或点击应用”，不误改当前已选标签）；按 `Enter`/`Space` 应用，按 `Escape` 恢复当前已选标签释义；同时支持鼠标悬停预览与折叠式「查看全部 15 类标签完整释义」对照表，兼顾键盘、桌面端与移动端触控按需查阅。
- **保持当前证据 18px、减少同一原文重复展示、收纳码点计数**：
  - 当前选中片段 `.selected-evidence` 保持 `18px / 1.9` 行高。
  - 要素标注阶段左栏直接呈现「片段列表」，不再在上方重复铺开一整块「裁判理由原文」，完整上下文原文默认收纳于折叠区「查看完整裁判理由原文（N 段）」。
  - 移除片段列表卡片和当前证据标题栏中常驻的「N 码点」计数，收纳至当前证据框内的折叠区「片段详情」（显示起止码点区间与码点数）；阶段一「文本切割」仍保留码点信息以辅助精确拆分。
  - 移除工作台顶部工具栏下方与顶栏状态胶囊重复的「草稿未保存 / 提案未保存」提示条。

### 2. 登录与注册页（`LoginView.vue`）

- **统一手机与桌面端品牌层级**：将系统标识（`法`）与系统名称「法律论证标注与教学支持系统」及简明副信息固定在登录表单卡片正上方（手机端取消原 `order: -1` 将品牌推到表单下方的布局，桌面端改为居中的纵向层次）。
- **删减冗余宣传文案**：移除重复标语「以结构化方法分析裁判说理」及辅助宣传段落「阅读裁判理由，标注论证结构，开展独立试标与教学反馈。」。
- **保障 390×844 首屏直接登录**：在 390×844 视口下，品牌区 `y=24–74`，登录卡片 `y=88–412`，提交按钮「登录系统」底部位于 `y=391`（远小于 844px），首屏无需滚动即可完成登录；保留 `VITE_SHOW_DEMO_ACCOUNTS` 配置开关与默认折叠演示账号面板，完全保留既有登录/注册认证逻辑与跳转行为。

### 3. 允许范围内的全站局部精简

- **`App.vue`**：当账号显示名与中文角色摘要完全一致时（如「系统管理员」「任务创建者」），不再在顶栏右侧重复并排展示两遍相同文字；其他账号仍同时清晰展示角色与姓名。
- **`HomeView.vue`**：移除与主导航栏重复的页头「教学活动」「查阅指南」次按钮；将「我的任务」卡片内嵌套的 `.task-row` 改为轻量分割线列表项，消除双层卡片边框。
- **`TaskListView.vue`**：移除同义重复副标题；将原本单独占一行的次级操作按钮整合进阶段状态行，减少卡片纵向留白；将卡片内「文书信息与任务成员」详情由嵌套边框盒改为顶部分割线样式。
- **`DocumentsView.vue`**：精简两行偏长副标题为一句要点说明；移除卡片 ① 标题栏重复的「单份导入」辅助文字。
- **`DemoLearnView.vue`**：移除页面底部与页头重复的「前往教学活动与独立试标」入口，移除示范选择器旁冗余的「示范任务」胶囊。
- **`GuideView.vue`**：标签字典表格复用 `groupLabelsByGuide`，按真实指南规定顺序排列 15 类标签，与工作台保持一致。
- **`AdminUsersView.vue`**：精简页头副标题；无待审批角色申请时以单行提示替代卡片内嵌套虚线空态框，并隐藏「0 条待审」冗余胶囊。
- **`AdminMetricsView.vue`**：已批准口径在操作列显示「—」，避免与批准状态列「已批准生效」文字重复。
- **`ActivitiesView.vue`**：移除页头与主导航栏重复的「DEMO 示范学习」按钮及多余副标题。

---

## 三、协作边界核对与未修改页面视觉建议

本轮严格遵守协作边界，**未修改**以下文件与目录：

- `frontend/src/views/AdjudicationView.vue`
- `frontend/src/views/AttemptView.vue`
- `frontend/src/views/ActivityView.vue`
- `frontend/src/views/AdminGuidesView.vue`
- `frontend/src/views/ResultView.vue`
- `backend/` 全部代码、数据库迁移与 API 契约
- 全局样式文件（`tokens.css` / `app.css` / `production.css` / `teaching.css`）

代码审阅中发现上述 5 个未修改页面的局部视觉优化建议，留待功能分支合并后整合：

1. **`AdjudicationView.vue`**：顶栏标题与阶段切换下方的「裁定理由输入框」和「任务与切割版本详情」占用较多首屏高度，建议合并为一个轻量紧凑条；要素裁定页的分歧卡片可将「待裁定/来源」标签与操作按钮进一步对齐以减少换行。
2. **`AttemptView.vue`**：未提交作答态下上方「原文与固定片段」框与下方「要素类型标注」卡片列表重复展示全部片段原文，后续可参考本轮工作台方案默认收纳完整原文对照；标签下拉框可复用 `groupLabelsByGuide` 保证 15 类标签按真实指南顺序呈现。
3. **`ActivityView.vue`**：固定片段计划列表每项均常驻展示码点区间，建议非必要时收纳至详情，减少教学配题页的视觉噪音。
4. **`AdminGuidesView.vue`**：页头副标题偏长且「当前生效章节」卡片与上方版本表之间留白较大，后续可进一步精简副标题并合并状态提示。
5. **`ResultView.vue`**：页头副标题包含较长说明，且「导出记录」表格内每一行均嵌套一个 `技术详情` `<details>`，建议将英文原始状态值仅在失败或需要排错时展示，减少表格行高膨胀。

---

## 四、修改前后真实测量对比与截图清单

验收环境：连接本机真实嵌入式 PostgreSQL 16.6 + 真实 Spring Boot 后端（端口 `18089`，Flyway V1–V4 迁移与种子数据就绪）及 Vite 前端服务（端口 `5179`，开启 `VITE_SHOW_DEMO_ACCOUNTS=true`），使用真实 Chromium 浏览器逐视口渲染、执行交互并采集前后截图与计算样式数据。

> 说明：遵循仓库公开安全规范，真实截图 PNG 与临时采集 JSON 均保留于本机工作区外目录，不提交至公开 Git 仓库；下方记录可核对的截图文件名、视口尺寸与实测指标，本地可点击预览链接在交付回复中提供。

### 1. 要素标注工作台纵向空间与顺序对比

| 视口 | 修改前标签区总高 | 修改后标签区总高 | 降幅 | 修改前中栏总高 | 修改后中栏总高 | 修改前整页高度 | 修改后整页高度 | 当前证据字号 | 常规最低字号 | 横向溢出 |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| 1920×1080 | 954px | 224px | -76.5% | 1487px | 799px | 1779px | 1091px | 18px | 14px（0项<14px） | 0 |
| 1440×900 | 1007px | 224px | -77.8% | 1539px | 799px | 1832px | 1091px | 18px | 14px（0项<14px） | 0 |
| 1366×768 | 1034px | 288px | -72.1% | 1565px | 862px | 1858px | 1155px | 18px | 14px（0项<14px） | 0 |
| 1024×768 | 1621px | 478px | -70.5% | 2174px | 1175px | 2515px | 1515px | 18px | 14px（0项<14px） | 0 |
| 390×844 | 1910px | 482px | -74.8% | 2629px | 1380px | 3145px | 1897px | 18px | 14px（0项<14px） | 0 |

- **标签顺序实测**：修改前为 `GM-I, GF, SM, GM-U, SM-C, SF, GM-O, GM-M, GM-L, JG, JD, SS, IS, Non-O, AS`；修改后五视口均严格为 `SF, GF, SM, SM-C, GM-L, GM-I, GM-U, GM-M, GM-O, IS, AS, SS, JG, JD, Non-O`。
- **键盘实测（1440×900 真实 Chromium）**：聚焦 `SF` 后按 `ArrowRight`，焦点移至 `GF`，独立释义区切换为 `GF` 完整释义并显示「正在预览释义 · 回车或点击应用」；按 `Escape` 后恢复显示当前已选 `SF` 完整释义与「当前已选」。

### 2. 登录页品牌层级与 390×844 首屏实测

| 视口 | 修改前品牌位置 | 修改后品牌位置 | 修改后表单位置 | 修改后提交按钮底部 | 品牌位于表单上方 | 首屏可直接登录 | 最低字号 | 横向溢出 |
| --- | --- | --- | --- | ---: | --- | --- | ---: | ---: |
| 1920×1080 | 左侧并排 `y=92–357` | 上方 `y=64–117` | `y=135–471` | `444px` | 是 | 是 | 14px | 0 |
| 1440×900 | 左侧并排 `y=92–357` | 上方 `y=64–117` | `y=135–471` | `444px` | 是 | 是 | 14px | 0 |
| 1366×768 | 左侧并排 | 上方 `y=64–117` | `y=135–471` | `444px` | 是 | 是 | 14px | 0 |
| 1024×768 | 左侧并排 | 上方 `y=64–117` | `y=135–471` | `444px` | 是 | 是 | 14px | 0 |
| 390×844 | 表单下方 `y=384–610` | 上方 `y=24–74` | `y=88–412` | `391px`（≤844px） | 是 | 是 | 14px | 0 |

### 3. 全站精简页面扫描与截图清单

首页、我的任务、文书与任务、DEMO 示范、标注指南、教学活动、用户与角色、一致性口径均在 1440×900 与 390×844 完成真实 Chromium 计算样式扫描：**0 项小于 14px 文字、0 项横向溢出、0 条页面脚本异常（`pageerror`）**。

| 组别 | 修改前截图文件名 | 修改后截图文件名 | 视口 |
| --- | --- | --- | --- |
| 登录页（桌面） | `before-login-1440.png` | `after-login-1440.png` | 1440×900 |
| 登录页（手机） | `before-login-390.png` | `after-login-390.png` | 390×844 |
| 登录页（其余三视口） | — | `after-login-1920.png` / `after-login-1366.png` / `after-login-1024.png` | 1920 / 1366 / 1024 |
| 工作台要素标注（五视口） | `before-workbench-element-{1920,1440,1366,1024,390}.png` | `after-workbench-element-{1920,1440,1366,1024,390}.png` | 1920 / 1440 / 1366 / 1024 / 390 |
| 首页 | `before-home-1440.png` / `before-home-390.png` | `after-home-1440.png` / `after-home-390.png` | 1440×900 / 390×844 |
| 我的任务 | `before-tasks-1440.png` / `before-tasks-390.png` | `after-tasks-1440.png` / `after-tasks-390.png` | 1440×900 / 390×844 |
| 文书与任务 | `before-documents-1440.png` | `after-documents-1440.png` / `after-documents-390.png` | 1440×900 / 390×844 |
| DEMO 示范 | `before-demo-1440.png` | `after-demo-1440.png` / `after-demo-390.png` | 1440×900 / 390×844 |
| 标注指南 | `before-guide-1440.png` | `after-guide-1440.png` / `after-guide-390.png` | 1440×900 / 390×844 |
| 教学活动 | `before-activities-1440.png` | `after-activities-1440.png` / `after-activities-390.png` | 1440×900 / 390×844 |
| 用户与角色 | `before-admin-users-1440.png` | `after-admin-users-1440.png` / `after-admin-users-390.png` | 1440×900 / 390×844 |
| 一致性口径 | `before-admin-metrics-1440.png` | `after-admin-metrics-1440.png` / `after-admin-metrics-390.png` | 1440×900 / 390×844 |

---

## 五、自动化测试与构建结果

| 检查项 | 命令 | 结果 |
| --- | --- | --- |
| TypeScript 类型检查 | `npm run typecheck`（`vue-tsc --noEmit`） | 通过（0 错误） |
| 前端完整单元测试与回归 | `npm test -- --maxWorkers=2 --minWorkers=1` | **33 个测试文件、148 项全部通过**（保留全部 142 项既有测试及语义断言，新增 6 项精简回归测试） |
| 前端生产构建 | `npm run build`（`vue-tsc --noEmit && vite build`） | 通过（94 模块转换完成，1.37s） |

说明：`WorkbenchRedesign.spec.ts` 中原断言 `.tag-btn` 内含完整长定义的检查已按本轮“按钮展示代码与准确中文名、独立区域展示完整释义”的新需求更新为同时断言按钮含代码与中文名且 `.label-definition-panel` 含未截断完整定义，原有“完整保留指南释义、无空图、唯一保存动作”的语义断言完整保留。

---

## 六、实际修改文件清单

- `docs/final-ui-refinement-report.md`
- `frontend/src/App.vue`
- `frontend/src/utils/labelGuide.ts`
- `frontend/src/utils/labelGuide.spec.ts`
- `frontend/src/views/ActivitiesView.vue`
- `frontend/src/views/AdminMetricsView.vue`
- `frontend/src/views/AdminUsersView.vue`
- `frontend/src/views/DemoLearnView.vue`
- `frontend/src/views/DocumentsView.vue`
- `frontend/src/views/FinalUiRefinement.spec.ts`
- `frontend/src/views/GuideView.vue`
- `frontend/src/views/HomeView.vue`
- `frontend/src/views/LoginView.vue`
- `frontend/src/views/TaskListView.vue`
- `frontend/src/views/WorkbenchRedesign.spec.ts`
- `frontend/src/views/WorkbenchView.vue`
- `frontend/src/views/workbench.css`

---

## 七、仍存在的问题与已知限制

1. **内置 WebView 宿主超时**：本机 IDE 内置 AUIT WebView 宿主在本轮未响应脚本执行请求，浏览器验收改用本机已安装的 Playwright 真实 Chromium 引擎连接同一真实前后端完成五视口渲染、交互与样式测量。
2. **既有测试警告**：`DocumentScope.spec.ts` 挂载时仍输出既有 `Failed to resolve component: router-link` 警告，断言全部通过，属基线既有现象。
3. **未修改的 5 个协作页面**：`AdjudicationView.vue`、`AttemptView.vue`、`ActivityView.vue`、`AdminGuidesView.vue`、`ResultView.vue` 为避免与功能分支冲突本轮未改动，前述视觉建议待功能分支合入后再统一收尾。
4. **未实测环境**：Safari 浏览器、真实移动硬件触控与完整读屏软件流程未在本轮覆盖；后端与数据库未做任何修改，既有业务差距以基线审计报告为准。
