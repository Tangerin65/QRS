package com.ruoyi.web.controller.archive;

import com.ruoyi.common.annotation.Log;
import com.ruoyi.common.core.controller.BaseController;
import com.ruoyi.common.core.domain.AjaxResult;
import com.ruoyi.common.enums.BusinessType;
import com.ruoyi.common.utils.ShiroUtils;
import com.ruoyi.system.domain.ArchiveOcrMark;
import com.ruoyi.system.service.ArchiveFileService;
import com.ruoyi.system.service.ArchiveSecretLevels;
import com.ruoyi.system.service.struct.StructOcrService;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.LongPredicate;
import jakarta.servlet.http.HttpServletResponse;
import org.apache.shiro.SecurityUtils;
import org.apache.shiro.authz.annotation.RequiresPermissions;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;


@Controller
@RequestMapping("/records/struct")
public class ArchiveStructController extends BaseController {
    private final ArchiveFileService files;
    //files档案文件业务服务对象(如:查询档案,检查档案是否存在,用户是否有权访问档案...)
    private final StructOcrService struct;
    //结构化ocr业务服务对象(如:检查视觉大模型是否可用,判断自动探伤标记识别功能是否可用...)
    private final ArchiveSecretLevels secretLevels;
    //档案密级相关的权限对象(如:辅助判断用户最多可以访问哪个密级的...)
    private record AccessScope(boolean admin, LongPredicate categoryAllowed, int maxSecretLevel) {}
    //定义一个权限信息对象(是否管理员,是否有权访问这个档案分类,允许访问的最高密级)返回boolean

    public ArchiveStructController(ArchiveFileService files, StructOcrService struct,
                                   ArchiveSecretLevels secretLevels) {
        this.files = files;
        this.struct = struct;
        this.secretLevels = secretLevels;
    }

    //获取当前登录用户的身份和档案访问权限,并把这些信息封装成AccessScope对象
    private AccessScope accessScope() {
        var subject = SecurityUtils.getSubject();
        //获取当前登录用户
        boolean admin = ShiroUtils.isAdmin(getUserId());
        //判断当前用户是不是管理员
        int maxSecretLevel = secretLevels.maxAllowed(admin, level -> subject.isPermitted("archiveSecret" + level));
        //获取用户允许访问的最高密级
        return new AccessScope(admin, id -> admin || subject.isPermitted("archiveCategoryAll")
            || subject.isPermitted("archiveCategory_" + id), maxSecretLevel);
        //返回AccessScope对象,三个条件一个为true就整个为true
        //是管理员,拥有所有档案分类的访问权限,拥有当前分类的访问权限
    }

    @GetMapping("/{archiveId}/{fileId}")
    @RequiresPermissions("archiveFileView")
    //打开档案复核页面
    public String page(@PathVariable long archiveId, @PathVariable long fileId, Model model) {
        AccessScope scope = accessScope();
        //获取当前用户权限信息(包含是不是管理员scope.admin()=false,最高密级scope.maxSecretLevel()=2)
        var archive = files.requireArchive(archiveId, getLoginName(), scope.admin(),
            scope.categoryAllowed(), scope.maxSecretLevel());
        //检查档案是否允许访问(档案id,当前登录账号,是否管理员,分类权限密级,最高密级)
        model.addAttribute("archive", archive);
        model.addAttribute("fileId", fileId);
        model.addAttribute("structAvailable", struct.isAvailable());
        model.addAttribute("markAutoAvailable", struct.isMarkAutoAvailable());
        //model用于把后端数据传递给前端页面,前端根据model获取信息
        return "archive/review";
    }

    //start()启动结构化抽取
    @PostMapping("/{archiveId}/{fileId}/start")
    @ResponseBody//返回内容作为http响应数据返回(如:正在抽取)
    @RequiresPermissions("archiveFileView")
    @Log(title = "档案结构化抽取", businessType = BusinessType.OTHER)
    public AjaxResult start(@PathVariable long archiveId, @PathVariable long fileId) {
        AccessScope scope = accessScope();
        //获取当前用户权限
        struct.start(archiveId, fileId, getLoginName(), getUserId(), scope.admin(),
            scope.categoryAllowed(), scope.maxSecretLevel());
        //真正启动抽取任务(档案id,文件id,登录账号,用户id,是否为管理员,分类权限,最高密级)
        return AjaxResult.success("已提交抽取");
        //返回提示给前端("已提交抽取")
    }

    //summary()查询抽取进度
    @GetMapping("/{archiveId}/{fileId}/summary")
    @ResponseBody//返回内容作为http响应数据返回(如:已经抽取了多少..)
    @RequiresPermissions("archiveFileView")
    public AjaxResult summary(@PathVariable long archiveId, @PathVariable long fileId) {
        AccessScope scope = accessScope();
        //获取权限信息
        return AjaxResult.success(struct.summary(archiveId, fileId, getLoginName(), scope.admin(),
            scope.categoryAllowed(), scope.maxSecretLevel()));
        //调用struct.summary(),并返回提示给前端("已经抽取了多少,还有多少")
    }

    //fields:查询档案中探伤页面提取出来的字段信息
    @GetMapping("/{archiveId}/{fileId}/fields")
    @ResponseBody//方法返回的数据直接转换成 JSON 响应给前端
    @RequiresPermissions("archiveFileView")
    public AjaxResult fields(@PathVariable long archiveId, @PathVariable long fileId) {
        AccessScope scope = accessScope();
        //获取当前登录用户的数据访问范围(如"当前用户能够查看哪些档案,哪些管理权限,密级等待)
        return AjaxResult.success(struct.fields(archiveId, fileId, getLoginName(), scope.admin(),
            scope.categoryAllowed(), scope.maxSecretLevel()));
        //传入参数,调用fields()方法,真正查询档案的探伤字段
    }

    //查询档案中识别出来的标记候选结果，以及已经确认的标记结果
    @GetMapping("/{archiveId}/{fileId}/marks")
    @ResponseBody
    @RequiresPermissions("archiveFileView")
    public AjaxResult marks(@PathVariable long archiveId, @PathVariable long fileId,
                            @RequestParam(required = false) Integer pageNo) {
        AccessScope scope = accessScope();
        //获取当前登录用户的数据访问范围(如"当前用户能够查看哪些档案,哪些管理权限,密级等待)
        return AjaxResult.success(struct.marks(archiveId, fileId, pageNo, getLoginName(), scope.admin(),
            scope.categoryAllowed(), scope.maxSecretLevel()));
        //传入参数,调用marks()方法获取标记候选和已确认的标记结果
    }

    //saveMark()用于把用户人工确认后的标记结果保存到数据库
    @PostMapping("/{archiveId}/{fileId}/marks/{pageNo}")
    @ResponseBody
    @RequiresPermissions("archiveFileView")
    @Log(title = "档案探伤标记确认", businessType = BusinessType.UPDATE)
    public AjaxResult saveMarks(@PathVariable long archiveId, @PathVariable long fileId, @PathVariable int pageNo,
                                @RequestBody List<Map<String, Object>> payload) {
        //传入参数(档案id,文件id,pdf页码,保存前端提交的全部标记数据payload)
        AccessScope scope = accessScope();
        //获取当前用户权限
        List<ArchiveOcrMark> marks = new ArrayList<>();
        //创建一个新的集合
        if (payload != null) {
            for (Map<String, Object> item : payload) marks.add(toMark(item));
            //把前端数据对象转成ArchiveOcrMarks对象并放入marks集合中
        }
        struct.saveMarks(archiveId, fileId, pageNo, marks, getLoginName(), getUserId(), scope.admin(),
            scope.categoryAllowed(), scope.maxSecretLevel());
        //调用service层的saveMarks()真正进行人工标记结果的保存
        return AjaxResult.success();
        //返回成功响应的提示(如:保存成功)
    }

    /**
     * 手工映射标记字段：直接绑实体时坐标键名稍有出入就会静默变 null，最后全落成 A1 格，
     * 所以这里同时认 xPct/x、yPct/y 两套键，宁可多认一种。
     */
    private ArchiveOcrMark toMark(Map<String, Object> item) {
        ArchiveOcrMark mark = new ArchiveOcrMark();
        if (item == null) return mark;
        mark.setId(toLong(item.get("id")));
        mark.setFigureNo(toInt(item.get("figureNo")));
        mark.setSymbol(toStr(item.get("symbol")));
        mark.setCell(toStr(item.get("cell")));
        mark.setMeaning(toStr(item.get("meaning")));
        mark.setSource(toStr(item.get("source")));
        mark.setStatus(toStr(item.get("status")));
        Double x = toDouble(item.get("xPct"));
        if (x == null) x = toDouble(item.get("x"));
        Double y = toDouble(item.get("yPct"));
        if (y == null) y = toDouble(item.get("y"));
        Double w = toDouble(item.get("wPct"));
        if (w == null) w = toDouble(item.get("w"));
        Double h = toDouble(item.get("hPct"));
        if (h == null) h = toDouble(item.get("h"));
        mark.setxPct(x);
        mark.setyPct(y);
        mark.setwPct(w);
        mark.sethPct(h);
        return mark;
    }

    private static String toStr(Object value) {
        return value == null ? null : String.valueOf(value);
    }

    private static Long toLong(Object value) {
        Double number = toDouble(value);
        return number == null ? null : number.longValue();
    }

    private static Integer toInt(Object value) {
        Double number = toDouble(value);
        return number == null ? null : number.intValue();
    }

    private static Double toDouble(Object value) {
        if (value == null) return null;
        if (value instanceof Number) return ((Number) value).doubleValue();
        try {
            String text = String.valueOf(value).trim();
            return text.isEmpty() ? null : Double.valueOf(text);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    @GetMapping("/{archiveId}/{fileId}/dates")
    @ResponseBody
    @RequiresPermissions("archiveFileView")
    public AjaxResult dates(@PathVariable long archiveId, @PathVariable long fileId,
                            @RequestParam(required = false) String status) {
        //涂装日期结果，可按解析状态过滤
        AccessScope scope = accessScope();
        return AjaxResult.success(struct.dates(archiveId, fileId, status, getLoginName(), scope.admin(),
            scope.categoryAllowed(), scope.maxSecretLevel()));
    }

    @PutMapping("/{archiveId}/{fileId}/dates/{id}")
    @ResponseBody
    @RequiresPermissions("archiveFileView")
    @Log(title = "档案涂装日期修订", businessType = BusinessType.UPDATE)
    public AjaxResult updateDate(@PathVariable long archiveId, @PathVariable long fileId, @PathVariable long id,
                                 @RequestParam(required = false) String rawText,
                                 @RequestParam(required = false) String startTime,
                                 @RequestParam(required = false) String endTime,
                                 @RequestParam(required = false) String parseStatus) {
        //人工修订一条日期
        AccessScope scope = accessScope();
        struct.updateDate(archiveId, fileId, id, rawText, startTime, endTime, parseStatus, getLoginName(),
            scope.admin(), scope.categoryAllowed(), scope.maxSecretLevel());
        return AjaxResult.success();
    }

    @GetMapping(value = "/{archiveId}/{fileId}/dates/export", produces = "text/csv;charset=UTF-8")
    @ResponseBody
    @RequiresPermissions("archiveFileView")
    public String exportDates(@PathVariable long archiveId, @PathVariable long fileId, HttpServletResponse response) {
        //导出日期明细 CSV，Excel 可直接打开
        AccessScope scope = accessScope();
        response.setHeader("Content-Disposition", "attachment; filename=struct-dates-" + fileId + ".csv");
        return struct.exportDatesCsv(archiveId, fileId, getLoginName(), scope.admin(),
            scope.categoryAllowed(), scope.maxSecretLevel());
    }

    @GetMapping(value = "/{archiveId}/{fileId}/image/{pageNo}", produces = MediaType.IMAGE_JPEG_VALUE)
    @ResponseBody
    @RequiresPermissions("archiveFileView")
    public byte[] pageImage(@PathVariable long archiveId, @PathVariable long fileId, @PathVariable int pageNo) {
        //复核用页面图，叠加标记框在浏览器里完成
        AccessScope scope = accessScope();
        return struct.pageImage(archiveId, fileId, pageNo, getLoginName(), scope.admin(),
            scope.categoryAllowed(), scope.maxSecretLevel());
    }
    @GetMapping(value = "/{archiveId}/{fileId}/figure/{pageNo}/{figureNo}", produces = MediaType.IMAGE_JPEG_VALUE)
    @ResponseBody
    @RequiresPermissions("archiveFileView")
    public byte[] figureImage(@PathVariable long archiveId, @PathVariable long fileId, @PathVariable int pageNo,
                              @PathVariable int figureNo) {
        //复核用位置图：已按模板裁切，坐标以裁切图为基准
        AccessScope scope = accessScope();
        return struct.figureImage(archiveId, fileId, pageNo, figureNo, getLoginName(), scope.admin(),
            scope.categoryAllowed(), scope.maxSecretLevel());
    }
}

