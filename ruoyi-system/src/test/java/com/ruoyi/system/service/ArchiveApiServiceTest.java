package com.ruoyi.system.service;

import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.system.service.ArchiveApiService.Client;
import com.ruoyi.system.service.ArchiveApiService.Filter;
import com.ruoyi.system.service.support.ArchiveCryptoUtils;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import static org.junit.jupiter.api.Assertions.*;

class ArchiveApiServiceTest {
    private final FakeJdbc db = new FakeJdbc();
    private final ArchiveApiService service = new ArchiveApiService(db);
    private Client client(String apis, long userId) {
        return new Client(null,"school-oa","校内OA",userId,"李老师",apis,null,"disabled","",0);
    }
    @Test void rejectsSuperAdminOrUnknownApiScopes() {
        assertThrows(ServiceException.class,()->service.validate(client("SEARCH",1)));
        assertThrows(ServiceException.class,()->service.validate(client("SEARCH,DELETE",42)));
        assertThrows(ServiceException.class,()->service.validate(client("SEARCH,SEARCH",42)));
        assertDoesNotThrow(()->service.validate(client("SEARCH,DETAIL",42)));
    }
    @Test void rotationStoresOnlyDigestAndChangesTheSecret() {
        String first=service.rotate(3,1,"admin");
        assertEquals(43,first.length());
        assertEquals(ArchiveCryptoUtils.sha256Hex(first),db.arguments[0]);
        assertFalse(List.of(db.arguments).contains(first));
        String second=service.rotate(3,2,"admin");assertNotEquals(first,second);
        assertTrue(db.sql.contains("key_version=key_version+1"));
    }
    @Test void authenticationChecksEnabledClientDateAndActiveUser() {
        db.rows=List.of(Map.of("client_id",3L,"client_code","school-oa","client_name","OA",
            "user_id",42L,"key_version",2,"allowed_apis","SEARCH"));
        assertEquals(42,service.authenticate("school-oa","Bearer secret","SEARCH").userId());
        assertTrue(db.sql.contains("u.status='0'"));assertTrue(db.sql.contains("c.status='active'"));
        assertTrue(db.sql.contains("c.expires_at>=current_date()"));
        assertThrows(ServiceException.class,()->service.authenticate("school-oa","Bearer secret","DOWNLOAD"));
        db.rows=List.of();assertThrows(ServiceException.class,()->service.authenticate("school-oa","Bearer revoked","SEARCH"));
    }
    @Test void emptyLogDatesNeverBindEmptyDatetimeParameters() {
        service.calls(new Filter(null,null,"school-oa",null,null,null,null,null));
        assertArrayEquals(new Object[]{"school-oa"},db.arguments);
        assertFalse(db.sql.contains("create_time>=?"));
        service.calls(new Filter(null,null,null,null,"success",LocalDate.of(2026,12,1),LocalDate.of(2026,12,6),"duration"));
        assertEquals(3,db.arguments.length);assertTrue(db.sql.contains("date_add"));
        assertTrue(db.sql.contains("order by duration_ms desc"));
    }
    @Test void staleRevisionCannotResetSecret() {
        db.updated=0;assertThrows(ServiceException.class,()->service.rotate(3,1,"admin"));
    }
    private static class FakeJdbc extends JdbcTemplate {
        String sql; Object[] arguments;int updated=1;
        List<Map<String,Object>> rows=List.of();
        @Override public <T> T queryForObject(String sql,Class<T> type,Object... args) { return type.cast(1); }
        @Override public List<Map<String,Object>> queryForList(String sql,Object... args) {
            this.sql=sql;this.arguments=args;return rows;
        }
        @Override public int update(String sql,Object... args) {this.sql=sql;this.arguments=args;return updated;}
    }
}
