package com.ruoyi.web.controller.archive;

import com.ruoyi.common.annotation.Log;
import com.ruoyi.common.core.controller.BaseController;
import com.ruoyi.common.core.domain.AjaxResult;
import com.ruoyi.common.enums.BusinessType;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.system.service.ArchivePreviewRules;
import com.ruoyi.system.service.ArchivePreviewRules.Rule;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.apache.shiro.authz.annotation.RequiresPermissions;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

@Controller
@RequestMapping("/records/preview-rules")
@RequiresPermissions("archivePreviewRule")
public class ArchivePreviewRuleController extends BaseController {
    private final ArchivePreviewRules rules;
    private static final List<String> HEADERS = List.of("规则名称", "文件格式", "允许预览", "允许下载", "允许打印", "添加水印", "水印文字", "状态", "排序");
    public ArchivePreviewRuleController(ArchivePreviewRules rules) { this.rules = rules; }

    @GetMapping
    public String page() { return "archive/preview-rules"; }

    @GetMapping("/list")
    @ResponseBody
    public AjaxResult list(@RequestParam(defaultValue="") String keyword, @RequestParam(defaultValue="") String extension,
            @RequestParam(defaultValue="") String status, @RequestParam(defaultValue="") String sort) {
        return AjaxResult.success(rules.list(keyword, extension, status, sort));
    }

    @GetMapping("/{id}")
    @ResponseBody
    public AjaxResult detail(@PathVariable long id) { return AjaxResult.success(rules.get(id)); }

    @PostMapping("/save")
    @ResponseBody
    @Log(title="预览规则", businessType=BusinessType.UPDATE)
    public AjaxResult save(@RequestBody Rule rule) { rules.save(rule, getLoginName()); return success(); }

    @PostMapping("/{id}/disable")
    @ResponseBody
    @Log(title="停用预览规则", businessType=BusinessType.UPDATE)
    public AjaxResult disable(@PathVariable long id, @RequestParam int revision) {
        rules.disable(id, revision, getLoginName()); return success();
    }

    @GetMapping({"/export", "/template"})
    @Log(title="预览规则", businessType=BusinessType.EXPORT)
    public void export(@RequestParam(defaultValue="") String keyword, @RequestParam(defaultValue="") String extension,
            @RequestParam(defaultValue="") String status, @RequestParam(defaultValue="") String sort,
            jakarta.servlet.http.HttpServletRequest request, HttpServletResponse response) throws IOException {
        var rows = request.getRequestURI().endsWith("/template") ? List.<Rule>of() : rules.list(keyword, extension, status, sort);
        response.setContentType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
        response.setHeader("Content-Disposition", "attachment; filename=preview-rules.xlsx");
        try (var book = new XSSFWorkbook()) {
            var sheet = book.createSheet("预览规则");
            var header = sheet.createRow(0);
            for (int i=0; i<HEADERS.size(); i++) { header.createCell(i).setCellValue(HEADERS.get(i)); sheet.setColumnWidth(i, i==6 ? 10000 : 4500); }
            int index = 1;
            for (Rule rule : rows) {
                var row = sheet.createRow(index++);
                var values = List.of(rule.name(), rule.extension(), yes(rule.preview()), yes(rule.download()), yes(rule.print()),
                    yes(rule.watermark()), rule.watermarkText(), rule.status(), Integer.toString(rule.sortOrder()));
                for (int i=0; i<values.size(); i++) row.createCell(i).setCellValue(values.get(i));
            }
            var guide = book.createSheet("填写说明");
            guide.setColumnWidth(0, 22000);
            guide.createRow(0).createCell(0).setCellValue("布尔项填写是或否；状态填写active或disabled；同格式导入会更新规则；整批校验失败不写入。");
            guide.createRow(1).createCell(0).setCellValue("可预览：PDF、常见图片、UTF-8 TXT/MD、Office正文阅读副本；其他格式只允许下载。");
            sheet.createFreezePane(0,1); book.write(response.getOutputStream());
        }
    }

    @PostMapping("/import")
    @ResponseBody
    @Log(title="导入预览规则", businessType=BusinessType.IMPORT)
    public AjaxResult importRules(@RequestParam MultipartFile file) throws IOException {
        if (file.isEmpty() || file.getSize()>2*1024*1024) throw new ServiceException("请选择2MB以内的Excel文件");
        var rows = new ArrayList<Rule>();
        try (var book = WorkbookFactory.create(file.getInputStream())) {
            var sheet = book.getSheetAt(0); var format = new DataFormatter();
            if (sheet.getLastRowNum()>500) throw new ServiceException("每次最多导入500条");
            for (int i=0; i<HEADERS.size(); i++)
                if (sheet.getRow(0)==null || !HEADERS.get(i).equals(format.formatCellValue(sheet.getRow(0).getCell(i)).strip()))
                    throw new ServiceException("表头不正确，请使用导入模板");
            for (int i=1; i<=sheet.getLastRowNum(); i++) {
                var row = sheet.getRow(i); if (row==null) continue;
                var values = new ArrayList<String>();
                for (int col=0; col<9; col++) values.add(format.formatCellValue(row.getCell(col)).strip());
                if (values.stream().allMatch(String::isEmpty)) continue;
                if (!values.get(8).matches("\\d{1,6}")) throw new ServiceException("第"+(i+1)+"行排序无效");
                rows.add(new Rule(null, values.get(0), values.get(1), flag(values.get(2)), flag(values.get(3)),
                    flag(values.get(4)), flag(values.get(5)), values.get(6), values.get(7), Integer.parseInt(values.get(8)), 0));
            }
        }
        return AjaxResult.success("已导入"+rules.importRules(rows, getLoginName())+"条规则");
    }

    @GetMapping("/print")
    public String print(@RequestParam(defaultValue="") String keyword, @RequestParam(defaultValue="") String extension,
            @RequestParam(defaultValue="") String status, @RequestParam(defaultValue="") String sort, Model model) {
        model.addAttribute("rows", rules.list(keyword, extension, status, sort));
        return "archive/preview-rules-print";
    }

    private static String yes(boolean value) { return value ? "是" : "否"; }
    private static boolean flag(String value) {
        if (value.equals("是")) return true;
        if (value.equals("否")) return false;
        throw new ServiceException("允许操作和水印列只能填写是或否");
    }
}
