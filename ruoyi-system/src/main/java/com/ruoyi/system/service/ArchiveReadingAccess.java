package com.ruoyi.system.service;

import com.ruoyi.common.core.domain.entity.SysUser;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.system.domain.ArchiveRecord;
import com.ruoyi.system.service.support.ArchiveCryptoUtils;
import java.util.Set;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

@Service
public class ArchiveReadingAccess {
    public record Actor(SysUser user, Set<String> permissions) {
        public boolean allows(String permission) {
            if (user.isAdmin()) return true;
            var requested = new org.apache.shiro.authz.permission.WildcardPermission(permission);
            return permissions.stream().anyMatch(grant -> new org.apache.shiro.authz.permission.WildcardPermission(grant).implies(requested));
        }
        public String name() { return user.getLoginName(); }
        public long id() { return user.getUserId(); }
        public boolean category(long id) { return allows("archiveCategoryAll") || allows("archiveCategory_" + id); }
        public void require(String permission) {
            if (!allows(permission)) throw new ServiceException("没有此操作权限");
        }
    }

    private final ISysUserService users;
    private final ISysMenuService menus;
    private final ArchiveFileService files;
    private final ArchiveSecretLevels levels;
    private final JdbcTemplate jdbc;

    public ArchiveReadingAccess(ISysUserService users, ISysMenuService menus, ArchiveFileService files,
            ArchiveSecretLevels levels, JdbcTemplate jdbc) {
        this.users = users; this.menus = menus; this.files = files; this.levels = levels; this.jdbc = jdbc;
    }

    public Actor actor(long id) {
        SysUser user = users.selectUserById(id);
        if (user == null || !"0".equals(user.getStatus()) || !"0".equals(user.getDelFlag()))
            throw new ServiceException("账号不存在或已停用");
        return new Actor(user, Set.copyOf(menus.selectPermsByUserId(id)));
    }

    public Actor mobile(String header) {
        if (header == null || header.length() > 263 || !header.startsWith("Bearer ") || header.substring(7).isBlank())
            throw new com.ruoyi.common.exception.ArchiveBizException(4012, "请重新登录");
        var ids = jdbc.queryForList("""
            select t.user_id from wx_token t where t.token_digest=? and t.client_type='miniapp'
              and t.revoked_at is null and t.expires_at>now()
              and exists(select 1 from wx_binding b where b.user_id=t.user_id
                         and b.bind_version=t.bind_version and b.status=1)
            """, Long.class, ArchiveCryptoUtils.sha256Hex(header.substring(7).strip()));
        if (ids.isEmpty()) throw new com.ruoyi.common.exception.ArchiveBizException(4012, "请重新登录");
        return actor(ids.get(0));
    }

    public ArchiveRecord archive(long id, Actor actor) {
        actor.require("archiveFileView");
        ArchiveRecord record = files.requireArchive(id, actor.name(), actor.user().isAdmin());
        int max = levels.maxAllowed(actor.user().isAdmin(), level -> actor.allows("archiveSecret" + level));
        if (!actor.category(record.getCategoryId()) || record.getSecretLevel() > max)
            throw new ServiceException("没有此档案的分类或密级权限");
        return record;
    }
}
