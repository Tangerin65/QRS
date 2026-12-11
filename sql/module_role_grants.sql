-- ============================================================
-- 模块级角色授权补齐（M07 借阅 / M08 气象 / M16 待办公告消息）
-- 背景：这些模块的菜单 SQL 只给 role_id=1（超级管理员）授了权，
--       非管理员角色（含 M13 新增的 arc_* 角色）登录后看不到入口或 403。
-- 口径：按《权限矩阵》——普通用户只申请/查询；档案管理员办理、采集与维护；
--       系统管理员与审计员可查；旧库 common 角色全量补齐以兼容本地环境。
-- 可重复执行：按 (role_id, menu_id) 去重。
-- ============================================================

START TRANSACTION;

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

COMMIT;

-- 自检：各角色拿到的模块权限数（应为非 0）
-- SELECT r.role_key, COUNT(*) FROM sys_role r JOIN sys_role_menu rm ON rm.role_id=r.role_id
-- JOIN sys_menu m ON m.menu_id=rm.menu_id WHERE m.perms LIKE 'weather%' GROUP BY r.role_key;
