package com.ruoyi.system.service;

import com.ruoyi.common.exception.ServiceException;
import java.util.List;
import java.util.Set;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ArchivePreviewRules {
    public static final Set<String> FORMATS = Set.of("pdf", "png", "jpg", "jpeg", "bmp", "gif", "tif", "tiff",
        "txt", "md", "doc", "docx", "xls", "xlsx", "ppt", "pptx");
    public record Rule(Long id, String name, String extension, boolean preview, boolean download, boolean print,
            boolean watermark, String watermarkText, String status, int sortOrder, int revision) {}
    private static final RowMapper<Rule> ROW = (rs, n) -> new Rule(rs.getLong("rule_id"), rs.getString("rule_name"),
        rs.getString("extension"), rs.getBoolean("allow_preview"), rs.getBoolean("allow_download"),
        rs.getBoolean("allow_print"), rs.getBoolean("watermark"), rs.getString("watermark_text"),
        rs.getString("status"), rs.getInt("sort_no"), rs.getInt("revision"));
    private final JdbcTemplate jdbc;
    public ArchivePreviewRules(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    public List<Rule> list(String keyword, String extension, String status, String sort) {
        String order = switch (clean(sort)) {
            case "name" -> "rule_name,rule_id";
            case "extension" -> "extension,rule_id";
            case "newest" -> "rule_id desc";
            default -> "sort_no,rule_id";
        };
        return jdbc.query("""
            select * from arc_preview_rule where (?='' or locate(?,rule_name)>0)
              and (?='' or extension=?) and (?='' or status=?) order by
            """ + order, ROW, clean(keyword), clean(keyword), clean(extension), clean(extension), clean(status), clean(status));
    }

    public Rule get(long id) {
        var rows = jdbc.query("select * from arc_preview_rule where rule_id=?", ROW, id);
        if (rows.isEmpty()) throw new ServiceException("预览规则不存在");
        return rows.get(0);
    }

    public Rule active(String extension) {
        var rows = jdbc.query("select * from arc_preview_rule where extension=? and status='active'", ROW, extension);
        if (rows.isEmpty()) throw new ServiceException("此格式未启用利用规则");
        return rows.get(0);
    }

    @Transactional
    public void save(Rule input, String actor) {
        validate(input);
        String extension = clean(input.extension()).toLowerCase(java.util.Locale.ROOT);
        var duplicates = jdbc.queryForObject("select count(*) from arc_preview_rule where extension=? and rule_id<>?",
            Integer.class, extension, input.id() == null ? 0 : input.id());
        if (duplicates != null && duplicates > 0) throw new ServiceException("该格式已有规则，请修改原规则");
        if (input.id() == null) {
            jdbc.update("""
                insert into arc_preview_rule(rule_name,extension,allow_preview,allow_download,allow_print,
                  watermark,watermark_text,status,sort_no,create_by) values(?,?,?,?,?,?,?,?,?,?)
                """, input.name().strip(), extension, input.preview(), input.download(), input.print(),
                input.watermark(), clean(input.watermarkText()), input.status(), input.sortOrder(), actor);
        } else if (jdbc.update("""
            update arc_preview_rule set rule_name=?,extension=?,allow_preview=?,allow_download=?,allow_print=?,
              watermark=?,watermark_text=?,status=?,sort_no=?,revision=revision+1,update_by=?,update_time=now()
            where rule_id=? and revision=?
            """, input.name().strip(), extension, input.preview(), input.download(), input.print(), input.watermark(),
            clean(input.watermarkText()), input.status(), input.sortOrder(), actor, input.id(), input.revision()) == 0)
            throw new ServiceException("规则已被修改，请刷新后重试");
    }

    public void validate(Rule input) {
        if (input == null || clean(input.name()).isEmpty() || clean(input.name()).length() > 80)
            throw new ServiceException("规则名称须为1至80个字符");
        String ext = clean(input.extension()).toLowerCase(java.util.Locale.ROOT);
        if (!ext.matches("[a-z0-9]{1,16}") || (input.preview() || input.print()) && !FORMATS.contains(ext))
            throw new ServiceException("该格式没有可用的预览解析器，只能设置下载规则");
        if (!Set.of("active", "disabled").contains(clean(input.status())) || input.sortOrder() < 0
                || clean(input.watermarkText()).length() > 80) throw new ServiceException("状态、排序或水印文字无效");
    }

    @Transactional
    public int importRules(List<Rule> rows, String actor) {
        if (rows.isEmpty() || rows.size() > 500) throw new ServiceException("每次导入1至500条规则");
        var extensions = new java.util.HashSet<String>();
        for (Rule row : rows) {
            validate(row);
            if (!extensions.add(clean(row.extension()).toLowerCase(java.util.Locale.ROOT)))
                throw new ServiceException("导入文件中有重复格式");
        }
        for (Rule row : rows) {
            var existing = jdbc.query("select * from arc_preview_rule where extension=?", ROW,
                clean(row.extension()).toLowerCase(java.util.Locale.ROOT));
            Rule old = existing.isEmpty() ? null : existing.get(0);
            save(new Rule(old == null ? null : old.id(), row.name(), row.extension(), row.preview(), row.download(),
                row.print(), row.watermark(), row.watermarkText(), row.status(), row.sortOrder(),
                old == null ? 0 : old.revision()), actor);
        }
        return rows.size();
    }

    public void disable(long id, int revision, String actor) {
        Rule rule = get(id);
        save(new Rule(id, rule.name(), rule.extension(), rule.preview(), rule.download(), rule.print(), rule.watermark(),
            rule.watermarkText(), "disabled", rule.sortOrder(), revision), actor);
    }

    private static String clean(String value) { return value == null ? "" : value.strip(); }
}
