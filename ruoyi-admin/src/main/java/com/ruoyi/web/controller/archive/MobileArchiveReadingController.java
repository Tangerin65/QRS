package com.ruoyi.web.controller.archive;

import com.ruoyi.common.annotation.Anonymous;
import com.ruoyi.common.core.domain.AjaxResult;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.system.service.ArchiveReadingAccess;
import com.ruoyi.system.service.ArchiveReadingService;
import com.ruoyi.web.controller.mobile.MobileApiSupport;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@Anonymous
@RestController
@RequestMapping("/api/mobile/reading")
public class MobileArchiveReadingController extends MobileApiSupport {
    private final ArchiveReadingAccess access;
    private final ArchiveReadingService reading;
    public MobileArchiveReadingController(ArchiveReadingAccess access, ArchiveReadingService reading) {
        this.access = access; this.reading = reading;
    }

    @GetMapping("/{archiveId}")
    public ResponseEntity<AjaxResult> detail(@RequestHeader(value="Authorization", required=false) String header,
            @PathVariable long archiveId) {
        return ResponseEntity.ok().header("Cache-Control", "no-store").body(AjaxResult.success(reading.detail(archiveId, access.mobile(header))));
    }

    @GetMapping("/{archiveId}/file/{fileId}/version/{version}/info")
    public ResponseEntity<AjaxResult> info(@RequestHeader(value="Authorization", required=false) String header,
            @PathVariable long archiveId, @PathVariable long fileId, @PathVariable int version) throws IOException {
        return ResponseEntity.ok().header("Cache-Control", "no-store")
            .body(AjaxResult.success(reading.info(archiveId, fileId, version, "preview", access.mobile(header))));
    }

    @GetMapping("/{archiveId}/file/{fileId}/version/{version}/page/{page}")
    public ResponseEntity<byte[]> page(@RequestHeader(value="Authorization", required=false) String header,
            @PathVariable long archiveId, @PathVariable long fileId, @PathVariable int version, @PathVariable int page) throws IOException {
        return ResponseEntity.ok().header("Cache-Control", "no-store, private").header("X-Content-Type-Options", "nosniff")
            .contentType(MediaType.IMAGE_PNG).body(reading.page(archiveId, fileId, version, page, "preview", access.mobile(header)));
    }

    @GetMapping("/{archiveId}/file/{fileId}/version/{version}/download")
    public void download(@RequestHeader(value="Authorization", required=false) String header,
            @PathVariable long archiveId, @PathVariable long fileId, @PathVariable int version,
            HttpServletResponse response) throws IOException {
        ArchiveReadingController.download(reading, archiveId, fileId, version, access.mobile(header), response);
    }

    @Override
    @ExceptionHandler(ServiceException.class)
    public ResponseEntity<java.util.Map<String, Object>> handleService(ServiceException error) {
        return ResponseEntity.badRequest().body(java.util.Map.of("code", 400, "msg", error.getMessage()));
    }
}
