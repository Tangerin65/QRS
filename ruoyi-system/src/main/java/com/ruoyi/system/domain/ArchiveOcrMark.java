package com.ruoyi.system.domain;

import java.util.Date;

/**
 * M19B 探伤标记：裂纹位置图上的 ○ / → / — 及其网格坐标。
 *
 * <p>坐标约定：xPct / yPct / wPct / hPct 都是相对“该位置图”的比例（0-1），
 * 前端按百分比直接定位，换分辨率、换电脑都不会漂。</p>
 *
 * @author member6
 */
public class ArchiveOcrMark {
    /** 符号类型 */
    public static final String SYMBOL_CIRCLE = "CIRCLE";
    public static final String SYMBOL_ARROW = "ARROW";
    public static final String SYMBOL_DASH = "DASH";
    /** 来源 */
    public static final String SOURCE_AUTO = "AUTO";
    public static final String SOURCE_MANUAL = "MANUAL";
    /** 状态 */
    public static final String STATUS_PENDING = "PENDING";
    public static final String STATUS_CONFIRMED = "CONFIRMED";
    public static final String STATUS_IGNORED = "IGNORED";

    private Long id;
    private Long fileId;
    private Integer pageNo;
    private String templateCode;
    private Integer figureNo;
    private String cell;
    private Double xPct;
    private Double yPct;
    private Double wPct;
    private Double hPct;
    private String symbol;
    private String meaning;
    private String source;
    private String status;
    private Double confidence;
    private Long reviewerId;
    private String reviewerName;
    private Date reviewTime;
    private Date createTime;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public Long getFileId() {
        return fileId;
    }

    public void setFileId(Long fileId) {
        this.fileId = fileId;
    }

    public Integer getPageNo() {
        return pageNo;
    }

    public void setPageNo(Integer pageNo) {
        this.pageNo = pageNo;
    }

    public String getTemplateCode() {
        return templateCode;
    }

    public void setTemplateCode(String templateCode) {
        this.templateCode = templateCode;
    }

    public Integer getFigureNo() {
        return figureNo;
    }

    public void setFigureNo(Integer figureNo) {
        this.figureNo = figureNo;
    }

    public String getCell() {
        return cell;
    }

    public void setCell(String cell) {
        this.cell = cell;
    }

    public Double getxPct() {
        return xPct;
    }

    public void setxPct(Double xPct) {
        this.xPct = xPct;
    }

    public Double getyPct() {
        return yPct;
    }

    public void setyPct(Double yPct) {
        this.yPct = yPct;
    }

    public Double getwPct() {
        return wPct;
    }

    public void setwPct(Double wPct) {
        this.wPct = wPct;
    }

    public Double gethPct() {
        return hPct;
    }

    public void sethPct(Double hPct) {
        this.hPct = hPct;
    }

    public String getSymbol() {
        return symbol;
    }

    public void setSymbol(String symbol) {
        this.symbol = symbol;
    }

    public String getMeaning() {
        return meaning;
    }

    public void setMeaning(String meaning) {
        this.meaning = meaning;
    }

    public String getSource() {
        return source;
    }

    public void setSource(String source) {
        this.source = source;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public Double getConfidence() {
        return confidence;
    }

    public void setConfidence(Double confidence) {
        this.confidence = confidence;
    }

    public Long getReviewerId() {
        return reviewerId;
    }

    public void setReviewerId(Long reviewerId) {
        this.reviewerId = reviewerId;
    }

    public String getReviewerName() {
        return reviewerName;
    }

    public void setReviewerName(String reviewerName) {
        this.reviewerName = reviewerName;
    }

    public Date getReviewTime() {
        return reviewTime;
    }

    public void setReviewTime(Date reviewTime) {
        this.reviewTime = reviewTime;
    }

    public Date getCreateTime() {
        return createTime;
    }

    public void setCreateTime(Date createTime) {
        this.createTime = createTime;
    }
}
