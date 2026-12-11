package com.ruoyi.system.service.struct;

import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.system.domain.ArchiveOcrDate;
import com.ruoyi.system.domain.ArchiveOcrField;
import com.ruoyi.system.domain.ArchiveOcrMark;
import com.ruoyi.system.domain.ArchiveRecord;
import com.ruoyi.system.mapper.ArchiveMapper;
import com.ruoyi.system.mapper.ArchiveStructMapper;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.LongPredicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.text.PDFTextStripper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.stereotype.Service;

/**
 * M19B 结构化抽取服务：把探伤记录页的字段与标记、涂装页的起止日期抽出来入库。
 * @author member6
 */
@Service
public class StructOcrService {
    private static final Logger log = LoggerFactory.getLogger(StructOcrService.class);

    public static final String KIND_PROBE = "PROBE";
    public static final String KIND_COATING = "COATING";
    public static final String KIND_OTHER = "OTHER";

    /** 自动结果的来源标记（字段、日期） */
    public static final String SOURCE_VISION = "VISION";

    /** 版头分类分辨率 */
    private static final float CLASSIFY_DPI = 120f;
    /** 涂装页与位置图分辨率 */
    private static final float PAGE_DPI = 300f;
    /** 探伤页分辨率：手写字多，抬到 400DPI 再裁带 */
    private static final float PROBE_DPI = 400f;
    /** 版头取样高度（页面顶部比例） */
    private static final float HEADER_BOTTOM = 0.20f;
    /** 探伤页表头字段区（相对整页） */
    private static final float FIELD_TOP = 0.05f;
    private static final float FIELD_BOTTOM = 0.31f;
    /** 探伤页签字时间区（相对整页） */
    private static final float SIGN_TOP = 0.72f;
    private static final float SIGN_BOTTOM = 0.945f;
    /** 位置图下面留一点图例文字，供模型翻译符号含义 */
    private static final double LEGEND_PAD = 0.022d;
    /** 送模型前的最长边 */
    private static final int MAX_SIDE = VisionStructClient.MAX_SIDE;

    /** 完整日期形态：必须带 4 位年份，用来找写错的年份 */
    private static final Pattern FULL_DATE = Pattern.compile("(19|20)\\d{2}[.\\-/]\\d{1,2}[.\\-/]\\d{1,2}");
    /** 年份纠错只采信这个区间，且至少出现两次才算可信众数 */
    private static final int TRUST_YEAR_MIN = 2015;
    private static final int TRUST_YEAR_MAX = 2030;

    private final ArchiveStructMapper structMapper;
    private final ArchiveMapper archives;
    private final com.ruoyi.system.service.ArchivePermissionService permissions;
    private final TemplateRegistry templates;
    private final VisionStructClient vision;
    private final ThreadPoolTaskExecutor executor;
    private final Path root;
    private final int maxPages;
    /** 单份 PDF 同时处理的页数 */
    private final int pageWorkers;
    /** 位置图分块数：2 表示切成 2×2，每块仍用 8×12 网格（等效定位精度 16×24，但字更大） */
    private final int markTiles;

    /** 正在抽取的附件，避免同一附件并发跑两遍 */
    private final Set<Long> running = ConcurrentHashMap.newKeySet();

    public StructOcrService(ArchiveStructMapper structMapper, ArchiveMapper archives,
                            TemplateRegistry templates, VisionStructClient vision,
                            @Qualifier("threadPoolTaskExecutor") ThreadPoolTaskExecutor executor,
                            @Value("${archive.file-root}") String fileRoot,
                            @Value("${struct.ocr.max-pages:150}") int maxPages,
                            @Value("${struct.ocr.workers:2}") int workers,
                            @Value("${struct.ocr.mark-tiles:2}") int markTiles,
                            com.ruoyi.system.service.ArchivePermissionService permissions) {
        this.permissions = permissions;
        this.structMapper = structMapper;
        this.archives = archives;
        this.templates = templates;
        this.vision = vision;
        this.executor = executor;
        this.root = Path.of(fileRoot).toAbsolutePath().normalize();
        this.maxPages = maxPages < 1 ? 150 : maxPages;
        this.pageWorkers = Math.max(1, Math.min(workers, 6));
        this.markTiles = Math.max(1, Math.min(markTiles, 3));
    }

    /** 视觉识别是否可用，用于页面提示 */
    public boolean isAvailable() {
        return vision.isConfigured();
    }

    /** 位置图标记能否自动给候选；视觉模型没配就只能人工点选 */
    public boolean isMarkAutoAvailable() {
        return vision.isConfigured();
    }

    //start()方法的实现
    //启动pdf附件结构化抽取任务,用户点击开始抽取,系统先检查权限,是否为pdf,视觉识别是否配置好
    //然后把抽取任务交给后台线程执行,前端不需要一直等待
    public void start(long archiveId, long fileId, String actor, long actorId, boolean admin,
                      LongPredicate categoryAllowed, int maxSecretLevel) {
        //传入参数(档案id,附件id,操作人账号,操作人id,是否为管理员,分类是否允许访问,最高可访问密级
        permissions.requireOcrManage(archiveId);
        ArchiveRecord record = requireArchive(archiveId, actor, admin, categoryAllowed, maxSecretLevel);
        //检查用户是否有权限,没有权限就抛出异常,有权限就返回档案对象
        Map<String, Object> file = structMapper.selectFileForStruct(fileId, archiveId);
        //通过Mapper查询数据库中的附件信息,查询成功file就装着这个附件信息
        if (file == null) throw new ServiceException("附件不存在");
        String type = String.valueOf(file.get("fileType")).toLowerCase(Locale.ROOT);
        //获取附件类型
        if (!"pdf".equals(type)) throw new ServiceException("仅 PDF 附件支持结构化抽取");
        if (!vision.isConfigured())
            throw new ServiceException("未配置视觉识别服务，请在 application.yml 的 vision.ocr 里填 base-url、api-key、model");
        //检查视觉识别服务是否配置
        if (!running.add(fileId)) throw new ServiceException("该附件正在抽取中，请稍后再试");
        //防止同一个附件重复抽取

        //删除之前的抽取结果
        structMapper.deleteFields(fileId);//删除之前抽取的结构化字段
        structMapper.deleteAutoMarks(fileId);//删除之前自动生成的标记
        structMapper.deleteDates(fileId);//删除之前抽取的日期
        String storeKey = String.valueOf(file.get("storeKey"));
        //获取文件存储路径(如"/upload/a.pdf")
        String archiveCode = record.getArchiveCode();
        //获取档案编号

        //使用线程池异步执行任务
        executor.execute(() -> {
            try {
                runJob(archiveId, fileId, storeKey, archiveCode, actor, actorId);
                //执行真正的结构化抽取工作
            } finally {
                running.remove(fileId);
                //无论抽取是否正常运行,finally中代码都会执行,就是结束"正在抽取"这个状态
            }
        });
    }


    //summary()方法的实现
    //查询pdf的结构化抽取情况,并把统计结构返回给前端(如"识别出了多少页,还有多少页没有识别")
    //返回值就是一个map集合(如:probePages:3,markspending:5...)
    public Map<String, Object> summary(long archiveId, long fileId, String actor, boolean admin,
                                       LongPredicate categoryAllowed, int maxSecretLevel) {
        requireFile(archiveId, fileId, actor, admin, categoryAllowed, maxSecretLevel);
        //检查当前用户是否有权访问指定档案下的指定附件
        Map<String, Object> result = new LinkedHashMap<>();
        //创建一个map用来保存统计结果
        int probe = 0;//记录已经识别的探伤报告页数
        int coating = 0;//记录已经识别的涂装记录页数
        for (Map<String, Object> row : structMapper.selectPageMeta(fileId)) {
            //遍历pdf每一页的识别信息(如:pageno:1,pagekind:probe,pageno:2,pagekind:coating)
            String kind = row.get("pageKind") == null ? "" : String.valueOf(row.get("pageKind"));
            if (KIND_PROBE.equals(kind)) probe++;//当前页面为探伤,那么探伤页数++
            if (KIND_COATING.equals(kind)) coating++;//当前页面为涂装,那么涂装页数++
        }
        //将统计结果放入map
        result.put("probePages", probe);//探伤页数
        result.put("coatingPages", coating);//涂装页数
        result.put("marksPending", structMapper.countMarks(fileId, ArchiveOcrMark.STATUS_PENDING));//探伤标记待确认数量
        result.put("marksConfirmed", structMapper.countMarks(fileId, ArchiveOcrMark.STATUS_CONFIRMED));//确认标记数量
        result.put("datesTotal", structMapper.countDates(fileId, null));//统计附件所有日期信息
        result.put("datesFailed", structMapper.countDates(fileId, ArchiveOcrDate.STATUS_FAILED));//统计识别失败的日期记录
        result.put("running", running.contains(fileId));//判断是否正在抽取
        result.put("pages", structMapper.selectPageMeta(fileId));//获取每一页的详细信息
        return result;//返回结果集合
    }

    //fields()查询探伤字段
    public List<ArchiveOcrField> fields(long archiveId, long fileId, String actor, boolean admin,
                                        LongPredicate categoryAllowed, int maxSecretLevel) {
        requireFile(archiveId, fileId, actor, admin, categoryAllowed, maxSecretLevel);
        //检查当前用户是否有权限访问指定档案文件
        return structMapper.selectFields(fileId);
        //进行数据库查询,把查询结果返回给调用者
    }

    //marks()查询标记结果
    public List<ArchiveOcrMark> marks(long archiveId, long fileId, Integer pageNo, String actor, boolean admin,
                                      LongPredicate categoryAllowed, int maxSecretLevel) {
        requireFile(archiveId, fileId, actor, admin, categoryAllowed, maxSecretLevel);
        //检查当前用户是否有权限访问指定档案文件
        return structMapper.selectMarks(fileId, pageNo);
        //进行数据库查询,把查询结果返回给调用者
    }

    //saveMark()负责探伤标记人工确认与保存功能的核心业务逻辑
    //这个函数其实不是在进行人工标记的过程,而是在进行人工标记完成之后的标记保存过程
    //前端点击保存->控制层调用saveMarks()->服务处调用saveMarks()->执行数据库操作
    public void saveMarks(long archiveId, long fileId, int pageNo, List<ArchiveOcrMark> marks,
                          String actor, long actorId, boolean admin,
                          LongPredicate categoryAllowed, int maxSecretLevel) {
        permissions.requireOcrManage(archiveId);
        //坐标缺失时按格号回填，保存时按最终坐标重算格号
        requireFile(archiveId, fileId, actor, admin, categoryAllowed, maxSecretLevel);
        //检查用户权限
        String templateCode = null;
        //pdf页面模板编号(如:A类探伤报告,B类探伤报告...)
        for (Map<String, Object> row : structMapper.selectPageMeta(fileId)) {
            if (Integer.valueOf(pageNo).equals(row.get("pageNo")) && row.get("templateCode") != null) {
                templateCode = String.valueOf(row.get("templateCode"));
            }
            //从数据库中找到当前要保存这一页的模板编号,赋值给templateCode
        }
        structMapper.deleteMarksByPage(fileId, pageNo);
        //删除当前页面的旧标记
        if (marks == null) return;
        for (ArchiveOcrMark mark : marks) {//遍历每一个人工确认的标记
            if (mark == null || mark.getSymbol() == null) continue;
            mark.setId(null);//设置标记id为空(ocr识别的时候会有id,人工的话id自动取)
            mark.setFileId(fileId);//设置当前标记属于的文件id
            mark.setPageNo(pageNo);//当前标记所属页码
            mark.setSource(ArchiveOcrMark.SOURCE_MANUAL);//设置来源为人工操作
            mark.setStatus(ArchiveOcrMark.STATUS_CONFIRMED);//设置状态为已确认
            mark.setConfidence(1.0);//置信度设为100%
            mark.setReviewerId(actorId);//设置审核人id
            mark.setReviewerName(actor);//设置审核人账号
            mark.setReviewTime(new Date());//设置审核时间
            if (mark.getFigureNo() == null) mark.setFigureNo(1);//设置图号(一份探伤报告有多张图)
            if (mark.getTemplateCode() == null) mark.setTemplateCode(templateCode);//设置模板编号
           //x和y表示标记在页面中的相对位置,不是图片上的绝对像素坐标
            Double x = mark.getxPct();
            Double y = mark.getyPct();
            if (x == null || y == null || x < 0 || x > 1 || y < 0 || y > 1) {
                double[] center = cellCenter(mark.getCell());//x和y缺失,输入格号,输出x和y
                if (center != null) {
                    x = center[0];
                    y = center[1];
                } else {
                    log.warn("标记坐标缺失且没有格号：fileId={} pageNo={} symbol={}", fileId, pageNo, mark.getSymbol());
                    x = 0.5;
                    y = 0.5;
                }
            }
            mark.setxPct(round(x));//把x重新设置到标记对象中
            mark.setyPct(round(y));//把y重新设置到标记对象中
            if (mark.getwPct() == null) mark.setwPct(0.03);//设置标记框的宽度
            if (mark.gethPct() == null) mark.sethPct(0.03);//设置标记框的高度
            mark.setCell(cell(mark.getxPct(), mark.getyPct()));//重新计算格号
            structMapper.insertMark(mark);//将处理好的标记插入数据库
        }
    }

    public List<ArchiveOcrDate> dates(long archiveId, long fileId, String status, String actor, boolean admin,
                                      LongPredicate categoryAllowed, int maxSecretLevel) {
        requireFile(archiveId, fileId, actor, admin, categoryAllowed, maxSecretLevel);
        return structMapper.selectDates(fileId, status);
    }

    /** 人工修订一条日期 */
    public void updateDate(long archiveId, long fileId, long id, String rawText, String startTime, String endTime,
                           String parseStatus, String actor, boolean admin,
                           LongPredicate categoryAllowed, int maxSecretLevel) {
        permissions.requireOcrManage(archiveId);
        requireFile(archiveId, fileId, actor, admin, categoryAllowed, maxSecretLevel);
        ArchiveOcrDate date = new ArchiveOcrDate();
        date.setId(id);
        date.setFileId(fileId);
        date.setRawText(rawText);
        date.setStartTime(startTime);
        date.setEndTime(endTime);
        date.setParseStatus(parseStatus == null ? ArchiveOcrDate.STATUS_OK : parseStatus);
        date.setConfidence(1.0);
        date.setSource("MANUAL");
        structMapper.updateDate(date);
    }

    /** 导出日期明细 CSV（UTF-8 BOM，Excel 直接打开不乱码） */
    public String exportDatesCsv(long archiveId, long fileId, String actor, boolean admin,
                                 LongPredicate categoryAllowed, int maxSecretLevel) {
        permissions.require(archiveId, com.ruoyi.system.service.ArchivePermissionService.Action.EXPORT);
        List<ArchiveOcrDate> rows = dates(archiveId, fileId, null, actor, admin, categoryAllowed, maxSecretLevel);
        StringBuilder csv = new StringBuilder("\uFEFF");
        csv.append("页码,记录编号,表名,行号,检查项目,字段,手写原文,开始时间,结束时间,状态,置信度\n");
        for (ArchiveOcrDate row : rows) {
            csv.append(value(row.getPageNo())).append(',')
                .append(quote(row.getRecordCode())).append(',')
                .append(quote(row.getTableName())).append(',')
                .append(value(row.getRowNo())).append(',')
                .append(quote(row.getItemName())).append(',')
                .append(quote(row.getFieldName())).append(',')
                .append(quote(row.getRawText())).append(',')
                .append(quote(row.getStartTime())).append(',')
                .append(quote(row.getEndTime())).append(',')
                .append(quote(row.getParseStatus())).append(',')
                .append(row.getConfidence() == null ? "" : row.getConfidence()).append('\n');
        }
        return csv.toString();
    }

    /** 复核用页面图：按 120DPI 渲染成 JPEG */
    public byte[] pageImage(long archiveId, long fileId, int pageNo, String actor, boolean admin,
                            LongPredicate categoryAllowed, int maxSecretLevel) {
        Map<String, Object> file = requireFile(archiveId, fileId, actor, admin, categoryAllowed, maxSecretLevel);
        Path path = resolve(file);
        try (PDDocument document = Loader.loadPDF(path.toFile())) {
            if (pageNo < 1 || pageNo > document.getNumberOfPages()) throw new ServiceException("页码超出范围");
            PDFRenderer renderer = new PDFRenderer(document);
            return VisionStructClient.toJpeg(renderer.renderImageWithDPI(pageNo - 1, CLASSIFY_DPI), 0.8f);
        } catch (IOException e) {
            throw new ServiceException("页面渲染失败：" + e.getMessage());
        }
    }

    /** 复核用位置图：按模板配置裁出第 figureNo 张位置图，坐标以裁切图为基准 */
    public byte[] figureImage(long archiveId, long fileId, int pageNo, int figureNo, String actor, boolean admin,
                              LongPredicate categoryAllowed, int maxSecretLevel) {
        Map<String, Object> file = requireFile(archiveId, fileId, actor, admin, categoryAllowed, maxSecretLevel);
        String templateCode = null;
        for (Map<String, Object> row : structMapper.selectPageMeta(fileId)) {
            if (Integer.valueOf(pageNo).equals(row.get("pageNo"))) {
                templateCode = row.get("templateCode") == null ? null : String.valueOf(row.get("templateCode"));
                break;
            }
        }
        TemplateRegistry.StructTemplate template = templateCode == null ? null : templates.get(templateCode);
        if (template == null) throw new ServiceException("该页不是探伤记录页");
        if (figureNo < 1 || figureNo > template.getFigures().size()) throw new ServiceException("位置图编号超出范围");
        Path path = resolve(file);
        try (PDDocument document = Loader.loadPDF(path.toFile())) {
            if (pageNo < 1 || pageNo > document.getNumberOfPages()) throw new ServiceException("页码超出范围");
            PDFRenderer renderer = new PDFRenderer(document);
            BufferedImage page = renderer.renderImageWithDPI(pageNo - 1, PAGE_DPI);
            return VisionStructClient.toJpeg(crop(page, template.getFigures().get(figureNo - 1)), 0.85f);
        } catch (IOException e) {
            throw new ServiceException("位置图渲染失败：" + e.getMessage());
        }
    }

    /** 删除附件时清理结构化结果 */
    public void purge(long fileId) {
        structMapper.deleteFields(fileId);
        structMapper.deleteAutoMarks(fileId);
        structMapper.deleteDates(fileId);
    }

    //读取一个 PDF 文件，逐页处理 PDF，将每一页交给 processPage() 进行识别，并发处理模型调用，最后记录任务执行结果
    private void runJob(long archiveId, long fileId, String storeKey, String archiveCode, String actor, long actorId) {
        Path path = root.resolve(storeKey).normalize();//获取 PDF 文件的真实路径
        AtomicInteger probePages = new AtomicInteger();//识别出来的探伤页面数量。
        AtomicInteger coatingPages = new AtomicInteger();//识别出来的涂装页面数量。
        try {
            if (!path.startsWith(root)) throw new ServiceException("附件路径非法");
            if (!Files.exists(path)) throw new ServiceException("附件文件不存在");
            try (PDDocument document = Loader.loadPDF(path.toFile())) {//读取 PDF 文件
                int total = document.getNumberOfPages();//获取总页数
                if (total == 0) throw new ServiceException("PDF 没有页面");
                if (total > maxPages)//检查 PDF 页数是否超过上限
                    throw new ServiceException("PDF 共 " + total + " 页，超过上限 " + maxPages + " 页");
                PDFRenderer renderer = new PDFRenderer(document);//创建 PDFRenderer
                Object renderLock = new Object();
                //线程同步锁,不能让多个线程同时使用同一个 renderer 渲染 PDF
                int threads = Math.max(1, Math.min(pageWorkers, total));//计算线程池的线程数
                ExecutorService pool = Executors.newFixedThreadPool(threads);//创建线程池
                CountDownLatch latch = new CountDownLatch(total);//等待所有页面处理完成
                for (int pageNo = 1; pageNo <= total; pageNo++) {//循环提交每一页的处理任务
                    final int current = pageNo;//保存当前页码
                    pool.execute(() -> {//提交任务到线程池
                        try {
                            processPage(fileId, current, document, renderer, renderLock, probePages, coatingPages);
                            //调用 processPage(),当前页面交给真正的页面处理方法
                        } catch (Exception pageError) {
                            structMapper.upsertPageMeta(fileId, current, null, KIND_OTHER, 0);
                            log.warn("M19B 第{}页处理失败：{}", current, brief(pageError));
                        } finally {
                            latch.countDown();
                        }
                    });
                }
                latch.await();//等待所有页面完成
                pool.shutdown();//关闭线程池
            }
            archives.insertAudit(archiveId, archiveCode, "FILE_STRUCT", actorId, actor,
                "结构化抽取完成：探伤页 " + probePages.get() + " 页，涂装页 " + coatingPages.get() + " 页");
            //“审计日志”，存放在 `arc_audit_event` 表中,它保存的是**一句话摘要**，不是字段、标记、日期本身
            log.info("M19B 抽取完成：fileId={} 探伤{}页 涂装{}页", fileId, probePages.get(), coatingPages.get());
        } catch (Exception e) {
            archives.insertAudit(archiveId, archiveCode, "FILE_STRUCT", actorId, actor,
                "结构化抽取失败：" + brief(e));
            log.warn("M19B 抽取失败：fileId={} reason={}", fileId, brief(e));
        }
    }

    //真正负责处理 PDF 单独一页的核心方法
    //读取页面文字 → 判断页面类型 → 必要时调用视觉大模型分类 → 根据类型执行不同的处理逻辑 → 更新统计数量
    private void processPage(long fileId, int pageNo, PDDocument document, PDFRenderer renderer, Object renderLock,
                             AtomicInteger probePages, AtomicInteger coatingPages) throws IOException {
        String text = pageText(document, pageNo, renderLock);//提取当前页面的文字
        String kind = kindOfText(text);//根据文字判断页面类型
        TemplateRegistry.StructTemplate template = templates.match(text);
        //根据当前页面的文字内容，匹配一个适合当前页面的结构化抽取模板
        if (kind == null) {//如果文字无法判断，就调用视觉大模型
            BufferedImage header;//声明一个图片变量
            synchronized (renderLock) {//对 PDF 页面加锁并渲染
                header = renderRegion(renderer, pageNo, CLASSIFY_DPI, 0f, HEADER_BOTTOM);
            }
            kind = vision.classify(VisionStructClient.toJpeg(header, 0.85f));//调用视觉大模型分类
        }
        //根据页面类型执行不同的处理方法
        if (KIND_PROBE.equals(kind)) {//情况一：探伤页面
            processProbe(fileId, pageNo, renderer, renderLock, template == null ? templates.defaultProbe() : template);
            //processProbe() 专门负责处理探伤页面
            probePages.incrementAndGet();//探伤页面数量加一
        } else if (KIND_COATING.equals(kind)) {//情况二：涂装页面
            processCoating(fileId, pageNo, renderer, renderLock);//调用 processCoating()专门处理涂装页面的方法
            coatingPages.incrementAndGet();//涂装页面数量加一
        } else {
            structMapper.upsertPageMeta(fileId, pageNo, null, KIND_OTHER, 0);
        }
    }

    //专门负责对探伤报告进行结构化识别
    private void processProbe(long fileId, int pageNo, PDFRenderer renderer, Object renderLock,
                              TemplateRegistry.StructTemplate template) throws IOException {
        if (template == null) throw new ServiceException("探伤模板未配置");//检查探伤模板是否存在
        BufferedImage page;//声明图片变量
        synchronized (renderLock) {//获取同步锁,保证同一个 PDFRenderer 在同一时刻不会被多个线程同时使用
            page = renderer.renderImageWithDPI(pageNo - 1, PROBE_DPI);//将 PDF 页面转换成高清图片
        }
        //提取探伤报告中的文字字段
        BufferedImage band = fit(probeBand(page), MAX_SIDE);//从整页图片中截取探伤报告上下两条横向区域
        List<VisionStructClient.FieldValue> values =
            vision.readFields(VisionStructClient.toJpeg(band, 0.92f), template.getFields());
            //调用视觉大模型识别字段
        saveFields(fileId, pageNo, values);//保存识别出来的字段

        int rows = templates.getGridRows();//获取网格行数
        int cols = templates.getGridCols();//获取网格列数
        int figures = template.getFigures().size();//获取图形区域数量
        for (int i = 0; i < figures; i++) {//循环处理每一个图形区域
            TemplateRegistry.Figure region = template.getFigures().get(i);//获取当前图形区域
            double bottom = Math.min(0.78d, region.getY1() + LEGEND_PAD);//计算图形区域的下边界
            BufferedImage figure = crop(page, region.getX0(), region.getY0(), region.getX1(), bottom);
            //从整页图片中截取检测图
            int legendPx = (int) Math.round((bottom - region.getY1()) * page.getHeight());
            //计算刚刚截取的图片中，图例区域占多少像素高度
            VisionStructClient.MarkResult result = vision.detectMarks(figure, rows, cols, legendPx, markTiles);
            //调用视觉大模型识别检测标记
            Map<String, String> symbolMeaning = reverseLegend(result.getLegend());
            //将图例反转，方便根据符号查询含义
            for (VisionStructClient.MarkHit candidate : result.getMarks()) {//遍历视觉模型识别出的所有标记
                double anchorX = clamp(candidate.getxPct(), 0d, 1d);//获取标记的坐标
                double anchorY = clamp(candidate.getyPct(), 0d, 1d);
                ArchiveOcrMark mark = new ArchiveOcrMark();//创建一个数据库实体对象
                mark.setFileId(fileId);//设置文件 ID
                mark.setPageNo(pageNo);//设置页面编号
                mark.setTemplateCode(template.getCode());//设置模板编号
                mark.setFigureNo(i + 1);//设置图形编号
                mark.setxPct(round(clamp(anchorX - 0.015d, 0d, 0.96d)));
                mark.setyPct(round(clamp(anchorY - 0.017d, 0d, 0.95d)));
                //设置标记在图片上的位置
                mark.setwPct(0.03);//设置标记框的宽度和高度
                mark.sethPct(0.035);
                mark.setCell(cell(anchorX, anchorY));//计算标记属于哪个网格单元格
                mark.setSymbol(candidate.getSymbol());//保存标记符号
                String meaning = candidate.getSymbol() == null ? null : symbolMeaning.get(candidate.getSymbol());
                //根据符号获取中文含义
                mark.setMeaning(truncate(meaning, 120));//限制含义的字符串长度
                mark.setSource(ArchiveOcrMark.SOURCE_AUTO);//设置标记来源
                mark.setStatus(ArchiveOcrMark.STATUS_PENDING);//设置标记状态
                mark.setConfidence(round(candidate.getConfidence()));//保存模型的置信度
                structMapper.insertMark(mark);
            }
        }
        structMapper.upsertPageMeta(fileId, pageNo, template.getCode(), KIND_PROBE, figures);
    }

    //处理 PDF 中的一页内容，然后调用视觉大模型提取信息，最后保存到数据库
    //主要识别涂装记录中的字段和日期，并把日期转换成系统能够处理的标准格式
    private void processCoating(long fileId, int pageNo, PDFRenderer renderer, Object renderLock) throws IOException {
        BufferedImage page;
        synchronized (renderLock) {
            page = renderer.renderImageWithDPI(pageNo - 1, PAGE_DPI);//把 PDF 页面转换成图片
        }
        BufferedImage image = fit(page, MAX_SIDE);//调用 fit() 对图片进行缩放
        VisionStructClient.CoatingResult result =
            vision.readCoating(VisionStructClient.toJpeg(image, 0.88f), templates.coatingFields());
        //调用视觉大模型识别涂装信息
        List<VisionStructClient.FieldValue> values = new ArrayList<>(result.getFields().values());//保存普通字段
        saveFields(fileId, pageNo, values);//保存这些表头字段

        // 同一页里“年份”多数是对的，用它把 2013 这类明显写错的年份改回来
        List<VisionStructClient.DateHit> hits = result.getDates();//从视觉模型的识别结果中，取出所有日期信息
        int mode = modeYear(hits);//mode 是统计学中的众数,众数就是一组数据中出现次数最多的值
        //就是利用同一页中的其他日期，推断这一页最可能使用的年份
        Set<String> seen = new HashSet<>();//记录已经处理过的日期位置，避免重复保存
        int sequence = 0;
        for (VisionStructClient.DateHit hit : hits) {//逐条处理日期
            String text = truncate(hit.getText(), 240);//获取当前日期记录的原始文字，并限制长度最多为 240 个字符
            if (text == null || text.isEmpty()) continue;
            int row = hit.getRow() == null || hit.getRow() <= 0 ? ++sequence : hit.getRow();
            //如果模型没有识别出行号，或者行号小于等于 0，就自己生成一个行号,识别出了有效行号，就直接使用模型给出的行号
            String column = hit.getColumn() == null ? "自检时间" : hit.getColumn();
            //如果模型没有识别出列名，就默认使用 "自检时间",识别出了列名，就使用模型识别出的列名
            if (!seen.add(row + "|" + column)) continue;
            DateParser.Span span = DateParser.parse(fixYear(text, mode), 0);//修正年份,并解析日期
            ArchiveOcrDate date = new ArchiveOcrDate();//创建数据库日期对象
            date.setFileId(fileId);//文件 ID
            date.setPageNo(pageNo);//PDF 页码
            date.setRecordCode(truncate(result.getRecordCode(), 60));//设置记录编号
            date.setTableName(truncate(result.getTableName(), 120));//设置表格名称
            date.setRowNo(row);//表格行号
            date.setItemName(truncate(hit.getItem(), 200));//项目名称
            date.setFieldName(column);//设置字段名称
            date.setRawText(text);//设置原始日期文本
            date.setStartTime(span.getStart());
            date.setEndTime(span.getEnd());
            date.setParseStatus(span.getStatus());
            // 模型自报 0 表示“没把握”，退回日期解析本身的置信度，别把 0 存进去
            Double confidence = hit.getConfidence();
            date.setConfidence(round(confidence == null || confidence <= 0
                ? span.getConfidence() : Math.min(0.9d, confidence)));
            date.setSource(SOURCE_VISION);//设置数据来源并保存
            structMapper.insertDate(date);
        }
        structMapper.upsertPageMeta(fileId, pageNo, null, KIND_COATING, 0);
    }

    /** 写字段表；日期类字段额外归一成 yyyy-MM-dd 存 norm_value */
    private void saveFields(long fileId, int pageNo, List<VisionStructClient.FieldValue> values) {
        if (values == null) return;
        for (VisionStructClient.FieldValue item : values) {
            if (item == null || item.getKey() == null) continue;
            String value = truncate(item.getValue(), 250);
            if (value == null || value.isEmpty()) continue;
            ArchiveOcrField row = new ArchiveOcrField();
            row.setFileId(fileId);
            row.setPageNo(pageNo);
            row.setFieldKey(item.getKey());
            row.setFieldLabel(truncate(item.getLabel(), 60));
            row.setRawText(value);
            if (isDateField(item.getKey())) {
                DateParser.Span span = DateParser.parse(value, 0);
                row.setNormValue(span.getStart() == null ? null : span.getStart().substring(0, 10));
            } else {
                row.setNormValue(value);
            }
            row.setConfidence(round(item.getConfidence() == null || item.getConfidence() <= 0
                ? 0.8d : item.getConfidence()));
            row.setSource(SOURCE_VISION);
            structMapper.insertField(row);
        }
    }

    /**
     * 有文字层就直接用关键词判类型：不用花一次模型调用，也比分带截图准。
     *
     * @return 判不出返回 null，交给模型看版头
     */
    private static String kindOfText(String text) {
        if (text == null || text.isEmpty()) return null;
        if (text.contains("探伤记录") || text.contains("磁粉探伤")) return KIND_PROBE;
        String[] keys = {"质量确认表", "涂装", "腻子", "打磨", "中涂", "面漆", "清漆", "底色漆", "饰带", "喷涂"};
        for (String key : keys) {
            if (text.contains(key)) return KIND_COATING;
        }
        return null;
    }

    /** 取某页的文字层；扫描件返回空串 */
    private static String pageText(PDDocument document, int pageNo, Object lock) {
        synchronized (lock) {
            try {
                PDFTextStripper stripper = new PDFTextStripper();
                stripper.setStartPage(pageNo);
                stripper.setEndPage(pageNo);
                String text = stripper.getText(document);
                return text == null ? "" : text.replaceAll("\\s+", "");
            } catch (IOException e) {
                return "";
            }
        }
    }

    /** 表头字段带 + 签字时间带纵向拼一张，中间留白缝 */
    private static BufferedImage probeBand(BufferedImage page) {
        BufferedImage top = crop(page, 0f, FIELD_TOP, 1f, FIELD_BOTTOM);
        BufferedImage bottom = crop(page, 0f, SIGN_TOP, 1f, SIGN_BOTTOM);
        int gap = Math.max(10, page.getWidth() / 160);
        BufferedImage canvas = new BufferedImage(top.getWidth(), top.getHeight() + gap + bottom.getHeight(),
            BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = canvas.createGraphics();
        try {
            graphics.setColor(Color.WHITE);
            graphics.fillRect(0, 0, canvas.getWidth(), canvas.getHeight());
            graphics.drawImage(top, 0, 0, null);
            graphics.drawImage(bottom, 0, top.getHeight() + gap, null);
        } finally {
            graphics.dispose();
        }
        return canvas;
    }

    /** 缩到最长边不超过 maxSide，避免整页 300DPI 的图白扛流量 */
    private static BufferedImage fit(BufferedImage image, int maxSide) {
        int longest = Math.max(image.getWidth(), image.getHeight());
        if (longest <= maxSide) return image;
        double factor = (double) maxSide / longest;
        int width = Math.max(1, (int) Math.round(image.getWidth() * factor));
        int height = Math.max(1, (int) Math.round(image.getHeight() * factor));
        BufferedImage target = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = target.createGraphics();
        try {
            graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
            graphics.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
            graphics.drawImage(image, 0, 0, width, height, Color.WHITE, null);
        } finally {
            graphics.dispose();
        }
        return target;
    }

    /** 符号 → 部位语义，同一符号对应多个部位时用 / 连接 */
    private static Map<String, String> reverseLegend(Map<String, String> legend) {
        Map<String, String> result = new LinkedHashMap<>();
        if (legend == null) return result;
        for (Map.Entry<String, String> entry : legend.entrySet()) {
            String symbol = entry.getValue();
            if (symbol == null) continue;
            String meaning = entry.getKey() + "缺陷";
            String exists = result.get(symbol);
            result.put(symbol, exists == null ? meaning : exists + "/" + meaning);
        }
        return result;
    }

    private static boolean isDateField(String key) {
        return key.endsWith("_time") || "valid_until".equals(key);
    }

    /** 本页日期里出现两次以上的合理年份，当作纠错基准 */
    private static int modeYear(List<VisionStructClient.DateHit> hits) {
        int[] counter = new int[TRUST_YEAR_MAX + 1];
        for (VisionStructClient.DateHit hit : hits) {
            DateParser.Span span = DateParser.parse(hit.getText(), 0);
            int year = span.getYear();
            if (year >= TRUST_YEAR_MIN && year <= TRUST_YEAR_MAX) counter[year]++;
        }
        int mode = 0;
        for (int year = TRUST_YEAR_MIN; year <= TRUST_YEAR_MAX; year++) {
            if (counter[year] > counter[mode]) mode = year;
        }
        return counter[mode] >= 2 ? mode : 0;
    }

    /** 只改落在可信区间之外的年份（如 2013 → 2025），区间内的原样保留 */
    private static String fixYear(String text, int mode) {
        if (mode <= 0 || text == null) return text;
        Matcher matcher = FULL_DATE.matcher(text);
        StringBuilder fixed = new StringBuilder();
        int last = 0;
        while (matcher.find()) {
            String token = matcher.group();
            int year = Integer.parseInt(token.substring(0, 4));
            fixed.append(text, last, matcher.start());
            fixed.append(year >= TRUST_YEAR_MIN && year <= TRUST_YEAR_MAX ? token : mode + token.substring(4));
            last = matcher.end();
        }
        if (last == 0) return text;
        fixed.append(text.substring(last));
        return fixed.toString();
    }

    /** 只渲染页面的一段（按比例裁切），用于版头快速分类 */
    private static BufferedImage renderRegion(PDFRenderer renderer, int pageNo, float dpi, float top, float bottom)
        throws IOException {
        BufferedImage full = renderer.renderImageWithDPI(pageNo - 1, dpi);
        int y1 = Math.max(0, (int) (full.getHeight() * top));
        int y2 = Math.min(full.getHeight(), (int) (full.getHeight() * bottom));
        return full.getSubimage(0, y1, full.getWidth(), Math.max(1, y2 - y1));
    }

    private static BufferedImage crop(BufferedImage source, TemplateRegistry.Figure region) {
        return crop(source, region.getX0(), region.getY0(), region.getX1(), region.getY1());
    }

    private static BufferedImage crop(BufferedImage source, double x0, double y0, double x1, double y1) {
        int x = clamp((int) (source.getWidth() * x0), 0, source.getWidth() - 1);
        int y = clamp((int) (source.getHeight() * y0), 0, source.getHeight() - 1);
        int right = clamp((int) (source.getWidth() * x1), x + 1, source.getWidth());
        int bottom = clamp((int) (source.getHeight() * y1), y + 1, source.getHeight());
        return source.getSubimage(x, y, right - x, bottom - y);
    }

    private static int clamp(int value, int min, int max) {
        return value < min ? min : (value > max ? max : value);
    }

    private static double clamp(double value, double min, double max) {
        return value < min ? min : (value > max ? max : value);
    }

    /** 网格编号：8 行（A-H）× 12 列，坐标四舍五入到整数百分比 */
    private static String cell(double xPct, double yPct) {
        int row = (int) Math.floor(yPct * 8);
        int col = (int) Math.floor(xPct * 12);
        row = clamp(row, 0, 7);
        col = clamp(col, 0, 11);
        return (char) ('A' + row) + String.valueOf(col + 1);
    }

    private static double[] cellCenter(String cellCode) {
        return cellCenter(cellCode, 8, 12);
    }

    /** 格号 → 该格中心点（相对位置图的比例坐标），行列数按模板配置 */
    private static double[] cellCenter(String cellCode, int rows, int cols) {
        if (cellCode == null || cellCode.length() < 2) return null;
        String code = cellCode.trim().toUpperCase(Locale.ROOT);
        char rowChar = code.charAt(0);
        if (rowChar < 'A' || rowChar >= 'A' + rows) return null;
        int col;
        try {
            col = Integer.parseInt(code.substring(1).replaceAll("[^0-9]", ""));
        } catch (NumberFormatException e) {
            return null;
        }
        if (col < 1 || col > cols) return null;
        int row = rowChar - 'A';
        return new double[]{(col - 0.5) / cols, (row + 0.5) / rows};
    }

    private static Double round(double value) {
        return Math.round(value * 10000d) / 10000d;
    }

    private static String truncate(String text, int max) {
        if (text == null) return null;
        String clean = text.trim();
        return clean.length() <= max ? clean : clean.substring(0, max);
    }

    private static String quote(String text) {
        if (text == null) return "";
        String clean = text.replace("\"", "\"\"");
        return clean.indexOf(',') >= 0 || clean.indexOf('"') >= 0 ? "\"" + clean + "\"" : clean;
    }

    private static String value(Object object) {
        return object == null ? "" : String.valueOf(object);
    }

    private static String brief(Exception error) {
        String message = error.getMessage();
        return message == null ? error.getClass().getSimpleName() : truncate(message, 160);
    }

    private Path resolve(Map<String, Object> file) {
        Path path = root.resolve(String.valueOf(file.get("storeKey"))).normalize();
        if (!path.startsWith(root)) throw new ServiceException("附件路径非法");
        if (!Files.exists(path)) throw new ServiceException("附件文件不存在");
        return path;
    }

    private Map<String, Object> requireFile(long archiveId, long fileId, String actor, boolean admin,
                                           LongPredicate categoryAllowed, int maxSecretLevel) {
        requireArchive(archiveId, actor, admin, categoryAllowed, maxSecretLevel);
        Map<String, Object> file = structMapper.selectFileForStruct(fileId, archiveId);
        if (file == null) throw new ServiceException("附件不存在");
        return file;
    }

    private ArchiveRecord requireArchive(long archiveId, String actor, boolean admin,
                                         LongPredicate categoryAllowed, int maxSecretLevel) {
        permissions.require(archiveId, com.ruoyi.system.service.ArchivePermissionService.Action.OCR);
        ArchiveRecord record = archives.selectArchiveById(archiveId, permissions.actor().name(), true);
        if (record == null)
            throw new ServiceException("档案不存在或无权访问");
        return record;
    }
}
