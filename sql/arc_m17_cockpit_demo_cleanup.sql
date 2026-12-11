-- 清理驾驶舱本地演示数据
-- 执行：mysql -uroot -p -D qrs < sql/arc_m17_cockpit_demo_cleanup.sql
-- 只删除带演示标记的数据，不影响真实业务数据。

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
