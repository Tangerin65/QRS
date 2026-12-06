package com.ruoyi.web.controller.monitor;

import com.ruoyi.system.service.ArchiveLogService;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;

@Controller
@RequestMapping("/monitor/logininfor")
public class SysLogininforController {
    private final ArchiveLogService logs;

    //注入固定岗位日志服务
    public SysLogininforController(ArchiveLogService logs) {
        this.logs = logs;
    }

    //旧登录日志入口转到统一登录页
    @GetMapping
    public String logininfor() {
        logs.requireView();
        return "redirect:/archive/log/login";
    }
}
