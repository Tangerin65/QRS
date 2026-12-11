package com.ruoyi.system.service.impl;

import com.github.pagehelper.PageHelper;
import com.ruoyi.common.exception.ArchiveBizException;
import com.ruoyi.system.domain.BizMessage;
import com.ruoyi.system.domain.BizNotice;
import com.ruoyi.system.domain.BizTodo;
import com.ruoyi.system.domain.MessageQuery;
import com.ruoyi.system.mapper.MessageMapper;
import com.ruoyi.system.service.IMessageCenterService;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** M16 待办、消息、公告实现。 */
@Service
public class MessageCenterServiceImpl implements IMessageCenterService {

    private final MessageMapper mapper;

    public MessageCenterServiceImpl(MessageMapper mapper) {
        this.mapper = mapper;
    }

    @Override
    @Transactional
    public int createTodo(BizTodo todo) {
        if (todo.getOwnerId() == null) throw new ArchiveBizException(1001, "待办所属用户不能为空");
        if (todo.getBusinessKey() == null || todo.getBusinessKey().isBlank()) {
            throw new ArchiveBizException(1001, "待办业务键不能为空");
        }
        if (todo.getTodoType() == null) todo.setTodoType("SYSTEM");
        return mapper.insertTodoIgnore(todo);
    }

    @Override
    @Transactional
    public int notifyByPermission(String perm, BizTodo template) {
        List<Long> userIds = mapper.selectUserIdsByPerm(perm);
        int count = 0;
        for (Long userId : userIds) {
            BizTodo todo = copy(template);
            todo.setOwnerId(userId);
            count += createTodo(todo);
        }
        return count;
    }

    @Override
    @Transactional
    public void finishTodo(long todoId, long ownerId, String operator) {
        if (mapper.finishTodo(todoId, ownerId, operator) == 0) {
            throw new ArchiveBizException(4002, "待办不存在、已办结或不属于当前用户");
        }
    }

    @Override
    @Transactional
    public void cancelTodo(String businessKey, String operator) {
        if (businessKey != null && !businessKey.isBlank()) {
            mapper.cancelTodoByBusinessKey(businessKey, operator);
        }
    }

    @Override
    public List<BizTodo> selectTodos(MessageQuery query) {
        PageHelper.startPage(query.getPageNum() == null ? 1 : query.getPageNum(),
                query.getPageSize() == null ? 10 : query.getPageSize());
        return mapper.selectTodoList(query);
    }

    @Override
    public int pendingCount(long ownerId) {
        return mapper.countPendingTodo(ownerId);
    }

    @Override
    @Transactional
    public int sendMessage(BizMessage message) {
        if (message.getOwnerId() == null) throw new ArchiveBizException(1001, "消息接收人不能为空");
        if (message.getBusinessKey() == null || message.getBusinessKey().isBlank()) {
            throw new ArchiveBizException(1001, "消息业务键不能为空");
        }
        if (message.getMessageType() == null) message.setMessageType("SYSTEM");
        return mapper.insertMessageIgnore(message);
    }

    @Override
    @Transactional
    public int notifyMessageByPermission(String perm, BizMessage template) {
        List<Long> userIds = mapper.selectUserIdsByPerm(perm);
        int count = 0;
        for (Long userId : userIds) {
            BizMessage message = copyMessage(template);
            message.setOwnerId(userId);
            count += sendMessage(message);
        }
        return count;
    }

    @Override
    public List<BizMessage> selectMessages(MessageQuery query) {
        PageHelper.startPage(query.getPageNum() == null ? 1 : query.getPageNum(),
                query.getPageSize() == null ? 10 : query.getPageSize());
        return mapper.selectMessageList(query);
    }

    @Override
    @Transactional
    public void readMessage(long messageId, long ownerId) {
        BizMessage message = mapper.selectMessageById(messageId);
        if (message == null || message.getOwnerId() == null || message.getOwnerId() != ownerId) {
            throw new ArchiveBizException(3003, "无权查看他人消息");
        }
        mapper.markMessageRead(messageId, ownerId);
    }

    @Override
    public int readAll(long ownerId) {
        return mapper.markAllRead(ownerId);
    }

    @Override
    public int unreadCount(long ownerId) {
        return mapper.countUnread(ownerId);
    }

    @Override
    @Transactional
    public int saveNotice(BizNotice notice, String operator, boolean publish) {
        if (notice.getNoticeTitle() == null || notice.getNoticeTitle().isBlank()) {
            throw new ArchiveBizException(1001, "公告标题不能为空");
        }
        if (notice.getNoticeId() == null) {
            notice.setCreateBy(operator);
            notice.setNoticeStatus(publish ? "PUBLISHED" : "DRAFT");
            return mapper.insertNotice(notice);
        }
        BizNotice exists = mapper.selectNoticeById(notice.getNoticeId());
        if (exists == null) throw new ArchiveBizException(4002, "公告不存在");
        if ("WITHDRAWN".equals(exists.getNoticeStatus())) {
            throw new ArchiveBizException(4002, "已撤回公告不能修改");
        }
        int rows = mapper.updateNotice(notice);
        if (publish) mapper.updateNoticeStatus(notice.getNoticeId(), "PUBLISHED", operator);
        return rows;
    }

    @Override
    @Transactional
    public void changeNoticeStatus(long noticeId, String status, String operator) {
        if (!"PUBLISHED".equals(status) && !"WITHDRAWN".equals(status)) {
            throw new ArchiveBizException(1001, "公告状态只能是 PUBLISHED 或 WITHDRAWN");
        }
        BizNotice exists = mapper.selectNoticeById(noticeId);
        if (exists == null) throw new ArchiveBizException(4002, "公告不存在");
        mapper.updateNoticeStatus(noticeId, status, operator);
    }

    @Override
    public List<BizNotice> selectNotices(MessageQuery query) {
        PageHelper.startPage(query.getPageNum() == null ? 1 : query.getPageNum(),
                query.getPageSize() == null ? 10 : query.getPageSize());
        return mapper.selectNoticeList(query);
    }

    @Override
    public BizNotice selectNotice(long noticeId) {
        BizNotice notice = mapper.selectNoticeById(noticeId);
        if (notice == null) throw new ArchiveBizException(4002, "公告不存在");
        return notice;
    }

    @Override
    public BizTodo selectTodo(long todoId) {
        BizTodo todo = mapper.selectTodoById(todoId);
        if (todo == null) throw new ArchiveBizException(4002, "待办不存在");
        return todo;
    }

    @Override
    public BizMessage selectMessage(long messageId) {
        BizMessage message = mapper.selectMessageById(messageId);
        if (message == null) throw new ArchiveBizException(4002, "消息不存在");
        return message;
    }

    @Override
    public int pendingCountByType(long ownerId, String todoType) {
        return mapper.countPendingByType(ownerId, todoType);
    }

    @Override
    public List<BizNotice> visibleNotices(Long deptId, List<Long> roleIds) {
        List<BizNotice> result = new ArrayList<>();
        Set<Long> roles = new LinkedHashSet<>(roleIds == null ? new ArrayList<>() : roleIds);
        for (BizNotice notice : mapper.selectPublishedNotices()) {
            String type = notice.getAudienceType() == null ? "ALL" : notice.getAudienceType();
            String value = notice.getAudienceValue() == null ? "" : notice.getAudienceValue();
            if ("ALL".equals(type)) {
                result.add(notice);
            } else if ("DEPT".equals(type) && deptId != null) {
                if (Arrays.asList(value.split(",")).contains(String.valueOf(deptId))) result.add(notice);
            } else if ("ROLE".equals(type)) {
                for (String role : value.split(",")) {
                    try {
                        if (roles.contains(Long.parseLong(role.trim()))) {
                            result.add(notice);
                            break;
                        }
                    } catch (NumberFormatException ignored) {
                        // 忽略脏数据
                    }
                }
            }
        }
        return result;
    }

    private BizMessage copyMessage(BizMessage template) {
        BizMessage message = new BizMessage();
        message.setBusinessKey(template.getBusinessKey());
        message.setMessageType(template.getMessageType());
        message.setTitle(template.getTitle());
        message.setContent(template.getContent());
        message.setBusinessType(template.getBusinessType());
        message.setBusinessId(template.getBusinessId());
        message.setLinkUrl(template.getLinkUrl());
        message.setCreateBy(template.getCreateBy());
        return message;
    }

    private BizTodo copy(BizTodo template) {
        BizTodo todo = new BizTodo();
        todo.setBusinessKey(template.getBusinessKey());
        todo.setTodoType(template.getTodoType());
        todo.setTitle(template.getTitle());
        todo.setContent(template.getContent());
        todo.setBusinessType(template.getBusinessType());
        todo.setBusinessId(template.getBusinessId());
        todo.setLinkUrl(template.getLinkUrl());
        todo.setDueAt(template.getDueAt());
        todo.setCreateBy(template.getCreateBy());
        return todo;
    }
}
