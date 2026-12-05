package com.ruoyi.system.domain;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * M11 档案销毁单（销毁登记 / 模拟执行）。
 *
 * 状态机：PENDING（待安全审计员一级审批）→ APPROVING（待系统管理员二级审批）
 *        → APPROVED（可执行）→ EXECUTED（已执行）；
 *        PENDING/APPROVING 可 WITHDRAWN 撤回，任一级可 REJECTED 驳回。
 * 执行只把 arc_archive.archive_status 置为 DESTROYED 并保留目录，
 * 不物理清除附件、历史版本与备份副本。
 */
public class ArchiveDestroy {
    public static final String PENDING = "PENDING";
    public static final String APPROVING = "APPROVING";
    public static final String APPROVED = "APPROVED";
    public static final String REJECTED = "REJECTED";
    public static final String WITHDRAWN = "WITHDRAWN";
    public static final String EXECUTED = "EXECUTED";

    private Long destroyId;
    private String destroyNo;
    private String reason;
    private String basis;
    private Integer archiveCount;
    private String status;
    /** 状态中文标签，由服务端按固定枚举填充，不落库。 */
    private String statusLabel;
    private Long applicantId;
    private String applicantName;
    private LocalDateTime applyTime;
    private String applyTimeText;
    private Long firstApproverId;
    private String firstApproverName;
    private LocalDateTime firstApproveTime;
    private String firstApproveTimeText;
    private String firstOpinion;
    private Long secondApproverId;
    private String secondApproverName;
    private LocalDateTime secondApproveTime;
    private String secondApproveTimeText;
    private String secondOpinion;
    private String rejectReason;
    private String withdrawReason;
    private Long executorId;
    private String executorName;
    private LocalDateTime executeTime;
    private String executeTimeText;
    private String executeScope;
    private String reviewDetail;
    private Long deptId;
    private Integer version;
    /** 明细快照，详情页直接渲染。 */
    private List<ArchiveDestroyItem> items = new ArrayList<>();

    public Long getDestroyId() { return destroyId; }
    public void setDestroyId(Long destroyId) { this.destroyId = destroyId; }
    public String getDestroyNo() { return destroyNo; }
    public void setDestroyNo(String destroyNo) { this.destroyNo = destroyNo; }
    public String getReason() { return reason; }
    public void setReason(String reason) { this.reason = reason; }
    public String getBasis() { return basis; }
    public void setBasis(String basis) { this.basis = basis; }
    public Integer getArchiveCount() { return archiveCount; }
    public void setArchiveCount(Integer archiveCount) { this.archiveCount = archiveCount; }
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
    public Long getFirstApproverId() { return firstApproverId; }
    public void setFirstApproverId(Long firstApproverId) { this.firstApproverId = firstApproverId; }
    public String getFirstApproverName() { return firstApproverName; }
    public void setFirstApproverName(String firstApproverName) { this.firstApproverName = firstApproverName; }
    public LocalDateTime getFirstApproveTime() { return firstApproveTime; }
    public void setFirstApproveTime(LocalDateTime firstApproveTime) { this.firstApproveTime = firstApproveTime; }
    public String getFirstApproveTimeText() { return firstApproveTimeText; }
    public void setFirstApproveTimeText(String firstApproveTimeText) { this.firstApproveTimeText = firstApproveTimeText; }
    public String getFirstOpinion() { return firstOpinion; }
    public void setFirstOpinion(String firstOpinion) { this.firstOpinion = firstOpinion; }
    public Long getSecondApproverId() { return secondApproverId; }
    public void setSecondApproverId(Long secondApproverId) { this.secondApproverId = secondApproverId; }
    public String getSecondApproverName() { return secondApproverName; }
    public void setSecondApproverName(String secondApproverName) { this.secondApproverName = secondApproverName; }
    public LocalDateTime getSecondApproveTime() { return secondApproveTime; }
    public void setSecondApproveTime(LocalDateTime secondApproveTime) { this.secondApproveTime = secondApproveTime; }
    public String getSecondApproveTimeText() { return secondApproveTimeText; }
    public void setSecondApproveTimeText(String secondApproveTimeText) { this.secondApproveTimeText = secondApproveTimeText; }
    public String getSecondOpinion() { return secondOpinion; }
    public void setSecondOpinion(String secondOpinion) { this.secondOpinion = secondOpinion; }
    public String getRejectReason() { return rejectReason; }
    public void setRejectReason(String rejectReason) { this.rejectReason = rejectReason; }
    public String getWithdrawReason() { return withdrawReason; }
    public void setWithdrawReason(String withdrawReason) { this.withdrawReason = withdrawReason; }
    public Long getExecutorId() { return executorId; }
    public void setExecutorId(Long executorId) { this.executorId = executorId; }
    public String getExecutorName() { return executorName; }
    public void setExecutorName(String executorName) { this.executorName = executorName; }
    public LocalDateTime getExecuteTime() { return executeTime; }
    public void setExecuteTime(LocalDateTime executeTime) { this.executeTime = executeTime; }
    public String getExecuteTimeText() { return executeTimeText; }
    public void setExecuteTimeText(String executeTimeText) { this.executeTimeText = executeTimeText; }
    public String getExecuteScope() { return executeScope; }
    public void setExecuteScope(String executeScope) { this.executeScope = executeScope; }
    public String getReviewDetail() { return reviewDetail; }
    public void setReviewDetail(String reviewDetail) { this.reviewDetail = reviewDetail; }
    public Long getDeptId() { return deptId; }
    public void setDeptId(Long deptId) { this.deptId = deptId; }
    public Integer getVersion() { return version; }
    public void setVersion(Integer version) { this.version = version; }
    public List<ArchiveDestroyItem> getItems() { return items; }
    public void setItems(List<ArchiveDestroyItem> items) { this.items = items; }

    /** 是否仍在审批中（可撤回、可驳回）。 */
    public boolean pendingApproval() {
        return PENDING.equals(status) || APPROVING.equals(status);
    }

    /** 是否已不可再流转。 */
    public boolean closed() {
        return REJECTED.equals(status) || WITHDRAWN.equals(status) || EXECUTED.equals(status);
    }
}
