package com.ruoyi.system.service.struct;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.yaml.snakeyaml.Yaml;

/**
 * M19B 单据模板注册表：从 classpath:struct-templates.yml 读取版式定义。
 *
 * <p>改成视觉模型识别后，配置只剩三样东西：位置图在整页里的范围（用于裁图送模型）、
 * 每类单据要抽的字段标签（用于拼提示词）、网格密度（用于标记的格子定位）。
 * 字段的固定坐标框已经不需要了——模型直接给“字段 → 值”。</p>
 *
 * @author member6
 */
@Component
public class TemplateRegistry {
    private static final Logger log = LoggerFactory.getLogger(TemplateRegistry.class);

    /** 位置图区域：相对整页的比例范围 */
    public static final class Figure {
        private final double x0;
        private final double y0;
        private final double x1;
        private final double y1;

        Figure(double x0, double y0, double x1, double y1) {
            this.x0 = x0;
            this.y0 = y0;
            this.x1 = x1;
            this.y1 = y1;
        }

        public double getX0() {
            return x0;
        }

        public double getY0() {
            return y0;
        }

        public double getX1() {
            return x1;
        }

        public double getY1() {
            return y1;
        }
    }

    /** 一种探伤记录版式 */
    public static final class StructTemplate {
        private String code;
        private String name;
        private String part;
        private final List<Figure> figures = new ArrayList<>();
        private final List<FieldLabel> fields = new ArrayList<>();

        public String getCode() {
            return code;
        }

        public String getName() {
            return name;
        }

        public String getPart() {
            return part;
        }

        public List<Figure> getFigures() {
            return figures;
        }

        /** 该模板要抽的字段（标签用于提示词，key 用于入库） */
        public List<FieldLabel> getFields() {
            return fields;
        }
    }

    /** 字段：label 是版面上的印刷标签（可带 | 别名），key 是入库标识 */
    public static final class FieldLabel {
        private final String label;
        private final String key;

        FieldLabel(String label, String key) {
            this.label = label;
            this.key = key;
        }

        public String getLabel() {
            return label;
        }

        public String getKey() {
            return key;
        }
    }

    private final Map<String, StructTemplate> templates = new LinkedHashMap<>();
    private final List<FieldLabel> coatingFields = new ArrayList<>();
    private int gridRows = 8;
    private int gridCols = 12;

    public TemplateRegistry() {
        load();
    }

    /** 读取配置；配置缺失时仅告警，不影响其他模块启动 */
    @SuppressWarnings("unchecked")
    private void load() {
        try (InputStream in = getClass().getClassLoader().getResourceAsStream("struct-templates.yml")) {
            if (in == null) {
                log.warn("未找到 struct-templates.yml，探伤模板为空");
                return;
            }
            Map<String, Object> root = new Yaml().load(in);
            Object structNode = root == null ? null : root.get("struct");
            if (!(structNode instanceof Map)) {
                log.warn("struct-templates.yml 结构不正确");
                return;
            }
            Map<String, Object> struct = (Map<String, Object>) structNode;
            Object grid = struct.get("grid");
            if (grid instanceof Map) {
                Map<String, Object> gridMap = (Map<String, Object>) grid;
                gridRows = toInt(gridMap.get("rows"), 8);
                gridCols = toInt(gridMap.get("cols"), 12);
            }
            Object coating = struct.get("coating-fields");
            if (coating instanceof List) {
                for (Object item : (List<Object>) coating) {
                    if (!(item instanceof Map)) continue;
                    Map<String, Object> map = (Map<String, Object>) item;
                    Object label = map.get("label");
                    Object key = map.get("key");
                    if (label != null && key != null) {
                        coatingFields.add(new FieldLabel(String.valueOf(label), String.valueOf(key)));
                    }
                }
            }
            Object list = struct.get("templates");
            if (list instanceof List) {
                for (Object item : (List<Object>) list) {
                    if (!(item instanceof Map)) continue;
                    Map<String, Object> map = (Map<String, Object>) item;
                    StructTemplate tpl = new StructTemplate();
                    tpl.code = String.valueOf(map.get("code"));
                    tpl.name = String.valueOf(map.get("name"));
                    tpl.part = String.valueOf(map.get("part"));
                    Object figures = map.get("figures");
                    if (figures instanceof List) {
                        for (Object f : (List<Object>) figures) {
                            if (f instanceof List && ((List<Object>) f).size() >= 4) {
                                List<Object> nums = (List<Object>) f;
                                tpl.figures.add(new Figure(toDouble(nums.get(0)), toDouble(nums.get(1)),
                                    toDouble(nums.get(2)), toDouble(nums.get(3))));
                            }
                        }
                    }
                    Object fieldList = map.get("fields");
                    if (fieldList instanceof List) {
                        for (Object f : (List<Object>) fieldList) {
                            if (!(f instanceof Map)) continue;
                            Map<String, Object> fieldMap = (Map<String, Object>) f;
                            Object label = fieldMap.get("label");
                            Object key = fieldMap.get("key");
                            if (label == null || key == null) continue;
                            tpl.fields.add(new FieldLabel(String.valueOf(label), String.valueOf(key)));
                        }
                    }
                    templates.put(tpl.code, tpl);
                }
            }
            log.info("探伤模板加载完成：{} 种，网格 {}×{}", templates.size(), gridRows, gridCols);
        } catch (Exception e) {
            log.warn("读取 struct-templates.yml 失败：{}", e.getMessage());
        }
    }

    private static int toInt(Object value, int fallback) {
        try {
            return value == null ? fallback : Integer.parseInt(String.valueOf(value).trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private static double toDouble(Object value) {
        try {
            return value == null ? 0d : Double.parseDouble(String.valueOf(value).trim());
        } catch (NumberFormatException e) {
            return 0d;
        }
    }

    public List<StructTemplate> templates() {
        return new ArrayList<>(templates.values());
    }

    public StructTemplate get(String code) {
        return templates.get(code);
    }

    /** 只有一种探伤版式时，模型判成探伤页但文字层没读到编号，就用它兜底 */
    public StructTemplate defaultProbe() {
        return templates.isEmpty() ? null : templates.values().iterator().next();
    }

    /** 产品质量确认表表头字段 */
    public List<FieldLabel> coatingFields() {
        return coatingFields;
    }

    public int getGridRows() {
        return gridRows;
    }

    public int getGridCols() {
        return gridCols;
    }

    /**
     * 从文字层识别单据模板：先按编号，再按“部件名+探伤记录”兜底。
     *
     * @param text 该页文字层（扫描件为空串）
     * @return 命中返回模板，未命中返回 null
     */
    public StructTemplate match(String text) {
        if (text == null || text.isBlank()) return null;
        for (StructTemplate tpl : templates.values()) {
            if (tpl.getCode() != null && text.contains(tpl.getCode())) return tpl;
        }
        for (StructTemplate tpl : templates.values()) {
            if (tpl.getPart() != null && text.contains(tpl.getPart()) && text.contains("探伤")) return tpl;
        }
        return null;
    }
}
