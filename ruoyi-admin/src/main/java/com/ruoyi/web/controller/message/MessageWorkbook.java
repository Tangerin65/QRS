package com.ruoyi.web.controller.message;

import com.ruoyi.system.domain.BizMessage;
import com.ruoyi.system.domain.BizNotice;
import com.ruoyi.system.domain.BizTodo;
import java.io.IOException;
import java.io.OutputStream;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;

/** M16 待办/消息/公告 Excel 导出。 */
public final class MessageWorkbook {

    private static final DateTimeFormatter FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private MessageWorkbook() {
    }

    public static void writeTodos(List<BizTodo> rows, OutputStream out) throws IOException {
        String[] headers = {"待办ID", "类型", "标题", "说明", "业务类型", "业务ID", "状态", "期限", "创建时间", "办结时间"};
        try (Workbook workbook = new XSSFWorkbook()) {
            Sheet sheet = workbook.createSheet("待办");
            header(sheet, headers);
            int index = 1;
            for (BizTodo todo : rows) {
                Row row = sheet.createRow(index++);
                row.createCell(0).setCellValue(todo.getTodoId() == null ? 0 : todo.getTodoId());
                row.createCell(1).setCellValue(value(todo.getTodoType()));
                row.createCell(2).setCellValue(value(todo.getTitle()));
                row.createCell(3).setCellValue(value(todo.getContent()));
                row.createCell(4).setCellValue(value(todo.getBusinessType()));
                row.createCell(5).setCellValue(value(todo.getBusinessId()));
                row.createCell(6).setCellValue(value(todo.getTodoStatus()));
                row.createCell(7).setCellValue(time(todo.getDueAt()));
                row.createCell(8).setCellValue(time(todo.getCreateTime()));
                row.createCell(9).setCellValue(time(todo.getFinishTime()));
            }
            sheet.setColumnWidth(2, 6000);
            sheet.setColumnWidth(3, 8000);
            workbook.write(out);
        }
    }

    public static void writeMessages(List<BizMessage> rows, OutputStream out) throws IOException {
        String[] headers = {"消息ID", "类型", "标题", "内容", "状态", "发送人", "时间"};
        try (Workbook workbook = new XSSFWorkbook()) {
            Sheet sheet = workbook.createSheet("消息");
            header(sheet, headers);
            int index = 1;
            for (BizMessage message : rows) {
                Row row = sheet.createRow(index++);
                row.createCell(0).setCellValue(message.getMessageId() == null ? 0 : message.getMessageId());
                row.createCell(1).setCellValue(value(message.getMessageType()));
                row.createCell(2).setCellValue(value(message.getTitle()));
                row.createCell(3).setCellValue(value(message.getContent()));
                row.createCell(4).setCellValue(message.getReadFlag() != null && message.getReadFlag() == 1 ? "已读" : "未读");
                row.createCell(5).setCellValue(value(message.getCreateBy()));
                row.createCell(6).setCellValue(time(message.getCreateTime()));
            }
            sheet.setColumnWidth(2, 6000);
            sheet.setColumnWidth(3, 8000);
            workbook.write(out);
        }
    }

    public static void writeNotices(List<BizNotice> rows, OutputStream out) throws IOException {
        String[] headers = {"公告ID", "标题", "类型", "可见范围", "范围值", "状态", "发布时间", "创建人"};
        try (Workbook workbook = new XSSFWorkbook()) {
            Sheet sheet = workbook.createSheet("公告");
            header(sheet, headers);
            int index = 1;
            for (BizNotice notice : rows) {
                Row row = sheet.createRow(index++);
                row.createCell(0).setCellValue(notice.getNoticeId() == null ? 0 : notice.getNoticeId());
                row.createCell(1).setCellValue(value(notice.getNoticeTitle()));
                row.createCell(2).setCellValue(value(notice.getNoticeType()));
                row.createCell(3).setCellValue(value(notice.getAudienceType()));
                row.createCell(4).setCellValue(value(notice.getAudienceValue()));
                row.createCell(5).setCellValue(value(notice.getNoticeStatus()));
                row.createCell(6).setCellValue(time(notice.getPublishTime()));
                row.createCell(7).setCellValue(value(notice.getCreateBy()));
            }
            sheet.setColumnWidth(1, 8000);
            workbook.write(out);
        }
    }

    public static void writeNoticeTemplate(OutputStream out) throws IOException {        try (Workbook workbook = new XSSFWorkbook()) {
            Sheet sheet = workbook.createSheet("公告草稿");
            String[] headers = {"标题", "类型", "可见范围", "范围值", "正文"};
            header(sheet, headers);
            Row row = sheet.createRow(1);
            row.createCell(0).setCellValue("示例：系统维护通知");
            row.createCell(1).setCellValue("NOTICE");
            row.createCell(2).setCellValue("ALL");
            row.createCell(3).setCellValue("");
            row.createCell(4).setCellValue("2026-12-05 22:00 进行系统维护，请提前保存工作。");
            workbook.write(out);
        }
    }

    public static java.util.List<java.util.List<String>> readNoticeRows(java.io.InputStream in) throws IOException {
        java.util.List<java.util.List<String>> rows = new java.util.ArrayList<>();
        try (Workbook workbook = new XSSFWorkbook(in)) {
            Sheet sheet = workbook.getSheetAt(0);
            for (int i = 1; i <= sheet.getLastRowNum(); i++) {
                Row row = sheet.getRow(i);
                if (row == null) continue;
                java.util.List<String> values = new java.util.ArrayList<>();
                boolean blank = true;
                for (int c = 0; c < 5; c++) {
                    String text = row.getCell(c) == null ? "" : row.getCell(c).toString().trim();
                    values.add(text);
                    if (!text.isEmpty()) blank = false;
                }
                if (!blank) rows.add(values);
            }
        }
        return rows;
    }
    private static void header(Sheet sheet, String[] headers) {
        Row row = sheet.createRow(0);
        for (int i = 0; i < headers.length; i++) {
            row.createCell(i).setCellValue(headers[i]);
        }
    }

    private static String time(LocalDateTime value) {
        return value == null ? "" : value.format(FMT);
    }

    private static String value(String text) {
        return text == null ? "" : text;
    }
}
