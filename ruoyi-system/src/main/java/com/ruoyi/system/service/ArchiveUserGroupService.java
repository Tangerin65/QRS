package com.ruoyi.system.service;

import com.alibaba.fastjson2.JSON;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.system.domain.ArchiveGrant;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;

@Service
public class ArchiveUserGroupService {
    private final JdbcTemplate db;
    private final ArchivePermissionService permissions;

    //注入数据库和现有权限服务
    public ArchiveUserGroupService(JdbcTemplate db, ArchivePermissionService permissions) {
        this.db = db;
        this.permissions = permissions;
    }

    //承载用户组表单字段
    public record Group(Long id, String code, String name, String type, Long deptId,
                        boolean includeChildren, String status, String remark) { }

    //查询用户组及成员数量
    public List<Map<String, Object>> list(String name, String type, String status) {
        permissions.desk(false);
        return db.queryForList("""
                select g.*,d.dept_name,(select count(*) from arc_user_group_member m
                where m.group_id=g.group_id) member_count from arc_user_group g
                left join sys_dept d on d.dept_id=g.dept_id
                where g.group_name like ? and (?='' or g.group_type=?) and (?='' or g.status=?)
                order by g.sort_no,g.group_id
                """, "%" + name + "%", type, type, status, status);
    }

    //提供部门、分类、密级及操作选项
    public Map<String, Object> options() {
        permissions.desk(false);
        return Map.of(
                "depts", db.queryForList("select dept_id,dept_name,ancestors from sys_dept where del_flag='0' and status='0' order by order_num,dept_id"),
                "categories", db.queryForList("select category_id,category_name from arc_category where status=0 order by category_id"),
                "levels", db.queryForList("select dict_label,dict_value from sys_dict_data where dict_type='arc_secret_level' and status='0' order by dict_sort"),
                "actions", permissions.rolePermissionMatrix().actions());
    }

    //保存组信息，部门组创建时一次性导入成员
    @Transactional
    public void save(Group group) {
        permissions.desk(true);
        String actor = permissions.actor().name();
        var before = group.id() == null ? null : snapshot(group.id());
        Long dept = "DEPT".equals(group.type()) ? group.deptId() : null;
        long id;
        if (group.id() == null) {
            db.update("""
                    insert into arc_user_group(group_code,group_name,group_type,dept_id,include_children,status,remark,create_by,update_by)
                    values(?,?,?,?,?,?,?,?,?)
                    """, group.code(), group.name(), group.type(), dept, group.includeChildren(), group.status(), group.remark(), actor, actor);
            id = db.queryForObject("select group_id from arc_user_group where group_code=?", Long.class, group.code());
            if (dept != null) importDepartment(id, dept, group.includeChildren());
        } else {
            id = group.id();
            db.update("""
                    update arc_user_group set group_code=?,group_name=?,group_type=?,dept_id=?,include_children=?,status=?,remark=?,update_by=? where group_id=?
                    """, group.code(), group.name(), group.type(), dept, group.includeChildren(), group.status(), group.remark(), actor, id);
        }
        history(id, "GROUP_SAVE", before, snapshot(id));
    }

    //删除没有成员和有效授权的组，保留历史记录
    @Transactional
    public void delete(long id) {
        permissions.desk(true);
        int references = db.queryForObject("""
                select (select count(*) from arc_user_group_member where group_id=?) +
                (select count(*) from arc_permission_grant where subject_type='GROUP' and subject_id=? and status='0'
                and (valid_until is null or valid_until>now()))
                """, Integer.class, id, id);
        if (references > 0) throw new ServiceException("请先移除成员并撤销有效授权，或直接停用该组");
        Object before = snapshot(id);
        db.update("delete from arc_permission_grant where subject_type='GROUP' and subject_id=?", id);
        db.update("delete from arc_user_group where group_id=?", id);
        history(id, "GROUP_DELETE", before, null);
    }

    //查询组内成员或添加候选用户
    public List<Map<String, Object>> users(long id, String name, Long deptId) {
        permissions.desk(false);
        if ((name == null || name.isBlank()) && deptId == null) {
            return db.queryForList("""
                    select u.user_id,u.login_name,u.user_name,d.dept_name,1 selected
                    from arc_user_group_member m join sys_user u on u.user_id=m.user_id
                    left join sys_dept d on d.dept_id=u.dept_id
                    where m.group_id=? and u.del_flag='0' order by u.user_id
                    """, id);
        }
        return db.queryForList("""
                select u.user_id,u.login_name,u.user_name,d.dept_name,
                exists(select 1 from arc_user_group_member m where m.group_id=? and m.user_id=u.user_id) selected
                from sys_user u left join sys_dept d on d.dept_id=u.dept_id
                where u.del_flag='0' and (u.user_name like ? or u.login_name like ?)
                and (? is null or u.dept_id=? or find_in_set(?,d.ancestors)) order by u.user_id
                """, id, "%" + (name == null ? "" : name) + "%", "%" + (name == null ? "" : name) + "%", deptId, deptId, deptId);
    }

    //批量添加或移除选中的成员
    @Transactional
    public void members(long id, List<Long> userIds, boolean add) {
        permissions.desk(true);
        var before = snapshot(id);
        String actor = permissions.actor().name();
        for (long userId : userIds) {
            if (add) {
                db.update("insert ignore into arc_user_group_member(group_id,user_id,joined_by) values(?,?,?)", id, userId, actor);
            } else {
                db.update("delete from arc_user_group_member where group_id=? and user_id=?", id, userId);
            }
        }
        history(id, add ? "GROUP_MEMBER_ADD" : "GROUP_MEMBER_REMOVE", before, snapshot(id));
    }

    //按部门一次性补充当前在职成员，重复成员由联合主键去重
    @Transactional
    public void importDepartment(long id, long deptId, boolean children) {
        permissions.desk(true);
        var before = snapshot(id);
        String actor = permissions.actor().name();
        db.update("""
                insert ignore into arc_user_group_member(group_id,user_id,joined_by)
                select ?,u.user_id,? from sys_user u join sys_dept d on d.dept_id=u.dept_id
                where u.status='0' and u.del_flag='0' and (u.dept_id=? or (? and find_in_set(?,d.ancestors)))
                """, id, actor, deptId, children, deptId);
        history(id, "GROUP_DEPT_IMPORT", before, snapshot(id));
    }

    //查询组授权并将JSON列转换为页面可用的数组
    public List<Map<String, Object>> grants(long id) {
        permissions.desk(false);
        List<Map<String, Object>> rows = db.queryForList("""
                select *,date_format(valid_from,'%Y-%m-%dT%H:%i') start_time,
                date_format(valid_until,'%Y-%m-%dT%H:%i') end_time
                from arc_permission_grant where subject_type='GROUP' and subject_id=? order by grant_id
                """, id);
        for (Map<String, Object> row : rows) {
            for (String key : List.of("dept_rules", "category_rules")) {
                row.put(key, JSON.parseArray(row.get(key).toString()));
            }
            row.put("actions", ArchivePermissionService.normalizeActions(new java.util.HashSet<>(
                    JSON.parseArray(row.get("actions").toString(), String.class))));
        }
        return rows;
    }

    //保存一条组授权，沿用现有范围和操作计算
    @Transactional
    public void saveGrant(long id, ArchiveGrant grant) {
        permissions.desk(true);
        validateGrant(id, grant);
        var before = grants(id);
        String actor = permissions.actor().name();
        if (grant.id() == null) {
            db.update("""
                    insert into arc_permission_grant(subject_type,subject_id,dept_mode,dept_rules,category_mode,category_rules,
                    max_secret_level,actions,title_only,no_download,no_print,valid_from,valid_until,status,create_by,update_by)
                    values('GROUP',?,?,?,?,?,?,?,?,?,?,?,?, '0',?,?)
                    """, id, "ALL", "[]", grant.categoryMode(), JSON.toJSONString(grant.categories()),
                    grant.maxSecret(), JSON.toJSONString(ArchivePermissionService.normalizeActions(grant.actions())), grant.titleOnly(), grant.noDownload(), grant.noPrint(), grant.start(), grant.end(), actor, actor);
        } else {
            db.update("""
                    update arc_permission_grant set dept_mode=?,dept_rules=?,category_mode=?,category_rules=?,max_secret_level=?,
                    actions=?,title_only=?,no_download=?,no_print=?,valid_from=?,valid_until=?,update_by=?
                    where grant_id=? and subject_type='GROUP' and subject_id=? and status<>'2'
                    """, "ALL", "[]", grant.categoryMode(), JSON.toJSONString(grant.categories()),
                    grant.maxSecret(), JSON.toJSONString(ArchivePermissionService.normalizeActions(grant.actions())), grant.titleOnly(), grant.noDownload(), grant.noPrint(), grant.start(), grant.end(), actor, grant.id(), id);
        }
        history(id, "GROUP_GRANT_SAVE", before, grants(id));
    }

    //保存前校验分类、密级、操作和有效期，拒绝无效授权
    private void validateGrant(long id, ArchiveGrant grant) {
        if (db.queryForObject("select count(*) from arc_user_group where group_id=?", Long.class, id) == 0)
            throw new ServiceException("用户组不存在");
        if (grant == null || !java.util.Set.of("ALL", "SELECT").contains(grant.categoryMode() == null ? "" : grant.categoryMode()))
            throw new ServiceException("分类范围不合法");
        if (db.queryForObject("select count(*) from sys_dict_data where dict_type='arc_secret_level' and status='0' and dict_value=?",
                Long.class, String.valueOf(grant.maxSecret())) == 0) throw new ServiceException("请选择有效密级");
        if (grant.actions() == null || grant.actions().isEmpty()) throw new ServiceException("请选择授权操作");
        for (String action : ArchivePermissionService.normalizeActions(grant.actions())) {
            try { ArchivePermissionService.Action.valueOf(action == null ? "" : action); }
            catch (IllegalArgumentException e) { throw new ServiceException("授权操作不合法"); }
        }
        if ("SELECT".equals(grant.categoryMode())) {
            if (grant.categories() == null || grant.categories().isEmpty()) throw new ServiceException("请选择分类");
            for (ArchiveGrant.Node node : grant.categories()) {
                if (node == null || db.queryForObject("select count(*) from arc_category where category_id=? and status=0",
                        Long.class, node.id()) == 0) throw new ServiceException("分类不存在或已停用");
            }
        }
        if (grant.start() != null && grant.end() != null && !grant.end().isAfter(grant.start()))
            throw new ServiceException("结束时间必须晚于开始时间");
        if (grant.id() != null && db.queryForObject("select count(*) from arc_permission_grant where grant_id=? and subject_type='GROUP' and subject_id=? and status<>'2'",
                Long.class, grant.id(), id) == 0) throw new ServiceException("授权不存在或已撤销");
    }

    //撤销组授权，撤销记录不可恢复
    @Transactional
    public void revoke(long id, long grantId) {
        permissions.desk(true);
        var before = grants(id);
        String actor = permissions.actor().name();
        db.update("""
                update arc_permission_grant set status='2',revoke_reason='用户组管理撤销',update_by=?
                where grant_id=? and subject_type='GROUP' and subject_id=?
                """, actor, grantId, id);
        history(id, "GROUP_GRANT_REVOKE", before, grants(id));
    }

    //汇总组信息与成员用于变更记录
    private Map<String, Object> snapshot(long id) {
        return Map.of("group", db.queryForList("select * from arc_user_group where group_id=?", id),
                "members", db.queryForList("select user_id from arc_user_group_member where group_id=? order by user_id", Long.class, id));
    }

    //写入组变更快照，和业务更新共用事务
    private void history(long id, String event, Object before, Object after) {
        var actor = permissions.actor();
        db.update("""
                insert into arc_permission_grant_history(event_type,before_json,after_json,actor_id,actor_name,reason)
                values(?,?,?,?,?,?)
                """, event, JSON.toJSONString(before), JSON.toJSONString(after), actor.id(), actor.name(), "用户组:" + id);
    }
}
