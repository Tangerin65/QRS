package com.ruoyi.system.domain;

import java.time.LocalDate;

/**
 * M11 到期待鉴定档案行（只读投影）。
 * 仅用于「到期档案待鉴定清单」与登记前复核，不含附件、授权与借阅信息。
 */
public class AppraisalDue {
    private Long archiveId;
    private String archiveCode;
    private String title;
    private Long categoryId;
    private Integer secretLevel;
    private String archiveStatus;
    private String retentionCode;
    private String retentionName;
    private LocalDate retentionEndDate;
    private LocalDate archiveDate;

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
    public String getArchiveStatus() { return archiveStatus; }
    public void setArchiveStatus(String archiveStatus) { this.archiveStatus = archiveStatus; }
    public String getRetentionCode() { return retentionCode; }
    public void setRetentionCode(String retentionCode) { this.retentionCode = retentionCode; }
    public String getRetentionName() { return retentionName; }
    public void setRetentionName(String retentionName) { this.retentionName = retentionName; }
    public LocalDate getRetentionEndDate() { return retentionEndDate; }
    public void setRetentionEndDate(LocalDate retentionEndDate) { this.retentionEndDate = retentionEndDate; }
    public LocalDate getArchiveDate() { return archiveDate; }
    public void setArchiveDate(LocalDate archiveDate) { this.archiveDate = archiveDate; }
}
