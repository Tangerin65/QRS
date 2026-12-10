package com.ruoyi.web.controller.archive;

import com.ruoyi.common.annotation.Log;
import com.ruoyi.common.core.domain.AjaxResult;
import com.ruoyi.common.enums.BusinessType;
import com.ruoyi.system.service.ArchivePermissionService;
import org.apache.shiro.authz.annotation.RequiresPermissions;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;

import java.util.Set;

@Controller
@RequestMapping("/archive/permission")
public class ArchivePermissionController {
    //档案权限管理使用的授权标识
    private static final String VIEW = "arc:permission:view";
    private static final String MANAGE = "arc:permission:manage";
    private static final String PRINT = "arc:permission:print";
    private final ArchivePermissionService permissions;

    public ArchivePermissionController(ArchivePermissionService permissions) {
        this.permissions = permissions;
    }

    @GetMapping
    @RequiresPermissions(VIEW)
    public String page(Model model) {
        permissions.desk(false);
        var session = org.apache.shiro.SecurityUtils.getSubject().getSession();
        String key = com.ruoyi.common.constant.ShiroConstants.CSRF_TOKEN;
        if (session.getAttribute(key) == null) session.setAttribute(key, com.ruoyi.common.utils.ServletUtils.generateToken());
        model.addAttribute("csrfToken", session.getAttribute(key));
        var actor = permissions.actor();
        model.addAttribute("canManage", permissions.hasFunction(MANAGE)
                && (actor.isAdmin() || (actor.has("arc_system") && !actor.has("arc_auditor"))));
        model.addAttribute("canPrint", permissions.hasFunction(PRINT));
        return "archive/permission";
    }

    @GetMapping("/matrix")
    @ResponseBody
    @RequiresPermissions(VIEW)
    public AjaxResult matrix() {
        return AjaxResult.success(permissions.rolePermissionMatrix());
    }

    @PostMapping("/matrix/{roleId}")
    @ResponseBody
    @RequiresPermissions(MANAGE)
    @Log(title = "档案角色权限矩阵", businessType = BusinessType.UPDATE)
    public AjaxResult updateMatrix(@PathVariable long roleId, @RequestBody MatrixUpdate update) {
        permissions.updateRolePermissionMatrix(roleId, update.actions());
        com.ruoyi.framework.shiro.util.AuthorizationUtils.clearAllCachedAuthorizationInfo();
        return AjaxResult.success();
    }

    @GetMapping("/print")
    @RequiresPermissions(PRINT)
    public String print(Model model) {
        permissions.desk(false);
        permissions.requireFunction(PRINT);
        model.addAttribute("matrix", permissions.rolePermissionMatrix());
        model.addAttribute("printedAt", java.time.LocalDateTime.now());
        return "archive/permission-print";
    }

    public record MatrixUpdate(Set<String> actions) { }
}
