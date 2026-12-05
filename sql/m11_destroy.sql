-- ============================================================
-- M11 保管期限延期与销毁处理：增量脚本（已合并进 setup_qrs.sql）
-- 依赖：sql/setup_qrs.sql（arc_archive / arc_appraisal_opinion / sys_menu / sys_role 已存在）
-- 口径：销毁只做「销毁登记/模拟执行」，以 archive_status='DESTROYED' 保留目录；
--       不物理清除附件、历史版本与备份副本。
-- 特点：可重复执行；建表使用 IF NOT EXISTS，菜单与角色绑定按 perms 去重。
-- 执行前请先备份 qrs 库。
-- ============================================================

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
