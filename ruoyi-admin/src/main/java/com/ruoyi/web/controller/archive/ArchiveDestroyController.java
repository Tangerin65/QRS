package com.ruoyi.web.controller.archive;

import com.ruoyi.common.annotation.Log;
import com.ruoyi.common.core.controller.BaseController;
import com.ruoyi.common.core.domain.AjaxResult;
import com.ruoyi.common.core.page.TableDataInfo;
import com.ruoyi.common.enums.BusinessType;
import com.ruoyi.common.utils.ShiroUtils;
import com.ruoyi.system.domain.ArchiveDestroy;
import com.ruoyi.system.domain.DestroyQuery;
import com.ruoyi.system.domain.RetentionExtend;
import com.ruoyi.system.service.ArchiveDestroyService;
import com.ruoyi.system.service.ArchiveDestroyService.Actor;
import com.ruoyi.system.service.ArchiveDestroyService.ApplyCommand;
import com.ruoyi.system.service.ArchiveDestroyService.ExtendCommand;
import com.ruoyi.system.service.ArchiveDestroyService.Scope;
import com.ruoyi.system.service.ArchivePermissionService;
import com.ruoyi.system.service.ArchivePermissionService.Action;
import com.ruoyi.system.domain.ArchiveQuery;
import java.time.LocalDate;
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
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;

/**
 * M11 期限延期与销毁处理（销毁登记/模拟执行）。
 *
 * 权限矩阵：期限鉴定与处置（含鉴定审批、销毁审批及受控执行）归档案管理员，
 * 页面与动作由下列权限点控制，服务端不另做岗位键硬编码。
 */
@Controller
@RequestMapping("/records")
public class ArchiveDestroyController extends BaseController {
    private static final String QUERY = "archiveDestroyQuery";
    private static final String APPLY = "archiveDestroyApply";
    private static final String APPROVE = "archiveDestroyApprove";
    private static final String EXECUTE = "archiveDestroyExecute";
    private static final String EXTEND_APPLY = "archiveRetentionExtendApply";
    private static final String EXTEND_APPROVE = "archiveRetentionExtendApprove";

    private final ArchiveDestroyService service;
    private final ArchivePermissionService permissions;

    public ArchiveDestroyController(ArchiveDestroyService service, ArchivePermissionService permissions) {
        this.service = service;
        this.permissions = permissions;
    }

    /** 沿用统一档案权限生成数据范围，与鉴定页口径一致。 */
    private Scope accessScope() {
        ArchiveQuery query = new ArchiveQuery();
        permissions.query(query, Action.VIEW);
        return new Scope((String) query.getParams().get("fullScope"));
    }

    private Actor actor() {
        return new Actor(getUserId(), getLoginName());
    }

    public static class ApplyRequest {
        private List<Long> archiveIds;
        private String reason;
        private String basis;
        public List<Long> getArchiveIds() { return archiveIds; }
        public void setArchiveIds(List<Long> archiveIds) { this.archiveIds = archiveIds; }
        public String getReason() { return reason; }
        public void setReason(String reason) { this.reason = reason; }
        public String getBasis() { return basis; }
        public void setBasis(String basis) { this.basis = basis; }
    }

    public static class OpinionRequest {
        private long destroyId;
        private String opinion;
        public long getDestroyId() { return destroyId; }
        public void setDestroyId(long destroyId) { this.destroyId = destroyId; }
        public String getOpinion() { return opinion; }
        public void setOpinion(String opinion) { this.opinion = opinion; }
    }

    public static class ReasonRequest {
        private long destroyId;
        private String reason;
        public long getDestroyId() { return destroyId; }
        public void setDestroyId(long destroyId) { this.destroyId = destroyId; }
        public String getReason() { return reason; }
        public void setReason(String reason) { this.reason = reason; }
    }

    public static class ExecuteRequest {
        private long destroyId;
        private String scopeNote;
        public long getDestroyId() { return destroyId; }
        public void setDestroyId(long destroyId) { this.destroyId = destroyId; }
        public String getScopeNote() { return scopeNote; }
        public void setScopeNote(String scopeNote) { this.scopeNote = scopeNote; }
    }

    public static class ExtendApplyRequest {
        private long archiveId;
        private int extendYears;
        private String reason;
        public long getArchiveId() { return archiveId; }
        public void setArchiveId(long archiveId) { this.archiveId = archiveId; }
        public int getExtendYears() { return extendYears; }
        public void setExtendYears(int extendYears) { this.extendYears = extendYears; }
        public String getReason() { return reason; }
        public void setReason(String reason) { this.reason = reason; }
    }

    public static class ExtendOpinionRequest {
        private long extendId;
        private String opinion;
        public long getExtendId() { return extendId; }
        public void setExtendId(long extendId) { this.extendId = extendId; }
        public String getOpinion() { return opinion; }
        public void setOpinion(String opinion) { this.opinion = opinion; }
    }

    public static class ExtendWithdrawRequest {
        private long extendId;
        public long getExtendId() { return extendId; }
        public void setExtendId(long extendId) { this.extendId = extendId; }
    }

    @InitBinder("destroyQuery")
    public void initBinder(WebDataBinder binder) {
        binder.setAllowedFields("destroyNo", "archiveCode", "title", "status", "extendStatus",
            "dateFrom", "dateTo", "sortBy", "sortOrder");
    }

    @GetMapping("/destroy")
    @RequiresPermissions(QUERY)
    public String page(Model model) {
        model.addAttribute("destroyStatuses", service.destroyStatuses());
        model.addAttribute("extendStatuses", service.extendStatuses());
        model.addAttribute("extendYears", service.extendYears());
        model.addAttribute("today", LocalDate.now().toString());
        model.addAttribute("canApply", SecurityUtils.getSubject().isPermitted(APPLY));
        model.addAttribute("canApprove", SecurityUtils.getSubject().isPermitted(APPROVE));
        model.addAttribute("canExecute", SecurityUtils.getSubject().isPermitted(EXECUTE));
        model.addAttribute("canExtendApply", SecurityUtils.getSubject().isPermitted(EXTEND_APPLY));
        model.addAttribute("canExtendApprove", SecurityUtils.getSubject().isPermitted(EXTEND_APPROVE));
        return "archive/destroy/index";
    }

    @PostMapping("/destroy/list")
    @ResponseBody
    @RequiresPermissions(QUERY)
    public TableDataInfo list(@ModelAttribute("destroyQuery") DestroyQuery query) {
        Scope scope = accessScope();
        if (!scope.available()) return getDataTable(Collections.emptyList());
        startPage();
        return getDataTable(service.selectDestroyList(query, scope));
    }

    @GetMapping("/destroy/detail")
    @ResponseBody
    @RequiresPermissions(QUERY)
    public AjaxResult detail(@RequestParam long destroyId) {
        return success(service.destroyDetail(destroyId, accessScope()));
    }

    @PostMapping("/destroy/statistics")
    @ResponseBody
    @RequiresPermissions(QUERY)
    public AjaxResult statistics() {
        return success(service.statistics(accessScope()));
    }

    @PostMapping("/destroy/candidates")
    @ResponseBody
    @RequiresPermissions(APPLY)
    public AjaxResult destroyCandidates(@ModelAttribute("destroyQuery") DestroyQuery query) {
        return success(service.destroyCandidates(query.getArchiveCode(), query.getTitle(), accessScope()));
    }

    @PostMapping("/extend/candidates")
    @ResponseBody
    @RequiresPermissions(EXTEND_APPLY)
    public AjaxResult extendCandidates(@ModelAttribute("destroyQuery") DestroyQuery query) {
        return success(service.extendCandidates(query.getArchiveCode(), query.getTitle(), accessScope()));
    }

    @PostMapping("/destroy/apply")
    @ResponseBody
    @RequiresPermissions(APPLY)
    @Log(title = "销毁申请", businessType = BusinessType.INSERT)
    public AjaxResult apply(@RequestBody ApplyRequest request) {
        ApplyCommand command = new ApplyCommand();
        command.setArchiveIds(request.getArchiveIds());
        command.setReason(request.getReason());
        command.setBasis(request.getBasis());
        return success(service.apply(command, actor(), accessScope()));
    }

    @PostMapping("/destroy/approve-first")
    @ResponseBody
    @RequiresPermissions(APPROVE)
    @Log(title = "销毁一级审批", businessType = BusinessType.UPDATE)
    public AjaxResult approveFirst(@RequestBody OpinionRequest request) {
        return success(service.approveFirst(request.getDestroyId(), request.getOpinion(), actor(), accessScope()));
    }

    @PostMapping("/destroy/approve-second")
    @ResponseBody
    @RequiresPermissions(APPROVE)
    @Log(title = "销毁二级审批", businessType = BusinessType.UPDATE)
    public AjaxResult approveSecond(@RequestBody OpinionRequest request) {
        return success(service.approveSecond(request.getDestroyId(), request.getOpinion(), actor(), accessScope()));
    }

    @PostMapping("/destroy/reject")
    @ResponseBody
    @RequiresPermissions(APPROVE)
    @Log(title = "销毁驳回", businessType = BusinessType.UPDATE)
    public AjaxResult reject(@RequestBody ReasonRequest request) {
        return success(service.reject(request.getDestroyId(), request.getReason(), actor(), accessScope()));
    }

    @PostMapping("/destroy/withdraw")
    @ResponseBody
    @RequiresPermissions(APPLY)
    @Log(title = "销毁撤回", businessType = BusinessType.UPDATE)
    public AjaxResult withdraw(@RequestBody ReasonRequest request) {
        return success(service.withdraw(request.getDestroyId(), request.getReason(), actor(), accessScope()));
    }

    @PostMapping("/destroy/execute")
    @ResponseBody
    @RequiresPermissions(EXECUTE)
    @Log(title = "销毁执行", businessType = BusinessType.UPDATE)
    public AjaxResult execute(@RequestBody ExecuteRequest request) {
        return success(service.execute(request.getDestroyId(), request.getScopeNote(), actor(), accessScope()));
    }

    @PostMapping("/extend/list")
    @ResponseBody
    @RequiresPermissions(QUERY)
    public TableDataInfo extendList(@ModelAttribute("destroyQuery") DestroyQuery query) {
        Scope scope = accessScope();
        if (!scope.available()) return getDataTable(Collections.emptyList());
        startPage();
        return getDataTable(service.selectExtendList(query, scope));
    }

    @PostMapping("/extend/apply")
    @ResponseBody
    @RequiresPermissions(EXTEND_APPLY)
    @Log(title = "延期申请", businessType = BusinessType.INSERT)
    public AjaxResult applyExtend(@RequestBody ExtendApplyRequest request) {
        ExtendCommand command = new ExtendCommand();
        command.setArchiveId(request.getArchiveId());
        command.setExtendYears(request.getExtendYears());
        command.setReason(request.getReason());
        RetentionExtend extend = service.applyExtend(command, actor(), accessScope());
        return success(extend);
    }

    @PostMapping("/extend/approve")
    @ResponseBody
    @RequiresPermissions(EXTEND_APPROVE)
    @Log(title = "延期审批", businessType = BusinessType.UPDATE)
    public AjaxResult approveExtend(@RequestBody ExtendOpinionRequest request) {
        return success(service.approveExtend(request.getExtendId(), request.getOpinion(), actor(), accessScope()));
    }

    @PostMapping("/extend/reject")
    @ResponseBody
    @RequiresPermissions(EXTEND_APPROVE)
    @Log(title = "延期驳回", businessType = BusinessType.UPDATE)
    public AjaxResult rejectExtend(@RequestBody ExtendOpinionRequest request) {
        return success(service.rejectExtend(request.getExtendId(), request.getOpinion(), actor(), accessScope()));
    }

    @PostMapping("/extend/withdraw")
    @ResponseBody
    @RequiresPermissions(EXTEND_APPLY)
    public AjaxResult withdrawExtend(@RequestBody ExtendWithdrawRequest request) {
        return success(service.withdrawExtend(request.getExtendId(), actor(), accessScope()));
    }
}
