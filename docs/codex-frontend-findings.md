# 第二轮前端审查与修复记录

## 范围和依据

本次负责 frontend/，没有修改后端、部署脚本或真实业务数据，没有提交或推送。阅读了全部前端页面、共享组件、会话/路由/API类型与工具，核对 AnnotationController、TeachingController、TaskViewService、TaskAccess、SegmentationService/AnnotationService 相关行为与 SVG 渲染实现。对照原始《按阶段组织需求》、v1.2 修订版指南的颗粒度、类型、关系、图示与流程章节、完整设计的相关模块/API及第7章交互设计，以及上级 LegalAnnotationPrototype 的说明、权限矩阵和 diagram.js。未以原型 localStorage 的安全边界替代后端授权。

## 已修复问题与验证

| 编号 | 原问题与原因 | 修复 | 回归证据 |
| --- | --- | --- | --- |
| F01 | Workbench 一个 dirty 同时代表个人切割与结构化草稿，保存其中一个会允许提交另一个未保存的旧版本；提交后 loadAll 又覆盖其他阶段输入 | 拆出 useSegmentationProposal 和 useAnnotationDraft，分别管理修订号、dirty 与加载/保存/提交；跨阶段切换保留状态，提交只刷新相关对象 | WorkbenchView.spec 的两个跨阶段保存测试 |
| F02 | 正式要素列表显式过滤 SM-C，与指南 §4.2.4 不符 | 按服务端指南字典保留所有命题叶标签 | WorkbenchView.spec 的 SM-C 测试 |
| F03 | 已统一切割后，文本切割阶段左栏显示统一版而中栏编辑个人版；扩展字符末尾标点的 CP 偏移与 UTF-16 length 比较 | 切割阶段左栏明确显示个人提案；候选使用 cpLength，提交保持码点区间 | WorkbenchView.spec 的扩展汉字、末尾候选与提交 spans 断言 |
| F04 | SUBMITTED 提案仍显示可修改/保存操作，但后端明确拒绝修改 | 提交后的个人提案只读；结构化草稿仍可继续修订，未改变后端规则 | WorkbenchView.spec 的只读提案测试 |
| F05 | 统一切割变化后只提示历史失效，却没有建立新版草稿入口 | 显式确认后携带 activeSegVersionId 和旧草稿修订号 PUT 空白草稿，保留历史提交；失败保留旧草稿 | WorkbenchView.spec 的失效草稿重建测试；后端代理同步校验当前切割 |
| F06 | 同一 Vue 页面换路由 ID 时实例被复用，setup 中 const taskId/activityId 沿用上一对象 | 根路由组件按 route.path 设 key，重新加载目标对象 | App.spec 的 one→two 对象切换测试 |
| F07 | 学生/管理员仍有正式任务或活动入口，多数业务路由无角色条件；活动 ID 还被误用于拼接任务导航 | 按实际角色隐藏入口、补路由角色守卫、只从 /tasks/ 取 taskId；成员归属与读写资格继续由后端逐请求校验 | router.spec 的6个越权路径和正向路径；App.spec 的导航测试 |
| F08 | 首页创建者的“进入任务”被送到无裁定资格页面，学生首页还存在 /tasks 入口 | 按 canAnnotate / canAdjudicate / 只读成果选择入口，学生提供教学活动入口 | HomeView.spec 的2个用例 |
| F09 | 图边总从上沿连下沿，同层/反向边穿越图元；左栏选择未高亮右图；多个图共用 marker ID | 中心连线与矩形/圆形边界求交，保持方向；选中片段传给 GraphCanvas；每实例独立 marker ID | GraphCanvas.spec 增加同层方向、片段高亮和同页多图测试；后端 SVG 使用同公式 |
| F10 | 已确认范围后再次改起止点，scopeId 仍指向旧范围 | 边界变化清除确认，重新确认前不能创建任务；确认期间禁用边界输入 | DocumentScope.spec，含扩展字符正文预览断言 |
| F11 | 成果版本切换请求失败或返回乱序，旧正文可能仍以新选中版本显示和导出 | 切换立即清空旧 bundle，显示加载/错误，仅接受当前选中版本响应，禁止未加载/无效成果导出 | ResultLoading.spec 的切版失败测试 |
| F12 | DEMO 案例切换失败仍残留上一案例原文与答案 | 切换清空全部派生数据，按请求序号安装整套结果，显示错误并保留重选入口 | DemoLoading.spec 的切案失败测试 |
| F13 | 试标文字声称可取消提交，实际没有确认；S/A/M 可以误加3个参数；扩展字按 UTF-16 长度计数 | 提交确认可取消并保留草稿，二元关系前端校验，CP 长度显示；请求期间禁止编辑造成保存状态丢失 | TeachingViews.spec 的提交取消、参数与CP长度测试 |
| F14 | 教师“刷新汇总”直接 await，无异常捕获，产生未处理 Promise rejection | busy 状态、统一错误提示，失败保留已有汇总 | TeachingViews.spec 的真实失败回归 |

所有新增缺陷测试先在原行为下观察失败，再实施修复。原有 17 个测试全部保留，新增 29 个；共 46 个。没有修改后端校验规则、指南标签定义、关系有序性、独立盲标资格、80%门槛或最终确认流程。

## 检查后保留的原行为

- cpLength / toCp / toUtf16 / sliceCp 对扩展区汉字与 emoji 的既有边界换算正确，原有测试保留。
- GraphCanvas 按服务端同一 GraphView 绘图；S/A/J/M/I 符号、点击图元定位原文、关系高亮不改为前端另行推断语义。
- 独立试标提交前只请求本人 attempt，不请求 answer-key 或 feedback；增加测试证明没有提前展示标准值。已发布 DEMO 为独立学习入口，后端明确允许任意已登录用户读取，继续保留。
- 原任务列表、裁定采纳、撤销、复核、角色审批、指南版本、JSON/SVG 导出按钮均有真实 API 操作；未发现需要用假数据替换的空按钮。登录页预置账号明确标注本地演示，不能当作生产凭据。
- 空关系合法；JSON 空 roots 不伪造图；未实现 Excel/PNG/JPG 已在成果页披露，没有声称完成这些格式。

## 本轮仍需明确的边界

- 本代理只运行组件/路由/工具测试和构建；实际浏览器全流程、ZIP解压部署及跨账号服务端授权由主代理独立验收，不在本文冒充已通过。
- 当前 Activities/Activity 页面成员选择只列 STUDENT，服务端另允许 TRAINED_ANNOTATOR；该培训成员选择缺口尚未扩展。
- 当前裁定逐片段操作表只提供前两份提交的快捷采纳，虽然并排列和关系列表会展示更多成员；超过两位标注员的完整快捷采纳仍有界面缺口。
- 当前试标关系构建器只提供片段参数，正式工作台支持子关系；教学端尚无嵌套子关系构建入口。
- 某些已有列表页面捕获加载失败后显示 toast 并维持空列表；本轮没有把所有列表统一重构成独立错误页。教师汇总的未处理拒绝已单独修复。

## 实际验证

- `npm test -- --maxWorkers=1 --minWorkers=1`：12 个文件、46 个测试全部通过，104.87 秒。
- 默认并发 `npm test` 曾出现路由懒加载编译超时（同时另有后端测试负载），没有降低业务断言；路由测试现隔离页面编译，仍运行真实路由守卫。最终主代理可复用上述单 worker 命令。
- `npm run build`：早先一轮 TypeScript + Vite 构建成功；最终源码构建结果见主代理汇总。
- 按原文件分别保留 LF/CRLF；用 `git -c core.whitespace=blank-at-eol,blank-at-eof,space-before-tab,cr-at-eol diff --check -- frontend` 检查通过。
