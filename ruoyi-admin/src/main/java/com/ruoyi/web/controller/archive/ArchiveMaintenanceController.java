package com.ruoyi.web.controller.archive;

import com.alibaba.fastjson2.JSON;
import com.ruoyi.common.annotation.Log;
import com.ruoyi.common.config.RuoYiConfig;
import com.ruoyi.common.constant.ShiroConstants;
import com.ruoyi.common.core.controller.BaseController;
import com.ruoyi.common.core.domain.AjaxResult;
import com.ruoyi.common.enums.BusinessType;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.common.utils.ServletUtils;
import com.ruoyi.common.utils.file.FileUploadUtils;
import com.ruoyi.system.service.ArchiveMaintenanceAccess;
import com.ruoyi.system.service.ArchiveMaintenanceService;
import com.ruoyi.system.service.ArchivePermissionService;
import com.ruoyi.system.service.ArchiveSettingsService;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import javax.imageio.ImageIO;
import org.apache.shiro.SecurityUtils;
import org.apache.shiro.authz.annotation.RequiresPermissions;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

@Controller
@RequestMapping("/archive/maintenance")
@RequiresPermissions("arc:maintenance:view")
public class ArchiveMaintenanceController extends BaseController {
    public record Start(String type,String sourceId) {}
    public record Restore(String backupId) {}
    public record Revision(Integer revision) {}
    public record Execute(String confirmation) {}
    public record Resolution(long itemId,String note) {}
    private final ArchiveMaintenanceService maintenance;
    private final ArchiveSettingsService settings;
    private final ArchiveMaintenanceAccess access;
    private final ArchivePermissionService permissions;
    public ArchiveMaintenanceController(ArchiveMaintenanceService maintenance,ArchiveSettingsService settings,ArchiveMaintenanceAccess access,ArchivePermissionService permissions) {
        this.maintenance=maintenance;this.settings=settings;this.access=access;this.permissions=permissions;
    }
    @ModelAttribute public void checkAccess(){access.require("view");}
    @GetMapping public String page(Model model) {
        var actor=access.require("view");var subject=SecurityUtils.getSubject();
        if(subject.getSession().getAttribute(ShiroConstants.CSRF_TOKEN)==null)subject.getSession().setAttribute(ShiroConstants.CSRF_TOKEN,ServletUtils.generateToken());
        model.addAttribute("actorId",actor.id());
        for(String action:List.of("config","backup","verify","restore","approve","inspect","resolve","export","print"))
            model.addAttribute("can"+Character.toUpperCase(action.charAt(0))+action.substring(1),
                (actor.isAdmin()||!actor.has("arc_auditor")||List.of("export","print").contains(action))&&permissions.hasFunction("arc:maintenance:"+action));
        model.addAttribute("dictionaryTypes",actor.isAdmin()||(actor.has("arc_system")&&!actor.has("arc_auditor"))?settings.dictionaryTypes():List.of());return "archive/maintenance";
    }
    @GetMapping("/settings") @ResponseBody public AjaxResult settings(String keyword,String type,Boolean enabled){return AjaxResult.success(settings.settings(keyword,type,enabled));}
    @PostMapping("/settings") @ResponseBody @Log(title="系统参数",businessType=BusinessType.UPDATE)
    public AjaxResult saveSetting(@RequestBody ArchiveSettingsService.Change change){return AjaxResult.success(settings.save(change));}
    @GetMapping("/dictionaries") @ResponseBody public AjaxResult dictionaries(String keyword,String type,Boolean enabled){return AjaxResult.success(settings.dictionaries(keyword,type,enabled));}
    @PostMapping("/dictionaries") @ResponseBody @Log(title="业务字典",businessType=BusinessType.UPDATE)
    public AjaxResult saveDictionary(@RequestBody ArchiveSettingsService.DictChange change){settings.saveDictionary(change);return success();}
    @PostMapping("/dictionaries/import") @ResponseBody @Log(title="字典导入",businessType=BusinessType.IMPORT)
    public AjaxResult importDictionary(MultipartFile file){return AjaxResult.success(settings.importDictionaries(ArchiveMaintenanceWorkbook.dictionaries(file)));}
    @PostMapping("/settings/import") @ResponseBody @Log(title="参数导入",businessType=BusinessType.IMPORT)
    public AjaxResult importSettings(MultipartFile file){return AjaxResult.success(settings.importSettings(ArchiveMaintenanceWorkbook.settings(file)));}
    @GetMapping("/dictionaries/export") @Log(title="字典导出",businessType=BusinessType.EXPORT)
    public void exportDictionaries(String keyword,String type,Boolean enabled,@RequestParam(defaultValue="false") boolean form,HttpServletResponse response) throws IOException {
        access.require("export");xlsx(response,"archive-dictionaries.xlsx");
        var rows=form?List.<List<String>>of():settings.dictionaries(keyword,type,enabled).stream().map(v->List.of(text(v,"type"),text(v,"label"),text(v,"value"),text(v,"order"),Boolean.TRUE.equals(v.get("enabled"))?"启用":"停用")).toList();
        ArchiveMetaWorkbook.write(response.getOutputStream(),"业务字典",ArchiveMaintenanceWorkbook.DICTIONARY,rows,List.of("新增项使用现有字典类型；状态填写启用或停用。"));
    }
    @GetMapping("/settings/export") @Log(title="参数导出",businessType=BusinessType.EXPORT)
    public void exportSettings(String keyword,String type,Boolean enabled,@RequestParam(defaultValue="false") boolean form,HttpServletResponse response) throws IOException {
        access.require("export");xlsx(response,"archive-settings.xlsx");
        var rows=form?List.<List<String>>of():settings.settings(keyword,type,enabled).stream().map(v->List.of(text(v,"key"),text(v,"name"),text(v,"type"),JSON.toJSONString(v.get("values")),text(v,"order"),Boolean.TRUE.equals(v.get("enabled"))?"启用":"停用")).toList();
        ArchiveMetaWorkbook.write(response.getOutputStream(),"系统参数",ArchiveMaintenanceWorkbook.SETTING,rows,List.of("请按导出格式维护参数内容；相同编码更新配置。"));
    }
    @GetMapping("/settings/print") @ResponseBody
    public AjaxResult printSettings(String keyword,String type,Boolean enabled){access.require("print");return AjaxResult.success(settings.settings(keyword,type,enabled));}
    @GetMapping("/dictionaries/print") @ResponseBody
    public AjaxResult printDictionaries(String keyword,String type,Boolean enabled){access.require("print");return AjaxResult.success(settings.dictionaries(keyword,type,enabled));}
    @PostMapping("/settings/numbering/preview") @ResponseBody
    public AjaxResult previewNumber(@RequestBody Map<String,Object> value){access.require("config");var v=ArchiveSettingsService.validate("NUMBERING",value);return AjaxResult.success((Object)new ArchiveSettingsService.NumberRule(v.get("prefix").toString(),v.get("separator").toString(),((Number)v.get("width")).intValue()).format("FL",java.time.LocalDate.now().getYear(),1));}
    @GetMapping("/jobs") @ResponseBody public AjaxResult jobs(ArchiveMaintenanceService.Filter filter){return AjaxResult.success(maintenance.list(filter));}
    @GetMapping("/jobs/statistics") @ResponseBody public AjaxResult statistics(ArchiveMaintenanceService.Filter filter){return AjaxResult.success(maintenance.statistics(filter));}
    @GetMapping("/jobs/{id}") @ResponseBody public AjaxResult detail(@PathVariable String id){return AjaxResult.success(maintenance.detail(id));}
    @PostMapping("/jobs") @ResponseBody @Log(title="维护任务",businessType=BusinessType.INSERT)
    public AjaxResult start(@RequestBody Start request){return AjaxResult.success(Map.of("id",maintenance.start(request.type(),request.sourceId())));}
    @PostMapping("/restores") @ResponseBody @Log(title="恢复申请",businessType=BusinessType.INSERT)
    public AjaxResult requestRestore(@RequestBody Restore request){return AjaxResult.success(Map.of("id",maintenance.requestRestore(request.backupId())));}
    @PostMapping("/jobs/{id}/approve") @ResponseBody @Log(title="恢复核准",businessType=BusinessType.GRANT)
    public AjaxResult approve(@PathVariable String id,@RequestBody Revision request){if(request.revision()==null)throw new ServiceException("请刷新任务");maintenance.approve(id,request.revision());return success();}
    @PostMapping("/jobs/{id}/execute") @ResponseBody @Log(title="恢复执行",businessType=BusinessType.UPDATE)
    public AjaxResult execute(@PathVariable String id,@RequestBody Execute request){maintenance.executeRestore(id,request.confirmation());return success();}
    @PostMapping("/jobs/{id}/cancel") @ResponseBody @Log(title="撤销维护任务",businessType=BusinessType.UPDATE)
    public AjaxResult cancel(@PathVariable String id,@RequestBody Revision request){if(request.revision()==null)throw new ServiceException("请刷新任务");maintenance.cancel(id,request.revision());return success();}
    @GetMapping("/jobs/{id}/items") @ResponseBody public AjaxResult items(@PathVariable String id,String outcome,String keyword,@RequestParam(defaultValue="1") int page,@RequestParam(defaultValue="15") int pageSize){return AjaxResult.success(maintenance.itemPage(id,outcome,keyword,page,pageSize));}
    @GetMapping("/issues/{id}/actions") @ResponseBody public AjaxResult actions(@PathVariable long id){return AjaxResult.success(maintenance.actions(id));}
    @PostMapping("/issues/recheck") @ResponseBody @Log(title="巡检异常处理",businessType=BusinessType.UPDATE)
    public AjaxResult recheck(@RequestBody Resolution request){return AjaxResult.success(Map.of("id",maintenance.recheck(request.itemId(),request.note())));}
    @GetMapping("/alerts") @ResponseBody public AjaxResult alerts(@RequestParam(defaultValue="false") boolean unread){return AjaxResult.success(maintenance.alerts(unread));}
    @PostMapping("/alerts/{id}/read") @ResponseBody public AjaxResult read(@PathVariable long id){maintenance.readAlert(id);return success();}
    @PostMapping("/reminders") @ResponseBody @Log(title="生成期限提醒",businessType=BusinessType.INSERT)
    public AjaxResult reminders(){return AjaxResult.success(maintenance.remindersNow());}
    @GetMapping("/jobs/export") @Log(title="维护记录导出",businessType=BusinessType.EXPORT)
    public void exportJobs(ArchiveMaintenanceService.Filter filter,HttpServletResponse response) throws IOException {
        xlsx(response,"maintenance-jobs.xlsx");
        ArchiveMetaWorkbook.write(response.getOutputStream(),"维护记录",List.of("编号","任务类型","状态","执行人","创建时间","完成时间","失败原因"),
            maintenance.all(filter,"export").stream().map(v->List.of(text(v,"job_id"),type(text(v,"job_type")),status(text(v,"status")),text(v,"actor_name"),text(v,"create_time"),text(v,"finished_time"),text(v,"error_message"))).toList(),List.of());
    }
    @GetMapping("/jobs/print") @ResponseBody public AjaxResult printJobs(ArchiveMaintenanceService.Filter filter){return AjaxResult.success(maintenance.all(filter,"print"));}
    @GetMapping("/jobs/{id}/items/export") @Log(title="巡检报告导出",businessType=BusinessType.EXPORT)
    public void exportItems(@PathVariable String id,String outcome,String keyword,HttpServletResponse response) throws IOException {
        xlsx(response,"inspection-report.xlsx");
        ArchiveMetaWorkbook.write(response.getOutputStream(),"保存巡检",List.of("附件编号","版本","文件名称","预期大小","实际大小","检查结果","问题","格式检查","处理状态"),
            maintenance.items(id,outcome,keyword,"export").stream().map(v->List.of(text(v,"file_id"),text(v,"version_no"),text(v,"file_name"),text(v,"expected_size"),text(v,"actual_size"),outcome(text(v,"outcome")),text(v,"issue"),text(v,"format_check"),((Number)v.get("resolved")).intValue()==1?"已处理":"—")).toList(),List.of());
    }
    @GetMapping("/jobs/{id}/items/print") @ResponseBody public AjaxResult printItems(@PathVariable String id,String outcome,String keyword){return AjaxResult.success(maintenance.items(id,outcome,keyword,"print"));}
    @PostMapping("/branding/logo") @ResponseBody @Log(title="系统Logo",businessType=BusinessType.UPDATE)
    public AjaxResult uploadLogo(MultipartFile file) throws Exception {
        access.require("config");if(file==null||file.isEmpty()||file.getSize()>2*1024*1024)throw new ServiceException("Logo不得超过2MB");
        try(var image=ImageIO.createImageInputStream(file.getInputStream())) {
            var readers=ImageIO.getImageReaders(image);if(!readers.hasNext())throw new ServiceException("请选择PNG、JPG或GIF图片");
            var reader=readers.next();try{reader.setInput(image);if(reader.getWidth(0)>2048||reader.getHeight(0)>2048)throw new ServiceException("Logo尺寸不得超过2048×2048");reader.read(0);}finally{reader.dispose();}
        }
        String path=FileUploadUtils.upload(RuoYiConfig.getProfile(),file,new String[]{"png","jpg","jpeg","gif"});return AjaxResult.success(Map.of("path",path));
    }
    static String text(Map<String,Object> row,String key){Object v=row.get(key);return v==null?"":v.toString();}
    static String type(String type){return switch(type){case "BACKUP"->"全量备份";case "VERIFY"->"备份校验";case "RESTORE"->"恢复验证";case "INSPECT"->"保存巡检";case "RECHECK"->"异常复检";default->type;};}
    static String status(String state){return switch(state){case "PENDING"->"排队中";case "REQUESTED"->"待核准";case "APPROVED"->"已核准";case "RUNNING"->"执行中";case "SUCCESS"->"已完成";case "FAILED"->"执行失败";case "CANCELLED"->"已撤销";default->state;};}
    static String outcome(String result){return switch(result){case "PASSED"->"通过";case "FAILED"->"异常";case "WARNING"->"需关注";default->result;};}
    private static void xlsx(HttpServletResponse response,String name){response.setContentType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");response.setHeader("Content-Disposition","attachment; filename="+name);}
}
