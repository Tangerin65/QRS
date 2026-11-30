package com.ruoyi.system.domain;

import com.ruoyi.common.core.domain.BaseEntity;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

public class ArchiveRecord extends BaseEntity {
    private Long archiveId;
    private String archiveCode;
    private String title;
    private LocalDate formingDate;
    private Long categoryId;
    private String categoryCode;
    private String categoryName;
    private Integer secretLevel;
    private String secretName;
    private String retentionCode;
    private String retentionName;
    private String summary;
    private String matchedAttachment;
    private String attachmentExcerpt;
    private String metadataJson;
    private Integer metadataTemplateVersion;
    private Map<String, Object> metadataSchema;
    private List<Long> tagIds;
    private List<Map<String, Object>> tags;
    private String archiveStatus;
    private Integer version;
    private Long deptId;
    private List<Map<String, Object>> auditEvents;
    private Map<String, Object> revisionHistory;

    public Long getArchiveId() { return archiveId; }
    public void setArchiveId(Long archiveId) { this.archiveId = archiveId; }
    public String getArchiveCode() { return archiveCode; }
    public void setArchiveCode(String archiveCode) { this.archiveCode = archiveCode; }
    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }
    public LocalDate getFormingDate() { return formingDate; }
    public void setFormingDate(LocalDate formingDate) { this.formingDate = formingDate; }
    public Long getCategoryId() { return categoryId; }
    public void setCategoryId(Long categoryId) { this.categoryId = categoryId; }
    public String getCategoryCode() { return categoryCode; }
    public void setCategoryCode(String categoryCode) { this.categoryCode = categoryCode; }
    public String getCategoryName() { return categoryName; }
    public void setCategoryName(String categoryName) { this.categoryName = categoryName; }
    public Integer getSecretLevel() { return secretLevel; }
    public void setSecretLevel(Integer secretLevel) { this.secretLevel = secretLevel; }
    public String getSecretName() { return secretName; }
    public void setSecretName(String secretName) { this.secretName = secretName; }
    public String getRetentionCode() { return retentionCode; }
    public void setRetentionCode(String retentionCode) { this.retentionCode = retentionCode; }
    public String getRetentionName() { return retentionName; }
    public void setRetentionName(String retentionName) { this.retentionName = retentionName; }
    public String getSummary() { return summary; }
    public void setSummary(String summary) { this.summary = summary; }
    public String getMatchedAttachment() { return matchedAttachment; }
    public void setMatchedAttachment(String matchedAttachment) { this.matchedAttachment = matchedAttachment; }
    public String getAttachmentExcerpt() { return attachmentExcerpt; }
    public void setAttachmentExcerpt(String attachmentExcerpt) { this.attachmentExcerpt = attachmentExcerpt; }
    public String getMetadataJson() { return metadataJson; }
    public void setMetadataJson(String metadataJson) { this.metadataJson = metadataJson; }
    public Integer getMetadataTemplateVersion() { return metadataTemplateVersion; }
    public void setMetadataTemplateVersion(Integer metadataTemplateVersion) { this.metadataTemplateVersion = metadataTemplateVersion; }
    public Map<String, Object> getMetadataSchema() { return metadataSchema; }
    public List<Long> getTagIds() { return tagIds; }
    public void setTagIds(List<Long> tagIds) { this.tagIds = tagIds; }
    public List<Map<String, Object>> getTags() { return tags; }
    public void setTags(List<Map<String, Object>> tags) { this.tags = tags; }
    public void setMetadataSchema(Map<String, Object> metadataSchema) { this.metadataSchema = metadataSchema; }
    public String getArchiveStatus() { return archiveStatus; }
    public void setArchiveStatus(String archiveStatus) { this.archiveStatus = archiveStatus; }
    public Integer getVersion() { return version; }
    public void setVersion(Integer version) { this.version = version; }
    public Long getDeptId() { return deptId; }
    public void setDeptId(Long deptId) { this.deptId = deptId; }
    public List<Map<String, Object>> getAuditEvents() { return auditEvents; }
    public void setAuditEvents(List<Map<String, Object>> auditEvents) { this.auditEvents = auditEvents; }
    public Map<String, Object> getRevisionHistory() { return revisionHistory; }
    public void setRevisionHistory(Map<String, Object> revisionHistory) { this.revisionHistory = revisionHistory; }
}
