-- ============================================================
-- 本地库补齐脚本：跨模块角色授权 + M19 OCR 功能权限
-- 用途：本地开发库早于 M06/M07/M08/M19 合入，增量脚本虽已建表建菜单，
--       但 M13 的授权块未覆盖这些模块，导致菜单存在而角色全无权限；
--       M19 的 archiveOcr* 权限点在仓库中只有授权引用、没有菜单定义。
-- 口径：按《权限矩阵》授权；OCR 权限为按钮级功能权限，挂在档案检索菜单下（不新增可见入口）。
-- 可重复执行：按 perms 去重。
-- ============================================================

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
