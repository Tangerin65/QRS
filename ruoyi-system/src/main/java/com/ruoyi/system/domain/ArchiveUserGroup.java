package com.ruoyi.system.domain;

import java.util.List;
//用户组Header
public record ArchiveUserGroup(
        Long id,
        String code,
        String name,
        String status,
        int sort,
        String remark,
        List<Long> users
) {
}