package com.ruoyi.system.domain;

import java.time.LocalDate;

/**
 * M11 销毁单明细：一条记录对应一件被申请销毁的档案，
 * 保存申请时的档案事实快照与逐件执行结果。
 */
public class ArchiveDestroyItem {
    public static final String PENDING = "PENDING";
    public static final String EXECUTED = "EXECUTED";
    public static final String SKIPPED = "SKIPPED";

    private Long itemId;
    private Long destroyId;
    private Long archiveId;
    private String archiveCode;
    private String title;
    private Long categoryId;
    private Integer secretLevel;
    private String retentionName;
    /** 保管期限编码，延期与到期口径按 M10 字典解析，不落明细表。 */
    private String retentionCode;
    private LocalDate retentionEndDate;
    private LocalDate archiveDate;
    /** 档案当前状态，申请与执行前复核使用，不落明细表。 */
    private String archiveStatus;
    /** 发起销毁依据的鉴定意见（可选）。 */
    private Long opinionId;
    private String itemResult = PENDING;
    private String skipReason;

    public Long getItemId() { return itemId; }
    public void setItemId(Long itemId) { this.itemId = itemId; }
    public Long getDestroyId() { return destroyId; }
    public void setDestroyId(Long destroyId) { this.destroyId = destroyId; }
    public Long getArchiveId() { return archiveId; }
    public void setArchiveId(Long archiveId) { this.archiveId = archiveId; }
    public String getArchiveCode() { return archiveCode; }
    public void setArchiveCode(String archiveCode) { this.archiveCode = archiveCode; }
    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }
    public Long getCategoryId() { return categoryId; }
    public void setCategoryId(Long categoryId) { this.categoryId = categoryId; }
    public Integer getSecretLevel() { return secretLevel; }
    public void setSecretLevel(Integer secretLevel) { this.secretLevel = secretLevel; }
    public String getRetentionName() { return retentionName; }
    public void setRetentionName(String retentionName) { this.retentionName = retentionName; }
    public String getRetentionCode() { return retentionCode; }
    public void setRetentionCode(String retentionCode) { this.retentionCode = retentionCode; }
    public LocalDate getRetentionEndDate() { return retentionEndDate; }
    public void setRetentionEndDate(LocalDate retentionEndDate) { this.retentionEndDate = retentionEndDate; }
    public LocalDate getArchiveDate() { return archiveDate; }
    public void setArchiveDate(LocalDate archiveDate) { this.archiveDate = archiveDate; }
    public String getArchiveStatus() { return archiveStatus; }
    public void setArchiveStatus(String archiveStatus) { this.archiveStatus = archiveStatus; }
    public Long getOpinionId() { return opinionId; }
    public void setOpinionId(Long opinionId) { this.opinionId = opinionId; }
    public String getItemResult() { return itemResult; }
    public void setItemResult(String itemResult) { this.itemResult = itemResult; }
    public String getSkipReason() { return skipReason; }
    public void setSkipReason(String skipReason) { this.skipReason = skipReason; }
}
