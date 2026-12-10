-- ============================================================
-- M16 待办、公告与消息 建表与菜单脚本
-- 对应详细设计 5.3.16：biz_todo（表 3-9 扩展）、公告、个人消息
-- 可重复执行；不重建 sys_* 表；公告复用若依页面能力但业务范围独立建表
-- ============================================================

CREATE TABLE IF NOT EXISTS biz_todo (
    todo_id       BIGINT       NOT NULL AUTO_INCREMENT COMMENT '待办主键',
    owner_id      BIGINT       NOT NULL COMMENT '待办所属用户',
    business_key  VARCHAR(128) NOT NULL COMMENT '业务幂等键，如 borrow:approve:12',
    todo_type     VARCHAR(32)  NOT NULL COMMENT 'APPROVAL/OVERDUE/OCR/INSPECT',
    title         VARCHAR(128) NOT NULL COMMENT '标题',
    content       VARCHAR(500) NOT NULL DEFAULT '' COMMENT '说明',
    business_type VARCHAR(32)  DEFAULT NULL COMMENT 'BORROW/ARCHIVE/DESTROY/OCR',
    business_id   VARCHAR(64)  DEFAULT NULL COMMENT '业务主键',
    link_url      VARCHAR(255) DEFAULT NULL COMMENT '跳转地址',
    due_at        DATETIME     DEFAULT NULL COMMENT '期限',
    todo_status   VARCHAR(16)  NOT NULL DEFAULT 'PENDING' COMMENT 'PENDING/DONE/CANCELLED',
    create_by     VARCHAR(64)  NOT NULL DEFAULT '' COMMENT '创建人',
    create_time   DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    finish_by     VARCHAR(64)  DEFAULT NULL COMMENT '办结人',
    finish_time   DATETIME     DEFAULT NULL COMMENT '办结时间',
    PRIMARY KEY (todo_id),
    UNIQUE KEY uk_todo_owner_business (owner_id, business_key),
    KEY idx_todo_owner_status (owner_id, todo_status, create_time),
    KEY idx_todo_type_status (todo_type, todo_status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='M16 个人待办';

CREATE TABLE IF NOT EXISTS biz_notice (
    notice_id       BIGINT        NOT NULL AUTO_INCREMENT COMMENT '公告主键',
    notice_title    VARCHAR(128)  NOT NULL COMMENT '标题',
    notice_content  VARCHAR(2000) NOT NULL DEFAULT '' COMMENT '正文',
    notice_type     VARCHAR(16)   NOT NULL DEFAULT 'NOTICE' COMMENT 'NOTICE 通知 / ANNOUNCE 公告',
    audience_type   VARCHAR(16)   NOT NULL DEFAULT 'ALL' COMMENT 'ALL/DEPT/ROLE',
    audience_value  VARCHAR(255)  NOT NULL DEFAULT '' COMMENT '部门或角色ID，逗号分隔',
    notice_status   VARCHAR(16)   NOT NULL DEFAULT 'DRAFT' COMMENT 'DRAFT/PUBLISHED/WITHDRAWN',
    publish_time    DATETIME      DEFAULT NULL COMMENT '发布时间',
    create_by       VARCHAR(64)   NOT NULL DEFAULT '' COMMENT '创建人',
    create_time     DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    update_time     DATETIME      DEFAULT NULL COMMENT '更新时间',
    PRIMARY KEY (notice_id),
    KEY idx_notice_status (notice_status, publish_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='M16 公告';

CREATE TABLE IF NOT EXISTS biz_message (
    message_id    BIGINT       NOT NULL AUTO_INCREMENT COMMENT '消息主键',
    owner_id      BIGINT       NOT NULL COMMENT '接收人',
    business_key  VARCHAR(128) NOT NULL COMMENT '幂等键，如 borrow:result:12',
    message_type  VARCHAR(32)  NOT NULL COMMENT 'BORROW/OCR/SYSTEM',
    title         VARCHAR(128) NOT NULL COMMENT '标题',
    content       VARCHAR(500) NOT NULL DEFAULT '' COMMENT '正文',
    business_type VARCHAR(32)  DEFAULT NULL COMMENT '业务类型',
    business_id   VARCHAR(64)  DEFAULT NULL COMMENT '业务主键',
    link_url      VARCHAR(255) DEFAULT NULL COMMENT '跳转地址',
    read_flag     TINYINT      NOT NULL DEFAULT 0 COMMENT '是否已读',
    read_time     DATETIME     DEFAULT NULL COMMENT '阅读时间',
    create_by     VARCHAR(64)  NOT NULL DEFAULT '' COMMENT '发送人',
    create_time   DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    PRIMARY KEY (message_id),
    UNIQUE KEY uk_msg_owner_business (owner_id, business_key),
    KEY idx_msg_owner_read (owner_id, read_flag, create_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='M16 个人消息';

START TRANSACTION;

-- 菜单：待办与消息（C）、公告管理（C）
INSERT INTO sys_menu (menu_name,parent_id,order_num,url,target,menu_type,visible,is_refresh,perms,icon,create_by,create_time,remark)
SELECT '待办与消息',0,10,'/message/list','menuItem','C','0','1','messageQuery','fa fa-bell','admin',NOW(),'m16-message-001'
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE url='/message/list');

INSERT INTO sys_menu (menu_name,parent_id,order_num,url,target,menu_type,visible,is_refresh,perms,icon,create_by,create_time,remark)
SELECT '公告管理',0,11,'/notice/list','menuItem','C','0','1','noticeQuery','fa fa-bullhorn','admin',NOW(),'m16-notice-001'
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE url='/notice/list');

-- 权限点
INSERT INTO sys_menu (menu_name,parent_id,order_num,url,target,menu_type,visible,is_refresh,perms,icon,create_by,create_time,remark)
SELECT '待办查询',(SELECT menu_id FROM sys_menu WHERE url='/message/list' LIMIT 1),1,'#','','F','0','1','todoQuery','#','admin',NOW(),''
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE perms='todoQuery' AND menu_type='F');

INSERT INTO sys_menu (menu_name,parent_id,order_num,url,target,menu_type,visible,is_refresh,perms,icon,create_by,create_time,remark)
SELECT '待办办结',(SELECT menu_id FROM sys_menu WHERE url='/message/list' LIMIT 1),2,'#','','F','0','1','todoFinish','#','admin',NOW(),''
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE perms='todoFinish' AND menu_type='F');

INSERT INTO sys_menu (menu_name,parent_id,order_num,url,target,menu_type,visible,is_refresh,perms,icon,create_by,create_time,remark)
SELECT '公告维护',(SELECT menu_id FROM sys_menu WHERE url='/notice/list' LIMIT 1),1,'#','','F','0','1','noticeManage','#','admin',NOW(),''
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE perms='noticeManage' AND menu_type='F');

INSERT INTO sys_role_menu (role_id, menu_id)
SELECT 1, m.menu_id FROM sys_menu m
WHERE (m.url IN ('/message/list','/notice/list') OR m.perms IN ('todoQuery','todoFinish','noticeQuery','noticeManage'))
  AND NOT EXISTS (SELECT 1 FROM sys_role_menu rm WHERE rm.role_id=1 AND rm.menu_id=m.menu_id);

COMMIT;

-- 菜单挂载：复用团队统一分组变量（不创建父级）；待办与消息置顶，公告管理挂系统管理
SET @sidebar_system := (SELECT MIN(menu_id) FROM sys_menu WHERE menu_name='系统管理' AND parent_id=0 AND menu_type='M');
UPDATE sys_menu SET parent_id=0, order_num=1, target='menuItem' WHERE url='/message/list' AND menu_type='C';
UPDATE sys_menu SET parent_id=COALESCE(@sidebar_system,0), order_num=7, target='menuItem' WHERE url='/notice/list' AND menu_type='C';
