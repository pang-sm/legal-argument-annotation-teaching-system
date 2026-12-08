# REST 接口参考

前缀 `/api/v1`，UTF-8 JSON，同源 Cookie 会话。写请求需要 `X-XSRF-TOKEN`（登录与注册除外）。

## 约定

- `GET` 成功 200；新建 201；无响应体 204。
- `400` 字段/格式错误（含 `MISSING_IF_MATCH`、`INVALID_IF_MATCH`）；`401` 未认证；`403` 无权限或 CSRF 失败；`404` 不存在或受限隐藏；`409` 状态/版本冲突；`415` 不支持的格式；`422` 业务结构非法。
- 错误体：`{code, message, requestId, details[], latestRevision?}`。
- 草稿/切割提案 `GET` 返回 `ETag`；`PUT` 必须带 `If-Match: "<revision>"`。
- 提交类接口必须携带 `operationId`（UUID），同键同载荷返回原结果，同键不同载荷 409。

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
| GET | `/directory/users?role=ANNOTATOR` | 人员选择目录（创建者/教师/管理员/裁定者） |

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
| POST | `/documents/import` | multipart：文件或粘贴文本、类别、标题、公开答案标记、案件元数据 |
| POST | `/documents/{id}/scopes` | 确认裁判理由范围（码点区间） |
| GET | `/documents/mine` | 本人导入的文书 |
| GET | `/documents/{id}` | 文书、修订与元数据 |
| POST | `/tasks` | 创建任务（FORMAL / DEMO） |
| GET | `/tasks` | 本人可见任务 |
| GET | `/tasks/{id}` | 任务视图（成员、阶段、进度） |
| PATCH | `/tasks/{id}/members` | 人员调整（保留历史） |
| POST | `/tasks/{id}/demo/submit` | DEMO 提交审核 |
| POST | `/tasks/{id}/demo/review` | DEMO 审核发布（指定审核人） |
| GET | `/demo-samples` | 已发布 DEMO 示范 |
| GET | `/tasks/{id}/unified-segments` | 统一切割片段（成员；已发布 DEMO 对登录用户开放） |

## 切割与一致性

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| GET | `/tasks/{id}/segmentation-proposals/me` | 本人提案 + 理由原文 + ETag |
| PUT | `/tasks/{id}/segmentation-proposals/me` | 保存提案（If-Match） |
| POST | `/tasks/{id}/segmentation-proposals/submit` | 提交提案（幂等） |
| GET | `/tasks/{id}/segmentation-proposals` | 全部提案（裁定者） |
| GET | `/tasks/{id}/metric-definitions` | 指标口径列表 |
| POST | `/tasks/{id}/metrics` | 登记一致性结果（服务端按已确认口径重算） |
| GET | `/tasks/{id}/metrics` | 一致性记录 |
| POST | `/tasks/{id}/unified-segmentations` | 确认统一切割（严格大于 80%） |
| GET | `/admin/metric-definitions` | 口径列表（管理员） |
| POST | `/admin/metric-definitions/{id}/confirm` | 确认口径 |

## 标注与提交

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| GET | `/tasks/{id}/drafts/me` | 本人草稿 + 片段 + 表达式 + 图示 + 警告 |
| PUT | `/tasks/{id}/drafts/me` | 保存草稿（If-Match） |
| POST | `/tasks/{id}/submissions` | 提交独立结果（幂等） |
| GET | `/tasks/{id}/snapshots` | 可选快照（本人 / 裁定者全部 / 最终版） |
| GET | `/tasks/{id}/snapshots/{snapshotId}` | 快照内容 |

## 裁定

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| POST | `/tasks/{id}/comparisons` | 结构化差异（边界/要素/关系方向/成员） |
| GET | `/tasks/{id}/adjudication-draft` | 裁定草稿、决定、提交列、图示 |
| POST | `/tasks/{id}/decisions` | ADOPT / RELABEL / REVOKE / CONFIRM_GRAPH |
| POST | `/decisions/{id}/revoke` | 撤销某决定（追加记录） |
| POST | `/tasks/{id}/graph-confirmation` | 确认图示复核 |
| POST | `/tasks/{id}/review-issues` | 登记待复核事项 |
| GET | `/tasks/{id}/review-issues` | 复核事项列表 |
| POST | `/review-issues/{id}/opinion` | 登记真实复核意见 |
| POST | `/tasks/{id}/finalizations` | 最终确认（幂等） |

## 教学

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| POST | `/activities` | 创建活动（片段计划 + 成员） |
| GET | `/activities` | 本人相关活动 |
| GET | `/activities/{id}` | 活动详情 |
| PATCH | `/activities/{id}/members` | 成员增删 |
| POST | `/activities/{id}/answer-keys` | 创建答案版本 |
| POST | `/activities/{id}/answer-keys/{keyId}/publish` | 发布答案版本 |
| GET | `/activities/{id}/answer-keys/current` | 当前答案（仅教师） |
| GET | `/activities/{id}/attempts/me` | 本人试标 |
| PUT | `/activities/{id}/attempts/me` | 保存试标草稿（If-Match） |
| POST | `/activities/{id}/attempts/submit` | 提交试标（幂等） |
| GET | `/training-snapshots/{id}/feedback` | 本人或本活动教师的逐项反馈 |
| GET | `/activities/{id}/summary` | 教师汇总 |
| POST/GET | `/activities/{id}/notes` | 疑难题与校准建议 |

## 导出与文件

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| GET | `/tasks/{id}/results/{snapshotId}` | 结构化结果 + SVG + 图示 + 警告 |
| GET | `/tasks/{id}/results/{snapshotId}/json` | 纯 JSON |
| GET | `/tasks/{id}/results/{snapshotId}/svg` | 纯 SVG（无关系时 422 NO_GRAPH） |
| POST | `/tasks/{id}/exports` | 生成 JSON/SVG 文件并记录 |
| GET | `/tasks/{id}/exports` | 导出记录 |
| GET | `/files/{id}/download` | 受控下载（重新核对归属与有效性） |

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
