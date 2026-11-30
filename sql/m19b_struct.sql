-- ============================================================
-- M19B 结构化抽取（探伤标记 + 涂装日期）建库脚本
-- 说明：
--   1) 本脚本幂等，可重复执行；不使用任何 DROP TABLE / TRUNCATE；
--   2) 依赖 M19 已建的 arc_ocr_page 表（sql/m19_ocr.sql）；
--   3) 执行方式：mysql -uroot -p qrs < sql/m19b_struct.sql
-- ============================================================
USE qrs;

-- ---------- 1. 扩展 arc_ocr_page：记录该页属于哪种单据模板 ----------
SET @sql = (SELECT IF((SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'arc_ocr_page' AND COLUMN_NAME = 'template_code') = 0,
    'ALTER TABLE arc_ocr_page ADD COLUMN template_code VARCHAR(20) NULL COMMENT ''单据模板编号，如 ZG-601''',
    'SELECT 1'));
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @sql = (SELECT IF((SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'arc_ocr_page' AND COLUMN_NAME = 'page_kind') = 0,
    'ALTER TABLE arc_ocr_page ADD COLUMN page_kind VARCHAR(16) NULL COMMENT ''页类型：PROBE 探伤/COATING 涂装/OTHER 其他''',
    'SELECT 1'));
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @sql = (SELECT IF((SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'arc_ocr_page' AND COLUMN_NAME = 'figure_count') = 0,
    'ALTER TABLE arc_ocr_page ADD COLUMN figure_count TINYINT NOT NULL DEFAULT 0 COMMENT ''该页裂纹位置图数量''',
    'SELECT 1'));
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

-- ---------- 2. 探伤页字段（键值对） ----------
CREATE TABLE IF NOT EXISTS arc_ocr_field (
    id          BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    file_id     BIGINT       NOT NULL COMMENT '附件ID',
    page_no     INT          NOT NULL COMMENT '页码（从1开始）',
    field_key   VARCHAR(48)  NOT NULL COMMENT '字段标识，如 car_no',
    field_label VARCHAR(64)  NULL COMMENT '字段中文名，如 车号',
    raw_text    VARCHAR(255) NULL COMMENT '识别原文',
    norm_value  VARCHAR(128) NULL COMMENT '归一化值（日期转 yyyy-MM-dd）',
    confidence  DECIMAL(4,3) NULL COMMENT '置信度 0-1',
    source      VARCHAR(8)   NOT NULL DEFAULT 'AUTO' COMMENT 'AUTO 自动 / MANUAL 人工',
    create_time DATETIME     NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    PRIMARY KEY (id),
    KEY idx_field_file_page (file_id, page_no, field_key)
) ENGINE = INNODB DEFAULT CHARSET = utf8mb4 COMMENT = 'M19B 探伤页字段抽取结果';

-- ---------- 3. 探伤标记（裂纹位置图上的 ○ / → / —） ----------
CREATE TABLE IF NOT EXISTS arc_ocr_mark (
    id            BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    file_id       BIGINT       NOT NULL COMMENT '附件ID',
    page_no       INT          NOT NULL COMMENT '页码（从1开始）',
    template_code VARCHAR(20)  NULL COMMENT '单据模板编号',
    figure_no     TINYINT      NOT NULL DEFAULT 1 COMMENT '位置图序号：1 上/正面，2 下/背面',
    cell          VARCHAR(8)   NULL COMMENT '网格格号，如 B4',
    x_norm        DECIMAL(6,4) NULL COMMENT '左上角 X，相对该图宽度的比例 0-1',
    y_norm        DECIMAL(6,4) NULL COMMENT '左上角 Y，相对该图高度的比例 0-1',
    w_norm        DECIMAL(6,4) NULL COMMENT '宽度比例',
    h_norm        DECIMAL(6,4) NULL COMMENT '高度比例',
    symbol        VARCHAR(8)   NULL COMMENT 'CIRCLE 圆 / ARROW 箭头 / DASH 短横',
    meaning       VARCHAR(64)  NULL COMMENT '本页备注解析出的部位语义，如 反面缺陷',
    source        VARCHAR(8)   NOT NULL DEFAULT 'AUTO' COMMENT 'AUTO 候选 / MANUAL 人工确认',
    status        VARCHAR(12)  NOT NULL DEFAULT 'PENDING' COMMENT 'PENDING 待确认 / CONFIRMED 已确认 / IGNORED 已忽略',
    confidence    DECIMAL(4,3) NULL COMMENT '置信度',
    reviewer_id   BIGINT       NULL COMMENT '确认人ID',
    reviewer_name VARCHAR(64)  NULL COMMENT '确认人',
    review_time   DATETIME     NULL COMMENT '确认时间',
    create_time   DATETIME     NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    PRIMARY KEY (id),
    KEY idx_mark_file_page (file_id, page_no, figure_no)
) ENGINE = INNODB DEFAULT CHARSET = utf8mb4 COMMENT = 'M19B 探伤标记坐标与类型';

-- ---------- 4. 涂装工序日期/起止时间 ----------
CREATE TABLE IF NOT EXISTS arc_ocr_date (
    id           BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    file_id      BIGINT       NOT NULL COMMENT '附件ID',
    page_no      INT          NOT NULL COMMENT '页码（从1开始）',
    record_code  VARCHAR(64)  NULL COMMENT '记录编号，如 CDKTA4-ZLQR-KF-002',
    table_name   VARCHAR(128) NULL COMMENT '表名',
    row_no       INT          NULL COMMENT '表内行序号',
    item_name    VARCHAR(255) NULL COMMENT '检查项目名称',
    field_name   VARCHAR(32)  NULL COMMENT '字段：涂刮起止/打磨起止/自检日期/互检日期/专检日期/检查结果',
    raw_text     VARCHAR(255) NULL COMMENT '手写原文',
    start_time   VARCHAR(20)  NULL COMMENT '归一化开始时间 yyyy-MM-dd HH:mm',
    end_time     VARCHAR(20)  NULL COMMENT '归一化结束时间 yyyy-MM-dd HH:mm',
    parse_status VARCHAR(12)  NULL COMMENT 'OK / PARTIAL / FAILED',
    confidence   DECIMAL(4,3) NULL COMMENT '置信度 0-1',
    crop_path    VARCHAR(255) NULL COMMENT '原图小截图相对路径',
    source       VARCHAR(8)   NOT NULL DEFAULT 'AUTO' COMMENT 'AUTO 自动 / MANUAL 人工',
    create_time  DATETIME     NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    PRIMARY KEY (id),
    KEY idx_date_file_page (file_id, page_no),
    KEY idx_date_record (record_code)
) ENGINE = INNODB DEFAULT CHARSET = utf8mb4 COMMENT = 'M19B 涂装工序日期起止抽取结果';

-- ---------- 5. 自检 ----------
SELECT 'arc_ocr_page 扩展列' AS item, COUNT(*) AS cnt
FROM information_schema.COLUMNS
WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'arc_ocr_page'
  AND COLUMN_NAME IN ('template_code', 'page_kind', 'figure_count');

SELECT 'M19B 新表' AS item, COUNT(*) AS cnt
FROM information_schema.TABLES
WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME IN ('arc_ocr_field', 'arc_ocr_mark', 'arc_ocr_date');
