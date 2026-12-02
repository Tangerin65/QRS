package com.ruoyi.web.controller.archive;

import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.system.domain.ArchiveGrant;
import com.ruoyi.system.domain.ArchiveGrant.Node;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

//授权CSV读写，单元格中的多个值使用分号分隔
final class ArchiveGrantCsv {
    private static final List<String> HEADERS = List.of("授权对象", "对象编号", "部门范围", "部门编号", "分类范围", "分类编号",
            "最高密级", "允许动作", "只看标题", "禁止下载", "禁止打印", "有效开始", "有效截止", "状态");
    private static final Map<String, String> SUBJECTS = Map.of("USER", "用户", "ROLE", "角色", "GROUP", "用户组");
    private static final Map<String, String> ACTIONS = Map.ofEntries(
            Map.entry("TITLE", "只看标题"), Map.entry("VIEW", "查看详情"), Map.entry("PREVIEW", "在线预览"),
            Map.entry("DOWNLOAD", "下载"), Map.entry("PRINT", "打印"), Map.entry("EXPORT", "导出"),
            Map.entry("CREATE", "新建"), Map.entry("EDIT", "编辑"), Map.entry("SUBMIT", "提交"),
            Map.entry("CANCEL", "撤销草稿"), Map.entry("REVIEW", "审查"), Map.entry("ARCHIVE", "归档"),
            Map.entry("RETURN", "退回补正"), Map.entry("OCR_READ", "查看OCR"), Map.entry("OCR_SUBMIT", "提交OCR"),
            Map.entry("OCR_CORRECT", "校正OCR"), Map.entry("OCR_EXPORT", "导出OCR"));
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss")
            .withResolverStyle(java.time.format.ResolverStyle.STRICT);

    private ArchiveGrantCsv() { }

    static void write(Writer out, List<ArchiveGrant> grants) throws IOException {
        out.write('\uFEFF');
        row(out, HEADERS);
        for (ArchiveGrant g : grants) {
            row(out, List.of(SUBJECTS.getOrDefault(g.subjectType(), g.subjectType()), String.valueOf(g.subjectId()),
                    "ALL".equals(g.deptMode()) ? "全部" : "指定", nodes(g.depts()),
                    "ALL".equals(g.categoryMode()) ? "全部" : "指定", nodes(g.categories()),
                    String.valueOf(g.maxSecret()), String.join(";", g.actions().stream().sorted()
                            .map(a -> ACTIONS.getOrDefault(a, a)).toList()),
                    yes(g.titleOnly()), yes(g.noDownload()), yes(g.noPrint()),
                    g.start() == null ? "" : TIME.format(g.start()), g.end() == null ? "" : TIME.format(g.end()),
                    Map.of("0", "启用", "1", "停用", "2", "已撤销").getOrDefault(g.status(), g.status())));
        }
    }

    static List<ArchiveGrant> read(Reader in) throws IOException {
        List<List<String>> rows = parse(in);
        if (rows.isEmpty() || !HEADERS.equals(rows.get(0)))
            throw new ServiceException("CSV表头不匹配，请使用授权CSV模板，保存为UTF-8编码");
        List<ArchiveGrant> grants = new ArrayList<>();
        for (int i = 1; i < rows.size(); i++) {
            List<String> r = rows.get(i);
            if (r.stream().allMatch(String::isBlank)) continue;
            try {
                if (r.size() != HEADERS.size()) throw new IllegalArgumentException("列数不正确");
                String status = r.get(13);
                if (!Set.of("启用", "停用", "已撤销", "0", "1", "2").contains(status))
                    throw new IllegalArgumentException("状态应为启用、停用或已撤销");
                Set<String> actions = new LinkedHashSet<>();
                for (String a : split(r.get(7))) actions.add(code(ACTIONS, a.strip(), "允许动作"));
                grants.add(new ArchiveGrant(null, code(SUBJECTS, r.get(0), "授权对象"), Long.valueOf(r.get(1)),
                        mode(r.get(2)), nodes(r.get(3)), mode(r.get(4)), nodes(r.get(5)),
                        Integer.parseInt(r.get(6)), actions, bool(r.get(8)), bool(r.get(9)), bool(r.get(10)),
                        time(r.get(11)), time(r.get(12)), "1", ""));
            } catch (IllegalArgumentException | java.time.DateTimeException e) {
                throw new ServiceException("CSV第" + (i + 1) + "条记录无效：" + e.getMessage());
            }
        }
        return grants;
    }

    private static String code(Map<String, String> values, String value, String field) {
        if (values.containsKey(value)) return value;
        return values.entrySet().stream().filter(e -> e.getValue().equals(value)).map(Map.Entry::getKey)
                .findFirst().orElseThrow(() -> new IllegalArgumentException(field + "包含未知值：" + value));
    }

    private static String mode(String value) {
        return switch (value) {
            case "全部", "ALL" -> "ALL";
            case "指定", "SELECT" -> "SELECT";
            default -> throw new IllegalArgumentException("范围应为全部或指定");
        };
    }

    private static boolean bool(String value) {
        return switch (value) {
            case "是", "true", "1" -> true;
            case "否", "false", "0" -> false;
            default -> throw new IllegalArgumentException("限制选项应为是或否");
        };
    }

    private static String yes(boolean value) { return value ? "是" : "否"; }

    private static LocalDateTime time(String value) {
        if (value.isBlank()) return null;
        return LocalDateTime.parse(value.replace('T', ' '), TIME);
    }

    private static String[] split(String value) { return value.isBlank() ? new String[0] : value.split("[;；,，]", -1); }

    private static List<Node> nodes(String value) {
        List<Node> nodes = new ArrayList<>();
        for (String item : split(value)) {
            String[] parts = item.strip().split(":", -1);
            if (parts.length > 2 || (parts.length == 2 && !Set.of("含下级", "children").contains(parts[1])))
                throw new IllegalArgumentException("范围编号格式应为编号或编号:含下级");
            nodes.add(new Node(Long.parseLong(parts[0]), parts.length == 2));
        }
        return nodes;
    }

    private static String nodes(List<Node> nodes) {
        return nodes == null ? "" : String.join(";", nodes.stream()
                .map(n -> n.id() + (n.children() ? ":含下级" : "")).toList());
    }

    private static void row(Writer out, List<String> cells) throws IOException {
        for (int i = 0; i < cells.size(); i++) {
            if (i > 0) out.write(',');
            out.write('"');
            out.write(cells.get(i).replace("\"", "\"\""));
            out.write('"');
        }
        out.write("\r\n");
    }

    //支持带引号、双引号转义、逗号和换行的标准CSV，拒绝未闭合引号
    private static List<List<String>> parse(Reader in) throws IOException {
        java.io.PushbackReader reader = new java.io.PushbackReader(in, 1);
        List<List<String>> rows = new ArrayList<>();
        List<String> row = new ArrayList<>();
        StringBuilder cell = new StringBuilder();
        boolean quoted = false, closed = false, started = false;
        int c;
        boolean first = true;
        while ((c = reader.read()) != -1) {
            if (first && c == '\uFEFF') { first = false; continue; }
            first = false;
            started = true;
            if (quoted) {
                if (c == '"') {
                    int next = reader.read();
                    if (next == '"') cell.append('"');
                    else { quoted = false; closed = true; if (next != -1) reader.unread(next); }
                } else cell.append((char) c);
            } else if (c == ',' || c == '\r' || c == '\n') {
                row.add(cell.toString().strip()); cell.setLength(0); closed = false;
                if (c != ',') {
                    if (c == '\r') { int next = reader.read(); if (next != '\n' && next != -1) reader.unread(next); }
                    rows.add(row); row = new ArrayList<>(); started = false;
                }
            } else if (c == '"' && cell.isEmpty() && !closed) quoted = true;
            else {
                if (closed || c == '"') throw new ServiceException("CSV引号格式不正确，请使用CSV模板");
                cell.append((char) c);
            }
        }
        if (quoted) throw new ServiceException("CSV存在未闭合的引号");
        if (started || !row.isEmpty()) { row.add(cell.toString().strip()); rows.add(row); }
        return rows;
    }
}
