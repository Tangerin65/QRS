package com.ruoyi.system.mapper;

import com.ruoyi.system.domain.ArchiveOcrDate;
import com.ruoyi.system.domain.ArchiveOcrField;
import com.ruoyi.system.domain.ArchiveOcrMark;
import java.util.List;
import java.util.Map;
import org.apache.ibatis.annotations.Param;

/**
 * M19B 结构化抽取数据访问（探伤字段 / 标记 / 涂装日期）。
 *
 * @author member6
 */
public interface ArchiveStructMapper {
    /** 回写页级元数据：单据模板、页类型、位置图数量（页行不存在时自动插入） */
    int upsertPageMeta(@Param("fileId") long fileId, @Param("pageNo") int pageNo,
                       @Param("templateCode") String templateCode, @Param("pageKind") String pageKind,
                       @Param("figureCount") int figureCount);

    /** 清空某个附件的探伤字段 */
    int deleteFields(@Param("fileId") long fileId);

    /** 清空某个附件的自动候选标记（保留人工确认结果） */
    int deleteAutoMarks(@Param("fileId") long fileId);

    /** 清空某个附件某页的标记（人工保存时整页覆盖） */
    int deleteMarksByPage(@Param("fileId") long fileId, @Param("pageNo") int pageNo);

    /** 清空某个附件的日期结果 */
    int deleteDates(@Param("fileId") long fileId);

    int insertField(ArchiveOcrField field);

    int insertMark(ArchiveOcrMark mark);

    int insertDate(ArchiveOcrDate date);

    List<ArchiveOcrField> selectFields(@Param("fileId") long fileId);

    List<ArchiveOcrMark> selectMarks(@Param("fileId") long fileId, @Param("pageNo") Integer pageNo);

    List<ArchiveOcrDate> selectDates(@Param("fileId") long fileId, @Param("status") String status);

    int updateDate(ArchiveOcrDate date);

    /** 页级汇总：页码、模板、类型、位置图数、备注原文 */
    List<Map<String, Object>> selectPageMeta(@Param("fileId") long fileId);

    /** 统计标记待确认数量 */
    int countMarks(@Param("fileId") long fileId, @Param("status") String status);

    /** 统计日期解析失败数量 */
    int countDates(@Param("fileId") long fileId, @Param("status") String status);

    /** 抽取任务启动前取附件基本信息：类型与落盘 key */
    Map<String, Object> selectFileForStruct(@Param("fileId") long fileId, @Param("archiveId") long archiveId);
}
