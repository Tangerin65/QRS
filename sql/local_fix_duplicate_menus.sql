START TRANSACTION;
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
COMMIT;
