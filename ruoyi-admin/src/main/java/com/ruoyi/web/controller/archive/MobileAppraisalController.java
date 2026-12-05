package com.ruoyi.web.controller.archive;

import com.ruoyi.common.annotation.Anonymous;
import com.ruoyi.common.core.controller.BaseController;
import com.ruoyi.common.core.domain.AjaxResult;
import com.ruoyi.common.core.domain.entity.SysUser;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.common.utils.ShiroUtils;
import com.ruoyi.system.domain.AppraisalDue;
import com.ruoyi.system.domain.AppraisalOpinion;
import com.ruoyi.system.domain.AppraisalQuery;
import com.ruoyi.system.domain.ArchiveDestroy;
import com.ruoyi.system.domain.ArchiveDestroyItem;
import com.ruoyi.system.domain.ArchiveQuery;
import com.ruoyi.system.domain.DestroyQuery;
import com.ruoyi.system.domain.RetentionExtend;
import com.ruoyi.system.service.ArchiveAppraisalService;
import com.ruoyi.system.service.ArchiveAppraisalService.RegisterCommand;
import com.ruoyi.system.service.ArchiveDestroyService;
import com.ruoyi.system.service.ArchiveDestroyService.Actor;
import com.ruoyi.system.service.ArchiveDestroyService.ExtendCommand;
import com.ruoyi.system.service.ArchiveDestroyService.Scope;
import com.ruoyi.system.service.ArchivePermissionService;
import com.ruoyi.system.service.ArchivePermissionService.Action;
import com.ruoyi.system.service.ISysMenuService;
import com.ruoyi.system.service.ISysUserService;
import com.ruoyi.system.service.support.ArchiveCryptoUtils;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.ErrorResponse;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/**
 * M11 期限鉴定与处置 · 小程序接口。
 *
 * 范围（台账 M11-08）：到期提醒、鉴定/延期申请与进度；**不提供销毁执行**。
 * 鉴权与 M10 小程序接口同一套：@Anonymous + 手工校验 Bearer 令牌（wx_token + wx_binding），
 * 数据范围由 M13 统一权限按移动端身份生成，业务失败统一 HTTP 400 + 字符串错误码。
 */
@RestController
@RequestMapping("/api/mobile/appraisal")
public class MobileAppraisalController extends BaseController {
    private static final Logger log = LoggerFactory.getLogger(MobileAppraisalController.class);
    private static final String QUERY = "archiveAppraisalQuery";
    private static final String REGISTER = "archiveAppraisalRegister";
    private static final String EXTEND_APPLY = "archiveRetentionExtendApply";
    private static final String EXTEND_APPROVE = "archiveRetentionExtendApprove";
    private static final String DESTROY_QUERY = "archiveDestroyQuery";
    private static final int MAX_PAGE_SIZE = 50;

    private final JdbcTemplate jdbc;
    private final ISysUserService users;
    private final ISysMenuService menus;
    private final ArchiveAppraisalService appraisal;
    private final ArchiveDestroyService destroy;
    private final ArchivePermissionService unified;

    public MobileAppraisalController(JdbcTemplate jdbc, ISysUserService users, ISysMenuService menus,
                                     ArchiveAppraisalService appraisal, ArchiveDestroyService destroy,
                                     ArchivePermissionService unified) {
        this.jdbc = jdbc;
        this.users = users;
        this.menus = menus;
        this.appraisal = appraisal;
        this.destroy = destroy;
        this.unified = unified;
    }

    // ---------------------------------------------------------------- 入参

    public record PageQuery(Integer pageNum, Integer pageSize, String keyword) { }

    public record OpinionQuery(Integer pageNum, Integer pageSize, String keyword, String opinionType) { }

    public record RegisterBody(Long archiveId, String opinionType, String basis) { }

    public record ExtendApplyBody(Long archiveId, Integer extendYears, String reason) { }

    // ---------------------------------------------------------------- 1. hub 汇总

    @Anonymous
    @GetMapping("/hub")
    public ResponseEntity<AjaxResult> hub(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String header) {
        Scope scope = scope(header, QUERY);
        SysUser user = scope.user();
        return ok(unified.withUser(user.getUserId(), () -> {
            Map<String, Object> data = new LinkedHashMap<>();
            List<String> codes = appraisal.fixedRetentionCodes();
            int dueTotal = codes.isEmpty() ? 0
                : appraisal.selectDue(new AppraisalQuery(), appraisalScope(), codes).size();
            data.put("dueTotal", dueTotal);
            data.put("myExtend", destroy.selectExtendList(new DestroyQuery(), destroyScope()).size());
            data.put("destroyOrders", destroy.selectDestroyList(new DestroyQuery(), destroyScope()).size());
            data.put("canRegister", allowed(user, REGISTER));
            data.put("canApplyExtend", allowed(user, EXTEND_APPLY));
            data.put("canApproveExtend", allowed(user, EXTEND_APPROVE));
            data.put("serverDate", LocalDate.now().toString());
            return data;
        }));
    }

    // ---------------------------------------------------------------- 2. 到期待鉴定清单

    @Anonymous
    @PostMapping("/due/list")
    public ResponseEntity<AjaxResult> dueList(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String header,
            @RequestBody(required = false) PageQuery body) {
        Scope scope = scope(header, QUERY);
        PageQuery input = body == null ? new PageQuery(null, null, null) : body;
        int page = pageNum(input.pageNum());
        int size = pageSize(input.pageSize());
        return ok(unified.withUser(scope.user().getUserId(), () -> {
            List<String> codes = appraisal.fixedRetentionCodes();
            List<AppraisalDue> rows = codes.isEmpty() ? List.of()
                : appraisal.selectDue(query(input, page, size), appraisalScope(), codes);
            List<Map<String, Object>> views = new ArrayList<>(rows.size());
            for (AppraisalDue row : rows) {
                Map<String, Object> view = new LinkedHashMap<>();
                view.put("archiveId", row.getArchiveId());
                view.put("archiveCode", nullSafe(row.getArchiveCode()));
                view.put("title", nullSafe(row.getTitle()));
                view.put("retentionName", nullSafe(row.getRetentionName()));
                view.put("retentionEndDate", row.getRetentionEndDate() == null ? "" : row.getRetentionEndDate().toString());
                view.put("archiveDate", row.getArchiveDate() == null ? "" : row.getArchiveDate().toString());
                view.put("secretLevel", row.getSecretLevel());
                views.add(view);
            }
            return pageResult(views, views.size(), page, size);
        }));
    }

    // ---------------------------------------------------------------- 3. 鉴定意见回看

    @Anonymous
    @PostMapping("/opinions/list")
    public ResponseEntity<AjaxResult> opinionList(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String header,
            @RequestBody(required = false) OpinionQuery body) {
        Scope scope = scope(header, QUERY);
        OpinionQuery input = body == null ? new OpinionQuery(null, null, null, null) : body;
        int page = pageNum(input.pageNum());
        int size = pageSize(input.pageSize());
        return ok(unified.withUser(scope.user().getUserId(), () -> {
            AppraisalQuery query = query(new PageQuery(input.pageNum(), input.pageSize(), input.keyword()), page, size);
            query.setOpinionType(trim(input.opinionType()));
            List<AppraisalOpinion> rows = appraisal.selectOpinions(query, appraisalScope());
            List<Map<String, Object>> views = new ArrayList<>(rows.size());
            for (AppraisalOpinion row : rows) {
                Map<String, Object> view = new LinkedHashMap<>();
                view.put("opinionId", row.getOpinionId());
                view.put("archiveId", row.getArchiveId());
                view.put("archiveCode", nullSafe(row.getArchiveCode()));
                view.put("title", nullSafe(row.getTitle()));
                view.put("opinionType", nullSafe(row.getOpinionType()));
                view.put("opinionLabel", nullSafe(row.getOpinionLabel()));
                view.put("basis", nullSafe(row.getBasis()));
                view.put("dueDate", row.getDueDate() == null ? "" : row.getDueDate().toString());
                view.put("registrarName", nullSafe(row.getRegistrarName()));
                view.put("registeredAt", nullSafe(row.getRegisteredAtText()));
                views.add(view);
            }
            return pageResult(views, views.size(), page, size);
        }));
    }

    // ---------------------------------------------------------------- 4. 登记鉴定意见

    @Anonymous
    @PostMapping("/opinion")
    public ResponseEntity<AjaxResult> register(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String header,
            @RequestBody(required = false) RegisterBody body) {
        Scope scope = scope(header, REGISTER);
        if (body == null || body.archiveId() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请选择要登记的档案");
        }
        return ok(unified.withUser(scope.user().getUserId(), () -> {
            RegisterCommand command = new RegisterCommand(body.archiveId(),
                trim(body.opinionType()), nullSafe(body.basis()));
            AppraisalOpinion opinion = appraisal.register(command, scope.user().getUserId(),
                scope.user().getLoginName(), appraisalScope());
            Map<String, Object> view = new LinkedHashMap<>();
            view.put("opinionId", opinion.getOpinionId());
            view.put("archiveCode", nullSafe(opinion.getArchiveCode()));
            view.put("opinionLabel", nullSafe(opinion.getOpinionLabel()));
            view.put("registeredAt", nullSafe(opinion.getRegisteredAtText()));
            return view;
        }));
    }

    // ---------------------------------------------------------------- 5. 我的延期申请

    @Anonymous
    @PostMapping("/extend/list")
    public ResponseEntity<AjaxResult> extendList(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String header,
            @RequestBody(required = false) PageQuery body) {
        Scope scope = scope(header, QUERY);
        PageQuery input = body == null ? new PageQuery(null, null, null) : body;
        int page = pageNum(input.pageNum());
        int size = pageSize(input.pageSize());
        return ok(unified.withUser(scope.user().getUserId(), () -> {
            DestroyQuery query = new DestroyQuery();
            query.setArchiveCode(trim(input.keyword()));
            List<RetentionExtend> rows = destroy.selectExtendList(query, destroyScope());
            List<Map<String, Object>> views = new ArrayList<>(rows.size());
            for (RetentionExtend row : rows) {
                Map<String, Object> view = new LinkedHashMap<>();
                view.put("extendId", row.getExtendId());
                view.put("archiveCode", nullSafe(row.getArchiveCode()));
                view.put("title", nullSafe(row.getTitle()));
                view.put("originalDueDate", row.getOriginalDueDate() == null ? "" : row.getOriginalDueDate().toString());
                view.put("newDueDate", row.getNewDueDate() == null ? "" : row.getNewDueDate().toString());
                view.put("extendYears", row.getExtendYears());
                view.put("reason", nullSafe(row.getReason()));
                view.put("status", nullSafe(row.getStatus()));
                view.put("statusLabel", nullSafe(row.getStatusLabel()));
                view.put("applicantName", nullSafe(row.getApplicantName()));
                view.put("applyTime", nullSafe(row.getApplyTimeText()));
                view.put("approverName", nullSafe(row.getApproverName()));
                views.add(view);
            }
            List<Map<String, Object>> paged = page(views, page, size);
            return pageResult(paged, views.size(), page, size);
        }));
    }

    // ---------------------------------------------------------------- 6. 提交延期申请

    @Anonymous
    @PostMapping("/extend/candidates")
    public ResponseEntity<AjaxResult> extendCandidates(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String header,
            @RequestBody(required = false) PageQuery body) {
        Scope scope = scope(header, EXTEND_APPLY);
        PageQuery input = body == null ? new PageQuery(null, null, null) : body;
        int page = pageNum(input.pageNum());
        int size = pageSize(input.pageSize());
        return ok(unified.withUser(scope.user().getUserId(), () -> {
            List<ArchiveDestroyItem> rows = destroy.extendCandidates(trim(input.keyword()), null, destroyScope());
            List<Map<String, Object>> views = new ArrayList<>(rows.size());
            for (ArchiveDestroyItem row : rows) {
                Map<String, Object> view = new LinkedHashMap<>();
                view.put("archiveId", row.getArchiveId());
                view.put("archiveCode", nullSafe(row.getArchiveCode()));
                view.put("title", nullSafe(row.getTitle()));
                view.put("retentionName", nullSafe(row.getRetentionName()));
                view.put("retentionEndDate", row.getRetentionEndDate() == null ? "" : row.getRetentionEndDate().toString());
                views.add(view);
            }
            return pageResult(page(views, page, size), views.size(), page, size);
        }));
    }

    @Anonymous
    @PostMapping("/extend/apply")
    public ResponseEntity<AjaxResult> applyExtend(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String header,
            @RequestBody(required = false) ExtendApplyBody body) {
        Scope scope = scope(header, EXTEND_APPLY);
        if (body == null || body.archiveId() == null || body.extendYears() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请选择档案与延期年限");
        }
        return ok(unified.withUser(scope.user().getUserId(), () -> {
            ExtendCommand command = new ExtendCommand();
            command.setArchiveId(body.archiveId());
            command.setExtendYears(body.extendYears());
            command.setReason(nullSafe(body.reason()));
            RetentionExtend extend = destroy.applyExtend(command,
                new Actor(scope.user().getUserId(), scope.user().getLoginName()), destroyScope());
            Map<String, Object> view = new LinkedHashMap<>();
            view.put("extendId", extend.getExtendId());
            view.put("archiveCode", nullSafe(extend.getArchiveCode()));
            view.put("originalDueDate", extend.getOriginalDueDate().toString());
            view.put("newDueDate", extend.getNewDueDate().toString());
            view.put("statusLabel", nullSafe(extend.getStatusLabel()));
            return view;
        }));
    }

    // ---------------------------------------------------------------- 7. 销毁单进度（只读）

    @Anonymous
    @PostMapping("/destroy/list")
    public ResponseEntity<AjaxResult> destroyList(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String header,
            @RequestBody(required = false) PageQuery body) {
        Scope scope = scope(header, DESTROY_QUERY);
        PageQuery input = body == null ? new PageQuery(null, null, null) : body;
        int page = pageNum(input.pageNum());
        int size = pageSize(input.pageSize());
        return ok(unified.withUser(scope.user().getUserId(), () -> {
            DestroyQuery query = new DestroyQuery();
            query.setDestroyNo(trim(input.keyword()));
            List<ArchiveDestroy> rows = destroy.selectDestroyList(query, destroyScope());
            List<Map<String, Object>> views = new ArrayList<>(rows.size());
            for (ArchiveDestroy row : rows) {
                Map<String, Object> view = new LinkedHashMap<>();
                view.put("destroyId", row.getDestroyId());
                view.put("destroyNo", nullSafe(row.getDestroyNo()));
                view.put("status", nullSafe(row.getStatus()));
                view.put("statusLabel", nullSafe(row.getStatusLabel()));
                view.put("archiveCount", row.getArchiveCount());
                view.put("applicantName", nullSafe(row.getApplicantName()));
                view.put("applyTime", nullSafe(row.getApplyTimeText()));
                view.put("firstApproverName", nullSafe(row.getFirstApproverName()));
                view.put("secondApproverName", nullSafe(row.getSecondApproverName()));
                view.put("executeTime", nullSafe(row.getExecuteTimeText()));
                view.put("reason", nullSafe(row.getReason()));
                views.add(view);
            }
            List<Map<String, Object>> paged = page(views, page, size);
            return pageResult(paged, views.size(), page, size);
        }));
    }

    // ---------------------------------------------------------------- 权限与数据范围

    private Scope scope(String header, String... required) {
        SysUser user = findMiniappUser(header);
        if (user == null || !"0".equals(user.getDelFlag())) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "请重新登录");
        }
        if (!"0".equals(user.getStatus())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "账号已停用");
        }
        for (String key : required) {
            if (!allowed(user, key)) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN, "当前账号没有执行此操作的权限");
            }
        }
        return new Scope(user);
    }

    private boolean allowed(SysUser user, String perm) {
        if (user.isAdmin()) return true;
        return menus.selectPermsByUserId(user.getUserId()).contains(perm);
    }

    private record Scope(SysUser user) { }

    /** 统一权限在移动端身份下生成的数据范围。 */
    private ArchiveAppraisalService.Scope appraisalScope() {
        ArchiveQuery query = new ArchiveQuery();
        unified.query(query, Action.VIEW);
        return new ArchiveAppraisalService.Scope(true, List.of(), unified.actor().secret(),
            (String) query.getParams().get("fullScope"));
    }

    private ArchiveDestroyService.Scope destroyScope() {
        ArchiveQuery query = new ArchiveQuery();
        unified.query(query, Action.VIEW);
        return new ArchiveDestroyService.Scope((String) query.getParams().get("fullScope"));
    }

    private SysUser findMiniappUser(String header) {
        if (header == null || header.length() > 263 || !header.regionMatches(true, 0, "Bearer ", 0, 7)
                || header.substring(7).isBlank()) {
            return null;
        }
        Integer tables = jdbc.queryForObject("""
                select count(*) from information_schema.tables
                where table_schema=database() and table_name in ('wx_token','wx_binding')
                """, Integer.class);
        if (tables == null || tables != 2) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "小程序账号服务尚未接入");
        }
        String digest = ArchiveCryptoUtils.sha256Hex(header.substring(7).strip());
        var ids = jdbc.queryForList("""
                select t.user_id from wx_token t
                where t.token_digest=? and t.client_type='miniapp' and t.revoked_at is null and t.expires_at>now()
                  and exists (select 1 from wx_binding b where b.user_id=t.user_id
                              and b.bind_version=t.bind_version and b.status=1)
                """, Long.class, digest);
        return ids.isEmpty() ? null : users.selectUserById(ids.get(0));
    }

    // ---------------------------------------------------------------- 分页与参数

    private static AppraisalQuery query(PageQuery input, int page, int size) {
        AppraisalQuery query = new AppraisalQuery();
        query.setArchiveCode(trim(input == null ? null : input.keyword()));
        return query;
    }

    private static DestroyQuery destroyQuery() {
        return new DestroyQuery();
    }

    private Map<String, Object> pageResult(List<Map<String, Object>> rows, int total, int page, int size) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("rows", rows);
        data.put("total", total);
        data.put("pageNum", page);
        data.put("pageSize", size);
        data.put("hasMore", (long) page * size < total);
        return data;
    }

    private static <T> List<T> page(List<T> rows, int page, int size) {
        int from = (page - 1) * size;
        if (from >= rows.size()) return List.of();
        return rows.subList(from, Math.min(rows.size(), from + size));
    }

    private static int pageNum(Integer value) {
        return value == null || value < 1 ? 1 : value;
    }

    private static int pageSize(Integer value) {
        return value == null ? 20 : Math.min(MAX_PAGE_SIZE, Math.max(1, value));
    }

    private static String trim(String value) {
        return value == null ? null : value.trim();
    }

    private static String nullSafe(String value) {
        return value == null ? "" : value;
    }

    // ---------------------------------------------------------------- 响应

    private ResponseEntity<AjaxResult> ok(Object data) {
        return ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, "no-store").body(AjaxResult.success(data));
    }

    private ResponseEntity<AjaxResult> failed(int status, Object code, String message) {
        AjaxResult body = new AjaxResult();
        body.put("code", code == null ? status : code);
        body.put("msg", message);
        return ResponseEntity.status(status).header(HttpHeaders.CACHE_CONTROL, "no-store").body(body);
    }

    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<AjaxResult> accessError(ResponseStatusException error) {
        int status = error.getStatusCode().value();
        return failed(status, status, error.getReason() == null ? "操作未完成" : error.getReason());
    }

    @ExceptionHandler(ServiceException.class)
    public ResponseEntity<AjaxResult> serviceError(ServiceException error) {
        return failed(HttpStatus.BAD_REQUEST.value(), "PARAM_INVALID", error.getMessage());
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<AjaxResult> unexpectedError(Exception error) {
        if (error instanceof HttpMessageNotReadableException) {
            return failed(HttpStatus.BAD_REQUEST.value(), "PARAM_INVALID", "请求参数格式不正确");
        }
        if (error instanceof ErrorResponse requestError && requestError.getStatusCode().is4xxClientError()) {
            return failed(requestError.getStatusCode().value(), requestError.getStatusCode().value(), "请求参数不正确");
        }
        log.error("小程序鉴定处置接口处理失败", error);
        return failed(HttpStatus.INTERNAL_SERVER_ERROR.value(), HttpStatus.INTERNAL_SERVER_ERROR.value(),
            "鉴定处置操作暂时失败");
    }
}
