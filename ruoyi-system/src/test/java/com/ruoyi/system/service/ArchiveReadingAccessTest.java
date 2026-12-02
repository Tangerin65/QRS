package com.ruoyi.system.service;

import com.ruoyi.common.core.domain.entity.SysUser;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.system.domain.ArchiveFile;
import com.ruoyi.system.domain.ArchiveFileVersion;
import com.ruoyi.system.domain.ArchiveRecord;
import com.ruoyi.system.mapper.ArchiveFileMapper;
import com.ruoyi.system.mapper.ArchiveMapper;
import com.ruoyi.system.service.ArchivePermissionService.Action;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.EnumSet;
import java.util.Set;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class ArchiveReadingAccessTest {
    @TempDir Path root;
    private final Permissions permissions = new Permissions();
    private final ArchiveFile file = new ArchiveFile();
    private ArchiveReadingAccess access;
    private ArchiveReadingAccess.Actor actor;

    @BeforeEach
    void setUp() throws Exception {
        Files.writeString(root.resolve("source.txt"), "archive content");
        var version = new ArchiveFileVersion();
        version.setFileId(31L);
        version.setVersionNo(1);
        version.setStoreKey("source.txt");
        file.setRevoked(0);
        var record = new ArchiveRecord();
        record.setArchiveId(9001L);
        var archiveMapper = (ArchiveMapper) Proxy.newProxyInstance(ArchiveMapper.class.getClassLoader(),
            new Class<?>[]{ArchiveMapper.class}, (proxy, method, args) -> record);
        var fileMapper = (ArchiveFileMapper) Proxy.newProxyInstance(ArchiveFileMapper.class.getClassLoader(),
            new Class<?>[]{ArchiveFileMapper.class}, (proxy, method, args) -> switch (method.getName()) {
                case "selectFile" -> file;
                case "selectVersion" -> version;
                default -> throw new UnsupportedOperationException(method.getName());
            });
        var files = new ArchiveFileService(fileMapper, archiveMapper, null, root.toString(), permissions);
        access = new ArchiveReadingAccess(null, files, permissions, null);
        var user = new SysUser();
        user.setUserId(42L);
        user.setLoginName("reader");
        actor = new ArchiveReadingAccess.Actor(user, permissions);
    }

    @Test
    void previewGrantDoesNotRequireDownloadOrAllowPrint() {
        var opened = access.open(9001, 31, 1, "preview", actor);
        assertEquals(root.resolve("source.txt"), opened.path());
        assertThrows(ServiceException.class, () -> access.open(9001, 31, 1, "download", actor));
        assertThrows(ServiceException.class, () -> access.open(9001, 31, 1, "print", actor));
        assertNull(permissions.user);
    }

    @Test
    void revokingGrantImmediatelyStopsAnExistingReader() {
        assertTrue(access.allowed(9001, "preview", actor));
        permissions.grants.remove(Action.PREVIEW);
        assertFalse(access.allowed(9001, "preview", actor));
        assertThrows(ServiceException.class, () -> access.open(9001, 31, 1, "preview", actor));
        assertNull(permissions.user);
    }

    @Test
    void titleOnlyGrantCannotOpenAttachments() {
        permissions.grants = EnumSet.of(Action.TITLE);
        assertThrows(ServiceException.class, () -> access.archive(9001, actor));
        assertThrows(ServiceException.class, () -> access.open(9001, 31, 1, "preview", actor));
        assertNull(permissions.user);
    }

    @Test
    void revokedAttachmentIsRejectedEvenWithPreviewGrant() {
        file.setRevoked(1);
        assertThrows(ServiceException.class, () -> access.open(9001, 31, 1, "preview", actor));
        assertNull(permissions.user);
    }

    private static class Permissions extends ArchivePermissionService {
        private Long user;
        private Set<Action> grants = EnumSet.of(Action.VIEW, Action.PREVIEW);
        Permissions() { super(null); }
        @Override public <T> T withUser(long userId, Supplier<T> work) {
            user = userId;
            try { return work.get(); }
            finally { user = null; }
        }
        @Override public boolean hasFunction(String permission) {
            assertEquals(42L, user);
            return true;
        }
        @Override public boolean allowed(long id, Action action) {
            assertEquals(42L, user);
            return id == 9001 && grants.contains(action);
        }
        @Override public Actor actor() {
            assertEquals(42L, user);
            return new Actor(42, "reader", 100L, 1, Set.of("arc_user"));
        }
    }
}
