package com.ruoyi.web.controller.archive;

import com.ruoyi.common.annotation.Log;
import com.ruoyi.common.constant.ShiroConstants;
import com.ruoyi.common.core.controller.BaseController;
import com.ruoyi.common.core.domain.AjaxResult;
import com.ruoyi.common.enums.BusinessType;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.common.utils.ServletUtils;
import com.ruoyi.system.service.ArchiveApiService;
import com.ruoyi.system.service.ArchiveApiService.Client;
import com.ruoyi.system.service.ArchiveApiService.Filter;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.apache.shiro.SecurityUtils;
import org.apache.shiro.authz.annotation.RequiresPermissions;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.WebDataBinder;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

@Controller
@RequestMapping("/records/open-api")
@RequiresPermissions("archiveApiView")
public class ArchiveApiController extends BaseController {
    private final ArchiveApiService service;
    public ArchiveApiController(ArchiveApiService service) { this.service = service; }
    private static final List<String> CLIENT_HEADERS = List.of("调用方编号","调用方名称","平台用户ID","联系人","接口权限","有效期","状态","备注");
    private static final List<String> CALL_HEADERS = List.of("记录ID","调用方编号","调用方名称","接口","平台用户ID","档案ID","HTTP状态","结果","耗时ms","来源IP","说明","来源","调用时间");

    @InitBinder("apiFilter")
    public void filter(WebDataBinder binder) {
        binder.setAllowedFields("keyword","status","clientCode","apiCode","result","from","to","sort");
    }

    @GetMapping
    public String page(Model model) {
        var subject = SecurityUtils.getSubject();
        if (subject.getSession().getAttribute(ShiroConstants.CSRF_TOKEN) == null)
            subject.getSession().setAttribute(ShiroConstants.CSRF_TOKEN, ServletUtils.generateToken());
        model.addAttribute("canManage", subject.isPermitted("archiveApiManage"));
        model.addAttribute("canExport", subject.isPermitted("archiveApiExport"));
        model.addAttribute("endpoints", ArchiveApiService.ENDPOINTS);
        return "archive/open-api";
    }

    @GetMapping("/options") @ResponseBody
    @RequiresPermissions("archiveApiManage")
    public AjaxResult options() { return AjaxResult.success(service.users()); }

    @GetMapping("/clients") @ResponseBody
    public AjaxResult clients(@ModelAttribute("apiFilter") Filter filter) { return AjaxResult.success(service.clients(filter)); }

    @GetMapping("/clients/{id}") @ResponseBody
    public AjaxResult client(@PathVariable long id) { return AjaxResult.success(service.client(id)); }

    @PostMapping("/clients") @ResponseBody
    @RequiresPermissions("archiveApiManage")
    @Log(title="第三方调用方",businessType=BusinessType.UPDATE)
    public AjaxResult save(@RequestBody Client client) { service.save(client,getLoginName()); return success(); }

    @PostMapping("/clients/{id}/status") @ResponseBody
    @RequiresPermissions("archiveApiManage")
    @Log(title="调用方启停",businessType=BusinessType.UPDATE)
    public AjaxResult status(@PathVariable long id, @RequestParam int revision, @RequestParam String status) {
        service.status(id,revision,status,getLoginName()); return success();
    }

    @PostMapping("/clients/{id}/key") @ResponseBody
    @RequiresPermissions("archiveApiManage")
    @Log(title="重置调用密钥",businessType=BusinessType.UPDATE,isSaveResponseData=false)
    public AjaxResult key(@PathVariable long id, @RequestParam int revision, HttpServletResponse response) {
        response.setHeader("Cache-Control","no-store, private");
        return AjaxResult.success(Map.of("key",service.rotate(id,revision,getLoginName())));
    }

    @GetMapping("/calls") @ResponseBody
    public AjaxResult calls(@ModelAttribute("apiFilter") Filter filter) { return AjaxResult.success(service.calls(filter)); }

    @GetMapping("/calls/{id}") @ResponseBody
    public AjaxResult call(@PathVariable long id) { return AjaxResult.success(service.call(id)); }

    @GetMapping("/export")
    @RequiresPermissions("archiveApiExport")
    @Log(title="接口清单",businessType=BusinessType.EXPORT)
    public void export(@RequestParam(defaultValue="clients") String type, @ModelAttribute("apiFilter") Filter filter,
                       HttpServletResponse response) throws IOException {
        boolean calls = "calls".equals(type);
        List<Map<String,Object>> rows = calls ? service.calls(filter) : service.clients(filter);
        var keys = calls ? List.of("id","clientCode","clientName","apiCode","userId","archiveId","httpStatus","result","durationMs","remoteIp","reason","source","createTime")
            : List.of("code","name","userId","contact","allowedApis","expiresOn","status","remark");
        workbook(calls ? CALL_HEADERS : CLIENT_HEADERS,rows,keys,response);
    }

    @GetMapping("/template")
    @RequiresPermissions({"archiveApiManage","archiveApiExport"})
    public void template(HttpServletResponse response) throws IOException {
        workbook(CLIENT_HEADERS,List.of(),List.of(),response);
    }

    private void workbook(List<String> headers,List<Map<String,Object>> rows,List<String> keys,HttpServletResponse response) throws IOException {
        response.setContentType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
        response.setHeader("Content-Disposition","attachment; filename=archive-api.xlsx");
        try (var book = new XSSFWorkbook()) {
            var sheet = book.createSheet("接口清单"); var header = sheet.createRow(0);
            for (int i=0;i<headers.size();i++) { header.createCell(i).setCellValue(headers.get(i)); sheet.setColumnWidth(i,5500); }
            int rowNo=1;
            for (var item:rows) { var row=sheet.createRow(rowNo++); for(int i=0;i<keys.size();i++) {
                Object value=item.get(keys.get(i)); row.createCell(i).setCellValue(value == null ? "" : value.toString());
            } }
            var guide=book.createSheet("填写说明");guide.setColumnWidth(0,24000);
            guide.createRow(0).createCell(0).setCellValue("接口权限填写SEARCH,DETAIL,DOWNLOAD中的一项或多项，以英文逗号分隔。有效期可空，或填写yyyy-MM-dd。");
            guide.createRow(1).createCell(0).setCellValue("导入仅新增调用方，状态统一为disabled；检查关联账号的档案权限后，再生成密钥并启用。已有编号不会覆盖。");
            sheet.createFreezePane(0,1);book.write(response.getOutputStream());
        }
    }

    @PostMapping("/import") @ResponseBody
    @RequiresPermissions({"archiveApiManage","archiveApiExport"})
    @Log(title="导入调用方",businessType=BusinessType.IMPORT)
    public AjaxResult importClients(@RequestParam MultipartFile file) throws IOException {
        if(file.isEmpty() || file.getSize()>2*1024*1024) throw new ServiceException("请选择2MB以内的Excel文件");
        var rows=new ArrayList<Client>();
        try(var input=file.getInputStream();var book=WorkbookFactory.create(input)) {
            var sheet=book.getSheetAt(0); var format=new DataFormatter();
            if(sheet.getLastRowNum()>500) throw new ServiceException("每次最多导入500行");
            for(int i=0;i<CLIENT_HEADERS.size();i++) if(sheet.getRow(0)==null || !CLIENT_HEADERS.get(i).equals(format.formatCellValue(sheet.getRow(0).getCell(i)).strip()))
                throw new ServiceException("表头不正确，请使用调用方导入模板");
            for(int i=1;i<=sheet.getLastRowNum();i++) {
                var row=sheet.getRow(i);if(row==null)continue;
                var values=new ArrayList<String>();for(int c=0;c<8;c++)values.add(format.formatCellValue(row.getCell(c)).strip());
                if(values.stream().allMatch(String::isEmpty))continue;
                try {
                    rows.add(new Client(null,values.get(0),values.get(1),Long.valueOf(values.get(2)),values.get(3),values.get(4),
                        values.get(5).isEmpty()?null:LocalDate.parse(values.get(5)),"disabled",values.get(7),0));
                } catch (IllegalArgumentException | java.time.format.DateTimeParseException e) { throw new ServiceException("第"+(i+1)+"行平台用户ID或日期无效"); }
            }
        }
        return AjaxResult.success("已新增"+service.importClients(rows,getLoginName())+"个调用方，请检查后启用");
    }

    @GetMapping("/print")
    @RequiresPermissions("archiveApiExport")
    public String print(@RequestParam(defaultValue="clients") String type,@ModelAttribute("apiFilter") Filter filter,Model model) {
        boolean calls="calls".equals(type);model.addAttribute("isCalls",calls);
        model.addAttribute("rows",calls?service.calls(filter):service.clients(filter));
        return "archive/open-api-print";
    }
}
