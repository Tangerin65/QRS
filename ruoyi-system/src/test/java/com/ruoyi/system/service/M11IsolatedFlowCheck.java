package com.ruoyi.system.service;

import com.ruoyi.common.core.domain.entity.SysRole;
import com.ruoyi.common.core.domain.entity.SysUser;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.system.domain.AppraisalDue;
import com.ruoyi.system.domain.AppraisalOpinion;
import com.ruoyi.system.domain.AppraisalQuery;
import com.ruoyi.system.mapper.ArchiveAppraisalMapper;
import java.io.InputStream;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.Date;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLIntegrityConstraintViolationException;
import java.sql.Statement;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.datasource.unpooled.UnpooledDataSource;
import org.apache.ibatis.exceptions.PersistenceException;
import org.apache.ibatis.io.Resources;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSession;
import org.apache.ibatis.session.SqlSessionFactory;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.springframework.dao.DuplicateKeyException;

/**
 * M11 隔离库业务核对（一次性）：真实 MyBatis Mapper SQL + 独立 MySQL 8.4 测试库。
 *
 * 运行方式（不进常规 mvn test）：
 *   java -Dm11.it.url=jdbc:mysql://127.0.0.1:3307/m11_itest... \
 *        -cp <admin 依赖 + target/classes> com.ruoyi.system.service.M11IsolatedFlowCheck
 *
 * 只连接 -Dm11.it.url 指定的隔离库；不读不写 qrs 业务库，不启动后端。
 */
public final class M11IsolatedFlowCheck {
    private static final String URL = System.getProperty("m11.it.url",
        "jdbc:mysql://127.0.0.1:3307/m11_itest?useUnicode=true&characterEncoding=utf8"
            + "&useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=Asia/Shanghai");
    private static final Map<String, String> DICT = Map.of(
        "PERMANENT", "永久", "Y10", "10年", "Y5", "5年");
    private static final LocalDate TODAY = LocalDate.of(2026, 11, 29);
    private static final String DEPT_200 = " AND (a.dept_id = 200)";
    private static final String DEPT_201 = " AND (a.dept_id = 201)";
    private static int passed;

    private M11IsolatedFlowCheck() {}

    public static void main(String[] args) throws Exception {
        Class.forName("com.mysql.cj.jdbc.Driver");
        System.out.println("TARGET_URL=" + URL);
        try (Connection conn = DriverManager.getConnection(URL, "root", "")) {
            System.out.println("TARGET_DB=" + conn.getCatalog());
            prepareSchema(conn);
            seed(conn);

            ArchiveAppraisalService service = service();
            ArchiveAppraisalService.Scope admin = new ArchiveAppraisalService.Scope(true, List.of(), 99);
            ArchiveAppraisalService.Scope dept200Cat10 = new ArchiveAppraisalService.Scope(false, List.of(10L), 0);
            ArchiveAppraisalService.Scope dept201Cat10 = new ArchiveAppraisalService.Scope(false, List.of(10L), 0);
            ArchiveAppraisalService.Scope dept200Cat11 = new ArchiveAppraisalService.Scope(false, List.of(11L), 1);

            List<String> codes = service.fixedRetentionCodes();
            check("固定期限编码只保留可识别有限值 Y10", codes.equals(List.of("Y10")), codes.toString());

            List<String> adminTitles = codes(service.selectDue(query(null), admin, codes));
            check("管理员清单=到期且未登记的 3 条",
                adminTitles.equals(List.of("IT-001", "IT-008", "IT-007")), adminTitles.toString());
            check("永久档案不进入清单（即使有伪到期日）", !adminTitles.contains("IT-002"), "");
            check("未到期档案不进入清单", !adminTitles.contains("IT-003"), "");
            check("未知期限不进入清单", !adminTitles.contains("IT-004"), "");
            check("未归档档案不进入清单", !adminTitles.contains("IT-005"), "");
            check("软删档案不进入清单", !adminTitles.contains("IT-006"), "");

            check("本部门+分类+密级范围只看到 IT-001",
                codes(service.selectDue(query(DEPT_200), dept200Cat10, codes)).equals(List.of("IT-001")), "");
            check("部门外清单为空",
                service.selectDue(query(DEPT_201), dept201Cat10, codes).isEmpty(), "");
            check("切面判定全部数据权限时按分类+密级可见 IT-001",
                codes(service.selectDue(query(""), dept200Cat10, codes)).equals(List.of("IT-001")), "");
            check("自定义部门范围（sys_role_dept）可见 IT-001",
                codes(service.selectDue(query(
                    " AND (a.dept_id IN ( SELECT dept_id FROM sys_role_dept WHERE role_id = 100 ))"),
                    dept200Cat10, codes)).equals(List.of("IT-001")), "");
            check("部门及以下范围（sys_dept ancestors）可见本部门下级的 IT-007",
                codes(service.selectDue(query(
                    " AND (a.dept_id IN ( SELECT dept_id FROM sys_dept WHERE dept_id = 200 or find_in_set( 200 , ancestors ) ))"),
                    dept200Cat11, codes)).equals(List.of("IT-007")), "");

            ServiceException outOfCategory = expectThrows(ServiceException.class,
                () -> service.register(command(7, "SUGGEST_OPEN", "越权登记", DEPT_201),
                    102, "部门用户", dept201Cat10));
            check("越权分类登记被拒", outOfCategory.getMessage().contains("无权"), outOfCategory.getMessage());
            ServiceException secretDenied = expectThrows(ServiceException.class,
                () -> service.register(command(8, "SUGGEST_CONTINUE", "越权登记", DEPT_200),
                    102, "部门用户", dept200Cat10));
            check("超密级登记被拒", secretDenied.getMessage().contains("无权"), secretDenied.getMessage());
            long beforeDeny = count(conn, "select count(*) from arc_appraisal_opinion");
            ServiceException outsideDept = expectThrows(ServiceException.class,
                () -> service.register(command(1, "SUGGEST_CONTINUE", "部门外登记", DEPT_201),
                    102, "部门用户", dept201Cat10));
            check("部门外档案在重新取档案时被拒", outsideDept.getMessage().contains("不存在或已删除"),
                outsideDept.getMessage());
            check("部门外拒绝后无写入",
                count(conn, "select count(*) from arc_appraisal_opinion") == beforeDeny, "");

            ServiceException noScope = expectThrows(ServiceException.class,
                () -> service.selectDue(new AppraisalQuery(), dept200Cat10, codes));
            check("普通身份无部门范围时拒清单", noScope.getMessage().contains("数据范围无法确定"),
                noScope.getMessage());
            ServiceException noScopeReview = expectThrows(ServiceException.class,
                () -> service.selectOpinions(new AppraisalQuery(), dept200Cat10));
            check("普通身份无部门范围时拒回看", noScopeReview.getMessage().contains("数据范围无法确定"),
                noScopeReview.getMessage());
            ServiceException noScopeRegister = expectThrows(ServiceException.class,
                () -> service.register(new ArchiveAppraisalService.RegisterCommand(1, "SUGGEST_CONTINUE", "无范围"),
                    102, "部门用户", dept200Cat10));
            check("普通身份无部门范围时拒登记", noScopeRegister.getMessage().contains("数据范围无法确定"),
                noScopeRegister.getMessage());

            AppraisalQuery markerQuery = new AppraisalQuery();
            markerQuery.getParams().put(ArchiveAppraisalService.DATA_SCOPE_KEY, ArchiveAppraisalService.DATA_SCOPE_MARKER);
            check("切面未生效（标记仍在）时拒清单", expectThrows(ServiceException.class,
                () -> service.selectDue(markerQuery, dept200Cat10, codes))
                .getMessage().contains("数据范围无法确定"), "");

            check("角色无动作权限时按 a.dept_id=0 拒绝",
                service.selectDue(query(" AND (a.dept_id = 0)"), dept200Cat10, codes).isEmpty(), "");

            Map<String, Object> before = row(conn, 1);
            AppraisalOpinion opinion = service.register(
                command(1, "SUGGEST_CONTINUE", "  依据：同部门他人档案到期鉴定  ", DEPT_200),
                101, "孙立家", dept200Cat10);
            check("同分类同密级本部门他人档案可登记", opinion.getOpinionId() != null,
                String.valueOf(opinion.getOpinionId()));
            check("登记后保留当次到期日 2026-11-20",
                LocalDate.of(2026, 11, 20).equals(opinion.getDueDate()), String.valueOf(opinion.getDueDate()));
            check("意见标签=建议继续保存", "建议继续保存".equals(opinion.getOpinionLabel()), opinion.getOpinionLabel());
            check("依据去首尾空白并落库", "依据：同部门他人档案到期鉴定".equals(opinion.getBasis()), opinion.getBasis());
            check("登记人取登录身份", Long.valueOf(101).equals(opinion.getRegistrarId())
                && "孙立家".equals(opinion.getRegistrarName()), opinion.getRegistrarName());
            check("登记时间由服务端产生",
                opinion.getRegisteredAtText() != null
                    && opinion.getRegisteredAtText().matches("\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}:\\d{2}"),
                opinion.getRegisteredAtText());
            check("只产生一条意见", count(conn,
                "select count(*) from arc_appraisal_opinion where archive_id=1 and due_date='2026-11-20'") == 1, "");

            List<AppraisalOpinion> adminOpinions = service.selectOpinions(query(null), admin);
            check("管理员回看 1 条意见", adminOpinions.size() == 1, String.valueOf(adminOpinions.size()));
            check("本部门回看 1 条意见", service.selectOpinions(query(DEPT_200), dept200Cat10).size() == 1, "");
            check("部门外回看不可见", service.selectOpinions(query(DEPT_201), dept201Cat10).isEmpty(), "");
            AppraisalOpinion seen = adminOpinions.get(0);
            check("回看含意见/依据/登记人/时间",
                "建议继续保存".equals(seen.getOpinionLabel())
                    && "依据：同部门他人档案到期鉴定".equals(seen.getBasis())
                    && "孙立家".equals(seen.getRegistrarName())
                    && seen.getRegisteredAtText() != null,
                seen.getOpinionLabel() + "|" + seen.getRegistrarName());

            List<String> afterTitles = codes(service.selectDue(query(null), admin, codes));
            check("登记后退出待鉴定清单", !afterTitles.contains("IT-001"), afterTitles.toString());
            check("其余到期档案仍保留", afterTitles.equals(List.of("IT-008", "IT-007")), afterTitles.toString());
            check("本部门清单也被本次意见排除",
                service.selectDue(query(DEPT_200), dept200Cat10, codes).isEmpty(), "");

            ServiceException duplicate = expectThrows(ServiceException.class,
                () -> service.register(command(1, "SUGGEST_OPEN", "重复登记", DEPT_200),
                    101, "孙立家", dept200Cat10));
            check("重复登记被拒", duplicate.getMessage().contains("已登记"), duplicate.getMessage());
            check("重复后仍只有一条", count(conn,
                "select count(*) from arc_appraisal_opinion where archive_id=1 and due_date='2026-11-20'") == 1, "");

            Map<String, Object> after = row(conn, 1);
            check("登记未改档案状态/期限/归属", before.equals(after), diff(before, after));

            try (PreparedStatement ps = conn.prepareStatement(
                "insert into arc_appraisal_opinion(archive_id,archive_code,title,retention_name,due_date,"
                    + "opinion_type,basis,registrar_id,registrar_name) values(1,'X','X','10年','2026-11-20',"
                    + "'SUGGEST_OPEN','DB 唯一键复核',101,'test')")) {
                ps.executeUpdate();
                check("数据库唯一键拦截重复", false, "第二行插入成功");
            } catch (SQLIntegrityConstraintViolationException e) {
                check("数据库唯一键拦截重复", true, "");
            }

            service.register(command(7, "SUGGEST_OPEN", "本部门下级档案登记", DEPT_201),
                102, "部门用户", dept200Cat11);
            check("同部门范围内可登记今天到期的 IT-007", count(conn,
                "select count(*) from arc_appraisal_opinion where archive_id=7 and due_date='2026-11-29'") == 1, "");
            check("登记 IT-007 后管理员清单只剩 IT-008",
                codes(service.selectDue(query(null), admin, codes)).equals(List.of("IT-008")), "");

            checkControllerAuthorization();
            checkAspectFragments();
        }
        System.out.println("SUMMARY passed=" + passed);
    }

    private static ArchiveAppraisalService service() throws Exception {
        UnpooledDataSource dataSource = new UnpooledDataSource("com.mysql.cj.jdbc.Driver", URL, "root", "");
        Environment environment = new Environment("m11-it", new JdbcTransactionFactory(), dataSource);
        Configuration configuration = new Configuration(environment);
        try (InputStream input = Resources.getResourceAsStream("mapper/system/ArchiveAppraisalMapper.xml")) {
            Objects.requireNonNull(input, "mapper xml not found on classpath");
            new XMLMapperBuilder(input, configuration, "mapper/system/ArchiveAppraisalMapper.xml",
                configuration.getSqlFragments()).parse();
        }
        SqlSessionFactory factory = new SqlSessionFactoryBuilder().build(configuration);
        ArchiveArchivingService archiving = new ArchiveArchivingService(null, null, null, null, null) {
            @Override
            public Map<String, String> retentionDict() {
                return DICT;
            }
        };
        return new ArchiveAppraisalService(sessionMapper(factory), archiving) {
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

    private static AppraisalQuery query(String dataScope) {
        AppraisalQuery query = new AppraisalQuery();
        if (dataScope != null) query.getParams().put(ArchiveAppraisalService.DATA_SCOPE_KEY, dataScope);
        return query;
    }

    private static ArchiveAppraisalService.RegisterCommand command(long id, String type, String basis, String dataScope) {
        ArchiveAppraisalService.RegisterCommand command =
            new ArchiveAppraisalService.RegisterCommand(id, type, basis);
        if (dataScope != null) command.getParams().put(ArchiveAppraisalService.DATA_SCOPE_KEY, dataScope);
        return command;
    }

    /** 每次调用独立会话；insert 提交，唯一键异常翻译成 Spring 的 DuplicateKeyException。 */
    private static ArchiveAppraisalMapper sessionMapper(SqlSessionFactory factory) {
        return (ArchiveAppraisalMapper) Proxy.newProxyInstance(
            ArchiveAppraisalMapper.class.getClassLoader(),
            new Class<?>[] {ArchiveAppraisalMapper.class},
            (proxy, method, args) -> {
                try (SqlSession session = factory.openSession()) {
                    try {
                        Object result = method.invoke(session.getMapper(ArchiveAppraisalMapper.class), args);
                        if (method.getName().startsWith("insert")) session.commit();
                        return result;
                    } catch (InvocationTargetException e) {
                        Throwable cause = e.getCause();
                        if (cause instanceof PersistenceException && cause.getCause() instanceof SQLIntegrityConstraintViolationException) {
                            throw new DuplicateKeyException("unique key", cause);
                        }
                        throw cause;
                    }
                }
            });
    }

    private static void prepareSchema(Connection conn) throws Exception {
        try (Statement st = conn.createStatement()) {
            st.execute("drop table if exists arc_appraisal_opinion");
            st.execute("drop table if exists arc_archive");
            st.execute("drop table if exists sys_role_dept");
            st.execute("drop table if exists sys_dept");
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
                + "dept_id bigint not null default 0,"
                + "create_by varchar(64) not null default '',"
                + "del_flag char(1) not null default '0',"
                + "primary key (archive_id)"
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
                + "unique key uk_arc_appraisal_due (archive_id, due_date),"
                + "key idx_arc_appraisal_registrar (registrar_id, registered_at),"
                + "key idx_arc_appraisal_type_time (opinion_type, registered_at)"
                + ") engine=InnoDB default charset=utf8mb4");
            st.execute("create table sys_role_dept (role_id bigint not null, dept_id bigint not null)");
            st.execute("create table sys_dept (dept_id bigint not null primary key, ancestors varchar(255) not null)");
            st.execute("insert into sys_role_dept(role_id,dept_id) values(100,200),(101,201)");
            st.execute("insert into sys_dept(dept_id,ancestors) values(200,'0'),(201,'0,200'),(202,'0,200,201')");
        }
    }

    private static void seed(Connection conn) throws Exception {
        String sql = "insert into arc_archive(archive_id,archive_code,title,category_id,secret_level,"
            + "retention_code,retention_name,archive_status,archive_date,retention_end_date,dept_id,create_by,del_flag)"
            + " values(?,?,?,?,?,?,?,?,?,?,?,?,?)";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            add(ps, 1, "IT-001", "到期可鉴定", 10, 0, "Y10", "10年", "ARCHIVED", "2026-11-19", "2026-11-20", 200, "other_user", "0");
            add(ps, 2, "IT-002", "永久带伪到期日", 10, 0, "PERMANENT", "永久", "ARCHIVED", "2026-11-19", "2026-11-20", 200, "other_user", "0");
            add(ps, 3, "IT-003", "未到期", 10, 0, "Y10", "10年", "ARCHIVED", "2026-11-19", "2026-12-30", 200, "other_user", "0");
            add(ps, 4, "IT-004", "未知期限", 10, 0, "X99", "长期", "ARCHIVED", "2026-11-19", "2026-11-20", 200, "other_user", "0");
            add(ps, 5, "IT-005", "未归档", 10, 0, "Y10", "10年", "SUBMITTED", null, "2026-11-20", 200, "other_user", "0");
            add(ps, 6, "IT-006", "软删", 10, 0, "Y10", "10年", "ARCHIVED", "2026-11-19", "2026-11-20", 200, "other_user", "1");
            add(ps, 7, "IT-007", "今天到期他部门", 11, 1, "Y10", "10年", "ARCHIVED", "2026-11-19", "2026-11-29", 201, "boss", "0");
            add(ps, 8, "IT-008", "超密级", 10, 2, "Y10", "10年", "ARCHIVED", "2026-11-19", "2026-11-20", 200, "other_user", "0");
            ps.executeBatch();
        }
    }

    private static void add(PreparedStatement ps, long id, String code, String title, long category, int secret,
                            String retentionCode, String retentionName, String status, String archiveDate,
                            String endDate, long dept, String createBy, String delFlag) throws Exception {
        ps.setLong(1, id);
        ps.setString(2, code);
        ps.setString(3, title);
        ps.setLong(4, category);
        ps.setInt(5, secret);
        ps.setString(6, retentionCode);
        ps.setString(7, retentionName);
        ps.setString(8, status);
        ps.setDate(9, archiveDate == null ? null : Date.valueOf(archiveDate));
        ps.setDate(10, endDate == null ? null : Date.valueOf(endDate));
        ps.setLong(11, dept);
        ps.setString(12, createBy);
        ps.setString(13, delFlag);
        ps.addBatch();
    }

    /**
     * 直接调用若依既有 DataScopeAspect.dataScopeFilter，核对部门片段与动作权限匹配，
     * 证明用的是现有机制而不是另写的部门判断。
     */
    private static void checkAspectFragments() {
        try {
            Class<?> aspect = Class.forName("com.ruoyi.framework.aspectj.DataScopeAspect");
            Class<?> joinPointType = Class.forName("org.aspectj.lang.JoinPoint");
            Method filter = Arrays.stream(aspect.getMethods())
                .filter(method -> method.getName().equals("dataScopeFilter") && method.getParameterCount() == 7)
                .findFirst().orElseThrow();

            check("切面：本部门片段", aspectScope(filter, joinPointType, "3").contains("a.dept_id = 200"), "");
            String child = aspectScope(filter, joinPointType, "4");
            check("切面：本部门及以下片段", child.contains("sys_dept") && child.contains("find_in_set"), child);
            String custom = aspectScope(filter, joinPointType, "2");
            check("切面：自定义部门片段", custom.contains("sys_role_dept") && custom.contains("role_id = 106"), custom);
            Object all = aspectScope(filter, joinPointType, "1");
            check("切面：全部数据权限不拼部门条件", all == null || all.toString().isEmpty(), String.valueOf(all));
            check("切面：无动作权限时拒绝", aspectScopeNoPermission(filter, joinPointType).contains("a.dept_id = 0"), "");
        } catch (ClassNotFoundException e) {
            System.out.println("NOTE DataScopeAspect 不在运行时 classpath，跳过切面片段核对");
        } catch (Exception e) {
            throw new IllegalStateException("切面片段核对失败", e);
        }
    }

    private static String aspectScope(Method filter, Class<?> joinPointType, String dataScope) throws Exception {
        AppraisalQuery query = new AppraisalQuery();
        query.getParams().put(ArchiveAppraisalService.DATA_SCOPE_KEY, "");
        SysUser user = aspectUser();
        user.getRoles().get(0).setDataScope(dataScope);
        filter.invoke(null, joinPoint(joinPointType, query), user, "", "a", "user_id", "dept_id",
            "archiveAppraisalQuery");
        Object value = query.getParams().get(ArchiveAppraisalService.DATA_SCOPE_KEY);
        return value == null ? "" : value.toString();
    }

    private static String aspectScopeNoPermission(Method filter, Class<?> joinPointType) throws Exception {
        AppraisalQuery query = new AppraisalQuery();
        query.getParams().put(ArchiveAppraisalService.DATA_SCOPE_KEY, "");
        SysUser user = aspectUser();
        user.getRoles().get(0).setDataScope("3");
        filter.invoke(null, joinPoint(joinPointType, query), user, "", "a", "user_id", "dept_id",
            "archiveAppraisalQueryManage");
        Object value = query.getParams().get(ArchiveAppraisalService.DATA_SCOPE_KEY);
        return value == null ? "" : value.toString();
    }

    private static SysUser aspectUser() {
        SysRole role = new SysRole();
        role.setRoleId(106L);
        role.setStatus("0");
        role.setDataScope("3");
        role.setPermissions(Set.of("archiveAppraisalQuery"));
        SysUser user = new SysUser();
        user.setUserId(101L);
        user.setDeptId(200L);
        user.setRoles(new ArrayList<>(List.of(role)));
        return user;
    }

    private static Object joinPoint(Class<?> joinPointType, Object targetArgument) {
        return Proxy.newProxyInstance(joinPointType.getClassLoader(), new Class<?>[] {joinPointType},
            (proxy, method, args) -> method.getName().equals("getArgs") ? new Object[] {targetArgument} : null);
    }

    private static void checkControllerAuthorization() {
        String className = "com.ruoyi.web.controller.archive.ArchiveAppraisalController";
        try {
            Class<?> controller = Class.forName(className);
            check("Controller 页面查询权限", hasAnnotation(controller, "page",
                "org.apache.shiro.authz.annotation.RequiresPermissions", "archiveAppraisalQuery"), "");
            check("Controller 清单查询权限", hasAnnotation(controller, "dueList",
                "org.apache.shiro.authz.annotation.RequiresPermissions", "archiveAppraisalQuery"), "");
            check("Controller 回看查询权限", hasAnnotation(controller, "opinionList",
                "org.apache.shiro.authz.annotation.RequiresPermissions", "archiveAppraisalQuery"), "");
            check("Controller 登记动作权限", hasAnnotation(controller, "register",
                "org.apache.shiro.authz.annotation.RequiresPermissions", "archiveAppraisalRegister"), "");
            check("页面映射 GET /appraisal", hasAnnotation(controller, "page",
                "org.springframework.web.bind.annotation.GetMapping", "/appraisal"), "");
            check("登记映射 POST /appraisal/opinion", hasAnnotation(controller, "register",
                "org.springframework.web.bind.annotation.PostMapping", "/appraisal/opinion"), "");
        } catch (ClassNotFoundException e) {
            System.out.println("NOTE Controller 不在运行时 classpath，跳过权限注解核对");
        } catch (Exception e) {
            throw new IllegalStateException("权限注解核对失败", e);
        }
    }

    private static boolean hasAnnotation(Class<?> type, String methodName, String annotationName,
                                         String expected) throws Exception {
        Method method = Arrays.stream(type.getDeclaredMethods())
            .filter(candidate -> candidate.getName().equals(methodName))
            .findFirst().orElseThrow(() -> new IllegalStateException("缺少方法 " + methodName));
        for (java.lang.annotation.Annotation annotation : method.getAnnotations()) {
            if (!annotation.annotationType().getName().equals(annotationName)) continue;
            Object value = annotation.annotationType().getMethod("value").invoke(annotation);
            if (value instanceof String[] values) return Arrays.asList(values).contains(expected);
            if (value instanceof String text) return text.equals(expected);
        }
        return false;
    }

    private static List<String> codes(List<AppraisalDue> rows) {
        return rows.stream().map(AppraisalDue::getArchiveCode).collect(Collectors.toList());
    }

    private static Map<String, Object> row(Connection conn, long archiveId) throws Exception {
        try (PreparedStatement ps = conn.prepareStatement("select * from arc_archive where archive_id=?")) {
            ps.setLong(1, archiveId);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) return Map.of();
                ResultSetMetaData meta = rs.getMetaData();
                Map<String, Object> row = new LinkedHashMap<>();
                for (int i = 1; i <= meta.getColumnCount(); i++) {
                    row.put(meta.getColumnLabel(i), rs.getObject(i));
                }
                return row;
            }
        }
    }

    private static String diff(Map<String, Object> before, Map<String, Object> after) {
        List<String> changed = new ArrayList<>();
        for (String key : before.keySet()) {
            if (!Objects.equals(before.get(key), after.get(key))) {
                changed.add(key + ":" + before.get(key) + "->" + after.get(key));
            }
        }
        return changed.toString();
    }

    private static long count(Connection conn, String sql) throws Exception {
        try (Statement st = conn.createStatement(); ResultSet rs = st.executeQuery(sql)) {
            rs.next();
            return rs.getLong(1);
        }
    }

    private static <T extends Throwable> T expectThrows(Class<T> type, Runnable action) {
        try {
            action.run();
        } catch (Throwable error) {
            if (type.isInstance(error)) return type.cast(error);
            throw new IllegalStateException("异常类型不符: " + error, error);
        }
        throw new AssertionError("期望抛出 " + type.getSimpleName());
    }

    private static void check(String name, boolean ok, String detail) {
        if (!ok) throw new AssertionError("FAIL " + name + (detail.isBlank() ? "" : " | " + detail));
        passed++;
        System.out.println("PASS " + name);
    }
}
