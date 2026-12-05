package com.ruoyi.system.service;

import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.system.domain.ArchiveDestroy;
import com.ruoyi.system.domain.ArchiveDestroyItem;
import com.ruoyi.system.domain.DestroyQuery;
import com.ruoyi.system.domain.RetentionExtend;
import com.ruoyi.system.mapper.ArchiveDestroyMapper;
import com.ruoyi.system.service.ArchiveArchivingService.RetentionSpec;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * M11 期限延期与销毁处理。
 *
 * 口径（GB/T 39784—2021 第 9.1—9.3 条）：
 * 1. 到期只进入待鉴定清单并由人工登记意见，任何到期都不会自动触发销毁；
 * 2. 销毁必须基于「建议申请销毁」的鉴定意见发起，经两级审批后才可执行；
 * 3. 执行前逐件复核，复核不通过整单拒绝；
 * 4. 执行只做逻辑销毁（archive_status='DESTROYED'）并保留目录，不物理清除附件与副本，
 *    页面与审计统一表述为「销毁登记/模拟执行」；
 * 5. 延期批准后才回写到期日，驳回不改原值。
 *
 * 岗位边界：权限矩阵把「鉴定审批、销毁审批及受控执行」全部归档案管理员，
 * 具体动作由 Shiro 权限点控制，服务端只校验状态机、数据范围与事实，不再硬编码岗位键。
 */
@Service
public class ArchiveDestroyService {
    public static final int MAX_BATCH = 200;
    public static final int MAX_REASON = 500;
    public static final int MAX_OPINION = 500;
    public static final int MAX_SCOPE = 500;
    public static final int MAX_REVIEW = 1000;
    /** 允许的延期年限；与保管期限字典的常见档位一致。 */
    public static final List<Integer> EXTEND_YEARS = Collections.unmodifiableList(List.of(1, 3, 5, 10, 30));

    private static final DateTimeFormatter TIME_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final DateTimeFormatter NO_DATE = DateTimeFormatter.ofPattern("yyyyMMdd");
    private static final Map<String, String> DESTROY_STATUS;
    private static final Map<String, String> EXTEND_STATUS;

    static {
        Map<String, String> d = new LinkedHashMap<>();
        d.put(ArchiveDestroy.PENDING, "待一级审批");
        d.put(ArchiveDestroy.APPROVING, "待二级审批");
        d.put(ArchiveDestroy.APPROVED, "审批通过待执行");
        d.put(ArchiveDestroy.REJECTED, "已驳回");
        d.put(ArchiveDestroy.WITHDRAWN, "已撤回");
        d.put(ArchiveDestroy.EXECUTED, "已执行");
        DESTROY_STATUS = Collections.unmodifiableMap(d);

        Map<String, String> e = new LinkedHashMap<>();
        e.put(RetentionExtend.PENDING, "待审批");
        e.put(RetentionExtend.APPROVED, "已批准");
        e.put(RetentionExtend.REJECTED, "已驳回");
        e.put(RetentionExtend.WITHDRAWN, "已撤回");
        EXTEND_STATUS = Collections.unmodifiableMap(e);
    }

    private final ArchiveDestroyMapper mapper;
    private final ArchiveArchivingService archiving;
    private final ArchiveAppraisalService appraisal;
    private final JdbcTemplate jdbc;

    public ArchiveDestroyService(ArchiveDestroyMapper mapper, ArchiveArchivingService archiving,
                                 ArchiveAppraisalService appraisal, JdbcTemplate jdbc) {
        this.mapper = mapper;
        this.archiving = archiving;
        this.appraisal = appraisal;
        this.jdbc = jdbc;
    }

    /**
     * 访问范围。visibleScope 由 M13 统一权限生成，用于限定可操作的档案；
     * 为空表示范围不可确定，一律拒绝。
     */
    public record Scope(String visibleScope) {
        public boolean available() {
            return visibleScope != null && !visibleScope.isBlank();
        }
    }

    /** 执行人身份。 */
    public record Actor(long id, String name) { }

    /** 申请销毁命令。 */
    public static class ApplyCommand {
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

    /** 申请延期命令。 */
    public static class ExtendCommand {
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

    public Map<String, String> destroyStatuses() {
        return DESTROY_STATUS;
    }

    public Map<String, String> extendStatuses() {
        return EXTEND_STATUS;
    }

    public List<Integer> extendYears() {
        return EXTEND_YEARS;
    }

    /** 服务端业务日期，单测可覆写。 */
    protected LocalDate businessDate() {
        return LocalDate.now();
    }

    /** 期限字典读取口，单测可覆写，避免连库。 */
    protected Map<String, String> retentionDictionary() {
        return archiving.retentionDict();
    }

    // ======================= 查询 =======================

    public List<ArchiveDestroy> selectDestroyList(DestroyQuery query, Scope scope) {
        if (!scope.available()) return Collections.emptyList();
        String status = trimToNull(query.getStatus());
        if (status != null && !DESTROY_STATUS.containsKey(status)) throw new ServiceException("销毁单状态不正确");
        String dateFrom = normalizeDate(query.getDateFrom());
        String dateTo = normalizeDate(query.getDateTo());
        if (dateFrom != null && dateTo != null && dateFrom.compareTo(dateTo) > 0) {
            throw new ServiceException("申请日期起止范围不正确");
        }
        String sortBy = switch (text(query.getSortBy())) {
            case "destroyNo" -> "destroyNo";
            case "archiveCount" -> "archiveCount";
            case "status" -> "status";
            default -> "applyTime";
        };
        String sortOrder = "asc".equalsIgnoreCase(query.getSortOrder()) ? "asc" : "desc";
        List<ArchiveDestroy> rows = mapper.selectDestroyList(trimToNull(query.getDestroyNo()), status,
            trimToNull(query.getArchiveCode()), trimToNull(query.getTitle()), dateFrom, dateTo,
            sortBy, sortOrder, scope.visibleScope());
        if (rows == null || rows.isEmpty()) return Collections.emptyList();
        rows.forEach(this::decorate);
        return rows;
    }

    public ArchiveDestroy destroyDetail(long destroyId, Scope scope) {
        ArchiveDestroy destroy = requireDestroy(destroyId, scope);
        destroy.setItems(mapper.selectDestroyItems(destroyId));
        return destroy;
    }

    public List<RetentionExtend> selectExtendList(DestroyQuery query, Scope scope) {
        if (!scope.available()) return Collections.emptyList();
        String status = trimToNull(query.getExtendStatus());
        if (status != null && !EXTEND_STATUS.containsKey(status)) throw new ServiceException("延期申请状态不正确");
        String dateFrom = normalizeDate(query.getDateFrom());
        String dateTo = normalizeDate(query.getDateTo());
        if (dateFrom != null && dateTo != null && dateFrom.compareTo(dateTo) > 0) {
            throw new ServiceException("申请日期起止范围不正确");
        }
        String sortBy = switch (text(query.getSortBy())) {
            case "archiveCode" -> "archiveCode";
            case "newDueDate" -> "newDueDate";
            default -> "applyTime";
        };
        String sortOrder = "asc".equalsIgnoreCase(query.getSortOrder()) ? "asc" : "desc";
        List<RetentionExtend> rows = mapper.selectExtendList(status, trimToNull(query.getArchiveCode()),
            trimToNull(query.getTitle()), dateFrom, dateTo, sortBy, sortOrder, scope.visibleScope());
        if (rows == null || rows.isEmpty()) return Collections.emptyList();
        rows.forEach(this::decorate);
        return rows;
    }

    /** 可申请销毁的档案（已到期且已登记「建议申请销毁」意见，且无未结单据）。 */
    public List<ArchiveDestroyItem> destroyCandidates(String archiveCode, String title, Scope scope) {
        if (!scope.available()) return Collections.emptyList();
        List<ArchiveDestroyItem> rows = mapper.selectDestroyCandidates(businessDate(), scope.visibleScope(),
            trimToNull(archiveCode), trimToNull(title));
        return rows == null ? Collections.emptyList() : rows;
    }

    /** 可申请延期的档案（有限且可识别期限、已归档、无未结单据）。 */
    public List<ArchiveDestroyItem> extendCandidates(String archiveCode, String title, Scope scope) {
        if (!scope.available()) return Collections.emptyList();
        List<String> codes = appraisal.fixedRetentionCodes();
        if (codes == null || codes.isEmpty()) return Collections.emptyList();
        List<ArchiveDestroyItem> rows = mapper.selectExtendCandidates(codes, scope.visibleScope(),
            trimToNull(archiveCode), trimToNull(title));
        return rows == null ? Collections.emptyList() : rows;
    }

    public List<Map<String, Object>> statistics(Scope scope) {        if (!scope.available()) return Collections.emptyList();
        List<Map<String, Object>> rows = mapper.selectDestroyStatistics(scope.visibleScope());
        if (rows == null) return Collections.emptyList();
        List<Map<String, Object>> result = new ArrayList<>(rows.size());
        for (Map<String, Object> row : rows) {
            String status = text(row.get("status"));
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("status", status);
            item.put("label", DESTROY_STATUS.getOrDefault(status, status));
            item.put("count", row.get("cnt"));
            result.add(item);
        }
        return result;
    }

    // ======================= 销毁申请 =======================

    /**
     * 发起销毁申请。事务内逐件复核档案事实、数据范围、到期、鉴定意见与未结单据；
     * 任一件不通过则整单不成立（不写半张单）。
     */
    @Transactional
    public ArchiveDestroy apply(ApplyCommand command, Actor actor, Scope scope) {
        if (command == null || !scope.available()) throw new ServiceException("无权发起销毁申请");
        List<Long> archiveIds = normalizeIds(command.getArchiveIds());
        String reason = requireText(command.getReason(), MAX_REASON, "销毁原因不能为空");
        String basis = optionalText(command.getBasis(), MAX_REASON, "销毁依据最多 " + MAX_REASON + " 字");

        LocalDate today = businessDate();
        List<ArchiveDestroyItem> items = new ArrayList<>(archiveIds.size());
        for (Long archiveId : archiveIds) {
            ArchiveDestroyItem fact = mapper.selectArchiveFact(archiveId, scope.visibleScope());
            if (fact == null) throw new ServiceException("档案 " + archiveId + " 不存在或无权操作");
            if (!ArchiveArchivingService.ARCHIVED.equals(fact.getArchiveStatus())) {
                throw new ServiceException("档号 " + fact.getArchiveCode() + " 非已归档状态，不能申请销毁");
            }
            if (fact.getRetentionEndDate() == null) {
                throw new ServiceException("档号 " + fact.getArchiveCode() + " 没有保管到期日，不能申请销毁");
            }
            if (fact.getRetentionEndDate().isAfter(today)) {
                throw new ServiceException("档号 " + fact.getArchiveCode() + " 尚未到期，不能申请销毁");
            }
            Long opinionId = mapper.selectSuggestDestroyOpinion(archiveId, fact.getRetentionEndDate());
            if (opinionId == null) {
                throw new ServiceException("档号 " + fact.getArchiveCode()
                    + " 缺少「建议申请销毁」的鉴定意见，请先在鉴定页登记意见");
            }
            if (mapper.selectOpenDestroyOfArchive(archiveId) != null) {
                throw new ServiceException("档号 " + fact.getArchiveCode() + " 已在未结的销毁单中");
            }
            if (mapper.selectOpenExtendOfArchive(archiveId) != null) {
                throw new ServiceException("档号 " + fact.getArchiveCode() + " 存在未审延期申请，请先处理");
            }
            fact.setOpinionId(opinionId);
            fact.setItemResult(ArchiveDestroyItem.PENDING);
            fact.setSkipReason("");
            items.add(fact);
        }

        ArchiveDestroy destroy = new ArchiveDestroy();
        destroy.setDestroyNo(nextDestroyNo());
        destroy.setReason(reason);
        destroy.setBasis(basis);
        destroy.setArchiveCount(items.size());
        destroy.setStatus(ArchiveDestroy.PENDING);
        destroy.setApplicantId(actor.id());
        destroy.setApplicantName(actor.name());
        destroy.setApplyTime(LocalDateTime.now());
        destroy.setDeptId(0L);
        try {
            mapper.insertDestroy(destroy);
        } catch (DuplicateKeyException e) {
            //单号并发冲突时重取一次
            destroy.setDestroyNo(nextDestroyNo());
            mapper.insertDestroy(destroy);
        }
        for (ArchiveDestroyItem item : items) {
            item.setDestroyId(destroy.getDestroyId());
            mapper.insertDestroyItem(item);
        }
        audit(null, "", "DESTROY_APPLY", actor, "销毁单 " + destroy.getDestroyNo()
            + "，档案 " + items.size() + " 件，原因：" + reason);
        destroy.setItems(items);
        decorate(destroy);
        return destroy;
    }

    /** 一级审批：待一级审批 → 待二级审批。 */
    @Transactional
    public ArchiveDestroy approveFirst(long destroyId, String opinion, Actor actor, Scope scope) {
        ArchiveDestroy destroy = requireDestroy(destroyId, scope);
        requireStatus(destroy, ArchiveDestroy.PENDING, "只有待一级审批的销毁单可以审批");
        int affected = mapper.approveFirst(destroyId, destroy.getVersion(), actor.id(), actor.name(),
            optionalText(opinion, MAX_OPINION, "审批意见最多 " + MAX_OPINION + " 字"));
        requireAffected(affected);
        audit(null, "", "DESTROY_APPROVE_FIRST", actor, "销毁单 " + destroy.getDestroyNo() + " 一级审批通过");
        return reload(destroyId, scope);
    }

    /** 二级审批：待二级审批 → 审批通过待执行。 */
    @Transactional
    public ArchiveDestroy approveSecond(long destroyId, String opinion, Actor actor, Scope scope) {
        ArchiveDestroy destroy = requireDestroy(destroyId, scope);
        requireStatus(destroy, ArchiveDestroy.APPROVING, "只有待二级审批的销毁单可以审批");
        int affected = mapper.approveSecond(destroyId, destroy.getVersion(), actor.id(), actor.name(),
            optionalText(opinion, MAX_OPINION, "审批意见最多 " + MAX_OPINION + " 字"));
        requireAffected(affected);
        audit(null, "", "DESTROY_APPROVE_SECOND", actor, "销毁单 " + destroy.getDestroyNo() + " 二级审批通过");
        return reload(destroyId, scope);
    }

    /** 驳回：任一级审批驳回，单据终止。 */
    @Transactional
    public ArchiveDestroy reject(long destroyId, String reason, Actor actor, Scope scope) {
        ArchiveDestroy destroy = requireDestroy(destroyId, scope);
        if (!destroy.pendingApproval()) throw new ServiceException("只有审批中的销毁单可以驳回");
        String text = requireText(reason, MAX_REASON, "驳回原因不能为空");
        int affected = mapper.reject(destroyId, destroy.getVersion(), text);
        requireAffected(affected);
        audit(null, "", "DESTROY_REJECT", actor, "销毁单 " + destroy.getDestroyNo() + " 驳回：" + text);
        return reload(destroyId, scope);
    }

    /** 撤回：申请人（或具备撤销权限者）在审批完成前撤回。 */
    @Transactional
    public ArchiveDestroy withdraw(long destroyId, String reason, Actor actor, Scope scope) {
        ArchiveDestroy destroy = requireDestroy(destroyId, scope);
        if (!destroy.pendingApproval()) throw new ServiceException("只有审批中的销毁单可以撤回");
        String text = optionalText(reason, MAX_REASON, "撤回原因最多 " + MAX_REASON + " 字");
        int affected = mapper.withdraw(destroyId, destroy.getVersion(), text);
        requireAffected(affected);
        audit(null, "", "DESTROY_WITHDRAW", actor, "销毁单 " + destroy.getDestroyNo() + " 撤回：" + text);
        return reload(destroyId, scope);
    }

    /**
     * 执行销毁（逻辑销毁/模拟执行）。
     * 事务内逐件复核：仍存在、仍为已归档、到期日未变、无未审延期；
     * 任一不通过整单拒绝并回滚，不执行部分档案。
     */
    @Transactional
    public ArchiveDestroy execute(long destroyId, String scopeNote, Actor actor, Scope scope) {
        ArchiveDestroy destroy = requireDestroy(destroyId, scope);
        requireStatus(destroy, ArchiveDestroy.APPROVED, "只有审批通过待执行的销毁单可以执行");
        List<ArchiveDestroyItem> items = mapper.selectDestroyItems(destroyId);
        if (items.isEmpty()) throw new ServiceException("销毁单没有明细，无法执行");

        LocalDate today = businessDate();
        List<ArchiveDestroyItem> facts = mapper.selectArchiveFacts(
            items.stream().map(ArchiveDestroyItem::getArchiveId).toList());
        Map<Long, ArchiveDestroyItem> factMap = new LinkedHashMap<>();
        if (facts != null) for (ArchiveDestroyItem f : facts) factMap.put(f.getArchiveId(), f);

        List<String> failures = new ArrayList<>();
        for (ArchiveDestroyItem item : items) {
            ArchiveDestroyItem fact = factMap.get(item.getArchiveId());
            if (fact == null) {
                failures.add(item.getArchiveCode() + "：档案不存在");
                continue;
            }
            if (!ArchiveArchivingService.ARCHIVED.equals(fact.getArchiveStatus())) {
                failures.add(item.getArchiveCode() + "：当前状态 " + fact.getArchiveStatus() + "，非已归档");
                continue;
            }
            if (fact.getRetentionEndDate() == null || fact.getRetentionEndDate().isAfter(today)) {
                failures.add(item.getArchiveCode() + "：保管期限已顺延或未到期");
                continue;
            }
            if (mapper.selectOpenExtendOfArchive(item.getArchiveId()) != null) {
                failures.add(item.getArchiveCode() + "：存在未审延期申请");
            }
        }
        if (!failures.isEmpty()) {
            throw new ServiceException("执行前复核未通过，未执行任何档案：" + String.join("；", failures));
        }

        int executed = 0;
        for (ArchiveDestroyItem item : items) {
            int marked = mapper.markArchiveDestroyed(item.getArchiveId(), actor.name());
            if (marked == 0) {
                throw new ServiceException("档号 " + item.getArchiveCode() + " 状态已变化，本次执行已回滚");
            }
            mapper.updateItemResult(item.getItemId(), ArchiveDestroyItem.EXECUTED, "");
            executed++;
        }
        String review = "复核通过：" + executed + " 件均为已归档、已到期且无未审延期";
        String scopeText = optionalText(scopeNote, MAX_SCOPE,
            "处置范围说明最多 " + MAX_SCOPE + " 字");
        if (scopeText.isEmpty()) {
            scopeText = "目录保留；附件、历史版本与备份副本不做物理清除，派生数据（检索索引/识别结果）按联动契约处理";
        }
        int affected = mapper.execute(destroyId, destroy.getVersion(), actor.id(), actor.name(), scopeText, review);
        requireAffected(affected);
        audit(null, "", "DESTROY_EXECUTE", actor, "销毁单 " + destroy.getDestroyNo()
            + " 执行，档案 " + executed + " 件；范围：" + scopeText);
        destroy.setReviewDetail(review);
        return reload(destroyId, scope);
    }

    // ======================= 延期 =======================

    /** 发起延期申请：只接受有限且可识别的已归档档案。 */
    @Transactional
    public RetentionExtend applyExtend(ExtendCommand command, Actor actor, Scope scope) {
        if (command == null || !scope.available()) throw new ServiceException("无权发起延期申请");
        if (!EXTEND_YEARS.contains(command.getExtendYears())) {
            throw new ServiceException("延期年限只能取 " + EXTEND_YEARS);
        }
        String reason = requireText(command.getReason(), MAX_REASON, "延期理由不能为空");
        ArchiveDestroyItem fact = mapper.selectArchiveFact(command.getArchiveId(), scope.visibleScope());
        if (fact == null) throw new ServiceException("档案不存在或无权操作");
        if (!ArchiveArchivingService.ARCHIVED.equals(fact.getArchiveStatus())) {
            throw new ServiceException("只有已归档档案可以申请延期");
        }
        //先判永久：永久档案没有到期日，直接给出「无需延期」比「没有到期日」更准确
        RetentionSpec spec = archiving.resolveRetention(fact.getRetentionCode(), fact.getRetentionName(),
            retentionDictionary());
        if (spec.recognized() && spec.permanent()) {
            throw new ServiceException("永久保管档案不需要延期");
        }
        LocalDate due = fact.getRetentionEndDate();
        if (due == null) throw new ServiceException("该档案没有保管到期日，不能申请延期");
        if (!spec.recognized()) throw new ServiceException("保管期限无法识别，不能申请延期");
        if (mapper.selectOpenExtendOfArchive(command.getArchiveId()) != null) {
            throw new ServiceException("该档案已有未审的延期申请");
        }
        if (mapper.selectOpenDestroyOfArchive(command.getArchiveId()) != null) {
            throw new ServiceException("该档案已在未结的销毁单中，不能申请延期");
        }

        RetentionExtend extend = new RetentionExtend();
        extend.setArchiveId(fact.getArchiveId());
        extend.setArchiveCode(text(fact.getArchiveCode()));
        extend.setTitle(text(fact.getTitle()));
        extend.setOriginalDueDate(due);
        extend.setNewDueDate(due.plusYears(command.getExtendYears()));
        extend.setExtendYears(command.getExtendYears());
        extend.setReason(reason);
        extend.setStatus(RetentionExtend.PENDING);
        extend.setApplicantId(actor.id());
        extend.setApplicantName(actor.name());
        extend.setApplyTime(LocalDateTime.now());
        extend.setDeptId(0L);
        mapper.insertExtend(extend);
        audit(fact.getArchiveId(), fact.getArchiveCode(), "EXTEND_APPLY", actor,
            "延期申请 " + extend.getNewDueDate() + "（原 " + due + "，" + command.getExtendYears()
                + " 年）：" + reason);
        decorate(extend);
        return extend;
    }

    /** 批准延期：状态置为已批准并回写档案到期日。 */
    @Transactional
    public RetentionExtend approveExtend(long extendId, String opinion, Actor actor, Scope scope) {
        RetentionExtend extend = requireExtend(extendId, scope);
        if (!extend.pending()) throw new ServiceException("只有待审批的延期申请可以批准");
        int affected = mapper.approveExtend(extendId, extend.getVersion(), actor.id(), actor.name(),
            optionalText(opinion, MAX_OPINION, "审批意见最多 " + MAX_OPINION + " 字"));
        requireAffected(affected);
        int updated = mapper.updateArchiveDueDate(extend.getArchiveId(), extend.getNewDueDate(), actor.name());
        if (updated == 0) throw new ServiceException("档案状态已变化，延期未生效");
        audit(extend.getArchiveId(), extend.getArchiveCode(), "EXTEND_APPROVE", actor,
            "延期批准，到期日 " + extend.getOriginalDueDate() + " → " + extend.getNewDueDate());
        RetentionExtend latest = mapper.selectExtendById(extendId);
        decorate(latest);
        return latest;
    }

    /** 驳回延期：不改档案到期日。 */
    @Transactional
    public RetentionExtend rejectExtend(long extendId, String opinion, Actor actor, Scope scope) {
        RetentionExtend extend = requireExtend(extendId, scope);
        if (!extend.pending()) throw new ServiceException("只有待审批的延期申请可以驳回");
        int affected = mapper.rejectExtend(extendId, extend.getVersion(), actor.id(), actor.name(),
            optionalText(opinion, MAX_OPINION, "审批意见最多 " + MAX_OPINION + " 字"));
        requireAffected(affected);
        audit(extend.getArchiveId(), extend.getArchiveCode(), "EXTEND_REJECT", actor,
            "延期驳回，到期日保持 " + extend.getOriginalDueDate());
        RetentionExtend latest = mapper.selectExtendById(extendId);
        decorate(latest);
        return latest;
    }

    /** 撤回延期申请。 */
    @Transactional
    public RetentionExtend withdrawExtend(long extendId, Actor actor, Scope scope) {
        RetentionExtend extend = requireExtend(extendId, scope);
        if (!extend.pending()) throw new ServiceException("只有待审批的延期申请可以撤回");
        int affected = mapper.withdrawExtend(extendId, extend.getVersion());
        requireAffected(affected);
        audit(extend.getArchiveId(), extend.getArchiveCode(), "EXTEND_WITHDRAW", actor, "延期申请撤回");
        RetentionExtend latest = mapper.selectExtendById(extendId);
        decorate(latest);
        return latest;
    }

    // ======================= 内部工具 =======================

    private ArchiveDestroy requireDestroy(long destroyId, Scope scope) {
        if (!scope.available()) throw new ServiceException("数据范围无法确定，拒绝访问");
        ArchiveDestroy destroy = mapper.selectDestroyById(destroyId);
        if (destroy == null) throw new ServiceException("销毁单不存在");
        //数据范围：任一条明细档案可见即视为可操作，范围由 M13 统一权限生成
        List<ArchiveDestroyItem> items = mapper.selectDestroyItems(destroyId);
        if (items.isEmpty()) throw new ServiceException("销毁单没有明细");
        boolean visible = false;
        for (ArchiveDestroyItem item : items) {
            if (mapper.selectArchiveFact(item.getArchiveId(), scope.visibleScope()) != null) {
                visible = true;
                break;
            }
        }
        if (!visible) throw new ServiceException("无权访问该销毁单");
        return destroy;
    }

    private RetentionExtend requireExtend(long extendId, Scope scope) {
        if (!scope.available()) throw new ServiceException("数据范围无法确定，拒绝访问");
        RetentionExtend extend = mapper.selectExtendById(extendId);
        if (extend == null) throw new ServiceException("延期申请不存在");
        if (mapper.selectArchiveFact(extend.getArchiveId(), scope.visibleScope()) == null) {
            throw new ServiceException("无权访问该延期申请");
        }
        return extend;
    }

    private void requireStatus(ArchiveDestroy destroy, String expected, String message) {
        if (!expected.equals(destroy.getStatus())) throw new ServiceException(message);
    }

    private static void requireAffected(int affected) {
        if (affected == 0) throw new ServiceException("单据状态已变化，请刷新后重试");
    }

    private ArchiveDestroy reload(long destroyId, Scope scope) {
        ArchiveDestroy destroy = requireDestroy(destroyId, scope);
        destroy.setItems(mapper.selectDestroyItems(destroyId));
        decorate(destroy);
        return destroy;
    }

    private void decorate(ArchiveDestroy destroy) {
        destroy.setStatusLabel(DESTROY_STATUS.getOrDefault(text(destroy.getStatus()), text(destroy.getStatus())));
        destroy.setApplyTimeText(formatTime(destroy.getApplyTime()));
        destroy.setFirstApproveTimeText(formatTime(destroy.getFirstApproveTime()));
        destroy.setSecondApproveTimeText(formatTime(destroy.getSecondApproveTime()));
        destroy.setExecuteTimeText(formatTime(destroy.getExecuteTime()));
    }

    private void decorate(RetentionExtend extend) {
        extend.setStatusLabel(EXTEND_STATUS.getOrDefault(text(extend.getStatus()), text(extend.getStatus())));
        extend.setApplyTimeText(formatTime(extend.getApplyTime()));
        extend.setApproveTimeText(formatTime(extend.getApproveTime()));
    }

    private List<Long> normalizeIds(List<Long> ids) {
        if (ids == null || ids.isEmpty()) throw new ServiceException("请选择要销毁的档案");
        Set<Long> unique = new LinkedHashSet<>();
        for (Long id : ids) {
            if (id == null || id <= 0) throw new ServiceException("档案标识不合法");
            unique.add(id);
        }
        if (unique.size() > MAX_BATCH) throw new ServiceException("单张销毁单最多 " + MAX_BATCH + " 件档案");
        return new ArrayList<>(unique);
    }

    /** 销毁单号：DS-yyyyMMdd-序号。protected 仅为单测覆写。 */
    protected String nextDestroyNo() {
        String prefix = "DS-" + businessDate().format(NO_DATE) + "-";
        Integer max = jdbc.queryForObject(
            "select coalesce(max(cast(substr(destroy_no,? ) as unsigned)),0) from arc_destroy where destroy_no like ?",
            Integer.class, prefix.length() + 1, prefix + "%");
        int next = (max == null ? 0 : max) + 1;
        return prefix + String.format("%04d", next);
    }

    /** 写业务审计事件。protected 仅为单测覆写，业务代码不要覆盖。 */
    protected void audit(Long archiveId, String archiveCode, String event, Actor actor, String detail) {
        jdbc.update("insert into arc_audit_event(archive_id,archive_code,event_type,actor_id,actor_name,detail) "
                + "values(?,?,?,?,?,?)",
            archiveId, emptyToNull(archiveCode), event, actor.id(), actor.name(),
            detail.length() > 500 ? detail.substring(0, 497) + "..." : detail);
    }

    private static String formatTime(LocalDateTime time) {
        return time == null ? "" : time.format(TIME_FORMAT);
    }

    private static String normalizeDate(String value) {
        String text = trimToNull(value);
        if (text == null) return null;
        try {
            return LocalDate.parse(text).toString();
        } catch (RuntimeException e) {
            throw new ServiceException("日期格式应为 yyyy-MM-dd");
        }
    }

    private static String requireText(String value, int max, String message) {
        String text = value == null ? "" : value.trim();
        if (text.isEmpty()) throw new ServiceException(message);
        if (text.length() > max) throw new ServiceException(message);
        return text;
    }

    private static String optionalText(String value, int max, String message) {
        String text = value == null ? "" : value.trim();
        if (text.length() > max) throw new ServiceException(message);
        return text;
    }

    private static String text(Object value) {
        return value == null ? "" : value.toString().trim();
    }

    private static String trimToNull(String value) {
        if (value == null) return null;
        String text = value.trim();
        return text.isEmpty() ? null : text;
    }

    private static String emptyToNull(String value) {
        return value == null || value.isEmpty() ? null : value;
    }
}
