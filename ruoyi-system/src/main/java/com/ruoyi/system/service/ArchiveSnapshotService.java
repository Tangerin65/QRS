package com.ruoyi.system.service;

import com.alibaba.fastjson2.JSON;
import com.ruoyi.common.exception.ServiceException;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.AclEntry;
import java.nio.file.attribute.AclEntryPermission;
import java.nio.file.attribute.AclEntryType;
import java.nio.file.attribute.AclFileAttributeView;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

@Service
public class ArchiveSnapshotService {
    @Value("${arc.maintenance.directory:./.local/maintenance}") private String directory;
    @Value("${arc.maintenance.mysql-bin:}") private String mysqlBin;
    @Value("${arc.maintenance.restore-client-config:}") private String restoreClientConfig;
    @Value("${spring.datasource.druid.master.url:${spring.datasource.url:}}") private String jdbcUrl;
    @Value("${spring.datasource.druid.master.username:${spring.datasource.username:}}") private String username;
    @Value("${spring.datasource.druid.master.password:${spring.datasource.password:}}") private String password;
    @Value("${arc.maintenance.max-snapshot-bytes:21474836480}") private long maxBytes;
    private final JdbcTemplate db;
    private final ArchiveStorageFiles files;
    private final ArchiveMaintenanceGate gate;
    public ArchiveSnapshotService(JdbcTemplate db,ArchiveStorageFiles files,ArchiveMaintenanceGate gate) {this.db=db;this.files=files;this.gate=gate;}
    public Path root() throws IOException {
        Path root=Path.of(directory).toAbsolutePath().normalize();
        for(Path storage:files.roots().values())if(root.startsWith(storage)||storage.startsWith(root))throw new ServiceException("备份目录须独立于文件存储目录");
        Files.createDirectories(root);
        if(Files.isSymbolicLink(root))throw new ServiceException("备份目录不可为符号链接");
        return root;
    }
    private Path snapshot(String id) throws IOException {validateId(id);return root().resolve(id+".zip");}
    public Map<String,Object> create(String id) throws Exception {
        gate.beginSnapshot();Path work=null;
        try {
            work=Files.createTempDirectory(root(),"backup-");
            var connection=connection();Path config=clientConfig(work,false);
            verifyServer(config,connection,work);
            if(db.queryForObject("select count(*) from information_schema.tables where table_schema=database() and table_type='BASE TABLE' and engine<>'InnoDB'",Integer.class)>0)
                throw new ServiceException("存在非事务表，请在停服环境执行全量备份");
            var references=files.references();
            for(var ref:references) {
                Path original=ArchiveStorageFiles.safeFile(files.uploads(),ref.key());
                if(!ref.linked()||!Files.isRegularFile(original)||ref.bytes()==null||Files.size(original)!=ref.bytes()||ref.sha256()==null||!ArchiveStorageFiles.hash(original).equalsIgnoreCase(ref.sha256()))
                    throw new ServiceException("附件 #"+ref.fileId()+" 校验失败，请先处理保存巡检异常");
            }
            Path dump=work.resolve("database.sql");
            var args=new ArrayList<>(List.of("--single-transaction","--skip-lock-tables","--skip-add-locks","--no-tablespaces",
                "--set-gtid-purged=OFF","--hex-blob","--skip-extended-insert","--complete-insert","--column-statistics=0","--skip-events",connection.database()));
            run("mysqldump",config,connection,args,null,dump,work.resolve("dump.err"));
            Map<String,Long> tables=dumpCounts(dump);
            var entries=new ArrayList<ArchiveSnapshotManifest.Entry>();Path temp=work.resolve("snapshot.zip");
            try(var zip=new ZipOutputStream(Files.newOutputStream(temp))) {
                entries.add(ArchiveSnapshotManifest.add(zip,dump,"database.sql"));
                for(var storage:files.roots().entrySet()) {
                Path uploads=storage.getValue();
                if(Files.exists(uploads))try(var paths=Files.walk(uploads)) {
                    for(Path path:paths.toList()) {
                        if(Files.isSymbolicLink(path)||!path.toRealPath().startsWith(uploads.toRealPath()))throw new ServiceException("附件目录包含越界链接");
                        if(Files.isRegularFile(path,LinkOption.NOFOLLOW_LINKS)) {
                            if(entries.size()>=100000)throw new ServiceException("备份文件数量超过上限");
                            entries.add(ArchiveSnapshotManifest.add(zip,path,storage.getKey()+"/"+uploads.relativize(path).toString().replace('\\','/')));
                        }
                    }
                }
                }
                new ArchiveSnapshotManifest(1,id,Instant.now().toString(),tables,entries,references).write(zip);
            }
            if(Files.size(temp)>maxBytes)throw new ServiceException("备份大小超过当前部署上限");
            Path check=Files.createDirectory(work.resolve("verified"));extract(temp,check);ArchiveSnapshotManifest.verify(check,id);
            Path output=snapshot(id);Files.move(temp,output,StandardCopyOption.ATOMIC_MOVE);
            return Map.of("sha256",ArchiveStorageFiles.hash(output),"bytes",Files.size(output),"fileCount",entries.size()-1,
                "referenceCount",references.size(),"tables",tables,"verifiedAt",Instant.now().toString());
        } finally {try{clean(work);}finally{gate.endSnapshot();}}
    }
    public Map<String,Object> verify(String id,Map<String,Object> result) throws Exception {
        Path work=Files.createTempDirectory(root(),"verify-");
        try {
            Path zip=snapshot(id);verifyZip(zip,result);extract(zip,work);var manifest=ArchiveSnapshotManifest.verify(work,id);
            return Map.of("backupId",id,"fileCount",manifest.files().size()-1,"tableCount",manifest.tables().size(),"verifiedAt",Instant.now().toString());
        } finally {clean(work);}
    }
    public Map<String,Object> restore(String id,Map<String,Object> result) throws Exception {
        String target="qrs_restore_"+UUID.randomUUID().toString().replace("-","").substring(0,16);
        Path work=Files.createTempDirectory(root(),"restore-stage-"),destination=root().resolve("restores").resolve(target);
        boolean created=false;
        try {
            Path zip=snapshot(id);verifyZip(zip,result);extract(zip,work);var manifest=ArchiveSnapshotManifest.verify(work,id);
            var connection=connection();if(target.equals(connection.database())||!target.matches("qrs_restore_[a-f0-9]{16}"))throw new ServiceException("恢复目标无效");
            Path config=clientConfig(work,true);verifyServer(config,connection,work);
            Path create=work.resolve("create.sql");Files.writeString(create,"CREATE DATABASE `"+target+"` CHARACTER SET utf8mb4;\n");
            run("mysql",config,connection,List.of("--default-character-set=utf8mb4"),create,work.resolve("create.out"),work.resolve("create.err"));created=true;
            run("mysql",config,connection,List.of("--default-character-set=utf8mb4",target),work.resolve("database.sql"),work.resolve("restore.out"),work.resolve("restore.err"));
            Path query=work.resolve("counts.sql");StringBuilder counts=new StringBuilder();
            for(String table:manifest.tables().keySet()) {if(!table.matches("[A-Za-z0-9_]+"))throw new ServiceException("表名无效");
                counts.append("SELECT '").append(table).append("',COUNT(*) FROM `").append(table).append("`;\n");}
            Files.writeString(query,counts);Path countResult=work.resolve("counts.out");
            run("mysql",config,connection,List.of("--batch","--skip-column-names",target),query,countResult,work.resolve("counts.err"));
            Map<String,Long> restored=new LinkedHashMap<>();
            for(String line:Files.readAllLines(countResult,StandardCharsets.UTF_8))if(!line.isBlank()) {String[] pair=line.split("\t");restored.put(pair[0],Long.parseLong(pair[1]));}
            if(!restored.equals(manifest.tables()))throw new ServiceException("恢复后的表记录数量与备份不一致");
            Files.createDirectories(destination.getParent());
            Files.createDirectory(destination);
            for(String storage:List.of("files","profile")) {Path source=work.resolve(storage);if(Files.exists(source))Files.move(source,destination.resolve(storage));else Files.createDirectory(destination.resolve(storage));}
            Files.copy(work.resolve(ArchiveSnapshotManifest.NAME),destination.resolve(ArchiveSnapshotManifest.NAME));
            for(var ref:manifest.references()) {
                Path file=ArchiveStorageFiles.safeFile(destination.resolve("files"),ref.key());
                if(!Files.isRegularFile(file)||Files.size(file)!=ref.bytes()||!ArchiveStorageFiles.hash(file).equalsIgnoreCase(ref.sha256()))throw new ServiceException("恢复后的附件关联校验失败");
            }
            return Map.of("backupId",id,"database",target,"filesDirectory","restores/"+target+"/files","profileDirectory","restores/"+target+"/profile","tableCount",restored.size(),
                "rowCount",restored.values().stream().mapToLong(Long::longValue).sum(),"fileCount",manifest.files().size()-1,"referenceCount",manifest.references().size(),"verified",true);
        } catch(Exception e) {
            // 仅创建新的恢复库；失败副本留作核查，始终不覆盖业务库与原附件。
            if(created)throw new ServiceException("恢复校验失败，隔离副本 "+target+" 已保留供核查");
            throw e;
        } finally {clean(work);}
    }
    private void verifyZip(Path zip,Map<String,Object> result) throws IOException {
        if(result==null||!Files.isRegularFile(zip)||!ArchiveStorageFiles.hash(zip).equals(result.get("sha256")))throw new ServiceException("备份文件摘要不一致，已阻止恢复");
    }
    private record Connection(String host,int port,String database) {}
    private Connection connection() {
        try {
            if(!jdbcUrl.startsWith("jdbc:mysql://"))throw new IllegalArgumentException();
            URI uri=URI.create(jdbcUrl.substring(5));String database=uri.getPath().substring(1);
            if(uri.getHost()==null||!database.matches("[A-Za-z0-9_]+")||!database.equals(db.queryForObject("select database()",String.class)))throw new IllegalArgumentException();
            return new Connection(uri.getHost(),uri.getPort()<0?3306:uri.getPort(),database);
        } catch(RuntimeException e) {throw new ServiceException("备份仅支持当前应用的单库 MySQL 连接");}
    }
    private Path clientConfig(Path work,boolean restore) throws IOException {
        if(restore&&!restoreClientConfig.isBlank()) {
            Path source=Path.of(restoreClientConfig).toAbsolutePath().normalize();
            if(!Files.isRegularFile(source))throw new ServiceException("恢复客户端配置文件不存在");return source;
        }
        Path file=work.resolve("client.cnf");Files.createFile(file);
        try {Files.setPosixFilePermissions(file,PosixFilePermissions.fromString("rw-------"));}
        catch(UnsupportedOperationException e) {
            var acl=Files.getFileAttributeView(file,AclFileAttributeView.class);
            if(acl!=null)acl.setAcl(List.of(AclEntry.newBuilder().setType(AclEntryType.ALLOW).setPrincipal(Files.getOwner(file))
                .setPermissions(EnumSet.allOf(AclEntryPermission.class)).build()));
        }
        Files.writeString(file,"[client]\nuser=\""+escape(username)+"\"\npassword=\""+escape(password)+"\"\n",StandardCharsets.UTF_8);
        return file;
    }
    private static String escape(String value) {return value.replace("\\","\\\\").replace("\"","\\\"").replace("\n","\\n").replace("\r","\\r").replace("\t","\\t");}
    private void verifyServer(Path config,Connection connection,Path work) throws Exception {
        Path input=work.resolve("server.sql"),output=work.resolve("server.out");Files.writeString(input,"select @@server_uuid;\n");
        run("mysql",config,connection,List.of("--batch","--skip-column-names"),input,output,work.resolve("server.err"));
        if(!Files.readString(output).trim().equals(db.queryForObject("select @@server_uuid",String.class)))throw new ServiceException("MySQL工具与应用连接的服务器不一致");
    }
    private void run(String program,Path config,Connection connection,List<String> arguments,Path input,Path output,Path error) throws Exception {
        String executable=mysqlBin.isBlank()?program:Path.of(mysqlBin,program+(System.getProperty("os.name").toLowerCase().contains("win")?".exe":"")).toString();
        // MySQL Windows 客户端对含中文的绝对配置路径兼容性有限，使用工作目录内的相对文件名。
        var command=new ArrayList<String>();command.add(executable);command.add("--defaults-extra-file="+config.getFileName());
        command.add("--host="+connection.host());command.add("--port="+connection.port());command.addAll(arguments);
        ProcessBuilder builder=new ProcessBuilder(command).directory(config.toAbsolutePath().getParent().toFile()).redirectOutput(output.toFile()).redirectError(error.toFile());
        if(input!=null)builder.redirectInput(input.toFile());
        Process process=builder.start();if(input==null)process.getOutputStream().close();
        if(!process.waitFor(300,TimeUnit.SECONDS)){process.destroyForcibly();throw new ServiceException("MySQL工具执行超时");}
        if(process.exitValue()!=0) {
            String detail=Files.readString(error,StandardCharsets.UTF_8).lines().filter(line->!line.isBlank()).findFirst().orElse("请检查工具与账号权限");
            if(!password.isEmpty())detail=detail.replace(password,"***");
            throw new ServiceException("MySQL工具执行失败："+ArchiveStorageFiles.shortText(detail));
        }
    }
    private Map<String,Long> dumpCounts(Path dump) throws IOException {
        var result=new LinkedHashMap<String,Long>();var create=Pattern.compile("^CREATE TABLE `([A-Za-z0-9_]+)`");var insert=Pattern.compile("^INSERT INTO `([A-Za-z0-9_]+)`");
        try(var reader=Files.newBufferedReader(dump,StandardCharsets.UTF_8)) {String line;while((line=reader.readLine())!=null) {
            var table=create.matcher(line);if(table.find())result.put(table.group(1),0L);
            var row=insert.matcher(line);if(row.find()) {if(!result.containsKey(row.group(1)))throw new ServiceException("备份表清单无效");result.merge(row.group(1),1L,Long::sum);}
        }}
        if(result.isEmpty())throw new ServiceException("数据库备份为空");return result;
    }
    private void extract(Path archive,Path destination) throws IOException {
        long total=0;var names=new java.util.HashSet<String>();
        try(var zip=new ZipInputStream(Files.newInputStream(archive))) {
            java.util.zip.ZipEntry entry;byte[] buffer=new byte[65536];
            while((entry=zip.getNextEntry())!=null) {
                if(entry.isDirectory()||!names.add(entry.getName())||names.size()>100001)throw new ServiceException("备份目录或文件清单无效");
                String name=entry.getName();if(!name.equals("database.sql")&&!name.equals(ArchiveSnapshotManifest.NAME)&&!name.startsWith("files/")&&!name.startsWith("profile/"))throw new ServiceException("备份包含非预期文件");
                Path target=ArchiveStorageFiles.safeFile(destination,name);Files.createDirectories(target.getParent());
                try(var out=Files.newOutputStream(target,java.nio.file.StandardOpenOption.CREATE_NEW)) {int read;while((read=zip.read(buffer))!=-1) {
                    total+=read;if(total>maxBytes)throw new ServiceException("备份解压大小超过上限");out.write(buffer,0,read);
                }}zip.closeEntry();
            }
        }
    }
    private void clean(Path work) {
        try {
        if(work==null)return;Path base=root(),target=work.toAbsolutePath().normalize();
        if(!target.startsWith(base)||target.equals(base))throw new ServiceException("清理路径超出维护目录");
        if(Files.exists(target))try(var walk=Files.walk(target)){for(Path file:walk.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(file);}
        } catch(IOException e) {org.slf4j.LoggerFactory.getLogger(getClass()).warn("维护临时目录清理失败",e);}
    }
    private static void validateId(String id) {try{if(!UUID.fromString(id).toString().equals(id))throw new IllegalArgumentException();}catch(RuntimeException e){throw new ServiceException("备份编号无效");}}
}
