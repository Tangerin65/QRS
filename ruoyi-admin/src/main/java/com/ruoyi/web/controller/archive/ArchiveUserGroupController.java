package com.ruoyi.web.controller.archive;

import com.ruoyi.common.constant.ShiroConstants;
import com.ruoyi.common.core.domain.AjaxResult;
import com.ruoyi.common.utils.ServletUtils;
import com.ruoyi.system.domain.ArchiveGrant;
import com.ruoyi.system.service.ArchivePermissionService;
import com.ruoyi.system.service.ArchiveUserGroupService;
import org.apache.shiro.SecurityUtils;
import org.apache.shiro.authz.annotation.RequiresPermissions;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@Controller
@RequestMapping("/archive/group")
public class ArchiveUserGroupController {
    private final ArchiveUserGroupService groups;
    private final ArchivePermissionService permissions;

    //注入用户组服务和权限服务
    public ArchiveUserGroupController(ArchiveUserGroupService groups, ArchivePermissionService permissions) {
        this.groups = groups;
        this.permissions = permissions;
    }

    //打开管理页并沿用现有读写权限和CSRF令牌
    @GetMapping
    @RequiresPermissions("arc:permission:view")
    public String page(Model model) {
        permissions.desk(false);
        var session = SecurityUtils.getSubject().getSession();
        if (session.getAttribute(ShiroConstants.CSRF_TOKEN) == null) {
            session.setAttribute(ShiroConstants.CSRF_TOKEN, ServletUtils.generateToken());
        }
        model.addAttribute("csrfToken", session.getAttribute(ShiroConstants.CSRF_TOKEN));
        var actor = permissions.actor();
        model.addAttribute("canManage", permissions.hasFunction("arc:permission:manage")
                && (actor.isAdmin() || (actor.has("arc_system") && !actor.has("arc_auditor"))));
        return "archive/group";
    }

    //查询用户组列表
    @GetMapping("/list")
    @ResponseBody
    @RequiresPermissions("arc:permission:view")
    public AjaxResult list(@RequestParam(defaultValue = "") String name,
                           @RequestParam(defaultValue = "") String type,
                           @RequestParam(defaultValue = "") String status) {
        return AjaxResult.success(groups.list(name, type, status));
    }

    //查询页面选项
    @GetMapping("/options")
    @ResponseBody
    @RequiresPermissions("arc:permission:view")
    public AjaxResult options() {
        return AjaxResult.success(groups.options());
    }

    //创建或更新组，状态变更通过同一入口保存
    @PostMapping
    @ResponseBody
    @RequiresPermissions("arc:permission:manage")
    public AjaxResult save(@RequestBody ArchiveUserGroupService.Group group) {
        groups.save(group);
        return AjaxResult.success();
    }

    //删除没有成员和有效授权的组
    @PostMapping("/{id}/delete")
    @ResponseBody
    @RequiresPermissions("arc:permission:manage")
    public AjaxResult delete(@PathVariable long id) {
        groups.delete(id);
        return AjaxResult.success();
    }

    //按姓名或部门查询候选成员和入组状态
    @GetMapping("/{id}/users")
    @ResponseBody
    @RequiresPermissions("arc:permission:view")
    public AjaxResult users(@PathVariable long id, @RequestParam(defaultValue = "") String name,
                            @RequestParam(required = false) Long deptId) {
        return AjaxResult.success(groups.users(id, name, deptId));
    }

    //承载批量成员操作参数
    public record Members(List<Long> userIds, boolean add) { }

    //批量增减成员
    @PostMapping("/{id}/members")
    @ResponseBody
    @RequiresPermissions("arc:permission:manage")
    public AjaxResult members(@PathVariable long id, @RequestBody Members input) {
        groups.members(id, input.userIds(), input.add());
        return AjaxResult.success();
    }

    //查询组授权
    @GetMapping("/{id}/grants")
    @ResponseBody
    @RequiresPermissions("arc:permission:view")
    public AjaxResult grants(@PathVariable long id) {
        return AjaxResult.success(groups.grants(id));
    }

    //保存组授权
    @PostMapping("/{id}/grants")
    @ResponseBody
    @RequiresPermissions("arc:permission:manage")
    public AjaxResult saveGrant(@PathVariable long id, @RequestBody ArchiveGrant grant) {
        groups.saveGrant(id, grant);
        return AjaxResult.success();
    }

    //撤销组授权
    @PostMapping("/{id}/grants/{grantId}/revoke")
    @ResponseBody
    @RequiresPermissions("arc:permission:manage")
    public AjaxResult revoke(@PathVariable long id, @PathVariable long grantId) {
        groups.revoke(id, grantId);
        return AjaxResult.success();
    }

}
