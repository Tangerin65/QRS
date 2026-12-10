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
 * @author member6
 */
//VisionStructClient 类，用来配置和管理视觉大模型 API 的调用参数
@Component
//告诉 Spring：这个类需要交给 Spring 管理，创建对象并放入 IoC 容器中,加上@Component 后，Spring 会自动创建对象
public class VisionStructClient {
    private static final Logger log = LoggerFactory.getLogger(VisionStructClient.class);

    public static final int MAX_SIDE = 1600;//图片最大边长
    private static final String[] SYMBOLS = {"CIRCLE", "ARROW", "DASH"};
    //允许识别的符号为(圆圈,箭头和横线)

    //从application.yml配置文件读取参数
    @Value("${vision.ocr.enabled:true}")
    private boolean enabled;//是否启用视觉识别

    @Value("${vision.ocr.base-url:}")
    private String baseUrl;//API 请求地址

    @Value("${vision.ocr.api-key:}")
    private String apiKey;//API 密钥

    @Value("${vision.ocr.model:}")
    private String model;//主要模型名称

    @Value("${vision.ocr.fallback-model:}")
    private String fallbackModel;//备用模型

    @Value("${vision.ocr.timeout-seconds:120}")
    private int timeoutSeconds;//请求超时时间

    @Value("${vision.ocr.retries:3}")
    private int retries;//失败重试次数

    /**
     * 是否关闭“思考”。glm-4.6v 这类带思考的模型，思考 token 也算在 max_tokens 里，
     * 不关的话经常 has_content=false、finish_reason=length（实测 40 token 全被思考吃光）；
     * 关掉后同一张图 5 token 就答完。个别服务商不认这个参数，遇到 400 会自动退回去。
     */
    @Value("${vision.ocr.disable-thinking:true}")
    private boolean disableThinking;//是否关闭模型思考模式

    /** 服务商不认 thinking 参数时置为 true，后续不再带 */
    private volatile boolean thinkingUnsupported = false;

    /** 主模型限流后，到什么时候之前优先用兜底模型 */
    private volatile long preferFallbackUntil = 0L;//优先使用备用模型的截止时间

    //判断 API 配置是否完整
    public boolean isConfigured() {
        return enabled && StringUtils.isNotEmpty(baseUrl) && StringUtils.isNotEmpty(apiKey)
            && StringUtils.isNotEmpty(model);
    }

    public String getModel() {
        return model;
    }//获取模型名称

   //把一张铁路车辆检修 PDF 页面顶部的图片发送给视觉大模型
   // 让模型判断这一页属于探伤记录、涂装记录，还是其他类型。
    public String classify(byte[] jpeg) {
        if (!isConfigured() || jpeg == null || jpeg.length == 0) return null;
        //检查图片和配置是否有效
        String prompt = "这是一份铁路车辆检修 PDF 的页面顶部（版头）。请判断这一页属于哪一类：\n"
            + "PROBE：构架（转向架）探伤记录单，标题含“构架探伤记录”“磁粉探伤”，页面有探伤位置图。\n"
            + "COATING：产品质量确认表，或涂装/腻子/打磨/中涂/面漆/清漆/喷涂等工序记录表。\n"
            + "OTHER：其它（包括摇枕、弹簧托梁等其它部件的探伤记录）。\n"
            + "只回答一个英文单词：PROBE、COATING 或 OTHER。不要解释，不要标点。";
        try {
            String content = ask(jpeg, prompt, 40);
            //调用视觉大模型
            String text = content == null ? "" : content.toUpperCase(Locale.ROOT);
            //处理 AI 返回的结果,把字符串转换为大写。
            if (text.contains("PROBE")) return "PROBE";
            if (text.contains("COATING")) return "COATING";
            if (text.contains("OTHER")) return "OTHER";
        } catch (IOException e) {
            log.warn("视觉分类失败：{}", e.getMessage());
        }
        return null;
    }

    //把转向架探伤记录中的手写内容识别出来，并按照指定字段整理成 JSON，最后转换成 Java 对象。
    //传入参数(需要识别的图片,需要识别的字段信息列表:车辆编号,初探日期...)
    public List<FieldValue> readFields(byte[] jpeg, List<TemplateRegistry.FieldLabel> fields) {
        List<FieldValue> result = new ArrayList<>();//创建结果集合
        if (fields == null || fields.isEmpty()) return result;
        if (!isConfigured() || jpeg == null || jpeg.length == 0) return result;

        StringBuilder labels = new StringBuilder();
        //构建 labels整理需要识别的字段名称,如:车辆编号、初探日期、初探时间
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
//          //向模型提问，并将返回结果解析为 JSON
            if (json == null) return result;
            for (TemplateRegistry.FieldLabel field : fields) {//遍历字段，逐个提取识别结果
                FieldValue value = pick(json, field.getLabel(), field.getKey());
                //从 AI 返回的 JSON 中找到初探日期对应的识别结果，并将它转换成 FieldValue 对象。
                result.add(new FieldValue(field.getKey(), field.getLabel(), value == null ? "" : value.value,
                    value == null ? null : value.confidence));
                //将结果添加到 result
            }
        } catch (IOException e) {
            log.warn("视觉字段识别失败：{}", e.getMessage());
        }
        return result;
    }

    //让视觉大模型读取一张产品质量确认表，并从中提取三类信息：
    //表头字段：例如产品名称、产品编号、规格型号。表格基本信息：例如记录编号、表格标题。
    //表体日期：识别每一道工序对应的自检、互检、专检日期
    //传入参数(需要识别的图片,需要识别的字段信息列表:车辆编号,初探日期...)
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
            //从 AI 返回的 JSON 中，取出 header 对应的对象。
            if (header != null) {
                for (TemplateRegistry.FieldLabel field : headerFields) {
                    FieldValue value = pick(header, field.getLabel(), field.getKey());
                    //它调用 pick() 方法，从 header 中提取某个字段的识别结果
                    if (value != null && StringUtils.isNotEmpty(value.value)) {
                        result.fields.put(field.getKey(), value);
                        result.fieldLabels.put(field.getKey(), field.getLabel());
                        //把识别结果放入 result.fields,保存内部 key 和中文显示名称之间的对应关系
                    }
                }
            }
            result.recordCode = trim(json.getString("record_code"));//读取记录编号
            result.tableName = trim(json.getString("table_name"));//读取表格标题
            JSONArray dates = json.getJSONArray("dates");//读取表体日期数组 dates
            if (dates != null) {
                for (int i = 0; i < dates.size(); i++) {
                    //使用 for 循环，逐条处理日期记录
                    JSONObject item = dates.getJSONObject(i);
                    if (item == null) continue;
                    String text = trim(firstString(item, "text", "date", "日期", "value"));//读取日期文本
                    if (text.isEmpty()) continue;
                    DateHit hit = new DateHit();//Java 中专门用来表示一条日期识别结果的数据对象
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

    //detectMarks() 是让视觉大模型识别探伤位置图中的标记，例如圆圈、箭头、虚线等，并记录这些标记的位置
    //把一张比较大的探伤位置图切成若干小图块，分别交给 AI 识别，最后把所有图块的识别结果合并，并去除重复标记
    //传入参数(探伤位置图,网格行数,网格列数,图例区域像素高度,把图片划分成多少份)
    public MarkResult detectMarks(BufferedImage figure, int rows, int cols, int legendPx, int tiles) {
        MarkResult result = new MarkResult();
        //创建一个空的结果对象,后面识别出的标记都会被放进这个对象中
        if (!isConfigured() || figure == null) return result;
        int n = tiles < 1 ? 1 : Math.min(tiles, 3);
        //确定图片切分数量 n,限制每个方向最多切成 3 份，最少切成 1 份。
        if (n == 1) return detectOne(figure, rows, cols, legendPx, 0d, 1d, 0d, 1d);
        //如果不需要切图，直接识别
        double pad = 0.10d / n;
        //计算切图时的边缘留白 pad,让相邻图块有一部分重叠，减少标记被切开的情况
        List<MarkHit> all = new ArrayList<>();
        //创建一个集合，保存所有图块的识别结果.去重之后才放result
        for (int ty = 0; ty < n; ty++) {
            for (int tx = 0; tx < n; tx++) {
                //开始双重循环，逐块处理图片
                double x0 = Math.max(0d, (double) tx / n - pad);//左边界
                double x1 = Math.min(1d, (double) (tx + 1) / n + pad);//右边界
                double y0 = Math.max(0d, (double) ty / n - pad);//上边界
                double y1 = Math.min(1d, (double) (ty + 1) / n + pad);//下边界
                int px = (int) Math.round(figure.getWidth() * x0);
                int py = (int) Math.round(figure.getHeight() * y0);
                //把归一化坐标转换成实际像素坐标
                int pw = Math.max(1, (int) Math.round(figure.getWidth() * (x1 - x0)));
                int ph = Math.max(1, (int) Math.round(figure.getHeight() * (y1 - y0)));
                //计算裁剪区域的宽度和高度
                BufferedImage sub = figure.getSubimage(px, py,
                    Math.min(pw, figure.getWidth() - px), Math.min(ph, figure.getHeight() - py));
                // 真正裁剪图片
                MarkResult part = detectOne(sub, rows, cols, y1 >= 0.999d ? legendPx : 0, x0, x1, y0, y1);
                //调用 detectOne() 识别当前图块
                all.addAll(part.getMarks());//收集每个图块的识别结果
                result.getLegend().putAll(part.getLegend());
            }
        }
        result.getMarks().addAll(dedupe(all));//所有图块处理完成后，去重
        return result;
    }

    //detectMarks() 主要负责切图、分配图块、合并结果和去重
    // 而这个 detectOne() 才是真正负责识别单张图片中圆圈、箭头、短横线等标记的方法。
    private MarkResult detectOne(BufferedImage piece, int rows, int cols, int legendPx,
                                 double x0, double x1, double y0, double y1) {
        //方法定义：接收一张图片和它在原图中的位置
        MarkResult result = new MarkResult();//初始化结果对象
        byte[] jpeg;
        try {
            jpeg = toJpeg(overlayGrid(piece, rows, cols, legendPx), 0.9f);//overlayGrid()：给图片叠加网格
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
            JSONObject json = askJson(jpeg, prompt, 1500);//调用视觉模型，获取识别结果
            if (json == null) return result;
            JSONObject legendJson = json.getJSONObject("legend");//提取图例信息 legend
            if (legendJson != null) {
                for (String key : legendJson.keySet()) {
                    String symbol = normalizeSymbol(legendJson.getString(key));
                    if (key != null && !key.isBlank() && symbol != null) result.legend.put(key.trim(), symbol);
                }
            }
            JSONArray array = json.getJSONArray("marks");//提取标记数组 marks
            if (array == null) return result;
            for (int i = 0; i < array.size(); i++) {
                JSONObject item = array.getJSONObject(i);//取出当前这条标记记录。
                if (item == null) continue;
                String cell = normalizeCell(item.getString("cell"), rows, cols);//规范化格子编号 cell
                if (cell == null) continue;
                int row = cell.charAt(0) - 'A';
                int col = Integer.parseInt(cell.substring(1));
                //把格子编号拆成行号和列号
                MarkHit hit = new MarkHit();//创建 MarkHit-一条具体的探伤标记记录。
                hit.cell = cell;//保存格子编号
                hit.symbol = normalizeSymbol(item.getString("symbol"));//读取 AI 返回的标记类型，并进行规范化。
                hit.xPct = x0 + (col - 0.5d) / cols * (x1 - x0);
                hit.yPct = y0 + (row + 0.5d) / rows * (y1 - y0);
                //计算标记在原始大图中的相对坐标
                Double confidence = item.getDouble("confidence");//读取置信度 confidence
                hit.confidence = confidence == null ? 0.6d : Math.max(0d, Math.min(1d, confidence));
                result.marks.add(hit);
            }
        } catch (IOException e) {
            log.warn("视觉标记识别失败：{}", e.getMessage());
        }
        return result;
    }

    //将视觉大模型识别出来的标记去重，避免同一个标记因为图片分块重叠而被识别多次。
    //如果没有重复，就保留当前标记; 如果发现重复，保留置信度更高的那个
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

    //多次调用视觉大模型，尝试获取模型返回的 JSON。
    //如果模型返回的内容无法解析成 JSON，就重新请求；如果多次尝试仍然失败，就抛出异常。
    private JSONObject askJson(byte[] jpeg, String prompt, int maxTokens) throws IOException {
        IOException last = null;
        for (int attempt = 0; attempt < Math.max(1, retries); attempt++) {//for 循环：控制重试次数
            String content = ask(jpeg, prompt, maxTokens);//调用 ask() 请求视觉大模型
            JSONObject json = extractObject(content);//extractObject()：将文本转换成 JSON 对象
            if (json != null) return json;
            last = new IOException("模型没有返回可用 JSON：" + limit(content, 120));
            log.debug("视觉返回无法解析，第{}次重试：{}", attempt + 1, limit(content, 120));
        }
        throw last == null ? new IOException("视觉模型无响应") : last;
    }

    //真正负责选择模型、发送请求、处理失败、重试和切换备用模型
    private String ask(byte[] jpeg, String prompt, int maxTokens) throws IOException {
        List<String> chain = new ArrayList<>();//创建模型调用顺序
        boolean fallbackFirst = fallbackModel != null && !fallbackModel.isBlank()
            && System.currentTimeMillis() < preferFallbackUntil;
        //如果备用模型已配置，并且当前还处于优先使用备用模型的时间窗口内，那么 fallbackFirst 就为 true
        if (fallbackFirst) {//优先使用备用模型
            chain.add(fallbackModel);
            chain.add(model);
        } else {
            chain.add(model);//正常使用主模型
            if (fallbackModel != null && !fallbackModel.isBlank()) chain.add(fallbackModel);
        }
        IOException last = null;
        for (String current : chain) {//第一层循环：遍历模型
            if (current == null || current.isBlank()) continue;
            for (int attempt = 0; attempt < Math.max(1, retries); attempt++) {//第二层循环：对当前模型进行重试
                try {
                    String content = request(current, jpeg, prompt, maxTokens);//真正执行一次模型请求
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

    //当当前使用的视觉大模型触发 API 限流时，暂时切换到备用模型，并且在接下来的 10 分钟内优先使用备用模型
    private void markOverloaded(String current) {
        if (fallbackModel == null || fallbackModel.isBlank() || fallbackModel.equals(current)) return;
        log.warn("视觉模型 {} 触发限流，接下来 10 分钟优先用 {}", current, fallbackModel);
        preferFallbackUntil = System.currentTimeMillis() + 10 * 60 * 1000L;
        //记录一个时间点，表示从现在开始 10 分钟之后，备用模型优先使用的时间就到期了
    }

    //视觉大模型服务中真正向 AI 服务商发送 HTTP 请求，并接收模型回答的核心方法
    private String request(String currentModel, byte[] jpeg, String prompt, int maxTokens) throws IOException {
        JSONObject body = new JSONObject();
        //创建 JSON 请求对象,也就是先准备一个请求数据包，然后把需要的参数逐个放进去。
        body.put("model", currentModel);
        body.put("temperature", 0);//设置模型生成内容的随机性,温度为 0：希望每次识别结果尽可能一致
        body.put("max_tokens", maxTokens);
        body.put("messages", messages(jpeg, prompt));
        if (disableThinking && !thinkingUnsupported) {
            //项目希望关闭思考模式 && 服务商目前没有被判定为不支持该参数
            JSONObject thinking = new JSONObject();
            thinking.put("type", "disabled");//设置思考模式为 disabled
            body.put("thinking", thinking);
        }
        String url = baseUrl.endsWith("/") ? baseUrl + "chat/completions" : baseUrl + "/chat/completions";
        //拼接 API 地址
        Response response = post(url, body);//真正发送请求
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
        //从服务商返回的数据中，提取 AI 真正生成的文字。
        JSONObject json = JSON.parseObject(response.text);//将响应文本解析为 JSON 对象
        JSONArray choices = json == null ? null : json.getJSONArray("choices");
        if (choices == null || choices.isEmpty()) return "";
        JSONObject first = choices.getJSONObject(0);
        //从 choices 中获取第一个回答，再找到 message.content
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
        //兼容字符串和数组两种 content 格式，最终返回 AI 生成的文本
    }

    //将用户上传的图片和文字提示词组合成符合视觉大模型 API 格式的 JSON 消息，然后返回给 request() 方法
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

    //Java 程序如何把 JSON 请求发送到 AI 服务商，并把服务商返回的数据读取回来？
    private Response post(String url, JSONObject body) throws IOException {
        HttpURLConnection connection = null;//初始化连接对象
        try {
            connection = (HttpURLConnection) new URL(url).openConnection();//根据 URL 创建连接
            connection.setRequestMethod("POST");//设置请求方式-提交数据
            connection.setDoOutput(true);//允许当前 HTTP 连接向服务器输出数据
            connection.setConnectTimeout(15_000);//设置连接超时时间
            connection.setReadTimeout(Math.max(30, timeoutSeconds) * 1000);//设置读取超时时间
            connection.setRequestProperty("Content-Type", "application/json");
            //设置 Content-Type,我发送给你的请求体，采用 JSON 格式
            connection.setRequestProperty("Authorization", "Bearer " + apiKey);
            //AI 服务商通常要求调用者提供 API Key，证明你有权限使用它的服务
            connection.setRequestProperty("Accept", "application/json");
            //我发送 JSON 格式的数据，也希望你返回 JSON 格式的数据
            try (OutputStream out = connection.getOutputStream()) {
                out.write(JSON.toJSONBytes(body));//获取输出流并发送数据
            }
            int status = connection.getResponseCode();//获取 HTTP 状态码
            InputStream stream = status >= 200 && status < 300
                ? connection.getInputStream() : connection.getErrorStream();
            //根据状态码选择输入流
            StringBuilder text = new StringBuilder();
            //将接下来读取到的响应数据拼接成一个完整的字符串
            if (stream != null) {
                try (BufferedReader reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = reader.readLine()) != null) text.append(line);
                    //循环读取服务器返回的数据
                }
            }
            return new Response(status, text.toString());//创建并返回 Response
        } finally {
            if (connection != null) connection.disconnect();
        }
    }

    //把 HTTP 请求返回的两个重要信息——状态码（status）和响应内容（text）
    // 封装到一个对象中，方便其他方法使用。
    private static final class Response {
        private final int status;
        private final String text;

        private Response(int status, String text) {
            this.status = status;
            this.text = text == null ? "" : text;
        }
    }

    //从一段字符串中提取出 JSON 对象，并尝试把它转换成 Java 可以操作的 JSONObject 对象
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

    //这段 pick() 方法主要是用来从视觉大模型返回的 JSON 对象中
    // 提取某个字段的识别结果，并将它封装成 FieldValue 对象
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

    //这个 firstString() 方法的作用是：按照给定的字段名称顺序
    // 从 JSONObject 中依次查找字符串，找到第一个非空字符串就返回；如果全部找不到，就返回 null。
    private static String firstString(JSONObject json, String... keys) {
        for (String key : keys) {
            String value = json.getString(key);
            if (StringUtils.isNotEmpty(value)) return value;
        }
        return null;
    }

    //这个 normalizeColumn() 方法的作用是：将输入的列名称进行标准化，统一转换成系统规定的列名称。
    private static String normalizeColumn(String value) {
        String text = value == null ? "" : value.replace(" ", "");
        if (text.isEmpty()) return "自检时间";
        if (text.contains("自检")) return "自检时间";
        if (text.contains("互检")) return "互检时间";
        if (text.contains("专检")) return "专检时间";
        return "自检时间";
    }

    //这个 normalizeCell() 方法的作用是：将输入的单元格编号进行标准化，并检查它是否在指定的表格范围内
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

    //段代码的作用是：将输入的各种符号描述统一转换成程序内部规定的标准符号名称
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

    //给一张图片叠加网格线，并且在网格的左侧标注行号（A、B、C……），在网格的上方标注列号（1、2、3……）
    private static BufferedImage overlayGrid(BufferedImage figure, int rows, int cols, int legendPx) {
        //传入参数(原始图片,网格行数,网格列数,原图底部像素高度)
        int maxSide = Math.max(figure.getWidth(), figure.getHeight());//获取图片最长的一边
        double scale = maxSide > MAX_SIDE ? (double) MAX_SIDE / maxSide : 1d;//计算缩放比例
        int width = Math.max(1, (int) Math.round(figure.getWidth() * scale));
        int height = Math.max(1, (int) Math.round(figure.getHeight() * scale));
        //计算缩放后的宽度和高度
        int gridHeight = Math.max(1, height - (int) Math.round(legendPx * scale));//计算网格实际覆盖的高度
        int margin = Math.max(28, width / 32);//计算画布边距
        BufferedImage canvas = new BufferedImage(width + margin, height + margin, BufferedImage.TYPE_INT_RGB);
        //创建一张新的画布:创建新画布 → 将原始图片绘制进去 → 在新画布上叠加网格和标签。
        Graphics2D graphics = canvas.createGraphics();//创建画笔
        try {
            graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            //开启抗锯齿,绘制一条斜线时，由于屏幕由一个个像素组成，斜线边缘可能出现阶梯状的效果。
            //开启抗锯齿后，程序会通过颜色过渡让边缘看起来更加平滑
            graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            graphics.setColor(Color.WHITE);//设置白色画笔
            graphics.fillRect(0, 0, canvas.getWidth(), canvas.getHeight());//把整张画布填充成白色
            graphics.drawImage(figure, margin, margin, width, height, null);//把原始图片绘制到画布上
            graphics.setFont(new Font(Font.SANS_SERIF, Font.BOLD, Math.max(12, margin / 2)));
            graphics.setStroke(new BasicStroke(1.2f));
            //设置字体和线条粗细
            for (int r = 0; r <= rows; r++) {//绘制横向网格线和行标签
                int y = margin + (int) Math.round((double) gridHeight * r / rows);//这一行是计算每条横线应该画在什么位置
                graphics.setColor(new Color(220, 60, 60, 140));//设置横线颜色
                graphics.drawLine(margin, y, margin + width, y);//绘制横线
                if (r < rows) {//绘制行标签
                    graphics.setColor(new Color(30, 120, 90));//设置行标签颜色
                    String label = String.valueOf((char) ('A' + r));//生成行标签
                    int textY = margin + (int) Math.round((double) gridHeight * (r + 0.5) / rows) + margin / 6;
                    //计算行标签的纵坐标
                    graphics.drawString(label, Math.max(2, margin / 3), textY);//绘制行标签
                }
            }
            for (int c = 0; c <= cols; c++) {//绘制纵向网格线和列标签
                int x = margin + (int) Math.round((double) width * c / cols);//计算纵线的 x 坐标
                graphics.setColor(new Color(220, 60, 60, 140));//设置纵线颜色
                graphics.drawLine(x, margin, x, margin + gridHeight);//绘制纵线
                if (c < cols) {//绘制列标签
                    graphics.setColor(new Color(30, 120, 90));//设置列标签颜色
                    String label = String.valueOf(c + 1);//生成列标签
                    int textX = margin + (int) Math.round((double) width * (c + 0.5) / cols) - margin / 8;//计算列标签的横坐标
                    graphics.drawString(label, textX, Math.max(margin - 4, margin / 2));//计算列标签的纵坐标并绘制
                }
            }
        } finally {
            graphics.dispose();//保证画笔资源释放
        }
        return canvas;
    }

    //将 Java 中的图片对象 BufferedImage 转换成 JPEG 格式的字节数组 byte[]。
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

    //暂停当前线程一段时间,控制重试间隔，避免连续请求
    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    //将数值限制在指定范围内,防止计算结果超出允许范围
    private static int clamp(int value, int min, int max) {
        return value < min ? min : (value > max ? max : value);
    }

    //去除字符串首尾空白，处理 null,清理模型返回的文本
    private static String trim(String value) {
        return value == null ? "" : value.trim();
    }

    //限制字符串最大长度,避免文本过长
    private static String limit(String text, int max) {
        if (text == null) return "";
        return text.length() <= max ? text : text.substring(0, max);
    }

    //自定义过载异常,区分服务端限流/过载与普通 IO 异常
    private static final class OverloadException extends IOException {
        private OverloadException(String message) {
            super(message);
        }
    }

    //专门存放 AI 字段识别结果的 Java 数据类,把字段标识、字段名称、识别结果和置信度放在同一个对象中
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

    //DateHit 就是一个用来记录“识别到了哪个日期、它属于什么项目、它在表格什么位置、模型有多大把握”的数据对象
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

    //CoatingResult 相当于一份涂装档案的识别结果总表，fields 和 dates 分别保存其中的普通字段和日期信息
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

    //MarkHit 主要记录图形符号，以及符号在整张图片中的位置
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

    //保存一张档案位置图中识别出来的所有标记，以及标记类型的图例说明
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
