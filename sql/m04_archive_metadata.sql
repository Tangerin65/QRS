-- 已有档案在首次保存时关联模板，保留关联前的扩展信息。
CREATE TABLE IF NOT EXISTS arc_archive_meta_binding (
    binding_id BIGINT PRIMARY KEY AUTO_INCREMENT,
    archive_id BIGINT NOT NULL,
    category_id BIGINT NOT NULL,
    template_id BIGINT NULL,
    metadata_before JSON NULL,
    create_by VARCHAR(64) NOT NULL,
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    KEY idx_arc_archive_meta_binding_archive (archive_id, binding_id),
    CONSTRAINT fk_arc_archive_meta_binding_archive FOREIGN KEY (archive_id) REFERENCES arc_archive(archive_id),
    CONSTRAINT fk_arc_archive_meta_binding_category FOREIGN KEY (category_id) REFERENCES arc_category(category_id),
    CONSTRAINT fk_arc_archive_meta_binding_template FOREIGN KEY (template_id) REFERENCES arc_meta_template(template_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
