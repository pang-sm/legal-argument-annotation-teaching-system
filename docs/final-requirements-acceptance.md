# 设计文档最终对齐与交付验收

> 本页的数据和测试计数对应先前冻结基线。课程交付分支的相应证据见[设计符合性报告](final-design-compliance-report.md)，下面的历史计数不计入本次验收。

远程 main 为 91091deab352da8ebd8e3b45c1f7b714ea125302，已包含 Gemini PR #6 的 4916945db0b2f51ce8370ec82d3c0526785fb031。冻结修补分支的 81cfb057085d3d124af26e857f7b4e7362bd8c93 在独立工作树摘取为 c8a5995，git range-diff 确认补丁相同。集成预检通过 218 项后端测试、158 项前端测试及生产构建。品牌、配色、字体、导航、图组件和样式表沿用 PR #6。[PR #6](https://github.com/pang-sm/legal-argument-annotation-teaching-system/pull/6)

范围依据为《完整设计文档》v2、SRS v1.2 FR-001～085、v1.2 修订版标注指南及已确认 R2。课程原件与原始证据留在本地。本文后部保留 PR #5 与冻结分支的历史验收数据。

## 冻结验收基线

验收日期 2026-12-10。PR #5 最终 HEAD 为 `a7003ce634b2a0c7450466403e9247de4c183d4b`。合并提交 `c9e82fee1970f10cfb1e0eba0f06e991e250e31c` 与其 Git tree 相同，均为 `40a14291043421c458629c6b8b30471afc841366`。独立导出 PR HEAD 执行基线验收，冻结修补位于 `codex/final-acceptance`。[PR #5](https://github.com/pang-sm/legal-argument-annotation-teaching-system/pull/5)

## 依据与判定

需求以 SRS v1.2 §3.2 的 FR-001～085 为准，设计采用《完整设计文档》v2（2026-12-08）正文、附录 A 及 §8.6，标注语义采用 v1.2 修订版指南。R2 确认了裁定轮、关系处理粒度和教学边界。核对了原件，并将实际程序、数据约束、操作入口和测试对应至每项。课程原件与运行证据留在本地。[核心业务实现](final-business-completion-report.md) · [接口约定](api-reference.md)

| 判定 | 含义 |
| --- | --- |
| 已实现 | 核验到符合本项的业务路径。证据栏区分专项验证、相邻测试与代码核对。 |
| 部分实现 | 存在对应能力，仍有明确设计差异或专项验收证据不完整。 |
| 待领域确认 | 结论依赖领域负责人确定规则或阈值。工程覆盖和剩余差异在对应行注明。 |
| 未实现 | 未定位到该条的核心能力。部分实现或待领域确认项中的缺失子能力在对应行列出。 |

## FR-001～085 最终覆盖表

表中判定采用本轮核对结果。原先 55 项已实现需求保留既有业务语义。

**合计 已实现 68 项、部分实现 15 项、待领域确认 2 项、未实现 0 项。**

| 需求 | 设计／指南依据 | 实际代码 | 用户操作入口 | 测试证据 | 最终判定 |
| --- | --- | --- | --- | --- | --- |
| FR-001 自助注册、校验重复及字段、稳定 ID 和无默认角色 | §4.1.3–4.1.4、§6.1、API-01 | `AuthController#register`、`IdentityService#register`、`AccountRepository` | `/login` → 注册普通账号 | `AuthPermissionIT#registerLoginAndMeReturnServerAuthoritativeRoles` 验证 201、空角色及重复 409，字段限制由 DTO 及服务校验 | 部分实现。业务已实现，创建注册未收设计规定的 `Idempotency-Key`。 |
| FR-002 根据凭据及状态登录并载入实际角色 | §4.1.3–4.1.4、API-01 | `IdentityService#login/resolveSession`、`AuthController#login/me`、`SessionContextFilter` | `/login` → 登录 | `AuthPermissionIT#registerLoginAndMeReturnServerAuthoritativeRoles`、`#disabledAccountCannotLoginAndPasswordResetRevokesSessions`，真实移动 Chromium 登录 | 已实现。 |
| FR-003 退出当前会话，保留历史业务 | §4.1、API-01 | `AuthController#logout`、`IdentityService#logout`、`SessionRepository` 仅撤销会话 | 顶栏「退出登录」 | 此项依靠注销代码和表边界。现有 `AuthPermissionIT#disabledAccountCannotLoginAndPasswordResetRevokesSessions` 覆盖会话失效机制，未发现专门退出后复查历史的用例 | 已实现。专项端到端证据缺失。 |
| FR-004 仅自助申请学生或标注员，拒绝重复、已有角色及特权角色 | §4.1.3–4.1.4、§6.1、API-02 | `RoleApplicationController#apply`、`RoleAdministrationService#apply`、`RoleApplicationRepository#pendingExists` | 首页「角色自助申请」 | `AuthPermissionIT#roleApplicationRequiresAdminApprovalAndTakesEffectImmediately`、`#privilegedRolesCannotBeSelfApplied`；重复与已有角色分支按代码核验 | 部分实现。业务检查存在，申请创建未接设计幂等键。 |
| FR-005 管理员批准/拒绝，同一申请不重复授予 | §4.1.3、§6.1、API-02 | `RoleApplicationController#decide`、`RoleAdministrationService#decide` 使用 PENDING 条件更新 | `/admin/users` 角色申请列表 | `AuthPermissionIT#roleApplicationRequiresAdminApprovalAndTakesEffectImmediately` 验证待批、批准生效和重复反向审批保留原判定 | 部分实现。状态转移具有业务幂等，接口未实现申请修订 `If-Match` 和操作回执键。 |
| FR-006 管理员建号、启停、授撤角色，保留历史 | §4.1.3、§6.1、API-02 | `UserAdminController`、`AccountAdministrationService#create/setStatus/changeRoles`、`RoleGrantRepository` | `/admin/users` 建号、启停、配置角色 | `AuthPermissionIT#disabledAccountCannotLoginAndPasswordResetRevokesSessions`、`CurrentRoleReadIT`；`AdminRolesRedesign.spec.ts` 覆盖取消、差集和并发新增角色不被隐式撤销 | 部分实现。业务已有，创建未接幂等键，账号更新不校验 `If-Match`，同一账号并行更新缺接口版本保护。 |
| FR-007 多角色、稳定账号归属 | §4.1.3、§4.1.5 | `IdentityService#loadCurrent`、`RoleGrantRepository#activeRoles`，任务与试标绑定用户 UUID | 登录后顶栏角色摘要，管理员多选角色 | `AuthPermissionIT#roleApplicationRequiresAdminApprovalAndTakesEffectImmediately`；`AdminRolesRedesign.spec.ts` 与全链路多角色账号夹具 | 已实现。 |
| FR-008 入口和业务授权均依据真实角色 | §4.1.3、§4.1.5 | `AuthorizationPolicy`、`SessionContextFilter`、`router.ts` 及 `stores/session.ts` | 顶栏/首页入口及直接路由 | `CurrentRoleReadIT#revocationRemovesTaskFromOldSessionListAndDetail`、`#revocationRemovesTeachingActivityFromOldSessionListAndDetail`、`BackendHardeningIT#revokedBusinessRoleImmediatelyStopsTaskOperations`、`router.spec.ts` | 已实现。 |
| FR-009 正式任务需归属和实际角色 | §4.1、§4.2、§4.4、§4.7、API-05／09～10／23～24 | `AuthorizationPolicy#requireTaskRead/requireTaskAdjudicator/requireTaskAnnotator`、`TaskViewService#listMine` | `/tasks`、工作台、裁定、归档 | `AuthPermissionIT#unassignedUsersCannotReadTaskDataEvenWithRole`、`CurrentRoleReadIT`、`CrossTaskConstraintIT` | 已实现。 |
| FR-010 教学活动受教师所有权与成员关系限制 | §4.1、§4.8、API-14～16／21 | `TeachingService#list/view/feedback/summary` 等活动、作答和反馈授权分支及教师汇总 | `/activities`、活动详情及 `/attempt/:id` | `TeachingIT#otherTeacherCannotReadOrModifyActivity`、`#nonMemberCannotAttemptActivity`、`#studentCanSubmitIndependentAttemptAndReceivesItemisedFeedback` | 已实现。 |
| FR-011 角色、归属或对象错误拒绝且不泄漏内容 | §4.1、§6.1、IT-06／17 | `AuthorizationPolicy`、`ApiException`、`GlobalExceptionHandler`、`api/client.ts#errorMessage` | 任务、教学、工作台错误页及提示 | `AuthPermissionIT#unassignedUsersCannotReadTaskDataEvenWithRole`、`SegmentationIT#comparisonRequiresBothCurrentAdjudicatorRoleAndAssignment` 断言无原文及提案键；`CurrentRoleReadIT`；新增 GuideReadinessIT 草稿权限回归 | 已实现。指南草稿权限缺口已修补，见 FR-015。 |
| FR-012 按章节和版本呈现范围、颗粒度、要素、关系、图示及示范 | §4.1、API-03、指南 §2～7 | `GuideController#active/byId`、`seed/guide-v1.2.json`、`GuideView.vue` | `/guide` 章节导航、`/demo` 发布示范 | `GuideVersionRedesign.spec.ts` 验证历史正文和章节定位；`SyntheticSeedIT#initializesBothFictionalDocumentsAndTasks` 验证合成示例；真实浏览器核对指南跳转 | 已实现。公开仓库版本为可公开规则整理及合成示范材料。 |
| FR-013 基类、非命题及 GM／SM 子类型释义 | §4.1、§4.4、API-03、指南 §4.1～4.2.4 | `GuideRuleSet`、`GuideView.vue`、`WorkbenchView.vue`、`utils/labelGuide.ts` | 指南标签字典、工作台要素类型及完整释义 | `labelGuide.spec.ts`、`FinalUiRefinement.spec.ts` 的两项 15 类排序/释义，`WorkbenchView.spec.ts` 的 SM-C；前轮真实五视口 | 已实现。 |
| FR-014 五类关系定义、方向、集合与嵌套 | §4.1、§4.5、API-03、指南 §5～6 | `seed/guide-v1.2.json`、`RelationKind`、`RelationValidator`、`GraphProjector` | 指南「五种关系／嵌套表达」、工作台关系步骤 | `RelationValidatorTest#jointCanonicalKeyIsOrderInsensitiveWhileAttackIsOrdered`、`#acceptsNestedAttackOnSupportAndReportsUnusualSupportAsWarning`、`GraphProjectorTest#revisedGuideNestedExamplesPreserveGraphAndSvg` | 已实现。 |
| FR-015 管理员登记启用，任务和导出绑定版本 | §4.1、§4.2、§4.9、API-03／05／17／23 | `GuideController`、`GuideService#requireActiveRuleSet/activate`、`TaskService#create`、`ExportService#result` | `/admin/guides`、`/documents`、成果导出 | `GuideReadinessIT#concurrentActivationsCommitAndLeaveOneActiveVersion`、`#newFormalTaskRejectsDraftAndRetiredGuideButHistoryKeepsItsOriginalVersion`；`ExportIT` 与真实导出；新增 GuideReadinessIT 草稿列表、直读及发布后查阅回归 | 部分实现。普通用户无法列出草稿，直读返回 404；历史发布版仍可查。指南启用仍缺 If-Match 和幂等键。 |
| FR-016 无效指南拒绝启用并保留当前版 | §4.1.3–4.1.4、API-03 | `GuideController.RegisterGuideRequest`、`GuideService#register/activate`、V5 单 ACTIVE 约束 | `/admin/guides` 结构化注册／登记并启用 | `GuideReadinessIT#incompleteDraftCannotReplacePreviousActiveVersion`、`#malformedDictionaryIsRejectedBeforePersistence`、`MigrationUpgradeIT#conflictingLegacyActiveGuidesRequireReviewAndKeepBothVersions` | 部分实现。结构化 JSON 无效时拒绝并保留前版，API-03/§4.1.3 所述指南源文件导入与可读性校验缺少入口。 |
| FR-017 公开答案仅用于示范，正式工作区不预填 | §4.1、§4.2、§4.4、§4.8、API-03／14～15／20～21 | `TaskService#create` 拒绝 answerPublic 正式任务，`AnnotationService#getOwnDraft/saveDraft` 分离，`DemoSampleController` | `/demo`、正式 `/tasks/:id/workbench` | `TaskCreationIT#publicAnswerCaseCannotBecomeFormalBlindTask`、`DemoReviewIT#demoCanBePreparedByOneAnnotatorButPublishesOnlyAfterReview`、`TeachingIT#studentCanSubmitIndependentAttemptAndReceivesItemisedFeedback` | 已实现。 |
| FR-018 历史任务保持原指南版本且无迁移改写 | §4.1、§4.2、§5.9、API-03／05／23 | `TaskService#create`、`GuideService#ruleSet`、任务 guide_version_id 与记录关联 | 任务依据信息、`/guide?version=`、管理员启用新指南 | `GuideReadinessIT#newFormalTaskRejectsDraftAndRetiredGuideButHistoryKeepsItsOriginalVersion`、`GuideVersionRedesign.spec.ts`，真实指南启用后回读历史任务 | 已实现。 |
| FR-019 创建任务，选案例、指南和性质，生成唯一 ID | §4.2、§6.1、API-04～05 | `TaskController#create`、`TaskService#create`、`TaskRepository#insert` | `/documents` 的「新建标注任务」 | `TaskCreationIT#createdTaskExposesMembersAndStageState`，真实正式和 DEMO 任务创建 | 部分实现。业务已实现，创建未执行 §6.1 的幂等键回执，也未返回创建时的 ETag。 |
| FR-020 三类文书理由范围候选并由创建者确认 | §4.2.1／4.2.3／4.2.4、API-04、指南 §2 | ReasonRangeDetector、DocumentService | `/documents` 预览、调整码点端点、确认 | TaskCreationIT 精确断言普通文书区间、补充字符及前置结束词。 | 已实现。普通文书由说理标记之后取到判决句前，指导性和参考案例按标题识别，回退警告随预览返回。 |
| FR-021 空正文、未实际解析或未确认理由不能正式标注 | §4.2.3–4.2.4、API-04～05 | `DocumentService#importDocument/confirmScope`、三类解析器、`TaskService#create` | `/documents` 上传与预览，确认前禁用创建 | `TaskCreationIT#importingDocxBytesExtractsText`、`#unsupportedFileTypeIsRejected`、`BackendHardeningIT#scopeRouteMustMatchRevisionDocument`、`DocumentScope.spec.ts` | 部分实现。空白正文改为 422，解析与人工确认门槛有效，创建回执仍有 API-04 差异。 |
| FR-022 保存文书来源与任务性质，公开答案禁作正式盲标 | §4.2、API-05／07／20 | DocumentController、DocumentService、CaseDocument.sourceUri、TaskService | `/documents` 文件／粘贴、公开答案开关、性质选择 | TaskCreationIT 核验来源读回及公开答案禁作正式任务。 | 已实现。上传件与原始来源 URI 均可追溯，任务登记正式或示范性质。 |
| FR-023 稳定账号多标注员与唯一裁定者，校验角色 | §4.2.3–4.2.4、API-05、IT-15 | `TaskService#create/changeMembers`、`TaskRepository`、`DirectoryController` | `/documents` 人员选择、`/tasks` 成员更新 | `TaskCreationIT#adjudicatorCannotAlsoBeComparedAnnotatorInFormalTask`、`#concurrentConflictingAssignmentsCompareAndSwapAndPreserveEndedRoles`；`ComparisonRoundIT#thirdAuthorParticipatesInAllPairsAndCanBeAdopted` | 已实现。条件写兼容边界见 FR-027。 |
| FR-024 正式至少两位，DEMO 单人且不计正式统计 | §4.2、§4.3.3、API-05／07／20、IT-12、指南 §8.2.3、R2 §2 | `TaskService#create`、`SegmentationService#recordMetric/confirmUnified` | 创建任务切换正式／示范，裁定台一致率区仅 FORMAL | `TaskCreationIT#formalTaskRequiresTwoDistinctAnnotators`、`DemoReviewIT#demoCanBePreparedByOneAnnotatorButPublishesOnlyAfterReview`、`SegmentationIT#unifiedRequiresTwoIndependentSubmittedProposals` | 已实现。正式统计口径的书面批准属于 FR-073，不影响这里的配置人数门槛。 |
| FR-025 有权任务列表及阶段进度 | §4.2、§6.1、API-05／23 | `TaskViewService#listMine/build`、`TaskRepository#tasksVisibleTo`、`AuthorizationPolicy` | `/tasks`、首页「我的任务」 | `CurrentRoleReadIT#revocationRemovesTaskFromOldSessionListAndDetail`、`TaskCreationIT#createdTaskExposesMembersAndStageState`、`task.spec.ts` 阶段状态用例 | 部分实现。归属筛选与进度已有，GET /tasks 无 API-23 服务端分页和 kind/阶段参数；前端列表展示不能替代服务端筛选契约。 |
| FR-026 区分统一切割、各作者提交、裁定和结果有效性 | §4.2、§4.4、§4.7、API-05／09、R2 §1 | TaskViewService、AnnotationService、SnapshotRepository#existsPersonal | `/tasks`、裁定台和成果归档 | ComparisonRoundIT#withdrawnSubmissionDoesNotCountAsCurrentProgress 核验列表人数和本人草稿。 | 已实现。当前切割上的提交只在有效时计数，其他未撤回提交照常计入。 |
| FR-027 缺关键字段时指出问题并保持原任务 | §4.2.3～4.2.4、§6.1、API-05、IT-15／17 | `TaskController`、`TaskService#create/changeMembers` 校验、任务行锁及事务 | `/documents` 任务必填项、`/tasks` 成员编辑 | TaskCreationIT 条件写与并发角色互斥，ComparisonRoundIT 成员替换及历史。 | 已实现。成员更新须同时发送版本头和操作键。 |
| FR-028 连续理由原文及无重叠、可追溯的个人切割 | §4.3、§4.2、API-06、指南 §2.3／3 | `SegmentationService#getOwnProposal/saveProposal/validateCoverage`、`SegmentationRepository`、V3 片段范围保护、`WorkbenchView.vue` | `/tasks/:id/workbench`「文本切割」 | `SegmentationRulesTest` 覆盖连续/空洞/重叠/倒置，`DatabaseRangeIT#directSqlCannotInsertOverlapsButAdjacentRangesAndOtherVersionsAreAllowed`，`WorkbenchView.spec.ts` 中文/扩展字符切割；新增 SegmentationIT 个人逆序 Unicode 保存回读 | 已实现。本轮修复逆序输入。片段序号和摘要均按原文码点顺序。 |
| FR-029 按指南拆合修订并仅存本人任务草稿 | §4.3、API-06、指南 §2.3／3 | `useSegmentationProposal.ts`、`WorkbenchView.vue`、`SegmentationService#saveProposal`、`SegmentationRepository#findProposal` | 工作台切割的拆分、合并、保存 | `WorkbenchView.spec.ts` 个人提案及码点候选、`WorkbenchRedesign.spec.ts` 保存故障和修订留存，`SegmentationIT#ifMatchIsRequiredAndStaleRevisionIsRejected`；新增逆序提案回归 | 部分实现。首建由前端使用 If-None-Match，后端兼容 If-Match 0，旧提交协议也仍兼容正文修订号。 |
| FR-030 提交前校验完整、连续、非重叠，失败不推进 | §4.3.3、API-06、指南 §3 | `SegmentationService#submitProposal/validateCoverage`、`SegmentationRepository#markSubmitted`、`ReceiptRepository` | 工作台「提交切割提案」 | `SegmentationRulesTest#rejectsGap/rejectsOverlap/rejectsIncompleteCoverage`、`SegmentationIT#coverageGapIsRejectedBeforeSaving`、`#comparisonReadsFrozenRangeAndOnlySubmittedProposalVersions` | 已实现。其检查针对区间覆盖，序号顺序的独立缺陷见 FR-028。 |
| FR-031 分开保存个人提案和统一版，指定裁定者确认或替换 | §4.3.3–4.3.4、§6.1、API-06～07、IT-01／11、指南 §3、R2 §2 | `SegmentationService#submitProposal/confirmUnified/segmentationComparison`、`SegmentationRepository#insertSource`、`SegmentationController`、V9 | 标注员个人提案，裁定工作台「统一切割」 | SegmentationIT#unifiedConfirmationChecksTaskEtagAndReturnsTheCommittedRevision 断言 428、412、同键同版本回放和同键异版本 409。 | 已实现。期望修订计入回执摘要。有修订号的旧回执用成功响应中的新修订核对原条件。最早无修订元数据的回执继续按原请求摘要回放。正式口径另见 FR-073。 |
| FR-032 统一前阶段阻断并说明先行步骤 | §4.3、§4.4、API-06～09／20、指南 §3 | `AnnotationService#getOwnDraft/saveDraft/submit` 的 NO_UNIFIED_SEGMENTATION；`WorkbenchView.vue#stageEnabled` | 工作台禁用要素、关系、图示，显示待裁定说明 | `AnnotationIT#draftBeforeUnifiedSegmentationIsRejected`、`task.spec.ts` 的「未统一切割时后续阶段均为等待」；前端门控代码复核 | 已实现。 |
| FR-033 互斥要素、合法子类型 | 设计 §4.4、API-08/09；指南 §4.1/4.2 | AnnotationService.saveDraft 校验绑定指南和重复片段，GuideService/GuideRuleSet 校验字典，element_annotation 按快照和片段唯一，labelGuide.ts 排列 15 个叶标签 | 工作台「② 要素类型」，指南「标签字典」 | GuideReadinessIT#malformedDictionaryIsRejectedBeforePersistence；WorkbenchView.spec.ts「指南中的 SM-C 可以用于正式要素标注」；labelGuide.spec.ts | 已实现 |
| FR-034 当前标注员与任务独立保存 | 设计 §4.4、§5.5、API-08/09、IT-03/06；指南 §8.2.3 | AnnotationService.getOwnDraft/saveDraft/lockAnnotation，DraftRepository 按 task+owner 投影并锁账号，AuthorizationPolicy.requireTaskAnnotator | 工作台「保存草稿」，GET/PUT /tasks/{id}/drafts/me | AnnotationIT#conditionalSubmissionUsesHeaderRevisionAndIdempotencyWithoutLeakingOtherDrafts、#concurrentSavesOnSameRevisionAllowExactlyOneWinner；ComparisonRoundIT#distinctAuthorsSaveWhileTaskHasSharedLockButSegmentationNeedsExclusiveLock | 已实现 |
| FR-035 S/A/J/M/I，方向和集合去重 | 设计 §4.5 表 4-10、API-08、IT-02/16；指南 §5 | RelationKind、RelationValidator 规范键，S/A/M 保序，J/I 按集合处理；ExpressionFormatter 使用同一规范结构 | 工作台「③ 关系标注」五类构建按钮 | RelationValidatorTest#jointCanonicalKeyIsOrderInsensitiveWhileAttackIsOrdered、#rejectsDuplicateMembersInJoint、#rejectsTwoEquivalentEffectiveRelations；GraphProjectorTest#identityDisplaysMembersInOneRectangleAndUsesLargestOrdinalAsRepresentative | 已实现 |
| FR-036 关系引用合法有效 | 设计 §4.5.3、§5.5/5.7、IT-14/16；指南 §5 | AnnotationService.saveDraft/submit 校验当前切割，RelationValidator 校验未知、非命题和重复；关系参数复合引用及 V11 自引用约束 | 关系参数选择、保存校验和提交反馈 | RelationValidatorTest#rejectsUnknownReferenceAndNonUuidNode、#rejectsNonPropositionInRelation；DatabaseIntegrityIT#relationArgumentsRejectBothEmptyBothPresentSelfAndCrossSnapshot；AnnotationIT#invalidNestedRelationIsRejectedAndNothingIsSaved | 已实现 |
| FR-037 嵌套及非合法结构提示 | 设计 §4.5.2～4.5.4、IT-02/16；指南 §5/6.3 | RelationValidator 的递归检查、深度和展开预算及规范化；校验失败保留前草稿；GraphProjector 读取有效结构 | 关系构建器选择已有子关系，草稿错误提示 | RelationValidatorTest#rejectsReferenceCycleButAllowsSharedSubstructure、#acceptsNestedAttackOnSupportAndReportsUnusualSupportAsWarning、#sharedDagCannotExpandPastTheExpressionResourceBudget；ComparisonRoundIT#separatelyAdoptedRootsKeepTheirSharedSubtreeInOneSnapshot | 已实现，非典型语义提示由人复查 |
| FR-038 同结构生成表达和图 | 设计 §4.6、IT-02；指南 §6.1/6.3 | AnnotationService.getOwnDraft 和 ExportService.result 把同一规范关系交给 ExpressionFormatter、GraphProjector，GraphCanvas/SvgRenderer 使用投影 | 工作台「④ 图示审查」与成果图示 | GraphProjectorTest#revisedGuideNestedExamplesPreserveGraphAndSvg、#supportProducesSolidNodeWithArrowToSupportedProposition；ExportIT#resultJsonAndSvgShareTheSameStructure；GraphCanvas.spec.ts 节点形状 | 已实现 |
| FR-039 图文双向定位，空图如实 | 设计 §4.6 图 4-11～4-13；指南 §6 | GraphCanvas 的 select-segment 事件和 selectedSegmentId，WorkbenchView 所选证据与图联动 | 图示审查命题节点、证据区及草稿空图 | GraphCanvas.spec.ts 节点选择、侧栏高亮和空图三个用例；WorkbenchRedesign.spec.ts 图示定位证据用例 | 已实现 |
| FR-040 新切割失效传播并阻断旧写入/导出 | 设计 §4.3.4、§4.4/4.7/4.9，IT-03/08/11 | SegmentationService.confirmUnified 与 ValidityRepository.invalidateDownstream 同事务，AnnotationService 拒绝旧切割，V8 归档旧轮，ExportService/ResultController 拒绝失效成果 | 裁定统一切割、工作台旧草稿告警、结果归档禁用导出 | SegmentationIT#replacingUnifiedSegmentationMarksDownstreamDraftsStaleWithoutDeleting；TransactionCorrectnessIT#graphConfirmationCannotCrossSegmentationEvenWhenDraftRevisionMatches；ExportIT#exportingStaleResultIsRejectedWithoutSuccessFile | 已实现 |
| FR-041 校验并保存独立快照，隔离读取 | 设计 §4.4、§5.5、API-09、IT-04/06；指南 §8.2.3 | AnnotationService.submit 校验成员、当前版本、全片段、关系及回执；getAuthorized 区分本人和指定裁定者 | 「提交独立结果」、本人归档与指定裁定台 | AnnotationIT#submissionRequiresEverySegmentLabelled、#submissionIsIdempotentAndConflictingReuseIsRejected；AdjudicationIT#nonAdjudicatorCannotReadOtherSubmissions、#finalResultKeepsPersonalSubmissionsIntact | 已实现，本人可复查本人提交 |
| FR-042 真实提交比较，无效成员不可采纳 | 设计 §4.7、API-10；R2 §1 | ComparisonRoundRepository.candidates/members，ComparisonRoundService.freeze，AdjudicationService.compare/decide 固定最新有效来源和归属 | 裁定「比较来源」、第三及更多作者列、历史折叠 | ComparisonRoundIT#thirdAuthorParticipatesInAllPairsAndCanBeAdopted、#explicitFreezeSelectsLatestPerAuthorAndDoesNotFollowNewSubmission、#replacedMembersCannotFreezePreviousAuthorsButExitDoesNotUndoAnExistingFreeze；真实三作者浏览器 | 已实现 |
| FR-043 比较个人切割并统一，记录来源、确认人和时间 | 设计 §4.3/4.7、API-07/24；指南 §3 四原则 | SegmentationService.segmentationComparison/confirmUnified，SegmentationRepository 保存统一版、确认人及提案 ID | 裁定「① 统一切割」并列原文、选源及人工修边 | SegmentationIT#comparisonReadsFrozenRangeAndOnlySubmittedProposalVersions、#unifiedConfirmationChecksTaskEtagAndReturnsTheCommittedRevision；AdjudicationPresentation.spec.ts 原文码点和确认来源回读；真实浏览器 | 已实现该 FR，历史查询 API-24 合同差异见附注 |
| FR-044 采纳真实要素或合法重标并留存理由 | 设计 §4.7.3/4.7.4、API-11；R2 §3 | AdjudicationService.decide 的 ELEMENT ADOPT/RELABEL、AdjudicationMaterializer 按真实来源读取，final_snapshot_decision 映射 | 要素裁定「采纳」「重新标注」、成果溯源 | AdjudicationIT#finalResultKeepsPersonalSubmissionsIntact；ComparisonRoundIT#thirdAuthorParticipatesInAllPairsAndCanBeAdopted；AdjudicationView.spec.ts 重标来源显示用例 | 已实现 |
| FR-045 裁定关系类型、方向、成员、嵌套，采纳真实方案 | 设计 §4.7.3/4.7.4；指南 §5/6；R2 §3.4 确定整根子树 | AdjudicationService.decide/canonicalRoot、AdjudicationMaterializer.copySubtree，保留真实方向、成员、嵌套及共享节点 | 关系裁定「采纳子树」「明确不采纳」「保留当前结构」及专家复核 | ComparisonRoundIT#separatelyAdoptedRootsKeepTheirSharedSubtreeInOneSnapshot、#frozenRelationNeedsExplicitDecisionAndAnExclusionDoesNotBecomeAGraphRoot、#switchingRoundStartsEmptyKeepsOnlyExplicitlyCopiedBaseTreeAndRejectsOldDecisions | 已实现 R2 整根方案范围；自由重标、单节点替换和拖拽超出本轮，保留的旧 RELABEL 后端分支不算新 UI 能力 |
| FR-046 以最终有效关系重建图供核对 | 设计 §4.6/4.7、API-11/13，IT-05 | AdjudicationService.view/confirmGraph/finalizeTask，GraphProjector；绑定草稿修订和切割 | 裁定图示复核及最终确认 | TransactionCorrectnessIT#staleGraphConfirmationAndDirectDecisionCannotConfirmUnreviewedRevision、#concurrentGraphConfirmationAndEditPermitOnlyOneRevisionWriter；AdjudicationCorrectness.spec.ts 图示确认修订用例 | 已实现 |
| FR-047 历史裁定可调整/撤销留痕，不改个人版本 | 设计 §4.7.4/4.7.5、IT-05；R2 §3 | AdjudicationService.decide 追加 REVOKE 并绑定前序，结构变化清图示和最终指针；AdjudicationRepository 保留旧记录 | 要素/关系撤销、裁定历史及成果历史 | AdjudicationIT#revokingDecisionRemovesItFromFinalDraftWithoutDeletingHistory、#newDecisionMakesPreviousFinalResultHistorical；ExportIT#archivedFinalKeepsItsSourcesAndOnlyTheReplacementCanBeExported | 已实现 |
| FR-048 疑难待专家复核及实际确认依据 | 设计 §4.7.3、API-12/24；R2 §3 | AdjudicationService.createReview/recordReview/listReviews 核对指定裁定者，须有意见、确认人、依据，V12 绑定实际切割 | 裁定台「专家复核」，历史复核只读 | AdjudicationIT#pendingReviewBlocksFinalConfirmation；ComparisonRoundIT#reviewIssuesArePrivateAndBecomeReadOnlyAfterReplacingTheirSegmentation | 已实现。线下专家确认由人负责，平台记录其说明与依据 |
| FR-049 最终成果与个人提交分开，来源及切割明确 | 设计 §4.7.4、§5.5、API-13/17；R2 §1/3 | AdjudicationService.finalizeTask 另写 FINAL，V7 finalization_evidence 和 V8 comparison_round_final，ExportService.buildJson 读真实绑定 | 最终确认、成果归档和裁定与复核来源 | AdjudicationIT#finalResultKeepsPersonalSubmissionsIntact；ExportIT#archivedFinalKeepsItsSourcesAndOnlyTheReplacementCanBeExported、#legacyFinalShowsOnlyStoredMappingsAndDoesNotReconstructMissingReviews；V7→V12 | 已实现，旧库只展示留存证据 |
| FR-050 旧切割/失效来源不能作为有效裁定 | 设计 §4.7.4、§5.7、IT-14；R2 §1.5/3.4 | AdjudicationService.requireValidRound/canonicalRoot/切割检查，V8 复合 FK、有效性级联和保留结构证据 | 裁定来源失效、换轮提示、旧轮归档 | CrossTaskConstraintIT#cannotAdoptSnapshotFromAnotherTask；ComparisonRoundIT#switchingRoundStartsEmptyKeepsOnlyExplicitlyCopiedBaseTreeAndRejectsOldDecisions、#replacedMembersCannotFreezePreviousAuthorsButExitDoesNotUndoAnExistingFreeze；真实撤回下载阻断 | 已实现 |
| FR-051 未提交、待裁定和待复核真实状态 | 设计 §4.7.1/4.7.3、IT-05；R2 §1/3 | ComparisonRoundService.list，AdjudicationService.view/relationTargets/finalizeTask；无提交不可入选，未处理与待复核阻断 | 比较来源、关系目标和专家复核提示、最终确认条件 | AdjudicationIT#pendingReviewBlocksFinalConfirmation、#finalizationRequiresGraphConfirmationAndAllItems；ComparisonRoundIT#frozenRelationNeedsExplicitDecisionAndAnExclusionDoesNotBecomeAGraphRoot；AdjudicationView.spec.ts 待复核用例 | 已实现 |
| FR-052 教师建课、案例与成员范围、独立正式任务 | 设计 §4.8.1/4.8.4、API-14、IT-13 明定新活动固定已发布 DEMO、切割和指南 | TeachingController、TeachingService#create、TeachingRepository#lockPublishedDemo | 「教学活动」从已发布 DEMO 建课；旧入口可直调 POST /activities | TeachingVersionIT#newActivityRequiresPublishedDemoAndReplaysTheOriginalCreation、旧发布版保留及并发换版用例。 | 已实现。新建必须绑定已发布 DEMO 快照，服务器固定范围、指南及切割，历史活动从已保存材料读取。 |
| FR-053 本人学生名单及资格、其他教师不可改 | SRS 写明仅学生；设计 §4.8.2 明文允许学生或培训标注员，API-14 | TeachingService.requireTeacherOwns、changeMembers/addMemberInternal 拒绝无效账号，服务支持学生或显式培训标注员，建课学生候选按 STUDENT 查询 | 活动成员及建课成员选择 | TeachingIT#otherTeacherCannotReadOrModifyActivity、#feedbackAndSummaryUseTheSubmittedVersionAcrossPublicationAndMembershipChanges；TeachingRedesign.spec.ts 成员搜索筛选 | 已实现设计 v2 的资格规则。服务端显式培训资格与 SRS 逐字“仅学生”存在口径差异 |
| FR-054 学生仅本人获准活动和试标状态 | 设计 §4.1/4.8、API-14～16、IT-06/13 | TeachingService.list/view/requireLearner/getOwnAttempt/feedback 按活动成员和当前角色授权 | 「教学活动」「独立试标」「分项反馈」 | TeachingIT#nonMemberCannotAttemptActivity、#studentCanSubmitIndependentAttemptAndReceivesItemisedFeedback；CurrentRoleReadIT#revocationRemovesTeachingActivityFromOldSessionListAndDetail；TeachingVersionIT 并发试标 | 已实现 |
| FR-055 指南及示范支持学习，答案不预填 | 设计 §4.8.1/4.8.3、API-14～16/20；指南 §2.3、§4～6 | GuideView 绑定实际章节，guide-v1.2.json 有方向和误判注意事项，DemoLearnView 读取已发布数据四阶段，TeachingService.getOwnAttempt 不返回标准值 | 标注指南、DEMO 四步示范、独立试标 | DemoReviewIT#demoCanBePreparedByOneAnnotatorButPublishesOnlyAfterReview；PublicPagesRedesign.spec.ts DEMO 可用性；TeachingIT#studentCanSubmitIndependentAttemptAndReceivesItemisedFeedback；真实教学验收 | 已实现。误判以指南和示范提示覆盖，无独立误判题库要求 |
| FR-056 学生或获培训资格的标注员按活动和账号独立保存要素、关系 | 设计 §4.8.2–4.8.4、API-14/15、IT-07/13/17，S-UC-32。R2 §4.4 限定教学为平面关系 | TeachingService.saveAttempt、validateAttempt、addMemberInternal、requireLearner；TeachingRepository.findAttempt、lockAttempt；V1 uq_attempt；V10 固定计划 | 教学活动 → 独立试标；要素下拉、关系成员和保存。教师界面现有候选只查询学生，纯标注员培训资格写入有活动成员 API | TeachingIT#studentCanSubmitIndependentAttemptAndReceivesItemisedFeedback、#nonMemberCannotAttemptActivity、#attemptWithInvalidRelationIsRejected；TeachingHardeningIT#concurrentFirstSavesReturnOneSuccessAndOneRevisionConflict；真实 Chromium 验证草稿保存、固定切割；新增 TeachingIT#teacherPreviewDoesNotGrantWriteAccessOrCountNonMembers | 已实现。教师预览已与试标写入资格分开；合格学员可保存本人作答。 |
| FR-057 确认有效试标，保存身份、活动、提交状态与答案；取消保留草稿 | 设计 §4.8.3–4.8.4、API-15、IT-04/13/17，S-UC-33 | TeachingService.submitAttempt；TeachingRepository.insertSnapshot、markAttemptSubmitted；ReceiptRepository；AttemptView.submit、pendingSubmit | 独立试标 → 保存草稿 → 确认提交。取消保持草稿，响应不明时保留原操作键 | TeachingViews.spec「取消确认提交保留草稿，不生成试标快照」；TransactionCorrectnessIT#teachingReplayReturnsSnapshotEvenThoughSubmissionAdvancedRevision、#teachingReceiptFailureRollsBackSnapshotAndSubmittedState；TeachingVersionIT#teachingWritePreconditionsAndIdempotencyHeadersAreEnforced；新增 TeachingIT 教师提交拒绝回归 | 部分实现。教师提交资格已修复，SRS 的提交、取消与快照成立；设计 §5.8 的重新试标新工作副本尚缺。 |
| FR-058 仅按实际可比题逐项比较并说明得分、差异 | 设计 §4.8.3–4.8.4、IT-07/13，S-UC-33/34。R2 §4.4 区分未配置、历史不可作答、漏答 | AnswerComparator.compare、unanswerableReason；TeachingService.createAnswerKey、publishAnswerKey、recordedFeedback。活动发布与答题保留原答案版本；新题创建和发布拒绝不可作答项 | 教师活动「标准答案配置」；学生提交后「分项反馈」，显示正确项/可比项与漏答 | TeachingIT#refusesUnanswerableItemsAtCreationAndAgainForLegacyDrafts、#missingAnswerIsIncorrectWhileUnconfiguredItemsStayOutOfTheDenominator、#historicalUnanswerableItemsStayVisibleWithoutChangingRecordedFeedback；TeachingVersionIT#publishingWaitsForConcurrentDraftItemsAndValidatesThemBeforeCommitting；真实 Chromium v1 1/3 含两项漏答、v2 1/1 | 已实现。总分权重及发布时机仍待领域确认，本条不要求百分制或嵌套教学 |
| FR-059 学习者查本人反馈与绑定指南依据，正式工作区不变 | 设计 §4.8.3–4.8.5、API-16、IT-06/07/13，S-UC-34 | TeachingService.feedback、recordedFeedback；TeachingRepository.FEEDBACK_SELECT 固定快照和答案版；AttemptView.feedbackWithSections、teachingGuideSection；教学服务独立持久化 | 独立试标提交后「分项反馈」→「查阅指南」跳绑定版本章节，旧条目缺章节时明确展示 | TeachingIT#studentCanSubmitIndependentAttemptAndReceivesItemisedFeedback 断言他人反馈 404；#feedbackAndSummaryUseTheSubmittedVersionAcrossPublicationAndMembershipChanges；TeachingRedesign.spec「非命题配题保存活动字典的章节键，提交反馈跳到该版对应章节」 | 已实现 |
| FR-060 教师看本人活动学生收卷状态、实际可比成绩，未交无分 | 设计 §4.8.3–4.8.4，IT-06/07/13，S-UC-35 | TeachingService.summary 与 requireTeacherOwns；TeachingRepository.learnerSubmissions 以成员记录对齐；snapshot 为空则分数为空；历史累计独立用 countAttempts | 教学活动详情 →「学生试标汇总」→ 当前成员、已移除成员与跨版分项差异 | TeachingIT#teacherSummaryMarksUnsubmittedStudentsWithoutFabricatedScores、#otherTeacherCannotReadOrModifyActivity、#feedbackAndSummaryUseTheSubmittedVersionAcrossPublicationAndMembershipChanges；TeachingRedesign.spec「活动当前成员与累计提交分别展示」；真实浏览器同时见 v1/v2；新增 TeachingIT 非成员历史提交不计数回归 | 已实现。累计提交按活动成员历史计数，保留旧成员的合法提交。 |
| FR-061 教师按薄弱项另建针对性活动，维持人工分析 | 设计 §4.8.1、§4.8.4、§7.4，S-UC-28/35，指南 §8.2 强调反馈校准 | ActivityView 按答题版展示逐项差异；ActivitiesView.createActivity；TeachingService.create、changeMembers、createAnswerKey | 教学活动详情打开「分项差异」，另从「创建教学活动」选择已发布示范、成员及所需题目 | TeachingIT#feedbackAndSummaryUseTheSubmittedVersionAcrossPublicationAndMembershipChanges 支持教师人工分析；TeachingRedesign.spec「建课成员可搜索、全选当前结果、清空」；真实浏览器走通新活动与分别配题，未声称存在自动推荐 | 已实现 |
| FR-062 教学资格和正式标注权限分开，试标/答案/正式成果分库表并保密 | 设计 §4.8.2–4.8.5、§5.6、API-14–16/20–21、IT-06/13/14/17，S-UC-30/32/34，R2 §4.4 | TeachingService.hasLearningEligibility、requireTeacherOwns、answerVersions；TeachingRepository 独立表；V2 跨活动/答案约束、V6 冻结答案反馈、V10 活动切割固定；正式 AnnotationService 独立访问策略 | 教学活动和独立试标是独立导航，仅负责教师见答案管理，正式标注工作台另做角色、指派校验 | TeachingVersionIT#crossActivityAnswersAndCrossVersionFeedbackAreRejectedInPostgresql、#oldDemoPlanAndFeedbackStayPinnedWhenDemoIsRecutAndStudentsSubmitTogether；TeachingHardeningIT#revokingRoleStopsTeachingAccess；TeachingViews.spec「未提交的学习者只请求本人作答，不请求标准答案和反馈」；新增 TeachingIT 教师预览与学员写入权限回归 | 已实现。负责教师预览与学员写入已隔离。既有测试覆盖答案保密和教学／正式权限隔离。 |
| FR-063 授权查看个人/最终成果和状态 | 设计 §4.9、API-17、IT-06/08 | AnnotationService.listSnapshots/getAuthorized，ExportService.result/authorizedSnapshot，SnapshotRepository.archive | 「成果与导出」「成果版本归档」 | ExportIT#newlyAssignedAnnotatorCannotReadPriorFinalAfterSegmentationChanges；ResultArchiveRedesign.spec.ts 个人及历史标识；AdjudicationIT#nonAdjudicatorCannotReadOtherSubmissions | 已实现；创建者或标注员不会因此获得他人私密提交 |
| FR-064 JSON 复原要素关系、任务、来源及指南 | 设计 §4.9.3/4.9.4、API-17、IT-08/09 | ExportService.buildJson/ResultEvidenceRepository 输出稳定 ID、节点参数、范围、指南和裁定证据，按权限裁剪私有来源 | 「导出 JSON」及下载记录 | ExportIT#jsonAndSvgExportProduceDownloadableFiles、#resultJsonAndSvgShareTheSameStructure；真实浏览器溯源；冷备恢复日志 | 已实现 |
| FR-065 当前有效图 SVG 同源 | 设计 §4.6/4.9、API-17、IT-02/08 | ExportService.result 同一规范结构，用 GraphProjector/SvgRenderer，currentResult 先验有效，元数据绑定快照和指南 | 成果图和「导出 SVG」 | ExportIT#resultJsonAndSvgShareTheSameStructure、#jsonAndSvgExportProduceDownloadableFiles；GraphProjectorTest#revisedGuideNestedExamplesPreserveGraphAndSvg；真实浏览器 SVG 溯源 | 已实现 |
| FR-066 导出有效性、引用、切割、权限 | 设计 §4.9.3/4.9.4、API-17/18、IT-08 | ExportService.result/export/download、RelationValidator、ExportFailureRecorder；拒绝失效或无权生成，撤回来源后历史下载也阻断 | 导出按钮及受控文件下载 | ExportIT#exportingStaleResultIsRejectedWithoutSuccessFile、#newlyAssignedAnnotatorCannotReadPriorFinalAfterSegmentationChanges、#archivedFinalKeepsItsSourcesAndOnlyTheReplacementCanBeExported；真实下载撤回 409 | 已实现 |
| FR-067 空图如实提示，Excel/PNG 明确不可用 | 设计 §4.9.4、API-17、IT-08 | ExportService/ResultController 空根 JSON 正常、SVG 422 NO_GRAPH、不支持格式 415；ResultView 只显示支持 JSON/SVG 及无关系提示 | 「成果导出」 | ExportIT#resultWithoutRelationsExportsEmptyRootsButNoSvg、#unsupportedFormatIsRejectedWithoutRecordingFakeExport；GraphCanvas.spec.ts 空图用例 | 已实现。成果页明示 Excel 和 PNG 暂不可用，无图时说明 SVG 无法生成。 |
| FR-068 最终、个人、教学标识不同，无标准答案混入正式成果 | 设计 §4.7.2/4.9.4、API-17/20 明列 DEMO source_kind 和发布专用指针 | ExportService.buildJson/ResultView 按 taskKind 与 FINAL/PERSONAL 联合区分；V1 source_kind 无 DEMO，TaskRepository 以 current_final_id 加 demo_state；教学独立表 | 成果归档、DEMO 学习、教师标准答案分别入口 | DemoReviewIT#demoCanBePreparedByOneAnnotatorButPublishesOnlyAfterReview；TaskCreationIT#publicAnswerCaseCannotBecomeFormalBlindTask；ExportIT#resultJsonAndSvgShareTheSameStructure；真实 API | 部分实现。业务隔离可用，设计独立的数据类型和发布指针未按字面实现 |
| FR-069 普通文书八项元数据 | 设计 §4.2、§5.3 表 5-2、API-04；指南 §2.2 | DocumentsView ORDINARY 分支、DocumentRepository.insertMetadata/metadata、ordinary_metadata | 文书与任务普通判决书的元数据 | PublicPagesRedesign.spec.ts 案号表单写入；TaskCreationIT#importingTxtFileFreezesRevisionAndDetectsScopeCandidate 旁证，未见八字段专项 | 已实现 |
| FR-070 指导性案例专属字段 | 设计 §4.2、§5.3 表 5-2；指南 §2.2 表 2 | document_type=GUIDING 区分案例类别，case_type 区分案件领域；DocumentsView 与 guiding_metadata 独立保存名称、发布时间、法条及裁判要点 | 文书与任务选择指导性案例后展开元数据 | SyntheticSeedIT#initializesBothFictionalDocumentsAndTasks 和真实 DEMO 业务旁证，未见该类型逐字段专项 | 已实现 |
| FR-071 参考案例专属字段及原始来源 | 设计 §4.2、§5.3 表 5-2；指南 §2.2 表 3，SRS 明写来源 | CaseMetadata、DocumentService、DocumentRepository、ScopeReadService、ExportService | 参考案例的元数据入口，无原始出处输入 | TaskCreationIT 来源 URI 回读、ExportIT 案件元数据与范围证据。 | 已实现。上传和粘贴均可登记原始来源 URI，参考案例现有专属字段保留。 |
| FR-072 先句号分号、再逗号判断，引号及过渡语例外 | 设计 §4.3.1 明定系统提供边界建议而语义由人判断；指南 §2.3 | punctuationPositions、useSegmentationProposal、AdjudicationView | 工作台「① 文本切割」标点候选与人工拆合 | codepoints.spec.ts 保留原普通标点断言并加入嵌套引号、ASCII 双引号及补充字符。 | 已实现。切割候选按完整理由的引号状态筛选，过渡语并入和逗号子句的性质由人工判断。 |
| FR-073 正式一致率严格超过 80% 并处理明显错误 | 设计 §4.3.3、API-07、IT-01；指南 §3 先反馈修改；R2 §2 公式及聚合待批准 | SegmentationService.recordMetric/confirmUnified、MetricRepository、V9，AdminMetricsView/AdjudicationView；人工修边和说明存在，未见反馈给提案作者并记录修改环节 | 登记一致率、确认统一切割、管理员口径 | SegmentationIT#consistencyExactlyEightyPercentIsRejected、#consistencyAboveEightyPercentAllowsUnifiedSegmentation、#missingWrittenApprovalCannotConfirmAndSameVersionCannotRewriteIt、#threeIndependentProposalsAreRecordedButCannotConfirmFormalUntilPolicyIsApproved | 待领域确认。工程阈值与证据已落地，明显错误的反馈修改闭环仍有缺口 |
| FR-074 正式最终确认前至少两份独立有效提交 | 设计 §4.2/4.4/4.7.4、IT-12；指南 §8.2.3；R2 §1 | TaskService.create/changeMembers 角色和最低人数；ComparisonRoundService.freeze 校验同任务/切割/指南；AdjudicationService.requireValidRound/finalizeTask 只复查冻结集合 | 正式任务创建、冻结比较轮及最终确认门槛 | TaskCreationIT#formalTaskRequiresTwoDistinctAnnotators；ComparisonRoundIT#replacedMembersCannotFreezePreviousAuthorsButExitDoesNotUndoAnExistingFreeze；DemoReviewIT#demoCanBePreparedByOneAnnotatorButPublishesOnlyAfterReview；真实三作者 | 已实现，人数约束是正式最终裁定闸门，不阻止个人各自先后交稿 |
| FR-075 关系界面及校验体现先 S 后区分 J/M，兼顾 I/A，允许人工重新分析 | 指南 §3 步骤三；设计 §4.5.1、§4.5.3–4.5.4，IT-02/16，S-UC-17 | WorkbenchView 关系页说明、参数槽与有序/无序类型帮助；useAnnotationDraft.builderHint/addRelation；RelationValidator.validate 与 semanticWarnings | 标注工作台 →「关系标注」→ 关系类型、成员、真实子关系与图示 | WorkbenchRedesign.spec「切换有向关系时不丢弃额外参数，必须先移除多余成员」；RelationValidatorTest#jointCanonicalKeyIsOrderInsensitiveWhileAttackIsOrdered、#acceptsNestedAttackOnSupportAndReportsUnusualSupportAsWarning；GraphProjectorTest#matchOverJointMergesIntoOnePlusNode | 已实现，采用等效操作。界面提供 S 后区分 J/M 的指南路径，保存时校验结构并提示非典型匹配，标注员保留重新分析机会。 |
| FR-076 无独立前提/子结论/结论录入，按已保存结构派生或明确标注分析 | 指南 §3 总体标注进路；设计 §4.6.1、§4.6.5 明确由关系计算并在旁栏展示，IT-02，S-UC-16/18 | PropositionRoles、AnnotationService、ExportService、WorkbenchView | 标注工作台 → 要素／关系／「图示审查」，不要求额外填写命题角色 | GraphProjectorTest#identityRepresentativesAndSupportRolesShareTheSamePropositions 验证链式支持三类角色。 | 已实现。工作台旁栏和 JSON 从已保存且由根可达的支持结构推导角色。证据不足的命题不赋角色。 |
| FR-077 校验个别判断匹配一般判断，并保存有向结构 | 指南 §5.1.3、§6.2–6.3.1；设计 §4.5.1、§4.5.4，S-UC-17 | RelationValidator#semanticWarnings、#atypicalMatchSource | 工作台「关系标注」→ 匹配，有匹配者/被匹配者槽位，保存后图示指向 | RelationValidatorTest#matchingWarnsWhenACombinationContainsGeneralJudgments 核对组合子项，malformedMatchArgumentsKeepStructuralDiagnostics 验证非法结构继续返回校验错误。 | 已实现。匹配方向按原有有序结构保存，非典型匹配者、组合子项和目标提示人工复核。 |
| FR-078 反对可指向命题或已存在支持关系，保持嵌套 | 指南 §5.1.4、§6.3.5；设计 §4.5.1、§4.6.4，IT-02/16，S-UC-17/18 | RelationValidator、NormalizedRelations、ExpressionFormatter、GraphProjector 的关系端点投影；ExportService 输出 relationNodes/roots 与表达式 | 工作台「反对」槽位可选命题或已建立关系；图示审查及成果结构/导出 | RelationValidatorTest#acceptsNestedAttackOnSupportAndReportsUnusualSupportAsWarning；GraphProjectorTest#attackOnSupportPointsToSupportNode、#revisedGuideNestedExamplesPreserveGraphAndSvg；ExportIT#resultJsonAndSvgShareTheSameStructure | 已实现。跨类型反对的语义与非支持关系边界由人工复核，和设计的提示策略一致 |
| FR-079 I 仅语义等同，后续关系以最大序号作代表，原文不变 | 指南 §5.1.5、§6.2；设计 §4.5.1、§4.5.4 明确先展示受影响关系、确认后使用最大序号，S-UC-17 | IdentityGroup、GraphProjector、ExpressionFormatter、ExportService、useAnnotationDraft | 工作台「同一」和图示审查；图中多个成员共框，原文/片段可追踪 | GraphProjectorTest 核对共框、最大代表和表达式，WorkbenchRedesign.spec.ts 核对影响确认与原成员。 | 部分实现。新增 I 关系前展示影响并确认，后续编辑使用最大序号，图、表达式和结构角色共享代表规则，历史嵌套同一组及关系引用也应用该规则，JSON 含代表映射。历史比较键保留原引用，以维护冻结轮争议目标与决定的可追溯性。 |
| FR-080 自动或半自动定位边界、标签、关系指向/方向差异 | 设计 §4.3.4、§4.7.2–4.7.4，API-07/10–13、IT-01/05，S-UC-20；R2 §1 方案 B | SegmentationService.segmentationComparison；DifferenceEngine.compare 与 compareBoundaries／compareElements／compareRelations；ComparisonRoundService；AdjudicationView 对全部 pairs 聚合 | 裁定工作台 →「统一切割」原文对照；要素全来源矩阵、「仅看分歧」；关系比较按比较对展开 | DifferenceEngineTest#differentSegmentationsCompareOnlyBoundaries、#elementLabelDifferenceIsReported、#reversedOrderedPairIsReportedAsDirectionDifference；SegmentationIT#comparisonReadsFrozenRangeAndOnlySubmittedProposalVersions；ComparisonRoundIT#thirdAuthorParticipatesInAllPairsAndCanBeAdopted；真实 Chromium 三作者比较 | 已实现 |
| FR-081 登记和查看切割、结构化标注一致性口径及结果，支持周期比较 | SRS §3.2.8、TBD-01，设计 §4.3.3、IT-01、S-UC-15/20；指南 §3 的正式切割 >80%；R2 §2.4 区分正式切割和结构化一致性 | SegmentationService.recordMetric/listMetrics/confirmUnified；MetricAdminController、MetricRepository、V9；比较轮输出 DifferenceEngine 分歧项，未见结构化指标登记模型或周期聚合 | 「一致性口径」查看/批准，「统一切割」登记和查看已绑定指标；关系差异属于裁定，不等于统计 | SegmentationIT#formalMetricRejectsRepeatedProposalAndKeepsExactEvidence、#consistencyExactlyEightyPercentIsRejected、#consistencyAboveEightyPercentAllowsUnifiedSegmentation、#missingWrittenApprovalCannotConfirmAndSameVersionCannotRewriteIt、#threeIndependentProposalsAreRecordedButCannotConfirmFormalUntilPolicyIsApproved。无结构化指标或周期比较执行证据 | 待领域确认。切割计算可登记和回看。结构化一致性与周期对照缺少已批准口径及对应实现。 |
| FR-082 保留指南、个人标注、统一切割、最终裁定、疑难说明的历史和修订链 | 设计 §4.1、§4.3.4、§4.7.4–4.7.5、§5.8，IT-05/09/11，S-UC-08/15/24/25 | GuideService/GuideRepository；SnapshotRepository/ValidityRepository；SegmentationService.migrationAdvice；AdjudicationService.recordReview/finalizeTask；V7/V8/V12 及 ResultEvidenceRepository；TeachingRepository.notes | 标注指南切版；裁定切割建议/轮次历史/专家复核；成果版本归档、替代链和来源；教学笔记按创建时间展示 | GuideReadinessIT#newFormalTaskRejectsDraftAndRetiredGuideButHistoryKeepsItsOriginalVersion；ComparisonRoundIT#switchingRoundStartsEmptyKeepsOnlyExplicitlyCopiedBaseTreeAndRejectsOldDecisions、#reviewIssuesArePrivateAndBecomeReadOnlyAfterReplacingTheirSegmentation；ExportIT#archivedFinalKeepsItsSourcesAndOnlyTheReplacementCanBeExported；V7→V12/冷备恢复证据；新增 TeachingIT#teacherNotesOnlyAcceptExistingFeedbackFromTheirActivity | 部分实现。已校验活动内反馈来源。疑难笔记仍缺针对同一事项的修订链。 |
| FR-083 图和反馈展示结构，系统不宣称法律结论正确 | 指南 §6；设计 §4.6 与 §4.8.4，IT-02/07，S-UC-18/34 | GraphProjector、SvgRenderer 输出结构；AnswerComparator/TeachingService.recordedFeedback 仅对活动标准逐项比较 | 工作台/裁定/成果图示；试标「分项反馈」显示“与标准一致”或差异 | GraphProjectorTest#revisedGuideNestedExamplesPreserveGraphAndSvg；TeachingIT#wrongAnswersAreReportedItemByItem；TeachingRedesign.spec「交卷后先显示真实中文反馈」。无专门禁止法律结论用语的行文本断言，已静态核对输出字段与页面 | 已实现 |
| FR-084 教师按实际分歧整理疑难题和指南校准建议，未批准规则不覆盖正式指南 | 设计 §4.8.1、§4.8.5、§5.6 teaching_note、API-22 明确仅可引用本人活动反馈，S-UC-34/35/08 | TeachingService#summary/addNote、TeachingRepository、ActivityView | 活动详情先查分项差异，再在「疑难题与指南校准建议」填写文字；管理员另管理指南版次 | TeachingIT#teacherNotesOnlyAcceptExistingFeedbackFromTheirActivity 检查真实反馈 ID、回读、跨活动拒绝和同键回放。 | 已实现。教师可在分项差异中关联实际反馈，笔记记录来源并支持幂等保存。 |
| FR-085 成果输出文书类型和案件元数据、理由范围、切割标识、标签、关系、指南，若需脱敏记录其范围 | 设计 §4.9.1–4.9.4、API-17–18、IT-08/09，S-UC-27；指南 §6 图示格式 | ExportService 的 document/caseMetadata、documentRevision、reasonScope、segmentation/segmentId、elements、relationNodes/expressions、guide，ScopeReadService.evidence；SVG 由结构投影并带来源元数据 | 成果 → 成果归档/结构摘要 → JSON/SVG 导出与授权文件下载 | ExportIT#archivedFinalKeepsItsSourcesAndOnlyTheReplacementCanBeExported 覆盖文书元数据对象、修订、范围和哈希；#resultJsonAndSvgShareTheSameStructure、#jsonAndSvgExportProduceDownloadableFiles；冷备恢复四份导出 SHA-256 一致。无处理范围字段专项测试 | 部分实现。结构化 JSON 的主体字段完整，SVG 为论证图；未见可记录或输出脱敏范围的字段/入口。SRS 仅条件性要求范围说明，不要求自动脱敏 |

## IT-01～IT-17 实际验收

| 验收项 | 设计 v2 §8.6 场景 | 入口与测试证据 | 判定 |
| --- | --- | --- | --- |
| IT-01 | 两人提案、口径批准、0.80 与 >0.80、覆盖与统一原则 | 裁定 → 统一切割。`SegmentationIT`、V9 验证独立作者、精确比例、提案及批准依据绑定、覆盖校验。Chromium 验证原文逐边界对照与确认。 | 已实现工程闸门。正式口径批准见 FR-073。 |
| IT-02 | A 反向、J 无序、多层 M/J/S，表达式、图及 JSON 一致 | 工作台、成果与导出。`RelationValidatorTest`、`DifferenceEngineTest`、`GraphProjectorTest`、`SvgRendererTest`、`ExportIT` 及 Docker 导出。 | 已实现。 |
| IT-03 | 两位标注员共享任务锁，替换等待、旧写 409、同账号 CAS | 工作台保存、裁定替换。`ComparisonRoundIT#distinctAuthorsSaveWhileTaskHasSharedLockButSegmentationNeedsExclusiveLock`、`SegmentationIT`、`TransactionCorrectnessIT#twoAnnotationWindowsSavingTheSameRevisionProduceOneWriteAndOneConflict`。 | 已实现。 |
| IT-04 | 原提交操作编号重试，快照与回执唯一 | 工作台提交。`AnnotationIT#submissionIsIdempotentAndConflictingReuseIsRejected`；相关事务回滚见 `TransactionCorrectnessIT`。 | 已实现。 |
| IT-05 | 采纳、撤销、专家复核，保留决定历史 | 裁定要素、关系与复核。`AdjudicationIT`、`ComparisonRoundIT`、Docker 成果证据回读。 | 已实现。 |
| IT-06 | 他人草稿、活动、交卷前标准答案受限 | 工作台、教师和学员入口。`AuthPermissionIT`、`CurrentRoleReadIT`、`TeachingIT`、Chromium 交卷前后可见性。新增 DRAFT 指南访问和负责教师试标回归。 | 已实现。 |
| IT-07 | 部分启用、未交不评分、按答案版分组 | 教师汇总与学生试标。`TeachingIT`、`TeachingVersionIT`、`TeachingHardeningIT` 和 Chromium v1/v2 回放。已配置题漏答属分母。 | 已实现。 |
| IT-08 | 空关系 JSON、无图 SVG、陈旧快照与未知格式 | 结果 → 导出。`ExportIT`、Docker 文件下载、Chromium 历史失效、失效请求 409。 | 已实现。 |
| IT-09 | 从备份恢复，核对文书、指南、切割、决定及图摘要 | Docker 两卷冷备并恢复至另一 Compose 实例，运行 `verify-api-flows.py --recover-state`。恢复两份最终快照、四份导出摘要及教学汇总。 | 已实现。 |
| IT-10 | 按正文、关系、深度与并发规模采样 | Docker `verify-api-flows.py --benchmark` 三档、20 次读／档、两个并发写，详见性能一节。 | 待领域确认。已实测，正式阈值待确认。 |
| IT-11 | 区间相同、拆分、合并、部分重叠、无对应、多对多、修订原文 | 裁定 → 统一切割 → 迁移建议。`SegmentationMigrationAdvisorTest`、`SegmentationIT`、Chromium EXACT/SPLIT。修订返回 NEEDS_ALIGNMENT，建议只读。 | 已实现。 |
| IT-12 | DEMO 单人、禁未审发布、失败与重审，正式版双人和 >0.80 | DEMO 审核、正式统一切割。`DemoReviewIT`、`TaskCreationIT`、`SegmentationIT` 和 Docker 双路径。 | 已实现。DEMO 的数据类型差异见 FR-068。 |
| IT-13 | 保持旧 DEMO 切割与答案版，并发交卷不串版 | 建课及试标。`TeachingVersionIT#oldDemoPlanAndFeedbackStayPinnedWhenDemoIsRecutAndStudentsSubmitTogether`、`#publishingWaitsForConcurrentDraftItemsAndValidatesThemBeforeCommitting`、`TransactionCorrectnessIT#concurrentTeachingSubmissionReplaysOneSnapshot`。 | 已实现。旧建课 API 契约另见 FR-052。 |
| IT-14 | 切割、最终指针、决定、活动答案与反馈的跨实体约束 | PostgreSQL V1～V12。`DatabaseIntegrityIT#databaseRejectsInvalidReferencesAndFrozenMutation`、`CrossTaskConstraintIT`、`TeachingVersionIT#crossActivityAnswersAndCrossVersionFeedbackAreRejectedInPostgresql`。 | 已实现。 |
| IT-15 | 并发授予冲突角色，终止旧角色后重新指派 | 任务成员维护。`TaskCreationIT#concurrentConflictingAssignmentsCompareAndSwapAndPreserveEndedRoles` 验证任务锁、角色互斥及历史保留。 | 已实现。 |
| IT-16 | 引用异或、自引用和跨快照阻断、环、保序及集合往返 | 工作台关系、成果 JSON。`DatabaseIntegrityIT#relationArgumentsRejectBothEmptyBothPresentSelfAndCrossSnapshot`、`RelationValidatorTest`、`ComparisonRoundIT#separatelyAdoptedRootsKeepTheirSharedSubtreeInOneSnapshot`。 | 已实现。 |
| IT-17 | 缺少／过期条件头 428／412、原键回放／冲突 409、GET 权限 | `SegmentationIT`、`AnnotationIT`、`ComparisonRoundIT`、`TeachingVersionIT#teachingWritePreconditionsAndIdempotencyHeadersAreEnforced`。指南 DRAFT 直读现为 404。 | 部分实现。任务成员条件写、切割草稿初建、统一切割回执、活动与笔记创建回执已有补齐。其余接口差异见下节。 |

## 原 28 项部分实现的复核

| 分类 | 需求 | 本轮结论 |
| --- | --- | --- |
| 明确业务缺口，已补齐 | 020、022、026、052、067、071、072、076、077、084 | 已修复相应文书、进度、教学、切割、关系或导出入口。 |
| 明确接口差异，已补齐 | 027、031 | 任务成员修改要求两个条件头，统一切割同键重试校验原 If-Match。 |
| 等效实现 | 075 | 工作台及校验器用引导和诊断落实指南进路，标注者按实际关系重复分析。 |
| 接口契约差异 | 001、004、005、006、015、019、021、025、029 | 注册在账号存在前无当前用户，现有回执的 actor 外键不能表达匿名调用。审批、账号、指南仍缺完整修订与回执契约。文书和任务创建回执、任务服务端分页、部分旧写序列仍有差异。 |
| 明确业务或结构差异 | 016、057、068、079、082 | 指南原件到结构化规则的输入格式尚未批准。重新试标涉及每活动、学员的唯一工作区及历史答案关联。DEMO 用既有 FINAL 指针，再按任务性质隔离。冻结比较键与已保存的决定绑定，历史同一组代表化需维护原目标标识。疑难笔记已有追加历史，缺同一事项版本链。 |
| 条件业务待确认 | 085 | 当前交付路径没有经定义的脱敏动作与处理范围字段。条件性范围说明仍未覆盖。 |
| 专项证据 | 020、026、072、076、077、079、084 与 IT-17 | 本轮增加或加强断言。FR-003、083 等原已实现条目仍如实标出专项证据的局限。 |

### IT-17 接口差异

- API-01～03 的注册、角色申请和审批、账号和指南管理仍有幂等或条件修订差异。已有权限、状态转换及单一启用的工程保证。
- API-04／05 的文书、范围、任务创建没有统一创建回执。任务成员和统一切割均执行版本与回执检查。API-06／08 支持首次保存的 If-None-Match，保留旧 If-Match 0 初建。
- API-09／11～13／20 的部分旧操作接受正文中版本或操作编号，DEMO 发布沿用准备和复核两个入口。API-14 新建和 API-16 笔记已接幂等键。教学成员、答案指针和 API-21 原子创建发布仍有契约差异。
- 已有查询按角色、归属和反馈可见性测试。API-23／24 中缺指定分页或历史详情的路由无法执行设计中对应的查询授权验收。

### 领域确认

FR-073 的正式一致率公式、缺失边界与多人通过口径，FR-081 的结构化一致率与周期统计，IT-10 的正式性能阈值，以及总评权重、反馈时机和指南歧义继续按 TBD 管理。只在合成验收数据库批准候选公式，用于验证严格大于 80% 的工程门槛。

## 本轮实际验证

### 测试与构建

Maven package 执行 223 项测试，失败、错误及跳过均为 0，产出 Spring Boot JAR。Vitest 执行 33 个文件、159 项测试全部通过，Vue TypeScript 检查与 Vite 生产构建通过。按测试标识核对，集成基线 218 项后端、158 项前端用例全部保留。统一切割原回执重放用例以最初版本头重试，保留回执唯一、原响应和只执行一次的原断言，另验证相同键和新版本头冲突。

### Docker 部署

隔离 Docker 部署使用 PostgreSQL 16.16、Spring Boot 生产 JAR 与 Nginx 1.30.9。新库启动成功执行 V1～V12，Nginx 反代下验证正式任务、示范审核发布、教学、反馈和 JSON／SVG 下载。前端镜像构建排除主机的 node_modules 与 dist，在 Linux 构建阶段使用锁定依赖。

### Chromium 核心流程与视觉

Chromium 验证原文 Unicode 对齐、统一切割替换、教学固定 DEMO 与答案 v1/v2、教师关联实际反馈、失效成果归档与指南切版。登录、工作台、裁定、成果、教师活动、学生试标在五档视口共 30 个状态中，常规可见文字最低 14px，抽样法律原文 17px，无整页横向溢出或脚本错误。390×844 真实表单登录通过。 另从真实页面验证参考案例候选和来源回读、携带操作键的 DEMO 建课、工作台已保存命题角色展示。

### 数据库升级

MigrationUpgradeIT 在真实 PostgreSQL 上通过三项升级场景。V1→V2 保留确定的旧裁定顺序，冲突的旧有效性事件阻断升级。V4→V5 遇到多个 ACTIVE 指南时回滚并保留原记录。该分支沿用发布过的 V1～V12。 另在隔离 Docker PostgreSQL 16.16 中，使用最终镜像从 V7 升级至 V12，并核对旧任务、原文、裁定顺序及理由仍可读。

### 备份和恢复

停止集成基线的隔离 Compose 服务后，对数据库与文件卷分别冷备，检查无运行中的 postmaster.pid 并计算两份 SHA-256。恢复到独立卷并启动本轮应用，Flyway 校验保留 V12。原来的两份最终快照、四个导出文件的摘要及旧式未绑定 DEMO 的教学活动汇总全部回读通过。

### 性能采样

| 正文码点 | 片段 | 关系／深度 | 保存 ms | 读取 P95 ms |
| ---: | ---: | ---: | ---: | ---: |
| 2,000 | 50 | 30／5 | 34.63 | 38.09 |
| 10,000 | 200 | 150／20 | 56.60 | 55.75 |
| 50,000 | 500 | 300／80 | 78.73 | 81.05 |

每档读取 20 次，两个并发写入分别返回 200 和 412。独立复测同时采集五组容器样本。观测到的最高读数为后端 320.6 MiB／82.60% CPU、PostgreSQL 72.79 MiB／65.21% CPU、Nginx 12.84 MiB／2.90% CPU。CPU 百分比按 Docker 核心计数，正式阈值和生产负载规格仍待确认。

### 依赖公告适用性

- npm 生产依赖重新查询为 0 个匹配。全量为 11 个开发依赖包（2 严重／1 高／8 中），涉及 Vitest、Tinypool、Vite 开发服务及其链路。交付容器只复制静态资源，测试和开发服务的暴露面在本地开发环境。
- Maven 按 GitHub 已审公告重新查询 99 个解析依赖，其中 64 个为编译或运行，查询错误 0。运行项仍有 2 严重和 1 高。源码未发现 XSLT 视图或 SSE 动态片段渲染入口。Spring Boot 的临时目录公告涉及本地进程环境，验收后端以非 root 的 lawarg 用户运行，未共享容器临时目录，依赖版本仍受影响。[XSLT](https://github.com/advisories/GHSA-pc63-qcmh-9cmg) · [SSE](https://github.com/advisories/GHSA-j9f9-w8pj-32f8) · [临时目录](https://github.com/advisories/GHSA-wwpq-f5c3-7hvx)
- Trivy 使用本地公告库复扫镜像。后端 Java 匹配同样的 2 严重与 1 高，Ubuntu glibc 包组 4 高。前端 Alpine 的 BusyBox 包组 3 高。PostgreSQL 镜像的 Go 公告位于启动所用的 gosu，1 严重、25 高，数据库服务包本身没有高或严重匹配。系统包目前仍在镜像中，扫描未断言这些路径全部不可达。
- 按暂存的完整交付源码运行 Trivy 密钥扫描，命中 0。待推送清单仅含源码、测试、配置与 Markdown，未包含课程资料原件、实际标注数据、测试状态、备份、密钥或依赖目录。

## 冻结版测试和构建

| 执行项 | PR #5 最终 HEAD | 冻结验收分支 |
| --- | --- | --- |
| Maven `clean package`（实际 PostgreSQL 集成测试） | 213 项通过，0 失败／错误／跳过，生产 JAR 成功 | 218 项通过，0 失败／错误／跳过，生产 JAR 成功 |
| Vitest 完整套件 | 33 个文件、158 项通过 | 33 个文件、158 项通过 |
| TypeScript 独立检查 | 通过 | 通过 |
| Vite 生产构建 | 通过 | 通过 |

按 Surefire XML 对照，PR #5 的 213 个测试标识全部保留，新增指南草稿授权 1 项、逆序切割 2 项、教学权限及笔记来源 2 项。前端按 JSON 报告的文件、完整测试名称和出现次数核对，158 次执行完全对应。两次 Maven 均实际运行 V5 多 ACTIVE 回退和历史有效性歧义阻断用例。预期迁移失败在 PostgreSQL 事务中回滚，用例均通过。

## 冻结版干净环境安装

从 PR #5 的 Git archive 导出源码。在无 `.env`、`.tools`、`node_modules` 和 `target` 的目录用全新的 npm 和 Maven 缓存运行 `scripts/setup.ps1 -Mode local`。脚本下载并校验 Maven 3.9.9，`npm ci` 及 Maven `test-compile` 成功。本次隔离范围为源码目录和依赖缓存，使用本机已有的 Java、Node 与 Docker Engine。

## 冻结版 Docker 部署及恢复

- Docker Linux Engine 29.9.3 与 Compose 5.7.0。PR #5 与冻结版各用独立项目、回环端口和命名卷部署 PostgreSQL、后端、Nginx。两版的全新数据库均完成 V1～V12，真实 API 经 Nginx 走通正式裁定、DEMO 审核发布、教学提交、教师汇总和成果下载。冻结版生产镜像使用 Nginx 1.30.9。
- 两版均执行 `scripts/verify-api-flows.py --browser-url … --benchmark --isolated-test-approval`。Chromium 验证了 Unicode 原文对齐及替换切割、教学 v1/v2 历史反馈、教师汇总、成果失效与替代链、指南启用及旧任务的 15 类标签。三作者来源选择、草稿未保存保护及指南并发启用另由既有套件验证，见覆盖表。
- 两版分别抽检 1920×1080、1440×900、1366×768、1024×768 和 390×844，每档查看登录、工作台、裁定、成果、教师活动和学生试标，共 30 个页面状态／版。样本最低可见常规字号 14px，整页横向溢出和页面脚本错误均为 0，390×844 真实表单登录返回 200 并跳转首页。图内标签与屏幕阅读辅助文字不计入常规字号。
- 停止 PR #5 合成数据库与应用后，冷备 PostgreSQL 数据卷和文件卷，确认备份中无 `postmaster.pid` 并记录两份 tar 的 SHA-256。各自恢复到新命名卷并启动另一 Compose 实例。`--recover-state` 回读正式和 DEMO 的两份有效最终版，校验快照、来源、决定标识、四份 JSON／SVG 下载文件的 SHA-256，以及教学汇总。恢复复验通过。
- 干净安装、完整测试、镜像扫描、基准和迁移证据保存在本轮本地验收目录。测试中的合成口令、文件和数据库卷均未纳入提交。

## 冻结版性能采样

PR #5 通过本机 Nginx 反向代理实测三档。两个并发写均产生 200 和 412，每档读取 20 次。正式负载、阈值和 RPO／RTO 待确认。

| 正文码点 | 片段 | 关系 / 深度 | 保存 ms | 读取 P95 ms |
| ---: | ---: | ---: | ---: | ---: |
| 2,000 | 50 | 30 / 5 | 140.62 | 132.30 |
| 10,000 | 200 | 150 / 20 | 251.77 | 275.59 |
| 50,000 | 500 | 300 / 80 | 277.11 | 427.23 |

恢复实例在回读完成后的单次 Docker 采样为后端 261.1 MiB／3.81% CPU、PostgreSQL 37.3 MiB／0.03% CPU、Nginx 11.11 MiB／0.00% CPU。该样本是恢复后读数，未测得这轮 PR #5 各负载档位的资源峰值。

冻结版 Docker 的完整 API／浏览器同次测得读取 P95 为 67.64／136.07／199.10 ms。随后在同一实例重跑规模矩阵，同步记录 3 次资源样本。采样最大值分别为后端 322.8 MiB／57.82% CPU、PostgreSQL 76.34 MiB／43.39% CPU、Nginx 13.2 MiB／3.03% CPU。该次读取 P95 为 58.55／42.02／67.58 ms。这些样本反映本机进程状态，正式性能和资源上限仍待确认。

## 冻结版依赖安全核查

| 范围 | PR #5 最终 HEAD | 冻结版复扫 |
| --- | --- | --- |
| npm 运行依赖 | 2 个高危受影响包，Vue 与同源的 `@vue/server-renderer` | 0 个公告匹配，Vue 更新至 3.5.47 |
| npm 全量 | 13 个包，2 严重／3 高危／8 中危 | 11 个开发依赖包，2 严重／1 高危／8 中危 |
| Maven，GitHub 已审公告按解析版本核对 | 100 个依赖，65 个编译或运行依赖，9 严重及 29 高危运行相关匹配 | 99 个依赖，64 个编译或运行依赖，剩余 2 严重及 1 高危运行相关匹配。两次均无查询错误 |
| Trivy 后端镜像，严重／高危匹配 | Java 9／29，Ubuntu 0／4 | Java 2／1，Ubuntu 0／4 |
| Trivy 前端镜像，严重／高危匹配 | Alpine 3.21.3 为 3／77 | Alpine 3.24.4 为 0／3 |
| Trivy PostgreSQL 镜像，严重／高危匹配 | 镜像内 `gosu` 的 Go 标准库为 1／25 | 同一 PostgreSQL 16 镜像 |

在现有版本线修补 Tomcat 10.1.63、Jackson 2.18.11、pgjdbc 42.7.12 和 Spring Framework 6.2.19，更新 Vue 运行依赖，并将前端基础镜像从已停止维护的 Nginx 1.27 Alpine 系列改为 1.30 Alpine。后端 Java 剩余严重公告涉及 Spring MVC 的 XSLT 视图及 SSE 片段渲染，项目源码未发现对应入口。Spring Boot 本地临时目录公告、镜像系统包及 PostgreSQL `gosu` 仍有匹配。开发依赖公告继续记录，生产前端交付为 Nginx 静态文件。公告匹配和适用性分别核查，发布环境的剩余风险仍需确认。[Vue 公告](https://github.com/advisories/GHSA-g2v6-rqmx-r4w6) · [XSLT 公告](https://github.com/advisories/GHSA-pc63-qcmh-9cmg) · [SSE 公告](https://github.com/advisories/GHSA-j9f9-w8pj-32f8) · [Spring Boot 公告](https://github.com/advisories/GHSA-wwpq-f5c3-7hvx)

## 冻结修补历史记录

- 指南管理员拥有 DRAFT 列表与直读权限。普通登录用户不可列出草稿，直读返回 404，历史发布版可查。
- 个人提案和统一切割按 Unicode 原文码点区间顺序分配展示序号、生成内容摘要并持久化。逆序输入已有真实 HTTP 回归。
- 负责教师仍可预览本人活动，写入试标须具备学员资格。累计提交按活动成员历史计数，教学笔记反馈引用须属于该活动，错误引用返回 422。
- 已定位的设计差异逐条列于覆盖表。主要包括旧接口条件头与分页、文书候选和来源登记、旧教学建课 API、DEMO 数据结构、关系分析提示、教师笔记界面溯源与导出脱敏范围。
- 正式候选公式的细则与缺失边界策略、多人聚合、结构化一致性周期口径、教学总评权重及反馈时机、指南示例歧义和正式性能阈值继续按 TBD 管理。合成验收库的批准仅用于测试。
- 页面、组件和样式源文件保持原内容。依赖修补、后端与回归测试、验收文档组成此次冻结交付。
