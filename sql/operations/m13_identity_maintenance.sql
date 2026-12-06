-- M13 受控身份初始化、交接与恢复；MySQL 8。
-- 此文件仅提供人工维护模板，不由应用执行，也不并入 setup_qrs.sql。
-- 先由责任人审批，暂停业务写入，备份 sys_user/sys_user_role/授权历史；
-- 使用独立维护数据库账号执行，应用账号不应拥有历史表 UPDATE/DELETE 权限。
-- 每次仅处理一个已存在账号。先执行下面的 SELECT，核对 ID、登录名和角色。
SET @m13_user_id = NULL; -- 必填，禁止默认指向 admin
SET @m13_role_key = NULL; -- 必填：arc_system 或 arc_auditor
SET @m13_operator = NULL; -- 必填：执行人/审批单号
SET @m13_reason = NULL; -- 必填：初始化、交接或恢复原因

SELECT user_id,login_name,status,del_flag FROM sys_user WHERE user_id=@m13_user_id;
SELECT role_id,role_name,role_key,status FROM sys_role WHERE role_key=@m13_role_key AND del_flag='0';

START TRANSACTION;
-- 行锁确保快照与本次变更一致；缺失参数、角色不唯一或账号不可用时不修改。
SELECT user_id FROM sys_user WHERE user_id=@m13_user_id FOR UPDATE;
SET @m13_role_id = (SELECT IF(COUNT(*)=1,MIN(role_id),NULL) FROM sys_role
    WHERE role_key=@m13_role_key AND status='0' AND del_flag='0');
SET @m13_ready = (@m13_user_id IS NOT NULL AND @m13_role_id IS NOT NULL
    AND @m13_user_id<>1 AND @m13_role_key IN ('arc_system','arc_auditor')
    AND CHAR_LENGTH(TRIM(COALESCE(@m13_operator,''))) BETWEEN 1 AND 64
    AND CHAR_LENGTH(TRIM(COALESCE(@m13_reason,''))) BETWEEN 1 AND 500
    AND EXISTS(SELECT 1 FROM sys_user WHERE user_id=@m13_user_id AND del_flag='0'));
SET @m13_before = (SELECT JSON_OBJECT('userId',user_id,'status',status,'secret',arc_secret_level,
    'roles',(SELECT JSON_ARRAYAGG(role_id) FROM sys_user_role WHERE user_id=@m13_user_id))
    FROM sys_user WHERE user_id=@m13_user_id);
-- 核心账号保持岗位分离，不携带自定义/业务角色及档案密级。
DELETE FROM sys_user_role WHERE user_id=@m13_user_id AND @m13_ready;
INSERT INTO sys_user_role(user_id,role_id) SELECT @m13_user_id,@m13_role_id WHERE @m13_ready;
UPDATE sys_user SET status='0',arc_secret_level='',update_by=@m13_operator,update_time=NOW()
    WHERE user_id=@m13_user_id AND @m13_ready;
INSERT INTO arc_permission_grant_history(grant_id,event_type,before_json,after_json,actor_id,actor_name,reason)
SELECT NULL,'IDENTITY_MAINTENANCE',@m13_before,
    JSON_OBJECT('userId',@m13_user_id,'roleId',@m13_role_id,'status','0','secret',''),
    0,@m13_operator,@m13_reason WHERE @m13_ready;
SELECT @m13_ready AS ready_to_commit;
-- 核对 ready_to_commit=1、角色及历史后，人工选择 COMMIT；否则 ROLLBACK。
-- COMMIT;
-- ROLLBACK;
-- 完成后按部署手册使该账号 PC 会话和小程序令牌失效，再重新登录。
-- 密码恢复：离线使用现有 Md5Utils.hash(login_name + 新密码 + 新随机salt) 算法；
-- 不在 SQL 文件中保存明文或固定口令。修改 password/salt/pwd_update_date 时同事务
-- 追加 PASSWORD_RECOVERY 历史（只记账号、审批号和原因，不记口令、salt或摘要）。
-- 交接：先初始化接任者并验证可以登录，再在独立事务中停用离任者、撤销令牌，
-- 记录前后状态和审批号；确认仍有可用系统管理员及独立审计员，禁止停用最后一人。
