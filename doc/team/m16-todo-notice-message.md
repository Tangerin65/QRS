# M16 待办、公告与消息 模块说明

1 待办是怎么来的：待办不由用户手动新建，而是业务事件产生——“借阅申请提交”生成审批待办，“借阅逾期”生成提醒待办，其他模块（如 OCR、巡检）也可以通过统一投递接口发待办。每类事件带一个业务键，同一个人同一条业务只生成一条，重复触发不会刷屏。

2 待办中心：按类型（审批/逾期/OCR/巡检）、状态（待处理/已办结/已取消）、关键字查询，能看到标题、说明、期限和创建时间。点“详情”看完整信息，点“去处理”跳到对应业务页，点“办结”关闭待办；已经办结的再点一次会返回 4002。

3 消息中心：审批结果、系统提醒以站内消息推给本人，显示未读/已读，点“标记已读”后未读数减少。只能看自己的消息，访问别人的消息返回 3003。

4 公告：管理员可以新增、修改、发布、撤回公告，可见范围分全部、指定部门、指定角色三种，按人过滤在服务端做。撤回只影响展示，不删除已产生的业务记录和历史。支持草稿导入（Excel 模板）、导出、打印和统计。

5 统一投递接口：POST /message/receive，请求头 X-App-Token；其他服务传接收人、业务键、标题和内容即可创建待办或消息，用于跨进程通知。

6 借阅联动（已接入）：借阅申请一提交，所有具备 borrowApprove 权限的人都会收到审批待办；审批完成后待办自动关闭，并给申请人发一条“已批准/已驳回”的消息；借阅归还后逾期提醒自动关闭。

7 角色与可见性：四类角色都能看待办和自己的消息；公告查询对四类角色开放，公告的发布、修改、撤回只给档案管理员和系统管理员；安全审计员只读。

8 数据结构：
- biz_todo：待办，owner_id、business_key（幂等键）、todo_type、title、content、business_type、business_id、due_at、todo_status、finish_by、finish_time
- biz_notice：公告，notice_title、notice_content、notice_type、audience_type（ALL/DEPT/ROLE）、audience_value、notice_status（DRAFT/PUBLISHED/WITHDRAWN）、publish_time
- biz_message：个人消息，owner_id、business_key、message_type、title、content、read_flag、read_time

9 如何对接：
- PC 页面：/message/list（待办与消息，三个页签）、/notice/list（公告管理）
- 接口：/message/todos、/message/todo/{id}/finish、/message/inbox、/message/read/{id}、/message/notices、/message/statistics、/message/receive（投递）
- 小程序：待办与消息页（下周交付），复用 /api/mobile/message/*
- 权限点：messageQuery、todoQuery、todoFinish、noticeQuery、noticeManage
