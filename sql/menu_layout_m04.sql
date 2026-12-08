-- ============================================================
-- 左侧边栏布局调整（成员4 负责部分：借阅 / 气象 / 待办 / 公告）
-- 目标结构：
--   档案工作台
--   档案管理   档案登记 / 档案检索 / 档案阅览
--   归档与库房 档案归档 / 归档批次 / 库位管理
--   借阅与处置 借阅管理 / 档案鉴定 / 档案销毁
--   档案配置   档案分类管理 / 元数据模板 / 预览规则
--   系统管理   账号管理 / 权限管理 / 日志管理 / 系统维护 / 第三方档案接口 / 气象管理
-- 本脚本只创建缺失的父级并移动成员4 的菜单，不重命名他人的菜单；
-- 可重复执行。
-- ============================================================

START TRANSACTION;

-- 1 父级菜单（缺失才建）
INSERT INTO sys_menu(menu_name,parent_id,order_num,url,target,menu_type,visible,is_refresh,perms,icon,create_by,create_time,remark)
SELECT '档案管理',0,1,'#','','M','0','1','','fa fa-folder-open','admin',NOW(),'menu-layout-m04'
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE menu_name='档案管理' AND menu_type='M' AND parent_id=0);

INSERT INTO sys_menu(menu_name,parent_id,order_num,url,target,menu_type,visible,is_refresh,perms,icon,create_by,create_time,remark)
SELECT '归档与库房',0,2,'#','','M','0','1','','fa fa-archive','admin',NOW(),'menu-layout-m04'
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE menu_name='归档与库房' AND menu_type='M' AND parent_id=0);

INSERT INTO sys_menu(menu_name,parent_id,order_num,url,target,menu_type,visible,is_refresh,perms,icon,create_by,create_time,remark)
SELECT '借阅与处置',0,3,'#','','M','0','1','','fa fa-exchange','admin',NOW(),'menu-layout-m04'
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE menu_name='借阅与处置' AND menu_type='M' AND parent_id=0);

INSERT INTO sys_menu(menu_name,parent_id,order_num,url,target,menu_type,visible,is_refresh,perms,icon,create_by,create_time,remark)
SELECT '档案配置',0,4,'#','','M','0','1','','fa fa-cog','admin',NOW(),'menu-layout-m04'
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE menu_name='档案配置' AND menu_type='M' AND parent_id=0);

UPDATE sys_menu SET order_num=5 WHERE menu_name='系统管理' AND menu_type='M' AND parent_id=0;

-- 2 成员4 菜单挂到对应父级
SET @p_borrow := (SELECT menu_id FROM sys_menu WHERE menu_name='借阅与处置' AND menu_type='M' LIMIT 1);
SET @p_sys    := (SELECT menu_id FROM sys_menu WHERE menu_name='系统管理' AND menu_type='M' LIMIT 1);

UPDATE sys_menu SET parent_id=@p_borrow, order_num=1,  target='menuItem' WHERE url='/borrow/list';
UPDATE sys_menu SET parent_id=@p_sys,    order_num=10, target='menuItem' WHERE url='/weather/list';
UPDATE sys_menu SET parent_id=@p_sys,    order_num=11, target='menuItem' WHERE url='/notice/list';
-- 待办与消息为跨模块入口，保留顶层（档案工作台之后）
UPDATE sys_menu SET parent_id=0, order_num=2, target='menuItem' WHERE url='/message/list';

-- 3 父级菜单授权：有某子菜单权限的角色，同时获得其父级可见性
INSERT INTO sys_role_menu(role_id,menu_id)
SELECT DISTINCT rm.role_id, c.parent_id
FROM sys_role_menu rm JOIN sys_menu c ON c.menu_id=rm.menu_id
WHERE c.parent_id<>0
  AND NOT EXISTS (SELECT 1 FROM sys_role_menu x WHERE x.role_id=rm.role_id AND x.menu_id=c.parent_id);

COMMIT;
