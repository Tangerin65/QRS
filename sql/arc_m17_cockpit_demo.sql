-- 驾驶舱本地演示数据（可重复执行）
-- 仅用于本地演示，不建议在生产库执行。
-- 执行：mysql -uroot -p -D qrs < sql/arc_m17_cockpit_demo.sql

-- 先清掉上一轮演示数据，避免重复
DELETE FROM arc_reading_use WHERE reason = '驾驶舱演示数据';
DELETE FROM arc_borrow WHERE borrow_no LIKE 'DEMO-B-%';
DELETE FROM arc_appraisal_opinion WHERE basis = '演示：已完成鉴定';
DELETE FROM sys_oper_log WHERE title LIKE '[DEMO]%';
DELETE FROM arc_runtime_log WHERE title LIKE '[DEMO]%';
DELETE FROM arc_archive_meta_binding WHERE create_by = 'demo';
DELETE FROM arc_archive WHERE create_by = 'demo' AND archive_code LIKE 'DEMO-%';
DELETE FROM arc_meta_field WHERE field_id IN (9001, 9002, 9003);
DELETE FROM arc_meta_template WHERE template_id = 9001;
DELETE FROM arc_category WHERE category_id BETWEEN 9001 AND 9005;

-- 演示分类：让分类条形图能显示 Top 5 的层次
INSERT INTO arc_category
    (category_id, category_code, category_name, kind, parent_id, category_path, status, sort_no, remark, revision, create_by, create_time, update_time)
VALUES
    (9001, 'DEMO-KY', '科研档案（演示）', 'category', 3, '/3/9001', 0, 10, '驾驶舱演示分类', 0, 'demo', NOW(), NOW()),
    (9002, 'DEMO-JX', '教学档案（演示）', 'category', 3, '/3/9002', 0, 11, '驾驶舱演示分类', 0, 'demo', NOW(), NOW()),
    (9003, 'DEMO-XZ', '行政档案（演示）', 'category', 3, '/3/9003', 0, 12, '驾驶舱演示分类', 0, 'demo', NOW(), NOW()),
    (9004, 'DEMO-RS', '人事档案（演示）', 'category', 3, '/3/9004', 0, 13, '驾驶舱演示分类', 0, 'demo', NOW(), NOW()),
    (9005, 'DEMO-CW', '财务档案（演示）', 'category', 3, '/3/9005', 0, 14, '驾驶舱演示分类', 0, 'demo', NOW(), NOW());

-- 演示档案：18 份，其中 13 份已归档、5 份草稿
INSERT INTO arc_archive
    (archive_id, archive_code, title, forming_date, category_id, category_code, secret_level,
     retention_code, retention_name, summary, metadata_json, archive_status, archive_date,
     retention_end_date, location_id, storage_media, electronic_location, archived_by,
     archive_batch_id, version, dept_id, create_by, create_time, update_by, update_time,
     del_flag, creator_user_id)
WITH RECURSIVE seq AS (
    SELECT 1 AS n
    UNION ALL
    SELECT n + 1 FROM seq WHERE n < 18
)
SELECT
    90000 + n,
    CONCAT('DEMO-2026-', LPAD(n, 4, '0')),
    CASE n % 6
        WHEN 0 THEN '科研项目结题材料'
        WHEN 1 THEN '重点实验室建设方案'
        WHEN 2 THEN '年度教学计划与总结'
        WHEN 3 THEN '行政会议纪要汇编'
        WHEN 4 THEN '人才引进与岗位材料'
        ELSE '年度财务预算报表'
    END,
    DATE_SUB(CURDATE(), INTERVAL n * 17 DAY),
    CASE n % 6
        WHEN 0 THEN 4
        WHEN 1 THEN 9001
        WHEN 2 THEN 9002
        WHEN 3 THEN 9003
        WHEN 4 THEN 9004
        ELSE 9005
    END,
    CASE n % 6
        WHEN 0 THEN '0002'
        WHEN 1 THEN 'DEMO-KY'
        WHEN 2 THEN 'DEMO-JX'
        WHEN 3 THEN 'DEMO-XZ'
        WHEN 4 THEN 'DEMO-RS'
        ELSE 'DEMO-CW'
    END,
    n % 2,
    IF(n % 3 = 0, '30Y', 'PERMANENT'),
    IF(n % 3 = 0, '30年', '永久'),
    CONCAT('驾驶舱演示档案，第 ', n, ' 份。'),
    CASE
        WHEN n % 6 = 0 AND n % 4 = 0 THEN JSON_OBJECT('project', CONCAT('演示项目', n), 'owner', '演示负责人')
        WHEN n % 6 = 0 THEN JSON_OBJECT('project', CONCAT('演示项目', n), 'owner', '演示负责人', 'year', 2020 + n)
        ELSE JSON_OBJECT('demo', true, 'batch', n)
    END,
    IF(n <= 13, 'ARCHIVED', 'DRAFT'),
    IF(n <= 13, DATE_SUB(CURDATE(), INTERVAL n DAY), NULL),
    CASE
        WHEN n > 13 THEN NULL
        WHEN n <= 3 THEN DATE_SUB(CURDATE(), INTERVAL (n + 2) DAY)
        ELSE DATE_ADD(CURDATE(), INTERVAL (30 + n) DAY)
    END,
    NULL,
    '电子',
    CONCAT('/demo/archive/', n),
    'demo',
    NULL,
    1,
    100,
    'demo',
    DATE_SUB(NOW(), INTERVAL n DAY),
    'demo',
    DATE_SUB(NOW(), INTERVAL n DAY),
    '0',
    106
FROM seq;

-- 元数据模板：用于演示完整率与缺项
INSERT INTO arc_meta_template
    (template_id, category_id, version_no, template_name, create_by, create_time)
VALUES
    (9001, 4, 1, '演示档案元数据模板', 'demo', NOW());

INSERT INTO arc_meta_field
    (field_id, template_id, field_key, field_name, field_type, required, unique_value, sort_no)
VALUES
    (9001, 9001, 'project', '项目名称', 'text', 1, 0, 1),
    (9002, 9001, 'owner', '负责人', 'text', 1, 0, 2),
    (9003, 9001, 'year', '立项年度', 'number', 1, 0, 3);

INSERT INTO arc_archive_meta_binding
    (archive_id, category_id, template_id, metadata_before, create_by, create_time)
SELECT a.archive_id, a.category_id, 9001, NULL, 'demo', NOW()
FROM arc_archive a
WHERE a.create_by = 'demo' AND a.category_id = 4;

-- 给部分到期档案补鉴定记录，保留至少一份到期未鉴定用于红色预警
INSERT INTO arc_appraisal_opinion
    (archive_id, archive_code, title, retention_name, due_date, opinion_type, basis,
     registrar_id, registrar_name, registered_at)
SELECT a.archive_id, a.archive_code, a.title, a.retention_name,
       DATE_SUB(CURDATE(), INTERVAL 12 DAY), 'RETAIN', '演示：已完成鉴定',
       106, 'demo', DATE_SUB(NOW(), INTERVAL 5 DAY)
FROM arc_archive a
WHERE a.archive_code IN ('DEMO-2026-0002', 'DEMO-2026-0003');

-- 近 7 天阅览记录：28 条，覆盖预览、下载、打印和失败结果
INSERT INTO arc_reading_use
    (archive_id, file_id, version_no, actor_id, actor_name, action, result, reason, create_time)
WITH RECURSIVE seq AS (
    SELECT 1 AS n
    UNION ALL
    SELECT n + 1 FROM seq WHERE n < 28
)
SELECT
    a.archive_id,
    1 + (n % 13),
    1,
    106 + (n % 4),
    ELT(1 + (n % 4), 'demo', 'archivist', 'system', 'auditor'),
    ELT(1 + (n % 3), 'preview', 'download', 'print'),
    IF(n % 7 = 0, 'failure', 'success'),
    '驾驶舱演示数据',
    DATE_SUB(NOW(), INTERVAL (n % 7) DAY) + INTERVAL (n * 37 % 600) MINUTE
FROM seq
JOIN arc_archive a
  ON a.archive_code = CONCAT('DEMO-2026-', LPAD(1 + (n % 10), 4, '0'));

-- 近 7 天操作失败日志
INSERT INTO sys_oper_log
    (title, business_type, method, request_method, operator_type, oper_name, dept_name,
     oper_url, oper_ip, oper_location, oper_param, json_result, status, error_msg, oper_time, cost_time)
WITH RECURSIVE seq AS (
    SELECT 1 AS n
    UNION ALL
    SELECT n + 1 FROM seq WHERE n < 28
)
SELECT
    CASE n % 3
        WHEN 0 THEN '[DEMO] 权限校验失败'
        WHEN 1 THEN '[DEMO] 档案导出失败'
        ELSE '[DEMO] 登录失败'
    END,
    2,
    'demo',
    'POST',
    1,
    'demo',
    '演示部门',
    '/demo/cockpit',
    '127.0.0.1',
    '内网',
    '{}',
    '',
    1,
    '演示失败记录',
    DATE_SUB(NOW(), INTERVAL (n % 7) DAY) + INTERVAL (n * 11 % 600) MINUTE,
    15
FROM seq;

-- 运行异常日志
INSERT INTO arc_runtime_log
    (title, detail, result, actor_name, ip_address, event_time)
WITH RECURSIVE seq AS (
    SELECT 1 AS n
    UNION ALL
    SELECT n + 1 FROM seq WHERE n < 14
)
SELECT
    '[DEMO] 运行异常',
    CONCAT('演示运行异常记录 ', n),
    '失败',
    'demo',
    '127.0.0.1',
    DATE_SUB(NOW(), INTERVAL (n % 7) DAY) + INTERVAL (n * 19 % 600) MINUTE
FROM seq;

-- 借阅状态演示数据：覆盖待审批、已批准、已驳回、已撤回、已借出、已归还
INSERT INTO arc_borrow
    (borrow_no, archive_id, applicant_id, applicant_name, applicant_dept_id, reason,
     start_date, end_date, actual_return_date, borrow_status, approval_level,
     current_approver_id, lend_by, lend_at, return_by, return_at, renew_count,
     version, create_by, create_time, update_by, update_time, remark)
SELECT 'DEMO-B-001', archive_id, 106, 'demo', 100, '演示借阅',
       DATE_ADD(CURDATE(), INTERVAL 1 DAY), DATE_ADD(CURDATE(), INTERVAL 8 DAY), NULL,
       'PENDING', 1, 108, NULL, NULL, NULL, NULL, 0, 0, 'demo', NOW(), 'demo', NOW(), 'DEMO'
FROM arc_archive WHERE archive_code = 'DEMO-2026-0001'
UNION ALL
SELECT 'DEMO-B-002', archive_id, 106, 'demo', 100, '演示借阅',
       CURDATE(), DATE_ADD(CURDATE(), INTERVAL 5 DAY), NULL,
       'APPROVED', 1, NULL, NULL, NULL, NULL, NULL, 0, 0, 'demo', NOW(), 'demo', NOW(), 'DEMO'
FROM arc_archive WHERE archive_code = 'DEMO-2026-0002'
UNION ALL
SELECT 'DEMO-B-003', archive_id, 106, 'demo', 100, '演示借阅',
       CURDATE(), DATE_ADD(CURDATE(), INTERVAL 3 DAY), NULL,
       'REJECTED', 1, NULL, NULL, NULL, NULL, NULL, 0, 0, 'demo', NOW(), 'demo', NOW(), 'DEMO'
FROM arc_archive WHERE archive_code = 'DEMO-2026-0003'
UNION ALL
SELECT 'DEMO-B-004', archive_id, 106, 'demo', 100, '演示借阅',
       CURDATE(), DATE_ADD(CURDATE(), INTERVAL 3 DAY), NULL,
       'WITHDRAWN', 1, NULL, NULL, NULL, NULL, NULL, 0, 0, 'demo', NOW(), 'demo', NOW(), 'DEMO'
FROM arc_archive WHERE archive_code = 'DEMO-2026-0004'
UNION ALL
SELECT 'DEMO-B-005', archive_id, 106, 'demo', 100, '演示借阅',
       DATE_SUB(CURDATE(), INTERVAL 5 DAY), DATE_SUB(CURDATE(), INTERVAL 1 DAY), NULL,
       'LENT', 1, NULL, 108, DATE_SUB(NOW(), INTERVAL 5 DAY), NULL, NULL, 0, 0, 'demo', NOW(), 'demo', NOW(), 'DEMO'
FROM arc_archive WHERE archive_code = 'DEMO-2026-0005'
UNION ALL
SELECT 'DEMO-B-006', archive_id, 106, 'demo', 100, '演示借阅',
       DATE_SUB(CURDATE(), INTERVAL 10 DAY), DATE_SUB(CURDATE(), INTERVAL 3 DAY), DATE_SUB(CURDATE(), INTERVAL 4 DAY),
       'RETURNED', 1, NULL, 108, DATE_SUB(NOW(), INTERVAL 10 DAY), 108, DATE_SUB(NOW(), INTERVAL 4 DAY), 0, 0, 'demo', NOW(), 'demo', NOW(), 'DEMO'
FROM arc_archive WHERE archive_code = 'DEMO-2026-0006';
