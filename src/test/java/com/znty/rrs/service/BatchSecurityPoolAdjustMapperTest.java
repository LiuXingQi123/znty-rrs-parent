package com.znty.rrs.service;

import com.znty.rrs.entity.batchsecuritypooladjust.BatchSecurityCandidateDto;
import com.znty.rrs.entity.batchsecuritypooladjust.BatchSecurityPoolAdjustReq;
import com.znty.rrs.entity.batchsecuritypooladjust.BatchSecurityPoolDto;
import com.znty.rrs.mapper.BatchSecurityPoolAdjustMapper;
import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.io.Resources;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSession;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.junit.After;
import org.junit.Assume;
import org.junit.Before;
import org.junit.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabase;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseBuilder;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseType;

import java.io.InputStream;
import java.util.Collections;

import static org.assertj.core.api.Assertions.assertThat;

/** 使用真实 MyBatis XML 验证批量调整的投资池查询和候选证券筛选 */
public class BatchSecurityPoolAdjustMapperTest {

    /** 隔离测试数据库 */
    private EmbeddedDatabase database;
    /** 真实 Mapper 会话 */
    private SqlSession session;
    /** 候选证券查询接口 */
    private BatchSecurityPoolAdjustMapper mapper;

    /** 准备不同发行人、方向和证券状态的候选数据 */
    @Before
    public void setUp() throws Exception {
        String version = System.getProperty("java.specification.version");
        int major = Integer.parseInt(version.startsWith("1.") ? version.substring(2) : version);
        Assume.assumeTrue("H2 2.3.232 测试需 Java 11 以上运行时", major >= 11);
        database = new EmbeddedDatabaseBuilder().generateUniqueName(true)
                .setType(EmbeddedDatabaseType.H2).build();
        JdbcTemplate jdbc = new JdbcTemplate(database);
        jdbc.execute("CREATE TABLE rrs_securityinfo (wind_code VARCHAR(30), short_name VARCHAR(100), full_name VARCHAR(200), "
                + "security_type VARCHAR(20), security_status VARCHAR(10), issuer VARCHAR(100), issuer_code VARCHAR(30), "
                + "rating_bond VARCHAR(20), rating_bondissuer VARCHAR(20), inner_issuer_rating VARCHAR(20), "
                + "abs_flag INT, guarant_flag INT, yx_flag INT, cj_flag INT, private_flag INT, issue_type VARCHAR(20), inner_class VARCHAR(20), "
                + "inright_flag INT, redemption_flag INT, repurchase_flag INT, std_credit_flag INT, carry_date VARCHAR(20), maturity_date VARCHAR(20), date_exists DECIMAL(10,2), "
                + "date_exists_str VARCHAR(30), guarantor VARCHAR(100), guarantor_id VARCHAR(30), inner_guarantor_rating VARCHAR(20), "
                + "security_source VARCHAR(20), market VARCHAR(20))");
        jdbc.execute("CREATE TABLE ip_pool_status (security_code VARCHAR(30), target_pool_id BIGINT, "
                + "audit_status VARCHAR(10), is_deleted INT)");
        jdbc.execute("CREATE TABLE ip_investment_pool (id BIGINT, parent_id BIGINT, pool_type VARCHAR(20), "
                + "pool_category VARCHAR(32), pool_name VARCHAR(100), market_codes VARCHAR(100), variety_codes VARCHAR(100), description VARCHAR(100), "
                + "max_capacity BIGINT, batch_in_flow_id BIGINT, batch_in_flow_key VARCHAR(100), batch_in_flow_name VARCHAR(100), "
                + "batch_out_flow_id BIGINT, batch_out_flow_key VARCHAR(100), batch_out_flow_name VARCHAR(100), "
                + "status VARCHAR(20), is_deleted INT, outer_sort INT, inner_sort INT)");
        jdbc.update("INSERT INTO ip_investment_pool (id, pool_type, pool_category, variety_codes, status, is_deleted) VALUES "
                + "(2, 'bond_product', 'bond', '[\"bond\"]', 'enabled', 0), (18, 'crmw', 'bond', '[\"bond\"]', 'enabled', 0)");
        jdbc.execute("CREATE TABLE rrs_temp_security_code (temp_security_code VARCHAR(30), temp_security_market VARCHAR(20))");
        jdbc.update("INSERT INTO rrs_securityinfo (wind_code, short_name, security_type, security_status, "
                + "issuer, issuer_code, market, abs_flag) VALUES "
                + "('IN1', '测试债', 'bond', 'L', '测试发行人甲', 'ISSUER-A', 'NIB', 1), "
                + "('OUT1', '测试债', 'bond', 'L', '测试发行人甲', 'ISSUER-A', 'NIB', 1), "
                + "('IN2', '其他债', 'bond', 'L', '另一发行人', 'ISSUER-B', 'SSE', 0), "
                + "('OUT2', '其他债', 'bond', 'L', '另一发行人', 'ISSUER-B', 'SSE', 0), "
                + "('DELISTED', '测试债', 'bond', 'D', '测试发行人甲', 'ISSUER-A', 'NIB', 1), "
                + "('COMPANY', '测试债', 'company', 'L', '测试发行人甲', 'ISSUER-A', 'NIB', 1), "
                + "('CRMW', '测试凭证', 'crmw', 'L', '凭证发行人', 'ISSUER-C', 'NIB', 1)");
        jdbc.update("INSERT INTO ip_pool_status VALUES ('OUT1', 2, '20', 0), ('OUT2', 2, '20', 0), "
                + "('IN1', 2, '00', 0), ('IN2', 2, '20', 1)");
        Configuration configuration = new Configuration(new Environment("batch-security-test",
                new JdbcTransactionFactory(), database));
        configuration.setMapUnderscoreToCamelCase(true);
        String resource = "mapper/BatchSecurityPoolAdjustMapper.xml";
        try (InputStream input = Resources.getResourceAsStream(resource)) {
            new XMLMapperBuilder(input, configuration, resource, configuration.getSqlFragments()).parse();
        }
        session = new SqlSessionFactoryBuilder().build(configuration).openSession();
        mapper = session.getMapper(BatchSecurityPoolAdjustMapper.class);
    }

    /** 分页查询只返回归属债券大类的启用信用债叶子池，指定其他类型的池也不会返回 */
    @Test
    public void shouldReturnOnlyEnabledCreditBondLeafPools() {
        JdbcTemplate jdbc = new JdbcTemplate(database);
        jdbc.update("INSERT INTO ip_investment_pool (id, parent_id, pool_type, pool_category, variety_codes, status, is_deleted) VALUES "
                + "(20, NULL, 'credit_bond', 'bond', '[\"bond\"]', 'enabled', 0), "
                + "(21, 20, 'credit_bond', 'bond', '[\"bond\", \"company\"]', 'enabled', 0), "
                + "(22, 20, 'credit_bond', 'bond', '[\"bond\"]', 'disabled', 0), "
                + "(23, 20, 'credit_bond', 'stock', '[\"company\"]', 'enabled', 0), "
                + "(24, NULL, 'convertible_bond', 'bond', '[\"bond\"]', 'enabled', 0), "
                + "(25, NULL, 'special_account', 'bond', '[\"bond\"]', 'enabled', 0)");

        BatchSecurityPoolAdjustReq req = new BatchSecurityPoolAdjustReq();
        assertThat(mapper.queryPoolPage(req)).extracting(BatchSecurityPoolDto::getId).containsExactly(21L);
        req.setPoolIds(Collections.singletonList(25L));
        assertThat(mapper.queryPoolPage(req)).isEmpty();
    }

    /** 调入调出均仅按发行人名称模糊匹配，且不绕过方向和证券状态限制 */
    @Test
    public void shouldFilterOnlyIssuerNameForBothDirections() {
        for (String direction : new String[]{"in", "out"}) {
            BatchSecurityPoolAdjustReq req = new BatchSecurityPoolAdjustReq();
            req.setPoolId(2L);
            req.setDirection(direction);
            String expectedCode = "in".equals(direction) ? "IN1" : "OUT1";
            req.setIssuer("发行人甲");
            assertThat(mapper.querySecurityPage(req)).extracting(BatchSecurityCandidateDto::getSecurityCode)
                    .containsExactly(expectedCode);
            req.setIssuer("UER-A");
            assertThat(mapper.querySecurityPage(req)).isEmpty();
            req.setIssuer("不存在的发行人");
            assertThat(mapper.querySecurityPage(req)).isEmpty();
            for (String issuer : new String[]{null, ""}) {
                req.setIssuer(issuer);
                assertThat(mapper.querySecurityPage(req)).extracting(BatchSecurityCandidateDto::getSecurityCode)
                        .containsExactlyInAnyOrder("in".equals(direction)
                                ? new String[]{expectedCode, "IN2", "CRMW"}
                                : new String[]{expectedCode, "OUT2"});
            }
        }
    }

    /** 发行人筛选与证券代码、简称、市场和特征按 AND 组合 */
    @Test
    public void shouldCombineIssuerWithOtherCandidateFilters() {
        for (String direction : new String[]{"in", "out"}) {
            BatchSecurityPoolAdjustReq req = new BatchSecurityPoolAdjustReq();
            req.setPoolId(2L);
            req.setDirection(direction);
            req.setIssuer("发行人甲");
            req.setSecurityCode("in".equals(direction) ? "IN" : "OUT");
            req.setSecurityShortName("测试");
            req.setMarketCodes(Collections.singletonList("NIB"));
            req.setBondYesFlags(Collections.singletonList("abs"));
            assertThat(mapper.querySecurityPage(req)).extracting(BatchSecurityCandidateDto::getSecurityCode)
                    .containsExactly("in".equals(direction) ? "IN1" : "OUT1");
            req.setSecurityCode("1");
            assertThat(mapper.querySecurityPage(req)).isEmpty();
            req.setSecurityCode("in".equals(direction) ? "IN" : "OUT");
            req.setIssuer("另一发行人");
            assertThat(mapper.querySecurityPage(req)).isEmpty();
        }
    }

    /** 普通债券和 CRMW 凭证均可作为 CRMW 池批量调入候选，调出按在池状态筛选 */
    @Test
    public void shouldIncludeCrmwInSingleSecurityCandidates() {
        BatchSecurityPoolAdjustReq req = new BatchSecurityPoolAdjustReq();
        req.setPoolId(2L);
        req.setSecurityCode("CRMW");
        req.setDirection("in");
        assertThat(mapper.querySecurityPage(req)).extracting(BatchSecurityCandidateDto::getSecurityCode)
                .containsExactly("CRMW");

        req.setPoolId(18L);
        req.setSecurityCode(null);
        assertThat(mapper.querySecurityPage(req)).extracting(BatchSecurityCandidateDto::getSecurityCode)
                .containsExactlyInAnyOrder("IN1", "IN2", "OUT1", "OUT2", "CRMW");

        new JdbcTemplate(database).update("INSERT INTO ip_pool_status VALUES ('CRMW', 18, '20', 0)");
        session.clearCache();
        req.setDirection("out");
        assertThat(mapper.querySecurityPage(req)).extracting(BatchSecurityCandidateDto::getSecurityCode)
                .containsExactly("CRMW");
    }

    /** 释放测试会话和数据库 */
    @After
    public void tearDown() {
        if (session != null) session.close();
        if (database != null) database.shutdown();
    }
}
