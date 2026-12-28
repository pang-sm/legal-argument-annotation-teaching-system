# 架构说明

## 1. 分层单体

浏览器（Vue 3 SPA）→ REST/JSON → Spring Boot 单体（Controller → Application Service → Domain → Repository/Adapter）→ PostgreSQL 与私有文件目录。

- 前端只负责交互与展示；权限、版本、结构校验、事务全部在服务端执行。
- 后端按业务包分组，包内再区分 `api / application / domain / infrastructure`。
- 数据库访问统一使用 Spring JDBC + 手写 Repository，SQL、约束与事务边界显式可见，避免 ORM 隐式行为。
- 导出与图示由服务端生成，前端不持有权威结构。

## 2. 模块边界与依赖规则

| 模块 | 对外服务 | 只读端口（由本模块实现） |
| --- | --- | --- |
| identity | `IdentityService`、`AccountAdministrationService`、`RoleAdministrationService`、`AuthorizationPolicy` | `RoleQueryPort`、`UserDirectoryPort` |
| guide | `GuideService`（固定版本 `GuideRuleSet`） | — |
| task | `DocumentService`、`TaskService`、`TaskViewService`、`TaskContextService` | `TaskAccessPort`、`TaskContextPort`、`TaskMemberPort`、`TaskPointerPort`、`TaskLockPort`、`ScopeReadPort` |
| annotation | `SegmentationService`、`AnnotationService` | `SnapshotReadPort`、`AnnotationProgressPort` |
| argument | `RelationValidator`、`ExpressionFormatter`、`DifferenceEngine`、`GraphProjector`、`SvgRenderer` | — |
| adjudication | `AdjudicationService` | `ReviewProgressPort` |
| teaching | `TeachingService`、`AnswerComparator` | — |
| export | `ExportService` | — |

规则：

- 分层目标是由 Controller 处理 HTTP，由应用服务编排业务流程，由本包 Repository 执行 SQL。
- 跨模块通过应用服务或 `common/port` 中的接口协作。裁定通过标注应用服务写入最终快照并记录有效性，业务模块共用事务回执存储。
- `argument` 是纯计算内核（无数据库依赖），被 annotation、adjudication、export 复用。
- `teaching` 不引用正式标注仓库；教学载荷使用独立 `segmentKey` 键空间。
- `export` 依赖 `SnapshotReadPort` 与 `GraphProjector`，不直接读快照表。

`TaskContextService` 只依赖自身仓库，避免端口循环；`TaskViewService` 再组合进度与复核端口。

## 3. 核心数据模型

完整 DDL 由 `backend/src/main/resources/db/migration/` 的全部 Flyway 迁移构成。

关键复合外键（由数据库提供最后一道引用保护）：

| 约束 | 作用 |
| --- | --- |
| `segment (id, seg_version_id)` + `element_annotation (segment_id, seg_version_id)` | 要素只能引用同一切割版本的片段 |
| `annotation_snapshot (id, seg_version_id, guide_version_id)` + `element_annotation` | 要素必须属于同一快照的切割与指南版本 |
| `relation_argument (snapshot_id, parent_node_id/child_node_id)` → `relation_expr` | 关系参数只能引用同一快照的节点 |
| `relation_argument (snapshot_id, segment_id)` → `element_annotation` | 关系参数必须是本快照已标注片段 |
| `annotation_task (active_seg_id, id)` → `segmentation_version (id, task_id)` | 活动切割必须属于本任务（延迟约束） |
| `annotation_task (current_final_id, id)` → `annotation_snapshot (id, task_id)` | 最终结果必须属于本任务 |
| `adjudication_decision (seg_version_id, task_id)` / `(source_snapshot_id, task_id)` | 裁定依据必须同任务 |
| `segmentation_source`、`metric_record.input_ids` | 统一版本与指标绑定真实提案（服务端校验归属） |

版本链：`case_document → document_revision → reason_scope → annotation_task → segmentation_version → segment → annotation_snapshot → element_annotation / relation_expr → adjudication_decision → final_snapshot_decision`。

`version_validity` 以追加事件记录历史失效，读取时取最新事件；失效不等于删除。

## 4. 并发与事务

- **任务行锁**。个人标注草稿与独立提交使用任务共享锁，切割替换、裁定、正式最终确认以及 DEMO 发布使用任务独占锁。切割提案反馈和修订在任务锁内检查人员与当前提案。
- **条件写**。服务返回带 ETag 的资源修订。受版本保护的更新缺少条件头返回 428，过期返回 412 和 `latestRevision`。首个切割草稿使用 `If-None-Match: *`。
- **幂等回执**：`operation_receipt (actor_id, scope_kind, scope_id, operation_id)` 唯一；保存请求哈希，同键不同载荷 409。
- **事务边界**：切割切换 = 追加统一版 + 更新任务指针 + 追加下游失效，在同一事务完成；最终确认 = 校验 + 最终快照 + 决定映射 + 任务指针，在同一事务完成。
- 指南启用和首次初始化锁定同一条常驻行，正式任务创建在该行取得共享锁。PostgreSQL 部分唯一索引限制全库最多一份 ACTIVE 指南。
- 生成导出时持有任务行锁，读取快照版本、校验有效性并登记导出，裁定或切割更新须等待本次导出事务结束。文件下载时重新检查读取者对源快照的权限。

## 5. 文本偏移

- 全系统统一使用 **Unicode 码点下标**，区间左闭右开 `[startCp, endCp)`，相对于 `document_revision.frozen_text`。
- `reason_scope` 保存全文绝对偏移；`segment` 保存理由范围内相对偏移；全文定位为 `scope.startCp + segment.startCp`。
- `common/CodePoints` 负责码点 ↔ UTF-16 换算；前端 `utils/codepoints.ts` 做同样换算，避免 emoji 与扩展区汉字错位。
- 导出声明 `offsetUnit = UNICODE_CODE_POINT`。

## 6. 关系 AST 与图示

- 载荷：`{schemaVersion, elements[], relationNodes[{id, kind, args[]}], roots[]}`；`args` 引用 `segmentId` 或 `relationId`。
- 校验：参数数量、重复参数、引用存在与归属、非命题参数、自引用、关系引用环（三色 DFS）、深度与节点数限额。
- 规范键：叶为 `P:<segmentId>`；S/A/M 保序；J/I 排序去重后生成；`canonical_hash` 存摘要，完整结构保留在载荷与导出 JSON。
- 投影：`GraphProjector` 生成视觉节点与边，`GraphLayout` 分层布局；§6.3 特例：
  - `M(J(...), pg)`：组合与匹配合并为一个“+”节点；
  - `S(M(ps,pg), pj)`：支持边自被匹配的一般判断节点引出；
  - `J(M1,M2)`：组合连线连接匹配关系节点本身。
- 页面与导出 SVG 使用同一 `GraphView` 坐标；页面额外做高亮，不改变语义。

## 7. 裁定物化模型

- 裁定决定（`adjudication_decision`）是权威记录：`ADOPT / RELABEL / REVOKE / CONFIRM_GRAPH`。
- 裁定草稿是决定的可重建投影：要素按 `targetKey=segmentId` 取最新有效决定；关系按根关系子树整体采纳，节点 ID 由 `决定ID + 源节点ID` 确定性生成。
- 任一结构决定都会使既有最终快照追加 `STALE` 有效性事件，但保留正文与来源。
- 最终确认要求：无待复核、图示已复核、全部片段已标注、结构校验通过、正式任务至少两份真实独立提交。

## 8. 安全

- 会话：随机令牌，服务端仅存 SHA-256 摘要；HttpOnly、SameSite=Strict；停用/重置/撤销角色即时生效。
- CSRF：与会话 ID 绑定的 HMAC 令牌，写请求必须携带 `X-XSRF-TOKEN`。
- 授权：账号有效 → 角色 → 业务归属 → 对象版本；受限资源统一 404 以避免探测。
- 上传：格式白名单、大小上限、文件名归一化、私有目录、不执行宏。
- SVG：服务端生成并转义，不含脚本、事件属性或外链。

## 9. Codex 第二轮增量

- AdjudicationMaterializer负责当前切割的决定回放、子树复制与重标依赖；AdjudicationService保留权限、事务、命令和视图协调，不新增形式化策略层。
- ErrorCodes集中API及规则校验码，外部code字符串保持兼容。数据库不可用健康检查返回503，参数和数据库约束错误返回结构化400/409。
- V2增加跨任务/版本/教学答案复合约束和不可变证据触发器，回填顺序保留V1裁定回放；矛盾等时有效性记录拒绝自动迁移。V3用PostgreSQL自带btree_gist提供同切割区间排他约束，并按码点核对冻结原文及quote。
- GraphProjector按访问集合处理共享子结构，I合并命题框并保留成员ID、采用最大序号代表。互动图和SVG使用同一边界求交规则；AST与导出原始关系仍保留。
- RelationValidator在递归前检查深度，单规范表达式最多100万字符、累计规范键最多800万字符；这是实现资源上限，不是指南关系规则。超过限额返回RELATION_TOO_LARGE，避免紧凑共享DAG指数展开。
- 前端useSegmentationProposal与useAnnotationDraft分别维护切割和统一后草稿生命周期；四阶段中的要素、关系、图示共享同一草稿修订号。
- Windows进程清单按PID、启动时间和可执行路径确认归属；备份与恢复为维护窗口冷备份，数据库/文件/配置均按摘要核对。

以上只是本轮已落地增量；完整设计仍有未实现项，以codex-audit.md修后表为准。

## 最终核心业务闭环

- **裁定证据。** 正式任务按任务行锁串行冻结比较轮。资格检查同时使用有效指派、启用账号和当前 ANNOTATOR 角色，候选取同任务、切割和指南下按提交序号排列的最新 VALID 个人提交。比较轮成员、决定、图示复核依据、最终版与导出沿固定引用追溯。普通人员调整保留证据。切割更换或换轮结束旧工作面，源作品撤回通过有效性事件使依赖成果失效。
- **事务。** 切割更换、比较轮冻结、裁定、最终确认和任务成员调整持任务独占锁。独立草稿保存和提交持任务共享锁，同作者写入串行。教学发布持活动排他锁，学生提交持活动共享锁，并固定当次答案版次。幂等回执和对应实体写入同一事务。
- **关系裁定。** 以完整根子树的规范键识别关系目标。根据每个冻结来源的真实根关系计算必处理集合，记录采纳、不采纳、保留基准结构、撤销和复核。保留结构时引用冻结轮登记的基准最终版与同一个根目标。换轮从空草稿开始。
- **切割和指标。** V9 固定指标提案、理由范围、活动切割依据、逐对交并集与统计值。门槛按整数交叉相乘进行精确判断。迁移建议服务比较同一冻结原文下的半开区间。文书修订、文本哈希或理由范围不同时返回 `NEEDS_ALIGNMENT`。
- **教学。** V10 固定新活动选择的已审核 DEMO、最终快照、标准切割和固定片段。发布校验只允许学生界面可答的标签和已配置平面关系。提交时缺答纳入该版可作答题目的分母，反馈与汇总继续读取保存的历史证据。
- **升级。** V8～V12 在 V1～V7 之后依序应用。V8 仅补稳定排序及新轮次结构，V9 保留旧指标，V10 保留旧活动的固定片段，V11 对新写入执行关系参数自引用约束。V12 将新复核绑定切割，旧切割及无切割依据的记录可查阅历史。旧裁定、最终版和活动只显示已实际留存的依据。


## 课程交付迁移

| 迁移 | 负责内容 |
| --- | --- |
| V13 | 匿名注册回执、账号与角色申请修订、指南源文件与规则 |
| V14 | 试标工作副本及历史、疑难事项与笔记修订 |
| V15 | 要素与关系指标结果、冻结依据与标注周期 |
| V16 | DEMO 成果、准备审核状态、发布指针及旧版证据迁移 |
| V17 | 不可变文书修订的经办人与脱敏处理范围 |
| V18 | 切割提案退修、追加草稿及原提交保留 |
| V19 | 事务提交时按固定类型核对操作回执、审计对象及归属 |
| V20 | 关闭缺少已审核 DEMO 发布依据的历史教学活动，保留原始记录 |
| V21 | 校验比较轮、图示确认与来源失效等操作回执的对象归属 |

文书修订不会改变既有任务绑定。范围确认锁定所属文书并校验当前版次，同时追加独立范围。导出从快照固定的文书修订读取脱敏记录。无记录时输出未登记状态。切割退回保留旧提案，旧提案退出后续一致率计算。收到意见的标注员用独立修订草稿重新提交。
