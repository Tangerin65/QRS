package com.ruoyi.system.service;

import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.system.domain.ArchiveFileVersion;
import com.ruoyi.system.domain.ArchiveRecord;
import com.ruoyi.system.service.ArchiveReadingAccess.Actor;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class ArchiveReadingPreviewTest {
    @TempDir Path root;
    private PreviewService service;
    private Path source;
    private final List<Boolean> results = new ArrayList<>();
    private boolean downloadAllowed = true, denied;

    @BeforeEach
    void setUp() throws Exception {
        source = Files.writeString(root.resolve("damaged.pdf"), "This is not PDF content");
        service = new PreviewService();
    }

    @Test
    void invalidPdfHasAnActionableMessageAndDoesNotChangeTheOriginal() {
        var error = assertThrows(ServiceException.class, () -> new ArchivePreviewRenderer().inspect(source, "pdf"));
        assertTrue(error.getMessage().contains("重新上传有效的PDF"));
        assertDoesNotThrow(() -> assertEquals("This is not PDF content", Files.readString(source)));
    }

    @Test
    void pcShowsUnavailableWithoutEnablingPrintOrReportingSuccess() throws Exception {
        var document = service.info(1, 2, 1, "print", null, true);
        assertEquals("damaged.pdf", document.get("name"));
        assertEquals(0, document.get("pages"));
        assertEquals(false, document.get("print"));
        assertEquals(true, document.get("download"));
        assertTrue(document.get("error").toString().contains("PDF"));
        assertEquals(List.of(false), results);

        downloadAllowed = false;
        assertEquals(false, service.info(1, 2, 1, "preview", null, true).get("download"));
    }

    @Test
    void mobileStillRejectsAnUnrenderableDocument() {
        assertThrows(ServiceException.class, () -> service.info(1, 2, 1, "preview", null));
        assertEquals(List.of(false), results);
    }

    @Test
    void pcFallbackDoesNotExposeAnUnauthorizedAttachment() {
        denied = true;
        var error = assertThrows(ServiceException.class, () -> service.info(1, 2, 1, "preview", null, true));
        assertEquals("没有此操作权限", error.getMessage());
        assertEquals(List.of(false), results);
    }

    private class PreviewService extends ArchiveReadingService {
        PreviewService() {
            super(new ArchiveReadingAccess(null, null, null, null) {
                @Override public boolean allowed(long id, String action, Actor actor) {
                    return !"download".equals(action) || downloadAllowed;
                }
            }, null, null, null, new ArchivePreviewRenderer(), null,
                root.resolve("preview").toString(), root.resolve("original").toString());
        }

        @Override public Document check(long archiveId, long fileId, int version, String action, Actor actor) {
            if (denied) throw new ServiceException("没有此操作权限");
            var archive = new ArchiveRecord(); archive.setSecretLevel(0);
            var file = new ArchiveFileVersion(); file.setOriginalName("damaged.pdf"); file.setFileType("pdf");
            var rule = new ArchivePreviewRules.Rule(1L, "PDF", "pdf", true, true, true, false, "", "active", 0, 0);
            return new Document(archive, file, rule, source);
        }

        @Override public void log(long archiveId, long fileId, int version, String action, Actor actor, boolean success, String reason) {
            results.add(success);
        }
    }
}
