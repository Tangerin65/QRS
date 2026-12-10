package com.ruoyi.system.service;

import com.ruoyi.common.core.domain.entity.SysUser;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.system.domain.ArchiveRecord;
import com.ruoyi.system.service.support.ArchiveCryptoUtils;
import com.ruoyi.system.domain.ArchiveFile;
import com.ruoyi.system.service.ArchivePermissionService.Action;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

@Service
public class ArchiveReadingAccess {
    public record Actor(SysUser user, ArchivePermissionService permissions) {
        public boolean allows(String permission) {
            return permissions.withUser(id(), () -> permissions.hasFunction(permission));
        }
        public String name() { return user.getLoginName(); }
        public long id() { return user.getUserId(); }
        public boolean category(long id) {
            return permissions.withUser(id(), () -> permissions.allowedCategory(id, Action.CREATE));
        }
        public void require(String permission) {
            if (!allows(permission)) throw new ServiceException("没有此操作权限");
        }
    }

    private final ISysUserService users;
    private final ArchiveFileService files;
    private final ArchivePermissionService permissions;
    private final JdbcTemplate jdbc;

    public ArchiveReadingAccess(ISysUserService users, ArchiveFileService files,
            ArchivePermissionService permissions, JdbcTemplate jdbc) {
        this.users = users; this.files = files; this.permissions = permissions; this.jdbc = jdbc;
    }

    public Actor actor(long id) {
        SysUser user = users.selectUserById(id);
        if (user == null || !"0".equals(user.getStatus()) || !"0".equals(user.getDelFlag()))
            throw new ServiceException("账号不存在或已停用");
        return new Actor(user, permissions);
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
        return permissions.withUser(actor.id(), () -> files.requireArchive(id, Action.VIEW));
    }

    public List<ArchiveFile> files(long id, Actor actor) {
        return permissions.withUser(actor.id(), () -> files.list(id, actor.name(), false, actor::category, 0));
    }

    public boolean allowed(long id, String action, Actor actor) {
        return permissions.withUser(actor.id(), () -> permissions.allowed(id, action(action)));
    }

    public ArchiveFileService.FileAccess open(long id, long fileId, int version, String action, Actor actor) {
        return permissions.withUser(actor.id(), () -> files.openVersion(id, fileId, version, action(action)));
    }

    private Action action(String action) {
        return switch (action) {
            case "preview" -> Action.PREVIEW;
            case "download" -> Action.DOWNLOAD;
            case "print" -> Action.PRINT;
            default -> throw new ServiceException("利用动作无效");
        };
    }
}
