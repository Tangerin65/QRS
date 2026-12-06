package com.ruoyi.system.service;

import com.ruoyi.common.exception.ServiceException;
import org.springframework.stereotype.Service;

@Service
public class ArchiveMaintenanceAccess {
    private final ArchivePermissionService permissions;
    public ArchiveMaintenanceAccess(ArchivePermissionService permissions) { this.permissions = permissions; }
    public void requireConfigurationRead() {
        var actor=require("view");
        if(!actor.isAdmin()&&(!actor.has("arc_system")||actor.has("arc_auditor")))throw new ServiceException("当前岗位无权查看系统配置");
    }
    public ArchivePermissionService.Actor require(String action) {
        var actor = permissions.actor();
        boolean read = java.util.Set.of("view", "export", "print").contains(action);
        if (!actor.isAdmin() && ((!actor.has("arc_system") && !(read && actor.has("arc_auditor")))
                || (!read && actor.has("arc_auditor")))) throw new ServiceException("当前岗位无权执行此操作");
        permissions.requireFunction("arc:maintenance:" + action);
        return actor;
    }
}
