package com.ruoyi.web.controller.monitor;

import com.ruoyi.system.service.ArchiveLogService;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;

@Controller
@RequestMapping("/monitor/operlog")
public class SysOperlogController {
    private final ArchiveLogService logs;

    //注入固定岗位日志服务
    public SysOperlogController(ArchiveLogService logs) {
        this.logs = logs;
    }

    //旧操作日志入口转到统一日志页
    @GetMapping
    public String operlog() {
        logs.requireView();
        return "redirect:/archive/log";
    }
}
