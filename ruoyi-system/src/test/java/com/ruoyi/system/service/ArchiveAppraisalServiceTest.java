package com.ruoyi.system.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.system.domain.AppraisalDue;
import com.ruoyi.system.domain.AppraisalOpinion;
import com.ruoyi.system.domain.AppraisalQuery;
import com.ruoyi.system.mapper.ArchiveAppraisalMapper;
import com.ruoyi.system.service.ArchiveAppraisalService.RegisterCommand;
import com.ruoyi.system.service.ArchiveAppraisalService.Scope;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DuplicateKeyException;

/**
 * M11 到期鉴定单测：期限口径复用、范围过滤、登记前置校验与重复登记拦截。
 * 不连库：Mapper 用内存实现，字典与业务日期由子类覆写。
 */
class ArchiveAppraisalServiceTest {

    private static final Map<String, String> SETUP_DICT = Map.of(
        "PERMANENT", "永久", "Y30", "30年", "Y20", "20年", "Y10", "10年", "Y5", "5年");

    private static final LocalDate TODAY = LocalDate.of(2026, 11, 29);

    private static ArchiveAppraisalService service(FakeMapper mapper, Map<String, String> dict) {
        ArchiveArchivingService archiving = new ArchiveArchivingService(null, null, null, null, null);
        return new ArchiveAppraisalService(mapper, archiving) {
            @Override
            protected LocalDate businessDate() {
                return TODAY;
            }

            @Override
            protected Map<String, String> retentionDictionary() {
                return dict;
            }
        };
    }

    private static AppraisalDue archived(long id, String code, String name, LocalDate due) {
        AppraisalDue row = new AppraisalDue();
        row.setArchiveId(id);
        row.setArchiveCode("QRS-2025-WS-" + id);
        row.setTitle("到期档案 " + id);
        row.setCategoryId(10L);
        row.setSecretLevel(0);
        row.setArchiveStatus("ARCHIVED");
        row.setRetentionCode(code);
        row.setRetentionName(name);
        row.setRetentionEndDate(due);
        return row;
    }

    @Test
    @DisplayName("期限口径复用 M10：只保留有限且可识别编码，排除永久与未知")
    void keepsOnlyFixedRecognizedCodes() {
        FakeMapper mapper = new FakeMapper();
        mapper.pairs.add(pair("PERMANENT", "永久"));
        mapper.pairs.add(pair("Y30", "30年"));
        mapper.pairs.add(pair("X99", "长期"));

        List<String> codes = service(mapper, SETUP_DICT).fixedRetentionCodes();

        assertEquals(List.of("Y30"), codes);
    }

    @Test
    @DisplayName("数字键值字典同样按 M10 口径识别，不硬编码 setup 键值")
    void supportsNumericDictionaryStyle() {
        FakeMapper mapper = new FakeMapper();
        mapper.pairs.add(pair("1", "永久"));
        mapper.pairs.add(pair("2", "30年"));

        List<String> codes = service(mapper, Map.of("1", "永久", "2", "30年")).fixedRetentionCodes();

        assertEquals(List.of("2"), codes);
    }

    @Test
    @DisplayName("无可用数据范围时清单直接为空，不查库")
    void emptyScopeReturnsNoRows() {
        FakeMapper mapper = new FakeMapper();
        ArchiveAppraisalService service = service(mapper, SETUP_DICT);

        assertTrue(service.selectDue(query(" AND (a.dept_id = 10)"), new Scope(false, List.of(), 0),
            List.of("Y30")).isEmpty());
        assertEquals(null, mapper.lastCodes, "范围不可用时不应调用 Mapper");
    }

    @Test
    @DisplayName("清单默认按到期日升序，业务日期取服务端")
    void dueListUsesServerDateAndStableSort() {
        FakeMapper mapper = new FakeMapper();
        ArchiveAppraisalService service = service(mapper, SETUP_DICT);

        service.selectDue(new AppraisalQuery(), new Scope(true, List.of(), 99), List.of("Y30"));

        assertEquals(List.of("Y30"), mapper.lastCodes);
        assertEquals(TODAY, mapper.lastToday);
        assertEquals("retentionEndDate", mapper.lastSortBy);
        assertEquals("asc", mapper.lastSortOrder);
    }

    @Test
    @DisplayName("登记成功：保留当次到期日、登记人、服务端时间与意见标签")
    void registersOpinionSnapshot() {
        FakeMapper mapper = new FakeMapper();
        mapper.archive = archived(7, "Y30", "30年", LocalDate.of(2026, 11, 20));
        ArchiveAppraisalService service = service(mapper, SETUP_DICT);

        AppraisalOpinion opinion = service.register(
            command(7, "SUGGEST_OPEN", "  依据《档案法》与开放审核意见  ", " AND (a.dept_id = 10)"),
            101L, "孙立家", new Scope(false, List.of(10L), 1));

        assertNotNull(opinion.getOpinionId());
        assertEquals(7L, opinion.getArchiveId());
        assertEquals(LocalDate.of(2026, 11, 20), opinion.getDueDate());
        assertEquals("SUGGEST_OPEN", opinion.getOpinionType());
        assertEquals("建议开放", opinion.getOpinionLabel());
        assertEquals("依据《档案法》与开放审核意见", opinion.getBasis());
        assertEquals(101L, opinion.getRegistrarId());
        assertEquals("孙立家", opinion.getRegistrarName());
        assertNotNull(opinion.getRegisteredAt());
        assertFalse(opinion.getRegisteredAtText().isBlank());
        assertEquals(opinion, mapper.inserted);
    }

    @Test
    @DisplayName("未归档档案拒绝登记")
    void rejectsNotArchived() {
        FakeMapper mapper = new FakeMapper();
        AppraisalDue row = archived(8, "Y30", "30年", LocalDate.of(2026, 11, 20));
        row.setArchiveStatus("SUBMITTED");
        mapper.archive = row;

        ServiceException error = assertThrows(ServiceException.class, () -> service(mapper, SETUP_DICT).register(
            new RegisterCommand(8, "SUGGEST_CONTINUE", "依据"), 101L, "tester", new Scope(true, List.of(), 99)));
        assertTrue(error.getMessage().contains("已归档"));
    }

    @Test
    @DisplayName("未到期档案拒绝登记")
    void rejectsFutureDueDate() {
        FakeMapper mapper = new FakeMapper();
        mapper.archive = archived(9, "Y30", "30年", TODAY.plusDays(1));

        ServiceException error = assertThrows(ServiceException.class, () -> service(mapper, SETUP_DICT).register(
            new RegisterCommand(9, "SUGGEST_CONTINUE", "依据"), 101L, "tester", new Scope(true, List.of(), 99)));
        assertTrue(error.getMessage().contains("尚未到期"));
    }

    @Test
    @DisplayName("永久保管档案不进入到期鉴定")
    void rejectsPermanentRetention() {
        FakeMapper mapper = new FakeMapper();
        mapper.archive = archived(10, "PERMANENT", "永久", LocalDate.of(2026, 11, 20));

        ServiceException error = assertThrows(ServiceException.class, () -> service(mapper, SETUP_DICT).register(
            new RegisterCommand(10, "SUGGEST_CONTINUE", "依据"), 101L, "tester", new Scope(true, List.of(), 99)));
        assertTrue(error.getMessage().contains("永久"));
    }

    @Test
    @DisplayName("期限无法识别时拒绝登记")
    void rejectsUnknownRetention() {
        FakeMapper mapper = new FakeMapper();
        mapper.archive = archived(11, "X99", "长期", LocalDate.of(2026, 11, 20));

        ServiceException error = assertThrows(ServiceException.class, () -> service(mapper, SETUP_DICT).register(
            new RegisterCommand(11, "SUGGEST_CONTINUE", "依据"), 101L, "tester", new Scope(true, List.of(), 99)));
        assertTrue(error.getMessage().contains("无法识别"));
    }

    @Test
    @DisplayName("分类或密级超出数据范围时拒绝登记")
    void rejectsOutOfScopeArchive() {
        FakeMapper mapper = new FakeMapper();
        mapper.archive = archived(12, "Y30", "30年", LocalDate.of(2026, 11, 20));

        ArchiveAppraisalService service = service(mapper, SETUP_DICT);
        ServiceException category = assertThrows(ServiceException.class, () -> service.register(
            command(12, "SUGGEST_CONTINUE", "依据", " AND (a.dept_id = 10)"),
            101L, "tester", new Scope(false, List.of(11L), 1)));
        assertTrue(category.getMessage().contains("无权"));

        AppraisalDue secretHigh = archived(13, "Y30", "30年", LocalDate.of(2026, 11, 20));
        secretHigh.setSecretLevel(3);
        mapper.archive = secretHigh;
        ServiceException secret = assertThrows(ServiceException.class, () -> service.register(
            command(13, "SUGGEST_CONTINUE", "依据", " AND (a.dept_id = 10)"),
            101L, "tester", new Scope(false, List.of(10L), 1)));
        assertTrue(secret.getMessage().contains("无权"));
    }

    @Test
    @DisplayName("意见类别、依据必填与长度校验")
    void validatesTypeAndBasis() {
        FakeMapper mapper = new FakeMapper();
        mapper.archive = archived(14, "Y30", "30年", LocalDate.of(2026, 11, 20));
        ArchiveAppraisalService service = service(mapper, SETUP_DICT);
        Scope scope = new Scope(true, List.of(), 99);

        assertTrue(assertThrows(ServiceException.class, () -> service.register(
            new RegisterCommand(14, "UNKNOWN", "依据"), 101L, "tester", scope)).getMessage().contains("类别"));
        assertTrue(assertThrows(ServiceException.class, () -> service.register(
            new RegisterCommand(14, "SUGGEST_CONTINUE", "   "), 101L, "tester", scope)).getMessage().contains("依据"));
        assertTrue(assertThrows(ServiceException.class, () -> service.register(
            new RegisterCommand(14, "SUGGEST_CONTINUE", "x".repeat(501)), 101L, "tester", scope)).getMessage().contains("500"));
    }

    @Test
    @DisplayName("同一档案同一到期日重复登记被唯一键拦截并转为可读提示")
    void rejectsDuplicateOpinion() {
        FakeMapper mapper = new FakeMapper();
        mapper.archive = archived(15, "Y30", "30年", LocalDate.of(2026, 11, 20));
        mapper.duplicate = true;

        ServiceException error = assertThrows(ServiceException.class, () -> service(mapper, SETUP_DICT).register(
            new RegisterCommand(15, "SUGGEST_CONTINUE", "依据"), 101L, "tester", new Scope(true, List.of(), 99)));
        assertTrue(error.getMessage().contains("已登记"));
    }

    @Test
    @DisplayName("意见回看补中文标签与格式化登记时间")
    void fillsOpinionLabelAndTimeText() {
        FakeMapper mapper = new FakeMapper();
        AppraisalOpinion row = new AppraisalOpinion();
        row.setOpinionId(5L);
        row.setOpinionType("SUGGEST_DESTROY");
        row.setRegisteredAt(LocalDateTime.of(2026, 11, 29, 9, 8, 7));
        mapper.opinions.add(row);

        List<AppraisalOpinion> rows = service(mapper, SETUP_DICT)
            .selectOpinions(new AppraisalQuery(), new Scope(true, List.of(), 99));

        assertEquals(1, rows.size());
        assertEquals("建议申请销毁", rows.get(0).getOpinionLabel());
        assertEquals("2026-11-29 09:08:07", rows.get(0).getRegisteredAtText());
    }

    @Test
    @DisplayName("回看筛选的日期格式与起止顺序校验")
    void validatesDateFilters() {
        FakeMapper mapper = new FakeMapper();
        ArchiveAppraisalService service = service(mapper, SETUP_DICT);
        Scope scope = new Scope(true, List.of(), 99);

        AppraisalQuery badFormat = new AppraisalQuery();
        badFormat.setDateFrom("2026/11/01");
        assertTrue(assertThrows(ServiceException.class, () -> service.selectOpinions(badFormat, scope))
            .getMessage().contains("yyyy-MM-dd"));

        AppraisalQuery reversed = new AppraisalQuery();
        reversed.setDateFrom("2026-11-30");
        reversed.setDateTo("2026-11-01");
        assertTrue(assertThrows(ServiceException.class, () -> service.selectOpinions(reversed, scope))
            .getMessage().contains("范围"));
    }

    @Test
    @DisplayName("到期日等于今天或早于今天都可登记，明天拒绝")
    void acceptsTodayAndYesterdayOnly() {
        FakeMapper mapper = new FakeMapper();
        ArchiveAppraisalService service = service(mapper, SETUP_DICT);
        Scope scope = new Scope(true, List.of(), 99);

        mapper.archive = archived(16, "Y30", "30年", TODAY);
        assertEquals(TODAY, service.register(new RegisterCommand(16, "SUGGEST_CONTINUE", "今天到期"),
            101L, "tester", scope).getDueDate());

        mapper.archive = archived(17, "Y30", "30年", TODAY.minusDays(1));
        assertEquals(TODAY.minusDays(1), service.register(new RegisterCommand(17, "SUGGEST_OPEN", "昨天到期"),
            101L, "tester", scope).getDueDate());

        mapper.archive = archived(18, "Y30", "30年", TODAY.plusDays(1));
        assertTrue(assertThrows(ServiceException.class, () -> service.register(
            new RegisterCommand(18, "SUGGEST_CONTINUE", "明天到期"), 101L, "tester", scope))
            .getMessage().contains("尚未到期"));
    }

    @Test
    @DisplayName("档案不存在或已软删时拒绝登记")
    void rejectsMissingOrSoftDeletedArchive() {
        FakeMapper mapper = new FakeMapper();
        mapper.archive = null;

        ServiceException error = assertThrows(ServiceException.class, () -> service(mapper, SETUP_DICT).register(
            new RegisterCommand(19, "SUGGEST_CONTINUE", "依据"), 101L, "tester", new Scope(true, List.of(), 99)));
        assertTrue(error.getMessage().contains("不存在或已删除"));
    }

    @Test
    @DisplayName("回看筛选的未知意见类别被拒绝")
    void rejectsUnknownOpinionTypeFilter() {
        AppraisalQuery query = new AppraisalQuery();
        query.setOpinionType("UNKNOWN");

        ServiceException error = assertThrows(ServiceException.class, () -> service(new FakeMapper(), SETUP_DICT)
            .selectOpinions(query, new Scope(true, List.of(), 99)));
        assertTrue(error.getMessage().contains("类别"));
    }

    @Test
    @DisplayName("普通身份没有 @DataScope 结果时清单/回看/登记都拒绝")
    void rejectsOrdinaryIdentityWithoutDataScope() {
        FakeMapper mapper = new FakeMapper();
        mapper.archive = archived(20, "Y30", "30年", LocalDate.of(2026, 11, 20));
        ArchiveAppraisalService service = service(mapper, SETUP_DICT);
        Scope scope = new Scope(false, List.of(10L), 1);

        assertTrue(assertThrows(ServiceException.class,
            () -> service.selectDue(new AppraisalQuery(), scope, List.of("Y30")))
            .getMessage().contains("数据范围无法确定"));
        assertTrue(assertThrows(ServiceException.class,
            () -> service.selectOpinions(new AppraisalQuery(), scope))
            .getMessage().contains("数据范围无法确定"));
        assertTrue(assertThrows(ServiceException.class,
            () -> service.register(new RegisterCommand(20, "SUGGEST_CONTINUE", "依据"), 101L, "tester", scope))
            .getMessage().contains("数据范围无法确定"));
    }

    @Test
    @DisplayName("@DataScope 未生效（标记仍在）时普通身份拒绝")
    void rejectsPendingScopeMarker() {
        FakeMapper mapper = new FakeMapper();
        ArchiveAppraisalService service = service(mapper, SETUP_DICT);
        AppraisalQuery query = new AppraisalQuery();
        query.getParams().put(ArchiveAppraisalService.DATA_SCOPE_KEY, ArchiveAppraisalService.DATA_SCOPE_MARKER);

        assertTrue(assertThrows(ServiceException.class,
            () -> service.selectDue(query, new Scope(false, List.of(10L), 1), List.of("Y30")))
            .getMessage().contains("数据范围无法确定"));
    }

    @Test
    @DisplayName("切面判定全部数据权限（空串）时普通身份可继续，仍受分类/密级限制")
    void acceptsAllDataScope() {
        FakeMapper mapper = new FakeMapper();
        ArchiveAppraisalService service = service(mapper, SETUP_DICT);

        assertTrue(service.selectDue(query(""), new Scope(false, List.of(10L), 1), List.of("Y30")).isEmpty());
        assertEquals("", mapper.lastDataScope);

        mapper.archive = archived(21, "Y30", "30年", LocalDate.of(2026, 11, 20));
        AppraisalOpinion opinion = service.register(
            command(21, "SUGGEST_CONTINUE", "全部数据权限范围内的登记", ""),
            101L, "tester", new Scope(false, List.of(10L), 1));
        assertNotNull(opinion.getOpinionId());
        assertEquals("", mapper.lastDataScope);
    }

    @Test
    @DisplayName("部门片段原样传给 Mapper，管理员不拼接")
    void passesDeptScopeToMapper() {
        FakeMapper mapper = new FakeMapper();
        ArchiveAppraisalService service = service(mapper, SETUP_DICT);

        service.selectDue(query(" AND (a.dept_id = 10)"), new Scope(false, List.of(10L), 1), List.of("Y30"));
        assertEquals(" AND (a.dept_id = 10)", mapper.lastDataScope);

        service.selectDue(new AppraisalQuery(), new Scope(true, List.of(), 99), List.of("Y30"));
        assertEquals("", mapper.lastDataScope);
    }

    @Test
    @DisplayName("非法部门片段拒绝，避免拼入非 dept_id 条件")
    void rejectsMalformedScope() {
        FakeMapper mapper = new FakeMapper();
        ArchiveAppraisalService service = service(mapper, SETUP_DICT);

        assertTrue(assertThrows(ServiceException.class,
            () -> service.selectDue(query(" OR 1=1"), new Scope(false, List.of(10L), 1), List.of("Y30")))
            .getMessage().contains("数据范围无法确定"));
    }

    private static AppraisalQuery query(String dataScope) {
        AppraisalQuery query = new AppraisalQuery();
        if (dataScope != null) {
            query.getParams().put(ArchiveAppraisalService.DATA_SCOPE_KEY, dataScope);
        }
        return query;
    }

    private static RegisterCommand command(long archiveId, String opinionType, String basis, String dataScope) {
        RegisterCommand command = new RegisterCommand(archiveId, opinionType, basis);
        if (dataScope != null) {
            command.getParams().put(ArchiveAppraisalService.DATA_SCOPE_KEY, dataScope);
        }
        return command;
    }

    private static Map<String, Object> pair(String code, String name) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("code", code);
        row.put("name", name);
        return row;
    }

    private static class FakeMapper implements ArchiveAppraisalMapper {
        private final List<Map<String, Object>> pairs = new ArrayList<>();
        private final List<AppraisalOpinion> opinions = new ArrayList<>();
        private AppraisalDue archive;
        private AppraisalOpinion inserted;
        private boolean duplicate;
        private List<String> lastCodes;
        private LocalDate lastToday;
        private String lastSortBy;
        private String lastSortOrder;
        private String lastDataScope;

        @Override
        public List<Map<String, Object>> selectArchivedRetentionPairs() {
            return pairs;
        }

        @Override
        public List<AppraisalDue> selectDueList(List<String> codes, LocalDate today, boolean admin,
                                                List<Long> categoryIds, int maxSecretLevel, String archiveCode,
                                                String title, String sortBy, String sortOrder, String dataScope) {
            lastCodes = codes;
            lastToday = today;
            lastSortBy = sortBy;
            lastSortOrder = sortOrder;
            lastDataScope = dataScope;
            return new ArrayList<>();
        }

        @Override
        public List<AppraisalOpinion> selectOpinionList(boolean admin, List<Long> categoryIds, int maxSecretLevel,
                                                        String archiveCode, String title, String opinionType,
                                                        String dateFrom, String dateTo, String sortBy,
                                                        String sortOrder, String dataScope) {
            lastDataScope = dataScope;
            return opinions;
        }

        @Override
        public AppraisalDue selectArchiveForAppraisal(long archiveId, String dataScope) {
            lastDataScope = dataScope;
            return archive;
        }

        @Override
        public int insertOpinion(AppraisalOpinion opinion) {
            if (duplicate) throw new DuplicateKeyException("uk_arc_appraisal_due");
            opinion.setOpinionId(99L);
            inserted = opinion;
            return 1;
        }
    }
}
