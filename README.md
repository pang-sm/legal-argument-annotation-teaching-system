# 法律论证标注与教学支持系统

面向中文裁判文书说理结构的人工标注、双人独立标注、人工裁定与法律论证教学的完整可运行系统。

- 业务规范：《中文裁判文书说理部分法律论证结构标注与图示指南（修订版）》v1.2（有差异时以修订版 DOCX 为准）
- 设计依据：《法律论证标注与教学支持系统_完整设计文档》v2 与《完整需求规格说明文档》v1.2
- 课程：南京大学《软件工程与计算 2》小组项目

课程交付状态、设计条款和实际验收证据见[设计符合性报告](docs/final-design-compliance-report.md)和[发布检查清单](docs/codex-release-checklist.md)。

从源码 ZIP 解压后，在目录中运行以下命令。Docker Desktop 的应用必须已启动，首次构建会下载基础镜像和依赖。

```powershell
.\scripts\setup.ps1 -Mode docker
.\scripts\start.ps1 -Mode docker
```

浏览器打开 `http://localhost:8080`。若本机已有服务占用端口，在生成的 `.env` 中选择未占用的 Web、后端和数据库端口。演示数据由初始化脚本生成，正式切割的一致率候选公式默认无法通过正式门槛。用[接口参考](docs/api-reference.md)定位版本头、操作回执与分页。

---

## 1. 技术栈

| 层次 | 技术 | 版本 |
| --- | --- | --- |
| 前端 | Vue 3 + TypeScript + Vue Router + Vite | Vue 3.5.47 / TS 5.7 / Vite 6.4 |
| 后端 | Java 21 + Spring Boot（MVC + JDBC） | Spring Boot 3.5.16 |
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
│     │  ├─ db/migration/V1～V21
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

Docker 模式的 setup 只要求 Docker Desktop/Compose；JDK、Node.js、Maven 在镜像中准备。
本地模式可显式执行 `setup.ps1 -Mode local`：检查 JDK/Node/npm、下载并校验 Maven、执行 `npm ci` 与 `mvn test-compile`（不运行测试）。依赖失败会返回非零，不会继续报告安装完成。

### 3.3 本地开发模式

1. 准备 PostgreSQL 16，创建数据库与账号（默认库名 `lawarg`、账号 `lawarg`）。
2. 修改 `.env` 中的 `LAWARG_DB_URL`、`LAWARG_DB_USER`、`LAWARG_DB_PASSWORD`。
3. 启动：

```powershell
powershell -ExecutionPolicy Bypass -File .\scripts\start.ps1 -Mode local
```

前端 http://localhost:5173（Vite 代理 `/api` 到 8080），后端 http://localhost:8080。

脚本读取根目录 `.env` 并使用 `LAWARG_PORT`、`LAWARG_FRONTEND_PORT`；本地 Vite 代理随后端端口同步。
本地相对 `LAWARG_STORAGE_DIR` 以 `backend` 目录为基准，保持原有 `backend/data/storage` 默认路径；可设置绝对路径。
后台日志和带进程启动时间的清单保存在 `.tools`。`stop.ps1 -Mode local` 只停止本项目登记的进程树，不按固定端口终止其他应用。
Docker 调试端口由 `LAWARG_BACKEND_DEBUG_PORT` 控制；`LAWARG_STORAGE_MOUNT` 默认保留原命名卷，也可指向宿主机绝对路径。更换挂载位置须先迁移既有文件。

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

种子数据默认开启（`LAWARG_SEED_DEMO=true`），首次创建时使用 `LAWARG_SEED_PASSWORD`（本地示例默认值为 `demo1234`，修改环境变量不会重设已创建账号）：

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

> Docker 演示默认绑定回环地址。正式部署使用全新的配置与数据库，设置 `LAWARG_PROFILE=production`、专用数据库口令和至少 32 字符的随机 CSRF 密钥，并使用 HTTPS 入口。该配置关闭演示初始化并使用 Secure Cookie；已有管理员和业务数据以授权迁移方式建立。

### 3.5 课程演示主流程

1. 在隔离演示库中，由 `admin` 在「一致性口径」核对 `BOUNDARY_JACCARD_V1` 并登记测试依据。正式使用须先获得项目负责人批准，候选口径不可直接用于统一切割。
2. `annotator_a` 与 `annotator_b` 分别进入「我的任务 → T-FORMAL → 标注工作台」，保存并提交各自切割提案。
3. `adjudicator` 进入「裁定工作台 → 统一切割」：登记一致性（严格大于 80%）→ 确认统一版本。
4. 两位标注员完成要素、关系标注并提交独立结果。
5. `adjudicator` 选择两份有效来源并冻结比较轮 → 比较差异 → 填写每次理由并裁定要素、关系 → 如有争议，登记专家复核意见 → 确认图示 → 最终确认。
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
- **任务行锁**：所有结构写操作先 `SELECT … FOR UPDATE` 锁 task 行；受保护操作缺少版本条件返回 428，`If-Match` 版本过期返回 412。
- **幂等提交**：`Idempotency-Key` 请求头携带操作 UUID，服务端保存请求哈希；同键同载荷返回原结果，同键不同载荷 409。
- **关系结构**：S/A/M 有序二元、J/I 无序集合、嵌套、共享子结构、循环引用阻断；规范键区分方向但不区分 J/I 成员顺序。
- **图示与导出同源**：`GraphProjector` 一次投影，页面与 SVG 使用同一坐标与节点；§6.3 特例（M(J)、S(M)、J(M)）按指南实现。
- **裁定留痕**：采纳只引用真实提交；撤销追加记录；新增裁定使原最终结果退出有效状态；待复核未处理不能最终确认。
- **教学隔离**：教学 AST 与正式标注 ID 空间分离；提交前不返回标准答案；未提交不产生成绩；不同教师活动互不可见。
- **导出**：仅 JSON / SVG；失效结果拒绝导出并记录失败；无关系时 JSON 空 roots、SVG 返回 `NO_GRAPH`。

未确认事项、受限实现与后续修订点见 [docs/known-gaps.md](docs/known-gaps.md)。

---

## 6. 测试

[最终整合验收记录](docs/final-integration-acceptance.md)包含浏览器复跑顺序、测试范围和交付限制。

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

打包命令：`powershell -ExecutionPolicy Bypass -File .\scripts\package.ps1`。
默认先执行后端测试/构建、前端测试/构建，再生成源码 ZIP；`-SkipTests` 仅用于已经完成测试的构建，`-SourceOnly` 用于清单检查。
可用 `-OutputPath` 指定不存在的目标 ZIP。必需文件缺失会拒绝打包；隐藏的 `.env.example` 和 `.dockerignore` 会保留。
真实 `.env`、原始文书、常见私钥、依赖、工具、构建产物、运行数据均排除。发布者仍应人工审核新增源码中的敏感内容。

### 离线备份与恢复

本轮提供维护窗口冷备份：先停止应用，再干净停止 PostgreSQL，期间不能恢复写入。备份包括数据库（含指南、来源和导出清单）、私有文件目录，以及可选配置文件；逐文件核对 SHA-256。它不是在线备份或跨版本迁移工具。

```powershell
.\scripts\stop.ps1 -Mode local
# 使用本机 PostgreSQL 的 pg_ctl 停止所需数据目录后：
.\scripts\backup.ps1 -PgDataDirectory D:\lawarg-pgdata -StorageDirectory D:\lawarg-storage -ConfigurationFile .\.env -OutputDirectory D:\backups\lawarg-20261209

# 三个恢复目标均须不存在，原数据库和文件不会被覆盖：
.\scripts\restore.ps1 -BackupDirectory D:\backups\lawarg-20261209 -PgDataDirectory D:\lawarg-restored-db -StorageDirectory D:\lawarg-restored-files -ConfigurationDestination D:\lawarg-restored.env
```

恢复后使用兼容的 PostgreSQL 主版本和平台启动新目录，再将运行配置指向对应数据库与文件集。含真实凭据和业务数据的备份应留在受控存储中，不加入源码 ZIP 或 Git。
可独立运行 `scripts/verify-scripts.ps1`、`scripts/verify-backup.ps1` 复查脚本行为。
可选 Python 3 标准库验收工具 `scripts/verify-api-flows.py` 会创建虚构测试数据，只可指向显式隔离的演示数据库；Python 不是应用运行依赖。


## 10. Git 协作与提交规范

以 `main` 为主分支；新功能和修复从最新主分支创建独立工作分支。修改前检查 `git status`、当前分支与远程地址，保留其他人的未提交工作。完成后运行相关测试、检查 `git diff` 和暂存内容，确认没有密钥、运行数据及无关文件，使用 Conventional Commits 提交并推送工作分支；不擅自合并、强制推送或删除分支。项目级完整规则见 [AGENTS.md](AGENTS.md)。

示例提交类型：`feat`（新增功能）、`fix`（修复）、`refactor`（重构）、`docs`（文档）、`test`（测试）、`chore`（维护），例如 `docs: 补充部署说明`。

裁判文书、标注数据和课程资料在加入版本管理前必须确认隐私、来源和上传授权；私有仓库也不是上传敏感数据的许可。

### 示例数据与本地原始文书

仓库提供 `synthetic-ordinary.txt` 和 `synthetic-guiding.txt`，均为虚构教学数据，供初始化演示任务使用。`case-ordinary.txt` 和 `case-guiding.txt` 是仅在原机器保留的原始文书，已从 Git 历史排除并忽略，不需要复制给其他组员。Maven 构建和 Docker 构建上下文也排除这两份文件；如曾构建过旧版本，请在确认构建目录可清理后执行 `mvn clean` 清除旧产物，再重新构建。不要上传备份或旧构建产物。
