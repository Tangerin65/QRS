package com.ruoyi.system.domain;

import com.ruoyi.common.core.domain.BaseEntity;

/**
 * M11 鉴定清单/意见记录查询条件。
 * 继承 BaseEntity 以承接若依 @DataScope 生成的部门数据范围片段（params.dataScope）。
 * 档案来源、分类/密级范围与到期日仍由服务端补齐，页面只能传筛选与排序字段。
 */
public class AppraisalQuery extends BaseEntity {
    private String archiveCode;
    private String title;
    private String opinionType;
    private String dateFrom;
    private String dateTo;
    private String sortBy;
    private String sortOrder;

    public String getArchiveCode() { return archiveCode; }
    public void setArchiveCode(String archiveCode) { this.archiveCode = archiveCode; }
    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }
    public String getOpinionType() { return opinionType; }
    public void setOpinionType(String opinionType) { this.opinionType = opinionType; }
    public String getDateFrom() { return dateFrom; }
    public void setDateFrom(String dateFrom) { this.dateFrom = dateFrom; }
    public String getDateTo() { return dateTo; }
    public void setDateTo(String dateTo) { this.dateTo = dateTo; }
    public String getSortBy() { return sortBy; }
    public void setSortBy(String sortBy) { this.sortBy = sortBy; }
    public String getSortOrder() { return sortOrder; }
    public void setSortOrder(String sortOrder) { this.sortOrder = sortOrder; }
}
