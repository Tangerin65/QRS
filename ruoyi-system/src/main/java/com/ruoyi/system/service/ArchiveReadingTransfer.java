package com.ruoyi.system.service;

import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.system.domain.ArchiveRecord;
import com.ruoyi.system.mapper.ArchiveFileMapper;
import com.ruoyi.system.mapper.ArchiveMapper;
import com.ruoyi.system.service.ArchiveReadingAccess.Actor;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

@Service
public class ArchiveReadingTransfer {
    private final ArchiveReadingAccess access;
    private final ArchiveFileService files;
    private final ArchiveFileMapper fileMapper;
    private final ArchiveMapper mapper;
    private final IArchiveService archives;
    private final ArchiveSecretLevels levels;
    private final ArchivePreviewRules rules;

    public ArchiveReadingTransfer(ArchiveReadingAccess access, ArchiveFileService files, ArchiveFileMapper fileMapper,
            ArchiveMapper mapper, IArchiveService archives, ArchiveSecretLevels levels, ArchivePreviewRules rules) {
        this.access = access; this.files = files; this.fileMapper = fileMapper; this.mapper = mapper;
        this.archives = archives; this.levels = levels;
        this.rules = rules;
    }

    @Transactional(rollbackFor = Exception.class)
    public ArchiveRecord transfer(long id, long categoryId, String operation, Actor actor) throws Exception {
        if (!java.util.Set.of("copy", "move").contains(operation)) throw new ServiceException("请选择复制或移动");
        actor.require(operation.equals("copy") ? "archiveReadingCopy" : "archiveReadingMove");
        fileMapper.lockArchive(id);
        ArchiveRecord source = access.archive(id, actor);
        int max = levels.maxAllowed(actor.user().isAdmin(), level -> actor.allows("archiveSecret" + level));
        ArchiveRecord target = new ArchiveRecord();
        target.setTitle(source.getTitle()); target.setFormingDate(source.getFormingDate());
        target.setCategoryId(categoryId); target.setSecretLevel(source.getSecretLevel());
        target.setRetentionCode(source.getRetentionCode()); target.setSummary(source.getSummary());
        target.setMetadataJson(source.getMetadataJson());
        if ("move".equals(operation)) {
            actor.require("archiveEdit");
            if (!"DRAFT".equals(source.getArchiveStatus())) throw new ServiceException("只有草稿可以移动，正式登记档案须走受控更正流程");
            if (source.getCategoryId() == categoryId) throw new ServiceException("请选择不同的目标分类");
            target.setArchiveId(id); target.setVersion(source.getVersion());
            var moved = archives.updateDraft(target, actor.name(), actor.id(), actor.user().isAdmin(), actor::category, max);
            mapper.insertAudit(id, source.getArchiveCode(), "ARCHIVE_MOVE", actor.id(), actor.name(),
                "移动分类 " + source.getCategoryId() + " → " + categoryId);
            return moved;
        }
        actor.require("archiveAdd"); actor.require("archiveFileUpload"); actor.require("archiveFileDownload");
        var copy = archives.createDraft(target, actor.name(), actor.id(), actor.user().getDeptId(), actor::category, max);
        for (var file : files.list(id, actor.name(), actor.user().isAdmin(), actor::category, max)) {
            if (!rules.active(file.getFileType()).download()) throw new ServiceException("来源附件的格式规则禁止复制原文");
            var version = files.version(id, file.getFileId(), file.getCurrentVersionNo(), actor.name(), actor.user().isAdmin());
            var path = files.resolveVersion(id, file.getFileId(), file.getCurrentVersionNo(), actor.name(), actor.user().isAdmin());
            if (!ArchiveReadingService.digest(path).equalsIgnoreCase(version.getSha256())) throw new ServiceException("来源附件完整性校验失败");
            files.upload(copy.getArchiveId(), new StoredFile(path, file.getDisplayName()), file.getRelativePath(),
                actor.name(), actor.id(), actor.user().isAdmin(), actor::category, max);
        }
        mapper.insertAudit(id, source.getArchiveCode(), "ARCHIVE_COPY", actor.id(), actor.name(), "复制为新草稿 " + copy.getArchiveCode());
        mapper.insertAudit(copy.getArchiveId(), copy.getArchiveCode(), "ARCHIVE_COPY_FROM", actor.id(), actor.name(), "来源档案 " + source.getArchiveCode());
        return copy;
    }

    private record StoredFile(Path path, String filename) implements MultipartFile {
        public String getName() { return "file"; }
        public String getOriginalFilename() { return filename; }
        public String getContentType() { return "application/octet-stream"; }
        public boolean isEmpty() { return getSize() == 0; }
        public long getSize() { try { return Files.size(path); } catch (IOException e) { throw new ServiceException("来源附件不存在"); } }
        public byte[] getBytes() throws IOException { return Files.readAllBytes(path); }
        public InputStream getInputStream() throws IOException { return Files.newInputStream(path); }
        public void transferTo(File destination) throws IOException { Files.copy(path, destination.toPath()); }
    }
}
