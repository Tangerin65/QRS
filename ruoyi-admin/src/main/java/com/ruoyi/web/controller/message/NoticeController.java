package com.ruoyi.web.controller.message;

import com.ruoyi.common.core.controller.BaseController;
import com.ruoyi.common.core.domain.AjaxResult;
import com.ruoyi.common.core.page.TableDataInfo;
import com.ruoyi.common.exception.ArchiveBizException;
import com.ruoyi.system.domain.BizNotice;
import com.ruoyi.system.domain.MessageQuery;
import com.ruoyi.system.service.IMessageCenterService;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.apache.shiro.authz.annotation.RequiresPermissions;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.web.multipart.MultipartFile;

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
    public String page(Model model) {
        model.addAttribute("canManage", org.apache.shiro.SecurityUtils.getSubject().isPermitted("noticeManage"));
        model.addAttribute("canExport", org.apache.shiro.SecurityUtils.getSubject().isPermitted("noticeExport"));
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
        BizNotice notice = messages.selectNotice(noticeId);
        messages.auditNotice(noticeId, notice.getNoticeTitle(), "NOTICE_PUBLISH", getUserId(), getLoginName(), "发布公告");
        return success();
    }

    @PostMapping("/{noticeId}/withdraw")
    @ResponseBody
    @RequiresPermissions("noticeManage")
    public AjaxResult withdraw(@PathVariable long noticeId) {
        messages.changeNoticeStatus(noticeId, "WITHDRAWN", getLoginName());
        BizNotice notice = messages.selectNotice(noticeId);
        messages.auditNotice(noticeId, notice.getNoticeTitle(), "NOTICE_WITHDRAW", getUserId(), getLoginName(), "撤回公告");
        return success();
    }

    @GetMapping("/export")
    @RequiresPermissions("noticeExport")
    public void export(MessageQuery query, HttpServletResponse response) throws IOException {
        query.setPageNum(1);
        query.setPageSize(10000);
        response.setContentType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
        response.setHeader("Content-Disposition", "attachment; filename=notices.xlsx");
        MessageWorkbook.writeNotices(messages.selectNotices(query), response.getOutputStream());
    }

    @GetMapping("/print")
    @RequiresPermissions("noticeExport")
    public String print(MessageQuery query, Model model) {
        query.setPageNum(1);
        query.setPageSize(500);
        model.addAttribute("rows", messages.selectNotices(query));
        model.addAttribute("operator", getLoginName());
        model.addAttribute("printedAt", LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")));
        return "notice/print";
    }

    @GetMapping("/import/template")
    @RequiresPermissions("noticeManage")
    public void importTemplate(HttpServletResponse response) throws IOException {
        response.setContentType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
        response.setHeader("Content-Disposition", "attachment; filename=notice-template.xlsx");
        MessageWorkbook.writeNoticeTemplate(response.getOutputStream());
    }

    @PostMapping("/import")
    @ResponseBody
    @RequiresPermissions("noticeManage")
    public AjaxResult importFile(@RequestParam("file") MultipartFile file) throws IOException {
        List<List<String>> rows = MessageWorkbook.readNoticeRows(file.getInputStream());
        int success = 0;
        int failed = 0;
        List<String> errors = new ArrayList<>();
        int line = 1;
        for (List<String> row : rows) {
            line++;
            try {
                String title = row.get(0);
                if (title == null || title.isBlank()) throw new ArchiveBizException(1001, "标题不能为空");
                String type = normal(row.get(1), "NOTICE", "NOTICE", "ANNOUNCE");
                String audience = normal(row.get(2), "ALL", "ALL", "DEPT", "ROLE");
                String value = row.get(3) == null ? "" : row.get(3).trim();
                if (!"ALL".equals(audience) && value.isBlank()) {
                    throw new ArchiveBizException(1001, "可见范围需要填写部门/角色ID");
                }
                BizNotice notice = new BizNotice();
                notice.setNoticeTitle(title);
                notice.setNoticeType(type);
                notice.setAudienceType(audience);
                notice.setAudienceValue(value);
                notice.setNoticeContent(row.get(4) == null ? "" : row.get(4));
                messages.saveNotice(notice, getLoginName(), false);
                success++;
            } catch (ArchiveBizException e) {
                failed++;
                errors.add("第 " + line + " 行：" + e.getMessage());
            }
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("success", success);
        data.put("failed", failed);
        data.put("errors", errors);
        return AjaxResult.success(data);
    }

    private String normal(String value, String fallback, String... allowed) {
        if (value == null || value.isBlank()) return fallback;
        String upper = value.trim().toUpperCase();
        for (String item : allowed) {
            if (item.equals(upper)) return upper;
        }
        throw new ArchiveBizException(1001, "取值只能是 " + String.join("/", allowed));
    }
}
