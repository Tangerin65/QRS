package com.ruoyi.system.service.struct;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * M19B 日期解析器：把手写/OCR 出来的日期时间文本归一化成 {@code yyyy-MM-dd HH:mm}。
 *
 * <p>为什么需要它：手写数字不稳定（实测出现过 {@code 20 13.10.13}、{@code 1023. 10. 13}、
 * {@code 223.10.16}、{@code 2023-[0 .]7}），所以这里做了三层处理：字符级纠错 → 结构解析 → 合法性校验，
 * 并把"纠错过的结果"置信度封顶，交给人工复核。</p>
 *
 * @author member6
 */
public final class DateParser {

    private static final Pattern DATE = Pattern.compile("(?<!\\d)(\\d{4})[.年\\-/](\\d{1,2})[.月\\-/](\\d{1,2})");
    private static final Pattern TIME = Pattern.compile("(?<!\\d)(\\d{1,2})\\s*[:：时]\\s*(\\d{1,2})(?!\\d)");
    /** 年份写成 2 位（如 23.10.13）时按 20xx 补全 */
    private static final Pattern SHORT_YEAR_DATE = Pattern.compile("(?<!\\d)(\\d{2})[.年\\-/](\\d{1,2})[.月\\-/](\\d{1,2})");
    /** 只有月日的写法（如 10.13），年份用同页众数补 */
    private static final Pattern MONTH_DAY = Pattern.compile("(?<!\\d)(\\d{1,2})[.月\\-/](\\d{1,2})(?!\\d)");

    private DateParser() {
    }

    /** 解析结果 */
    public static final class Span {
        private final String start;
        private final String end;
        private final String status;
        private final double confidence;
        private final int year;

        Span(String start, String end, String status, double confidence, int year) {
            this.start = start;
            this.end = end;
            this.status = status;
            this.confidence = confidence;
            this.year = year;
        }

        public String getStart() {
            return start;
        }

        public String getEnd() {
            return end;
        }

        public String getStatus() {
            return status;
        }

        public double getConfidence() {
            return confidence;
        }

        public int getYear() {
            return year;
        }

        /** 换年份，用于同页年份纠错 */
        public Span withYear(int newYear) {
            if (year == 0 || newYear == year || year < 2000) return this;
            String s = start == null ? null : newYear + start.substring(4);
            String e = end == null ? null : newYear + end.substring(4);
            return new Span(s, e, status, Math.min(confidence, 0.85), newYear);
        }
    }

    /**
     * 解析一个手写格子里的文本。
     *
     * @param raw          OCR 原文
     * @param defaultYear  该页年份（同页纠错得出），没有则 0
     */
    public static Span parse(String raw, int defaultYear) {
        if (raw == null || raw.isBlank()) return new Span(null, null, "FAILED", 0d, 0);
        String text = normalize(raw);
        boolean corrected = !text.equals(raw.trim());

        Matcher dateMatcher = DATE.matcher(text);
        int year = 0;
        int month = 0;
        int day = 0;
        boolean dateFound = false;
        if (dateMatcher.find()) {
            year = parseInt(dateMatcher.group(1));
            month = parseInt(dateMatcher.group(2));
            day = parseInt(dateMatcher.group(3));
            dateFound = true;
        } else {
            Matcher shortYear = SHORT_YEAR_DATE.matcher(text);
            if (shortYear.find()) {
                year = 2000 + parseInt(shortYear.group(1));
                month = parseInt(shortYear.group(2));
                day = parseInt(shortYear.group(3));
                dateFound = true;
            }
        }
        if (dateFound) {
            year = fixYear(year);
            if (year == 0 || month < 1 || month > 12 || day < 1 || day > 31) dateFound = false;
        }
        // 同一格常写成“起~止”两个日期（2023.10.21 2023.10.22），第二个当结束
        String endDate = null;
        if (dateFound && dateMatcher.find()) {
            int y2 = fixYear(parseInt(dateMatcher.group(1)));
            int m2 = parseInt(dateMatcher.group(2));
            int d2 = parseInt(dateMatcher.group(3));
            if (y2 > 0 && m2 >= 1 && m2 <= 12 && d2 >= 1 && d2 <= 31) {
                endDate = String.format("%04d-%02d-%02d", y2, m2, d2);
            }
        }
        if (!dateFound && defaultYear > 0) {
            // 只有月日时用同页年份补全，例如 10.13 → 2023-10-13
            Matcher monthDay = MONTH_DAY.matcher(text);
            if (monthDay.find()) {
                int m = parseInt(monthDay.group(1));
                int d = parseInt(monthDay.group(2));
                if (m >= 1 && m <= 12 && d >= 1 && d <= 31) {
                    year = defaultYear;
                    month = m;
                    day = d;
                    dateFound = true;
                }
            }
        }

        List<int[]> times = new ArrayList<>();
        Matcher timeMatcher = TIME.matcher(text);
        while (timeMatcher.find() && times.size() < 2) {
            int hour = parseInt(timeMatcher.group(1));
            int minute = parseInt(timeMatcher.group(2));
            if (hour > 23 || minute > 59) continue;
            times.add(new int[]{hour, minute});
        }

        if (!dateFound && times.isEmpty()) {
            return new Span(null, null, "FAILED", 0d, 0);
        }
        if (!dateFound) {
            // 只有时分，没有日期：留给人工补日期
            return new Span(fmt(null, times.get(0)), times.size() > 1 ? fmt(null, times.get(1)) : null,
                "PARTIAL", corrected ? 0.55 : 0.7, 0);
        }
        int useYear = year > 0 ? year : defaultYear;
        String datePart = String.format("%04d-%02d-%02d", useYear, month, day);
        if (times.isEmpty()) {
            // 只有日期（自检/互检/专检这类格子）；有第二个日期就当作结束
            return new Span(datePart + " 00:00", endDate == null ? null : endDate + " 00:00",
                "OK", corrected ? 0.8 : 0.92, useYear);
        }
        String start = datePart + " " + two(times.get(0)[0]) + ":" + two(times.get(0)[1]);
        String end;
        if (endDate != null && times.size() < 2) {
            end = endDate + " " + two(times.get(0)[0]) + ":" + two(times.get(0)[1]);
        } else {
            end = times.size() > 1 ? datePart + " " + two(times.get(1)[0]) + ":" + two(times.get(1)[1]) : null;
        }
        return new Span(start, end, end == null ? "PARTIAL" : "OK", corrected ? 0.82 : 0.94, useYear);
    }

    /** 字符级纠错：全角转半角 + 常见 OCR 混淆字符替换 */
    public static String normalize(String raw) {
        String text = raw.trim();
        text = text.replace('０', '0').replace('１', '1').replace('２', '2').replace('３', '3').replace('４', '4')
            .replace('５', '5').replace('６', '6').replace('７', '7').replace('８', '8').replace('９', '9')
            .replace('：', ':').replace('．', '.').replace('，', ',').replace('－', '-').replace('～', '-');
        text = text.replace('O', '0').replace('o', '0').replace('l', '1').replace('I', '1')
            .replace('S', '5').replace('B', '8').replace('Z', '2');
        // "2023年10月13日" 这类写法补成标准分隔符
        text = text.replace("年", ".").replace("月", ".").replace("日", "");
        text = text.replace("时", ":").replace("分", "");
        // 手写空格容易夹在分隔符旁，如 "1023. 10. 13"，先收掉分隔符周围空白
        text = text.replaceAll("\\.\\s+", ".").replaceAll("\\s+\\.", ".");
        text = text.replaceAll("\\s*:\\s*", ":");
        // 年份少写一位（手写“223.10.16”）时按后两位补成 20xx，否则整条日期会被丢掉
        return padThreeDigitYear(text);
    }

    /** 把 “223.10.16” 这种三位年份补成四位；四位数年份不受影响 */
    private static String padThreeDigitYear(String text) {
        Matcher matcher = Pattern.compile("(?<!\\d)([12]\\d{2})([.\\-/])(\\d{1,2})\\2(\\d{1,2})(?!\\d)").matcher(text);
        StringBuffer buffer = new StringBuffer();
        boolean found = false;
        while (matcher.find()) {
            found = true;
            String year = matcher.group(1);
            matcher.appendReplacement(buffer, "20" + year.substring(1)
                + matcher.group(2) + matcher.group(3) + matcher.group(2) + matcher.group(4));
        }
        if (!found) return text;
        matcher.appendTail(buffer);
        return buffer.toString();
    }

    /** 年份纠错：首位被读成 1 的（如 1023）按后三位补成 20xx */
    private static int fixYear(int year) {
        if (year >= 1990 && year <= 2099) return year;
        if (year >= 1000 && year <= 1999) {
            int tail = year % 1000;
            if (tail <= 99) return 2000 + tail;
        }
        if (year > 0 && year <= 99) return 2000 + year;
        return 0;
    }

    private static String fmt(String datePart, int[] time) {
        String timePart = two(time[0]) + ":" + two(time[1]);
        return datePart == null ? timePart : datePart + " " + timePart;
    }

    private static String two(int value) {
        return value < 10 ? "0" + value : String.valueOf(value);
    }

    private static int parseInt(String value) {
        try {
            return Integer.parseInt(value);
        } catch (NumberFormatException e) {
            return -1;
        }
    }
}



