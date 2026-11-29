package com.ruoyi.web.controller.archive;

import com.ruoyi.common.annotation.Log;
import com.ruoyi.common.core.controller.BaseController;
import com.ruoyi.common.core.domain.AjaxResult;
import com.ruoyi.common.enums.BusinessType;
import com.ruoyi.system.domain.ArchiveFileVersion;
import com.ruoyi.system.service.ArchiveFileService;
import com.ruoyi.system.service.ArchivePermissionService;
import com.ruoyi.system.service.ArchivePermissionService.Action;
import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;
import org.springframework.format.annotation.DateTimeFormat;
import org.apache.shiro.SecurityUtils;
import org.apache.shiro.authz.annotation.RequiresPermissions;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.util.unit.DataSize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.web.multipart.MultipartFile;

@Controller
@RequestMapping("/records/files")
public class ArchiveFileController extends BaseController {
    private final ArchiveFileService files;
    private final ArchivePermissionService permissions;
    private final long maxFileSize;

    public ArchiveFileController(ArchiveFileService files, ArchivePermissionService permissions,
                                 @Value("${spring.servlet.multipart.max-file-size}") String maxFileSize) {
        this.files = files;
        this.permissions = permissions;
        this.maxFileSize = DataSize.parse(maxFileSize).toBytes();
    }

    @GetMapping("/{archiveId}")
    @RequiresPermissions("archiveFileView")
    public String page(@PathVariable long archiveId, Model model) {
        var archive = files.requireArchive(archiveId, Action.VIEW);
        var subject = SecurityUtils.getSubject();
        model.addAttribute("archive", archive);
        model.addAttribute("canUpload", "DRAFT".equals(archive.getArchiveStatus())
            && permissions.hasFunction("archiveFileUpload") && permissions.allowed(archiveId, Action.EDIT));
        model.addAttribute("canDeleteFiles", "DRAFT".equals(archive.getArchiveStatus())
            && permissions.hasFunction("archiveFileDelete") && permissions.allowed(archiveId, Action.EDIT));
        model.addAttribute("canPreview", permissions.allowed(archiveId, Action.PREVIEW));
        model.addAttribute("canDownload", permissions.allowed(archiveId, Action.DOWNLOAD));
        model.addAttribute("canPrint", permissions.allowed(archiveId, Action.PRINT));
        model.addAttribute("maxFileSize", maxFileSize);
        return "archive/files";
    }

    @GetMapping("/{archiveId}/list")
    @ResponseBody
    @RequiresPermissions("archiveFileView")
    public AjaxResult list(@PathVariable long archiveId) {
        // 兼容原有 Service 签名，分类与密级参数不参与访问判断。
        return AjaxResult.success(files.list(archiveId, getLoginName(), false, id -> true, 0));
    }

    @PostMapping("/{archiveId}/delete/{fileId}")
    @ResponseBody
    @RequiresPermissions({"archiveFileView", "archiveFileDelete"})
    @Log(title = "档案附件记录删除", businessType = BusinessType.DELETE)
    public AjaxResult delete(@PathVariable long archiveId, @PathVariable long fileId) {
        permissions.requireFunction("archiveFileDelete");
        permissions.require(archiveId, Action.EDIT);
        files.delete(archiveId, fileId, getLoginName(), getUserId(), false, id -> true, 0);
        return AjaxResult.success();
    }

    @PostMapping("/{archiveId}/upload")
    @ResponseBody
    @RequiresPermissions({"archiveFileView", "archiveFileUpload"})
    @Log(title = "档案附件上传", businessType = BusinessType.INSERT)
    public AjaxResult upload(@PathVariable long archiveId, @RequestParam("file") MultipartFile file,
        @RequestParam(required = false) String relativePath) throws IOException, NoSuchAlgorithmException {
        permissions.requireFunction("archiveFileUpload");
        permissions.require(archiveId, Action.EDIT);
        return AjaxResult.success(files.upload(archiveId, file, relativePath, getLoginName(), getUserId(),
            false, id -> true, 0));
    }

    @PostMapping("/{archiveId}/statistics")
    @ResponseBody
    @RequiresPermissions("archiveFileView")
    public AjaxResult statistics(@PathVariable long archiveId,
        @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate dateFrom,
        @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate dateTo,
        @RequestParam(required = false) String archiveStatus,
        @RequestParam(defaultValue = "eventType") String groupBy) {
        permissions.require(archiveId, Action.VIEW);
        return AjaxResult.success(files.usageStatistics(archiveId, dateFrom, dateTo, archiveStatus,
            groupBy, getLoginName(), false));
    }

    @GetMapping("/{archiveId}/file/{fileId}/versions/page")
    @RequiresPermissions("archiveFileView")
    public String versionsPage(@PathVariable long archiveId, @PathVariable long fileId, Model model) {
        // 验证档案访问权和附件归属后再打开页面。
        files.versions(archiveId, fileId, getLoginName(), false);
        var archive = files.requireArchive(archiveId, Action.VIEW);
        var subject = SecurityUtils.getSubject();
        model.addAttribute("canRollback", "DRAFT".equals(archive.getArchiveStatus())
            && permissions.hasFunction("archiveFileUpload") && permissions.allowed(archiveId, Action.EDIT));
        model.addAttribute("canPreview", permissions.allowed(archiveId, Action.PREVIEW));
        model.addAttribute("canDownload", permissions.allowed(archiveId, Action.DOWNLOAD));
        model.addAttribute("canPrint", permissions.allowed(archiveId, Action.PRINT));
        model.addAttribute("archiveId", archiveId);
        model.addAttribute("fileId", fileId);
        return "archive/file-versions";
    }

    @GetMapping("/{archiveId}/file/{fileId}/versions")
    @ResponseBody
    @RequiresPermissions("archiveFileView")
    public AjaxResult versions(@PathVariable long archiveId, @PathVariable long fileId) {
        return AjaxResult.success(files.versions(archiveId, fileId, getLoginName(), false));
    }

    @GetMapping("/{archiveId}/file/{fileId}/operations")
    @ResponseBody
    @RequiresPermissions("archiveFileView")
    public AjaxResult operations(@PathVariable long archiveId, @PathVariable long fileId) {
        permissions.require(archiveId, Action.VIEW);
        return AjaxResult.success(files.operations(archiveId, fileId, getLoginName(), false));
    }

    @PostMapping("/{archiveId}/file/{fileId}/versions")
    @ResponseBody
    @RequiresPermissions({"archiveFileView", "archiveFileUpload"})
    @Log(title = "档案附件新增版本", businessType = BusinessType.INSERT)
    public AjaxResult addVersion(@PathVariable long archiveId, @PathVariable long fileId,
        @RequestParam("file") MultipartFile file) throws IOException, NoSuchAlgorithmException {
        permissions.requireFunction("archiveFileUpload");
        return AjaxResult.success(files.addVersion(archiveId, fileId, file, getLoginName(), getUserId(), false));
    }

    @PostMapping("/{archiveId}/file/{fileId}/rollback/{versionNo}")
    @ResponseBody
    @RequiresPermissions({"archiveFileView", "archiveFileUpload"})
    @Log(title = "档案附件版本回退", businessType = BusinessType.UPDATE)
    public AjaxResult rollback(@PathVariable long archiveId, @PathVariable long fileId,
        @PathVariable int versionNo) {
        permissions.requireFunction("archiveFileUpload");
        return AjaxResult.success(files.rollback(archiveId, fileId, versionNo, getLoginName(), getUserId(), false));
    }

    @GetMapping("/{archiveId}/file/{fileId}/compare")
    @ResponseBody
    @RequiresPermissions("archiveFileView")
    public AjaxResult compare(@PathVariable long archiveId, @PathVariable long fileId,
        @RequestParam int leftVersionNo, @RequestParam int rightVersionNo) {
        permissions.require(archiveId, Action.VIEW);
        return AjaxResult.success(files.compare(archiveId, fileId, leftVersionNo, rightVersionNo,
            getLoginName(), false));
    }

    @PostMapping("/{archiveId}/file/{fileId}/revoke")
    @ResponseBody
    @RequiresPermissions({"archiveFileView", "archiveFileDelete"})
    @Log(title = "档案附件撤销", businessType = BusinessType.UPDATE)
    public AjaxResult revoke(@PathVariable long archiveId, @PathVariable long fileId,
        @RequestParam(required = false, defaultValue = "") String reason) {
        permissions.requireFunction("archiveFileDelete");
        permissions.require(archiveId, Action.EDIT);
        files.revoke(archiveId, fileId, reason, getLoginName(), getUserId(), false);
        return AjaxResult.success();
    }

    @GetMapping("/{archiveId}/file/{fileId}/version/{versionNo}/preview")
    @RequiresPermissions({"archiveFileView", "archiveFilePreview"})
    public ResponseEntity<Resource> preview(@PathVariable long archiveId,
        @PathVariable long fileId, @PathVariable int versionNo) throws IOException {
        return fileResponse(archiveId, fileId, versionNo, false, "FILE_PREVIEW");
    }

    @GetMapping("/{archiveId}/file/{fileId}/version/{versionNo}/download")
    @RequiresPermissions({"archiveFileView", "archiveFileDownload"})
    public ResponseEntity<Resource> download(@PathVariable long archiveId,
        @PathVariable long fileId, @PathVariable int versionNo) throws IOException {
        return fileResponse(archiveId, fileId, versionNo, true, "FILE_DOWNLOAD");
    }

    @GetMapping("/{archiveId}/file/{fileId}/version/{versionNo}/print")
    @RequiresPermissions({"archiveFileView", "archiveFilePrint"})
    public ResponseEntity<Resource> print(@PathVariable long archiveId,
        @PathVariable long fileId, @PathVariable int versionNo) throws IOException {
        return fileResponse(archiveId, fileId, versionNo, false, "FILE_PRINT");
    }

    private ResponseEntity<Resource> fileResponse(long archiveId, long fileId,
        int versionNo, boolean attachment, String eventType) throws IOException {
        Action action = switch (eventType) {
            case "FILE_PREVIEW" -> Action.PREVIEW;
            case "FILE_DOWNLOAD" -> Action.DOWNLOAD;
            default -> Action.PRINT;
        };
        var access = files.openVersion(archiveId, fileId, versionNo, action);
        Path path = access.path();
        ArchiveFileVersion version = access.version();
        String filename = URLEncoder.encode(version.getOriginalName(), StandardCharsets.UTF_8)
            .replace("+", "%20");
        String contentType = Files.probeContentType(path);
        MediaType type = contentType == null ? MediaType.APPLICATION_OCTET_STREAM
            : MediaType.parseMediaType(contentType);
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(type);
        headers.setContentLength(Files.size(path));
        headers.set(HttpHeaders.CONTENT_DISPOSITION, (attachment ? "attachment" : "inline")
            + "; filename*=UTF-8''" + filename);
        headers.set("X-Content-Type-Options", "nosniff");
        headers.setCacheControl("no-store");
        // 记录本次利用请求
        files.recordUse(archiveId, fileId, versionNo, eventType, getLoginName(), getUserId(), false);
        return ResponseEntity.ok().headers(headers).body(new FileSystemResource(path));
    }
}
