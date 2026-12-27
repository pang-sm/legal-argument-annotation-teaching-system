# 核心业务可靠性审查与回归记录

2026-12-27 · `fix/core-reliability-and-regression` · 目标分支 `main`

- 基准为同步后的 `origin/main`，提交 `e979e1046092590602d7a042508a48cbb96183a7`。提交前复查远端 main 仍指向该版本。
- 最终实现和验收脚本为 `c1569ccf21b22c717bcb8e2c6812e7ea6bb82648`。分支随后仅提交本报告。用 `git log -1 --format=%H -- docs/core-reliability-review.md` 可查报告提交。
- 原工作区在 `feat/codex-engineering-hardening`，原有未跟踪审计目录和三份报告未动。使用独立工作树，不合并视觉分支，不改 CSS、登录页、介绍页、依赖或数据库迁移。
- 后文前端路径从 `frontend/src` 起算，后端类从 `backend/src/main/java/com/nju/lawarg` 起算，集成测试在同包的 `backend/src/test/java` 目录。

## 验收结果

| 检查 | 基准 | 提交前最终结果 |
| --- | --- | --- |
| 后端全量 | Maven test 258 通过，0 失败、错误、跳过 | Maven package 262 通过，0 失败、错误、跳过。Surefire 的 28 个 IT 类共 192 项，11 个 Test 类共 70 项 |
| 前端全量 | 38 个文件，191 通过 | 39 个文件，223 通过，限制两个 worker 控制内存 |
| 类型检查与生产包 | vue-tsc 和 Vite 均成功 | 独立 typecheck 成功，build 再次检查类型并成功打包 |
| 后端交付包 | 基准只运行到 test | Spring Boot repackage 成功，使用该 JAR 启动验收 |
| 真实 PostgreSQL | 嵌入式 16.6，含并发、回滚、迁移 | 16.6 全量回归，另建本机回环隔离库验证 V1–V21 和 HTTP |
| HTTP 与浏览器 | 未对原版另跑整套浏览器脚本 | 完整 HTTP 流程成功，Chromium 验收两轮通过。第二轮复用隔离的 HTTP 夹具，新建浏览器任务并复验列表修改 |

环境为 Windows、Temurin 21.0.11、Maven 3.9.9、Node 24.18.0、npm 11.16.0、Python 3.11、Playwright 1.62。README 推荐 Node 20/22，未在这些版本复跑。Docker 引擎不可用。项目自带嵌入式 PostgreSQL 使用真实数据库进程。README 目录示例只列到 V19，实际以 Flyway V21 为准。迁移负例会产生回滚日志，最终结果按 Surefire 断言和退出码判定。

复跑时在 backend 下执行 `mvn -B package`，在 frontend 下依次执行 `npm ci --no-audit --no-fund`、`npm test -- --maxWorkers=2`、`npm run typecheck`、`npm run build`。HTTP 与浏览器验收须使用一次性数据库、独立文件目录及演示初始化，启动后在仓库根目录执行以下命令，输出放在仓库外。脚本会写入合成任务、批准测试口径和切换指南，禁止连接真实库。

```powershell
python scripts/verify-api-flows.py --base-url http://127.0.0.1:18376 --isolated-test-approval --output "$env:TEMP/flow.json"
python scripts/verify-api-flows.py --base-url http://127.0.0.1:18376 --browser-url http://127.0.0.1:15376 --isolated-test-approval --reuse-fixture "$env:TEMP/flow.json" --output "$env:TEMP/browser.json"
```

## 问题、根因和变更

| 级别 | 源码入口 | 复现条件与根因 | 修复与证据 |
| --- | --- | --- | --- |
| P0-01 | App.vue 的 doLogout、stores/session.ts、composables/useUnsavedChanges.ts | 编辑后点退出并取消。原先先注销，finally 清用户，再发起路由确认 | 收集当前编辑页的响应式状态，注销前一次确认，注销期间锁定编辑，仅本次登录页跳转免二次确认。异常时核验同一身份，拒绝迟到响应和错误身份，离线时明确未知。Logout.spec、AuthPermissionIT、E06 |
| P0-02 | composables/useAnnotationDraft.ts、views/WorkbenchView.vue、AttemptView.vue | 选一个参数但未添加关系，已保存结构的 dirty 仍为 false | 保存已确认结构，保留构建器和方向，明确提示并阻断提交。阶段切换保留，备份单列未添加参数。试标同样保护。WorkbenchRedesign、WorkbenchView、TeachingViews、E07 |
| P1-01 | views/AdjudicationView.vue、composables/useDecisionReason.ts | 共用理由连续执行不同动作，失败改点另一目标，默认文字掩盖空输入 | 分阶段保留，尝试后绑定动作、目标和来源，成功仅消费发送时的输入对象。采纳、重标、排除、保留、来源失效均须明确输入。统一切割、撤销和图示确认遵循服务端可选说明语义。AdjudicationCorrectness、AdjudicationPresentation、E14 |
| P1-02 | 同一裁定页面、composables/useExpertReview.ts | 手调边界、退修或录入专家意见后离开。原页面未注册保护 | 按边界及来源基线、比对依据、退修、各阶段理由、复核问题及各事项的意见、确认人和依据计算。空表单、过滤、浏览及恢复原值不提示。跨阶段保留，切换退修对象前确认。旧依据变化时阻断原切割草案。E15 |
| P1-03 | composables/useAdjudicationWrite.ts、useWorkbenchSubmission.ts、utils/writeOutcome.ts、writeFeedback.ts、api/client.ts | 写入已收到成功响应，后续 GET 失败被当成写失败或仍弹普通成功。断网和再次点击可能重写 | 写入与刷新分开捕获，已保存只重读，结构变更先撤下旧成果和图示状态，超时提示待确认并保留原键和修订。复核分页忽略旧读取。教学、成果、任务、文书、管理列表也区分写与读。E08、E12、ListFailureStates、ResultLoading |
| P1-04 | useAnnotationDraft.ts、useSegmentationProposal.ts、AdjudicationView.vue | 未保存修订、缺要素、失效来源或未完成关系时，按钮与处理函数不一致 | 共用 computed 条件。正式切割须已批准口径、两份匹配输入且服务端精确判定通过。DEMO 免正式门槛。图示检查有效轮次和关系目标，最终确认再检查完整要素、专家复核及图示确认。后端仍执行完整结构校验。E03–E05、E13 |
| P1 | annotation/application/AnnotationService、infrastructure/ValidityRepository | 更换切割后重建沿用草稿 ID，旧 STALE 留在最新事件，导致新草稿无法编辑 | 新重建同事务追加 VALID。旧版仅当当前草稿匹配当前切割、最后事件为该切割引起的 SEGMENTATION_REPLACED 时兼容读取，历史不改写。SegmentationIT 的双账号重建断言 |
| P1 | adjudication/application/AdjudicationService、ComparisonRoundService、task/application/TaskService、common/CodePoints | 两个不同片段被静默归一，或用不换行空格提交理由、复核字段和示范审核说明 | 对照真实来源项，拒绝错配。统一识别 Unicode 空白及 BOM。AdjudicationIT、AdjudicationHeaderIT、DemoReviewIT 覆盖拒绝与后续正常写入 |
| P1 | annotation/application/SegmentationService.validateCoverage | 切割数组包含 null，排序或读取前未检查，返回 500 | 在写入前返回 422，保持上次范围和修订。SegmentationIT.missingSpanCannotReplaceASavedProposal |

新增回归先在原逻辑上复现问题，包括裁定最初 5 个失败、工作台仅选参数仍发 POST、后端空白输入错误成功及空切割元素 500。既有采纳和重标测试补入真实操作理由，继续验证原目标、版本和请求字段。试标网络错误断言改为明确的“结果待确认”，仍核对原修订、原请求、输入保留及重试后提示解除。

## E01–E16 证据索引

| 编号 | 验证层与关键断言 |
| --- | --- |
| E01 | ExportIT、SupportFlows 和 verify-api-flows.py 的 finish。双人独立提交、隔离对方快照、显式冻结、裁定、核图、生成结果、下载 JSON/SVG。部分步骤由 HTTP 驱动 |
| E02 | TransactionCorrectnessIT.twoAnnotationWindowsSavingTheSameRevisionProduceOneWriteAndOneConflict。真实库同一修订竞争，一次写入一次冲突 |
| E03 | ComparisonRoundIT 的 replacedMembers、switchingRound、withdrawnSubmission 用例。人员退出和来源撤回语义分开，换轮不能沿用旧决定 |
| E04 | AdjudicationIT.pendingReviewBlocksFinalConfirmation 以及 AdjudicationView.spec 的禁用断言 |
| E05 | ExportIT.exportingStaleResultIsRejectedWithoutSuccessFile、浏览器 archive。修改后阻断旧版导出，查阅替代版本 |
| E06 | Logout.spec 真实 Vue 路由及模拟 HTTP，AuthPermissionIT 真实 CSRF 与多会话，浏览器 protect_edits 取消时无注销请求且 /auth/me 仍成功 |
| E07 | WorkbenchView、WorkbenchRedesign、TeachingViews 组件测试及 Chromium 选择单参数后提交禁用，未生成关系 |
| E08 | AdjudicationCorrectness、WorkbenchRedesign、TeachingViews、ResultLoading、ListFailureStates 模拟写入成功再断读，重试只读且写入计数不增加 |
| E09 | TeachingIT、TeachingVersionIT、浏览器 teaching。保存、提交、显示反馈、答案换版和旧记录，保留漏答计分规则 |
| E10 | WorkbenchRedesign 的有向、嵌套、已删除参数；ComparisonRoundIT 的共享子树；DocumentMetadataIT、ExportIT 对实际 JSON 参数与图边终点、SVG 箭头核对 |
| E11 | DocumentMetadataIT 对三个文书类型、非零范围、相同片段不同位置、扩展汉字和 emoji 核对下载内容。浏览器 adjudicate 逐码点调整并确认 |
| E12 | client.spec 的定时器与响应体超时，工作台和裁定重复点击及丢响应，TransactionCorrectnessIT 并发重放，真实 HTTP 检查 428、412、409 及原回执 |
| E13 | DemoReviewIT、SegmentationIT、正式与示范两条 HTTP 流程。合成批准仅存在于临时库 |
| E14 | AdjudicationCorrectness 中空白重标、失败换目标、请求期间新输入、跨阶段及成功清空。后端核对目标和审计必填项 |
| E15 | AdjudicationCorrectness、AdjudicationPresentation 与 Chromium protect_edits。空表单、意见三字段、问题、切割改回、切标签、取消路由、退出、刷新和关闭 |
| E16 | MigrationUpgradeIT 从旧版本逐步升级到 V21，核对审核、教学活动、作答、笔记及无法核实的旧证据隔离，另有非法历史数据回滚用例 |

## 业务复核与兼容边界

- identity、bootstrap 和 common 通过 SessionContextFilter、IdentityService.resolveSession、AuthorizationPolicy 复核当前角色与资源归属。CurrentRoleReadIT 及浏览器注册、审批、授权和注销均通过。其他已打开页面不会实时推送角色变化，重新读取身份前菜单可能滞后。
- guide 与 task 保留指南固定版本、当前成员资格及比较轮冻结机制。浏览器启用新指南后核对旧任务仍指向原版。正式一致率由服务端按精确比例严格大于 80% 判定，候选口径及多人聚合不自动转为批准。
- annotation、argument、adjudication、export 保留码点半开区间、关系 AST 和规范键、EXCLUDE、KEEP_CURRENT、撤销历史、有效性与只读旧成果。teaching 保留既有关系种类、答案可见时机、漏答和未配置项分母规则。
- 无新增路由、强制请求头或表结构。普通草稿使用既有 segVersionId、guideVersionId 字段。非法要素错配新增 422 ELEMENT_TARGET_MISMATCH，空片段返回 422 SEGMENTATION_INCOMPLETE，原有空白错误码保留。旧的合法请求兼容。
- 客户端普通非上传写入等待 60 秒，会话核验与注销 12 秒。中止等待无法撤销服务端事务。幂等键只在当前页面且请求条件一致时复用。草稿 submitted 仅表示存在历史快照，整页重开后无法仅凭该布尔量去重。已有未提供幂等回执的接口（如切割指标登记）超时后必须先核对记录，无自动重发。
- 拆出写入、理由和专家复核三个职责。保留边界投票、图示投影展示和模板在原页面，避免引入第二份裁定草稿。共享组件对外属性和事件保持。Java 原仓混用 CRLF/LF，.gitattributes 仅把 CRLF 识别为行尾，保留三项默认空白检查，未批量换行。

## 未决项与整合验证

1. TaskService.create 对 DEMO 要求有准备人，changeMembers 的最少人数校验仅覆盖 FORMAL。是否可清空示范准备人仍需业务确认，未擅自修改。
2. 失联、乱序、刷新失败主要用组件模拟和真实数据库重放分别验证，未做跨代理断网压测。浏览器只验证 Chromium，未覆盖 Firefox、WebKit、移动端关闭策略和 Docker Compose 打包环境。确认离开会放弃未保存内容，不提供跨刷新恢复。
3. 与视觉分支优先逐段对照 App.vue、WorkbenchView.vue、AdjudicationView.vue、AttemptView.vue 的提示、按钮禁用、键盘和路由绑定。其余共享文件为 ActivitiesView、ActivityView、AdminGuidesView、AdminMetricsView、AdminUsersView、DocumentsView、HomeView、ResultView、TaskListView。整合后复跑上表和浏览器脚本，重点核对窄屏提示、注销单次确认、来源冻结、复核、最终版失效及导出入口。
4. 测试脚本按当前注册页面的“注册账号”“密码”“确认密码”更新定位，未改登录页。验收后已停止临时服务。提交清单不包含数据库、运行日志、演示文件、真实文书、私人配置、依赖和构建产物。
