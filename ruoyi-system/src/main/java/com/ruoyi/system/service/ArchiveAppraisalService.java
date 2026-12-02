package com.ruoyi.system.service;

import com.ruoyi.common.annotation.DataScope;
import com.ruoyi.common.core.domain.BaseEntity;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.system.domain.AppraisalDue;
import com.ruoyi.system.domain.AppraisalOpinion;
import com.ruoyi.system.domain.AppraisalQuery;
import com.ruoyi.system.mapper.ArchiveAppraisalMapper;
import com.ruoyi.system.service.ArchiveArchivingService.RetentionSpec;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * M11 保管期限鉴定（本期范围）：到期档案待鉴定清单与鉴定意见登记。
 *
 * 边界：只登记「继续保存 / 开放 / 不开放 / 申请销毁」的处置建议与依据，
 * 不回写 arc_archive 的状态、期限、开放标志或访问授权，也不创建销毁申请。
 * 期限判定直接复用 M10 的字典解析（UNKNOWN/PERMANENT/FIXED 三态），不硬编码字典键值。
 */
@Service
public class ArchiveAppraisalService {
    public static final String SUGGEST_CONTINUE = "SUGGEST_CONTINUE";
    public static final String SUGGEST_OPEN = "SUGGEST_OPEN";
    public static final String SUGGEST_KEEP_CLOSED = "SUGGEST_KEEP_CLOSED";
    public static final String SUGGEST_DESTROY = "SUGGEST_DESTROY";

    private static final int BASIS_MAX_LENGTH = 500;
    private static final DateTimeFormatter TIME_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    /** 与若依 DataScopeAspect 约定的参数键一致。 */
    public static final String DATA_SCOPE_KEY = "dataScope";
    /** 控制器写入的待处理标记；@DataScope 切面会先清空该键。切面未生效时它仍存在，用于从严拒绝。 */
    public static final String DATA_SCOPE_MARKER = "__M11_DATA_SCOPE_PENDING__";
    private static final Map<String, String> OPINION_TYPES;

    static {
        Map<String, String> types = new LinkedHashMap<>();
        types.put(SUGGEST_CONTINUE, "建议继续保存");
        types.put(SUGGEST_OPEN, "建议开放");
        types.put(SUGGEST_KEEP_CLOSED, "建议不开放");
        types.put(SUGGEST_DESTROY, "建议申请销毁");
        OPINION_TYPES = Collections.unmodifiableMap(types);
    }

    private final ArchiveAppraisalMapper mapper;
    private final ArchiveArchivingService archiving;

    public ArchiveAppraisalService(ArchiveAppraisalMapper mapper, ArchiveArchivingService archiving) {
        this.mapper = mapper;
        this.archiving = archiving;
    }

    /**
     * 当前请求的档案数据范围。口径与 M10 现有实现一致：
     * admin 或 archiveCategoryAll / archiveCategory_{id} 决定分类，archiveSecret{n} 决定密级上限。
     * M13 统一权限判断未合入前先复用该口径，不另造授权模型。
     */
    public record Scope(boolean admin, List<Long> categoryIds, int maxSecretLevel) {
        public boolean available() {
            if (admin) return true;
            return maxSecretLevel >= 0 && categoryIds != null && !categoryIds.isEmpty();
        }

        public boolean allows(Long categoryId, Integer secretLevel) {
            if (secretLevel == null || secretLevel > maxSecretLevel) return false;
            if (admin) return true;
            return categoryId != null && categoryIds != null && categoryIds.contains(categoryId);
        }
    }

    /** 登记命令；继承 BaseEntity 以承接 @DataScope 的部门范围片段。 */
    public static class RegisterCommand extends BaseEntity {
        private long archiveId;
        private String opinionType;
        private String basis;

        public RegisterCommand() {
        }

        public RegisterCommand(long archiveId, String opinionType, String basis) {
            this.archiveId = archiveId;
            this.opinionType = opinionType;
            this.basis = basis;
        }

        public long getArchiveId() { return archiveId; }
        public void setArchiveId(long archiveId) { this.archiveId = archiveId; }
        public String getOpinionType() { return opinionType; }
        public void setOpinionType(String opinionType) { this.opinionType = opinionType; }
        public String getBasis() { return basis; }
        public void setBasis(String basis) { this.basis = basis; }
    }

    public Map<String, String> opinionTypes() {
        return OPINION_TYPES;
    }

    /** 服务端业务日期，单测可覆写。 */
    protected LocalDate businessDate() {
        return LocalDate.now();
    }

    /** 期限字典读取口，单测可覆写，避免连库。 */
    protected Map<String, String> retentionDictionary() {
        return archiving.retentionDict();
    }

    /**
     * 按 M10 口径筛出「有限且可识别」的保管期限编码：
     * 永久、字典缺失/无法识别、空编码都不进入待鉴定清单。
     */
    public List<String> fixedRetentionCodes() {
        List<Map<String, Object>> rows = mapper.selectArchivedRetentionPairs();
        if (rows == null || rows.isEmpty()) return Collections.emptyList();
        Map<String, String> dict = retentionDictionary();
        LinkedHashSet<String> codes = new LinkedHashSet<>();
        for (Map<String, Object> row : rows) {
            String code = text(row.get("code"));
            if (code.isBlank()) continue;
            RetentionSpec spec = archiving.resolveRetention(code, text(row.get("name")), dict);
            if (spec.recognized() && !spec.permanent()) codes.add(code);
        }
        return new ArrayList<>(codes);
    }

    /** 到期未登记清单。调用方需先按分页参数 startPage()，本方法只做范围与期限过滤。 */
    @DataScope(deptAlias = "a", deptField = "dept_id", permission = "archiveAppraisalQuery")
    public List<AppraisalDue> selectDue(AppraisalQuery query, Scope scope, List<String> fixedCodes) {
        String dataScope = resolveDataScope(query, scope.admin());
        if (!scope.available() || fixedCodes == null || fixedCodes.isEmpty()) return Collections.emptyList();
        String sortBy = switch (text(query.getSortBy())) {
            case "archiveCode" -> "archiveCode";
            case "title" -> "title";
            default -> "retentionEndDate";
        };
        String sortOrder = "desc".equalsIgnoreCase(query.getSortOrder()) ? "desc" : "asc";
        return mapper.selectDueList(fixedCodes, businessDate(), scope.admin(), scope.categoryIds(),
            scope.maxSecretLevel(), trimToNull(query.getArchiveCode()), trimToNull(query.getTitle()),
            sortBy, sortOrder, dataScope);
    }

    /** 鉴定意见回看。范围与清单一致，按档案当前分类、密级与部门过滤。 */
    @DataScope(deptAlias = "a", deptField = "dept_id", permission = "archiveAppraisalQuery")
    public List<AppraisalOpinion> selectOpinions(AppraisalQuery query, Scope scope) {
        String dataScope = resolveDataScope(query, scope.admin());
        if (!scope.available()) return Collections.emptyList();
        String opinionType = trimToNull(query.getOpinionType());
        if (opinionType != null && !OPINION_TYPES.containsKey(opinionType)) {
            throw new ServiceException("鉴定意见类别不正确");
        }
        String dateFrom = normalizeDate(query.getDateFrom());
        String dateTo = normalizeDate(query.getDateTo());
        if (dateFrom != null && dateTo != null && dateFrom.compareTo(dateTo) > 0) {
            throw new ServiceException("登记日期起止范围不正确");
        }
        String sortBy = switch (text(query.getSortBy())) {
            case "dueDate" -> "dueDate";
            case "archiveCode" -> "archiveCode";
            default -> "registeredAt";
        };
        String sortOrder = "asc".equalsIgnoreCase(query.getSortOrder()) ? "asc" : "desc";
        List<AppraisalOpinion> rows = mapper.selectOpinionList(scope.admin(), scope.categoryIds(),
            scope.maxSecretLevel(), trimToNull(query.getArchiveCode()), trimToNull(query.getTitle()),
            opinionType, dateFrom, dateTo, sortBy, sortOrder, dataScope);
        if (rows == null || rows.isEmpty()) return Collections.emptyList();
        rows.forEach(row -> {
            row.setOpinionLabel(label(row.getOpinionType()));
            row.setRegisteredAtText(formatTime(row.getRegisteredAt()));
        });
        return rows;
    }

    /**
     * 登记一条到期鉴定意见。事务内重新核对档案状态、数据范围、到期日与期限三态；
     * 同一档案同一到期日只允许一条，并发冲突由唯一键兜底。
     */
    @DataScope(deptAlias = "a", deptField = "dept_id", permission = "archiveAppraisalRegister")
    @Transactional
    public AppraisalOpinion register(RegisterCommand command, long registrarId, String registrarName, Scope scope) {
        if (command == null) throw new ServiceException("请求不能为空");
        String dataScope = resolveDataScope(command, scope.admin());
        String opinionType = text(command.getOpinionType());
        if (!OPINION_TYPES.containsKey(opinionType)) throw new ServiceException("鉴定意见类别不正确");
        String basis = command.getBasis() == null ? "" : command.getBasis().trim();
        if (basis.isEmpty()) throw new ServiceException("鉴定依据不能为空");
        if (basis.length() > BASIS_MAX_LENGTH) {
            throw new ServiceException("鉴定依据最多 " + BASIS_MAX_LENGTH + " 字");
        }

        AppraisalDue archive = mapper.selectArchiveForAppraisal(command.getArchiveId(), dataScope);
        if (archive == null) throw new ServiceException("档案不存在或已删除");
        if (!ArchiveArchivingService.ARCHIVED.equals(archive.getArchiveStatus())) {
            throw new ServiceException("只有已归档档案可以登记到期鉴定意见");
        }
        if (!scope.available() || !scope.allows(archive.getCategoryId(), archive.getSecretLevel())) {
            throw new ServiceException("无权对该档案登记鉴定意见");
        }
        LocalDate dueDate = archive.getRetentionEndDate();
        if (dueDate == null) throw new ServiceException("该档案没有保管到期日，不能登记到期鉴定意见");
        if (dueDate.isAfter(businessDate())) throw new ServiceException("该档案尚未到期，不能登记到期鉴定意见");

        RetentionSpec retention = archiving.resolveRetention(archive.getRetentionCode(),
            archive.getRetentionName(), retentionDictionary());
        if (!retention.recognized()) throw new ServiceException("保管期限无法识别，不能登记到期鉴定意见");
        if (retention.permanent()) throw new ServiceException("永久保管档案不在到期鉴定范围");

        AppraisalOpinion opinion = new AppraisalOpinion();
        opinion.setArchiveId(archive.getArchiveId());
        opinion.setArchiveCode(text(archive.getArchiveCode()));
        opinion.setTitle(text(archive.getTitle()));
        opinion.setRetentionName(text(archive.getRetentionName()));
        opinion.setDueDate(dueDate);
        opinion.setOpinionType(opinionType);
        opinion.setOpinionLabel(label(opinionType));
        opinion.setBasis(basis);
        opinion.setRegistrarId(registrarId);
        opinion.setRegistrarName(text(registrarName));
        opinion.setRegisteredAt(LocalDateTime.now());
        opinion.setRegisteredAtText(formatTime(opinion.getRegisteredAt()));
        try {
            mapper.insertOpinion(opinion);
        } catch (DuplicateKeyException e) {
            throw new ServiceException("该档案本次到期已登记鉴定意见，请勿重复提交");
        }
        return opinion;
    }

    /**
     * 读取若依 @DataScope 切面写入的部门范围片段（params.dataScope）。
     * 管理员保持既有超管语义；普通身份必须看到切面处理后的结果：
     * 标记仍在或为空值说明切面未生效，直接拒绝；空串代表切面判定「全部数据权限」；
     * 非空串必须是 a.dept_id 片段，避免把其他来源的 SQL 拼进来。
     */
    private String resolveDataScope(BaseEntity entity, boolean admin) {
        if (admin) return "";
        Object value = entity.getParams().get(DATA_SCOPE_KEY);
        if (value == null) throw new ServiceException("数据范围无法确定，拒绝访问");
        String sql = value.toString();
        if (DATA_SCOPE_MARKER.equals(sql)) throw new ServiceException("数据范围无法确定，拒绝访问");
        if (sql.isEmpty()) return "";
        if (!sql.startsWith(" AND (") || !sql.contains("a.dept_id")) {
            throw new ServiceException("数据范围无法确定，拒绝访问");
        }
        return sql;
    }

    private String label(String opinionType) {
        return OPINION_TYPES.getOrDefault(text(opinionType), text(opinionType));
    }

    private static String formatTime(LocalDateTime time) {
        return time == null ? "" : time.format(TIME_FORMAT);
    }

    private String normalizeDate(String value) {
        String text = trimToNull(value);
        if (text == null) return null;
        try {
            return LocalDate.parse(text).toString();
        } catch (DateTimeParseException e) {
            throw new ServiceException("日期格式应为 yyyy-MM-dd");
        }
    }

    private static String text(Object value) {
        return value == null ? "" : value.toString().trim();
    }

    private static String trimToNull(String value) {
        if (value == null) return null;
        String text = value.trim();
        return text.isEmpty() ? null : text;
    }
}
