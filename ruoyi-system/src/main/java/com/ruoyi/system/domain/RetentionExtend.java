package com.ruoyi.system.domain;

import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * M11 保管期限延期申请。
 *
 * 状态机：PENDING → APPROVED（到期日顺延并留审批记录）/ REJECTED（驳回不改原值）；
 *        PENDING 可由申请人在审批前 WITHDRAWN 撤回。
 * 只有「有限且可识别」的已归档档案允许申请延期，永久与无法识别期限不在范围。
 */
public class RetentionExtend {
    public static final String PENDING = "PENDING";
    public static final String APPROVED = "APPROVED";
    public static final String REJECTED = "REJECTED";
    public static final String WITHDRAWN = "WITHDRAWN";

    private Long extendId;
    private Long archiveId;
    private String archiveCode;
    private String title;
    private LocalDate originalDueDate;
    private LocalDate newDueDate;
    private Integer extendYears;
    private String reason;
    private String status;
    /** 状态中文标签，由服务端按固定枚举填充，不落库。 */
    private String statusLabel;
    private Long applicantId;
    private String applicantName;
    private LocalDateTime applyTime;
    private String applyTimeText;
    private Long approverId;
    private String approverName;
    private LocalDateTime approveTime;
    private String approveTimeText;
    private String approveOpinion;
    private Long deptId;
    private Integer version;

    public Long getExtendId() { return extendId; }
    public void setExtendId(Long extendId) { this.extendId = extendId; }
    public Long getArchiveId() { return archiveId; }
    public void setArchiveId(Long archiveId) { this.archiveId = archiveId; }
    public String getArchiveCode() { return archiveCode; }
    public void setArchiveCode(String archiveCode) { this.archiveCode = archiveCode; }
    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }
    public LocalDate getOriginalDueDate() { return originalDueDate; }
    public void setOriginalDueDate(LocalDate originalDueDate) { this.originalDueDate = originalDueDate; }
    public LocalDate getNewDueDate() { return newDueDate; }
    public void setNewDueDate(LocalDate newDueDate) { this.newDueDate = newDueDate; }
    public Integer getExtendYears() { return extendYears; }
    public void setExtendYears(Integer extendYears) { this.extendYears = extendYears; }
    public String getReason() { return reason; }
    public void setReason(String reason) { this.reason = reason; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public String getStatusLabel() { return statusLabel; }
    public void setStatusLabel(String statusLabel) { this.statusLabel = statusLabel; }
    public Long getApplicantId() { return applicantId; }
    public void setApplicantId(Long applicantId) { this.applicantId = applicantId; }
    public String getApplicantName() { return applicantName; }
    public void setApplicantName(String applicantName) { this.applicantName = applicantName; }
    public LocalDateTime getApplyTime() { return applyTime; }
    public void setApplyTime(LocalDateTime applyTime) { this.applyTime = applyTime; }
    public String getApplyTimeText() { return applyTimeText; }
    public void setApplyTimeText(String applyTimeText) { this.applyTimeText = applyTimeText; }
    public Long getApproverId() { return approverId; }
    public void setApproverId(Long approverId) { this.approverId = approverId; }
    public String getApproverName() { return approverName; }
    public void setApproverName(String approverName) { this.approverName = approverName; }
    public LocalDateTime getApproveTime() { return approveTime; }
    public void setApproveTime(LocalDateTime approveTime) { this.approveTime = approveTime; }
    public String getApproveTimeText() { return approveTimeText; }
    public void setApproveTimeText(String approveTimeText) { this.approveTimeText = approveTimeText; }
    public String getApproveOpinion() { return approveOpinion; }
    public void setApproveOpinion(String approveOpinion) { this.approveOpinion = approveOpinion; }
    public Long getDeptId() { return deptId; }
    public void setDeptId(Long deptId) { this.deptId = deptId; }
    public Integer getVersion() { return version; }
    public void setVersion(Integer version) { this.version = version; }

    public boolean pending() {
        return PENDING.equals(status);
    }
}
