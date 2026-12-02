package com.ruoyi.system.service;

import com.ruoyi.common.core.domain.entity.SysUser;
import com.ruoyi.common.exception.ServiceException;
import java.sql.Timestamp;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import static org.junit.jupiter.api.Assertions.*;

class ArchiveReadingStatisticsTest {
    private final CapturingJdbc jdbc = new CapturingJdbc();
    private final ArchiveReadingService service = new ArchiveReadingService(
        null, null, null, null, null, jdbc, "reading-test-preview", "reading-test-original");
    private final ArchiveReadingAccess.Actor actor;

    ArchiveReadingStatisticsTest() {
        var user = new SysUser();
        user.setUserId(42L);
        actor = new ArchiveReadingAccess.Actor(user, null);
    }

    @Test
    void emptyDatesDoNotSendEmptyStringsToMysqlDatetimeComparison() {
        service.statistics(actor, "", "");
        assertArrayEquals(new Object[]{42L}, jdbc.arguments);
        assertFalse(jdbc.sql.contains("create_time"));
        assertTrue(jdbc.sql.contains("where actor_id=?"));
    }

    @Test
    void endDateIncludesEntireDayAndParametersHaveDatetimeType() {
        service.statistics(actor, "2026-12-01", "2026-12-02");
        assertArrayEquals(new Object[]{42L, Timestamp.valueOf("2026-12-01 00:00:00"),
            Timestamp.valueOf("2026-12-02 00:00:00")}, jdbc.arguments);
        assertTrue(jdbc.sql.contains("create_time>=?"));
        assertTrue(jdbc.sql.contains("create_time<date_add(?,interval 1 day)"));
    }

    @Test
    void eitherDateCanBeOmitted() {
        service.statistics(actor, null, "2026-12-02");
        assertEquals(2, jdbc.arguments.length);
        assertFalse(jdbc.sql.contains("create_time>=?"));
        service.statistics(actor, "2026-12-01", " ");
        assertEquals(2, jdbc.arguments.length);
        assertFalse(jdbc.sql.contains("date_add"));
    }

    @Test
    void invalidOrReversedDatesAreRejectedBeforeQuery() {
        assertThrows(ServiceException.class, () -> service.statistics(actor, "2026-12-03", "2026-12-02"));
        assertThrows(ServiceException.class, () -> service.statistics(actor, "2026-02-30", ""));
        assertNull(jdbc.sql);
    }

    private static class CapturingJdbc extends JdbcTemplate {
        private String sql;
        private Object[] arguments;
        @Override public List<Map<String, Object>> queryForList(String sql, Object... arguments) {
            this.sql = sql;
            this.arguments = arguments;
            return List.of();
        }
    }
}
