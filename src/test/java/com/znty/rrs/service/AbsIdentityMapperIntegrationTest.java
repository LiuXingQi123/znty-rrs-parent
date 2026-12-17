package com.znty.rrs.service;

import com.znty.rrs.entity.bo.SecurityInfoBo;
import com.znty.rrs.entity.bo.IpGradeRuleAlertBo;
import com.znty.rrs.entity.securitypooladjust.BatchSecurityCheckData.Row;
import com.znty.rrs.entity.securitypooladjust.SelfSelectedRightsHolderDto;
import com.znty.rrs.entity.securitypooladjust.SelfSelectedRightsHolderReq;
import com.znty.rrs.mapper.AbsIdentityMapper;
import com.znty.rrs.mapper.BatchSecurityCheckMapper;
import com.znty.rrs.mapper.BatchSecurityPoolAdjustMapper;
import com.znty.rrs.mapper.AutoAdjustMapper;
import com.znty.rrs.mapper.CommonMapper;
import com.znty.rrs.mapper.SecurityPoolAdjustMapper;
import com.znty.rrs.mapper.WindRatingMapper;
import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSession;
import org.apache.ibatis.session.SqlSessionFactory;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.junit.Assume;
import org.junit.Before;
import org.junit.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.util.ReflectionTestUtils;

import java.io.InputStream;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.stream.Collectors;
import java.util.UUID;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import com.znty.rrs.entity.bo.IpAdjustLogBo;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** ABS 身份占用和候选五字段真实 SQL 测试 */
public class AbsIdentityMapperIntegrationTest {
    private JdbcTemplate jdbc;
    private SqlSessionFactory factory;

    @Before
    public void prepare() throws Exception {
        Assume.assumeTrue("H2 需要 Java 11 以上", !System.getProperty("java.specification.version").startsWith("1."));
        DriverManagerDataSource ds = new DriverManagerDataSource();
        ds.setDriverClassName("org.h2.Driver");
        ds.setUrl("jdbc:h2:mem:abs_" + UUID.randomUUID() + ";MODE=MySQL;DATABASE_TO_UPPER=false;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=10000");
        jdbc = new JdbcTemplate(ds);
        jdbc.execute("CREATE TABLE rrs_securityinfo (wind_code VARCHAR(32) PRIMARY KEY, short_name VARCHAR(100), security_status VARCHAR(8), issuer VARCHAR(100), issuer_code VARCHAR(32), rating_bondissuer VARCHAR(40), rating_bondissuer_agency VARCHAR(400), inner_issuer_rating VARCHAR(50), abs_flag INT, security_type VARCHAR(32), ts TIMESTAMP,"
                + " security_source VARCHAR(32), guarant_flag INT, guarantor_id VARCHAR(1000), guarantor VARCHAR(400))");
        // 使用项目真实表结构，CRMW 申请与普通申请共用同一张日志表
        createBusinessTable("rrs_security_pool_adjust_schema.sql", "ip_adjust_log");
        createBusinessTable("rrs_security_pool_adjust_schema.sql", "ip_pool_status");
        createBusinessTable("rrs_crmw_pool_status_schema.sql", "ip_pool_status_crmw");
        createBusinessTable("rrs_adjust_snapshot_schema.sql", "ip_adjust_security_snapshot");
        createBusinessTable("rrs_adjust_snapshot_schema.sql", "ip_adjust_security_snapshot_crmw");
        jdbc.execute("CREATE TABLE dict_security_type (security_type VARCHAR(32), security_type_name VARCHAR(100), category_type VARCHAR(32), is_deleted INT)");
        jdbc.update("INSERT INTO dict_security_type VALUES ('abs','ABS','bond',0)");
        jdbc.execute("CREATE SCHEMA ais_inv_ods");
        jdbc.execute("CREATE SCHEMA ais_inv_analysis");
        jdbc.execute("CREATE TABLE ais_inv_ods.wind_compintroduction (COMP_ID VARCHAR(40), COMP_NAME VARCHAR(200), COMP_SNAME VARCHAR(100))");
        jdbc.execute("CREATE TABLE ais_inv_ods.wind_cbondissuer (s_info_windcode VARCHAR(32), s_info_compcode VARCHAR(32), s_info_compname VARCHAR(100), s_info_typecode BIGINT, opdate TIMESTAMP)");
        jdbc.execute("CREATE TABLE ais_inv_ods.wind_cbondissuerrating (object_id VARCHAR(100), s_info_compcode VARCHAR(32), b_info_creditrating VARCHAR(40), b_info_creditratingagency VARCHAR(10), ann_dt VARCHAR(8), ann_dt2 VARCHAR(8), opdate TIMESTAMP, b_info_precreditrating VARCHAR(40), b_creditratingchange VARCHAR(10))");
        jdbc.execute("CREATE TABLE ais_inv_analysis.v_inv_grade_result (windcode VARCHAR(32), windname VARCHAR(100), total_score VARCHAR(50), ts TIMESTAMP)");
        jdbc.execute("CREATE TABLE ais_inv_analysis.t_inv_company (wind_code VARCHAR(32), full_name VARCHAR(100), short_names VARCHAR(100))");
        jdbc.execute("CREATE TABLE dict_external_rating_agency (b_info_creditratingagency VARCHAR(10), is_deleted INT)");
        jdbc.update("INSERT INTO rrs_securityinfo(wind_code, abs_flag, security_type) VALUES ('ABS1',1,'abs')");
        Configuration config = new Configuration(new Environment("abs-test", new JdbcTransactionFactory(), ds));
        config.setMapUnderscoreToCamelCase(true);
        for (String mapper : Arrays.asList("AbsIdentityMapper", "SecurityPoolAdjustMapper", "AutoAdjustMapper",
                "CommonMapper", "WindRatingMapper", "BatchSecurityCheckMapper", "BatchSecurityPoolAdjustMapper")) {
            try (InputStream in = getClass().getResourceAsStream("/mapper/" + mapper + ".xml")) {
                new XMLMapperBuilder(in, config, mapper, config.getSqlFragments()).parse();
            }
        }
        factory = new SqlSessionFactoryBuilder().build(config);
    }

    /** 直接执行生产建表脚本中的单张表定义，去掉 H2 不支持的 MySQL 引擎选项 */
    private void createBusinessTable(String schemaFile, String tableName) throws Exception {
        String schema = new String(Files.readAllBytes(Paths.get("sql", schemaFile)), StandardCharsets.UTF_8);
        Matcher ddl = Pattern.compile("(?s)CREATE TABLE `" + tableName + "`\\s*\\(.*?;").matcher(schema);
        assertThat(ddl.find()).as("生产脚本必须定义表 %s", tableName).isTrue();
        jdbc.execute(ddl.group().replaceAll("(?s)\\) ENGINE.*", ")"));
    }

    /** 批量结果与单只查询一致，包含已处理结论并隔离目标池 */
    @Test
    public void scheduledBatchShouldReadLatestAlertAndPendingRecordInTargetPool() throws Exception {
        createBusinessTable("rrs_grade_rule_alert_schema.sql", "ip_grade_rule_alert");
        jdbc.update("INSERT INTO ip_grade_rule_alert(id,security_code,current_pool_id,context_key,rule_type,alert_status,is_deleted) "
                + "VALUES(1,'ABS1',101,'old','absCompanySync','00',0),(2,'ABS1',101,'current','absCompanySync','20',0),"
                + "(3,'ABS1',102,'otherPool','absCompanySync','00',0),(4,'ABS1',101,'deleted','absCompanySync','00',1)");
        jdbc.update("INSERT INTO ip_adjust_log(id,security_code,security_short_name,target_pool_id,adjust_type,adjust_mode,flow_type,audit_status,is_deleted) "
                + "VALUES(10,'ABS1','旧','101','自动调整','调入','absIdentityPending','00',0),"
                + "(11,'ABS1','当前','101','自动调整','调入','absIdentityPending','00',0),"
                + "(12,'ABS1','已通过','101','自动调整','调入','absIdentityPending','20',0),"
                + "(13,'ABS1','其他池','102','自动调整','调入','absIdentityPending','00',0)");
        try (SqlSession session = factory.openSession()) {
            AbsIdentityMapper mapper = session.getMapper(AbsIdentityMapper.class);
            assertThat(mapper.queryLatestSyncAlerts(Arrays.asList("ABS1", "ABS2"), 101L))
                    .extracting(IpGradeRuleAlertBo::getId).containsExactly(mapper.queryLatestSyncAlert("ABS1", 101L).getId());
            assertThat(mapper.queryPendingScheduledInboundLogs(Arrays.asList("ABS1", "ABS2"), 101L))
                    .extracting(IpAdjustLogBo::getId).containsExactly(mapper.queryPendingScheduledInboundLog("ABS1", 101L).getId());
            assertThat(mapper.queryPendingScheduledInboundLogs(Collections.singletonList("ABS1"), 102L))
                    .extracting(IpAdjustLogBo::getId).containsExactly(13L);
        }
    }

    /** 批量一次取回主档、普通快照和 CRMW 快照的占用，以及尚未确认主体的记录 */
    @Test
    public void batchIdentityRowsShouldMatchSingleSecurityChecks() {
        jdbc.update("UPDATE rrs_securityinfo SET issuer_code='OWNER' WHERE wind_code='ABS1'");
        jdbc.update("INSERT INTO rrs_securityinfo(wind_code, abs_flag, security_type) VALUES ('ABS2',1,'abs')");
        jdbc.update("INSERT INTO ip_pool_status(security_code,target_pool_id,audit_status,is_deleted) VALUES('ABS2',101,'20',0)");
        jdbc.update("INSERT INTO ip_adjust_log(id,security_code,pool_type,crmw_scode,audit_status,is_deleted) "
                + "VALUES(1,'ABS1','observe',NULL,'00',0),(2,'ABS1','crmw','CRMW.IB','11',0),"
                + "(3,'ABS2','observe',NULL,'20',0)");
        jdbc.update("INSERT INTO ip_adjust_security_snapshot(adjust_log_id,wind_code,issuer_code,is_deleted) "
                + "VALUES(1,'ABS1','PENDING',0),(3,'ABS2','TERMINAL',0)");
        jdbc.update("INSERT INTO ip_adjust_security_snapshot_crmw(adjust_log_id,wind_code,issuer_code,is_deleted) "
                + "VALUES(2,'ABS1','CRMW_OWNER',0)");
        try (SqlSession session = factory.openSession()) {
            AbsIdentityMapper single = session.getMapper(AbsIdentityMapper.class);
            BatchSecurityCheckMapper batch = session.getMapper(BatchSecurityCheckMapper.class);
            List<String> codes = Arrays.asList("ABS1", "ABS2");
            List<Row> rows = batch.queryAbsIdentities(codes);
            for (String code : codes) {
                List<Row> matching = rows.stream().filter(row -> code.equals(row.getSecurityCode()))
                        .collect(Collectors.toList());
                assertThat(matching.stream().anyMatch(Row::isUnconfirmedIdentity))
                        .isEqualTo(single.queryUnconfirmedActiveOrPending(code));
                assertThat(matching).filteredOn(row -> !row.isUnconfirmedIdentity())
                        .extracting(Row::getCompanyCode)
                        .containsExactlyElementsOf(single.queryOccupiedIdentityCodes(code));
            }
        }
    }

    /** 人工空选的在库及在途记录不产生待办，只有主体联动待确认才阻断 */
    @Test
    public void emptyManualSelectionShouldNotCreatePendingIdentity() {
        jdbc.update("INSERT INTO ip_pool_status(security_code,target_pool_id,audit_status,is_deleted) "
                + "VALUES('ABS1',101,'20',0)");
        jdbc.update("INSERT INTO ip_adjust_log(id,security_code,flow_type,audit_status,is_deleted) "
                + "VALUES(1,'ABS1','normalInbound','00',0),(2,'ABS1','normalInbound','11',0)");
        jdbc.update("INSERT INTO ip_adjust_security_snapshot(adjust_log_id,wind_code,issuer_code,is_deleted) "
                + "VALUES(1,'ABS1',NULL,0),(2,'ABS1','B',0)");
        try (SqlSession session = factory.openSession()) {
            AbsIdentityMapper single = session.getMapper(AbsIdentityMapper.class);
            assertThat(single.queryUnconfirmedActiveOrPending("ABS1")).isFalse();
            assertThat(single.queryPendingIdentityDetail("ABS1").getIssuerCode()).isEqualTo("B");
            assertThat(session.getMapper(BatchSecurityCheckMapper.class).queryAbsIdentities(Collections.singletonList("ABS1")))
                    .extracting(Row::getCompanyCode).containsExactly("B");
        }
        jdbc.update("INSERT INTO ip_adjust_log(id,security_code,flow_type,audit_status,is_deleted) "
                + "VALUES(3,'ABS1','absIdentityPending','00',0)");
        try (SqlSession session = factory.openSession()) {
            assertThat(session.getMapper(AbsIdentityMapper.class).queryUnconfirmedActiveOrPending("ABS1")).isTrue();
            assertThat(session.getMapper(BatchSecurityCheckMapper.class).queryAbsIdentities(Collections.singletonList("ABS1")))
                    .anyMatch(Row::isUnconfirmedIdentity);
        }
    }

    /** 批量精确取数、单条防伪与列表查询均直接查 Wind 公司简介表 COMP_ID 与 COMP_NAME，支持编码前缀、全称包含和 100 条截断 */
    @Test
    public void batchRightsHolderLookupsShouldReturnMatchingCompanyCodes() {
        jdbc.update("INSERT INTO ais_inv_ods.wind_compintroduction(COMP_ID, COMP_NAME, COMP_SNAME) VALUES"
                + "('A','ALPHA控股有限公司',NULL),('AA','ALPHA实业集团','实业简称'),"
                + "('AB','华东能源有限公司','ALPHA简称'),('B','BETA集团',NULL)");
        try (SqlSession session = factory.openSession()) {
            BatchSecurityCheckMapper batchMapper = session.getMapper(BatchSecurityCheckMapper.class);
            List<SelfSelectedRightsHolderDto> batchMatched = batchMapper.querySelfSelectedCompanies(
                    Arrays.asList("A", "AA", "B", "NOT_EXISTS"));
            assertThat(batchMatched)
                    .extracting(SelfSelectedRightsHolderDto::getCompanyCode)
                    .containsExactlyInAnyOrder("A", "AA", "B");
            assertThat(batchMatched).filteredOn(row -> "AA".equals(row.getCompanyCode()))
                    .singleElement()
                    .extracting(SelfSelectedRightsHolderDto::getCompanyName)
                    .isEqualTo("ALPHA实业集团");

            SecurityPoolAdjustMapper adjustMapper = session.getMapper(SecurityPoolAdjustMapper.class);
            List<SelfSelectedRightsHolderDto> matched = adjustMapper.querySelfSelectedRightsHolderList("A", "ALPHA");
            // 仅按 COMP_NAME 匹配主体全称，不以 COMP_SNAME 参与匹配或回退
            assertThat(matched).extracting(SelfSelectedRightsHolderDto::getCompanyCode)
                    .containsExactlyInAnyOrder("A", "AA");
            assertThat(matched).filteredOn(row -> "A".equals(row.getCompanyCode()))
                    .singleElement()
                    .extracting(SelfSelectedRightsHolderDto::getCompanyName)
                    .isEqualTo("ALPHA控股有限公司");
            assertThat(adjustMapper.querySelfSelectedRightsHolderByCode("AA").getCompanyName())
                    .isEqualTo("ALPHA实业集团");
            assertThat(adjustMapper.querySelfSelectedRightsHolderByCode("NOT_EXISTS")).isNull();
            assertThat(adjustMapper.querySelfSelectedRightsHolderList("NOT_EXISTS", null)).isEmpty();
        }
        // 插入超过 100 条有效主体，验证列表查询固定最多返回 100 条
        for (int i = 1; i <= 105; i++) {
            jdbc.update("INSERT INTO ais_inv_ods.wind_compintroduction(COMP_ID, COMP_NAME, COMP_SNAME) VALUES(?,?,?)",
                    String.format("L%03d", i), "限条主体" + i, null);
        }
        try (SqlSession session = factory.openSession()) {
            SecurityPoolAdjustMapper adjustMapper = session.getMapper(SecurityPoolAdjustMapper.class);
            assertThat(adjustMapper.querySelfSelectedRightsHolderList("L", null)).hasSize(100);
        }
    }

    /** 普通 ABS 调入 CRMW 池时，普通快照仍占用主体身份，终结后才解除 */
    @Test
    public void pendingAndReturnedForEditShouldOccupyUntilTerminal() {
        jdbc.update("INSERT INTO ip_adjust_log(id,security_code,security_type,target_pool_id,pool_type,audit_status,is_deleted) "
                + "VALUES (1,'ABS1','abs',18,'crmw','00',0)");
        jdbc.update("INSERT INTO ip_adjust_security_snapshot(adjust_log_id,wind_code,issuer_code,is_deleted) VALUES(1,'ABS1','A',0)");
        try (SqlSession session = factory.openSession()) {
            AbsIdentityMapper mapper = session.getMapper(AbsIdentityMapper.class);
            assertThat(mapper.queryOccupiedIdentityCodes("ABS1")).containsExactly("A");
            assertThat(mapper.queryUnconfirmedActiveOrPending("ABS1")).isFalse();
            assertThat(mapper.queryPendingIdentityDetail("ABS1").getIssuerCode()).isEqualTo("A");
        }
        jdbc.update("UPDATE ip_adjust_log SET audit_status='11'");
        try (SqlSession session = factory.openSession()) {
            assertThat(session.getMapper(AbsIdentityMapper.class).queryOccupiedIdentityCodes("ABS1")).containsExactly("A");
        }
        for (String status : Arrays.asList("99", "21")) {
            jdbc.update("UPDATE ip_adjust_log SET audit_status=?", status);
            try (SqlSession session = factory.openSession()) {
                assertThat(session.getMapper(AbsIdentityMapper.class).queryOccupiedIdentityCodes("ABS1")).isEmpty();
            }
        }
    }

    /** 自动联动已入池但未确认主体时，不向唯一身份查询返回空主体编码 */
    @Test
    public void passiveInboundPoolStatusShouldNotOccupyIdentity() {
        jdbc.update("INSERT INTO ip_pool_status(id,security_code,security_type,target_pool_id,audit_status,is_deleted) VALUES(1,'ABS1','abs',101,'20',0)");
        try (SqlSession session = factory.openSession()) {
            assertThat(session.getMapper(AbsIdentityMapper.class).queryOccupiedIdentityCodes("ABS1")).isEmpty();
        }
    }

    /** 忽略自动入池时同时软删除在池状态和对应调库日志，人工记录不进入该条件 */
    @Test
    public void ignorePassiveInboundShouldDeletePoolStatusAndAdjustLog() {
        jdbc.update("INSERT INTO ip_adjust_log(id,security_code,security_type,adjust_type,adjust_mode,target_pool_id,audit_status,is_deleted) VALUES(1,'ABS1','abs','自动调整','调入',101,'20',0)");
        jdbc.update("INSERT INTO ip_pool_status(id,security_code,security_type,adjust_type,adjust_mode,adjust_log_id,target_pool_id,audit_status,is_deleted) VALUES(1,'ABS1','abs','自动调整','调入',1,101,'20',0)");
        try (SqlSession session = factory.openSession()) {
            AbsIdentityMapper mapper = session.getMapper(AbsIdentityMapper.class);
            assertThat(mapper.deletePassiveInboundLog("ABS1", 101L)).isEqualTo(1);
            assertThat(mapper.deletePassiveInboundStatus("ABS1", 101L)).isEqualTo(1);
            session.commit();
        }
        assertThat(jdbc.queryForObject("SELECT is_deleted FROM ip_pool_status WHERE id=1", Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT is_deleted FROM ip_adjust_log WHERE id=1", Integer.class)).isEqualTo(1);
    }

    /** 未确认 ABS 的定时入池日志可查询并按研究员结论转为无效 */
    @Test
    public void scheduledPendingInboundLogShouldBeInvalidated() {
        jdbc.update("INSERT INTO ip_adjust_log(id,security_code,security_short_name,security_type,adjust_type,adjust_mode,"
                + "target_pool_id,target_pool_name,pool_type,flow_type,audit_status,is_deleted) "
                + "VALUES(1,'ABS1','测试ABS','abs','自动调整','调入',101,'目标池','forbidden','absIdentityPending','00',0)");
        try (SqlSession session = factory.openSession()) {
            AbsIdentityMapper mapper = session.getMapper(AbsIdentityMapper.class);
            IpAdjustLogBo pending = mapper.queryPendingScheduledInboundLog("ABS1", 101L);
            assertThat(pending.getId()).isEqualTo(1L);
            assertThat(pending.getFlowType()).isEqualTo("absIdentityPending");
            assertThat(mapper.editPendingScheduledInboundSecurityShortName(1L, "补回ABS")).isEqualTo(1);
            assertThat(mapper.editPendingScheduledInboundInvalid(1L)).isEqualTo(1);
            session.commit();
        }
        assertThat(jdbc.queryForObject("SELECT security_short_name FROM ip_adjust_log WHERE id=1", String.class))
                .isEqualTo("补回ABS");
        assertThat(jdbc.queryForObject("SELECT audit_status FROM ip_adjust_log WHERE id=1", String.class))
                .isEqualTo("-1");
    }

    /** 研究员确认主体时，定时入池日志应同步更新为已完成入池原因 */
    @Test
    public void scheduledPendingInboundLogShouldBeApprovedWithConfirmedReason() {
        jdbc.update("INSERT INTO ip_adjust_log(id,security_code,security_short_name,security_type,adjust_type,adjust_mode,"
                + "target_pool_id,target_pool_name,pool_type,flow_type,adjust_reason,audit_status,is_deleted) "
                + "VALUES(1,'ABS1','测试ABS','abs','自动调整','调入',101,'目标池','forbidden',"
                + "'absIdentityPending','ABS主体自动联动入池（待确认）（触发主体：C10001）','00',0)");
        String confirmedReason = "ABS主体自动联动入池（研究员确认主体：C10001，已完成入池）（触发主体：C10001）";
        try (SqlSession session = factory.openSession()) {
            AbsIdentityMapper mapper = session.getMapper(AbsIdentityMapper.class);
            assertThat(mapper.editPendingScheduledInboundApproved(1L, confirmedReason)).isEqualTo(1);
            session.commit();
        }
        assertThat(jdbc.queryForObject("SELECT adjust_reason FROM ip_adjust_log WHERE id=1", String.class))
                .isEqualTo(confirmedReason);
        assertThat(jdbc.queryForObject("SELECT audit_status FROM ip_adjust_log WHERE id=1", String.class))
                .isEqualTo("20");
    }

    /** CRMW 使用共用日志及独立快照，审核中和驳回待修改均占用主体 */
    @Test
    public void crmwPendingShouldUseSharedLogAndCrmwSnapshot() {
        jdbc.update("INSERT INTO ip_adjust_log(id,security_code,security_type,target_pool_id,pool_type,crmw_scode,audit_status,is_deleted) VALUES(1,'ABS1','abs',101,'crmw','CRMW.IB','00',0)");
        jdbc.update("INSERT INTO ip_adjust_security_snapshot_crmw(adjust_log_id,wind_code,issuer,issuer_code,rating_bondissuer,rating_bondissuer_agency,inner_issuer_rating,is_deleted) VALUES(1,'ABS1','甲','A','AA+','R1','2',0)");
        for (String status : Arrays.asList("00", "11")) {
            jdbc.update("UPDATE ip_adjust_log SET audit_status=?", status);
            try (SqlSession session = factory.openSession()) {
                AbsIdentityMapper mapper = session.getMapper(AbsIdentityMapper.class);
                assertThat(mapper.queryOccupiedIdentityCodes("ABS1")).containsExactly("A");
                SecurityInfoBo identity = mapper.queryPendingIdentityDetail("ABS1");
                assertThat(identity.getIssuerCode()).isEqualTo("A");
                assertThat(identity.getIssuer()).isEqualTo("甲");
                assertThat(identity.getInnerIssuerRating()).isEqualTo("2");
                assertThat(identity.getRatingBondissuer()).isEqualTo("AA+");
                assertThat(identity.getRatingBondissuerAgency()).isEqualTo("R1");
            }
        }
        jdbc.update("UPDATE ip_adjust_log SET audit_status='99'");
        try (SqlSession session = factory.openSession()) {
            assertThat(session.getMapper(AbsIdentityMapper.class).queryOccupiedIdentityCodes("ABS1")).isEmpty();
        }
    }

    /** 两条链路同时有申请时都参与唯一主体校验，不能因共用日志而读取错快照 */
    @Test
    public void ordinaryAndCrmwPendingShouldReserveIdentityTogether() {
        jdbc.update("INSERT INTO ip_adjust_log(id,security_code,security_type,target_pool_id,pool_type,crmw_scode,audit_status,is_deleted) VALUES(1,'ABS1','abs',101,'crmw',NULL,'00',0),(2,'ABS1','abs',102,'crmw','CRMW.IB','11',0)");
        jdbc.update("INSERT INTO ip_adjust_security_snapshot(adjust_log_id,wind_code,issuer_code,is_deleted) VALUES(1,'ABS1','A',0)");
        jdbc.update("INSERT INTO ip_adjust_security_snapshot_crmw(adjust_log_id,wind_code,issuer_code,is_deleted) VALUES(2,'ABS1','B',0)");
        try (SqlSession session = factory.openSession()) {
            AbsIdentityMapper mapper = session.getMapper(AbsIdentityMapper.class);
            assertThat(mapper.queryOccupiedIdentityCodes("ABS1")).containsExactlyInAnyOrder("A", "B");
            AbsIdentityService service = new AbsIdentityService();
            ReflectionTestUtils.setField(service, "absIdentityMapper", mapper);
            assertThatThrownBy(() -> service.validateIdentity("ABS1", "A")).hasMessageContaining("主体[B]");
            assertThatThrownBy(() -> service.validateIdentity("ABS1", "B")).hasMessageContaining("主体[A]");
        }
    }

    /** A、B 兼任多个角色也只返回去重主体，四类之外的关系不参与 */
    @Test
    public void relatedSubjectsShouldUseExactlyTheFourTypes() {
        jdbc.update("INSERT INTO ais_inv_ods.wind_cbondissuer VALUES ('ABS1','A','甲',115201000,NOW()),('ABS1','B','乙',115200000,NOW()),('ABS1','B','乙',115203000,NOW()),('ABS1','X','范围外',999,NOW())");
        jdbc.update("INSERT INTO ip_pool_status(id,security_code,security_type,target_pool_id,audit_status,is_deleted,adjust_type) VALUES(1,'B','company',101,'20',0,'手工调整'),(2,'X','company',101,'20',0,'手工调整')");
        try (SqlSession session = factory.openSession()) {
            AbsIdentityMapper mapper = session.getMapper(AbsIdentityMapper.class);
            assertThat(mapper.queryOtherCompanyInPool("ABS1", "A", 101L)).containsExactly("B");
            assertThat(mapper.queryCompanyPoolContext("ABS1", 101L)).containsExactly("A:out:0", "B:in:0");
        }
    }

    /** A 不在主体池但 B 仍在时不能在候选 SQL 中直接忽略，后续需要生成研究员提醒 */
    @Test
    public void remainingRelatedCompanyShouldNotHideOutboundReminderCandidate() {
        jdbc.update("UPDATE rrs_securityinfo SET issuer_code='A',security_status='L'");
        jdbc.update("INSERT INTO dict_security_type VALUES ('company','主体','company',0)");
        jdbc.update("INSERT INTO ais_inv_ods.wind_cbondissuer VALUES ('ABS1','B','乙',115200000,NOW())");
        jdbc.update("INSERT INTO ip_pool_status(id,security_code,security_type,target_pool_id,audit_status,is_deleted) VALUES(1,'ABS1','abs',101,'20',0),(2,'B','company',202,'20',0)");
        try (SqlSession session = factory.openSession()) {
            assertThat(session.getMapper(AbsIdentityMapper.class).queryOtherCompanyInPool("ABS1", "A", 202L))
                    .containsExactly("B");
        }
    }

    /** 人工录入的临时担保人可用于单笔、批量回显及批量校验 */
    @Test
    public void temporaryGuarantorShouldBeAvailableWithoutWindRelation() {
        jdbc.update("INSERT INTO rrs_securityinfo(wind_code, security_source, security_status, guarant_flag, guarantor_id, guarantor)"
                + " VALUES ('TEMP1','temporary','L',1,'G01','录入担保人'),"
                + " ('OFFICIAL1','official','L',1,'G01','正式主档担保人')");
        jdbc.update("INSERT INTO ais_inv_analysis.v_inv_grade_result VALUES ('G01',NULL,'2',NOW())");
        try (SqlSession session = factory.openSession()) {
            SecurityPoolAdjustMapper mapper = session.getMapper(SecurityPoolAdjustMapper.class);
            assertThat(mapper.queryRelatedRatingCompanyList("TEMP1")).singleElement().satisfies(row -> {
                assertThat(row.getCompanyCode()).isEqualTo("G01");
                assertThat(row.getCompanyName()).isEqualTo("录入担保人");
                assertThat(row.getInnerRating()).isEqualTo("2");
                assertThat(row.getRelationTypeCode()).isEqualTo(115004000L);
            });
            assertThat(mapper.queryRelatedRatingCompanyList("OFFICIAL1")).isEmpty();
            assertThat(session.getMapper(CommonMapper.class).queryGuarantorGradeList(Arrays.asList("TEMP1", "OFFICIAL1")))
                    .singleElement().satisfies(row -> assertThat(row.getWindcode()).isEqualTo("G01"));
            assertThat(session.getMapper(BatchSecurityCheckMapper.class).queryRatingCompanies(Arrays.asList("TEMP1", "OFFICIAL1")))
                    .singleElement().satisfies(row -> assertThat(row.getCompanyCode()).isEqualTo("G01"));
        }
        jdbc.update("INSERT INTO ais_inv_ods.wind_cbondissuer VALUES ('TEMP1','G01','Wind担保人',115004000,NOW())");
        try (SqlSession session = factory.openSession()) {
            assertThat(session.getMapper(SecurityPoolAdjustMapper.class).queryRelatedRatingCompanyList("TEMP1"))
                    .singleElement().satisfies(row -> assertThat(row.getCompanyName()).isEqualTo("Wind担保人"));
        }
    }

    /** 按评级日期取最新认可外评，评级与机构取同一条记录；两段式自选权益人同时支持有内评与无内评主体 */
    @Test
    public void candidatesShouldReturnLatestRecognizedOuterRatingAndAgencyTogether() {
        jdbc.update("INSERT INTO ais_inv_ods.wind_cbondissuer VALUES ('ABS1','A','甲',115201000,NOW())");
        jdbc.update("INSERT INTO ais_inv_analysis.v_inv_grade_result VALUES('A','甲内评名','2',NOW())");
        jdbc.update("INSERT INTO ais_inv_ods.wind_compintroduction(COMP_ID, COMP_NAME, COMP_SNAME) VALUES"
                + "('A','甲全称','甲简称'),('NO_GRADE','仅公司简介全称',NULL)");
        jdbc.update("INSERT INTO dict_external_rating_agency VALUES ('R1',0),('R2',0)");
        jdbc.update("INSERT INTO ais_inv_ods.wind_cbondissuerrating"
                + " (object_id,s_info_compcode,b_info_creditrating,b_info_creditratingagency,ann_dt,ann_dt2,opdate)"
                + " VALUES ('1','A','AA','R1','20260101','20260301',NOW()),"
                + " ('2','A','AA+','R2','20260201','20260201',NOW()),"
                + " ('3','A','AAA','INVALID','20260401','20260401',NOW())");
        try (SqlSession session = factory.openSession()) {
            SecurityPoolAdjustMapper mapper = session.getMapper(SecurityPoolAdjustMapper.class);
            BatchSecurityCheckMapper batchMapper = session.getMapper(BatchSecurityCheckMapper.class);
            assertThat(mapper.queryRelatedRatingCompanyList("ABS1")).singleElement().satisfies(row -> {
                assertThat(row.getCompanyCode()).isEqualTo("A");
                assertThat(row.getInnerRating()).isEqualTo("2");
                assertThat(row.getRatingBondissuer()).isEqualTo("AA+");
                assertThat(row.getRatingBondissuerAgency()).isEqualTo("R2");
            });
            // 单条防伪两段式查询：有内评主体优先取内评名称并补齐内外评，无内评主体正常返回且评级为空
            assertThat(AbsIdentityService.querySelfSelectedRightsHolderByCode(mapper, "A")).satisfies(row -> {
                assertThat(row.getCompanyName()).isEqualTo("甲内评名");
                assertThat(row.getInnerRating()).isEqualTo("2");
                assertThat(row.getRatingTime()).isNotNull();
                assertThat(row.getRatingBondissuer()).isEqualTo("AA+");
                assertThat(row.getRatingBondissuerAgency()).isEqualTo("R2");
            });
            assertThat(AbsIdentityService.querySelfSelectedRightsHolderByCode(mapper, "NO_GRADE")).satisfies(row -> {
                assertThat(row.getCompanyName()).isEqualTo("仅公司简介全称");
                assertThat(row.getInnerRating()).isNull();
                assertThat(row.getRatingTime()).isNull();
                assertThat(row.getRatingBondissuer()).isNull();
                assertThat(row.getRatingBondissuerAgency()).isNull();
            });
            // 列表接口两段式查询：同时返回有内评和无内评主体并写入候选缓存
            SecurityPoolAdjustService adjustService = new SecurityPoolAdjustService();
            AbsIdentityService identityService = new AbsIdentityService();
            ReflectionTestUtils.setField(adjustService, "securityPoolAdjustMapper", mapper);
            ReflectionTestUtils.setField(adjustService, "absIdentityService", identityService);
            SelfSelectedRightsHolderReq req = new SelfSelectedRightsHolderReq();
            List<SelfSelectedRightsHolderDto> list = adjustService.querySelfSelectedRightsHolderList(req);
            assertThat(list).hasSize(2);
            assertThat(list).filteredOn(row -> "A".equals(row.getCompanyCode())).singleElement().satisfies(row -> {
                assertThat(row.getCompanyName()).isEqualTo("甲内评名");
                assertThat(row.getInnerRating()).isEqualTo("2");
                assertThat(row.getRatingBondissuer()).isEqualTo("AA+");
                assertThat(row.getRatingBondissuerAgency()).isEqualTo("R2");
            });
            assertThat(list).filteredOn(row -> "NO_GRADE".equals(row.getCompanyCode())).singleElement().satisfies(row -> {
                assertThat(row.getCompanyName()).isEqualTo("仅公司简介全称");
                assertThat(row.getInnerRating()).isNull();
                assertThat(row.getRatingBondissuer()).isNull();
            });
            assertThat(identityService.findSelf("NO_GRADE")).isNotNull();
            // 批量防伪两段式查询：复用统一评级补全查询，与单条和列表口径完全一致
            List<SelfSelectedRightsHolderDto> batchEnriched = AbsIdentityService.enrichSelfSelectedRatings(
                    batchMapper.querySelfSelectedCompanies(Arrays.asList("A", "NO_GRADE")),
                    mapper::querySelfSelectedInnerGradeList,
                    mapper::querySelfSelectedOuterRatingList);
            assertThat(batchEnriched).filteredOn(row -> "A".equals(row.getCompanyCode())).singleElement().satisfies(row -> {
                assertThat(row.getCompanyName()).isEqualTo("甲内评名");
                assertThat(row.getInnerRating()).isEqualTo("2");
                assertThat(row.getRatingBondissuer()).isEqualTo("AA+");
                assertThat(row.getRatingBondissuerAgency()).isEqualTo("R2");
            });
            assertThat(batchEnriched).filteredOn(row -> "NO_GRADE".equals(row.getCompanyCode())).singleElement().satisfies(row -> {
                assertThat(row.getCompanyName()).isEqualTo("仅公司简介全称");
                assertThat(row.getInnerRating()).isNull();
                assertThat(row.getRatingBondissuer()).isNull();
            });
            assertThat(session.getMapper(CommonMapper.class).queryGuarantorGradeList(Collections.singletonList("ABS1")))
                    .singleElement().satisfies(row -> {
                        assertThat(row.getRatingBondissuer()).isEqualTo("AA+");
                        assertThat(row.getRatingBondissuerAgency()).isEqualTo("R2");
                    });
            assertThat(session.getMapper(WindRatingMapper.class).queryLatestRating("A", Arrays.asList("R1", "R2"))
                    .getCreditRating()).isEqualTo("AA+");
        }
    }

    /** 成功入库后在库期间锁定主体，全部出库且无在途时解锁可换选，同时主档保留上次权益人 */
    @Test
    public void identityLifecycleShouldPersistOnlyOnApprovalAndRemainBoundAfterClear() {
        jdbc.update("INSERT INTO ip_adjust_log(id,security_code,security_type,target_pool_id,audit_status,is_deleted) VALUES (1,'ABS1','abs',101,'00',0)");
        jdbc.update("INSERT INTO ip_adjust_security_snapshot(adjust_log_id,wind_code,issuer,issuer_code,rating_bondissuer,rating_bondissuer_agency,inner_issuer_rating,is_deleted) VALUES(1,'ABS1','甲','A','AA+','R1','2',0)");
        try (SqlSession session = factory.openSession(false)) {
            AbsIdentityService service = new AbsIdentityService();
            ReflectionTestUtils.setField(service, "absIdentityMapper", session.getMapper(AbsIdentityMapper.class));
            ReflectionTestUtils.setField(service, "securityPoolAdjustMapper", session.getMapper(SecurityPoolAdjustMapper.class));
            // 1. 审批通过前主档未写入，但在途快照占用主体 A，阻止切换为 B
            assertThat(jdbc.queryForObject("SELECT issuer_code FROM rrs_securityinfo", String.class)).isNull();
            assertThatThrownBy(() -> service.validateIdentity("ABS1", "B")).hasMessageContaining("主体[A]");
            IpAdjustLogBo log = new IpAdjustLogBo();
            log.setId(1L);
            log.setSecurityCode("ABS1");
            log.setAdjustMode("调入");
            service.approveIdentities(Collections.singletonList(log));
            session.commit();
            // 2. 审批通过落池后，主档回写五字段且在库期间锁定主体 A
            assertThat(jdbc.queryForObject("SELECT issuer_code FROM rrs_securityinfo", String.class)).isEqualTo("A");
            assertThat(jdbc.queryForObject("SELECT rating_bondissuer_agency FROM rrs_securityinfo", String.class)).isEqualTo("R1");
            jdbc.update("UPDATE ip_adjust_log SET audit_status='20'");
            jdbc.update("INSERT INTO ip_pool_status(id,security_code,security_type,target_pool_id,audit_status,is_deleted) VALUES(1,'ABS1','abs',101,'20',0)");
            assertThatThrownBy(() -> service.validateIdentity("ABS1", "B"))
                    .hasMessageContaining("主体[A]").hasMessageContaining("不能更换主体");
            session.rollback(true);
            // 3. 全部出库且无在途时解锁，允许换选 B，同时主档保留上次权益人 A 且不视为锁定占用
            jdbc.update("UPDATE ip_pool_status SET is_deleted=1");
            service.validateIdentity("ABS1", "B");
            service.validateIdentity("ABS1", "A");
            SecurityInfoBo master = session.getMapper(SecurityPoolAdjustMapper.class).querySecurityBoByCode("ABS1");
            assertThat(master.getIssuerCode()).isEqualTo("A");
            assertThat(service.queryCurrentIdentity(master)).isNull();
            session.rollback(true);
            assertThat(jdbc.queryForObject("SELECT issuer_code FROM ip_adjust_security_snapshot WHERE adjust_log_id=1", String.class)).isEqualTo("A");
        }
    }
}
