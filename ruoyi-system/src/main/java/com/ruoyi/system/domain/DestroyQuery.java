package com.ruoyi.system.domain;

import com.ruoyi.common.core.domain.BaseEntity;

/**
 * M11 销毁单 / 延期申请查询条件。
 * 继承 BaseEntity 以承接若依 @DataScope 生成的部门数据范围片段（params.dataScope）；
 * 分类、密级与档案状态范围仍由服务端按统一档案权限补齐，页面只能传筛选与排序字段。
 */
public class DestroyQuery extends BaseEntity {
    private String destroyNo;
    private String archiveCode;
    private String title;
    /** 销毁单状态；空表示全部。 */
    private String status;
    /** 延期申请状态；空表示全部。 */
    private String extendStatus;
    private String dateFrom;
    private String dateTo;
    private String sortBy;
    private String sortOrder;

    public String getDestroyNo() { return destroyNo; }
    public void setDestroyNo(String destroyNo) { this.destroyNo = destroyNo; }
    public String getArchiveCode() { return archiveCode; }
    public void setArchiveCode(String archiveCode) { this.archiveCode = archiveCode; }
    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public String getExtendStatus() { return extendStatus; }
    public void setExtendStatus(String extendStatus) { this.extendStatus = extendStatus; }
    public String getDateFrom() { return dateFrom; }
    public void setDateFrom(String dateFrom) { this.dateFrom = dateFrom; }
    public String getDateTo() { return dateTo; }
    public void setDateTo(String dateTo) { this.dateTo = dateTo; }
    public String getSortBy() { return sortBy; }
    public void setSortBy(String sortBy) { this.sortBy = sortBy; }
    public String getSortOrder() { return sortOrder; }
    public void setSortOrder(String sortOrder) { this.sortOrder = sortOrder; }
}
