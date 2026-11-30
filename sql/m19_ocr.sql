-- ============================================================
-- M19 附件PDF手写OCR 增量脚本
-- 依赖：sql/setup_qrs.sql（arc_file / arc_archive 已存在）
-- 特点：建表语句可重复执行；字段追加只执行一次（MySQL 不支持 ADD COLUMN IF NOT EXISTS），
--       若报“列已存在”说明已执行过，可跳过对应语句。执行前请先备份 qrs 库。
-- 内容：
--   1) arc_file 增加识别标记与整份状态
--   2) 新建 arc_ocr_page 页级结果表
--   3) arc_archive 增加检索用汇总文本
-- ============================================================
START TRANSACTION;

-- 1) 附件：是否手写扫描件、整份识别状态、总页数、失败原因、完成时间
ALTER TABLE arc_file
    ADD COLUMN ocr_required TINYINT     NOT NULL DEFAULT 0     COMMENT '是否手写扫描件（需OCR）',
    ADD COLUMN ocr_status   VARCHAR(12) NOT NULL DEFAULT 'NONE' COMMENT 'NONE未识别/RUNNING识别中/DONE完成/FAILED失败',
    ADD COLUMN ocr_pages    INT         NOT NULL DEFAULT 0     COMMENT 'PDF总页数',
    ADD COLUMN ocr_error    VARCHAR(200) NULL                  COMMENT '整份识别失败原因',
    ADD COLUMN ocr_time     DATETIME    NULL                   COMMENT '识别完成时间';

-- 2) 页级识别结果：一页一行，TEXT=文本层抽取，OCR=识别结果
CREATE TABLE IF NOT EXISTS arc_ocr_page (
    file_id     BIGINT       NOT NULL COMMENT '附件ID',
    page_no     INT          NOT NULL COMMENT '页码，从1开始',
    source      VARCHAR(8)   NOT NULL COMMENT 'TEXT文本层 / OCR识别',
    text        MEDIUMTEXT   NOT NULL COMMENT '该页文本',
    char_count  INT          NOT NULL DEFAULT 0 COMMENT '字符数',
    duration_ms INT          NOT NULL DEFAULT 0 COMMENT '该页耗时（毫秒）',
    error       VARCHAR(200) NULL             COMMENT '该页失败原因',
    create_time DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (file_id, page_no),
    KEY idx_ocr_page_file (file_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='附件OCR页级结果';

-- 3) 档案：附件识别文本汇总，供 M05 检索全文命中
ALTER TABLE arc_archive
    ADD COLUMN ocr_text LONGTEXT NULL COMMENT '附件OCR汇总文本（M05检索用）';

COMMIT;

-- 自检：应有 5 个新字段、1 张新表
SELECT 'arc_file_new_columns' AS item, COUNT(*) AS cnt
FROM information_schema.columns
WHERE table_schema = DATABASE() AND table_name = 'arc_file'
  AND column_name IN ('ocr_required', 'ocr_status', 'ocr_pages', 'ocr_error', 'ocr_time');

SELECT 'arc_ocr_page_exists' AS item, COUNT(*) AS cnt
FROM information_schema.tables
WHERE table_schema = DATABASE() AND table_name = 'arc_ocr_page';

SELECT 'arc_archive_ocr_text' AS item, COUNT(*) AS cnt
FROM information_schema.columns
WHERE table_schema = DATABASE() AND table_name = 'arc_archive' AND column_name = 'ocr_text';
