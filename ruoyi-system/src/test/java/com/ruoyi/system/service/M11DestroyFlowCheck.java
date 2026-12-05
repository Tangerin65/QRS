package com.ruoyi.system.service;

import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ruoyi.system.domain.ArchiveDestroy;
import com.ruoyi.system.domain.ArchiveDestroyItem;
import com.ruoyi.system.domain.DestroyQuery;
import com.ruoyi.system.domain.RetentionExtend;
import com.ruoyi.system.mapper.ArchiveDestroyMapper;
import com.ruoyi.system.service.ArchiveDestroyService.Actor;
import com.ruoyi.system.service.ArchiveDestroyService.ApplyCommand;
import com.ruoyi.system.service.ArchiveDestroyService.ExtendCommand;
import com.ruoyi.system.service.ArchiveDestroyService.Scope;
import java.io.InputStream;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.datasource.unpooled.UnpooledDataSource;
import org.apache.ibatis.io.Resources;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSession;
import org.apache.ibatis.session.SqlSessionFactory;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * M11 销毁与延期：独立库全链路验证。
 *
 * 只连接独立 schema（默认 qrs_m11_destroy_test），不读写演示库 qrs。
 * 运行：
 *   mvn -q -pl ruoyi-system -am test-compile
 *   java -Dm11d.url="jdbc:mysql://127.0.0.1:3306/qrs_m11_destroy_test?..." \
 *        -Dm11d.user=root -Dm11d.password=mysql \
 *        -cp "...;ruoyi-system/target/test-classes;ruoyi-system/target/classes;依赖..." \
 *        com.ruoyi.system.service.M11DestroyFlowCheck
 */
public final class M11DestroyFlowCheck {
    private static final String URL = System.getProperty("m11d.url",
        "jdbc:mysql://127.0.0.1:3306/qrs_m11_destroy_test?useUnicode=true&characterEncoding=utf8"
            + "&useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=Asia/Shanghai&createDatabaseIfNotExist=true");
    private static final String USER = System.getProperty("m11d.user", "root");
    private static final String PASSWORD = System.getProperty("m11d.password", "mysql");
    private static final Map<String, String> DICT = Map.of("PERMANENT", "永久", "Y30", "30年", "Y10", "10年");
    private static final LocalDate TODAY = LocalDate.of(2026, 12, 5);
    private static final String SCOPE = "a.dept_id = 200";
    private static final Scope FULL = new Scope("1 = 1");
    private static final Actor ACTOR = new Actor(103L, "archivist");
    private static int passed;

    private M11DestroyFlowCheck() { }

    public static void main(String[] args) throws Exception {
        try (Connection conn = DriverManager.getConnection(URL, USER, PASSWORD)) {
            System.out.println("TARGET_DB=" + conn.getCatalog());
            assertTrue(!"qrs".equalsIgnoreCase(conn.getCatalog()), "禁止对演示库执行验证");
            prepareSchema(conn);
            seed(conn);
            runFlow();
        }
        System.out.println("SUMMARY passed=" + passed);
    }

    private static void runFlow() throws Exception {
        ArchiveDestroyService service = service();

        // ---- 1. 申请销毁：合法档案成立 ----
        ArchiveDestroy destroy = service.apply(apply(101L), ACTOR, FULL);
        check("申请成立", ArchiveDestroy.PENDING.equals(destroy.getStatus()));
        check("单号格式", destroy.getDestroyNo().startsWith("DS-20261205-"));
        check("明细快照", destroy.getItems().size() == 1
            && "QRS-DT-101".equals(destroy.getItems().get(0).getArchiveCode()));
        check("申请审计", auditCount("DESTROY_APPLY") == 1);

        // ---- 2. 申请校验：未到期 / 缺意见 / 已在未结单 ----
        checkThrows("未到期拒绝", () -> service.apply(apply(102L), ACTOR, FULL));
        checkThrows("缺鉴定意见拒绝", () -> service.apply(apply(103L), ACTOR, FULL));
        checkThrows("重复申请拒绝", () -> service.apply(apply(101L), ACTOR, FULL));
        checkThrows("数据范围外拒绝", () -> service.apply(apply(104L), ACTOR, new Scope(SCOPE)));

        // ---- 3. 两级审批 ----
        ArchiveDestroy first = service.approveFirst(destroy.getDestroyId(), "同意销毁", ACTOR, FULL);
        check("一级审批", ArchiveDestroy.APPROVING.equals(first.getStatus()));
        ArchiveDestroy second = service.approveSecond(destroy.getDestroyId(), "同意执行", ACTOR, FULL);
        check("二级审批", ArchiveDestroy.APPROVED.equals(second.getStatus()));
        check("审批审计", auditCount("DESTROY_APPROVE_FIRST") == 1 && auditCount("DESTROY_APPROVE_SECOND") == 1);

        // ---- 4. 执行：逻辑销毁 + 状态与明细 ----
        ArchiveDestroy executed = service.execute(destroy.getDestroyId(), "", ACTOR, FULL);
        check("执行状态", ArchiveDestroy.EXECUTED.equals(executed.getStatus()));
        check("档案置为已销毁", "DESTROYED".equals(archiveStatus(101L)));
        check("明细已执行", ArchiveDestroyItem.EXECUTED.equals(service.destroyDetail(
            destroy.getDestroyId(), FULL).getItems().get(0).getItemResult()));
        check("执行审计", auditCount("DESTROY_EXECUTE") == 1);
        checkThrows("重复执行拒绝", () -> service.execute(destroy.getDestroyId(), "", ACTOR, FULL));

        // ---- 5. 延期：申请 → 批准 → 到期日回写 ----
        RetentionExtend extend = service.applyExtend(extend(105L, 5, "仍需继续保存"), ACTOR, FULL);
        check("延期申请", RetentionExtend.PENDING.equals(extend.getStatus()));
        check("延期新到期日", LocalDate.of(2031, 12, 1).equals(extend.getNewDueDate()));
        RetentionExtend approved = service.approveExtend(extend.getExtendId(), "同意", ACTOR, FULL);
        check("延期批准", RetentionExtend.APPROVED.equals(approved.getStatus()));
        check("到期日已回写", LocalDate.of(2031, 12, 1).equals(archiveDue(105L)));
        check("延期审计", auditCount("EXTEND_APPLY") == 1 && auditCount("EXTEND_APPROVE") == 1);

        // ---- 6. 延期驳回不改原值 ----
        RetentionExtend second2 = service.applyExtend(extend(106L, 3, "申请延期"), ACTOR, FULL);
        service.rejectExtend(second2.getExtendId(), "依据不足", ACTOR, FULL);
        check("驳回不改原值", LocalDate.of(2026, 12, 1).equals(archiveDue(106L)));

        // ---- 7. 永久保管不能延期 ----
        checkThrows("永久不能延期", () -> service.applyExtend(extend(107L, 5, "理由"), ACTOR, FULL));

        // ---- 8. 撤回与驳回 ----
        ArchiveDestroy toWithdraw = service.apply(apply(108L), ACTOR, FULL);
        service.withdraw(toWithdraw.getDestroyId(), "重复申请", ACTOR, FULL);
        check("撤回状态", ArchiveDestroy.WITHDRAWN.equals(service.destroyDetail(
            toWithdraw.getDestroyId(), FULL).getStatus()));

        ArchiveDestroy toReject = service.apply(apply(109L), ACTOR, FULL);
        service.reject(toReject.getDestroyId(), "依据不足", ACTOR, FULL);
        check("驳回状态", ArchiveDestroy.REJECTED.equals(service.destroyDetail(
            toReject.getDestroyId(), FULL).getStatus()));
        check("驳回后档案未变", "ARCHIVED".equals(archiveStatus(109L)));

        // ---- 9. 统计与列表 ----
        List<ArchiveDestroy> list = service.selectDestroyList(new DestroyQuery(), FULL);
        check("列表可查", list.size() >= 3);
        List<Map<String, Object>> stat = service.statistics(FULL);
        check("统计返回", stat != null && !stat.isEmpty());
    }

    private static void check(String name, boolean ok) {
        System.out.println((ok ? "PASS " : "FAIL ") + name);
        if (!ok) throw new AssertionError(name);
        passed++;
    }

    private static void checkThrows(String name, Runnable action) {
        try {
            action.run();
        } catch (RuntimeException expected) {
            System.out.println("PASS " + name + " -> " + expected.getMessage());
            passed++;
            return;
        }
        throw new AssertionError(name + " 未按预期拒绝");
    }

    // ======================= 组装 Service =======================

    private static ArchiveDestroyService service() throws Exception {
        UnpooledDataSource dataSource = new UnpooledDataSource("com.mysql.cj.jdbc.Driver", URL, USER, PASSWORD);
        Environment environment = new Environment("m11-destroy-it", new JdbcTransactionFactory(), dataSource);
        Configuration configuration = new Configuration(environment);
        try (InputStream input = Resources.getResourceAsStream("mapper/system/ArchiveDestroyMapper.xml")) {
            Objects.requireNonNull(input, "mapper xml not found on classpath");
            new XMLMapperBuilder(input, configuration, "mapper/system/ArchiveDestroyMapper.xml",
                configuration.getSqlFragments()).parse();
        }
        SqlSessionFactory factory = new SqlSessionFactoryBuilder().build(configuration);
        ArchiveArchivingService archiving = new ArchiveArchivingService(null, null, null, null, null) {
            @Override
            public Map<String, String> retentionDict() {
                return DICT;
            }
        };
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        return new ArchiveDestroyService(sessionMapper(factory), archiving, null, jdbc) {
            @Override
            protected LocalDate businessDate() {
                return TODAY;
            }

            @Override
            protected Map<String, String> retentionDictionary() {
                return DICT;
            }
        };
    }

    /** 每次调用独立会话；写操作提交。 */
    private static ArchiveDestroyMapper sessionMapper(SqlSessionFactory factory) {
        return (ArchiveDestroyMapper) Proxy.newProxyInstance(
            ArchiveDestroyMapper.class.getClassLoader(),
            new Class<?>[] {ArchiveDestroyMapper.class},
            (proxy, method, args) -> {
                try (SqlSession session = factory.openSession()) {
                    try {
                        Object result = method.invoke(session.getMapper(ArchiveDestroyMapper.class), args);
                        String name = method.getName();
                        if (name.startsWith("insert") || name.startsWith("update")
                            || name.startsWith("approve") || name.startsWith("reject")
                            || name.startsWith("withdraw") || name.equals("execute")
                            || name.equals("markArchiveDestroyed")) {
                            session.commit();
                        }
                        return result;
                    } catch (InvocationTargetException e) {
                        Throwable cause = e.getCause();
                        if (cause instanceof org.apache.ibatis.exceptions.PersistenceException
                            && cause.getCause() instanceof java.sql.SQLIntegrityConstraintViolationException) {
                            throw new DuplicateKeyException("unique key", cause);
                        }
                        throw cause;
                    }
                }
            });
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

    private static ExtendCommand extend(long archiveId, int years, String reason) {
        ExtendCommand command = new ExtendCommand();
        command.setArchiveId(archiveId);
        command.setExtendYears(years);
        command.setReason(reason);
        return command;
    }

    private static String archiveStatus(long archiveId) throws Exception {
        return query("select archive_status from arc_archive where archive_id=" + archiveId, "archive_status");
    }

    private static LocalDate archiveDue(long archiveId) throws Exception {
        try (Connection conn = DriverManager.getConnection(URL, USER, PASSWORD);
             Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery(
                 "select retention_end_date from arc_archive where archive_id=" + archiveId)) {
            return rs.next() ? rs.getDate(1).toLocalDate() : null;
        }
    }

    private static String query(String sql, String column) throws Exception {
        try (Connection conn = DriverManager.getConnection(URL, USER, PASSWORD);
             Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery(sql)) {
            return rs.next() ? rs.getString(column) : null;
        }
    }

    private static int auditCount(String event) throws Exception {
        String count = query("select count(*) c from arc_audit_event where event_type='" + event + "'", "c");
        return Integer.parseInt(count);
    }

    // ======================= 独立库结构 =======================

    private static void prepareSchema(Connection conn) throws Exception {
        try (Statement st = conn.createStatement()) {
            st.execute("drop table if exists arc_destroy_item");
            st.execute("drop table if exists arc_destroy");
            st.execute("drop table if exists arc_retention_extend");
            st.execute("drop table if exists arc_appraisal_opinion");
            st.execute("drop table if exists arc_audit_event");
            st.execute("drop table if exists arc_archive");
            st.execute("create table arc_archive ("
                + "archive_id bigint not null auto_increment,"
                + "archive_code varchar(96) not null,"
                + "title varchar(200) not null,"
                + "category_id bigint not null,"
                + "secret_level tinyint not null default 0,"
                + "retention_code varchar(32) not null default '',"
                + "retention_name varchar(100) not null default '',"
                + "archive_status varchar(16) not null default 'DRAFT',"
                + "archive_date date null,"
                + "retention_end_date date null,"
                + "location_id bigint null,"
                + "storage_media varchar(16) not null default '',"
                + "electronic_location varchar(500) not null default '',"
                + "archived_by varchar(64) not null default '',"
                + "archive_batch_id bigint null,"
                + "version int not null default 1,"
                + "dept_id bigint not null default 0,"
                + "create_by varchar(64) not null default '',"
                + "create_time datetime not null default current_timestamp,"
                + "update_by varchar(64) null,"
                + "update_time datetime null,"
                + "del_flag char(1) not null default '0',"
                + "primary key (archive_id),"
                + "unique key uk_arc_archive_code (archive_code)"
                + ") engine=InnoDB default charset=utf8mb4");
            st.execute("create table arc_appraisal_opinion ("
                + "opinion_id bigint not null auto_increment,"
                + "archive_id bigint not null,"
                + "archive_code varchar(96) not null default '',"
                + "title varchar(200) not null default '',"
                + "retention_name varchar(100) not null default '',"
                + "due_date date not null,"
                + "opinion_type varchar(32) not null,"
                + "basis varchar(500) not null,"
                + "registrar_id bigint not null,"
                + "registrar_name varchar(64) not null default '',"
                + "registered_at datetime not null default current_timestamp,"
                + "primary key (opinion_id),"
                + "unique key uk_arc_appraisal_due (archive_id, due_date)"
                + ") engine=InnoDB default charset=utf8mb4");
            st.execute("create table arc_destroy ("
                + "destroy_id bigint not null auto_increment,"
                + "destroy_no varchar(32) not null,"
                + "reason varchar(500) not null,"
                + "basis varchar(500) not null default '',"
                + "archive_count int not null default 0,"
                + "status varchar(16) not null default 'PENDING',"
                + "applicant_id bigint not null,"
                + "applicant_name varchar(64) not null default '',"
                + "apply_time datetime not null default current_timestamp,"
                + "first_approver_id bigint null,"
                + "first_approver_name varchar(64) not null default '',"
                + "first_approve_time datetime null,"
                + "first_opinion varchar(500) not null default '',"
                + "second_approver_id bigint null,"
                + "second_approver_name varchar(64) not null default '',"
                + "second_approve_time datetime null,"
                + "second_opinion varchar(500) not null default '',"
                + "reject_reason varchar(500) not null default '',"
                + "withdraw_reason varchar(500) not null default '',"
                + "executor_id bigint null,"
                + "executor_name varchar(64) not null default '',"
                + "execute_time datetime null,"
                + "execute_scope varchar(500) not null default '',"
                + "review_detail varchar(1000) not null default '',"
                + "dept_id bigint not null default 0,"
                + "version int not null default 1,"
                + "create_by varchar(64) null,"
                + "create_time datetime not null default current_timestamp,"
                + "update_by varchar(64) null,"
                + "update_time datetime null,"
                + "primary key (destroy_id),"
                + "unique key uk_arc_destroy_no (destroy_no)"
                + ") engine=InnoDB default charset=utf8mb4");
            st.execute("create table arc_destroy_item ("
                + "item_id bigint not null auto_increment,"
                + "destroy_id bigint not null,"
                + "archive_id bigint not null,"
                + "archive_code varchar(96) not null default '',"
                + "title varchar(200) not null default '',"
                + "category_id bigint null,"
                + "secret_level tinyint not null default 0,"
                + "retention_name varchar(100) not null default '',"
                + "retention_end_date date null,"
                + "archive_date date null,"
                + "opinion_id bigint null,"
                + "item_result varchar(16) not null default 'PENDING',"
                + "skip_reason varchar(500) not null default '',"
                + "primary key (item_id),"
                + "unique key uk_arc_destroy_item (destroy_id, archive_id)"
                + ") engine=InnoDB default charset=utf8mb4");
            st.execute("create table arc_retention_extend ("
                + "extend_id bigint not null auto_increment,"
                + "archive_id bigint not null,"
                + "archive_code varchar(96) not null default '',"
                + "title varchar(200) not null default '',"
                + "original_due_date date not null,"
                + "new_due_date date not null,"
                + "extend_years int not null,"
                + "reason varchar(500) not null,"
                + "status varchar(16) not null default 'PENDING',"
                + "applicant_id bigint not null,"
                + "applicant_name varchar(64) not null default '',"
                + "apply_time datetime not null default current_timestamp,"
                + "approver_id bigint null,"
                + "approver_name varchar(64) not null default '',"
                + "approve_time datetime null,"
                + "approve_opinion varchar(500) not null default '',"
                + "dept_id bigint not null default 0,"
                + "version int not null default 1,"
                + "create_by varchar(64) null,"
                + "create_time datetime not null default current_timestamp,"
                + "update_by varchar(64) null,"
                + "update_time datetime null,"
                + "primary key (extend_id),"
                + "unique key uk_arc_extend_pending (archive_id, original_due_date, status)"
                + ") engine=InnoDB default charset=utf8mb4");
            st.execute("create table arc_audit_event ("
                + "event_id bigint not null auto_increment,"
                + "archive_id bigint null,"
                + "archive_code varchar(96) null,"
                + "event_type varchar(32) not null,"
                + "actor_id bigint not null,"
                + "actor_name varchar(64) not null,"
                + "event_time datetime not null default current_timestamp,"
                + "detail varchar(500) not null default '',"
                + "primary key (event_id)"
                + ") engine=InnoDB default charset=utf8mb4");
        }
    }

    private static void seed(Connection conn) throws Exception {
        String sql = "insert into arc_archive(archive_id,archive_code,title,category_id,secret_level,"
            + "retention_code,retention_name,archive_status,archive_date,retention_end_date,dept_id,"
            + "create_by,del_flag) values(?,?,?,?,?,?,?,?,?,?,?,?,?)";
        // 101 可销毁；102 未到期；103 缺「建议申请销毁」意见；104 部门外；
        // 105/106 可延期；107 永久；108/109 可撤回/驳回
        add(conn, sql, 101, "ARCHIVED", "Y10", "10年", LocalDate.of(2026, 12, 1), 200, "Y10如约到期");
        add(conn, sql, 102, "ARCHIVED", "Y10", "10年", LocalDate.of(2027, 6, 1), 200, null);
        add(conn, sql, 103, "ARCHIVED", "Y10", "10年", LocalDate.of(2026, 12, 1), 200, null);
        add(conn, sql, 104, "ARCHIVED", "Y10", "10年", LocalDate.of(2026, 12, 1), 201, "Y10部门外");
        add(conn, sql, 105, "ARCHIVED", "Y10", "10年", LocalDate.of(2026, 12, 1), 200, null);
        add(conn, sql, 106, "ARCHIVED", "Y10", "10年", LocalDate.of(2026, 12, 1), 200, null);
        add(conn, sql, 107, "ARCHIVED", "PERMANENT", "永久", null, 200, null);
        add(conn, sql, 108, "ARCHIVED", "Y10", "10年", LocalDate.of(2026, 12, 1), 200, "Y10撤回用");
        add(conn, sql, 109, "ARCHIVED", "Y10", "10年", LocalDate.of(2026, 12, 1), 200, "Y10驳回用");
        try (PreparedStatement ps = conn.prepareStatement(
            "insert into arc_appraisal_opinion(archive_id,archive_code,title,due_date,opinion_type,basis,"
                + "registrar_id,registrar_name) values(?,?,?,?,?,?,?,?)")) {
            opinion(ps, 101, "2026-12-01", "SUGGEST_DESTROY");
            opinion(ps, 104, "2026-12-01", "SUGGEST_DESTROY");
            opinion(ps, 105, "2026-12-01", "SUGGEST_CONTINUE");
            opinion(ps, 108, "2026-12-01", "SUGGEST_DESTROY");
            opinion(ps, 109, "2026-12-01", "SUGGEST_DESTROY");
        }
    }

    private static void add(Connection conn, String sql, long id, String status, String code, String name,
                            LocalDate due, long dept, String opinionNote) throws Exception {
        String archiveCode = "QRS-DT-" + id;
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, id);
            ps.setString(2, archiveCode);
            ps.setString(3, "合成档案 " + id);
            ps.setLong(4, 10L);
            ps.setInt(5, 0);
            ps.setString(6, code);
            ps.setString(7, name);
            ps.setString(8, status);
            ps.setDate(9, java.sql.Date.valueOf(due == null ? LocalDate.of(2016, 1, 1) : due.minusYears(10)));
            if (due == null) ps.setNull(10, java.sql.Types.DATE);
            else ps.setDate(10, java.sql.Date.valueOf(due));
            ps.setLong(11, dept);
            ps.setString(12, "seed");
            ps.setString(13, "0");
            ps.executeUpdate();
        }
    }

    private static void opinion(PreparedStatement ps, long archiveId, String due, String type) throws Exception {
        ps.setLong(1, archiveId);
        ps.setString(2, "QRS-DT-" + archiveId);
        ps.setString(3, "合成档案 " + archiveId);
        ps.setDate(4, java.sql.Date.valueOf(LocalDate.parse(due)));
        ps.setString(5, type);
        ps.setString(6, "独立库验证依据");
        ps.setLong(7, 103L);
        ps.setString(8, "archivist");
        ps.executeUpdate();
    }
}
