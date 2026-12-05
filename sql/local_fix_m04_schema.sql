-- ============================================================
-- 本地库补齐脚本：M04 元数据相关 7 张表 + M04/M02 菜单权限
-- 用途：本地开发库早于 M04 合入，缺表导致归档页读取元数据绑定报错。
-- 来源：sql/setup_qrs.sql 中已定义的同名建表语句（原样提取，不含 DROP）。
-- 可重复执行：全部为 IF NOT EXISTS / 菜单按 perms 去重。
-- ============================================================

-- arc_meta_template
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

-- arc_meta_field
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

-- arc_tag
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

-- arc_archive_tag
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

-- arc_meta_config
CREATE TABLE IF NOT EXISTS arc_meta_config (
    category_id BIGINT PRIMARY KEY,
    enabled TINYINT NOT NULL DEFAULT 1,
    revision INT NOT NULL DEFAULT 0,
    update_by VARCHAR(64) NOT NULL,
    update_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    CONSTRAINT fk_arc_meta_config_category FOREIGN KEY(category_id) REFERENCES arc_category(category_id),
    CONSTRAINT ck_arc_meta_config_enabled CHECK(enabled IN (0,1))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- arc_meta_favorite
CREATE TABLE IF NOT EXISTS arc_meta_favorite (
    user_id BIGINT NOT NULL,
    category_id BIGINT NOT NULL,
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY(user_id,category_id),
    CONSTRAINT fk_arc_meta_favorite_category FOREIGN KEY(category_id) REFERENCES arc_category(category_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- arc_archive_meta_binding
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



-- ================= 菜单与权限点补齐 =================

-- M02 文件利用权限：预览/下载/打印原文（挂在档案登记菜单下）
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

-- M04 元数据模板菜单
START TRANSACTION;

INSERT INTO sys_menu(menu_name,parent_id,order_num,url,target,menu_type,visible,is_refresh,perms,icon,create_by,create_time,remark)
SELECT '元数据模板',0,10,'/archive/meta-template','menuItem','C','0','1','arc:meta:view','fa fa-list-alt','admin',NOW(),'M04 元数据模板'
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE url='/archive/meta-template');

INSERT INTO sys_menu(menu_name,parent_id,order_num,url,target,menu_type,visible,is_refresh,perms,icon,create_by,create_time,remark)
SELECT '维护元数据模板',menu_id,1,'#','','F','0','1','arc:meta:manage','#','admin',NOW(),'M04 模板维护权限'
FROM (SELECT menu_id FROM sys_menu WHERE url='/archive/meta-template' AND perms='arc:meta:view' LIMIT 1) parent
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE parent_id=parent.menu_id AND perms='arc:meta:manage');

-- 按权限矩阵授权：原文预览/下载/打印给普通用户与档案管理员；元数据模板给档案管理员与系统管理员
INSERT INTO sys_role_menu(role_id,menu_id)
SELECT r.role_id,m.menu_id FROM sys_role r JOIN sys_menu m ON (
  (r.role_key IN ('arc_user','arc_archivist') AND m.perms IN (
     'archiveFilePreview','archiveFileDownload','archiveFilePrint'))
  OR (r.role_key IN ('arc_archivist','arc_system') AND m.perms IN (
     'arc:meta:view','arc:meta:manage'))
) WHERE NOT EXISTS (SELECT 1 FROM sys_role_menu rm WHERE rm.role_id=r.role_id AND rm.menu_id=m.menu_id);

COMMIT;
