package com.ruoyi.web.controller.archive;

import java.io.InputStreamReader;
import com.ruoyi.common.annotation.Log;
import com.ruoyi.common.core.controller.BaseController;
import com.ruoyi.common.core.domain.AjaxResult;
import com.ruoyi.common.enums.BusinessType;
import com.ruoyi.system.domain.ArchiveGrant;
import com.ruoyi.system.domain.ArchiveUserGroup;
import com.ruoyi.system.service.ArchivePermissionService;
import jakarta.servlet.http.HttpServletResponse;
import org.apache.shiro.authz.annotation.RequiresPermissions;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

@Controller
@RequestMapping("/archive/permission")
public class ArchivePermissionController extends BaseController {
    private static final String VIEW = "arc:permission:view";
    private static final String MANAGE = "arc:permission:manage";
    private static final String IMPORT = "arc:permission:import";
    private static final String EXPORT = "arc:permission:export";
    private static final String PRINT = "arc:permission:print";
    private static final String AUDIT = "arc:permission:audit";
    private final ArchivePermissionService permissions;
    private final JdbcTemplate db;

    public ArchivePermissionController(ArchivePermissionService permissions, JdbcTemplate db) {
        this.permissions = permissions;
        this.db = db;
    }

    @GetMapping
    @RequiresPermissions(VIEW)
    public String page(@RequestParam(required = false) Long userId, Model model) {
        permissions.desk(false);
        var session = org.apache.shiro.SecurityUtils.getSubject().getSession();
        String key = com.ruoyi.common.constant.ShiroConstants.CSRF_TOKEN;
        if (session.getAttribute(key) == null) session.setAttribute(key, com.ruoyi.common.utils.ServletUtils.generateToken());
        model.addAttribute("csrfToken", session.getAttribute(key));
        var actor = permissions.actor();
        model.addAttribute("canManage", permissions.hasFunction(MANAGE)
                && (actor.isAdmin() || (actor.has("arc_system") && !actor.has("arc_auditor"))));
        model.addAttribute("canImport", permissions.hasFunction(IMPORT));
        model.addAttribute("canExport", permissions.hasFunction(EXPORT));
        model.addAttribute("canPrint", permissions.hasFunction(PRINT));
        model.addAttribute("canAudit", permissions.hasFunction(AUDIT));
        model.addAttribute("userId", userId);
        return "archive/permission";
    }

    @GetMapping("/grants")
    @ResponseBody
    @RequiresPermissions(VIEW)
    public AjaxResult grants(@RequestParam(defaultValue = "") String keyword,
                             @RequestParam(defaultValue = "") String status,
                             @RequestParam(defaultValue = "grantId") String sort,
                             @RequestParam(defaultValue = "desc") String order,
                             @RequestParam(defaultValue = "1") int pageNum,
                             @RequestParam(defaultValue = "20") int pageSize) {
        permissions.desk(false);
        return AjaxResult.success(permissions.grants(keyword, status, sort, order, pageNum, pageSize));
    }

    @GetMapping("/users/{id}/overview")
    @ResponseBody
    @RequiresPermissions(VIEW)
    public AjaxResult userOverview(@PathVariable long id) {
        return AjaxResult.success(permissions.userOverview(id));
    }

    @GetMapping("/grants/{id}")
    @ResponseBody
    @RequiresPermissions(VIEW)
    public AjaxResult grant(@PathVariable long id) {
        permissions.desk(false);
        return AjaxResult.success(permissions.grant(id));
    }

    @PostMapping("/grants")
    @ResponseBody
    @RequiresPermissions(MANAGE)
    @Log(title = "档案授权", businessType = BusinessType.INSERT)
    public AjaxResult saveGrant(@RequestBody ArchiveGrant grant) {
        permissions.desk(true);
        return AjaxResult.success(permissions.save(grant));
    }

    @PostMapping("/grants/{id}/revoke")
    @ResponseBody
    @RequiresPermissions(MANAGE)
    @Log(title = "撤销档案授权", businessType = BusinessType.UPDATE)
    public AjaxResult revoke(@PathVariable long id, @RequestParam String reason) {
        permissions.desk(true);
        permissions.revoke(id, reason);
        return AjaxResult.success();
    }

    @GetMapping("/groups")
    @ResponseBody
    @RequiresPermissions(VIEW)
    public AjaxResult groups(@RequestParam(defaultValue = "") String keyword) {
        return AjaxResult.success(permissions.groups(keyword));
    }

    @PostMapping("/groups")
    @ResponseBody
    @RequiresPermissions(MANAGE)
    @Log(title = "档案用户组", businessType = BusinessType.UPDATE)
    public AjaxResult saveGroup(@RequestBody ArchiveUserGroup group) {
        return AjaxResult.success(permissions.saveGroup(group));
    }

    @PostMapping("/groups/{id}/stop")
    @ResponseBody
    @RequiresPermissions(MANAGE)
    @Log(title = "停用档案用户组", businessType = BusinessType.UPDATE)
    public AjaxResult stopGroup(@PathVariable long id) {
        permissions.stopGroup(id);
        return AjaxResult.success();
    }

    @PostMapping("/users/{id}/secret")
    @ResponseBody
    @RequiresPermissions(MANAGE)
    @Log(title = "调整用户档案密级", businessType = BusinessType.UPDATE)
    public AjaxResult secret(@PathVariable long id, @RequestParam int level) {
        permissions.secret(id, level);
        return AjaxResult.success();
    }

    @GetMapping("/stats")
    @ResponseBody
    @RequiresPermissions(AUDIT)
    public AjaxResult stats() {
        return AjaxResult.success(permissions.stats());
    }

    @GetMapping("/options")
    @ResponseBody
    @RequiresPermissions(VIEW)
    public AjaxResult options() {
        permissions.desk(false);
        return AjaxResult.success(Map.of(
                "groups", db.queryForList("select group_id id,group_name label from arc_user_group order by sort_no,group_id"),
                "users", db.queryForList("select user_id id,login_name label from sys_user where del_flag='0' and status='0' order by login_name"),
                "roles", db.queryForList("select role_id id,role_name label,role_key code from sys_role where del_flag='0' and status='0' order by role_sort,role_id"),
                "depts", db.queryForList("select dept_id id,dept_name label from sys_dept where del_flag='0' and status='0' order by dept_id"),
                "categories", db.queryForList("select category_id id,category_name label,category_path path from arc_category where status='0' order by category_path,sort_no,category_id"),
                "secretLevels", permissions.secretOptions()));
    }

    @GetMapping("/export")
    @ResponseBody
    @RequiresPermissions(EXPORT)
    @Log(title = "导出档案授权", businessType = BusinessType.EXPORT)
    public void export(@RequestParam(defaultValue = "") String keyword,
                       @RequestParam(defaultValue = "") String status, HttpServletResponse response) throws IOException {
        List<ArchiveGrant> grants = permissions.exportGrants(keyword, status);
        csvResponse(response, "archive-grants.csv");
        ArchiveGrantCsv.write(response.getWriter(), grants);
    }

    @GetMapping("/template")
    @RequiresPermissions(IMPORT)
    public void template(HttpServletResponse response) throws IOException {
        permissions.desk(true);
        permissions.requireFunction(IMPORT);
        csvResponse(response, "archive-grants-template.csv");
        ArchiveGrantCsv.write(response.getWriter(), List.of());
    }

    private void csvResponse(HttpServletResponse response, String filename) {
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setContentType("text/csv;charset=UTF-8");
        response.setHeader("Content-Disposition", "attachment; filename=\"" + filename + "\"");
    }

    @PostMapping(value = "/import", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseBody
    @RequiresPermissions(IMPORT)
    @Log(title = "导入档案授权", businessType = BusinessType.IMPORT)
    public AjaxResult importGrants(@RequestParam("file") MultipartFile file) throws IOException {
        permissions.desk(true);
        permissions.requireFunction(IMPORT);
        if (file.isEmpty())
            throw new com.ruoyi.common.exception.ServiceException("请选择授权CSV文件");
        List<ArchiveGrant> grants;
        var decoder = StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
                .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT);
        try (var reader = new InputStreamReader(file.getInputStream(), decoder)) {
            grants = ArchiveGrantCsv.read(reader);
        } catch (java.nio.charset.CharacterCodingException e) {
            throw new com.ruoyi.common.exception.ServiceException("CSV编码无效，请保存为UTF-8编码");
        }
        return AjaxResult.success(Map.of("imported", permissions.importGrants(grants)));
    }

    @GetMapping("/print")
    @RequiresPermissions(PRINT)
    public String print(@RequestParam(defaultValue = "") String keyword,
                        @RequestParam(defaultValue = "") String status, Model model) {
        permissions.desk(false);
        permissions.requireFunction(PRINT);
        model.addAttribute("grants", permissions.printGrants(keyword, status));
        model.addAttribute("printedAt", java.time.LocalDateTime.now());
        return "archive/permission-print";
    }
}
