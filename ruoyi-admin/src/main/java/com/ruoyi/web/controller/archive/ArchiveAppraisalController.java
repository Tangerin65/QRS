package com.ruoyi.web.controller.archive;

import com.ruoyi.common.annotation.Log;
import com.ruoyi.common.core.controller.BaseController;
import com.ruoyi.common.core.domain.AjaxResult;
import com.ruoyi.common.core.domain.BaseEntity;
import com.ruoyi.common.core.page.TableDataInfo;
import com.ruoyi.common.enums.BusinessType;
import com.ruoyi.common.utils.ShiroUtils;
import com.ruoyi.system.domain.AppraisalQuery;
import com.ruoyi.system.service.ArchiveAppraisalService;
import com.ruoyi.system.service.ArchiveAppraisalService.Scope;
import com.ruoyi.system.service.ArchiveCatalogService;
import com.ruoyi.system.service.ArchiveCatalogService.Choice;
import com.ruoyi.system.service.ArchiveSecretLevels;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.apache.shiro.SecurityUtils;
import org.apache.shiro.authz.annotation.RequiresPermissions;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.WebDataBinder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.InitBinder;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseBody;

/**
 * M11 保管期限鉴定（本期范围）：到期档案待鉴定清单、鉴定意见登记与回看。
 * 本控制器只读 arc_archive、只写 arc_appraisal_opinion，不改档案状态/期限/授权。
 */
@Controller
@RequestMapping("/records")
public class ArchiveAppraisalController extends BaseController {
    private static final String QUERY = "archiveAppraisalQuery";
    private static final String REGISTER = "archiveAppraisalRegister";

    private final ArchiveAppraisalService appraisal;
    private final ArchiveCatalogService catalog;
    private final ArchiveSecretLevels secretLevels;

    public ArchiveAppraisalController(ArchiveAppraisalService appraisal, ArchiveCatalogService catalog,
                                      ArchiveSecretLevels secretLevels) {
        this.appraisal = appraisal;
        this.catalog = catalog;
        this.secretLevels = secretLevels;
    }

    /**
     * 复用 M10 已落地的数据范围口径；M13 统一权限服务未合入前不另造授权模型。
     * 分类取启用末级分类，密级按 archiveSecret{n} 上限。
     */
    private Scope accessScope() {
        var subject = SecurityUtils.getSubject();
        boolean admin = ShiroUtils.isAdmin(getUserId());
        List<Long> categoryIds = new ArrayList<>();
        for (Choice choice : catalog.registrationChoices("",
            id -> admin || subject.isPermitted("archiveCategoryAll") || subject.isPermitted("archiveCategory_" + id)))
            categoryIds.add(choice.id());
        int maxSecretLevel = secretLevels.maxAllowed(admin, level -> subject.isPermitted("archiveSecret" + level));
        return new Scope(admin, categoryIds, maxSecretLevel);
    }

    public static class OpinionRequest {
        private long archiveId;
        private String opinionType;
        private String basis;
        public long getArchiveId() { return archiveId; }
        public void setArchiveId(long archiveId) { this.archiveId = archiveId; }
        public String getOpinionType() { return opinionType; }
        public void setOpinionType(String opinionType) { this.opinionType = opinionType; }
        public String getBasis() { return basis; }
        public void setBasis(String basis) { this.basis = basis; }
    }

    @InitBinder("appraisalQuery")
    public void initBinder(WebDataBinder binder) {
        binder.setAllowedFields("archiveCode", "title", "opinionType", "dateFrom", "dateTo", "sortBy", "sortOrder");
    }

    @GetMapping("/appraisal")
    @RequiresPermissions(QUERY)
    public String page(Model model) {
        model.addAttribute("opinionTypes", appraisal.opinionTypes());
        model.addAttribute("today", LocalDate.now().toString());
        model.addAttribute("canRegister", SecurityUtils.getSubject().isPermitted(REGISTER));
        return "archive/appraisal/index";
    }

    @PostMapping("/appraisal/due/list")
    @ResponseBody
    @RequiresPermissions(QUERY)
    public TableDataInfo dueList(@ModelAttribute("appraisalQuery") AppraisalQuery query) {
        Scope scope = accessScope();
        if (!scope.available()) return emptyTable();
        // 先按 M10 字典口径算出「有限且可识别」的编码，再交给分页查询，避免先分页后过滤。
        List<String> codes = appraisal.fixedRetentionCodes();
        if (codes.isEmpty()) return emptyTable();
        markScope(query);
        startPage();
        return getDataTable(appraisal.selectDue(query, scope, codes));
    }

    @PostMapping("/appraisal/opinions/list")
    @ResponseBody
    @RequiresPermissions(QUERY)
    public TableDataInfo opinionList(@ModelAttribute("appraisalQuery") AppraisalQuery query) {
        Scope scope = accessScope();
        if (!scope.available()) return emptyTable();
        markScope(query);
        startPage();
        return getDataTable(appraisal.selectOpinions(query, scope));
    }

    @PostMapping("/appraisal/opinion")
    @ResponseBody
    @RequiresPermissions(REGISTER)
    @Log(title = "档案鉴定", businessType = BusinessType.INSERT)
    public AjaxResult register(@RequestBody OpinionRequest request) {
        ArchiveAppraisalService.RegisterCommand command = new ArchiveAppraisalService.RegisterCommand(
            request.getArchiveId(), request.getOpinionType(), request.getBasis());
        markScope(command);
        var opinion = appraisal.register(command, getUserId(), getLoginName(), accessScope());
        return success(opinion);
    }

    /**
     * 写入待处理标记。若依 @DataScope 切面会先把 dataScope 清空再按角色写入部门片段；
     * 标记仍存在说明切面未生效，Service 对普通身份从严拒绝，避免误放全量。
     */
    private void markScope(BaseEntity target) {
        target.getParams().put(ArchiveAppraisalService.DATA_SCOPE_KEY, ArchiveAppraisalService.DATA_SCOPE_MARKER);
    }

    private TableDataInfo emptyTable() {
        return getDataTable(Collections.emptyList());
    }
}
