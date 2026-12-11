package com.ruoyi.system.service;

import com.alibaba.fastjson2.JSON;
import com.ruoyi.system.domain.ArchiveQuery;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/**
 * 档案数据驾驶舱聚合服务。
 *
 * <p>所有档案类指标都走 {@link ArchivePermissionService} 的数据范围，
 * 非管理员只能看到自己有权查看的档案；账号、日志等系统级指标按全库统计。</p>
 */
@Service
public class CockpitService
{
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("MM-dd");

    private static final Map<String, String> ARCHIVE_STATUS = Map.of(
            "DRAFT", "草稿",
            "ARCHIVED", "已归档",
            "PENDING", "待归档",
            "RETURNED", "已退回",
            "ARCHIVING", "归档中");

    private static final Map<String, String> BORROW_STATUS = Map.of(
            "PENDING", "待审批",
            "APPROVED", "已批准",
            "REJECTED", "已驳回",
            "WITHDRAWN", "已撤回",
            "LENT", "已借出",
            "RETURNED", "已归还");

    private final JdbcTemplate db;

    private final ArchivePermissionService permissions;

    public CockpitService(JdbcTemplate db, ArchivePermissionService permissions)
    {
        this.db = db;
        this.permissions = permissions;
    }

    /**
     * 驾驶舱一次性快照，避免前端为每个图单独发请求。
     */
    public Map<String, Object> snapshot()
    {
        ArchiveQuery query = new ArchiveQuery();
        permissions.query(query, ArchivePermissionService.Action.VIEW);
        String scope = Objects.toString(query.getParams().get("fullScope"), "1=1");

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("generatedAt", LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")));
        result.put("demo", count("select count(*) from arc_archive where archive_code like 'DEMO-%'") > 0);

        Map<String, Object> archive = archiveStats(scope);
        result.put("kpi", kpi(archive, scope));
        result.put("archiveStatus", archive.get("statusSeries"));
        result.put("categoryTop", categoryStats(scope));
        result.put("metadata", metadataStats(scope));
        result.put("logTrend", logTrend());
        result.put("reading", readingStats(scope));
        result.put("archiving", archivingStats(archive));
        result.put("overdue", overdueStats(scope));
        result.put("account", accountStats());
        result.put("borrow", borrowStats(scope));
        return result;
    }

    private Map<String, Object> archiveStats(String scope)
    {
        List<Map<String, Object>> rows = db.queryForList("""
                select archive_status status, count(*) total
                from arc_archive a
                where a.del_flag='0' and (%s)
                group by archive_status
                """.formatted(scope));

        Map<String, Long> counts = new LinkedHashMap<>();
        for (Map<String, Object> row : rows)
        {
            counts.put(String.valueOf(row.get("status")), number(row.get("total")));
        }
        long total = counts.values().stream().mapToLong(Long::longValue).sum();
        long archived = counts.getOrDefault("ARCHIVED", 0L);
        long pending = total - archived;

        List<Map<String, Object>> series = new ArrayList<>();
        counts.forEach((status, value) -> series.add(Map.of(
                "name", ARCHIVE_STATUS.getOrDefault(status, status),
                "value", value)));

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("total", total);
        result.put("archived", archived);
        result.put("pending", pending);
        result.put("statusSeries", series);
        return result;
    }

    private Map<String, Object> kpi(Map<String, Object> archive, String scope)
    {
        long total = number(archive.get("total"));
        long archived = number(archive.get("archived"));
        long pending = number(archive.get("pending"));

        Map<String, Object> metadata = metadataStats(scope);
        Map<String, Object> reading = readingStats(scope);
        Map<String, Object> account = accountStats();

        Map<String, Object> kpi = new LinkedHashMap<>();
        kpi.put("archiveTotal", total);
        kpi.put("archived", archived);
        kpi.put("pending", pending);
        kpi.put("archiveRate", percent(archived, total));
        kpi.put("metadataRate", metadata.get("rate"));
        kpi.put("metadataMissing", metadata.get("missing"));
        kpi.put("readingTotal", reading.get("total"));
        kpi.put("readingSuccessRate", reading.get("successRate"));
        kpi.put("overdueAppraisal", overdueStats(scope).get("count"));
        kpi.put("accountTotal", account.get("total"));
        kpi.put("accountEnabled", account.get("enabled"));
        kpi.put("accountBound", account.get("bound"));
        return kpi;
    }

    private List<Map<String, Object>> categoryStats(String scope)
    {
        List<Map<String, Object>> rows = db.queryForList("""
                select c.category_name name, count(*) value
                from arc_archive a
                join arc_category c on c.category_id=a.category_id
                where a.del_flag='0' and (%s)
                group by c.category_id, c.category_name
                order by value desc, c.category_name asc
                """.formatted(scope));

        long total = rows.stream().mapToLong(row -> number(row.get("value"))).sum();
        List<Map<String, Object>> result = new ArrayList<>();
        long other = 0;
        for (int i = 0; i < rows.size(); i++)
        {
            long value = number(rows.get(i).get("value"));
            if (i < 5)
            {
                result.add(Map.of(
                        "name", String.valueOf(rows.get(i).get("name")),
                        "value", value,
                        "percent", percent(value, total)));
            }
            else
            {
                other += value;
            }
        }
        if (other > 0)
        {
            result.add(Map.of("name", "其他", "value", other, "percent", percent(other, total)));
        }
        return result;
    }

    private Map<String, Object> metadataStats(String scope)
    {
        List<Map<String, Object>> rows = db.queryForList("""
                select a.archive_id, a.metadata_json,
                       (select b.template_id from arc_archive_meta_binding b
                        where b.archive_id=a.archive_id order by b.binding_id desc limit 1) template_id
                from arc_archive a
                where a.del_flag='0' and (%s)
                """.formatted(scope));

        Map<Long, List<String>> requiredCache = new HashMap<>();
        long complete = 0;
        long missing = 0;
        long legacy = 0;
        for (Map<String, Object> row : rows)
        {
            Object templateIdValue = row.get("template_id");
            if (templateIdValue == null)
            {
                legacy++;
                continue;
            }
            long templateId = number(templateIdValue);
            List<String> required = requiredCache.computeIfAbsent(templateId, id -> db.queryForList(
                    "select field_key from arc_meta_field where template_id=? and required=1", String.class, id));
            Map<String, Object> values = parseJson(row.get("metadata_json"));
            boolean hasMissing = required.stream().anyMatch(key ->
            {
                Object value = values.get(key);
                return value == null || String.valueOf(value).isBlank();
            });
            if (hasMissing)
            {
                missing++;
            }
            else
            {
                complete++;
            }
        }

        long denominator = complete + missing;
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("complete", complete);
        result.put("missing", missing);
        result.put("legacy", legacy);
        result.put("denominator", denominator);
        result.put("rate", denominator == 0 ? null : percent(complete, denominator));
        return result;
    }

    private Map<String, Object> logTrend()
    {
        List<String> labels = new ArrayList<>();
        for (int i = 6; i >= 0; i--)
        {
            labels.add(LocalDate.now().minusDays(i).format(DAY));
        }

        List<Map<String, Object>> rows = db.queryForList("""
                select date_format(event_time,'%m-%d') day,
                       sum(case when category='运行异常' then 1 else 0 end) runtime,
                       sum(case when category in ('用户操作','档案业务') and result='失败'
                                 and coalesce(title,'') not like '%权限%'
                                 and coalesce(detail,'') not like '%无权%'
                                 and coalesce(detail,'') not like '%拒绝%' then 1 else 0 end) operation_fail,
                       sum(case when category='用户操作' and result='失败'
                                 and (coalesce(title,'') like '%权限%'
                                      or coalesce(detail,'') like '%无权%'
                                      or coalesce(detail,'') like '%拒绝%') then 1 else 0 end) permission_denied
                from arc_log_view
                where event_time >= date_sub(curdate(), interval 6 day)
                group by day
                """);

        Map<String, Map<String, Object>> byDay = new HashMap<>();
        rows.forEach(row -> byDay.put(String.valueOf(row.get("day")), row));

        List<Long> runtime = new ArrayList<>();
        List<Long> operationFail = new ArrayList<>();
        List<Long> permissionDenied = new ArrayList<>();
        for (String label : labels)
        {
            Map<String, Object> row = byDay.getOrDefault(label, Map.of());
            runtime.add(number(row.get("runtime")));
            operationFail.add(number(row.get("operation_fail")));
            permissionDenied.add(number(row.get("permission_denied")));
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("labels", labels);
        result.put("runtime", runtime);
        result.put("operationFail", operationFail);
        result.put("permissionDenied", permissionDenied);
        result.put("total", runtime.stream().mapToLong(Long::longValue).sum()
                + operationFail.stream().mapToLong(Long::longValue).sum()
                + permissionDenied.stream().mapToLong(Long::longValue).sum());
        return result;
    }

    private Map<String, Object> readingStats(String scope)
    {
        List<String> labels = new ArrayList<>();
        for (int i = 6; i >= 0; i--)
        {
            labels.add(LocalDate.now().minusDays(i).format(DAY));
        }

        List<Map<String, Object>> trendRows = db.queryForList("""
                select date_format(r.create_time,'%%m-%%d') day, r.action, count(*) total
                from arc_reading_use r
                join arc_archive a on a.archive_id=r.archive_id
                where a.del_flag='0' and (%s) and r.create_time >= date_sub(curdate(), interval 6 day)
                group by day, r.action
                """.formatted(scope));

        Map<String, Map<String, Long>> trend = new HashMap<>();
        for (Map<String, Object> row : trendRows)
        {
            trend.computeIfAbsent(String.valueOf(row.get("day")), key -> new HashMap<>())
                    .put(String.valueOf(row.get("action")), number(row.get("total")));
        }

        List<Long> preview = new ArrayList<>();
        List<Long> download = new ArrayList<>();
        List<Long> print = new ArrayList<>();
        for (String label : labels)
        {
            Map<String, Long> row = trend.getOrDefault(label, Map.of());
            preview.add(row.getOrDefault("preview", 0L));
            download.add(row.getOrDefault("download", 0L));
            print.add(row.getOrDefault("print", 0L));
        }

        List<Map<String, Object>> actionRows = db.queryForList("""
                select r.action, r.result, count(*) total
                from arc_reading_use r
                join arc_archive a on a.archive_id=r.archive_id
                where a.del_flag='0' and (%s)
                group by r.action, r.result
                """.formatted(scope));

        Map<String, Map<String, Long>> actions = new LinkedHashMap<>();
        for (Map<String, Object> row : actionRows)
        {
            String action = String.valueOf(row.get("action"));
            String result = String.valueOf(row.get("result"));
            actions.computeIfAbsent(action, key -> new HashMap<>())
                    .merge(result, number(row.get("total")), Long::sum);
        }

        List<Map<String, Object>> actionSeries = new ArrayList<>();
        long success = 0;
        long failure = 0;
        for (String action : List.of("preview", "download", "print"))
        {
            Map<String, Long> values = actions.getOrDefault(action, Map.of());
            long successCount = values.getOrDefault("success", 0L);
            long failureCount = values.getOrDefault("failure", 0L);
            success += successCount;
            failure += failureCount;
            actionSeries.add(Map.of(
                    "name", actionLabel(action),
                    "total", successCount + failureCount,
                    "success", successCount,
                    "failure", failureCount));
        }

        long total = success + failure;
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("labels", labels);
        result.put("preview", preview);
        result.put("download", download);
        result.put("print", print);
        result.put("actions", actionSeries);
        result.put("total", total);
        result.put("success", success);
        result.put("failure", failure);
        result.put("successRate", percent(success, total));
        return result;
    }

    private Map<String, Object> archivingStats(Map<String, Object> archive)
    {
        long archived = number(archive.get("archived"));
        long pending = number(archive.get("pending"));
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("archived", archived);
        result.put("pending", pending);
        result.put("rate", percent(archived, archived + pending));
        return result;
    }

    private Map<String, Object> overdueStats(String scope)
    {
        String where = """
                a.del_flag='0' and a.archive_status='ARCHIVED'
                and a.retention_end_date is not null and a.retention_end_date < curdate()
                and not exists (select 1 from arc_appraisal_opinion o where o.archive_id=a.archive_id)
                and (%s)
                """.formatted(scope);

        long count = count("select count(*) from arc_archive a where " + where);
        List<Map<String, Object>> rows = db.queryForList("""
                select a.archive_code, a.title, a.retention_end_date
                from arc_archive a
                where %s
                order by a.retention_end_date asc
                limit 5
                """.formatted(where));

        List<Map<String, Object>> items = new ArrayList<>();
        for (Map<String, Object> row : rows)
        {
            Object due = row.get("retention_end_date");
            long days = 0;
            if (due != null)
            {
                LocalDate date = LocalDate.parse(String.valueOf(due));
                days = java.time.temporal.ChronoUnit.DAYS.between(date, LocalDate.now());
            }
            items.add(Map.of(
                    "code", String.valueOf(row.get("archive_code")),
                    "title", String.valueOf(row.get("title")),
                    "dueDate", due == null ? "" : String.valueOf(due),
                    "days", days));
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("count", count);
        result.put("items", items);
        return result;
    }

    private Map<String, Object> accountStats()
    {
        List<Map<String, Object>> users = db.queryForList("""
                select u.user_id, u.login_name, u.user_name, u.status, u.dept_id, d.dept_name
                from sys_user u
                left join sys_dept d on d.dept_id=u.dept_id
                where u.del_flag='0' and u.user_id<>1
                """);

        long enabled = 0;
        long disabled = 0;
        long archivist = 0;
        long bound = 0;
        for (Map<String, Object> user : users)
        {
            long userId = number(user.get("user_id"));
            if ("0".equals(String.valueOf(user.get("status"))))
            {
                enabled++;
            }
            else
            {
                disabled++;
            }
            archivist += count("select count(*) from sys_user_role ur join sys_role r on r.role_id=ur.role_id "
                    + "where ur.user_id=? and r.role_key='arc_archivist' and r.del_flag='0'", userId);
            bound += count("select count(*) from wx_binding where user_id=? and status=1", userId);
        }

        List<Map<String, Object>> roleRows = db.queryForList("""
                select r.role_name name, count(distinct ur.user_id) value
                from sys_role r
                left join sys_user_role ur on ur.role_id=r.role_id
                left join sys_user u on u.user_id=ur.user_id and u.del_flag='0' and u.user_id<>1
                where r.del_flag='0' and u.user_id is not null
                group by r.role_id, r.role_name
                order by value desc, r.role_id asc
                """);

        List<Map<String, Object>> deptRows = db.queryForList("""
                select coalesce(d.dept_name,'未分配部门') name, count(*) value
                from sys_user u
                left join sys_dept d on d.dept_id=u.dept_id
                where u.del_flag='0' and u.user_id<>1
                group by coalesce(d.dept_name,'未分配部门')
                order by value desc
                limit 5
                """);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("total", (long) users.size());
        result.put("enabled", enabled);
        result.put("disabled", disabled);
        result.put("archivist", archivist);
        result.put("bound", bound);
        result.put("roles", roleRows);
        result.put("departments", deptRows);
        return result;
    }

    private Map<String, Object> borrowStats(String scope)
    {
        List<Map<String, Object>> rows = db.queryForList("""
                select b.borrow_status status, count(*) total
                from arc_borrow b
                join arc_archive a on a.archive_id=b.archive_id
                where a.del_flag='0' and (%s)
                group by b.borrow_status
                """.formatted(scope));

        List<Map<String, Object>> series = new ArrayList<>();
        long total = 0;
        long pending = 0;
        long lent = 0;
        for (Map<String, Object> row : rows)
        {
            long value = number(row.get("total"));
            String status = String.valueOf(row.get("status"));
            total += value;
            if ("PENDING".equals(status))
            {
                pending = value;
            }
            if ("LENT".equals(status))
            {
                lent = value;
            }
            series.add(Map.of(
                    "name", BORROW_STATUS.getOrDefault(status, status),
                    "value", value));
        }

        long overdue = count("""
                select count(*) from arc_borrow b
                join arc_archive a on a.archive_id=b.archive_id
                where a.del_flag='0' and b.borrow_status='LENT' and b.end_date < curdate() and (%s)
                """.formatted(scope));

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("total", total);
        result.put("pending", pending);
        result.put("lent", lent);
        result.put("overdue", overdue);
        result.put("series", series);
        return result;
    }

    private Map<String, Object> parseJson(Object value)
    {
        if (value == null)
        {
            return Map.of();
        }
        try
        {
            Map<String, Object> parsed = JSON.parseObject(String.valueOf(value));
            return parsed == null ? Map.of() : parsed;
        }
        catch (Exception ignored)
        {
            return Map.of();
        }
    }

    private String actionLabel(String action)
    {
        return switch (action)
        {
            case "preview" -> "预览";
            case "download" -> "下载";
            case "print" -> "打印";
            default -> action;
        };
    }

    private long count(String sql, Object... args)
    {
        Long value = db.queryForObject(sql, Long.class, args);
        return value == null ? 0L : value;
    }

    private long number(Object value)
    {
        return value instanceof Number number ? number.longValue() : 0L;
    }

    private double percent(long value, long total)
    {
        return total <= 0 ? 0D : Math.round(value * 1000D / total) / 10D;
    }
}
