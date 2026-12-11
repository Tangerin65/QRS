package com.ruoyi.web.controller.message;

import com.ruoyi.common.core.controller.BaseController;
import com.ruoyi.common.core.domain.AjaxResult;
import com.ruoyi.common.core.page.TableDataInfo;
import com.ruoyi.common.utils.ShiroUtils;
import com.ruoyi.common.core.domain.entity.SysUser;
import com.ruoyi.system.domain.BizMessage;
import com.ruoyi.system.domain.BizNotice;
import com.ruoyi.system.domain.BizTodo;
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
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;

/** M16 待办与消息中心。 */
@Controller
@RequestMapping("/message")
public class MessageCenterController extends BaseController {

    private static final String QUERY = "messageQuery";

    private final IMessageCenterService messages;

    @Value("${message.receive-token:}")
    private String receiveToken;

    public MessageCenterController(IMessageCenterService messages) {
        this.messages = messages;
    }

    @GetMapping("/list")
    @RequiresPermissions(QUERY)
    public String page() {
        return "message/list";
    }

    @PostMapping("/todos")
    @ResponseBody
    @RequiresPermissions("todoQuery")
    public TableDataInfo todos(MessageQuery query) {
        query.setOwnerId(getUserId());
        return getDataTable(messages.selectTodos(query));
    }

    @GetMapping("/todos/count")
    @ResponseBody
    @RequiresPermissions("todoQuery")
    public AjaxResult todoCount() {
        return AjaxResult.success(messages.pendingCount(getUserId()));
    }

    @PostMapping("/todo/{todoId}/finish")
    @ResponseBody
    @RequiresPermissions("todoFinish")
    public AjaxResult finish(@PathVariable long todoId) {
        messages.finishTodo(todoId, getUserId(), getLoginName());
        return success();
    }

    @PostMapping("/inbox")
    @ResponseBody
    @RequiresPermissions(QUERY)
    public TableDataInfo inbox(MessageQuery query) {
        query.setOwnerId(getUserId());
        return getDataTable(messages.selectMessages(query));
    }

    @GetMapping("/inbox/count")
    @ResponseBody
    @RequiresPermissions(QUERY)
    public AjaxResult unreadCount() {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("unread", messages.unreadCount(getUserId()));
        data.put("todo", messages.pendingCount(getUserId()));
        return AjaxResult.success(data);
    }

    @PostMapping("/read-all")
    @ResponseBody
    @RequiresPermissions(QUERY)
    public AjaxResult readAll() {
        return AjaxResult.success(messages.readAll(getUserId()));
    }

    @PostMapping("/read/{messageId}")
    @ResponseBody
    @RequiresPermissions(QUERY)
    public AjaxResult read(@PathVariable long messageId) {
        messages.readMessage(messageId, getUserId());
        return success();
    }

    @GetMapping("/notices")
    @ResponseBody
    @RequiresPermissions(QUERY)
    public AjaxResult notices() {
        if (ShiroUtils.isAdmin(getUserId())) {
            return AjaxResult.success(messages.publishedNotices());
        }
        SysUser user = getSysUser();
        List<Long> roleIds = new ArrayList<>();
        if (user.getRoles() != null) {
            user.getRoles().forEach(role -> roleIds.add(role.getRoleId()));
        }
        List<BizNotice> rows = messages.visibleNotices(user.getDeptId(), roleIds);
        return AjaxResult.success(rows);
    }

    @GetMapping("/todo/{todoId}")
    @ResponseBody
    @RequiresPermissions("todoQuery")
    public AjaxResult todoDetail(@PathVariable long todoId) {
        BizTodo todo = messages.selectTodo(todoId);
        if (todo.getOwnerId() == null || !todo.getOwnerId().equals(getUserId())) {
            return bizError(3003, "无权查看他人待办");
        }
        return AjaxResult.success(todo);
    }

    @GetMapping("/mail/{messageId}")
    @ResponseBody
    @RequiresPermissions(QUERY)
    public AjaxResult messageDetail(@PathVariable long messageId) {
        BizMessage message = messages.selectMessage(messageId);
        if (message.getOwnerId() == null || !message.getOwnerId().equals(getUserId())) {
            return bizError(3003, "无权查看他人消息");
        }
        return AjaxResult.success(message);
    }

    @GetMapping("/statistics")
    @ResponseBody
    @RequiresPermissions(QUERY)
    public AjaxResult statistics() {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("pendingTodo", messages.pendingCount(getUserId()));
        data.put("overdueTodo", messages.pendingCountByType(getUserId(), "OVERDUE"));
        data.put("unread", messages.unreadCount(getUserId()));
        return AjaxResult.success(data);
    }

    @GetMapping("/export")
    @RequiresPermissions(QUERY)
    public void export(@RequestParam(defaultValue = "todo") String type,
                       MessageQuery query, HttpServletResponse response) throws IOException {
        query.setOwnerId(getUserId());
        query.setPageNum(1);
        query.setPageSize(10000);
        response.setContentType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
        if ("message".equals(type)) {
            response.setHeader("Content-Disposition", "attachment; filename=messages.xlsx");
            MessageWorkbook.writeMessages(messages.selectMessages(query), response.getOutputStream());
        } else {
            response.setHeader("Content-Disposition", "attachment; filename=todos.xlsx");
            MessageWorkbook.writeTodos(messages.selectTodos(query), response.getOutputStream());
        }
    }

    @GetMapping("/print")
    @RequiresPermissions(QUERY)
    public String print(@RequestParam(defaultValue = "todo") String type, MessageQuery query, Model model) {
        query.setOwnerId(getUserId());
        query.setPageNum(1);
        query.setPageSize(500);
        model.addAttribute("type", type);
        model.addAttribute("todos", "todo".equals(type) ? messages.selectTodos(query) : null);
        model.addAttribute("mails", "message".equals(type) ? messages.selectMessages(query) : null);
        model.addAttribute("operator", getLoginName());
        model.addAttribute("printedAt", LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")));
        return "message/print";
    }

    /**
     * 统一提醒接收接口（IF-080 扩展）：供其他模块或外部服务投递待办/消息。
     * 需要请求头 X-App-Token 与配置 message.receive-token 一致；未配置时拒绝。
     */
    @PostMapping("/receive")
    @ResponseBody
    public AjaxResult receive(@RequestHeader(value = "X-App-Token", required = false) String token,
                              @RequestBody Map<String, Object> body) {
        if (receiveToken == null || receiveToken.isBlank() || !receiveToken.equals(token)) {
            return bizError(7003, "提醒投递令牌无效");
        }
        Object owner = body.get("ownerId");
        if (owner == null) return bizError(1001, "缺少接收人 ownerId");
        long ownerId = Long.parseLong(String.valueOf(owner));
        String businessKey = String.valueOf(body.get("businessKey"));
        String title = String.valueOf(body.get("title"));
        // 业务事件关闭待办：action=cancel，按 (owner, businessKey) 关闭未办结的待办
        if ("cancel".equals(String.valueOf(body.get("action")))) {
            messages.cancelTodo(businessKey, str(body.get("sender"), "system"));
            return AjaxResult.success("待办已关闭");
        }
        if ("true".equals(String.valueOf(body.get("todo")))) {
            BizTodo todo = new BizTodo();
            todo.setOwnerId(ownerId);
            todo.setBusinessKey(businessKey);
            todo.setTodoType(str(body.get("todoType"), "SYSTEM"));
            todo.setTitle(title);
            todo.setContent(str(body.get("content"), ""));
            todo.setBusinessType(str(body.get("businessType"), null));
            todo.setBusinessId(str(body.get("businessId"), null));
            todo.setLinkUrl(str(body.get("linkUrl"), null));
            todo.setCreateBy(str(body.get("sender"), "system"));
            messages.createTodo(todo);
            return AjaxResult.success("待办已创建");
        }
        BizMessage message = new BizMessage();
        message.setOwnerId(ownerId);
        message.setBusinessKey(businessKey);
        message.setMessageType(str(body.get("messageType"), "SYSTEM"));
        message.setTitle(title);
        message.setContent(str(body.get("content"), ""));
        message.setBusinessType(str(body.get("businessType"), null));
        message.setBusinessId(str(body.get("businessId"), null));
        message.setLinkUrl(str(body.get("linkUrl"), null));
        message.setCreateBy(str(body.get("sender"), "system"));
        messages.sendMessage(message);
        return AjaxResult.success("消息已发送");
    }

    /** 业务码错误：若依 4.8.3 的 AjaxResult.error 只接受 String，这里补业务码。 */
    private AjaxResult bizError(int code, String message) {
        AjaxResult result = AjaxResult.error(message);
        result.put("code", code);
        return result;
    }

    private String str(Object value, String fallback) {
        return value == null ? fallback : String.valueOf(value);
    }
}
