package com.ruoyi.system.mapper;

import com.ruoyi.system.domain.ArchiveDestroy;
import com.ruoyi.system.domain.ArchiveDestroyItem;
import com.ruoyi.system.domain.RetentionExtend;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.apache.ibatis.annotations.Param;

/**
 * M11 销毁登记与期限延期：销毁单、明细、延期申请与档案事实。
 *
 * 所有状态流转都带 version 或状态条件，避免并发下重复审批/重复执行。
 */
public interface ArchiveDestroyMapper {
    // ---------- 销毁单 ----------
    List<ArchiveDestroy> selectDestroyList(@Param("destroyNo") String destroyNo,
                                           @Param("status") String status,
                                           @Param("archiveCode") String archiveCode,
                                           @Param("title") String title,
                                           @Param("dateFrom") String dateFrom,
                                           @Param("dateTo") String dateTo,
                                           @Param("sortBy") String sortBy,
                                           @Param("sortOrder") String sortOrder,
                                           @Param("visibleScope") String visibleScope);

    ArchiveDestroy selectDestroyById(@Param("destroyId") long destroyId);

    List<ArchiveDestroyItem> selectDestroyItems(@Param("destroyId") long destroyId);

    int insertDestroy(ArchiveDestroy destroy);

    int insertDestroyItem(ArchiveDestroyItem item);

    /** 一级审批：PENDING → APPROVING。 */
    int approveFirst(@Param("destroyId") long destroyId,
                     @Param("version") int version,
                     @Param("approverId") long approverId,
                     @Param("approverName") String approverName,
                     @Param("opinion") String opinion);

    /** 二级审批：APPROVING → APPROVED。 */
    int approveSecond(@Param("destroyId") long destroyId,
                      @Param("version") int version,
                      @Param("approverId") long approverId,
                      @Param("approverName") String approverName,
                      @Param("opinion") String opinion);

    /** 驳回：PENDING/APPROVING → REJECTED。 */
    int reject(@Param("destroyId") long destroyId,
               @Param("version") int version,
               @Param("rejectReason") String rejectReason);

    /** 撤回：PENDING/APPROVING → WITHDRAWN。 */
    int withdraw(@Param("destroyId") long destroyId,
                 @Param("version") int version,
                 @Param("withdrawReason") String withdrawReason);

    /** 执行：APPROVED → EXECUTED。 */
    int execute(@Param("destroyId") long destroyId,
                @Param("version") int version,
                @Param("executorId") long executorId,
                @Param("executorName") String executorName,
                @Param("executeScope") String executeScope,
                @Param("reviewDetail") String reviewDetail);

    int updateItemResult(@Param("itemId") long itemId,
                         @Param("itemResult") String itemResult,
                         @Param("skipReason") String skipReason);

    // ---------- 档案事实 ----------
    /** 取单件档案事实；带数据范围条件，查不到即无权限。 */
    ArchiveDestroyItem selectArchiveFact(@Param("archiveId") long archiveId,
                                         @Param("visibleScope") String visibleScope);

    List<ArchiveDestroyItem> selectArchiveFacts(@Param("archiveIds") List<Long> archiveIds);

    /**
     * 可申请销毁的档案：已归档、已到期、存在「建议申请销毁」意见，
     * 且不在未结销毁单/未审延期申请中。
     */
    List<ArchiveDestroyItem> selectDestroyCandidates(@Param("today") LocalDate today,
                                                     @Param("visibleScope") String visibleScope,
                                                     @Param("archiveCode") String archiveCode,
                                                     @Param("title") String title);

    /** 可申请延期的档案：已归档、期限编码命中「有限且可识别」，且不在未结销毁单/未审延期中。 */
    List<ArchiveDestroyItem> selectExtendCandidates(@Param("codes") List<String> codes,
                                                    @Param("visibleScope") String visibleScope,
                                                    @Param("archiveCode") String archiveCode,
                                                    @Param("title") String title);

    /** 该档案是否已在未结销毁单中（PENDING/APPROVING/APPROVED），返回 destroy_id。 */
    Long selectOpenDestroyOfArchive(@Param("archiveId") long archiveId);

    /** 取「建议申请销毁」的鉴定意见，用于申请销毁前置校验与留痕。 */
    Long selectSuggestDestroyOpinion(@Param("archiveId") long archiveId, @Param("dueDate") LocalDate dueDate);

    /** 逻辑销毁：archive_status → DESTROYED，保留目录。 */
    int markArchiveDestroyed(@Param("archiveId") long archiveId, @Param("actor") String actor);

    // ---------- 延期申请 ----------
    List<RetentionExtend> selectExtendList(@Param("extendStatus") String extendStatus,
                                           @Param("archiveCode") String archiveCode,
                                           @Param("title") String title,
                                           @Param("dateFrom") String dateFrom,
                                           @Param("dateTo") String dateTo,
                                           @Param("sortBy") String sortBy,
                                           @Param("sortOrder") String sortOrder,
                                           @Param("visibleScope") String visibleScope);

    RetentionExtend selectExtendById(@Param("extendId") long extendId);

    int insertExtend(RetentionExtend extend);

    int approveExtend(@Param("extendId") long extendId,
                      @Param("version") int version,
                      @Param("approverId") long approverId,
                      @Param("approverName") String approverName,
                      @Param("opinion") String opinion);

    int rejectExtend(@Param("extendId") long extendId,
                     @Param("version") int version,
                     @Param("approverId") long approverId,
                     @Param("approverName") String approverName,
                     @Param("opinion") String opinion);

    int withdrawExtend(@Param("extendId") long extendId, @Param("version") int version);

    /** 该档案是否还有未审延期申请，返回 extend_id。 */
    Long selectOpenExtendOfArchive(@Param("archiveId") long archiveId);

    /** 延期批准后回写档案到期日。 */
    int updateArchiveDueDate(@Param("archiveId") long archiveId,
                             @Param("dueDate") LocalDate dueDate,
                             @Param("actor") String actor);

    // ---------- 统计 ----------
    List<Map<String, Object>> selectDestroyStatistics(@Param("visibleScope") String visibleScope);
}
