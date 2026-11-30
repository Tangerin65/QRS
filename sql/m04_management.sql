-- M04 模板管理、唯一规则与档案标签。已有库可重复执行。
SET @m04_has_unique = (SELECT COUNT(*) FROM information_schema.columns
    WHERE table_schema=DATABASE() AND table_name='arc_meta_field' AND column_name='unique_value');
SET @m04_ddl = IF(@m04_has_unique=0,
    'ALTER TABLE arc_meta_field ADD COLUMN unique_value TINYINT NOT NULL DEFAULT 0 AFTER required', 'SELECT 1');
PREPARE m04_stmt FROM @m04_ddl;
EXECUTE m04_stmt;
DEALLOCATE PREPARE m04_stmt;

CREATE TABLE IF NOT EXISTS arc_meta_config (
    category_id BIGINT PRIMARY KEY,
    enabled TINYINT NOT NULL DEFAULT 1,
    revision INT NOT NULL DEFAULT 0,
    update_by VARCHAR(64) NOT NULL,
    update_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    CONSTRAINT fk_arc_meta_config_category FOREIGN KEY(category_id) REFERENCES arc_category(category_id),
    CONSTRAINT ck_arc_meta_config_enabled CHECK(enabled IN (0,1))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS arc_meta_favorite (
    user_id BIGINT NOT NULL,
    category_id BIGINT NOT NULL,
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY(user_id,category_id),
    CONSTRAINT fk_arc_meta_favorite_category FOREIGN KEY(category_id) REFERENCES arc_category(category_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS arc_tag (
    tag_id BIGINT PRIMARY KEY AUTO_INCREMENT,
    tag_name VARCHAR(64) NOT NULL,
    color VARCHAR(16) NOT NULL DEFAULT 'green',
    enabled TINYINT NOT NULL DEFAULT 1,
    revision INT NOT NULL DEFAULT 0,
    create_by VARCHAR(64) NOT NULL,
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_by VARCHAR(64) NOT NULL,
    update_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    UNIQUE KEY uk_arc_tag_name(tag_name),
    CONSTRAINT ck_arc_tag_enabled CHECK(enabled IN (0,1))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS arc_archive_tag (
    archive_id BIGINT NOT NULL,
    tag_id BIGINT NOT NULL,
    create_by VARCHAR(64) NOT NULL,
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY(archive_id,tag_id),
    KEY idx_arc_archive_tag_tag(tag_id,archive_id),
    CONSTRAINT fk_arc_archive_tag_archive FOREIGN KEY(archive_id) REFERENCES arc_archive(archive_id),
    CONSTRAINT fk_arc_archive_tag_tag FOREIGN KEY(tag_id) REFERENCES arc_tag(tag_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
