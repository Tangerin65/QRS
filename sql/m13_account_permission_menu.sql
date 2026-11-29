-- 已有库升级：在 M12 账号菜单和 M13 权限菜单安装后执行，可重复执行。
-- 保留页面菜单ID、按钮权限及角色关联；只增加无权限标识的父目录。
START TRANSACTION;
INSERT INTO sys_menu(menu_name,parent_id,order_num,url,target,menu_type,visible,is_refresh,perms,icon,create_by,create_time,remark)
SELECT '档案账号管理',0,10,'#','','M','0','1','','fa fa-users','admin',NOW(),'M13_ACCOUNT_PERMISSION_ROOT'
WHERE NOT EXISTS(SELECT 1 FROM sys_menu WHERE remark='M13_ACCOUNT_PERMISSION_ROOT');
SET @account_permission_root = (SELECT MIN(menu_id) FROM sys_menu WHERE remark='M13_ACCOUNT_PERMISSION_ROOT');
UPDATE sys_menu SET parent_id=@account_permission_root,menu_name='账号管理',order_num=1
WHERE url='/archive/account' AND menu_type='C';
UPDATE sys_menu SET parent_id=@account_permission_root,menu_name='权限管理',order_num=2
WHERE url='/archive/permission' AND menu_type='C';
-- 为已有子菜单的角色补父目录，不增加任何账号或授权操作权限。
INSERT INTO sys_role_menu(role_id,menu_id)
SELECT DISTINCT rm.role_id,@account_permission_root
FROM sys_role_menu rm JOIN sys_menu m ON m.menu_id=rm.menu_id
WHERE m.parent_id=@account_permission_root AND m.menu_type='C'
AND NOT EXISTS(SELECT 1 FROM sys_role_menu old WHERE old.role_id=rm.role_id AND old.menu_id=@account_permission_root);
COMMIT;
-- 执行后重新登录以刷新菜单和 Shiro 授权缓存。
