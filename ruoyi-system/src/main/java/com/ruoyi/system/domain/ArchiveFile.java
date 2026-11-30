package com.ruoyi.system.domain;

import com.fasterxml.jackson.annotation.JsonIgnore;
import java.util.Date;
import com.fasterxml.jackson.annotation.JsonFormat;
//getter&setters
public class ArchiveFile {
    private Long fileId;
    private Long archiveId;
    private String displayName;
    private String relativePath;
    private String storeKey;
    private String fileType;
    private Long fileSize;
    private String sha256;
    private String createBy;

    private Integer revoked;
    private Integer currentVersionNo;
    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private Date createTime;

    /** 是否手写扫描件（需OCR），1 是 0 否 */
    private Integer ocrRequired;
    /** 整份识别状态：NONE/RUNNING/DONE/FAILED */
    private String ocrStatus;
    /** PDF 总页数 */
    private Integer ocrPages;
    /** 整份识别失败原因 */
    private String ocrError;
    /** 识别完成时间 */
    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private Date ocrTime;
    /** M19B 已抽取的探伤/涂装页数，列表里用来显示“已识读 N 页” */
    private Integer structPages;

    public Long getFileId() { return fileId; }
    public void setFileId(Long fileId) { this.fileId = fileId; }
    public Long getArchiveId() { return archiveId; }
    public void setArchiveId(Long archiveId) { this.archiveId = archiveId; }
    public String getDisplayName() { return displayName; }
    public void setDisplayName(String displayName) { this.displayName = displayName; }
    public String getRelativePath() { return relativePath; }
    public void setRelativePath(String relativePath) { this.relativePath = relativePath; }
    @JsonIgnore
    public String getStoreKey() { return storeKey; }
    public void setStoreKey(String storeKey) { this.storeKey = storeKey; }
    public String getFileType() { return fileType; }
    public void setFileType(String fileType) { this.fileType = fileType; }
    public Long getFileSize() { return fileSize; }
    public void setFileSize(Long fileSize) { this.fileSize = fileSize; }
    public String getSha256() { return sha256; }
    public void setSha256(String sha256) { this.sha256 = sha256; }
    public String getCreateBy() { return createBy; }
    public void setCreateBy(String createBy) { this.createBy = createBy; }
    public Date getCreateTime() { return createTime; }
    public void setCreateTime(Date createTime) { this.createTime = createTime; }
    public Integer getOcrRequired() { return ocrRequired; }
    public void setOcrRequired(Integer ocrRequired) { this.ocrRequired = ocrRequired; }
    public String getOcrStatus() { return ocrStatus; }
    public void setOcrStatus(String ocrStatus) { this.ocrStatus = ocrStatus; }
    public Integer getOcrPages() { return ocrPages; }
    public void setOcrPages(Integer ocrPages) { this.ocrPages = ocrPages; }
    public String getOcrError() { return ocrError; }
    public void setOcrError(String ocrError) { this.ocrError = ocrError; }
    public Date getOcrTime() { return ocrTime; }
    public void setOcrTime(Date ocrTime) { this.ocrTime = ocrTime; }
    public Integer getStructPages() { return structPages; }
    public void setStructPages(Integer structPages) { this.structPages = structPages; }
    public Integer getRevoked() {
        return revoked;
    }

    public void setRevoked(Integer revoked) {
        this.revoked = revoked;
    }

    public Integer getCurrentVersionNo() {
        return currentVersionNo;
    }

    public void setCurrentVersionNo(Integer currentVersionNo) {
        this.currentVersionNo = currentVersionNo;
    }

    public String getStorageName() {
        //返回自动生成的存储名称
        return storeKey == null ? "" : storeKey.substring(storeKey.lastIndexOf('/') + 1);
    }
}
