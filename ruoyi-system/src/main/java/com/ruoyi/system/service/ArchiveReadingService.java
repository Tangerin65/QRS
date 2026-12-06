package com.ruoyi.system.service;

import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.system.domain.ArchiveFileVersion;
import com.ruoyi.system.domain.ArchiveRecord;
import com.ruoyi.system.mapper.ArchiveMapper;
import com.ruoyi.system.service.ArchiveReadingAccess.Actor;
import java.awt.AlphaComposite;
import java.awt.Color;
import java.awt.Font;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.LocalDate;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import javax.imageio.ImageIO;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

@Service
public class ArchiveReadingService {
    public record Document(ArchiveRecord archive, ArchiveFileVersion version, ArchivePreviewRules.Rule rule, Path source) {}
    private final ArchiveReadingAccess access;
    private final ArchiveFileService files;
    private final ArchiveMapper archives;
    private final ArchivePreviewRules rules;
    private final ArchivePreviewRenderer renderer;
    private final JdbcTemplate jdbc;
    private final Path previewRoot;

    public ArchiveReadingService(ArchiveReadingAccess access, ArchiveFileService files,
            ArchiveMapper archives, ArchivePreviewRules rules, ArchivePreviewRenderer renderer, JdbcTemplate jdbc,
            @Value("${archive.preview-root:${archive.file-root}/../archivePreviews}") String previewRoot,
            @Value("${archive.file-root}") String originalRoot) {
        this.access = access; this.files = files; this.archives = archives;
        this.rules = rules; this.renderer = renderer; this.jdbc = jdbc;
        this.previewRoot = Path.of(previewRoot).toAbsolutePath().normalize();
        if (this.previewRoot.startsWith(Path.of(originalRoot).toAbsolutePath().normalize()))
            throw new IllegalArgumentException("预览目录必须独立于原文目录");
    }

    public Map<String, Object> detail(long archiveId, Actor actor) {
        ArchiveRecord archive = access.archive(archiveId, actor);
        var data = new LinkedHashMap<String, Object>();
        data.put("archiveId", Long.toString(archiveId)); data.put("archiveCode", archive.getArchiveCode());
        data.put("title", archive.getTitle()); data.put("summary", archive.getSummary());
        data.put("categoryName", archive.getCategoryName()); data.put("archiveStatus", archive.getArchiveStatus());
        boolean canPreview = access.allowed(archiveId, "preview", actor);
        boolean canDownload = access.allowed(archiveId, "download", actor);
        boolean canPrint = access.allowed(archiveId, "print", actor);
        data.put("files", access.files(archiveId, actor).stream().map(file -> {
            var row = new LinkedHashMap<String, Object>();
            row.put("fileId", file.getFileId().toString()); row.put("name", file.getDisplayName());
            row.put("extension", file.getFileType()); row.put("size", file.getFileSize()); row.put("version", file.getCurrentVersionNo());
            var matches = rules.list("", file.getFileType(), "active", "");
            var rule = matches.isEmpty() ? null : matches.get(0);
            row.put("preview", rule != null && rule.preview() && canPreview);
            row.put("download", rule != null && rule.download() && canDownload);
            row.put("print", rule != null && rule.print() && canPrint);
            return row;
        }).toList());
        return data;
    }

    public Document check(long archiveId, long fileId, int version, String action, Actor actor) throws IOException {
        if (!Set.of("preview", "download", "print").contains(action)) throw new ServiceException("利用动作无效");
        actor.require(switch (action) { case "download" -> "archiveFileDownload"; case "print" -> "archiveFilePrint"; default -> "archiveFilePreview"; });
        ArchiveRecord archive = access.archive(archiveId, actor);
        var opened = access.open(archiveId, fileId, version, action, actor);
        ArchiveFileVersion file = opened.version();
        var rule = rules.active(file.getFileType());
        if (!(switch (action) { case "download" -> rule.download(); case "print" -> rule.print(); default -> rule.preview(); }))
            throw new ServiceException("当前格式规则禁止此操作");
        Path source = opened.path();
        if (Files.size(source) != file.getFileSize() || !digest(source).equalsIgnoreCase(file.getSha256()))
            throw new ServiceException("原文件完整性校验失败，请联系管理员");
        if (!action.equals("download") && Files.size(source) > 20L * 1024 * 1024)
            throw new ServiceException("在线预览仅支持20MB以内文件");
        return new Document(archive, file, rule, source);
    }

    public Map<String, Object> info(long archiveId, long fileId, int version, String action, Actor actor) throws IOException {
        return info(archiveId, fileId, version, action, actor, false);
    }

    public Map<String, Object> info(long archiveId, long fileId, int version, String action, Actor actor,
            boolean showUnavailable) throws IOException {
        if (!Set.of("preview", "print").contains(action)) throw new ServiceException("阅览动作无效");
        try {
            Document doc = check(archiveId, fileId, version, action, actor);
            var data = new LinkedHashMap<String, Object>();
            data.put("name", doc.version().getOriginalName()); data.put("version", version);
            data.put("download", doc.rule().download() && access.allowed(archiveId, "download", actor));
            data.put("print", doc.rule().print() && access.allowed(archiveId, "print", actor));
            data.put("watermark", doc.rule().watermark() || doc.archive().getSecretLevel() > 0);
            try {
                var info = renderer.inspect(doc.source(), doc.version().getFileType());
                basePage(doc, 1, info);
                data.put("pages", info.pages()); data.put("note", info.note()); data.put("renderer", info.renderer());
            } catch (IOException | RuntimeException e) {
                if (!showUnavailable) throw e;
                String reason = readable(e).getMessage();
                data.put("error", reason); data.put("pages", 0); data.put("note", ""); data.put("print", false);
                log(archiveId, fileId, version, action, actor, false, reason);
                return data;
            }
            log(archiveId, fileId, version, action, actor, true, "打开阅读副本");
            return data;
        } catch (IOException | RuntimeException e) {
            log(archiveId, fileId, version, action, actor, false, message(e));
            throw readable(e);
        }
    }

    public byte[] page(long archiveId, long fileId, int version, int page, String action, Actor actor) throws IOException {
        if (!Set.of("preview", "print").contains(action)) throw new ServiceException("阅览动作无效");
        try {
            Document doc = check(archiveId, fileId, version, action, actor);
            var info = renderer.inspect(doc.source(), doc.version().getFileType());
            if (page < 1 || page > info.pages()) throw new ServiceException("页码超出范围");
            Path base = basePage(doc, page, info);
            BufferedImage image = ImageIO.read(base.toFile());
            if (doc.rule().watermark() || doc.archive().getSecretLevel() > 0) watermark(image, doc.rule().watermarkText(), actor);
            var output = new ByteArrayOutputStream(); ImageIO.write(image, "png", output);
            log(archiveId, fileId, version, action, actor, true, "阅读副本第" + page + "页");
            return output.toByteArray();
        } catch (IOException | RuntimeException e) {
            log(archiveId, fileId, version, action, actor, false, message(e));
            throw readable(e);
        }
    }

    private Path basePage(Document doc, int page, ArchivePreviewRenderer.Info info) throws IOException {
        var version = doc.version();
        Path folder = previewRoot.resolve(version.getFileId() + "/" + version.getVersionNo() + "/" + version.getSha256());
        Files.createDirectories(folder);
        Path path = folder.resolve(page + ".png");
        if (!Files.isRegularFile(path)) {
            BufferedImage image = renderer.render(doc.source(), version.getFileType(), page);
            Path temporary = Files.createTempFile(folder, "page-", ".tmp");
            try {
                ImageIO.write(image, "png", temporary.toFile());
                Files.move(temporary, path, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            } finally { Files.deleteIfExists(temporary); }
        }
        jdbc.update("""
            insert into arc_preview_copy(file_id,version_no,source_sha256,page_no,preview_key,preview_sha256,renderer,report)
            values(?,?,?,?,?,?,?,?) on duplicate key update preview_key=values(preview_key),
              preview_sha256=values(preview_sha256),renderer=values(renderer),report=values(report)
            """, version.getFileId(), version.getVersionNo(), version.getSha256(), page,
            previewRoot.relativize(path).toString().replace('\\', '/'), digest(path), info.renderer(), info.note());
        return path;
    }

    private void watermark(BufferedImage image, String text, Actor actor) {
        var g = image.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, 0.22f));
        g.setColor(new Color(70, 80, 100)); g.setFont(new Font("Microsoft YaHei", Font.PLAIN, 24));
        String value = (text == null || text.isBlank() ? "档案阅览" : text) + " · " + actor.name() + " · " + LocalDate.now();
        for (int y = 100; y < image.getHeight(); y += 260)
            for (int x = 30; x < image.getWidth(); x += 650) {
                var saved = g.getTransform(); g.rotate(-Math.PI / 9, x, y); g.drawString(value, x, y); g.setTransform(saved);
            }
        g.dispose();
    }

    public void log(long archiveId, long fileId, int version, String action, Actor actor, boolean success, String reason) {
        String event = "FILE_" + action.toUpperCase(java.util.Locale.ROOT);
        String detail = "[file:" + fileId + "] V" + version + " " + (success ? "成功" : "失败") + "：" + reason;
        String safeReason = reason == null ? "" : reason.substring(0, Math.min(reason.length(), 200));
        jdbc.update("""
            insert into arc_reading_use(archive_id,file_id,version_no,actor_id,actor_name,action,result,reason)
            values(?,?,?,?,?,?,?,?)
            """, archiveId, fileId, version, actor.id(), actor.name(), action, success ? "success" : "failure", safeReason);
        var record = jdbc.queryForList("select archive_code from arc_archive where archive_id=?", String.class, archiveId);
        archives.insertAudit(archiveId, record.isEmpty() ? "" : record.get(0), event, actor.id(), actor.name(), detail);
    }

    public List<Map<String, Object>> statistics(Actor actor, String from, String to) {
        LocalDate start = statisticsDate(from), end = statisticsDate(to);
        if (start != null && end != null && start.isAfter(end))
            throw new ServiceException("开始日期不能晚于结束日期");
        StringBuilder sql = new StringBuilder("select action,result,count(*) total from arc_reading_use where actor_id=?");
        var arguments = new java.util.ArrayList<Object>();
        arguments.add(actor.id());
        if (start != null) {
            sql.append(" and create_time>=?");
            arguments.add(java.sql.Timestamp.valueOf(start.atStartOfDay()));
        }
        if (end != null) {
            sql.append(" and create_time<date_add(?,interval 1 day)");
            arguments.add(java.sql.Timestamp.valueOf(end.atStartOfDay()));
        }
        sql.append(" group by action,result order by action,result");
        return jdbc.queryForList(sql.toString(), arguments.toArray());
    }

    private LocalDate statisticsDate(String value) {
        if (value == null || value.isBlank()) return null;
        try { return LocalDate.parse(value.strip()); }
        catch (java.time.format.DateTimeParseException e) { throw new ServiceException("统计日期格式无效，请重新选择日期"); }
    }

    public static String digest(Path path) throws IOException {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            try (var input = Files.newInputStream(path)) {
                byte[] buffer = new byte[8192]; int count;
                while ((count = input.read(buffer)) != -1) digest.update(buffer, 0, count);
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (java.security.NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }

    private String message(Exception e) { return e instanceof ServiceException ? e.getMessage() : "文件无法解析或读取"; }
    private ServiceException readable(Exception e) { return e instanceof ServiceException service ? service : new ServiceException("文件无法解析或读取，请核对文件内容"); }
}
