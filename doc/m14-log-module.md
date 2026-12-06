# M14日志管理模块说明

## 1.模块定位

M14日志管理模块把系统运行、用户登录、用户操作、档案业务、权限审计和定时任务日志统一到一个查询入口。页面只保留两个一级入口：

- 系统日志：查询系统运行、用户操作、档案业务、权限审计和定时任务记录
- 登录日志：查询用户登录时间、账号、IP、地点、浏览器和操作系统

系统日志页面提供日期、日志类型、关键字和结果筛选；登录日志页面提供日期、账号和结果筛选。系统日志页面保留按日志类型统计的柱状图，登录日志页面不显示登录成功/失败统计图。

日志查看权限固定给超级管理员、系统管理员（`arc_system`）和安全审计员（`arc_auditor`）。普通用户和档案管理员不能查看日志。日志菜单不会作为普通角色权限被授予，权限管理接口会拒绝包含 `archive:log:view` 的授权请求。

## 2.使用方式

### 2.1打开页面

登录固定岗位账号后，从日志管理菜单进入：

- `/archive/log`：系统日志
- `/archive/log/login`：登录日志

旧若依入口 `/monitor/operlog`、`/monitor/logininfor` 和 `/monitor/jobLog` 不再提供独立的增删改查页面，统一跳转到日志模块或由统一异常处理返回不可用提示。

### 2.2查询和查看详情

页面输入筛选条件后点击“查询”。系统日志支持四种日志类型：运行异常、用户操作、档案业务、权限审计。点击列表中的“详情”可打开单页记录，查看统一字段、原始详情和记录来源。

登录日志详情会显示设备信息：操作系统、浏览器、登录地点和登录消息。

### 2.3人工运行记录

系统管理员可以点击“新增运行记录”，填写标题、内容、结果和发生时间。人工运行记录属于 `RUN` 类型，保存到 `arc_log_note`，修改时必须填写修改原因，删除采用逻辑删除并保存删除原因。每次新增、修改或删除都会在 `arc_log_revision` 写入一个版本快照，原记录不会被无痕覆盖。

“审计意见”和“更正说明”不属于当前功能范围，页面不提供对应入口，统一日志视图也不显示旧的非 `RUN` 人工说明数据；历史数据库记录不会被脚本删除。

### 2.4导出和打印

点击“导出”下载当前筛选条件下的全部CSV数据，不只导出当前分页。点击“打印”打开完整查询结果表格，浏览器随后调用打印预览。打印表格包含表头、筛选条件、生成账号和生成时间。

### 2.5日志清理

系统管理员可在“日志清理”中查看保存周期、修改保存天数、执行清理和查看清理记录。默认保存180天，修改后自动清理固定开启。系统已有的清理任务默认每天凌晨3点执行，任务调用 `archiveLogTask.clean`。

手动清理和定时清理都会删除保存期限以前的数据库日志，并清理 `logs` 目录中过期的按日滚动文件，执行结果写入 `arc_log_cleanup`。

## 3.数据来源和统一数据模型

统一系统日志查询使用数据库视图 `arc_log_view`，视图直接联合已有日志表和新增运行日志表，不复制历史日志：

| source | 数据来源 | category |
| --- | --- | --- |
| `OPER` | `sys_oper_log` | 用户操作 |
| `ARCHIVE` | `arc_audit_event` | 档案业务 |
| `PERMISSION` | `arc_permission_grant_history` | 权限审计 |
| `RUNTIME` | `arc_runtime_log` | 运行异常 |
| `JOB` | `sys_job_log` | 运行异常 |
| `NOTE` | `arc_log_note` 中 `kind='RUN'` 的人工记录 | 运行异常 |

视图统一输出以下字段：

- `source`：日志来源
- `id`：来源表主键
- `category`：日志类型
- `title`：事件标题
- `action`：动作或调用目标
- `actor_name`：账号或记录主体
- `event_time`：发生时间
- `result`：成功、失败或拒绝
- `ip_address`：IP地址
- `object_code`：档案编号或关联对象
- `detail`：参数、返回值、异常或业务详情
- `record_type`：自动记录或人工记录

登录日志不加入 `arc_log_view`，由 `ArchiveLogService` 从 `sys_logininfor` 派生出统一字段。设备信息拼接到登录详情中，避免修改若依原登录日志表结构。

## 4.新增表结构

### 4.1`arc_runtime_log`运行日志表

用于记录系统启动、异常和拒绝访问等运行事件。

| 字段 | 类型 | 说明 |
| --- | --- | --- |
| `log_id` | BIGINT | 主键 |
| `title` | VARCHAR(200) | 事件标题 |
| `detail` | TEXT | 事件详情 |
| `result` | VARCHAR(8) | 结果 |
| `actor_name` | VARCHAR(64) | 账号 |
| `ip_address` | VARCHAR(128) | IP地址 |
| `event_time` | DATETIME | 发生时间 |

### 4.2`arc_log_note`人工运行记录表

保存系统管理员填写的人工运行记录和逻辑删除状态。

| 字段 | 类型 | 说明 |
| --- | --- | --- |
| `note_id` | BIGINT | 主键 |
| `kind` | VARCHAR(16) | 当前新增记录固定为 `RUN` |
| `title` | VARCHAR(200) | 标题 |
| `content` | TEXT | 内容 |
| `result` | VARCHAR(8) | 结果 |
| `event_time` | DATETIME | 发生时间 |
| `deleted` | TINYINT | 逻辑删除标记 |
| `reason` | VARCHAR(500) | 最近一次修改或删除原因 |
| `actor_name` | VARCHAR(64) | 创建账号 |
| `create_time` | DATETIME | 创建时间 |
| `update_time` | DATETIME | 更新时间 |

### 4.3`arc_log_revision`人工记录版本表

每次人工记录新增、修改和逻辑删除时保存完整快照。

| 字段 | 类型 | 说明 |
| --- | --- | --- |
| `revision_id` | BIGINT | 主键 |
| `note_id` | BIGINT | 对应人工记录 |
| `title`、`content`、`result`、`event_time` | - | 当时的记录内容 |
| `deleted` | TINYINT | 当时的删除状态 |
| `reason` | VARCHAR(500) | 当次变更原因 |
| `actor_name` | VARCHAR(64) | 变更账号 |
| `revision_time` | DATETIME | 版本时间 |

### 4.4`arc_log_policy`保存策略表

当前使用主键为1的单行策略记录：

- `retention_days`：保存天数，默认180
- `auto_clean`：兼容字段，模块固定写为1，页面不再提供开关

### 4.5`arc_log_cleanup`清理记录表

保存每次清理的截止时间、删除数量、执行结果、文件删除摘要和执行账号。

## 5.后端协作关系

### 5.1统一服务

`ruoyi-system/src/main/java/com/ruoyi/system/service/ArchiveLogService.java`是日志模块核心服务，负责：

- 固定岗位鉴权
- 组合查询、分页和全量查询
- 系统日志统计、详情和登录日志派生
- 人工运行记录增改和逻辑删
- 人工记录版本快照
- 保存策略、过期数量和清理执行
- 按日滚动文件清理
- 运行事件写入

### 5.2页面控制器

`ruoyi-admin/src/main/java/com/ruoyi/web/controller/archive/ArchiveLogController.java`提供页面、列表、统计、详情、表单、CSV导出、打印、策略和清理接口。控制器不直接拼接业务查询，统一调用 `ArchiveLogService`。

### 5.3若依操作日志接入

`LogAspect`继续负责带有 `@Log` 的业务操作日志，并补充识别 `AjaxResult` 返回失败状态。日志模块控制器的人工记录、修改、删除、导出和打印接口也使用 `@Log`，因此这些管理行为会继续进入 `sys_oper_log`。

### 5.4运行异常接入

`GlobalExceptionHandler`在拒绝访问、运行异常、业务异常等处理路径调用 `AsyncFactory.recordRuntime`。`AsyncFactory`异步取得 `ArchiveLogService`，写入 `arc_runtime_log`，不阻塞原异常响应。

### 5.5小程序登录接入

`MobileAuthController`的登录和绑定成功/失败会调用若依原有 `AsyncFactory.recordLogininfor`，写入 `sys_logininfor`。`ArchiveBindingServiceImpl.buildSession`在会话中补充 `loginName`，供登录日志记录账号使用。口令和令牌不写入日志。

### 5.6定时清理接入

`ruoyi-framework/src/main/java/com/ruoyi/framework/config/ArchiveLogTask.java`注册 `archiveLogTask` Bean，Quartz任务调用其 `clean()` 方法，再由 `ArchiveLogService.scheduledClean()`执行清理。SQL脚本插入或更新 `sys_job`中的 `archiveLogTask.clean`，默认cron为 `0 0 3 * * ?`。

### 5.7权限和菜单接入

`ArchivePermissionService.protectRoleMenus`拒绝把 `archive:log:view`授予普通角色；`SysMenuServiceImpl`只给超级管理员、有效的 `arc_system` 和 `arc_auditor`补出日志菜单。SQL脚本把三个固定角色关联到日志菜单，并删除旧日志按钮。

### 5.8原有业务操作记录迁移

档案登记、附件、借阅和用户组页面不再展示旧的操作记录；原有业务服务仍保留必要的审计写入、版本、审批和借阅业务事实。旧的附件统计/操作记录查询方法和旧入口已删除，统一日志视图负责集中查询。

## 6.SQL脚本

- `QRS/sql/m14_log.sql`：已有数据库升级脚本，创建日志表、视图、菜单、固定角色关联和清理任务
- `QRS/sql/setup_qrs.sql`：完整初始化脚本，包含与 `m14_log.sql`一致的M14内容

部署已有数据库时执行 `m14_log.sql`。新环境按项目原流程执行 `setup_qrs.sql`。脚本只创建或更新日志模块对象，不复制已有日志数据。

## 7.维护注意事项

1. 修改统一日志字段时，要同时修改 `ArchiveLogService`的查询映射、页面字段和两个SQL脚本中的 `arc_log_view`
2. 新增日志来源时，需要补充视图分支、详情查询来源判断、清理表配置和本文档
3. 不要通过普通权限管理页面授予 `archive:log:view`
4. `arc_log_note.kind`当前新增固定使用 `RUN`，不要把已删除的审计意见或更正说明重新接回页面
5. 修改默认清理时间时，同时更新 `QRS/sql/m14_log.sql`和 `QRS/sql/setup_qrs.sql`中的 `sys_job`语句
6. `setup_qrs.sql`包含项目全量初始化数据，执行前应先处理项目自身的基础数据和数据库环境问题
