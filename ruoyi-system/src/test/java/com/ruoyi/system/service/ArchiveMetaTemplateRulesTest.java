package com.ruoyi.system.service;

import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.system.service.ArchiveMetaTemplateService.Field;
import com.ruoyi.system.service.ArchiveMetaTemplateService.Preview;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import static org.junit.jupiter.api.Assertions.*;

class ArchiveMetaTemplateRulesTest {
    private final ArchiveMetaTemplateService rules = new ArchiveMetaTemplateService(null, null);

    @Test
    void requiredFieldsAndNumericBoundsRejectInvalidPersistenceValues() {
        var fields = List.of(new Field("code", "合同编号", "text", true), new Field("amount", "金额", "number", false));
        assertTrue(rules.validateValues(new Preview(fields, Map.of("code", "  "))).containsKey("code"));
        for (String value : List.of("NaN", "1e309", "9999999999999999", "0.0000000000001")) {
            assertTrue(rules.validateValues(new Preview(fields, Map.of("code", "HT-01", "amount", value))).containsKey("amount"), value);
        }
        assertTrue(rules.validateValues(new Preview(fields, Map.of("code", "HT-01", "amount", "999999999999999"))).isEmpty());
        assertTrue(rules.validateValues(new Preview(fields, Map.of("code", "HT-01", "amount", "0.000000000001"))).isEmpty());
    }

    @Test
    void calendarDatesValidateLeapYearsAndRejectInvalidYears() {
        var fields = List.of(new Field("date", "签订日期", "date", false));
        for (String value : List.of("2026-02-29", "2026-13-01", "0000-01-01", "2026/11/29")) {
            assertTrue(rules.validateValues(new Preview(fields, Map.of("date", value))).containsKey("date"), value);
        }
        assertTrue(rules.validateValues(new Preview(fields, Map.of("date", "2024-02-29"))).isEmpty());
        assertTrue(rules.validateValues(new Preview(fields, Map.of())).isEmpty());
    }

    @Test
    void unknownKeysAndCaseOnlyDuplicateDefinitionsAreRejected() {
        var fields = List.of(new Field("code", "编号", "text", false));
        assertThrows(ServiceException.class, () -> rules.validateValues(new Preview(fields, Map.of("unexpected", "x"))));
        assertThrows(ServiceException.class, () -> rules.validateValues(new Preview(
            List.of(new Field("code", "编号", "text", false), new Field("CODE", "另一个编号", "text", false)), Map.of())));
        assertThrows(ServiceException.class, () -> rules.validateValues(new Preview(
            List.of(new Field("code", "编号", "script", false)), Map.of())));
    }

    @Test
    void uniquenessIgnoresWhitespaceAndNumericScaleButKeepsTextCase() {
        var rows = new RowsJdbc();
        rows.values.add(new LinkedHashMap<>(Map.of("code", " HT-01 ", "amount", new BigDecimal("10.00"))));
        var service = new ArchiveMetaTemplateService(rows, null);
        var fields = List.of(new Field("code", "编号", "text", false, true), new Field("amount", "金额", "number", false, true));
        assertEquals(2, service.validateUniqueFields(1L, fields, null, Map.of("code", "HT-01", "amount", "10.0")).size());
        assertTrue(service.validateUniqueFields(1L, fields, null, Map.of("code", "ht-01")).isEmpty());
        assertTrue(service.validateUniqueFields(1L, fields, null, Map.of()).isEmpty());
    }

    @Test
    void publishingUniqueRuleRejectsExistingDuplicatesAndAllowsEmptyValues() {
        var rows = new RowsJdbc();
        rows.values.add(new LinkedHashMap<>(Map.of("code", "A")));
        rows.values.add(new LinkedHashMap<>(Map.of("code", " A ")));
        var service = new ArchiveMetaTemplateService(rows, null);
        var fields = List.of(new Field("code", "编号", "text", false, true));
        assertThrows(ServiceException.class, () -> service.validateUniqueFields(1L, fields, null, null));
        rows.values.clear(); rows.values.add(Map.of()); rows.values.add(Map.of("code", "  "));
        assertTrue(service.validateUniqueFields(1L, fields, null, null).isEmpty());
    }

    private static class RowsJdbc extends JdbcTemplate {
        final List<Map<String,Object>> values = new ArrayList<>();
        @Override @SuppressWarnings("unchecked")
        public <T> List<T> query(String sql, RowMapper<T> mapper, Object... args) { return (List<T>) (List<?>) values; }
    }
}
