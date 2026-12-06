package com.ruoyi.system.service;

import com.ruoyi.common.exception.ServiceException;
import java.awt.Color;
import java.awt.Font;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import javax.imageio.ImageIO;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.io.MemoryUsageSetting;
import org.apache.pdfbox.io.ScratchFile;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.poi.hwpf.extractor.WordExtractor;
import org.apache.poi.xwpf.extractor.XWPFWordExtractor;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.apache.poi.hslf.usermodel.HSLFSlideShow;
import org.apache.poi.xslf.usermodel.XMLSlideShow;
import org.springframework.stereotype.Component;

@Component
public class ArchivePreviewRenderer {
    public record Info(int pages, String renderer, String note) {}
    private static final int WIDTH = 1240, HEIGHT = 1754, LINE_HEIGHT = 34, LINES = 46;
    private static final int MAX_TEXT = 500_000;

    public Info inspect(Path path, String extension) throws IOException {
        if ("pdf".equals(extension)) {
            try (var pdf = openPdf(path)) {
                if (pdf.isEncrypted()) throw new ServiceException("加密PDF不支持在线预览");
                int pages = pdf.getNumberOfPages();
                if (pages < 1 || pages > 500) throw new ServiceException("PDF须为1至500页");
                return new Info(pages, "Apache PDFBox 3.0.8 → PNG", "PDF逐页预览");
            } catch (org.apache.pdfbox.pdmodel.encryption.InvalidPasswordException e) {
                throw new ServiceException("此PDF已加密，请上传未加密的文件后预览");
            } catch (IOException e) {
                throw new ServiceException("PDF文件已损坏、内容不完整或格式不正确，请重新上传有效的PDF文件");
            }
        }
        if (isImage(extension)) {
            readImage(path);
            return new Info(1, "Java ImageIO → PNG", "图片预览；多帧图片显示首帧");
        }
        List<String> lines = lines(readDocument(path, extension));
        return new Info(Math.max(1, (lines.size() + LINES - 1) / LINES),
            "Apache POI / UTF-8 + Java2D → PNG",
            SetOffice.contains(extension) ? "Office正文阅读副本，不保留原文版式、图表和宏；原文件保持不变" : "UTF-8文本阅读副本");
    }

    private static final java.util.Set<String> SetOffice = java.util.Set.of("doc", "docx", "xls", "xlsx", "ppt", "pptx");

    public BufferedImage render(Path path, String extension, int page) throws IOException {
        if ("pdf".equals(extension)) {
            try (var pdf = openPdf(path)) {
                if (page < 1 || page > pdf.getNumberOfPages()) throw new ServiceException("页码无效");
                var box = pdf.getPage(page - 1).getCropBox();
                if (box.getWidth() <= 0 || box.getHeight() <= 0) throw new ServiceException("PDF页面尺寸无效");
                float scale = Math.min(1.5f, 1800f / Math.max(box.getWidth(), box.getHeight()));
                return new PDFRenderer(pdf).renderImage(page - 1, scale);
            }
        }
        if (isImage(extension)) return readImage(path);
        List<String> lines = lines(readDocument(path, extension));
        var image = new BufferedImage(WIDTH, HEIGHT, BufferedImage.TYPE_INT_RGB);
        var graphics = image.createGraphics();
        graphics.setColor(Color.WHITE); graphics.fillRect(0, 0, WIDTH, HEIGHT);
        graphics.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        graphics.setFont(new Font("Microsoft YaHei", Font.PLAIN, 24)); graphics.setColor(new Color(35, 40, 48));
        int start = (page - 1) * LINES;
        for (int i = start; i < Math.min(start + LINES, lines.size()); i++)
            graphics.drawString(lines.get(i), 60, 90 + (i - start) * LINE_HEIGHT);
        graphics.dispose();
        return image;
    }

    private org.apache.pdfbox.pdmodel.PDDocument openPdf(Path path) throws IOException {
        return Loader.loadPDF(path.toFile(), () -> new ScratchFile(MemoryUsageSetting.setupTempFileOnly(128L * 1024 * 1024)));
    }

    private static boolean isImage(String extension) {
        return java.util.Set.of("png", "jpg", "jpeg", "gif", "bmp", "tif", "tiff").contains(extension);
    }

    private BufferedImage readImage(Path path) throws IOException {
        try (var input = ImageIO.createImageInputStream(path.toFile())) {
            var readers = ImageIO.getImageReaders(input);
            if (!readers.hasNext()) throw new ServiceException("文件内容不是可解析的图片");
            var reader = readers.next();
            try {
                reader.setInput(input);
                long pixels = (long) reader.getWidth(0) * reader.getHeight(0);
                if (pixels <= 0 || pixels > 24_000_000) throw new ServiceException("图片超过2400万像素，不支持在线预览");
                return reader.read(0);
            } finally { reader.dispose(); }
        }
    }

    private String readDocument(Path path, String extension) throws IOException {
        if (java.util.Set.of("docx", "xlsx", "pptx").contains(extension)) {
            try (var zip = new java.util.zip.ZipFile(path.toFile())) {
                long size = 0;
                for (var entries = zip.entries(); entries.hasMoreElements();) {
                    long item = entries.nextElement().getSize();
                    if (item < 0 || item > 64L * 1024 * 1024 - size) throw new ServiceException("Office文件解压后过大");
                    size += item;
                }
            }
        }
        String text;
        try (var input = Files.newInputStream(path)) {
            text = switch (extension) {
                case "doc" -> { try (var extractor = new WordExtractor(input)) { yield extractor.getText(); } }
                case "docx" -> { try (var document = new XWPFDocument(input); var extractor = new XWPFWordExtractor(document)) {
                    yield extractor.getText();
                } }
                case "xls", "xlsx" -> {
                    try (var workbook = WorkbookFactory.create(input)) {
                        StringBuilder output = new StringBuilder();
                        var format = new DataFormatter(java.util.Locale.CHINA);
                        for (var sheet : workbook) {
                            output.append(sheet.getSheetName()).append('\n');
                            for (var row : sheet) {
                                for (var cell : row) {
                                    output.append(format.formatCellValue(cell)).append("  ");
                                    if (output.length() > MAX_TEXT) throw new ServiceException("正文过长，不支持在线预览");
                                }
                                output.append('\n');
                            }
                        }
                        yield output.toString();
                    }
                }
                case "ppt" -> {
                    try (var slides = new HSLFSlideShow(input)) {
                        StringBuilder output = new StringBuilder();
                        for (var slide : slides.getSlides()) for (var shape : slide.getShapes())
                            if (shape instanceof org.apache.poi.hslf.usermodel.HSLFTextShape value) output.append(value.getText()).append('\n');
                        yield output.toString();
                    }
                }
                case "pptx" -> {
                    try (var slides = new XMLSlideShow(input)) {
                        StringBuilder output = new StringBuilder();
                        for (var slide : slides.getSlides()) for (var shape : slide.getShapes())
                            if (shape instanceof org.apache.poi.xslf.usermodel.XSLFTextShape value) output.append(value.getText()).append('\n');
                        yield output.toString();
                    }
                }
                case "txt", "md" -> Files.readString(path, java.nio.charset.StandardCharsets.UTF_8);
                default -> throw new ServiceException("此格式没有可用的预览解析器");
            };
        }
        if (text.length() > MAX_TEXT) throw new ServiceException("正文超过50万字符，不支持在线预览");
        if (text.indexOf('\0') >= 0) throw new ServiceException("文件不是有效文本");
        return text;
    }

    private List<String> lines(String text) {
        var rows = new ArrayList<String>();
        for (String paragraph : text.replace("\r", "").replace("\t", "    ").split("\n", -1)) {
            StringBuilder line = new StringBuilder(); int width = 0;
            for (int cp : paragraph.codePoints().toArray()) {
                int next = cp < 256 ? 1 : 2;
                if (width + next > 88) { rows.add(line.toString()); line.setLength(0); width = 0; }
                if (!Character.isISOControl(cp)) { line.appendCodePoint(cp); width += next; }
            }
            rows.add(line.toString());
        }
        return rows;
    }
}
