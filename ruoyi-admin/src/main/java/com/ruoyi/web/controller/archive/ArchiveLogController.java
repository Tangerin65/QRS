package com.ruoyi.web.controller.archive;

import com.ruoyi.common.annotation.Log;
import com.ruoyi.common.core.controller.BaseController;
import com.ruoyi.common.core.domain.AjaxResult;
import com.ruoyi.common.enums.BusinessType;
import com.ruoyi.system.service.ArchiveLogService;
import com.ruoyi.system.service.ArchiveLogService.Filter;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.stereotype.Controller;
import org.springframework.ui.ModelMap;
import org.springframework.web.bind.annotation.*;

import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;

@Controller
@RequestMapping("/archive/log")
public class ArchiveLogController extends BaseController {
    private final ArchiveLogService logs;
    private static final String[] FIELDS = {"event_time", "category", "title", "actor_name", "result", "object_code", "record_type", "detail"};
    private static final String[] HEADERS = {"时间", "日志类型", "事件", "账号", "结果", "关联对象", "记录来源", "详情"};

    //注入统一日志服务
    public ArchiveLogController(ArchiveLogService logs) {
        this.logs = logs;
    }

    //打开系统日志主页
    @GetMapping
    public String index(ModelMap model) {
        return page(false, model);
    }

    //打开登录日志页
    @GetMapping("/login")
    public String login(ModelMap model) {
        return page(true, model);
    }

    //共用列表布局和岗位标记
    private String page(boolean login, ModelMap model) {
        logs.requireView();
        model.put("login", login);
        model.put("system", logs.isSystem());
        return "archive/log/index";
    }

    //接收精简查询条件
    private Filter filter(boolean login, String begin, String end, String category, String keyword, String result) {
        return new Filter(login, begin, end, category, keyword, result);
    }

    //分页查询系统或登录日志
    @PostMapping("/list")
    @ResponseBody
    public Map<String, Object> list(@RequestParam(defaultValue="false") boolean login,
            @RequestParam(defaultValue="") String begin, @RequestParam(defaultValue="") String end,
            @RequestParam(defaultValue="") String category, @RequestParam(defaultValue="") String keyword,
            @RequestParam(defaultValue="") String result, @RequestParam(defaultValue="1") int pageNum,
            @RequestParam(defaultValue="10") int pageSize) {
        Filter query = filter(login, begin, end, category, keyword, result);
        return Map.of("code", 0, "rows", logs.list(query, pageNum, pageSize), "total", logs.count(query));
    }

    //统计系统日志类型数量
    @PostMapping("/statistics")
    @ResponseBody
    public List<Map<String, Object>> statistics(@RequestParam(defaultValue="") String begin,
            @RequestParam(defaultValue="") String end, @RequestParam(defaultValue="") String category,
            @RequestParam(defaultValue="") String keyword, @RequestParam(defaultValue="") String result) {
        return logs.statistics(filter(false, begin, end, category, keyword, result));
    }

    //打开单页日志详情
    @GetMapping("/detail/{source}/{id}")
    public String detail(@PathVariable String source, @PathVariable long id, ModelMap model) {
        var entry = logs.detail(source, id);
        model.put("entry", entry);
        model.put("editable", "NOTE".equals(source) && logs.isSystem());
        model.put("revisions", "NOTE".equals(source) ? logs.revisions(id) : List.of());
        return "archive/log/detail";
    }

    //打开新增或编辑人工记录弹窗
    @GetMapping("/form")
    public String form(@RequestParam(required=false) Long id, ModelMap model) {
        logs.requireSystem();
        model.put("note", id == null ? Map.of("title", "", "content", "", "result", "成功", "event_time", LocalDateTime.now().withNano(0)) : logs.note(id));
        model.put("id", id);
        return "archive/log/form";
    }

    //新增人工运行记录
    @Log(title="日志人工记录新增", businessType=BusinessType.INSERT)
    @PostMapping("/add")
    @ResponseBody
    public AjaxResult add(String title, String content, String result, String eventTime) {
        logs.addNote(title, content, result, eventTime.replace('T', ' '));
        return success();
    }

    //保存人工记录新版本
    @Log(title="日志人工记录修改", businessType=BusinessType.UPDATE)
    @PostMapping("/edit")
    @ResponseBody
    public AjaxResult edit(long id, String title, String content, String result, String eventTime, String reason) {
        logs.updateNote(id, title, content, result, eventTime.replace('T', ' '), reason);
        return success();
    }

    //逻辑删除人工记录
    @Log(title="日志人工记录删除", businessType=BusinessType.DELETE)
    @PostMapping("/remove")
    @ResponseBody
    public AjaxResult remove(long id, String reason) {
        logs.deleteNote(id, reason);
        return success();
    }

    //按查询条件直接下载CSV
    @Log(title="日志导出", businessType=BusinessType.EXPORT)
    @PostMapping("/export")
    public void export(@RequestParam(defaultValue="false") boolean login,
            @RequestParam(defaultValue="") String begin, @RequestParam(defaultValue="") String end,
            @RequestParam(defaultValue="") String category, @RequestParam(defaultValue="") String keyword,
            @RequestParam(defaultValue="") String result, HttpServletResponse response) throws IOException {
        List<Map<String, Object>> rows = logs.list(filter(login, begin, end, category, keyword, result), null, null);
        String name = URLEncoder.encode(login ? "登录日志" : "系统日志", StandardCharsets.UTF_8);
        response.setContentType("text/csv;charset=UTF-8");
        response.setHeader("Content-Disposition", "attachment;filename=" + name + ".csv");
        var writer = response.getWriter();
        writer.write('\ufeff');
        writer.println(String.join(",", HEADERS));
        for (var row : rows) {
            String[] values = new String[FIELDS.length];
            for (int i = 0; i < FIELDS.length; i++) values[i] = csv(text(row.get(FIELDS[i])));
            writer.println(String.join(",", values));
        }
    }

    //统一空值展示
    private String text(Object value) {
        return value == null ? "" : value.toString();
    }

    //转义CSV引号和字段分隔符
    private String csv(String value) {
        return "\"" + value.replace("\"", "\"\"") + "\"";
    }

    //生成完整查询结果打印表格
    @Log(title="日志打印", businessType=BusinessType.OTHER)
    @GetMapping("/print")
    public String print(@RequestParam(defaultValue="false") boolean login,
            @RequestParam(defaultValue="") String begin, @RequestParam(defaultValue="") String end,
            @RequestParam(defaultValue="") String category, @RequestParam(defaultValue="") String keyword,
            @RequestParam(defaultValue="") String result, ModelMap model) {
        Filter query = filter(login, begin, end, category, keyword, result);
        model.put("rows", logs.list(query, null, null));
        model.put("query", query);
        model.put("login", login);
        model.put("generated", LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")));
        model.put("operator", getLoginName());
        return "archive/log/print";
    }

    //读取清理设置和预计到期数量
    @GetMapping("/policy")
    @ResponseBody
    public Map<String, Object> policy() {
        logs.requireSystem();
        return Map.of("policy", logs.policy(), "expired", logs.expiredCount());
    }

    //修改日志保存策略
    @PostMapping("/policy")
    @ResponseBody
    public AjaxResult policy(int days) {
        logs.savePolicy(days);
        return success();
    }

    //按当前保存期执行清理
    @PostMapping("/clean")
    @ResponseBody
    public AjaxResult clean() {
        return success("已删除" + logs.clean() + "条到期记录");
    }

    //展示最近清理记录
    @GetMapping("/cleanups")
    @ResponseBody
    public List<Map<String, Object>> cleanups() {
        return logs.cleanups();
    }
}
