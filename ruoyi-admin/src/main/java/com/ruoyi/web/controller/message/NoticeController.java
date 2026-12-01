package com.ruoyi.web.controller.message;

import com.ruoyi.common.core.controller.BaseController;
import com.ruoyi.common.core.domain.AjaxResult;
import com.ruoyi.common.core.page.TableDataInfo;
import com.ruoyi.system.domain.BizNotice;
import com.ruoyi.system.domain.MessageQuery;
import com.ruoyi.system.service.IMessageCenterService;
import org.apache.shiro.authz.annotation.RequiresPermissions;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseBody;

/** M16 公告管理。 */
@Controller
@RequestMapping("/notice")
public class NoticeController extends BaseController {

    private final IMessageCenterService messages;

    public NoticeController(IMessageCenterService messages) {
        this.messages = messages;
    }

    @GetMapping("/list")
    @RequiresPermissions("noticeQuery")
    public String page() {
        return "notice/list";
    }

    @PostMapping("/list")
    @ResponseBody
    @RequiresPermissions("noticeQuery")
    public TableDataInfo list(MessageQuery query) {
        return getDataTable(messages.selectNotices(query));
    }

    @GetMapping("/{noticeId}")
    @ResponseBody
    @RequiresPermissions("noticeQuery")
    public AjaxResult detail(@PathVariable long noticeId) {
        return AjaxResult.success(messages.selectNotice(noticeId));
    }

    @PostMapping("/save")
    @ResponseBody
    @RequiresPermissions("noticeManage")
    public AjaxResult save(@RequestBody BizNotice notice) {
        boolean publish = "PUBLISHED".equals(notice.getNoticeStatus());
        messages.saveNotice(notice, getLoginName(), publish);
        return success();
    }

    @PostMapping("/{noticeId}/publish")
    @ResponseBody
    @RequiresPermissions("noticeManage")
    public AjaxResult publish(@PathVariable long noticeId) {
        messages.changeNoticeStatus(noticeId, "PUBLISHED", getLoginName());
        return success();
    }

    @PostMapping("/{noticeId}/withdraw")
    @ResponseBody
    @RequiresPermissions("noticeManage")
    public AjaxResult withdraw(@PathVariable long noticeId) {
        messages.changeNoticeStatus(noticeId, "WITHDRAWN", getLoginName());
        return success();
    }
}
