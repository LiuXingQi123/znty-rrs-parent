package com.znty.rrs.service;

import com.znty.rrs.entity.bo.AdjustSecuritySnapshotBo;
import com.znty.rrs.entity.bo.AdjustSecuritySnapshotCrmwBo;
import com.znty.rrs.entity.bo.SecurityInfoBo;
import com.znty.rrs.entity.securitypooladjust.SecurityInfoDetailDto;
import com.znty.rrs.entity.securitypooladjust.SecurityPoolAdjustReq;
import com.znty.rrs.entity.crmwpooladjust.CrmwPoolAdjustReq;
import com.znty.rrs.mapper.SecurityPoolAdjustMapper;
import com.znty.rrs.mapper.CrmwPoolAdjustMapper;
import com.znty.rrs.mapper.SecurityMarketMapper;
import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.mapping.MappedStatement;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSession;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.junit.Assume;
import org.junit.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.util.ReflectionTestUtils;
import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * 真实快照 SQL 写入、读取及历史详情实时关联测试
 */
public class SecuritySnapshotMarketIntegrationTest {

    /** 验证证券池和 CRMW 驳回重提时，转换价值可保留、填零或清空 */
    @Test
    public void resubmissionShouldOnlyClearConvertValueWithValueAnalysis() throws Exception {
        Configuration config = new Configuration();
        for (Class<?> mapper : new Class<?>[]{SecurityPoolAdjustMapper.class, CrmwPoolAdjustMapper.class}) {
            // 1. 读取实际映射，检查 MyBatis 按提交字段生成的更新语句
            String file = mapper.getSimpleName() + ".xml";
            try (InputStream xml = Files.newInputStream(Paths.get("src/main/resources/mapper", file))) {
                new XMLMapperBuilder(xml, config, file, config.getSqlFragments()).parse();
            }
            MappedStatement update = config.getMappedStatement(mapper.getName() + ".editAdjustSnapshotExtraFields");

            // 2. 只改募集资金用途时保留原来的转换价值
            Map<String, Object> fields = new HashMap<>();
            fields.put("adjustLogId", 1L);
            fields.put("fundUse", "补充流动资金");
            assertThat(update.getBoundSql(fields).getSql()).doesNotContain("snap.convert_value");

            // 3. 单独填零时只更新转换价值，保留原来的转股溢价率
            fields.put("convertValue", BigDecimal.ZERO);
            assertThat(update.getBoundSql(fields).getSql()).contains("snap.convert_value = ?")
                    .doesNotContain("snap.convert_premium_rate");

            // 4. 连同价值投资分析一起提交时，两个空值都要写入快照
            fields.put("convertValue", null);
            fields.put("valueAnalysis", "");
            assertThat(update.getBoundSql(fields).getSql()).contains("snap.convert_value = ?", "snap.convert_premium_rate = ?");
        }
    }

    /** 两类快照保持原业务信息，市场关联在历史读取时查询当前 Wind */
    @Test
    public void snapshotsShouldRoundTripAndReadCurrentRelatedCodes() throws Exception {
        String version = System.getProperty("java.specification.version");
        Assume.assumeTrue("H2 需要 Java 11 以上", !version.startsWith("1."));
        DriverManagerDataSource ds = new DriverManagerDataSource();
        ds.setDriverClassName("org.h2.Driver");
        ds.setUrl("jdbc:h2:mem:snapshot_" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_UPPER=false");
        JdbcTemplate jdbc = new JdbcTemplate(ds);
        String schema = new String(Files.readAllBytes(Paths.get("sql/rrs_adjust_snapshot_schema.sql")), StandardCharsets.UTF_8);
        for (String table : new String[]{"ip_adjust_security_snapshot", "ip_adjust_security_snapshot_crmw"}) {
            Matcher ddl = Pattern.compile("(?s)CREATE TABLE `" + table + "`\\s*\\(.*?;").matcher(schema);
            assertThat(ddl.find()).isTrue();
            jdbc.execute(ddl.group().replaceAll("(?s)\\) ENGINE.*", ")"));
        }
        jdbc.execute("CREATE TABLE dict_security_type (security_type VARCHAR(32), security_type_name VARCHAR(100), category_type VARCHAR(32), is_deleted INT)");
        jdbc.execute("INSERT INTO dict_security_type VALUES ('mtn', '中期票据', 'bond', 0)");
        jdbc.execute("CREATE TABLE rrs_securityinfo (wind_code VARCHAR(100), security_source VARCHAR(32),"
                + " market VARCHAR(10), sec_id VARCHAR(100), security_status VARCHAR(8), ts TIMESTAMP,"
                + " convert_value DECIMAL(10, 4), convert_premium_rate DECIMAL(10, 4), value_analysis VARCHAR(1000),"
                + " fund_use VARCHAR(1000), prompt_reason VARCHAR(500), issuer_analysis VARCHAR(5000), security_analysis VARCHAR(5000))");
        jdbc.execute("INSERT INTO rrs_securityinfo(wind_code,security_source,market)"
                + " VALUES ('A.IB', 'official', 'NIB'), ('B.SH', 'official', 'SSE'), ('C.SZ', 'official', 'SZSE')");
        jdbc.execute("CREATE TABLE rrs_temp_security_code (id BIGINT, sec_id VARCHAR(100), temp_security_code VARCHAR(100),"
                + " temp_security_market VARCHAR(32), status VARCHAR(32), is_deleted INT, update_time TIMESTAMP)");
        jdbc.execute("CREATE SCHEMA ais_inv_ods");
        jdbc.execute("CREATE TABLE ais_inv_ods.wind_windcustomcode (S_INFO_WINDCODE VARCHAR(100), EXCHMARKET VARCHAR(10), S_INFO_ISINCODE VARCHAR(40))");
        jdbc.execute("INSERT INTO ais_inv_ods.wind_windcustomcode VALUES ('A.IB', 'NIB', 'SAME'), ('B.SH', 'SSE', 'SAME'), ('C.SZ', 'SZSE', 'OTHER')");
        Configuration config = new Configuration(new Environment("test", new JdbcTransactionFactory(), ds));
        config.setMapUnderscoreToCamelCase(true);
        for (String mapper : new String[]{"SecurityPoolAdjustMapper", "CrmwPoolAdjustMapper", "SecurityMarketMapper"}) {
            try (InputStream xml = Files.newInputStream(Paths.get("src/main/resources/mapper/" + mapper + ".xml"))) {
                new XMLMapperBuilder(xml, config, mapper, config.getSqlFragments()).parse();
            }
        }
        try (SqlSession session = new SqlSessionFactoryBuilder().build(config).openSession(true)) {
            SecurityPoolAdjustMapper securityMapper = session.getMapper(SecurityPoolAdjustMapper.class);
            CrmwPoolAdjustMapper crmwMapper = session.getMapper(CrmwPoolAdjustMapper.class);
            AdjustSecuritySnapshotBo snapshot = new AdjustSecuritySnapshotBo();
            snapshot.setAdjustLogId(1L); snapshot.setWindCode("A.IB"); snapshot.setSecurityType("mtn");
            snapshot.setShortName("提交时简称"); snapshot.setIssuerAnalysis("提交时分析");
            snapshot.setDateExistsStr("1年");
            snapshot.setInrightFlag(1);
            snapshot.setDateNext("20270618");
            snapshot.setConvertValue(new BigDecimal("112.8123"));
            assertThat(securityMapper.addAdjustSecuritySnapshot(snapshot)).isEqualTo(1);
            AdjustSecuritySnapshotBo temporary = new AdjustSecuritySnapshotBo();
            temporary.setAdjustLogId(1L); temporary.setWindCode("TEMP.IB"); temporary.setIssuerAnalysis("临时分析");
            assertThat(securityMapper.addAdjustSecuritySnapshot(temporary)).isEqualTo(1);
            assertThat(securityMapper.querySecuritySnapshotDetailByAdjustLogId(1L, "A.IB").getIssuerAnalysis()).isEqualTo("提交时分析");
            assertThat(securityMapper.querySecuritySnapshotDetailByAdjustLogId(1L, "TEMP.IB").getIssuerAnalysis()).isEqualTo("临时分析");
            AdjustSecuritySnapshotCrmwBo crmw = new AdjustSecuritySnapshotCrmwBo();
            crmw.setAdjustLogId(2L); crmw.setWindCode("A.IB"); crmw.setSecurityType("mtn");
            crmw.setCrmwScode("CRMW.IB"); crmw.setShortName("CRMW提交时简称");
            crmw.setDateExistsStr("1年");
            crmw.setConvertValue(BigDecimal.ZERO);
            assertThat(crmwMapper.addAdjustSecuritySnapshotCrmw(crmw)).isEqualTo(1);
            AdjustSecuritySnapshotCrmwBo crmwTemporary = new AdjustSecuritySnapshotCrmwBo();
            crmwTemporary.setAdjustLogId(2L); crmwTemporary.setWindCode("TEMP.IB"); crmwTemporary.setIssuerAnalysis("CRMW临时分析");
            assertThat(crmwMapper.addAdjustSecuritySnapshotCrmw(crmwTemporary)).isEqualTo(1);
            assertThat(crmwMapper.querySecuritySnapshotDetailByAdjustLogId(2L, "A.IB").getShortName()).isEqualTo("CRMW提交时简称");
            assertThat(crmwMapper.querySecuritySnapshotDetailByAdjustLogId(2L, "TEMP.IB").getIssuerAnalysis()).isEqualTo("CRMW临时分析");
            assertThat(crmwMapper.queryLatestSecuritySnapshotDetailByWindCode("A.IB").getShortName()).isEqualTo("CRMW提交时简称");
            // 按申请读取快照并写回主档，零值和未填写的金额应分开保存
            SecurityInfoDetailDto submitted = securityMapper.querySecuritySnapshotDetailByAdjustLogId(1L, "A.IB");
            assertThat(submitted.getConvertValue()).isEqualByComparingTo("112.8123");
            assertThat(securityMapper.queryLatestSecuritySnapshotDetailByWindCode("A.IB").getConvertValue())
                    .isEqualByComparingTo("112.8123");
            assertThat(securityMapper.editSecurityInfoAnalysisFromSnapshot(submitted)).isEqualTo(1);
            String queryValue = "SELECT convert_value FROM rrs_securityinfo WHERE wind_code = 'A.IB'";
            assertThat(jdbc.queryForObject(queryValue, BigDecimal.class)).isEqualByComparingTo("112.8123");
            SecurityInfoBo underlying = crmwMapper.querySecuritySnapshotDetailByAdjustLogId(2L, "A.IB");
            assertThat(underlying.getConvertValue()).isEqualByComparingTo("0");
            assertThat(crmwMapper.queryLatestSecuritySnapshotDetailByWindCode("A.IB").getConvertValue()).isZero();
            assertThat(crmwMapper.editSecurityInfoAnalysisFromSnapshot(underlying)).isEqualTo(1);
            assertThat(jdbc.queryForObject(queryValue, BigDecimal.class)).isZero();
            assertThat(crmwMapper.querySecuritySnapshotDetailByAdjustLogId(2L, "TEMP.IB").getConvertValue()).isNull();
            SecurityMarketService markets = new SecurityMarketService();
            ReflectionTestUtils.setField(markets, "securityMarketMapper", session.getMapper(SecurityMarketMapper.class));
            SecurityPoolAdjustService service = AbsIdentityTestSupport.withIdentity(new SecurityPoolAdjustService());
            ReflectionTestUtils.setField(service, "securityPoolAdjustMapper", securityMapper);
            ReflectionTestUtils.setField(service, "securityMarketService", markets);
            SecurityPoolAdjustReq req = new SecurityPoolAdjustReq(); req.setSecurityCode("A.IB"); req.setAdjustLogId(1L);
            assertThat(service.querySecurityDetail(req).getRelatedMarketCodes()).extracting("windCode").containsExactly("B.SH");
            jdbc.update("UPDATE ais_inv_ods.wind_windcustomcode SET S_INFO_ISINCODE = 'OTHER' WHERE S_INFO_WINDCODE = 'B.SH'");
            jdbc.update("UPDATE ais_inv_ods.wind_windcustomcode SET S_INFO_ISINCODE = 'SAME' WHERE S_INFO_WINDCODE = 'C.SZ'");
            // 模拟下一次历史详情请求，清除测试共用 SqlSession 的一级缓存
            session.clearCache();
            SecurityInfoDetailDto history = service.querySecurityDetail(req);
            assertThat(history.getRelatedMarketCodes()).extracting("windCode").containsExactly("C.SZ");
            assertThat(history.getMarketCode()).isEqualTo("NIB");
            assertThat(history.getShortName()).isEqualTo("提交时简称");
            assertThat(history.getInrightFlag()).isEqualTo(1);
            assertThat(history.getDateNext()).isEqualTo("20270618");
            assertThat(history.getConvertValue()).isEqualByComparingTo("112.8123");
            assertThat(history.getIssuerAnalysis()).isEqualTo("提交时分析");
            CrmwPoolAdjustService crmwService = AbsIdentityTestSupport.withIdentity(new CrmwPoolAdjustService());
            ReflectionTestUtils.setField(crmwService, "crmwPoolAdjustMapper", crmwMapper);
            ReflectionTestUtils.setField(crmwService, "securityMarketService", markets);
            CrmwPoolAdjustReq crmwReq = new CrmwPoolAdjustReq(); crmwReq.setSecurityCode("A.IB"); crmwReq.setAdjustLogId(2L);
            assertThat(crmwService.querySecurityDetail(crmwReq).getRelatedMarketCodes()).extracting("windCode").containsExactly("C.SZ");
            assertThat(crmwService.querySecurityDetail(crmwReq).getShortName()).isEqualTo("CRMW提交时简称");
        }
    }
}
