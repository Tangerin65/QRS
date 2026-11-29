package com.ruoyi.system.service;

import com.alibaba.fastjson2.JSON;
import com.ruoyi.common.core.domain.entity.SysUser;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.common.utils.ShiroUtils;
import com.ruoyi.system.domain.ArchiveGrant;
import com.ruoyi.system.domain.ArchiveGrant.Node;
import com.ruoyi.system.domain.ArchiveQuery;
import com.ruoyi.system.domain.ArchiveUserGroup;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;
import java.util.stream.Collectors;

@Service
public class ArchivePermissionService {

    private static final String USER = "arc_user";
    private static final String ARCHIVIST = "arc_archivist";
    private static final String SYSTEM = "arc_system";
    private static final String AUDITOR = "arc_auditor";

    private static final Set<String> SUBJECTS =
            Set.of("USER", "ROLE", "GROUP");

    private static final Set<String> MODES =
            Set.of("ALL", "SELECT");

    private static final Set<String> STATES =
            Set.of("0", "1");

    private static final String GRANT_COLUMNS = """
            grant_id,subject_type,subject_id,
            dept_mode,dept_rules,category_mode,category_rules,
            max_secret_level,actions,title_only,no_download,no_print,
            valid_from,valid_until,status,revoke_reason
            """;

    private final JdbcTemplate db;

    private final ThreadLocal<Long> mobileUser = new ThreadLocal<>();

    public ArchivePermissionService(JdbcTemplate db) {
        this.db = db;
    }

    //定义档案操作及其对应的若依功能权限。
    public enum Action {
        TITLE("archiveSearch", "archiveQuery"), //仅查看档案题名等目录信息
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
        OCR_READ("archiveOcrRead"),//查看OCR结果
        OCR_SUBMIT("archiveOcrSubmit"),//提交OCR结果
        OCR_CORRECT("archiveOcrCorrect"),
        OCR_EXPORT("archiveOcrExport");

        private final List<String> perms;

        Action(String... perms) {
            this.perms = List.of(perms);
        }
    }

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

    //查询结果-> ArchiveGrant 对象。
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

    //数据库->可信身份对象。
    public Actor actor() {
        Long id = mobileUser.get();

        if (id == null) {
            SysUser user = ShiroUtils.getSysUser();
            check(user != null, "请先登录");
            id = user.getUserId();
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

        return new Actor(
                id,
                String.valueOf(row.get("login_name")),
                dept == null ? null : ((Number) dept).longValue(),
                id == 1L ? Integer.MAX_VALUE : secret,
                roles
        );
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

    //do the user has the function
    private boolean hasFunction(Actor a, String perm) {
        if (a.isAdmin()) return true;
        Integer count = db.queryForObject("""
                select count(*)
                from sys_user_role ur
                join sys_role r on r.role_id=ur.role_id
                join sys_role_menu rm on rm.role_id=r.role_id
                join sys_menu m on m.menu_id=rm.menu_id
                where ur.user_id=? and r.status='0' and r.del_flag='0'
                  and m.perms=?
                """, Integer.class, a.id(), perm);

        return count != null && count > 0;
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

    //限制自定义角色的菜单权限上限
    public void protectRoleMenus(Long[] menuIds) {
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

        String visible = scope(a, action);
        if (!export && action == Action.TITLE) {
            visible = "(" + scope(a, Action.TITLE) + ") or (" + scope(a, Action.VIEW) + ")";
        }
        if (export) {
            visible = "(" + scope(a, action) + ") and (" + scope(a, Action.EXPORT)
                    + ") and (" + scope(a, Action.VIEW) + ")";
        }
        String full = action == Action.TITLE && !export
                ? "(" + scope(a, Action.VIEW) + ")"
                : "(" + visible + ") and (" + scope(a, Action.VIEW) + ")";
        q.getParams().put("visibleScope", visible);
        q.getParams().put("fullScope", full);
        q.getParams().put("previewScope", "(" + visible + ") and (" + scope(a, Action.PREVIEW) + ")");

        //debug：兼容若依旧字段
        q.setAdmin(false);
        q.setOwnerName(a.name());
        q.setAllowedCategoryIds(null);
        q.setMaxSecretLevel(a.secret());
    }

    //检查档案分类是否可用于当前操作
    public boolean allowedCategory(long categoryId, Action action) {
        if (action == null) return false;
        Actor a = actor();
        if (a.isAdmin()) return count("select count(*) from arc_category where category_id=? and status=0", categoryId) > 0;
        if (action != Action.CREATE && action != Action.EDIT) {
            String visible = scope(a, action);
            if (action == Action.TITLE) visible = "(" + visible + ") or (" + scope(a, Action.VIEW) + ")";
            return count("select count(*) from arc_archive a where a.del_flag='0' and a.category_id=? and ("
                    + visible + ")", categoryId) > 0;
        }
        int lowest = db.queryForList("select dict_value from sys_dict_data "
                + "where dict_type='arc_secret_level' and status='0'", String.class).stream()
                .filter(v -> v.matches("\\d{1,3}"))
                .mapToInt(Integer::parseInt).min().orElse(-1);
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

    //筛选、排序并分页查询授权
    public Map<String, Object> grants(
            String keyword, String status, String sort,
            String order, int page, int size) {

        desk(false);
        size = Math.max(1, size);
        page = Math.max(1, page);

        String where = """
                 where cast(subject_id as char) like ?
                   and (?='' or status=?)
                """;

        String column = switch (text(sort)) {
            case "subjectType" -> "subject_type";
            case "subjectId" -> "subject_id";
            case "secret" -> "max_secret_level";
            case "status" -> "status";
            default -> "grant_id";
        };
        String direction = "asc".equalsIgnoreCase(order) ? "asc" : "desc";
        Object[] args = {"%" + text(keyword) + "%", text(status), text(status)};

        Long total = db.queryForObject(
                "select count(*) from arc_permission_grant" + where,
                Long.class, args);

        List<Object> values = new ArrayList<>(Arrays.asList(args));
        values.add(size);
        values.add((page - 1L) * size);

        List<ArchiveGrant> rows = db.query(
                "select " + GRANT_COLUMNS
                        + " from arc_permission_grant" + where
                        + " order by " + column + " " + direction
                        + ",grant_id desc limit ? offset ?",
                GRANT, values.toArray());

        return Map.of("rows", rows, "total", total == null ? 0L : total);
    }

    //读取单条授权详情
    public ArchiveGrant grant(long id) {
        desk(false);
        return loadGrant(id);
    }

    //保存授权并记录历史
    @Transactional
    public ArchiveGrant save(ArchiveGrant g) {
        desk(true);
        validate(g);
        Actor a = actor();
        ArchiveGrant old = g.id() == null ? null : loadGrant(g.id());

        check(old == null || !"2".equals(old.status()), "已撤销授权不能恢复");

        if (old == null) {
            db.update("""
                    insert into arc_permission_grant(
                        subject_type,subject_id,dept_mode,dept_rules,
                        category_mode,category_rules,max_secret_level,actions,
                        title_only,no_download,no_print,
                        valid_from,valid_until,status,
                        create_by,update_by
                    ) values(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)
                    """,
                    g.subjectType(), g.subjectId(),
                    g.deptMode(), JSON.toJSONString(g.depts()),
                    g.categoryMode(), JSON.toJSONString(g.categories()),
                    g.maxSecret(), JSON.toJSONString(g.actions()),
                    g.titleOnly(), g.noDownload(), g.noPrint(),
                    g.start(), g.end(),
                    g.status(), a.name(), a.name());

            Long id = db.queryForObject("select last_insert_id()", Long.class);
            ArchiveGrant saved = loadGrant(id);
            history(id, "GRANT_ADD", null, saved, "");
            return saved;
        }

        db.update("""
                update arc_permission_grant
                set subject_type=?,subject_id=?,dept_mode=?,dept_rules=?,
                    category_mode=?,category_rules=?,max_secret_level=?,
                    actions=?,title_only=?,no_download=?,no_print=?,
                    valid_from=?,valid_until=?,status=?,
                    update_by=?
                where grant_id=? and status<>'2'
                """,
                g.subjectType(), g.subjectId(),
                g.deptMode(), JSON.toJSONString(g.depts()),
                g.categoryMode(), JSON.toJSONString(g.categories()),
                g.maxSecret(), JSON.toJSONString(g.actions()),
                g.titleOnly(), g.noDownload(), g.noPrint(),
                g.start(), g.end(),
                g.status(), a.name(), g.id());

        ArchiveGrant saved = loadGrant(g.id());
        history(g.id(), "GRANT_EDIT", old, saved, "");
        return saved;
    }

    //撤销授权并记录
    @Transactional
    public void revoke(long id, String reason) {
        desk(true);
        check(!text(reason).isEmpty(),
                "请填写撤销原因");

        ArchiveGrant old = loadGrant(id);
        check(!"2".equals(old.status()), "已撤销");
        db.update("""
                update arc_permission_grant
                set status='2',revoke_reason=?,update_by=?
                where grant_id=? and status<>'2'
                """, reason.strip(), actor().name(), id);

        history(id, "GRANT_REVOKE", old, loadGrant(id), reason.strip());
    }

    //批量导入，失败时整体回滚
    @Transactional
    public int importGrants(List<ArchiveGrant> rows) {
        desk(true);
        requireFunction("arc:permission:import");
        check(rows != null && !rows.isEmpty(),
                "请选择要导入的授权");

        for (ArchiveGrant g : rows) {
            check(g != null, "导入授权不能包含空记录");
            //导入为停用授权，核对后启用
            save(new ArchiveGrant(
                    null, g.subjectType(), g.subjectId(),
                    g.deptMode(), g.depts(),
                    g.categoryMode(), g.categories(),
                    g.maxSecret(), g.actions(),
                    g.titleOnly(), g.noDownload(), g.noPrint(),
                    g.start(), g.end(), "1", ""
            ));
        }
        return rows.size();
    }

    //检查导出权限并读取授权快照
    public List<ArchiveGrant> exportGrants(String keyword, String status) {
        return listGrantSnapshot(keyword, status, "arc:permission:export");
    }

    //检查打印权限并读取授权快照
    public List<ArchiveGrant> printGrants(String keyword, String status) {
        return listGrantSnapshot(keyword, status, "arc:permission:print");
    }

    //共用导出和打印的快照查询
    private List<ArchiveGrant> listGrantSnapshot(String keyword, String status, String function) {
        desk(false);
        requireFunction(function);
        String where = " where cast(subject_id as char) like ? and (?='' or status=?)";
        List<ArchiveGrant> rows = db.query("select " + GRANT_COLUMNS + " from arc_permission_grant" + where
                        + " order by grant_id desc",
                GRANT, "%" + text(keyword) + "%", text(status), text(status));
        return rows;
    }

    //查询用户组及成员
    public List<ArchiveUserGroup> groups(String keyword) {
        desk(false);
        return db.query("""
                select group_id,group_code,group_name,status,
                       sort_no,remark
                from arc_user_group
                where group_name like ? or group_code like ?
                order by sort_no,group_id
                """,
                (r, n) -> new ArchiveUserGroup(
                        r.getLong("group_id"),
                        r.getString("group_code"),
                        r.getString("group_name"),
                        r.getString("status"),
                        r.getInt("sort_no"),
                        r.getString("remark"),
                        members(r.getLong("group_id"))
                ),
                "%" + text(keyword) + "%", "%" + text(keyword) + "%");
    }

    //保存用户组、成员及变更历史
    @Transactional
    public ArchiveUserGroup saveGroup(ArchiveUserGroup g) {
        desk(true);
        check(g != null
                        && !text(g.code()).isEmpty()
                        && !text(g.name()).isEmpty()
                        && g.status() != null && STATES.contains(g.status())
                        && g.users() != null,
                "用户组数据不完整");

        check(count("select count(*) from arc_user_group where group_code=? and group_id<>?",
                g.code().strip(), g.id() == null ? -1L : g.id()) == 0, "用户组编码已存在");
        List<Long> users = g.users().stream().distinct().toList();
        for (Long id : users) {
            check(id != null && userExists(id), "组成员不存在");
        }

        Actor a = actor();
        ArchiveUserGroup old = g.id() == null ? null : loadGroup(g.id());
        Long id = g.id();

        if (id == null) {
            db.update("""
                    insert into arc_user_group(
                        group_code,group_name,status,sort_no,
                        remark,create_by,update_by
                    ) values(?,?,?,?,?,?,?)
                    """, g.code().strip(), g.name().strip(), g.status(),
                    g.sort(), text(g.remark()), a.name(), a.name());

            id = db.queryForObject("select last_insert_id()", Long.class);
        } else {
            db.update("""
                    update arc_user_group
                    set group_code=?,group_name=?,status=?,sort_no=?,
                        remark=?,update_by=?
                    where group_id=?
                    """, g.code().strip(), g.name().strip(), g.status(),
                    g.sort(), text(g.remark()), a.name(), id);
        }

        db.update("delete from arc_user_group_member where group_id=?", id);
        for (Long userId : users) {
            db.update("""
                    insert into arc_user_group_member(
                        group_id,user_id,joined_by
                    ) values(?,?,?)
                    """, id, userId, a.name());
        }

        ArchiveUserGroup saved = loadGroup(id);
        history(null, old == null ? "GROUP_ADD" : "GROUP_EDIT",
                old, saved, "");
        return saved;
    }

    //停用用户组，保留成员和授权记录
    @Transactional
    public void stopGroup(long id) {
        desk(true);
        ArchiveUserGroup old = loadGroup(id);

        db.update("""
                update arc_user_group
                set status='1',update_by=?
                where group_id=?
                """, actor().name(), id);

        history(null, "GROUP_STOP", old, loadGroup(id), "");
    }

    /** 账号弹窗的授权来源；只聚合配置，不改变业务鉴权规则。 */
    public Map<String, Object> userOverview(long userId) {
        desk(false);
        List<Map<String, Object>> users = db.queryForList("""
                select login_name,user_name,arc_secret_level
                from sys_user where user_id=? and del_flag='0'
                """, userId);
        check(!users.isEmpty(), "用户不存在");
        List<ArchiveGrant> grants = db.query("select " + GRANT_COLUMNS + """
                 from arc_permission_grant g
                 where (g.subject_type='USER' and g.subject_id=?)
                    or (g.subject_type='ROLE' and exists (
                        select 1 from sys_user_role ur join sys_role r on r.role_id=ur.role_id
                        where ur.user_id=? and r.role_id=g.subject_id and r.status='0' and r.del_flag='0'))
                    or (g.subject_type='GROUP' and exists (
                        select 1 from arc_user_group_member gm join arc_user_group ug on ug.group_id=gm.group_id
                        where gm.user_id=? and gm.group_id=g.subject_id and ug.status='0'))
                 order by g.grant_id desc
                """, GRANT, userId, userId, userId);
        return Map.of("user", users.get(0), "rows", grants);
    }

    //读取启用的密级选项
    public Map<String, String> secretOptions() {
        desk(false);
        Map<String, String> values = new LinkedHashMap<>();
        db.queryForList("select dict_value,dict_label from sys_dict_data where dict_type='arc_secret_level' and status='0' order by dict_sort")
                .forEach(row -> values.put(String.valueOf(row.get("dict_value")), String.valueOf(row.get("dict_label"))));
        return values;
    }

    //核定普通业务账号密级
    @Transactional
    public void secret(long userId, int level) {
        desk(true);
        check(secretOptions().containsKey(String.valueOf(level)), "请选择启用的密级");

        Integer protectedRole = db.queryForObject("""
                select count(*) from sys_user_role ur
                join sys_role r on r.role_id=ur.role_id
                where ur.user_id=? and r.del_flag='0'
                  and r.role_key in ('arc_system','arc_auditor','admin')
                """, Integer.class, userId);

        check(actor().isAdmin() || (userId != 1L && protectedRole != null && protectedRole == 0),
                "此账号需要受控维护");

        List<Map<String, Object>> old = db.queryForList("""
                select user_id,arc_secret_level from sys_user
                where user_id=? and del_flag='0' for update
                """, userId);
        check(!old.isEmpty(), "用户不存在");

        db.update("""
                update sys_user
                set arc_secret_level=?,update_by=?,update_time=now()
                where user_id=? and del_flag='0'
                """, String.valueOf(level), actor().name(), userId);

        history(null, "USER_SECRET", old.get(0),
                Map.of("userId", userId, "secret", level), "");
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

    //统计授权和用户组情况
    public Map<String, Object> stats() {
        desk(false);
        requireFunction("arc:permission:audit");

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("grants", db.queryForList("""
                select status,count(*) total
                from arc_permission_grant group by status
                """));
        result.put("subjects", db.queryForList("""
                select subject_type,count(*) total
                from arc_permission_grant group by subject_type
                """));
        result.put("expired", db.queryForObject("""
                select count(*) from arc_permission_grant
                where status='0' and valid_until<=now()
                """, Long.class));
        result.put("effective", db.queryForObject("""
                select count(*) from arc_permission_grant
                where status='0'
                  and (valid_from is null or valid_from<=now())
                  and (valid_until is null or valid_until>now())
                """, Long.class));
        result.put("groups", db.queryForList("""
                select status,count(*) total
                from arc_user_group group by status
                """));
        return result;
    }

    //生成档案操作范围，无授权则拒绝
    //单条授权取交集，多条取并集，再限制个人密级
    //草稿仅本人操作，审核仅处理他人提交档案
    //SQL 条件仅使用内部枚举和数值 ID
    private String scope(Actor a, Action action) {
        if (a.isAdmin()) return "1=1";
        if (!can(a, action) || a.secret() < 0) {
            return "1=0";
        }

        List<String> allow = new ArrayList<>();

        for (ArchiveGrant g : active(a)) {
            boolean permitted = action == Action.TITLE
                    ? g.actions().stream().anyMatch(name -> !Set.of("OCR_READ", "OCR_SUBMIT", "OCR_CORRECT", "OCR_EXPORT").contains(name))
                    : g.actions().contains(action.name());
            permitted &= !g.titleOnly() || action == Action.TITLE;
            permitted &= !g.noDownload() || !Set.of(
                    Action.DOWNLOAD, Action.EXPORT,
                    Action.OCR_EXPORT).contains(action);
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

    //检查岗位职责和功能权限
    private boolean can(Actor a, Action action) {
        if (a.isAdmin()) return true;
        if (a.has(SYSTEM) || a.has(AUDITOR)) {
            return false;
        }

        boolean business = a.has(USER) || a.has(ARCHIVIST);
        if (!business) {
            return false;
        }

        if (Set.of(
                Action.REVIEW, Action.ARCHIVE, Action.RETURN,
                Action.OCR_SUBMIT, Action.OCR_CORRECT
        ).contains(action) && !a.has(ARCHIVIST)) {
            return false;
        }

        return action.perms.stream().anyMatch(p -> hasFunction(a, p));
    }

    //读取用户、角色和用户组的有效授权
    private List<ArchiveGrant> active(Actor a) {
        return db.query(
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
                """, GRANT, a.id(), a.id(), a.id());
    }

    //合并单条授权的部门、分类和密级条件
    private String range(ArchiveGrant g) {
        return "(" + nodes(g.deptMode(), g.depts(), true)
                + " and " + nodes(g.categoryMode(), g.categories(), false)
                + " and a.secret_level<=" + g.maxSecret() + ")";
    }

    //生成节点范围条件，可包含下级节点
    private String nodes(String mode, List<Node> nodes, boolean dept) {
        if ("ALL".equals(mode)) {
            return "1=1";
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

    //内部读取授权，不存在时拒绝
    private ArchiveGrant loadGrant(long id) {
        List<ArchiveGrant> rows = db.query(
                "select " + GRANT_COLUMNS
                        + " from arc_permission_grant where grant_id=?",
                GRANT, id);
        check(!rows.isEmpty(), "授权不存在");
        return rows.get(0);
    }

    //内部读取用户组及成员
    private ArchiveUserGroup loadGroup(long id) {
        List<ArchiveUserGroup> rows = db.query("""
                select group_id,group_code,group_name,status,
                       sort_no,remark
                from arc_user_group where group_id=?
                """, (r, n) -> new ArchiveUserGroup(
                r.getLong("group_id"),
                r.getString("group_code"),
                r.getString("group_name"),
                r.getString("status"),
                r.getInt("sort_no"),
                r.getString("remark"),
                members(r.getLong("group_id"))
        ), id);

        check(!rows.isEmpty(), "用户组不存在");
        return rows.get(0);
    }

    //按用户 ID 排序读取组成员
    private List<Long> members(long id) {
        return db.queryForList("""
                select user_id from arc_user_group_member
                where group_id=? order by user_id
                """, Long.class, id);
    }

    //校验授权数据
    private void validate(ArchiveGrant g) {
        check(g != null
                        && g.subjectType() != null
                        && SUBJECTS.contains(g.subjectType())
                        && g.subjectId() != null && g.subjectId() > 0
                        && g.deptMode() != null && MODES.contains(g.deptMode())
                        && g.categoryMode() != null
                        && MODES.contains(g.categoryMode())
                        && g.status() != null && STATES.contains(g.status())
                        && g.maxSecret() >= 0
                        && g.actions() != null && !g.actions().isEmpty(),
                "授权数据不完整");

        Set<String> actions = Arrays.stream(Action.values())
                .map(Enum::name).collect(Collectors.toSet());
        check(actions.containsAll(g.actions()), "授权动作无效");
        check(secretOptions().containsKey(String.valueOf(g.maxSecret())), "请选择启用的密级");

        check(g.start() == null || g.end() == null
                        || g.end().isAfter(g.start()),
                "授权结束时间应晚于开始时间");

        validateNodes(g.deptMode(), g.depts(), true);
        validateNodes(g.categoryMode(), g.categories(), false);

        boolean exists = switch (g.subjectType()) {
            case "USER" -> userExists(g.subjectId());
            case "ROLE" -> count("""
                    select count(*) from sys_role
                    where role_id=? and del_flag='0'
                    """, g.subjectId()) > 0;
            case "GROUP" -> count("""
                    select count(*) from arc_user_group where group_id=?
                    """, g.subjectId()) > 0;
            default -> false;
        };
        check(exists, "授权对象不存在");

    }

    //校验范围节点有效性
    private void validateNodes(String mode, List<Node> nodes, boolean dept) {
        check(nodes != null
                        && (!"SELECT".equals(mode) || !nodes.isEmpty()),
                "请选择授权范围");

        for (Node n : nodes) {
            check(n != null && n.id() > 0, "范围节点无效");
            String sql = dept
                    ? "select count(*) from sys_dept"
                    + " where dept_id=? and del_flag='0'"
                    : "select count(*) from arc_category where category_id=?";
            check(count(sql, n.id()) > 0, "范围节点不存在");
        }
    }

    //检查用户是否存在且未删除
    private boolean userExists(long id) {
        return count("""
                select count(*) from sys_user
                where user_id=? and del_flag='0'
                """, id) > 0;
    }

    //执行计数查询，空值按零处理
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