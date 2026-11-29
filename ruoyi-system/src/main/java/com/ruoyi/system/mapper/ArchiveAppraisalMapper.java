package com.ruoyi.system.mapper;

import com.ruoyi.system.domain.AppraisalDue;
import com.ruoyi.system.domain.AppraisalOpinion;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.apache.ibatis.annotations.Param;

/** M11 到期档案鉴定：清单查询、意见回看与登记。 */
public interface ArchiveAppraisalMapper {

    /** 已归档档案出现过的保管期限编码/名称，用于按 M10 口径筛出「有限且可识别」的编码。 */
    List<Map<String, Object>> selectArchivedRetentionPairs();

    List<AppraisalDue> selectDueList(@Param("codes") List<String> codes,
                                     @Param("today") LocalDate today,
                                     @Param("admin") boolean admin,
                                     @Param("categoryIds") List<Long> categoryIds,
                                     @Param("maxSecretLevel") int maxSecretLevel,
                                     @Param("archiveCode") String archiveCode,
                                     @Param("title") String title,
                                     @Param("sortBy") String sortBy,
                                     @Param("sortOrder") String sortOrder,
                                     @Param("dataScope") String dataScope);

    List<AppraisalOpinion> selectOpinionList(@Param("admin") boolean admin,
                                             @Param("categoryIds") List<Long> categoryIds,
                                             @Param("maxSecretLevel") int maxSecretLevel,
                                             @Param("archiveCode") String archiveCode,
                                             @Param("title") String title,
                                             @Param("opinionType") String opinionType,
                                             @Param("dateFrom") String dateFrom,
                                             @Param("dateTo") String dateTo,
                                             @Param("sortBy") String sortBy,
                                             @Param("sortOrder") String sortOrder,
                                             @Param("dataScope") String dataScope);

    AppraisalDue selectArchiveForAppraisal(@Param("archiveId") long archiveId,
                                           @Param("dataScope") String dataScope);

    int insertOpinion(AppraisalOpinion opinion);
}
