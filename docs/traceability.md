# 需求、用例与测试追踪

## 0. 编号说明

- **S-UC**：需求规格说明引用的 35 项用例（作业 5）。
- **U-UC**：另一份 36 项用例（小组/用例文档）；与 S-UC 的对应关系沿用设计文档附录 A，不合并两套编号。
- **IT**：设计文档 §9.3 的集成验证场景。**已交付材料中的设计文档（含修订版）定义为 IT-01～IT-10**；本次任务描述中提到的 IT-01～IT-17 未在材料中找到对应条目，因此按下表逐项覆盖 IT-01～IT-10，并把任务额外点名、但 IT 表中未单列的场景（If-Match、幂等、跨任务外键等）单列为 §2。
- 若后续拿到含 IT-11～IT-17 的版本，只需在 §1 表末追加行并对应到现有测试类。

## 1. 设计验证场景 IT-01～IT-10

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
