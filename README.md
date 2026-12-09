# 法律论证标注与教学支持系统

面向中文裁判文书说理结构的人工标注、双人独立标注、人工裁定与法律论证教学的完整可运行系统。

- 业务规范：《中文裁判文书说理部分法律论证结构标注与图示指南（修订版）》v1.2（有差异时以修订版 DOCX 为准）
- 设计依据：《法律论证标注与教学支持系统_完整设计文档》与《完整需求规格说明文档》v1.2
- 课程：南京大学《软件工程与计算 2》小组项目

本仓库是**第一版完整实现**：不是原型、不是静态页面。登录、权限、任务、切割、标注、关系、图示、裁定、教学、导出均连接真实数据库与真实业务规则。

---

## 1. 技术栈

| 层次 | 技术 | 版本 |
| --- | --- | --- |
| 前端 | Vue 3 + TypeScript + Vue Router + Vite | Vue 3.5.13 / TS 5.7 / Vite 5.4 |
| 后端 | Java 21 + Spring Boot（MVC + JDBC） | Spring Boot 3.4.5 |
| 数据库 | PostgreSQL + Flyway 迁移 | PostgreSQL 16 |
| 文档解析 | Apache POI（DOCX）、PDFBox（PDF 文本层） | POI 5.4.1 / PDFBox 3.0.5 |
| 图形 | 服务端投影 + SVG | — |
| 架构 | B/S、分层单体、REST + JSON、Repository 模式 | — |

前端不使用 UI 组件库，按原型的三栏工作台与学术化视觉重新实现，避免通用后台模板。

---

## 2. 目录结构

```
法律论证标注与教学支持系统_源代码/
├─ backend/                         Spring Boot 后端
│  ├─ pom.xml
│  ├─ Dockerfile
│  └─ src/
│     ├─ main/java/com/nju/lawarg/
│     │  ├─ identity/               账号、角色、申请、会话、授权
│     │  ├─ guide/                  指南版本、章节、标签字典
│     │  ├─ task/                   文书、裁判理由范围、任务、成员
│     │  ├─ annotation/             切割、草稿、快照、一致性指标
│     │  ├─ argument/               关系 AST、校验、规范键、差异、图示、SVG
│     │  ├─ adjudication/           比较、裁定、复核、最终结果
│     │  ├─ teaching/               教学活动、试标、答案、反馈
│     │  ├─ export/                 成果视图、JSON/SVG 导出、文件下载
│     │  ├─ common/                 码点、哈希、错误、端口契约
│     │  └─ bootstrap/              配置、会话过滤器、文件存储、种子数据
│     ├─ main/resources/
│     │  ├─ application.yml
│     │  ├─ db/migration/V1__schema.sql
│     │  └─ seed/                   指南与示例文书
│     └─ test/java/                 单元测试 + 集成/API 测试
├─ frontend/                        Vue 3 前端
│  ├─ package.json / package-lock.json
│  ├─ Dockerfile / nginx.conf
│  └─ src/
│     ├─ api/                       REST 客户端与类型
│     ├─ components/                图示、标签、提示
│     ├─ views/                     登录、首页、指南、任务、工作台、裁定、教学、管理
│     ├─ utils/                     码点换算、任务阶段
│     └─ styles/app.css
├─ scripts/                         Windows 环境检查与启停、测试、打包
├─ docs/                            架构、API、追踪、已知缺口、测试报告
├─ docker-compose.yml
├─ .env.example
└─ README.md
```

---

## 3. 快速开始

### 3.1 前置条件

- Windows 10/11（PowerShell 5.1 及以上）
- **方式 A（推荐）**：Docker Desktop（含 Docker Compose v2）
- **方式 B（本地开发）**：JDK 21、Node.js 20/22、PostgreSQL 16
- Maven 可不预装：`scripts/setup.ps1` 会自动下载到 `.tools/`（不进入交付压缩包）

### 3.2 一键启动（Docker Compose）

```powershell
cd 法律论证标注与教学支持系统_源代码
Copy-Item .env.example .env
powershell -ExecutionPolicy Bypass -File .\scripts\setup.ps1
powershell -ExecutionPolicy Bypass -File .\scripts\start.ps1
```

启动后访问 **http://localhost:8080**（前端 + 反向代理），后端仅供本机调试：http://localhost:8081/api/v1/health。

首次启动会自动执行 Flyway 迁移，并写入指南、演示账号与两份完全虚构的教学示例文书。指南中的真实案例示例已替换为虚构说明。

停止：

```powershell
powershell -ExecutionPolicy Bypass -File .\scripts\stop.ps1
```

默认保留数据库与上传文件；`-RemoveVolumes` 才会删除（谨慎）。

### 3.3 本地开发模式

1. 准备 PostgreSQL 16，创建数据库与账号（默认库名 `lawarg`、账号 `lawarg`）。
2. 修改 `.env` 中的 `LAWARG_DB_URL`、`LAWARG_DB_USER`、`LAWARG_DB_PASSWORD`。
3. 启动：

```powershell
powershell -ExecutionPolicy Bypass -File .\scripts\start.ps1 -Mode local
```

前端 http://localhost:5173（Vite 代理 `/api` 到 8080），后端 http://localhost:8080。

也可以手动分别启动。直接运行 Maven 时不会自动读取根目录 `.env`；请先在当前 PowerShell 会话设置 `LAWARG_DB_URL`、`LAWARG_DB_USER`、`LAWARG_DB_PASSWORD` 等环境变量，或使用默认本地开发配置：

```powershell
cd backend
mvn spring-boot:run
```

```powershell
cd frontend
npm ci
npm run dev
```

### 3.4 演示账号

种子数据默认开启（`LAWARG_SEED_DEMO=true`），口令均为 `demo1234`：

| 账号 | 显示名 | 角色 | 用途 |
| --- | --- | --- | --- |
| admin | 系统管理员 | ADMIN | 账号、角色审批、指南版本、一致性口径 |
| creator | 任务创建者 | CREATOR | 导入文书、创建任务、分配人员 |
| annotator_a | 标注员 A（李同学） | ANNOTATOR + STUDENT | 独立切割与标注 |
| annotator_b | 标注员 B（王同学） | ANNOTATOR | 第二位独立标注员 |
| adjudicator | 张老师 | ADJUDICATOR + TEACHER | 裁定与教学活动 |
| student_a | 陈同学 | STUDENT | 独立试标 |
| student_b | 周同学 | STUDENT | 未提交对照 |
| newuser | 未授权普通用户 | 无 | 演示角色申请 |

> 演示口令仅用于本地课程演示。正式部署请设置 `LAWARG_SEED_DEMO=false`、`LAWARG_SEED_PASSWORD`、`LAWARG_DB_PASSWORD`、`LAWARG_CSRF_SECRET`。

### 3.5 一分钟走通主流程

1. `admin` 登录 →「一致性口径」确认 `BOUNDARY_JACCARD_V1`（项目负责人确认口径的入口）。
2. `annotator_a` 与 `annotator_b` 分别进入「我的任务 → T-FORMAL → 标注工作台」，保存并提交各自切割提案。
3. `adjudicator` 进入「裁定工作台 → 统一切割」：登记一致性（严格大于 80%）→ 确认统一版本。
4. 两位标注员完成要素、关系标注并提交独立结果。
5. `adjudicator` 逐项采纳/重标 → 确认图示 → 最终确认。
6. 「成果与导出」查看 JSON/SVG 并下载。
7. DEMO：单人准备 → 指定审核人裁定并最终确认 → 创建者「提交审核」→ 审核人「审核通过并发布」→「DEMO 示范」可学习。
8. 教学：`adjudicator`（教师）在「教学活动」基于已发布示范建课、配置标准答案；`student_a` 独立试标；教师查看汇总（未提交显示 `—`）。

---

## 4. 配置项

所有配置均可通过环境变量覆盖（见 `.env.example`）：

| 变量 | 默认值 | 说明 |
| --- | --- | --- |
| `LAWARG_DB_URL` | `jdbc:postgresql://localhost:5432/lawarg` | 数据库连接 |
| `LAWARG_DB_USER` / `LAWARG_DB_PASSWORD` | `lawarg` / `changeme_local_dev` | 数据库账号（本地占位） |
| `LAWARG_PORT` | `8080` | 后端端口 |
| `LAWARG_WEB_PORT` | `8080` | Docker 前端对外端口 |
| `LAWARG_FRONTEND_PORT` | `5173` | 本地 Vite 端口 |
| `LAWARG_SESSION_TTL` | `PT8H` | 会话有效期 |
| `LAWARG_CSRF_SECRET` | 本地占位 | CSRF 令牌签名密钥，生产必须替换 |
| `LAWARG_SECURE_COOKIES` | `false` | HTTPS 部署时设为 true |
| `LAWARG_STORAGE_DIR` | `./data/storage` | 私有文件目录 |
| `LAWARG_MAX_FILE_SIZE` | `20MB` | 上传上限 |
| `LAWARG_SEED_DEMO` | `true` | 是否写入演示数据 |
| `LAWARG_RELATION_MAX_NODES` / `MAX_DEPTH` | `2000` / `120` | 关系结构实现限额 |

数据库、文件目录、端口、会话与密钥全部外置，源码中不含真实口令或密钥。

---

## 5. 关键业务规则（已实现）

- **角色 × 归属双重校验**：拥有角色不等于能访问数据；管理员不因身份自动获得任务、标注或学生记录权限。
- **服务端会话**：HttpOnly + SameSite=Strict Cookie，会话存数据库；撤销角色、停用账号、重置口令立即生效；写请求校验与会话绑定的 CSRF 令牌。
- **正式任务成员约束**：至少两名不同账号的独立标注员、一名指定裁定者，裁定者不得兼任被比较标注员；公开标准答案案例不能建立正式盲标任务。
- **切割覆盖校验**：片段必须连续、不重叠、完整覆盖理由文本；偏移使用 Unicode 码点。
- **一致率严格大于 80%**：正好 0.80 拒绝；口径必须已在 `metric_definition` 中确认，且指标记录绑定本次实际提案。
- **快照不可变**：提交快照正文只追加；切割更换时旧草稿与提交保留并标记历史失效。
- **任务行锁**：所有结构写操作先 `SELECT … FOR UPDATE` 锁 task 行；If-Match 修订号冲突返回 409 与 `latestRevision`。
- **幂等提交**：`operationId` + 请求哈希落库；同键同载荷返回原结果，同键不同载荷 409。
- **关系结构**：S/A/M 有序二元、J/I 无序集合、嵌套、共享子结构、循环引用阻断；规范键区分方向但不区分 J/I 成员顺序。
- **图示与导出同源**：`GraphProjector` 一次投影，页面与 SVG 使用同一坐标与节点；§6.3 特例（M(J)、S(M)、J(M)）按指南实现。
- **裁定留痕**：采纳只引用真实提交；撤销追加记录；新增裁定使原最终结果退出有效状态；待复核未处理不能最终确认。
- **教学隔离**：教学 AST 与正式标注 ID 空间分离；提交前不返回标准答案；未提交不产生成绩；不同教师活动互不可见。
- **导出**：仅 JSON / SVG；失效结果拒绝导出并记录失败；无关系时 JSON 空 roots、SVG 返回 `NO_GRAPH`。

未确认事项、受限实现与后续修订点见 [docs/known-gaps.md](docs/known-gaps.md)。

---

## 6. 测试

```powershell
powershell -ExecutionPolicy Bypass -File .\scripts\test.ps1
```

- 后端：JUnit 5 + Spring Boot Test；脚本运行 `mvn -B test`；Surefire 已配置包含 `*Test` 和 `*IT`，集成测试使用嵌入式 PostgreSQL 16。
- 前端：Vitest + @vue/test-utils（jsdom）。

覆盖重点：码点偏移（中文/emoji/扩展区汉字）、关系校验与循环、图示投影 §6.3 特例、80% 边界（0.80 拒绝 / 0.833 通过）、双人独立提交、并发保存、切割版本替换与失效传播、If-Match 缺失与过期、幂等重放、裁定撤销、DEMO 发布审核、教学与正式隔离、跨任务外键、未提交答案泄露、JSON/SVG 一致性。

实际运行结果见 [docs/test-report.md](docs/test-report.md)。

---

## 7. 文档

| 文档 | 内容 |
| --- | --- |
| [docs/architecture.md](docs/architecture.md) | 模块边界、端口契约、数据模型、并发与偏移口径 |
| [docs/api-reference.md](docs/api-reference.md) | REST 接口、错误码、If-Match 与幂等约定 |
| [docs/known-gaps.md](docs/known-gaps.md) | 待确认事项、保守实现与后续修订建议 |
| [docs/traceability.md](docs/traceability.md) | 需求/用例/模块/测试追踪 |
| [docs/test-report.md](docs/test-report.md) | 测试环境、范围与实测结果 |

---

## 8. 常见问题

**Docker 未启动**：启动 Docker Desktop 后重试；或使用 `-Mode local`。

**Maven 下载失败**：手动安装 Maven 3.9 并加入 PATH，或直接使用 Docker 方式（镜像内自带 Maven）。

**端口被占用**：修改 `.env` 中的 `LAWARG_WEB_PORT` / `LAWARG_PORT` / `LAWARG_FRONTEND_PORT`。

**中文显示为乱码**：使用 Windows Terminal 或 PowerShell 7；脚本已设置 UTF-8 输出编码，并以 UTF-8 BOM 保存。

**上传 PDF 提示无文本层**：扫描件不提供 OCR，这是明确的范围边界；请改用含文本层的 PDF 或粘贴正文。

**关系保存失败**：错误体会定位到字段与片段；常见原因是引用了未标注片段、非命题作为关系参数、参数数量不符或表达式循环引用。

---

## 9. 交付说明

- 源码压缩包不包含 `node_modules`、`target`、`dist`、数据库数据、Docker 镜像与本地工具。
- 依赖声明与锁定文件（`pom.xml`、`package.json`、`package-lock.json`）、数据库迁移、环境配置与自动安装脚本均已保留。
- 数据库结构与种子数据可重复创建；重新解压后按 README 安装依赖即可运行。


## 10. Git 协作与提交规范

以 `main` 为主分支；新功能和修复从最新主分支创建独立工作分支。修改前检查 `git status`、当前分支与远程地址，保留其他人的未提交工作。完成后运行相关测试、检查 `git diff` 和暂存内容，确认没有密钥、运行数据及无关文件，使用 Conventional Commits 提交并推送工作分支；不擅自合并、强制推送或删除分支。项目级完整规则见 [AGENTS.md](AGENTS.md)。

示例提交类型：`feat`（新增功能）、`fix`（修复）、`refactor`（重构）、`docs`（文档）、`test`（测试）、`chore`（维护），例如 `docs: 补充部署说明`。

裁判文书、标注数据和课程资料在加入版本管理前必须确认隐私、来源和上传授权；私有仓库也不是上传敏感数据的许可。

### 示例数据与本地原始文书

仓库提供 `synthetic-ordinary.txt` 和 `synthetic-guiding.txt`，均为虚构教学数据，供初始化演示任务使用。`case-ordinary.txt` 和 `case-guiding.txt` 是仅在原机器保留的原始文书，已从 Git 历史排除并忽略，不需要复制给其他组员。Maven 构建和 Docker 构建上下文也排除这两份文件；如曾构建过旧版本，请在确认构建目录可清理后执行 `mvn clean` 清除旧产物，再重新构建。不要上传备份或旧构建产物。
