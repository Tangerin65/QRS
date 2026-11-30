package com.ruoyi.web.controller.archive;

import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.system.service.ArchiveMetaTemplateService.Field;
import com.ruoyi.system.service.ArchiveTagService.Change;
import java.io.IOException;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.web.multipart.MultipartFile;

final class ArchiveMetaWorkbook {
    static final List<String> FIELDS = List.of("字段键", "显示名称", "类型", "必填", "唯一");
    static final List<String> TAGS = List.of("标签名称", "颜色", "状态");
    private ArchiveMetaWorkbook() {}

    static List<Field> readFields(MultipartFile file) {
        List<Field> fields = new ArrayList<>();
        for (var row : read(file, FIELDS, 100)) {
            String type = switch (row.get(2)) { case "文本" -> "text"; case "数字" -> "number"; case "日期" -> "date"; default -> row.get(2); };
            fields.add(new Field(row.get(0), row.get(1), type, yes(row.get(3)), yes(row.get(4))));
        }
        return fields;
    }

    static List<Change> readTags(MultipartFile file) {
        return read(file, TAGS, 1000).stream().map(row -> new Change(null, row.get(0), row.get(1), enabled(row.get(2)), null)).toList();
    }

    private static boolean yes(String value) {
        if (List.of("是", "true", "1").contains(value)) return true;
        if (List.of("否", "false", "0", "").contains(value)) return false;
        throw new ServiceException("必填和唯一须填写是或否");
    }

    private static boolean enabled(String value) {
        if (List.of("启用", "true", "1", "").contains(value)) return true;
        if (List.of("停用", "false", "0").contains(value)) return false;
        throw new ServiceException("标签状态须填写启用或停用");
    }

    private static List<List<String>> read(MultipartFile file, List<String> headers, int max) {
        if (file.isEmpty() || file.getSize() > 5_000_000) throw new ServiceException("请选择5MB以内的Excel文件");
        try (var workbook = WorkbookFactory.create(file.getInputStream())) {
            if (workbook.getNumberOfSheets() == 0) throw new ServiceException("文件没有工作表");
            var sheet = workbook.getSheetAt(0);
            var formatter = new DataFormatter();
            if (sheet.getRow(0) == null || sheet.getLastRowNum() > max) throw new ServiceException("表头缺失或记录数超过限制");
            for (int i = 0; i < headers.size(); i++) {
                if (!headers.get(i).equals(formatter.formatCellValue(sheet.getRow(0).getCell(i)).strip())) throw new ServiceException("表头不正确，请下载模板后填写");
            }
            List<List<String>> result = new ArrayList<>();
            for (int r = 1; r <= sheet.getLastRowNum(); r++) {
                var row = sheet.getRow(r); if (row == null) continue;
                List<String> values = new ArrayList<>();
                for (int c = 0; c < headers.size(); c++) {
                    var cell = row.getCell(c);
                    if (cell != null && cell.getCellType() == CellType.FORMULA) throw new ServiceException("第" + (r + 1) + "行含公式，请改为文本值");
                    values.add(formatter.formatCellValue(cell).strip());
                }
                if (values.stream().anyMatch(v -> !v.isEmpty())) result.add(values);
            }
            if (result.isEmpty()) throw new ServiceException("文件没有可导入记录");
            return result;
        } catch (ServiceException e) { throw e; }
        catch (Exception e) { throw new ServiceException("无法读取Excel，请使用下载的模板"); }
    }

    static void write(OutputStream output, String sheetName, List<String> headers, List<List<String>> rows, List<String> guide) throws IOException {
        try (var workbook = new XSSFWorkbook()) {
            var sheet = workbook.createSheet(sheetName);
            var bold = workbook.createFont(); bold.setBold(true);
            var heading = workbook.createCellStyle(); heading.setFont(bold);
            var wrap = workbook.createCellStyle(); wrap.setWrapText(true);
            List<List<String>> all = new ArrayList<>(); all.add(headers); all.addAll(rows);
            for (int r = 0; r < all.size(); r++) {
                var row = sheet.createRow(r);
                for (int c = 0; c < all.get(r).size(); c++) {
                    var cell = row.createCell(c); cell.setCellValue(all.get(r).get(c)); cell.setCellStyle(r == 0 ? heading : wrap);
                }
            }
            for (int c = 0; c < headers.size(); c++) sheet.setColumnWidth(c, c < 2 ? 8000 : 4500);
            sheet.createFreezePane(0, 1); sheet.setRepeatingRows(new org.apache.poi.ss.util.CellRangeAddress(0, 0, -1, -1));
            if (!guide.isEmpty()) {
                var instructions = workbook.createSheet("填写说明"); instructions.setColumnWidth(0, 24000);
                for (int r = 0; r < guide.size(); r++) instructions.createRow(r).createCell(0).setCellValue(guide.get(r));
            }
            workbook.write(output);
        }
    }
}
