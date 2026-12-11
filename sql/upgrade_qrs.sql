-- QRS 已有数据库升级；MySQL 8.0；先备份数据库和附件，再暂停业务写入。
-- 依赖若依基础表已存在；补齐当前代码所需业务表、字段、菜单与岗位权限。
-- 不重建系统表，不导入演示账号，不变更账号密码、用户角色绑定或档案范围授权。
-- DDL 隐式提交；失败时停止，修正原因后重新执行本文件。
SET NAMES utf8mb4 COLLATE utf8mb4_general_ci;
SELECT DATABASE() AS target_database;
SELECT 1 FROM sys_user,sys_role,sys_menu,sys_role_menu,sys_dict_type,sys_dict_data LIMIT 0;
-- 档案工作台菜单
START TRANSACTION;
INSERT INTO sys_menu (menu_name,parent_id,order_num,url,target,menu_type,visible,is_refresh,perms,icon,create_by,create_time,remark)
SELECT '档案工作台',0,5,'/records/workbench','','C','0','1','archiveWorkbench','fa fa-folder-open','admin',NOW(),'records-framework-001'
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE url='/records/workbench' OR perms='archiveWorkbench');
INSERT INTO sys_menu (menu_name,parent_id,order_num,url,target,menu_type,visible,is_refresh,perms,icon,create_by,create_time,remark)
SELECT '档案登记',0,6,'/records/register','','C','0','1','archiveQuery','fa fa-edit','admin',NOW(),'records-framework-001'
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE url='/records/register' OR perms='archiveQuery');
COMMIT;


-- 档案分类目录
CREATE TABLE IF NOT EXISTS arc_category_edit_lock (
    id TINYINT PRIMARY KEY
) ENGINE=InnoDB;
INSERT IGNORE INTO arc_category_edit_lock(id) VALUES (1);

CREATE TABLE IF NOT EXISTS arc_category (
    category_id BIGINT PRIMARY KEY AUTO_INCREMENT,
    category_code VARCHAR(32) NOT NULL,
    category_name VARCHAR(120) NOT NULL,
    kind VARCHAR(20) NOT NULL,
    parent_id BIGINT NULL,
    category_path VARCHAR(255) NOT NULL,
    status TINYINT NOT NULL DEFAULT 0 COMMENT '0 启用，1 停用',
    sort_no INT NOT NULL DEFAULT 0,
    remark VARCHAR(1000) NOT NULL DEFAULT '',
    revision INT NOT NULL DEFAULT 0,
    create_by VARCHAR(64) NOT NULL,
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    UNIQUE KEY uk_arc_category_code (category_code),
    KEY idx_arc_category_parent (parent_id),
    KEY idx_arc_category_path (category_path),
    CONSTRAINT fk_arc_category_parent FOREIGN KEY (parent_id) REFERENCES arc_category(category_id),
    CONSTRAINT ck_arc_category_status CHECK (status IN (0, 1))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;


-- 分类管理权限
START TRANSACTION;

UPDATE sys_menu
SET target = 'menuItem', perms = 'arc:category:view', is_refresh = '1'
WHERE parent_id = 0 AND menu_type = 'C' AND url = '/archive/catalog'
  AND perms IN ('archive:catalog:view', 'arc:category:view');

UPDATE sys_menu AS action
JOIN sys_menu AS parent ON action.parent_id = parent.menu_id
SET action.perms = 'arc:category:manage'
WHERE parent.url = '/archive/catalog' AND parent.perms = 'arc:category:view'
  AND action.menu_type = 'F' AND action.perms = 'archive:catalog:manage';

INSERT INTO sys_menu(menu_name,parent_id,order_num,url,target,menu_type,visible,is_refresh,perms,icon,create_by,create_time,remark)
SELECT '档案分类管理',0,7,'/archive/catalog','menuItem','C','0','1','arc:category:view','fa fa-sitemap','admin',NOW(),'M03 分类管理'
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE url = '/archive/catalog');

INSERT INTO sys_menu(menu_name,parent_id,order_num,url,target,menu_type,visible,is_refresh,perms,icon,create_by,create_time,remark)
SELECT '新增、编辑、停用和导入',menu_id,1,'#','','F','0','1','arc:category:manage','#','admin',NOW(),'M03 维护权限'
FROM (SELECT menu_id FROM sys_menu WHERE url = '/archive/catalog' AND perms = 'arc:category:view' ORDER BY menu_id LIMIT 1) parent
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE parent_id = parent.menu_id AND perms = 'arc:category:manage');

COMMIT;


-- M01档案登记表

CREATE TABLE IF NOT EXISTS arc_archive_sequence (
    category_id BIGINT NOT NULL,
    forming_year SMALLINT NOT NULL,
    next_value INT NOT NULL DEFAULT 1,
    PRIMARY KEY (category_id, forming_year)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='档案编号序列';

CREATE TABLE IF NOT EXISTS arc_archive (
    archive_id BIGINT NOT NULL AUTO_INCREMENT,
    archive_code VARCHAR(96) NOT NULL,
    title VARCHAR(200) NOT NULL,
    forming_date DATE NOT NULL,
    category_id BIGINT NOT NULL,
    category_code VARCHAR(32) NOT NULL,
    secret_level TINYINT NOT NULL DEFAULT 0,
    retention_code VARCHAR(32) NOT NULL DEFAULT '',
    retention_name VARCHAR(100) NOT NULL DEFAULT '',
    summary VARCHAR(1000) NOT NULL DEFAULT '',
    metadata_json JSON NOT NULL,
    archive_status VARCHAR(16) NOT NULL DEFAULT 'DRAFT',
    archive_date DATE DEFAULT NULL,
    retention_end_date DATE DEFAULT NULL,
    location_id BIGINT DEFAULT NULL,
    storage_media VARCHAR(16) NOT NULL DEFAULT '' COMMENT '存储介质：PAPER/ELECTRONIC/MIXED，空为未登记',
    electronic_location VARCHAR(500) NOT NULL DEFAULT '' COMMENT '电子存储位置（介质为电子/混合时填写）',
    archived_by VARCHAR(64) NOT NULL DEFAULT '' COMMENT '归档操作人，与登记人 create_by 区分',
    archive_batch_id BIGINT DEFAULT NULL COMMENT '归档批次 arc_archive_batch.batch_id',
    version INT NOT NULL DEFAULT 1,
    dept_id BIGINT NOT NULL,
    create_by VARCHAR(64) NOT NULL,
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_by VARCHAR(64) DEFAULT NULL,
    update_time DATETIME DEFAULT NULL,
    del_flag CHAR(1) NOT NULL DEFAULT '0',
    PRIMARY KEY (archive_id),
    UNIQUE KEY uk_arc_archive_code (archive_code),
    KEY idx_arc_archive_category (category_id, del_flag, archive_status),
    KEY idx_arc_archive_owner (create_by, del_flag, archive_status),
    KEY idx_arc_archive_dept (dept_id, del_flag, archive_status),
    KEY idx_arc_archive_forming_date (forming_date),
    KEY idx_arc_archive_retention_end (retention_end_date),
    KEY idx_arc_archive_location (location_id),
    KEY idx_arc_archive_batch (archive_batch_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='档案登记信息';

CREATE TABLE IF NOT EXISTS arc_audit_event (
    event_id BIGINT NOT NULL AUTO_INCREMENT,
    archive_id BIGINT DEFAULT NULL,
    archive_code VARCHAR(96) DEFAULT NULL,
    event_type VARCHAR(32) NOT NULL,
    actor_id BIGINT NOT NULL,
    actor_name VARCHAR(64) NOT NULL,
    event_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    detail VARCHAR(500) NOT NULL DEFAULT '',
    PRIMARY KEY (event_id),
    KEY idx_arc_audit_archive_time (archive_id, event_time),
    KEY idx_arc_audit_actor_time (actor_id, event_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='档案业务审计事件';


-- M01保管期限与密级字典
SET NAMES utf8mb4 COLLATE utf8mb4_general_ci;
START TRANSACTION;

INSERT INTO sys_dict_type(dict_name,dict_type,status,create_by,create_time,remark)
SELECT '档案保管期限','arc_retention_period','0','admin',NOW(),'档案登记的保管期限选项'
WHERE NOT EXISTS (SELECT 1 FROM sys_dict_type WHERE dict_type='arc_retention_period');

INSERT INTO sys_dict_type(dict_name,dict_type,status,create_by,create_time,remark)
SELECT '档案密级','arc_secret_level','0','admin',NOW(),'键值须为0至127的规范整数，数字越大密级越高，排序仅控制显示'
WHERE NOT EXISTS (SELECT 1 FROM sys_dict_type WHERE dict_type='arc_secret_level');

INSERT INTO sys_dict_data(dict_sort,dict_label,dict_value,dict_type,css_class,list_class,is_default,status,create_by,create_time,remark)
SELECT item.dict_sort,item.dict_label,item.dict_value,'arc_retention_period','','','N','0','admin',NOW(),'M01 初始保管期限，可由管理员维护'
FROM (SELECT 1 dict_sort,'永久' dict_label,'PERMANENT' dict_value UNION ALL
      SELECT 2,'30年','Y30' UNION ALL
      SELECT 3,'20年','Y20' UNION ALL
      SELECT 4,'10年','Y10' UNION ALL
      SELECT 5,'5年','Y5') item
WHERE NOT EXISTS (SELECT 1 FROM sys_dict_data existing
                  WHERE existing.dict_type='arc_retention_period' AND existing.dict_value=item.dict_value);

INSERT INTO sys_dict_data(dict_sort,dict_label,dict_value,dict_type,css_class,list_class,is_default,status,create_by,create_time,remark)
SELECT item.dict_sort,item.dict_label,item.dict_value,'arc_secret_level','','','N','0','admin',NOW(),'数字越大密级越高，角色权限为 archiveSecret 加此键值'
FROM (SELECT 1 dict_sort,'公开' dict_label,'0' dict_value UNION ALL
      SELECT 2,'内部','1' UNION ALL
      SELECT 3,'秘密','2' UNION ALL
      SELECT 4,'机密','3') item
WHERE NOT EXISTS (SELECT 1 FROM sys_dict_data existing
                  WHERE existing.dict_type='arc_secret_level' AND existing.dict_value=item.dict_value);

COMMIT;


-- M01保管期限快照迁移

SET @has_retention_name = (
    SELECT COUNT(*) FROM information_schema.columns
    WHERE table_schema = DATABASE() AND table_name = 'arc_archive' AND column_name = 'retention_name'
);
SET @retention_sql = IF(@has_retention_name = 0,
    'ALTER TABLE arc_archive ADD COLUMN retention_name VARCHAR(100) NOT NULL DEFAULT '''' AFTER retention_code',
    'SELECT 1');
PREPARE retention_stmt FROM @retention_sql;
EXECUTE retention_stmt;
DEALLOCATE PREPARE retention_stmt;

UPDATE arc_archive a
JOIN sys_dict_data d ON d.dict_type COLLATE utf8mb4_0900_ai_ci = _utf8mb4'arc_retention_period' COLLATE utf8mb4_0900_ai_ci
    AND d.dict_value COLLATE utf8mb4_0900_ai_ci = a.retention_code COLLATE utf8mb4_0900_ai_ci
SET a.retention_name = d.dict_label
WHERE a.retention_name = '';


-- M10归档字段迁移（归档日期、保管到期日、库位）

SET @has_archive_date = (
    SELECT COUNT(*) FROM information_schema.columns
    WHERE table_schema = DATABASE() AND table_name = 'arc_archive' AND column_name = 'archive_date'
);
SET @archive_date_sql = IF(@has_archive_date = 0,
    'ALTER TABLE arc_archive ADD COLUMN archive_date DATE DEFAULT NULL AFTER archive_status',
    'SELECT 1');
PREPARE archive_date_stmt FROM @archive_date_sql;
EXECUTE archive_date_stmt;
DEALLOCATE PREPARE archive_date_stmt;

SET @has_retention_end_date = (
    SELECT COUNT(*) FROM information_schema.columns
    WHERE table_schema = DATABASE() AND table_name = 'arc_archive' AND column_name = 'retention_end_date'
);
SET @retention_end_date_sql = IF(@has_retention_end_date = 0,
    'ALTER TABLE arc_archive ADD COLUMN retention_end_date DATE DEFAULT NULL AFTER archive_date',
    'SELECT 1');
PREPARE retention_end_date_stmt FROM @retention_end_date_sql;
EXECUTE retention_end_date_stmt;
DEALLOCATE PREPARE retention_end_date_stmt;

SET @has_location_id = (
    SELECT COUNT(*) FROM information_schema.columns
    WHERE table_schema = DATABASE() AND table_name = 'arc_archive' AND column_name = 'location_id'
);
SET @location_id_sql = IF(@has_location_id = 0,
    'ALTER TABLE arc_archive ADD COLUMN location_id BIGINT DEFAULT NULL AFTER retention_end_date',
    'SELECT 1');
PREPARE location_id_stmt FROM @location_id_sql;
EXECUTE location_id_stmt;
DEALLOCATE PREPARE location_id_stmt;

SET @has_idx_retention_end = (
    SELECT COUNT(*) FROM information_schema.statistics
    WHERE table_schema = DATABASE() AND table_name = 'arc_archive' AND index_name = 'idx_arc_archive_retention_end'
);
SET @idx_retention_end_sql = IF(@has_idx_retention_end = 0,
    'ALTER TABLE arc_archive ADD KEY idx_arc_archive_retention_end (retention_end_date)',
    'SELECT 1');
PREPARE idx_retention_end_stmt FROM @idx_retention_end_sql;
EXECUTE idx_retention_end_stmt;
DEALLOCATE PREPARE idx_retention_end_stmt;

SET @has_idx_location = (
    SELECT COUNT(*) FROM information_schema.statistics
    WHERE table_schema = DATABASE() AND table_name = 'arc_archive' AND index_name = 'idx_arc_archive_location'
);
SET @idx_location_sql = IF(@has_idx_location = 0,
    'ALTER TABLE arc_archive ADD KEY idx_arc_archive_location (location_id)',
    'SELECT 1');
PREPARE idx_location_stmt FROM @idx_location_sql;
EXECUTE idx_location_stmt;
DEALLOCATE PREPARE idx_location_stmt;


-- M10阶段2归档属性迁移（存储介质、电子存储位置、归档人、归档批次）

SET @has_storage_media = (
    SELECT COUNT(*) FROM information_schema.columns
    WHERE table_schema = DATABASE() AND table_name = 'arc_archive' AND column_name = 'storage_media'
);
SET @storage_media_sql = IF(@has_storage_media = 0,
    'ALTER TABLE arc_archive ADD COLUMN storage_media VARCHAR(16) NOT NULL DEFAULT '''' COMMENT ''存储介质：PAPER/ELECTRONIC/MIXED，空为未登记'' AFTER location_id',
    'SELECT 1');
PREPARE storage_media_stmt FROM @storage_media_sql;
EXECUTE storage_media_stmt;
DEALLOCATE PREPARE storage_media_stmt;

SET @has_electronic_location = (
    SELECT COUNT(*) FROM information_schema.columns
    WHERE table_schema = DATABASE() AND table_name = 'arc_archive' AND column_name = 'electronic_location'
);
SET @electronic_location_sql = IF(@has_electronic_location = 0,
    'ALTER TABLE arc_archive ADD COLUMN electronic_location VARCHAR(500) NOT NULL DEFAULT '''' COMMENT ''电子存储位置（介质为电子/混合时填写）'' AFTER storage_media',
    'SELECT 1');
PREPARE electronic_location_stmt FROM @electronic_location_sql;
EXECUTE electronic_location_stmt;
DEALLOCATE PREPARE electronic_location_stmt;

SET @has_archived_by = (
    SELECT COUNT(*) FROM information_schema.columns
    WHERE table_schema = DATABASE() AND table_name = 'arc_archive' AND column_name = 'archived_by'
);
SET @archived_by_sql = IF(@has_archived_by = 0,
    'ALTER TABLE arc_archive ADD COLUMN archived_by VARCHAR(64) NOT NULL DEFAULT '''' COMMENT ''归档操作人，与登记人 create_by 区分'' AFTER electronic_location',
    'SELECT 1');
PREPARE archived_by_stmt FROM @archived_by_sql;
EXECUTE archived_by_stmt;
DEALLOCATE PREPARE archived_by_stmt;

SET @has_archive_batch_id = (
    SELECT COUNT(*) FROM information_schema.columns
    WHERE table_schema = DATABASE() AND table_name = 'arc_archive' AND column_name = 'archive_batch_id'
);
SET @archive_batch_id_sql = IF(@has_archive_batch_id = 0,
    'ALTER TABLE arc_archive ADD COLUMN archive_batch_id BIGINT DEFAULT NULL COMMENT ''归档批次 arc_archive_batch.batch_id'' AFTER archived_by',
    'SELECT 1');
PREPARE archive_batch_id_stmt FROM @archive_batch_id_sql;
EXECUTE archive_batch_id_stmt;
DEALLOCATE PREPARE archive_batch_id_stmt;

SET @has_idx_archive_batch = (
    SELECT COUNT(*) FROM information_schema.statistics
    WHERE table_schema = DATABASE() AND table_name = 'arc_archive' AND index_name = 'idx_arc_archive_batch'
);
SET @idx_archive_batch_sql = IF(@has_idx_archive_batch = 0,
    'ALTER TABLE arc_archive ADD KEY idx_arc_archive_batch (archive_batch_id)',
    'SELECT 1');
PREPARE idx_archive_batch_stmt FROM @idx_archive_batch_sql;
EXECUTE idx_archive_batch_stmt;
DEALLOCATE PREPARE idx_archive_batch_stmt;


-- M01档案登记权限
SET NAMES utf8mb4 COLLATE utf8mb4_general_ci;
START TRANSACTION;

UPDATE sys_menu SET perms = 'archiveWorkbench' WHERE perms = 'records:workbench:view';
UPDATE sys_menu SET perms = 'archiveQuery' WHERE perms IN ('records:register:view', 'arc:archive:query');
UPDATE sys_menu SET perms = 'archiveAdd' WHERE perms = 'arc:archive:add';
UPDATE sys_menu SET perms = 'archiveEdit' WHERE perms = 'arc:archive:edit';
UPDATE sys_menu SET perms = 'archiveDelete' WHERE perms = 'arc:archive:del';
UPDATE sys_menu SET perms = 'archiveView' WHERE perms = 'arc:archive:view';
UPDATE sys_menu SET perms = 'archiveImport' WHERE perms = 'arc:archive:import';
UPDATE sys_menu SET perms = 'archiveExport' WHERE perms = 'arc:archive:export';
UPDATE sys_menu SET perms = 'archiveSubmit' WHERE perms = 'arc:archive:submit';
UPDATE sys_menu SET perms = 'archiveCategoryAll' WHERE perms = 'arc:archive:category:*';
UPDATE sys_menu SET perms = 'archiveSecret0' WHERE perms = 'arc:archive:secret:0';
UPDATE sys_menu SET perms = 'archiveSecret1' WHERE perms = 'arc:archive:secret:1';
UPDATE sys_menu SET perms = 'archiveSecret2' WHERE perms = 'arc:archive:secret:2';
UPDATE sys_menu SET perms = 'archiveSecret3' WHERE perms = 'arc:archive:secret:3';
UPDATE sys_menu
SET target = 'menuItem', is_refresh = '1'
WHERE parent_id = 0 AND menu_type = 'C' AND url = '/records/workbench';

UPDATE sys_menu
SET target = 'menuItem', is_refresh = '1', perms = 'archiveQuery'
WHERE parent_id = 0 AND menu_type = 'C' AND url = '/records/register'
  AND perms IN ('records:register:view', 'archiveQuery');

INSERT INTO sys_menu(menu_name,parent_id,order_num,url,target,menu_type,visible,is_refresh,perms,icon,create_by,create_time,remark)
SELECT '档案登记',0,6,'/records/register','menuItem','C','0','1','archiveQuery','fa fa-edit','admin',NOW(),'M01 档案登记'
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE url='/records/register');

INSERT INTO sys_menu(menu_name,parent_id,order_num,url,target,menu_type,visible,is_refresh,perms,icon,create_by,create_time,remark)
SELECT action.menu_name,parent.menu_id,action.order_num,'#','','F','0','1',action.perms,'#','admin',NOW(),'M01 操作权限'
FROM (SELECT '新增档案' menu_name,1 order_num,'archiveAdd' perms UNION ALL
      SELECT '修改档案',2,'archiveEdit' UNION ALL
      SELECT '撤销草稿',3,'archiveDelete' UNION ALL
      SELECT '查看档案详情',4,'archiveView' UNION ALL
      SELECT '导入档案',5,'archiveImport' UNION ALL
      SELECT '导出档案',6,'archiveExport' UNION ALL
      SELECT '全部档案分类',7,'archiveCategoryAll' UNION ALL
      SELECT '提交档案',12,'archiveSubmit') action
JOIN (SELECT menu_id FROM sys_menu WHERE url='/records/register' AND perms='archiveQuery' ORDER BY menu_id LIMIT 1) parent
WHERE NOT EXISTS (SELECT 1 FROM sys_menu existing WHERE existing.parent_id=parent.menu_id AND existing.perms=action.perms);

INSERT INTO sys_menu(menu_name,parent_id,order_num,url,target,menu_type,visible,is_refresh,perms,icon,create_by,create_time,remark)
SELECT CONCAT('分类范围-', c.category_name), parent.menu_id, 100 + c.category_id, '#', '', 'F', '0', '1',
       CONCAT('archiveCategory_', c.category_id), '#', 'admin', NOW(), 'M01 分类数据范围'
FROM arc_category c
JOIN (SELECT menu_id FROM sys_menu WHERE url='/records/register' AND perms='archiveQuery' ORDER BY menu_id LIMIT 1) parent
WHERE c.kind='category'
  AND NOT EXISTS (SELECT 1 FROM sys_menu existing WHERE existing.parent_id=parent.menu_id AND existing.perms=CONCAT('archiveCategory_', c.category_id));

INSERT INTO sys_menu(menu_name,parent_id,order_num,url,target,menu_type,visible,is_refresh,perms,icon,create_by,create_time,remark)
SELECT CONCAT('密级范围-', d.dict_label), parent.menu_id, 200 + CAST(d.dict_value AS UNSIGNED), '#', '', 'F', '0', '1',
       CONCAT('archiveSecret', d.dict_value), '#', 'admin', NOW(), '允许访问数字不大于此键值的密级，字典排序不影响权限'
FROM sys_dict_data d
JOIN (SELECT menu_id FROM sys_menu WHERE url='/records/register' AND perms='archiveQuery' ORDER BY menu_id LIMIT 1) parent
WHERE d.dict_type='arc_secret_level' AND d.status='0'
  AND d.dict_value REGEXP '^(0|[1-9][0-9]{0,2})$' AND CAST(d.dict_value AS UNSIGNED) <= 127
  AND NOT EXISTS (SELECT 1 FROM sys_menu existing
                   WHERE existing.parent_id=parent.menu_id AND existing.perms=CONCAT('archiveSecret', d.dict_value));

COMMIT;


-- M02附件表
CREATE TABLE IF NOT EXISTS arc_file (
    file_id BIGINT NOT NULL AUTO_INCREMENT,
    archive_id BIGINT NOT NULL,
    display_name VARCHAR(255) NOT NULL,
    relative_path VARCHAR(1024) NOT NULL,
    store_key VARCHAR(128) NOT NULL,
    file_type VARCHAR(16) NOT NULL,
    file_size BIGINT NOT NULL,
    sha256 CHAR(64) NOT NULL,
    create_by VARCHAR(64) NOT NULL,
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    revoked TINYINT NOT NULL DEFAULT 0 COMMENT '附件撤销标记：0有效，1已撤销',
    PRIMARY KEY (file_id),
    UNIQUE KEY uk_arc_file_store_key (store_key),
    KEY idx_arc_file_archive (archive_id, file_id, revoked)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='档案附件';

-- 兼容在已有 arc_file 的数据库上重复执行安装脚本。
SET @m02_add_revoked = IF(
    EXISTS(SELECT 1 FROM information_schema.columns
           WHERE table_schema=DATABASE() AND table_name='arc_file' AND column_name='revoked'),
    'SELECT 1',
    'ALTER TABLE arc_file ADD COLUMN revoked TINYINT NOT NULL DEFAULT 0 COMMENT ''附件撤销标记：0有效，1已撤销''');
PREPARE m02_stmt FROM @m02_add_revoked;
EXECUTE m02_stmt;
DEALLOCATE PREPARE m02_stmt;

-- M02 文件版本表
CREATE TABLE IF NOT EXISTS arc_file_version (
    file_id BIGINT NOT NULL,
    version_no INT NOT NULL,
    original_name VARCHAR(255) NOT NULL,
    store_key VARCHAR(128) NOT NULL,
    file_type VARCHAR(16) NOT NULL,
    file_size BIGINT NOT NULL,
    sha256 CHAR(64) NOT NULL,
    create_by VARCHAR(64) NOT NULL,
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    source_version_no INT DEFAULT NULL,
    PRIMARY KEY (file_id, version_no),
    KEY idx_arc_file_version_created (file_id, create_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='档案附件文件版本';

INSERT INTO arc_file_version
    (file_id, version_no, original_name, store_key, file_type, file_size, sha256, create_by, create_time)
SELECT f.file_id, 1, f.display_name, f.store_key, f.file_type, f.file_size, f.sha256, f.create_by, f.create_time
FROM arc_file f
LEFT JOIN arc_file_version v ON v.file_id=f.file_id AND v.version_no=1
WHERE v.file_id IS NULL;

INSERT INTO sys_menu(menu_name,parent_id,order_num,url,target,menu_type,visible,is_refresh,perms,icon,create_by,create_time,remark)
SELECT action.menu_name,parent.menu_id,action.order_num,'#','','F','0','1',action.perms,'#','admin',NOW(),'M02 文件利用权限'
FROM (
    SELECT '预览档案文件' menu_name,23 order_num,'archiveFilePreview' perms UNION ALL
    SELECT '下载档案文件',24,'archiveFileDownload' UNION ALL
    SELECT '打印档案文件',25,'archiveFilePrint'
) action
JOIN (SELECT menu_id FROM sys_menu WHERE url='/records/register' ORDER BY menu_id LIMIT 1) parent
WHERE NOT EXISTS (
    SELECT 1 FROM sys_menu existing
    WHERE existing.parent_id=parent.menu_id AND existing.perms=action.perms
);

-- M10归档与库位

CREATE TABLE IF NOT EXISTS arc_location (
    location_id   BIGINT NOT NULL AUTO_INCREMENT,
    parent_id     BIGINT DEFAULT NULL,
    location_level VARCHAR(16) NOT NULL DEFAULT 'RACK',
    location_code VARCHAR(32) NOT NULL,
    location_name VARCHAR(120) NOT NULL,
    capacity      INT DEFAULT NULL,
    status        TINYINT NOT NULL DEFAULT 0,
    sort_no       INT NOT NULL DEFAULT 0,
    remark        VARCHAR(500) NOT NULL DEFAULT '',
    create_by     VARCHAR(64) NOT NULL DEFAULT '',
    create_time   DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_by     VARCHAR(64) DEFAULT NULL,
    update_time   DATETIME DEFAULT NULL,
    PRIMARY KEY (location_id),
    UNIQUE KEY uk_arc_location_code (location_code),
    KEY idx_arc_location_parent (parent_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='档案库位';

CREATE TABLE IF NOT EXISTS arc_archive_batch (
    batch_id       BIGINT NOT NULL AUTO_INCREMENT,
    batch_no       VARCHAR(32) NOT NULL,
    applicant_id   BIGINT NOT NULL,
    applicant_name VARCHAR(64) NOT NULL DEFAULT '',
    total_count    INT NOT NULL DEFAULT 0,
    success_count  INT NOT NULL DEFAULT 0,
    fail_count     INT NOT NULL DEFAULT 0,
    batch_status   VARCHAR(16) NOT NULL DEFAULT 'RUNNING',
    location_id    BIGINT DEFAULT NULL,
    source_type    VARCHAR(16) NOT NULL DEFAULT '' COMMENT '批次来源：TRANSFER/AUTO/MANUAL/REBATCH/MOBILE，空为未登记',
    source_ref     VARCHAR(64) NOT NULL DEFAULT '' COMMENT '来源引用，REBATCH 记原批次号',
    submit_time    DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    finish_time    DATETIME DEFAULT NULL,
    remark         VARCHAR(500) NOT NULL DEFAULT '',
    PRIMARY KEY (batch_id),
    UNIQUE KEY uk_arc_batch_no (batch_no)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='归档批次';

CREATE TABLE IF NOT EXISTS arc_archive_batch_item (
    item_id      BIGINT NOT NULL AUTO_INCREMENT,
    batch_id     BIGINT NOT NULL,
    archive_id   BIGINT NOT NULL,
    archive_code VARCHAR(96) NOT NULL DEFAULT '',
    title        VARCHAR(200) NOT NULL DEFAULT '',
    item_result  VARCHAR(8) NOT NULL,
    reason_code  VARCHAR(32) NOT NULL DEFAULT '',
    reason       VARCHAR(200) NOT NULL DEFAULT '',
    PRIMARY KEY (item_id),
    KEY idx_arc_batch_item_batch (batch_id, item_result)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='归档批次明细';

-- 归档校验报告：每次校验/提交复检的逐项结果，带当时档案版本，换版本即需复检
CREATE TABLE IF NOT EXISTS arc_archive_check_report (
    report_id       BIGINT NOT NULL AUTO_INCREMENT,
    archive_id      BIGINT NOT NULL,
    archive_code    VARCHAR(96) NOT NULL DEFAULT '',
    title           VARCHAR(200) NOT NULL DEFAULT '',
    archive_version INT NOT NULL DEFAULT 0 COMMENT '校验时的 arc_archive.version',
    batch_id        BIGINT DEFAULT NULL COMMENT 'SUBMIT 报告所属批次，CHECK 为 NULL',
    report_source   VARCHAR(16) NOT NULL DEFAULT 'CHECK' COMMENT 'CHECK 人工校验 / SUBMIT 归档复检',
    report_result   VARCHAR(8) NOT NULL COMMENT 'PASS / FAIL',
    item_total      INT NOT NULL DEFAULT 0,
    fail_count      INT NOT NULL DEFAULT 0,
    items_json      TEXT NOT NULL COMMENT '逐项结果：[{code,label,passed,detail}]',
    checked_by_id   BIGINT NOT NULL DEFAULT 0,
    checked_by      VARCHAR(64) NOT NULL DEFAULT '',
    check_time      DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (report_id),
    KEY idx_arc_check_archive (archive_id, report_id),
    KEY idx_arc_check_batch (batch_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='归档校验报告';


-- M10阶段2批次来源迁移（arc_archive_batch.source_type / source_ref）

SET @has_batch_table = (
    SELECT COUNT(*) FROM information_schema.tables
    WHERE table_schema = DATABASE() AND table_name = 'arc_archive_batch'
);
SET @has_source_type = (
    SELECT COUNT(*) FROM information_schema.columns
    WHERE table_schema = DATABASE() AND table_name = 'arc_archive_batch' AND column_name = 'source_type'
);
SET @source_type_sql = IF(@has_batch_table = 1 AND @has_source_type = 0,
    'ALTER TABLE arc_archive_batch ADD COLUMN source_type VARCHAR(16) NOT NULL DEFAULT '''' COMMENT ''批次来源：TRANSFER/AUTO/MANUAL/REBATCH/MOBILE，空为未登记'' AFTER location_id',
    'SELECT 1');
PREPARE source_type_stmt FROM @source_type_sql;
EXECUTE source_type_stmt;
DEALLOCATE PREPARE source_type_stmt;

SET @has_source_ref = (
    SELECT COUNT(*) FROM information_schema.columns
    WHERE table_schema = DATABASE() AND table_name = 'arc_archive_batch' AND column_name = 'source_ref'
);
SET @source_ref_sql = IF(@has_batch_table = 1 AND @has_source_ref = 0,
    'ALTER TABLE arc_archive_batch ADD COLUMN source_ref VARCHAR(64) NOT NULL DEFAULT '''' COMMENT ''来源引用，REBATCH 记原批次号'' AFTER source_type',
    'SELECT 1');
PREPARE source_ref_stmt FROM @source_ref_sql;
EXECUTE source_ref_stmt;
DEALLOCATE PREPARE source_ref_stmt;

-- 阶段2 之前只有 PC 手工勾选提交一种入口，存量批次统一按 MANUAL 记账（移动端来源 MOBILE、重新组批 REBATCH 由代码写入）
SET @backfill_source_sql = IF(@has_batch_table = 1,
    'UPDATE arc_archive_batch SET source_type = ''MANUAL'' WHERE source_type = ''''',
    'SELECT 1');
PREPARE backfill_source_stmt FROM @backfill_source_sql;
EXECUTE backfill_source_stmt;
DEALLOCATE PREPARE backfill_source_stmt;

-- 存量已归档档案回填阶段2 属性：通用条件，不写死 id；空库无副作用，重复执行不再变更
SET @has_archive_batch_id = (
    SELECT COUNT(*) FROM information_schema.columns
    WHERE table_schema = DATABASE() AND table_name = 'arc_archive' AND column_name = 'archive_batch_id'
);
SET @has_archived_by = (
    SELECT COUNT(*) FROM information_schema.columns
    WHERE table_schema = DATABASE() AND table_name = 'arc_archive' AND column_name = 'archived_by'
);

-- 批次号：取该档案在批次明细里最近一条 OK 记录所属批次
SET @backfill_batch_id_sql = IF(@has_batch_table = 1 AND @has_archive_batch_id = 1,
    'UPDATE arc_archive a JOIN arc_archive_batch_item i ON i.item_id = (SELECT i2.item_id FROM arc_archive_batch_item i2 WHERE i2.archive_id = a.archive_id AND i2.item_result = ''OK'' ORDER BY i2.item_id DESC LIMIT 1) SET a.archive_batch_id = i.batch_id WHERE a.archive_status = ''ARCHIVED'' AND a.del_flag = ''0'' AND a.archive_batch_id IS NULL',
    'SELECT 1');
PREPARE backfill_batch_id_stmt FROM @backfill_batch_id_sql;
EXECUTE backfill_batch_id_stmt;
DEALLOCATE PREPARE backfill_batch_id_stmt;

-- 归档人：批次号已有但 archived_by 为空时，取该批次申请人（与小程序/PC 的「归档人」同义）
SET @backfill_archived_by_sql = IF(@has_batch_table = 1 AND @has_archived_by = 1,
    'UPDATE arc_archive a JOIN arc_archive_batch b ON b.batch_id = a.archive_batch_id SET a.archived_by = b.applicant_name WHERE a.archive_status = ''ARCHIVED'' AND a.del_flag = ''0'' AND CHAR_LENGTH(a.archived_by) = 0',
    'SELECT 1');
PREPARE backfill_archived_by_stmt FROM @backfill_archived_by_sql;
EXECUTE backfill_archived_by_stmt;
DEALLOCATE PREPARE backfill_archived_by_stmt;


-- M10归档与库位权限
START TRANSACTION;

INSERT INTO sys_menu(menu_name,parent_id,order_num,url,target,menu_type,visible,is_refresh,perms,icon,create_by,create_time,remark)
SELECT '档案归档',0,7,'/records/archiving','menuItem','C','0','1','archiveArchivingQuery','fa fa-archive','admin',NOW(),'M10 档案归档'
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE url='/records/archiving');

INSERT INTO sys_menu(menu_name,parent_id,order_num,url,target,menu_type,visible,is_refresh,perms,icon,create_by,create_time,remark)
SELECT '归档批次',0,8,'/records/batch','menuItem','C','0','1','archiveBatchQuery','fa fa-list-alt','admin',NOW(),'M10 归档批次'
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE url='/records/batch');

INSERT INTO sys_menu(menu_name,parent_id,order_num,url,target,menu_type,visible,is_refresh,perms,icon,create_by,create_time,remark)
SELECT '库位管理',0,9,'/records/location','menuItem','C','0','1','archiveLocationQuery','fa fa-cubes','admin',NOW(),'M10 库位管理'
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE url='/records/location');

INSERT INTO sys_menu(menu_name,parent_id,order_num,url,target,menu_type,visible,is_refresh,perms,icon,create_by,create_time,remark)
SELECT action.menu_name,parent.menu_id,action.order_num,'#','','F','0','1',action.perms,'#','admin',NOW(),'M10 归档操作权限'
FROM (SELECT '提交归档' menu_name,1 order_num,'archiveArchivingSubmit' perms UNION ALL
      SELECT '归档退回补正',2,'archiveArchivingReturn') action
JOIN (SELECT menu_id FROM sys_menu WHERE url='/records/archiving' ORDER BY menu_id LIMIT 1) parent
WHERE NOT EXISTS (SELECT 1 FROM sys_menu existing WHERE existing.parent_id=parent.menu_id AND existing.perms=action.perms);

INSERT INTO sys_menu(menu_name,parent_id,order_num,url,target,menu_type,visible,is_refresh,perms,icon,create_by,create_time,remark)
SELECT action.menu_name,parent.menu_id,action.order_num,'#','','F','0','1',action.perms,'#','admin',NOW(),'M10 库位操作权限'
FROM (SELECT '维护库位' menu_name,1 order_num,'archiveLocationManage' perms) action
JOIN (SELECT menu_id FROM sys_menu WHERE url='/records/location' ORDER BY menu_id LIMIT 1) parent
WHERE NOT EXISTS (SELECT 1 FROM sys_menu existing WHERE existing.parent_id=parent.menu_id AND existing.perms=action.perms);

COMMIT;

-- M02附件权限
START TRANSACTION;

INSERT INTO sys_menu(menu_name,parent_id,order_num,url,target,menu_type,visible,is_refresh,perms,icon,create_by,create_time,remark)
SELECT action.menu_name,parent.menu_id,action.order_num,'#','','F','0','1',action.perms,'#','admin',NOW(),'M02 附件操作权限'
FROM (SELECT '查看档案附件' menu_name,20 order_num,'archiveFileView' perms UNION ALL
      SELECT '上传档案附件',21,'archiveFileUpload' UNION ALL
      SELECT '删除附件记录',22,'archiveFileDelete') action
JOIN (SELECT menu_id FROM sys_menu WHERE url='/records/register' ORDER BY menu_id LIMIT 1) parent
WHERE NOT EXISTS (SELECT 1 FROM sys_menu existing WHERE existing.parent_id=parent.menu_id AND existing.perms=action.perms);

UPDATE sys_menu SET visible='1',update_by='admin',update_time=NOW()
WHERE url='/records/workbench' OR menu_name='若依官网' OR url IN ('http://ruoyi.vip','https://ruoyi.vip','http://www.ruoyi.vip','https://www.ruoyi.vip');

COMMIT;

-- M04 元数据模板
-- 同一分类的版本各占一行，字段通过 template_id 关联到具体版本。
CREATE TABLE IF NOT EXISTS arc_meta_template (
    template_id BIGINT PRIMARY KEY AUTO_INCREMENT,
    category_id BIGINT NOT NULL,
    version_no INT NOT NULL,
    template_name VARCHAR(120) NOT NULL,
    create_by VARCHAR(64) NOT NULL,
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE KEY uk_arc_meta_template_version (category_id, version_no),
    CONSTRAINT fk_arc_meta_template_category FOREIGN KEY (category_id) REFERENCES arc_category (category_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS arc_meta_field (
    field_id BIGINT PRIMARY KEY AUTO_INCREMENT,
    template_id BIGINT NOT NULL,
    field_key VARCHAR(32) NOT NULL,
    field_name VARCHAR(120) NOT NULL,
    field_type VARCHAR(20) NOT NULL,
    required TINYINT NOT NULL DEFAULT 0,
    sort_no INT NOT NULL,
    UNIQUE KEY uk_arc_meta_field_key (template_id, field_key),
    CONSTRAINT fk_arc_meta_field_template FOREIGN KEY (template_id) REFERENCES arc_meta_template (template_id),
    CONSTRAINT ck_arc_meta_field_type CHECK (field_type IN ('text', 'number', 'date'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
-- ============================================================
-- M12-A 账号与组织底座
-- 依赖：本文件上方的若依基础表（sys_user / sys_dept / sys_role / sys_user_role）
--
-- 【维护须知】新增 sys_user 字段必须用下面的 ALTER TABLE + information_schema 判断，
-- 不要改写上方第 36 行起的 create table sys_user。因为该建表语句之后紧跟的两条
-- insert 是「按位置赋值」且没有写字段名，一旦在 create table 中间插入新列，
-- 这两条 insert 会立刻报 ERROR 1136 Column count doesn't match value count。
--
-- 本段可重复执行：已存在时走 DO 0，不做任何修改。
-- ============================================================
START TRANSACTION;

-- 1. sys_user.user_no 业务用户编号（对外业务编号，二维码内容）
SET @ddl = (
    SELECT IF(COUNT(*) = 0,
        'ALTER TABLE sys_user ADD COLUMN user_no VARCHAR(64) NOT NULL DEFAULT '''' COMMENT ''用户编号（对外业务编号，二维码内容）'' AFTER user_id',
        'DO 0')
    FROM information_schema.columns
    WHERE table_schema = DATABASE() AND table_name = 'sys_user' AND column_name = 'user_no'
);
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 存量账号补编号：按 user_id 左补零到 4 位，例如 1 → 0001。已是 4 位以上时保持不变。
UPDATE sys_user SET user_no = LPAD(user_id, 4, '0') WHERE user_no = '' OR user_no IS NULL;

-- 用户编号跨账号唯一（也正是二维码绑定的查找依据）
SET @ddl = (
    SELECT IF(COUNT(*) = 0,
        'ALTER TABLE sys_user ADD UNIQUE KEY uk_sys_user_user_no (user_no)',
        'DO 0')
    FROM information_schema.statistics
    WHERE table_schema = DATABASE() AND table_name = 'sys_user' AND index_name = 'uk_sys_user_user_no'
);
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 2. sys_user 档案业务字段
SET @ddl = (
    SELECT IF(COUNT(*) = 0,
        'ALTER TABLE sys_user ADD COLUMN arc_archivist CHAR(1) NOT NULL DEFAULT ''0'' COMMENT ''是否档案员（0否 1是）''',
        'DO 0')
    FROM information_schema.columns
    WHERE table_schema = DATABASE() AND table_name = 'sys_user' AND column_name = 'arc_archivist'
);
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl = (
    SELECT IF(COUNT(*) = 0,
        'ALTER TABLE sys_user ADD COLUMN arc_secret_level VARCHAR(20) NOT NULL DEFAULT '''' COMMENT ''密级上限引用（代码值，规则由 M13 判定）''',
        'DO 0')
    FROM information_schema.columns
    WHERE table_schema = DATABASE() AND table_name = 'sys_user' AND column_name = 'arc_secret_level'
);
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 清单按「部门 + 状态」组合筛选，补一个联合索引
SET @ddl = (
    SELECT IF(COUNT(*) = 0,
        'ALTER TABLE sys_user ADD INDEX idx_sys_user_dept_status (dept_id, status)',
        'DO 0')
    FROM information_schema.statistics
    WHERE table_schema = DATABASE() AND table_name = 'sys_user' AND index_name = 'idx_sys_user_dept_status'
);
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 3. wx_binding 微信身份绑定表
--    模块一只建表并在详情里展示绑定状态，不写绑定业务；绑定/解绑在模块二
--    一个 open_id 同时只允许绑定一个平台账号 → open_id 唯一
--    bind_version 在解绑/停用时递增，用于让该账号的旧令牌全部失效
CREATE TABLE IF NOT EXISTS wx_binding (
    binding_id   BIGINT       NOT NULL AUTO_INCREMENT COMMENT '绑定ID',
    user_id      BIGINT       NOT NULL COMMENT '平台账号ID（sys_user.user_id）',
    open_id      VARCHAR(64)  NOT NULL COMMENT '微信 OpenID（仅服务端用 code 换取）',
    union_id     VARCHAR(64)  NULL COMMENT '微信 UnionID（同一开放平台下才有）',
    bind_version INT          NOT NULL DEFAULT 1 COMMENT '绑定版本，解绑/停用时递增',
    status       TINYINT      NOT NULL DEFAULT 1 COMMENT '1 有效，0 已解绑',
    bound_at     DATETIME     NULL COMMENT '绑定时间',
    unbound_at   DATETIME     NULL COMMENT '解绑时间',
    create_by    VARCHAR(64)  NOT NULL DEFAULT '' COMMENT '创建者',
    update_time  DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (binding_id),
    UNIQUE KEY uk_wx_binding_open_id (open_id),
    KEY idx_wx_binding_user (user_id, status),
    CONSTRAINT ck_wx_binding_status CHECK (status IN (0, 1))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='微信身份绑定';

COMMIT;


-- ============================================================
-- M12-B 微信绑定与小程序自动登录
-- 依赖：M12-A 已执行（wx_binding 在模块一已建，这里用 IF NOT EXISTS 再兜一次）
-- 本段可重复执行。
-- ============================================================
START TRANSACTION;

-- wx_binding 兜底（模块一已建）


-- wx_token 小程序会话令牌
--    token_digest 是令牌明文的 SHA-256 十六进制串（64 位），明文不落库；
--    bind_version 记录签发时的绑定版本，与 wx_binding.bind_version 比对即可让旧令牌失效；
--    revoked_at 非空表示已撤销（主动退出或管理员强制下线）。
CREATE TABLE IF NOT EXISTS wx_token (
    token_id     BIGINT       NOT NULL AUTO_INCREMENT COMMENT '令牌ID',
    token_digest CHAR(64)     NOT NULL COMMENT '令牌明文的 SHA-256 摘要（十六进制）',
    user_id      BIGINT       NOT NULL COMMENT '平台账号ID（sys_user.user_id）',
    bind_version INT          NOT NULL COMMENT '签发时的绑定版本',
    expires_at   DATETIME     NOT NULL COMMENT '到期时间',
    revoked_at   DATETIME     NULL COMMENT '撤销时间，非空即已失效',
    client_type  VARCHAR(20)  NOT NULL DEFAULT 'miniapp' COMMENT '客户端类型（miniapp 小程序 / pc 电脑端）',
    create_time  DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '签发时间',
    PRIMARY KEY (token_id),
    UNIQUE KEY uk_wx_token_digest (token_digest),
    KEY idx_wx_token_user (user_id, revoked_at),
    KEY idx_wx_token_expires (expires_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='小程序会话令牌';

COMMIT;


-- ============================================================
-- M12-A 账号菜单与权限点
-- 依赖：M12-A 表结构已执行
-- 特点：可重复执行（WHERE NOT EXISTS 防重）；不自动给角色授权
-- 权限点：
--   arc:account:view    账号清单、详情、统计、导出、打印
--   arc:account:manage  新增、修改、停用/启用、导入、绑定二维码
--   arc:account:export  单独授予「导出」能力
-- 说明：order_num 取 10，8 已被 M10「归档批次」占用，避免左侧菜单顺序不稳定。
--       普通角色需在「系统管理 → 角色管理 → 修改 → 菜单权限」中勾选后重新登录。
-- ============================================================
START TRANSACTION;

-- 一级菜单：档案账号管理
INSERT INTO sys_menu(menu_name, parent_id, order_num, url, target, menu_type, visible, is_refresh, perms, icon, create_by, create_time, remark)
SELECT '档案账号管理', 0, 10, '/archive/account', 'menuItem', 'C', '0', '1', 'arc:account:view', 'fa fa-users', 'admin', NOW(), 'M12-A 账号与组织底座'
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE url = '/archive/account');

-- 按钮权限：维护权限
INSERT INTO sys_menu(menu_name, parent_id, order_num, url, target, menu_type, visible, is_refresh, perms, icon, create_by, create_time, remark)
SELECT '新增、修改、停用、导入与绑定二维码', menu_id, 1, '#', '', 'F', '0', '1', 'arc:account:manage', '#', 'admin', NOW(), 'M12-A 维护权限'
FROM (SELECT menu_id FROM sys_menu WHERE url = '/archive/account' ORDER BY menu_id LIMIT 1) AS parent
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE parent_id = parent.menu_id AND perms = 'arc:account:manage');

-- 按钮权限：导出（单独列出，便于只读角色单独授予导出能力）
INSERT INTO sys_menu(menu_name, parent_id, order_num, url, target, menu_type, visible, is_refresh, perms, icon, create_by, create_time, remark)
SELECT '导出账号清单', menu_id, 2, '#', '', 'F', '0', '1', 'arc:account:export', '#', 'admin', NOW(), 'M12-A 导出权限'
FROM (SELECT menu_id FROM sys_menu WHERE url = '/archive/account' ORDER BY menu_id LIMIT 1) AS parent
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE parent_id = parent.menu_id AND perms = 'arc:account:export');

COMMIT;

-- M12 回退说明：
--   1) 先在角色管理撤销授权，再删除备注为 'M12-A%' 的菜单记录：
--      DELETE FROM sys_menu WHERE perms IN ('arc:account:view', 'arc:account:manage', 'arc:account:export');
--   2) DROP TABLE wx_token;
--      DROP TABLE wx_binding;
--      ALTER TABLE sys_user DROP INDEX uk_sys_user_user_no;
--      ALTER TABLE sys_user DROP INDEX idx_sys_user_dept_status;
--      ALTER TABLE sys_user DROP COLUMN user_no, DROP COLUMN arc_archivist, DROP COLUMN arc_secret_level;

START TRANSACTION;

INSERT INTO sys_menu(menu_name,parent_id,order_num,url,target,menu_type,visible,is_refresh,perms,icon,create_by,create_time,remark)
SELECT '元数据模板',0,10,'/archive/meta-template','menuItem','C','0','1','arc:meta:view','fa fa-list-alt','admin',NOW(),'M04 元数据模板'
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE url='/archive/meta-template');

INSERT INTO sys_menu(menu_name,parent_id,order_num,url,target,menu_type,visible,is_refresh,perms,icon,create_by,create_time,remark)
SELECT '维护元数据模板',menu_id,1,'#','','F','0','1','arc:meta:manage','#','admin',NOW(),'M04 模板维护权限'
FROM (SELECT menu_id FROM sys_menu WHERE url='/archive/meta-template' AND perms='arc:meta:view' LIMIT 1) parent
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE parent_id=parent.menu_id AND perms='arc:meta:manage');

COMMIT;

-- ================= M13 BEGIN (merged M13 权限段) =================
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
    group_type VARCHAR(8) NOT NULL DEFAULT 'TEAM',
    dept_id BIGINT NULL,
    include_children TINYINT NOT NULL DEFAULT 0,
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


-- 不自动迁移 archiveCategory*/archiveSecret*：旧菜单的笛卡尔积不能当新授权。
-- 空密级默认不授权；先由受控管理员核定人员密级和角色，再录入范围。
COMMIT;

-- 升级核对（只查询，不自动修复）：
-- SELECT archive_id,archive_code,create_by FROM arc_archive WHERE creator_user_id IS NULL;
-- SELECT role_key,COUNT(*) FROM sys_role WHERE del_flag='0' GROUP BY role_key HAVING COUNT(*)>1;
-- 保留原有授权和角色，不以脚本自动授予超级管理员档案内容访问权。
-- 原若依 admin 仍有通配菜单权限：必须部署M13服务端岗位/范围校验后再对外开放。

-- ================= M13 END =================


-- ================= 账号与权限二级菜单 =================
-- 已有库升级：在 M12 账号菜单和 M13 权限菜单安装后执行，可重复执行。
-- 保留页面菜单ID、按钮权限及角色关联；只增加无权限标识的父目录。
START TRANSACTION;
-- 统一使用若依原有“系统管理”目录，避免出现两个同名一级菜单。
SET @account_permission_root = (SELECT MIN(menu_id) FROM sys_menu WHERE menu_name='系统管理' AND parent_id=0 AND menu_type='M');
UPDATE sys_menu SET parent_id=@account_permission_root,menu_name='账号管理',order_num=20
WHERE url='/archive/account' AND menu_type='C';
UPDATE sys_menu SET parent_id=@account_permission_root,menu_name='权限管理',order_num=21
WHERE url='/archive/permission' AND menu_type='C';
UPDATE sys_menu SET parent_id=@account_permission_root,order_num=22
WHERE menu_id=108;
UPDATE sys_menu SET order_num=23
WHERE url='/weather/list' AND menu_type='C';
-- 合并此前已创建的重复目录：迁移其子菜单和角色关联后删除空目录。
SET @old_account_permission_root = (SELECT MIN(menu_id) FROM sys_menu WHERE remark='M13_ACCOUNT_PERMISSION_ROOT');
INSERT INTO sys_role_menu(role_id,menu_id)
SELECT DISTINCT rm.role_id,m.menu_id FROM sys_role_menu rm
JOIN sys_menu m ON m.parent_id=@old_account_permission_root
WHERE rm.menu_id=@old_account_permission_root
  AND NOT EXISTS(SELECT 1 FROM sys_role_menu x WHERE x.role_id=rm.role_id AND x.menu_id=m.menu_id);
DELETE FROM sys_role_menu WHERE menu_id=@old_account_permission_root;
UPDATE sys_menu SET parent_id=@account_permission_root
WHERE parent_id=@old_account_permission_root;
DELETE FROM sys_menu WHERE remark='M13_ACCOUNT_PERMISSION_ROOT';
-- 为已有子菜单的角色补父目录，不增加任何账号或授权操作权限。

COMMIT;
-- 执行后重新登录以刷新菜单和 Shiro 授权缓存。
-- M11 到期档案待鉴定清单与鉴定意见（仅登记处置建议，不改档案状态/期限/授权）
CREATE TABLE IF NOT EXISTS arc_appraisal_opinion (
    opinion_id BIGINT NOT NULL AUTO_INCREMENT,
    archive_id BIGINT NOT NULL,
    archive_code VARCHAR(96) NOT NULL DEFAULT '',
    title VARCHAR(200) NOT NULL DEFAULT '',
    retention_name VARCHAR(100) NOT NULL DEFAULT '',
    due_date DATE NOT NULL,
    opinion_type VARCHAR(32) NOT NULL,
    basis VARCHAR(500) NOT NULL,
    registrar_id BIGINT NOT NULL,
    registrar_name VARCHAR(64) NOT NULL DEFAULT '',
    registered_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (opinion_id),
    UNIQUE KEY uk_arc_appraisal_due (archive_id, due_date),
    KEY idx_arc_appraisal_registrar (registrar_id, registered_at),
    KEY idx_arc_appraisal_type_time (opinion_type, registered_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='M11 到期档案鉴定意见（仅建议，不改档案状态）';

-- M11 档案鉴定菜单与动作权限
START TRANSACTION;

INSERT INTO sys_menu(menu_name,parent_id,order_num,url,target,menu_type,visible,is_refresh,perms,icon,create_by,create_time,remark)
SELECT '档案鉴定',0,10,'/records/appraisal','menuItem','C','0','1','archiveAppraisalQuery','fa fa-balance-scale','admin',NOW(),'M11 到期待鉴定清单与意见登记'
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE url='/records/appraisal');

INSERT INTO sys_menu(menu_name,parent_id,order_num,url,target,menu_type,visible,is_refresh,perms,icon,create_by,create_time,remark)
SELECT '登记鉴定意见',parent.menu_id,1,'#','','F','0','1','archiveAppraisalRegister','#','admin',NOW(),'M11 鉴定意见登记'
FROM (SELECT menu_id FROM sys_menu WHERE url='/records/appraisal' ORDER BY menu_id LIMIT 1) parent
WHERE NOT EXISTS (SELECT 1 FROM sys_menu existing WHERE existing.parent_id=parent.menu_id AND existing.perms='archiveAppraisalRegister');

COMMIT;

-- ================= M11 期限延期与销毁处理 BEGIN =================
-- 口径：销毁只做「销毁登记/模拟执行」，以 archive_status='DESTROYED' 保留目录；
--       不物理清除附件、历史版本与备份副本，页面与审计统一写「销毁登记」。
--       到期只提醒人工鉴定，任何到期都不会自动触发销毁。
--       本段可重复执行：建表用 IF NOT EXISTS，菜单与角色绑定按 perms 去重。

CREATE TABLE IF NOT EXISTS arc_retention_extend (
    extend_id BIGINT NOT NULL AUTO_INCREMENT,
    archive_id BIGINT NOT NULL,
    archive_code VARCHAR(96) NOT NULL DEFAULT '',
    title VARCHAR(200) NOT NULL DEFAULT '',
    original_due_date DATE NOT NULL,
    new_due_date DATE NOT NULL,
    extend_years INT NOT NULL,
    reason VARCHAR(500) NOT NULL,
    status VARCHAR(16) NOT NULL DEFAULT 'PENDING' COMMENT 'PENDING待审批/APPROVED已批准/REJECTED已驳回/WITHDRAWN已撤回',
    applicant_id BIGINT NOT NULL,
    applicant_name VARCHAR(64) NOT NULL DEFAULT '',
    apply_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    approver_id BIGINT DEFAULT NULL,
    approver_name VARCHAR(64) NOT NULL DEFAULT '',
    approve_time DATETIME DEFAULT NULL,
    approve_opinion VARCHAR(500) NOT NULL DEFAULT '',
    dept_id BIGINT NOT NULL DEFAULT 0,
    version INT NOT NULL DEFAULT 1,
    create_by VARCHAR(64) DEFAULT NULL,
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_by VARCHAR(64) DEFAULT NULL,
    update_time DATETIME DEFAULT NULL,
    PRIMARY KEY (extend_id),
    UNIQUE KEY uk_arc_extend_pending (archive_id, original_due_date, status),
    KEY idx_arc_extend_archive (archive_id, apply_time),
    KEY idx_arc_extend_status (status, apply_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='M11 保管期限延期申请';

CREATE TABLE IF NOT EXISTS arc_destroy (
    destroy_id BIGINT NOT NULL AUTO_INCREMENT,
    destroy_no VARCHAR(32) NOT NULL,
    reason VARCHAR(500) NOT NULL,
    basis VARCHAR(500) NOT NULL DEFAULT '',
    archive_count INT NOT NULL DEFAULT 0,
    status VARCHAR(16) NOT NULL DEFAULT 'PENDING' COMMENT 'PENDING待一级审批/APPROVING待二级审批/APPROVED可执行/REJECTED已驳回/WITHDRAWN已撤回/EXECUTED已执行',
    applicant_id BIGINT NOT NULL,
    applicant_name VARCHAR(64) NOT NULL DEFAULT '',
    apply_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    first_approver_id BIGINT DEFAULT NULL,
    first_approver_name VARCHAR(64) NOT NULL DEFAULT '',
    first_approve_time DATETIME DEFAULT NULL,
    first_opinion VARCHAR(500) NOT NULL DEFAULT '',
    second_approver_id BIGINT DEFAULT NULL,
    second_approver_name VARCHAR(64) NOT NULL DEFAULT '',
    second_approve_time DATETIME DEFAULT NULL,
    second_opinion VARCHAR(500) NOT NULL DEFAULT '',
    reject_reason VARCHAR(500) NOT NULL DEFAULT '',
    withdraw_reason VARCHAR(500) NOT NULL DEFAULT '',
    executor_id BIGINT DEFAULT NULL,
    executor_name VARCHAR(64) NOT NULL DEFAULT '',
    execute_time DATETIME DEFAULT NULL,
    execute_scope VARCHAR(500) NOT NULL DEFAULT '' COMMENT '本次处置范围说明',
    review_detail VARCHAR(1000) NOT NULL DEFAULT '' COMMENT '执行前复核结果',
    dept_id BIGINT NOT NULL DEFAULT 0,
    version INT NOT NULL DEFAULT 1,
    create_by VARCHAR(64) DEFAULT NULL,
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_by VARCHAR(64) DEFAULT NULL,
    update_time DATETIME DEFAULT NULL,
    PRIMARY KEY (destroy_id),
    UNIQUE KEY uk_arc_destroy_no (destroy_no),
    KEY idx_arc_destroy_status (status, apply_time),
    KEY idx_arc_destroy_applicant (applicant_id, apply_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='M11 档案销毁单（登记/模拟执行）';

CREATE TABLE IF NOT EXISTS arc_destroy_item (
    item_id BIGINT NOT NULL AUTO_INCREMENT,
    destroy_id BIGINT NOT NULL,
    archive_id BIGINT NOT NULL,
    archive_code VARCHAR(96) NOT NULL DEFAULT '',
    title VARCHAR(200) NOT NULL DEFAULT '',
    category_id BIGINT DEFAULT NULL,
    secret_level TINYINT NOT NULL DEFAULT 0,
    retention_name VARCHAR(100) NOT NULL DEFAULT '',
    retention_end_date DATE DEFAULT NULL,
    archive_date DATE DEFAULT NULL,
    opinion_id BIGINT DEFAULT NULL,
    item_result VARCHAR(16) NOT NULL DEFAULT 'PENDING' COMMENT 'PENDING/EXECUTED/SKIPPED',
    skip_reason VARCHAR(500) NOT NULL DEFAULT '',
    PRIMARY KEY (item_id),
    UNIQUE KEY uk_arc_destroy_item (destroy_id, archive_id),
    KEY idx_arc_destroy_item_archive (archive_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='M11 销毁单明细（逐件结果）';

-- M11 销毁与延期菜单、动作权限
START TRANSACTION;

INSERT INTO sys_menu(menu_name,parent_id,order_num,url,target,menu_type,visible,is_refresh,perms,icon,create_by,create_time,remark)
SELECT '档案销毁',0,10,'/records/destroy','menuItem','C','0','1','archiveDestroyQuery','fa fa-trash','admin',NOW(),'M11 销毁登记与延期申请'
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE url='/records/destroy');

INSERT INTO sys_menu(menu_name,parent_id,order_num,url,target,menu_type,visible,is_refresh,perms,icon,create_by,create_time,remark)
SELECT x.n,parent.menu_id,x.s,'#','','F','0','1',x.perm,'#','admin',NOW(),'M11 销毁与延期动作权限'
FROM (SELECT '申请销毁' n,1 s,'archiveDestroyApply' perm UNION ALL
      SELECT '审批销毁',2,'archiveDestroyApprove' UNION ALL
      SELECT '执行销毁',3,'archiveDestroyExecute' UNION ALL
      SELECT '登记延期申请',4,'archiveRetentionExtendApply' UNION ALL
      SELECT '审批延期申请',5,'archiveRetentionExtendApprove') x
CROSS JOIN (SELECT MIN(menu_id) menu_id FROM sys_menu WHERE url='/records/destroy') parent
WHERE parent.menu_id IS NOT NULL AND NOT EXISTS (SELECT 1 FROM sys_menu m WHERE m.perms=x.perm);

-- 权限矩阵：期限鉴定与处置（含鉴定审批、销毁审批及受控执行）全部归属档案管理员；
-- 系统管理员与安全审计员不持有处置类权限点。先回收越权绑定，再按矩阵授权。
DELETE rm FROM sys_role_menu rm
JOIN sys_role r ON r.role_id=rm.role_id
JOIN sys_menu m ON m.menu_id=rm.menu_id
WHERE r.role_key IN ('arc_user','arc_auditor','arc_system')
  AND m.perms IN ('archiveAppraisalQuery','archiveAppraisalRegister',
                  'archiveDestroyQuery','archiveDestroyApply','archiveDestroyApprove',
                  'archiveDestroyExecute','archiveRetentionExtendApply','archiveRetentionExtendApprove');

INSERT INTO sys_role_menu(role_id,menu_id)
SELECT r.role_id,m.menu_id FROM sys_role r JOIN sys_menu m ON (
  r.role_key='arc_archivist' AND m.perms IN (
     'archiveAppraisalQuery','archiveAppraisalRegister',
     'archiveDestroyQuery','archiveDestroyApply','archiveDestroyApprove','archiveDestroyExecute',
     'archiveRetentionExtendApply','archiveRetentionExtendApprove')
) WHERE NOT EXISTS (SELECT 1 FROM sys_role_menu rm WHERE rm.role_id=r.role_id AND rm.menu_id=m.menu_id);

COMMIT;

-- ================= M11 期限延期与销毁处理 END =================

-- 已有档案在首次保存时关联模板，保留关联前的扩展信息。
CREATE TABLE IF NOT EXISTS arc_archive_meta_binding (
    binding_id BIGINT PRIMARY KEY AUTO_INCREMENT,
    archive_id BIGINT NOT NULL,
    category_id BIGINT NOT NULL,
    template_id BIGINT NULL,
    metadata_before JSON NULL,
    create_by VARCHAR(64) NOT NULL,
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    KEY idx_arc_archive_meta_binding_archive (archive_id, binding_id),
    CONSTRAINT fk_arc_archive_meta_binding_archive FOREIGN KEY (archive_id) REFERENCES arc_archive(archive_id),
    CONSTRAINT fk_arc_archive_meta_binding_category FOREIGN KEY (category_id) REFERENCES arc_category(category_id),
    CONSTRAINT fk_arc_archive_meta_binding_template FOREIGN KEY (template_id) REFERENCES arc_meta_template(template_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- M04 模板管理、唯一规则与档案标签。已有库可重复执行。
SET @m04_has_unique = (SELECT COUNT(*) FROM information_schema.columns
    WHERE table_schema=DATABASE() AND table_name='arc_meta_field' AND column_name='unique_value');
SET @m04_ddl = IF(@m04_has_unique=0,
    'ALTER TABLE arc_meta_field ADD COLUMN unique_value TINYINT NOT NULL DEFAULT 0 AFTER required', 'SELECT 1');
PREPARE m04_stmt FROM @m04_ddl;
EXECUTE m04_stmt;
DEALLOCATE PREPARE m04_stmt;

CREATE TABLE IF NOT EXISTS arc_meta_config (
    category_id BIGINT PRIMARY KEY,
    enabled TINYINT NOT NULL DEFAULT 1,
    revision INT NOT NULL DEFAULT 0,
    update_by VARCHAR(64) NOT NULL,
    update_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    CONSTRAINT fk_arc_meta_config_category FOREIGN KEY(category_id) REFERENCES arc_category(category_id),
    CONSTRAINT ck_arc_meta_config_enabled CHECK(enabled IN (0,1))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS arc_meta_favorite (
    user_id BIGINT NOT NULL,
    category_id BIGINT NOT NULL,
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY(user_id,category_id),
    CONSTRAINT fk_arc_meta_favorite_category FOREIGN KEY(category_id) REFERENCES arc_category(category_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS arc_tag (
    tag_id BIGINT PRIMARY KEY AUTO_INCREMENT,
    tag_name VARCHAR(64) NOT NULL,
    color VARCHAR(16) NOT NULL DEFAULT 'green',
    enabled TINYINT NOT NULL DEFAULT 1,
    revision INT NOT NULL DEFAULT 0,
    create_by VARCHAR(64) NOT NULL,
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_by VARCHAR(64) NOT NULL,
    update_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    UNIQUE KEY uk_arc_tag_name(tag_name),
    CONSTRAINT ck_arc_tag_enabled CHECK(enabled IN (0,1))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS arc_archive_tag (
    archive_id BIGINT NOT NULL,
    tag_id BIGINT NOT NULL,
    create_by VARCHAR(64) NOT NULL,
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY(archive_id,tag_id),
    KEY idx_arc_archive_tag_tag(tag_id,archive_id),
    CONSTRAINT fk_arc_archive_tag_archive FOREIGN KEY(archive_id) REFERENCES arc_archive(archive_id),
    CONSTRAINT fk_arc_archive_tag_tag FOREIGN KEY(tag_id) REFERENCES arc_tag(tag_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;


-- M05 检索入口
-- Apply after setup_qrs.sql to add the M05 menu without modifying archive records.
INSERT INTO sys_menu(menu_name,parent_id,order_num,url,target,menu_type,visible,is_refresh,perms,icon,create_by,create_time,remark)
SELECT '档案检索',0,8,'/records/search','menuItem','C','0','1','archiveSearch','fa fa-search','admin',NOW(),'M05 档案检索'
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE url='/records/search');


-- M05 附件检索正文
-- 在已创建 arc_file 的档案库执行，后台自动补录已有附件正文。
CREATE TABLE IF NOT EXISTS arc_file_text (
    file_id BIGINT NOT NULL,
    source_sha256 CHAR(64) NOT NULL,
    content MEDIUMTEXT NOT NULL,
    retry_after DATETIME DEFAULT NULL,
    PRIMARY KEY (file_id),
    CONSTRAINT fk_arc_file_text_file FOREIGN KEY (file_id) REFERENCES arc_file(file_id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;


-- M05 查询方案
CREATE TABLE IF NOT EXISTS arc_search_plan (
    plan_id BIGINT NOT NULL AUTO_INCREMENT,
    user_id BIGINT NOT NULL,
    plan_name VARCHAR(60) NOT NULL,
    filters JSON NOT NULL,
    active TINYINT NOT NULL DEFAULT 1,
    PRIMARY KEY (plan_id),
    KEY idx_arc_search_plan_user (user_id,active,plan_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;


-- M06 阅览规则与利用记录
-- 在 M01、M02 的表及 M02 文件版本段 之后执行，可重复运行。
CREATE TABLE IF NOT EXISTS arc_preview_rule (
    rule_id BIGINT PRIMARY KEY AUTO_INCREMENT,
    rule_name VARCHAR(80) NOT NULL,
    extension VARCHAR(16) NOT NULL,
    allow_preview TINYINT NOT NULL DEFAULT 1,
    allow_download TINYINT NOT NULL DEFAULT 0,
    allow_print TINYINT NOT NULL DEFAULT 0,
    watermark TINYINT NOT NULL DEFAULT 1,
    watermark_text VARCHAR(80) NOT NULL DEFAULT '档案阅览',
    status VARCHAR(16) NOT NULL DEFAULT 'active',
    sort_no INT NOT NULL DEFAULT 0,
    revision INT NOT NULL DEFAULT 1,
    create_by VARCHAR(64) NOT NULL,
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_by VARCHAR(64),
    update_time DATETIME,
    UNIQUE KEY uk_preview_rule_extension(extension)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS arc_preview_copy (
    copy_id BIGINT PRIMARY KEY AUTO_INCREMENT,
    file_id BIGINT NOT NULL,
    version_no INT NOT NULL,
    source_sha256 CHAR(64) NOT NULL,
    page_no INT NOT NULL,
    preview_key VARCHAR(255) NOT NULL,
    preview_sha256 CHAR(64) NOT NULL,
    renderer VARCHAR(160) NOT NULL,
    report VARCHAR(500) NOT NULL,
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE KEY uk_preview_source(file_id,version_no,source_sha256,page_no)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS arc_reading_use (
    use_id BIGINT PRIMARY KEY AUTO_INCREMENT,
    archive_id BIGINT NOT NULL,
    file_id BIGINT NOT NULL,
    version_no INT NOT NULL,
    actor_id BIGINT NOT NULL,
    actor_name VARCHAR(64) NOT NULL,
    action VARCHAR(16) NOT NULL,
    result VARCHAR(16) NOT NULL,
    reason VARCHAR(200) NOT NULL,
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    KEY idx_reading_actor_time(actor_id,create_time),
    KEY idx_reading_archive(archive_id,file_id,version_no)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

INSERT IGNORE INTO arc_preview_rule(rule_name,extension,allow_preview,allow_download,allow_print,watermark,watermark_text,status,sort_no,create_by)
VALUES ('PDF预览','pdf',1,1,1,1,'档案阅览','active',10,'admin'),
('PNG图片','png',1,1,1,1,'档案阅览','active',20,'admin'),
('JPG图片','jpg',1,1,1,1,'档案阅览','active',21,'admin'),
('JPEG图片','jpeg',1,1,1,1,'档案阅览','active',22,'admin'),
('BMP图片','bmp',1,1,1,1,'档案阅览','active',23,'admin'),
('GIF首帧','gif',1,1,1,1,'档案阅览','active',24,'admin'),
('TIFF首帧','tif',1,1,1,1,'档案阅览','active',25,'admin'),
('TIFF图片首帧','tiff',1,1,1,1,'档案阅览','active',26,'admin'),
('UTF-8文本','txt',1,1,1,1,'档案阅览','active',30,'admin'),
('Markdown文本','md',1,1,1,1,'档案阅览','active',31,'admin'),
('Word正文','doc',1,1,1,1,'档案阅览','active',40,'admin'),
('Word正文新版','docx',1,1,1,1,'档案阅览','active',41,'admin'),
('Excel单元格正文','xls',1,1,1,1,'档案阅览','active',42,'admin'),
('Excel单元格正文新版','xlsx',1,1,1,1,'档案阅览','active',43,'admin'),
('PowerPoint正文','ppt',1,1,1,1,'档案阅览','active',44,'admin'),
('PowerPoint正文新版','pptx',1,1,1,1,'档案阅览','active',45,'admin');

INSERT INTO sys_menu(menu_name,parent_id,order_num,url,target,menu_type,visible,is_refresh,perms,icon,create_by,create_time)
SELECT '档案阅览',p.parent_id,6,'/records/reading','menuItem','C','0','1','archiveFileView','fa fa-book','admin',NOW()
FROM (SELECT parent_id FROM sys_menu WHERE url='/records/register' ORDER BY menu_id LIMIT 1) p
WHERE NOT EXISTS(SELECT 1 FROM sys_menu WHERE url='/records/reading');
INSERT INTO sys_menu(menu_name,parent_id,order_num,url,target,menu_type,visible,is_refresh,perms,icon,create_by,create_time)
SELECT '预览规则',p.parent_id,7,'/records/preview-rules','menuItem','C','0','1','archivePreviewRule','fa fa-sliders','admin',NOW()
FROM (SELECT parent_id FROM sys_menu WHERE url='/records/register' ORDER BY menu_id LIMIT 1) p
WHERE NOT EXISTS(SELECT 1 FROM sys_menu WHERE url='/records/preview-rules');
UPDATE sys_menu SET target='menuItem'
WHERE url IN ('/records/reading','/records/preview-rules') AND (target IS NULL OR target='');
INSERT INTO sys_menu(menu_name,parent_id,order_num,url,target,menu_type,visible,is_refresh,perms,icon,create_by,create_time)
SELECT a.name,p.menu_id,a.num,'#','','F','0','1',a.perms,'#','admin',NOW()
FROM (SELECT '复制档案' name,1 num,'archiveReadingCopy' perms UNION ALL SELECT '移动草稿档案',2,'archiveReadingMove') a
JOIN (SELECT menu_id FROM sys_menu WHERE url='/records/reading' ORDER BY menu_id LIMIT 1) p
WHERE NOT EXISTS(SELECT 1 FROM sys_menu WHERE perms=a.perms);


-- M07 借阅、续借与审批
-- M07 借阅与审批：借阅单、审批流水，以及菜单权限。
-- 只新增业务表，不改 sys_* 表结构；执行前确认目标库（ry）。
-- 借阅状态：PENDING 待审批 → APPROVED/REJECTED；APPROVED → LENT 已借出 → RETURNED 已归还；
--           PENDING 可由申请人 WITHDRAWN 撤回。逾期不落状态，按 end_date 与当前时间计算。

CREATE TABLE IF NOT EXISTS arc_borrow (
    borrow_id BIGINT NOT NULL AUTO_INCREMENT COMMENT '借阅单ID',
    borrow_no VARCHAR(32) NOT NULL COMMENT '借阅单号',
    archive_id BIGINT NOT NULL COMMENT '档案ID',
    applicant_id BIGINT NOT NULL COMMENT '申请人ID',
    applicant_name VARCHAR(64) NOT NULL COMMENT '申请人姓名',
    applicant_dept_id BIGINT DEFAULT NULL COMMENT '申请人部门，用于数据范围',
    reason VARCHAR(500) NOT NULL COMMENT '借阅事由',
    start_date DATE NOT NULL COMMENT '借期开始',
    end_date DATE NOT NULL COMMENT '应归还日期',
    actual_return_date DATE DEFAULT NULL COMMENT '实际归还日期',
    borrow_status VARCHAR(24) NOT NULL DEFAULT 'PENDING' COMMENT '借阅状态',
    approval_level TINYINT NOT NULL DEFAULT 1 COMMENT '审批级数，本期一级',
    current_approver_id BIGINT DEFAULT NULL COMMENT '当前/最终审批人',
    lend_by BIGINT DEFAULT NULL COMMENT '借出登记人',
    lend_at DATETIME DEFAULT NULL COMMENT '借出时间',
    return_by BIGINT DEFAULT NULL COMMENT '归还登记人',
    return_at DATETIME DEFAULT NULL COMMENT '归还时间',
    renew_count INT NOT NULL DEFAULT 0 COMMENT '已续借次数',
    version INT NOT NULL DEFAULT 0 COMMENT '乐观锁版本',
    create_by VARCHAR(64) NOT NULL DEFAULT '' COMMENT '创建人',
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    update_by VARCHAR(64) DEFAULT NULL COMMENT '更新人',
    update_time DATETIME DEFAULT NULL COMMENT '更新时间',
    remark VARCHAR(500) NOT NULL DEFAULT '' COMMENT '备注',
    PRIMARY KEY (borrow_id),
    UNIQUE KEY uk_arc_borrow_no (borrow_no),
    KEY idx_arc_borrow_archive (archive_id, borrow_status),
    KEY idx_arc_borrow_applicant (applicant_id, borrow_status),
    KEY idx_arc_borrow_approver (current_approver_id, borrow_status),
    KEY idx_arc_borrow_end (end_date),
    CONSTRAINT ck_arc_borrow_dates CHECK (end_date >= start_date)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='借阅单';

CREATE TABLE IF NOT EXISTS arc_approval_record (
    record_id BIGINT NOT NULL AUTO_INCREMENT COMMENT '审批流水ID',
    borrow_id BIGINT NOT NULL COMMENT '借阅单ID',
    approval_level TINYINT NOT NULL DEFAULT 1 COMMENT '审批级数',
    approver_id BIGINT NOT NULL COMMENT '审批人ID',
    approver_name VARCHAR(64) NOT NULL COMMENT '审批人姓名',
    result VARCHAR(16) NOT NULL COMMENT 'APPROVED/REJECTED',
    opinion VARCHAR(500) DEFAULT NULL COMMENT '审批意见，驳回必填',
    handled_at DATETIME NOT NULL COMMENT '处理时间',
    PRIMARY KEY (record_id),
    KEY idx_arc_approval_borrow (borrow_id, handled_at),
    KEY idx_arc_approval_approver (approver_id, handled_at),
    CONSTRAINT fk_arc_approval_borrow FOREIGN KEY (borrow_id) REFERENCES arc_borrow (borrow_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='借阅审批流水';

-- 续借申请：同一借阅单同时最多一条 PENDING，批准后回写 arc_borrow.end_date。
CREATE TABLE IF NOT EXISTS arc_borrow_renew (
    renew_id BIGINT NOT NULL AUTO_INCREMENT COMMENT '续借申请ID',
    borrow_id BIGINT NOT NULL COMMENT '原借阅单ID',
    applicant_id BIGINT NOT NULL COMMENT '申请人ID',
    applicant_name VARCHAR(64) NOT NULL COMMENT '申请人姓名',
    old_end_date DATE NOT NULL COMMENT '原应归还日',
    requested_end_date DATE NOT NULL COMMENT '申请的新应归还日',
    reason VARCHAR(500) NOT NULL COMMENT '续借原因',
    renew_status VARCHAR(16) NOT NULL DEFAULT 'PENDING' COMMENT 'PENDING/APPROVED/REJECTED/WITHDRAWN',
    approver_id BIGINT DEFAULT NULL COMMENT '审批人ID',
    approver_name VARCHAR(64) DEFAULT NULL COMMENT '审批人姓名',
    opinion VARCHAR(500) DEFAULT NULL COMMENT '审批意见',
    handled_at DATETIME DEFAULT NULL COMMENT '处理时间',
    version INT NOT NULL DEFAULT 0 COMMENT '乐观锁版本',
    create_by VARCHAR(64) NOT NULL DEFAULT '' COMMENT '创建人',
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    update_by VARCHAR(64) DEFAULT NULL COMMENT '更新人',
    update_time DATETIME DEFAULT NULL COMMENT '更新时间',
    PRIMARY KEY (renew_id),
    KEY idx_arc_renew_borrow (borrow_id, renew_status),
    KEY idx_arc_renew_status (renew_status, create_time),
    CONSTRAINT fk_arc_renew_borrow FOREIGN KEY (borrow_id) REFERENCES arc_borrow (borrow_id),
    CONSTRAINT ck_arc_renew_dates CHECK (requested_end_date > old_end_date)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='借阅续借申请';

-- 菜单与权限点。权限名与 M01 一致使用 camelCase：borrowQuery/borrowView/borrowApply/borrowApprove/borrowLend/borrowReturn。
START TRANSACTION;
INSERT INTO sys_menu (menu_name,parent_id,order_num,url,target,menu_type,visible,is_refresh,perms,icon,create_by,create_time,remark)
SELECT '借阅管理',0,7,'/borrow/list','menuItem','C','0','1','borrowQuery','fa fa-exchange','admin',NOW(),'m07-borrow-001'
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE url='/borrow/list' OR perms='borrowQuery');
-- 早期脚本把 target 置空导致菜单在浏览器新页打开，统一修正为页内标签页
UPDATE sys_menu SET target='menuItem' WHERE url='/borrow/list';

INSERT INTO sys_menu (menu_name,parent_id,order_num,url,target,menu_type,visible,is_refresh,perms,icon,create_by,create_time,remark)
SELECT '借阅详情', p.menu_id,1,'','','F','0','1','borrowView','#','admin',NOW(),'m07-borrow-001'
FROM (SELECT menu_id FROM sys_menu WHERE perms='borrowQuery' LIMIT 1) p
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE perms='borrowView');

INSERT INTO sys_menu (menu_name,parent_id,order_num,url,target,menu_type,visible,is_refresh,perms,icon,create_by,create_time,remark)
SELECT '借阅申请', p.menu_id,2,'','','F','0','1','borrowApply','#','admin',NOW(),'m07-borrow-001'
FROM (SELECT menu_id FROM sys_menu WHERE perms='borrowQuery' LIMIT 1) p
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE perms='borrowApply');

INSERT INTO sys_menu (menu_name,parent_id,order_num,url,target,menu_type,visible,is_refresh,perms,icon,create_by,create_time,remark)
SELECT '借阅审批', p.menu_id,3,'','','F','0','1','borrowApprove','#','admin',NOW(),'m07-borrow-001'
FROM (SELECT menu_id FROM sys_menu WHERE perms='borrowQuery' LIMIT 1) p
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE perms='borrowApprove');

INSERT INTO sys_menu (menu_name,parent_id,order_num,url,target,menu_type,visible,is_refresh,perms,icon,create_by,create_time,remark)
SELECT '登记借出', p.menu_id,4,'','','F','0','1','borrowLend','#','admin',NOW(),'m07-borrow-001'
FROM (SELECT menu_id FROM sys_menu WHERE perms='borrowQuery' LIMIT 1) p
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE perms='borrowLend');

INSERT INTO sys_menu (menu_name,parent_id,order_num,url,target,menu_type,visible,is_refresh,perms,icon,create_by,create_time,remark)
SELECT '登记归还', p.menu_id,5,'','','F','0','1','borrowReturn','#','admin',NOW(),'m07-borrow-001'
FROM (SELECT menu_id FROM sys_menu WHERE perms='borrowQuery' LIMIT 1) p
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE perms='borrowReturn');

INSERT INTO sys_menu (menu_name,parent_id,order_num,url,target,menu_type,visible,is_refresh,perms,icon,create_by,create_time,remark)
SELECT '借阅导出', p.menu_id,6,'','','F','0','1','borrowExport','#','admin',NOW(),'m07-borrow-001'
FROM (SELECT menu_id FROM sys_menu WHERE perms='borrowQuery' LIMIT 1) p
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE perms='borrowExport');

INSERT INTO sys_menu (menu_name,parent_id,order_num,url,target,menu_type,visible,is_refresh,perms,icon,create_by,create_time,remark)
SELECT '借阅导入', p.menu_id,7,'','','F','0','1','borrowImport','#','admin',NOW(),'m07-borrow-001'
FROM (SELECT menu_id FROM sys_menu WHERE perms='borrowQuery' LIMIT 1) p
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE perms='borrowImport');
-- 驾驶舱不单独占左侧菜单，入口放在借阅列表工具栏；页面权限复用 borrowQuery。
COMMIT;
-- 管理员重新登录后可见菜单；其他角色在角色管理中授予 borrowQuery 及对应按钮权限。


-- M08 气象采集
-- ============================================================
-- M08 气象数据采集与管理 建表与菜单脚本
-- 对应详细设计：表 3-10 weather_city、表 3-11 weather_forecast、表 3-12 weather_collect_log
-- 字段编号：DR-113 cityCode、DR-115 collectStatus、DR-116 weatherText、DR-117/118 温度、
--            DR-119 humidity、DR-120 windLevel、DR-121 dataSource、DR-122 forecastTime、
--            DR-123 collectTime、DR-124 lastSuccessAt、DR-125 statusMessage
-- 可重复执行；不重建 sys_* 表。
-- ============================================================

CREATE TABLE IF NOT EXISTS weather_city (
    city_code    VARCHAR(20)  NOT NULL COMMENT '行政区划城市编码 DR-113',
    city_name    VARCHAR(64)  NOT NULL COMMENT '城市显示名',
    latitude     DECIMAL(9,6) DEFAULT NULL COMMENT '纬度（采集器调用天气源使用）',
    longitude    DECIMAL(9,6) DEFAULT NULL COMMENT '经度（采集器调用天气源使用）',
    enabled      TINYINT      NOT NULL DEFAULT 1 COMMENT '是否参与采集',
    data_source  VARCHAR(128) DEFAULT NULL COMMENT '首选数据源标识',
    remark       VARCHAR(255) NOT NULL DEFAULT '' COMMENT '备注',
    create_by    VARCHAR(64)  NOT NULL DEFAULT '' COMMENT '创建人',
    created_at   DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updated_at   DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (city_code),
    KEY idx_weather_city_enabled (enabled)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='M08 采集城市配置';

CREATE TABLE IF NOT EXISTS weather_forecast (
    forecast_id   BIGINT       NOT NULL AUTO_INCREMENT COMMENT '预报记录主键',
    city_code     VARCHAR(20)  NOT NULL COMMENT '城市编码 DR-113',
    forecast_time DATETIME     NOT NULL COMMENT '预报有效时间 DR-122（业务键之一）',
    forecast_date DATE         DEFAULT NULL COMMENT '旧接口兼容字段 DR-114',
    weather_text  VARCHAR(64)  NOT NULL COMMENT '天气现象 DR-116',
    temp_min      DECIMAL(5,2) NOT NULL COMMENT '最低温 DR-117',
    temp_max      DECIMAL(5,2) NOT NULL COMMENT '最高温 DR-118',
    humidity      DECIMAL(5,2) DEFAULT NULL COMMENT '相对湿度 DR-119',
    wind_level    VARCHAR(32)  DEFAULT NULL COMMENT '风力描述 DR-120',
    data_source   VARCHAR(128) NOT NULL COMMENT '数据来源标识 DR-121',
    collect_time  DATETIME     NOT NULL COMMENT '服务端接收时间 DR-123',
    version       INT          NOT NULL DEFAULT 0 COMMENT '乐观锁版本',
    revoked       TINYINT      NOT NULL DEFAULT 0 COMMENT '是否已撤销（逻辑删除）',
    revoked_at    DATETIME     DEFAULT NULL COMMENT '撤销时间',
    revoked_by    VARCHAR(64)  DEFAULT NULL COMMENT '撤销人',
    revoke_reason VARCHAR(255) DEFAULT NULL COMMENT '撤销原因',
    created_at    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updated_at    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (forecast_id),
    UNIQUE KEY uk_weather_city_time (city_code, forecast_time),
    KEY idx_weather_forecast_time (forecast_time),
    KEY idx_weather_forecast_status (revoked, forecast_time),
    CONSTRAINT ck_weather_temp CHECK (temp_max >= temp_min),
    CONSTRAINT ck_weather_humidity CHECK (humidity IS NULL OR (humidity >= 0 AND humidity <= 100))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='M08 天气预报记录';

CREATE TABLE IF NOT EXISTS weather_collect_log (
    collect_id      BIGINT       NOT NULL AUTO_INCREMENT COMMENT '采集运行主键',
    city_code       VARCHAR(20)  NOT NULL COMMENT '目标城市',
    collect_status  VARCHAR(20)  NOT NULL COMMENT 'SUCCESS/FAILED/STALE DR-115',
    forecast_count  INT          NOT NULL DEFAULT 0 COMMENT '本次接收预报条数',
    accepted_count  INT          NOT NULL DEFAULT 0 COMMENT '本次入库条数',
    last_success_at DATETIME     DEFAULT NULL COMMENT '最后成功采集时间 DR-124',
    error_code      VARCHAR(32)  DEFAULT NULL COMMENT '错误码',
    message         VARCHAR(255) DEFAULT NULL COMMENT '脱敏摘要 DR-125',
    request_id      VARCHAR(64)  DEFAULT NULL COMMENT '采集请求编号',
    collect_time    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '接收时间',
    PRIMARY KEY (collect_id),
    KEY idx_weather_log_city (city_code, collect_time),
    KEY idx_weather_log_status (collect_status, collect_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='M08 采集运行记录';

-- 默认城市（成都/北京/上海），坐标供 Open-Meteo 采集使用
INSERT INTO weather_city (city_code, city_name, latitude, longitude, enabled, data_source, create_by)
SELECT * FROM (
    SELECT '510100' AS city_code, '成都市' AS city_name, 30.66342 AS latitude, 104.07208 AS longitude, 1 AS enabled, 'open-meteo' AS data_source, 'admin' AS create_by
    UNION ALL SELECT '110000', '北京市', 39.90420, 116.40740, 1, 'open-meteo', 'admin'
    UNION ALL SELECT '310000', '上海市', 31.23040, 121.47370, 1, 'open-meteo', 'admin'
) t WHERE NOT EXISTS (SELECT 1 FROM weather_city w WHERE w.city_code = t.city_code);

START TRANSACTION;

-- 菜单：气象管理（C）与权限点
INSERT INTO sys_menu (menu_name,parent_id,order_num,url,target,menu_type,visible,is_refresh,perms,icon,create_by,create_time,remark)
SELECT '气象管理',0,9,'/weather/list','menuItem','C','0','1','weatherQuery','fa fa-cloud','admin',NOW(),'m08-weather-001'
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE url='/weather/list');

INSERT INTO sys_menu (menu_name,parent_id,order_num,url,target,menu_type,visible,is_refresh,perms,icon,create_by,create_time,remark)
SELECT '气象查询',(SELECT menu_id FROM sys_menu WHERE url='/weather/list' LIMIT 1),1,'#','','F','0','1','weatherQuery','#','admin',NOW(),''
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE perms='weatherQuery' AND menu_type='F');

INSERT INTO sys_menu (menu_name,parent_id,order_num,url,target,menu_type,visible,is_refresh,perms,icon,create_by,create_time,remark)
SELECT '气象维护',(SELECT menu_id FROM sys_menu WHERE url='/weather/list' LIMIT 1),2,'#','','F','0','1','weatherManage','#','admin',NOW(),''
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE perms='weatherManage' AND menu_type='F');

INSERT INTO sys_menu (menu_name,parent_id,order_num,url,target,menu_type,visible,is_refresh,perms,icon,create_by,create_time,remark)
SELECT '气象导出',(SELECT menu_id FROM sys_menu WHERE url='/weather/list' LIMIT 1),3,'#','','F','0','1','weatherExport','#','admin',NOW(),''
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE perms='weatherExport' AND menu_type='F');

INSERT INTO sys_menu (menu_name,parent_id,order_num,url,target,menu_type,visible,is_refresh,perms,icon,create_by,create_time,remark)
SELECT '气象采集',(SELECT menu_id FROM sys_menu WHERE url='/weather/list' LIMIT 1),4,'#','','F','0','1','weatherCollect','#','admin',NOW(),''
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE perms='weatherCollect' AND menu_type='F');

-- 管理员角色与普通角色默认可见（普通角色后续按需授予）
INSERT INTO sys_role_menu (role_id, menu_id)
SELECT 1, m.menu_id FROM sys_menu m
WHERE (m.url='/weather/list' OR m.perms IN ('weatherQuery','weatherManage','weatherExport','weatherCollect'))
  AND NOT EXISTS (SELECT 1 FROM sys_role_menu rm WHERE rm.role_id=1 AND rm.menu_id=m.menu_id);

UPDATE sys_menu SET target='menuItem' WHERE url='/weather/list';

COMMIT;


-- M13 用户组兼容字段
SET @qrs_ddl = (SELECT IF(COUNT(*)=0,
    'ALTER TABLE arc_user_group ADD COLUMN group_type VARCHAR(8) NOT NULL DEFAULT ''TEAM''', 'DO 0') FROM information_schema.columns
    WHERE table_schema=DATABASE() AND table_name='arc_user_group' AND column_name='group_type');
PREPARE qrs_stmt FROM @qrs_ddl;
EXECUTE qrs_stmt;
DEALLOCATE PREPARE qrs_stmt;
SET @qrs_ddl = (SELECT IF(COUNT(*)=0,
    'ALTER TABLE arc_user_group ADD COLUMN dept_id BIGINT NULL', 'DO 0') FROM information_schema.columns
    WHERE table_schema=DATABASE() AND table_name='arc_user_group' AND column_name='dept_id');
PREPARE qrs_stmt FROM @qrs_ddl;
EXECUTE qrs_stmt;
DEALLOCATE PREPARE qrs_stmt;
SET @qrs_ddl = (SELECT IF(COUNT(*)=0,
    'ALTER TABLE arc_user_group ADD COLUMN include_children TINYINT NOT NULL DEFAULT 0', 'DO 0') FROM information_schema.columns
    WHERE table_schema=DATABASE() AND table_name='arc_user_group' AND column_name='include_children');
PREPARE qrs_stmt FROM @qrs_ddl;
EXECUTE qrs_stmt;
DEALLOCATE PREPARE qrs_stmt;


-- M19 OCR 字段与页级结果（按列检查，支持重复执行）
START TRANSACTION;

-- 1) 附件：是否手写扫描件、整份识别状态、总页数、失败原因、完成时间
SET @qrs_ddl = (SELECT IF(COUNT(*)=0,
    'ALTER TABLE arc_file ADD COLUMN ocr_required TINYINT     NOT NULL DEFAULT 0     COMMENT ''是否手写扫描件（需OCR）''', 'DO 0') FROM information_schema.columns
    WHERE table_schema=DATABASE() AND table_name='arc_file' AND column_name='ocr_required');
PREPARE qrs_stmt FROM @qrs_ddl;
EXECUTE qrs_stmt;
DEALLOCATE PREPARE qrs_stmt;

SET @qrs_ddl = (SELECT IF(COUNT(*)=0,
    'ALTER TABLE arc_file ADD COLUMN ocr_status   VARCHAR(12) NOT NULL DEFAULT ''NONE'' COMMENT ''NONE未识别/RUNNING识别中/DONE完成/FAILED失败''', 'DO 0') FROM information_schema.columns
    WHERE table_schema=DATABASE() AND table_name='arc_file' AND column_name='ocr_status');
PREPARE qrs_stmt FROM @qrs_ddl;
EXECUTE qrs_stmt;
DEALLOCATE PREPARE qrs_stmt;

SET @qrs_ddl = (SELECT IF(COUNT(*)=0,
    'ALTER TABLE arc_file ADD COLUMN ocr_pages    INT         NOT NULL DEFAULT 0     COMMENT ''PDF总页数''', 'DO 0') FROM information_schema.columns
    WHERE table_schema=DATABASE() AND table_name='arc_file' AND column_name='ocr_pages');
PREPARE qrs_stmt FROM @qrs_ddl;
EXECUTE qrs_stmt;
DEALLOCATE PREPARE qrs_stmt;

SET @qrs_ddl = (SELECT IF(COUNT(*)=0,
    'ALTER TABLE arc_file ADD COLUMN ocr_error    VARCHAR(200) NULL                  COMMENT ''整份识别失败原因''', 'DO 0') FROM information_schema.columns
    WHERE table_schema=DATABASE() AND table_name='arc_file' AND column_name='ocr_error');
PREPARE qrs_stmt FROM @qrs_ddl;
EXECUTE qrs_stmt;
DEALLOCATE PREPARE qrs_stmt;

SET @qrs_ddl = (SELECT IF(COUNT(*)=0,
    'ALTER TABLE arc_file ADD COLUMN ocr_time     DATETIME    NULL                   COMMENT ''识别完成时间''', 'DO 0') FROM information_schema.columns
    WHERE table_schema=DATABASE() AND table_name='arc_file' AND column_name='ocr_time');
PREPARE qrs_stmt FROM @qrs_ddl;
EXECUTE qrs_stmt;
DEALLOCATE PREPARE qrs_stmt;


-- 2) 页级识别结果：一页一行，TEXT=文本层抽取，OCR=识别结果
CREATE TABLE IF NOT EXISTS arc_ocr_page (
    file_id     BIGINT       NOT NULL COMMENT '附件ID',
    page_no     INT          NOT NULL COMMENT '页码，从1开始',
    source      VARCHAR(8)   NOT NULL COMMENT 'TEXT文本层 / OCR识别',
    text        MEDIUMTEXT   NOT NULL COMMENT '该页文本',
    char_count  INT          NOT NULL DEFAULT 0 COMMENT '字符数',
    duration_ms INT          NOT NULL DEFAULT 0 COMMENT '该页耗时（毫秒）',
    error       VARCHAR(200) NULL             COMMENT '该页失败原因',
    create_time DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (file_id, page_no),
    KEY idx_ocr_page_file (file_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='附件OCR页级结果';

-- 3) 档案：附件识别文本汇总，供 M05 检索全文命中
SET @qrs_ddl = (SELECT IF(COUNT(*)=0,
    'ALTER TABLE arc_archive ADD COLUMN ocr_text LONGTEXT NULL COMMENT ''附件OCR汇总文本（M05检索用）''', 'DO 0') FROM information_schema.columns
    WHERE table_schema=DATABASE() AND table_name='arc_archive' AND column_name='ocr_text');
PREPARE qrs_stmt FROM @qrs_ddl;
EXECUTE qrs_stmt;
DEALLOCATE PREPARE qrs_stmt;


COMMIT;


-- M19B OCR 结构化结果
-- ---------- 1. 扩展 arc_ocr_page：记录该页属于哪种单据模板 ----------
SET @sql = (SELECT IF((SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'arc_ocr_page' AND COLUMN_NAME = 'template_code') = 0,
    'ALTER TABLE arc_ocr_page ADD COLUMN template_code VARCHAR(20) NULL COMMENT ''单据模板编号，如 ZG-601''',
    'SELECT 1'));
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @sql = (SELECT IF((SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'arc_ocr_page' AND COLUMN_NAME = 'page_kind') = 0,
    'ALTER TABLE arc_ocr_page ADD COLUMN page_kind VARCHAR(16) NULL COMMENT ''页类型：PROBE 探伤/COATING 涂装/OTHER 其他''',
    'SELECT 1'));
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @sql = (SELECT IF((SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'arc_ocr_page' AND COLUMN_NAME = 'figure_count') = 0,
    'ALTER TABLE arc_ocr_page ADD COLUMN figure_count TINYINT NOT NULL DEFAULT 0 COMMENT ''该页裂纹位置图数量''',
    'SELECT 1'));
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

-- ---------- 2. 探伤页字段（键值对） ----------
CREATE TABLE IF NOT EXISTS arc_ocr_field (
    id          BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    file_id     BIGINT       NOT NULL COMMENT '附件ID',
    page_no     INT          NOT NULL COMMENT '页码（从1开始）',
    field_key   VARCHAR(48)  NOT NULL COMMENT '字段标识，如 car_no',
    field_label VARCHAR(64)  NULL COMMENT '字段中文名，如 车号',
    raw_text    VARCHAR(255) NULL COMMENT '识别原文',
    norm_value  VARCHAR(128) NULL COMMENT '归一化值（日期转 yyyy-MM-dd）',
    confidence  DECIMAL(4,3) NULL COMMENT '置信度 0-1',
    source      VARCHAR(8)   NOT NULL DEFAULT 'AUTO' COMMENT 'AUTO 自动 / MANUAL 人工',
    create_time DATETIME     NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    PRIMARY KEY (id),
    KEY idx_field_file_page (file_id, page_no, field_key)
) ENGINE = INNODB DEFAULT CHARSET = utf8mb4 COMMENT = 'M19B 探伤页字段抽取结果';

-- ---------- 3. 探伤标记（裂纹位置图上的 ○ / → / —） ----------
CREATE TABLE IF NOT EXISTS arc_ocr_mark (
    id            BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    file_id       BIGINT       NOT NULL COMMENT '附件ID',
    page_no       INT          NOT NULL COMMENT '页码（从1开始）',
    template_code VARCHAR(20)  NULL COMMENT '单据模板编号',
    figure_no     TINYINT      NOT NULL DEFAULT 1 COMMENT '位置图序号：1 上/正面，2 下/背面',
    cell          VARCHAR(8)   NULL COMMENT '网格格号，如 B4',
    x_norm        DECIMAL(6,4) NULL COMMENT '左上角 X，相对该图宽度的比例 0-1',
    y_norm        DECIMAL(6,4) NULL COMMENT '左上角 Y，相对该图高度的比例 0-1',
    w_norm        DECIMAL(6,4) NULL COMMENT '宽度比例',
    h_norm        DECIMAL(6,4) NULL COMMENT '高度比例',
    symbol        VARCHAR(8)   NULL COMMENT 'CIRCLE 圆 / ARROW 箭头 / DASH 短横',
    meaning       VARCHAR(64)  NULL COMMENT '本页备注解析出的部位语义，如 反面缺陷',
    source        VARCHAR(8)   NOT NULL DEFAULT 'AUTO' COMMENT 'AUTO 候选 / MANUAL 人工确认',
    status        VARCHAR(12)  NOT NULL DEFAULT 'PENDING' COMMENT 'PENDING 待确认 / CONFIRMED 已确认 / IGNORED 已忽略',
    confidence    DECIMAL(4,3) NULL COMMENT '置信度',
    reviewer_id   BIGINT       NULL COMMENT '确认人ID',
    reviewer_name VARCHAR(64)  NULL COMMENT '确认人',
    review_time   DATETIME     NULL COMMENT '确认时间',
    create_time   DATETIME     NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    PRIMARY KEY (id),
    KEY idx_mark_file_page (file_id, page_no, figure_no)
) ENGINE = INNODB DEFAULT CHARSET = utf8mb4 COMMENT = 'M19B 探伤标记坐标与类型';

-- ---------- 4. 涂装工序日期/起止时间 ----------
CREATE TABLE IF NOT EXISTS arc_ocr_date (
    id           BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    file_id      BIGINT       NOT NULL COMMENT '附件ID',
    page_no      INT          NOT NULL COMMENT '页码（从1开始）',
    record_code  VARCHAR(64)  NULL COMMENT '记录编号，如 CDKTA4-ZLQR-KF-002',
    table_name   VARCHAR(128) NULL COMMENT '表名',
    row_no       INT          NULL COMMENT '表内行序号',
    item_name    VARCHAR(255) NULL COMMENT '检查项目名称',
    field_name   VARCHAR(32)  NULL COMMENT '字段：涂刮起止/打磨起止/自检日期/互检日期/专检日期/检查结果',
    raw_text     VARCHAR(255) NULL COMMENT '手写原文',
    start_time   VARCHAR(20)  NULL COMMENT '归一化开始时间 yyyy-MM-dd HH:mm',
    end_time     VARCHAR(20)  NULL COMMENT '归一化结束时间 yyyy-MM-dd HH:mm',
    parse_status VARCHAR(12)  NULL COMMENT 'OK / PARTIAL / FAILED',
    confidence   DECIMAL(4,3) NULL COMMENT '置信度 0-1',
    crop_path    VARCHAR(255) NULL COMMENT '原图小截图相对路径',
    source       VARCHAR(8)   NOT NULL DEFAULT 'AUTO' COMMENT 'AUTO 自动 / MANUAL 人工',
    create_time  DATETIME     NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    PRIMARY KEY (id),
    KEY idx_date_file_page (file_id, page_no),
    KEY idx_date_record (record_code)
) ENGINE = INNODB DEFAULT CHARSET = utf8mb4 COMMENT = 'M19B 涂装工序日期起止抽取结果';


-- 跨模块菜单与岗位功能权限补齐
START TRANSACTION;

-- M19 OCR 功能权限点（缺少菜单定义，代码已在用）
INSERT INTO sys_menu(menu_name,parent_id,order_num,url,target,menu_type,visible,is_refresh,perms,icon,create_by,create_time,remark)
SELECT x.n,parent.menu_id,x.s,'#','','F','0','1',x.perm,'#','admin',NOW(),'M19 OCR 功能权限（仓库补定义）'
FROM (SELECT '查看识别结果' n,91 s,'archiveOcrRead' perm UNION ALL
      SELECT '提交识别任务',92,'archiveOcrSubmit' UNION ALL
      SELECT '人工校对识别结果',93,'archiveOcrCorrect' UNION ALL
      SELECT '导出识别结果',94,'archiveOcrExport') x
CROSS JOIN (SELECT MIN(menu_id) menu_id FROM sys_menu WHERE perms='archiveSearch') parent
WHERE parent.menu_id IS NOT NULL AND NOT EXISTS (SELECT 1 FROM sys_menu m WHERE m.perms=x.perm);

-- M07 借阅：申请与查询给普通用户、档案管理员；审批办理与导入导出给档案管理员
INSERT INTO sys_role_menu(role_id,menu_id)
SELECT r.role_id,m.menu_id FROM sys_role r JOIN sys_menu m ON (
  (r.role_key IN ('arc_user','arc_archivist') AND m.perms IN (
     'borrowApply','borrowView','borrowQuery'))
  OR (r.role_key='arc_archivist' AND m.perms IN (
     'borrowApprove','borrowLend','borrowReturn','borrowImport','borrowExport'))
) WHERE NOT EXISTS (SELECT 1 FROM sys_role_menu rm WHERE rm.role_id=r.role_id AND rm.menu_id=m.menu_id);

-- M06 阅览规则与档案复制/移动：按矩阵归档案管理员的配置类操作
INSERT INTO sys_role_menu(role_id,menu_id)
SELECT r.role_id,m.menu_id FROM sys_role r JOIN sys_menu m ON (
  r.role_key='arc_archivist' AND m.perms IN (
     'archivePreviewRule','archiveReadingCopy','archiveReadingMove')
) WHERE NOT EXISTS (SELECT 1 FROM sys_role_menu rm WHERE rm.role_id=r.role_id AND rm.menu_id=m.menu_id);

-- M19 OCR：识别文本查看给普通用户与档案管理员；提交、校对、导出归档案管理员
INSERT INTO sys_role_menu(role_id,menu_id)
SELECT r.role_id,m.menu_id FROM sys_role r JOIN sys_menu m ON (
  (r.role_key IN ('arc_user','arc_archivist') AND m.perms IN ('archiveOcrRead'))
  OR (r.role_key='arc_archivist' AND m.perms IN (
     'archiveOcrSubmit','archiveOcrCorrect','archiveOcrExport'))
) WHERE NOT EXISTS (SELECT 1 FROM sys_role_menu rm WHERE rm.role_id=r.role_id AND rm.menu_id=m.menu_id);

COMMIT;


-- M15 系统维护与 M03 档案集关联
-- M15 配置、备份恢复与保存巡检；M03 档案集关联。
CREATE TABLE IF NOT EXISTS arc_maintenance_setting (
 setting_key VARCHAR(80) PRIMARY KEY, setting_name VARCHAR(100) NOT NULL,
 setting_type VARCHAR(20) NOT NULL, value_json JSON NOT NULL, enabled TINYINT NOT NULL DEFAULT 1,
 sort_no INT NOT NULL DEFAULT 0, revision INT NOT NULL DEFAULT 0,
 create_by VARCHAR(64) NOT NULL, create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
 update_by VARCHAR(64) NOT NULL, update_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE IF NOT EXISTS arc_maintenance_job (
 job_id VARCHAR(36) PRIMARY KEY, job_type VARCHAR(16) NOT NULL, status VARCHAR(20) NOT NULL,
 source_id VARCHAR(36), actor_id BIGINT NOT NULL, actor_name VARCHAR(64) NOT NULL,
 approved_by BIGINT, approved_name VARCHAR(64), approved_time DATETIME,
 started_time DATETIME, finished_time DATETIME, result_json JSON, error_message VARCHAR(500),
 revision INT NOT NULL DEFAULT 0, create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
 KEY idx_arc_maintenance_job_query(job_type,status,create_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE IF NOT EXISTS arc_maintenance_inspection (
 item_id BIGINT PRIMARY KEY AUTO_INCREMENT, job_id VARCHAR(36) NOT NULL,
 archive_id BIGINT, file_id BIGINT, version_no INT, reference_kind VARCHAR(20) NOT NULL,
 file_name VARCHAR(255) NOT NULL, store_key VARCHAR(500) NOT NULL,
 expected_size BIGINT, expected_sha VARCHAR(64), actual_size BIGINT, actual_sha VARCHAR(64),
 outcome VARCHAR(20) NOT NULL, issue VARCHAR(500) NOT NULL, format_check VARCHAR(30) NOT NULL,
 resolved TINYINT NOT NULL DEFAULT 0, create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
 KEY idx_arc_maintenance_item_query(job_id,outcome),
 CONSTRAINT fk_arc_maintenance_item_job FOREIGN KEY(job_id) REFERENCES arc_maintenance_job(job_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE IF NOT EXISTS arc_maintenance_issue_action (
 action_id BIGINT PRIMARY KEY AUTO_INCREMENT, item_id BIGINT NOT NULL, note VARCHAR(500) NOT NULL,
 recheck_job_id VARCHAR(36) NOT NULL, passed TINYINT NOT NULL, actor_id BIGINT NOT NULL,
 actor_name VARCHAR(64) NOT NULL, create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
 CONSTRAINT fk_arc_maintenance_action_item FOREIGN KEY(item_id) REFERENCES arc_maintenance_inspection(item_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE IF NOT EXISTS arc_maintenance_alert (
 alert_id BIGINT PRIMARY KEY AUTO_INCREMENT, event_key VARCHAR(100) NOT NULL,
 object_type VARCHAR(20) NOT NULL DEFAULT 'JOB', object_id VARCHAR(80),
 job_id VARCHAR(36), severity VARCHAR(12) NOT NULL, title VARCHAR(100) NOT NULL,
 message VARCHAR(500) NOT NULL, receiver_role VARCHAR(32) NOT NULL DEFAULT 'arc_system',
 read_time DATETIME, resolved_time DATETIME, create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
 UNIQUE KEY uk_arc_maintenance_alert(event_key)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE IF NOT EXISTS arc_maintenance_alert_read (
 alert_id BIGINT NOT NULL,user_id BIGINT NOT NULL,read_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
 PRIMARY KEY(alert_id,user_id), CONSTRAINT fk_arc_maintenance_alert_read FOREIGN KEY(alert_id) REFERENCES arc_maintenance_alert(alert_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE IF NOT EXISTS arc_maintenance_event (
 event_id BIGINT PRIMARY KEY AUTO_INCREMENT, event_type VARCHAR(32) NOT NULL,
 object_id VARCHAR(80) NOT NULL, actor_id BIGINT NOT NULL, actor_name VARCHAR(64) NOT NULL,
 detail JSON NOT NULL, create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
 KEY idx_arc_maintenance_event(object_id,create_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE IF NOT EXISTS arc_collection_member (
 collection_id BIGINT NOT NULL, archive_id BIGINT NOT NULL, create_by VARCHAR(64) NOT NULL,
 create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
 PRIMARY KEY(collection_id,archive_id), KEY idx_arc_collection_archive(archive_id),
 CONSTRAINT fk_arc_collection_node FOREIGN KEY(collection_id) REFERENCES arc_category(category_id),
 CONSTRAINT fk_arc_collection_archive FOREIGN KEY(archive_id) REFERENCES arc_archive(archive_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
INSERT IGNORE INTO arc_maintenance_setting(setting_key,setting_name,setting_type,value_json,sort_no,create_by,update_by) VALUES
 ('numbering','档号规则','NUMBERING',JSON_OBJECT('prefix','','separator','-','width',6),10,'admin','admin'),
 ('archiving','归档规则','ARCHIVING',JSON_OBJECT('minimumFiles',1),20,'admin','admin'),
 ('preservation','保存巡检','PRESERVATION',JSON_OBJECT('scheduled',false,'intervalDays',7,'minimumFreeMB',512),30,'admin','admin'),
 ('reminder','期限提醒','REMINDER',JSON_OBJECT('advanceDays',30),40,'admin','admin'),
 ('branding','系统标识','BRANDING',JSON_OBJECT('name','档案管理系统','logo',''),50,'admin','admin');
INSERT INTO sys_dict_data(dict_sort,dict_label,dict_value,dict_type,is_default,status,create_by,create_time,remark)
SELECT 99,'无法识别','UNKNOWN','arc_retention_period','N','0','admin',NOW(),'正式归档前须补正保管期限'
WHERE NOT EXISTS(SELECT 1 FROM sys_dict_data WHERE dict_type='arc_retention_period' AND dict_value='UNKNOWN');
INSERT INTO sys_menu(menu_name,parent_id,order_num,url,target,menu_type,visible,is_refresh,perms,icon,create_by,create_time)
SELECT '系统维护',0,12,'/archive/maintenance','menuItem','C','0','1','arc:maintenance:view','fa fa-cogs','admin',NOW()
WHERE NOT EXISTS(SELECT 1 FROM sys_menu WHERE perms='arc:maintenance:view');
INSERT INTO sys_menu(menu_name,parent_id,order_num,url,target,menu_type,visible,is_refresh,perms,icon,create_by,create_time)
SELECT x.label,p.menu_id,x.n,'#','','F','0','1',x.perm,'#','admin',NOW() FROM (
 SELECT '配置维护' label,1 n,'arc:maintenance:config' perm UNION ALL
 SELECT '执行备份',2,'arc:maintenance:backup' UNION ALL SELECT '校验备份',3,'arc:maintenance:verify' UNION ALL
 SELECT '执行恢复',4,'arc:maintenance:restore' UNION ALL SELECT '核准恢复',5,'arc:maintenance:approve' UNION ALL
 SELECT '执行巡检',6,'arc:maintenance:inspect' UNION ALL SELECT '处理异常',7,'arc:maintenance:resolve' UNION ALL
 SELECT '导出维护记录',8,'arc:maintenance:export' UNION ALL SELECT '打印维护记录',9,'arc:maintenance:print'
) x CROSS JOIN (SELECT MIN(menu_id) menu_id FROM sys_menu WHERE perms='arc:maintenance:view') p
WHERE NOT EXISTS(SELECT 1 FROM sys_menu WHERE perms=x.perm);
INSERT INTO sys_role_menu(role_id,menu_id)
SELECT r.role_id,m.menu_id FROM sys_role r JOIN sys_menu m ON m.perms LIKE 'arc:maintenance:%'
WHERE (r.role_key='arc_system' OR (r.role_key='arc_auditor' AND m.perms IN ('arc:maintenance:view','arc:maintenance:export','arc:maintenance:print')))
AND NOT EXISTS(SELECT 1 FROM sys_role_menu rm WHERE rm.role_id=r.role_id AND rm.menu_id=m.menu_id);



-- M14 日志管理表、视图及岗位菜单
CREATE TABLE IF NOT EXISTS arc_runtime_log (
    log_id BIGINT PRIMARY KEY AUTO_INCREMENT,
    title VARCHAR(200) NOT NULL,
    detail TEXT,
    result VARCHAR(8) NOT NULL DEFAULT '成功',
    actor_name VARCHAR(64) NOT NULL DEFAULT 'system',
    ip_address VARCHAR(128) NOT NULL DEFAULT '',
    event_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    KEY idx_runtime_time(event_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS arc_log_note (
    note_id BIGINT PRIMARY KEY AUTO_INCREMENT,
    kind VARCHAR(16) NOT NULL DEFAULT 'RUN',
    title VARCHAR(200) NOT NULL,
    content TEXT NOT NULL,
    result VARCHAR(8) NOT NULL DEFAULT '成功',
    event_time DATETIME NOT NULL,
    deleted TINYINT NOT NULL DEFAULT 0,
    reason VARCHAR(500) NOT NULL DEFAULT '',
    actor_name VARCHAR(64) NOT NULL,
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    KEY idx_note_time(event_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS arc_log_revision (
    revision_id BIGINT PRIMARY KEY AUTO_INCREMENT,
    note_id BIGINT NOT NULL,
    title VARCHAR(200) NOT NULL,
    content TEXT NOT NULL,
    result VARCHAR(8) NOT NULL,
    event_time DATETIME NOT NULL,
    deleted TINYINT NOT NULL,
    reason VARCHAR(500) NOT NULL,
    actor_name VARCHAR(64) NOT NULL,
    revision_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    KEY idx_revision_note(note_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS arc_log_policy (
    policy_id INT PRIMARY KEY,
    retention_days INT NOT NULL DEFAULT 180,
    auto_clean TINYINT NOT NULL DEFAULT 1
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
-- 仅补缺省策略与清理计划，保留管理员已有设置。
INSERT IGNORE INTO arc_log_policy VALUES(1,180,1);

CREATE TABLE IF NOT EXISTS arc_log_cleanup (
    cleanup_id BIGINT PRIMARY KEY AUTO_INCREMENT,
    cutoff_time DATETIME NOT NULL,
    deleted_count INT NOT NULL DEFAULT 0,
    result VARCHAR(8) NOT NULL,
    detail VARCHAR(2000) NOT NULL DEFAULT '',
    actor_name VARCHAR(64) NOT NULL,
    event_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- 统一字段查询，直接读取已有来源，不复制索引和历史数据
CREATE OR REPLACE VIEW arc_log_view AS
SELECT
    CONVERT('OPER' USING utf8mb4) COLLATE utf8mb4_general_ci AS source,
    oper_id AS id,
    CONVERT('用户操作' USING utf8mb4) COLLATE utf8mb4_general_ci AS category,
    CONVERT(title USING utf8mb4) COLLATE utf8mb4_general_ci AS title,
    CONVERT(CAST(business_type AS CHAR) USING utf8mb4) COLLATE utf8mb4_general_ci AS action,
    CONVERT(oper_name USING utf8mb4) COLLATE utf8mb4_general_ci AS actor_name,
    oper_time AS event_time,
    CONVERT(IF(status=0,'成功','失败') USING utf8mb4) COLLATE utf8mb4_general_ci AS result,
    CONVERT(oper_ip USING utf8mb4) COLLATE utf8mb4_general_ci AS ip_address,
    CONVERT(oper_url USING utf8mb4) COLLATE utf8mb4_general_ci AS object_code,
    CONVERT(CONCAT_WS('\n',oper_param,json_result,error_msg) USING utf8mb4) COLLATE utf8mb4_general_ci AS detail,
    CONVERT('自动记录' USING utf8mb4) COLLATE utf8mb4_general_ci AS record_type
FROM sys_oper_log
UNION ALL
SELECT
    CONVERT('ARCHIVE' USING utf8mb4) COLLATE utf8mb4_general_ci AS source,
    event_id AS id,
    CONVERT('档案业务' USING utf8mb4) COLLATE utf8mb4_general_ci AS category,
    CONVERT(event_type USING utf8mb4) COLLATE utf8mb4_general_ci AS title,
    CONVERT(event_type USING utf8mb4) COLLATE utf8mb4_general_ci AS action,
    CONVERT(actor_name USING utf8mb4) COLLATE utf8mb4_general_ci AS actor_name,
    event_time AS event_time,
    CONVERT('成功' USING utf8mb4) COLLATE utf8mb4_general_ci AS result,
    CONVERT('' USING utf8mb4) COLLATE utf8mb4_general_ci AS ip_address,
    CONVERT(COALESCE(archive_code,'') USING utf8mb4) COLLATE utf8mb4_general_ci AS object_code,
    CONVERT(detail USING utf8mb4) COLLATE utf8mb4_general_ci AS detail,
    CONVERT('自动记录' USING utf8mb4) COLLATE utf8mb4_general_ci AS record_type
FROM arc_audit_event
UNION ALL
SELECT
    CONVERT('PERMISSION' USING utf8mb4) COLLATE utf8mb4_general_ci AS source,
    history_id AS id,
    CONVERT('权限审计' USING utf8mb4) COLLATE utf8mb4_general_ci AS category,
    CONVERT(event_type USING utf8mb4) COLLATE utf8mb4_general_ci AS title,
    CONVERT(event_type USING utf8mb4) COLLATE utf8mb4_general_ci AS action,
    CONVERT(actor_name USING utf8mb4) COLLATE utf8mb4_general_ci AS actor_name,
    event_time AS event_time,
    CONVERT('成功' USING utf8mb4) COLLATE utf8mb4_general_ci AS result,
    CONVERT('' USING utf8mb4) COLLATE utf8mb4_general_ci AS ip_address,
    CONVERT(COALESCE(CAST(grant_id AS CHAR),'') USING utf8mb4) COLLATE utf8mb4_general_ci AS object_code,
    CONVERT(CONCAT_WS('\n',reason,CONCAT('变更前：',before_json),CONCAT('变更后：',after_json)) USING utf8mb4) COLLATE utf8mb4_general_ci AS detail,
    CONVERT('自动记录' USING utf8mb4) COLLATE utf8mb4_general_ci AS record_type
FROM arc_permission_grant_history
UNION ALL
SELECT
    CONVERT('RUNTIME' USING utf8mb4) COLLATE utf8mb4_general_ci AS source,
    log_id AS id,
    CONVERT('运行异常' USING utf8mb4) COLLATE utf8mb4_general_ci AS category,
    CONVERT(title USING utf8mb4) COLLATE utf8mb4_general_ci AS title,
    CONVERT('运行事件' USING utf8mb4) COLLATE utf8mb4_general_ci AS action,
    CONVERT(actor_name USING utf8mb4) COLLATE utf8mb4_general_ci AS actor_name,
    event_time AS event_time,
    CONVERT(result USING utf8mb4) COLLATE utf8mb4_general_ci AS result,
    CONVERT(ip_address USING utf8mb4) COLLATE utf8mb4_general_ci AS ip_address,
    CONVERT('' USING utf8mb4) COLLATE utf8mb4_general_ci AS object_code,
    CONVERT(detail USING utf8mb4) COLLATE utf8mb4_general_ci AS detail,
    CONVERT('自动记录' USING utf8mb4) COLLATE utf8mb4_general_ci AS record_type
FROM arc_runtime_log
UNION ALL
SELECT
    CONVERT('JOB' USING utf8mb4) COLLATE utf8mb4_general_ci AS source,
    job_log_id AS id,
    CONVERT('运行异常' USING utf8mb4) COLLATE utf8mb4_general_ci AS category,
    CONVERT(job_name USING utf8mb4) COLLATE utf8mb4_general_ci AS title,
    CONVERT(invoke_target USING utf8mb4) COLLATE utf8mb4_general_ci AS action,
    CONVERT('定时任务' USING utf8mb4) COLLATE utf8mb4_general_ci AS actor_name,
    create_time AS event_time,
    CONVERT(IF(status='0','成功','失败') USING utf8mb4) COLLATE utf8mb4_general_ci AS result,
    CONVERT('' USING utf8mb4) COLLATE utf8mb4_general_ci AS ip_address,
    CONVERT('' USING utf8mb4) COLLATE utf8mb4_general_ci AS object_code,
    CONVERT(CONCAT_WS('\n',job_message,exception_info) USING utf8mb4) COLLATE utf8mb4_general_ci AS detail,
    CONVERT('自动记录' USING utf8mb4) COLLATE utf8mb4_general_ci AS record_type
FROM sys_job_log
UNION ALL
SELECT
    CONVERT('NOTE' USING utf8mb4) COLLATE utf8mb4_general_ci AS source,
    note_id AS id,
    CONVERT('运行异常' USING utf8mb4) COLLATE utf8mb4_general_ci AS category,
    CONVERT(title USING utf8mb4) COLLATE utf8mb4_general_ci AS title,
    CONVERT('人工运行记录' USING utf8mb4) COLLATE utf8mb4_general_ci AS action,
    CONVERT(actor_name USING utf8mb4) COLLATE utf8mb4_general_ci AS actor_name,
    event_time AS event_time,
    CONVERT(result USING utf8mb4) COLLATE utf8mb4_general_ci AS result,
    CONVERT('' USING utf8mb4) COLLATE utf8mb4_general_ci AS ip_address,
    CONVERT('' USING utf8mb4) COLLATE utf8mb4_general_ci AS object_code,
    CONVERT(content USING utf8mb4) COLLATE utf8mb4_general_ci AS detail,
    CONVERT(IF(deleted=1,'人工记录（已删除）','人工记录') USING utf8mb4) COLLATE utf8mb4_general_ci AS record_type
FROM arc_log_note
WHERE kind='RUN';

-- 复用原有日志菜单，只保留系统日志和登录日志两个页面
UPDATE sys_menu SET menu_name='日志管理',parent_id=0,order_num=6,perms='archive:log:view' WHERE menu_id=108;
UPDATE sys_menu SET menu_name='系统日志',url='/archive/log',perms='archive:log:view' WHERE menu_id=500;
UPDATE sys_menu SET url='/archive/log/login',perms='archive:log:view' WHERE menu_id=501;
DELETE FROM sys_role_menu WHERE menu_id IN (108,500,501,1039,1040,1041,1042,1043,1044,1045,1046);
INSERT INTO sys_role_menu(role_id,menu_id)
SELECT r.role_id,m.menu_id FROM sys_role r CROSS JOIN sys_menu m
WHERE r.role_key IN ('admin','arc_system','arc_auditor') AND m.menu_id IN (108,500,501);
DELETE FROM sys_menu WHERE menu_id IN (1039,1040,1041,1042,1043,1044,1045,1046);

INSERT INTO sys_job(job_name,job_group,invoke_target,cron_expression,misfire_policy,concurrent,status,create_by,create_time,remark)
SELECT '过期日志清理','SYSTEM','archiveLogTask.clean','0 0 3 * * ?','3','1','0','admin',NOW(),'按日志保存策略自动清理'
WHERE NOT EXISTS(SELECT 1 FROM sys_job WHERE invoke_target='archiveLogTask.clean');

-- M18 第三方只读档案接口
-- 已有库增量脚本，可重复执行；不自动给普通角色分配接口管理权限。
CREATE TABLE IF NOT EXISTS arc_api_client (
    client_id BIGINT PRIMARY KEY AUTO_INCREMENT,
    client_code VARCHAR(48) NOT NULL,
    client_name VARCHAR(80) NOT NULL,
    user_id BIGINT NOT NULL,
    contact VARCHAR(80) NOT NULL DEFAULT '',
    allowed_apis VARCHAR(200) NOT NULL,
    expires_at DATETIME NULL,
    status VARCHAR(16) NOT NULL DEFAULT 'disabled',
    remark VARCHAR(500) NOT NULL DEFAULT '',
    token_digest CHAR(64) NULL,
    key_version INT NOT NULL DEFAULT 0,
    revision INT NOT NULL DEFAULT 1,
    create_by VARCHAR(64) NOT NULL,
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_by VARCHAR(64),
    update_time DATETIME,
    UNIQUE KEY uk_api_client_code(client_code)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS arc_api_call (
    call_id BIGINT PRIMARY KEY AUTO_INCREMENT,
    client_code VARCHAR(48) NOT NULL,
    client_name VARCHAR(80) NOT NULL DEFAULT '',
    api_code VARCHAR(32) NOT NULL,
    actor_id BIGINT NULL,
    archive_id BIGINT NULL,
    http_status INT NOT NULL,
    result VARCHAR(16) NOT NULL,
    duration_ms BIGINT NOT NULL,
    remote_ip VARCHAR(64) NOT NULL DEFAULT '',
    reason VARCHAR(200) NOT NULL DEFAULT '',
    source VARCHAR(16) NOT NULL DEFAULT 'live',
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    KEY idx_api_call_time(create_time),
    KEY idx_api_call_client(client_code,create_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

INSERT INTO sys_menu(menu_name,parent_id,order_num,url,target,menu_type,visible,is_refresh,perms,icon,create_by,create_time)
SELECT '第三方档案接口',p.parent_id,18,'/records/open-api','menuItem','C','0','1','archiveApiView','fa fa-exchange','admin',NOW()
FROM (SELECT parent_id FROM sys_menu WHERE url='/records/register' ORDER BY menu_id LIMIT 1) p
WHERE NOT EXISTS(SELECT 1 FROM sys_menu WHERE url='/records/open-api');

INSERT INTO sys_menu(menu_name,parent_id,order_num,url,target,menu_type,visible,is_refresh,perms,icon,create_by,create_time)
SELECT a.name,p.menu_id,a.n,'#','','F','0','1',a.perms,'#','admin',NOW()
FROM (SELECT '维护调用方' name,1 n,'archiveApiManage' perms
      UNION ALL SELECT '导入导出清单',2,'archiveApiExport') a
JOIN (SELECT menu_id FROM sys_menu WHERE url='/records/open-api' ORDER BY menu_id LIMIT 1) p
WHERE NOT EXISTS(SELECT 1 FROM sys_menu WHERE perms=a.perms);

-- 全部菜单安装后补齐岗位及父目录权限
START TRANSACTION;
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
INSERT INTO sys_role_menu(role_id,menu_id)
SELECT DISTINCT rm.role_id,@account_permission_root
FROM sys_role_menu rm JOIN sys_menu m ON m.menu_id=rm.menu_id
WHERE m.parent_id=@account_permission_root AND m.menu_type='C'
AND NOT EXISTS(SELECT 1 FROM sys_role_menu old WHERE old.role_id=rm.role_id AND old.menu_id=@account_permission_root);
COMMIT;

-- ================= 侧边栏分组（四角色共用菜单骨架） =================
-- 只调整页面菜单的父目录和顺序，不改变页面菜单ID、按钮权限或角色授权。
-- 父目录本身无 perms；角色通过子菜单授权后自动补齐父目录授权。
START TRANSACTION;
INSERT INTO sys_menu(menu_name,parent_id,order_num,url,target,menu_type,visible,is_refresh,perms,icon,create_by,create_time,remark)
SELECT '档案管理',0,1,'#','','M','0','1','','fa fa-folder-open','admin',NOW(),'SIDEBAR_GROUP_ARCHIVE'
WHERE NOT EXISTS(SELECT 1 FROM sys_menu WHERE remark='SIDEBAR_GROUP_ARCHIVE');
INSERT INTO sys_menu(menu_name,parent_id,order_num,url,target,menu_type,visible,is_refresh,perms,icon,create_by,create_time,remark)
SELECT '归档与库房',0,2,'#','','M','0','1','','fa fa-archive','admin',NOW(),'SIDEBAR_GROUP_STORAGE'
WHERE NOT EXISTS(SELECT 1 FROM sys_menu WHERE remark='SIDEBAR_GROUP_STORAGE');
INSERT INTO sys_menu(menu_name,parent_id,order_num,url,target,menu_type,visible,is_refresh,perms,icon,create_by,create_time,remark)
SELECT '借阅与处置',0,3,'#','','M','0','1','','fa fa-exchange','admin',NOW(),'SIDEBAR_GROUP_LIFECYCLE'
WHERE NOT EXISTS(SELECT 1 FROM sys_menu WHERE remark='SIDEBAR_GROUP_LIFECYCLE');
INSERT INTO sys_menu(menu_name,parent_id,order_num,url,target,menu_type,visible,is_refresh,perms,icon,create_by,create_time,remark)
SELECT '档案配置',0,4,'#','','M','0','1','','fa fa-sliders','admin',NOW(),'SIDEBAR_GROUP_CONFIG'
WHERE NOT EXISTS(SELECT 1 FROM sys_menu WHERE remark='SIDEBAR_GROUP_CONFIG');
SET @sidebar_archive=(SELECT MIN(menu_id) FROM sys_menu WHERE remark='SIDEBAR_GROUP_ARCHIVE');
SET @sidebar_storage=(SELECT MIN(menu_id) FROM sys_menu WHERE remark='SIDEBAR_GROUP_STORAGE');
SET @sidebar_lifecycle=(SELECT MIN(menu_id) FROM sys_menu WHERE remark='SIDEBAR_GROUP_LIFECYCLE');
SET @sidebar_config=(SELECT MIN(menu_id) FROM sys_menu WHERE remark='SIDEBAR_GROUP_CONFIG');
SET @sidebar_system=(SELECT MIN(menu_id) FROM sys_menu WHERE menu_name='系统管理' AND parent_id=0 AND menu_type='M');
UPDATE sys_menu SET menu_name='系统管理',order_num=5,icon='fa fa-cogs'
WHERE menu_id=@sidebar_system;
UPDATE sys_menu SET parent_id=@sidebar_archive,order_num=1
WHERE menu_type='C' AND url IN ('/records/register','/records/search','/records/reading');
UPDATE sys_menu SET parent_id=@sidebar_storage,order_num=1
WHERE menu_type='C' AND url='/records/archiving';
UPDATE sys_menu SET parent_id=@sidebar_storage,order_num=2
WHERE menu_type='C' AND url='/records/batch';
UPDATE sys_menu SET parent_id=@sidebar_storage,order_num=3
WHERE menu_type='C' AND url='/records/location';
UPDATE sys_menu SET parent_id=@sidebar_lifecycle,order_num=1
WHERE menu_type='C' AND url='/borrow/list';
UPDATE sys_menu SET parent_id=@sidebar_lifecycle,order_num=2
WHERE menu_type='C' AND url='/records/appraisal';
UPDATE sys_menu SET parent_id=@sidebar_lifecycle,order_num=3
WHERE menu_type='C' AND url='/records/destroy';
UPDATE sys_menu SET parent_id=@sidebar_config,order_num=1
WHERE menu_type='C' AND url='/archive/catalog';
UPDATE sys_menu SET parent_id=@sidebar_config,order_num=2
WHERE menu_type='C' AND url='/archive/meta-template';
UPDATE sys_menu SET parent_id=@sidebar_config,order_num=3
WHERE menu_type='C' AND url='/records/preview-rules';
UPDATE sys_menu SET parent_id=@sidebar_system,order_num=1
WHERE menu_type='C' AND url='/archive/account';
UPDATE sys_menu SET parent_id=@sidebar_system,order_num=2
WHERE menu_type='C' AND url='/archive/permission';
UPDATE sys_menu SET parent_id=@sidebar_system,order_num=3
WHERE menu_id=108 AND menu_type='M';
UPDATE sys_menu SET parent_id=@sidebar_system,order_num=4
WHERE menu_type='C' AND url='/archive/maintenance';
UPDATE sys_menu SET parent_id=@sidebar_system,order_num=5
WHERE menu_type='C' AND url='/records/open-api';
UPDATE sys_menu SET parent_id=@sidebar_system,order_num=6
WHERE menu_type='C' AND url='/weather/list';
-- 父目录仅对实际拥有子菜单的角色显示，避免普通用户看到空分组。
INSERT INTO sys_role_menu(role_id,menu_id)
SELECT DISTINCT rm.role_id,m.parent_id
FROM sys_role_menu rm JOIN sys_menu m ON m.menu_id=rm.menu_id
WHERE m.menu_type IN ('C','M') AND m.parent_id IN (@sidebar_archive,@sidebar_storage,@sidebar_lifecycle,@sidebar_config,@sidebar_system)
  AND NOT EXISTS(SELECT 1 FROM sys_role_menu old WHERE old.role_id=rm.role_id AND old.menu_id=m.parent_id);
COMMIT;

-- ============================================================
-- M16 待办、公告与消息（成员4）：表、菜单、挂载、角色授权
-- 由原 arc_m16_message.sql / menu_layout_m04.sql / module_role_grants.sql 合并而来
-- ============================================================
-- ============================================================
-- M16 待办、公告与消息 建表与菜单脚本
-- 对应详细设计 5.3.16：biz_todo（表 3-9 扩展）、公告、个人消息
-- 可重复执行；不重建 sys_* 表；公告复用若依页面能力但业务范围独立建表
-- ============================================================

CREATE TABLE IF NOT EXISTS biz_todo (
    todo_id       BIGINT       NOT NULL AUTO_INCREMENT COMMENT '待办主键',
    owner_id      BIGINT       NOT NULL COMMENT '待办所属用户',
    business_key  VARCHAR(128) NOT NULL COMMENT '业务幂等键，如 borrow:approve:12',
    todo_type     VARCHAR(32)  NOT NULL COMMENT 'APPROVAL/OVERDUE/OCR/INSPECT',
    title         VARCHAR(128) NOT NULL COMMENT '标题',
    content       VARCHAR(500) NOT NULL DEFAULT '' COMMENT '说明',
    business_type VARCHAR(32)  DEFAULT NULL COMMENT 'BORROW/ARCHIVE/DESTROY/OCR',
    business_id   VARCHAR(64)  DEFAULT NULL COMMENT '业务主键',
    link_url      VARCHAR(255) DEFAULT NULL COMMENT '跳转地址',
    due_at        DATETIME     DEFAULT NULL COMMENT '期限',
    todo_status   VARCHAR(16)  NOT NULL DEFAULT 'PENDING' COMMENT 'PENDING/DONE/CANCELLED',
    create_by     VARCHAR(64)  NOT NULL DEFAULT '' COMMENT '创建人',
    create_time   DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    finish_by     VARCHAR(64)  DEFAULT NULL COMMENT '办结人',
    finish_time   DATETIME     DEFAULT NULL COMMENT '办结时间',
    PRIMARY KEY (todo_id),
    UNIQUE KEY uk_todo_owner_business (owner_id, business_key),
    KEY idx_todo_owner_status (owner_id, todo_status, create_time),
    KEY idx_todo_type_status (todo_type, todo_status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='M16 个人待办';

CREATE TABLE IF NOT EXISTS biz_notice (
    notice_id       BIGINT        NOT NULL AUTO_INCREMENT COMMENT '公告主键',
    notice_title    VARCHAR(128)  NOT NULL COMMENT '标题',
    notice_content  VARCHAR(2000) NOT NULL DEFAULT '' COMMENT '正文',
    notice_type     VARCHAR(16)   NOT NULL DEFAULT 'NOTICE' COMMENT 'NOTICE 通知 / ANNOUNCE 公告',
    audience_type   VARCHAR(16)   NOT NULL DEFAULT 'ALL' COMMENT 'ALL/DEPT/ROLE',
    audience_value  VARCHAR(255)  NOT NULL DEFAULT '' COMMENT '部门或角色ID，逗号分隔',
    notice_status   VARCHAR(16)   NOT NULL DEFAULT 'DRAFT' COMMENT 'DRAFT/PUBLISHED/WITHDRAWN',
    publish_time    DATETIME      DEFAULT NULL COMMENT '发布时间',
    create_by       VARCHAR(64)   NOT NULL DEFAULT '' COMMENT '创建人',
    create_time     DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    update_time     DATETIME      DEFAULT NULL COMMENT '更新时间',
    PRIMARY KEY (notice_id),
    KEY idx_notice_status (notice_status, publish_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='M16 公告';

CREATE TABLE IF NOT EXISTS biz_message (
    message_id    BIGINT       NOT NULL AUTO_INCREMENT COMMENT '消息主键',
    owner_id      BIGINT       NOT NULL COMMENT '接收人',
    business_key  VARCHAR(128) NOT NULL COMMENT '幂等键，如 borrow:result:12',
    message_type  VARCHAR(32)  NOT NULL COMMENT 'BORROW/OCR/SYSTEM',
    title         VARCHAR(128) NOT NULL COMMENT '标题',
    content       VARCHAR(500) NOT NULL DEFAULT '' COMMENT '正文',
    business_type VARCHAR(32)  DEFAULT NULL COMMENT '业务类型',
    business_id   VARCHAR(64)  DEFAULT NULL COMMENT '业务主键',
    link_url      VARCHAR(255) DEFAULT NULL COMMENT '跳转地址',
    read_flag     TINYINT      NOT NULL DEFAULT 0 COMMENT '是否已读',
    read_time     DATETIME     DEFAULT NULL COMMENT '阅读时间',
    create_by     VARCHAR(64)  NOT NULL DEFAULT '' COMMENT '发送人',
    create_time   DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    PRIMARY KEY (message_id),
    UNIQUE KEY uk_msg_owner_business (owner_id, business_key),
    KEY idx_msg_owner_read (owner_id, read_flag, create_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='M16 个人消息';


-- 菜单：待办与消息（C）、公告管理（C）
INSERT INTO sys_menu (menu_name,parent_id,order_num,url,target,menu_type,visible,is_refresh,perms,icon,create_by,create_time,remark)
SELECT '待办与消息',0,10,'/message/list','menuItem','C','0','1','messageQuery','fa fa-bell','admin',NOW(),'m16-message-001'
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE url='/message/list');

INSERT INTO sys_menu (menu_name,parent_id,order_num,url,target,menu_type,visible,is_refresh,perms,icon,create_by,create_time,remark)
SELECT '公告管理',0,11,'/notice/list','menuItem','C','0','1','noticeQuery','fa fa-bullhorn','admin',NOW(),'m16-notice-001'
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE url='/notice/list');

-- 权限点
INSERT INTO sys_menu (menu_name,parent_id,order_num,url,target,menu_type,visible,is_refresh,perms,icon,create_by,create_time,remark)
SELECT '待办查询',(SELECT menu_id FROM sys_menu WHERE url='/message/list' LIMIT 1),1,'#','','F','0','1','todoQuery','#','admin',NOW(),''
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE perms='todoQuery' AND menu_type='F');

INSERT INTO sys_menu (menu_name,parent_id,order_num,url,target,menu_type,visible,is_refresh,perms,icon,create_by,create_time,remark)
SELECT '待办办结',(SELECT menu_id FROM sys_menu WHERE url='/message/list' LIMIT 1),2,'#','','F','0','1','todoFinish','#','admin',NOW(),''
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE perms='todoFinish' AND menu_type='F');

INSERT INTO sys_menu (menu_name,parent_id,order_num,url,target,menu_type,visible,is_refresh,perms,icon,create_by,create_time,remark)
SELECT '公告维护',(SELECT menu_id FROM sys_menu WHERE url='/notice/list' LIMIT 1),1,'#','','F','0','1','noticeManage','#','admin',NOW(),''
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE perms='noticeManage' AND menu_type='F');

INSERT INTO sys_role_menu (role_id, menu_id)
SELECT 1, m.menu_id FROM sys_menu m
WHERE (m.url IN ('/message/list','/notice/list') OR m.perms IN ('todoQuery','todoFinish','noticeQuery','noticeManage'))
  AND NOT EXISTS (SELECT 1 FROM sys_role_menu rm WHERE rm.role_id=1 AND rm.menu_id=m.menu_id);


-- 菜单挂载：复用团队统一分组变量（不创建父级）；待办与消息置顶，公告管理挂系统管理
SET @sidebar_system := (SELECT MIN(menu_id) FROM sys_menu WHERE menu_name='系统管理' AND parent_id=0 AND menu_type='M');
UPDATE sys_menu SET parent_id=0, order_num=1, target='menuItem' WHERE url='/message/list' AND menu_type='C';
UPDATE sys_menu SET parent_id=COALESCE(@sidebar_system,0), order_num=7, target='menuItem' WHERE url='/notice/list' AND menu_type='C';

-- ============================================================
-- 模块级角色授权补齐（M07 借阅 / M08 气象 / M16 待办公告消息）
-- 背景：这些模块的菜单 SQL 只给 role_id=1（超级管理员）授了权，
--       非管理员角色（含 M13 新增的 arc_* 角色）登录后看不到入口或 403。
-- 口径：按《权限矩阵》——普通用户只申请/查询；档案管理员办理、采集与维护；
--       系统管理员与审计员可查；旧库 common 角色全量补齐以兼容本地环境。
-- 可重复执行：按 (role_id, menu_id) 去重。
-- ============================================================


-- M07 借阅：申请与查询给普通用户、档案管理员；办理与导入导出给档案管理员
INSERT INTO sys_role_menu(role_id,menu_id)
SELECT r.role_id,m.menu_id FROM sys_role r JOIN sys_menu m ON (
  (r.role_key IN ('arc_user','arc_archivist') AND m.perms IN ('borrowQuery','borrowApply','borrowView'))
  OR (r.role_key='arc_archivist' AND m.perms IN
      ('borrowApprove','borrowLend','borrowReturn','borrowImport','borrowExport'))
) WHERE NOT EXISTS (SELECT 1 FROM sys_role_menu rm WHERE rm.role_id=r.role_id AND rm.menu_id=m.menu_id);

-- M08 气象：查询给普通用户/档案管理员/审计员；采集、维护与导出给档案管理员
INSERT INTO sys_role_menu(role_id,menu_id)
SELECT r.role_id,m.menu_id FROM sys_role r JOIN sys_menu m ON (
  (r.role_key IN ('arc_user','arc_archivist','arc_auditor') AND m.perms IN ('weatherQuery'))
  OR (r.role_key IN ('arc_archivist','arc_system') AND m.perms IN
      ('weatherManage','weatherExport','weatherCollect'))
) WHERE NOT EXISTS (SELECT 1 FROM sys_role_menu rm WHERE rm.role_id=r.role_id AND rm.menu_id=m.menu_id);

-- M16 待办与消息：本人待办/消息给所有角色；公告管理与维护给档案管理员/系统管理员
INSERT INTO sys_role_menu(role_id,menu_id)
SELECT r.role_id,m.menu_id FROM sys_role r JOIN sys_menu m ON (
  (r.role_key IN ('arc_user','arc_archivist','arc_auditor','arc_system')
      AND m.perms IN ('messageQuery','todoQuery','todoFinish','noticeQuery'))
  OR (r.role_key IN ('arc_archivist','arc_system') AND m.perms IN ('noticeManage'))
) WHERE NOT EXISTS (SELECT 1 FROM sys_role_menu rm WHERE rm.role_id=r.role_id AND rm.menu_id=m.menu_id);

-- 旧库兼容：M13 迁移前只有 common 角色，全量补齐（M13 会删除该角色）
INSERT INTO sys_role_menu(role_id,menu_id)
SELECT r.role_id,m.menu_id FROM sys_role r JOIN sys_menu m ON m.perms IN (
  'borrowQuery','borrowApply','borrowView','borrowApprove','borrowLend','borrowReturn','borrowImport','borrowExport',
  'weatherQuery','weatherManage','weatherExport','weatherCollect',
  'messageQuery','todoQuery','todoFinish','noticeQuery','noticeManage')
WHERE r.role_key='common'
  AND NOT EXISTS (SELECT 1 FROM sys_role_menu rm WHERE rm.role_id=r.role_id AND rm.menu_id=m.menu_id);


-- 自检：各角色拿到的模块权限数（应为非 0）
-- SELECT r.role_key, COUNT(*) FROM sys_role r JOIN sys_role_menu rm ON rm.role_id=r.role_id
-- JOIN sys_menu m ON m.menu_id=rm.menu_id WHERE m.perms LIKE 'weather%' GROUP BY r.role_key;


-- 旧父级(menu-layout-m04) -> 新父级(SIDEBAR_GROUP_*) 映射并迁移
UPDATE sys_menu c JOIN sys_menu oldp ON c.parent_id=oldp.menu_id
JOIN sys_menu newp ON newp.remark=CONCAT('SIDEBAR_GROUP_', SUBSTRING_INDEX(SUBSTRING_INDEX('ARCHIVE,STORAGE,LIFECYCLE,CONFIG', ',', 1), ',', -1))
SET c.parent_id=newp.menu_id
WHERE oldp.remark='menu-layout-m04' AND oldp.menu_name='档案管理' AND newp.menu_name='档案管理';

UPDATE sys_menu c JOIN sys_menu oldp ON c.parent_id=oldp.menu_id JOIN sys_menu newp ON newp.remark='SIDEBAR_GROUP_STORAGE'
SET c.parent_id=newp.menu_id WHERE oldp.remark='menu-layout-m04' AND oldp.menu_name='归档与库房';

UPDATE sys_menu c JOIN sys_menu oldp ON c.parent_id=oldp.menu_id JOIN sys_menu newp ON newp.remark='SIDEBAR_GROUP_LIFECYCLE'
SET c.parent_id=newp.menu_id WHERE oldp.remark='menu-layout-m04' AND oldp.menu_name='借阅与处置';

UPDATE sys_menu c JOIN sys_menu oldp ON c.parent_id=oldp.menu_id JOIN sys_menu newp ON newp.remark='SIDEBAR_GROUP_CONFIG'
SET c.parent_id=newp.menu_id WHERE oldp.remark='menu-layout-m04' AND oldp.menu_name='档案配置';

-- 角色关联迁移到新父级
INSERT INTO sys_role_menu(role_id,menu_id)
SELECT DISTINCT rm.role_id, newp.menu_id
FROM sys_role_menu rm JOIN sys_menu oldp ON oldp.menu_id=rm.menu_id
JOIN sys_menu newp ON newp.remark=CONCAT('SIDEBAR_GROUP_', REPLACE(UPPER(
  CASE oldp.menu_name WHEN '档案管理' THEN 'ARCHIVE' WHEN '归档与库房' THEN 'STORAGE'
       WHEN '借阅与处置' THEN 'LIFECYCLE' WHEN '档案配置' THEN 'CONFIG' END),'',''))
WHERE oldp.remark='menu-layout-m04'
  AND NOT EXISTS (SELECT 1 FROM sys_role_menu x WHERE x.role_id=rm.role_id AND x.menu_id=newp.menu_id);

-- 删除旧父级
DELETE rm FROM sys_role_menu rm JOIN sys_menu m ON m.menu_id=rm.menu_id WHERE m.remark='menu-layout-m04';
DELETE FROM sys_menu WHERE remark='menu-layout-m04';
-- M04 菜单挂载（借阅/气象/公告/待办）
-- ============================================================
-- 成员4 菜单挂载（M07 借阅 / M08 气象 / M16 待办与公告）
-- 说明：侧边栏父级由 team 统一脚本（sql/setup_qrs.sql / upgrade_qrs.sql，
--       remark=SIDEBAR_GROUP_*）创建，本脚本**不创建父级**，只把自己模块的
--       菜单挂到对应分组下，避免重复父级。
-- 可重复执行；父级不存在时自动回退为顶层菜单，不会报错。
-- ============================================================


-- 分组定位：优先用团队统一脚本的 remark，其次用名称兜底
SET @sidebar_lifecycle := (SELECT MIN(menu_id) FROM sys_menu WHERE remark='SIDEBAR_GROUP_LIFECYCLE');
SET @sidebar_lifecycle := COALESCE(@sidebar_lifecycle,
    (SELECT MIN(menu_id) FROM sys_menu WHERE menu_name='借阅与处置' AND parent_id=0 AND menu_type='M'));
SET @sidebar_system := (SELECT MIN(menu_id) FROM sys_menu WHERE menu_name='系统管理' AND parent_id=0 AND menu_type='M');

-- M07 借阅：借阅与处置 → 借阅管理（第 1 位）
UPDATE sys_menu SET parent_id=COALESCE(@sidebar_lifecycle,0), order_num=1, target='menuItem'
WHERE url='/borrow/list' AND menu_type='C';

-- M08 气象：系统管理 → 气象管理（团队脚本已排第 6 位，保持一致）
UPDATE sys_menu SET parent_id=COALESCE(@sidebar_system,0), order_num=6, target='menuItem'
WHERE url='/weather/list' AND menu_type='C';

-- M16 公告管理：系统管理 → 第 7 位（气象管理之后）
UPDATE sys_menu SET parent_id=COALESCE(@sidebar_system,0), order_num=7, target='menuItem'
WHERE url='/notice/list' AND menu_type='C';

-- M16 待办与消息：跨模块入口，置于顶层第 1 位（档案工作台之后）
UPDATE sys_menu SET parent_id=0, order_num=1, target='menuItem'
WHERE url='/message/list' AND menu_type='C';

-- 父级可见性：有子菜单权限的角色自动获得父级
INSERT INTO sys_role_menu(role_id,menu_id)
SELECT DISTINCT rm.role_id, c.parent_id
FROM sys_role_menu rm
JOIN sys_menu c ON c.menu_id = rm.menu_id
WHERE c.parent_id <> 0
  AND NOT EXISTS (SELECT 1 FROM sys_role_menu x WHERE x.role_id=rm.role_id AND x.menu_id=c.parent_id);
-- M16 公告导出权限点（noticeExport）：公告列表导出/打印与查看分离
INSERT INTO sys_menu(menu_name,parent_id,order_num,url,target,menu_type,visible,is_refresh,perms,icon,create_by,create_time,remark)
SELECT '公告导出',(SELECT menu_id FROM sys_menu WHERE url='/notice/list' AND menu_type='C' LIMIT 1),2,'#','','F','0','1','noticeExport','#','admin',NOW(),'M16 notice export'
WHERE EXISTS(SELECT 1 FROM sys_menu WHERE url='/notice/list' AND menu_type='C')
  AND NOT EXISTS(SELECT 1 FROM sys_menu WHERE perms='noticeExport');

INSERT INTO sys_role_menu(role_id,menu_id)
SELECT r.role_id,m.menu_id FROM sys_role r JOIN sys_menu m ON m.perms='noticeExport'
WHERE r.role_key IN ('arc_archivist','arc_system','arc_auditor','common')
  AND NOT EXISTS(SELECT 1 FROM sys_role_menu x WHERE x.role_id=r.role_id AND x.menu_id=m.menu_id);
