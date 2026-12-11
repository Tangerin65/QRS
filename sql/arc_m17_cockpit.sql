-- 档案数据驾驶舱菜单与权限
-- 本地执行：mysql -uroot -p -D qrs < sql/arc_m17_cockpit.sql
-- 说明：统计报表是顶层目录，数据驾驶舱是其子菜单；工作台“统计报表”卡片也指向同一路由。

INSERT INTO sys_menu
    (menu_id, menu_name, parent_id, order_num, url, target, menu_type, visible, is_refresh, perms, icon, create_by, create_time, remark)
SELECT 2120, '统计报表', 0, 6, '#', '', 'M', '0', '1', '', 'fa fa-bar-chart', 'system', NOW(), '档案数据统计与驾驶舱'
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE menu_id = 2120);

INSERT INTO sys_menu
    (menu_id, menu_name, parent_id, order_num, url, target, menu_type, visible, is_refresh, perms, icon, create_by, create_time, remark)
SELECT 2121, '数据驾驶舱', 2120, 1, '/records/cockpit', '', 'C', '0', '1', 'cockpit:view', 'fa fa-dashboard', 'system', NOW(), '档案数据驾驶舱'
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE menu_id = 2121);

-- 所有启用角色都可查看；具体档案数据仍由档案权限范围控制
INSERT INTO sys_role_menu (role_id, menu_id)
SELECT r.role_id, m.menu_id
FROM sys_role r
CROSS JOIN sys_menu m
WHERE r.del_flag = '0'
  AND m.menu_id IN (2120, 2121)
  AND NOT EXISTS (
      SELECT 1 FROM sys_role_menu rm WHERE rm.role_id = r.role_id AND rm.menu_id = m.menu_id
  );
