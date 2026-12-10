-- ============================================================
-- 成员4 菜单挂载（M07 借阅 / M08 气象 / M16 待办与公告）
-- 说明：侧边栏父级由 team 统一脚本（sql/setup_qrs.sql / upgrade_qrs.sql，
--       remark=SIDEBAR_GROUP_*）创建，本脚本**不创建父级**，只把自己模块的
--       菜单挂到对应分组下，避免重复父级。
-- 可重复执行；父级不存在时自动回退为顶层菜单，不会报错。
-- ============================================================

START TRANSACTION;

-- 分组定位：优先用团队统一脚本的 remark，其次用名称兜底
SET @sidebar_lifecycle := (SELECT MIN(menu_id) FROM sys_menu WHERE remark='SIDEBAR_GROUP_LIFECYCLE');
SET @sidebar_lifecycle := COALESCE(@sidebar_lifecycle,
    (SELECT MIN(menu_id) FROM sys_menu WHERE menu_name='借阅与处置' AND parent_id=0 AND menu_type='M'));
SET @sidebar_system := (SELECT MIN(menu_id) FROM sys_menu WHERE menu_name='系统管理' AND parent_id=0 AND menu_type='M');

-- M07 借阅：借阅与处置 → 借阅管理（第 1 位）
UPDATE sys_menu SET parent_id=COALESCE(@sidebar_lifecycle,0), order_num=1, target='menuItem'
WHERE url='/borrow/list' AND menu_type='C';

-- M08 气象：系统管理 → 气象管理（团队脚本已排第 6 位，保持一致）
UPDATE sys_menu SET parent_id=COALESCE(@sidebar_system,0), order_num=6, target='menuItem'
WHERE url='/weather/list' AND menu_type='C';

-- M16 公告管理：系统管理 → 第 7 位（气象管理之后）
UPDATE sys_menu SET parent_id=COALESCE(@sidebar_system,0), order_num=7, target='menuItem'
WHERE url='/notice/list' AND menu_type='C';

-- M16 待办与消息：跨模块入口，置于顶层第 1 位（档案工作台之后）
UPDATE sys_menu SET parent_id=0, order_num=1, target='menuItem'
WHERE url='/message/list' AND menu_type='C';

-- 父级可见性：有子菜单权限的角色自动获得父级
INSERT INTO sys_role_menu(role_id,menu_id)
SELECT DISTINCT rm.role_id, c.parent_id
FROM sys_role_menu rm
JOIN sys_menu c ON c.menu_id = rm.menu_id
WHERE c.parent_id <> 0
  AND NOT EXISTS (SELECT 1 FROM sys_role_menu x WHERE x.role_id=rm.role_id AND x.menu_id=c.parent_id);

COMMIT;
