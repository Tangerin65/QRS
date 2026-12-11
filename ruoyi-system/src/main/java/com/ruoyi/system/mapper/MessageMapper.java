package com.ruoyi.system.mapper;

import com.ruoyi.system.domain.BizMessage;
import com.ruoyi.system.domain.BizNotice;
import com.ruoyi.system.domain.BizTodo;
import com.ruoyi.system.domain.MessageQuery;
import java.util.List;
import org.apache.ibatis.annotations.Param;

/** M16 待办、消息、公告数据访问。 */
public interface MessageMapper {

    int insertTodoIgnore(BizTodo todo);

    List<BizTodo> selectTodoList(MessageQuery query);

    BizTodo selectTodoById(@Param("todoId") long todoId);

    int finishTodo(@Param("todoId") long todoId, @Param("ownerId") long ownerId, @Param("operator") String operator);

    int cancelTodoByBusinessKey(@Param("businessKey") String businessKey, @Param("operator") String operator);

    int countPendingTodo(@Param("ownerId") long ownerId);

    int countPendingByType(@Param("ownerId") long ownerId, @Param("todoType") String todoType);

    List<Long> selectUserIdsByPerm(@Param("perm") String perm);

    int insertMessageIgnore(BizMessage message);

    List<BizMessage> selectMessageList(MessageQuery query);

    BizMessage selectMessageById(@Param("messageId") long messageId);

    int markAllRead(@Param("ownerId") long ownerId);

    int insertAudit(@Param("archiveId") Long archiveId, @Param("archiveCode") String archiveCode,
                     @Param("eventType") String eventType, @Param("actorId") long actorId,
                     @Param("actorName") String actorName, @Param("detail") String detail);

    int markMessageRead(@Param("messageId") long messageId, @Param("ownerId") long ownerId);

    int countUnread(@Param("ownerId") long ownerId);

    int insertNotice(BizNotice notice);

    int updateNotice(BizNotice notice);

    int updateNoticeStatus(@Param("noticeId") long noticeId, @Param("status") String status,
                           @Param("operator") String operator);

    BizNotice selectNoticeById(@Param("noticeId") long noticeId);

    List<BizNotice> selectNoticeList(MessageQuery query);

    List<BizNotice> selectPublishedNotices();
}
