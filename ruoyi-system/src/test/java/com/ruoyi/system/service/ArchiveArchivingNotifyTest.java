package com.ruoyi.system.service;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ruoyi.system.domain.BizMessage;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * M10 归档/退回站内通知单测：收件口径、跳转链接、异常隔离。
 * 不连库：假 JdbcTemplate 只回答通知用到的查询，消息服务用动态代理记录调用。
 */
class ArchiveArchivingNotifyTest {

    /** 记录执行过的 SQL；按 M16 的收件口径返回收件人（提交人排除在 SQL 里）。 */
    static class FakeJdbc extends JdbcTemplate {
        final List<String> statements = new ArrayList<>();
        List<Long> handlerIds = List.of(101L, 103L);
        String creator = "archivist";
        List<Long> creatorIds = List.of(103L);
        Object actorArg;

        @Override
        public <T> List<T> queryForList(String sql, Class<T> elementType, Object... args) {
            statements.add(sql);
            if (sql.contains("m.perms='archiveArchivingQuery'")) {
                actorArg = args.length == 0 ? null : args[0];
                long actor = args.length == 0 ? -1L : ((Number) args[0]).longValue();
                return handlerIds.stream().filter(id -> id != actor).map(elementType::cast).toList();
            }
            if (sql.contains("login_name=?")) {
                return creatorIds.stream().map(elementType::cast).toList();
            }
            if (sql.contains("user_name=?")) {
                throw new AssertionError("退回通知必须按 login_name 反查，不能按 user_name");
            }
            throw new IllegalStateException("单测未覆盖的查询：" + sql);
        }

        @Override
        public <T> T queryForObject(String sql, Class<T> requiredType, Object... args) {
            statements.add(sql);
            if (sql.contains("select create_by from arc_archive")) {
                return requiredType.cast(creator);
            }
            throw new IllegalStateException("单测未覆盖的查询：" + sql);
        }
    }

    /** 记录站内消息；failing=true 时模拟消息库故障。 */
    private static IMessageCenterService messageService(List<BizMessage> sent, boolean failing) {
        return (IMessageCenterService) Proxy.newProxyInstance(
            ArchiveArchivingNotifyTest.class.getClassLoader(),
            new Class<?>[]{IMessageCenterService.class},
            (proxy, method, args) -> {
                if ("sendMessage".equals(method.getName())) {
                    if (failing) throw new IllegalStateException("模拟消息库故障");
                    sent.add((BizMessage) args[0]);
                    return 1;
                }
                if ("notifyMessageByPermission".equals(method.getName())) {
                    throw new AssertionError("M10 提交通知不应再按权限批量发消息（无法排除提交人）");
                }
                throw new UnsupportedOperationException(method.getName());
            });
    }

    private static ArchiveArchivingService service(FakeJdbc jdbc, IMessageCenterService messages) {
        ArchiveArchivingService svc = new ArchiveArchivingService(jdbc, null, null, null, null);
        svc.setMessageCenter(messages);
        return svc;
    }

    @Test
    @DisplayName("提交通知发给归档办理人（archiveArchivingQuery），按 actorId 排除提交人自己")
    void submitNotifiesHandlersExceptActor() {
        FakeJdbc jdbc = new FakeJdbc();
        List<BizMessage> sent = new ArrayList<>();

        service(jdbc, messageService(sent, false)).notifySubmit(7L, "BN20261211", 2, 103L);

        assertEquals(List.of(101L), sent.stream().map(BizMessage::getOwnerId).toList(),
            "只通知其他办理人，提交人自己（103）不收");
        assertTrue(jdbc.statements.get(0).contains("m.perms='archiveArchivingQuery'"), "收件口径应为归档办理权限");
        assertTrue(jdbc.statements.get(0).contains("u.user_id<>?"), "SQL 必须排除提交人");
        assertEquals(103L, ((Number) jdbc.actorArg).longValue());
    }

    @Test
    @DisplayName("提交通知使用归档页真实路由 /records/archiving，幂等键按批次")
    void submitMessageUsesArchivingRoute() {
        FakeJdbc jdbc = new FakeJdbc();
        List<BizMessage> sent = new ArrayList<>();

        service(jdbc, messageService(sent, false)).notifySubmit(7L, "BN20261211", 2, 999L);

        BizMessage message = sent.get(0);
        assertEquals("/records/archiving", message.getLinkUrl());
        assertEquals("archive:submit:7", message.getBusinessKey());
        assertEquals("ARCHIVE", message.getMessageType());
        assertEquals("7", message.getBusinessId());
        assertTrue(message.getContent().contains("2 件档案"), message.getContent());
    }

    @Test
    @DisplayName("提交通知在 ok<=0 或消息服务缺失时不发送")
    void submitSkipsWhenNothingArchived() {
        FakeJdbc jdbc = new FakeJdbc();
        List<BizMessage> sent = new ArrayList<>();

        service(jdbc, messageService(sent, false)).notifySubmit(7L, "BN20261211", 0, 103L);
        service(jdbc, null).notifySubmit(7L, "BN20261211", 2, 103L);

        assertTrue(sent.isEmpty());
        assertTrue(jdbc.statements.isEmpty());
    }

    @Test
    @DisplayName("退回通知按 login_name 反查创建人，链接回登记页")
    void returnNotifiesCreatorByLoginName() {
        FakeJdbc jdbc = new FakeJdbc();
        List<BizMessage> sent = new ArrayList<>();

        service(jdbc, messageService(sent, false)).notifyReturn(12L, "关于××的通知", "缺附件", "admin");

        assertEquals(List.of(103L), sent.stream().map(BizMessage::getOwnerId).toList());
        assertEquals("/records/register", sent.get(0).getLinkUrl());
        assertEquals("archive:return:12:" + "缺附件".hashCode(), sent.get(0).getBusinessKey());
        assertTrue(jdbc.statements.stream().anyMatch(sql -> sql.contains("login_name=?")), "必须按登录名反查");
        assertFalse(jdbc.statements.stream().anyMatch(sql -> sql.contains("user_name=?")), "不能按显示名反查");
    }

    @Test
    @DisplayName("退回人就是创建人时不给自己发；创建人为空也不发")
    void returnSkipsSelfAndBlankCreator() {
        FakeJdbc self = new FakeJdbc();
        self.creator = "admin";
        List<BizMessage> sent = new ArrayList<>();
        service(self, messageService(sent, false)).notifyReturn(12L, "T", "R", "admin");

        FakeJdbc blank = new FakeJdbc();
        blank.creator = "  ";
        service(blank, messageService(sent, false)).notifyReturn(12L, "T", "R", "admin");

        assertTrue(sent.isEmpty());
    }

    @Test
    @DisplayName("通知失败不得冒泡影响归档/退回事务")
    void notificationFailureIsSwallowed() {
        FakeJdbc jdbc = new FakeJdbc();
        IMessageCenterService broken = messageService(new ArrayList<>(), true);
        ArchiveArchivingService svc = service(jdbc, broken);

        assertDoesNotThrow(() -> svc.notifySubmit(7L, "BN20261211", 1, 103L));
        assertDoesNotThrow(() -> svc.notifyReturn(12L, "T", "R", "admin"));
    }
}
