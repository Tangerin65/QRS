package com.ruoyi.quartz.controller;

import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;

@Controller
@RequestMapping("/monitor/jobLog")
public class SysJobLogController {
    //旧任务日志入口转到统一日志页
    @GetMapping
    public String jobLog() {
        return "redirect:/archive/log";
    }
}
