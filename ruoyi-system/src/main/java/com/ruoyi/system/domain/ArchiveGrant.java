package com.ruoyi.system.domain;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;

//档案授权信息记录类
public record ArchiveGrant(
        Long id,
        String subjectType,
        Long subjectId,
        String deptMode,
        List<Node> depts,
        String categoryMode,
        List<Node> categories,
        int maxSecret,
        Set<String> actions,
        boolean titleOnly,
        boolean noDownload,
        boolean noPrint,
        LocalDateTime start,
        LocalDateTime end,
        String status,
        String reason
) {

    public record Node(long id, boolean children) {
    }
}