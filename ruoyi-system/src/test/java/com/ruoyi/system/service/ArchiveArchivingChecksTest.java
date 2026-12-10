package com.ruoyi.system.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ruoyi.system.domain.ArchiveRecord;
import com.ruoyi.system.service.ArchiveArchivingService.CheckItem;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.LongPredicate;
import java.util.stream.Collectors;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * M10 校验项单测：无未结借阅、无未结销毁与文件级核验（存在、大小、SHA-256、基础可解析性）。
 * 不连库：假 JdbcTemplate 只回答校验用到的几条 SQL；附件放在 JUnit 临时目录。
 */
class ArchiveArchivingChecksTest {

    private static final Map<String, String> DICTIONARY = Map.of("PERMANENT", "永久", "Y30", "30年");

    @TempDir
    Path directory;

    @Test
    @DisplayName("附件存在、大小与摘要一致：13 项校验全部通过")
    void passesHealthyArchive() throws Exception {
        FakeJdbc jdbc = healthyJdbc();

        List<CheckItem> items = service(jdbc).check(submittedRecord(), id -> true);

        assertEquals(13, items.size(), "校验项总数");
        assertTrue(items.stream().allMatch(CheckItem::passed), failed(items));
        assertEquals("无未结借阅单", item(items, "BORROW").detail());
        assertEquals("无未结销毁单", item(items, "DESTROY").detail());
        assertTrue(item(items, "FILE_HASH").detail().contains("SHA-256"), item(items, "FILE_HASH").detail());
    }

    @Test
    @DisplayName("存在未结借阅单：BORROW 不通过并给出条数")
    void reportsOpenBorrow() throws Exception {
        FakeJdbc jdbc = healthyJdbc();
        jdbc.borrowCount = 2;

        List<CheckItem> items = service(jdbc).check(submittedRecord(), id -> true);

        CheckItem borrow = item(items, "BORROW");
        assertFalse(borrow.passed());
        assertTrue(borrow.detail().contains("存在未结借阅单 2 条"), borrow.detail());
        assertTrue(item(items, "FILE_EXIST").passed());
    }

    @Test
    @DisplayName("存在未结销毁单：DESTROY 不通过")
    void reportsOpenDestroy() throws Exception {
        FakeJdbc jdbc = healthyJdbc();
        jdbc.destroyCount = 1;

        List<CheckItem> items = service(jdbc).check(submittedRecord(), id -> true);

        CheckItem destroy = item(items, "DESTROY");
        assertFalse(destroy.passed());
        assertTrue(destroy.detail().contains("存在未结销毁单 1 条"), destroy.detail());
    }

    @Test
    @DisplayName("附件文件缺失：四项文件核验全部不通过")
    void reportsMissingFile() throws Exception {
        FakeJdbc jdbc = healthyJdbc();
        jdbc.files.clear();
        jdbc.files.add(fileRow("丢失.pdf", "files/missing.pdf", 10L, "0".repeat(64)));
        jdbc.fileRows = 1;

        List<CheckItem> items = service(jdbc).check(submittedRecord(), id -> true);

        assertFalse(item(items, "FILE_EXIST").passed());
        assertTrue(item(items, "FILE_EXIST").detail().contains("丢失.pdf"), item(items, "FILE_EXIST").detail());
        assertFalse(item(items, "FILE_SIZE").passed());
        assertFalse(item(items, "FILE_HASH").passed());
        assertFalse(item(items, "FILE_FORMAT").passed());
        assertTrue(item(items, "FILE").passed(), "附件数量项只看有效附件条数");
    }

    @Test
    @DisplayName("附件被篡改：存在性通过，大小与 SHA-256 不通过")
    void reportsTamperedFile() throws Exception {
        FakeJdbc jdbc = healthyJdbc();
        long realSize = (long) jdbc.files.get(0).get("file_size");
        jdbc.files.get(0).put("file_size", realSize + 5);
        jdbc.files.get(0).put("sha256", "f".repeat(64));

        List<CheckItem> items = service(jdbc).check(submittedRecord(), id -> true);

        assertTrue(item(items, "FILE_EXIST").passed());
        assertFalse(item(items, "FILE_SIZE").passed());
        assertFalse(item(items, "FILE_HASH").passed());
        assertTrue(item(items, "FILE_FORMAT").passed());
    }

    @Test
    @DisplayName("未知扩展名：文件可解析项按未解析放过，其余核验照常")
    void toleratesUnsupportedFormat() throws Exception {
        FakeJdbc jdbc = new FakeJdbc();
        Path file = directory.resolve("files/data.bin");
        Files.createDirectories(file.getParent());
        Files.writeString(file, "binary", StandardCharsets.UTF_8);
        jdbc.files.add(fileRow("数据.bin", "files/data.bin", Files.size(file), ArchiveStorageFiles.hash(file)));
        jdbc.fileRows = 1;

        List<CheckItem> items = service(jdbc).check(submittedRecord(), id -> true);

        CheckItem format = item(items, "FILE_FORMAT");
        assertTrue(format.passed(), format.detail());
        assertTrue(format.detail().contains("未解析"), format.detail());
    }

    /** 一份健康档案：一个已落盘、大小与摘要都一致的 txt 附件。 */
    private FakeJdbc healthyJdbc() throws Exception {
        FakeJdbc jdbc = new FakeJdbc();
        Path file = directory.resolve("files/a.txt");
        Files.createDirectories(file.getParent());
        Files.writeString(file, "归档材料", StandardCharsets.UTF_8);
        jdbc.files.add(fileRow("说明.txt", "files/a.txt", Files.size(file), ArchiveStorageFiles.hash(file)));
        jdbc.fileRows = 1;
        return jdbc;
    }

    private ArchiveArchivingService service(FakeJdbc jdbc) throws Exception {
        ArchiveArchivingService svc = new ArchiveArchivingService(jdbc, null, catalogService(), null, metadataService()) {
            @Override
            protected String dictLabel(String dictValue) {
                return DICTIONARY.get(dictValue);
            }
        };
        svc.setStorageFiles(storage());
        return svc;
    }

    private static ArchiveCatalogService catalogService() {
        return new ArchiveCatalogService(null) {
            @Override
            public List<Choice> registrationChoices(String keyword, LongPredicate allowed) {
                return List.of(new Choice(1L, "C01", "测试分类", "C01"));
            }
        };
    }

    private ArchiveStorageFiles storage() throws Exception {
        ArchiveStorageFiles files = new ArchiveStorageFiles(null);
        Field field = ArchiveStorageFiles.class.getDeclaredField("fileRoot");
        field.setAccessible(true);
        field.set(files, directory.toString());
        return files;
    }

    private static Map<String, Object> fileRow(String name, String key, long size, String sha256) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("file_id", 1L);
        row.put("display_name", name);
        row.put("store_key", key);
        row.put("file_size", size);
        row.put("sha256", sha256);
        return row;
    }

    private static CheckItem item(List<CheckItem> items, String code) {
        return items.stream().filter(item -> code.equals(item.code())).findFirst()
            .orElseThrow(() -> new AssertionError("缺少校验项 " + code));
    }

    private static String failed(List<CheckItem> items) {
        return items.stream().filter(item -> !item.passed())
            .map(item -> item.code() + "：" + item.detail()).collect(Collectors.joining("；"));
    }

    private static ArchiveRecord submittedRecord() {
        ArchiveRecord record = new ArchiveRecord();
        record.setArchiveId(7L);
        record.setArchiveCode("DA-2026-007");
        record.setTitle("测试档案");
        record.setArchiveStatus("SUBMITTED");
        record.setVersion(3);
        record.setCategoryId(1L);
        record.setRetentionCode("Y30");
        record.setRetentionName("");
        return record;
    }

    private static ArchiveMetadataService metadataService() {
        return new ArchiveMetadataService(null, null) {
            @Override
            public void validateStored(ArchiveRecord record) { }
        };
    }

    /** 只回答归档校验用到的几条 SQL；其余直接失败，避免测试悄悄放过新增查询。 */
    static class FakeJdbc extends JdbcTemplate {
        long fileRows;
        long borrowCount;
        long destroyCount;
        final List<Map<String, Object>> files = new ArrayList<>();

        @Override
        public int update(String sql, Object... args) {
            return 1;
        }

        @Override
        public <T> T queryForObject(String sql, Class<T> requiredType) {
            return queryForObject(sql, requiredType, new Object[0]);
        }

        @Override
        public <T> T queryForObject(String sql, Class<T> requiredType, Object... args) {
            if (sql.contains("arc_borrow")) return requiredType.cast(borrowCount);
            if (sql.contains("arc_destroy")) return requiredType.cast(destroyCount);
            if (sql.contains("arc_file")) return requiredType.cast(fileRows);
            if (sql.contains("arc_archive_batch")) return requiredType.cast(1L);
            if (sql.contains("information_schema.columns")) return requiredType.cast(0);
            throw new IllegalStateException("单测未覆盖的查询：" + sql);
        }

        @Override
        public List<Map<String, Object>> queryForList(String sql, Object... args) {
            if (sql.contains("from arc_file") && sql.contains("revoked=0")) return files;
            throw new IllegalStateException("单测未覆盖的查询：" + sql);
        }

        @SuppressWarnings("unchecked")
        @Override
        public <T> List<T> queryForList(String sql, Class<T> elementType, Object... args) {
            if (sql.contains("select version from arc_archive")) return List.of(elementType.cast(3));
            return List.of();
        }
    }
}
