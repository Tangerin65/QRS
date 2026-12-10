# M03 档案分类管理

## 安装

环境：JDK 17、Maven、MySQL 8。

1. 新空库执行 `sql/setup_qrs.sql`；已有项目库执行 `sql/upgrade_qrs.sql`。两个入口均已包含分类、模板和档案集所需结构，具体步骤参见 [数据库说明](../sql/README.md)。
2. 将 `ruoyi-admin/src/main/resources/application-local.example.yml` 复制为 `config/application-local.yml`，在本地副本填写数据库连接。在项目根目录运行 `mvn verify`，再运行 `java -jar ruoyi-admin/target/ruoyi-admin.jar --spring.profiles.active=druid,local`。
3. 登录系统，在左侧打开「档案分类管理」。普通角色在「系统管理 → 角色管理」中授权。变更权限后，重新登录查看。
   - `arc:category:view`：目录树、列表、详情、打印、导出。
   - `arc:category:manage`：在查看权限基础上，开放新增、编辑、启停、下载模板、导入。

侧边栏「档案配置」下并列提供「档案分类管理」与「元数据模板」入口。分类管理页拆分为「分类目录」与「档案合集」两个页签，启用末级分类行可直接点击「配置模板」快捷跳转；「标签管理」归口在「元数据模板」页签中进入。模板与分类仍分别校验权限，角色管理中的权限节点继续保留。

## 页面操作

- 新增全宗后，从详情点「新增下级」。分类可挂在全宗或分类下。编辑时可调整上级、状态和顺序。
- 输入名称或编码，可同时按类型、状态筛选。统计、打印和导出均使用当前查询的全部结果。统计单位为目录节点。
- 停用目录前先停用其启用的下级。停用保留目录记录和路径，供历史档案查询。
- 导入使用页面下载的 `.xlsx` 模板，编码最多 32 位。同批新增时先填上级，再填下级。每批最多 1000 条；任一行校验失败时整批撤回。

## 建档接入

档案记录保存 `arc_category.category_id`。目录换上级时，节点 ID 保持原值，`category_path` 和所有下级路径同步更新。路径用 ID 表示，如 `/5/21/39`。状态 `0` 为启用，`1` 为停用。

建档模块注入 `ArchiveCatalogService`。调用 `registrationChoices(keyword, allowed)` 获取账号有权使用的启用末级分类，返回 ID、编码、名称和显示路径。保存前在建档事务中调用 `requireRegistrationCategory(categoryId, allowed)`。两处的 `allowed` 均由后端根据当前账号的分类范围计算。历史档案按已保存的分类 ID 查目录，允许读取停用节点。

PC 使用 `/archive/catalog` 和若依会话。IF-040～043 的 REST 路径、字段和业务码以项目接口表为准。

## 档案集成员

执行 `sql/upgrade_qrs.sql` 后，在档案集或逻辑文件夹行点击「档案成员」。可按档号、题名及分类查询，切换到「可加入的已归档档案」后勾选加入。移出仅删除集合关联，原档案、分类归属和原有权限保持原值。集合不表示实体案卷。

- 查询：`GET /archive/catalog/collections/{id}/members`，参数 `keyword`、`categoryId`、`candidates`、`page`、`pageSize`。
- 加入或移出：`POST /archive/catalog/collections/{id}/members`、`POST /archive/catalog/collections/{id}/members/remove`，请求体 `{"archiveIds":[1,2]}`。
- 导出与打印：`GET /archive/catalog/collections/{id}/export`、`GET /archive/catalog/collections/{id}/print`，分别检查档案导出、打印权限及数据范围。

维护成员须有分类管理权限且属于档案管理员或系统管理员岗位；每份档案仍须通过统一档案查看权限校验。查看集合不会取得成员档案的额外权限。加入、移出写入档案业务审计事件。

## 验收步骤

1. 分别用管理员和只读角色从首页菜单打开页面。只读角色可查询、打印和导出。直接提交写请求应被拒绝。
2. 创建两个全宗。在第一个全宗下新增两级分类，再把上级分类移到第二个全宗。检查两级目录的完整路径、子节点 ID 和顺序。
3. 用重复编码新增、把父目录移到自己的下级、停用有启用下级的目录。页面应提示原因。停用末级分类后，在建档分类查询中应找不到它，按 ID 仍能查到。
4. 分别导入包含重复项和有效层级的工作簿。检查错误行号、整批回滚、成功数量和过滤导出的上级编码。
