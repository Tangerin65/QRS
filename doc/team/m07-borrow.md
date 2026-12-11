# M07 借阅与审批 模块说明

1 借阅申请：普通用户在档案检索结果里点“申请借阅”，选择起止日期、填写用途，系统生成借阅单号（JY+日期+序号），状态为“待审批”。同一份档案同一时间只允许存在一张未归还的借阅单，避免重复借出。

2 借阅审批：档案管理员在“借阅管理”或“待办与消息”里看到审批待办，打开能看到申请人、档案、用途和期限，填写意见后批准或驳回。批准只代表允许借出，档案还不会离开库房，要等管理员做借出登记。

3 借出登记：管理员对“已批准”的借阅单点“借出”，登记实际借出时间，借阅单变为“已借出”，档案状态变为“借阅中”，期限从这天开始计算。

4 归还：管理员点“归还”，关闭借阅单、恢复档案状态，同时关闭未结的续借申请，避免归还后还能被批准续借。

5 续借：申请人在未归还前提交续借，填写新的到期日；管理员审批通过后回写应归还日，驳回则保持原值。每张借阅单可续借次数有上限（默认 2 次）。

6 撤销：申请人可以撤回“待审批”的借阅单，撤回后对应的审批待办自动关闭，审批流水保留不删除。

7 审计与统计：申请、审批、借出、归还、续借、撤销六个动作都写入 arc_audit_event，详情页可看操作日志；借阅驾驶舱展示待审批、已借出、逾期数量与状态分布。

8 逾期提醒：每天 8:00 扫描“已借出且超过应归还日”的借阅单，给申请人生成 M16 逾期待办；管理员也可在借阅页手动触发一次，重复执行不会重复提醒。

9 角色与可见性：普通用户只能看本人借阅、申请和续借；档案管理员可看全组并审批、借出、归还、导入导出；系统管理员全部可见；安全审计员只读查询与审计记录。

10 数据结构：
- arc_borrow：借阅单主表，borrow_no、archive_id、applicant_id、start_date、end_date、borrow_status、purpose、create_by 等
- arc_approval_record：审批流水，borrow_id、result、opinion、handler_id、handled_at
- arc_borrow_renew：续借申请，borrow_id、new_end_date、renew_status、apply_time、approve_time
- arc_audit_event：业务审计，action、business_type、business_id、operator、detail

11 如何对接：
- PC 页面：/borrow/list（借阅管理）、/borrow/dashboard（驾驶舱）
- 接口：/borrow/list、/borrow/apply、/borrow/{id}/approve、/borrow/{id}/lend、/borrow/{id}/return、/borrow/{id}/withdraw、/borrow/renew/*、/borrow/authorization（供 M13 判断原文访问）
- 小程序：/api/mobile/borrow/mine、/api/mobile/borrow/{id}、/api/mobile/borrow/{id}/renew、/api/mobile/borrow/{id}/return，复用同一套业务规则
- 权限点：borrowQuery、borrowApply、borrowView、borrowApprove、borrowLend、borrowReturn、borrowImport、borrowExport
