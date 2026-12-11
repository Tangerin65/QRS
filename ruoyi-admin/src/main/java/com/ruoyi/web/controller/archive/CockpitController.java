package com.ruoyi.web.controller.archive;

import java.util.Map;
import org.apache.shiro.authz.annotation.RequiresPermissions;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseBody;
import com.ruoyi.common.core.controller.BaseController;
import com.ruoyi.common.core.domain.AjaxResult;
import com.ruoyi.system.service.CockpitService;

/**
 * 档案数据驾驶舱。
 *
 * <p>页面入口挂在工作台“统计报表”卡片，同时在菜单中提供“统计报表 / 数据驾驶舱”子菜单。</p>
 */
@Controller
@RequestMapping("/records/cockpit")
public class CockpitController extends BaseController
{
    private static final String VIEW = "cockpit:view";

    private final CockpitService cockpitService;

    public CockpitController(CockpitService cockpitService)
    {
        this.cockpitService = cockpitService;
    }

    @GetMapping
    @RequiresPermissions(VIEW)
    public String cockpit()
    {
        return "archive/cockpit";
    }

    @GetMapping("/data")
    @ResponseBody
    @RequiresPermissions(VIEW)
    public AjaxResult data()
    {
        Map<String, Object> snapshot = cockpitService.snapshot();
        return success(snapshot);
    }
}
