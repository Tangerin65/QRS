package com.ruoyi.system.service;

import com.alibaba.fastjson2.JSON;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.system.domain.ArchiveRecord;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.LongPredicate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ArchiveMetaManagementService {
    public record Filter(String keyword, Long categoryId, String state, String fieldType,
                         Boolean uniqueOnly, Boolean favorite, String sort, Integer page, Integer pageSize) {}
    public record State(Boolean enabled, Integer expectedVersion, Integer revision) {}
    public record Edit(Long archiveId, Integer version) {}
    public record Batch(Long categoryId, List<Edit> records, Map<String, Object> values) {}
    private final JdbcTemplate jdbc;
    private final ArchiveCatalogService catalog;
    private final ArchiveMetaTemplateService templates;
    private final IArchiveService archives;
    private final ArchivePermissionService permissions;

    public ArchiveMetaManagementService(JdbcTemplate jdbc, ArchiveCatalogService catalog,
            ArchiveMetaTemplateService templates, IArchiveService archives, ArchivePermissionService permissions) {
        this.jdbc = jdbc; this.catalog = catalog; this.templates = templates; this.archives = archives;
        this.permissions = permissions;
    }

    public List<Map<String, Object>> rows(Filter filter, long userId, LongPredicate allowed) {
        String keyword = text(filter.keyword()).toLowerCase(java.util.Locale.ROOT);
        if (keyword.length() > 120) throw new ServiceException("查询关键词最多120个字符");
        if (!List.of("", "enabled", "disabled", "empty").contains(text(filter.state()))) throw new ServiceException("模板状态无效");
        if (!List.of("", "text", "number", "date").contains(text(filter.fieldType()))) throw new ServiceException("字段类型无效");
        List<Map<String, Object>> result = new ArrayList<>();
        for (var choice : catalog.registrationChoices("", allowed)) {
            if (filter.categoryId() != null && filter.categoryId() != choice.id()) continue;
            var template = templates.get(choice.id(), null);
            Map<String, Object> config = config(choice.id());
            boolean enabled = (boolean) config.get("enabled");
            boolean favorite = jdbc.queryForObject("select count(*) from arc_meta_favorite where user_id=? and category_id=?",
                Integer.class, userId, choice.id()) > 0;
            String state = template.version() == 0 ? "empty" : enabled ? "enabled" : "disabled";
            if (!text(filter.state()).isEmpty() && !state.equals(filter.state())) continue;
            if (Boolean.TRUE.equals(filter.favorite()) && !favorite) continue;
            if (Boolean.TRUE.equals(filter.uniqueOnly()) && template.fields().stream().noneMatch(ArchiveMetaTemplateService.Field::unique)) continue;
            if (!text(filter.fieldType()).isEmpty() && template.fields().stream().noneMatch(f -> f.type().equals(filter.fieldType()))) continue;
            if (!keyword.isEmpty() && !(choice.path() + " " + choice.code() + " " + template.name()).toLowerCase(java.util.Locale.ROOT).contains(keyword)) continue;
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("categoryId", choice.id()); row.put("categoryCode", choice.code()); row.put("categoryName", choice.path());
            row.put("name", template.name()); row.put("version", template.version()); row.put("fieldCount", template.fields().size());
            row.put("requiredCount", template.fields().stream().filter(ArchiveMetaTemplateService.Field::required).count());
            row.put("uniqueCount", template.fields().stream().filter(ArchiveMetaTemplateService.Field::unique).count());
            row.put("state", state); row.put("enabled", enabled); row.put("revision", config.get("revision")); row.put("favorite", favorite);
            var creators = jdbc.queryForList("select create_by,create_time from arc_meta_template where category_id=? and version_no=?",
                choice.id(), template.version());
            row.put("creator", creators.isEmpty() ? "" : creators.get(0).get("create_by"));
            row.put("created", creators.isEmpty() ? "" : creators.get(0).get("create_time").toString());
            result.add(row);
        }
        Comparator<Map<String, Object>> order = switch (text(filter.sort())) {
            case "name" -> Comparator.comparing(row -> row.get("name").toString());
            case "version" -> Comparator.<Map<String, Object>>comparingInt(row -> (int) row.get("version")).reversed();
            case "fields" -> Comparator.<Map<String, Object>>comparingInt(row -> (int) row.get("fieldCount")).reversed();
            case "newest" -> Comparator.<Map<String, Object>, String>comparing(row -> row.get("created").toString()).reversed();
            case "", "category" -> Comparator.comparing(row -> row.get("categoryCode").toString());
            default -> throw new ServiceException("排序方式无效");
        };
        result.sort(order.thenComparing(row -> row.get("categoryCode").toString()));
        return result;
    }

    public Map<String, Object> list(Filter filter, long userId, LongPredicate allowed) {
        var rows = rows(filter, userId, allowed);
        int page = filter.page() == null ? 1 : Math.max(1, filter.page());
        int size = filter.pageSize() == null ? 10 : Math.max(1, Math.min(50, filter.pageSize()));
        int pages = Math.max(1, (rows.size() + size - 1) / size);
        page = Math.min(page, pages);
        int begin = (page - 1) * size;
        return Map.of("rows", rows.subList(begin, Math.min(begin + size, rows.size())), "total", rows.size(), "page", page, "pages", pages);
    }

    public Map<String, Object> config(long categoryId) {
        return jdbc.query("select enabled,revision from arc_meta_config where category_id=?", (row, n) ->
            Map.<String,Object>of("enabled", row.getBoolean(1), "revision", row.getInt(2)), categoryId)
            .stream().findFirst().orElse(Map.of("enabled", true, "revision", 0));
    }

    public Map<String, Object> detail(long categoryId, Integer version, LongPredicate allowed) {
        if (!allowed.test(categoryId)) throw new ServiceException("没有此分类的模板权限");
        var category = catalog.get(categoryId);
        if (!"category".equals(category.kind())) throw new ServiceException("请选择档案分类");
        var template = templates.get(categoryId, version);
        return Map.of("template", template, "config", config(categoryId), "history", jdbc.queryForList("""
            select t.version_no version,t.create_by creator,t.create_time created,
              (select count(*) from arc_archive_meta_binding b where b.template_id=t.template_id) bindings
            from arc_meta_template t where t.category_id=? order by t.version_no desc
            """, categoryId));
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Map<String, Object> state(long categoryId, State state, String actor, LongPredicate allowed) {
        if (state.enabled() == null) throw new ServiceException("请选择模板启停状态");
        jdbc.queryForList("select category_id from arc_category where category_id=? for update", Long.class, categoryId);
        catalog.requireRegistrationCategory(categoryId, allowed);
        var latest = templates.get(categoryId, null);
        var config = config(categoryId);
        if (latest.version() == 0) throw new ServiceException("请先保存模板");
        if (!Objects.equals(state.expectedVersion(), latest.version()) || !Objects.equals(state.revision(), config.get("revision"))) {
            throw new ServiceException("模板已变化，请刷新后重试");
        }
        jdbc.update("""
            insert into arc_meta_config(category_id,enabled,revision,update_by) values(?,?,1,?)
            on duplicate key update enabled=values(enabled),revision=revision+1,update_by=values(update_by)
            """, categoryId, state.enabled(), actor);
        return config(categoryId);
    }

    @Transactional
    public void favorite(long categoryId, long userId, boolean value, LongPredicate allowed) {
        if (!allowed.test(categoryId) || !"category".equals(catalog.get(categoryId).kind())) throw new ServiceException("没有此分类的模板权限");
        if (value) jdbc.update("insert ignore into arc_meta_favorite(user_id,category_id) values(?,?)", userId, categoryId);
        else jdbc.update("delete from arc_meta_favorite where user_id=? and category_id=?", userId, categoryId);
    }

    public Map<String, Object> statistics(Filter filter, long userId, LongPredicate allowed, int maxSecret) {
        List<Map<String, Object>> rows = rows(filter, userId, allowed);
        var scopeQuery = new com.ruoyi.system.domain.ArchiveQuery();
        permissions.query(scopeQuery, ArchivePermissionService.Action.VIEW);
        String scope = (String) scopeQuery.getParams().get("fullScope");
        Map<String, Long> states = new LinkedHashMap<>(Map.of("enabled", 0L, "disabled", 0L, "empty", 0L));
        rows.forEach(row -> states.merge(row.get("state").toString(), 1L, Long::sum));
        List<Map<String, Object>> categories = new ArrayList<>();
        Map<Long, List<String>> requiredByTemplate = new HashMap<>();
        long complete = 0, missing = 0, legacy = 0;
        for (var category : rows) {
            long id = (long) category.get("categoryId");
            List<Map<String, Object>> records = jdbc.queryForList("""
                select a.metadata_json,b.binding_id,b.template_id from arc_archive a
                left join arc_archive_meta_binding b on b.binding_id=(select max(x.binding_id) from arc_archive_meta_binding x where x.archive_id=a.archive_id)
                where a.category_id=? and a.del_flag='0' and (
                """ + scope + ")", id);
            long categoryMissing = 0;
            for (var record : records) {
                if (record.get("binding_id") == null) { legacy++; continue; }
                Long templateId = record.get("template_id") == null ? null : ((Number) record.get("template_id")).longValue();
                var required = templateId == null ? List.<String>of() : requiredByTemplate.computeIfAbsent(templateId,
                    key -> jdbc.queryForList("select field_key from arc_meta_field where template_id=? and required=1", String.class, key));
                Map<String, Object> values = JSON.parseObject(record.get("metadata_json").toString());
                boolean hasMissing = required.stream().anyMatch(key -> values.get(key) == null || values.get(key).toString().isBlank());
                if (hasMissing) { missing++; categoryMissing++; } else complete++;
            }
            categories.add(Map.of("categoryId", id, "name", category.get("categoryName"), "total", records.size(), "missing", categoryMissing));
        }
        return Map.of("states", states, "complete", complete, "missing", missing, "legacy", legacy, "categories", categories);
    }

    public java.util.Set<Long> reportIds(ArchivePermissionService.Action action) {
        var query = new com.ruoyi.system.domain.ArchiveQuery();
        permissions.requireFunction(action == ArchivePermissionService.Action.PRINT ? "archivePrint" : "archiveExport");
        permissions.query(query, action, false);
        String scope = (String) query.getParams().get("visibleScope");
        return new java.util.HashSet<>(jdbc.queryForList(
            "select a.archive_id from arc_archive a where a.del_flag='0' and (" + scope + ")", Long.class));
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public int batch(Batch batch, String actor, long actorId, boolean admin, LongPredicate allowed, int maxSecret) {
        if (batch.records() == null || batch.records().isEmpty() || batch.records().size() > 100 || batch.values() == null || batch.values().isEmpty()) {
            throw new ServiceException("请选择1至100份草稿，并填写需要修改的字段");
        }
        if (batch.records().stream().anyMatch(item -> item == null || item.archiveId() == null || item.version() == null)
                || batch.records().stream().map(Edit::archiveId).distinct().count() != batch.records().size()) throw new ServiceException("所选档案参数无效");
        for (Edit item : batch.records().stream().sorted(Comparator.comparing(Edit::archiveId)).toList()) {
            ArchiveRecord record = archives.selectDraftForEdit(item.archiveId(), actor, admin, allowed, maxSecret);
            if (!Objects.equals(record.getCategoryId(), batch.categoryId())) throw new ServiceException("批量修改须选择同一分类的草稿");
            if (record.getMetadataTemplateVersion() == null || record.getMetadataTemplateVersion() == 0) throw new ServiceException("请先逐份确认所选档案的模板");
            var schema = templates.get(record.getCategoryId(), record.getMetadataTemplateVersion());
            if (!schema.fields().stream().map(ArchiveMetaTemplateService.Field::key).toList().containsAll(batch.values().keySet())) {
                throw new ServiceException("部分档案模板未配置所修改的字段，请按版本分批选择");
            }
            Map<String, Object> values = JSON.parseObject(record.getMetadataJson());
            values.putAll(batch.values()); record.setMetadataJson(JSON.toJSONString(values)); record.setVersion(item.version());
            archives.updateDraft(record, actor, actorId, admin, allowed, maxSecret);
        }
        return batch.records().size();
    }

    private static String text(String value) { return value == null ? "" : value.strip(); }
}
