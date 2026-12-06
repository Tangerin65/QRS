-- M14 日志管理，已有数据库执行本脚本，完整初始化已同步到 setup_qrs.sql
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
INSERT IGNORE INTO arc_log_policy VALUES(1,180,1);
UPDATE arc_log_policy SET auto_clean=1 WHERE policy_id=1;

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
UPDATE sys_job SET cron_expression='0 0 3 * * ?',remark='按日志保存策略自动清理' WHERE invoke_target='archiveLogTask.clean';
