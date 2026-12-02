-- 在 M01、M02 的表及 arc_m02_version_use.sql 之后执行，可重复运行。
CREATE TABLE IF NOT EXISTS arc_preview_rule (
    rule_id BIGINT PRIMARY KEY AUTO_INCREMENT,
    rule_name VARCHAR(80) NOT NULL,
    extension VARCHAR(16) NOT NULL,
    allow_preview TINYINT NOT NULL DEFAULT 1,
    allow_download TINYINT NOT NULL DEFAULT 0,
    allow_print TINYINT NOT NULL DEFAULT 0,
    watermark TINYINT NOT NULL DEFAULT 1,
    watermark_text VARCHAR(80) NOT NULL DEFAULT '档案阅览',
    status VARCHAR(16) NOT NULL DEFAULT 'active',
    sort_no INT NOT NULL DEFAULT 0,
    revision INT NOT NULL DEFAULT 1,
    create_by VARCHAR(64) NOT NULL,
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_by VARCHAR(64),
    update_time DATETIME,
    UNIQUE KEY uk_preview_rule_extension(extension)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS arc_preview_copy (
    copy_id BIGINT PRIMARY KEY AUTO_INCREMENT,
    file_id BIGINT NOT NULL,
    version_no INT NOT NULL,
    source_sha256 CHAR(64) NOT NULL,
    page_no INT NOT NULL,
    preview_key VARCHAR(255) NOT NULL,
    preview_sha256 CHAR(64) NOT NULL,
    renderer VARCHAR(160) NOT NULL,
    report VARCHAR(500) NOT NULL,
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE KEY uk_preview_source(file_id,version_no,source_sha256,page_no)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS arc_reading_use (
    use_id BIGINT PRIMARY KEY AUTO_INCREMENT,
    archive_id BIGINT NOT NULL,
    file_id BIGINT NOT NULL,
    version_no INT NOT NULL,
    actor_id BIGINT NOT NULL,
    actor_name VARCHAR(64) NOT NULL,
    action VARCHAR(16) NOT NULL,
    result VARCHAR(16) NOT NULL,
    reason VARCHAR(200) NOT NULL,
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    KEY idx_reading_actor_time(actor_id,create_time),
    KEY idx_reading_archive(archive_id,file_id,version_no)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

INSERT IGNORE INTO arc_preview_rule(rule_name,extension,allow_preview,allow_download,allow_print,watermark,watermark_text,status,sort_no,create_by)
VALUES ('PDF预览','pdf',1,1,1,1,'档案阅览','active',10,'admin'),
('PNG图片','png',1,1,1,1,'档案阅览','active',20,'admin'),
('JPG图片','jpg',1,1,1,1,'档案阅览','active',21,'admin'),
('JPEG图片','jpeg',1,1,1,1,'档案阅览','active',22,'admin'),
('BMP图片','bmp',1,1,1,1,'档案阅览','active',23,'admin'),
('GIF首帧','gif',1,1,1,1,'档案阅览','active',24,'admin'),
('TIFF首帧','tif',1,1,1,1,'档案阅览','active',25,'admin'),
('TIFF图片首帧','tiff',1,1,1,1,'档案阅览','active',26,'admin'),
('UTF-8文本','txt',1,1,1,1,'档案阅览','active',30,'admin'),
('Markdown文本','md',1,1,1,1,'档案阅览','active',31,'admin'),
('Word正文','doc',1,1,1,1,'档案阅览','active',40,'admin'),
('Word正文新版','docx',1,1,1,1,'档案阅览','active',41,'admin'),
('Excel单元格正文','xls',1,1,1,1,'档案阅览','active',42,'admin'),
('Excel单元格正文新版','xlsx',1,1,1,1,'档案阅览','active',43,'admin'),
('PowerPoint正文','ppt',1,1,1,1,'档案阅览','active',44,'admin'),
('PowerPoint正文新版','pptx',1,1,1,1,'档案阅览','active',45,'admin');

INSERT INTO sys_menu(menu_name,parent_id,order_num,url,target,menu_type,visible,is_refresh,perms,icon,create_by,create_time)
SELECT '档案阅览',p.parent_id,6,'/records/reading','menuItem','C','0','1','archiveFileView','fa fa-book','admin',NOW()
FROM (SELECT parent_id FROM sys_menu WHERE url='/records/register' ORDER BY menu_id LIMIT 1) p
WHERE NOT EXISTS(SELECT 1 FROM sys_menu WHERE url='/records/reading');
INSERT INTO sys_menu(menu_name,parent_id,order_num,url,target,menu_type,visible,is_refresh,perms,icon,create_by,create_time)
SELECT '预览规则',p.parent_id,7,'/records/preview-rules','menuItem','C','0','1','archivePreviewRule','fa fa-sliders','admin',NOW()
FROM (SELECT parent_id FROM sys_menu WHERE url='/records/register' ORDER BY menu_id LIMIT 1) p
WHERE NOT EXISTS(SELECT 1 FROM sys_menu WHERE url='/records/preview-rules');
UPDATE sys_menu SET target='menuItem'
WHERE url IN ('/records/reading','/records/preview-rules') AND (target IS NULL OR target='');
INSERT INTO sys_menu(menu_name,parent_id,order_num,url,target,menu_type,visible,is_refresh,perms,icon,create_by,create_time)
SELECT a.name,p.menu_id,a.num,'#','','F','0','1',a.perms,'#','admin',NOW()
FROM (SELECT '复制档案' name,1 num,'archiveReadingCopy' perms UNION ALL SELECT '移动草稿档案',2,'archiveReadingMove') a
JOIN (SELECT menu_id FROM sys_menu WHERE url='/records/reading' ORDER BY menu_id LIMIT 1) p
WHERE NOT EXISTS(SELECT 1 FROM sys_menu WHERE perms=a.perms);
