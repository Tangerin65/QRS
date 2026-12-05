-- M13 增量升级；MySQL 8.0；不包含 DROP，不执行旧菜单到新范围的自动放权迁移。
-- 已有库仅执行本文件；setup_qrs.sql 是空库初始化，禁止在已有库整体执行。
-- DDL 会隐式提交。先备份；与 M13 Java/页面代码同一维护窗口发布。

CREATE TABLE IF NOT EXISTS arc_user_group (
    group_id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    group_code VARCHAR(64) NOT NULL,
    group_name VARCHAR(100) NOT NULL,
    status CHAR(1) NOT NULL DEFAULT '0' COMMENT '0启用 1停用',
    sort_no INT NOT NULL DEFAULT 0,
    remark VARCHAR(500) NOT NULL DEFAULT '',
    create_by VARCHAR(64) NOT NULL,
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_by VARCHAR(64) NOT NULL,
    update_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    UNIQUE KEY uk_arc_group_code (group_code),
    KEY idx_arc_group_status (status, sort_no)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='M13用户组，不代替部门和角色';

CREATE TABLE IF NOT EXISTS arc_user_group_member (
    group_id BIGINT NOT NULL,
    user_id BIGINT NOT NULL,
    joined_by VARCHAR(64) NOT NULL,
    joined_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (group_id,user_id),
    KEY idx_arc_group_member_user (user_id,group_id),
    CONSTRAINT fk_arc_member_group FOREIGN KEY (group_id) REFERENCES arc_user_group(group_id),
    CONSTRAINT fk_arc_member_user FOREIGN KEY (user_id) REFERENCES sys_user(user_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='M13用户组成员';

CREATE TABLE IF NOT EXISTS arc_permission_grant (
    grant_id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    subject_type VARCHAR(8) NOT NULL COMMENT 'USER ROLE GROUP',
    subject_id BIGINT NOT NULL,
    dept_mode VARCHAR(8) NOT NULL COMMENT 'ALL SELECT',
    dept_rules JSON NOT NULL COMMENT '[{"id":100,"children":true}]',
    category_mode VARCHAR(8) NOT NULL COMMENT 'ALL SELECT',
    category_rules JSON NOT NULL,
    max_secret_level INT NOT NULL,
    actions JSON NOT NULL COMMENT '显式允许动作，与岗位功能权限相交',
    title_only TINYINT NOT NULL DEFAULT 0,
    no_download TINYINT NOT NULL DEFAULT 0,
    no_print TINYINT NOT NULL DEFAULT 0,
    valid_from DATETIME NULL,
    valid_until DATETIME NULL,
    status CHAR(1) NOT NULL DEFAULT '0' COMMENT '0启用 1停用 2已撤销且不可恢复',
    revoke_reason VARCHAR(500) NOT NULL DEFAULT '',
    create_by VARCHAR(64) NOT NULL,
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_by VARCHAR(64) NOT NULL,
    update_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    KEY idx_arc_grant_subject (subject_type,subject_id,status),
    KEY idx_arc_grant_time (status,valid_until),
    CONSTRAINT ck_arc_grant_subject CHECK (subject_type IN ('USER','ROLE','GROUP')),
    CONSTRAINT ck_arc_grant_status CHECK (status IN ('0','1','2')),
    CONSTRAINT ck_arc_grant_secret CHECK (max_secret_level >= 0),
    CONSTRAINT ck_arc_grant_window CHECK (valid_until IS NULL OR valid_from IS NULL OR valid_until > valid_from)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='M13档案范围授权';

CREATE TABLE IF NOT EXISTS arc_permission_grant_history (
    history_id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    grant_id BIGINT NULL COMMENT '用户组事件时为空',
    event_type VARCHAR(32) NOT NULL,
    before_json JSON NULL,
    after_json JSON NULL,
    actor_id BIGINT NOT NULL,
    actor_name VARCHAR(64) NOT NULL,
    reason VARCHAR(500) NOT NULL,
    event_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    KEY idx_arc_grant_history (grant_id,history_id),
    KEY idx_arc_grant_history_actor (actor_id,event_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='M13授权及组成员变更历史，应用只追加';

SET @m13_ddl = (SELECT IF(COUNT(*)=0,
    'ALTER TABLE arc_archive ADD COLUMN creator_user_id BIGINT NULL COMMENT ''M13稳定创建人，无法回填时禁止认领''',
    'DO 0') FROM information_schema.columns
    WHERE table_schema=DATABASE() AND table_name='arc_archive' AND column_name='creator_user_id');
PREPARE m13_stmt FROM @m13_ddl;
EXECUTE m13_stmt;
DEALLOCATE PREPARE m13_stmt;

-- 只回填唯一匹配的登录名；不按姓名猜测，不覆盖已经有ID的数据。
UPDATE arc_archive a JOIN (
    SELECT login_name, MIN(user_id) user_id FROM sys_user GROUP BY login_name HAVING COUNT(*)=1
) u ON u.login_name COLLATE utf8mb4_general_ci=a.create_by COLLATE utf8mb4_general_ci
SET a.creator_user_id=u.user_id WHERE a.creator_user_id IS NULL;

SET @m13_ddl = (SELECT IF(COUNT(*)=0,
    'ALTER TABLE arc_archive ADD INDEX idx_arc_creator_status (creator_user_id,archive_status,del_flag)',
    'DO 0') FROM information_schema.statistics
    WHERE table_schema=DATABASE() AND table_name='arc_archive' AND index_name='idx_arc_creator_status');
PREPARE m13_stmt FROM @m13_ddl;
EXECUTE m13_stmt;
DEALLOCATE PREPARE m13_stmt;

START TRANSACTION;
-- 不覆盖同名旧角色，不自动给历史用户分配角色，不生成默认全范围授权。
INSERT INTO sys_role(role_name,role_key,role_sort,data_scope,status,del_flag,create_by,create_time,remark)
SELECT x.role_name,x.role_key,x.n,'1','0','0','admin',NOW(),'M13预设岗位；成员由受控初始化配置'
FROM (SELECT '普通用户' role_name,'arc_user' role_key,10 n UNION ALL
      SELECT '档案管理员','arc_archivist',11 UNION ALL
      SELECT '系统管理员','arc_system',12 UNION ALL
      SELECT '安全审计员','arc_auditor',13) x
WHERE NOT EXISTS(SELECT 1 FROM sys_role r WHERE r.role_key=x.role_key);

INSERT INTO sys_menu(menu_name,parent_id,order_num,url,target,menu_type,visible,is_refresh,perms,icon,create_by,create_time,remark)
SELECT '档案权限管理',0,11,'/archive/permission','menuItem','C','0','1','arc:permission:view','fa fa-shield','admin',NOW(),'M13'
WHERE NOT EXISTS(SELECT 1 FROM sys_menu WHERE perms='arc:permission:view');

INSERT INTO sys_menu(menu_name,parent_id,order_num,url,target,menu_type,visible,is_refresh,perms,icon,create_by,create_time,remark)
SELECT x.n,p.menu_id,x.s,'#','','F','0','1',x.perm,'#','admin',NOW(),'M13'
FROM (SELECT '维护用户组和授权' n,1 s,'arc:permission:manage' perm UNION ALL
      SELECT '导入授权',2,'arc:permission:import' UNION ALL
      SELECT '导出授权',3,'arc:permission:export' UNION ALL
      SELECT '打印授权',4,'arc:permission:print' UNION ALL
      SELECT '授权历史与统计',5,'arc:permission:audit') x
CROSS JOIN (SELECT MIN(menu_id) menu_id FROM sys_menu WHERE perms='arc:permission:view') p
WHERE p.menu_id IS NOT NULL AND NOT EXISTS(SELECT 1 FROM sys_menu m WHERE m.perms=x.perm);

INSERT INTO sys_menu(menu_name,parent_id,order_num,url,target,menu_type,visible,is_refresh,perms,icon,create_by,create_time,remark)
SELECT '打印档案检索结果',p.menu_id,90,'#','','F','0','1','archivePrint','#','admin',NOW(),'M13区分打印与检索'
FROM (SELECT MIN(menu_id) menu_id FROM sys_menu WHERE perms='archiveQuery') p
WHERE p.menu_id IS NOT NULL AND NOT EXISTS(SELECT 1 FROM sys_menu WHERE perms='archivePrint');

-- M05检索入口在当前汇总初始化脚本中未包含，补齐已实现入口。
INSERT INTO sys_menu(menu_name,parent_id,order_num,url,target,menu_type,visible,is_refresh,perms,icon,create_by,create_time,remark)
SELECT '档案检索',0,8,'/records/search','menuItem','C','0','1','archiveSearch','fa fa-search','admin',NOW(),'M05 检索入口，M13兜底'
WHERE NOT EXISTS(SELECT 1 FROM sys_menu WHERE perms='archiveSearch');

-- 只绑定当前已存在的菜单。未实现模块不凭空增加可执行业务入口。
INSERT INTO sys_role_menu(role_id,menu_id)
SELECT r.role_id,m.menu_id FROM sys_role r JOIN sys_menu m ON (
 (r.role_key IN ('arc_user','arc_archivist') AND m.perms IN (
 'archiveWorkbench','archiveQuery','archiveSearch','archiveAdd','archiveEdit','archiveDelete','archiveView',
 'archiveImport','archiveExport','archivePrint','archiveSubmit','archiveFileView','archiveFileUpload',
 'archiveFileDelete','archiveFilePreview','archiveFileDownload','archiveFilePrint'))
 OR (r.role_key='arc_archivist' AND m.perms IN ('archiveArchivingQuery','archiveArchivingSubmit',
 'archiveArchivingReturn','archiveBatchQuery','archiveLocationQuery','archiveLocationManage',
  'archiveOcrRead','archiveOcrSubmit','archiveOcrCorrect','archiveOcrExport',
 'arc:category:view','arc:category:manage','arc:meta:view','arc:meta:manage'))
 OR (r.role_key='arc_system' AND m.perms IN ('arc:permission:view','arc:permission:manage',
 'arc:permission:import','arc:permission:export','arc:permission:print','arc:permission:audit',
 'arc:account:view','arc:account:manage','arc:account:export',
 'system:dept:view','system:dept:list','system:dept:add','system:dept:edit','system:dept:remove',
 'system:role:view','system:role:list','system:role:add','system:role:edit',
 'archiveLocationQuery','archiveLocationManage','arc:category:view','arc:category:manage','arc:meta:view','arc:meta:manage'))
 OR (r.role_key='arc_auditor' AND m.perms IN ('arc:permission:view','arc:permission:export',
 'arc:permission:print','arc:permission:audit','monitor:operlog:view','monitor:operlog:list',
 'monitor:operlog:detail','monitor:operlog:export','monitor:logininfor:view','monitor:logininfor:list','monitor:logininfor:export'))
) WHERE NOT EXISTS(SELECT 1 FROM sys_role_menu rm WHERE rm.role_id=r.role_id AND rm.menu_id=m.menu_id);

-- 不自动迁移 archiveCategory*/archiveSecret*：旧菜单的笛卡尔积不能当新授权。
-- 空密级默认不授权；先由受控管理员核定人员密级和角色，再录入范围。
COMMIT;

-- 升级核对（只查询，不自动修复）：
-- SELECT archive_id,archive_code,create_by FROM arc_archive WHERE creator_user_id IS NULL;
-- SELECT role_key,COUNT(*) FROM sys_role WHERE del_flag='0' GROUP BY role_key HAVING COUNT(*)>1;
-- 保留原有授权和角色，不以脚本自动授予超级管理员档案内容访问权。
-- 原若依 admin 仍有通配菜单权限：必须部署M13服务端岗位/范围校验后再对外开放。

-- M12、M13 模块安装完成后，另执行 sql/m13_account_permission_menu.sql 合并二级菜单。
