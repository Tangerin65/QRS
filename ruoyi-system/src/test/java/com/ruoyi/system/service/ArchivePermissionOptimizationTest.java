package com.ruoyi.system.service;

import com.ruoyi.system.domain.ArchiveGrant;
import com.ruoyi.system.domain.ArchiveQuery;
import com.ruoyi.system.mapper.ArchiveMapper;
import com.ruoyi.system.service.ArchivePermissionService.Action;
import jakarta.servlet.http.HttpServletRequest;
import java.io.InputStream;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.LongPredicate;
import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.mapping.BoundSql;
import org.apache.ibatis.mapping.MappedStatement;
import org.apache.ibatis.session.Configuration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.ResultSetExtractor;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import static org.junit.jupiter.api.Assertions.*;

class ArchivePermissionOptimizationTest {

    @AfterEach
    void cleanRequestContext() {
        RequestContextHolder.resetRequestAttributes();
    }

    private static void bindMockRequest() {
        Map<String, Object> attrs = new HashMap<>();
        HttpServletRequest req = (HttpServletRequest) Proxy.newProxyInstance(
                HttpServletRequest.class.getClassLoader(),
                new Class<?>[]{HttpServletRequest.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getAttribute" -> attrs.get((String) args[0]);
                    case "setAttribute" -> {
                        attrs.put((String) args[0], args[1]);
                        yield null;
                    }
                    case "removeAttribute" -> {
                        attrs.remove((String) args[0]);
                        yield null;
                    }
                    default -> null;
                });
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(req));
    }

    @Test
    void requestCacheCutsRepeatedUserQueriesAndIsolatesUsers() {
        bindMockRequest();
        CountingJdbc db = new CountingJdbc();
        ArchivePermissionService service = new ArchivePermissionService(db);

        service.withUser(100L, () -> {
            assertEquals("user100", service.actor().name());
            assertTrue(service.hasFunction("archiveSearch"));
            assertTrue(service.hasFunction("archiveView"));
            assertTrue(service.hasFunction("archiveAdd"));
            assertFalse(service.hasFunction("archiveArchivingSubmit"));

            ArchiveQuery query = new ArchiveQuery();
            service.query(query, Action.TITLE);
            assertEquals(Boolean.TRUE, query.getParams().get("fullMatchesVisible"));

            LongPredicate canCreate = service.allowedCategoryPredicate(Action.CREATE);
            assertTrue(canCreate.test(5L));
            assertTrue(canCreate.test(6L));
            return null;
        });

        int firstUserCalls = db.calls.get();
        assertTrue(firstUserCalls <= 8, "Expected <= 8 SQL calls with request cache, got " + firstUserCalls);

        // Calling again for the same user in the same request hits request cache (no new SQL for actor/hasFunction/query)
        service.withUser(100L, () -> {
            assertTrue(service.hasFunction("archiveSearch"));
            service.query(new ArchiveQuery(), Action.TITLE);
            return null;
        });
        assertEquals(firstUserCalls, db.calls.get(), "Repeated calls in same request should hit cache");

        // Switching to user 101 in the same request must NOT leak user 100's snapshot
        service.withUser(101L, () -> {
            assertEquals("archivist101", service.actor().name());
            assertTrue(service.actor().has("arc_archivist"));
            assertTrue(service.hasFunction("archiveArchivingSubmit"));
            return null;
        });
        assertTrue(db.calls.get() > firstUserCalls);
    }

    @Test
    void clearingRequestContextAndMatrixUpdateBypassCache() {
        bindMockRequest();
        CountingJdbc db = new CountingJdbc();
        ArchivePermissionService service = new ArchivePermissionService(db);

        service.withUser(100L, () -> {
            assertFalse(service.hasFunction("archivePrint"));
            return null;
        });

        // Grant archivePrint in backing store; simulate matrix update on behalf of system admin (user 102)
        db.permsByUser.put(100L, List.of("archiveSearch", "archiveQuery", "archiveView", "archiveAdd", "archivePrint"));
        service.withUser(102L, () -> {
            service.updateRolePermissionMatrix(100L, Set.of("TITLE", "VIEW", "CREATE", "PRINT"));
            return null;
        });

        // Same request after updateRolePermissionMatrix sees updated perms immediately
        service.withUser(100L, () -> {
            assertTrue(service.hasFunction("archivePrint"));
            return null;
        });

        // Next HTTP request also starts fresh
        RequestContextHolder.resetRequestAttributes();
        bindMockRequest();
        int before = db.calls.get();
        service.withUser(100L, () -> {
            assertTrue(service.hasFunction("archivePrint"));
            return null;
        });
        assertTrue(db.calls.get() > before);
    }

    @Test
    void categorySubtreeExpandsAndTitleOnlyControlsFullMatchesVisible() {
        bindMockRequest();
        CountingJdbc db = new CountingJdbc();
        db.categoryPaths = List.of(
                Map.entry(1L, "/1"),
                Map.entry(5L, "/1/5"),
                Map.entry(9L, "/1/5/9"),
                Map.entry(50L, "/1/50")
        );
        ArchiveGrant subtreeGrant = new ArchiveGrant(
                10L, "USER", 100L, "ALL", List.of(), "SELECT",
                List.of(new ArchiveGrant.Node(5L, true)),
                2, Set.of("TITLE"), true, false, false, null, null, "0", "");
        ArchiveGrant emptyGrant = new ArchiveGrant(
                11L, "USER", 100L, "ALL", List.of(), "SELECT",
                List.of(),
                2, Set.of("TITLE"), true, false, false, null, null, "0", "");
        db.grantsByUser.put(100L, List.of(subtreeGrant, emptyGrant));

        ArchivePermissionService service = new ArchivePermissionService(db);
        ArchiveQuery query = new ArchiveQuery();
        // Attempted client tampering must be overwritten
        query.getParams().put("fullMatchesVisible", Boolean.TRUE);

        service.withUser(100L, () -> {
            service.query(query, Action.TITLE);
            return null;
        });

        String visible = (String) query.getParams().get("visibleScope");
        assertTrue(visible.contains("a.category_id in (5,9)"), "Expected expanded subtree in: " + visible);
        assertFalse(visible.contains("50"), "Node 50 must not match /5/: " + visible);
        assertTrue(visible.contains("1=0"), "Empty node list should produce 1=0: " + visible);
        assertEquals(Boolean.FALSE, query.getParams().get("fullMatchesVisible"));
    }

    @Test
    void archiveMapperXmlParsesAndOptimizesWhenFullMatchesVisible() throws Exception {
        Configuration configuration = new Configuration();
        String resource = "mapper/system/ArchiveMapper.xml";
        try (InputStream input = ArchiveMapper.class.getClassLoader().getResourceAsStream(resource)) {
            assertNotNull(input, "Missing " + resource);
            new XMLMapperBuilder(input, configuration, resource, configuration.getSqlFragments()).parse();
        }
        for (Method method : ArchiveMapper.class.getDeclaredMethods()) {
            assertTrue(configuration.hasStatement(ArchiveMapper.class.getName() + "." + method.getName()));
        }

        MappedStatement listStmt = configuration.getMappedStatement(ArchiveMapper.class.getName() + ".selectArchiveList");

        ArchiveQuery fastQuery = new ArchiveQuery();
        fastQuery.getParams().put("visibleScope", "a.secret_level<=1 and a.creator_user_id=100");
        fastQuery.getParams().put("fullScope", "a.secret_level<=1 and a.creator_user_id=100");
        fastQuery.getParams().put("previewScope", "a.secret_level<=1 and a.creator_user_id=100");
        fastQuery.getParams().put("fullMatchesVisible", Boolean.TRUE);
        fastQuery.setSortBy("createTime");
        fastQuery.setSortOrder("desc");
        fastQuery.setArchiveCode("ARC");
        BoundSql fastSql = listStmt.getBoundSql(fastQuery);
        assertFalse(fastSql.getSql().contains("case when"), "Should skip case when when fullMatchesVisible=true");
        assertTrue(fastSql.getSql().contains("order by a.create_time"), "Should order directly by column: " + fastSql.getSql());

        ArchiveQuery maskedQuery = new ArchiveQuery();
        maskedQuery.getParams().put("visibleScope", "a.secret_level<=1");
        maskedQuery.getParams().put("fullScope", "1=0");
        maskedQuery.getParams().put("previewScope", "1=0");
        maskedQuery.getParams().put("fullMatchesVisible", Boolean.FALSE);
        maskedQuery.setSortBy("createTime");
        maskedQuery.setSortOrder("desc");
        BoundSql maskedSql = listStmt.getBoundSql(maskedQuery);
        assertTrue(maskedSql.getSql().contains("case when"), "Should mask columns when fullMatchesVisible=false");
    }

    private static final class CountingJdbc extends JdbcTemplate {
        final AtomicInteger calls = new AtomicInteger();
        final Map<Long, List<String>> permsByUser = new HashMap<>(Map.of(
                100L, List.of("archiveSearch", "archiveQuery", "archiveView", "archiveAdd"),
                101L, List.of("archiveArchivingQuery", "archiveArchivingSubmit"),
                102L, List.of("arc:permission:view", "arc:permission:manage")
        ));
        final Map<Long, List<ArchiveGrant>> grantsByUser = new HashMap<>();
        List<Map.Entry<Long, String>> categoryPaths = List.of();

        @Override
        public List<Map<String, Object>> queryForList(String sql, Object... args) {
            calls.incrementAndGet();
            if (sql.contains("from sys_user")) {
                long uid = ((Number) args[0]).longValue();
                String name = uid == 100L ? "user100" : uid == 101L ? "archivist101" : "system102";
                return List.of(Map.of("user_id", uid, "login_name", name, "dept_id", 100L, "arc_secret_level", "0"));
            }
            return List.of();
        }

        @Override
        public <T> List<T> queryForList(String sql, Class<T> elementType) {
            return queryForList(sql, elementType, new Object[0]);
        }

        @Override
        public <T> List<T> queryForList(String sql, Class<T> elementType, Object... args) {
            calls.incrementAndGet();
            if (sql.contains("select r.role_key")) {
                long uid = ((Number) args[0]).longValue();
                String role = uid == 100L ? "arc_user" : uid == 101L ? "arc_archivist" : "arc_system";
                @SuppressWarnings("unchecked")
                List<T> result = (List<T>) List.of(role);
                return result;
            }
            if (sql.contains("select distinct m.perms")) {
                long uid = ((Number) args[0]).longValue();
                @SuppressWarnings("unchecked")
                List<T> result = (List<T>) permsByUser.getOrDefault(uid, List.of());
                return result;
            }
            if (sql.contains("from sys_dict_data")) {
                @SuppressWarnings("unchecked")
                List<T> result = (List<T>) List.of("0", "1", "2");
                return result;
            }
            if (sql.contains("select m.perms from sys_role_menu")) {
                @SuppressWarnings("unchecked")
                List<T> result = (List<T>) List.of();
                return result;
            }
            return List.of();
        }

        @Override
        public <T> T queryForObject(String sql, Class<T> requiredType, Object... args) {
            calls.incrementAndGet();
            if (sql.contains("from (")) {
                return requiredType.cast(1);
            }
            if (sql.contains("select count(*)")) {
                return requiredType.cast(0);
            }
            return null;
        }

        @Override
        public <T> List<T> query(String sql, RowMapper<T> rowMapper) {
            return query(sql, rowMapper, new Object[0]);
        }

        @Override
        public <T> List<T> query(String sql, RowMapper<T> rowMapper, Object... args) {
            calls.incrementAndGet();
            if (sql.contains("from arc_permission_grant")) {
                long uid = ((Number) args[0]).longValue();
                @SuppressWarnings("unchecked")
                List<T> result = (List<T>) new ArrayList<>(grantsByUser.getOrDefault(uid, List.of()));
                return result;
            }
            if (sql.contains("select category_id,category_path from arc_category")) {
                @SuppressWarnings("unchecked")
                List<T> result = (List<T>) categoryPaths.stream()
                        .map(entry -> {
                            try {
                                var ctor = Class.forName(ArchivePermissionService.class.getName() + "$CategoryPath")
                                        .getDeclaredConstructor(long.class, String.class);
                                ctor.setAccessible(true);
                                return ctor.newInstance(entry.getKey(), entry.getValue());
                            } catch (Exception e) {
                                throw new IllegalStateException(e);
                            }
                        })
                        .toList();
                return result;
            }
            return List.of();
        }

        @Override
        public <T> T query(String sql, ResultSetExtractor<T> rse, Object... args) {
            calls.incrementAndGet();
            if (sql.contains("from sys_role")) {
                java.sql.ResultSet rs = (java.sql.ResultSet) Proxy.newProxyInstance(
                        java.sql.ResultSet.class.getClassLoader(),
                        new Class<?>[]{java.sql.ResultSet.class},
                        (proxy, method, methodArgs) -> switch (method.getName()) {
                            case "next" -> true;
                            case "getString" -> "arc_user";
                            default -> null;
                        });
                try {
                    return rse.extractData(rs);
                } catch (Exception e) {
                    throw new IllegalStateException(e);
                }
            }
            return null;
        }

        @Override
        public int update(String sql, Object... args) {
            calls.incrementAndGet();
            return 1;
        }
    }
}
