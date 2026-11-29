-- M13四岗位演示账号初始化，MySQL 8
-- 已有库先执行m13_permission.sql，并确保M12用户字段已就绪
-- 空库使用setup_qrs.sql，其中已合并本脚本，无需重复执行
-- 密码为用户名+123：user123、archivist123、system123、auditor123
-- 只创建不存在的登录账号，不重置已有账号密码或角色，不生成档案范围授权
-- 角色键保留arc_前缀，登录账号不带前缀

START TRANSACTION;
CREATE TEMPORARY TABLE account_seed (
    login_name VARCHAR(30),
    user_name VARCHAR(30),
    user_no VARCHAR(64),
    role_key VARCHAR(100),
    salt VARCHAR(6),
    clearance VARCHAR(20),
    archivist CHAR(1)
) DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci;

INSERT INTO account_seed VALUES
('user','普通用户','USER','arc_user','u8K2p4','0','0'),
('archivist','档案管理员','ARCHIVIST','arc_archivist','a7H3q5','0','1'),
('system','系统管理员','SYSTEM','arc_system','s6J4r8','','0'),
('auditor','安全审计员','AUDITOR','arc_auditor','d5L9t2','','0');

-- 缺少有效岗位或部门时不创建，已有同名账号保持原样
DELETE s FROM account_seed s
WHERE EXISTS (SELECT 1 FROM sys_user u
              WHERE u.login_name COLLATE utf8mb4_general_ci=s.login_name)
   OR NOT EXISTS (SELECT 1 FROM sys_role r
                  WHERE r.role_key COLLATE utf8mb4_general_ci=s.role_key AND r.status='0' AND r.del_flag='0')
   OR NOT EXISTS (SELECT 1 FROM sys_dept WHERE dept_id=100 AND status='0' AND del_flag='0');

INSERT INTO sys_user (user_no,dept_id,login_name,user_name,user_type,password,salt,
    status,del_flag,pwd_update_date,create_by,create_time,remark,arc_archivist,arc_secret_level)
SELECT user_no,100,login_name,user_name,'00',MD5(CONCAT(login_name,login_name,'123',salt)),salt,
    '0','0',NOW(),'account_init',NOW(),'M13四岗位演示账号',archivist,clearance
FROM account_seed;

INSERT INTO sys_user_role (user_id,role_id)
SELECT u.user_id,r.role_id FROM account_seed s
JOIN sys_user u ON u.login_name COLLATE utf8mb4_general_ci=s.login_name
JOIN sys_role r ON r.role_key COLLATE utf8mb4_general_ci=s.role_key
WHERE r.status='0' AND r.del_flag='0';

INSERT INTO arc_permission_grant_history
    (grant_id,event_type,before_json,after_json,actor_id,actor_name,reason)
SELECT NULL,'IDENTITY_MAINTENANCE',NULL,
    JSON_OBJECT('userId',u.user_id,'loginName',u.login_name,'roleKey',s.role_key,
                'deptId',100,'secret',s.clearance),
    0,'account_init','初始化四岗位演示账号'
FROM account_seed s JOIN sys_user u ON u.login_name COLLATE utf8mb4_general_ci=s.login_name;

DROP TEMPORARY TABLE account_seed;
COMMIT;

SELECT u.user_id,u.login_name,u.user_name,r.role_key
FROM sys_user u JOIN sys_user_role ur ON ur.user_id=u.user_id
JOIN sys_role r ON r.role_id=ur.role_id
WHERE u.login_name IN ('user','archivist','system','auditor')
ORDER BY u.user_id;
