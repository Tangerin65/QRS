package com.ruoyi.system.mapper;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStream;
import java.lang.reflect.Method;
import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.session.Configuration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 校验 M11 Mapper XML 可解析，且接口方法都有对应语句（不连库）。 */
class ArchiveAppraisalMapperXmlTest {

    private static final String RESOURCE = "mapper/system/ArchiveAppraisalMapper.xml";

    @Test
    @DisplayName("Mapper XML 可被 MyBatis 解析，接口方法全部有语句")
    void parsesMapperXmlAndCoversInterface() throws Exception {
        Configuration configuration = new Configuration();
        try (InputStream input = ArchiveAppraisalMapperXmlTest.class.getClassLoader().getResourceAsStream(RESOURCE)) {
            assertNotNull(input, "找不到 " + RESOURCE);
            new XMLMapperBuilder(input, configuration, RESOURCE, configuration.getSqlFragments()).parse();
        }

        for (Method method : ArchiveAppraisalMapper.class.getDeclaredMethods()) {
            String statementId = ArchiveAppraisalMapper.class.getName() + "." + method.getName();
            assertTrue(configuration.hasStatement(statementId), "缺少语句 " + statementId);
        }
    }
}
