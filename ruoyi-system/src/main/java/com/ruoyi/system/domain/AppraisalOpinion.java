package com.ruoyi.system.domain;

import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * M11 到期档案鉴定意见。
 * 只记录处置建议与依据，不回写 arc_archive 的状态、期限或访问授权。
 */
public class AppraisalOpinion {
    private Long opinionId;
    private Long archiveId;
    private String archiveCode;
    private String title;
    private String retentionName;
    /** 登记当次的保管到期日，即「本次到期」的判定快照。 */
    private LocalDate dueDate;
    private String opinionType;
    /** 中文标签由服务端按固定字典填充，不落库。 */
    private String opinionLabel;
    private String basis;
    private Long registrarId;
    private String registrarName;
    private LocalDateTime registeredAt;
    /** 服务端格式化后的登记时间，供页面直接展示。 */
    private String registeredAtText;

    public Long getOpinionId() { return opinionId; }
    public void setOpinionId(Long opinionId) { this.opinionId = opinionId; }
    public Long getArchiveId() { return archiveId; }
    public void setArchiveId(Long archiveId) { this.archiveId = archiveId; }
    public String getArchiveCode() { return archiveCode; }
    public void setArchiveCode(String archiveCode) { this.archiveCode = archiveCode; }
    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }
    public String getRetentionName() { return retentionName; }
    public void setRetentionName(String retentionName) { this.retentionName = retentionName; }
    public LocalDate getDueDate() { return dueDate; }
    public void setDueDate(LocalDate dueDate) { this.dueDate = dueDate; }
    public String getOpinionType() { return opinionType; }
    public void setOpinionType(String opinionType) { this.opinionType = opinionType; }
    public String getOpinionLabel() { return opinionLabel; }
    public void setOpinionLabel(String opinionLabel) { this.opinionLabel = opinionLabel; }
    public String getBasis() { return basis; }
    public void setBasis(String basis) { this.basis = basis; }
    public Long getRegistrarId() { return registrarId; }
    public void setRegistrarId(Long registrarId) { this.registrarId = registrarId; }
    public String getRegistrarName() { return registrarName; }
    public void setRegistrarName(String registrarName) { this.registrarName = registrarName; }
    public LocalDateTime getRegisteredAt() { return registeredAt; }
    public void setRegisteredAt(LocalDateTime registeredAt) { this.registeredAt = registeredAt; }
    public String getRegisteredAtText() { return registeredAtText; }
    public void setRegisteredAtText(String registeredAtText) { this.registeredAtText = registeredAtText; }
}
