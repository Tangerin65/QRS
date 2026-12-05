-- 为现有档案管理员角色补齐四项 OCR 功能权限。
-- 依赖：sys_role 中存在 arc_archivist，OCR 菜单项已由当前模块安装。
-- 可重复执行；只补缺失关系，不调整其他角色或档案范围授权。
START TRANSACTION;

INSERT INTO sys_role_menu(role_id, menu_id)
SELECT r.role_id, m.menu_id
FROM sys_role r
JOIN sys_menu m ON m.perms IN (
    'archiveOcrRead',
    'archiveOcrSubmit',
    'archiveOcrCorrect',
    'archiveOcrExport'
)
WHERE r.role_key = 'arc_archivist'
  AND r.del_flag = '0'
  AND r.status = '0'
  AND NOT EXISTS (
      SELECT 1
      FROM sys_role_menu existing
      WHERE existing.role_id = r.role_id
        AND existing.menu_id = m.menu_id
  );

COMMIT;

-- 核对角色已绑定的 OCR 菜单权限
SELECT r.role_key, m.perms
FROM sys_role r
JOIN sys_role_menu rm ON rm.role_id = r.role_id
JOIN sys_menu m ON m.menu_id = rm.menu_id
WHERE r.role_key = 'arc_archivist'
  AND m.perms IN ('archiveOcrRead','archiveOcrSubmit','archiveOcrCorrect','archiveOcrExport')
ORDER BY m.perms;
