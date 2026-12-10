package com.ruoyi.system.service;

import com.ruoyi.common.exception.ServiceException;
import org.apache.shiro.authz.AuthorizationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

@Service
public class ArchiveLogService {
    private final JdbcTemplate db;
    private final ArchivePermissionService permissions;

    //注入数据库和岗位权限
    public ArchiveLogService(JdbcTemplate db, ArchivePermissionService permissions) {
        this.db = db;
        this.permissions = permissions;
    }

    //检查日志固定岗位
    public void requireView() {
        var actor = permissions.actor();
        if (!actor.isAdmin() && !actor.has("arc_system") && !actor.has("arc_auditor")) {
            throw new AuthorizationException("仅系统管理员和安全审计员可查看日志");
        }
    }

    //检查系统管理岗位
    public void requireSystem() {
        requireView();
        if (!isSystem()) throw new AuthorizationException("仅系统管理员可维护此项");
    }

    //判断运行记录维护权限
    public boolean isSystem() {
        var actor = permissions.actor();
        return actor.isAdmin() || actor.has("arc_system");
    }

    //承载页面查询条件
    public record Filter(boolean login, String begin, String end, String category, String keyword, String result) { }

    //拼接各来源查询条件
    private String conditions(Filter filter, List<Object> args) {
        StringBuilder sql = new StringBuilder(" where 1=1");
        if (!filter.begin().isBlank()) {
            sql.append(" and event_time>=?");
            args.add(filter.begin() + " 00:00:00");
        }
        if (!filter.end().isBlank()) {
            sql.append(" and event_time<date_add(?,interval 1 day)");
            args.add(filter.end());
        }
        if (!filter.category().isBlank() && !filter.login()) {
            sql.append(" and category=?");
            args.add(filter.category());
        }
        if (!filter.result().isBlank()) {
            sql.append(" and result=?");
            args.add(filter.result());
        }
        if (!filter.keyword().isBlank()) {
            if (filter.login()) {
                sql.append(" and actor_name like ?");
            } else {
                sql.append(" and concat_ws(' ',actor_name,title,object_code,detail) like ?");
            }
            args.add("%" + filter.keyword() + "%");
        }
        return sql.toString();
    }

    //选择登录数据或统一系统日志
    private String source(Filter filter) {
        return filter.login() ? """
                (select 'LOGIN' source,info_id id,'登录日志' category,msg title,msg action,
                login_name actor_name,login_time event_time,if(status='0','成功','失败') result,
                ipaddr ip_address,'' object_code,
                concat_ws('\n',concat('设备：',os,' / ',browser),concat('地点：',login_location),msg) detail,
                '自动记录' record_type from sys_logininfor) login_logs
                """ : "arc_log_view";
    }

    //查询匹配总数
    public long count(Filter filter) {
        requireView();
        List<Object> args = new ArrayList<>();
        String where = conditions(filter, args);
        return db.queryForObject("select count(*) from " + source(filter) + where, Long.class, args.toArray());
    }

    //查询列表或全部导出数据
    public List<Map<String, Object>> list(Filter filter, Integer page, Integer size) {
        requireView();
        List<Object> args = new ArrayList<>();
        String sql = "select * from " + source(filter) + conditions(filter, args)
                + " order by event_time desc,source,id desc";
        if (page != null) {
            sql += " limit ? offset ?";
            args.add(size);
            args.add((page - 1) * size);
        }
        return formatTimes(db.queryForList(sql, args.toArray()));
    }

    //统一列表时间为年月日和时分秒
    private List<Map<String, Object>> formatTimes(List<Map<String, Object>> rows) {
        for (var row : rows) formatTimes(row);
        return rows;
    }

    //统一单条记录中的时间格式
    private Map<String, Object> formatTimes(Map<String, Object> row) {
        var formatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
        for (var entry : row.entrySet()) {
            Object value = entry.getValue();
            if (value instanceof LocalDateTime time) entry.setValue(time.format(formatter));
            else if (value instanceof Timestamp time) entry.setValue(time.toLocalDateTime().format(formatter));
        }
        return row;
    }

    //按当前条件统计系统日志类型
    public List<Map<String, Object>> statistics(Filter filter) {
        requireView();
        List<Object> args = new ArrayList<>();
        String where = conditions(filter, args);
        return db.queryForList("select category,count(*) total from arc_log_view" + where + " group by category", args.toArray());
    }

    //读取日志原文和人工记录
    public Map<String, Object> detail(String source, long id) {
        requireView();
        if ("LOGIN".equals(source)) {
            Filter filter = new Filter(true, "", "", "", "", "");
            return formatTimes(db.queryForMap("select * from " + source(filter) + " where id=?", id));
        }
        return formatTimes(db.queryForMap("select * from arc_log_view where source=? and id=?", source, id));
    }

    //读取人工运行记录表单
    public Map<String, Object> note(long id) {
        requireSystem();
        return db.queryForMap("select * from arc_log_note where note_id=?", id);
    }

    //读取人工记录历次版本
    public List<Map<String, Object>> revisions(long id) {
        requireView();
        return formatTimes(db.queryForList("select * from arc_log_revision where note_id=? order by revision_id", id));
    }

    //检查运行记录维护权限
    private void requireNote() {
        requireView();
        if (!isSystem()) throw new AuthorizationException("仅系统管理员可维护运行记录");
    }

    //新增人工运行记录
    @Transactional
    public void addNote(String title, String content, String result, String eventTime) {
        requireNote();
        db.update("""
                insert into arc_log_note(kind,title,content,result,event_time,actor_name)
                values('RUN',?,?,?,?,?)
                """, title, content, result, eventTime, permissions.actor().name());
        long id = db.queryForObject("select last_insert_id()", Long.class);
        snapshot(id);
    }

    //版本化修改人工记录
    @Transactional
    public void updateNote(long id, String title, String content, String result, String eventTime, String reason) {
        requireNote();
        if (reason.isBlank()) throw new ServiceException("请填写修改原因");
        db.update("""
                update arc_log_note set title=?,content=?,result=?,event_time=?,reason=?,update_time=now() where note_id=?
                """, title, content, result, eventTime, reason, id);
        snapshot(id);
    }

    //逻辑删除人工记录并保存原因
    @Transactional
    public void deleteNote(long id, String reason) {
        requireNote();
        if (reason.isBlank()) throw new ServiceException("请填写删除原因");
        db.update("update arc_log_note set deleted=1,reason=?,update_time=now() where note_id=?", reason, id);
        snapshot(id);
    }

    //保存当前人工记录版本
    private void snapshot(long id) {
        db.update("""
                insert into arc_log_revision(note_id,title,content,result,event_time,deleted,reason,actor_name)
                select note_id,title,content,result,event_time,deleted,reason,? from arc_log_note where note_id=?
                """, permissions.actor().name(), id);
    }

    //读取日志保存天数
    public Map<String, Object> policy() {
        requireView();
        return db.queryForMap("select * from arc_log_policy where policy_id=1");
    }

    //保存策略并记录变更
    public void savePolicy(int days) {
        requireSystem();
        if (days < 1) throw new ServiceException("保存天数至少为1天");
        var before = policy();
        db.update("update arc_log_policy set retention_days=?,auto_clean=1 where policy_id=1", days);
        record("日志保存策略调整", before + " → 保存" + days + "天，自动清理：开启", "成功", permissions.actor().name(), "");
    }

    //估算当前策略到期总数
    public long expiredCount() {
        requireSystem();
        Timestamp cutoff = cutoff();
        long total = 0;
        for (String[] table : cleanupTables()) {
            total += db.queryForObject("select count(*) from " + table[0] + " where " + table[1] + "<?", Long.class, cutoff);
        }
        total += db.queryForObject("select count(*) from arc_log_note where event_time<? and update_time<?", Long.class, cutoff, cutoff);
        total += db.queryForObject("select count(*) from arc_log_revision r join arc_log_note n on n.note_id=r.note_id where n.event_time<? and n.update_time<?", Long.class, cutoff, cutoff);
        return total;
    }

    //计算当前保存策略截止时间
    private Timestamp cutoff() {
        int days = db.queryForObject("select retention_days from arc_log_policy where policy_id=1", Integer.class);
        return Timestamp.valueOf(LocalDateTime.now().minusDays(days));
    }

    //列出日志源及时间字段
    private List<String[]> cleanupTables() {
        return List.of(new String[]{"sys_oper_log", "oper_time"}, new String[]{"sys_logininfor", "login_time"},
                new String[]{"arc_audit_event", "event_time"}, new String[]{"arc_permission_grant_history", "event_time"},
                new String[]{"arc_runtime_log", "event_time"}, new String[]{"sys_job_log", "create_time"},
                new String[]{"arc_log_cleanup", "event_time"});
    }

    //手动清理当前策略内的到期日志
    public int clean() {
        requireSystem();
        return cleanExpired(permissions.actor().name());
    }

    //定时任务执行过期清理
    public void scheduledClean() {
        cleanExpired("定时任务");
    }

    //删除各类过期日志并保存执行结果
    public int cleanExpired(String actor) {
        Timestamp cutoff = cutoff();
        int deleted = 0;
        try {
            for (String[] table : cleanupTables()) {
                deleted += db.update("delete from " + table[0] + " where " + table[1] + "<?", cutoff);
            }
            deleted += db.update("""
                    delete r from arc_log_revision r join arc_log_note n on n.note_id=r.note_id
                    where n.event_time<? and n.update_time<?
                    """, cutoff, cutoff);
            deleted += db.update("delete from arc_log_note where event_time<? and update_time<?", cutoff, cutoff);
            int files = cleanFiles(cutoff.toLocalDateTime().toLocalDate());
            db.update("insert into arc_log_cleanup(cutoff_time,deleted_count,result,detail,actor_name) values(?,?,'成功',?,?)", cutoff, deleted, "本地日志文件删除" + files + "个", actor);
            return deleted;
        } catch (RuntimeException | IOException e) {
            db.update("insert into arc_log_cleanup(cutoff_time,deleted_count,result,detail,actor_name) values(?,?,'失败',?,?)", cutoff, deleted, e.getMessage(), actor);
            throw new ServiceException(e.getMessage());
        }
    }

    //删除日志目录内过期的按日滚动文件
    private int cleanFiles(LocalDate cutoff) throws IOException {
        int deleted = 0;
        try (var files = Files.newDirectoryStream(Path.of("logs"))) {
            for (Path file : files) {
                String name = file.getFileName().toString();
                if (name.matches("sys-(info|error|user)\\.\\d{4}-\\d{2}-\\d{2}\\.log")) {
                    LocalDate day = LocalDate.parse(name.substring(name.length() - 14, name.length() - 4));
                    if (day.isBefore(cutoff)) {
                        Files.delete(file);
                        deleted++;
                    }
                }
            }
        }
        return deleted;
    }

    //查看最近的清理执行结果
    public List<Map<String, Object>> cleanups() {
        requireView();
        return formatTimes(db.queryForList("select * from arc_log_cleanup order by cleanup_id desc limit 100"));
    }

    //记录运行状态与异常
    public void record(String title, String detail, String result, String actor, String ip) {
        db.update("insert into arc_runtime_log(title,detail,result,actor_name,ip_address) values(?,?,?,?,?)", title, detail, result, actor, ip);
    }
}
