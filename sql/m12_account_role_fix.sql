-- ============================================================
-- M12-A 账号模块权限修复：适配当前 M13 arc_* 角色体系
-- 依赖：sql/setup_qrs.sql、sql/m13_permission.sql 已初始化现有角色与菜单。
-- 说明：
--   1) arc_user 与 arc_archivist 使用现有档案业务权限；arc_system 与 arc_auditor 使用现有管理权限。
--   2) 依据 sys_menu.perms 授权，不依赖可能因环境不同而变化的 menu_id。
--   3) 只补齐缺少的 sys_role_menu 关系；不撤权、不改数据范围、不修改用户角色绑定。
--   4) 角色授权范围与 sql/m13_permission.sql 保持一致。
--   5) 可重复执行；执行前仍建议备份数据库。
-- ============================================================
START TRANSACTION;

INSERT INTO sys_role_menu(role_id, menu_id)
SELECT r.role_id, m.menu_id
FROM sys_role r
JOIN (
    SELECT 'arc_user' AS role_key, 'archiveWorkbench' AS perms UNION ALL
    SELECT 'arc_user', 'archiveQuery' UNION ALL
    SELECT 'arc_user', 'archiveSearch' UNION ALL
    SELECT 'arc_user', 'archiveAdd' UNION ALL
    SELECT 'arc_user', 'archiveEdit' UNION ALL
    SELECT 'arc_user', 'archiveDelete' UNION ALL
    SELECT 'arc_user', 'archiveView' UNION ALL
    SELECT 'arc_user', 'archiveImport' UNION ALL
    SELECT 'arc_user', 'archiveExport' UNION ALL
    SELECT 'arc_user', 'archivePrint' UNION ALL
    SELECT 'arc_user', 'archiveSubmit' UNION ALL
    SELECT 'arc_user', 'archiveFileView' UNION ALL
    SELECT 'arc_user', 'archiveFileUpload' UNION ALL
    SELECT 'arc_user', 'archiveFileDelete' UNION ALL
    SELECT 'arc_user', 'archiveFilePreview' UNION ALL
    SELECT 'arc_user', 'archiveFileDownload' UNION ALL
    SELECT 'arc_user', 'archiveFilePrint' UNION ALL

    SELECT 'arc_archivist', 'archiveWorkbench' UNION ALL
    SELECT 'arc_archivist', 'archiveQuery' UNION ALL
    SELECT 'arc_archivist', 'archiveSearch' UNION ALL
    SELECT 'arc_archivist', 'archiveAdd' UNION ALL
    SELECT 'arc_archivist', 'archiveEdit' UNION ALL
    SELECT 'arc_archivist', 'archiveDelete' UNION ALL
    SELECT 'arc_archivist', 'archiveView' UNION ALL
    SELECT 'arc_archivist', 'archiveImport' UNION ALL
    SELECT 'arc_archivist', 'archiveExport' UNION ALL
    SELECT 'arc_archivist', 'archivePrint' UNION ALL
    SELECT 'arc_archivist', 'archiveSubmit' UNION ALL
    SELECT 'arc_archivist', 'archiveFileView' UNION ALL
    SELECT 'arc_archivist', 'archiveFileUpload' UNION ALL
    SELECT 'arc_archivist', 'archiveFileDelete' UNION ALL
    SELECT 'arc_archivist', 'archiveFilePreview' UNION ALL
    SELECT 'arc_archivist', 'archiveFileDownload' UNION ALL
    SELECT 'arc_archivist', 'archiveFilePrint' UNION ALL
    SELECT 'arc_archivist', 'archiveArchivingQuery' UNION ALL
    SELECT 'arc_archivist', 'archiveArchivingSubmit' UNION ALL
    SELECT 'arc_archivist', 'archiveArchivingReturn' UNION ALL
    SELECT 'arc_archivist', 'archiveBatchQuery' UNION ALL
    SELECT 'arc_archivist', 'archiveLocationQuery' UNION ALL
    SELECT 'arc_archivist', 'archiveLocationManage' UNION ALL
     SELECT 'arc_archivist', 'archiveOcrRead' UNION ALL
     SELECT 'arc_archivist', 'archiveOcrSubmit' UNION ALL
     SELECT 'arc_archivist', 'archiveOcrCorrect' UNION ALL
     SELECT 'arc_archivist', 'archiveOcrExport' UNION ALL
     SELECT 'arc_archivist', 'arc:category:view' UNION ALL
    SELECT 'arc_archivist', 'arc:category:manage' UNION ALL
    SELECT 'arc_archivist', 'arc:meta:view' UNION ALL
    SELECT 'arc_archivist', 'arc:meta:manage' UNION ALL

    SELECT 'arc_system', 'arc:permission:view' UNION ALL
    SELECT 'arc_system', 'arc:permission:manage' UNION ALL
    SELECT 'arc_system', 'arc:permission:import' UNION ALL
    SELECT 'arc_system', 'arc:permission:export' UNION ALL
    SELECT 'arc_system', 'arc:permission:print' UNION ALL
    SELECT 'arc_system', 'arc:permission:audit' UNION ALL
    SELECT 'arc_system', 'arc:account:view' UNION ALL
    SELECT 'arc_system', 'arc:account:manage' UNION ALL
    SELECT 'arc_system', 'arc:account:export' UNION ALL
    SELECT 'arc_system', 'system:dept:view' UNION ALL
    SELECT 'arc_system', 'system:dept:list' UNION ALL
    SELECT 'arc_system', 'system:dept:add' UNION ALL
    SELECT 'arc_system', 'system:dept:edit' UNION ALL
    SELECT 'arc_system', 'system:dept:remove' UNION ALL
    SELECT 'arc_system', 'system:role:view' UNION ALL
    SELECT 'arc_system', 'system:role:list' UNION ALL
    SELECT 'arc_system', 'system:role:add' UNION ALL
    SELECT 'arc_system', 'system:role:edit' UNION ALL
    SELECT 'arc_system', 'archiveLocationQuery' UNION ALL
    SELECT 'arc_system', 'archiveLocationManage' UNION ALL
    SELECT 'arc_system', 'arc:category:view' UNION ALL
    SELECT 'arc_system', 'arc:category:manage' UNION ALL
    SELECT 'arc_system', 'arc:meta:view' UNION ALL
    SELECT 'arc_system', 'arc:meta:manage' UNION ALL

    SELECT 'arc_auditor', 'arc:permission:view' UNION ALL
    SELECT 'arc_auditor', 'arc:permission:export' UNION ALL
    SELECT 'arc_auditor', 'arc:permission:print' UNION ALL
    SELECT 'arc_auditor', 'arc:permission:audit' UNION ALL
    SELECT 'arc_auditor', 'monitor:operlog:view' UNION ALL
    SELECT 'arc_auditor', 'monitor:operlog:list' UNION ALL
    SELECT 'arc_auditor', 'monitor:operlog:detail' UNION ALL
    SELECT 'arc_auditor', 'monitor:operlog:export' UNION ALL
    SELECT 'arc_auditor', 'monitor:logininfor:view' UNION ALL
    SELECT 'arc_auditor', 'monitor:logininfor:list' UNION ALL
    SELECT 'arc_auditor', 'monitor:logininfor:export'
) permission_map ON permission_map.role_key = r.role_key
JOIN sys_menu m ON m.perms = permission_map.perms
WHERE r.del_flag = '0'
  AND r.status = '0'
  AND NOT EXISTS (
      SELECT 1
      FROM sys_role_menu existing
      WHERE existing.role_id = r.role_id
        AND existing.menu_id = m.menu_id
  );

COMMIT;

-- 执行后核对：角色及菜单授权数量（只读）
SELECT r.role_key, r.role_name, r.data_scope, COUNT(DISTINCT rm.menu_id) AS menu_count
FROM sys_role r
LEFT JOIN sys_role_menu rm ON rm.role_id = r.role_id
WHERE r.role_key IN ('arc_user', 'arc_archivist', 'arc_system', 'arc_auditor')
  AND r.del_flag = '0'
GROUP BY r.role_id, r.role_key, r.role_name, r.data_scope
ORDER BY r.role_id;

-- 查看当前菜单表中尚未配置的授权码，便于发现脚本依赖的菜单尚未安装情况。
SELECT permission_map.role_key, permission_map.perms AS missing_menu_permission
FROM (
    SELECT 'arc_user' AS role_key, 'archiveWorkbench' AS perms UNION ALL
    SELECT 'arc_user', 'archiveQuery' UNION ALL
    SELECT 'arc_user', 'archiveSearch' UNION ALL
    SELECT 'arc_user', 'archiveAdd' UNION ALL
    SELECT 'arc_user', 'archiveEdit' UNION ALL
    SELECT 'arc_user', 'archiveDelete' UNION ALL
    SELECT 'arc_user', 'archiveView' UNION ALL
    SELECT 'arc_user', 'archiveImport' UNION ALL
    SELECT 'arc_user', 'archiveExport' UNION ALL
    SELECT 'arc_user', 'archivePrint' UNION ALL
    SELECT 'arc_user', 'archiveSubmit' UNION ALL
    SELECT 'arc_user', 'archiveFileView' UNION ALL
    SELECT 'arc_user', 'archiveFileUpload' UNION ALL
    SELECT 'arc_user', 'archiveFileDelete' UNION ALL
    SELECT 'arc_user', 'archiveFilePreview' UNION ALL
    SELECT 'arc_user', 'archiveFileDownload' UNION ALL
    SELECT 'arc_user', 'archiveFilePrint' UNION ALL
    SELECT 'arc_archivist', 'archiveArchivingQuery' UNION ALL
    SELECT 'arc_archivist', 'archiveArchivingSubmit' UNION ALL
    SELECT 'arc_archivist', 'archiveArchivingReturn' UNION ALL
    SELECT 'arc_archivist', 'archiveBatchQuery' UNION ALL
    SELECT 'arc_archivist', 'archiveLocationQuery' UNION ALL
    SELECT 'arc_archivist', 'archiveLocationManage' UNION ALL
     SELECT 'arc_archivist', 'archiveOcrRead' UNION ALL
     SELECT 'arc_archivist', 'archiveOcrSubmit' UNION ALL
     SELECT 'arc_archivist', 'archiveOcrCorrect' UNION ALL
     SELECT 'arc_archivist', 'archiveOcrExport' UNION ALL
     SELECT 'arc_archivist', 'arc:category:view' UNION ALL
    SELECT 'arc_archivist', 'arc:category:manage' UNION ALL
    SELECT 'arc_archivist', 'arc:meta:view' UNION ALL
    SELECT 'arc_archivist', 'arc:meta:manage' UNION ALL
    SELECT 'arc_system', 'arc:permission:view' UNION ALL
    SELECT 'arc_system', 'arc:permission:manage' UNION ALL
    SELECT 'arc_system', 'arc:account:view' UNION ALL
    SELECT 'arc_system', 'arc:account:manage' UNION ALL
    SELECT 'arc_system', 'arc:account:export' UNION ALL
    SELECT 'arc_auditor', 'arc:permission:view' UNION ALL
    SELECT 'arc_auditor', 'arc:permission:export' UNION ALL
    SELECT 'arc_auditor', 'arc:permission:audit'
) permission_map
LEFT JOIN sys_menu m ON m.perms = permission_map.perms
WHERE m.menu_id IS NULL
ORDER BY permission_map.role_key, permission_map.perms;
