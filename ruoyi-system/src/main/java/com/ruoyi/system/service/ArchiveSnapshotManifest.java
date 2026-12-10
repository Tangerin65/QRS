package com.ruoyi.system.service;

import com.alibaba.fastjson2.JSON;
import com.ruoyi.common.exception.ServiceException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

public record ArchiveSnapshotManifest(int format,String id,String created,Map<String,Long> tables,
                                      List<Entry> files,List<ArchiveStorageFiles.Reference> references) {
    public record Entry(String path,long bytes,String sha256) {}
    public static final String NAME="manifest.json";
    public static Entry add(ZipOutputStream zip,Path source,String name) throws IOException {
        zip.putNextEntry(new ZipEntry(name));
        try(InputStream in=Files.newInputStream(source)){in.transferTo(zip);}
        zip.closeEntry();return new Entry(name,Files.size(source),ArchiveStorageFiles.hash(source));
    }
    public void write(ZipOutputStream zip) throws IOException {
        zip.putNextEntry(new ZipEntry(NAME));zip.write(JSON.toJSONString(this).getBytes(StandardCharsets.UTF_8));zip.closeEntry();
    }
    public static ArchiveSnapshotManifest verify(Path root,String id) throws IOException {
        Path source=root.resolve(NAME);
        if(!Files.isRegularFile(source)||Files.size(source)>20*1024*1024)throw new ServiceException("备份清单缺失或过大");
        var manifest=JSON.parseObject(Files.readString(source),ArchiveSnapshotManifest.class);
        if(manifest==null||manifest.format()!=1||!id.equals(manifest.id())||manifest.tables()==null||manifest.files()==null||manifest.references()==null)
            throw new ServiceException("备份清单格式无效");
        Map<String,Entry> expected=new HashMap<>();
        for(Entry entry:manifest.files())if(expected.putIfAbsent(entry.path(),entry)!=null)throw new ServiceException("备份清单包含重复文件");
        if(!expected.containsKey("database.sql"))throw new ServiceException("备份缺少数据库文件");
        try(var walk=Files.walk(root)) {
            for(Path file:walk.filter(Files::isRegularFile).toList()) {
                String name=root.relativize(file).toString().replace('\\','/');if(name.equals(NAME))continue;
                Entry entry=expected.remove(name);
                if(entry==null||entry.bytes()!=Files.size(file)||!entry.sha256().equals(ArchiveStorageFiles.hash(file)))throw new ServiceException("备份文件数量、大小或摘要不一致");
            }
        }
        if(!expected.isEmpty())throw new ServiceException("备份文件不完整");
        for(var ref:manifest.references()) {
            if(!ref.linked())throw new ServiceException("备份包含失效的附件关联");
            Path file=ArchiveStorageFiles.safeFile(root.resolve("files"),ref.key());
            if(!Files.isRegularFile(file)||ref.bytes()==null||Files.size(file)!=ref.bytes()||ref.sha256()==null
                ||!ArchiveStorageFiles.hash(file).equalsIgnoreCase(ref.sha256()))throw new ServiceException("备份附件与数据库引用不一致");
        }
        return manifest;
    }
}
