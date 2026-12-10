package com.ruoyi.system.service;

import com.alibaba.fastjson2.JSON;
import com.ruoyi.common.core.domain.entity.SysUser;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.common.utils.ShiroUtils;
import com.ruoyi.system.domain.ArchiveGrant;
import com.ruoyi.system.domain.ArchiveGrant.Node;
import com.ruoyi.system.domain.ArchiveQuery;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.LongPredicate;
import java.util.function.Supplier;
import java.util.stream.Collectors;

@Service
public class ArchivePermissionService {

    private static final String USER = "arc_user";
    private static final String ARCHIVIST = "arc_archivist";
    private static final String SYSTEM = "arc_system";
    private static final String AUDITOR = "arc_auditor";
    private static final String REQUEST_CACHE_KEY = ArchivePermissionService.class.getName() + ".CACHE";
    private static final String GRANT_COLUMNS = """
            grant_id,subject_type,subject_id,
            dept_mode,dept_rules,category_mode,category_rules,
            max_secret_level,actions,title_only,no_download,no_print,
            valid_from,valid_until,status,revoke_reason
            """;

    private record CategoryPath(long id, String path) { }

    private static final class UserSnapshot {
        Actor actor;
        List<ArchiveGrant> activeGrants;
        Set<String> perms;
        final Map<Action, String> scopes = new EnumMap<>(Action.class);
    }

    private static final class RequestCache {
        final Map<Long, UserSnapshot> users = new HashMap<>();
        Integer lowestSecretLevel;
        List<CategoryPath> categoryPaths;

        UserSnapshot user(long userId) {
            return users.computeIfAbsent(userId, ignored -> new UserSnapshot());
        }
    }

    private final JdbcTemplate db;

    private final ThreadLocal<Long> mobileUser = new ThreadLocal<>();

    public ArchivePermissionService(JdbcTemplate db) {
        this.db = db;
    }

    //定义档案操作及其对应的若依功能权限。
    public enum Action {
        TITLE("archiveSearch", "archiveQuery"),//仅查看档案题名等目录信息
        VIEW("archiveView"),//查看档案详情
        PREVIEW("archiveFilePreview"),//在线预览附件
        DOWNLOAD("archiveFileDownload"),
        PRINT("archivePrint", "archiveFilePrint"),
        EXPORT("archiveExport"),//导出档案数据
        CREATE("archiveAdd"),//新建草稿
        EDIT("archiveEdit"),//编辑草稿
        SUBMIT("archiveSubmit"),
        CANCEL("archiveDelete"),//撤销删除自己的草稿
        REVIEW("archiveArchivingQuery"),//审核档案
        ARCHIVE("archiveArchivingSubmit"),//归档
        RETURN("archiveArchivingReturn"),//退回补正
        OCR("archiveOcrRead", "archiveOcrSubmit", "archiveOcrCorrect", "archiveOcrExport");//OCR使用，兼容旧菜单

        private final List<String> perms;

        Action(String... perms) {
            this.perms = List.of(perms);
        }
    }

    public record PermissionRole(long id, String name, String roleKey) { }

    public record PermissionAction(String code, String name) { }

    public record RoleActionAssignment(long roleId, String action) { }

    public record RolePermissionMatrix(
            List<PermissionRole> roles,
            List<PermissionAction> actions,
            List<RoleActionAssignment> checked,
            boolean editable,
            List<Long> editableRoleIds,
            long actorId) { }

    //保存当前权限判断的变量
    public record Actor(
            long id,
            String name,
            Long dept,
            int secret,
            Set<String> roles
    ) {
        //若依内置超级管理员，以固定用户ID识别
        public boolean isAdmin() {
            return id == 1L;
        }

        public boolean has(String role) {
            return roles.contains(role);
        }
    }

    //查询结果-> ArchiveGrant 对象
    private static final RowMapper<ArchiveGrant> GRANT = (r, n) ->
            new ArchiveGrant(
                    r.getLong("grant_id"),
                    r.getString("subject_type"),
                    r.getLong("subject_id"),
                    r.getString("dept_mode"),
                    JSON.parseArray(r.getString("dept_rules"), Node.class),
                    r.getString("category_mode"),
                    JSON.parseArray(r.getString("category_rules"), Node.class),
                    r.getInt("max_secret_level"),
                    new HashSet<>(JSON.parseArray(
                            r.getString("actions"), String.class)),
                    r.getBoolean("title_only"),
                    r.getBoolean("no_download"),
                    r.getBoolean("no_print"),
                    time(r, "valid_from"),
                    time(r, "valid_until"),
                    r.getString("status"),
                    r.getString("revoke_reason")
            );

    private RequestCache requestCache() {
        RequestAttributes attrs = RequestContextHolder.getRequestAttributes();
        if (attrs == null) {
            return null;
        }
        Object existing = attrs.getAttribute(REQUEST_CACHE_KEY, RequestAttributes.SCOPE_REQUEST);
        if (existing instanceof RequestCache cache) {
            return cache;
        }
        RequestCache created = new RequestCache();
        attrs.setAttribute(REQUEST_CACHE_KEY, created, RequestAttributes.SCOPE_REQUEST);
        return created;
    }

    private void clearRequestCache() {
        RequestAttributes attrs = RequestContextHolder.getRequestAttributes();
        if (attrs != null) {
            attrs.removeAttribute(REQUEST_CACHE_KEY, RequestAttributes.SCOPE_REQUEST);
        }
    }

    private long currentUserId() {
        Long id = mobileUser.get();

        if (id == null) {
            SysUser user = ShiroUtils.getSysUser();
            check(user != null, "请先登录");
            id = user.getUserId();
        }
        return id;
    }

    //数据库->可信身份对象。
    public Actor actor() {
        long id = currentUserId();
        RequestCache cache = requestCache();
        UserSnapshot snapshot = cache == null ? null : cache.user(id);
        if (snapshot != null && snapshot.actor != null) {
            return snapshot.actor;
        }

        List<Map<String, Object>> rows = db.queryForList("""
                select user_id,login_name,dept_id,arc_secret_level
                from sys_user
                where user_id=? and status='0' and del_flag='0'
                """, id);

        check(!rows.isEmpty(), "账号不存在");
        Map<String, Object> row = rows.get(0);

        Set<String> roles = new HashSet<>(db.queryForList("""
                select r.role_key
                from sys_user_role ur
                join sys_role r on r.role_id=ur.role_id
                where ur.user_id=? and r.status='0' and r.del_flag='0'
                """, String.class, id));

        Object dept = row.get("dept_id");
        String level = String.valueOf(row.get("arc_secret_level"));
        int secret = level.matches("\\d{1,3}")
                ? Integer.parseInt(level) : -1;

        //系统管理员和审计员统一核定为密级3
        if (roles.contains(SYSTEM) || roles.contains(AUDITOR)) secret = 3;
        Actor current = new Actor(id, String.valueOf(row.get("login_name")),
                dept == null ? null : ((Number) dept).longValue(), secret, roles);
        //普通用户默认上限为1，更高密级沿用账号核定值或有效授权
        if (roles.contains(USER) && !roles.contains(SYSTEM) && !roles.contains(AUDITOR)) {
            secret = Math.max(1, secret);
            for (ArchiveGrant grant : active(current)) {
                secret = Math.max(secret, grant.maxSecret());
            }
        }
        Actor resolved = new Actor(current.id(), current.name(), current.dept(),
                id == 1L ? Integer.MAX_VALUE : secret, roles);
        if (snapshot != null) {
            snapshot.actor = resolved;
        }
        return resolved;
    }

    //在当前请求中临时指定用户，小程序用
    public <T> T withUser(long userId, Supplier<T> work) {
        mobileUser.set(userId);
        try {
            return work.get();
        } finally {
            mobileUser.remove();
        }
    }

    //检查功能权限，只返回是否允许。
    public boolean hasFunction(String perm) {
        return hasFunction(actor(), perm);
    }

    //检查功能权限，抛异常。
    public void requireFunction(String perm) {
        check(hasFunction(perm), "无权执行此操作");
    }

    //检查用户是否拥有对应功能
    private boolean hasFunction(Actor a, String perm) {
        if (a.isAdmin()) return true;
        if (perm == null) return false;
        return userPerms(a.id()).contains(perm);
    }

    private Set<String> userPerms(long userId) {
        RequestCache cache = requestCache();
        UserSnapshot snapshot = cache == null ? null : cache.user(userId);
        if (snapshot != null && snapshot.perms != null) {
            return snapshot.perms;
        }
        List<String> rows = db.queryForList("""
                select distinct m.perms
                from sys_user_role ur
                join sys_role r on r.role_id=ur.role_id
                join sys_role_menu rm on rm.role_id=r.role_id
                join sys_menu m on m.menu_id=rm.menu_id
                where ur.user_id=? and r.status='0' and r.del_flag='0'
                  and m.perms is not null and m.perms<>''
                """, String.class, userId);
        Set<String> perms = new HashSet<>(rows);
        if (snapshot != null) {
            snapshot.perms = perms;
        }
        return perms;
    }

    //控制权限管理页面：管理员可维护，审计员只读。
    public void desk(boolean write) {
        Actor a = actor();
        if (a.isAdmin()) return;
        check(a.has(SYSTEM) || (!write && a.has(AUDITOR)),
                "无权限");

        if (write) {
            check(!a.has(AUDITOR), "无权限");
            requireFunction("arc:permission:manage");
        } else {
            requireFunction("arc:permission:view");
        }
    }

    //账号、角色和权限配置保护。
    //只允许维护自定义角色，禁止修改核心角色
    public void protectRoleChange(Long roleId, String roleKey) {
        Actor a = actor();
        if (a.isAdmin()) return;
        String oldKey = roleId == null ? null : db.queryForObject(
                "select role_key from sys_role where role_id=?", String.class, roleId);
        check(a.has(SYSTEM) && hasFunction(a, "arc:permission:manage"), "无权限");
        boolean core = isCoreRole(oldKey) || isCoreRole(roleKey);
        if (core) {
            throw new ServiceException("无权限");
        }
    }

    //保护用户角色变更，防止核心角色和审计职责被越权调整。
    public void protectUserChange(Long userId, Long[] roleIds) {
        Actor a = actor();
        if (a.isAdmin()) return;
        List<String> oldKeys = userId == null ? List.of() : db.queryForList("""
                select r.role_key from sys_user_role ur join sys_role r on r.role_id=ur.role_id
                where ur.user_id=?
                """, String.class, userId);
        List<String> newKeys = roleIds == null || roleIds.length == 0 ? List.of() : db.queryForList("""
                select role_key from sys_role where role_id in (%s)
                """.formatted(String.join(",", java.util.Collections.nCopies(roleIds.length, "?"))),
                String.class, (Object[]) roleIds);
        if (newKeys.contains(SYSTEM) && !oldKeys.contains(SYSTEM)) {
            throw new ServiceException("无权限");
        }
        if (newKeys.contains("admin") && !oldKeys.contains("admin")) {
            throw new ServiceException("无权限");
        }
        if (oldKeys.contains(SYSTEM) || oldKeys.contains("admin") || Long.valueOf(1L).equals(userId)) {
            throw new ServiceException("无权限");
        }
        if (oldKeys.contains(AUDITOR) || newKeys.contains(AUDITOR)) {
            throw new ServiceException("无权限");
        }
        check(a.has(SYSTEM) && !a.has(AUDITOR) && hasFunction(a, "arc:permission:manage"), "无权限");
        if (a.id() == (userId == null ? -1L : userId)
                && newKeys.stream().anyMatch(k -> USER.equals(k) || ARCHIVIST.equals(k))) {
            throw new ServiceException("无权限");
        }
    }

    //保护用户资料变更
    public void protectProfileChange(Long userId) {
        Actor a = actor();
        if (a.isAdmin()) return;
        if (a.id() != userId) {
            protectUserSensitive(userId);
            return;
        }
        List<String> keys = db.queryForList("select r.role_key from sys_user_role ur "
                + "join sys_role r on r.role_id=ur.role_id where ur.user_id=?", String.class, userId);
        check(!keys.contains(AUDITOR) && !keys.contains(SYSTEM) && !keys.contains("admin"),
                "无权限");
    }

    //保护密码修改
    public void protectSelfPasswordChange(Long userId) {
        Actor a = actor();
        check(a.id() == userId, "无权限");
        if (a.isAdmin()) return;
        List<String> keys = db.queryForList("select r.role_key from sys_user_role ur "
                + "join sys_role r on r.role_id=ur.role_id where ur.user_id=?", String.class, userId);
        if (keys.contains(AUDITOR) || keys.contains(SYSTEM) || keys.contains("admin"))
            throw new ServiceException("无权限");
    }

    //保护密码重置等敏感信息变更
    public void protectUserSensitive(Long userId) {
        if (actor().isAdmin()) return;
        List<String> keys = db.queryForList("""
                select r.role_key from sys_user_role ur join sys_role r on r.role_id=ur.role_id
                where ur.user_id=?
                """, String.class, userId);
        if (keys.contains(AUDITOR) || keys.contains(SYSTEM) || keys.contains("admin") || Long.valueOf(1L).equals(userId)) {
            throw new ServiceException("无权限");
        }
        if (keys.stream().anyMatch(this::isCoreRole)) {
            Actor a = actor();
            check(a.has(SYSTEM) && hasFunction(a, "arc:permission:manage"), "无权限");
        }
    }

    //保护角色成员增删
    public void protectRoleMembership(Long userId, Long roleId) {
        if (actor().isAdmin()) return;
        String key = db.queryForObject("select role_key from sys_role where role_id=?", String.class, roleId);
        if (AUDITOR.equals(key) || SYSTEM.equals(key) || "admin".equals(key)) {
            throw new ServiceException("无权限");
        }
        protectUserChange(userId, new Long[]{roleId});
    }

    //识别核心角色
    private boolean isCoreRole(String key) {
        return USER.equals(key) || ARCHIVIST.equals(key) || SYSTEM.equals(key)
                || AUDITOR.equals(key) || "admin".equals(key);
    }

    //禁止转授日志菜单并限制其它菜单的授权范围
    public void protectRoleMenus(Long[] menuIds) {
        if (menuIds != null) {
            for (Long id : menuIds) {
                check(count("select count(*) from sys_menu where menu_id=? and perms='archive:log:view'", id) == 0,
                        "日志权限由固定岗位决定，不能单独授权");
            }
        }
        if (actor().isAdmin()) return;
        desk(true);
        if (menuIds == null) throw new ServiceException("无权限");
        for (Long id : menuIds) {
            check(id != null && count("select count(*) from sys_role_menu rm join sys_user_role ur on ur.role_id=rm.role_id "
                    + "join sys_role r on r.role_id=ur.role_id where ur.user_id=? and rm.menu_id=? "
                    + "and r.status='0' and r.del_flag='0'", actor().id(), id) > 0, "无权限");
            check(count("select count(*) from sys_menu where menu_id=? and perms like 'arc:permission:%'", id) == 0,
                    "无权限");
        }
    }

    //生成档案分页查询的
    public void query(ArchiveQuery q, Action action) {
        query(q, action, false);
    }

    //生成附件范围，并处理导出限制
    public void query(ArchiveQuery q, Action action, boolean export) {
        Actor a = actor();
        if (export) {
            requireFunction(action == Action.PRINT ? "archivePrint" : "archiveExport");
        }

        //覆盖客户端同名参数
        q.getParams().remove("visibleScope");
        q.getParams().remove("previewScope");
        q.getParams().remove("fullScope");
        q.getParams().remove("fullMatchesVisible");

        String visible;
        String full;
        String preview;
        if (a.isAdmin()) {
            visible = "1=1";
            full = "1=1";
            preview = "1=1";
        } else {
            String base = scope(a, action);
            String view = scope(a, Action.VIEW);
            visible = !export && action == Action.TITLE
                    ? orScope(base, view)
                    : export
                    ? andScope(andScope(base, scope(a, Action.EXPORT)), view)
                    : base;
            full = export ? visible
                    : action == Action.REVIEW ? visible
                    : action == Action.TITLE ? view
                    : andScope(visible, view);
            preview = andScope(visible, scope(a, Action.PREVIEW));
        }
        q.getParams().put("visibleScope", visible);
        q.getParams().put("fullScope", full);
        q.getParams().put("previewScope", preview);
        q.getParams().put("fullMatchesVisible", "1=1".equals(full) || full.equals(visible));

        //debug：兼容若依旧字段
        q.setAdmin(false);
        q.setOwnerName(a.name());
        q.setAllowedCategoryIds(null);
        q.setMaxSecretLevel(a.secret());
    }

    private static String orScope(String left, String right) {
        if (left.equals(right)) return left;
        if ("1=1".equals(left) || "1=1".equals(right)) return "1=1";
        if ("1=0".equals(left)) return right;
        if ("1=0".equals(right)) return left;
        return "(" + left + ") or (" + right + ")";
    }

    private static String andScope(String left, String right) {
        if (left.equals(right)) return left;
        if ("1=0".equals(left) || "1=0".equals(right)) return "1=0";
        if ("1=1".equals(left)) return right;
        if ("1=1".equals(right)) return left;
        return "(" + left + ") and (" + right + ")";
    }

    private int lowestSecretLevel() {
        RequestCache cache = requestCache();
        if (cache != null && cache.lowestSecretLevel != null) {
            return cache.lowestSecretLevel;
        }
        int lowest = db.queryForList("select dict_value from sys_dict_data "
                + "where dict_type='arc_secret_level' and status='0'", String.class).stream()
                .filter(v -> v.matches("\\d{1,3}"))
                .mapToInt(Integer::parseInt).min().orElse(-1);
        if (cache != null) {
            cache.lowestSecretLevel = lowest;
        }
        return lowest;
    }

    public LongPredicate allowedCategoryPredicate(Action action) {
        if (action == null) return id -> false;
        Actor a = actor();
        if (a.isAdmin()) {
            Set<Long> activeIds = new HashSet<>(db.queryForList(
                    "select category_id from arc_category where status=0", Long.class));
            return activeIds::contains;
        }
        if (action != Action.CREATE && action != Action.EDIT) {
            String visible = action == Action.TITLE
                    ? orScope(scope(a, Action.TITLE), scope(a, Action.VIEW))
                    : scope(a, action);
            if ("1=0".equals(visible)) {
                return id -> false;
            }
            Set<Long> ids = new HashSet<>(db.queryForList(
                    "select distinct a.category_id from arc_archive a where a.del_flag='0' and ("
                            + visible + ")", Long.class));
            return ids::contains;
        }
        int lowest = lowestSecretLevel();
        if (lowest < 0) return id -> false;
        String scopeSql = scope(a, action);
        if ("1=0".equals(scopeSql)) {
            return id -> false;
        }
        if (!scopeSql.contains("category_id")) {
            try {
                target(a.dept(), 0L, lowest, action);
                return id -> true;
            } catch (ServiceException denied) {
                return id -> false;
            }
        }
        return id -> allowedCategory(id, action);
    }

    //检查档案分类是否可用于当前操作
    public boolean allowedCategory(long categoryId, Action action) {
        if (action == null) return false;
        Actor a = actor();
        if (a.isAdmin()) return count("select count(*) from arc_category where category_id=? and status=0", categoryId) > 0;
        if (action != Action.CREATE && action != Action.EDIT) {
            String visible = action == Action.TITLE
                    ? orScope(scope(a, Action.TITLE), scope(a, Action.VIEW))
                    : scope(a, action);
            if ("1=0".equals(visible)) return false;
            return count("select count(*) from arc_archive a where a.del_flag='0' and a.category_id=? and ("
                    + visible + ")", categoryId) > 0;
        }
        int lowest = lowestSecretLevel();
        if (lowest < 0) return false;
        try {
            target(a.dept(), categoryId, lowest, action);
            return true;
        } catch (ServiceException denied) {
            return false;
        }
    }

    //判断单条档案是否允许操作
    public boolean allowed(long id, Action action) {
        Actor a = actor();
        if (action == null) return false;
        Integer count = db.queryForObject(
                "select count(*) from arc_archive a "
                        + "where a.archive_id=? and a.del_flag='0' and ("
                        + scope(a, action) + ")",
                Integer.class, id
        );
        return count != null && count > 0;
    }

    //校验单条档案操作权限
    public void require(long id, Action action) {
        check(allowed(id, action), "档案不存在或无权操作");
    }

    //检查目标部门、分类和密级
    public void target(Long dept, Long category, Integer secret, Action action) {
        Actor a = actor();
        check(action != null, "档案操作无效");
        check(dept != null && category != null && secret != null,
                "档案范围不完整");

        String sql = """
                select count(*) from (
                    select ? dept_id,? category_id,? secret_level,
                           ? creator_user_id,'DRAFT' archive_status
                ) a where (
                """ + scope(a, action) + ")";

        Integer count = db.queryForObject(
                sql, Integer.class, dept, category, secret, a.id());

        check(count != null && count > 0, "无权设置此档案范围");
    }

    //记录身份变更快照
    public void recordIdentityChange(long userId, String event, Object before) {
        history(null, event, before, identitySnapshot(userId), "");
    }

    //读取用户身份快照
    public Map<String, Object> identitySnapshot(long userId) {
        List<Map<String, Object>> users = db.queryForList("select user_id,dept_id,status,del_flag,arc_secret_level from sys_user where user_id=?", userId);
        return Map.of("user", users, "roles", db.queryForList("select role_id from sys_user_role where user_id=? order by role_id", Long.class, userId));
    }

    //生成档案操作范围
    //SQL条件仅使用内部枚举和数值ID
    private String scope(Actor a, Action action) {
        if (a.isAdmin()) return "1=1";
        RequestCache cache = requestCache();
        UserSnapshot snapshot = cache == null ? null : cache.user(a.id());
        if (snapshot != null) {
            String cached = snapshot.scopes.get(action);
            if (cached != null) {
                return cached;
            }
        }
        String resolved = computeScope(a, action);
        if (snapshot != null) {
            snapshot.scopes.put(action, resolved);
        }
        return resolved;
    }

    private String computeScope(Actor a, Action action) {
        if (action == Action.OCR) return ocrScope(a);
        if (!can(a, action)) return "1=0";
        //档案管理员办理他人已提交档案时不限制密级和授权范围
        if (a.has(ARCHIVIST) && Set.of(Action.REVIEW, Action.ARCHIVE, Action.RETURN).contains(action)) {
            return "a.creator_user_id is not null and a.creator_user_id<>" + a.id()
                    + " and a.archive_status='SUBMITTED'";
        }
        if (a.secret() < 0) return "1=0";
        //创建和本人草稿操作统一使用有效密级上限
        if (action == Action.CREATE) return "a.secret_level<=" + a.secret();
        if (Set.of(Action.EDIT, Action.SUBMIT, Action.CANCEL).contains(action)) {
            return "a.creator_user_id=" + a.id() + " and a.archive_status='DRAFT'"
                    + " and a.secret_level<=" + a.secret();
        }

        boolean reader = Set.of(Action.TITLE, Action.VIEW, Action.PREVIEW, Action.OCR).contains(action);
        boolean staff = a.has(ARCHIVIST) || a.has(SYSTEM) || a.has(AUDITOR);
        if (reader) {
            String own = "a.creator_user_id=" + a.id();
            if (staff) return "a.secret_level<=" + a.secret();
            List<String> shared = new ArrayList<>();
            for (ArchiveGrant g : active(a)) {
                boolean permitted = action == Action.TITLE
                        ? g.actions().contains("TITLE") || g.actions().contains("VIEW")
                        : g.actions().contains(action.name());
                permitted &= !g.titleOnly() || action == Action.TITLE;
                if (permitted) shared.add(range(g));
            }
            String visible = "a.secret_level<=" + a.secret() + " and (" + own + " or "
                    + join(shared, " or ", "1=0") + ")";
            return visible;
        }

        List<String> allow = new ArrayList<>();

        for (ArchiveGrant g : active(a)) {
            boolean permitted = action == Action.TITLE
                    ? g.actions().stream().anyMatch(name -> !name.startsWith("OCR"))
                    : g.actions().contains(action.name());
            permitted &= !g.titleOnly() || action == Action.TITLE;
            permitted &= !g.noDownload() || !Set.of(Action.DOWNLOAD, Action.EXPORT).contains(action);
            permitted &= !g.noPrint() || action != Action.PRINT;

            if (permitted) {
                allow.add(range(g));
            }
        }

        String result = "(" + join(allow, " or ", "1=0") + ")"
                + " and a.secret_level<=" + a.secret();


        if (Set.of(Action.EDIT, Action.SUBMIT, Action.CANCEL).contains(action)) {
            result += " and a.creator_user_id=" + a.id()
                    + " and a.archive_status='DRAFT'";
        }

        if (Set.of(Action.REVIEW, Action.ARCHIVE, Action.RETURN)
                .contains(action)) {
            result += " and a.creator_user_id is not null"
                    + " and a.creator_user_id<>" + a.id()
                    + " and a.archive_status='SUBMITTED'";
        }

        return result;
    }

    //旧OCR动作统一作为使用权限，保留其他授权不变
    public static Set<String> normalizeActions(Set<String> actions) {
        if (actions == null) return Set.of();
        return actions.stream().map(name -> name != null && Set.of("OCR_READ", "OCR_SUBMIT", "OCR_CORRECT", "OCR_EXPORT").contains(name)
                ? "OCR" : name).collect(Collectors.toSet());
    }

    //OCR角色权限用于本人或业务岗位档案，组授权只在该条授权范围内生效
    private String ocrScope(Actor a) {
        if (a.secret() < 0 || !(a.has(USER) || a.has(ARCHIVIST) || a.has(SYSTEM) || a.has(AUDITOR))) return "1=0";
        List<String> allow = new ArrayList<>();
        if (Action.OCR.perms.stream().anyMatch(p -> hasFunction(a, p))) {
            boolean staff = a.has(ARCHIVIST) || a.has(SYSTEM) || a.has(AUDITOR);
            allow.add(staff ? "1=1" : "a.creator_user_id=" + a.id());
        }
        for (ArchiveGrant grant : active(a)) {
            if (!grant.titleOnly() && normalizeActions(grant.actions()).contains("OCR")) allow.add(range(grant));
        }
        return "a.secret_level<=" + a.secret() + " and (" + join(allow, " or ", "1=0") + ")";
    }

    //修改OCR结果由档案管理员办理，管理和审计岗位保持只读
    public boolean canManageOcr(long archiveId) {
        Actor current = actor();
        return (current.isAdmin() || (current.has(ARCHIVIST) && !current.has(SYSTEM) && !current.has(AUDITOR)))
                && allowed(archiveId, Action.OCR);
    }

    //在服务写入前核验OCR使用范围及办理岗位
    public void requireOcrManage(long archiveId) {
        check(canManageOcr(archiveId), "无权发起识别或修改OCR结果");
    }

    //检查岗位职责和功能权限
    private boolean can(Actor a, Action action) {
        if (a.isAdmin()) return true;
        if (a.has(SYSTEM) || a.has(AUDITOR)) {
            //管理和审计岗位只允许读取，仍须具备功能权限、范围授权及核定密级
            return Set.of(Action.TITLE, Action.VIEW, Action.PREVIEW, Action.OCR).contains(action)
                    && action.perms.stream().anyMatch(p -> hasFunction(a, p));
        }

        boolean business = a.has(USER) || a.has(ARCHIVIST);
        if (!business) {
            return false;
        }

        if (Set.of(Action.REVIEW, Action.ARCHIVE, Action.RETURN).contains(action) && !a.has(ARCHIVIST)) {
            return false;
        }

        return action.perms.stream().anyMatch(p -> hasFunction(a, p));
    }

    public RolePermissionMatrix rolePermissionMatrix() {
        desk(false);
        Actor current = actor();
        boolean editable = current.isAdmin() || (current.has(SYSTEM) && !current.has(AUDITOR));
        List<PermissionRole> roles = db.query("""
                select role_id,role_name,role_key from sys_role
                where del_flag='0' and status='0' and role_key<>'admin' order by role_sort,role_id
                """, (row, index) -> new PermissionRole(
                row.getLong("role_id"), row.getString("role_name"), row.getString("role_key")));
        List<PermissionAction> actions = Arrays.stream(Action.values())
                .map(action -> new PermissionAction(action.name(), actionLabel(action)))
                .toList();
        List<String> permissions = Arrays.stream(Action.values())
                .flatMap(action -> action.perms.stream())
                .distinct()
                .toList();
        List<RoleActionAssignment> checked = db.query("""
                select distinct r.role_id,m.perms from sys_role r
                join sys_role_menu rm on rm.role_id=r.role_id
                join sys_menu m on m.menu_id=rm.menu_id
                where r.del_flag='0' and r.status='0' and m.perms in (%s)
                """.formatted(placeholders(permissions.size())),
                (row, index) -> new RoleActionAssignment(
                        row.getLong("role_id"), actionForPermission(row.getString("perms"))),
                permissions.toArray());
        List<Long> editableRoleIds = editable
                ? roles.stream()
                        .filter(role -> current.isAdmin()
                                || USER.equals(role.roleKey()) || ARCHIVIST.equals(role.roleKey()))
                        .map(PermissionRole::id)
                        .toList()
                : List.of();
        return new RolePermissionMatrix(roles, actions, checked.stream().distinct().toList(), editable, editableRoleIds, current.id());
    }

    private String actionForPermission(String permission) {
        for (Action action : Action.values()) {
            if (action.perms.contains(permission)) return action.name();
        }
        return null;
    }

    @Transactional
    public void updateRolePermissionMatrix(long roleId, Set<String> requested) {
        desk(true);
        Actor current = actor();
        boolean admin = current.isAdmin();
        check(admin || (current.has(SYSTEM) && !current.has(AUDITOR)), "无权限");
        check(requested != null, "权限数据无效");
        Set<String> normalized = normalizeActions(requested);

        String roleKey = db.query("""
                select role_key from sys_role
                where role_id=? and status='0' and del_flag='0' for update
                """, row -> row.next() ? row.getString(1) : null, roleId);
        check(roleKey != null && !"admin".equals(roleKey), "角色不存在或不可调整");
        if (!admin) {
            check(USER.equals(roleKey) || ARCHIVIST.equals(roleKey),
                    "系统管理员只能调整档案管理员和普通用户权限");
        }

        Set<String> validActions = Arrays.stream(Action.values())
                .map(Enum::name)
                .collect(Collectors.toSet());
        check(validActions.containsAll(normalized), "包含无效档案权限");

        List<String> permissions = Arrays.stream(Action.values())
                .flatMap(action -> action.perms.stream())
                .distinct()
                .toList();
        List<String> selectedPermissions = Arrays.stream(Action.values())
                .filter(action -> normalized.contains(action.name()))
                .flatMap(action -> action == Action.OCR ? action.perms.stream().limit(1) : action.perms.stream())
                .distinct()
                .toList();
        String allPlaceholders = placeholders(permissions.size());
        Set<String> before = new HashSet<>(db.queryForList("""
                select m.perms from sys_role_menu rm
                join sys_menu m on m.menu_id=rm.menu_id
                where rm.role_id=? and m.perms in (%s)
                """.formatted(allPlaceholders), String.class, prepend(roleId, permissions.toArray())));

        db.update("""
                delete rm from sys_role_menu rm
                join sys_menu m on m.menu_id=rm.menu_id
                where rm.role_id=? and m.perms in (%s)
                """.formatted(allPlaceholders), prepend(roleId, permissions.toArray()));
        if (!selectedPermissions.isEmpty()) {
            String selectedPlaceholders = placeholders(selectedPermissions.size());
            db.update("""
                    insert into sys_role_menu(role_id,menu_id)
                    select ?,m.menu_id from sys_menu m
                    where m.perms in (%s)
                    """.formatted(selectedPlaceholders), prepend(roleId, selectedPermissions.toArray()));
        }
        clearRequestCache();

        history(null, "ROLE_PERMISSION_MATRIX", Map.of("roleId", roleId, "permissions", before),
                Map.of("roleId", roleId, "permissions", Set.copyOf(selectedPermissions)), "档案角色权限矩阵调整");
    }

    private String placeholders(int count) {
        return String.join(",", java.util.Collections.nCopies(count, "?"));
    }

    private Object[] prepend(long first, Object[] values) {
        Object[] result = new Object[values.length + 1];
        result[0] = first;
        System.arraycopy(values, 0, result, 1, values.length);
        return result;
    }

    private String actionLabel(Action action) {
        return switch (action) {
            case TITLE -> "查看目录";
            case VIEW -> "查看详情";
            case PREVIEW -> "在线预览";
            case DOWNLOAD -> "下载";
            case PRINT -> "打印";
            case EXPORT -> "导出";
            case CREATE -> "新建";
            case EDIT -> "编辑";
            case SUBMIT -> "提交";
            case CANCEL -> "撤销草稿";
            case REVIEW -> "审查";
            case ARCHIVE -> "归档";
            case RETURN -> "退回补正";
            case OCR -> "OCR使用";
        };
    }

    //读取用户、角色和用户组的有效授权
    private List<ArchiveGrant> active(Actor a) {
        return active(a.id());
    }

    private List<ArchiveGrant> active(long userId) {
        RequestCache cache = requestCache();
        UserSnapshot snapshot = cache == null ? null : cache.user(userId);
        if (snapshot != null && snapshot.activeGrants != null) {
            return snapshot.activeGrants;
        }
        List<ArchiveGrant> grants = db.query(
                "select " + GRANT_COLUMNS + """
                 from arc_permission_grant g
                 where g.status='0'
                   and (g.valid_from is null or g.valid_from<=now())
                   and (g.valid_until is null or g.valid_until>now())
                   and (
                     (g.subject_type='USER' and g.subject_id=?)
                     or (
                       g.subject_type='ROLE' and exists(
                         select 1 from sys_user_role ur
                         join sys_role r on r.role_id=ur.role_id
                         where ur.user_id=? and r.role_id=g.subject_id
                           and r.status='0' and r.del_flag='0'
                       )
                     )
                     or (
                       g.subject_type='GROUP' and exists(
                         select 1 from arc_user_group_member gm
                         join arc_user_group ug on ug.group_id=gm.group_id
                         where gm.user_id=? and gm.group_id=g.subject_id
                           and ug.status='0'
                       )
                     )
                   )
                """, GRANT, userId, userId, userId);
        if (snapshot != null) {
            snapshot.activeGrants = grants;
        }
        return grants;
    }

    private List<CategoryPath> categoryPaths() {
        RequestCache cache = requestCache();
        if (cache != null && cache.categoryPaths != null) {
            return cache.categoryPaths;
        }
        List<CategoryPath> rows = db.query(
                "select category_id,category_path from arc_category",
                (rs, index) -> new CategoryPath(rs.getLong("category_id"), rs.getString("category_path")));
        if (cache != null) {
            cache.categoryPaths = rows;
        }
        return rows;
    }

    //合并单条授权的部门、分类和密级条件
    private String range(ArchiveGrant g) {
        return "(" + nodes(g.categoryMode(), g.categories(), false)
                + " and a.secret_level<=" + g.maxSecret() + ")";
    }

    //生成节点范围条件，可包含下级节点
    private String nodes(String mode, List<Node> nodes, boolean dept) {
        if ("ALL".equals(mode)) {
            return "1=1";
        }
        if (nodes == null || nodes.isEmpty()) {
            return "1=0";
        }
        if (!dept && db != null) {
            Set<Long> ids = new LinkedHashSet<>();
            List<CategoryPath> allPaths = null;
            for (Node n : nodes) {
                ids.add(n.id());
                if (n.children()) {
                    if (allPaths == null) {
                        allPaths = categoryPaths();
                    }
                    String marker = "/" + n.id() + "/";
                    for (CategoryPath c : allPaths) {
                        if (c.path() != null && (c.path() + "/").contains(marker)) {
                            ids.add(c.id());
                        }
                    }
                }
            }
            if (ids.isEmpty()) {
                return "1=0";
            }
            if (ids.size() == 1) {
                return "a.category_id=" + ids.iterator().next();
            }
            return "a.category_id in (" + ids.stream().map(String::valueOf).collect(Collectors.joining(",")) + ")";
        }

        List<String> parts = new ArrayList<>();
        for (Node n : nodes) {
            String field = dept ? "a.dept_id" : "a.category_id";
            String term = field + "=" + n.id();

            if (n.children()) {
                if (dept) {
                    term += " or exists(select 1 from sys_dept d"
                            + " where d.dept_id=a.dept_id"
                            + " and find_in_set(" + n.id() + ",d.ancestors))";
                } else {
                    term += " or exists(select 1 from arc_category c"
                            + " where c.category_id=a.category_id"
                            + " and locate('/" + n.id()
                            + "/',concat(c.category_path,'/'))>0)";
                }
            }
            parts.add("(" + term + ")");
        }
        return "(" + join(parts, " or ", "1=0") + ")";
    }

    //计数查询
    private int count(String sql, Object... args) {
        Integer value = db.queryForObject(sql, Integer.class, args);
        return value == null ? 0 : value;
    }

    //保存变更前后快照和操作人
    private void history(
            Long id, String event, Object before, Object after, String reason) {

        Actor a = actor();
        db.update("""
                insert into arc_permission_grant_history(
                    grant_id,event_type,before_json,after_json,
                    actor_id,actor_name,reason
                ) values(?,?,?,?,?,?,?)
                """, id, event,
                before == null ? null : JSON.toJSONString(before),
                after == null ? null : JSON.toJSONString(after),
                a.id(), a.name(), text(reason));
    }

    //转换数据库时间戳
    private static LocalDateTime time(ResultSet r, String column)
            throws SQLException {

        Timestamp value = r.getTimestamp(column);
        return value == null ? null : value.toLocalDateTime();
    }

    //连接条件片段
    private static String join(
            List<String> values, String separator, String empty) {

        return values.isEmpty() ? empty : String.join(separator, values);
    }

    //空文本转为空串并去除首尾空白
    private static String text(String value) {
        return value == null ? "" : value.strip();
    }


    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new ServiceException(message);
        }
    }
}