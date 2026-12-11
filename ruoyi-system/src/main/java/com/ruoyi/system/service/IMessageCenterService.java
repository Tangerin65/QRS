package com.ruoyi.system.service;

import com.ruoyi.system.domain.BizMessage;
import com.ruoyi.system.domain.BizNotice;
import com.ruoyi.system.domain.BizTodo;
import com.ruoyi.system.domain.MessageQuery;
import java.util.List;

/** M16 待办、消息、公告服务。 */
public interface IMessageCenterService {

    /** 创建待办；按 (owner, businessKey) 幂等。 */
    int createTodo(BizTodo todo);

    /** 给拥有指定权限点的用户批量创建待办（如借阅审批人）。 */
    int notifyByPermission(String perm, BizTodo template);

    void finishTodo(long todoId, long ownerId, String operator);

    void cancelTodo(String businessKey, String operator);

    List<BizTodo> selectTodos(MessageQuery query);

    int pendingCount(long ownerId);

    /** 给拥有指定权限点的用户批量发消息。 */
    int notifyMessageByPermission(String perm, BizMessage template);

    /** 发送站内消息；按 (owner, businessKey) 幂等。 */
    int sendMessage(BizMessage message);

    List<BizMessage> selectMessages(MessageQuery query);

    void readMessage(long messageId, long ownerId);

    int readAll(long ownerId);

    int unreadCount(long ownerId);

    int saveNotice(BizNotice notice, String operator, boolean publish);

    void changeNoticeStatus(long noticeId, String status, String operator);

    List<BizNotice> selectNotices(MessageQuery query);

    BizNotice selectNotice(long noticeId);

    BizTodo selectTodo(long todoId);

    BizMessage selectMessage(long messageId);

    int pendingCountByType(long ownerId, String todoType);

    /** 当前用户可见的已发布公告：全部 / 本部门 / 本角色。 */
    List<BizNotice> visibleNotices(Long deptId, List<Long> roleIds);

    List<BizNotice> publishedNotices();

    void auditNotice(long noticeId, String title, String eventType, long actorId, String actorName, String detail);
}
