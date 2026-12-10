# 测试报告

## 1. 环境

| 项 | 值 |
| --- | --- |
| 操作系统 | Windows 11（10.0.26300） |
| JDK | Eclipse Temurin 21.0.11 |
| Maven | Apache Maven 3.9.9 |
| Node.js | v24.18.0 |
| 数据库（测试） | 嵌入式 PostgreSQL 16.6（`io.zonky.test:embedded-postgres`） |
| 数据库（联调） | PostgreSQL 16.6，独立实例，端口 55432 |
| 浏览器（端到端人工验证） | Microsoft Edge（Playwright 驱动） |

集成测试**不使用 Mock 数据库**：Flyway 在真实 PostgreSQL 上执行迁移，外键、唯一约束、延迟约束与行锁均被实际触发。

## 2. 运行命令

```powershell
# 全部测试
powershell -ExecutionPolicy Bypass -File .\scripts\test.ps1

# 仅后端
cd backend
mvn test

# 仅前端
cd frontend
npm test
```

## 3. 后端测试结果

**89 个测试全部通过，0 失败 0 错误。**

### 3.1 单元测试（38）

| 测试类 | 数量 | 覆盖内容 |
| --- | --- | --- |
| `CodePointsTest` | 5 | 中文、emoji、扩展区汉字（𠀀）的码点计数/截取/双向换算/非法区间/换行归一 |
| `RelationValidatorTest` | 10 | 参数数量、非命题参数、循环引用与共享子结构、自引用、J 重复成员、规范键方向性、A 攻击 S、少见支持方向警告、未知引用与非法节点 ID、深度限额 |
| `GraphProjectorTest` | 6 | S 实心圆与箭头、A 指向支持节点、M(J) 合并“+”节点、S(M) 自被匹配命题引出、J(M1,M2) 连接匹配节点、空关系 |
| `SvgRendererTest` | 3 | XML 转义、五种图元、无脚本/外链/远程资源 |
| `DifferenceEngineTest` | 4 | 有序反向为方向差异、要素标签差异、完全一致、边界集合差 |
| `SegmentationRulesTest` | 6 | 完整覆盖、空隙、重叠、未覆盖、空/倒置区间、Jaccard 一致率计算 |
| `AnswerComparatorTest` | 4 | 仅比较启用项、关系规范键与方向、无题目不产生分数、J 成员顺序无关 |

### 3.2 集成 / API 测试（51）

| 测试类 | 数量 | 覆盖内容 |
| --- | --- | --- |
| `SmokeIT` | 1 | 应用启动、Flyway 迁移、健康检查 |
| `EmbeddedPostgresSmokeIT` | 1 | 嵌入式 PostgreSQL 16 可用性 |
| `AuthPermissionIT` | 6 | 注册/登录/角色、CSRF 拦截、角色申请与审批立即生效、特权角色不可自助、停用与重置口令撤销会话、未分配用户与管理员越权被拒 |
| `TaskCreationIT` | 7 | 单人正式任务拒绝、角色冲突拒绝、公开答案不能建正式任务、任务视图、TXT 导入与范围候选、DOCX 解析、非法格式 415 |
| `SegmentationIT` | 7 | 0.80 拒绝 / 0.833 通过、口径未确认 409、双人独立提案要求、覆盖空隙、If-Match 缺失与过期、切割替换后草稿保留并失效 |
| `AnnotationIT` | 5 | 未统一切割不可标注、循环关系整条拒绝且不改旧草稿、未标完不可提交、幂等重放与冲突、并发保存恰好一个成功 |
| `AdjudicationIT` | 7 | 真实差异、图示确认门禁、待复核阻断、撤销留痕、最终结果与个人提交分离、新裁定使旧最终结果失效、非裁定者读他人提交 404 |
| `CrossTaskConstraintIT` | 3 | 跨任务快照、跨任务片段、跨任务比较均被拒绝 |
| `DemoReviewIT` | 2 | 单人 DEMO 准备 → 审核发布 → 示范列表可见；无最终结果不可发布 |
| `TeachingIT` | 6 | 提交前答案不可见、逐项反馈、错误项识别、未提交不产生成绩、其他教师不可见、非成员不可作答、非法关系试标被拒 |
| `ExportIT` | 6 | JSON/SVG 同源、可下载文件、未知格式 415 且不写伪记录、失效导出 409、无关系空 roots 与 SVG `NO_GRAPH`、不存在的快照 404 |

### 3.3 未执行的后端场景

| 场景 | 原因 |
| --- | --- |
| IT-09 备份恢复演练 | 本版未提供备份/恢复脚本（见 known-gaps B-11） |
| IT-10 规模矩阵与 P95 | 正式性能指标待确认（TBD-04） |

Docker Compose 全链路已在验证机器上实际启动并通过，见 §5.4。

## 4. 前端测试结果

**17 个测试全部通过（4 个测试文件）。**

| 测试文件 | 数量 | 覆盖内容 |
| --- | --- | --- |
| `utils/codepoints.spec.ts` | 4 | 码点计数、双向换算、emoji 截取、标点候选 |
| `components/LabelBadge.spec.ts` | 4 | 未标注、GM 子类、SM 子类、非命题色标 |
| `components/GraphCanvas.spec.ts` | 5 | 空状态、矩形/圆形/连线、点击命题定位片段、点击关系高亮、非高亮透明度 |
| `utils/task.spec.ts` | 4 | 任务阶段状态：未统一、部分提交、全部完成、待复核 |

## 5. 端到端人工验证（Playwright + Edge）

在真实 PostgreSQL 上启动后端与 Vite 前端，按用户视角走通两条主线，全程采集页面异常与 4xx/5xx 响应。

### 5.1 正式标注主线

1. 管理员确认一致性口径；
2. 标注员 A、B 各自拆分、保存并提交切割提案；
3. 裁定者登记一致性（1.000000）并确认统一切割；
4. 两位标注员完成要素与关系标注并提交；
5. 裁定者逐行采纳、确认图示、最终确认；
6. 成果页出现 3 个快照（A 个人、B 个人、最终），JSON/SVG 导出按钮可用。

**结果：全部通过，无未预期的 HTTP 错误。** 页面标题、导航、三栏工作台、阶段切换、图示联动均正常。

### 5.2 DEMO 与教学主线

1. 标注员单人准备 DEMO 并提交切割提案；
2. 审核人确认统一版（不适用一致率门槛）；
3. 标注员完成标注并提交；
4. 审核人裁定、确认图示、最终确认；
5. 创建者「提交审核」；
6. 审核人「审核通过并发布」（审核说明写入审计事件）；
7. 教师基于已发布示范建课、加入学生、按片段配置并发布标准答案；
8. 学生独立试标并提交，反馈显示 `1 / 2` 项正确；
9. 教师汇总：已提交学生显示 `1 / 2`，未提交学生显示 `—`。

**结果：全部通过。** 唯一一次 4xx 为教师页面在尚未配置答案时探测 `answer-keys/current`，已改为仅在存在答案指针时请求。

### 5.3 Docker Compose 部署验证

在 Windows 11 + Docker Desktop（Docker 29.9.3）上实际执行：

```powershell
Copy-Item .env.example .env
docker compose up -d --build
```

结果：

| 服务 | 状态 |
| --- | --- |
| `lawarg-db`（postgres:16-alpine） | Up，healthcheck 通过 |
| `lawarg-backend`（多阶段构建，JDK 21） | Up（healthy），Flyway 迁移成功 |
| `lawarg-frontend`（Nginx 静态资源 + `/api` 反向代理） | Up |

验证内容：

- `http://localhost:8081/api/v1/health` → 200，`database: UP`；
- `http://localhost:8080/` → 200，登录页正常渲染；
- 通过 Nginx 代理访问 `/api/v1/health` → 200；
- 管理员登录成功，用户列表 8 条；
- 标注员登录后可见 2 个种子任务（T-FORMAL / T-DEMO），说明迁移与种子数据在容器内正确执行；
- 浏览器控制台无异常，无未预期的 4xx/5xx 响应。

验证中发现并修复：Compose 从全中文目录名推导项目名会失败（`project name must not be empty`），已在 `docker-compose.yml` 顶层显式声明 `name: lawarg`。

### 5.4 截图

端到端验证截图保存在验证机器的临时目录（未纳入交付）：登录页、标注工作台、裁定工作台、成果导出、DEMO 学习、学生反馈、教师汇总。

## 6. 结论

- 后端 89 项、前端 17 项自动化测试全部通过；
- 两条主业务流程在真实数据库与真实浏览器中走通；
- Docker Compose 三服务构建与健康检查已实际验证通过；
- 未验证项：备份恢复演练、性能指标、打包脚本的完整执行（脚本已通过 PowerShell 语法解析）。

后续修订建议见 [known-gaps.md](known-gaps.md)。
