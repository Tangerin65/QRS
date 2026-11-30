package com.ruoyi.system.mapper;

import java.util.Map;
import org.apache.ibatis.annotations.Param;

/**
 * 附件识别相关的只读查询。
 *
 * <p>M19 整页 OCR 已下线，页级文本表的写入/查询一并删除，这里只保留结构化抽取
 * 取附件存储信息用的那一条。</p>
 */
public interface ArchiveOcrMapper {
    /** 取附件存储信息，用于抽取前校验文件类型与路径 */
    Map<String, Object> selectFileForOcr(@Param("fileId") long fileId, @Param("archiveId") long archiveId);
}
