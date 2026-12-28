# REST 接口参考

## 最终核心业务接口

| 接口（前缀 `/api/v1`） | 权限、版本与结果 |
| --- | --- |
| `GET /tasks/{id}/comparison-rounds` | 指定裁定者读取候选、当前轮、历史轮和源状态，响应包含 `taskRevision`。候选投影禁止缓存，以反映独立新提交。 |
| `POST /tasks/{id}/comparison-rounds` | 指定裁定者以 `If-Match`、`Idempotency-Key` 和明确确认的 `snapshotIds` 冻结。版本过期 412。集合含不合格来源或不足两名作者时拒绝。相同键与载荷回放原轮及原任务 ETag。正文版本与操作键字段返回 400。 |
| `POST /tasks/{id}/comparisons` | FORMAL 默认读取当前冻结轮。显式传快照列表用于只读核对。写入裁定仍受当前轮限制。DEMO 保留单人准备。 |
| `POST /tasks/{id}/snapshots/{snapshotId}/withdrawal` | 有资格的本人撤回个人作品，或指定裁定者明确判定来源失效。`reason` 必填。发送任务 `If-Match` 与 `Idempotency-Key`。成功 204 及新任务 ETag，同键同请求回放，相关最终版进入历史并停止新导出、下载失效来源的文件。 |
| `POST /tasks/{id}/decisions` | 正式决定绑定当前比较轮和草稿依据。关系 `EXCLUDE` 要求规范目标键、来源快照、根节点和理由。`KEEP_CURRENT` 要求轮次登记的基准最终版及同上下文根。图示与最终确认校验必要关系目标及待复核事项。 |
| `GET /tasks/{id}/segmentation-migration-advice?oldSegVersionId=&newSegVersionId=` | 按任务处理权限读两个统一版的区间建议。返回重叠码点、双向覆盖率、IoU、多对多标志和无匹配；需要跨文本对齐时返回 `NEEDS_ALIGNMENT`。 |
| `POST /admin/metric-definitions/{id}/confirm` | 管理员登记已取得的书面依据 `approvalEvidence`、批准人 `approvedBy` 和日期 `approvedOn`。历史无依据的确认状态不能用于新正式统一。 |
| `POST /tasks/{id}/metrics` | 指定裁定者登记真实提案。保存输入、逐对证据、均值、最低值和批准依据。 |
| `POST /tasks/{id}/unified-segmentations` | 以任务修订的 `If-Match` 确认。正式任务关联已登记指标及一致提案，精确比较严格大于 0.80。多人聚合政策待批准时返回 409。DEMO 人工统一豁免指标。 |
| `POST /activities`、`GET /activities/{id}/answer-keys` | 新活动必须引用已发布 DEMO 的 `demoSnapshotId`，并携带 `Idempotency-Key`。服务器根据发布版固定任务、切割、范围与指南。兼容读取已创建的活动。 |
| `POST /tasks/{id}/exports` | 当前有效快照才生成新文件。JSON 及带图的 SVG 绑定比较轮；包含私人来源的版本按裁定权限下载。标准幂等键可回放导出回执。 |

课程交付按设计 v2 §6 对应 API 编号核对，差异和实际测试见[设计符合性报告](final-design-compliance-report.md)。下方旧路径供查阅既有客户端，写入时以课程交付契约为准。

前缀 `/api/v1`，UTF-8 JSON，同源 Cookie 会话。写请求携带 `X-XSRF-TOKEN`，登录和注册除外。

## 条件、回执与分页

- 已有资源的受保护操作带 `If-Match: "<revision>"`。首次保存切割、标注、试标草稿用 `If-None-Match: *`。
- 创建、提交、确认等幂等操作带 `Idempotency-Key` UUID。相同键与业务请求回放原结果，改变请求内容或条件版本使用新键。
- 428 缺少必需条件，412 版本过期，409 状态、依据或重放冲突，415 不支持的格式，422 业务输入错误。错误体含 `code`、`message`、`requestId`，适用时包含 `details` 和 `latestRevision`。
- 已迁移的列表默认 `page=1&pageSize=20`，最大 100 行，返回 `items`、`page`、`pageSize`、`total`。筛选作用于当前身份可见范围。

| 课程交付入口 | 操作与主要约束 |
| --- | --- |
| `POST /auth/register` | 匿名创建键，独立回执，不保存口令原文。 |
| `POST /role-applications`、`POST /role-applications/{id}/decision` | 创建回执；审批使用申请 ETag 和操作键。 |
| `GET /users`、`GET /role-applications`、`GET /guides` | 授权分页。分配人员身份仅返回授权分配用途的摘要。 |
| `POST /guides/import-preview`、`POST /guides`、`POST /guides/{id}/activate` | 预览提交多部分 `file`，登记提交原 `file` 和 JSON `data`，人工核对后登记草稿，按草稿 ETag 启用；登记和启用均带操作键。 |
| `POST /documents/import` | 分段上传或粘贴正文；上传字节进入请求摘要；导入响应带修订 ETag。 |
| `GET /documents`、`GET /documents/{id}/revisions`、`GET /documents/{id}/scopes` | 文书、修订目录及确认范围分页。授权成员读取元数据，全文修订只供文书所有者操作。 |
| `POST /documents/{id}/revisions`、`POST /documents/{id}/scopes` | 追加版次或确认当期范围，含操作键与修订 ETag。新版可同时登记实际脱敏范围及说明。 |
| `POST /tasks`、`GET /tasks`、`PATCH /tasks/{id}/members` | 任务创建回执；按 `kind` 与 `stage` 分页；成员变更回放原任务视图及 ETag。 |
| `POST /tasks/{id}/segmentation-proposals/me/submit` | 本人草稿 ETag 与操作键。旧提交路径使用同样条件。 |
| `POST /tasks/{id}/segmentation-proposals/{proposalId}/feedback`、`POST /tasks/{id}/segmentation-proposals/me/revisions` | 指定裁定者退修和原作者创建新副本，原提交保留。 |
| `GET /tasks/{id}/segmentation-proposals`、`GET /tasks/{id}/unified-segmentations`、`GET /tasks/{id}/review-issues` | 任务归属裁剪、历史查询和分页。 |
| `POST /tasks/{id}/demo-publications` | 审核人核对图示及切割，用准备草稿 ETag 与操作键发布示范版。 |
| `POST /activities/{id}/attempts/me/restart`、`GET /training-snapshots/{id}` | 重试创建独立工作副本，历史快照保持原答案版本。 |
| `GET /activities/{id}/notes/{issueId}/versions`、`POST /activities/{id}/notes/{issueId}/versions` | 教师查阅同一事项历史，按当前修订追加新记录。 |
| `POST /tasks/{id}/exports`、`GET /tasks/{id}/exports` | 创建使用操作键，列表按快照、格式或状态分页。JSON 和 SVG 元数据包含文书脱敏记录。 |

## 账号与权限

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| POST | `/auth/register` | 注册普通账号（不授角色） |
| POST | `/auth/login` | 登录，设置会话 Cookie，返回角色与 CSRF 令牌 |
| POST | `/auth/logout` | 退出并撤销会话 |
| GET | `/auth/me` | 当前账号、角色、CSRF 令牌 |
| POST | `/role-applications` | 申请学生/标注员 |
| GET | `/role-applications/me` | 本人申请记录 |
| GET | `/admin/role-applications` | 待审批申请（管理员） |
| POST | `/admin/role-applications/{id}/decision` | 批准/拒绝（幂等） |
| GET | `/admin/users` | 账号列表（管理员） |
| POST | `/admin/users` | 创建账号 |
| PATCH | `/admin/users/{id}/status` | 停用/启用（撤销会话） |
| POST | `/admin/users/{id}/password-reset` | 重置口令（撤销会话） |
| PATCH | `/admin/users/{id}/roles` | 授予/撤销角色 |
| GET | `/directory/users?role=ANNOTATOR` | 任务创建者可查标注员与裁定者，教师可查学生与标注员。教师在活动中加入标注员即授予该活动的培训资格。 |

## 指南

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| GET | `/guides` | 版本列表 |
| GET | `/guides/active` | 当前生效规则集（章节 + 标签字典） |
| GET | `/guides/{id}` | 指定版本规则集 |
| POST | `/admin/guides` | 登记新版本（章节 + 标签 JSON） |
| POST | `/admin/guides/{id}/activate` | 启用版本 |

## 文书与任务

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| POST | `/documents/import` | multipart：文件或粘贴文本、类别、标题、公开答案标记、案件元数据、可选原始来源 `sourceUri`。响应包含理由范围候选和回退提示，范围须人工确认。 |
| POST | `/documents/{id}/scopes` | 确认裁判理由范围（码点区间） |
| GET | `/documents/mine` | 本人导入的文书 |
| GET | `/documents/{id}` | 文书、修订与元数据 |
| POST | `/tasks` | 创建任务（FORMAL / DEMO） |
| GET | `/tasks` | 本人可见任务 |
| GET | `/tasks/{id}` | 任务视图（成员、阶段、进度）。正式任务的 `comparisonRoundState` 为 NONE、FROZEN 或 BLOCKED。仅有标注资格的本人可见 `myDraftSubmitted` 和 `myProposalState`（NOT_STARTED、DRAFT、SUBMITTED、RETURNED）。公开示范不提供这三项状态 |
| PATCH | `/tasks/{id}/members` | 人员调整保留指派历史。须携带 `If-Match` 与 `Idempotency-Key`。 |
| POST | `/tasks/{id}/demo/submit` | DEMO 提交审核 |
| POST | `/tasks/{id}/demo/review` | DEMO 审核发布（指定审核人） |
| GET | `/demo-samples` | 已发布 DEMO 示范 |
| GET | `/tasks/{id}/unified-segments` | 统一切割片段（成员；已发布 DEMO 对登录用户开放） |

## 切割与一致性

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| GET | `/tasks/{id}/segmentation-proposals/me` | 本人提案 + 理由原文 + ETag |
| PUT | `/tasks/{id}/segmentation-proposals/me` | 首次保存使用 `If-None-Match: *`，更新发送 `If-Match`。 |
| POST | `/tasks/{id}/segmentation-proposals/submit` | 提交提案（幂等） |
| GET | `/tasks/{id}/segmentation-comparison` | 指定裁定者只读。返回任务绑定的文书修订、理由范围及哈希、指南、理由原文和已提交提案来源。范围起止相对文书修订，提案边界相对理由首字符，均为 Unicode 码点 |
| GET | `/tasks/{id}/segmentation-proposals` | 当前任务已提交提案（指定裁定者） |
| GET | `/tasks/{id}/metric-definitions` | 指标口径列表 |
| POST | `/tasks/{id}/metrics` | 登记一致性结果（服务端按已确认口径重算） |
| GET | `/tasks/{id}/metrics` | 一致性记录与逐对来源，仅指定裁定者可读 |
| POST | `/tasks/{id}/unified-segmentations` | If-Match 保护任务修订。正式切割需要合格指标且严格大于 80%，DEMO 豁免 |
| GET | `/admin/metric-definitions` | 口径列表（管理员） |
| POST | `/admin/metric-definitions/{id}/confirm` | 登记已有的书面口径批准、批准人和批准日期 |

## 标注与提交

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| GET | `/tasks/{id}/drafts/me` | 本人草稿 + 片段 + 表达式 + 图示 + 警告 |
| PUT | `/tasks/{id}/drafts/me` | 保存草稿（If-Match） |
| POST | `/tasks/{id}/submissions` | 提交独立结果（幂等） |
| GET | `/tasks/{id}/snapshots` | 指定裁定者可见所有切割版本的成果归档。其他任务成员仅可见当前有效最终版，当前标注员也可见本人提交 |
| GET | `/tasks/{id}/snapshots/{snapshotId}` | 快照内容 |

## 裁定

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| POST | `/tasks/{id}/comparisons` | 结构化差异（边界/要素/关系方向/成员） |
| GET | `/tasks/{id}/adjudication-draft` | 裁定草稿、决定、提交列、图示 |
| POST | `/tasks/{id}/decisions` | 采纳、要素重标、撤销、关系明确不采纳、保留基准结构 |
| POST | `/decisions/{id}/revoke` | 撤销某决定（追加记录） |
| POST | `/tasks/{id}/graph-confirmation` | 指定裁定者确认图示复核。发送草稿 `If-Match` 与 `Idempotency-Key`，正文为 `reason`、审阅时的 `expectedSegVersionId` 及适用的 `expectedComparisonRoundId`。同键同请求回放原草稿与 ETag。 |
| POST | `/tasks/{id}/review-issues` | 登记待复核事项 |
| GET | `/tasks/{id}/review-issues` | 仅指定裁定者。`segVersionId` 绑定切割，`historical` 标记只读旧记录 |
| POST | `/review-issues/{id}/opinion` | 登记真实复核意见。旧切割或历史无切割依据的记录返回 409 |
| POST | `/tasks/{id}/finalizations` | 最终确认（幂等） |

## 教学

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| POST | `/activities` | 发送名称、发布版 `demoSnapshotId`、成员及 `Idempotency-Key`。客户端提供的切割等附加字段须与发布版一致。 |
| GET | `/activities` | 本人相关活动 |
| GET | `/activities/{id}` | 授权活动详情及活动 ETag。归档后，授权用户可继续访问历史作答、答案和反馈。 |
| PATCH | `/activities/{id}/members` | 负责教师以活动 `If-Match` 及 `Idempotency-Key` 增删学员。学生角色优先，单一标注员角色可获活动培训资格。 |
| POST | `/activities/{id}/answer-keys` | 负责教师以活动 `If-Match` 及操作键创建答案版本，可同时发布。 |
| POST | `/activities/{id}/answer-keys/{keyId}/publish` | 负责教师以活动 `If-Match` 及操作键发布答案版本。 |
| GET | `/activities/{id}/answer-keys/current` | 本活动负责教师的答案配置入口 |
| GET | `/activities/{id}/attempts/me` | 本人试标；已交卷时含提交快照与当次绑定的答案版本 |
| PUT | `/activities/{id}/attempts/me` | 保存本人试标草稿。首建 `If-None-Match: *`，更新 `If-Match`，正文仅 `segVersionId` 和 `payload`。响应带草稿 ETag。 |
| POST | `/activities/{id}/attempts/submit` | 本人用试标 `If-Match`、`Idempotency-Key` 及正文 `segVersionId` 提交。正文版本或操作键字段返回 400。同键同请求回放原响应。 |
| GET | `/training-snapshots/{id}/feedback` | 已交快照本人或本活动负责教师可读。逐题返回 `expected`、`actual`、`correct`、`difference`、`guideRef`、`answerKeyId` 和 `answerVersion` |
| GET | `/activities/{id}/summary` | 本活动负责教师可读。`rows`、`submittedCount` 对应当前成员，`formerRows` 保留已离组提交，`historicalSubmittedCount` 为累计已交人数 |
| POST/GET | `/activities/{id}/notes` | 疑难题与校准建议。写入须携带 `Idempotency-Key`，可关联本活动的 `sourceFeedbackIds`。 |

V20 从旧库可证明的审核记录核对活动固定的 DEMO、范围、指南和切割。缺少完整审核证据的活动显示为已归档，保留原数据及有权读取能力。归档后的新写入返回 `ACTIVITY_CLOSED`（409），旧客户端的正文版本字段不能取代条件头。活动归档与复作分别使用活动和本人试标的条件修订，均要求操作键。笔记新建使用操作键，笔记修订另需当前笔记版本。

## 导出与文件

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| GET | `/tasks/{id}/results/{snapshotId}` | 按快照查阅结构化结果、SVG、图示、有效性和版本溯源，包含历史快照 |
| GET | `/tasks/{id}/results/{snapshotId}/json` | 当前有效版本的 JSON，历史版本返回 409 STALE_RESULT |
| GET | `/tasks/{id}/results/{snapshotId}/svg` | 当前有效版本的 SVG，历史版本返回 409 STALE_RESULT，无关系时返回 422 NO_GRAPH |
| POST | `/tasks/{id}/exports` | 生成 JSON/SVG 文件并记录 |
| GET | `/tasks/{id}/exports` | 授权可见的导出记录，包含生成时间、快照、格式、请求人及文件摘要或错误 |
| GET | `/files/{id}/download` | 受控下载（重新核对归属与有效性） |

结构化成果的 `document`、`documentRevision`、`reasonScope`、`segmentation` 和 `guide` 对应所选快照的版本。最终版公开其采用的决定引用。指定裁定者还可查看统一切割绑定的提案、带独立快照来源的逐条决定及最终确认时已登记的专家复核。旧版仅返回实际留存的决定映射，缺失的复核绑定返回 `null`。`validity` 给出有效性事件、失效依据及有记录的直接替代版本。历史文件按原快照授权下载，含详细裁定来源的 JSON 文件另需当前指定裁定者资格。

## 错误码速查

| code | 含义 |
| --- | --- |
| `VALIDATION_FAILED` / `MALFORMED_BODY` | 请求字段或 JSON 非法 |
| `MISSING_IF_MATCH` / `INVALID_IF_MATCH` | 缺少或非法 If-Match |
| `STALE_REVISION` | 修订号冲突（含 `latestRevision`） |
| `STALE_SEGMENTATION` | 统一切割已更换 |
| `IDEMPOTENCY_CONFLICT` | 同 operationId 不同载荷 |
| `METRIC_NOT_READY` | 一致性口径未确认 |
| `BELOW_THRESHOLD` | 一致性未严格大于 0.80 |
| `STALE_INPUT` | 输入提案/快照失效或未提交 |
| `SEGMENTATION_GAP` / `SEGMENTATION_INCOMPLETE` | 切割存在空隙/重叠/未完整覆盖 |
| `RELATION_INVALID` | 关系结构校验失败（`details` 定位） |
| `RELATION_REFERENCE_CYCLE` | 关系引用环 |
| `NON_PROPOSITION_IN_RELATION` | 非论证成分作为关系参数 |
| `INCOMPLETE_ANNOTATION` | 仍有未标注片段 |
| `PENDING_REVIEWS` | 存在待复核事项 |
| `GRAPH_NOT_CONFIRMED` | 图示未复核 |
| `STALE_RESULT` | 结果已失效，不能导出 |
| `NO_GRAPH` | 无关系结构，无法生成 SVG |
| `UNSUPPORTED_FORMAT` | 仅支持 JSON/SVG |
| `CSRF_FAILED` | 缺少或无效 CSRF 令牌 |
