package com.ruoyi.system.mapper;

import com.ruoyi.system.domain.ArchiveFile;
import com.ruoyi.system.domain.ArchiveFileVersion;
import java.util.List;
import org.apache.ibatis.annotations.Param;

public interface ArchiveFileMapper {
    List<ArchiveFile> selectFiles(@Param("archiveId") long archiveId);
    ArchiveFile selectFile(@Param("archiveId") long archiveId, @Param("fileId") long fileId);
    Long lockArchive(@Param("archiveId") long archiveId);
    int insertFile(ArchiveFile file);
    int deleteFile(@Param("fileId") long fileId, @Param("archiveId") long archiveId);

    List<ArchiveFileVersion> selectVersions(@Param("fileId") long fileId);
    ArchiveFileVersion selectVersion(@Param("fileId") long fileId, @Param("versionNo") int versionNo);
    int selectNextVersionNo(@Param("fileId") long fileId);
    int insertVersion(@Param("version") ArchiveFileVersion version);
    int updateCurrentSnapshot(@Param("archiveId") long archiveId,
                              @Param("version") ArchiveFileVersion version);
    int revokeFile(@Param("archiveId") long archiveId, @Param("fileId") long fileId);
}
