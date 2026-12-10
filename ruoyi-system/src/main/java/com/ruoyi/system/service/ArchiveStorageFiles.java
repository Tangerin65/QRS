package com.ruoyi.system.service;

import com.ruoyi.common.config.RuoYiConfig;
import com.ruoyi.common.exception.ServiceException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.zip.ZipFile;
import javax.imageio.ImageIO;
import org.apache.pdfbox.Loader;
import org.apache.poi.poifs.filesystem.POIFSFileSystem;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

@Service
public class ArchiveStorageFiles {
    public record Reference(Long archiveId, Long fileId, Integer version, String kind, String name, String key,
                            Long bytes, String sha256, boolean linked) {}
    public record Check(String outcome, String issue, Long bytes, String sha256, String format) {}
    @org.springframework.beans.factory.annotation.Value("${archive.file-root}") private String fileRoot;
    private final JdbcTemplate db;
    public ArchiveStorageFiles(JdbcTemplate db) { this.db=db; }
    public Path uploads() { return Path.of(fileRoot).toAbsolutePath().normalize(); }
    public Map<String,Path> roots() {return Map.of("files",uploads(),"profile",Path.of(RuoYiConfig.getProfile()).toAbsolutePath().normalize());}
    public List<Reference> references() {
        var refs=new ArrayList<Reference>();
        db.query("""
            select f.archive_id,f.file_id,0 as version_no,'CURRENT' as reference_kind,f.display_name,f.store_key,f.file_size,f.sha256,
              (a.archive_id is not null) as linked
            from arc_file f left join arc_archive a on a.archive_id=f.archive_id
            where a.archive_id is null or (a.del_flag='0' and a.archive_status<>'DESTROYED')
            union all
            select f.archive_id,v.file_id,v.version_no,'VERSION',v.original_name,v.store_key,v.file_size,v.sha256,
              (f.file_id is not null and a.archive_id is not null) as linked
            from arc_file_version v left join arc_file f on f.file_id=v.file_id left join arc_archive a on a.archive_id=f.archive_id
            where f.file_id is null or a.archive_id is null or (a.del_flag='0' and a.archive_status<>'DESTROYED')
            order by file_id,version_no
            """, (org.springframework.jdbc.core.ResultSetExtractor<Void>) rs->{while(rs.next()) {
                if(refs.size()>=50000)throw new ServiceException("单次巡检超过50000个文件引用，请分库存储后执行");
                Long archive=rs.getObject("archive_id")==null?null:rs.getLong("archive_id");
                refs.add(new Reference(archive,rs.getLong("file_id"),rs.getInt("version_no"),rs.getString("reference_kind"),
                    rs.getString("display_name"),rs.getString("store_key"),rs.getLong("file_size"),rs.getString("sha256"),rs.getBoolean("linked")));
            }return null;});
        return refs;
    }
    public Check check(Reference ref) {
        if(!ref.linked())return new Check("FAILED","关联档案或附件不存在",null,null,"NOT_CHECKED");
        try {
            Path file=safeFile(uploads(),ref.key());
            if(!Files.isRegularFile(file,LinkOption.NOFOLLOW_LINKS))return new Check("FAILED","文件不存在",null,null,"NOT_CHECKED");
            long size=Files.size(file);String sha=hash(file);
            if(ref.bytes()==null||size!=ref.bytes())return new Check("FAILED","文件大小不一致",size,sha,"NOT_CHECKED");
            if(ref.sha256()==null||!sha.equalsIgnoreCase(ref.sha256()))return new Check("FAILED","文件摘要不一致",size,sha,"NOT_CHECKED");
            String format;
            try {format=readFormat(file,ref.name());}
            catch(IOException e){return new Check("FAILED","文件格式解析失败",size,sha,"FAILED");}
            return new Check("UNSUPPORTED".equals(format)?"WARNING":"PASSED","UNSUPPORTED".equals(format)?"该格式已检查存在性、大小和摘要，未执行格式解析":"",size,sha,format);
        } catch(Exception e) {
            return new Check("FAILED",e instanceof ServiceException?shortText(e.getMessage()):"文件无法读取或格式解析失败",null,null,"FAILED");
        }
    }
    public static Path safeFile(Path root,String key) throws IOException {
        if(key==null||key.isBlank()||key.indexOf('\\')>=0||key.startsWith("/")||key.contains(":"))throw new ServiceException("文件存储路径无效");
        Path base=root.toAbsolutePath().normalize(),file=base.resolve(key).normalize();
        if(!file.startsWith(base)||file.equals(base))throw new ServiceException("文件路径超出存储目录");
        for(Path p=file;p!=null&&p.startsWith(base);p=p.getParent())if(Files.isSymbolicLink(p))throw new ServiceException("存储路径包含符号链接");
        if(Files.exists(file)&&!file.toRealPath().startsWith(base.toRealPath()))throw new ServiceException("文件路径超出存储目录");
        return file;
    }
    public static String hash(Path file) throws IOException {
        try {
            MessageDigest digest=MessageDigest.getInstance("SHA-256");
            try(var in=new DigestInputStream(Files.newInputStream(file),digest)){in.transferTo(java.io.OutputStream.nullOutputStream());}
            return HexFormat.of().formatHex(digest.digest());
        } catch(java.security.NoSuchAlgorithmException e){throw new IllegalStateException(e);}
    }
    static String readFormat(Path file,String name) throws IOException {
        String suffix=name==null?"":name.substring(name.lastIndexOf('.')+1).toLowerCase(Locale.ROOT);
        switch(suffix) {
            case "pdf" -> {try(var document=Loader.loadPDF(file.toFile())){if(document.getNumberOfPages()<1)throw new IOException("empty PDF");}return "PDF";}
            case "png","jpg","jpeg","gif","bmp","tif","tiff" -> {
                try(var in=ImageIO.createImageInputStream(file.toFile())) {
                    var readers=ImageIO.getImageReaders(in);if(!readers.hasNext())throw new IOException("invalid image");
                    var reader=readers.next();try {reader.setInput(in);long pixels=(long)reader.getWidth(0)*reader.getHeight(0);
                        if(pixels<1)throw new IOException("empty image");if(pixels>50000000)return "UNSUPPORTED";reader.read(0);
                    }finally{reader.dispose();}
                }return "IMAGE";
            }
            case "docx","xlsx","pptx","zip" -> {
                try(var zip=new ZipFile(file.toFile())) {
                    if(!suffix.equals("zip") && zip.getEntry("[Content_Types].xml")==null)throw new IOException("invalid Office package");
                    String part=switch(suffix){case "docx"->"word/document.xml";case "xlsx"->"xl/workbook.xml";case "pptx"->"ppt/presentation.xml";default->null;};
                    if(part!=null&&zip.getEntry(part)==null)throw new IOException("missing Office document");
                    if(part!=null)for(String xml:List.of("[Content_Types].xml",part)) {
                        try(var input=zip.getInputStream(zip.getEntry(xml))) {parseXml(input);}
                    }
                }return "ZIP"; }
            case "doc","xls","ppt" -> {
                try(var ole=new POIFSFileSystem(file.toFile(),true)) {
                    String part=switch(suffix){case "doc"->"WordDocument";case "xls"->"Workbook";default->"PowerPoint Document";};
                    if(!ole.getRoot().hasEntry(part)&&!(suffix.equals("xls")&&ole.getRoot().hasEntry("Book")))throw new IOException("invalid OLE document");
                }return "OLE"; }
            case "txt","csv","json","xml","md","html","htm" -> {
                try(var reader=new java.io.InputStreamReader(Files.newInputStream(file),StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT))) {
                    char[] buffer=new char[8192];while(reader.read(buffer)>=0){}
                }return "UTF8"; }
            default -> {return "UNSUPPORTED";}
        }
    }
    private static void parseXml(InputStream source) throws IOException {
        try {
            var factory=javax.xml.parsers.SAXParserFactory.newInstance();factory.setNamespaceAware(true);
            factory.setFeature(javax.xml.XMLConstants.FEATURE_SECURE_PROCESSING,true);
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl",true);
            factory.setFeature("http://xml.org/sax/features/external-general-entities",false);
            factory.setFeature("http://xml.org/sax/features/external-parameter-entities",false);
            var bounded=new java.io.FilterInputStream(source) {
                private long count;
                private void limit(int n) throws IOException{if(n>0&&(count+=n)>33554432)throw new IOException("XML too large");}
                @Override public int read() throws IOException{int n=super.read();limit(n<0?0:1);return n;}
                @Override public int read(byte[] b,int off,int len) throws IOException{int n=in.read(b,off,len);limit(n);return n;}
            };
            factory.newSAXParser().parse(bounded,new org.xml.sax.helpers.DefaultHandler());
        }catch(IOException e){throw e;}catch(Exception e){throw new IOException("invalid Office XML",e);}
    }
    static String shortText(String message) { String text=message==null?"执行失败":message;return text.length()>500?text.substring(0,500):text; }
}
