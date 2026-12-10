package com.ruoyi.web.controller.archive;

import com.ruoyi.common.annotation.Log;
import com.ruoyi.common.constant.ShiroConstants;
import com.ruoyi.common.core.controller.BaseController;
import com.ruoyi.common.core.domain.AjaxResult;
import com.ruoyi.common.enums.BusinessType;
import com.ruoyi.common.utils.ServletUtils;
import com.ruoyi.system.service.ArchiveCatalogService;
import com.ruoyi.system.service.ArchiveCatalogService.Change;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.List;
import org.apache.shiro.SecurityUtils;
import org.apache.shiro.authz.annotation.Logical;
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
import org.springframework.web.multipart.MultipartFile;

@Controller
@RequestMapping("/archive/catalog")
public class ArchiveCatalogController extends BaseController {
    private static final String VIEW = "arc:category:view";
    private static final String MANAGE = "arc:category:manage";
    private final ArchiveCatalogService catalog;
    @org.springframework.beans.factory.annotation.Autowired private com.ruoyi.system.service.ArchiveCollectionService collections;

    public ArchiveCatalogController(ArchiveCatalogService catalog) {
        this.catalog = catalog;
    }

    @GetMapping
    @RequiresPermissions(value = {VIEW, "arc:meta:view"}, logical = Logical.OR)
    public String page(Model model) {
        var subject = SecurityUtils.getSubject();
        if (!subject.isPermitted(VIEW)) return "redirect:/archive/meta-template";
        var session = subject.getSession();
        if (session.getAttribute(ShiroConstants.CSRF_TOKEN) == null) {
            session.setAttribute(ShiroConstants.CSRF_TOKEN, ServletUtils.generateToken());
        }
        model.addAttribute("canManage", subject.isPermitted(MANAGE));
        model.addAttribute("canExportArchives", subject.isPermitted("archiveExport"));
        model.addAttribute("canPrintArchives", subject.isPermitted("archivePrint"));
        model.addAttribute("canQueryArchives", subject.isPermitted("archiveView"));
        model.addAttribute("canViewTemplates", subject.isPermitted("arc:meta:view"));
        return "archive/catalog";
    }

    @GetMapping("/entries")
    @ResponseBody
    @RequiresPermissions(VIEW)
    public AjaxResult entries(@RequestParam(defaultValue = "") String keyword, @RequestParam(defaultValue = "") String kind,
                              @RequestParam(defaultValue = "") String status, @RequestParam(defaultValue = "") String sort) {
        return AjaxResult.success(catalog.list(keyword, kind, status, sort));
    }

    @GetMapping("/entries/{id}")
    @ResponseBody
    @RequiresPermissions(VIEW)
    public AjaxResult detail(@PathVariable long id) {
        return AjaxResult.success(catalog.get(id));
    }

    @PostMapping("/entries")
    @ResponseBody
    @RequiresPermissions(value = {VIEW, MANAGE}, logical = Logical.AND)
    @Log(title = "档案分类管理", businessType = BusinessType.UPDATE)
    public AjaxResult save(@RequestBody Change input) {
        return AjaxResult.success(catalog.save(input, getLoginName()));
    }

    @GetMapping("/export")
    @RequiresPermissions(VIEW)
    @Log(title = "档案分类管理", businessType = BusinessType.EXPORT)
    public void export(@RequestParam(defaultValue = "") String keyword, @RequestParam(defaultValue = "") String kind,
                       @RequestParam(defaultValue = "") String status, @RequestParam(defaultValue = "") String sort,
                       @RequestParam(defaultValue = "") String group,
                       HttpServletResponse response) throws IOException {
        var rows = catalog.list(keyword, kind, status, sort);
        if ("category".equals(group)) {
            rows = rows.stream().filter(item -> "fond".equals(item.kind()) || "category".equals(item.kind())).toList();
        } else if ("collection".equals(group)) {
            rows = rows.stream().filter(item -> "collection".equals(item.kind()) || "folder".equals(item.kind())).toList();
        }
        sendWorkbook(response, "archive-catalog.xlsx", false, rows);
    }

    @GetMapping("/form")
    @RequiresPermissions(value = {VIEW, MANAGE}, logical = Logical.AND)
    public void template(HttpServletResponse response) throws IOException {
        sendWorkbook(response, "archive-catalog-template.xlsx", true, List.of());
    }

    @PostMapping("/import")
    @ResponseBody
    @RequiresPermissions(value = {VIEW, MANAGE}, logical = Logical.AND)
    @Log(title = "档案分类管理", businessType = BusinessType.IMPORT)
    public AjaxResult importFile(@RequestParam MultipartFile file) {
        return AjaxResult.success("已导入 " + catalog.importRows(ArchiveCatalogWorkbook.read(file), getLoginName()) + " 条目录。");
    }

    private void sendWorkbook(HttpServletResponse response, String name, boolean template,
                              List<ArchiveCatalogService.Catalog> entries) throws IOException {
        response.setContentType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
        response.setHeader("Content-Disposition", "attachment; filename=" + name);
        var all = template ? List.<ArchiveCatalogService.Catalog>of() : catalog.list(null, null, null, null);
        ArchiveCatalogWorkbook.write(response.getOutputStream(), entries, all, template);
    }
    public record Membership(List<Long> archiveIds) {}
    @GetMapping("/collections/{id}/members") @ResponseBody @RequiresPermissions(VIEW)
    public AjaxResult members(@PathVariable long id,@RequestParam(defaultValue="") String keyword,Long categoryId,
        @RequestParam(defaultValue="false") boolean candidates,@RequestParam(defaultValue="1") int page,@RequestParam(defaultValue="15") int pageSize) {
        return AjaxResult.success(collections.list(id,keyword,categoryId,candidates,page,pageSize));
    }
    @PostMapping("/collections/{id}/members") @ResponseBody @RequiresPermissions({VIEW,MANAGE})
    @Log(title="档案集关联",businessType=BusinessType.INSERT)
    public AjaxResult addMembers(@PathVariable long id,@RequestBody Membership request) {return AjaxResult.success(collections.change(id,request.archiveIds(),true));}
    @PostMapping("/collections/{id}/members/remove") @ResponseBody @RequiresPermissions({VIEW,MANAGE})
    @Log(title="档案集移出",businessType=BusinessType.UPDATE)
    public AjaxResult removeMembers(@PathVariable long id,@RequestBody Membership request) {return AjaxResult.success(collections.change(id,request.archiveIds(),false));}
    @GetMapping("/collections/{id}/export") @RequiresPermissions(VIEW)
    public void exportMembers(@PathVariable long id,@RequestParam(defaultValue="") String keyword,Long categoryId,HttpServletResponse response) throws IOException {
        response.setContentType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");response.setHeader("Content-Disposition","attachment; filename=collection-archives.xlsx");
        ArchiveMetaWorkbook.write(response.getOutputStream(),"档案集成员",List.of("档号","题名","分类","形成日期"),collections.export(id,keyword,categoryId,"export").stream().map(row->List.of(
            String.valueOf(row.get("archive_code")),String.valueOf(row.get("title")),String.valueOf(row.get("category_name")),String.valueOf(row.get("forming_date")))).toList(),List.of());
    }

    @GetMapping("/collections/{id}/print") @ResponseBody @RequiresPermissions(VIEW)
    public AjaxResult printMembers(@PathVariable long id,@RequestParam(defaultValue="") String keyword,Long categoryId){return AjaxResult.success(collections.export(id,keyword,categoryId,"print"));}

}
