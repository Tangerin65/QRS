-- M13：只保留 arc_user（普通用户），移除旧 common（普通角色）。可重复执行。
-- 不复制 common 的菜单或部门数据范围，避免扩大普通用户权限。
START TRANSACTION;
SET @ordinary_role = (SELECT MIN(role_id) FROM sys_role
    WHERE role_key='arc_user' AND status='0' AND del_flag='0');
INSERT INTO sys_user_role(user_id,role_id)
SELECT DISTINCT ur.user_id,@ordinary_role FROM sys_user_role ur
JOIN sys_role r ON r.role_id=ur.role_id
WHERE r.role_key='common' AND @ordinary_role IS NOT NULL
AND NOT EXISTS(SELECT 1 FROM sys_user_role existing
    WHERE existing.user_id=ur.user_id AND existing.role_id=@ordinary_role);
-- 保留旧角色授权的完整范围元组，并记录迁移前后快照。
INSERT INTO arc_permission_grant_history
    (grant_id,event_type,before_json,after_json,actor_id,actor_name,reason)
SELECT g.grant_id,'ROLE_MERGE',
    JSON_OBJECT('subjectType','ROLE','subjectId',g.subject_id),
    JSON_OBJECT('subjectType','ROLE','subjectId',@ordinary_role),
    0,'m13_role_migration','普通角色合并到普通用户，原授权范围和状态保持不变'
FROM arc_permission_grant g JOIN sys_role r ON r.role_id=g.subject_id
WHERE g.subject_type='ROLE' AND r.role_key='common' AND @ordinary_role IS NOT NULL;
UPDATE arc_permission_grant g JOIN sys_role r ON r.role_id=g.subject_id
SET g.subject_id=@ordinary_role,g.update_by='m13_role_migration'
WHERE g.subject_type='ROLE' AND r.role_key='common' AND @ordinary_role IS NOT NULL;
DELETE ur FROM sys_user_role ur JOIN sys_role r ON r.role_id=ur.role_id
WHERE r.role_key='common' AND @ordinary_role IS NOT NULL;
DELETE rm FROM sys_role_menu rm JOIN sys_role r ON r.role_id=rm.role_id
WHERE r.role_key='common' AND @ordinary_role IS NOT NULL;
DELETE rd FROM sys_role_dept rd JOIN sys_role r ON r.role_id=rd.role_id
WHERE r.role_key='common' AND @ordinary_role IS NOT NULL;
DELETE FROM sys_role WHERE role_key='common' AND @ordinary_role IS NOT NULL;
COMMIT;
-- 执行后重新登录刷新角色及菜单缓存。
