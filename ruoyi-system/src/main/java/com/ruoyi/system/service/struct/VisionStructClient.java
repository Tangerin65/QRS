package com.ruoyi.system.service.struct;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import com.ruoyi.common.utils.StringUtils;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import javax.imageio.ImageIO;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * M19B 统一的视觉大模型客户端：页面分类、探伤字段、涂装日期、探伤标记全部走这里。
 *
 * <p>为什么只用视觉模型：实测同一批样本，字段 87.5% vs 百度手写 79.2%，
 * 日期 F1 0.79 vs 0.61，而 ○/→/— 这类符号百度完全读不出（22 个只给 3 个碎片）。
 * 既然三条链路都要一次整图理解，就不必再维护两套解析（坐标归列、标签配对、固定框）。</p>
 *
 * <p>接口按 OpenAI 兼容协议实现，智谱（/api/paas/v4）、千帆（/v2）、方舟（/api/v3）
 * 换 base-url + model 即可。免费模型容易触发限流（429 / 1305），
 * 所以支持主模型 + 兜底模型，限流后一段时间内直接走兜底。</p>
 *
 * @author member6
 */
@Component
public class VisionStructClient {
    private static final Logger log = LoggerFactory.getLogger(VisionStructClient.class);

    /** 图片最长边，再大模型也会自己缩，白扛流量 */
    public static final int MAX_SIDE = 1600;
    private static final String[] SYMBOLS = {"CIRCLE", "ARROW", "DASH"};

    @Value("${vision.ocr.enabled:true}")
    private boolean enabled;

    @Value("${vision.ocr.base-url:}")
    private String baseUrl;

    @Value("${vision.ocr.api-key:}")
    private String apiKey;

    @Value("${vision.ocr.model:}")
    private String model;

    @Value("${vision.ocr.fallback-model:}")
    private String fallbackModel;

    @Value("${vision.ocr.timeout-seconds:120}")
    private int timeoutSeconds;

    @Value("${vision.ocr.retries:3}")
    private int retries;

    /**
     * 是否关闭“思考”。glm-4.6v 这类带思考的模型，思考 token 也算在 max_tokens 里，
     * 不关的话经常 has_content=false、finish_reason=length（实测 40 token 全被思考吃光）；
     * 关掉后同一张图 5 token 就答完。个别服务商不认这个参数，遇到 400 会自动退回去。
     */
    @Value("${vision.ocr.disable-thinking:true}")
    private boolean disableThinking;

    /** 服务商不认 thinking 参数时置为 true，后续不再带 */
    private volatile boolean thinkingUnsupported = false;

    /** 主模型限流后，到什么时候之前优先用兜底模型 */
    private volatile long preferFallbackUntil = 0L;

    public boolean isConfigured() {
        return enabled && StringUtils.isNotEmpty(baseUrl) && StringUtils.isNotEmpty(apiKey)
            && StringUtils.isNotEmpty(model);
    }

    public String getModel() {
        return model;
    }

    // ------------------------------------------------------------------
    // 页面分类
    // ------------------------------------------------------------------

    /**
     * 判断一页属于哪类单据（只送版头小图）。
     *
     * @return PROBE / COATING / OTHER；服务不可用时返回 null，由调用方按“未知”处理
     */
    public String classify(byte[] jpeg) {
        if (!isConfigured() || jpeg == null || jpeg.length == 0) return null;
        String prompt = "这是一份铁路车辆检修 PDF 的页面顶部（版头）。请判断这一页属于哪一类：\n"
            + "PROBE：构架（转向架）探伤记录单，标题含“构架探伤记录”“磁粉探伤”，页面有探伤位置图。\n"
            + "COATING：产品质量确认表，或涂装/腻子/打磨/中涂/面漆/清漆/喷涂等工序记录表。\n"
            + "OTHER：其它（包括摇枕、弹簧托梁等其它部件的探伤记录）。\n"
            + "只回答一个英文单词：PROBE、COATING 或 OTHER。不要解释，不要标点。";
        try {
            String content = ask(jpeg, prompt, 40);
            String text = content == null ? "" : content.toUpperCase(Locale.ROOT);
            if (text.contains("PROBE")) return "PROBE";
            if (text.contains("COATING")) return "COATING";
            if (text.contains("OTHER")) return "OTHER";
        } catch (IOException e) {
            log.warn("视觉分类失败：{}", e.getMessage());
        }
        return null;
    }

    // ------------------------------------------------------------------
    // 探伤字段
    // ------------------------------------------------------------------

    /**
     * 读出探伤记录单上的手写字段。
     *
     * @param jpeg 表头字段区 + 签字时间区拼成的图
     * @param fields 要读的字段（标签 + key）
     * @return 与 fields 顺序一致的结果，键为 key；读不到给空串
     */
    public List<FieldValue> readFields(byte[] jpeg, List<TemplateRegistry.FieldLabel> fields) {
        List<FieldValue> result = new ArrayList<>();
        if (fields == null || fields.isEmpty()) return result;
        if (!isConfigured() || jpeg == null || jpeg.length == 0) return result;

        StringBuilder labels = new StringBuilder();
        for (TemplateRegistry.FieldLabel field : fields) {
            if (labels.length() > 0) labels.append('、');
            labels.append(field.getLabel());
        }
        String prompt = "这是一张转向架探伤记录单的局部图像：上半部分是表头字段区，下半部分是初探/复探/审核的签字时间区。\n"
            + "请逐个读出手写内容，字段依次是：" + labels + "。\n"
            + "要求：\n"
            + "1. 只输出一个 JSON 对象，键用上面的字段名，值形如 {\"value\":\"识别结果\",\"confidence\":0.0-1.0}。\n"
            + "2. 日期、编号按手写原样输出（如 2025.10.13、10.13、15时40分），不要补年份、不要改写格式。\n"
            + "3. 字迹看不清、格子空白就填 \"\"；不要猜测，不要照抄标签，不要编造示例值。\n"
            + "4. 不要输出解释、不要 Markdown 代码块。";
        try {
            JSONObject json = askJson(jpeg, prompt, 1200);
            if (json == null) return result;
            for (TemplateRegistry.FieldLabel field : fields) {
                FieldValue value = pick(json, field.getLabel(), field.getKey());
                result.add(new FieldValue(field.getKey(), field.getLabel(), value == null ? "" : value.value,
                    value == null ? null : value.confidence));
            }
        } catch (IOException e) {
            log.warn("视觉字段识别失败：{}", e.getMessage());
        }
        return result;
    }

    // ------------------------------------------------------------------
    // 涂装日期 + 表头
    // ------------------------------------------------------------------

    /**
     * 读一页产品质量确认表：表头字段 + 表体每行日期。
     *
     * <p>不再靠“日期坐标落在哪一列”来判断自检/互检/专检，直接让模型按表头列名返回。</p>
     */
    public CoatingResult readCoating(byte[] jpeg, List<TemplateRegistry.FieldLabel> headerFields) {
        CoatingResult result = new CoatingResult();
        if (!isConfigured() || jpeg == null || jpeg.length == 0) return result;

        StringBuilder labels = new StringBuilder();
        for (TemplateRegistry.FieldLabel field : headerFields) {
            if (labels.length() > 0) labels.append('、');
            labels.append(field.getLabel());
        }
        String prompt = "这是一页产品质量确认表的扫描图，表头有印刷字段，表体是工序行，日期是手写的。\n"
            + "请完成两件事：\n"
            + "一、读表头字段：" + labels + "（没有的填空串）。\n"
            + "二、读表体里每一行的日期，列名以表头为准，一般有“日期”下分自检/互检/专检，也可能只有一两列。\n"
            + "只输出 JSON，格式：\n"
            + "{\"header\":{\"产品名称\":{\"value\":\"\",\"confidence\":0.0},\"...\":{\"value\":\"\",\"confidence\":0.0}},\n"
            + " \"record_code\":\"记录编号\",\"table_name\":\"表格标题全称\",\n"
            + " \"dates\":[{\"row\":1,\"item\":\"工序/检查项目\",\"column\":\"自检时间\",\"text\":\"2025.9.12\",\"confidence\":0.0}]}\n"
            + "要求：\n"
            + "1. column 只能是 自检时间、互检时间、专检时间 三者之一。\n"
            + "2. row 是表格里的序号（没有序号就按自上而下的顺序从 1 开始）。\n"
            + "3. 日期按手写原样输出（2025.9.12、9.12、9月12日 都行），不要补年份、不要推算。\n"
            + "4. 空白格不要输出；不要输出解释、不要 Markdown。";
        try {
            JSONObject json = askJson(jpeg, prompt, 2600);
            if (json == null) return result;
            JSONObject header = json.getJSONObject("header");
            if (header != null) {
                for (TemplateRegistry.FieldLabel field : headerFields) {
                    FieldValue value = pick(header, field.getLabel(), field.getKey());
                    if (value != null && StringUtils.isNotEmpty(value.value)) {
                        result.fields.put(field.getKey(), value);
                        result.fieldLabels.put(field.getKey(), field.getLabel());
                    }
                }
            }
            result.recordCode = trim(json.getString("record_code"));
            result.tableName = trim(json.getString("table_name"));
            JSONArray dates = json.getJSONArray("dates");
            if (dates != null) {
                for (int i = 0; i < dates.size(); i++) {
                    JSONObject item = dates.getJSONObject(i);
                    if (item == null) continue;
                    String text = trim(firstString(item, "text", "date", "日期", "value"));
                    if (text.isEmpty()) continue;
                    DateHit hit = new DateHit();
                    hit.text = text;
                    hit.row = item.getInteger("row") != null ? item.getInteger("row")
                        : item.getInteger("序号");
                    hit.item = trim(firstString(item, "item", "检查项目", "工序"));
                    hit.column = normalizeColumn(firstString(item, "column", "字段", "field"));
                    Double confidence = item.getDouble("confidence");
                    hit.confidence = confidence == null ? 0.8d : Math.max(0d, Math.min(1d, confidence));
                    result.dates.add(hit);
                }
            }
        } catch (IOException e) {
            log.warn("视觉日期识别失败：{}", e.getMessage());
        }
        return result;
    }

    // ------------------------------------------------------------------
    // 探伤位置图标记
    // ------------------------------------------------------------------

    /**
     * 识别位置图上的手写标记。
     *
     * <p>定位精度靠“分块 + 网格”而不是把网格加得更密：实测同一张 p60，
     * 16×24 单张会让模型在 384 个格子里瞎猜（16 条里一半浮空），
     * 而 2×2 分块、每块仍是 8×12，等于字放大一倍、等效 16×24 的定位精度，20 条基本贴着笔画。</p>
     *
     * @param figure 位置图（底部可带一段图例文字）
     * @param rows 每块的网格行数
     * @param cols 每块的网格列数
     * @param legendPx 底部图例区高度（像素）
     * @param tiles 分块数（2 表示 2×2；1 表示整图一块）
     */
    public MarkResult detectMarks(BufferedImage figure, int rows, int cols, int legendPx, int tiles) {
        MarkResult result = new MarkResult();
        if (!isConfigured() || figure == null) return result;
        int n = tiles < 1 ? 1 : Math.min(tiles, 3);
        if (n == 1) return detectOne(figure, rows, cols, legendPx, 0d, 1d, 0d, 1d);

        double pad = 0.10d / n;
        List<MarkHit> all = new ArrayList<>();
        for (int ty = 0; ty < n; ty++) {
            for (int tx = 0; tx < n; tx++) {
                double x0 = Math.max(0d, (double) tx / n - pad);
                double x1 = Math.min(1d, (double) (tx + 1) / n + pad);
                double y0 = Math.max(0d, (double) ty / n - pad);
                double y1 = Math.min(1d, (double) (ty + 1) / n + pad);
                int px = (int) Math.round(figure.getWidth() * x0);
                int py = (int) Math.round(figure.getHeight() * y0);
                int pw = Math.max(1, (int) Math.round(figure.getWidth() * (x1 - x0)));
                int ph = Math.max(1, (int) Math.round(figure.getHeight() * (y1 - y0)));
                BufferedImage sub = figure.getSubimage(px, py,
                    Math.min(pw, figure.getWidth() - px), Math.min(ph, figure.getHeight() - py));
                // 图例只在下排图块里，别让上排去猜
                MarkResult part = detectOne(sub, rows, cols, y1 >= 0.999d ? legendPx : 0, x0, x1, y0, y1);
                all.addAll(part.getMarks());
                result.getLegend().putAll(part.getLegend());
            }
        }
        result.getMarks().addAll(dedupe(all));
        return result;
    }

    /** 识别一块图：返回的格号换算成整张位置图的比例坐标 */
    private MarkResult detectOne(BufferedImage piece, int rows, int cols, int legendPx,
                                 double x0, double x1, double y0, double y1) {
        MarkResult result = new MarkResult();
        byte[] jpeg;
        try {
            jpeg = toJpeg(overlayGrid(piece, rows, cols, legendPx), 0.9f);
        } catch (IOException e) {
            log.warn("位置图编码失败：{}", e.getClass().getSimpleName());
            return result;
        }
        String prompt = "这是一张转向架探伤位置图，图上已叠加 " + rows + " 行（A 到 " + (char) ('A' + rows - 1)
            + "，自上往下）× " + cols + " 列（1 到 " + cols + "，自左往右）的网格，"
            + "左侧字母是行号，顶部数字是列号。网格只覆盖上方位置图部分，最下方一窄条是图例文字，不属于网格。\n"
            + "图上手写的标记只有三种：○（圆圈）、→（箭头）、—（短横线或小波浪线）。\n"
            + "请做两件事：\n"
            + "1. 找出位置图上所有手写标记，按所在格子归类；\n"
            + "2. 如果图例（部位 → 符号，如“正面—”“反面○”）能看清，一并读出来。\n"
            + "只输出 JSON 对象，不要解释、不要 Markdown：\n"
            + "{\"legend\":{\"正面\":\"DASH\"},\"marks\":[{\"cell\":\"C4\",\"symbol\":\"CIRCLE\",\"confidence\":0.8}]}\n"
            + "symbol 只能是 CIRCLE、ARROW、DASH；同一格多个标记输出多条；没有标记就输出 {\"legend\":{},\"marks\":[]}。";
        try {
            JSONObject json = askJson(jpeg, prompt, 1500);
            if (json == null) return result;
            JSONObject legendJson = json.getJSONObject("legend");
            if (legendJson != null) {
                for (String key : legendJson.keySet()) {
                    String symbol = normalizeSymbol(legendJson.getString(key));
                    if (key != null && !key.isBlank() && symbol != null) result.legend.put(key.trim(), symbol);
                }
            }
            JSONArray array = json.getJSONArray("marks");
            if (array == null) return result;
            for (int i = 0; i < array.size(); i++) {
                JSONObject item = array.getJSONObject(i);
                if (item == null) continue;
                String cell = normalizeCell(item.getString("cell"), rows, cols);
                if (cell == null) continue;
                int row = cell.charAt(0) - 'A';
                int col = Integer.parseInt(cell.substring(1));
                MarkHit hit = new MarkHit();
                hit.cell = cell;
                hit.symbol = normalizeSymbol(item.getString("symbol"));
                // 格子中心换算回整张位置图的相对坐标
                hit.xPct = x0 + (col - 0.5d) / cols * (x1 - x0);
                hit.yPct = y0 + (row + 0.5d) / rows * (y1 - y0);
                Double confidence = item.getDouble("confidence");
                hit.confidence = confidence == null ? 0.6d : Math.max(0d, Math.min(1d, confidence));
                result.marks.add(hit);
            }
        } catch (IOException e) {
            log.warn("视觉标记识别失败：{}", e.getMessage());
        }
        return result;
    }

    /** 分块的重叠区会把同一个标记报两遍，这里按“同符号 + 位置很近”去重 */
    private static List<MarkHit> dedupe(List<MarkHit> marks) {
        List<MarkHit> kept = new ArrayList<>();
        for (MarkHit mark : marks) {
            MarkHit duplicate = null;
            for (MarkHit exist : kept) {
                if (exist.symbol != null && exist.symbol.equals(mark.symbol)
                    && Math.abs(exist.xPct - mark.xPct) < 0.035d
                    && Math.abs(exist.yPct - mark.yPct) < 0.045d) {
                    duplicate = exist;
                    break;
                }
            }
            if (duplicate == null) {
                kept.add(mark);
            } else if (mark.confidence > duplicate.confidence) {
                duplicate.xPct = mark.xPct;
                duplicate.yPct = mark.yPct;
                duplicate.confidence = mark.confidence;
            }
        }
        return kept;
    }

    // ------------------------------------------------------------------
    // 底层调用
    // ------------------------------------------------------------------

    /** 调一次模型并解析 JSON 对象，解析失败会重试；全部失败返回 null */
    private JSONObject askJson(byte[] jpeg, String prompt, int maxTokens) throws IOException {
        IOException last = null;
        for (int attempt = 0; attempt < Math.max(1, retries); attempt++) {
            String content = ask(jpeg, prompt, maxTokens);
            JSONObject json = extractObject(content);
            if (json != null) return json;
            last = new IOException("模型没有返回可用 JSON：" + limit(content, 120));
            log.debug("视觉返回无法解析，第{}次重试：{}", attempt + 1, limit(content, 120));
        }
        throw last == null ? new IOException("视觉模型无响应") : last;
    }

    /** 选主/备模型依次尝试，空内容与限流都算失败 */
    private String ask(byte[] jpeg, String prompt, int maxTokens) throws IOException {
        List<String> chain = new ArrayList<>();
        boolean fallbackFirst = fallbackModel != null && !fallbackModel.isBlank()
            && System.currentTimeMillis() < preferFallbackUntil;
        if (fallbackFirst) {
            chain.add(fallbackModel);
            chain.add(model);
        } else {
            chain.add(model);
            if (fallbackModel != null && !fallbackModel.isBlank()) chain.add(fallbackModel);
        }
        IOException last = null;
        for (String current : chain) {
            if (current == null || current.isBlank()) continue;
            for (int attempt = 0; attempt < Math.max(1, retries); attempt++) {
                try {
                    String content = request(current, jpeg, prompt, maxTokens);
                    if (content != null && !content.isBlank()) return content;
                    last = new IOException("模型返回空内容（" + current + "）");
                } catch (OverloadException e) {
                    markOverloaded(current);
                    last = e;
                    break;
                } catch (IOException e) {
                    last = e;
                }
                sleep(600L * (attempt + 1));
            }
        }
        throw last == null ? new IOException("视觉模型未配置") : last;
    }

    private void markOverloaded(String current) {
        if (fallbackModel == null || fallbackModel.isBlank() || fallbackModel.equals(current)) return;
        log.warn("视觉模型 {} 触发限流，接下来 10 分钟优先用 {}", current, fallbackModel);
        preferFallbackUntil = System.currentTimeMillis() + 10 * 60 * 1000L;
    }

    /** 真正发一次 HTTP 请求 */
    private String request(String currentModel, byte[] jpeg, String prompt, int maxTokens) throws IOException {
        JSONObject body = new JSONObject();
        body.put("model", currentModel);
        body.put("temperature", 0);
        body.put("max_tokens", maxTokens);
        body.put("messages", messages(jpeg, prompt));
        if (disableThinking && !thinkingUnsupported) {
            JSONObject thinking = new JSONObject();
            thinking.put("type", "disabled");
            body.put("thinking", thinking);
        }
        String url = baseUrl.endsWith("/") ? baseUrl + "chat/completions" : baseUrl + "/chat/completions";
        Response response = post(url, body);
        // 老服务商不认 thinking 参数会回 400，去掉再试一次
        if (response.status == 400 && body.containsKey("thinking")
            && (response.text.contains("thinking") || response.text.contains("parameter"))) {
            log.info("服务端不支持 thinking 参数，改回默认思考模式");
            thinkingUnsupported = true;
            body.remove("thinking");
            response = post(url, body);
        }
        if (response.status == 429 || response.text.contains("1305")
            || response.text.contains("访问量过大") || response.text.contains("rate limit")) {
            throw new OverloadException("视觉服务限流（HTTP " + response.status + "）：" + limit(response.text, 120));
        }
        if (response.status < 200 || response.status >= 300) {
            throw new IOException("视觉服务返回错误（HTTP " + response.status + "）：" + limit(response.text, 160));
        }
        JSONObject json = JSON.parseObject(response.text);
        JSONArray choices = json == null ? null : json.getJSONArray("choices");
        if (choices == null || choices.isEmpty()) return "";
        JSONObject first = choices.getJSONObject(0);
        JSONObject out = first == null ? null : first.getJSONObject("message");
        if (out == null) return "";
        Object value = out.get("content");
        if (value instanceof JSONArray) {
            StringBuilder merged = new StringBuilder();
            for (Object part : (JSONArray) value) {
                if (part instanceof JSONObject) merged.append(((JSONObject) part).getString("text"));
            }
            return merged.toString();
        }
        return value == null ? "" : String.valueOf(value);
    }

    /** 组装 OpenAI 兼容的多模态消息体 */
    private static JSONArray messages(byte[] jpeg, String prompt) {
        JSONObject image = new JSONObject();
        image.put("url", "data:image/jpeg;base64," + Base64.getEncoder().encodeToString(jpeg));
        JSONObject imagePart = new JSONObject();
        imagePart.put("type", "image_url");
        imagePart.put("image_url", image);
        JSONObject textPart = new JSONObject();
        textPart.put("type", "text");
        textPart.put("text", prompt);
        JSONArray content = new JSONArray();
        content.add(textPart);
        content.add(imagePart);
        JSONObject message = new JSONObject();
        message.put("role", "user");
        message.put("content", content);
        JSONArray messages = new JSONArray();
        messages.add(message);
        return messages;
    }

    private Response post(String url, JSONObject body) throws IOException {
        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection) new URL(url).openConnection();
            connection.setRequestMethod("POST");
            connection.setDoOutput(true);
            connection.setConnectTimeout(15_000);
            connection.setReadTimeout(Math.max(30, timeoutSeconds) * 1000);
            connection.setRequestProperty("Content-Type", "application/json");
            connection.setRequestProperty("Authorization", "Bearer " + apiKey);
            connection.setRequestProperty("Accept", "application/json");
            try (OutputStream out = connection.getOutputStream()) {
                out.write(JSON.toJSONBytes(body));
            }
            int status = connection.getResponseCode();
            InputStream stream = status >= 200 && status < 300
                ? connection.getInputStream() : connection.getErrorStream();
            StringBuilder text = new StringBuilder();
            if (stream != null) {
                try (BufferedReader reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = reader.readLine()) != null) text.append(line);
                }
            }
            return new Response(status, text.toString());
        } finally {
            if (connection != null) connection.disconnect();
        }
    }

    /** 一次 HTTP 结果 */
    private static final class Response {
        private final int status;
        private final String text;

        private Response(int status, String text) {
            this.status = status;
            this.text = text == null ? "" : text;
        }
    }

    /** 从回复里抠出 JSON 对象，容忍 ```json 包裹、前后说明、尾随逗号 */
    private static JSONObject extractObject(String content) {
        if (content == null) return null;
        int start = content.indexOf('{');
        int end = content.lastIndexOf('}');
        if (start < 0 || end <= start) return null;
        String body = content.substring(start, end + 1);
        try {
            return JSON.parseObject(body);
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** 字段值可能是 {"value","confidence"} 也可能直接是字符串，两种都认 */
    private static FieldValue pick(JSONObject json, String label, String key) {
        for (String name : new String[]{label, key}) {
            if (name == null || !json.containsKey(name)) continue;
            Object raw = json.get(name);
            if (raw == null) return null;
            if (raw instanceof JSONObject) {
                JSONObject node = (JSONObject) raw;
                String text = trim(node.getString("value"));
                if (text.isEmpty()) {
                    text = trim(node.getString("text"));
                }
                return new FieldValue(key, label, text, node.getDouble("confidence"));
            }
            return new FieldValue(key, label, trim(String.valueOf(raw)), null);
        }
        return null;
    }

    private static String firstString(JSONObject json, String... keys) {
        for (String key : keys) {
            String value = json.getString(key);
            if (StringUtils.isNotEmpty(value)) return value;
        }
        return null;
    }

    private static String normalizeColumn(String value) {
        String text = value == null ? "" : value.replace(" ", "");
        if (text.isEmpty()) return "自检时间";
        if (text.contains("自检")) return "自检时间";
        if (text.contains("互检")) return "互检时间";
        if (text.contains("专检")) return "专检时间";
        return "自检时间";
    }

    private static String normalizeCell(String value, int rows, int cols) {
        if (value == null) return null;
        String text = value.trim().toUpperCase(Locale.ROOT).replace(" ", "");
        if (text.length() < 2) return null;
        char row = text.charAt(0);
        if (row < 'A' || row >= 'A' + rows) return null;
        try {
            int col = Integer.parseInt(text.substring(1).replaceAll("[^0-9]", ""));
            if (col < 1 || col > cols) return null;
            return String.valueOf(row) + col;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static String normalizeSymbol(String value) {
        String text = value == null ? "" : value.trim().toUpperCase(Locale.ROOT);
        for (String symbol : SYMBOLS) {
            if (text.contains(symbol)) return symbol;
        }
        if (text.contains("圈") || text.contains("○") || text.equals("O") || text.equals("0")) return "CIRCLE";
        if (text.contains("箭") || text.contains("→") || text.contains(">")) return "ARROW";
        if (text.contains("横") || text.contains("—") || text.contains("-")) return "DASH";
        return null;
    }

    /**
     * 在位置图上叠网格与行列标号：左侧留白写 A–H，顶部留白写 1–12。
     *
     * <p>标号写在留白里而不是压在图上，避免挡住笔画；底部 legendPx 高的图例区不画网格。</p>
     */
    private static BufferedImage overlayGrid(BufferedImage figure, int rows, int cols, int legendPx) {
        int maxSide = Math.max(figure.getWidth(), figure.getHeight());
        double scale = maxSide > MAX_SIDE ? (double) MAX_SIDE / maxSide : 1d;
        int width = Math.max(1, (int) Math.round(figure.getWidth() * scale));
        int height = Math.max(1, (int) Math.round(figure.getHeight() * scale));
        int gridHeight = Math.max(1, height - (int) Math.round(legendPx * scale));
        int margin = Math.max(28, width / 32);
        BufferedImage canvas = new BufferedImage(width + margin, height + margin, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = canvas.createGraphics();
        try {
            graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            graphics.setColor(Color.WHITE);
            graphics.fillRect(0, 0, canvas.getWidth(), canvas.getHeight());
            graphics.drawImage(figure, margin, margin, width, height, null);

            graphics.setFont(new Font(Font.SANS_SERIF, Font.BOLD, Math.max(12, margin / 2)));
            graphics.setStroke(new BasicStroke(1.2f));
            for (int r = 0; r <= rows; r++) {
                int y = margin + (int) Math.round((double) gridHeight * r / rows);
                graphics.setColor(new Color(220, 60, 60, 140));
                graphics.drawLine(margin, y, margin + width, y);
                if (r < rows) {
                    graphics.setColor(new Color(30, 120, 90));
                    String label = String.valueOf((char) ('A' + r));
                    int textY = margin + (int) Math.round((double) gridHeight * (r + 0.5) / rows) + margin / 6;
                    graphics.drawString(label, Math.max(2, margin / 3), textY);
                }
            }
            for (int c = 0; c <= cols; c++) {
                int x = margin + (int) Math.round((double) width * c / cols);
                graphics.setColor(new Color(220, 60, 60, 140));
                graphics.drawLine(x, margin, x, margin + gridHeight);
                if (c < cols) {
                    graphics.setColor(new Color(30, 120, 90));
                    String label = String.valueOf(c + 1);
                    int textX = margin + (int) Math.round((double) width * (c + 0.5) / cols) - margin / 8;
                    graphics.drawString(label, textX, Math.max(margin - 4, margin / 2));
                }
            }
        } finally {
            graphics.dispose();
        }
        return canvas;
    }

    static byte[] toJpeg(BufferedImage image, float quality) throws IOException {
        BufferedImage canvas = image;
        if (canvas.getType() != BufferedImage.TYPE_INT_RGB) {
            canvas = new BufferedImage(image.getWidth(), image.getHeight(), BufferedImage.TYPE_INT_RGB);
            Graphics2D graphics = canvas.createGraphics();
            graphics.setColor(Color.WHITE);
            graphics.fillRect(0, 0, image.getWidth(), image.getHeight());
            graphics.drawImage(image, 0, 0, null);
            graphics.dispose();
        }
        try (ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            ImageIO.write(canvas, "jpg", out);
            return out.toByteArray();
        }
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static int clamp(int value, int min, int max) {
        return value < min ? min : (value > max ? max : value);
    }

    private static String trim(String value) {
        return value == null ? "" : value.trim();
    }

    private static String limit(String text, int max) {
        if (text == null) return "";
        return text.length() <= max ? text : text.substring(0, max);
    }

    /** 服务端限流，单独一类，便于直接切兜底模型 */
    private static final class OverloadException extends IOException {
        private OverloadException(String message) {
            super(message);
        }
    }

    /** 一个字段的识别结果 */
    public static final class FieldValue {
        private final String key;
        private final String label;
        private final String value;
        private final Double confidence;

        FieldValue(String key, String label, String value, Double confidence) {
            this.key = key;
            this.label = label;
            this.value = value == null ? "" : value;
            // 模型自报的置信度动辄 1.0，没有参考意义，封顶 0.9 提醒复核
            this.confidence = confidence == null ? null : Math.min(0.9d, Math.max(0d, confidence));
        }

        public String getKey() {
            return key;
        }

        public String getLabel() {
            return label;
        }

        public String getValue() {
            return value;
        }

        public Double getConfidence() {
            return confidence;
        }
    }

    /** 表体里的一条日期 */
    public static final class DateHit {
        private Integer row;
        private String item;
        private String column;
        private String text;
        private Double confidence;

        public Integer getRow() {
            return row;
        }

        public String getItem() {
            return item;
        }

        public String getColumn() {
            return column;
        }

        public String getText() {
            return text;
        }

        public Double getConfidence() {
            return confidence;
        }
    }

    /** 涂装页一次识别的结果：表头字段 + 日期 */
    public static final class CoatingResult {
        private final Map<String, FieldValue> fields = new LinkedHashMap<>();
        private final Map<String, String> fieldLabels = new LinkedHashMap<>();
        private String recordCode;
        private String tableName;
        private final List<DateHit> dates = new ArrayList<>();

        public Map<String, FieldValue> getFields() {
            return fields;
        }

        public Map<String, String> getFieldLabels() {
            return fieldLabels;
        }

        public String getRecordCode() {
            return recordCode;
        }

        public String getTableName() {
            return tableName;
        }

        public List<DateHit> getDates() {
            return dates;
        }
    }

    /** 位置图上的一个格子级候选 */
    public static final class MarkHit {
        private String cell;
        private String symbol;
        private double confidence;
        /** 相对整张位置图的中心坐标（分块时已换算回来） */
        private double xPct;
        private double yPct;

        public String getCell() {
            return cell;
        }

        public String getSymbol() {
            return symbol;
        }

        public double getConfidence() {
            return confidence;
        }

        public double getxPct() {
            return xPct;
        }

        public double getyPct() {
            return yPct;
        }
    }

    /** 标记识别结果：候选 + 图例（部位 → 符号） */
    public static final class MarkResult {
        private final List<MarkHit> marks = new ArrayList<>();
        private final Map<String, String> legend = new LinkedHashMap<>();

        public List<MarkHit> getMarks() {
            return marks;
        }

        public Map<String, String> getLegend() {
            return legend;
        }
    }
}
