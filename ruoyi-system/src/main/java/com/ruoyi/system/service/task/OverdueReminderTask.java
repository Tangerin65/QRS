package com.ruoyi.system.service.task;

import com.ruoyi.system.domain.BizTodo;
import com.ruoyi.system.domain.BorrowRecord;
import com.ruoyi.system.mapper.BorrowMapper;
import com.ruoyi.system.service.IMessageCenterService;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * M16 逾期提醒任务：每天 08:00 扫描已借出且超过应归还日的借阅单，给申请人生成逾期待办。
 * 待办业务键为 borrow:overdue:{borrowId}，重复执行按 (owner, businessKey) 幂等，不会重复发。
 */
@Component
public class OverdueReminderTask {

    private final BorrowMapper borrowMapper;
    private final IMessageCenterService messages;

    public OverdueReminderTask(BorrowMapper borrowMapper, IMessageCenterService messages) {
        this.borrowMapper = borrowMapper;
        this.messages = messages;
    }

    @Scheduled(cron = "0 0 8 * * ?")
    public void runDaily() {
        remind();
    }

    /** 立即执行一次，返回新建的待办数量；供页面“立即提醒”按钮与测试用例使用。 */
    public int remind() {
        int created = 0;
        for (BorrowRecord record : borrowMapper.selectOverdueList()) {
            if (record.getApplicantId() == null) continue;
            BizTodo todo = new BizTodo();
            todo.setOwnerId(record.getApplicantId());
            todo.setBusinessKey("borrow:overdue:" + record.getBorrowId());
            todo.setTodoType("OVERDUE");
            todo.setTitle("借阅逾期：" + record.getBorrowNo());
            long days = record.getEndDate() == null ? 0 : ChronoUnit.DAYS.between(record.getEndDate(), LocalDate.now());
            todo.setContent("《" + record.getArchiveTitle() + "》应归还日 " + record.getEndDate()
                    + "，已逾期 " + Math.max(days, 1) + " 天，请尽快归还。");
            todo.setBusinessType("BORROW");
            todo.setBusinessId(String.valueOf(record.getBorrowId()));
            todo.setLinkUrl("/borrow/list");
            todo.setCreateBy("system");
            created += messages.createTodo(todo);
        }
        return created;
    }
}
