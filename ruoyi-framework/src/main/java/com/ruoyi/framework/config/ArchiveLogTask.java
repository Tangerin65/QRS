package com.ruoyi.framework.config;

import com.ruoyi.system.service.ArchiveLogService;
import org.springframework.stereotype.Component;

@Component("archiveLogTask")
public class ArchiveLogTask {
    private final ArchiveLogService logs;

    //注入日志清理服务
    public ArchiveLogTask(ArchiveLogService logs) {
        this.logs = logs;
    }

    //执行定时过期清理
    public void clean() {
        logs.scheduledClean();
    }
}
