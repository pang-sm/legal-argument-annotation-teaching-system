# Codex 独立需求与实现审计

审计日期：2026-12-09。审计基线：`c094ad803ba56db06b9381ddf021b7749e66dd74`，分支 `feat/codex-engineering-hardening`。本报告直接读取原始材料和代码形成，没有采用其他模型报告的结论。审计过程中前后端代理并行修复；下列矩阵首先记录基线，末节单独记录经再次核对的变化。存在代码和测试不等于完整需求通过。

## 资料与判定边界

|资料|本次用途与冲突处理|
|---|---|
|作业6《完整需求规格说明文档》v1.2，2026-11-06|SF-01～12、FR-001～085、PERF/QR/TBD基线；优先采用定义性业务规则。|
|作业5《完整用例文档》|35项用例，以下始终称 **S-UC**。|
|《法律论证标注与教学支持系统_完整用例文档》|36项用例，以下始终称 **U-UC**；编号和粒度与S-UC不同，不合并计数。|
|v1.2《中文裁判文书说理部分法律论证结构标注与图示指南（修订版）》|§2～6、§8的文本边界、标签、关系、图示和质量规则优先；GM-C不进入修订字典。|
|作业7完整设计DOCX及 `_修订工作/revision_content.md`|对照模块、数据、API、版本链和操作流程。两份文件存在版本差异：DOCX多出后补验证行，Markdown仍是`@IT_TABLE`占位；本轮按用户明确指定仅审核IT-01～10，不把额外行扩成已批准验收项。ADR-07亦存在“任意独立教学结构”与“固定已发布DEMO来源”的差异，须负责人明确最终设计基线。|
|`../作业/作业2原型/LegalAnnotationPrototype` 的README、DELIVERY_REPORT、js与页面|只用于交互对照。原型自己声明localStorage、文件名模拟导入、无自动差异/一致率、无Excel/PNG；这些原型PASS不能证明当前服务端正确。README开头“取消学生角色”与后续六角色表自相矛盾，采用需求中独立学生角色。|
|《裁判文书标记需求_按阶段组织》《法律论证模型教学辅助模块系统的ERD构建》与系统用例描述|补充业务阶段/教学实体；旧标签和格式扩展不覆盖修订指南与FR基线。|

原始材料另有明确冲突：S-UC15业务规则写“切割差异度不超过10%”，修订指南§3与FR073写“一致性超过80%”。本次采用修订指南的严格`>0.80`，不将两者混写成同一阈值。设计§4.5.4把M类型对应定义为提示，因此本报告对M指出的是提示覆盖不足，不主张将“典型/通常”自动升级为硬性拒绝。

两套用例还存在范围差异：U-UC11含批量导入，U-UC31含删除活动并保留试标，U-UC33含自主练习和重新试标，U-UC34含至少5个要素、一级正确1分/二级错误0.5分；这些不能用S-UC对应主流程完成而抹去。当前分别无批量入口、无删除活动接口、无自主练习/重新试标、无最低5题及半分算法。新规格TBD-07尚待确认评分维度，故U-UC34的旧评分规则应单列待负责人确认，不擅自替换当前精确叶标签评分。

原始DOCX通过OOXML完整提取的文本位于本机临时目录 `本地临时测试目录`，不随仓库上传原始课程资料或裁判文书。本文只保留必要的需求摘述与代码定位。

状态含义：**正确**＝静态链条与现有针对性测试相符，仍以本次实际执行结果为准；**部分**＝主流程有实现但缺条件、入口或验证；**未实现**＝没有找到承诺能力的执行链；**设计不一致**＝存在实现但偏离指定设计；**潜在缺陷**＝可定位的风险路径，未一律声称已复现。P0为数据/权限完整性，P1为核心业务，P2为可用性/维护。矩阵中的测试是实际测试源码证据，不是本代理运行通过的声明。`—`表示未发现专项测试。

## 实现证据索引

下表的编号是后续逐项矩阵的引用，给出前端入口、实际API、业务与落库证据。路径均相对于本仓库。

|证据|前端入口/文件|API（均在`/api/v1`下）|业务实现与持久化|测试源码|
|---|---|---|---|---|
|E01|`/login` LoginView；HomeView；App；session store|`auth/register,login,logout,me`|IdentityService、SessionContextFilter；`user_account,role_grant,login_session`；BCrypt和会话摘要，逐请求加载真实角色|AuthPermissionIT|
|E02|`/admin/users` AdminUsersView；首页角色申请|`role-applications`、`admin/role-applications/{id}/decision`、`admin/users`及status/roles/password-reset|RoleAdministrationService、AccountAdministrationService；`role_application,role_grant,user_account`，撤销不删历史|AuthPermissionIT|
|E03|`/guide` GuideView；`/admin/guides` AdminGuidesView；工作台标签帮助|`guides, guides/active, guides/{id}`；`admin/guides`与activate|GuideService、GuideRuleSet；`guide_version,guide_entry,label_definition`；seed/guide-v1.2.json|RelationValidatorTest使用固定规则；指南导入完整性无专项IT|
|E04|`/documents` DocumentsView|`documents/import`、`documents/{id}/scopes`、`documents/mine`、`documents/{id}`|DocumentService、TXT/DOCX/PDF解析器、ReasonRangeDetector；`case_document,document_revision,reason_scope`及三类metadata子表、`file_object`|TaskCreationIT（TXT/DOCX/不支持格式）；PDF边界专项缺失|
|E05|DocumentsView创建；`/tasks` TaskListView|`tasks` GET/POST、`tasks/{id}`、PATCH members、demo/submit与review|TaskService、TaskViewService、TaskMemberService；`annotation_task,task_member`|TaskCreationIT、DemoReviewIT、AuthPermissionIT|
|E06|`/tasks/:id/workbench`切割；AdjudicationView统一；`/admin/metrics`|`segmentation-proposals/me` PUT/GET、submit、proposals、unified-segments、metrics、unified-segmentations；`admin/metric-definitions`|SegmentationService、MetricRepository；`segmentation_version,segment,segmentation_source,metric_definition,metric_record`|SegmentationRulesTest、SegmentationIT、CodePointsTest|
|E07|WorkbenchView要素/关系/图示|`tasks/{id}/drafts/me` PUT/GET；`submissions`；`snapshots`|AnnotationService、RelationValidator、ExpressionFormatter；`annotation_draft,annotation_snapshot,element_annotation,relation_expr,relation_argument,relation_root,operation_receipt,version_validity`|AnnotationIT、RelationValidatorTest、CrossTaskConstraintIT|
|E08|GraphCanvas、WorkbenchView、AdjudicationView、ResultView、DemoLearnView|草稿/裁定/结果响应中的graph、expressions；结果svg|GraphProjector、GraphLayout、SvgRenderer；由保存结构派生，不另存一套语义|GraphProjectorTest、SvgRendererTest、GraphCanvas.spec.ts|
|E09|`/tasks/:id/adjudication`|`comparisons`、`adjudication-draft`、`decisions`、`decisions/{id}/revoke`、`graph-confirmation`、`finalizations`|AdjudicationService、DifferenceEngine；`adjudication_draft,adjudication_decision,final_snapshot_decision`与FINAL快照|AdjudicationIT、DifferenceEngineTest、CrossTaskConstraintIT|
|E10|AdjudicationView疑难与专家意见|`review-issues`、`review-issues/{id}/opinion`|AdjudicationService；`review_issue`保存PENDING/RESOLVED及人工确认人、证据|AdjudicationIT.pendingReviewBlocksFinalConfirmation|
|E11|`/activities` ActivitiesView；`/activities/:id` ActivityView|`activities` GET/POST、detail、members、answer-keys及publish/current、notes、summary|TeachingService；`teaching_activity,activity_member,answer_key_version,answer_item,teaching_note`|TeachingIT（成员、教师隔离、未提交空分）；答案换版专项不足|
|E12|`/attempt/:id` AttemptView|`activities/{id}/attempts/me` GET/PUT、attempts/submit；`training-snapshots/{id}/feedback`|TeachingService、AnswerComparator；`training_attempt,training_snapshot,training_feedback`，与正式快照分表|TeachingIT、AnswerComparatorTest|
|E13|`/tasks/:id/result` ResultView；`/demo` DemoLearnView|`results/{snapshotId}`、json/svg、exports、`files/{id}/download`|ExportService、FileStorage、ExportFailureRecorder；`export_record,file_object`，从Snapshot读取|ExportIT、SvgRendererTest|

## SF-01～SF-12 汇总

|系统特性|基线结论|关键差距|优先级|
|---|---|---|---|
|SF-01 账号角色|部分/潜在缺陷|任务主链角色与归属双查；教学历史归属路径未全面复查撤销后的角色，文书范围引用缺owner校验。|P0|
|SF-02 指南|部分|标签/章节基本准确；seed是摘要，§7替换成虚构简例；导入仅JSON登记且校验仅非空，通用指南页只读active。|P1|
|SF-03 文书任务|部分/潜在缺陷|真实解析和三类元数据有实现；现有文书重开建任务、任务后改成员缺前端入口，跨owner范围风险。|P0/P1|
|SF-04 切割统一|部分|覆盖/版本/>80%链存在；已提交错误提案不可回改，人工反馈闭环缺失；规则语义由人确认。|P1|
|SF-05 要素|正确（静态主链）|15个叶标签互斥保存；完整定义与示例覆盖仍需指南维护。|P2|
|SF-06 关系|部分|方向/嵌套可保存；等价重复只警告、匹配校验不全、I最大序号代表未执行。|P1|
|SF-07 图示提交|部分/潜在缺陷|图示投影有专项测试；保存请求版本未完整核验、提交幂等与新切割竞态需进一步验证。|P0|
|SF-08 比较裁定|部分/潜在缺陷|真实提交和差异引擎存在；旧切割决定物化、撤销后图确认、未解析重标依赖需修复核验。|P0|
|SF-09 专家追踪|部分|人工意见存证且阻断未处理问题；没有专家身份认证（不把记录人当真正专家）；端到端修订链不完整。|P1|
|SF-10 教学活动|部分/设计不一致|创建/成员/笔记有实现；教学来源设计版本不一致、角色撤销绕过、教师仅可选学生。|P0/P1|
|SF-11 试标反馈|部分|独立与有限项评分存在；无嵌套编辑、反馈expected空、汇总未按答案版分组、换版并发不足。|P1|
|SF-12 成果导出|部分/潜在缺陷|JSON/SVG真实落文件；元数据与裁定溯源字段不全、历史/文件下载授权需复核。|P0/P1|

## FR-001～FR-085 逐项矩阵

“证据”列引用上表完整的前端/API/业务/持久化/测试链；结论是逐条核对后的范围判断，不把同模块其它测试算成本条完整验收。

|FR|要求摘要|证据|基线分类/优先级|核对结果及不足|
|---|---|---|---|---|
|FR-001|注册稳定ID、空角色、校验重复必填|E01|正确/P1|register校验字段并UUID，未默认授业务角色；并发重复异常映射仍需测试。|
|FR-002|凭据/状态登录真实角色|E01|正确/P1|BCrypt、ACTIVE检查、真实角色会话；AuthPermissionIT覆盖。|
|FR-003|退出不删历史|E01|正确/P2|revoke会话，未删除业务表；前端退出走服务端。|
|FR-004|只申请学生/标注员且防重复|E02|正确/P1|selfApplicable、已持有/待审检查；特权申请拒绝。|
|FR-005|管理员审批且不重复改变|E02|正确/P1|管理员控制器保护，条件更新PENDING，重复返回已决定状态。|
|FR-006|创建启停账号与授撤角色|E02|部分/P0|账号功能实现且保留历史；教学路径撤销后权限收回不完整，见A03。|
|FR-007|多角色与稳定归属|E01/E02/E07/E12|正确/P1|角色独立表、正式task×owner、教学activity×learner。|
|FR-008|展示角色不可成为授权来源|E01/E05|正确/P0|session服务端角色与TaskAccess，界面角色仅展示。|
|FR-009|正式任务角色+归属双查|E05/E07/E09|部分/P0|主链检查；文书/范围注入可绕过资源归属前提，见A01。|
|FR-010|教学教师/成员归属与隔离|E11/E12|部分/P0|其他教师拒绝；owner和member路径缺当前角色检查，见A03。|
|FR-011|明确拒绝且不泄露业务|E01/E05/E11|部分/P0|标准错误响应有code/requestId；未授权范围引用和导出历史路径需复核。|
|FR-012|完整指南章节/图示/示范及版本|E03/E08|部分/P1|摘要章节与图示说明有；§7非原指南13要素/10关系完整示范，不宣称全文展示。|
|FR-013|10基础标签及GM/SM子类解释入口|E03/E07|正确/P1|15叶标签由API加载，GM用子类，选中标签显示完整definition；无GM-C。|
|FR-014|五关系定义、方向、集合和嵌套|E03/E07|正确/P1|S/A/M有序，J/I规范键无序；指南页列嵌套范式。|
|FR-015|登记确认并在任务/导出留版|E03/E05/E13|部分/P1|任务/快照/导出保存guide ID；create可引用DRAFT指南，导入完整性不足。|
|FR-016|不识别/校验失败不启用|E03|部分/P1|事务失败保留旧active；但仅检查章节/标签非空，空缺字典仍能启用。|
|FR-017|公开标准答案与正式独立区隔离|E05/E07/E11|部分/P0|初始草稿为空、公开材料不能FORMAL；教学任意scope来源可泄露正式材料，见A02。|
|FR-018|原任务留原指南、不静默迁移|E03/E05/E07|正确/P1|固定guide_version_id，无自动替换旧任务标签。|
|FR-019|任务名/案例/指南/性质与唯一ID|E04/E05|部分/P1|新导入建任务完整；已有文书重新创建链缺前端入口，草稿指南可引用。|
|FR-020|三类裁判理由范围人工确认|E04|部分/P1|候选+人工码点确认；普通候选含“本院认为”而原文要求“之后”，需人工校正。|
|FR-021|无正文/范围/未解析不能正式|E04/E05|正确/P1|非空真实解析、reason_scope必需，无文件名模拟成功。|
|FR-022|来源、性质、公开答案不能盲标|E04/E05|部分/P1|kind/answer_public与文件保留；CaseDocument sourceNote=null，粘贴来源无明确录入。|
|FR-023|稳定ID成员与角色检查|E05|正确/P1|去重UUID、ACTIVE和角色、正式裁定者不得兼被比较标注员。|
|FR-024|正式至少两名、示范明确标识|E05|正确/P1|FORMAL校验2人，DEMO单人准备且需审核发布。|
|FR-025|按归属筛任务与真实进度|E05|正确/P1|TaskViewService只列授权任务，状态由服务查询。|
|FR-026|分开记录切割/个人提交/裁定/有效性|E05/E06/E07/E09|部分/P1|大部分状态派生；版本替换后裁定/历史状态仍有A05风险。|
|FR-027|缺关键字段不产部分任务|E04/E05|正确/P1|TaskService.create事务内校验后插入任务与成员；导入文书与任务是独立资源。|
|FR-028|连续原文与不重叠可溯源片段|E06|正确/P1|Unicode码点、segment.quote、连续覆盖检查，工作台原文分框。|
|FR-029|拆分合并、个人草稿|E06|部分/P1|未提交可拆合/保存；SUBMITTED即不可改，错误反馈修正没有退回机制。|
|FR-030|提交切割完整/连续/不重叠|E06|正确/P1|save与submit均validateCoverage；失败事务回滚。|
|FR-031|个人提案与统一分存、指定裁定者确认|E06|正确/P0|PROPOSAL/UNIFIED、source表，auth.requireTaskAdjudicator。|
|FR-032|未统一阻断要素/关系/正式提交|E07|正确/P1|草稿读取保存与提交均NO_UNIFIED_SEGMENTATION。|
|FR-033|修订类型互斥且合法子类|E03/E07|正确/P1|字典15叶标签，重复segment拒绝，提交全覆盖。语义判定由人完成。|
|FR-034|个人类型隔离、不互读覆盖|E07|正确/P0|own draft从会话owner取，PERSONAL只本人/指定裁定者可读。|
|FR-035|五类有序方向与无序重复语义|E07|部分/P1|canonical方向/集合正确；等价关系只警告，不阻止重复创建。|
|FR-036|有效切割命题引用且禁止重复|E07|部分/P1|外任务/非命题/失效提交拒绝；DUPLICATE_CANONICAL仍warn，见A06。|
|FR-037|嵌套关系与不可分层拒绝|E07/E08|部分/P1|引用、环、深度、共享子结构实现；不兼容的嵌套范式限制很宽，需逐例验收。|
|FR-038|同源表达式/矩形命题/关系节点|E08|正确/P1|formatter/projector从同一NormalizedRelations，特例投影有专项单测。|
|FR-039|图文双向定位、无关系空态|E08|部分/P2|GraphCanvas点击事件存在；选片段highlight参数与关系高亮共用，原文→图需UI核验。|
|FR-040|统一切割变更失效并阻提交/导出|E06/E07/E09/E13|部分/P0|invalidateDownstream存在；saveDraft未比较请求seg/guide，裁定物化旧决定风险见A04/A05。|
|FR-041|提交校验版本/引用/归属、不覆盖他人|E07|部分/P0|独立不可变快照、回执实现；新建草稿非零revision和版本忽略需修，重试跨切割语义需测。|
|FR-042|真实已提交才作裁定候选|E09|部分/P1|读取真实PERSONAL；多个历史提交/退出成员过滤和“最新有效每账号一份”未完整体现。|
|FR-043|比较切割并留来源/确认人时间|E06/E09|部分/P1|proposal列表有boundaries、统一source留痕；UI无完整提案正文逐行并排。|
|FR-044|采纳真实要素或合法重标且记理由|E09|部分/P0|决定有source/reason；历史旧切割决定重放和sourceItem与target不一致需核验。|
|FR-045|裁关系类型/方向/成员/嵌套|E09|部分/P0|采纳子树/重标JSON实现；依赖未解析时被静默丢弃，见A05。|
|FR-046|按最终有效结构复核图示|E08/E09|部分/P0|confirmGraph及FINAL生成；撤销分支未重置图确认，见A05。|
|FR-047|撤销调整留历史、不改个人快照|E09|部分/P0|追加REVOKE、previousDecisionId；物化/旧final失效正确性需补回归。|
|FR-048|待专家复核记录且不伪造专家决定|E10|正确/P1|PENDING阻断最终化，人工记录确认人和证据；不视为在线专家认证。|
|FR-049|最终与个人分开、统一版/每项来源|E07/E09/E13|部分/P1|分表source_kind、final_snapshot_decision；结果JSON没输出逐项decision链。|
|FR-050|失效切割/引用不可有效裁定|E09|部分/P0|ADOPT检查active/valid；历史决定materialize未过滤当前seg见A05。|
|FR-051|无提交/待裁定/专家复核真实待处理|E05/E09/E10|部分/P1|pending阻断、无提交不可final；历史多快照不等于双人，需成员独立性核对。|
|FR-052|教学活动名/案例/教师/范围不变正式任务|E11|正确/P1|独立teaching_activity，无自动FORMAL写入；来源设计差异见A02。|
|FR-053|本人教师维护合法学生|E11|部分/P0|owner归属和账号资格检查；撤教师角色仍可维护，前端无培训标注员候选。|
|FR-054|学生只看成员活动/本人状态|E11/E12|部分/P0|非成员拒绝；撤销学生角色未重新判资格，活动view向学生返回完整成员名单。|
|FR-055|指南+标准案例支持规则学习|E03/E08|部分/P1|DEMO学习页读已发布最终结构；seed仅虚构简例，不等于原指南完整逐步示范。|
|FR-056|学生/培训标注员独立要素关系草稿|E11/E12|部分/P1|activity×learner保存；API可接培训标注员但UI只选STUDENT；试标UI不能添加子关系。|
|FR-057|有效试标提交留状态答案、取消保草稿|E12|部分/P1|快照/状态保存；operationId未使用回执，空答案可提交；按钮称“确认提交”却没有预览/取消确认交互。取消指提交前放弃，不要求已提交后撤回接口。|
|FR-058|仅实际题目逐项评分/差异|E12|部分/P1|enabled元素/关系规范键比较有测试；BOUNDARY未实现但计分母，与“不计分”文案矛盾；成员并集可能误配，见A12。|
|FR-059|本人反馈和指南依据、不改正式|E12|部分/P1|guideRef/difference存在且独立表；expected字段恒为空，缺标准对照。|
|FR-060|本人活动状态与真实可比成绩|E11/E12|部分/P1|未提交null分数，summary真实提交；不同答案版本未分组，也无分项错误汇总。|
|FR-061|教师发现薄弱点另建针对练习|E11|部分/P2|可人工新建活动/笔记；summary仅总分，弱类型分析需逐条取反馈，UI不足。|
|FR-062|正式角色与教学资格分判、独立存储|E07/E11/E12|部分/P0|物理隔离成立；教学来源读取与撤销资格校验不完整。|
|FR-063|授权个人/最终结果且来源状态清楚|E07/E13|部分/P0|source_kind/owner与valid展示；exports列表/下载未检查快照所有权，见A08。|
|FR-064|JSON复原要素/关系/任务/来源/指南|E13|部分/P1|要素/args/roots可复原；缺显式taskId、裁定决定链和文书修订标识。|
|FR-065|SVG与结果页同结构|E08/E13|正确/P1|统一GraphProjector，SVG真实生成，不截取另一套图。|
|FR-066|导出前有效性/引用/切割/权限|E13|部分/P0|有效性与权限已有检查；validation.errors未计入valid，个人导出文件权限过宽。|
|FR-067|空关系JSON/无图提示/不支持格式明确|E13|正确/P1|空roots保留，SVG NO_GRAPH；Excel/PNG拒绝且不记伪成功。|
|FR-068|个人/最终/教学来源分明、不混标准答案|E07/E12/E13|正确/P1|sourceKind区分，正式JSON无教学答案字段。|
|FR-069|普通文书8项元数据|E04|正确/P1|CaseMetadata普通8字段、普通子表、DocumentsView分类型录入；值域/必填TBD。|
|FR-070|指导案例发布时间/类型/法条/要点等|E04|部分/P1|对应字段与子表存在；独立“案例类型”以documentType代表，来源说明输入缺失。|
|FR-071|参考案例入库号/类型/法条/要旨与来源|E04|部分/P1|参考字段与子表存在；原始来源sourceNote未录入。|
|FR-072|句号/分号→逗号同质、引号/过渡例外|E03/E06|部分/P1|seed说明准确，手工拆合可表达；UI只标点候选，语义/引号不自动验证，不冒充自动切割。|
|FR-073|两人一致>80%+明显错误反馈后统一|E06|部分/P1|严格>0.80与CONFIRMED门槛已写；seed必须PROPOSED待负责人，未提交修正闭环缺失。|
|FR-074|真实双人独立有效结果才完成|E05/E07/E09|部分/P1|成员2人门槛与distinct owner最终化检查存在；候选最新/现役/valid过滤需核对。|
|FR-075|先S再区分J/M，同步I/A|E03/E07|正确/P1|工作台阶段提示与指南一致；可人工重新分析，无不合理强制顺序。|
|FR-076|前提/子结论/结论不手填|E03/E07|正确/P2|无手填角色标签；未展示派生角色不违反“如需要”条件。|
|FR-077|匹配个别→一般对应与方向|E07|部分/P1|顺序保留但只对目标非一般warn，未提示源是否个别/合法组合。设计仅要求提示，不应擅自硬禁非典型匹配。|
|FR-078|A可指命题或S节点且保层级|E07/E08|正确/P1|A(p,S)结构和图指向support节点已有专项测试。|
|FR-079|I语义等同且最大序号代表|E03/E07/E08|部分/P1|说明准确，I无序；后续仍可引用小序号，未执行最大代表规则。|
|FR-080|自动/半自动边界/标签/方向差异|E06/E09|部分/P1|DifferenceEngine覆盖三类；统一前切割UI只列boundaries，整体差异呈现仍待UI验证。|
|FR-081|登记口径/真实结果及周期比较|E06|部分/P1|切割definition/record齐全；结构化一致指标/周期纵向比较无执行链。|
|FR-082|指南/个人/切割/裁定/疑难历史链|E03/E06/E07/E09/E10|部分/P1|快照和决定追加；切割DRAFT覆盖写、提交不可退回，指南来源文本只hash，疑难说明更新无完整历史。|
|FR-083|图/反馈不宣称法律正确|E03/E08/E12|正确/P1|输出结构/题目匹配，无判决法律正确性的自动结论；结构校验“通过”须避免歧义。|
|FR-084|教师整理疑难/校准且不擅改正式指南|E03/E11|正确/P2|DIFFICULT_ITEM/CALIBRATION_SUGGESTION独立teaching_note，不直接覆盖guide。|
|FR-085|输出文书类型/案件元数据/范围/片段/标签/关系/版次|E13|部分/P1|文书类型、范围、片段、标签、关系、指南已出；全部案件metadata缺失，脱敏状态未明确。|

## 作业5的35项用例（S-UC，独立逐项）

|S-UC|原文名称|证据|结论/关键不足|
|---|---|---|---|
|S-UC01|注册普通账号|E01|正确；稳定ID空角色。|
|S-UC02|登录系统|E01|正确；真实角色与多角色入口。|
|S-UC03|退出登录|E01|正确；结束会话保业务。|
|S-UC04|申请学生或标注员角色|E02|正确；审批前不授权。|
|S-UC05|审批角色申请|E02|正确；重复处理不重授。|
|S-UC06|管理账号与角色|E02/E11|部分；教学撤销权限路径见A03。|
|S-UC07|查阅标注指南|E03|部分；摘要/虚构标准简例不等于全文。|
|S-UC08|导入并确认指南版本|E03|部分；JSON结构登记，非原DOCX/PDF解析；完整性薄弱。|
|S-UC09|创建正式标注任务|E04/E05|部分；新导入主链，已有文书重用缺UI；scope归属风险。|
|S-UC10|确认案例及裁判理由范围|E04|部分；候选需人工修边界，owner校验缺失。|
|S-UC11|分配标注员与裁定者|E05|正确；稳定ID、2人、角色/冲突校验。|
|S-UC12|查看任务与进度|E05|正确；按归属真实阶段。|
|S-UC13|编制个人文本切割提案|E06|部分；手工拆合有，已提交无法按错误反馈重开。|
|S-UC14|提交个人切割提案|E06|正确；连续覆盖校验、独立存储。|
|S-UC15|确认任务级统一切割|E06|部分；口径PROPOSED须负责人确认，错误反馈闭环缺。|
|S-UC16|标注论证要素类型|E03/E07|正确；修订叶标签、互斥/独立保存。|
|S-UC17|标注法律论证关系|E07|部分；重复/M/I规则见A06。|
|S-UC18|查看并检查论证图示|E08|部分；图形规则有测试，双向定位需UI补验。|
|S-UC19|提交独立标注结果|E07|部分；提交快照有，保存版本/竞态见A04。|
|S-UC20|比较各标注员提交版本|E09|部分；真实差异，最新现役独立候选需核对。|
|S-UC21|裁定要素类型|E09|部分；旧切割决定隔离见A05。|
|S-UC22|裁定论证关系|E09|部分；未解析重标子关系不能静默遗漏。|
|S-UC23|复核最终论证图|E08/E09|部分；撤销后图确认失效需修。|
|S-UC24|调整或撤销裁定|E09|部分；历史有，状态重建需回归。|
|S-UC25|提请专家复核争议|E10|正确；待复核保留、人工意见有依据。|
|S-UC26|查看任务最终结果|E13|部分；来源版本有，逐项裁定链展示不足。|
|S-UC27|导出标注与论证图|E13|部分；真实JSON/SVG，但metadata与文件授权见A08。|
|S-UC28|创建教学活动|E11|部分；真实活动，来源设计需统一。|
|S-UC29|管理教学活动学生|E11|部分；教师撤销/培训候选入口不足。|
|S-UC30|查看本人参加的教学活动|E11|部分；活动归属有，撤销资格后仍可读。|
|S-UC31|学习指南与标准案例|E03/E08|部分；已发布DEMO可读，非原指南完整标准范例。|
|S-UC32|完成独立试标|E12|部分；UI只平面关系，API支持嵌套结构。|
|S-UC33|提交试标答案|E12|部分；快照与反馈有，回执/空提交/换版并发不足。|
|S-UC34|查看试标反馈|E12|部分；差异/指南有，expected为空。|
|S-UC35|查看学生试标情况|E11/E12|部分；未提交空分正确，分项错误/答案版分组缺。|

## 小组文档的36项用例（U-UC，独立逐项）

|U-UC|原文名称|证据|结论/与原文目标的差距|
|---|---|---|---|
|U-UC01|注册账号|E01|部分；该版本目标含“创建账号并建立会话”，当前注册后回登录，S-UC01并无自动会话要求。|
|U-UC02|登录系统|E01|正确；凭据与角色入口。|
|U-UC03|退出登录|E01|正确；会话结束、业务历史保留。|
|U-UC04|申请业务角色|E02|正确；仅学生/标注员。|
|U-UC05|管理用户账号|E02|正确；创建、启停、重置口令并撤会话。|
|U-UC06|审批角色申请|E02|正确；管理员批准/拒绝。|
|U-UC07|授予或撤销角色|E02/E11|部分；动态角色源正确，教学端仍绕过撤销。|
|U-UC08|查看标注指南|E03|部分；摘要而非完整标准案例。|
|U-UC09|导入标注指南版本|E03|部分；JSON登记/启用，语义与字典校验不足。|
|U-UC10|查询指南版本信息|E03/E05/E13|正确；版本列表、固定任务ID、导出guide ID/code。|
|U-UC11|导入裁判文书|E04|部分；真实单份TXT/DOCX/文本PDF，原文要求的批量无API/UI，PDF专项测试缺。|
|U-UC12|确认裁判理由范围|E04|部分；人工确认存在，其他创建者可引用revision风险。|
|U-UC13|创建标注任务|E04/E05|部分；原有文书再建缺入口，范围归属需修。|
|U-UC14|分配标注与裁定人员|E05|正确；账号/角色/独立性。|
|U-UC15|查看任务与进度|E05|正确；授权过滤与派生进度。|
|U-UC16|调整任务人员|E05|部分；PATCH members真实存在且留ended_at历史，但TaskListView无调整入口。|
|U-UC17|提交文本切割提案|E06|部分；覆盖/提交有，错误反馈不可修订。|
|U-UC18|确认任务级统一切割|E06|部分；>80%执行依赖负责人确认口径，UI四原则和修正闭环不足。|
|U-UC19|标注命题要素|E03/E07|正确；兼含非命题与合法子类。|
|U-UC20|标注论证关系|E07|部分；M/I和等价重复规则缺。|
|U-UC21|复核论证图示|E08|部分；同源结构、规范符号，定位需UI验证。|
|U-UC22|提交标注结果|E07|部分；不可变快照，保存版本链需修复。|
|U-UC23|查看不同标注员结果|E09|部分；实际提交并排，候选去重/有效性待补。|
|U-UC24|裁定命题标注|E09|部分；ADOPT/RELABEL存在，旧切割决定隔离不足。|
|U-UC25|裁定关系标注|E09|部分；真实子树，重标依赖失败处理不足。|
|U-UC26|裁定论证图示|E09|部分；graph-confirmation实现，撤销后重审缺陷。|
|U-UC27|撤销或调整裁定|E09|部分；REVOKE不删个人；图确认和旧final状态需核验。|
|U-UC28|查看最终结果|E13|部分；最终/个人可选，裁定溯源展示不足。|
|U-UC29|导出标注结果|E13|部分；JSON/SVG真实，Excel/PNG明确未实现，metadata/文件授权不足。|
|U-UC30|创建教学活动|E11|部分；活动/教师/案例真实，来源设计待统一。|
|U-UC31|管理教学活动学生|E11|部分；归属有、当前角色复查缺；原文删除活动/保留试标的API与UI未实现。|
|U-UC32|学习标准案例|E03/E08|部分；DEMO整页展示，原文“分步学习”与原标准案例覆盖有限。|
|U-UC33|独立试标|E12|部分；草稿隔离；嵌套编辑、标注员入课UI、自主练习、重新试标未实现。|
|U-UC34|提交试标结果|E12|部分；真实保存评分；原文至少5题与一级/二级半分未实现且与TBD-07需确认，回执/空提交/BOUNDARY计分缺陷另见A07/A12。|
|U-UC35|查看试标反馈|E12|部分；标准expected为空，仅差异与规则引用。|
|U-UC36|查看学生学习情况|E11/E12|部分；真实状态总分，分项错误/答案版比较不足。|

## 修订指南逐项核对

### 要素与释义

|原指南规则|seed/后端|前端字典/交互|结论|
|---|---|---|---|
|IS法院对争议的概括，非一方主张|non-proposition正文及IS.definition一致|GuideView字典与Workbench labelHelp读取API|正确；不自动推断语义。|
|AS法院对主张的态度；SS最后整体总结|各自独立叶标签、proposition=false|非命题区可选、完整解释|正确。|
|JG总结后判决依据；JD最终裁判决定；Non-O其它|对应释义与baseType NON_O仅内部编码不同|标签仍为`Non-O`|正确，非命题禁止用于关系参数。|
|SF个案事实；GF不含法律领域的可重复经验|proposition节与叶定义一致|从固定任务guide加载|正确。|
|SM相关主体法律意义评价，含合同特殊类|SM及SM-C均baseType=SM；没有GM-C|普通SM/SM-C分别可选|正确。|
|GM为规范基础，必须细分五类|GM-L/I/U/M/O；未提供裸GM叶标签|全部五类均有解释|正确。|
|GM-L直接引用或完全转述，改动理解属GM-I|gm-subtypes正文完整；叶definition是短释义|选中只看短definition，读完整节可知区别|部分；“司法解释属于条文”在正文而非GM-I短定义。|
|GM-U习惯行业惯例、GM-M道德价值、GM-O含非法源文件|定义一致|可查完整节|正确。|
|优先匹配、不重复、文本显性，不推测来源|label-principles准确；每segment仅一标签|提示优先匹配|结构互斥正确；法律语义仍由人判断。|
|案件信息不是要素类型|metadata分三子表不进labels|DocumentsView分类型输入|正确；导出未带metadata为FR085差距。|

### 文本边界、关系与嵌套

|原指南规则|实现/测试证据|结论|
|---|---|---|
|普通“本院认为”之后至“判决如下”所在句之前；指导/参考明确裁判理由部分|ReasonRangeDetector、confirmScope、CodePoints；TaskCreationIT|部分：候选普通start落在标记开头；人工可校正，后端未硬判语义。边界候选并非已确认正文。|
|句号/分号第一次切割，再查逗号同质/论证；引号整体、非论证一般句号（JG/AS例外）；过渡语并后续|seed granularity逐项准确；Workbench手工标点拆合；validateCoverage只验证位置|部分：没有自动语义切割承诺；无任意位置拆分UI，已提交错误反馈不可重开。|
|支持S支持者→被支持者、直接性|ordered=true，formatter/projector；RelationValidatorTest/GraphProjectorTest|方向正确；直接性靠人工，未自动验证传递冗余。|
|反对A有向，可攻击命题或S关系|NodeArg与A投影；attackOnSupportPointsToSupportNode|正确主范式；攻击非S仅警告，指南示例边界须维护者决定。|
|组合J至少2成员、缺一不可、序号升序无向|参数数量/重复member、无序canonical、plus节点|部分：集合等价正确，存储args仍原顺序；缺一不可不可由结构自动证明。|
|匹配M个别判断→一般判断，典型SF→GM|有序canonical，目标类型警告；M(J)投影合并plus|部分：源类型与嵌套组合成员提示不足；按设计提示非典型类型组合，仍由人工判断，不自动把非典型结构认定非法。|
|同一I几乎完全相同，非具体化；后续用最大序号代表|GuideView/seed说明准确、I集合；GraphProjector身份节点|部分：没有后续代表替换/限制/警告；语义同一不应由程序无依据宣称。|
|M(J(...),pg)|GraphProjectorTest.matchOverJointMergesIntoOnePlusNode|结构保层级，图示合并一plus符合§6.3.1。|
|J(M(...),M(...))|GraphProjectorTest.jointOfTwoMatchesKeepsBothRelationNodes|匹配节点分别保留，外plus连接关系节点。|
|S(J(...),pj)|递归表达/GraphProjector|主链存在，缺此范式独立断言及复杂共享子图回归。|
|S(M(...),pj)、S(M(J(...),pg),pj)|supportOverMatchStartsFromMatchedGeneralProposition|前者支持从被匹配一般命题引出；复合多层需更强断言。|
|A(po,S(pi,pj))与多层嵌套|引用环/自引用/深度限制；attackOnSupport测试|攻击support节点正确；深度先递归计算后限额，极深输入资源风险仍需测试。|
|矩形命题不表达类型；S实心/A空心/J&M带+；I框内/|GraphCanvas/SvgRenderer符号测试，GraphProjector用P序号|正确；结果与导出共用投影。|
|指南§7原标准案例和R1命名、P13分类争议|seed `demo-case`替换为虚构简述|未覆盖原标准案例，不擅改原示例；不得以虚构简例冒充完整指南标准答案。TBD-02仍待维护者。|
|双人独立、训练→试标→正式→复核；切割严格>80%|TaskService/SegmentationService/AdjudicationService|部分：人/版本门槛存在；错误反馈、周期结构一致指标不完整。种子口径为PROPOSED，未经负责人确认不能用作正式通过证据。|

## 设计IT-01～IT-10 与非功能检查

|设计场景|现有证据|本次判定与缺失|
|---|---|---|
|IT-01 双人切割、未确认/0.80/>0.80|SegmentationIT、SegmentationRulesTest|测试源码覆盖关键门槛；不等于业务公式已获确认。四原则仅自由reason，错误返修缺。|
|IT-02 反向A、交换J、多层M/J/S|RelationValidatorTest、GraphProjectorTest、ExportIT|单元覆盖方向/集合/图示；尚缺UI构造全范式→刷新→JSON往返整链证据。|
|IT-03 两人并行保存/换切割/同账号CAS|AnnotationIT.concurrentSavesOnSameRevisionAllowExactlyOneWinner|仅同账号并发单场景。任务锁当前FOR UPDATE序列化，无两人共享锁/换切割竞态完整测试；不得声称全场景已验。|
|IT-04 响应丢失原键重试|AnnotationIT.submissionIsIdempotentAndConflictingReuseIsRejected|正式提交有回执；统一切割/教学submit的operationId未全面落回执，整个系统幂等不完整。|
|IT-05 采纳/撤销/专家待复核|AdjudicationIT|主流程覆盖；旧切割重放、撤销后图确认、重标依赖未解析仍需专项回归。|
|IT-06 他人任务/活动/提交前答案|AuthPermissionIT、TeachingIT、CrossTaskConstraintIT|核心拒绝已有测试；文书owner、角色撤销、个人导出文件、FORMAL scope教学引用未覆盖。|
|IT-07 有限题目与未提交成员|TeachingIT、AnswerComparatorTest|有限项/未提交null正确；换答案版后未按同版分组，跨版可比性未验。|
|IT-08 空关系/失效/不支持格式导出|ExportIT|已有针对性测试；metadata/溯源完整性、损坏关系、下载越权需补验。|
|IT-09 备份恢复/抽查成果链|未发现恢复脚本或恢复演练测试|未实现/未验证。不能用数据库正常启动代替恢复验证。|
|IT-10 正文/关系/深度/并发规模|节点/深度实现限额，测试仅深度边界|没有P95/资源使用/规模基准产物。建议2秒仍非批准SLA。|

PERF-01/02/04未有完整基准；PERF-03双人下界实现。QR-01/02有事务与失效模型但A04/A05/A08仍影响正确性。QR-03选标签帮助可用，错误结构响应给path；QR-04有文字状态。QR-05/06存在服务端可信会话，但A01/A03/A08仍需补齐。QR-07/08固定指南与独立教学表存在，旧决定/答案版追踪不足。QR-09本文提供逐项追踪，QR-10继续保留TBD，未把公式/SLA/容量擅自写为已批准。

设计还承诺任务分页、图摘要缓存、解析资源限额、迁移建议、JSON/SVG策略导出器。当前任务列表整体读取，GraphProjector每次投影；ExportService内部format分支而非ResultExporter策略；没有完整迁移建议接口和备份恢复流程。这些分别归为性能/设计不一致或未实现，不因分层目录相似就判设计全部落地。

## 具体问题与修前证据

|问题|优先级|基线定位/可验证路径|影响与建议|
|---|---|---|---|
|A01 文书范围/任务引用缺资源归属|P0|DocumentService.confirmScope只requireCreatorRole，findRevision后无createdBy检查；TaskService.create直接scopeContext|创建者B持A的revisionId可确认范围，再建自己的任务读取A正文。应统一文书/范围授权，补跨owner HTTP测试。|
|A02 教学来源与设计基线分歧|P0/P1|TeachingService.create接受任意scopeId/guide/plan；无PublishedDemoReader/发布快照绑定|如果按DOCX v2，必须拒绝FORMAL/未发布DEMO、固定发布版；如果按修订Markdown，应至少验证scope授权。两者均不应允许猜ID读私有原文。|
|A03 教学角色撤销后仍可操作|P0|view、requireTeacherOwns、requireLearner、feedback按teacherId/activeMember，不复查当前TEACHER/STUDENT/ANNOTATOR|撤角色保历史正确，但不能继续业务写入/读取；补教师/学生撤销后的旧活动请求测试。|
|A04 草稿请求版本被忽略|P0|AnnotationService.saveDraft接收segVersionId/guideVersionId却用ctx版本写入；初次insert不检查expectedRevision=0|客户端旧切割标签可能被重新绑定新版本（空/部分引用尤甚）；应先核对请求依据和CAS，失败不覆盖。|
|A05 裁定物化与最终有效性风险|P0|materialize遍历repository.decisions(taskId)，未按activeSeg筛；REVOKE分支continue未graphConfirmed=false；pendingRelabels剩余被忽略|换切割后可混旧决定；撤销后可能保留图复核；未解析重标被静默遗漏。补旧/新切割决定隔离、撤销重审、依赖失效阻断测试。|
|A06 关系业务约束不完整|P1|RelationValidator canonical重复仅warn；M仅目标warn；没有I代表执行|FR036明确禁止重复有效关系；M按设计只需非典型类型提示，源/组合提示不足；I需后续最大序号代表。保留方向/集合不能代替这些业务项。|
|A07 教学反馈/成绩版次/编辑不足|P1|feedback expected恒空；SummaryRow无answerKeyId/version；AttemptView.addRelation只segment成员；submitAttempt忽略operationId|缺标准对照、跨版误比较、不能UI完成嵌套、丢响应重试结果不稳定。补端到端嵌套和换版测试。|
|A08 导出完整性和文件授权|P0/P1|buildJson无metadata/明确taskId/decision链；result.valid不含validation.ok；downloadFile仅requireTaskRead，records返回全任务导出|同任务标注员可能拿到另一人个人导出，创建者亦可通过fileId绕过个人快照限制；每次下载应复用snapshot级授权与有效性。|
|A09 指南导入校验/阅读历史版|P1|GuideService.activate只count>0；register无完整15标签及proposition/baseType一致校验；GuideView固定guides/active|可启用不完整规则；工作台跳指南可能看到新active解释而非任务固定版。补完整性和历史版导航。|
|A10 切割返修及历史|P1|saveProposal对SUBMITTED永久拒绝；提交前删除重建segments；无退回/新提案修订入口|指南明确明显错误反馈修改；当前只能在未提交前修订，缺返修和每版草稿历史。|
|A11 任务人员/已有文书复用UI|P1|后端PATCH members存在，TaskListView无调用；documents/mine/detail存在但DocumentsView未完整重用|U-UC16仅API实现；已导入文书下次需要重复导入才能建任务。应提供具体管理入口。|
|A12 未实现评分维度计分母、成员比较可能误配|P1|AnswerComparator.compare先comparable++，BOUNDARY落default仍计分母，尽管difference说不计分；RELATION_MEMBER合并所有同kind成员|边界题无法作答却影响成绩。J(P1,P2)+J(P3,P4)可能误满足要求成员P1/P3的单题；应明确每题关联关系，按单一关系比较，未实现维度拒绝配置或确实排除分母。|

## 本次修复后的复核记录

本代理仅写本报告，不修改源码、不提交、不推送；其他代理的未提交文件保留。以上A01～A12首先是修前审计证据，不代表每项都在本轮范围内修复。主代理完成并行修改后，应在此追加真实复核结果（文件、测试命令、通过数/失败原因），逐项明确已修/剩余，不以“测试全绿”替代85条业务验收。

本报告的自检：已用PowerShell正则和编号集合校验，85个FR行无缺号/重复，12个SF行、35个S-UC行、36个U-UC行、10个IT行均独立列出且完整；文档行末空白检查通过。测试执行汇总以主代理本轮终端输出为准；本文没有引用历史测试报告冒充新运行结果。

### 主代理最终复核（修后状态）

|问题|本轮状态|修后证据/仍需处理|
|---|---|---|
|A01|已修|文书路径、修订owner、scope所属创建者在服务端验证；BackendHardeningIT覆盖另一创建者和错配路由。|
|A02|部分修复，设计边界待确认|拒绝读取其他创建者私有scope；保留公开或本人素材接口。未把两份设计的来源差异擅自解释成已统一，未强制所有教学材料必须来自已发布DEMO。|
|A03|已修角色检查|教师、学生、培训标注员按当前角色与成员资格核验；任务标注员、裁定者和创建者同样不能只凭旧归属继续业务访问。|
|A04|已修|显式seg/guide依据冲突409，首次保存非零revision409，既有草稿CAS保留；stale草稿经明确建立新草稿入口，不自动重绑旧标签。|
|A05|核心缺陷已修|物化仅回放当前切割、非法重标422、未解析依赖阻断、撤销需重新图确认、清除失效最终指针。跨决定复杂子树的规范合并仍需更多样例验证。|
|A06|部分修复|重复有效根关系拒绝；I视觉共框及最大序号代表、嵌套组合/匹配缺失端点已修，DAG/深度加资源保护。M非典型源类型提示、编辑时I后续引用规范化仍未穷尽。|
|A07|部分修复|教学首次并发锁、提交确认、错误处理、分母及单关系成员比较已修；教学嵌套编辑、完整expected对照、跨答案版汇总维度与提交operationId回执仍有缺口。|
|A08|安全缺陷已修，导出字段仍部分|下载/记录采用快照授权，validation失败不标有效；JSON仍未完整输出案件metadata、文书修订依据和逐条裁定链，不能判FR085全通过。恢复演练另实际核对数据库中的来源决定及导出摘要。|
|A09|保留缺口|本轮未改写seed；当前15叶标签齐全且SM-C可用。指南版本注册/启用的完整性约束、工作台跳转固定历史指南仍需后续完善。|
|A10|保留缺口|提交提案只读是原服务规则；缺返修/新提案修订与历史迁移建议，没有伪造返修按钮。|
|A11|保留缺口|后端人员调整API存在，UI仍缺；已有文书复用入口仍不完整。|
|A12|已修|未实现维度不计入分母；成员需在一条候选关系内同时满足；AnswerComparatorTest新增正反例，不引入未确认权重。|

另修复：普通学生看不到已发布DEMO；关系空节点500；差异重复匹配；图边几何；健康假UP；固定端口误停/PS5.1多进程JSON；依赖失败误报；源码ZIP泄漏本地文件；V1旧裁定顺序升级风险与有效性历史可篡改。修复与测试逐条见codex-fix-log.md。

需求矩阵是修前逐项证据，以上表格是修后差异，二者应一起阅读。全部功能未实现不等于工程修复失败，但不能用工程回归通过宣称所有需求已交付。实际完整测试/独立部署/IT-09/IT-10及Git交付以本轮测试报告和发布检查清单为准。
