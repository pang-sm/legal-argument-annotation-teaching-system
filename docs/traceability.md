# 需求、用例与测试追踪

课程交付采用设计 v2 附录与 SRS v1.2。当前 85 项 FR、两套用例编号、API-01～24 和 IT-01～17 的逐项映射见[设计符合性报告](final-design-compliance-report.md)。以下保留此前实现的追踪记录及对应基线。

## 0. 编号说明

- **S-UC**：需求规格说明引用的 35 项用例（作业 5）。
- **U-UC**：另一份 36 项用例（小组/用例文档）；与 S-UC 的对应关系沿用设计文档附录 A，不合并两套编号。
- **IT**：设计文档 v2（2026-12-08）§8.6 表 8-5 的集成验证场景，编号 IT-01～IT-17。最终对齐结果见[设计文档最终对齐与交付验收](final-requirements-acceptance.md)。

## 开发基线的覆盖盘点

盘点对象为已合并 PR #3 和 PR #4 的 `bdf95e6`。新开发沿用下列测试入口和已有断言。

| 验收项 | 已有证据 | 需补的验证点 |
| --- | --- | --- |
| IT-01 | `SegmentationIT` 口径、80% 门槛、独立提案 | 同人重复、精确比较、多人政策、指标绑定 |
| IT-02 | `RelationValidatorTest`、`DifferenceEngineTest`、`GraphProjectorTest` | 沿用 |
| IT-03 | `AnnotationIT` 并发保存、`TransactionCorrectnessIT` 事务竞争 | 核对共享／独占锁与状态码 |
| IT-04 | `AnnotationIT` 原键回放、不同载荷冲突 | 核对标准请求头 |
| IT-05 | `AdjudicationIT` 采纳、撤销、复核 | 显式冻结比较轮与全部根目标 |
| IT-06 | `AuthPermissionIT`、`CurrentRoleReadIT`、`TeachingIT` | 新读取接口按归属验证 |
| IT-07 | `TeachingIT` 空配置、未提交、逐项反馈 | 已配置可作答题漏答的分母 |
| IT-08 | `ExportIT` 空关系、失效与格式 | 冻结轮及来源绑定 |
| IT-09 | `scripts/verify-backup.ps1`、既有真实快照与文件回读 | 核对升级后旧成果链 |
| IT-10 | `scripts/verify-api-flows.py --benchmark` | 记录样本和范围，性能指标待批准 |
| IT-11 | 设计定义迁移建议 | 区间分类、字符坐标与修订差异 |
| IT-12 | `DemoReviewIT` 单人准备、审核发布，`SegmentationIT` 正式门槛 | 退回后重审与正式边界 |
| IT-13 | `TeachingIT` 跨答案版反馈、`TransactionCorrectnessIT` 并发回放 | 旧 DEMO 绑定与发布／交卷并发 |
| IT-14 | `DatabaseIntegrityIT`、`CrossTaskConstraintIT` | 跨活动与跨轮数据库约束 |
| IT-15 | `TaskCreationIT`、`DatabaseIntegrityIT` 角色互斥 | 并发授予及结束旧指派 |
| IT-16 | `RelationValidatorTest` 自引用、环、共享和方向 | 数据库参数互斥与跨快照 |
| IT-17 | `SegmentationIT` 条件写、`AnnotationIT` 幂等、角色读取测试 | 428／412、旧依据 409 与新 GET 权限 |

## 1. 早期基线的 IT-01～IT-10 映射

| 编号 | 场景 | 覆盖测试 | 结果 |
| --- | --- | --- | --- |
| IT-01 | 两人切割，口径未确认 / 0.80 / 大于 0.80 | `SegmentationIT#metricDefinitionMustBeConfirmedBeforeFormalUse`、`#consistencyExactlyEightyPercentIsRejected`、`#consistencyAboveEightyPercentAllowsUnifiedSegmentation`、`#unifiedRequiresTwoIndependentSubmittedProposals` | 通过 |
| IT-02 | A(P11,P10) 与反向、J 交换顺序、多层 M/J/S | `RelationValidatorTest#jointCanonicalKeyIsOrderInsensitiveWhileAttackIsOrdered`、`#acceptsNestedAttackOnSupportAndReportsUnusualSupportAsWarning`、`GraphProjectorTest` 全部、`DifferenceEngineTest#reversedOrderedPairIsReportedAsDirectionDifference` | 通过 |
| IT-03 | 提交校验后并发更换统一切割 | `SegmentationIT#replacingUnifiedSegmentationMarksDownstreamDraftsStaleWithoutDeleting`、`AnnotationIT#concurrentSavesOnSameRevisionAllowExactlyOneWinner` | 通过 |
| IT-04 | 数据库提交成功但响应丢失，同键重试 | `AnnotationIT#submissionIsIdempotentAndConflictingReuseIsRejected` | 通过 |
| IT-05 | 采纳真实提交、撤销、未决复核 | `AdjudicationIT#comparisonReportsRealDifferencesFromActualSubmissions`、`#revokingDecisionRemovesItFromFinalDraftWithoutDeletingHistory`、`#pendingReviewBlocksFinalConfirmation`、`#finalResultKeepsPersonalSubmissionsIntact` | 通过 |
| IT-06 | 学生/管理员越权读取 | `AuthPermissionIT#unassignedUsersCannotReadTaskDataEvenWithRole`、`TeachingIT#otherTeacherCannotReadOrModifyActivity`、`TeachingIT#nonMemberCannotAttemptActivity`、`AdjudicationIT#nonAdjudicatorCannotReadOtherSubmissions` | 通过 |
| IT-07 | 未提交学生、部分题目、教师汇总 | `TeachingIT#teacherSummaryMarksUnsubmittedStudentsWithoutFabricatedScores`、`#studentCanSubmitIndependentAttemptAndReceivesItemisedFeedback` | 通过 |
| IT-08 | 无关系 JSON/SVG、失效版本、未知格式 | `ExportIT#resultWithoutRelationsExportsEmptyRootsButNoSvg`、`#exportingStaleResultIsRejectedWithoutSuccessFile`、`#unsupportedFormatIsRejectedWithoutRecordingFakeExport` | 通过 |
| IT-09 | 从备份恢复并抽取最终成果 | 未自动化：备份/恢复脚本未纳入本版（见 known-gaps B-11）；数据结构与哈希链已由 `ExportIT` 验证可复原 | 未执行 |
| IT-10 | 规模矩阵与 P95 | 未执行：正式指标待确认（TBD-04），见 known-gaps B-11 | 未执行 |

## 2. 任务额外点名的场景

| 场景 | 覆盖测试 |
| --- | --- |
| 一致率 80% 与“大于 80%”边界 | `SegmentationIT#consistencyExactlyEightyPercentIsRejected`（0.800000 拒绝）、`#consistencyAboveEightyPercentAllowsUnifiedSegmentation`（0.833333 通过） |
| 双人独立提交 | `SegmentationIT#unifiedRequiresTwoIndependentSubmittedProposals`、`SupportFlows#prepareFlow`（两账号各自提交） |
| 多人并发保存 | `AnnotationIT#concurrentSavesOnSameRevisionAllowExactlyOneWinner`（同修订号两线程，恰好一个 200、一个 409） |
| 切割版本替换 | `SegmentationIT#replacingUnifiedSegmentationMarksDownstreamDraftsStaleWithoutDeleting` |
| If-Match 缺失与过期 | `SegmentationIT#ifMatchIsRequiredAndStaleRevisionIsRejected` |
| 裁定撤销 | `AdjudicationIT#revokingDecisionRemovesItFromFinalDraftWithoutDeletingHistory` |
| DEMO 发布审核 | `DemoReviewIT#demoCanBePreparedByOneAnnotatorButPublishesOnlyAfterReview`、`#demoCannotBePublishedWithoutFinalResult` |
| 正式与教学隔离 | `TeachingIT`（独立表与键空间）、`AuthPermissionIT`（角色 × 归属） |
| 嵌套关系与循环引用 | `RelationValidatorTest#rejectsReferenceCycleButAllowsSharedSubstructure`、`#enforcesDepthLimit`、`#rejectsSelfReference`；`TeachingIT#attemptWithInvalidRelationIsRejected` |
| 跨任务外键 | `CrossTaskConstraintIT`（快照、片段、比较三处） |
| 未提交答案泄露 | `TeachingIT#studentCanSubmitIndependentAttemptAndReceivesItemisedFeedback`（提交前读取答案 403；他人读取反馈 404） |
| JSON/SVG 一致性 | `ExportIT#resultJsonAndSvgShareTheSameStructure`（同一 snapshotId、同一节点与关系 ID） |
| 码点偏移（中文/emoji/扩展区） | `CodePointsTest`、`codepoints.spec.ts` |

## 3. 功能需求覆盖（按 SRS 系统特性）

| 系统特性 | 主要实现 | 接口 | 测试 |
| --- | --- | --- | --- |
| SF-01 账号与角色 | identity | API-01～02 | AuthPermissionIT |
| SF-02 指南管理 | guide | API-03 | GuideController + 种子；AdminGuidesView |
| SF-03 案例与任务 | task | API-04～05 | TaskCreationIT |
| SF-04 切割与统一 | annotation | API-06～07 | SegmentationIT |
| SF-05 要素标注 | annotation | API-08 | AnnotationIT |
| SF-06 关系标注 | argument + annotation | API-08 | RelationValidatorTest、AnnotationIT |
| SF-07 图示与独立提交 | argument(graph) + annotation | API-08～09 | GraphProjectorTest、SvgRendererTest、AnnotationIT |
| SF-08 比较与裁定 | adjudication + argument | API-10～13 | AdjudicationIT |
| SF-09 专家复核 | adjudication | API-12 | AdjudicationIT#pendingReviewBlocksFinalConfirmation |
| SF-10 教学活动 | teaching | API-14 | TeachingIT |
| SF-11 独立试标与反馈 | teaching | API-15～16 | TeachingIT |
| SF-12 成果与导出 | export | API-17～18 | ExportIT |

## 4. 用例映射（摘要）

| S-UC | 业务 | 本版落点 |
| --- | --- | --- |
| 01～06 | 注册、登录、退出、申请、审批、账号管理 | identity + AuthPermissionIT |
| 07～08 | 查阅/导入指南 | guide + GuideView / AdminGuidesView |
| 09～12 | 创建任务、确认范围、分配人员、查看进度 | task + DocumentsView / TaskListView |
| 13～15 | 切割提案、提交、确认统一版 | annotation + WorkbenchView / AdjudicationView「统一切割」 |
| 16～18 | 要素、关系、图示 | annotation + argument + WorkbenchView |
| 19 | 提交独立结果 | AnnotationController.submit |
| 20～25 | 比较、裁定、复核图、撤销、专家复核 | adjudication + AdjudicationView |
| 26～27 | 查看最终结果、导出 | export + ResultView |
| 28～35 | 教学活动、成员、试标、反馈、汇总 | teaching + ActivitiesView / ActivityView / AttemptView |

U-UC 与 S-UC 的对应沿用设计文档附录 A；本版未新增或合并任何用例编号。
