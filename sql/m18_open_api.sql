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
