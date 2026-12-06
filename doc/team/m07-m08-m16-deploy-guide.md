# M07/M08/M16 部署与操作说明

适用模块：M07 借阅与审批、M08 气象采集与管理、M16 待办/公告/消息。

## 1. 环境

| 项 | 要求 |
|---|---|
| JDK | 17 |
| MySQL | 8.0+（本项目使用 8.4） |
| Maven | 3.8+ |
| 端口 | 8081（context-path `/`） |
| 浏览器 | Chrome / Edge 最新版 |

## 2. 数据库初始化

按顺序执行（库名以 `qrs` 或本机 `ry` 为准）：

```sql
-- 若依基础表
source sql/ry_20250417.sql;
-- M07 借阅（表 + 菜单 + 权限点）
source sql/arc_borrow.sql;
-- M08 气象（表 + 菜单 + 城市种子）
source sql/arc_m08_weather.sql;
-- M16 待办/公告/消息（表 + 菜单）
source sql/arc_m16_message.sql;
-- 模块角色授权（M13 多角色时必跑）
source sql/module_role_grants.sql;
```

执行后确认：

```sql
select count(*) from sys_menu where url in ('/borrow/list','/weather/list','/message/list','/notice/list');
-- 期望 4
select count(*) from sys_role_menu rm join sys_menu m on m.menu_id=rm.menu_id where m.perms like 'weather%';
-- 期望 > 0（否则非管理员看不到气象菜单）
```

## 3. 关键配置（application.yml）

```yaml
weather:
  data-source: open-meteo
  collect-token: ${QRS_WEATHER_TOKEN:qrs-weather-dev-token}
  source-url: ${QRS_WEATHER_URL:https://api.open-meteo.com/v1/forecast}
  collect:
    enabled: true
    days: 7
    cron: "0 0/30 * * * ?"      # 每 30 分钟采集一次

borrow:
  secret-mask: true              # 档案管理员审批时脱敏密级>1 的标题
  max-user-secret-level: 1       # 普通用户可申请的最高密级
  max-renew-count: 2             # 每张借阅单最多续借次数

message:
  receive-token: ${QRS_MESSAGE_TOKEN:qrs-message-dev-token}
```

数据库账号密码通过运行参数注入，不要提交到仓库：

```
--spring.datasource.druid.master.username=root
--spring.datasource.druid.master.password=******
--spring.datasource.druid.master.url=jdbc:mysql://localhost:3306/qrs?...
```

## 4. 启动

IDEA 打开项目 → 运行 `com.ruoyi.RuoYiApplication` → 控制台出现“若依启动成功” → 浏览器访问 `http://localhost:8081`。

命令行：

```powershell
mvn clean package -DskipTests
java -jar ruoyi-admin/target/ruoyi-admin.jar
```

## 5. 模块入口与操作

| 模块 | 菜单 | 主要操作 |
|---|---|---|
| M07 借阅 | 借阅管理、借阅驾驶舱 | 申请 → 审批 → 借出 → 归还；续借、撤回、导入导出、逾期提醒 |
| M08 气象 | 气象管理 | 立即采集、新增/修改/撤销、组合查询、导入导出、打印统计、城市配置 |
| M16 待办 | 待办与消息 | 待办筛选/办结、消息已读、公告查看 |
| M16 公告 | 公告管理 | 新增/修改、发布/撤回、部门角色可见、草稿导入、导出打印 |

## 6. 采集器部署（可选）

服务端已内置定时采集；Qt 采集器为独立进程：

```powershell
cd tools/qt-weather-collector
$env:PATH = 'D:\dq2\5.10.0\mingw53_32\bin;D:\dq2\Tools\mingw530_32\bin;' + $env:PATH
qmake weather-collector.pro; mingw32-make
$env:QRS_WEATHER_TOKEN='qrs-weather-dev-token'
.\release\weather-collector.exe
```

注意：release 目录需保留 `libeay32.dll`、`ssleay32.dll`（Qt 5.10 的 OpenSSL），否则报 `Error creating SSL context`。

## 7. 常见问题

| 现象 | 原因 | 处理 |
|---|---|---|
| 启动报 `Unknown database` | 库名与配置不一致 | 改 `master.url` 或建库 |
| 启动报 `Access denied` | 账号密码未注入 | 加运行参数 |
| 菜单点开新窗口 | `sys_menu.target` 为空 | `update sys_menu set target='menuItem' where url='/borrow/list';` |
| 非管理员看不到菜单 | 角色未授权 | 执行 `sql/module_role_grants.sql` 后重新登录 |
| 采集 0 条 | 网络不通或城市经纬度为空 | 看采集日志与 IDEA 控制台 WARN |
| 天气行变灰 | 采集时间超过 6 小时 | 点“立即采集”恢复 |
| 借阅标题显示“密级受限档案” | 档案密级>1 且当前用户非管理员/审计员 | 符合预期，管理员登录可见真实标题 |
