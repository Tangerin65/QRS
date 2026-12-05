-- 用户组管理增量；先执行 m13_permission.sql，再执行本文件。
-- 已有组默认作为团队组保留；部门仅用于一次性导入，不自动同步。
SET @group_ddl = (SELECT IF(COUNT(*)=0,
    'ALTER TABLE arc_user_group ADD COLUMN group_type VARCHAR(8) NOT NULL DEFAULT ''TEAM'', ADD COLUMN dept_id BIGINT NULL, ADD COLUMN include_children TINYINT NOT NULL DEFAULT 0',
    'DO 0') FROM information_schema.columns
    WHERE table_schema=DATABASE() AND table_name='arc_user_group' AND column_name='group_type');
PREPARE group_stmt FROM @group_ddl;
EXECUTE group_stmt;
DEALLOCATE PREPARE group_stmt;
