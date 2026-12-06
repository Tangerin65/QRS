package com.ruoyi.system.service;

import com.alibaba.fastjson2.JSON;
import com.ruoyi.common.exception.ServiceException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class ArchiveMaintenanceRulesTest {
    @TempDir Path directory;
    @Test void defaultNumberPreservesExistingFormat() {
        var rule=new ArchiveSettingsService.NumberRule("","-",6);
        assertEquals("C01-2026-000001",rule.format("C01",2026,1));
        assertEquals("C01-2026-1000000",rule.format("C01",2026,1000000));
    }
    @Test void prefixesAndPaddingNeverTruncateSequence() {
        var rule=new ArchiveSettingsService.NumberRule("SCU","_",4);
        assertEquals("SCU_C01_2026_12345",rule.format("C01",2026,12345));
        assertThrows(ServiceException.class,()->rule.format("C01",2026,0));
        assertThrows(ServiceException.class,()->new ArchiveSettingsService.NumberRule("bad prefix","-",6));
        assertThrows(ServiceException.class,()->new ArchiveSettingsService.NumberRule("",null,6));
        assertThrows(ServiceException.class,()->new ArchiveSettingsService.NumberRule("","-",3));
    }
    @Test void settingRangesAndUnknownPropertiesAreRejected() {
        assertThrows(ServiceException.class,()->ArchiveSettingsService.validate("ARCHIVING",Map.of("minimumFiles",0)));
        assertThrows(ServiceException.class,()->ArchiveSettingsService.validate("REMINDER",Map.of("advanceDays",-1)));
        assertThrows(ServiceException.class,()->ArchiveSettingsService.validate("REMINDER",Map.of("advanceDays",3.5)));
        assertThrows(ServiceException.class,()->ArchiveSettingsService.validate("NUMBERING",Map.of("prefix","","separator","-","width",6,"extra",1)));
        assertEquals(30,ArchiveSettingsService.validate("REMINDER",Map.of("advanceDays",30)).get("advanceDays"));
    }
    @Test void logoPathsCannotPointOutsideServedImageRoots() {
        assertThrows(ServiceException.class,()->ArchiveSettingsService.validate("BRANDING",Map.of("name","档案","logo","https://example.org/logo.png")));
        assertThrows(ServiceException.class,()->ArchiveSettingsService.validate("BRANDING",Map.of("name","档案","logo","/profile/../secret.png")));
        assertEquals("/profile/upload/logo.png",ArchiveSettingsService.validate("BRANDING",Map.of("name","档案","logo","/profile/upload/logo.png")).get("logo"));
    }
    @Test void storagePathsRejectWindowsAndRelativeTraversal() throws Exception {
        for(String path:List.of("../secret","/secret","C:/secret","folder\\secret"))
            assertThrows(ServiceException.class,()->ArchiveStorageFiles.safeFile(directory,path));
        assertEquals(directory.resolve("files/test.txt"),ArchiveStorageFiles.safeFile(directory,"files/test.txt"));
    }
    @Test void actualBytesAreRecheckedRatherThanTrustingUploadHash() throws Exception {
        Files.writeString(directory.resolve("file.txt"),"完整原文");var service=storage();
        var ref=new ArchiveStorageFiles.Reference(1L,2L,1,"VERSION","file.txt","file.txt",Files.size(directory.resolve("file.txt")),ArchiveStorageFiles.hash(directory.resolve("file.txt")),true);
        assertEquals("PASSED",service.check(ref).outcome());
        Files.writeString(directory.resolve("file.txt"),"更改原文");assertEquals("FAILED",service.check(ref).outcome());
        Files.delete(directory.resolve("file.txt"));assertEquals("文件不存在",service.check(ref).issue());
    }
    @Test void missingAssociationsFailAndUnsupportedMediaAreNotReportedParsed() throws Exception {
        Files.write(directory.resolve("media.mp3"),new byte[]{1,2,3});var service=storage();
        var ref=new ArchiveStorageFiles.Reference(1L,2L,1,"VERSION","media.mp3","media.mp3",3L,ArchiveStorageFiles.hash(directory.resolve("media.mp3")),true);
        assertEquals("WARNING",service.check(ref).outcome());assertEquals("UNSUPPORTED",service.check(ref).format());
        assertEquals("FAILED",service.check(new ArchiveStorageFiles.Reference(null,2L,1,"VERSION","media.mp3","media.mp3",3L,ref.sha256(),false)).outcome());
    }
    @Test void malformedOfficeXmlFailsEvenWhenZipAndHashAreValid() throws Exception {
        Path file=directory.resolve("broken.docx");try(var zip=new ZipOutputStream(Files.newOutputStream(file))) {
            for(var item:Map.of("[Content_Types].xml","<Types/>","word/document.xml","<broken>").entrySet()) {
                zip.putNextEntry(new ZipEntry(item.getKey()));zip.write(item.getValue().getBytes(java.nio.charset.StandardCharsets.UTF_8));zip.closeEntry();
            }
        }
        var result=storage().check(new ArchiveStorageFiles.Reference(1L,2L,1,"VERSION","broken.docx","broken.docx",Files.size(file),ArchiveStorageFiles.hash(file),true));
        assertEquals("FAILED",result.outcome());assertEquals(Files.size(file),result.bytes());assertNotNull(result.sha256());assertEquals("FAILED",result.format());
    }
    @Test void snapshotVerificationRejectsTamperingAndUnlistedFiles() throws Exception {
        Path sql=directory.resolve("database.sql");Files.writeString(sql,"INSERT INTO records VALUES(1);\n");
        var manifest=new ArchiveSnapshotManifest(1,"snapshot","now",Map.of("records",1L),List.of(new ArchiveSnapshotManifest.Entry("database.sql",Files.size(sql),ArchiveStorageFiles.hash(sql))),List.of());
        Files.writeString(directory.resolve(ArchiveSnapshotManifest.NAME),JSON.toJSONString(manifest));
        assertEquals(1,ArchiveSnapshotManifest.verify(directory,"snapshot").tables().size());
        Files.writeString(directory.resolve("extra.txt"),"unexpected");assertThrows(ServiceException.class,()->ArchiveSnapshotManifest.verify(directory,"snapshot"));
        Files.delete(directory.resolve("extra.txt"));Files.writeString(sql,"INSERT INTO records VALUES(2);\n");assertThrows(ServiceException.class,()->ArchiveSnapshotManifest.verify(directory,"snapshot"));
    }
    @Test void snapshotWindowBlocksConcurrentWritesAndReleasesAfterCompletion() throws Exception {
        var gate=new ArchiveMaintenanceGate();var acquired=new CountDownLatch(1);var release=new CountDownLatch(1);
        Thread worker=new Thread(()->{gate.beginSnapshot();try{acquired.countDown();release.await(5,TimeUnit.SECONDS);}catch(InterruptedException e){Thread.currentThread().interrupt();}finally{gate.endSnapshot();}});
        worker.start();assertTrue(acquired.await(5,TimeUnit.SECONDS));assertFalse(gate.enterRequest());release.countDown();worker.join(5000);
        assertTrue(gate.enterRequest());gate.leaveRequest();
    }
    private ArchiveStorageFiles storage() throws Exception {
        var files=new ArchiveStorageFiles(null);var field=ArchiveStorageFiles.class.getDeclaredField("fileRoot");field.setAccessible(true);field.set(files,directory.toString());return files;
    }
}
