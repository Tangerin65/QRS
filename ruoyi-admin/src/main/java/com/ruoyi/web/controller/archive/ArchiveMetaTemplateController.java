package com.ruoyi.web.controller.archive;

import com.ruoyi.common.annotation.Log;
import com.ruoyi.common.constant.ShiroConstants;
import com.ruoyi.common.core.controller.BaseController;
import com.ruoyi.common.core.domain.AjaxResult;
import com.ruoyi.common.enums.BusinessType;
import com.ruoyi.common.utils.ServletUtils;
import com.ruoyi.common.utils.ShiroUtils;
import com.ruoyi.system.service.ArchiveCatalogService;
import com.ruoyi.system.service.ArchiveMetaTemplateService;
import com.ruoyi.system.service.ArchiveMetaTemplateService.Change;
import com.ruoyi.system.service.ArchiveMetaTemplateService.Preview;
import com.ruoyi.system.service.ArchiveMetaManagementService;
import com.ruoyi.system.service.ArchiveMetaManagementService.Filter;
import com.ruoyi.system.service.ArchiveTagService;
import com.ruoyi.system.service.ArchiveSecretLevels;
import com.ruoyi.system.service.ArchivePermissionService;
import org.springframework.web.bind.annotation.ModelAttribute;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.List;
import org.springframework.web.multipart.MultipartFile;
import java.util.function.LongPredicate;
import org.apache.shiro.SecurityUtils;
import org.apache.shiro.authz.annotation.RequiresPermissions;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;

@Controller
@RequestMapping("/archive/meta-template")
public class ArchiveMetaTemplateController extends BaseController {
    private static final String VIEW = "arc:meta:view";
    private static final String MANAGE = "arc:meta:manage";
    private final ArchiveCatalogService catalog;
    private final ArchiveMetaTemplateService templates;
    private final ArchiveMetaManagementService management;
    private final ArchiveTagService tags;
    private final ArchiveSecretLevels secretLevels;
    private final ArchivePermissionService permissions;

    public ArchiveMetaTemplateController(ArchiveCatalogService catalog, ArchiveMetaTemplateService templates,
            ArchiveMetaManagementService management, ArchiveTagService tags, ArchiveSecretLevels secretLevels, ArchivePermissionService permissions) {
        this.catalog = catalog;
        this.templates = templates;
        this.management = management; this.tags = tags; this.secretLevels = secretLevels;
        this.permissions = permissions;
    }

    @ModelAttribute
    public void requireConfigurationRole() {
        var actor = permissions.actor();
        if (!actor.isAdmin() && !actor.has("arc_archivist") && !actor.has("arc_system")) {
            throw new com.ruoyi.common.exception.ServiceException("当前岗位没有模板管理权限");
        }
    }

    @GetMapping
    @RequiresPermissions(VIEW)
    public String page(Model model) {
        pageModel(model);
        return "archive/meta-template";
    }

    @GetMapping("/edit")
    @RequiresPermissions(VIEW)
    public String editPage(Model model) {
        pageModel(model);
        return "archive/meta-template-edit";
    }

    private void pageModel(Model model) {
        var subject = SecurityUtils.getSubject();
        var session = subject.getSession();
        if (session.getAttribute(ShiroConstants.CSRF_TOKEN) == null) {
            session.setAttribute(ShiroConstants.CSRF_TOKEN, ServletUtils.generateToken());
        }
        model.addAttribute("canManage", subject.isPermitted(MANAGE));
        model.addAttribute("canQueryArchives", subject.isPermitted("archiveQuery"));
        model.addAttribute("canExportArchives", subject.isPermitted("archiveQuery") && subject.isPermitted("archiveExport"));
        model.addAttribute("canPrintArchives", subject.isPermitted("archiveQuery") && subject.isPermitted("archivePrint"));
        model.addAttribute("categories", catalog.registrationChoices("", categoryScope()));
        model.addAttribute("canViewCatalog", subject.isPermitted("arc:category:view"));
    }

    @GetMapping("/categories/{categoryId}")
    @ResponseBody
    @RequiresPermissions(VIEW)
    public AjaxResult get(@PathVariable long categoryId, @RequestParam(required = false) Integer version) {
        catalog.requireRegistrationCategory(categoryId, categoryScope());
        return AjaxResult.success(templates.get(categoryId, version));
    }

    @PostMapping("/categories/{categoryId}")
    @ResponseBody
    @RequiresPermissions({VIEW, MANAGE})
    @Log(title = "元数据模板", businessType = BusinessType.UPDATE)
    public AjaxResult save(@PathVariable long categoryId, @RequestBody Change change) {
        return AjaxResult.success(templates.save(categoryId, change, getLoginName(), categoryScope()));
    }

    @PostMapping("/categories/{categoryId}/validate")
    @ResponseBody
    @RequiresPermissions(VIEW)
    public AjaxResult validate(@PathVariable long categoryId, @RequestBody Preview preview) {
        catalog.requireRegistrationCategory(categoryId, categoryScope());
        // 预览使用页面提交的字段定义，未保存的改动也可以试填。
        var errors = templates.validateValues(preview);
        java.util.Map<String,Object> values = new java.util.LinkedHashMap<>();
        if (preview.values() != null) values.putAll(preview.values());
        errors.putAll(templates.validateUniqueFields(categoryId, preview.fields(), null, values));
        return AjaxResult.success(errors);
    }

    private LongPredicate categoryScope() {
        // 模板属于配置数据，业务档案另由数据授权范围控制。
        var subject = SecurityUtils.getSubject();
        var actor = permissions.actor();
        boolean all = actor.isAdmin() || actor.has("arc_system") || actor.has("arc_archivist");
        return id -> all || subject.isPermitted("archiveCategory_" + id);
    }

    @GetMapping("/list") @ResponseBody @RequiresPermissions(VIEW)
    public AjaxResult list(Filter filter) { return AjaxResult.success(management.list(filter, getUserId(), categoryScope())); }

    @GetMapping("/statistics") @ResponseBody @RequiresPermissions(VIEW)
    public AjaxResult statistics(Filter filter) {
        return AjaxResult.success(management.statistics(filter, getUserId(), categoryScope(), permissions.actor().secret()));
    }

    @GetMapping("/categories/{categoryId}/detail") @ResponseBody @RequiresPermissions(VIEW)
    public AjaxResult detail(@PathVariable long categoryId, @RequestParam(required = false) Integer version) {
        return AjaxResult.success(management.detail(categoryId, version, categoryScope()));
    }

    @PostMapping("/categories/{categoryId}/state") @ResponseBody @RequiresPermissions({VIEW, MANAGE})
    @Log(title = "模板启停", businessType = BusinessType.UPDATE)
    public AjaxResult state(@PathVariable long categoryId, @RequestBody ArchiveMetaManagementService.State state) {
        return AjaxResult.success(management.state(categoryId, state, getLoginName(), categoryScope()));
    }

    @PostMapping("/categories/{categoryId}/favorite") @ResponseBody @RequiresPermissions(VIEW)
    public AjaxResult favorite(@PathVariable long categoryId, @RequestBody java.util.Map<String, Boolean> value) {
        if (value.get("favorite") == null) return AjaxResult.error("请选择收藏状态");
        management.favorite(categoryId, getUserId(), value.get("favorite"), categoryScope()); return AjaxResult.success();
    }

    @GetMapping("/export") @RequiresPermissions(VIEW)
    public void export(Filter filter, HttpServletResponse response) throws IOException {
        download(response, "metadata-templates.xlsx");
        var rows = management.rows(filter, getUserId(), categoryScope()).stream().map(row -> List.of(
            row.get("categoryCode").toString(), row.get("categoryName").toString(), row.get("name").toString(),
            row.get("version").toString(), row.get("fieldCount").toString(), row.get("requiredCount").toString(),
            row.get("uniqueCount").toString(), stateName(row.get("state").toString()), row.get("creator").toString(), row.get("created").toString())).toList();
        ArchiveMetaWorkbook.write(response.getOutputStream(), "模板清单", List.of("分类编码", "分类路径", "模板名称", "版本", "字段数", "必填数", "唯一数", "状态", "创建人", "创建时间"), rows, List.of());
    }

    @GetMapping("/categories/{categoryId}/export") @RequiresPermissions(VIEW)
    public void exportFields(@PathVariable long categoryId, @RequestParam(required = false) Integer version,
            HttpServletResponse response) throws IOException {
        var template = ((ArchiveMetaTemplateService.Template) management.detail(categoryId, version, categoryScope()).get("template"));
        download(response, "metadata-fields.xlsx");
        ArchiveMetaWorkbook.write(response.getOutputStream(), "字段", ArchiveMetaWorkbook.FIELDS,
            template.fields().stream().map(f -> List.of(f.key(), f.label(), f.type(), f.required() ? "是" : "否", f.unique() ? "是" : "否")).toList(),
            List.of("模板名称：" + template.name(), "导入会在所选分类下保存新版本，保留已有版本。", "类型填写text、number或date；必填和唯一填写是或否。", "唯一范围为同一分类中未撤销档案的同一字段，空值不参与比较。"));
    }

    @PostMapping("/categories/{categoryId}/import") @ResponseBody @RequiresPermissions({VIEW, MANAGE})
    @Log(title = "模板字段导入", businessType = BusinessType.IMPORT)
    public AjaxResult importFields(@PathVariable long categoryId, @RequestParam MultipartFile file,
            @RequestParam Integer expectedVersion, @RequestParam String name) {
        return AjaxResult.success(templates.save(categoryId, new Change(expectedVersion, name, ArchiveMetaWorkbook.readFields(file)), getLoginName(), categoryScope()));
    }

    @GetMapping("/tags") @RequiresPermissions(VIEW)
    public String tagsPage(Model model) { page(model); return "archive/meta-tags"; }

    @GetMapping("/tags/list") @ResponseBody @RequiresPermissions(VIEW)
    public AjaxResult tags(@RequestParam(defaultValue = "") String keyword, @RequestParam(required = false) Boolean enabled) {
        return AjaxResult.success(tags.list(keyword, enabled));
    }

    @PostMapping("/tags/save") @ResponseBody @RequiresPermissions({VIEW, MANAGE})
    @Log(title = "档案标签", businessType = BusinessType.UPDATE)
    public AjaxResult saveTag(@RequestBody ArchiveTagService.Change change) { return AjaxResult.success(tags.save(change, getLoginName())); }

    @GetMapping("/tags/export") @RequiresPermissions(VIEW)
    public void exportTags(@RequestParam(defaultValue = "") String keyword, @RequestParam(required = false) Boolean enabled,
            @RequestParam(defaultValue = "false") boolean form, @RequestParam(required = false) Long tagId,
            @RequestParam(defaultValue = "name") String sort, HttpServletResponse response) throws IOException {
        java.util.Comparator<ArchiveTagService.Tag> order = switch (sort) {
            case "name" -> java.util.Comparator.comparing(ArchiveTagService.Tag::name);
            case "nameDesc" -> java.util.Comparator.comparing(ArchiveTagService.Tag::name).reversed();
            case "state" -> java.util.Comparator.comparing(ArchiveTagService.Tag::enabled).reversed().thenComparing(ArchiveTagService.Tag::name);
            default -> throw new com.ruoyi.common.exception.ServiceException("排序方式无效");
        };
        download(response, "archive-tags.xlsx");
        ArchiveMetaWorkbook.write(response.getOutputStream(), "标签", ArchiveMetaWorkbook.TAGS,
            form ? List.of() : tags.list(keyword, enabled).stream().filter(t -> tagId == null || tagId.equals(t.id())).sorted(order).map(t -> List.of(t.name(), t.color(), t.enabled() ? "启用" : "停用")).toList(),
            List.of("颜色填写green、blue、orange、purple、red或gray。", "状态填写启用或停用；标签名称不可重复，最多64个字符。", "出现无效记录时整批不导入，已有标签通过页面修改。"));
    }

    @PostMapping("/tags/import") @ResponseBody @RequiresPermissions({VIEW, MANAGE})
    @Log(title = "标签导入", businessType = BusinessType.IMPORT)
    public AjaxResult importTags(@RequestParam MultipartFile file) { return AjaxResult.success(tags.importTags(ArchiveMetaWorkbook.readTags(file), getLoginName())); }

    private static String stateName(String state) { return switch (state) { case "enabled" -> "启用"; case "disabled" -> "停用"; default -> "未配置"; }; }
    private static void download(HttpServletResponse response, String filename) {
        response.setContentType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
        response.setHeader("Content-Disposition", "attachment; filename=" + filename);
    }
}
