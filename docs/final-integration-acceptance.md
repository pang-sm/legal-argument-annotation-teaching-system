# 最终整合与验收记录

2026-12-28 · `integration/final-quality-review` · 目标分支 `main`

## 结论

可在本地隔离环境开展课程答辩并交付源码，建议以 1366×768 或更宽的 Chromium 窗口演示。保留 Draft，等待负责人审查。正式口径审批、生产部署与真实专家意见不在本次合成验收范围内。

## 版本与冲突处理

| 来源 | 实际 HEAD | 内容 |
| --- | --- | --- |
| main | `e979e1046092590602d7a042508a48cbb96183a7` | 最新共同基线，含既有登录与介绍设计 |
| [可靠性 #13](https://github.com/pang-sm/legal-argument-annotation-teaching-system/pull/13) | `478e6656a7908920e861a7dd0d67cd53aee55daf` | 12 次提交，53 个文件。处理会话、未保存保护、提交重试、裁定目标、版本有效性和回归测试。见[分支报告](core-reliability-review.md) |
| [体验 #12](https://github.com/pang-sm/legal-argument-annotation-teaching-system/pull/12) | `3eb89a2c8ec781d52bb947a453632f62df5cbf17` | 5 次提交，19 个文件。提供任务流程、标注预览、裁定导航、核验清单、时间线及教学差异展示。见[分支报告](professional-ux-review.md) |

独立工作树从 main 建立。先以 `3b9f3d9` 合入可靠性，再以 `dc3f0ac` 合入交互分支。两个合并提交均保留父提交。代码和验收脚本截至 `9a604476918872990d41496f1bfc55741e7c6eae`，其后补充交付文档。

- 首页逐段合并读取、写入反馈和进度组件。裁定页保留按阶段与操作目标绑定的理由、重试和失效逻辑，将图示确认和最终确认条件传入新核验清单，保留图示表达式和结果入口。
- 检查自动合并后的模板绑定。关系状态使用现有 relationOpen 和 relationBlock。跨筛选定位先恢复可见区域再滚动。核验面板明确区分尚未冻结、来源失效、要素缺失和待复核。
- 列表原来只统计个人快照，可能计入已撤回来源。服务端改为按有效作者、本人资格、示范任务及冻结轮判定，返回三个只读进度字段。公开示范不返回个人进度。接口见[说明](api-reference.md)。

## 测试证据

Windows、Temurin 21、Maven 3.9.9、Node 24.18.0、npm 11.16.0、Python 3.11.9、Playwright 1.62.0 和 Chromium。使用独立 loopback 端口、随机演示口令、合成数据和仓库外存储。

| 检查 | 实测结果 |
| --- | --- |
| 后端 `mvn -B package` | 262 通过，失败、错误、跳过均为 0。Surefire 报告共 28 个 IT 类 192 项、11 个 Test 类 70 项。Spring Boot JAR 打包并启动成功 |
| 数据库 | PostgreSQL 16.6 真实进程。最终 JAR 在新 initdb 空库从 Empty Schema 应用全部 21 版迁移至 V21。另有 MigrationUpgradeIT、事务、回滚与并发测试 |
| 前端 | 新工作树 npm ci 成功。独立 typecheck、44 个文件的 253 项测试及生产 build 均以 0 退出 |
| 脚本与部署 | Windows PowerShell 5.1 行为回归 41 项通过。Compose 基于示例配置解析通过。Docker Desktop Linux 引擎管道不可用，未启动容器 |
| 正式任务 | 浏览器通过登录表单进入各演示账号。创建文书和任务、两份独立切割、登记一致率、统一切割、双人独立标注、冻结、差异比较、两次要素裁定和一次子树采纳、登记疑问与模拟复核意见、图示确认、最终确认、两次导出均成功 |
| 失效与重建 | 上述任务导出后判定来源失效返回 204，当前成果退出有效状态，旧版两种导出均禁用。作者修订并重新提交，创建第二轮返回 200，页面显示已冻结，旧成果仍失效 |
| 教学 | 教师通过页面基于已发布示范创建活动，发布 v1，学生保存、提交并查看反馈。另测两名学生分别基于 v1、v2 作答、历史反馈不漂移、指南定位、教师汇总及关联笔记。另用浏览器单独复跑扩展的教学步骤。发布前直接提交的快照无分数，发布后也不追溯计分。发布前保存草稿、发布后提交的另一名学生获得 v1 反馈 |
| 浏览器显示 | 1920×1080、1440×900、1366×768、1280×800、1024×768、390×844 各检查登录、介绍、管理、创建、标注、裁定、教师及学生共 48 个组合。检查路由、标题、页面异常与根元素溢出，另核验公开页导航控件位置。抽查截图发现并修复窄屏导航挤压。另含 360×740，七档宽度均跑通注册切换、介绍试标和返回登录 |

最后一轮新库的合成正式任务为 `48ae81a6-5b4c-482e-a46d-dafe18b796ab`，最终快照 `577ea3eb-8f60-4ed7-a905-5d74c61c4672` 在后续失效用例中按预期退出有效状态。新教学活动为 `d5c7f9e0-23ac-485d-98e9-72ccbb8a0363`，追加的发布时序活动为 `2135ded2-59eb-46b8-8d5b-f6e2332df6ca`。这些标识仅用于关联本次本机日志，复跑会生成新值。

## 15 项重点回归

| 项 | 结果与依据 |
| --- | --- |
| 1 新界面事件 | 浏览器捕获实际写请求与响应，校验裁定目标、理由和服务端状态。WorkbenchRedesign 与 AdjudicationCorrectness 覆盖失败重试 |
| 2 未保存保护 | 待添加关系、复核意见跨页签保留。浏览器取消离页、注销、刷新、关闭，组件测试覆盖结果不明时的保护 |
| 3 退出 | 取消时不发送注销，正常退出后身份接口 401。Logout 与 SessionRefresh 覆盖网络异常、身份切换 |
| 4 关系提交 | 只选参数时禁提交。首次试跑中 IS 参与支持关系被服务器以 422 拒绝，已在构建器按指南提前阻止。改回命题标签后保留参数并完成提交 |
| 5 工作流 | HomeView、taskWorkflow 与 ComparisonRoundIT 验证三人任务至少两名有效作者、本人已交、退修、已冻结和受阻状态。未确认示范稿禁发布 |
| 6 裁定进度 | 按服务器草稿有效标签和未处理关系计算。清单测试验证缺要素或未冻结不能最终确认 |
| 7 理由 | 逐片段比较请求 targetKey 和输入理由，成功清空，失败后跨目标须重新输入。按阶段分别保存 |
| 8 比较轮 | 浏览器实际走过 FROZEN、BLOCKED、新轮 FROZEN。成员退出和撤回的差异见 ComparisonRoundIT |
| 9 专家复核 | 存在待处理问题时核验清单提示阻断并禁用最终确认。登记意见、确认人和依据后再确认图示和成果 |
| 10 旧成果 | 历史只读，禁用新导出。另验证替代版本跳转、导出时失效与旧请求晚到。保留历史供追溯 |
| 11 角色权限 | 注册、申请、审批、角色分配、退出用浏览器验证。成员更新后列表重读。页面恢复可见或获得焦点时核对账号角色，身份不符不接管旧编辑。服务端逐请求鉴权 |
| 12 评分 | 按服务端可计分项区分漏答、误答、未计分，按答案版本区分教师热点，切换快照清空旧筛选。TeachingFeedbackIntegration 和教学浏览器流程通过 |
| 13 原文、图与导出 | 合成文本含补充平面字符。比对统一切割及 JSON 原文、页面与 JSON 的 S(P1, P2)、SVG 与 JSON 的快照、内容哈希和切割 ID，核验两份下载的 SHA-256。另有 ExportIT 与脱敏元数据检查 |
| 14 登录与介绍 | 保留既有插画、动效、文案和入口。登录表单、轮播与介绍导航仅调整窄屏布局，六档截图和七档公开页交互复验 |
| 15 无效入口 | 修复公开示范跳入受限成果、缺稿仍可发布、空图仍可导出 SVG 等入口。合成数据仅用于测试和演示。已测路径未发现新增假业务数据，未穷举所有条件按钮 |

## 复跑与发布边界

在 backend 运行 `mvn -B package`。在 frontend 依次运行 `npm ci --no-audit --no-fund`、`npm run typecheck`、`npm test -- --maxWorkers=2`、`npm run build`。按 README 启动独立空库和独立存储，启用演示初始化。下列示例假设后端 18377、Vite 15377 且代理指向该后端。安装 Python Playwright 和 Chromium，在同一终端将 LAWARG_TEST_PASSWORD 设置成该隔离库初始化使用的演示口令。不得连接真实库。

```powershell
$api = 'http://127.0.0.1:18377'
$ui = 'http://127.0.0.1:15377'
$out = Join-Path $env:TEMP ([guid]::NewGuid().ToString())
New-Item -ItemType Directory -Path $out | Out-Null
python scripts/verify-api-flows.py --base-url $api --isolated-test-approval --output "$out/flow.json"
python scripts/verify_final_browser.py --browser-url $ui --isolated-test-approval --fixture "$out/flow.json"
python scripts/verify-api-flows.py --base-url $api --browser-url $ui --isolated-test-approval --reuse-fixture "$out/flow.json" --screenshots "$out/views" --output "$out/browser.json"
powershell -NoProfile -ExecutionPolicy Bypass -File scripts/verify-scripts.ps1
powershell -NoProfile -ExecutionPolicy Bypass -File scripts/package.ps1 -SourceOnly -OutputPath "$out/source.zip"
```

第一步通过管理员正式接口登记仅供合成测试的口径依据并建立已发布示范，未改写仓库中的种子候选状态、阈值或权限，也未用 SQL 直接修改业务记录。第二步在 UI 新建独立正式任务与课堂，读接口用于核验，下载链接由同一会话读取。第三步混合使用 HTTP 夹具与浏览器，并在末尾切换测试指南，须排在最后。复跑整套使用另一空库。

交付前对 ZIP 条目与 Git 跟踪文件进行逐项核对，检查文件内容、私有配置、凭据特征、案号和身份证模式、调试输出与构建目录。种子仅保留两份明确标识的合成文本。模式扫描无法证明所有自由文本均已脱敏。验收日志、截图、测试库和生成文件均留在源码包外。

**尚存限制**　持续停留在前台时不会实时推送其他窗口的权限或任务变化，跨用户调整后须刷新任务数据。未测 Firefox、Safari、真实移动设备、Node 20/22、实际生产库升级、容器运行及生产负载。公开示范使用既有演示资源。正式一致性公式、缺失边界与多人聚合规则仍需负责人批准。专家意见为隔离模拟记录，不能用作真实专业审查。

**答辩建议**　用独立浏览器上下文预登录各角色，预备一份已发布示范和一份已完成双人切割的备用任务。先演示双人切割及严格大于 80% 的门槛，再以一个标签分歧和一条支持关系展示冻结与裁定。先展示复核阻断，再登记模拟意见、确认图示、生成结果并导出。随后切换到教师建课、学生保存草稿、发布答案、学生提交与教师汇总。来源失效与重建放在单独任务，保留主展示成果。
