package com.ruoyi.web.controller.archive;

import com.ruoyi.common.core.controller.BaseController;
import com.ruoyi.common.core.domain.AjaxResult;
import com.ruoyi.common.utils.ShiroUtils;
import com.ruoyi.system.service.*;
import com.ruoyi.system.service.ArchiveReadingAccess.Actor;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;

@Controller
@RequestMapping("/records/reading")
public class ArchiveReadingController extends BaseController {
    private final ArchiveReadingAccess access;
    private final ArchiveReadingService reading;
    private final ArchiveReadingTransfer transfer;
    private final ArchiveCatalogService catalog;
    private final IArchiveService archives;
    private final ArchiveSecretLevels levels;
    public ArchiveReadingController(ArchiveReadingAccess access, ArchiveReadingService reading,
            ArchiveReadingTransfer transfer, ArchiveCatalogService catalog, IArchiveService archives, ArchiveSecretLevels levels) {
        this.access = access; this.reading = reading; this.transfer = transfer; this.catalog = catalog;
        this.archives = archives; this.levels = levels;
    }
    private Actor actor() { return access.actor(ShiroUtils.getUserId()); }

    @GetMapping
    public String page(Model model) {
        actor().require("archiveFileView");
        return "archive/reading";
    }

    @PostMapping("/list")
    @ResponseBody
    public com.ruoyi.common.core.page.TableDataInfo list(@RequestParam(defaultValue="") String keyword,
            @RequestParam(defaultValue="1") int pageNum, @RequestParam(defaultValue="20") int pageSize,
            @RequestParam(defaultValue="createTime") String orderByColumn, @RequestParam(defaultValue="desc") String isAsc) {
        Actor actor = actor(); actor.require("archiveFileView");
        var query = new com.ruoyi.system.domain.ArchiveQuery();
        query.setKeyword(keyword); query.setPageNum(pageNum); query.setPageSize(Math.min(50, pageSize));
        query.setOrderByColumn(orderByColumn); query.setIsAsc(isAsc);
        query.setOwnerName(actor.name()); query.setAdmin(actor.user().isAdmin());
        query.setAllowedCategoryIds(catalog.registrationChoices("", actor::category).stream().map(ArchiveCatalogService.Choice::id).toList());
        query.setMaxSecretLevel(levels.maxAllowed(actor.user().isAdmin(), n -> actor.allows("archiveSecret"+n)));
        var rows = archives.selectArchiveList(query);
        var table = getDataTable(rows); table.setRows(rows.stream().map(ArchiveController.SearchRow::from).toList());
        return table;
    }

    @GetMapping("/{archiveId}")
    public String detailPage(@PathVariable long archiveId, Model model, HttpServletResponse response) {
        Actor actor = actor();
        model.addAttribute("detail", reading.detail(archiveId, actor));
        model.addAttribute("archiveId", archiveId);
        model.addAttribute("canCopy", actor.allows("archiveReadingCopy"));
        model.addAttribute("canMove", actor.allows("archiveReadingMove"));
        model.addAttribute("categories", catalog.registrationChoices("", actor::category));
        response.setHeader("Cache-Control", "no-store");
        return "archive/reading-detail";
    }

    @GetMapping("/{archiveId}/files")
    @ResponseBody
    public AjaxResult detail(@PathVariable long archiveId) { return AjaxResult.success(reading.detail(archiveId, actor())); }

    @GetMapping("/{archiveId}/file/{fileId}/version/{version}/viewer")
    public String viewer(@PathVariable long archiveId, @PathVariable long fileId, @PathVariable int version,
            @RequestParam(defaultValue = "preview") String action, Model model, HttpServletResponse response) throws IOException {
        model.addAttribute("document", reading.info(archiveId, fileId, version, action, actor()));
        model.addAttribute("archiveId", archiveId); model.addAttribute("fileId", fileId);
        model.addAttribute("version", version); model.addAttribute("action", action);
        response.setHeader("Cache-Control", "no-store");
        return "archive/reader";
    }

    @GetMapping("/{archiveId}/file/{fileId}/version/{version}/page/{page}")
    @ResponseBody
    public ResponseEntity<byte[]> image(@PathVariable long archiveId, @PathVariable long fileId, @PathVariable int version,
            @PathVariable int page, @RequestParam(defaultValue = "preview") String action) throws IOException {
        return ResponseEntity.ok().header("Cache-Control", "no-store, private").header("X-Content-Type-Options", "nosniff")
            .header("Content-Security-Policy", "default-src 'none'").contentType(org.springframework.http.MediaType.IMAGE_PNG)
            .body(reading.page(archiveId, fileId, version, page, action, actor()));
    }

    @GetMapping("/{archiveId}/file/{fileId}/version/{version}/download")
    public void download(@PathVariable long archiveId, @PathVariable long fileId, @PathVariable int version,
            HttpServletResponse response) throws IOException {
        download(reading, archiveId, fileId, version, actor(), response);
    }

    @GetMapping("/{archiveId}/download")
    public void downloadBatch(@PathVariable long archiveId, @RequestParam String fileIds,
            HttpServletResponse response) throws IOException {
        Actor actor = actor();
        var ids = fileIds.split(",");
        if (ids.length < 1 || ids.length > 20) throw new com.ruoyi.common.exception.ServiceException("每次请选择1至20个附件");
        var documents = new java.util.ArrayList<ArchiveReadingService.Document>();
        var detail = reading.detail(archiveId, actor);
        @SuppressWarnings("unchecked")
        var files = (java.util.List<java.util.Map<String,Object>>) detail.get("files");
        var seen = new java.util.HashSet<String>();
        for (String id : ids) {
            if (!id.matches("[0-9]{1,19}") || !seen.add(id)) throw new com.ruoyi.common.exception.ServiceException("附件编号无效或重复");
            var file = files.stream().filter(item -> id.equals(item.get("fileId"))).findFirst()
                .orElseThrow(() -> new com.ruoyi.common.exception.ServiceException("附件不存在或无权访问"));
            long fileId = Long.parseLong(id); int version = ((Number)file.get("version")).intValue();
            try { documents.add(reading.check(archiveId, fileId, version, "download", actor)); }
            catch (IOException | RuntimeException e) {
                reading.log(archiveId, fileId, version, "download", actor, false, "批量下载校验失败"); throw e;
            }
        }
        response.setContentType("application/zip"); response.setHeader("Cache-Control", "no-store, private");
        response.setHeader("Content-Disposition", "attachment; filename=archive-"+archiveId+".zip");
        try (var zip = new java.util.zip.ZipOutputStream(response.getOutputStream(), StandardCharsets.UTF_8)) {
            for (var document : documents) {
                var version = document.version();
                String name = version.getOriginalName().replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", "_");
                zip.putNextEntry(new java.util.zip.ZipEntry(version.getFileId()+"-"+name));
                Files.copy(document.source(), zip); zip.closeEntry();
                reading.log(archiveId, version.getFileId(), version.getVersionNo(), "download", actor, true, "批量下载写入ZIP");
            }
        }
    }

    static void download(ArchiveReadingService reading, long archiveId, long fileId, int version, Actor actor,
            HttpServletResponse response) throws IOException {
        try {
            var doc = reading.check(archiveId, fileId, version, "download", actor);
            response.setContentType("application/octet-stream");
            response.setHeader("Cache-Control", "no-store, private");
            response.setHeader("X-Content-Type-Options", "nosniff");
            response.setHeader("Content-Disposition", "attachment; filename*=UTF-8''" +
                URLEncoder.encode(doc.version().getOriginalName(), StandardCharsets.UTF_8).replace("+", "%20"));
            response.setContentLengthLong(Files.size(doc.source()));
            Files.copy(doc.source(), response.getOutputStream());
            reading.log(archiveId, fileId, version, "download", actor, true, "原文件传输完成");
        } catch (IOException | RuntimeException e) {
            reading.log(archiveId, fileId, version, "download", actor, false,
                e instanceof com.ruoyi.common.exception.ServiceException ? e.getMessage() : "文件传输失败");
            throw e;
        }
    }

    @PostMapping("/{archiveId}/transfer")
    @ResponseBody
    public AjaxResult transfer(@PathVariable long archiveId, @RequestParam long categoryId, @RequestParam String operation) throws Exception {
        var record = transfer.transfer(archiveId, categoryId, operation, actor());
        return AjaxResult.success(java.util.Map.of("archiveId", record.getArchiveId().toString(), "archiveCode", record.getArchiveCode()));
    }

    @GetMapping("/statistics")
    @ResponseBody
    public AjaxResult statistics(@RequestParam(defaultValue = "") String from, @RequestParam(defaultValue = "") String to) {
        Actor actor = actor(); actor.require("archiveFileView");
        return AjaxResult.success(reading.statistics(actor, from, to));
    }
}
