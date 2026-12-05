package com.ruoyi.system.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.system.domain.ArchiveDestroy;
import com.ruoyi.system.domain.ArchiveDestroyItem;
import com.ruoyi.system.domain.DestroyQuery;
import com.ruoyi.system.domain.RetentionExtend;
import com.ruoyi.system.mapper.ArchiveDestroyMapper;
import com.ruoyi.system.service.ArchiveDestroyService.Actor;
import com.ruoyi.system.service.ArchiveDestroyService.ApplyCommand;
import com.ruoyi.system.service.ArchiveDestroyService.ExtendCommand;
import com.ruoyi.system.service.ArchiveDestroyService.Scope;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * M11 销毁与延期单测：状态机、前置校验、执行前复核、延期回写与边界。
 * 不连库：Mapper 用内存实现，业务日期/期限字典/单号生成由子类覆写。
 */
class ArchiveDestroyServiceTest {

    private static final Map<String, String> DICT = Map.of(
        "PERMANENT", "永久", "Y30", "30年", "Y10", "10年");
    private static final LocalDate TODAY = LocalDate.of(2026, 12, 5);
    private static final Actor ACTOR = new Actor(103L, "archivist");
    private static final Scope SCOPE = new Scope("a.archive_status = 'ARCHIVED'");

    private static ArchiveDestroyService service(FakeMapper mapper, List<String> audits) {
        ArchiveArchivingService archiving = new ArchiveArchivingService(null, null, null, null, null);
        return new ArchiveDestroyService(mapper, archiving, null, null) {
            @Override
            protected LocalDate businessDate() {
                return TODAY;
            }

            @Override
            protected Map<String, String> retentionDictionary() {
                return DICT;
            }

            @Override
            protected String nextDestroyNo() {
                return "DS-20261205-0001";
            }

            @Override
            protected void audit(Long archiveId, String archiveCode, String event, Actor actor, String detail) {
                audits.add(event);
            }
        };
    }

    private static ArchiveDestroyItem fact(long id, String status, String code, String name, LocalDate due) {
        ArchiveDestroyItem item = new ArchiveDestroyItem();
        item.setArchiveId(id);
        item.setArchiveCode(code + id);
        item.setTitle("档案 " + id);
        item.setCategoryId(10L);
        item.setSecretLevel(0);
        item.setRetentionCode(code);
        item.setRetentionName(name);
        item.setRetentionEndDate(due);
        item.setArchiveDate(LocalDate.of(2016, 1, 1));
        item.setArchiveStatus(status);
        return item;
    }

    private static ApplyCommand apply(long... ids) {
        ApplyCommand command = new ApplyCommand();
        List<Long> list = new ArrayList<>();
        for (long id : ids) list.add(id);
        command.setArchiveIds(list);
        command.setReason("到期且经鉴定无继续保存价值");
        command.setBasis("GB/T 39784—2021 第9.3条");
        return command;
    }

    // ======================= 申请 =======================

    @Test
    @DisplayName("申请成功：单号/状态/明细快照与审计事件")
    void applyCreatesPendingOrder() {
        FakeMapper mapper = new FakeMapper();
        mapper.facts.put(1L, fact(1, "ARCHIVED", "Y10", "10年", LocalDate.of(2026, 11, 20)));
        mapper.opinions.put(1L, 55L);
        List<String> audits = new ArrayList<>();

        ArchiveDestroy destroy = service(mapper, audits).apply(apply(1L), ACTOR, SCOPE);

        assertEquals("DS-20261205-0001", destroy.getDestroyNo());
        assertEquals(ArchiveDestroy.PENDING, destroy.getStatus());
        assertEquals("待一级审批", destroy.getStatusLabel());
        assertEquals(1, destroy.getArchiveCount());
        assertEquals(ACTOR.id(), destroy.getApplicantId());
        assertEquals(1, destroy.getItems().size());
        assertEquals(55L, destroy.getItems().get(0).getOpinionId());
        assertEquals(List.of("DESTROY_APPLY"), audits);
        assertEquals(1, mapper.items.size());
    }

    @Test
    @DisplayName("申请前置：非归档、未到期、缺鉴定意见、未结单、未审延期与空选择都被拒绝")
    void applyValidatesFacts() {
        FakeMapper mapper = new FakeMapper();
        List<String> audits = new ArrayList<>();
        ArchiveDestroyService service = service(mapper, audits);

        mapper.facts.put(2L, fact(2, "SUBMITTED", "Y10", "10年", LocalDate.of(2026, 11, 20)));
        assertTrue(assertThrows(ServiceException.class, () -> service.apply(apply(2L), ACTOR, SCOPE))
            .getMessage().contains("非已归档"));

        mapper.facts.put(3L, fact(3, "ARCHIVED", "Y10", "10年", TODAY.plusDays(1)));
        assertTrue(assertThrows(ServiceException.class, () -> service.apply(apply(3L), ACTOR, SCOPE))
            .getMessage().contains("尚未到期"));

        mapper.facts.put(4L, fact(4, "ARCHIVED", "Y10", "10年", LocalDate.of(2026, 11, 20)));
        assertTrue(assertThrows(ServiceException.class, () -> service.apply(apply(4L), ACTOR, SCOPE))
            .getMessage().contains("建议申请销毁"));

        mapper.facts.put(5L, fact(5, "ARCHIVED", "Y10", "10年", LocalDate.of(2026, 11, 20)));
        mapper.opinions.put(5L, 56L);
        mapper.openDestroy = 9L;
        assertTrue(assertThrows(ServiceException.class, () -> service.apply(apply(5L), ACTOR, SCOPE))
            .getMessage().contains("未结的销毁单"));

        mapper.openDestroy = null;
        mapper.openExtend = 7L;
        assertTrue(assertThrows(ServiceException.class, () -> service.apply(apply(5L), ACTOR, SCOPE))
            .getMessage().contains("未审延期"));

        assertTrue(assertThrows(ServiceException.class, () -> service.apply(apply(), ACTOR, SCOPE))
            .getMessage().contains("请选择"));
        assertTrue(assertThrows(ServiceException.class, () -> service.apply(apply(1L, 1L, 1L), ACTOR, SCOPE))
            .getMessage().contains("不存在"));
    }

    // ======================= 审批状态机 =======================

    @Test
    @DisplayName("一级/二级审批推进状态，驳回与撤回终止单据")
    void approvalStateMachine() {
        FakeMapper mapper = new FakeMapper();
        List<String> audits = new ArrayList<>();
        ArchiveDestroyService service = service(mapper, audits);
        ArchiveDestroy destroy = mapper.seedOrder(ArchiveDestroy.PENDING, 1L);

        ArchiveDestroy first = service.approveFirst(destroy.getDestroyId(), "同意", ACTOR, SCOPE);
        assertEquals(ArchiveDestroy.APPROVING, first.getStatus());

        ArchiveDestroy second = service.approveSecond(destroy.getDestroyId(), "同意", ACTOR, SCOPE);
        assertEquals(ArchiveDestroy.APPROVED, second.getStatus());
        assertEquals(List.of("DESTROY_APPROVE_FIRST", "DESTROY_APPROVE_SECOND"), audits);

        // 已通过的单据不能再审批
        assertTrue(assertThrows(ServiceException.class,
            () -> service.approveFirst(destroy.getDestroyId(), "", ACTOR, SCOPE)).getMessage().contains("待一级审批"));

        ArchiveDestroy rejected = mapper.seedOrder(ArchiveDestroy.PENDING, 2L);
        ArchiveDestroy afterReject = service.reject(rejected.getDestroyId(), "依据不足", ACTOR, SCOPE);
        assertEquals(ArchiveDestroy.REJECTED, afterReject.getStatus());

        ArchiveDestroy withdrawn = mapper.seedOrder(ArchiveDestroy.APPROVING, 3L);
        ArchiveDestroy afterWithdraw = service.withdraw(withdrawn.getDestroyId(), "重复申请", ACTOR, SCOPE);
        assertEquals(ArchiveDestroy.WITHDRAWN, afterWithdraw.getStatus());
    }

    @Test
    @DisplayName("驳回必须有原因；并发下版本已变时给出刷新提示")
    void rejectRequiresReasonAndDetectsConflict() {
        FakeMapper mapper = new FakeMapper();
        ArchiveDestroyService service = service(mapper, new ArrayList<>());
        ArchiveDestroy destroy = mapper.seedOrder(ArchiveDestroy.PENDING, 1L);

        assertTrue(assertThrows(ServiceException.class,
            () -> service.reject(destroy.getDestroyId(), "  ", ACTOR, SCOPE)).getMessage().contains("驳回原因"));

        mapper.forceConflict = true;
        assertTrue(assertThrows(ServiceException.class,
            () -> service.approveFirst(destroy.getDestroyId(), "", ACTOR, SCOPE)).getMessage().contains("状态已变化"));
    }

    // ======================= 执行 =======================

    @Test
    @DisplayName("执行成功：复核通过后逐件逻辑销毁并标记明细")
    void executeMarksArchivesDestroyed() {
        FakeMapper mapper = new FakeMapper();
        List<String> audits = new ArrayList<>();
        ArchiveDestroyService service = service(mapper, audits);
        ArchiveDestroy destroy = mapper.seedOrder(ArchiveDestroy.APPROVED, 11L);

        ArchiveDestroy executed = service.execute(destroy.getDestroyId(), "", ACTOR, SCOPE);

        assertEquals(ArchiveDestroy.EXECUTED, executed.getStatus());
        assertEquals("archivist", executed.getExecutorName());
        assertTrue(executed.getReviewDetail().contains("复核通过"));
        assertTrue(executed.getExecuteScope().contains("目录保留"));
        assertEquals(List.of(11L), mapper.destroyed);
        assertEquals(ArchiveDestroyItem.EXECUTED, mapper.items.get(0).getItemResult());
        assertEquals(List.of("DESTROY_EXECUTE"), audits);
    }

    @Test
    @DisplayName("执行前复核不通过时整单拒绝，不执行任何档案")
    void executeRejectedWhenReviewFails() {
        FakeMapper mapper = new FakeMapper();
        ArchiveDestroyService service = service(mapper, new ArrayList<>());
        ArchiveDestroy destroy = mapper.seedOrder(ArchiveDestroy.APPROVED, 21L);

        // 档案已被别人归档变状态
        mapper.facts.get(21L).setArchiveStatus("SUBMITTED");
        ServiceException error = assertThrows(ServiceException.class,
            () -> service.execute(destroy.getDestroyId(), "", ACTOR, SCOPE));
        assertTrue(error.getMessage().contains("执行前复核未通过"));
        assertTrue(mapper.destroyed.isEmpty(), "复核失败不得执行任何档案");
        assertEquals(ArchiveDestroyItem.PENDING, mapper.items.get(0).getItemResult());

        // 存在未审延期同样拒绝
        mapper.facts.get(21L).setArchiveStatus("ARCHIVED");
        mapper.openExtend = 8L;
        assertTrue(assertThrows(ServiceException.class,
            () -> service.execute(destroy.getDestroyId(), "", ACTOR, SCOPE)).getMessage().contains("未审延期"));
    }

    @Test
    @DisplayName("只有审批通过的单据可以执行")
    void executeRequiresApproved() {
        FakeMapper mapper = new FakeMapper();
        ArchiveDestroyService service = service(mapper, new ArrayList<>());
        ArchiveDestroy destroy = mapper.seedOrder(ArchiveDestroy.APPROVING, 31L);
        assertTrue(assertThrows(ServiceException.class,
            () -> service.execute(destroy.getDestroyId(), "", ACTOR, SCOPE)).getMessage().contains("审批通过"));
    }

    // ======================= 延期 =======================

    @Test
    @DisplayName("延期申请：按年限顺延到期日，永久/未知/非归档/非法年限均拒绝")
    void applyExtendRules() {
        FakeMapper mapper = new FakeMapper();
        List<String> audits = new ArrayList<>();
        ArchiveDestroyService service = service(mapper, audits);
        mapper.facts.put(41L, fact(41, "ARCHIVED", "Y10", "10年", LocalDate.of(2026, 11, 20)));

        RetentionExtend extend = service.applyExtend(extend(41L, 5, "仍需长期利用"), ACTOR, SCOPE);
        assertEquals(LocalDate.of(2026, 11, 20), extend.getOriginalDueDate());
        assertEquals(LocalDate.of(2031, 11, 20), extend.getNewDueDate());
        assertEquals(RetentionExtend.PENDING, extend.getStatus());
        assertEquals("待审批", extend.getStatusLabel());
        assertEquals(List.of("EXTEND_APPLY"), audits);

        mapper.facts.put(42L, fact(42, "ARCHIVED", "PERMANENT", "永久", LocalDate.of(2026, 11, 20)));
        assertTrue(assertThrows(ServiceException.class,
            () -> service.applyExtend(extend(42L, 5, "理由"), ACTOR, SCOPE)).getMessage().contains("永久"));

        //永久档案通常没有到期日：提示应为「永久保管档案不需要延期」，而不是「没有保管到期日」
        mapper.facts.put(45L, fact(45, "ARCHIVED", "PERMANENT", "永久", null));
        String permanentMessage = assertThrows(ServiceException.class,
            () -> service.applyExtend(extend(45L, 5, "理由"), ACTOR, SCOPE)).getMessage();
        assertTrue(permanentMessage.contains("永久"), "应优先提示永久无需延期，实际：" + permanentMessage);

        mapper.facts.put(43L, fact(43, "ARCHIVED", "X99", "长期", LocalDate.of(2026, 11, 20)));
        assertTrue(assertThrows(ServiceException.class,
            () -> service.applyExtend(extend(43L, 5, "理由"), ACTOR, SCOPE)).getMessage().contains("无法识别"));

        mapper.facts.put(44L, fact(44, "SUBMITTED", "Y10", "10年", LocalDate.of(2026, 11, 20)));
        assertTrue(assertThrows(ServiceException.class,
            () -> service.applyExtend(extend(44L, 5, "理由"), ACTOR, SCOPE)).getMessage().contains("已归档"));

        assertTrue(assertThrows(ServiceException.class,
            () -> service.applyExtend(extend(41L, 2, "理由"), ACTOR, SCOPE)).getMessage().contains("年限"));

        mapper.openExtend = 66L;
        assertTrue(assertThrows(ServiceException.class,
            () -> service.applyExtend(extend(41L, 5, "理由"), ACTOR, SCOPE)).getMessage().contains("未审"));
    }

    @Test
    @DisplayName("延期批准回写档案到期日，驳回不改原值")
    void extendApproveWritesBackOnlyWhenApproved() {
        FakeMapper mapper = new FakeMapper();
        ArchiveDestroyService service = service(mapper, new ArrayList<>());
        mapper.facts.put(51L, fact(51, "ARCHIVED", "Y10", "10年", LocalDate.of(2026, 11, 20)));
        RetentionExtend extend = service.applyExtend(extend(51L, 3, "理由"), ACTOR, SCOPE);

        RetentionExtend approved = service.approveExtend(extend.getExtendId(), "同意", ACTOR, SCOPE);
        assertEquals(RetentionExtend.APPROVED, approved.getStatus());
        assertEquals(LocalDate.of(2029, 11, 20), mapper.dueDates.get(51L));

        RetentionExtend second = service.applyExtend(extend(51L, 3, "再延"), ACTOR, SCOPE);
        RetentionExtend rejected = service.rejectExtend(second.getExtendId(), "依据不足", ACTOR, SCOPE);
        assertEquals(RetentionExtend.REJECTED, rejected.getStatus());
        assertEquals(LocalDate.of(2029, 11, 20), mapper.dueDates.get(51L), "驳回不得改动到期日");
    }

    @Test
    @DisplayName("无数据范围时查询与申请一律拒绝，不进入 Mapper")
    void rejectsWhenScopeUnavailable() {
        FakeMapper mapper = new FakeMapper();
        ArchiveDestroyService service = service(mapper, new ArrayList<>());
        assertTrue(service.selectDestroyList(new DestroyQuery(), new Scope(" ")).isEmpty());
        assertTrue(service.extendCandidates(null, null, new Scope(null)).isEmpty());
        assertTrue(assertThrows(ServiceException.class,
            () -> service.apply(apply(1L), ACTOR, new Scope(""))).getMessage().contains("无权"));
        assertTrue(assertThrows(ServiceException.class,
            () -> service.destroyDetail(1L, new Scope(null))).getMessage().contains("数据范围"));
    }

    @Test
    @DisplayName("查询排序白名单与日期格式校验")
    void validatesQueryFilters() {
        FakeMapper mapper = new FakeMapper();
        ArchiveDestroyService service = service(mapper, new ArrayList<>());
        Scope scope = new Scope("1 = 1");

        DestroyQuery bad = new DestroyQuery();
        bad.setDateFrom("2026/12/01");
        assertTrue(assertThrows(ServiceException.class, () -> service.selectDestroyList(bad, scope))
            .getMessage().contains("yyyy-MM-dd"));

        DestroyQuery reversed = new DestroyQuery();
        reversed.setDateFrom("2026-12-05");
        reversed.setDateTo("2026-12-01");
        assertTrue(assertThrows(ServiceException.class, () -> service.selectDestroyList(reversed, scope))
            .getMessage().contains("范围"));

        DestroyQuery unknown = new DestroyQuery();
        unknown.setStatus("WHATEVER");
        assertTrue(assertThrows(ServiceException.class, () -> service.selectDestroyList(unknown, scope))
            .getMessage().contains("状态"));
    }

    private static ExtendCommand extend(long archiveId, int years, String reason) {
        ExtendCommand command = new ExtendCommand();
        command.setArchiveId(archiveId);
        command.setExtendYears(years);
        command.setReason(reason);
        return command;
    }

    // ======================= 内存 Mapper =======================

    private static class FakeMapper implements ArchiveDestroyMapper {
        final Map<Long, ArchiveDestroyItem> facts = new LinkedHashMap<>();
        final Map<Long, Long> opinions = new LinkedHashMap<>();
        final Map<Long, ArchiveDestroy> orders = new LinkedHashMap<>();
        final Map<Long, RetentionExtend> extends_ = new LinkedHashMap<>();
        final List<ArchiveDestroyItem> items = new ArrayList<>();
        final List<Long> destroyed = new ArrayList<>();
        final Map<Long, LocalDate> dueDates = new LinkedHashMap<>();
        Long openDestroy;
        Long openExtend;
        boolean forceConflict;
        private long nextId = 100L;

        ArchiveDestroy seedOrder(String status, long archiveId) {
            ArchiveDestroyItem fact = fact(archiveId, "ARCHIVED", "Y10", "10年", LocalDate.of(2026, 11, 20));
            facts.put(archiveId, fact);
            opinions.put(archiveId, 77L);
            ArchiveDestroy destroy = new ArchiveDestroy();
            destroy.setDestroyId(nextId++);
            destroy.setDestroyNo("DS-20261205-0999");
            destroy.setStatus(status);
            destroy.setArchiveCount(1);
            destroy.setApplicantId(ACTOR.id());
            destroy.setApplicantName(ACTOR.name());
            destroy.setApplyTime(LocalDateTime.of(2026, 12, 5, 9, 0));
            destroy.setVersion(1);
            orders.put(destroy.getDestroyId(), destroy);

            ArchiveDestroyItem item = new ArchiveDestroyItem();
            item.setItemId(nextId++);
            item.setDestroyId(destroy.getDestroyId());
            item.setArchiveId(archiveId);
            item.setArchiveCode(fact.getArchiveCode());
            item.setTitle(fact.getTitle());
            item.setItemResult(ArchiveDestroyItem.PENDING);
            items.add(item);
            return destroy;
        }

        @Override
        public List<ArchiveDestroy> selectDestroyList(String destroyNo, String status, String archiveCode,
                                                      String title, String dateFrom, String dateTo, String sortBy,
                                                      String sortOrder, String visibleScope) {
            return new ArrayList<>(orders.values());
        }

        @Override
        public ArchiveDestroy selectDestroyById(long destroyId) {
            return orders.get(destroyId);
        }

        @Override
        public List<ArchiveDestroyItem> selectDestroyItems(long destroyId) {
            List<ArchiveDestroyItem> rows = new ArrayList<>();
            for (ArchiveDestroyItem item : items) {
                if (item.getDestroyId() != null && item.getDestroyId() == destroyId) rows.add(item);
            }
            return rows;
        }

        @Override
        public int insertDestroy(ArchiveDestroy destroy) {
            destroy.setDestroyId(nextId++);
            destroy.setVersion(1);
            orders.put(destroy.getDestroyId(), destroy);
            return 1;
        }

        @Override
        public int insertDestroyItem(ArchiveDestroyItem item) {
            item.setItemId(nextId++);
            items.add(item);
            return 1;
        }

        @Override
        public int approveFirst(long destroyId, int version, long approverId, String approverName, String opinion) {
            return transit(destroyId, version, ArchiveDestroy.PENDING, ArchiveDestroy.APPROVING);
        }

        @Override
        public int approveSecond(long destroyId, int version, long approverId, String approverName, String opinion) {
            return transit(destroyId, version, ArchiveDestroy.APPROVING, ArchiveDestroy.APPROVED);
        }

        @Override
        public int reject(long destroyId, int version, String rejectReason) {
            ArchiveDestroy destroy = orders.get(destroyId);
            if (destroy == null || forceConflict) return 0;
            if (!destroy.pendingApproval()) return 0;
            destroy.setStatus(ArchiveDestroy.REJECTED);
            destroy.setRejectReason(rejectReason);
            destroy.setVersion(destroy.getVersion() + 1);
            return 1;
        }

        @Override
        public int withdraw(long destroyId, int version, String withdrawReason) {
            ArchiveDestroy destroy = orders.get(destroyId);
            if (destroy == null || !destroy.pendingApproval()) return 0;
            destroy.setStatus(ArchiveDestroy.WITHDRAWN);
            destroy.setWithdrawReason(withdrawReason);
            destroy.setVersion(destroy.getVersion() + 1);
            return 1;
        }

        @Override
        public int execute(long destroyId, int version, long executorId, String executorName,
                           String executeScope, String reviewDetail) {
            ArchiveDestroy destroy = orders.get(destroyId);
            if (destroy == null || forceConflict) return 0;
            if (!ArchiveDestroy.APPROVED.equals(destroy.getStatus())) return 0;
            destroy.setStatus(ArchiveDestroy.EXECUTED);
            destroy.setExecutorId(executorId);
            destroy.setExecutorName(executorName);
            destroy.setExecuteScope(executeScope);
            destroy.setReviewDetail(reviewDetail);
            destroy.setExecuteTime(LocalDateTime.of(2026, 12, 5, 10, 0));
            destroy.setVersion(destroy.getVersion() + 1);
            return 1;
        }

        private int transit(long destroyId, int version, String expected, String next) {
            ArchiveDestroy destroy = orders.get(destroyId);
            if (destroy == null || forceConflict) return 0;
            if (!expected.equals(destroy.getStatus())) return 0;
            destroy.setStatus(next);
            destroy.setVersion(destroy.getVersion() + 1);
            return 1;
        }

        @Override
        public int updateItemResult(long itemId, String itemResult, String skipReason) {
            for (ArchiveDestroyItem item : items) {
                if (item.getItemId() != null && item.getItemId() == itemId) {
                    item.setItemResult(itemResult);
                    item.setSkipReason(skipReason);
                    return 1;
                }
            }
            return 0;
        }

        @Override
        public ArchiveDestroyItem selectArchiveFact(long archiveId, String visibleScope) {
            return visibleScope == null || visibleScope.isBlank() ? null : facts.get(archiveId);
        }

        @Override
        public List<ArchiveDestroyItem> selectArchiveFacts(List<Long> archiveIds) {
            List<ArchiveDestroyItem> rows = new ArrayList<>();
            for (Long id : archiveIds) {
                ArchiveDestroyItem fact = facts.get(id);
                if (fact != null) rows.add(fact);
            }
            return rows;
        }

        @Override
        public List<ArchiveDestroyItem> selectDestroyCandidates(LocalDate today, String visibleScope,
                                                                String archiveCode, String title) {
            return new ArrayList<>(facts.values());
        }

        @Override
        public List<ArchiveDestroyItem> selectExtendCandidates(List<String> codes, String visibleScope,
                                                               String archiveCode, String title) {
            return new ArrayList<>(facts.values());
        }

        @Override
        public Long selectOpenDestroyOfArchive(long archiveId) {
            return openDestroy;
        }

        @Override
        public Long selectSuggestDestroyOpinion(long archiveId, LocalDate dueDate) {
            return opinions.get(archiveId);
        }

        @Override
        public int markArchiveDestroyed(long archiveId, String actor) {
            destroyed.add(archiveId);
            return 1;
        }

        @Override
        public List<RetentionExtend> selectExtendList(String extendStatus, String archiveCode, String title,
                                                      String dateFrom, String dateTo, String sortBy, String sortOrder,
                                                      String visibleScope) {
            return new ArrayList<>(extends_.values());
        }

        @Override
        public RetentionExtend selectExtendById(long extendId) {
            return extends_.get(extendId);
        }

        @Override
        public int insertExtend(RetentionExtend extend) {
            extend.setExtendId(nextId++);
            extend.setVersion(1);
            extends_.put(extend.getExtendId(), extend);
            return 1;
        }

        @Override
        public int approveExtend(long extendId, int version, long approverId, String approverName, String opinion) {
            RetentionExtend extend = extends_.get(extendId);
            if (extend == null || !extend.pending()) return 0;
            extend.setStatus(RetentionExtend.APPROVED);
            extend.setApproverName(approverName);
            extend.setVersion(extend.getVersion() + 1);
            return 1;
        }

        @Override
        public int rejectExtend(long extendId, int version, long approverId, String approverName, String opinion) {
            RetentionExtend extend = extends_.get(extendId);
            if (extend == null || !extend.pending()) return 0;
            extend.setStatus(RetentionExtend.REJECTED);
            extend.setVersion(extend.getVersion() + 1);
            return 1;
        }

        @Override
        public int withdrawExtend(long extendId, int version) {
            RetentionExtend extend = extends_.get(extendId);
            if (extend == null || !extend.pending()) return 0;
            extend.setStatus(RetentionExtend.WITHDRAWN);
            extend.setVersion(extend.getVersion() + 1);
            return 1;
        }

        @Override
        public Long selectOpenExtendOfArchive(long archiveId) {
            return openExtend;
        }

        @Override
        public int updateArchiveDueDate(long archiveId, LocalDate dueDate, String actor) {
            dueDates.put(archiveId, dueDate);
            return 1;
        }

        @Override
        public List<Map<String, Object>> selectDestroyStatistics(String visibleScope) {
            return new ArrayList<>();
        }
    }
}
