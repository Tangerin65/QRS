-- ============================================================
-- M11 销毁与延期：本地验收演示数据（仅本地开发库使用，勿在演示/生产库执行）
-- 目的：造出「可销毁 / 可延期 / 应被拒绝」三类档案，便于逐项走通验收清单。
-- 幂等：先按档号前缀 DEMO-M11-% 清理上一轮演示数据，再重建；不影响真实档案。
-- 使用：
--   1) 执行本脚本
--   2) 用 archivist / archivist123 登录
--   3) 访问 /records/destroy 与 /records/appraisal 按验收清单核对
-- 清理：执行文件末尾的「清理」段即可。
-- ============================================================

SET NAMES utf8mb4;

-- ---------- 清理上一轮演示数据 ----------
DELETE e FROM arc_retention_extend e JOIN arc_archive a ON a.archive_id=e.archive_id
WHERE a.archive_code LIKE 'DEMO-M11-%';
DELETE d FROM arc_destroy d
WHERE EXISTS (SELECT 1 FROM arc_destroy_item i JOIN arc_archive a ON a.archive_id=i.archive_id
              WHERE i.destroy_id=d.destroy_id AND a.archive_code LIKE 'DEMO-M11-%');
DELETE i FROM arc_destroy_item i JOIN arc_archive a ON a.archive_id=i.archive_id
WHERE a.archive_code LIKE 'DEMO-M11-%';
DELETE o FROM arc_appraisal_opinion o JOIN arc_archive a ON a.archive_id=o.archive_id
WHERE a.archive_code LIKE 'DEMO-M11-%';
DELETE FROM arc_audit_event WHERE archive_code LIKE 'DEMO-M11-%';
DELETE FROM arc_archive WHERE archive_code LIKE 'DEMO-M11-%';

-- ---------- 演示档案 ----------
-- D1：已到期 + 有「建议申请销毁」意见 → 应出现在销毁候选，可走完整流程
-- D2：已到期 + 有意见 → 用于驳回/撤回演示
-- D3：已到期 + 有意见 → 用于「不执行、看执行前复核」
-- N1：已到期但【无鉴定意见】→ 不应出现在销毁候选
-- N2：未到期（2030）→ 不应出现在销毁候选
-- E1：有限期限已归档 → 应出现在延期候选
INSERT INTO arc_archive(archive_code,title,forming_date,category_id,category_code,secret_level,
    retention_code,retention_name,summary,metadata_json,archive_status,archive_date,
    retention_end_date,dept_id,create_by,creator_user_id,del_flag)
VALUES
('DEMO-M11-D1','演示：到期可销毁档案一','2015-01-01',4,'ZH-XZ',0,'Y10','10年',
 '验收演示数据','{}','ARCHIVED','2015-01-05','2025-01-05',100,'archivist',103,'0'),
('DEMO-M11-D2','演示：到期可销毁档案二','2015-01-01',4,'ZH-XZ',0,'Y10','10年',
 '验收演示数据','{}','ARCHIVED','2015-01-05','2025-01-05',100,'archivist',103,'0'),
('DEMO-M11-D3','演示：到期可销毁档案三','2015-01-01',4,'ZH-XZ',0,'Y10','10年',
 '验收演示数据','{}','ARCHIVED','2015-01-05','2025-01-05',100,'archivist',103,'0'),
('DEMO-M11-N1','演示：到期但无鉴定意见','2015-01-01',4,'ZH-XZ',0,'Y10','10年',
 '验收演示数据','{}','ARCHIVED','2015-01-05','2025-01-05',100,'archivist',103,'0'),
('DEMO-M11-N2','演示：未到期档案','2020-01-01',4,'ZH-XZ',0,'Y10','10年',
 '验收演示数据','{}','ARCHIVED','2020-01-05','2030-01-05',100,'archivist',103,'0'),
('DEMO-M11-E1','演示：可延期档案','2020-01-01',4,'ZH-XZ',0,'Y10','10年',
 '验收演示数据','{}','ARCHIVED','2020-01-05','2029-12-31',100,'archivist',103,'0');

-- ---------- 演示鉴定意见 ----------
-- 只有 D1/D2/D3 登记「建议申请销毁」；N1 故意不登记，用于验证「缺意见拒绝」
INSERT INTO arc_appraisal_opinion(archive_id,archive_code,title,retention_name,due_date,
    opinion_type,basis,registrar_id,registrar_name)
SELECT a.archive_id,a.archive_code,a.title,a.retention_name,a.retention_end_date,
       'SUGGEST_DESTROY','演示数据：到期且无继续保存价值',103,'archivist'
FROM arc_archive a
WHERE a.archive_code IN ('DEMO-M11-D1','DEMO-M11-D2','DEMO-M11-D3');

SELECT archive_code,archive_status,retention_end_date,
       (SELECT COUNT(*) FROM arc_appraisal_opinion o WHERE o.archive_id=a.archive_id) opinion_count
FROM arc_archive a WHERE a.archive_code LIKE 'DEMO-M11-%' ORDER BY archive_code;

-- ============================================================
-- 验收完成后清理（取消下面注释执行）：
-- DELETE e FROM arc_retention_extend e JOIN arc_archive a ON a.archive_id=e.archive_id WHERE a.archive_code LIKE 'DEMO-M11-%';
-- DELETE d FROM arc_destroy d WHERE EXISTS (SELECT 1 FROM arc_destroy_item i JOIN arc_archive a ON a.archive_id=i.archive_id WHERE i.destroy_id=d.destroy_id AND a.archive_code LIKE 'DEMO-M11-%');
-- DELETE i FROM arc_destroy_item i JOIN arc_archive a ON a.archive_id=i.archive_id WHERE a.archive_code LIKE 'DEMO-M11-%';
-- DELETE o FROM arc_appraisal_opinion o JOIN arc_archive a ON a.archive_id=o.archive_id WHERE a.archive_code LIKE 'DEMO-M11-%';
-- DELETE FROM arc_audit_event WHERE archive_code LIKE 'DEMO-M11-%';
-- DELETE FROM arc_archive WHERE archive_code LIKE 'DEMO-M11-%';
-- ============================================================
