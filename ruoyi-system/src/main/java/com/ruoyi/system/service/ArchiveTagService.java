package com.ruoyi.system.service;

import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.system.domain.ArchiveRecord;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ArchiveTagService {
    public record Tag(Long id, String name, String color, boolean enabled, int revision) {}
    public record Change(Long id, String name, String color, Boolean enabled, Integer revision) {}
    private static final Set<String> COLORS = Set.of("green", "blue", "orange", "purple", "red", "gray");
    private final JdbcTemplate jdbc;

    public ArchiveTagService(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    public List<Tag> list(String keyword, Boolean enabled) {
        String q = keyword == null ? "" : keyword.strip();
        if (q.length() > 64) throw new ServiceException("标签关键词最多64个字符");
        return jdbc.query("""
            select tag_id,tag_name,color,enabled,revision from arc_tag
            where (?='' or locate(?,tag_name)>0) and (? is null or enabled=?) order by tag_name,tag_id
            """, (row, index) -> new Tag(row.getLong(1), row.getString(2), row.getString(3), row.getBoolean(4), row.getInt(5)),
            q, q, enabled, enabled);
    }

    @Transactional
    public Tag save(Change change, String actor) {
        String name = change.name() == null ? "" : change.name().strip();
        if (name.isEmpty() || name.length() > 64) throw new ServiceException("标签名称须为1至64个字符");
        if (change.color() == null || !COLORS.contains(change.color())) throw new ServiceException("标签颜色无效");
        if (change.enabled() == null) throw new ServiceException("请选择标签状态");
        try {
            if (change.id() == null) {
                jdbc.update("insert into arc_tag(tag_name,color,enabled,create_by,update_by) values(?,?,?,?,?)",
                    name, change.color(), change.enabled(), actor, actor);
                long id = jdbc.queryForObject("select last_insert_id()", Long.class);
                return new Tag(id, name, change.color(), change.enabled(), 0);
            }
            if (change.revision() == null || jdbc.update("""
                update arc_tag set tag_name=?,color=?,enabled=?,revision=revision+1,update_by=?
                where tag_id=? and revision=?
                """, name, change.color(), change.enabled(), actor, change.id(), change.revision()) != 1) {
                throw new ServiceException("标签已变化，请刷新后重试");
            }
            return new Tag(change.id(), name, change.color(), change.enabled(), change.revision() + 1);
        } catch (DuplicateKeyException e) { throw new ServiceException("标签名称已存在"); }
    }

    @Transactional
    public int importTags(List<Change> changes, String actor) {
        if (changes == null || changes.isEmpty() || changes.size() > 1000) throw new ServiceException("每次导入1至1000个标签");
        for (int i = 0; i < changes.size(); i++) {
            Change change = changes.get(i);
            if (change == null || change.id() != null) throw new ServiceException("导入记录无效");
            try { save(change, actor); }
            catch (ServiceException e) { throw new ServiceException("第" + (i + 2) + "行：" + e.getMessage() + "，整批未导入"); }
        }
        return changes.size();
    }

    public List<Map<String, Object>> forArchive(long id) {
        return jdbc.query("""
            select t.tag_id,t.tag_name,t.color,t.enabled from arc_archive_tag a join arc_tag t on t.tag_id=a.tag_id
            where a.archive_id=? order by t.tag_name,t.tag_id
            """, (row, index) -> Map.of("id", row.getLong(1), "name", row.getString(2),
                "color", row.getString(3), "enabled", row.getBoolean(4)), id);
    }

    public void decorate(ArchiveRecord record) {
        List<Map<String, Object>> tags = forArchive(record.getArchiveId());
        record.setTags(tags);
        record.setTagIds(tags.stream().map(tag -> (Long) tag.get("id")).toList());
    }

    public void replace(ArchiveRecord record, String actor, long actorId) {
        List<Long> ids = record.getTagIds();
        if (ids == null) return;
        if (ids.size() > 20 || new HashSet<>(ids).size() != ids.size() || ids.stream().anyMatch(id -> id == null || id < 1)) {
            throw new ServiceException("每份档案最多选择20个不同标签");
        }
        Set<Long> old = new HashSet<>(jdbc.queryForList("select tag_id from arc_archive_tag where archive_id=?", Long.class, record.getArchiveId()));
        for (Long id : ids.stream().sorted().toList()) {
            List<Boolean> enabled = jdbc.query("select enabled from arc_tag where tag_id=? for share", (row, n) -> row.getBoolean(1), id);
            if (enabled.isEmpty() || (!enabled.get(0) && !old.contains(id))) throw new ServiceException("所选标签不存在或已停用，请重新选择");
        }
        if (old.equals(new HashSet<>(ids))) return;
        jdbc.update("delete from arc_archive_tag where archive_id=?", record.getArchiveId());
        for (Long id : ids) jdbc.update("insert into arc_archive_tag(archive_id,tag_id,create_by) values(?,?,?)", record.getArchiveId(), id, actor);
        jdbc.update("insert into arc_audit_event(archive_id,archive_code,event_type,actor_id,actor_name,detail) values(?,?,?,?,?,?)",
            record.getArchiveId(), record.getArchiveCode(), "UPDATE_TAGS", actorId, actor, "标签调整为 " + ids);
    }
}
