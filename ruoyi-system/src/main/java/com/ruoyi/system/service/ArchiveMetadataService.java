package com.ruoyi.system.service;

import com.alibaba.fastjson2.JSON;
import com.ruoyi.common.exception.MetadataValidationException;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.system.domain.ArchiveRecord;
import com.ruoyi.system.service.ArchiveMetaTemplateService.Field;
import com.ruoyi.system.service.ArchiveMetaTemplateService.Preview;
import com.ruoyi.system.service.ArchiveMetaTemplateService.Template;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ArchiveMetadataService {
    public record Schema(long categoryId, Integer version, String name, List<Field> fields,
                         boolean bindingRequired, Map<String, Object> legacyValues) {}

    private record Binding(long categoryId, Integer version, String before) {}

    private final JdbcTemplate jdbc;
    private final ArchiveMetaTemplateService templates;

    public ArchiveMetadataService(JdbcTemplate jdbc, ArchiveMetaTemplateService templates) {
        this.jdbc = jdbc;
        this.templates = templates;
    }

    public Schema forCreate(long categoryId) {
        templates.requireEnabled(categoryId);
        return schema(templates.get(categoryId, null), false, Map.of());
    }

    public Schema forEdit(ArchiveRecord existing, long categoryId) {
        Binding binding = binding(existing.getArchiveId(), false);
        if (!Objects.equals(existing.getCategoryId(), categoryId)) {
            templates.requireEnabled(categoryId);
            return schema(templates.get(categoryId, null), false, parse(existing.getMetadataJson()));
        }
        if (binding == null) {
            templates.requireEnabled(categoryId);
            return schema(templates.get(categoryId, null), true, parse(existing.getMetadataJson()));
        }
        return savedSchema(binding, false);
    }

    public void decorate(ArchiveRecord record) {
        decorate(record, false);
    }

    public List<String> missing(ArchiveRecord record) {
        Binding binding = binding(record.getArchiveId(), false);
        if (binding == null) return List.of("尚未关联模板");
        Map<String,Object> values = parse(record.getMetadataJson());
        return template(binding, false).fields().stream().filter(Field::required)
            .filter(field -> values.get(field.key()) == null || values.get(field.key()).toString().isBlank()).map(Field::label).toList();
    }

    public void decorate(ArchiveRecord record, boolean locking) {
        Binding binding = binding(record.getArchiveId(), locking);
        Schema schema = binding == null
            ? new Schema(record.getCategoryId(), null, "", List.of(), true, parse(record.getMetadataJson()))
            : savedSchema(binding, locking);
        record.setMetadataTemplateVersion(schema.version());
        record.setMetadataSchema(asMap(schema));
    }

    @Transactional
    public void prepareCreate(ArchiveRecord record) {
        lockCategory(record.getCategoryId());
        templates.requireEnabled(record.getCategoryId());
        Template current = templates.getForRegistration(record.getCategoryId(), null);
        requireExpected(record.getMetadataTemplateVersion(), current.version(), false);
        apply(record, current);
    }

    @Transactional
    public void prepareUpdate(ArchiveRecord record, ArchiveRecord existing) {
        lockCategory(record.getCategoryId());
        Binding binding = binding(existing.getArchiveId(), true);
        boolean changedCategory = !Objects.equals(existing.getCategoryId(), record.getCategoryId());
        Template chosen;
        if (binding == null || changedCategory) {
            templates.requireEnabled(record.getCategoryId());
            chosen = templates.getForRegistration(record.getCategoryId(), null);
            requireExpected(record.getMetadataTemplateVersion(), chosen.version(), binding == null && chosen.version() > 0);
        } else {
            chosen = template(binding, true);
            requireExpected(record.getMetadataTemplateVersion(), chosen.version(), false);
        }
        apply(record, chosen);
    }

    @Transactional
    public boolean persistBinding(ArchiveRecord record, ArchiveRecord previous, String actor) {
        Binding binding = binding(record.getArchiveId(), true);
        if (binding != null && binding.categoryId() == record.getCategoryId()) return false;
        Long templateId = record.getMetadataTemplateVersion() == 0 ? null : jdbc.queryForObject("""
            select template_id from arc_meta_template where category_id=? and version_no=? for update
            """, Long.class, record.getCategoryId(), record.getMetadataTemplateVersion());
        // 重新归类和历史档案首次关联时保留原数据，避免字段变化抹去旧信息。
        jdbc.update("""
            insert into arc_archive_meta_binding(archive_id,category_id,template_id,metadata_before,create_by)
            values(?,?,?,?,?)
            """, record.getArchiveId(), record.getCategoryId(), templateId,
            previous == null ? null : previous.getMetadataJson(), actor);
        return true;
    }

    public void validateStored(ArchiveRecord record) {
        Binding binding = binding(record.getArchiveId(), true);
        if (binding == null) {
            Template current = templates.getForRegistration(record.getCategoryId(), null);
            if (current.version() > 0) {
                throw new ServiceException("历史档案尚未关联模板，请保存草稿确认模板后重新提交");
            }
            parse(record.getMetadataJson());
            return;
        }
        if (!Objects.equals(record.getCategoryId(), binding.categoryId())) {
            throw new ServiceException("档案分类与模板关联不一致");
        }
        try {
            normalize(template(binding, true), record.getMetadataJson());
            checkUnique(record, template(binding, true));
        } catch (MetadataValidationException e) {
            throw new ServiceException(e.getMessage());
        }
    }

    private void apply(ArchiveRecord record, Template template) {
        record.setMetadataJson(normalize(template, record.getMetadataJson()));
        record.setMetadataTemplateVersion(template.version());
        checkUnique(record, template);
    }

    private void checkUnique(ArchiveRecord record, Template template) {
        Map<String, Field> rules = new LinkedHashMap<>();
        template.fields().stream().filter(Field::unique).forEach(field -> rules.put(field.key() + ":" + field.type(), field));
        templates.getForRegistration(record.getCategoryId(), null).fields().stream().filter(Field::unique)
            .forEach(field -> rules.put(field.key() + ":" + field.type(), field));
        // 仍被未撤销档案引用的唯一规则持续有效，模板升级不能使旧档案产生重复值。
        jdbc.query("""
            select distinct f.field_key,f.field_name,f.field_type from arc_meta_field f
            join arc_archive_meta_binding b on b.template_id=f.template_id
            join arc_archive a on a.archive_id=b.archive_id
            where a.category_id=? and a.del_flag='0' and f.unique_value=1
              and b.binding_id=(select max(x.binding_id) from arc_archive_meta_binding x where x.archive_id=a.archive_id)
            """, (row, n) -> new Field(row.getString(1), row.getString(2), row.getString(3), false, true), record.getCategoryId())
            .forEach(field -> rules.put(field.key() + ":" + field.type(), field));
        Map<String, String> errors = templates.validateUniqueFields(record.getCategoryId(), List.copyOf(rules.values()),
            record.getArchiveId(), parse(record.getMetadataJson()));
        if (!errors.isEmpty()) throw new MetadataValidationException(errors);
    }

    private String normalize(Template template, String raw) {
        Map<String, Object> values = parse(raw);
        if (template.version() == 0) return JSON.toJSONString(values);
        Map<String, String> typed = new LinkedHashMap<>();
        Map<String, String> errors = new LinkedHashMap<>();
        for (Map.Entry<String, Object> entry : values.entrySet()) {
            Object value = entry.getValue();
            if (value != null && !(value instanceof String) && !(value instanceof Number)) {
                errors.put(entry.getKey(), "字段值须为文本、数字或日期");
            } else {
                typed.put(entry.getKey(), value == null ? "" : value.toString());
            }
        }
        for (String key : values.keySet()) {
            if (template.fields().stream().noneMatch(field -> field.key().equals(key))) {
                errors.put(key, "模板未配置字段：" + key);
            }
        }
        if (!errors.isEmpty()) throw new MetadataValidationException(errors);
        errors.putAll(templates.validateValues(new Preview(template.fields(), typed)));
        if (!errors.isEmpty()) throw new MetadataValidationException(errors);

        Map<String, Object> normalized = new LinkedHashMap<>();
        for (Field field : template.fields()) {
            String value = typed.getOrDefault(field.key(), "").strip();
            if (!value.isEmpty()) {
                normalized.put(field.key(), "number".equals(field.type()) ? new java.math.BigDecimal(value) : value);
            }
        }
        return JSON.toJSONString(normalized, com.alibaba.fastjson2.JSONWriter.Feature.WriteBigDecimalAsPlain);
    }

    private Template template(Binding binding, boolean locking) {
        if (binding.version() == 0) return new Template(binding.categoryId(), 0, "", List.of());
        return locking ? templates.getForRegistration(binding.categoryId(), binding.version())
            : templates.get(binding.categoryId(), binding.version());
    }

    private Schema savedSchema(Binding binding, boolean locking) {
        return schema(template(binding, locking), false, parse(binding.before()));
    }

    private static Schema schema(Template template, boolean needsBinding, Map<String, Object> legacy) {
        return new Schema(template.categoryId(), template.version(), template.name(), template.fields(), needsBinding, legacy);
    }

    private Binding binding(Long archiveId, boolean locking) {
        if (archiveId == null) return null;
        return jdbc.query("""
            select b.category_id,coalesce(t.version_no,0) version_no,b.metadata_before
            from arc_archive_meta_binding b left join arc_meta_template t on t.template_id=b.template_id
            where b.archive_id=? order by b.binding_id desc limit 1
            """ + (locking ? " for update" : ""), (row, index) ->
            new Binding(row.getLong("category_id"), row.getInt("version_no"), row.getString("metadata_before")),
            archiveId).stream().findFirst().orElse(null);
    }

    private void lockCategory(long categoryId) {
        List<Long> category = jdbc.queryForList("""
            select category_id from arc_category where category_id=? and kind='category' and status=0 for update
            """, Long.class, categoryId);
        if (category.isEmpty() || !jdbc.queryForList("""
            select category_id from arc_category where parent_id=? and kind='category' and status=0 limit 1 for update
            """, Long.class, categoryId).isEmpty()) {
            throw new ServiceException("请选择启用的末级档案分类");
        }
    }

    private static void requireExpected(Integer expected, int actual, boolean required) {
        if ((required && expected == null) || (expected != null && expected != actual)) {
            throw new ServiceException("模板版本已变化，请重新读取字段后保存");
        }
    }

    private static Map<String, Object> parse(String raw) {
        if (raw == null || raw.isBlank()) return new LinkedHashMap<>();
        try {
            Object data = JSON.parse(raw);
            if (!(data instanceof Map<?, ?> values)) throw new IllegalArgumentException();
            Map<String, Object> result = new LinkedHashMap<>();
            values.forEach((key, value) -> result.put(String.valueOf(key), value));
            return result;
        } catch (RuntimeException e) {
            throw new ServiceException("扩展元数据须为有效的 JSON 对象");
        }
    }

    private static Map<String, Object> asMap(Schema schema) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("categoryId", schema.categoryId());
        map.put("version", schema.version());
        map.put("name", schema.name());
        map.put("fields", schema.fields());
        map.put("bindingRequired", schema.bindingRequired());
        map.put("legacyValues", schema.legacyValues());
        return map;
    }
}
