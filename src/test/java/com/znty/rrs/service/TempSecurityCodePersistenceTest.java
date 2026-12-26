package com.znty.rrs.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.pagehelper.PageHelper;
import com.github.pagehelper.PageInterceptor;
import com.znty.rrs.entity.tempsecuritycode.TempSecurityCodeDto;
import com.znty.rrs.entity.tempsecuritycode.TempSecurityCodeReq;
import com.znty.rrs.entity.securitypooladjust.SecurityPoolAdjustReq;
import com.znty.rrs.entity.securitypooladjust.SecurityInfoDto;
import com.znty.rrs.entity.crmwpooladjust.CrmwPoolAdjustReq;
import com.znty.rrs.mapper.TempSecurityCodeMapper;
import com.znty.rrs.mapper.SecurityPoolAdjustMapper;
import com.znty.rrs.mapper.CrmwPoolAdjustMapper;
import com.znty.rrs.mapper.ForbiddenAbsPoolAdjustMapper;
import com.znty.rrs.mapper.WindCodeSyncMapper;
import com.znty.rrs.entity.schedule.WindCodeChangeDto;
import com.znty.rrs.common.enums.WindCodeChangeResult;
import com.znty.rrs.entity.bo.AdjustSecuritySnapshotCrmwBo;
import com.znty.rrs.entity.common.SecurityMarketDto;
import com.znty.rrs.entity.bo.IpAdjustLogBo;
import com.znty.rrs.entity.bo.SecurityInfoBo;
import com.znty.rrs.entity.bo.TempSecurityCodeBo;
import com.znty.rrs.entity.bo.AdjustSecuritySnapshotBo;
import com.znty.rrs.exception.BizException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.sql.Timestamp;
import java.text.SimpleDateFormat;
import java.util.Arrays;
import java.util.UUID;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.aopalliance.intercept.MethodInterceptor;
import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.junit.After;
import org.junit.Assume;
import org.junit.Before;
import org.junit.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.mybatis.spring.transaction.SpringManagedTransactionFactory;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.beans.BeanUtils;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.util.AopTestUtils;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 使用生产 DDL、真实 Mapper 和 Spring 事务验证临时证券 ID，不连接业务数据库。 */
public class TempSecurityCodePersistenceTest {

    /** 独立内存库查询组件 */
    private JdbcTemplate jdbc;
    /** 生产临时代码 Mapper */
    private TempSecurityCodeMapper mapper;
    /** 带事务的临时代码服务 */
    private TempSecurityCodeService service;
    /** 仅同券外部市场映射使用可控桩，其余使用生产 SQL。 */
    private SecurityMarketService markets;
    /** 真实调库 Mapper，供测试建立原申请和快照。 */
    private SecurityPoolAdjustMapper adjustMapper;
    /** 真实 CRMW 池状态及快照 Mapper。 */
    private CrmwPoolAdjustMapper crmwMapper;

    /** ABS 禁投池的实际选券查询 */
    private ForbiddenAbsPoolAdjustMapper forbiddenAbsMapper;

    /** 真实 Wind 事件与主档 Mapper。 */
    private WindCodeSyncMapper windMapper;

    /** 创建生产表结构及真实 Mapper，市场查询使用固定正式证券的市场。 */
    @Before
    public void setUp() throws Exception {
        PageHelper.clearPage();
        String version = System.getProperty("java.specification.version");
        int major = Integer.parseInt(version.startsWith("1.") ? version.substring(2) : version);
        Assume.assumeTrue("H2 2.3.232 持久化测试需 Java 11 以上运行时", major >= 11);
        DriverManagerDataSource source = new DriverManagerDataSource();
        source.setDriverClassName("org.h2.Driver");
        source.setUrl("jdbc:h2:mem:temp_security_" + UUID.randomUUID()
                + ";MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_UPPER=false");
        jdbc = new JdbcTemplate(source);
        for (String file : Arrays.asList("rrs_temp_security_code_schema.sql", "rrs_external_import_schema.sql",
                "rrs_security_pool_adjust_schema.sql", "rrs_crmw_pool_status_schema.sql",
                "rrs_pool_init_schema.sql", "rrs_adjust_snapshot_schema.sql")) {
            // 在隔离内存库使用生产列定义
            createSchema(file);
        }
        jdbc.execute("CREATE ALIAS DATE_FORMAT FOR 'com.znty.rrs.service.TempSecurityCodePersistenceTest.formatDate'");
        jdbc.execute("CREATE SCHEMA ais_inv_analysis");
        jdbc.execute("CREATE TABLE ais_inv_analysis.v_inv_grade_result (windcode VARCHAR(100), total_score VARCHAR(50), ts TIMESTAMP)");
        jdbc.execute("CREATE TABLE ais_inv_analysis.t_inv_company (wind_code VARCHAR(100), full_name VARCHAR(100), short_names VARCHAR(100))");
        jdbc.execute("CREATE SCHEMA ais_inv_ods");
        jdbc.execute("CREATE TABLE ais_inv_ods.wind_compintroduction (COMP_ID VARCHAR(40),COMP_NAME VARCHAR(200),"
                + "COMP_SNAME VARCHAR(100),REGISTERNUMBER VARCHAR(30))");
        jdbc.update("INSERT INTO ais_inv_ods.wind_compintroduction VALUES ('C10001','测试发行主体','主体简称','913100000000000001')");
        jdbc.execute("CREATE TABLE dict_security_type (security_type VARCHAR(64),security_type_name VARCHAR(100)"
                + ",category_type VARCHAR(32),is_deleted INT)");
        jdbc.update("INSERT INTO dict_security_type VALUES ('mtn','中期票据','bond',0)");
        jdbc.update("INSERT INTO rrs_securityinfo(wind_code,sec_id,short_name,security_type,security_status,security_source)"
                + " VALUES ('FORMAL.IB','OFFICIAL_ID','正式证券','mtn','L','official')");
        Configuration config = new Configuration();
        config.setMapUnderscoreToCamelCase(true);
        config.addInterceptor(new PageInterceptor());
        config.setEnvironment(new Environment("test", new SpringManagedTransactionFactory(), source));
        for (String name : Arrays.asList("TempSecurityCodeMapper", "SecurityPoolAdjustMapper", "CrmwPoolAdjustMapper",
                "WindCodeSyncMapper", "ForbiddenAbsPoolAdjustMapper")) {
            try (InputStream xml = getClass().getResourceAsStream("/mapper/" + name + ".xml")) {
                new XMLMapperBuilder(xml, config, name + ".xml", config.getSqlFragments()).parse();
            }
        }
        SqlSessionTemplate session = new SqlSessionTemplate(new SqlSessionFactoryBuilder().build(config));
        mapper = session.getMapper(TempSecurityCodeMapper.class);
        forbiddenAbsMapper = session.getMapper(ForbiddenAbsPoolAdjustMapper.class);
        markets = mock(SecurityMarketService.class);
        when(markets.queryMarketCode("FORMAL.IB")).thenReturn("NIB");
        adjustMapper = session.getMapper(SecurityPoolAdjustMapper.class);
        TempSecurityCodeService target = new TempSecurityCodeService();
        ReflectionTestUtils.setField(target, "tempSecurityCodeMapper", mapper);
        ReflectionTestUtils.setField(target, "securityMarketService", markets);
        windMapper = session.getMapper(WindCodeSyncMapper.class);
        ReflectionTestUtils.setField(target, "windCodeSyncMapper", windMapper);
        TempSecurityCodeBusinessConverter converter = new TempSecurityCodeBusinessConverter();
        ReflectionTestUtils.setField(converter, "tempSecurityCodeMapper", mapper);
        ReflectionTestUtils.setField(converter, "securityPoolAdjustMapper", adjustMapper);
        crmwMapper = session.getMapper(CrmwPoolAdjustMapper.class);
        ReflectionTestUtils.setField(converter, "crmwPoolAdjustMapper", crmwMapper);
        ReflectionTestUtils.setField(converter, "securityMarketService", markets);
        ReflectionTestUtils.setField(target, "businessConverter", converter);
        DataSourceTransactionManager manager = new DataSourceTransactionManager(source);
        ProxyFactory proxy = new ProxyFactory(target);
        proxy.setProxyTargetClass(true);
        proxy.addAdvice(new TransactionInterceptor(manager, new AnnotationTransactionAttributeSource()));
        service = (TempSecurityCodeService) proxy.getProxy();
    }

    /** 新增只存到期日和摘牌日，发起时计算期限，历史详情仍读取快照 */
    @Test
    public void shouldCalculateTemporaryTermOnlyForNewApplicationAndKeepHistory() throws Exception {
        LocalDate today = LocalDate.now(ZoneId.of("Asia/Shanghai"));
        LocalDate maturity = today.plusYears(2).plusDays(5);
        ZoneId dbZone = ZoneId.systemDefault();
        TempSecurityCodeReq req = addReq("TEMP-TERM.IB");
        req.setTempIssueDate(Date.from(today.minusYears(1).atStartOfDay(dbZone).toInstant()));
        req.setTempMaturityDate(Date.from(maturity.atStartOfDay(dbZone).toInstant()));
        service.addTempSecurityCode(req);

        String expectedDate = maturity.format(DateTimeFormatter.BASIC_ISO_DATE);
        assertThat(jdbc.queryForMap("SELECT maturity_date, delist_date, date_exists_str FROM rrs_securityinfo WHERE wind_code = ?",
                req.getTempSecurityCode())).containsEntry("maturity_date", expectedDate)
                .containsEntry("delist_date", expectedDate).containsEntry("date_exists_str", null);

        IpAdjustLogBo log = baseLog(req.getTempSecurityCode(), 100L);
        adjustMapper.addAdjustLog(log);
        AdjustSecuritySnapshotBo snapshot = new AdjustSecuritySnapshotBo();
        snapshot.setAdjustLogId(log.getId());
        snapshot.setWindCode(req.getTempSecurityCode());
        snapshot.setSecurityType("mtn");
        snapshot.setMaturityDate("20991231");
        snapshot.setDateExistsStr("8年");
        snapshot.setSubmitTime(new Date());
        adjustMapper.addAdjustSecuritySnapshot(snapshot);

        SecurityPoolAdjustService detailService = new SecurityPoolAdjustService();
        SecurityPoolAdjustMapper detailMapper = mock(SecurityPoolAdjustMapper.class, delegatesTo(adjustMapper));
        doReturn(null).when(detailMapper).queryLatestAnalysisByIssuerWithinDays(
                req.getTempSecurityCode(), SecurityPoolCheckRules.SIMPLE_INBOUND_HISTORY_DAYS);
        ReflectionTestUtils.setField(detailService, "securityPoolAdjustMapper", detailMapper);
        ReflectionTestUtils.setField(detailService, "securityMarketService", markets);
        SecurityPoolAdjustReq detailReq = new SecurityPoolAdjustReq();
        detailReq.setSecurityCode(req.getTempSecurityCode());
        detailReq.setNewAdjustment(true);
        assertThat(detailService.querySecurityDetail(detailReq).getDateExistsStr()).startsWith("2年");
        assertThat(detailService.querySecurityDetail(detailReq).getMaturityDate()).isEqualTo(expectedDate);
        assertThat(detailService.querySecurityMasterDetail(detailReq).getDateExistsStr()).isNull();
        detailReq.setAdjustLogId(log.getId());
        assertThat(detailService.querySecurityDetail(detailReq).getDateExistsStr()).isEqualTo("8年");
        assertThat(detailService.querySecurityDetail(detailReq).getMaturityDate()).isEqualTo("20991231");

        IpAdjustLogBo logWithoutSnapshot = baseLog(req.getTempSecurityCode(), 101L);
        logWithoutSnapshot.setSubmitTime(Date.from(maturity.plusDays(5).atStartOfDay(ZoneId.of("Asia/Shanghai")).toInstant()));
        adjustMapper.addAdjustLog(logWithoutSnapshot);
        detailReq.setNewAdjustment(false);
        detailReq.setAdjustLogId(logWithoutSnapshot.getId());
        assertThat(detailService.querySecurityDetail(detailReq).getDateExistsStr()).isEqualTo("-5天");
    }

    /** 新增临时代码时，债券标记默认按否处理，选是后写入占位主档 */
    @Test
    public void addedTemporaryBondShouldSaveSelectedFlagsAndDefaultToNo() throws Exception {
        jdbc.update("INSERT INTO ais_inv_ods.wind_compintroduction VALUES ('C10002','测试担保人','担保简称',NULL)");
        jdbc.update("INSERT INTO ais_inv_analysis.v_inv_grade_result VALUES ('C10001','3',NOW()), ('C10002','1',NOW())");
        service.addTempSecurityCode(addReq("TEMP-NO.IB"));
        TempSecurityCodeReq req = addReq("TEMP-YES.IB");
        req.setGuarantFlag(1);
        assertThatThrownBy(() -> service.addTempSecurityCode(req)).hasMessageContaining("请选择担保人");
        req.setGuarantorId("NOT_FOUND");
        assertThatThrownBy(() -> service.addTempSecurityCode(req)).hasMessageContaining("担保人不存在");
        req.setGuarantorId("C10002");
        req.setYxFlag(1);
        req.setCjFlag(1);
        req.setPrivateFlag(1);
        req.setInrightFlag(1);
        req.setRedemptionFlag(1);
        req.setRepurchaseFlag(1);
        req.setStdCreditFlag(1);
        service.addTempSecurityCode(req);

        String sql = "SELECT guarant_flag, yx_flag, cj_flag, private_flag, issue_type, inright_flag, redemption_flag, repurchase_flag, std_credit_flag,"
                + " issuer_code, inner_issuer_rating, guarantor, guarantor_id, inner_guarantor_rating"
                + " FROM rrs_securityinfo WHERE wind_code = ?";
        assertThat(jdbc.queryForMap(sql, "TEMP-NO.IB")).containsEntry("guarant_flag", 0)
                .containsEntry("yx_flag", 0).containsEntry("cj_flag", 0).containsEntry("private_flag", 0)
                .containsEntry("issue_type", null)
                .containsEntry("inright_flag", 0).containsEntry("redemption_flag", 0).containsEntry("repurchase_flag", 0)
                .containsEntry("std_credit_flag", 0)
                .containsEntry("guarantor", null).containsEntry("guarantor_id", null)
                .containsEntry("inner_guarantor_rating", null);
        assertThat(jdbc.queryForMap(sql, "TEMP-YES.IB")).containsEntry("guarant_flag", 1)
                .containsEntry("yx_flag", 1).containsEntry("cj_flag", 1).containsEntry("private_flag", 1)
                .containsEntry("issue_type", "私募")
                .containsEntry("inright_flag", 1).containsEntry("redemption_flag", 1).containsEntry("repurchase_flag", 1)
                .containsEntry("std_credit_flag", 1)
                .containsEntry("issuer_code", "C10001").containsEntry("inner_issuer_rating", "3")
                .containsEntry("guarantor", "测试担保人").containsEntry("guarantor_id", "C10002")
                .containsEntry("inner_guarantor_rating", "1");
    }

    /** 新增临时资产支持证券后，禁投池可按 ABS 主档标识选券 */
    @Test
    public void addedTemporaryAbsShouldBeSearchableInForbiddenAbsPool() throws Exception {
        jdbc.update("INSERT INTO dict_security_type VALUES ('abs','资产支持证券','bond',0)"
                + ", ('abs_all','资产证券化','bond',0)");
        TempSecurityCodeReq abs = addReq("TEMPABS001.IB");
        abs.setTempSecurityType("abs");
        service.addTempSecurityCode(abs);
        TempSecurityCodeReq absAll = addReq("TEMPABS002.IB");
        absAll.setTempSecurityType("abs_all");
        service.addTempSecurityCode(absAll);

        assertThat(jdbc.queryForObject("SELECT abs_flag FROM rrs_securityinfo WHERE wind_code = ?",
                Integer.class, "TEMPABS001.IB")).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT abs_flag FROM rrs_securityinfo WHERE wind_code = ?",
                Integer.class, "TEMPABS002.IB")).isNull();
        assertThat(forbiddenAbsMapper.querySecurityPage("TEMPABS", null, null, null))
                .extracting(SecurityInfoDto::getWindCode)
                .containsExactly("TEMPABS001.IB");
    }

    /** 验证发行主体直接限制 100 条，并可组合使用三个弹窗条件 */
    @Test
    public void issuerOptionListShouldLimitMatchedRowsAndApplyFilters() {
        // 测试库移除内评来源，确认主体列表只依赖公司简介
        jdbc.execute("DROP TABLE ais_inv_analysis.v_inv_grade_result");
        jdbc.update("INSERT INTO ais_inv_ods.wind_compintroduction (COMP_ID, COMP_NAME, REGISTERNUMBER)"
                + " SELECT CONCAT('B', X), '测试发行主体', '913100000000000002' FROM SYSTEM_RANGE(1, 105)");
        jdbc.update("INSERT INTO ais_inv_ods.wind_compintroduction (COMP_ID, COMP_NAME, REGISTERNUMBER) VALUES"
                + " ('C10002', '其他主体', '913100000000000003')"
                + ", ('C10003', '测试发行主体', '913200000000000004')"
                + ", ('', '测试待补代码主体', '913100000000000005')"
                + ", (NULL, '测试待补代码主体', '913100000000000006')");

        TempSecurityCodeReq.IssuerQueryReq req = new TempSecurityCodeReq.IssuerQueryReq();
        assertThat(service.queryIssuerOptionList(req)).hasSize(100);
        req.setCompanyFullName("发行");
        req.setRegisterNumber("9131");
        assertThat(service.queryIssuerOptionList(req)).hasSize(100);

        req.setCompanyCode("C100");
        List<TempSecurityCodeDto.IssuerOption> rows = service.queryIssuerOptionList(req);
        assertThat(rows).hasSize(1);
        TempSecurityCodeDto.IssuerOption issuer = rows.get(0);
        assertThat(issuer.getCompanyCode()).isEqualTo("C10001");
        assertThat(issuer.getCompanyFullName()).isEqualTo("测试发行主体");
        assertThat(issuer.getCompanyShortName()).isEqualTo("主体简称");
        assertThat(issuer.getRegisterNumber()).isEqualTo("913100000000000001");

        req.setCompanyCode(null);
        req.setCompanyFullName("待补代码");
        assertThat(service.queryIssuerOptionList(req))
                .extracting(TempSecurityCodeDto.IssuerOption::getCompanyCode)
                .containsExactlyInAnyOrder("", null);
    }

    /** 验证公司简介不足 100 条时兜底补查 AIS 主体表并去重，传社会统一信用代码时不补查，新增可回退核验 */
    @Test
    public void issuerFallbackShouldSupplementAndVerifySpecialOffshoreCompany() {
        jdbc.update("INSERT INTO ais_inv_analysis.t_inv_company (wind_code, full_name, short_names) VALUES"
                + " ('C10001', '重复主体AIS名', '重复简称')"
                + ", ('OFFSHORE01', '境外特殊债发行人有限公司', '境外特殊债')"
                + ", ('', '空编码主体', '空编码')"
                + ", (NULL, 'NULL编码主体', 'NULL编码')");

        TempSecurityCodeReq.IssuerQueryReq req = new TempSecurityCodeReq.IssuerQueryReq();
        req.setCompanyFullName("发行");
        List<TempSecurityCodeDto.IssuerOption> merged = service.queryIssuerOptionList(req);
        assertThat(merged).extracting(TempSecurityCodeDto.IssuerOption::getCompanyCode)
                .containsExactly("C10001", "OFFSHORE01");
        assertThat(merged.get(1).getCompanyFullName()).isEqualTo("境外特殊债发行人有限公司");
        assertThat(merged.get(1).getCompanyShortName()).isEqualTo("境外特殊债");
        assertThat(merged.get(1).getRegisterNumber()).isNull();

        // 去重后保留 wind_compintroduction 的名称与统一社会信用代码
        TempSecurityCodeReq.IssuerQueryReq dupReq = new TempSecurityCodeReq.IssuerQueryReq();
        dupReq.setCompanyCode("C10001");
        List<TempSecurityCodeDto.IssuerOption> dupRows = service.queryIssuerOptionList(dupReq);
        assertThat(dupRows).hasSize(1);
        assertThat(dupRows.get(0).getCompanyFullName()).isEqualTo("测试发行主体");
        assertThat(dupRows.get(0).getRegisterNumber()).isEqualTo("913100000000000001");

        // 传了统一社会信用代码时只查 wind_compintroduction，不补查 AIS 主体表
        TempSecurityCodeReq.IssuerQueryReq regReq = new TempSecurityCodeReq.IssuerQueryReq();
        regReq.setRegisterNumber("9131");
        assertThat(service.queryIssuerOptionList(regReq))
                .extracting(TempSecurityCodeDto.IssuerOption::getCompanyCode)
                .containsExactly("C10001");

        // 新增临时代码时仅存在于 t_inv_company 的境外债发行人可通过校验并落库
        TempSecurityCodeReq addReq = new TempSecurityCodeReq();
        addReq.setTempSecurityCode("TMP_OFF01");
        addReq.setTempSecurityFullName("境外债临时全称");
        addReq.setTempSecurityShortName("境外债临时简称");
        addReq.setTempSecurityMarket("NIB");
        addReq.setTempSecurityType("mtn");
        addReq.setTempCompanyCode("OFFSHORE01");
        TempSecurityCodeDto created = service.addTempSecurityCode(addReq);
        assertThat(created.getTempCompanyCode()).isEqualTo("OFFSHORE01");
        assertThat(created.getTempCompanyNameSnapshot()).isEqualTo("境外特殊债发行人有限公司");
    }

    /** 释放隔离内存库并清理分页线程状态。 */
    @After
    public void tearDown() {
        PageHelper.clearPage();
        if (jdbc != null) {
            jdbc.execute("SET DB_CLOSE_DELAY 0");
        }
    }

    /** 临时 CRMW 只能搜索正式凭证，人工和定时转正均拒绝普通债券 */
    @Test
    public void crmwCredentialShouldOnlyConvertToFormalCrmw() throws Exception {
        TempSecurityCodeDto temp = addTemporaryCrmw();
        TempSecurityCodeReq search = new TempSecurityCodeReq();
        search.setTempSecurityType("crmw");
        assertThat(service.queryFormalSecurityOptionList(search))
                .extracting(TempSecurityCodeDto.FormalSecurityOption::getSecurityCode).containsExactly("FORMAL-CRMW.IB");

        assertThatThrownBy(() -> service.editTempSecurityCodeToUpdated(operation(temp.getId(), "FORMAL.IB")))
                .hasMessageContaining("只能更新为正式CRMW凭证");
        jdbc.update("UPDATE rrs_temp_security_code SET security_code='FORMAL.IB' WHERE id=?", temp.getId());
        assertThatThrownBy(() -> service.editTempSecurityCodeToUpdatedByJob(temp.getId()))
                .hasMessageContaining("只能更新为正式CRMW凭证");
        assertThat(mapper.queryTempSecurityCodeById(temp.getId()).getStatus()).isEqualTo("temporary");
        assertThat(count("SELECT COUNT(*) FROM rrs_temp_security_code_update_log")).isZero();
    }

    /** CRMW 作为单券已在池且待调出时，迁移持仓与原审批，仅处理选中的正式代码 */
    @Test
    public void crmwCredentialShouldConvertStandaloneActiveAndPendingBySingleCode() throws Exception {
        TempSecurityCodeDto temp = addTemporaryCrmw();
        addPool(100L, "[\"NIB\"]", 10);
        IpAdjustLogBo log = baseLog("TEMP-CRMW.IB", 100L);
        log.setSecurityType("crmw");
        log.setAuditStatus("20");
        adjustMapper.addAdjustLog(log);
        log.setAdjustLogId(log.getId());
        adjustMapper.addPoolStatus(log);
        log.setId(null);
        log.setAuditStatus("00");
        log.setAdjustMode("调出");
        log.setAdjustBatchNo("CRMW_SINGLE");
        adjustMapper.addAdjustLog(log);

        assertThat(service.editTempSecurityCodeToUpdated(operation(temp.getId(), "FORMAL-CRMW.IB")).getStatus())
                .isEqualTo("updated");
        verify(markets, never()).queryRelatedMarketCodes("FORMAL-CRMW.IB");
        assertThat(activeCodes(100L)).containsExactly("FORMAL-CRMW.IB");
        assertThat(jdbc.queryForMap("SELECT security_code,audit_status,adjust_batch_no FROM ip_adjust_log WHERE id=?",
                log.getId())).containsEntry("security_code", "FORMAL-CRMW.IB")
                .containsEntry("audit_status", "00").containsEntry("adjust_batch_no", "CRMW_SINGLE");
    }

    /** 只有登记时仅完成转正，终态历史不生成新调库记录 */
    @Test
    public void crmwCredentialShouldOnlyUpdateRegistrationWithoutLiveBusiness() throws Exception {
        TempSecurityCodeDto temp = addTemporaryCrmw();
        IpAdjustLogBo history = addCredentialCombo("TEMP-CRMW.IB", "TARGET.IB", "21");

        assertThat(service.editTempSecurityCodeToUpdated(operation(temp.getId(), "FORMAL-CRMW.IB")).getStatus())
                .isEqualTo("updated");
        assertThat(count("SELECT COUNT(*) FROM ip_adjust_log")).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT crmw_scode FROM ip_adjust_log WHERE id=?", String.class, history.getId()))
                .isEqualTo("TEMP-CRMW.IB");
        assertThat(count("SELECT COUNT(*) FROM ip_pool_status_crmw")).isZero();
        assertThat(count("SELECT COUNT(*) FROM rrs_temp_security_code_update_log")).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT security_status FROM rrs_securityinfo WHERE wind_code='TEMP-CRMW.IB'",
                String.class)).isEqualTo("D");
    }

    /** 只有在途申请时原位换码，兼容空市场，保留申请人、批次、流程和状态 */
    @Test
    public void crmwCredentialShouldKeepPendingApprovalWithoutCreatingPositions() throws Exception {
        TempSecurityCodeDto temp = addTemporaryCrmw();
        IpAdjustLogBo pending = addCredentialCombo("TEMP-CRMW.IB", "TARGET.IB", "11");

        service.editTempSecurityCodeToUpdated(operation(temp.getId(), "FORMAL-CRMW.IB"));

        assertThat(jdbc.queryForMap("SELECT * FROM ip_adjust_log WHERE id=?", pending.getId()))
                .containsEntry("crmw_scode", "FORMAL-CRMW.IB").containsEntry("crmw_name", "正式凭证")
                .containsEntry("crmw_mktcode", "NIB").containsEntry("audit_status", "11")
                .containsEntry("security_code", "TARGET.IB").containsEntry("adjust_mode", "调入")
                .containsEntry("adjust_batch_no", "CRMW-ORIGINAL").containsEntry("flow_id", 17L)
                .containsEntry("adjuster_id", "1");
        assertThat(count("SELECT COUNT(*) FROM ip_adjust_log")).isEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM ip_pool_status_crmw")).isZero();
    }

    /** 已在池且有待调出申请时，先换持仓再换原申请，原入库历史和快照仍保留 */
    @Test
    public void crmwCredentialShouldReplaceActivePositionAndKeepPendingOut() throws Exception {
        TempSecurityCodeDto temp = addTemporaryCrmw();
        IpAdjustLogBo original = addCredentialCombo("TEMP-CRMW.IB", "TARGET.IB", "20");
        IpAdjustLogBo pending = addCredentialCombo("TEMP-CRMW.IB", "TARGET.IB", "00");
        jdbc.update("UPDATE ip_adjust_log SET adjust_mode='调出' WHERE id=?", pending.getId());
        AdjustSecuritySnapshotCrmwBo snapshot = new AdjustSecuritySnapshotCrmwBo();
        snapshot.setAdjustLogId(original.getId());
        snapshot.setCrmwScode("TEMP-CRMW.IB");
        snapshot.setWindCode("TARGET.IB");
        snapshot.setIssuerAnalysis("原标的分析");
        snapshot.setAbsOriginatorName("原权益人");
        snapshot.setCompanySelector("原主体选择");
        snapshot.setIsDeleted(0);
        crmwMapper.addAdjustSecuritySnapshotCrmw(snapshot);

        service.editTempSecurityCodeToUpdated(operation(temp.getId(), "FORMAL-CRMW.IB"));

        assertThat(jdbc.queryForMap("SELECT * FROM ip_pool_status_crmw WHERE adjust_log_id=?", original.getId()))
                .containsEntry("crmw_scode", "TEMP-CRMW.IB").containsEntry("is_deleted", 1);
        Map<String, Object> newState = jdbc.queryForMap("SELECT * FROM ip_pool_status_crmw WHERE is_deleted=0");
        assertThat(newState).containsEntry("crmw_scode", "FORMAL-CRMW.IB").containsEntry("crmw_mktcode", "NIB")
                .containsEntry("crmw_name", "正式凭证").containsEntry("security_code", "TARGET.IB");
        assertThat(jdbc.queryForList("SELECT CONCAT(adjust_mode,'/',crmw_scode,'/',audit_status,'/',adjuster_id)"
                + " FROM ip_adjust_log WHERE adjust_batch_no=? ORDER BY id", String.class, newState.get("adjust_batch_no")))
                .containsExactly("调出/TEMP-CRMW.IB/20/0", "调入/FORMAL-CRMW.IB/20/0");
        assertThat(jdbc.queryForMap("SELECT * FROM ip_adjust_log WHERE id=?", pending.getId()))
                .containsEntry("crmw_scode", "FORMAL-CRMW.IB").containsEntry("adjust_mode", "调出")
                .containsEntry("audit_status", "00").containsEntry("adjust_batch_no", "CRMW-ORIGINAL");
        assertThat(jdbc.queryForMap("SELECT * FROM ip_adjust_log WHERE id=?", original.getId()))
                .containsEntry("crmw_scode", "TEMP-CRMW.IB").containsEntry("adjust_mode", "调入");
        assertThat(mapper.queryCrmwConversionSnapshot(original.getId()).getCrmwScode()).isEqualTo("TEMP-CRMW.IB");
        AdjustSecuritySnapshotCrmwBo newSnapshot = mapper.queryCrmwConversionSnapshot((Long) newState.get("adjust_log_id"));
        assertThat(newSnapshot.getCrmwScode()).isEqualTo("FORMAL-CRMW.IB");
        assertThat(newSnapshot.getIssuerAnalysis()).isEqualTo("原标的分析");
        assertThat(newSnapshot.getAbsOriginatorName()).isEqualTo("原权益人");
        assertThat(newSnapshot.getCompanySelector()).isEqualTo("原主体选择");
    }

    /** 定时转正对仅已入库的 CRMW 组合写同批出入库记录，保留同池其他标的 */
    @Test
    public void crmwCredentialShouldReenterActiveComboByJob() throws Exception {
        TempSecurityCodeDto temp = addTemporaryCrmw();
        addCredentialCombo("TEMP-CRMW.IB", "FORMAL.IB", "20");
        IpAdjustLogBo other = addCredentialCombo("FORMAL-CRMW.IB", "OTHER.IB", "20");
        jdbc.update("UPDATE rrs_temp_security_code SET security_code='FORMAL-CRMW.IB' WHERE id=?", temp.getId());

        assertThat(service.editTempSecurityCodeToUpdatedByJob(temp.getId()).getStatus()).isEqualTo("updated");

        assertThat(jdbc.queryForList("SELECT security_code FROM ip_pool_status_crmw WHERE is_deleted=0"
                + " AND crmw_scode='FORMAL-CRMW.IB' ORDER BY id", String.class))
                .containsExactly("OTHER.IB", "FORMAL.IB");
        assertThat(count("SELECT COUNT(*) FROM ip_pool_status_crmw WHERE adjust_log_id=" + other.getId()
                + " AND is_deleted=0")).isEqualTo(1);
        assertThat(jdbc.queryForList("SELECT adjust_mode FROM ip_adjust_log"
                + " WHERE adjuster_id='0' AND adjust_advice IS NULL ORDER BY id", String.class))
                .containsExactly("调出", "调入");
    }

    /** 已入库的普通池凭证引用也生成出入库流水，正式组合缺少原快照时使用标的主档 */
    @Test
    public void crmwCredentialShouldReenterLegacyOrdinaryPoolPosition() throws Exception {
        TempSecurityCodeDto temp = addTemporaryCrmw();
        IpAdjustLogBo original = addCredentialCombo("TEMP-CRMW.IB", "FORMAL.IB", "21");
        original.setAuditStatus("20");
        original.setTargetPoolId(100L);
        original.setPoolType("credit_bond");
        original.setAdjustLogId(original.getId());
        adjustMapper.addPoolStatus(original);

        service.editTempSecurityCodeToUpdated(operation(temp.getId(), "FORMAL-CRMW.IB"));

        assertThat(jdbc.queryForList("SELECT CONCAT(crmw_scode,'/',is_deleted) FROM ip_pool_status ORDER BY id", String.class))
                .containsExactly("TEMP-CRMW.IB/1", "FORMAL-CRMW.IB/0");
        assertThat(jdbc.queryForList("SELECT CONCAT(adjust_mode,'/',crmw_scode) FROM ip_adjust_log"
                + " WHERE audit_status='20' ORDER BY id", String.class))
                .containsExactly("调出/TEMP-CRMW.IB", "调入/FORMAL-CRMW.IB");
        assertThat(count("SELECT COUNT(*) FROM ip_adjust_security_snapshot WHERE wind_code='FORMAL.IB'")).isEqualTo(1);
    }

    /** 正式组合已在同池时仅调出临时组合，保留正式组合原入库记录 */
    @Test
    public void crmwCredentialShouldOnlyExitWhenFormalComboAlreadyActive() throws Exception {
        TempSecurityCodeDto temp = addTemporaryCrmw();
        addCredentialCombo("TEMP-CRMW.IB", "TARGET.IB", "20");
        IpAdjustLogBo formal = addCredentialCombo("FORMAL-CRMW.IB", "TARGET.IB", "20");

        service.editTempSecurityCodeToUpdated(operation(temp.getId(), "FORMAL-CRMW.IB"));

        assertThat(jdbc.queryForList("SELECT adjust_log_id FROM ip_pool_status_crmw WHERE is_deleted=0", Long.class))
                .containsExactly(formal.getId());
        assertThat(count("SELECT COUNT(*) FROM ip_adjust_log WHERE crmw_scode='TEMP-CRMW.IB' AND adjust_mode='调出'"))
                .isEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM ip_adjust_log WHERE crmw_scode='FORMAL-CRMW.IB'")).isEqualTo(1);
    }

    /** 正式组合有独立在途，或者旧调入与正式持仓冲突时，整次转正失败 */
    @Test
    public void crmwCredentialShouldRejectConflictingPendingCombo() throws Exception {
        TempSecurityCodeDto temp = addTemporaryCrmw();
        addCrmwPool(200L, "[]");
        IpAdjustLogBo pending = addCredentialCombo("TEMP-CRMW.IB", "TARGET.IB", "00");
        addCredentialCombo("FORMAL-CRMW.IB", "TARGET.IB", "20");
        TempSecurityCodeReq req = operation(temp.getId(), "FORMAL-CRMW.IB");

        assertThatThrownBy(() -> service.editTempSecurityCodeToUpdated(req))
                .hasMessageContaining("已有同一标的", "FORMAL-CRMW.IB", "TARGET.IB", "CRMW池");
        jdbc.update("UPDATE ip_pool_status_crmw SET is_deleted=1 WHERE crmw_scode='FORMAL-CRMW.IB'");
        IpAdjustLogBo formalPending = addCredentialCombo("FORMAL-CRMW.IB", "TARGET.IB", "11");
        assertThatThrownBy(() -> service.editTempSecurityCodeToUpdated(req))
                .hasMessageContainingAll("已有在途调库申请", "凭证代码：FORMAL-CRMW.IB",
                        "调库记录ID：" + formalPending.getId());

        assertThat(mapper.queryTempSecurityCodeById(temp.getId()).getStatus()).isEqualTo("temporary");
        assertThat(jdbc.queryForObject("SELECT crmw_scode FROM ip_adjust_log WHERE id=?", String.class, pending.getId()))
                .isEqualTo("TEMP-CRMW.IB");
        assertThat(count("SELECT COUNT(*) FROM rrs_temp_security_code_update_log")).isZero();
    }

    /** 临时凭证只有登记时，正式凭证的未删除在途申请仍阻断转正 */
    @Test
    public void crmwCredentialShouldRejectFormalPendingWithoutTemporaryBusiness() throws Exception {
        TempSecurityCodeDto temp = addTemporaryCrmw();
        IpAdjustLogBo formalPending = addCredentialCombo("FORMAL-CRMW.IB", "TARGET.IB", "00");
        TempSecurityCodeReq req = operation(temp.getId(), "FORMAL-CRMW.IB");

        assertThatThrownBy(() -> service.editTempSecurityCodeToUpdated(req))
                .isInstanceOf(BizException.class)
                .hasMessageContainingAll("已有在途调库申请", "凭证代码：FORMAL-CRMW.IB",
                        "调库记录ID：" + formalPending.getId());
        assertThat(mapper.queryTempSecurityCodeById(temp.getId()).getStatus()).isEqualTo("temporary");
        assertThat(count("SELECT COUNT(*) FROM rrs_temp_security_code_update_log")).isZero();

        jdbc.update("UPDATE ip_adjust_log SET is_deleted=1 WHERE id=?", formalPending.getId());
        assertThat(service.editTempSecurityCodeToUpdated(req).getStatus()).isEqualTo("updated");
    }

    /** 定时转正遇到正式凭证有不同标的的驳回待修改申请时，保留临时凭证和原申请 */
    @Test
    public void crmwCredentialJobShouldRejectFormalPendingOnDifferentTarget() throws Exception {
        TempSecurityCodeDto temp = addTemporaryCrmw();
        addCrmwPool(200L, "[]");
        IpAdjustLogBo pending = addCredentialCombo("TEMP-CRMW.IB", "FORMAL.IB", "00");
        IpAdjustLogBo formalPending = addCredentialCombo("FORMAL-CRMW.IB", "TARGET.IB", "11");
        jdbc.update("UPDATE rrs_temp_security_code SET security_code='FORMAL-CRMW.IB' WHERE id=?", temp.getId());

        assertThatThrownBy(() -> service.editTempSecurityCodeToUpdatedByJob(temp.getId()))
                .isInstanceOf(BizException.class)
                .hasMessageContainingAll("已有在途调库申请", "凭证代码：FORMAL-CRMW.IB",
                        "调库记录ID：" + formalPending.getId());
        assertThat(mapper.queryTempSecurityCodeById(temp.getId()).getStatus()).isEqualTo("temporary");
        assertThat(jdbc.queryForMap("SELECT crmw_scode, audit_status FROM ip_adjust_log WHERE id=?", pending.getId()))
                .containsEntry("crmw_scode", "TEMP-CRMW.IB").containsEntry("audit_status", "00");
        assertThat(count("SELECT COUNT(*) FROM rrs_temp_security_code_update_log")).isZero();
    }

    /** 正式组合无法写入快照时，已写的调出、调入及持仓变更全部回滚 */
    @Test
    public void crmwCredentialShouldRollBackWhenFormalEntrySnapshotCannotBeWritten() throws Exception {
        TempSecurityCodeDto temp = addTemporaryCrmw();
        IpAdjustLogBo original = addCredentialCombo("TEMP-CRMW.IB", "FORMAL.IB", "20");
        jdbc.execute("ALTER TABLE ip_adjust_security_snapshot_crmw ADD CONSTRAINT reject_formal_credential"
                + " CHECK(crmw_scode <> 'FORMAL-CRMW.IB')");

        assertThatThrownBy(() -> service.editTempSecurityCodeToUpdated(operation(temp.getId(), "FORMAL-CRMW.IB")))
                .isInstanceOf(DataIntegrityViolationException.class);

        assertThat(mapper.queryTempSecurityCodeById(temp.getId()).getStatus()).isEqualTo("temporary");
        assertThat(count("SELECT COUNT(*) FROM ip_adjust_log")).isEqualTo(1);
        assertThat(jdbc.queryForList("SELECT adjust_log_id FROM ip_pool_status_crmw WHERE is_deleted=0", Long.class))
                .containsExactly(original.getId());
        assertThat(count("SELECT COUNT(*) FROM rrs_temp_security_code_update_log")).isZero();
    }

    /** 准备一条临时 CRMW 登记及其可选的正式凭证 */
    private TempSecurityCodeDto addTemporaryCrmw() throws Exception {
        jdbc.update("INSERT INTO dict_security_type VALUES ('crmw','CRMW凭证','bond',0)");
        jdbc.update("INSERT INTO rrs_securityinfo(wind_code,short_name,security_type,security_status,security_source,market)"
                + " VALUES ('FORMAL-CRMW.IB','正式凭证','crmw','L','official','NIB')");
        when(markets.queryMarketCode("FORMAL-CRMW.IB")).thenReturn("NIB");
        TempSecurityCodeReq req = addReq("TEMP-CRMW.IB");
        req.setTempSecurityType("crmw");
        return service.addTempSecurityCode(req);
    }

    /** 通过 CRMW 调库 Mapper 建立不带凭证市场的业务记录 */
    private IpAdjustLogBo addCredentialCombo(String credential, String securityCode, String auditStatus) {
        IpAdjustLogBo log = baseLog(securityCode, 200L);
        log.setPoolType("crmw");
        log.setTargetPoolName("CRMW池");
        log.setCrmwName(credential);
        log.setCrmwScode(credential);
        log.setCrmwStype("crmw");
        log.setAdjustBatchNo("CRMW-ORIGINAL");
        log.setFlowId(17L);
        log.setAuditStatus(auditStatus);
        crmwMapper.addAdjustLog(log);
        if ("20".equals(auditStatus)) {
            log.setAdjustLogId(log.getId());
            crmwMapper.addPoolStatus(log);
        }
        return log;
    }

    /** 没有调库业务时也只能成功关联一次，第二个临时代码保持未转正状态 */
    @Test
    public void formalCodeWithoutAdjustLogsShouldOnlyAssociateOnce() throws Exception {
        // 两个临时代码都没有在池或在途业务
        TempSecurityCodeDto first = service.addTempSecurityCode(addReq("001.IB"));
        TempSecurityCodeDto second = service.addTempSecurityCode(addReq("002.IB"));
        service.editTempSecurityCodeToUpdated(operation(first.getId(), "FORMAL.IB"));

        assertThatThrownBy(() -> service.editTempSecurityCodeToUpdated(operation(second.getId(), "FORMAL.IB")))
                .hasMessageContaining("不能重复关联", "FORMAL.IB", "001.IB", first.getId().toString());

        assertThat(mapper.queryTempSecurityCodeById(first.getId()).getStatus()).isEqualTo("updated");
        assertThat(mapper.queryTempSecurityCodeById(second.getId()).getStatus()).isEqualTo("temporary");
        assertThat(jdbc.queryForObject("SELECT security_status FROM rrs_securityinfo WHERE wind_code='002.IB'", String.class))
                .isEqualTo("L");
        assertThat(count("SELECT COUNT(*) FROM ip_adjust_log")).isZero();
        assertThat(count("SELECT COUNT(*) FROM rrs_temp_security_code_update_log")).isEqualTo(1);
        // 关联查询排除当前登记，不能把自己识别成其他临时代码
        assertThat(mapper.queryAssociatedTempSecurityCode("FORMAL.IB", first.getId())).isNull();
    }

    /** 多条临时登记预填同一正式代码时，只有第一个成功的定时转正占用关联 */
    @Test
    public void jobConversionShouldOnlyClaimSuccessfulAssociation() throws Exception {
        TempSecurityCodeDto first = service.addTempSecurityCode(addReq("001.IB"));
        TempSecurityCodeDto second = service.addTempSecurityCode(addReq("002.IB"));
        jdbc.update("UPDATE rrs_temp_security_code SET security_code='FORMAL.IB' WHERE id IN (?,?)",
                first.getId(), second.getId());

        service.editTempSecurityCodeToUpdatedByJob(first.getId());

        assertThatThrownBy(() -> service.editTempSecurityCodeToUpdatedByJob(second.getId()))
                .hasMessageContaining("不能重复关联", "001.IB");
        assertThat(mapper.queryTempSecurityCodeById(first.getId()).getOprtSource()).isEqualTo("job");
        assertThat(mapper.queryTempSecurityCodeById(second.getId()).getStatus()).isEqualTo("temporary");
        assertThat(count("SELECT COUNT(*) FROM rrs_temp_security_code WHERE status='updated' AND security_code='FORMAL.IB'"))
                .isEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM rrs_temp_security_code_update_log")).isEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM ip_adjust_log")).isZero();
    }

    /** 已更新登记即使被软删除，也不能让其他临时代码重新占用同一正式代码 */
    @Test
    public void softDeletedSuccessfulAssociationShouldStillBlockReuse() throws Exception {
        TempSecurityCodeDto first = service.addTempSecurityCode(addReq("001.IB"));
        TempSecurityCodeDto second = service.addTempSecurityCode(addReq("002.IB"));
        service.editTempSecurityCodeToUpdated(operation(first.getId(), "FORMAL.IB"));
        jdbc.update("UPDATE rrs_temp_security_code SET is_deleted=1 WHERE id=?", first.getId());

        assertThatThrownBy(() -> service.editTempSecurityCodeToUpdated(operation(second.getId(), "FORMAL.IB")))
                .hasMessageContaining("不能重复关联", "001.IB");
        assertThat(mapper.queryTempSecurityCodeById(second.getId()).getStatus()).isEqualTo("temporary");
        assertThat(count("SELECT COUNT(*) FROM rrs_temp_security_code_update_log")).isEqualTo(1);
    }

    /** 同名但代码不同的正式证券不冲突，未成功转正的登记不占用关联 */
    @Test
    public void associationCheckShouldUseExactCodeAndSuccessfulStatus() throws Exception {
        // 准备另一个名称相同但代码不同的正式证券
        jdbc.update("INSERT INTO rrs_securityinfo(wind_code,short_name,security_type,security_status,security_source)"
                + " VALUES ('OTHER.IB','正式证券','mtn','L','official')");
        when(markets.queryMarketCode("OTHER.IB")).thenReturn("NIB");
        TempSecurityCodeDto other = service.addTempSecurityCode(addReq("OTHER_TEMP.IB"));
        service.editTempSecurityCodeToUpdated(operation(other.getId(), "OTHER.IB"));
        // 未转正的预填值、取消发行及删除登记均不代表关联成功
        for (String status : Arrays.asList("temporary", "cancelled", "deleted")) {
            jdbc.update("INSERT INTO rrs_temp_security_code(temp_security_code,security_code,status,is_deleted) VALUES (?,?,?,?)",
                    "UNUSED_" + status, "FORMAL.IB", status, "deleted".equals(status) ? 1 : 0);
        }
        TempSecurityCodeDto current = service.addTempSecurityCode(addReq("001.IB"));

        service.editTempSecurityCodeToUpdated(operation(current.getId(), "FORMAL.IB"));

        assertThat(mapper.queryTempSecurityCodeById(current.getId()).getStatus()).isEqualTo("updated");
        assertThat(count("SELECT COUNT(*) FROM rrs_temp_security_code WHERE status='updated' AND security_code='FORMAL.IB'"))
                .isEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM ip_adjust_log")).isZero();
    }

    /** 转正写入失败会回滚关联，另一个临时代码之后仍可正常转正 */
    @Test
    public void failedConversionShouldNotOccupyFormalAssociation() throws Exception {
        TempSecurityCodeDto first = service.addTempSecurityCode(addReq("001.IB"));
        TempSecurityCodeDto second = service.addTempSecurityCode(addReq("002.IB"));
        // 让第一条登记在写转换日志时失败，验证之前保存的映射也会回滚
        jdbc.execute("ALTER TABLE rrs_temp_security_code_update_log ADD CONSTRAINT reject_first_temp"
                + " CHECK(temp_security_code != '001.IB')");
        assertThatThrownBy(() -> service.editTempSecurityCodeToUpdated(operation(first.getId(), "FORMAL.IB")))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThat(mapper.queryTempSecurityCodeById(first.getId()).getStatus()).isEqualTo("temporary");

        service.editTempSecurityCodeToUpdated(operation(second.getId(), "FORMAL.IB"));

        assertThat(mapper.queryTempSecurityCodeById(second.getId()).getStatus()).isEqualTo("updated");
        assertThat(count("SELECT COUNT(*) FROM rrs_temp_security_code_update_log")).isEqualTo(1);
    }

    /** 任一审批状态、调整方向或软删除标志的正式代码日志，均在转正写入前拦截。 */
    @Test
    public void formalAdjustHistoryShouldRejectAllStatusesAndDeletedLogs() throws Exception {
        // 临时代码没有业务引用，也必须执行正式代码历史检查。
        TempSecurityCodeDto temp = service.addTempSecurityCode(addReq("001.IB"));
        // 建立一条正式证券流水，逐次改变状态、方向和软删除标志。
        IpAdjustLogBo history = addPending("FORMAL.IB", 100L, "调入", "20");
        for (String status : Arrays.asList("-1", "00", "11", "20", "21", "32", "99")) {
            for (String mode : Arrays.asList("调入", "调出")) {
                for (int deleted : Arrays.asList(0, 1)) {
                    jdbc.update("UPDATE ip_adjust_log SET audit_status=?,adjust_mode=?,is_deleted=? WHERE id=?",
                            status, mode, deleted, history.getId());
                    assertThatThrownBy(() -> service.editTempSecurityCodeToUpdated(operation(temp.getId(), "FORMAL.IB")))
                            .hasMessageContaining("已有调库操作记录", "FORMAL.IB", history.getId().toString());
                    assertThat(mapper.queryTempSecurityCodeById(temp.getId()).getStatus()).isEqualTo("temporary");
                    assertThat(count("SELECT COUNT(*) FROM rrs_temp_security_code_update_log")).isZero();
                    assertThat(count("SELECT COUNT(*) FROM ip_adjust_log")).isEqualTo(1);
                }
            }
        }
        assertThat(jdbc.queryForObject("SELECT security_status FROM rrs_securityinfo WHERE wind_code='001.IB'", String.class))
                .isEqualTo("L");
    }

    /** 同券其他市场在其他凭证下的 CRMW 历史也阻断，不依赖临时代码的业务引用。 */
    @Test
    public void relatedCrmwHistoryShouldRejectWithoutTemporaryBusiness() throws Exception {
        // 建立三个市场的同券映射及无业务引用的临时代码。
        setupGroup();
        TempSecurityCodeDto temp = service.addTempSecurityCode(addReq("001.IB"));
        // 正式关联代码仅在另一凭证下有历史操作，且记录已软删除。
        IpAdjustLogBo history = addPending("FORMAL.SH", 901L, "调出", "99");
        jdbc.update("UPDATE ip_adjust_log SET pool_type='crmw',crmw_scode='OTHER.IB',is_deleted=1 WHERE id=?",
                history.getId());

        assertThatThrownBy(() -> service.editTempSecurityCodeToUpdated(operation(temp.getId(), "FORMAL.IB")))
                .hasMessageContaining("已有调库操作记录", "FORMAL.SH");
        assertThat(mapper.queryTempSecurityCodeById(temp.getId()).getStatus()).isEqualTo("temporary");
        assertThat(count("SELECT COUNT(*) FROM rrs_temp_security_code_update_log")).isZero();
    }

    /** 新增前置判断只检查日志，只有普通池及 CRMW 池状态时仍沿用原转换流程。 */
    @Test
    public void formalPoolStatesWithoutAdjustHistoryShouldNotBlockIdentityConversion() throws Exception {
        // 临时代码没有业务引用；正式代码仅有当前或历史池状态。
        TempSecurityCodeDto temp = service.addTempSecurityCode(addReq("001.IB"));
        jdbc.update("INSERT INTO ip_pool_status(security_code,audit_status,is_deleted) VALUES ('FORMAL.IB','20',0)");
        jdbc.update("INSERT INTO ip_pool_status_crmw(security_code,audit_status,is_deleted) VALUES ('FORMAL.IB','20',1)");

        service.editTempSecurityCodeToUpdated(operation(temp.getId(), "FORMAL.IB"));

        assertThat(mapper.queryTempSecurityCodeById(temp.getId()).getStatus()).isEqualTo("updated");
        assertThat(count("SELECT COUNT(*) FROM ip_adjust_log")).isZero();
        assertThat(count("SELECT COUNT(*) FROM rrs_temp_security_code_update_log")).isEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM ip_pool_status")).isEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM ip_pool_status_crmw")).isEqualTo(1);
    }

    /** Wind 属于已有证券换码，目标代码有历史时不套用临时转正的新增判断。 */
    @Test
    public void windCodeChangeShouldKeepExistingBehaviorWithTargetAdjustHistory() {
        when(markets.queryMarketCode("NEW.IB")).thenReturn("NIB");
        // 建立目标新码的历史操作，不创建当前持仓或在途业务。
        addPending("NEW.IB", 100L, "调出", "21");

        assertThat(service.editWindCodeChangeByJob(windChange("E1", "OFFICIAL_ID", "FORMAL.IB", "NEW.IB")))
                .isEqualTo(WindCodeChangeResult.UPDATED);
        assertThat(jdbc.queryForObject("SELECT wind_code FROM rrs_securityinfo WHERE sec_id='OFFICIAL_ID'", String.class))
                .isEqualTo("NEW.IB");
        assertThat(count("SELECT COUNT(*) FROM ip_adjust_log")).isEqualTo(1);
    }

    /** official 主档拆分保存旧临时代码和新正式代码，重复事件与连续更名均不重复写入。 */
    @Test
    public void windOfficialShouldRenameOnceAndPreserveIdentityAcrossChain() {
        when(markets.queryMarketCode("NEW.IB")).thenReturn("NIB");
        when(markets.queryMarketCode("FINAL.IB")).thenReturn("NIB");
        WindCodeChangeDto first = windChange("E1", "OFFICIAL_ID", "FORMAL.IB", "NEW.IB");
        assertThat(service.editWindCodeChangeByJob(first)).isEqualTo(WindCodeChangeResult.UPDATED);
        assertThat(service.editWindCodeChangeByJob(first)).isEqualTo(WindCodeChangeResult.ALREADY_COMPLETED);
        assertThat(service.editWindCodeChangeByJob(windChange("E2", "OFFICIAL_ID", "NEW.IB", "FINAL.IB")))
                .isEqualTo(WindCodeChangeResult.UPDATED);
        assertThat(service.editWindCodeChangeByJob(first)).isEqualTo(WindCodeChangeResult.ALREADY_COMPLETED);
        assertThat(jdbc.queryForObject("SELECT wind_code FROM rrs_securityinfo WHERE sec_id='OFFICIAL_ID'", String.class))
                .isEqualTo("FINAL.IB");
        assertThat(jdbc.queryForObject("SELECT security_source FROM rrs_securityinfo WHERE sec_id='OFFICIAL_ID'", String.class))
                .isEqualTo("official");
        assertThat(count("SELECT COUNT(*) FROM rrs_securityinfo WHERE sec_id='OFFICIAL_ID'")).isEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM rrs_securityinfo WHERE wind_code IN ('FORMAL.IB','NEW.IB')"
                + " AND security_source='temporary' AND security_status='D'")).isEqualTo(2);
        assertThat(count("SELECT COUNT(*) FROM rrs_temp_security_code WHERE status='updated' AND oprt_source='job'"))
                .isEqualTo(2);
        assertThat(count("SELECT COUNT(*) FROM ip_adjust_log")).isZero();
        assertThat(count("SELECT COUNT(*) FROM rrs_temp_security_code_update_log")).isEqualTo(2);
        for (Long id : jdbc.queryForList("SELECT id FROM rrs_temp_security_code", Long.class)) {
            TempSecurityCodeBo registration = mapper.queryTempSecurityCodeById(id);
            // 连续换码分别保存映射，重复事件不追加日志。
            assertConversionAudit(registration.getId(), registration.getTempSecurityCode(), registration.getSecurityCode());
        }
    }

    /** 同一变更的 OBJECT_ID 改变、为空或缺失时，仍按原变更跳过，不重复生成出入库记录。 */
    @Test
    public void windCompletedChangesShouldIgnoreObjectId() {
        when(markets.queryMarketCode("NEW.IB")).thenReturn("NIB");
        when(markets.queryMarketCode("FINAL.IB")).thenReturn("NIB");
        // 先完成两次换码，后面重试第一次变更时，主档已经不是第一次的新代码。
        addPool(100L, "[]", 10);
        addActive("FORMAL.IB", 100L);
        WindCodeChangeDto first = windChange("E1", "OFFICIAL_ID", "FORMAL.IB", "NEW.IB");
        first.setOpDate("2026-10-21 09:00:00");
        assertThat(service.editWindCodeChangeByJob(first)).isEqualTo(WindCodeChangeResult.UPDATED);
        assertThat(service.editWindCodeChangeByJob(windChange("E2", "OFFICIAL_ID", "NEW.IB", "FINAL.IB")))
                .isEqualTo(WindCodeChangeResult.UPDATED);
        // 只改变 OBJECT_ID，其他字段相同的变更必须仍然识别为已完成。
        for (String objectId : Arrays.asList("ANOTHER_ID", null, "")) {
            first.setObjectId(objectId);
            assertThat(service.editWindCodeChangeByJob(first)).isEqualTo(WindCodeChangeResult.ALREADY_COMPLETED);
        }
        assertThat(jdbc.queryForObject("SELECT memo FROM rrs_temp_security_code WHERE temp_security_code='FORMAL.IB'",
                String.class)).isEqualTo("[wind_code_sync:OFFICIAL_ID:FORMAL.IB:NEW.IB:20261021:2026-10-21 09:00:00]");
        assertThat(jdbc.queryForObject("SELECT wind_code FROM rrs_securityinfo WHERE sec_id='OFFICIAL_ID'", String.class))
                .isEqualTo("FINAL.IB");
        assertThat(count("SELECT COUNT(*) FROM rrs_temp_security_code WHERE status='updated' AND oprt_source='job'"))
                .isEqualTo(2);
        assertThat(count("SELECT COUNT(*) FROM ip_adjust_log WHERE adjuster_id='0'")).isEqualTo(4);
        assertThat(activeCodes(100L)).containsExactly("FINAL.IB");
    }

    /** OBJECT_ID 为 NULL 或空字符串时仍能换码，再次处理同一变更时跳过。 */
    @Test
    public void windShouldAllowMissingObjectIdAndStillSkipCompletedChanges() {
        when(markets.queryMarketCode("NO_ID.IB")).thenReturn("NIB");
        when(markets.queryMarketCode("EMPTY_ID.IB")).thenReturn("NIB");
        // 第一条没有 OBJECT_ID，先把原代码改成 NO_ID.IB。
        WindCodeChangeDto first = windChange(null, "OFFICIAL_ID", "FORMAL.IB", "NO_ID.IB");
        // 第二条 OBJECT_ID 为空字符串，继续把 NO_ID.IB 改成 EMPTY_ID.IB。
        WindCodeChangeDto second = windChange("", "OFFICIAL_ID", "NO_ID.IB", "EMPTY_ID.IB");
        assertThat(service.editWindCodeChangeByJob(first)).isEqualTo(WindCodeChangeResult.UPDATED);
        assertThat(service.editWindCodeChangeByJob(second)).isEqualTo(WindCodeChangeResult.UPDATED);
        assertThat(service.editWindCodeChangeByJob(first)).isEqualTo(WindCodeChangeResult.ALREADY_COMPLETED);
        assertThat(service.editWindCodeChangeByJob(second)).isEqualTo(WindCodeChangeResult.ALREADY_COMPLETED);
        assertThat(jdbc.queryForObject("SELECT wind_code FROM rrs_securityinfo WHERE sec_id='OFFICIAL_ID'", String.class))
                .isEqualTo("EMPTY_ID.IB");
        assertThat(count("SELECT COUNT(*) FROM rrs_temp_security_code WHERE status='updated' AND oprt_source='job'"))
                .isEqualTo(2);
    }

    /** temporary 复用原人工登记，原备注及登记证券 ID 保留，旧主档失效且新主档正常可用。 */
    @Test
    public void windTemporaryShouldReuseRegistrationAndConvertSource() throws Exception {
        TempSecurityCodeDto temp = service.addTempSecurityCode(addReq("001.IB"));
        jdbc.update("UPDATE rrs_securityinfo SET sec_id='REAL_ID' WHERE wind_code='001.IB'");
        jdbc.update("UPDATE rrs_temp_security_code SET memo='原始备注' WHERE id=?", temp.getId());
        when(markets.queryMarketCode("001.IB")).thenReturn("NIB");
        when(markets.queryMarketCode("NEW.IB")).thenReturn("NIB");
        assertThat(service.editWindCodeChangeByJob(windChange("E1", "REAL_ID", "INTERMEDIATE.IB", "NEW.IB")))
                .isEqualTo(WindCodeChangeResult.UPDATED);
        assertThat(count("SELECT COUNT(*) FROM rrs_temp_security_code")).isEqualTo(1);
        assertThat(mapper.queryTempSecurityCodeById(temp.getId()).getStatus()).isEqualTo("updated");
        assertThat(mapper.queryTempSecurityCodeById(temp.getId()).getMemo()).startsWith("原始备注\n[wind_code_sync:");
        assertThat(mapper.queryTempSecurityCodeById(temp.getId()).getSecId()).isEqualTo("TEMP_001.IB");
        assertThat(jdbc.queryForObject("SELECT security_source FROM rrs_securityinfo WHERE sec_id='REAL_ID'", String.class))
                .isEqualTo("temp_converted");
        assertThat(jdbc.queryForObject("SELECT market FROM rrs_securityinfo WHERE sec_id='REAL_ID'", String.class)).isEqualTo("NIB");
        assertThat(jdbc.queryForObject("SELECT security_status FROM rrs_securityinfo WHERE sec_id='REAL_ID'", String.class)).isEqualTo("L");
        assertThat(jdbc.queryForObject("SELECT security_source FROM rrs_securityinfo WHERE wind_code='001.IB'", String.class))
                .isEqualTo("temporary");
        assertThat(jdbc.queryForObject("SELECT security_status FROM rrs_securityinfo WHERE wind_code='001.IB'", String.class))
                .isEqualTo("D");
        assertThat(jdbc.queryForObject("SELECT sec_id FROM rrs_securityinfo WHERE wind_code='001.IB'", String.class))
                .isEqualTo("TEMP_001.IB");
        // Wind 临时来源沿用原登记 ID，成功映射也应关联同一条登记。
        assertConversionAudit(temp.getId(), "001.IB", "NEW.IB");
    }

    /** 主档缺失只返回跳过结果，不补登记、主档或池流水。 */
    @Test
    public void windMissingMasterShouldNotWriteAnything() {
        assertThat(service.editWindCodeChangeByJob(windChange("E1", "MISSING", "OLD.IB", "NEW.IB")))
                .isEqualTo(WindCodeChangeResult.MISSING_MASTER);
        assertThat(count("SELECT COUNT(*) FROM rrs_temp_security_code")).isZero();
        assertThat(count("SELECT COUNT(*) FROM ip_adjust_log")).isZero();
        assertThat(count("SELECT COUNT(*) FROM rrs_temp_security_code_update_log")).isZero();
    }

    /** 变更记录旧码不存在时，仍按 SEC_ID 将主档当前代码拆分保存为最新代码。 */
    @Test
    public void windShouldUseCurrentMasterCodeWhenRecordedOldCodeIsMissing() {
        jdbc.update("INSERT INTO rrs_temp_security_code(temp_security_code,security_code,status,is_deleted,oprt_source,memo)"
                + " VALUES('ABSENT.IB',NULL,'temporary',0,'manual','原登记备注')");
        when(markets.queryMarketCode("NEW.IB")).thenReturn("NIB");
        assertThat(service.editWindCodeChangeByJob(windChange("E1", "OFFICIAL_ID", "ABSENT.IB", "NEW.IB")))
                .isEqualTo(WindCodeChangeResult.UPDATED);
        assertThat(jdbc.queryForObject("SELECT wind_code FROM rrs_securityinfo WHERE sec_id='OFFICIAL_ID'", String.class))
                .isEqualTo("NEW.IB");
        assertThat(count("SELECT COUNT(*) FROM rrs_securityinfo")).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT security_status FROM rrs_securityinfo WHERE wind_code='FORMAL.IB'", String.class))
                .isEqualTo("D");
        assertThat(count("SELECT COUNT(*) FROM rrs_temp_security_code WHERE temp_security_code='ABSENT.IB'"
                + " AND security_code IS NULL AND status='temporary' AND oprt_source='manual' AND memo='原登记备注'")).isEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM rrs_temp_security_code WHERE temp_security_code='FORMAL.IB'"
                + " AND security_code='NEW.IB' AND status='updated'")).isEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM rrs_temp_security_code")).isEqualTo(2);
        Long registrationId = jdbc.queryForObject("SELECT id FROM rrs_temp_security_code"
                + " WHERE temp_security_code='FORMAL.IB'", Long.class);
        // 无在池或在途记录也必须保存这次实际旧新码映射。
        assertConversionAudit(registrationId, "FORMAL.IB", "NEW.IB");
        assertThat(count("SELECT COUNT(*) FROM ip_adjust_log")).isZero();
        assertThat(count("SELECT COUNT(*) FROM ip_pool_status")).isZero();
        assertThat(count("SELECT COUNT(*) FROM ip_pool_status_crmw")).isZero();
    }

    /** 源记录旧码属于其他证券时，仍只更新 SEC_ID 匹配到的证券，不改动其他证券。 */
    @Test
    public void windShouldOnlyChangeTheMasterMatchedBySecId() {
        jdbc.update("INSERT INTO rrs_securityinfo(wind_code,sec_id,security_source) VALUES('OTHER.IB','OTHER_ID','official')");
        when(markets.queryMarketCode("NEW.IB")).thenReturn("NIB");
        assertThat(service.editWindCodeChangeByJob(windChange("E1", "OFFICIAL_ID", "OTHER.IB", "NEW.IB")))
                .isEqualTo(WindCodeChangeResult.UPDATED);
        assertThat(jdbc.queryForObject("SELECT wind_code FROM rrs_securityinfo WHERE sec_id='OTHER_ID'", String.class))
                .isEqualTo("OTHER.IB");
        assertThat(jdbc.queryForObject("SELECT wind_code FROM rrs_securityinfo WHERE sec_id='OFFICIAL_ID'", String.class))
                .isEqualTo("NEW.IB");
        assertThat(count("SELECT COUNT(*) FROM rrs_temp_security_code WHERE temp_security_code='FORMAL.IB'"
                + " AND security_code='NEW.IB'")).isEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM ip_adjust_log")).isZero();
    }

    /** 主档已是最新代码时，即使没有任务完成标记也不生成转换和调库记录。 */
    @Test
    public void windShouldSkipMasterAlreadyAtLatestCodeWithoutCompletionMarker() {
        WindCodeChangeDto change = windChange("LATEST", "OFFICIAL_ID", "OLDER.IB", "FORMAL.IB");
        assertThat(service.editWindCodeChangeByJob(change)).isEqualTo(WindCodeChangeResult.ALREADY_CURRENT);
        assertThat(service.editWindCodeChangeByJob(change)).isEqualTo(WindCodeChangeResult.ALREADY_CURRENT);
        assertThat(count("SELECT COUNT(*) FROM rrs_temp_security_code")).isZero();
        assertThat(count("SELECT COUNT(*) FROM ip_adjust_log")).isZero();
        assertThat(count("SELECT COUNT(*) FROM rrs_temp_security_code_update_log")).isZero();
    }

    /** temp_converted 新增本次登记，原临时码及历史目标不回退、不覆盖。 */
    @Test
    public void windConvertedShouldKeepPreviousRegistration() {
        jdbc.update("UPDATE rrs_securityinfo SET security_source='temp_converted' WHERE wind_code='FORMAL.IB'");
        jdbc.update("INSERT INTO rrs_temp_security_code(temp_security_code,security_code,status,is_deleted,oprt_source)"
                + " VALUES('ORIGINAL_TMP','FORMAL.IB','updated',0,'manual')");
        when(markets.queryMarketCode("NEW.IB")).thenReturn("NIB");
        service.editWindCodeChangeByJob(windChange("E1", "OFFICIAL_ID", "INTERMEDIATE.IB", "NEW.IB"));
        assertThat(count("SELECT COUNT(*) FROM rrs_temp_security_code WHERE temp_security_code='ORIGINAL_TMP'"
                + " AND security_code='FORMAL.IB' AND status='updated' AND oprt_source='manual'")).isEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM rrs_temp_security_code WHERE temp_security_code='FORMAL.IB'"
                + " AND security_code='NEW.IB' AND status='updated' AND oprt_source='job'")).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT security_source FROM rrs_securityinfo WHERE wind_code='NEW.IB'", String.class))
                .isEqualTo("temp_converted");
        Long registrationId = jdbc.queryForObject("SELECT id FROM rrs_temp_security_code"
                + " WHERE temp_security_code='FORMAL.IB'", Long.class);
        // 已转正来源为本次换码另记映射，不污染原临时码的登记历史。
        assertConversionAudit(registrationId, "FORMAL.IB", "NEW.IB");
    }

    /** 退市债换码迁移普通池、CRMW 标的和原在途申请，不扩展其他市场 */
    @Test
    public void windShouldConvertBothPoolKindsAndKeepPendingApproval() {
        // 建立同券其他市场，确认 Wind 入口不会扩展或重调它们。
        setupGroup();
        jdbc.update("UPDATE rrs_securityinfo SET security_status='D' WHERE wind_code='FORMAL.IB'");
        when(markets.queryMarketCode("NEW.IB")).thenReturn("NIB");
        // 配置普通池并建立原状态、调出申请。
        addPool(100L, "[]", 10);
        // 原正式码和另一市场代码均已在池。
        addActive("FORMAL.IB", 100L);
        // 其他市场持仓必须保持原状。
        addActive("FORMAL.SH", 100L);
        // 保留原审批身份和状态。
        IpAdjustLogBo pending = addPending("FORMAL.IB", 100L, "调出", "11");
        // 同时建立 CRMW 标的持仓。
        addCrmwPool(200L, "[]");
        // 两个凭证各自持有同一个标的，均应独立转换。
        addCrmwState("FORMAL.IB", "K.IB", 200L);
        // 不能因另一凭证持有新码而省略本凭证入池。
        addCrmwState("FORMAL.IB", "K2.IB", 200L);
        WindCodeChangeDto latest = windChange("E1", "OFFICIAL_ID", "INTERMEDIATE.IB", "NEW.IB");
        assertThat(service.editWindCodeChangeByJob(latest)).isEqualTo(WindCodeChangeResult.UPDATED);
        assertThat(service.editWindCodeChangeByJob(latest)).isEqualTo(WindCodeChangeResult.ALREADY_COMPLETED);
        assertThat(latest.getOldWindCode()).isEqualTo("INTERMEDIATE.IB");
        assertThat(activeCodes(100L)).containsExactly("FORMAL.SH", "NEW.IB");
        assertThat(jdbc.queryForObject("SELECT security_status FROM rrs_securityinfo WHERE wind_code='NEW.IB'", String.class))
                .isEqualTo("D");
        assertThat(count("SELECT COUNT(*) FROM ip_pool_status_crmw WHERE security_code='NEW.IB' AND is_deleted=0")).isEqualTo(2);
        assertThat(count("SELECT COUNT(*) FROM ip_adjust_log WHERE security_code='FORMAL.IB' AND adjust_mode='调出'"
                + " AND adjust_type='Wind代码变更调出' AND audit_status='20' AND adjuster_id='0' AND adjust_advice IS NULL")).isEqualTo(3);
        assertThat(count("SELECT COUNT(*) FROM ip_adjust_log WHERE security_code='NEW.IB' AND adjust_mode='调入'"
                + " AND audit_status='20' AND adjuster_id='0' AND adjust_advice IS NULL")).isEqualTo(3);
        assertThat(count("SELECT COUNT(*) FROM rrs_temp_security_code WHERE temp_security_code='FORMAL.IB'"
                + " AND security_code='NEW.IB' AND memo LIKE '%:INTERMEDIATE.IB:NEW.IB:%'")).isEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM ip_adjust_log WHERE security_code='INTERMEDIATE.IB'")).isZero();
        assertThat(jdbc.queryForObject("SELECT security_code FROM ip_adjust_log WHERE id=?", String.class, pending.getId()))
                .isEqualTo("NEW.IB");
        assertThat(jdbc.queryForObject("SELECT audit_status FROM ip_adjust_log WHERE id=?", String.class, pending.getId()))
                .isEqualTo("11");
        assertThat(jdbc.queryForObject("SELECT flow_id FROM ip_adjust_log WHERE id=?", Long.class, pending.getId())).isEqualTo(9L);
        assertThat(count("SELECT COUNT(*) FROM ip_adjust_security_snapshot WHERE wind_code='NEW.IB'")).isEqualTo(2);
        assertThat(count("SELECT COUNT(*) FROM ip_adjust_security_snapshot_crmw WHERE wind_code='NEW.IB'")).isEqualTo(2);
        assertThat(count("SELECT COUNT(*) FROM ip_adjust_log WHERE security_code='FORMAL.IB' AND adjust_batch_no='HISTORY'"))
                .isEqualTo(1);
        // 三条原在池记录和四条新码申请各留一条明细，另有一条转换映射；重复事件不增记。
        assertThat(count("SELECT COUNT(*) FROM rrs_temp_security_code_update_log")).isEqualTo(8);
        assertThat(count("SELECT COUNT(*) FROM rrs_temp_security_code_update_log WHERE temp_security_code='FORMAL.IB'"
                + " AND security_code='NEW.IB' AND security_market='NIB' AND replace_status='success'"))
                .isEqualTo(8);
        // 明细 ID 必须能定位到实际换码的调库申请。
        assertAdjustAuditReferences();
    }

    /** 实际写入失败后主档、登记、调库流水和软删池状态全部回滚。 */
    @Test
    public void windShouldRollbackMasterAndBusinessWritesOnAuditFailure() {
        when(markets.queryMarketCode("NEW.IB")).thenReturn("NIB");
        // 建立原在池状态，使失败发生在已写出库流水及软删之后。
        addPool(100L, "[]", 10);
        // 生成原持仓及历史日志。
        addActive("FORMAL.IB", 100L);
        jdbc.execute("ALTER TABLE rrs_temp_security_code_update_log ADD CONSTRAINT reject_wind_audit CHECK(replace_status <> 'success')");
        assertThatThrownBy(() -> service.editWindCodeChangeByJob(windChange("E1", "OFFICIAL_ID", "FORMAL.IB", "NEW.IB")))
                .isInstanceOf(RuntimeException.class);
        assertThat(activeCodes(100L)).containsExactly("FORMAL.IB");
        assertThat(count("SELECT COUNT(*) FROM rrs_securityinfo WHERE wind_code='FORMAL.IB' AND sec_id='OFFICIAL_ID'")).isEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM rrs_temp_security_code")).isZero();
        assertThat(count("SELECT COUNT(*) FROM ip_adjust_log")).isEqualTo(1);
    }

    /** 普通池和 CRMW 的 Excel 在池记录均可随 Wind 换码，正式代码保留导入类型 */
    @Test
    public void windShouldConvertExcelEntriesInOrdinaryAndCrmwPools() {
        when(markets.queryMarketCode("NEW.IB")).thenReturn("NIB");
        addPool(100L, "[]", 10);
        addActive("FORMAL.IB", 100L);
        jdbc.update("UPDATE ip_pool_status SET adjust_type='Excel导入' WHERE security_code='FORMAL.IB'");
        jdbc.update("UPDATE ip_adjust_log SET adjust_type='Excel导入' WHERE security_code='FORMAL.IB'");
        addCrmwPool(200L, "[]");
        IpAdjustLogBo input = baseLog("FORMAL.IB", 200L);
        input.setCrmwScode("K.IB");
        input.setCrmwMktcode("NIB");
        input.setCrmwStype("crmw");
        input.setPoolType("crmw");
        input.setTargetPoolName("CRMW池");
        input.setAdjustType("Excel导入");
        input.setAuditStatus("20");
        crmwMapper.addAdjustLog(input);
        input.setAdjustLogId(input.getId());
        crmwMapper.addPoolStatus(input);

        assertThat(service.editWindCodeChangeByJob(windChange("E1", "OFFICIAL_ID", "FORMAL.IB", "NEW.IB")))
                .isEqualTo(WindCodeChangeResult.UPDATED);

        assertThat(activeCodes(100L)).containsExactly("NEW.IB");
        assertThat(jdbc.queryForObject("SELECT adjust_type FROM ip_pool_status WHERE security_code='NEW.IB' AND is_deleted=0",
                String.class)).isEqualTo("Excel导入");
        assertThat(jdbc.queryForList("SELECT security_code FROM ip_pool_status_crmw WHERE crmw_scode='K.IB' AND is_deleted=0",
                String.class)).containsExactly("NEW.IB");
        assertThat(jdbc.queryForObject("SELECT adjust_type FROM ip_pool_status_crmw WHERE security_code='NEW.IB' AND is_deleted=0",
                String.class)).isEqualTo("Excel导入");
    }

    /** 无效日期及登记缺失必须明确拒绝，不能部分更名或补造人工登记。 */
    @Test
    public void windShouldRejectInvalidDateAndMissingTemporaryRegistration() {
        WindCodeChangeDto invalid = windChange("E1", "OFFICIAL_ID", "FORMAL.IB", "NEW.IB");
        invalid.setChangeDate("20260230");
        assertThatThrownBy(() -> service.editWindCodeChangeByJob(invalid)).hasMessageContaining("无效");
        jdbc.update("UPDATE rrs_securityinfo SET security_source='temporary' WHERE wind_code='FORMAL.IB'");
        when(markets.queryMarketCode("FORMAL.IB")).thenReturn("NIB");
        assertThatThrownBy(() -> service.editWindCodeChangeByJob(windChange("E1", "OFFICIAL_ID", "FORMAL.IB", "NEW.IB")))
                .hasMessageContaining("没有对应记录");
        assertThat(count("SELECT COUNT(*) FROM rrs_temp_security_code")).isZero();
    }

    /** 使用真实 SQL 验证数据库日期边界、同券最新记录，以及相同或不同 Wind 代码的历史。 */
    @Test
    public void windScannerShouldUseDatabaseDateAndLatestChangePerSecId() throws Exception {
        String ddl = new String(Files.readAllBytes(Paths.get("sql/ais_inv_ods_schema.sql")), StandardCharsets.UTF_8);
        Matcher create = Pattern.compile("CREATE TABLE `wind_cbondchangewindcode`.*?;", Pattern.DOTALL).matcher(ddl);
        assertThat(create.find()).isTrue();
        jdbc.execute(create.group().replaceFirst("(?s)\\)\\s*ENGINE.*$", ")")
                .replace("CREATE TABLE `wind_cbondchangewindcode`", "CREATE TABLE ais_inv_ods.`wind_cbondchangewindcode`"));
        String today = jdbc.queryForObject("SELECT DATE_FORMAT(NOW(), '%Y%m%d')", String.class);
        String yesterday = jdbc.queryForObject("SELECT DATE_FORMAT(NOW() - INTERVAL '1' DAY, '%Y%m%d')", String.class);
        String older = jdbc.queryForObject("SELECT DATE_FORMAT(NOW() - INTERVAL '2' DAY, '%Y%m%d')", String.class);
        String future = jdbc.queryForObject("SELECT DATE_FORMAT(NOW() + INTERVAL '1' DAY, '%Y%m%d')", String.class);
        Object[][] rows = {
                {"OLD_SAME_CODE", "ID1", "C.IB", "A.IB", "B.IB", yesterday, "20991231"},
                {"LATEST_SAME_CODE", "ID1", "C.IB", "B.IB", "C.IB", today, "20000101"},
                {"BOUNDARY", "ID2", "E.IB", "D.IB", "E.IB", yesterday, null},
                {"OUTSIDE", "ID3", "G.IB", "F.IB", "G.IB", older, null},
                {"OLD_DIFFERENT_CODE", "ID4", "H.IB", "G.IB", "H.IB", yesterday, null},
                {"LATEST_DIFFERENT_CODE", "ID4", "J.IB", "H.IB", "J.IB", today, null},
                {"BEFORE_NO_CHANGE", "ID5", "N.IB", "M.IB", "N.IB", yesterday, null},
                {"LATEST_NO_CHANGE", "ID5", "N.IB", "N.IB", "N.IB", today, null},
                {"NO_UPPER_BOUND", "ID6", "Q.IB", "P.IB", "Q.IB", future, null}
        };
        for (Object[] row : rows) {
            jdbc.update("INSERT INTO ais_inv_ods.wind_cbondchangewindcode"
                    + "(OBJECT_ID,SEC_ID,S_INFO_WINDCODE,S_INFO_OLDWINDCODE,S_INFO_NEWWINDCODE,CHANGE_DATE,OPDATE)"
                    + " VALUES(?,?,?,?,?,?,?)", row);
        }
        List<WindCodeChangeDto> changes = windMapper.queryRecentWindCodeChangeList(1);
        assertThat(changes).extracting(WindCodeChangeDto::getObjectId).containsExactly(
                "BOUNDARY", "LATEST_SAME_CODE", "LATEST_DIFFERENT_CODE", "NO_UPPER_BOUND");
        assertThat(changes).extracting(WindCodeChangeDto::getChangeDate).containsExactly(yesterday, today, today, future);
        assertThat(changes.get(1).getWindCode()).isEqualTo("C.IB");
        assertThat(changes.get(1).getOldWindCode()).isEqualTo("B.IB");
        assertThat(changes.get(1).getNewWindCode()).isEqualTo("C.IB");
        assertThat(windMapper.queryRecentWindCodeChangeList(3)).extracting(WindCodeChangeDto::getObjectId)
                .containsExactly("OUTSIDE", "BOUNDARY", "LATEST_SAME_CODE", "LATEST_DIFFERENT_CODE", "NO_UPPER_BOUND");
    }

    /** 同一 Wind 事件并发执行时，只提交一次登记和出入库流水 */
    @Test
    public void windConcurrentRetriesShouldCommitOnlyOnce() throws Exception {
        when(markets.queryMarketCode("NEW.IB")).thenReturn("NIB");
        // 建立可检验实际流水数量的原持仓。
        addPool(100L, "[]", 10);
        // 使用真实 Mapper 建立历史状态。
        addActive("FORMAL.IB", 100L);
        // 两个线程通过真实事务代理处理同一事件。
        WindCodeChangeDto event = windChange("E1", "OFFICIAL_ID", "FORMAL.IB", "NEW.IB");
        ExecutorService executor = Executors.newFixedThreadPool(2);
        CountDownLatch start = new CountDownLatch(1);
        Callable<Boolean> attempt = () -> {
            start.await();
            try {
                WindCodeChangeResult result = service.editWindCodeChangeByJob(event);
                assertThat(result).isIn(WindCodeChangeResult.UPDATED, WindCodeChangeResult.ALREADY_COMPLETED);
                return result == WindCodeChangeResult.UPDATED;
            } catch (BizException ex) {
                assertThat(ex).hasMessageContaining("Wind 旧代码临时主档失效失败");
                return false;
            }
        };
        try {
            Future<Boolean> first = executor.submit(attempt);
            Future<Boolean> second = executor.submit(attempt);
            start.countDown();
            assertThat(Arrays.asList(first.get(10, TimeUnit.SECONDS), second.get(10, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(true, false);
        } finally {
            executor.shutdownNow();
        }
        assertThat(count("SELECT COUNT(*) FROM rrs_temp_security_code")).isEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM ip_adjust_log WHERE adjuster_id='0'")).isEqualTo(2);
        assertThat(activeCodes(100L)).containsExactly("NEW.IB");
    }

    /** 登记目标冲突或转正历史缺失时不覆盖原登记、不更名主档。 */
    @Test
    public void windShouldRejectConflictingRegistrationAndMissingConversionHistory() {
        when(markets.queryMarketCode("NEW.IB")).thenReturn("NIB");
        jdbc.update("INSERT INTO rrs_temp_security_code(temp_security_code,temp_security_type,temp_security_market,security_code,status,is_deleted)"
                + " VALUES('FORMAL.IB','mtn','NIB','OTHER.IB','temporary',0)");
        // 构造与已确定目标冲突的 Wind 事件。
        WindCodeChangeDto event = windChange("E1", "OFFICIAL_ID", "FORMAL.IB", "NEW.IB");
        assertThatThrownBy(() -> service.editWindCodeChangeByJob(event)).hasMessageContaining("新代码不一致");
        assertThat(count("SELECT COUNT(*) FROM rrs_securityinfo WHERE wind_code='FORMAL.IB'")).isEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM rrs_temp_security_code WHERE security_code='OTHER.IB' AND status='temporary'")).isEqualTo(1);
        jdbc.update("UPDATE rrs_securityinfo SET security_source='temp_converted' WHERE wind_code='FORMAL.IB'");
        assertThatThrownBy(() -> service.editWindCodeChangeByJob(event)).hasMessageContaining("没有之前转正的记录");
        assertThat(count("SELECT COUNT(*) FROM ip_adjust_log")).isZero();
    }

    /** 普通定时转正后连续执行 Wind 换码，最终可换回页面新增的临时代码 */
    @Test
    public void windShouldReturnToTemporaryCodeAfterOrdinaryJobConversion() throws Exception {
        jdbc.execute("ALTER TABLE rrs_securityinfo ADD CONSTRAINT unique_wind_sec_id UNIQUE (sec_id)");
        TempSecurityCodeDto added = service.addTempSecurityCode(addReq("001.IB"));
        jdbc.update("UPDATE rrs_temp_security_code SET security_code='FORMAL.IB' WHERE id=?", added.getId());
        assertThat(service.editTempSecurityCodeToUpdatedByJob(added.getId()).getStatus()).isEqualTo("updated");
        assertThat(mapper.queryTempSecurityCodeById(added.getId()).getMemo()).isNull();
        assertThat(count("SELECT COUNT(*) FROM rrs_securityinfo WHERE wind_code='001.IB' AND sec_id='TEMP_001.IB'"
                + " AND security_source='temporary' AND security_status='D'")).isEqualTo(1);

        List<String> codes = Arrays.asList("FORMAL.IB", "NEXT.IB", "THIRD.IB", "FORMAL.IB", "001.IB");
        for (int i = 1; i < codes.size(); i++) {
            String newCode = codes.get(i);
            when(markets.queryMarketCode(newCode)).thenReturn("NIB");
            WindCodeChangeDto change = windChange("E" + i, "OFFICIAL_ID", codes.get(i - 1), newCode);
            assertThat(service.editWindCodeChangeByJob(change)).isEqualTo(WindCodeChangeResult.UPDATED);
            assertThat(jdbc.queryForObject("SELECT wind_code FROM rrs_securityinfo WHERE sec_id='OFFICIAL_ID'",
                    String.class)).isEqualTo(newCode);
        }
        assertThat(jdbc.queryForList("SELECT CONCAT(wind_code, '/', sec_id, '/', security_source, '/', security_status)"
                + " FROM rrs_securityinfo ORDER BY wind_code", String.class))
                .containsExactly("001.IB/OFFICIAL_ID/official/L", "FORMAL.IB/TEMP_FORMAL.IB/temporary/D",
                        "NEXT.IB/TEMP_NEXT.IB/temporary/D", "THIRD.IB/TEMP_THIRD.IB/temporary/D");
        assertThat(jdbc.queryForList("SELECT CONCAT(temp_security_code, '/', sec_id, '/', security_code, '/', status)"
                + " FROM rrs_temp_security_code ORDER BY id", String.class))
                .containsExactly("001.IB/TEMP_001.IB/FORMAL.IB/updated", "FORMAL.IB/TEMP_FORMAL.IB/NEXT.IB/updated",
                        "NEXT.IB/TEMP_NEXT.IB/THIRD.IB/updated", "THIRD.IB/TEMP_THIRD.IB/FORMAL.IB/updated",
                        "FORMAL.IB/TEMP_FORMAL.IB/001.IB/updated");
    }

    /** 完整循环同时迁移普通池、CRMW 和在途调出申请 */
    @Test
    public void windRoundTripShouldCarryOrdinaryAndCrmwPositionsAndPendingOutbound() throws Exception {
        jdbc.execute("ALTER TABLE rrs_securityinfo ADD CONSTRAINT uq_roundtrip_pool_sec_id UNIQUE (sec_id)");
        TempSecurityCodeDto temporary = service.addTempSecurityCode(addReq("001.IB"));
        jdbc.update("UPDATE rrs_temp_security_code SET security_code='FORMAL.IB' WHERE id=?", temporary.getId());
        addPool(100L, "[]", 10);
        addActive("001.IB", 100L);
        IpAdjustLogBo ordinaryPending = addPending("001.IB", 100L, "调出", "11");
        IpAdjustLogBo crmwPending = addCrmwActiveAndPending();

        assertThat(service.editTempSecurityCodeToUpdatedByJob(temporary.getId()).getStatus()).isEqualTo("updated");
        List<String> codes = Arrays.asList("FORMAL.IB", "NEXT.IB", "THIRD.IB", "FORMAL.IB", "001.IB");
        for (int i = 0; i < codes.size(); i++) {
            String code = codes.get(i);
            if (i > 0) {
                when(markets.queryMarketCode(code)).thenReturn("NIB");
                WindCodeChangeDto event = windChange("ROUND" + i, "OFFICIAL_ID", codes.get(i - 1), code);
                assertThat(service.editWindCodeChangeByJob(event)).isEqualTo(WindCodeChangeResult.UPDATED);
            }
            assertThat(activeCodes(100L)).containsExactly(code);
            assertThat(jdbc.queryForList("SELECT security_code FROM ip_pool_status_crmw WHERE crmw_scode='K.IB'"
                    + " AND target_pool_id=200 AND audit_status='20' AND is_deleted=0", String.class)).containsExactly(code);
            assertThat(jdbc.queryForObject("SELECT CONCAT(security_code, '/', audit_status, '/', flow_id)"
                    + " FROM ip_adjust_log WHERE id=?", String.class, ordinaryPending.getId())).isEqualTo(code + "/11/9");
            assertThat(jdbc.queryForObject("SELECT CONCAT(security_code, '/', audit_status, '/', flow_id)"
                    + " FROM ip_adjust_log WHERE id=?", String.class, crmwPending.getId())).isEqualTo(code + "/00/23");
        }
        assertThat(jdbc.queryForObject("SELECT wind_code FROM rrs_securityinfo WHERE sec_id='OFFICIAL_ID'", String.class))
                .isEqualTo("001.IB");
        assertThat(count("SELECT COUNT(*) FROM rrs_temp_security_code WHERE status='updated'")).isEqualTo(5);
    }

    /** 复现取消发行已通过状态检查、普通任务随后先提交时的登记和日志不一致 */
    @Test
    public void reproduceCancellationOverwritingCompletedOrdinaryConversion() throws Exception {
        TempSecurityCodeDto temporary = service.addTempSecurityCode(addReq("RACE.IB"));
        jdbc.update("UPDATE rrs_temp_security_code SET security_code='FORMAL.IB' WHERE id=?", temporary.getId());
        CountDownLatch cancellationChecked = new CountDownLatch(1);
        CountDownLatch conversionCommitted = new CountDownLatch(1);
        ProxyFactory mapperProxy = new ProxyFactory(mapper);
        mapperProxy.setInterfaces(TempSecurityCodeMapper.class);
        mapperProxy.addAdvice((MethodInterceptor) invocation -> {
            if ("editSecurityInfoToCancelled".equals(invocation.getMethod().getName())) {
                cancellationChecked.countDown();
                assertThat(conversionCommitted.await(10, TimeUnit.SECONDS)).isTrue();
            }
            return invocation.proceed();
        });
        TempSecurityCodeService target = AopTestUtils.getTargetObject(service);
        ReflectionTestUtils.setField(target, "tempSecurityCodeMapper", mapperProxy.getProxy());

        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            Future<TempSecurityCodeDto> cancellation = executor.submit(() ->
                    service.editTempSecurityCodeToCancelled(operation(temporary.getId(), null)));
            assertThat(cancellationChecked.await(10, TimeUnit.SECONDS)).isTrue();
            assertThat(service.editTempSecurityCodeToUpdatedByJob(temporary.getId()).getStatus()).isEqualTo("updated");
            conversionCommitted.countDown();
            assertThat(cancellation.get(10, TimeUnit.SECONDS).getStatus()).isEqualTo("cancelled");
        } finally {
            conversionCommitted.countDown();
            executor.shutdownNow();
        }
        assertThat(mapper.queryTempSecurityCodeById(temporary.getId()).getStatus()).isEqualTo("cancelled");
        assertThat(mapper.queryTempSecurityCodeById(temporary.getId()).getSecurityCode()).isEqualTo("FORMAL.IB");
        // 取消发行会改登记更新时间，单独核对先前成功提交的转换流水
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM rrs_temp_security_code_update_log"
                + " WHERE replace_table_name='rrs_temp_security_code' AND replace_record_id=?"
                + " AND temp_security_code='RACE.IB' AND security_code='FORMAL.IB' AND replace_status='success'",
                Integer.class, temporary.getId())).isEqualTo(1);
    }

    /** 复现两笔普通转正同时完成判重后各自成功占用同一正式码 */
    @Test
    public void reproduceConcurrentOrdinaryConversionsClaimingSameFormalCode() throws Exception {
        TempSecurityCodeDto first = service.addTempSecurityCode(addReq("FIRST.IB"));
        TempSecurityCodeDto second = service.addTempSecurityCode(addReq("SECOND.IB"));
        jdbc.update("UPDATE rrs_temp_security_code SET security_code='FORMAL.IB' WHERE id=?", second.getId());
        CountDownLatch associationChecks = new CountDownLatch(2);
        when(markets.queryRelatedMarketCodes("FORMAL.IB")).thenAnswer(invocation -> {
            associationChecks.countDown();
            assertThat(associationChecks.await(10, TimeUnit.SECONDS)).isTrue();
            return Collections.emptyList();
        });

        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            Future<TempSecurityCodeDto> manual = executor.submit(() ->
                    service.editTempSecurityCodeToUpdated(operation(first.getId(), "FORMAL.IB")));
            Future<TempSecurityCodeDto> scheduled = executor.submit(() -> service.editTempSecurityCodeToUpdatedByJob(second.getId()));
            assertThat(manual.get(10, TimeUnit.SECONDS).getStatus()).isEqualTo("updated");
            assertThat(scheduled.get(10, TimeUnit.SECONDS).getStatus()).isEqualTo("updated");
        } finally {
            executor.shutdownNow();
        }
        assertThat(count("SELECT COUNT(*) FROM rrs_temp_security_code WHERE security_code='FORMAL.IB' AND status='updated'"))
                .isEqualTo(2);
        assertConversionAudit(first.getId(), "FIRST.IB", "FORMAL.IB");
        assertConversionAudit(second.getId(), "SECOND.IB", "FORMAL.IB");
    }

    /** 目标是有效的临时主档或退市正式主档时都保留原记录 */
    @Test
    public void windShouldRejectActiveTemporaryAndDelistedOfficialTargets() throws Exception {
        service.addTempSecurityCode(addReq("ACTIVE.IB"));
        jdbc.update("INSERT INTO rrs_securityinfo(wind_code,sec_id,security_type,security_source,security_status)"
                + " VALUES ('DELISTED.IB','OTHER_ID','mtn','official','D')");

        for (String code : Arrays.asList("ACTIVE.IB", "DELISTED.IB")) {
            WindCodeChangeDto change = windChange(null, "OFFICIAL_ID", "FORMAL.IB", code);
            assertThatThrownBy(() -> service.editWindCodeChangeByJob(change))
                    .isInstanceOf(BizException.class).hasMessageContaining("仅允许重建失效临时主档");
        }
        assertThat(count("SELECT COUNT(*) FROM rrs_securityinfo WHERE wind_code='FORMAL.IB' AND sec_id='OFFICIAL_ID'")).isEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM rrs_securityinfo WHERE wind_code='ACTIVE.IB' AND sec_id='TEMP_ACTIVE.IB'"
                + " AND security_source='temporary' AND security_status='L'")).isEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM rrs_securityinfo WHERE wind_code='DELISTED.IB' AND sec_id='OTHER_ID'"
                + " AND security_source='official' AND security_status='D'")).isEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM rrs_temp_security_code")).isEqualTo(1);
    }

    /** 刚从页面新增的临时代码无法用尚未匹配的 Wind SEC_ID 定位 */
    @Test
    public void windShouldSkipPageTemporaryCodeWithoutMatchedSecId() throws Exception {
        TempSecurityCodeDto added = service.addTempSecurityCode(addReq("PAGE.IB"));

        assertThat(service.editWindCodeChangeByJob(windChange("PAGE", "WIND_PAGE", "PAGE.IB", "NEW.IB")))
                .isEqualTo(WindCodeChangeResult.MISSING_MASTER);
        assertThat(mapper.queryTempSecurityCodeById(added.getId()).getStatus()).isEqualTo("temporary");
        assertThat(count("SELECT COUNT(*) FROM rrs_securityinfo WHERE wind_code='PAGE.IB' AND sec_id='TEMP_PAGE.IB'"
                + " AND security_status='L'")).isEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM rrs_securityinfo WHERE wind_code='NEW.IB'")).isZero();
    }

    /** 换入已取消发行的代码会保留取消登记，随后从该码换出时被旧登记拦截 */
    @Test
    public void windShouldBlockNextChangeAfterReusingCancelledTarget() throws Exception {
        TempSecurityCodeDto cancelled = service.addTempSecurityCode(addReq("CANCELLED.IB"));
        service.editTempSecurityCodeToCancelled(operation(cancelled.getId(), null));
        when(markets.queryMarketCode("CANCELLED.IB")).thenReturn("NIB");

        assertThat(service.editWindCodeChangeByJob(windChange("E1", "OFFICIAL_ID", "FORMAL.IB", "CANCELLED.IB")))
                .isEqualTo(WindCodeChangeResult.UPDATED);
        assertThat(mapper.queryTempSecurityCodeById(cancelled.getId()).getStatus()).isEqualTo("cancelled");
        assertThatThrownBy(() -> service.editWindCodeChangeByJob(windChange("E2", "OFFICIAL_ID", "CANCELLED.IB", "NEXT.IB")))
                .isInstanceOf(BizException.class).hasMessageContaining("旧代码对应的临时代码记录已经不是待转正状态");
        assertThat(count("SELECT COUNT(*) FROM rrs_securityinfo WHERE wind_code='CANCELLED.IB' AND sec_id='OFFICIAL_ID'"
                + " AND security_source='official' AND security_status='L'")).isEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM rrs_securityinfo WHERE wind_code='NEXT.IB'")).isZero();
        assertThat(count("SELECT COUNT(*) FROM rrs_temp_security_code_update_log")).isEqualTo(1);
    }

    /** 页面双表删除后，Wind 可以直接换入该代码 */
    @Test
    public void windShouldRebuildTemporaryMasterAfterRegistrationDeletion() throws Exception {
        TempSecurityCodeDto added = service.addTempSecurityCode(addReq("DELETED.IB"));
        service.deleteTempSecurityCode(operation(added.getId(), null));
        assertThat(count("SELECT COUNT(*) FROM rrs_temp_security_code WHERE temp_security_code='DELETED.IB'")).isZero();
        assertThat(count("SELECT COUNT(*) FROM rrs_securityinfo WHERE wind_code='DELETED.IB'")).isZero();
        when(markets.queryMarketCode("DELETED.IB")).thenReturn("NIB");

        assertThat(service.editWindCodeChangeByJob(windChange("E1", "OFFICIAL_ID", "FORMAL.IB", "DELETED.IB")))
                .isEqualTo(WindCodeChangeResult.UPDATED);
        assertThat(count("SELECT COUNT(*) FROM rrs_securityinfo WHERE wind_code='DELETED.IB' AND sec_id='OFFICIAL_ID'"
                + " AND security_source='official' AND security_status='L'")).isEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM rrs_temp_security_code WHERE temp_security_code='DELETED.IB'")).isZero();
    }

    /** 旧版软删除遗留的有效临时主档仍会挡住 Wind 换入 */
    @Test
    public void windShouldRejectLiveMasterLeftByLegacySoftDeletion() throws Exception {
        TempSecurityCodeDto legacy = service.addTempSecurityCode(addReq("LEGACY.IB"));
        jdbc.update("UPDATE rrs_temp_security_code SET status='deleted', is_deleted=1 WHERE id=?", legacy.getId());

        assertThatThrownBy(() -> service.editWindCodeChangeByJob(windChange("E1", "OFFICIAL_ID", "FORMAL.IB", "LEGACY.IB")))
                .isInstanceOf(BizException.class).hasMessageContaining("仅允许重建失效临时主档");
        assertThat(count("SELECT COUNT(*) FROM rrs_securityinfo WHERE wind_code='LEGACY.IB' AND sec_id='TEMP_LEGACY.IB'"
                + " AND security_source='temporary' AND security_status='L'")).isEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM rrs_securityinfo WHERE wind_code='FORMAL.IB' AND sec_id='OFFICIAL_ID'"))
                .isEqualTo(1);
    }

    /** 普通定时任务只能转入已有正式主档，删除目标占位不会创建正式主档 */
    @Test
    public void ordinaryJobShouldRequireFormalTargetAfterTemporaryTargetDeletion() throws Exception {
        TempSecurityCodeDto target = service.addTempSecurityCode(addReq("TARGET.IB"));
        TempSecurityCodeDto pending = service.addTempSecurityCode(addReq("PENDING.IB"));
        jdbc.update("UPDATE rrs_temp_security_code SET security_code='TARGET.IB' WHERE id=?", pending.getId());

        assertThatThrownBy(() -> service.editTempSecurityCodeToUpdatedByJob(pending.getId()))
                .hasMessageContaining("正式证券不存在或不可用", "TARGET.IB");
        service.deleteTempSecurityCode(operation(target.getId(), null));
        assertThatThrownBy(() -> service.editTempSecurityCodeToUpdatedByJob(pending.getId()))
                .hasMessageContaining("正式证券不存在或不可用", "TARGET.IB");
        assertThat(mapper.queryTempSecurityCodeById(pending.getId()).getStatus()).isEqualTo("temporary");

        jdbc.update("INSERT INTO rrs_securityinfo(wind_code,sec_id,short_name,security_type,security_source,security_status)"
                + " VALUES ('TARGET.IB','TARGET_ID','正式目标证券','mtn','official','L')");
        when(markets.queryMarketCode("TARGET.IB")).thenReturn("NIB");
        assertThat(service.editTempSecurityCodeToUpdatedByJob(pending.getId()).getStatus()).isEqualTo("updated");
    }

    /** 临时主档删除失败时，登记删除一起回滚 */
    @Test
    public void registrationDeletionShouldRollbackWhenMasterCannotBeDeleted() throws Exception {
        TempSecurityCodeDto added = service.addTempSecurityCode(addReq("DELETE.IB"));
        // 仅在内存库模拟主档删除失败，验证登记删除回滚
        jdbc.execute("CREATE TABLE protected_master_test (wind_code VARCHAR(100),"
                + " CONSTRAINT block_master_delete FOREIGN KEY (wind_code) REFERENCES rrs_securityinfo(wind_code))");
        jdbc.update("INSERT INTO protected_master_test(wind_code) VALUES ('DELETE.IB')");

        assertThatThrownBy(() -> service.deleteTempSecurityCode(operation(added.getId(), null)))
                .hasStackTraceContaining("block_master_delete");
        assertThat(mapper.queryTempSecurityCodeById(added.getId()).getStatus()).isEqualTo("temporary");
        assertThat(count("SELECT COUNT(*) FROM rrs_securityinfo WHERE wind_code='DELETE.IB'"
                + " AND security_status='L'")).isEqualTo(1);
    }

    /** 已出池后只换主档，重新入池后换回旧码时迁移当前持仓并保留终态流水 */
    @Test
    public void windShouldSwitchCodeAfterExitAndMovePositionAfterReentry() {
        addPool(100L, "[]", 10);
        addActive("FORMAL.IB", 100L);
        IpAdjustLogBo historicalExit = baseLog("FORMAL.IB", 100L);
        historicalExit.setAdjustMode("调出");
        historicalExit.setAuditStatus("20");
        adjustMapper.addAdjustLog(historicalExit);
        jdbc.update("UPDATE ip_pool_status SET is_deleted=1 WHERE security_code='FORMAL.IB'");
        when(markets.queryMarketCode("NEW.IB")).thenReturn("NIB");

        assertThat(service.editWindCodeChangeByJob(windChange("E1", "OFFICIAL_ID", "FORMAL.IB", "NEW.IB")))
                .isEqualTo(WindCodeChangeResult.UPDATED);
        assertThat(activeCodes(100L)).isEmpty();
        assertThat(count("SELECT COUNT(*) FROM ip_adjust_log")).isEqualTo(2);

        addActive("NEW.IB", 100L);
        assertThat(service.editWindCodeChangeByJob(windChange("E2", "OFFICIAL_ID", "NEW.IB", "FORMAL.IB")))
                .isEqualTo(WindCodeChangeResult.UPDATED);
        assertThat(activeCodes(100L)).containsExactly("FORMAL.IB");
        assertThat(jdbc.queryForObject("SELECT security_code FROM ip_adjust_log WHERE id=?", String.class,
                historicalExit.getId())).isEqualTo("FORMAL.IB");
        assertThat(count("SELECT COUNT(*) FROM ip_adjust_log")).isEqualTo(5);
    }

    /** 已恢复历史主档后写日志失败时，一起回滚新旧代码和登记 */
    @Test
    public void windShouldRollbackRestoredHistoricalCodeOnAuditFailure() {
        when(markets.queryMarketCode("NEW.IB")).thenReturn("NIB");
        assertThat(service.editWindCodeChangeByJob(windChange("E1", "OFFICIAL_ID", "FORMAL.IB", "NEW.IB")))
                .isEqualTo(WindCodeChangeResult.UPDATED);
        jdbc.execute("ALTER TABLE rrs_temp_security_code_update_log ADD CONSTRAINT reject_return"
                + " CHECK (temp_security_code != 'NEW.IB')");

        assertThatThrownBy(() -> service.editWindCodeChangeByJob(windChange("E2", "OFFICIAL_ID", "NEW.IB", "FORMAL.IB")))
                .hasStackTraceContaining("reject_return");
        assertThat(count("SELECT COUNT(*) FROM rrs_securityinfo WHERE wind_code='NEW.IB' AND sec_id='OFFICIAL_ID'")).isEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM rrs_securityinfo WHERE wind_code='FORMAL.IB' AND sec_id='TEMP_FORMAL.IB'"
                + " AND security_status='D'")).isEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM rrs_temp_security_code")).isEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM rrs_temp_security_code_update_log")).isEqualTo(1);
    }

    /** 构造变更记录，OBJECT_ID 可以不同或为空，不参与完成标记。 */
    private WindCodeChangeDto windChange(String eventId, String secId, String oldCode, String newCode) {
        WindCodeChangeDto change = new WindCodeChangeDto();
        change.setObjectId(eventId);
        change.setSecId(secId);
        change.setOldWindCode(oldCode);
        change.setNewWindCode(newCode);
        change.setChangeDate("20261021");
        return change;
    }

    /** 新增额外写入双表 ID，原证券代码和接口返回字段保持不变。 */
    @Test
    public void addShouldPersistSameIdInRegistrationAndMaster() throws Exception {
        // 通过实际服务新增，证券代码本身不拼前缀
        TempSecurityCodeDto added = service.addTempSecurityCode(addReq("001.IB"));
        assertThat(added.getTempSecurityCode()).isEqualTo("001.IB");
        assertThat(new ObjectMapper().valueToTree(added).has("secId")).isFalse();
        assertThat(jdbc.queryForObject("SELECT sec_id FROM rrs_temp_security_code WHERE id=?", String.class, added.getId()))
                .isEqualTo("TEMP_001.IB");
        assertThat(jdbc.queryForObject("SELECT sec_id FROM rrs_securityinfo WHERE wind_code='001.IB'", String.class))
                .isEqualTo("TEMP_001.IB");
    }

    /** 新增时保存所选主体的最新内评分，未评级也能新增 */
    @Test
    public void addShouldPersistLatestIssuerRating() throws Exception {
        service.addTempSecurityCode(addReq("UNRATED.IB"));
        String sql = "SELECT inner_issuer_rating FROM rrs_securityinfo WHERE wind_code = ?";
        assertThat(jdbc.queryForObject(sql, String.class, "UNRATED.IB")).isNull();

        jdbc.update("INSERT INTO ais_inv_analysis.v_inv_grade_result VALUES"
                + " ('C10001','2+',TIMESTAMP '2026-11-02 00:00:00'),"
                + " ('OTHER','4',TIMESTAMP '2026-11-04 00:00:00'),"
                + " ('C10001','1',TIMESTAMP '2026-11-03 00:00:00')");
        service.addTempSecurityCode(addReq("RATED.IB"));
        assertThat(jdbc.queryForObject(sql, String.class, "RATED.IB")).isEqualTo("1");
    }

    /** 新增临时代码时，三个常用市场都同步写入临时代码表和证券表。 */
    @Test
    public void addShouldPersistSelectedMarketInBothTables() throws Exception {
        String[][] securities = {{"MARKET.IB", "NIB"}, {"MARKET.SH", "SSE"}, {"MARKET.SZ", "SZSE"}};
        for (String[] security : securities) {
            TempSecurityCodeReq req = addReq(security[0]);
            req.setTempSecurityMarket(security[1]);
            TempSecurityCodeDto added = service.addTempSecurityCode(req);
            assertThat(added.getTempSecurityMarket()).isEqualTo(security[1]);
            assertThat(jdbc.queryForObject("SELECT temp_security_market FROM rrs_temp_security_code WHERE id=?",
                    String.class, added.getId())).isEqualTo(security[1]);
            assertThat(jdbc.queryForObject("SELECT market FROM rrs_securityinfo WHERE wind_code=?",
                    String.class, security[0])).isEqualTo(security[1]);
        }
    }

    /** 实际占位 INSERT 失败时，已经插入的登记记录由事务回滚。 */
    @Test
    public void addShouldRollbackRegistrationWhenMasterInsertFails() throws Exception {
        jdbc.execute("ALTER TABLE rrs_securityinfo ADD CONSTRAINT fail_test_code CHECK (wind_code <> 'FAIL.IB')");
        // 触发内存库的实际占位写入失败
        TempSecurityCodeReq failed = addReq("FAIL.IB");
        assertThatThrownBy(() -> service.addTempSecurityCode(failed)).isInstanceOf(RuntimeException.class);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM rrs_temp_security_code", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM rrs_securityinfo WHERE wind_code='FAIL.IB'", Integer.class))
                .isZero();
    }

    /** 人工转正保留临时双表 ID，且不会覆盖正式证券的独立 ID。 */
    @Test
    public void manualConversionShouldPreserveTemporaryAndFormalIds() throws Exception {
        // 创建临时登记并通过正式选券进行转正
        TempSecurityCodeDto added = service.addTempSecurityCode(addReq("001.IB"));
        // 构造仅含主键和正式代码的状态请求
        TempSecurityCodeDto updated = service.editTempSecurityCodeToUpdated(operation(added.getId(), "FORMAL.IB"));
        assertThat(updated.getStatus()).isEqualTo("updated");
        // 验证主档禁用不改 ID，正式证券不被覆盖
        assertMasterIds();
    }

    /** 正式证券状态为 U 时仍可人工转正 */
    @Test
    public void manualConversionShouldAcceptUnknownFormalSecurityStatus() throws Exception {
        TempSecurityCodeDto added = service.addTempSecurityCode(addReq("001.IB"));
        jdbc.update("UPDATE rrs_securityinfo SET security_status='U' WHERE wind_code='FORMAL.IB'");

        TempSecurityCodeDto updated = service.editTempSecurityCodeToUpdated(operation(added.getId(), "FORMAL.IB"));

        assertThat(updated.getStatus()).isEqualTo("updated");
    }

    /** 人工转正和临时代码定时转正均拒绝退市正式代码 */
    @Test
    public void ordinaryConversionsShouldStillRejectDelistedFormalSecurity() throws Exception {
        TempSecurityCodeDto added = service.addTempSecurityCode(addReq("001.IB"));
        jdbc.update("UPDATE rrs_securityinfo SET security_status='D' WHERE wind_code='FORMAL.IB'");
        assertThatThrownBy(() -> service.editTempSecurityCodeToUpdated(operation(added.getId(), "FORMAL.IB")))
                .isInstanceOf(BizException.class).hasMessageContaining("正式证券不存在或不可用");

        jdbc.update("UPDATE rrs_temp_security_code SET security_code='FORMAL.IB' WHERE id=?", added.getId());
        assertThatThrownBy(() -> service.editTempSecurityCodeToUpdatedByJob(added.getId()))
                .isInstanceOf(BizException.class).hasMessageContaining("正式证券不存在或不可用");
        assertThat(mapper.queryTempSecurityCodeById(added.getId()).getStatus()).isEqualTo("temporary");
    }

    /** 定时转正使用外部补齐的正式代码，并保留临时和正式 ID。 */
    @Test
    public void jobConversionShouldPreserveTemporaryAndFormalIds() throws Exception {
        // 建立等待外部补齐正式代码的临时记录
        TempSecurityCodeDto added = service.addTempSecurityCode(addReq("001.IB"));
        jdbc.update("UPDATE rrs_temp_security_code SET security_code='FORMAL.IB' WHERE sec_id='TEMP_001.IB'");
        assertThat(mapper.queryJobReadyTempSecurityCodeList()).extracting("id").containsExactly(added.getId());
        TempSecurityCodeDto updated = service.editTempSecurityCodeToUpdatedByJob(added.getId());
        assertThat(updated.getStatus()).isEqualTo("updated");
        assertThat(updated.getOprtSource()).isEqualTo("job");
        // 验证定时入口同样不改两类主档 ID
        assertMasterIds();
        // 定时转正没有业务引用时也保留成功映射。
        assertConversionAudit(added.getId(), "001.IB", "FORMAL.IB");
    }

    /** 取消发行保留临时代码的证券 ID，物理删除后的代码可以重新新增 */
    @Test
    public void cancellationShouldPreserveIdsAndDeletionShouldReleaseCode() throws Exception {
        // 创建待取消的临时代码
        TempSecurityCodeDto cancelled = service.addTempSecurityCode(addReq("CANCEL.IB"));
        // 取消后读取实际 ID
        TempSecurityCodeDto result = service.editTempSecurityCodeToCancelled(operation(cancelled.getId(), null));
        assertThat(jdbc.queryForObject("SELECT sec_id FROM rrs_temp_security_code WHERE id=?", String.class, cancelled.getId()))
                .isEqualTo("TEMP_CANCEL.IB");
        assertThat(result.getStatus()).isEqualTo("cancelled");
        assertThat(jdbc.queryForObject("SELECT maturity_date FROM rrs_securityinfo WHERE wind_code='CANCEL.IB'", String.class))
                .isEqualTo("20310101");
        assertThat(jdbc.queryForObject("SELECT delist_date FROM rrs_securityinfo WHERE wind_code='CANCEL.IB'", String.class))
                .isEqualTo(LocalDate.now().minusDays(1).format(DateTimeFormatter.BASIC_ISO_DATE));
        assertThat(jdbc.queryForObject("SELECT security_status FROM rrs_securityinfo WHERE wind_code='CANCEL.IB'", String.class))
                .isEqualTo("D");
        assertThat(jdbc.queryForObject("SELECT sec_id FROM rrs_securityinfo WHERE wind_code='CANCEL.IB'", String.class))
                .isEqualTo("TEMP_CANCEL.IB");
        // 删除另一条临时代码，再通过页面新增入口重建同码
        TempSecurityCodeDto deleted = service.addTempSecurityCode(addReq("DELETE.IB"));
        service.deleteTempSecurityCode(operation(deleted.getId(), null));
        assertThat(mapper.queryTempSecurityCodeById(deleted.getId())).isNull();
        TempSecurityCodeDto readded = service.addTempSecurityCode(addReq("DELETE.IB"));
        assertThat(readded.getId()).isNotEqualTo(deleted.getId());
        assertThat(readded.getStatus()).isEqualTo("temporary");
        assertThat(jdbc.queryForObject("SELECT sec_id FROM rrs_securityinfo WHERE wind_code='DELETE.IB'", String.class))
                .isEqualTo("TEMP_DELETE.IB");
    }

    /** 历史软删登记从页面列表过滤 */
    @Test
    public void tempSecurityListShouldHideLegacyDeletedRegistrations() throws Exception {
        service.addTempSecurityCode(addReq("ACTIVE.IB"));
        jdbc.update("INSERT INTO rrs_temp_security_code(temp_security_code,status,is_deleted)"
                + " VALUES ('LEGACY.IB','deleted',1)");

        assertThat(mapper.queryTempSecurityCodePage(new TempSecurityCodeReq()))
                .extracting(TempSecurityCodeDto::getTempSecurityCode).containsExactly("ACTIVE.IB");
    }

    /** 原始 Demo 的临时登记、占位主档 ID 一致，已转正示例仍保留临时 ID。 */
    @Test
    public void demoShouldKeepRegistrationAndPlaceholderIdsConsistent() throws Exception {
        // 在隔离内存库执行两份 Demo 的原始 INSERT，不执行清空或业务库初始化
        executeDemoInsert("rrs_temp_security_code_demo_data.sql", "rrs_temp_security_code");
        // 读取实际证券主档样例
        executeDemoInsert("rrs_external_import_demo_data.sql", "rrs_securityinfo");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM rrs_temp_security_code"
                + " WHERE sec_id IS NULL OR sec_id <> CONCAT('TEMP_',temp_security_code)", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM rrs_securityinfo s"
                + " JOIN rrs_temp_security_code t ON t.temp_security_code=s.wind_code"
                + " WHERE s.security_source='temporary' AND s.sec_id=t.sec_id", Integer.class)).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT sec_id FROM rrs_temp_security_code"
                + " WHERE status='updated' AND temp_security_code='TMP002.IB'", String.class))
                .isEqualTo("TEMP_TMP002.IB");
        assertThat(jdbc.queryForObject("SELECT sec_id FROM rrs_securityinfo WHERE wind_code='ABN002.IB'", String.class))
                .doesNotStartWith("TEMP_");
    }

    /** 三个市场分别记账，所有即时记录共用批次。 */
    @Test
    public void ordinaryConversionShouldMoveWholeGroupWithOneBatch() throws Exception {
        // 建立三个市场的整组转换场景
        setupGroup();
        // 配置本场景的普通目标池及容量
        addPool(100L, "[]", 3);
        // 通过新增入口登记本场景临时代码
        TempSecurityCodeDto temp = service.addTempSecurityCode(addReq("001.IB"));
        // 建立转换前真实的在池状态
        addActive("001.IB", 100L);
        // 通过转正入口提交选中的正式代码
        service.editTempSecurityCodeToUpdated(operation(temp.getId(), "FORMAL.IB"));
        // 核对数据库中的实际在池代码集合
        assertThat(activeCodes(100L)).containsExactly("FORMAL.IB", "FORMAL.SH", "FORMAL.SZ");
        // 即时转换沿用原直通语义，不把历史审批流程挂到本次新批次
        assertThat(count("SELECT COUNT(*) FROM ip_adjust_log WHERE adjust_reason LIKE '%代码%' AND flow_id IS NOT NULL"))
                .isZero();
        // 核对实际写入数量，避免重复记账或部分落地
        assertThat(count("SELECT COUNT(*) FROM ip_adjust_log WHERE security_code='001.IB' AND adjust_mode='调出'"))
                .isEqualTo(1);
        // 核对实际写入数量，避免重复记账或部分落地
        assertThat(count("SELECT COUNT(*) FROM ip_adjust_log WHERE adjust_type='关联调整' AND audit_status='20'"))
                .isEqualTo(2);
        // 核对实际写入数量，避免重复记账或部分落地
        assertThat(count("SELECT COUNT(DISTINCT adjust_batch_no) FROM ip_adjust_log WHERE adjust_reason LIKE '%代码%'")).isEqualTo(1);
        // 核对实际写入数量，避免重复记账或部分落地
        assertThat(count("SELECT COUNT(*) FROM ip_adjust_security_snapshot WHERE wind_code LIKE 'FORMAL.%'"))
                .isEqualTo(3);
        assertThat(mapper.queryTempSecurityCodeById(temp.getId()).getOprtSource()).isEqualTo("manual");
        // 核对实际写入数量，避免重复记账或部分落地
        assertThat(count("SELECT COUNT(*) FROM rrs_temp_security_code_update_log"))
                .isEqualTo(5);
        // 人工转正保留一条主映射和三个市场各自的调入明细。
        assertConversionAudit(temp.getId(), "001.IB", "FORMAL.IB");
        assertFormalGroupAudits(3);
        // 通过转正入口提交选中的正式代码
        assertThatThrownBy(() -> service.editTempSecurityCodeToUpdated(operation(temp.getId(), "FORMAL.IB")))
                .hasMessageContaining("只有临时状态");
        // 核对数据库中的实际在池代码集合
        assertThat(activeCodes(100L)).hasSize(3);
    }

    /** 无运行态业务不凭空给同券市场生成调库记录。 */
    @Test
    public void groupWithoutBusinessShouldOnlyConvertIdentity() throws Exception {
        // 建立同券三个市场的正式主数据和关联关系
        setupGroup();
        // 通过新增入口登记本场景临时代码
        TempSecurityCodeDto temp = service.addTempSecurityCode(addReq("001.IB"));
        // 通过转正入口提交选中的正式代码
        service.editTempSecurityCodeToUpdated(operation(temp.getId(), "FORMAL.IB"));
        // 核对实际写入数量，避免重复记账或部分落地
        assertThat(count("SELECT COUNT(*) FROM ip_adjust_log")).isZero();
        // 核对实际写入数量，避免重复记账或部分落地
        assertThat(count("SELECT COUNT(*) FROM ip_pool_status")).isZero();
        // 人工更新必须保留成功映射，不依赖是否存在调库业务。
        assertConversionAudit(temp.getId(), "001.IB", "FORMAL.IB");
    }

    /** 核对唯一成功映射关联真实登记，旧新证券资料和时间均与登记一致。 */
    private void assertConversionAudit(Long registrationId, String oldCode, String newCode) {
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM rrs_temp_security_code_update_log"
                + " WHERE replace_table_name='rrs_temp_security_code' AND replace_record_id=?",
                Integer.class, registrationId)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM rrs_temp_security_code_update_log l"
                + " JOIN rrs_temp_security_code t ON t.id=l.replace_record_id"
                + " WHERE l.replace_table_name='rrs_temp_security_code' AND t.id=?"
                + " AND l.temp_security_code=? AND l.security_code=?"
                + " AND l.temp_security_name=COALESCE(NULLIF(t.temp_security_short_name, ''), t.temp_security_full_name) AND l.security_name=t.security_name"
                + " AND l.temp_security_market=t.temp_security_market AND l.security_market=t.security_market"
                + " AND l.temp_security_type=t.temp_security_type AND l.security_type=t.security_type"
                + " AND l.replace_status='success' AND l.replace_time=t.update_time AND l.crte_time=t.update_time",
                Integer.class, registrationId, oldCode, newCode)).isEqualTo(1);
    }

    /** 核对各市场各有一条有效明细，且日志 ID 指向实际业务申请。 */
    private void assertFormalGroupAudits(int expectedCount) {
        assertThat(count("SELECT COUNT(*) FROM rrs_temp_security_code_update_log WHERE replace_table_name='ip_adjust_log'"))
                .isEqualTo(expectedCount);
        assertThat(jdbc.queryForList("SELECT CONCAT(security_code,':',security_market) FROM rrs_temp_security_code_update_log"
                + " WHERE replace_table_name='ip_adjust_log' AND temp_security_code='001.IB'"
                + " AND security_type='mtn' AND replace_status='success' AND replace_time IS NOT NULL",
                String.class)).containsExactlyInAnyOrder("FORMAL.IB:NIB", "FORMAL.SH:SSE", "FORMAL.SZ:SZSE");
        // 不能仅核对日志条数，还需验证被记录的申请确实存在且身份一致。
        assertAdjustAuditReferences();
    }

    /** 替换明细必须指向同一证券身份的真实调库记录，不能误记成池状态主键。 */
    private void assertAdjustAuditReferences() {
        assertThat(count("SELECT COUNT(*) FROM rrs_temp_security_code_update_log l"
                + " LEFT JOIN ip_adjust_log a ON a.id=l.replace_record_id"
                + " WHERE l.replace_table_name='ip_adjust_log'"
                + " AND (a.id IS NULL OR a.security_code<>l.security_code OR a.security_type<>l.security_type)"))
                .isZero();
    }

    /** 映射日志在业务明细之后写入，失败时登记、池状态和之前的明细均回滚。 */
    @Test
    public void conversionSummaryFailureShouldRollbackEarlierBusinessAudits() throws Exception {
        setupGroup();
        addPool(100L, "[]", 10);
        TempSecurityCodeDto temp = service.addTempSecurityCode(addReq("001.IB"));
        addActive("001.IB", 100L);
        jdbc.execute("ALTER TABLE rrs_temp_security_code_update_log ADD CONSTRAINT reject_summary"
                + " CHECK(replace_table_name <> 'rrs_temp_security_code')");

        assertThatThrownBy(() -> service.editTempSecurityCodeToUpdated(operation(temp.getId(), "FORMAL.IB")))
                .isInstanceOf(RuntimeException.class);
        assertThat(mapper.queryTempSecurityCodeById(temp.getId()).getStatus()).isEqualTo("temporary");
        assertThat(activeCodes(100L)).containsExactly("001.IB");
        assertThat(count("SELECT COUNT(*) FROM ip_adjust_log")).isEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM ip_adjust_security_snapshot")).isZero();
        assertThat(count("SELECT COUNT(*) FROM rrs_temp_security_code_update_log")).isZero();
    }

    /** Wind 无业务引用时映射日志失败，也必须回滚主档更名和新补登记。 */
    @Test
    public void windSummaryFailureWithoutBusinessShouldRollbackMasterAndRegistration() {
        when(markets.queryMarketCode("NEW.IB")).thenReturn("NIB");
        jdbc.execute("ALTER TABLE rrs_temp_security_code_update_log ADD CONSTRAINT reject_summary"
                + " CHECK(replace_table_name <> 'rrs_temp_security_code')");

        assertThatThrownBy(() -> service.editWindCodeChangeByJob(windChange("E1", "OFFICIAL_ID", "FORMAL.IB", "NEW.IB")))
                .isInstanceOf(RuntimeException.class);
        assertThat(count("SELECT COUNT(*) FROM rrs_securityinfo WHERE wind_code='FORMAL.IB' AND sec_id='OFFICIAL_ID'"))
                .isEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM rrs_temp_security_code")).isZero();
        assertThat(count("SELECT COUNT(*) FROM rrs_temp_security_code_update_log")).isZero();
    }

    /** 正式组全部在池且有操作日志时，提前拒绝，不再清理临时代码。 */
    @Test
    public void completeExistingGroupHistoryShouldRejectConversion() throws Exception {
        // 建立同券三个市场的正式主数据和关联关系
        setupGroup();
        // 配置本场景的普通目标池及容量
        addPool(100L, "[]", 10);
        // 通过新增入口登记本场景临时代码
        TempSecurityCodeDto temp = service.addTempSecurityCode(addReq("001.IB"));
        // 建立转换前真实的在池状态
        addActive("001.IB", 100L);
        // 建立转换前真实的在池状态
        addActive("FORMAL.IB", 100L);
        // 建立转换前真实的在池状态
        addActive("FORMAL.SH", 100L);
        // 建立转换前真实的在池状态
        addActive("FORMAL.SZ", 100L);
        // 正式证券已有日志时提前拒绝，全部原业务记录保持不变。
        assertFormalHistoryRejected(temp.getId());
    }

    /** 正式组部分在池且有操作日志时，先因历史操作拒绝且不写入。 */
    @Test
    public void partialExistingGroupShouldRejectWithoutWrites() throws Exception {
        // 建立同券三个市场的正式主数据和关联关系
        setupGroup();
        // 配置本场景的普通目标池及容量
        addPool(100L, "[]", 10);
        // 通过新增入口登记本场景临时代码
        TempSecurityCodeDto temp = service.addTempSecurityCode(addReq("001.IB"));
        // 建立转换前真实的在池状态
        addActive("001.IB", 100L);
        // 建立转换前真实的在池状态
        addActive("FORMAL.IB", 100L);
        // 正式证券已有日志时提前拒绝，全部原业务记录保持不变。
        assertFormalHistoryRejected(temp.getId());
    }

    /** 在途调入共享原审批批次和快照信息，不创建池状态和审批步骤。 */
    @Test
    public void pendingInboundShouldExpandWithoutApproving() throws Exception {
        // 验证普通审批中状态
        assertPendingInbound("00");
    }

    /** 驳回待修改的原申请扩展后依旧待修改。 */
    @Test
    public void rejectedEditableInboundShouldKeepOriginalStatus() throws Exception {
        // 验证驳回待修改状态不会被转正重新发起
        assertPendingInbound("11");
    }

    /** 当前状态先转正，原调出申请只迁移身份并保持审批中。 */
    @Test
    public void activeWithPendingOutboundShouldKeepGroupUntilApproval() throws Exception {
        // 建立同券三个市场的正式主数据和关联关系
        setupGroup();
        // 配置本场景的普通目标池及容量
        addPool(100L, "[]", 10);
        // 通过新增入口登记本场景临时代码
        TempSecurityCodeDto temp = service.addTempSecurityCode(addReq("001.IB"));
        // 建立转换前真实的在池状态
        addActive("001.IB", 100L);
        // 建立需要保留审批进度的原申请
        IpAdjustLogBo pending = addPending("001.IB", 100L, "调出", "00");
        // 通过转正入口提交选中的正式代码
        service.editTempSecurityCodeToUpdated(operation(temp.getId(), "FORMAL.IB"));
        // 核对数据库中的实际在池代码集合
        assertThat(activeCodes(100L)).hasSize(3);
        // 核对实际写入数量，避免重复记账或部分落地
        assertThat(count("SELECT COUNT(*) FROM ip_adjust_log WHERE adjust_batch_no='ORIGINAL' AND audit_status='00' AND adjust_mode='调出'"))
                .isEqualTo(3);
        assertThat(jdbc.queryForObject("SELECT security_code FROM ip_adjust_log WHERE id=?", String.class, pending.getId()))
                .isEqualTo("FORMAL.IB");
    }

    /** 普通单券调到 CRMW 池后，在池和在途记录都由普通转正链路处理 */
    @Test
    public void ordinarySingleSecurityInCrmwPoolShouldConvertWithPendingApproval() throws Exception {
        setupGroup();
        addCrmwPool(200L, "[]");
        TempSecurityCodeDto temp = service.addTempSecurityCode(addReq("001.IB"));
        addActive("001.IB", 200L);
        IpAdjustLogBo pending = addPending("001.IB", 200L, "调出", "00");
        jdbc.update("UPDATE ip_adjust_log SET pool_type='crmw' WHERE target_pool_id=200");
        jdbc.update("UPDATE ip_pool_status SET pool_type='crmw' WHERE target_pool_id=200");

        service.editTempSecurityCodeToUpdated(operation(temp.getId(), "FORMAL.IB"));

        assertThat(activeCodes(200L)).containsExactlyInAnyOrder("FORMAL.IB", "FORMAL.SH", "FORMAL.SZ");
        assertThat(jdbc.queryForObject("SELECT security_code FROM ip_adjust_log WHERE id=?", String.class, pending.getId()))
                .isEqualTo("FORMAL.IB");
        assertThat(jdbc.queryForObject("SELECT audit_status FROM ip_adjust_log WHERE id=?", String.class, pending.getId()))
                .isEqualTo("00");
        assertThat(count("SELECT COUNT(*) FROM ip_adjust_security_snapshot WHERE adjust_log_id="
                + pending.getId() + " AND wind_code='FORMAL.IB'")).isEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM ip_adjust_security_snapshot_crmw")).isZero();
        assertThat(count("SELECT COUNT(*) FROM ip_pool_status_crmw")).isZero();
    }

    /** CRMW 专用审批 Mapper 只识别带凭证代码的调库组合 */
    @Test
    public void crmwApprovalMapperShouldIgnoreSingleSecurityInSamePool() {
        IpAdjustLogBo ordinary = addPending("FORMAL.IB", 200L, "调入", "11");
        jdbc.update("UPDATE ip_adjust_log SET pool_type='crmw' WHERE id=?", ordinary.getId());
        jdbc.update("INSERT INTO ip_adjust_step(id,adjust_log_id,adjust_batch_no,node_label,step_status)"
                + " VALUES(1001,?,'ORIGINAL','单券待办','pending')", ordinary.getId());

        assertThat(crmwMapper.querySecurityHasPendingProcess("FORMAL.IB")).isFalse();
        assertThat(crmwMapper.querySecurityPendingProcessNodeLabel("FORMAL.IB")).isNull();
        assertThat(crmwMapper.queryAdjustStepById(1001L)).isNull();
        assertThat(crmwMapper.queryAdjustLogListForAudit(ordinary.getId(), "ORIGINAL")).isEmpty();
        assertThat(crmwMapper.editAdjustLogReasonAdvice(ordinary.getId(), "ORIGINAL", "原因", "意见")).isZero();
        assertThat(crmwMapper.editAdjustLogAuditStatus(ordinary.getId(), "ORIGINAL", "20", null)).isZero();
        assertThat(crmwMapper.editActiveAdjustLogAuditStatus(ordinary.getId(), "ORIGINAL", "20")).isZero();

        IpAdjustLogBo combo = baseLog("FORMAL.IB", 200L);
        combo.setPoolType("crmw");
        combo.setCrmwScode("K.IB");
        combo.setAdjustBatchNo("CRMW_ORIGINAL");
        combo.setAuditStatus("11");
        adjustMapper.addAdjustLog(combo);
        jdbc.update("INSERT INTO ip_adjust_step(id,adjust_log_id,adjust_batch_no,node_label,step_status)"
                + " VALUES(1002,?,'CRMW_ORIGINAL','组合待办','pending')", combo.getId());

        assertThat(crmwMapper.querySecurityHasPendingProcess("FORMAL.IB")).isTrue();
        assertThat(crmwMapper.querySecurityPendingProcessNodeLabel("FORMAL.IB")).isEqualTo("组合待办");
        assertThat(crmwMapper.queryAdjustStepById(1002L).getAdjustLogId()).isEqualTo(combo.getId());
        assertThat(crmwMapper.queryAdjustLogListForAudit(combo.getId(), "CRMW_ORIGINAL"))
                .extracting(IpAdjustLogBo::getId).containsExactly(combo.getId());
        assertThat(crmwMapper.editAdjustLogReasonAdvice(combo.getId(), "CRMW_ORIGINAL", "原因", "意见")).isEqualTo(1);
        assertThat(crmwMapper.editActiveAdjustLogAuditStatus(combo.getId(), "CRMW_ORIGINAL", "20")).isEqualTo(1);
    }

    /** 多个原池分别承接整组，所有即时转换共用一次批次。 */
    @Test
    public void multiplePoolsShouldConvertAtomically() throws Exception {
        // 建立同券三个市场的正式主数据和关联关系
        setupGroup();
        // 配置本场景的普通目标池及容量
        addPool(100L, "[]", 10);
        // 配置本场景的普通目标池及容量
        addPool(101L, "[]", 10);
        // 通过新增入口登记本场景临时代码
        TempSecurityCodeDto temp = service.addTempSecurityCode(addReq("001.IB"));
        // 建立转换前真实的在池状态
        addActive("001.IB", 100L);
        // 建立转换前真实的在池状态
        addActive("001.IB", 101L);
        // 通过转正入口提交选中的正式代码
        service.editTempSecurityCodeToUpdated(operation(temp.getId(), "FORMAL.IB"));
        // 核对数据库中的实际在池代码集合
        assertThat(activeCodes(100L)).hasSize(3);
        // 核对数据库中的实际在池代码集合
        assertThat(activeCodes(101L)).hasSize(3);
        // 核对实际写入数量，避免重复记账或部分落地
        assertThat(count("SELECT COUNT(DISTINCT adjust_batch_no) FROM ip_adjust_log WHERE adjust_reason LIKE '%代码%'"))
                .isEqualTo(1);
    }

    /** 不能按池市场过滤掉部分代码后让其余代码入池。 */
    @Test
    public void unsupportedMemberMarketShouldRejectWholeConversion() throws Exception {
        // 建立同券三个市场的正式主数据和关联关系
        setupGroup();
        // 配置本场景的普通目标池及容量
        addPool(100L, "[\"NIB\"]", 10);
        // 通过新增入口登记本场景临时代码
        TempSecurityCodeDto temp = service.addTempSecurityCode(addReq("001.IB"));
        // 建立转换前真实的在池状态
        addActive("001.IB", 100L);
        // 通过转正入口提交选中的正式代码
        assertThatThrownBy(() -> service.editTempSecurityCodeToUpdated(operation(temp.getId(), "FORMAL.IB")))
                .hasMessageContaining("市场不符合").hasMessageContaining("FORMAL.SH")
                .hasMessageContaining("投资池：测试普通池").hasMessageNotContaining("poolId=");
        // 核对数据库中的实际在池代码集合
        assertThat(activeCodes(100L)).containsExactly("001.IB");
    }

    /** 转正只迁移证券身份，容量配置不阻断正式组承接。 */
    @Test
    public void configuredCapacityShouldNotBlockIdentityConversion() throws Exception {
        // 建立同券三个市场的正式主数据和关联关系
        setupGroup();
        // 配置本场景的普通目标池及容量
        addPool(100L, "[]", 2);
        // 通过新增入口登记本场景临时代码
        TempSecurityCodeDto temp = service.addTempSecurityCode(addReq("001.IB"));
        // 建立转换前真实的在池状态
        addActive("001.IB", 100L);
        // 通过转正入口提交选中的正式代码
        service.editTempSecurityCodeToUpdated(operation(temp.getId(), "FORMAL.IB"));
        // 核对数据库中的实际在池代码集合
        assertThat(activeCodes(100L)).containsExactly("FORMAL.IB", "FORMAL.SH", "FORMAL.SZ");
    }

    /** 目标池启停和锁定是调库准入条件，不重新阻断代码身份迁移。 */
    @Test
    public void disabledLockedPoolShouldStillConvertIdentity() throws Exception {
        // 建立同券正式代码组
        setupGroup();
        // 原池仍保存业务状态，但配置已经停用并锁定
        addPool(100L, "[]", 2);
        jdbc.update("UPDATE ip_investment_pool SET status='disabled',lock_flag=1 WHERE id=100");
        // 登记临时代码并建立原在池记录
        TempSecurityCodeDto temp = service.addTempSecurityCode(addReq("001.IB"));
        // 迁移原状态，不重跑池的启停、锁定与容量准入
        addActive("001.IB", 100L);
        // 执行正式代码整组转换
        service.editTempSecurityCodeToUpdated(operation(temp.getId(), "FORMAL.IB"));
        // 三个正式代码一起承接原池状态
        assertThat(activeCodes(100L)).containsExactly("FORMAL.IB", "FORMAL.SH", "FORMAL.SZ");
    }

    /** 正式组已在池且有日志时，不进入原只清理临时代码的转换分支。 */
    @Test
    public void existingGroupCleanupShouldRejectFormalHistory() throws Exception {
        // 建立同券正式代码组
        setupGroup();
        // P市场配置已变化，但正式组和T仍保留当前状态
        addPool(100L, "[\"NIB\"]", 1);
        // Q与P原有正式持仓并存，本次不新增任何正式持仓
        addPool(101L, "[]", 10);
        // 登记需要清理的临时代码
        TempSecurityCodeDto temp = service.addTempSecurityCode(addReq("001.IB"));
        // 建立T原状态
        addActive("001.IB", 100L);
        for (String code : Arrays.asList("FORMAL.IB", "FORMAL.SH", "FORMAL.SZ")) {
            // 正式组在P已经完整在池
            addActive(code, 100L);
            // 正式组在Q也已经完整在池
            addActive(code, 101L);
        }
        jdbc.update("INSERT INTO ip_pool_relation(pool_id,relation_type,relation_pool_id,is_deleted) VALUES(100,'in_mutex',101,0)");
        // 正式证券已有日志时提前拒绝，全部原业务记录保持不变。
        assertFormalHistoryRejected(temp.getId());
    }

    /** 同券关联代码缺主数据时保留错误定位，不静默跳过。 */
    @Test
    public void missingRelatedMasterShouldRejectWholeConversion() throws Exception {
        // 建立同券三个市场的正式主数据和关联关系
        setupGroup();
        // 配置本场景的普通目标池及容量
        addPool(100L, "[]", 10);
        // 通过新增入口登记本场景临时代码
        TempSecurityCodeDto temp = service.addTempSecurityCode(addReq("001.IB"));
        // 建立转换前真实的在池状态
        addActive("001.IB", 100L);
        jdbc.update("DELETE FROM rrs_securityinfo WHERE wind_code='FORMAL.SZ'");
        // 通过转正入口提交选中的正式代码
        assertThatThrownBy(() -> service.editTempSecurityCodeToUpdated(operation(temp.getId(), "FORMAL.IB")))
                .hasMessageContaining("FORMAL.SZ");
        // 核对数据库中的实际在池代码集合
        assertThat(activeCodes(100L)).containsExactly("001.IB");
    }

    /** 正式关联代码有独立申请时，在原转换检查之前拒绝且不改原流程。 */
    @Test
    public void independentPendingApplicationShouldRejectConversion() throws Exception {
        // 建立同券三个市场的正式主数据和关联关系
        setupGroup();
        // 配置本场景的普通目标池及容量
        addPool(100L, "[]", 10);
        // 通过新增入口登记本场景临时代码
        TempSecurityCodeDto temp = service.addTempSecurityCode(addReq("001.IB"));
        // 建立转换前真实的在池状态
        addActive("001.IB", 100L);
        // 建立需要保留审批进度的原申请
        addPending("FORMAL.SH", 100L, "调入", "00");
        // 正式证券已有日志时提前拒绝，全部原业务记录保持不变。
        assertFormalHistoryRejected(temp.getId());
    }

    /** 非信用债池的正式代码申请同样阻断转正，不修改原独立流程。 */
    @Test
    public void nonCreditPendingApplicationShouldRejectConversion() throws Exception {
        // 建立同券正式代码组
        setupGroup();
        // 配置本次转换目标池
        addPool(100L, "[]", 10);
        // 另一个观察池不属于信用债大库
        addPool(101L, "[]", 10);
        jdbc.update("UPDATE ip_investment_pool SET pool_type='observe' WHERE id=101");
        // 登记临时代码
        TempSecurityCodeDto temp = service.addTempSecurityCode(addReq("001.IB"));
        // 建立原在池状态
        addActive("001.IB", 100L);
        // 创建另一池的独立申请，保留其原主键和流程
        IpAdjustLogBo independent = addPending("FORMAL.SH", 101L, "调入", "00");
        jdbc.update("UPDATE ip_adjust_log SET pool_type='observe' WHERE id=?", independent.getId());
        // 正式证券已有日志时提前拒绝，全部原业务记录保持不变。
        assertFormalHistoryRejected(temp.getId());
    }

    /** 正式证券在无关池有操作日志时，也必须提前拒绝转正。 */
    @Test
    public void unrelatedPoolAdjustHistoryShouldRejectConversion() throws Exception {
        // 建立同券正式代码组
        setupGroup();
        // 本次转换只涉及P
        addPool(100L, "[]", 10);
        // 无关Q不配置与P的池关系
        addPool(101L, "[]", 10);
        // 登记临时代码
        TempSecurityCodeDto temp = service.addTempSecurityCode(addReq("001.IB"));
        // 建立P中的T状态
        addActive("001.IB", 100L);
        // 无关Q的残缺数据留待单独治理
        addActive("FORMAL.IB", 101L);
        // 正式证券已有日志时提前拒绝，全部原业务记录保持不变。
        assertFormalHistoryRejected(temp.getId());
    }

    /** 后续代码的真实数据库写入失败时，主状态和之前已写的日志全部回滚。 */
    @Test
    public void laterMemberWriteFailureShouldRollbackAllBusinessData() throws Exception {
        // 建立同券三个市场的正式主数据和关联关系
        setupGroup();
        // 配置本场景的普通目标池及容量
        addPool(100L, "[]", 10);
        // 通过新增入口登记本场景临时代码
        TempSecurityCodeDto temp = service.addTempSecurityCode(addReq("001.IB"));
        // 建立转换前真实的在池状态
        addActive("001.IB", 100L);
        jdbc.execute("ALTER TABLE ip_adjust_security_snapshot ADD CONSTRAINT fail_later_member CHECK (wind_code <> 'FORMAL.SZ')");
        // 通过转正入口提交选中的正式代码
        assertThatThrownBy(() -> service.editTempSecurityCodeToUpdated(operation(temp.getId(), "FORMAL.IB")))
                .isInstanceOf(RuntimeException.class);
        assertThat(mapper.queryTempSecurityCodeById(temp.getId()).getStatus()).isEqualTo("temporary");
        // 核对数据库中的实际在池代码集合
        assertThat(activeCodes(100L)).containsExactly("001.IB");
        // 核对实际写入数量，避免重复记账或部分落地
        assertThat(count("SELECT COUNT(*) FROM ip_adjust_log")).isEqualTo(1);
        // 核对实际写入数量，避免重复记账或部分落地
        assertThat(count("SELECT COUNT(*) FROM ip_adjust_security_snapshot")).isZero();
        // 核对实际写入数量，避免重复记账或部分落地
        assertThat(count("SELECT COUNT(*) FROM rrs_temp_security_code_update_log")).isZero();
        assertThat(jdbc.queryForObject("SELECT security_status FROM rrs_securityinfo WHERE wind_code='001.IB'", String.class))
                .isEqualTo("L");
    }

    /** 定时入口同样整组转正，自动新增的日志不填写调整建议。 */
    @Test
    public void jobShouldConvertAllMarketsAndKeepSource() throws Exception {
        // 建立同券三个市场的正式主数据和关联关系
        setupGroup();
        // 配置本场景的普通目标池及容量
        addPool(100L, "[]", 10);
        // 通过新增入口登记本场景临时代码
        TempSecurityCodeDto temp = service.addTempSecurityCode(addReq("001.IB"));
        // 建立转换前真实的在池状态
        addActive("001.IB", 100L);
        jdbc.update("UPDATE rrs_temp_security_code SET security_code='FORMAL.IB' WHERE id=?", temp.getId());
        service.editTempSecurityCodeToUpdatedByJob(temp.getId());
        // 核对数据库中的实际在池代码集合
        assertThat(activeCodes(100L)).hasSize(3);
        // 核对实际写入数量，避免重复记账或部分落地
        assertThat(count("SELECT COUNT(*) FROM ip_adjust_log WHERE adjust_reason LIKE '%代码%' AND adjust_advice IS NOT NULL"))
                .isZero();
        assertThat(count("SELECT COUNT(*) FROM ip_adjust_log WHERE adjust_reason LIKE '【任务名称：债券临时代码替换（ip_pool_status、ip_pool_status_crmw）（仅债券）】%'"))
                .isEqualTo(4);
        assertThat(mapper.queryTempSecurityCodeById(temp.getId()).getOprtSource()).isEqualTo("job");
        // 核对实际写入数量，避免重复记账或部分落地
        assertThat(count("SELECT COUNT(*) FROM rrs_temp_security_code_update_log"))
                .isEqualTo(5);
        // 定时转正与人工转正采用相同的逐市场日志口径。
        assertConversionAudit(temp.getId(), "001.IB", "FORMAL.IB");
        assertFormalGroupAudits(3);
    }

    /** 转正检查硬限制关系，不能因补齐其他市场而形成双池。 */
    @Test
    public void poolRelationConflictShouldRejectConversion() throws Exception {
        // 建立同券三个市场的正式主数据和关联关系
        setupGroup();
        // 配置本场景的普通目标池及容量
        addPool(100L, "[]", 10);
        // 配置本场景的普通目标池及容量
        addPool(101L, "[]", 10);
        // 通过新增入口登记本场景临时代码
        TempSecurityCodeDto temp = service.addTempSecurityCode(addReq("001.IB"));
        // 建立转换前真实的在池状态
        addActive("001.IB", 100L);
        // 建立转换前真实的在池状态
        addActive("001.IB", 101L);
        jdbc.update("INSERT INTO ip_pool_relation(pool_id,relation_type,relation_pool_id,is_deleted) VALUES(100,'in_mutex',101,0)");
        // 通过转正入口提交选中的正式代码
        assertThatThrownBy(() -> service.editTempSecurityCodeToUpdated(operation(temp.getId(), "FORMAL.IB")))
                .hasMessageContaining("池关系冲突");
        // 核对数据库中的实际在池代码集合
        assertThat(activeCodes(100L)).containsExactly("001.IB");
        // 核对数据库中的实际在池代码集合
        assertThat(activeCodes(101L)).containsExactly("001.IB");
    }

    /** 临时码申请调入五级库，正式组在一级库已有日志时拒绝，保留原申请及步骤。 */
    @Test
    public void pendingInboundShouldRejectFormalMutexHistory() throws Exception {
        // 核对流程中申请不会被新增判断后的转换分支修改。
        assertPendingMutexHistoryRejected("00");
    }

    /** 驳回待修改的临时申请遇到正式代码已有日志时拒绝，保留原状态和审批步骤。 */
    @Test
    public void pendingModificationShouldRejectFormalMutexHistory() throws Exception {
        // 核对驳回待修改申请同样不会进入后续转换。
        assertPendingMutexHistoryRejected("11");
    }

    /** 正式证券即使不受反向入池限制影响，已有日志时仍须拒绝转正。 */
    @Test
    public void reverseInboundRestrictionShouldNotBypassFormalHistory() throws Exception {
        // 建立正式组当前在一级库、临时码申请调入五级库的场景
        setupGroup();
        addPool(100L, "[]", 10);
        addPool(101L, "[]", 10);
        TempSecurityCodeDto temp = service.addTempSecurityCode(addReq("001.IB"));
        for (String code : Arrays.asList("FORMAL.IB", "FORMAL.SH", "FORMAL.SZ")) {
            // 正式组原持仓
            addActive(code, 101L);
        }
        // 原临时代码调入申请
        addPending("001.IB", 100L, "调入", "00");
        jdbc.update("INSERT INTO ip_pool_relation(pool_id,relation_type,relation_pool_id,is_deleted) VALUES(101,'in_restrict',100,0)");
        // 正式证券已有日志时提前拒绝，全部原业务记录保持不变。
        assertFormalHistoryRejected(temp.getId());
    }

    /** 正式证券既有日志又有入池限制时，先因操作日志拒绝且不写入。 */
    @Test
    public void inboundRestrictionShouldRejectEarlierFormalHistory() throws Exception {
        // 准备受调入限制约束的正式组
        setupGroup();
        addPool(100L, "[]", 10);
        addPool(101L, "[]", 10);
        jdbc.update("UPDATE ip_investment_pool SET pool_name='五级库' WHERE id=100");
        jdbc.update("UPDATE ip_investment_pool SET pool_name='一级库' WHERE id=101");
        TempSecurityCodeDto temp = service.addTempSecurityCode(addReq("001.IB"));
        for (String code : Arrays.asList("FORMAL.IB", "FORMAL.SH", "FORMAL.SZ")) {
            // 正式组在限制池中
            addActive(code, 101L);
        }
        // 原临时申请尚未审批
        addPending("001.IB", 100L, "调入", "00");
        jdbc.update("INSERT INTO ip_pool_relation(pool_id,relation_type,relation_pool_id,is_deleted) VALUES(100,'in_restrict',101,0)");
        // 正式证券已有日志时提前拒绝，全部原业务记录保持不变。
        assertFormalHistoryRejected(temp.getId());
    }

    /** 原批次已有正式代码调出申请时，前置检查拒绝且不改原批次。 */
    @Test
    public void existingPendingMutexOutShouldRejectFormalHistory() throws Exception {
        // T与正式组均在原池，原审批已经包含转池的出入两项
        setupGroup();
        addPool(100L, "[]", 10);
        addPool(101L, "[]", 10);
        TempSecurityCodeDto temp = service.addTempSecurityCode(addReq("001.IB"));
        // T原持仓需要清理
        addActive("001.IB", 101L);
        for (String code : Arrays.asList("FORMAL.IB", "FORMAL.SH", "FORMAL.SZ")) {
            // 正式组已在原池
            addActive(code, 101L);
        }
        // 同一原批次的调入和配套调出
        addPending("001.IB", 100L, "调入", "00");
        addPending("001.IB", 101L, "调出", "00");
        jdbc.update("INSERT INTO ip_pool_relation(pool_id,relation_type,relation_pool_id,is_deleted) VALUES(100,'in_mutex',101,0)");
        // 正式证券已有日志时提前拒绝，全部原业务记录保持不变。
        assertFormalHistoryRejected(temp.getId());
    }

    /** 正式证券在互斥池已有操作日志时，不执行临时调出或互斥调出。 */
    @Test
    public void activeConversionShouldRejectFormalMutexPoolHistory() throws Exception {
        // 当前状态转换不创建新的审批申请
        setupGroup();
        addPool(100L, "[]", 10);
        addPool(101L, "[]", 10);
        TempSecurityCodeDto temp = service.addTempSecurityCode(addReq("001.IB"));
        // T在目标池
        addActive("001.IB", 100L);
        for (String code : Arrays.asList("FORMAL.IB", "FORMAL.SH", "FORMAL.SZ")) {
            // 正式组在互斥原池
            addActive(code, 101L);
        }
        jdbc.update("UPDATE ip_pool_status SET target_pool_name='一级库' WHERE target_pool_id=101");
        jdbc.update("INSERT INTO ip_pool_relation(pool_id,relation_type,relation_pool_id,is_deleted) VALUES(100,'in_mutex',101,0)");
        jdbc.update("INSERT INTO ip_pool_relation(pool_id,relation_type,relation_pool_id,is_deleted) VALUES(100,'source',101,0)");
        // 正式证券已有日志时提前拒绝，全部原业务记录保持不变。
        assertFormalHistoryRejected(temp.getId());
    }

    /** 正式证券既有调库历史又有互斥调出限制时，先因日志拒绝，保留全部原数据。 */
    @Test
    public void mutexOutRestrictionShouldRejectEarlierFormalHistory() throws Exception {
        // 原持仓在Q和R，P调入要出Q，但Q配置在R时不可调出
        setupGroup();
        addPool(100L, "[]", 10);
        addPool(101L, "[]", 10);
        addPool(102L, "[]", 10);
        TempSecurityCodeDto temp = service.addTempSecurityCode(addReq("001.IB"));
        for (String code : Arrays.asList("FORMAL.IB", "FORMAL.SH", "FORMAL.SZ")) {
            // 正式组在两个相关池中
            addActive(code, 101L);
            addActive(code, 102L);
        }
        // 原调入审批尚未结束
        addPending("001.IB", 100L, "调入", "00");
        jdbc.update("INSERT INTO ip_pool_relation(pool_id,relation_type,relation_pool_id,is_deleted) VALUES(100,'in_mutex',101,0)");
        jdbc.update("INSERT INTO ip_pool_relation(pool_id,relation_type,relation_pool_id,is_deleted) VALUES(101,'out_restrict',102,0)");
        // 正式证券已有日志时提前拒绝，全部原业务记录保持不变。
        assertFormalHistoryRejected(temp.getId());
    }

    /** 正式代码所在池与实际互斥调出无关时，其操作日志仍阻断转正。 */
    @Test
    public void unusedMutexPoolRelationsShouldNotBypassFormalHistory() throws Exception {
        // Q没有正式组持仓，不会生成互斥调出，R的存量异常与本次转换无关
        setupGroup();
        addPool(100L, "[]", 10);
        addPool(101L, "[]", 10);
        addPool(102L, "[]", 10);
        TempSecurityCodeDto temp = service.addTempSecurityCode(addReq("001.IB"));
        // 下游无关池仅有单个市场的历史异常记录
        addActive("FORMAL.IB", 102L);
        // T只申请调入P
        addPending("001.IB", 100L, "调入", "00");
        jdbc.update("INSERT INTO ip_pool_relation(pool_id,relation_type,relation_pool_id,is_deleted) VALUES(100,'in_mutex',101,0)");
        jdbc.update("INSERT INTO ip_pool_relation(pool_id,relation_type,relation_pool_id,is_deleted) VALUES(101,'out_restrict',102,0)");
        // 正式证券已有日志时提前拒绝，全部原业务记录保持不变。
        assertFormalHistoryRejected(temp.getId());
    }

    /** 新增互斥调出写入中途失败时，原申请、快照、登记与所有持仓统一回滚。 */
    @Test
    public void pendingMutexOutFailureShouldRollbackConversion() throws Exception {
        // 使用真实数据库约束注入最后一个市场的写入失败
        setupGroup();
        addPool(100L, "[]", 10);
        addPool(101L, "[]", 10);
        TempSecurityCodeDto temp = service.addTempSecurityCode(addReq("001.IB"));
        for (String code : Arrays.asList("FORMAL.IB", "FORMAL.SH", "FORMAL.SZ")) {
            // 原持仓不能被流程中的转换提前改变
            addActive(code, 101L);
        }
        // 原申请换码后写配套项时失败
        IpAdjustLogBo original = addPending("001.IB", 100L, "调入", "00");
        jdbc.update("INSERT INTO ip_pool_relation(pool_id,relation_type,relation_pool_id,is_deleted) VALUES(100,'in_mutex',101,0)");
        jdbc.execute("ALTER TABLE ip_adjust_log ADD CONSTRAINT fail_mutex_out CHECK"
                + " (security_code <> 'FORMAL.SZ' OR adjust_mode <> '调出')");
        // 整次转正回滚，保留原审批供重试
        assertThatThrownBy(() -> service.editTempSecurityCodeToUpdated(operation(temp.getId(), "FORMAL.IB")))
                .isInstanceOf(RuntimeException.class);
        assertThat(jdbc.queryForObject("SELECT security_code FROM ip_adjust_log WHERE id=?", String.class, original.getId()))
                .isEqualTo("001.IB");
        assertThat(count("SELECT COUNT(*) FROM ip_adjust_log")).isEqualTo(4);
        assertThat(count("SELECT COUNT(*) FROM ip_adjust_security_snapshot")).isZero();
        assertThat(count("SELECT COUNT(*) FROM rrs_temp_security_code_update_log")).isZero();
        assertThat(activeCodes(101L)).hasSize(3);
        assertThat(mapper.queryTempSecurityCodeById(temp.getId()).getStatus()).isEqualTo("temporary");
    }

    /** CRMW 同一凭证下，流程中调入补全部市场的互斥调出，不影响其他凭证。 */
    @Test
    public void crmwPendingInboundShouldAppendMutexOutForSameCredential() throws Exception {
        // K凭证从原池转入目标池，L凭证原持仓与本次无关
        TempSecurityCodeDto temp = prepareCrmwMutexInbound();
        // 转正沿用原 CRMW 审批
        service.editTempSecurityCodeToUpdated(operation(temp.getId(), "FORMAL.IB"));
        List<IpAdjustLogBo> logs = adjustMapper.queryAdjustLogListForAudit(null, "CRMW_MUTEX");
        assertThat(logs).hasSize(6);
        assertThat(count("SELECT COUNT(*) FROM ip_adjust_log WHERE adjust_batch_no='CRMW_MUTEX' AND crmw_scode='K.IB'"))
                .isEqualTo(6);
        assertThat(logs).extracting("flowId").containsOnly(23L);
        assertThat(logs).extracting("adjusterId").containsOnly("1");
        assertThat(logs).extracting("auditStatus").containsOnly("00");
        assertThat(count("SELECT COUNT(*) FROM ip_adjust_log WHERE adjust_batch_no='CRMW_MUTEX'"
                + " AND target_pool_id=201 AND adjust_mode='调出'")).isEqualTo(3);
        assertThat(count("SELECT COUNT(*) FROM ip_pool_status_crmw WHERE target_pool_id=201 AND is_deleted=0"))
                .isEqualTo(6);
        assertThat(count("SELECT COUNT(*) FROM ip_pool_status_crmw WHERE target_pool_id=200 AND is_deleted=0")).isZero();
        assertThat(count("SELECT COUNT(*) FROM ip_adjust_security_snapshot_crmw WHERE crmw_scode='K.IB'"
                + " AND issuer_analysis='互斥转池原分析' AND wind_code='001.IB'")).isEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM ip_adjust_security_snapshot_crmw WHERE crmw_scode='K.IB'"
                + " AND wind_code LIKE 'FORMAL.%' AND issuer_analysis IS NULL")).isEqualTo(6);
        assertThat(count("SELECT COUNT(*) FROM ip_adjust_step")).isZero();
        assertThat(jdbc.queryForList("SELECT adjust_reason FROM ip_adjust_log WHERE adjust_batch_no='CRMW_MUTEX'"
                + " AND adjust_mode='调出'", String.class))
                .hasSize(3).allSatisfy(reason -> assertThat(reason)
                        .contains("调入池：CRMW目标池", "互斥配套调出池：CRMW原池")
                        .doesNotContain("调入池：200", "互斥配套调出池：201"));
    }

    /** CRMW 互斥配套池存在正式代码独立申请时，前置检查拒绝且不写入。 */
    @Test
    public void crmwMutexPoolIndependentPendingShouldRejectConversion() throws Exception {
        // 原申请本来只涉及目标池，转正后新增配套调出池也需要检查流程冲突
        TempSecurityCodeDto temp = prepareCrmwMutexInbound();
        // 正式代码在新增配套调出池另有独立申请
        IpAdjustLogBo independent = baseLog("FORMAL.IB", 201L);
        independent.setPoolType("crmw");
        independent.setCrmwScode("K.IB");
        independent.setCrmwStype("crmw");
        independent.setAuditStatus("00");
        independent.setAdjustMode("调出");
        independent.setAdjustBatchNo("INDEPENDENT");
        adjustMapper.addAdjustLog(independent);
        // 正式证券已有日志时提前拒绝，全部原业务记录保持不变。
        assertFormalHistoryRejected(temp.getId());
    }

    /** 定时转正补互斥申请仍保留原发起人，不写调整意见。 */
    @Test
    public void jobPendingMutexOutShouldKeepApplicantAndNullAdvice() throws Exception {
        // 与人工入口使用同一组转换计划
        TempSecurityCodeDto temp = prepareCrmwMutexInbound();
        jdbc.update("UPDATE rrs_temp_security_code SET security_code='FORMAL.IB' WHERE id=?", temp.getId());
        // 定时任务执行转正
        service.editTempSecurityCodeToUpdatedByJob(temp.getId());
        assertThat(count("SELECT COUNT(*) FROM ip_adjust_log WHERE adjust_batch_no='CRMW_MUTEX'"
                + " AND adjuster_id='1' AND adjust_advice IS NULL")).isEqualTo(6);
        assertThat(mapper.queryTempSecurityCodeById(temp.getId()).getOprtSource()).isEqualTo("job");
    }

    /** CRMW 已在池转换的互斥出入同次生效，其他凭证的原持仓保持不变。 */
    @Test
    public void crmwActiveConversionShouldApplyMutexOutForSameCredential() throws Exception {
        // 正式标的在原池，临时标的在目标池
        setupGroup();
        addCrmwPool(200L, "[]");
        addCrmwPool(201L, "[]");
        TempSecurityCodeDto temp = service.addTempSecurityCode(addReq("001.IB"));
        // K凭证的临时标的当前状态
        addCrmwState("001.IB", "K.IB", 200L);
        for (String code : Arrays.asList("FORMAL.IB", "FORMAL.SH", "FORMAL.SZ")) {
            // 两个凭证分别持有原正式标的组
            addCrmwState(code, "K.IB", 201L);
            addCrmwState(code, "L.IB", 201L);
        }
        jdbc.update("INSERT INTO ip_pool_relation(pool_id,relation_type,relation_pool_id,is_deleted) VALUES(200,'in_mutex',201,0)");
        // 当前状态转正和互斥调出统一即时生效
        service.editTempSecurityCodeToUpdated(operation(temp.getId(), "FORMAL.IB"));
        assertThat(count("SELECT COUNT(*) FROM ip_pool_status_crmw WHERE crmw_scode='K.IB'"
                + " AND target_pool_id=200 AND is_deleted=0")).isEqualTo(3);
        assertThat(count("SELECT COUNT(*) FROM ip_pool_status_crmw WHERE crmw_scode='K.IB'"
                + " AND target_pool_id=201 AND is_deleted=0")).isZero();
        assertThat(count("SELECT COUNT(*) FROM ip_pool_status_crmw WHERE crmw_scode='L.IB' AND is_deleted=0")).isEqualTo(3);
        assertThat(count("SELECT COUNT(*) FROM ip_adjust_log WHERE adjuster_id='0' AND audit_status='20'"))
                .isEqualTo(7);
        assertThat(count("SELECT COUNT(*) FROM ip_adjust_security_snapshot_crmw")).isEqualTo(6);
    }

    /** 建立 CRMW 临时标的调入申请与同券正式标的的互斥原持仓。 */
    private TempSecurityCodeDto prepareCrmwMutexInbound() throws Exception {
        // 正式组与两个 CRMW 池
        setupGroup();
        addCrmwPool(200L, "[]");
        addCrmwPool(201L, "[]");
        jdbc.update("UPDATE ip_investment_pool SET pool_name='CRMW目标池' WHERE id=200");
        jdbc.update("UPDATE ip_investment_pool SET pool_name='CRMW原池' WHERE id=201");
        TempSecurityCodeDto temp = service.addTempSecurityCode(addReq("001.IB"));
        for (String code : Arrays.asList("FORMAL.IB", "FORMAL.SH", "FORMAL.SZ")) {
            // K和L凭证持仓分别处理，L不能被连带调出
            addCrmwState(code, "K.IB", 201L);
            addCrmwState(code, "L.IB", 201L);
        }
        // 原审批只包含T调入，转正前还未命中正式标的所在互斥池
        IpAdjustLogBo original = baseLog("001.IB", 200L);
        original.setPoolType("crmw");
        original.setCrmwScode("K.IB");
        original.setCrmwStype("crmw");
        original.setAuditStatus("00");
        original.setAdjustBatchNo("CRMW_MUTEX");
        original.setFlowId(23L);
        adjustMapper.addAdjustLog(original);
        AdjustSecuritySnapshotCrmwBo snapshot = new AdjustSecuritySnapshotCrmwBo();
        snapshot.setAdjustLogId(original.getId());
        snapshot.setWindCode("001.IB");
        snapshot.setCrmwScode("K.IB");
        snapshot.setCrmwStype("crmw");
        snapshot.setIssuerAnalysis("互斥转池原分析");
        snapshot.setIsDeleted(0);
        crmwMapper.addAdjustSecuritySnapshotCrmw(snapshot);
        jdbc.update("INSERT INTO ip_pool_relation(pool_id,relation_type,relation_pool_id,is_deleted) VALUES(200,'in_mutex',201,0)");
        return temp;
    }

    /** 验证正式组在互斥池已有日志时，原调入申请、步骤和业务快照保持不变。 */
    private void assertPendingMutexHistoryRejected(String status) throws Exception {
        // P代表五级库，Q代表一级库
        setupGroup();
        addPool(100L, "[]", 10);
        addPool(101L, "[]", 10);
        jdbc.update("UPDATE ip_investment_pool SET pool_name='五级库' WHERE id=100");
        jdbc.update("UPDATE ip_investment_pool SET pool_name='一级库' WHERE id=101");
        TempSecurityCodeDto temp = service.addTempSecurityCode(addReq("001.IB"));
        for (String code : Arrays.asList("FORMAL.IB", "FORMAL.SH", "FORMAL.SZ")) {
            // 正式组已经在一级库
            addActive(code, 101L);
        }
        // T只在调入五级库的流程中，不存在T的当前持仓
        IpAdjustLogBo original = addPending("001.IB", 100L, "调入", status);
        AdjustSecuritySnapshotBo snapshot = new AdjustSecuritySnapshotBo();
        snapshot.setAdjustLogId(original.getId());
        snapshot.setWindCode("001.IB");
        snapshot.setIssuerAnalysis("转池原申请分析");
        snapshot.setIsDeleted(0);
        adjustMapper.addAdjustSecuritySnapshot(snapshot);
        jdbc.update("INSERT INTO ip_adjust_step(adjust_log_id,adjust_batch_no,step_status) VALUES(?,'ORIGINAL','20')",
                original.getId());
        jdbc.update("INSERT INTO ip_pool_relation(pool_id,relation_type,relation_pool_id,is_deleted) VALUES(100,'in_mutex',101,0)");
        jdbc.update("INSERT INTO ip_pool_relation(pool_id,relation_type,relation_pool_id,is_deleted) VALUES(101,'in_mutex',100,0)");
        // 正式证券已有日志时提前拒绝，全部原业务记录保持不变。
        assertFormalHistoryRejected(temp.getId());
    }

    /** 历史已通过但不在池的记录保留原临时代码。 */
    @Test
    public void completedHistoryShouldRemainUnchanged() throws Exception {
        // 建立同券三个市场的正式主数据和关联关系
        setupGroup();
        // 通过新增入口登记本场景临时代码
        TempSecurityCodeDto temp = service.addTempSecurityCode(addReq("001.IB"));
        // 构造原业务日志的公共字段
        IpAdjustLogBo history = baseLog("001.IB", 100L);
        history.setAuditStatus("20");
        adjustMapper.addAdjustLog(history);
        // 通过转正入口提交选中的正式代码
        service.editTempSecurityCodeToUpdated(operation(temp.getId(), "FORMAL.IB"));
        assertThat(jdbc.queryForObject("SELECT security_code FROM ip_adjust_log WHERE id=?", String.class, history.getId()))
                .isEqualTo("001.IB");
        // 核对实际写入数量，避免重复记账或部分落地
        assertThat(count("SELECT COUNT(*) FROM ip_adjust_log")).isEqualTo(1);
    }

    /** 原同批转池申请仍可使用待调出池作为来源池。 */
    @Test
    public void pendingTransferShouldUseOriginalSourceAndSharedBatch() throws Exception {
        // 建立同券三个市场的正式主数据和关联关系
        setupGroup();
        // 配置本场景的普通目标池及容量
        addPool(100L, "[]", 10);
        // 配置本场景的普通目标池及容量
        addPool(101L, "[]", 10);
        // 通过新增入口登记本场景临时代码
        TempSecurityCodeDto temp = service.addTempSecurityCode(addReq("001.IB"));
        // 建立转换前真实的在池状态
        addActive("001.IB", 100L);
        // 建立需要保留审批进度的原申请
        addPending("001.IB", 100L, "调出", "00");
        // 建立需要保留审批进度的原申请
        IpAdjustLogBo inbound = addPending("001.IB", 101L, "调入", "00");
        jdbc.update("INSERT INTO ip_pool_relation(pool_id,relation_type,relation_pool_id,is_deleted) VALUES(101,'source',100,0)");
        // 通过转正入口提交选中的正式代码
        service.editTempSecurityCodeToUpdated(operation(temp.getId(), "FORMAL.IB"));
        // 核对数据库中的实际在池代码集合
        assertThat(activeCodes(100L)).hasSize(3);
        // 核对数据库中的实际在池代码集合
        assertThat(activeCodes(101L)).isEmpty();
        assertThat(adjustMapper.queryAdjustLogListForAudit(inbound.getId(), "ORIGINAL")).hasSize(6);
    }

    /** CRMW 临时标的退出，同一凭证的全部正式市场标的统一进入，调整人使用系统。 */
    @Test
    public void crmwPoolShouldConvertWholeGroupWithSystemAdjuster() throws Exception {
        // 建立同券三个市场的正式主数据和关联关系
        setupGroup();
        // 配置 CRMW 目标池，允许全部标的市场
        addCrmwPool(200L, "[]");
        // 通过新增入口登记本场景临时代码
        TempSecurityCodeDto temp = service.addTempSecurityCode(addReq("001.IB"));
        jdbc.update("INSERT INTO ip_pool_status_crmw(security_code,security_short_name,security_type,crmw_scode,crmw_mktcode,crmw_stype,"
                + "target_pool_id,target_pool_name,pool_type,adjust_type,audit_status,is_deleted)"
                + " VALUES('001.IB','临时债','mtn','K.IB','NIB','crmw',200,'CRMW池','crmw','手工调整','20',0)");
        // 通过转正入口提交选中的正式代码
        service.editTempSecurityCodeToUpdated(operation(temp.getId(), "FORMAL.IB"));
        assertThat(jdbc.queryForList("SELECT security_code FROM ip_pool_status_crmw WHERE is_deleted=0", String.class))
                .containsExactlyInAnyOrder("FORMAL.IB", "FORMAL.SH", "FORMAL.SZ");
        assertThat(jdbc.queryForList("SELECT crmw_scode FROM ip_pool_status_crmw WHERE is_deleted=0", String.class))
                .containsOnly("K.IB");
        // 核对实际写入数量，避免重复记账或部分落地
        assertThat(count("SELECT COUNT(*) FROM ip_pool_status")).isZero();
        // 核对实际写入数量，避免重复记账或部分落地
        assertThat(count("SELECT COUNT(*) FROM ip_adjust_log")).isEqualTo(4);
        assertThat(count("SELECT COUNT(*) FROM ip_adjust_log WHERE adjuster_id='0' AND adjuster_name='系统'"))
                .isEqualTo(4);
        assertThat(count("SELECT COUNT(*) FROM ip_pool_status_crmw WHERE is_deleted=0 AND adjuster_id='0' AND adjuster_name='系统'"))
                .isEqualTo(3);
        assertThat(count("SELECT COUNT(DISTINCT adjust_batch_no) FROM ip_adjust_log")).isEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM ip_adjust_security_snapshot_crmw")).isEqualTo(3);
        // CRMW 在池转换也保留唯一映射和逐市场调入明细。
        assertConversionAudit(temp.getId(), "001.IB", "FORMAL.IB");
        assertFormalGroupAudits(3);
    }

    /** 普通池及 CRMW 同时整组迁移，原审批保留发起人，即时记录统一使用系统调整人。 */
    @Test
    public void mixedOrdinaryAndCrmwBusinessShouldConvertInSeparateStages() throws Exception {
        // 建立普通池整组在池及原调出申请
        setupGroup();
        // 配置本次普通目标池
        addPool(100L, "[]", 10);
        // 登记待转正的临时债
        TempSecurityCodeDto temp = service.addTempSecurityCode(addReq("001.IB"));
        // 建立普通池当前状态
        addActive("001.IB", 100L);
        // 保留普通池原调出流程
        IpAdjustLogBo ordinaryPending = addPending("001.IB", 100L, "调出", "00");
        // 建立同一临时债作为 CRMW 标的的当前状态和原调出申请
        IpAdjustLogBo crmwPending = addCrmwActiveAndPending();

        // 从统一入口依次校验、转换普通池和 CRMW 业务
        service.editTempSecurityCodeToUpdated(operation(temp.getId(), "FORMAL.IB"));

        // 普通池三市场当前状态、原批次和快照均完整迁移
        assertThat(activeCodes(100L)).containsExactly("FORMAL.IB", "FORMAL.SH", "FORMAL.SZ");
        assertThat(adjustMapper.queryAdjustLogListForAudit(ordinaryPending.getId(), "ORIGINAL")).hasSize(3);
        assertThat(count("SELECT COUNT(*) FROM ip_adjust_log WHERE adjust_batch_no='ORIGINAL' AND audit_status='00'"))
                .isEqualTo(3);
        assertThat(count("SELECT COUNT(*) FROM ip_adjust_security_snapshot")).isEqualTo(6);
        // CRMW 原申请只换标的，保留凭证、批次、状态和流程
        assertThat(jdbc.queryForObject("SELECT security_code FROM ip_adjust_log WHERE id=?", String.class, crmwPending.getId()))
                .isEqualTo("FORMAL.IB");
        assertThat(count("SELECT COUNT(*) FROM ip_adjust_log WHERE adjust_batch_no='CRMW_ORIGINAL'"
                + " AND crmw_scode='K.IB' AND audit_status='00' AND flow_id=23 AND adjuster_id='1'")).isEqualTo(3);
        // CRMW 当前状态包含全部市场代码，保留原凭证
        assertThat(jdbc.queryForList("SELECT security_code FROM ip_pool_status_crmw WHERE is_deleted=0", String.class))
                .containsExactlyInAnyOrder("FORMAL.IB", "FORMAL.SH", "FORMAL.SZ");
        assertThat(jdbc.queryForList("SELECT crmw_scode FROM ip_pool_status_crmw WHERE is_deleted=0", String.class))
                .containsOnly("K.IB");
        assertThat(count("SELECT COUNT(*) FROM ip_adjust_log WHERE pool_type='crmw' AND audit_status='20'"))
                .isEqualTo(4);
        assertThat(count("SELECT COUNT(*) FROM ip_adjust_security_snapshot_crmw")).isEqualTo(6);
        assertThat(count("SELECT COUNT(*) FROM ip_adjust_log WHERE audit_status='20' AND adjust_batch_no<>'HISTORY'"
                + " AND adjuster_id='0' AND adjuster_name='系统'")).isEqualTo(8);
        assertThat(count("SELECT COUNT(*) FROM ip_pool_status WHERE is_deleted=0 AND adjuster_id='0' AND adjuster_name='系统'"))
                .isEqualTo(3);
        assertThat(count("SELECT COUNT(*) FROM ip_adjust_step")).isZero();
        assertThat(mapper.queryTempSecurityCodeById(temp.getId()).getStatus()).isEqualTo("updated");
    }

    /** CRMW 阶段失败时，之前的普通池迁移、原申请换码和转正登记均回滚。 */
    @Test
    public void crmwStageFailureShouldRollbackEarlierOrdinaryConversion() throws Exception {
        // 建立普通池和同券三个正式市场
        setupGroup();
        // 配置普通目标池
        addPool(100L, "[]", 10);
        // 登记临时债
        TempSecurityCodeDto temp = service.addTempSecurityCode(addReq("001.IB"));
        // 建立普通池当前状态
        addActive("001.IB", 100L);
        // 建立普通池待调出申请
        IpAdjustLogBo ordinaryPending = addPending("001.IB", 100L, "调出", "00");
        // 建立 CRMW 当前状态及待调出申请
        IpAdjustLogBo crmwPending = addCrmwActiveAndPending();
        AdjustSecuritySnapshotCrmwBo originalSnapshot = new AdjustSecuritySnapshotCrmwBo();
        originalSnapshot.setAdjustLogId(crmwPending.getId());
        originalSnapshot.setWindCode("001.IB");
        originalSnapshot.setCrmwScode("K.IB");
        originalSnapshot.setCrmwStype("crmw");
        originalSnapshot.setIssuerAnalysis("原CRMW申请分析");
        originalSnapshot.setIsDeleted(0);
        crmwMapper.addAdjustSecuritySnapshotCrmw(originalSnapshot);
        jdbc.execute("ALTER TABLE ip_adjust_security_snapshot_crmw ADD CONSTRAINT fail_crmw_conversion"
                + " CHECK (wind_code <> 'FORMAL.SZ')");

        // 两类当前状态迁移完成后，在 CRMW 流程中最后一个关联市场的快照写入时失败
        assertThatThrownBy(() -> service.editTempSecurityCodeToUpdated(operation(temp.getId(), "FORMAL.IB")))
                .isInstanceOf(RuntimeException.class);

        assertThat(mapper.queryTempSecurityCodeById(temp.getId()).getStatus()).isEqualTo("temporary");
        // 普通池状态和在途主项恢复为原临时码
        assertThat(activeCodes(100L)).containsExactly("001.IB");
        assertThat(jdbc.queryForObject("SELECT security_code FROM ip_adjust_log WHERE id=?", String.class, ordinaryPending.getId()))
                .isEqualTo("001.IB");
        // CRMW 已换码的在途申请和当前状态同样回滚
        assertThat(jdbc.queryForObject("SELECT security_code FROM ip_adjust_log WHERE id=?", String.class, crmwPending.getId()))
                .isEqualTo("001.IB");
        assertThat(jdbc.queryForList("SELECT security_code FROM ip_pool_status_crmw WHERE is_deleted=0", String.class))
                .containsExactly("001.IB");
        assertThat(count("SELECT COUNT(*) FROM ip_adjust_log")).isEqualTo(3);
        assertThat(count("SELECT COUNT(*) FROM ip_adjust_security_snapshot")).isZero();
        assertThat(count("SELECT COUNT(*) FROM rrs_temp_security_code_update_log")).isZero();
        assertThat(count("SELECT COUNT(*) FROM ip_adjust_security_snapshot_crmw")).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT wind_code FROM ip_adjust_security_snapshot_crmw WHERE id=?",
                String.class, originalSnapshot.getId())).isEqualTo("001.IB");
        assertThat(jdbc.queryForObject("SELECT security_status FROM rrs_securityinfo WHERE wind_code='001.IB'", String.class))
                .isEqualTo("L");
    }

    /** CRMW 调入流程中的原主项和两个关联项沿用原审批，不提前落池。 */
    @Test
    public void crmwPendingInboundShouldExpandWholeGroup() throws Exception {
        // 验证审批中的原申请及业务快照
        assertCrmwPendingInbound("00");
    }

    /** CRMW 驳回待修改申请也保留原状态并补齐多市场。 */
    @Test
    public void crmwEditableInboundShouldKeepStatusAndSnapshots() throws Exception {
        // 验证待修改申请，不能被转正自动审批
        assertCrmwPendingInbound("11");
    }

    /** 同凭证正式组已全部在池时，仅移除临时标的，不重复调入。 */
    @Test
    public void crmwExistingWholeGroupShouldOnlyRemoveTemporaryState() throws Exception {
        // 准备同券三市场及 CRMW 池
        setupGroup();
        // 配置 CRMW 目标池
        addCrmwPool(200L, "[]");
        // 登记临时债
        TempSecurityCodeDto temp = service.addTempSecurityCode(addReq("001.IB"));
        for (String code : Arrays.asList("001.IB", "FORMAL.IB", "FORMAL.SH", "FORMAL.SZ")) {
            // 同一凭证下同时存在临时标的和完整正式组
            addCrmwState(code, "K.IB", 200L);
        }
        // 转正仅清理临时标的
        service.editTempSecurityCodeToUpdated(operation(temp.getId(), "FORMAL.IB"));
        assertThat(count("SELECT COUNT(*) FROM ip_pool_status_crmw WHERE is_deleted=0")).isEqualTo(3);
        assertThat(count("SELECT COUNT(*) FROM ip_adjust_log WHERE adjust_mode='调出' AND adjuster_id='0'"))
                .isEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM ip_adjust_log WHERE adjust_mode='调入'")).isZero();
        assertThat(count("SELECT COUNT(*) FROM ip_pool_status_crmw WHERE is_deleted=0 AND adjuster_id='1'"))
                .isEqualTo(3);
    }

    /** 其他凭证已有正式代码，不得误判本凭证的正式组已经在池。 */
    @Test
    public void crmwOtherCredentialShouldNotSuppressFormalGroupEntry() throws Exception {
        // 准备正式组
        setupGroup();
        // 配置同一 CRMW 池
        addCrmwPool(200L, "[]");
        // 登记临时债
        TempSecurityCodeDto temp = service.addTempSecurityCode(addReq("001.IB"));
        // 本次凭证绑定临时标的
        addCrmwState("001.IB", "K.IB", 200L);
        // 无关凭证仅绑定其中一个正式市场，不应阻断或自动补修
        addCrmwState("FORMAL.IB", "OTHER.IB", 200L);
        // 转正本凭证
        service.editTempSecurityCodeToUpdated(operation(temp.getId(), "FORMAL.IB"));
        assertThat(count("SELECT COUNT(*) FROM ip_pool_status_crmw WHERE is_deleted=0 AND crmw_scode='K.IB'"))
                .isEqualTo(3);
        assertThat(count("SELECT COUNT(*) FROM ip_pool_status_crmw WHERE is_deleted=0 AND crmw_scode='OTHER.IB'"))
                .isEqualTo(1);
    }

    /** 同一临时标的属于两个凭证时，各凭证分别形成完整正式组。 */
    @Test
    public void crmwMultipleCredentialsShouldConvertIndependently() throws Exception {
        // 准备正式组
        setupGroup();
        // 配置共享目标池
        addCrmwPool(200L, "[]");
        // 登记临时债
        TempSecurityCodeDto temp = service.addTempSecurityCode(addReq("001.IB"));
        // 两个凭证均绑定临时标的
        addCrmwState("001.IB", "K.IB", 200L);
        // 第二个凭证必须独立生成三条正式记录
        addCrmwState("001.IB", "OTHER.IB", 200L);
        // 同次转正统一处理两个凭证
        service.editTempSecurityCodeToUpdated(operation(temp.getId(), "FORMAL.IB"));
        assertThat(count("SELECT COUNT(*) FROM ip_pool_status_crmw WHERE is_deleted=0")).isEqualTo(6);
        assertThat(count("SELECT COUNT(*) FROM ip_adjust_log WHERE adjuster_id='0' AND adjuster_name='系统'"))
                .isEqualTo(8);
        assertThat(count("SELECT COUNT(DISTINCT adjust_batch_no) FROM ip_adjust_log")).isEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM ip_adjust_security_snapshot_crmw")).isEqualTo(6);
    }

    /** 同凭证仅部分正式市场在池属于数据异常，整次转正不写入。 */
    @Test
    public void crmwPartialFormalGroupShouldRejectWithoutWrites() throws Exception {
        // 准备正式组
        setupGroup();
        // 配置目标池
        addCrmwPool(200L, "[]");
        // 登记临时债
        TempSecurityCodeDto temp = service.addTempSecurityCode(addReq("001.IB"));
        // 准备临时在池记录
        addCrmwState("001.IB", "K.IB", 200L);
        // 制造同凭证正式组部分在池的数据异常
        addCrmwState("FORMAL.IB", "K.IB", 200L);
        // 校验阶段拒绝本次转换
        assertThatThrownBy(() -> service.editTempSecurityCodeToUpdated(operation(temp.getId(), "FORMAL.IB")))
                .hasMessageContaining("未整组在池");
        assertThat(mapper.queryTempSecurityCodeById(temp.getId()).getStatus()).isEqualTo("temporary");
        assertThat(count("SELECT COUNT(*) FROM ip_adjust_log")).isZero();
        assertThat(count("SELECT COUNT(*) FROM ip_pool_status_crmw WHERE is_deleted=0")).isEqualTo(2);
    }

    /** CRMW 新进入的正式市场必须全部符合目标池配置。 */
    @Test
    public void crmwUnsupportedMemberMarketShouldRejectWholeMapping() throws Exception {
        // 准备三市场
        setupGroup();
        // 目标池只允许银行间市场
        addCrmwPool(200L, "[\"NIB\"]");
        // 登记临时债
        TempSecurityCodeDto temp = service.addTempSecurityCode(addReq("001.IB"));
        // 原临时标的已在池
        addCrmwState("001.IB", "K.IB", 200L);
        // 另外两个市场不符时整组拒绝
        assertThatThrownBy(() -> service.editTempSecurityCodeToUpdated(operation(temp.getId(), "FORMAL.IB")))
                .hasMessageContaining("市场不符合目标池");
        assertThat(count("SELECT COUNT(*) FROM ip_adjust_log")).isZero();
        assertThat(mapper.queryTempSecurityCodeById(temp.getId()).getStatus()).isEqualTo("temporary");
    }

    /** 正式关联代码在 CRMW 池已有申请时，前置日志检查拒绝并保留原审批。 */
    @Test
    public void crmwFormalPendingConflictShouldRejectConversion() throws Exception {
        // 准备正式组和临时标的原业务
        setupGroup();
        // 登记临时债
        TempSecurityCodeDto temp = service.addTempSecurityCode(addReq("001.IB"));
        // 建立本次凭证的原在池和原申请
        IpAdjustLogBo pending = addCrmwActiveAndPending();
        // 为另一正式市场构造独立流程
        IpAdjustLogBo conflict = baseLog("FORMAL.SH", 200L);
        conflict.setCrmwScode("K.IB");
        conflict.setCrmwStype("crmw");
        conflict.setPoolType("crmw");
        conflict.setAuditStatus("00");
        conflict.setAdjustBatchNo("INDEPENDENT");
        adjustMapper.addAdjustLog(conflict);
        // 正式证券已有日志时提前拒绝，全部原业务记录保持不变。
        assertFormalHistoryRejected(temp.getId());
    }

    /** CRMW 多池逐池整组转换，同次即时记录共用批次。 */
    @Test
    public void crmwMultiplePoolsShouldConvertWholeGroupsInOneBatch() throws Exception {
        // 准备正式组
        setupGroup();
        // 配置第一个池
        addCrmwPool(200L, "[]");
        // 配置第二个池
        addCrmwPool(201L, "[]");
        // 登记临时债
        TempSecurityCodeDto temp = service.addTempSecurityCode(addReq("001.IB"));
        // 同凭证临时标的同时在两个池
        addCrmwState("001.IB", "K.IB", 200L);
        // 第二池原状态
        addCrmwState("001.IB", "K.IB", 201L);
        // 逐池转换为正式组
        service.editTempSecurityCodeToUpdated(operation(temp.getId(), "FORMAL.IB"));
        assertThat(count("SELECT COUNT(*) FROM ip_pool_status_crmw WHERE is_deleted=0")).isEqualTo(6);
        assertThat(count("SELECT COUNT(*) FROM ip_adjust_log")).isEqualTo(8);
        assertThat(count("SELECT COUNT(DISTINCT adjust_batch_no) FROM ip_adjust_log")).isEqualTo(1);
    }

    /** 定时任务同样扩展 CRMW 标的全部市场，系统调整人和 job 来源正确。 */
    @Test
    public void crmwJobShouldConvertWholeGroupWithSystemAdjuster() throws Exception {
        // 准备正式组
        setupGroup();
        // 配置 CRMW 池
        addCrmwPool(200L, "[]");
        // 登记临时债
        TempSecurityCodeDto temp = service.addTempSecurityCode(addReq("001.IB"));
        // 建立临时标的在池状态
        addCrmwState("001.IB", "K.IB", 200L);
        jdbc.update("UPDATE rrs_temp_security_code SET security_code='FORMAL.IB' WHERE id=?", temp.getId());
        service.editTempSecurityCodeToUpdatedByJob(temp.getId());
        assertThat(count("SELECT COUNT(*) FROM ip_pool_status_crmw WHERE is_deleted=0")).isEqualTo(3);
        assertThat(count("SELECT COUNT(*) FROM ip_adjust_log WHERE adjuster_id='0' AND adjuster_name='系统' AND adjust_advice IS NULL"))
                .isEqualTo(4);
        assertThat(mapper.queryTempSecurityCodeById(temp.getId()).getOprtSource()).isEqualTo("job");
    }

    /** 单市场 CRMW 标的仍生成一条临时调出和一条正式调入。 */
    @Test
    public void crmwSingleMarketShouldStillConvertOneFormalCode() throws Exception {
        // 仅保留默认的银行间正式证券，不建立其他市场
        addCrmwPool(200L, "[]");
        // 登记临时债
        TempSecurityCodeDto temp = service.addTempSecurityCode(addReq("001.IB"));
        // 原临时标的在池
        addCrmwState("001.IB", "K.IB", 200L);
        // 单市场转正
        service.editTempSecurityCodeToUpdated(operation(temp.getId(), "FORMAL.IB"));
        assertThat(count("SELECT COUNT(*) FROM ip_adjust_log")).isEqualTo(2);
        assertThat(count("SELECT COUNT(*) FROM ip_pool_status_crmw WHERE is_deleted=0")).isEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM ip_adjust_security_snapshot_crmw")).isEqualTo(1);
    }

    /** 检查 CRMW 两种流程中状态的同批申请、原发起人和业务快照。 */
    private void assertCrmwPendingInbound(String status) throws Exception {
        // 准备正式组
        setupGroup();
        // 设置正式主档与临时填写值不同的数据，验证空值、非空值及多市场差异
        seedFormalSnapshotFields();
        // 配置目标池
        addCrmwPool(200L, "[]");
        // 登记临时债
        TempSecurityCodeDto temp = service.addTempSecurityCode(addReq("001.IB"));
        // 构造原申请
        IpAdjustLogBo original = baseLog("001.IB", 200L);
        original.setPoolType("crmw");
        original.setCrmwScode("K.IB");
        original.setCrmwStype("crmw");
        original.setAuditStatus(status);
        original.setAdjustBatchNo("CRMW_PENDING");
        original.setFlowId(23L);
        adjustMapper.addAdjustLog(original);
        AdjustSecuritySnapshotCrmwBo snapshot = new AdjustSecuritySnapshotCrmwBo();
        snapshot.setAdjustLogId(original.getId());
        snapshot.setWindCode("001.IB");
        snapshot.setCrmwScode("K.IB");
        snapshot.setCrmwStype("crmw");
        snapshot.setIssuerAnalysis("原CRMW申请分析");
        snapshot.setFundUse("临时用途");
        snapshot.setMaturityDate("20310101");
        snapshot.setIsDeleted(0);
        crmwMapper.addAdjustSecuritySnapshotCrmw(snapshot);
        // 转正补其他市场，原审批不变
        service.editTempSecurityCodeToUpdated(operation(temp.getId(), "FORMAL.IB"));
        assertThat(count("SELECT COUNT(*) FROM ip_pool_status_crmw")).isZero();
        assertThat(count("SELECT COUNT(*) FROM ip_adjust_log WHERE adjust_batch_no='CRMW_PENDING' AND flow_id=23"
                + " AND adjuster_id='1' AND audit_status='" + status + "'")).isEqualTo(3);
        assertThat(count("SELECT COUNT(*) FROM ip_adjust_security_snapshot_crmw WHERE issuer_analysis='原CRMW申请分析'"
                + " AND crmw_scode='K.IB' AND wind_code LIKE 'FORMAL.%'")).isZero();
        assertThat(jdbc.queryForObject("SELECT wind_code FROM ip_adjust_security_snapshot_crmw WHERE id=?", String.class, snapshot.getId()))
                .isEqualTo("001.IB");
        assertThat(crmwMapper.querySecuritySnapshotDetailByAdjustLogId(original.getId(), "001.IB").getIssuerAnalysis())
                .isEqualTo("原CRMW申请分析");
        assertThat(crmwMapper.querySecuritySnapshotDetailByAdjustLogId(original.getId(), "FORMAL.IB").getCouponRate())
                .isEqualTo("3.5");
        assertThat(mapper.queryCrmwConversionSnapshot(original.getId()).getWindCode()).isEqualTo("FORMAL.IB");
        SecurityPoolAdjustService securityDetailService = new SecurityPoolAdjustService();
        ReflectionTestUtils.setField(securityDetailService, "securityPoolAdjustMapper", adjustMapper);
        CrmwPoolAdjustService detailService = AbsIdentityTestSupport.withIdentity(new CrmwPoolAdjustService());
        ReflectionTestUtils.setField(detailService, "crmwPoolAdjustMapper", crmwMapper);
        ReflectionTestUtils.setField(detailService, "securityMarketService", markets);
        ReflectionTestUtils.setField(detailService, "securityPoolAdjustService", securityDetailService);
        CrmwPoolAdjustReq detailReq = new CrmwPoolAdjustReq();
        detailReq.setSecurityCode("FORMAL.IB");
        assertThat(detailService.querySecurityDetail(detailReq).getCouponRate()).isEqualTo("3.5");
        assertThat(detailService.querySecurityDetail(detailReq).getDateExistsStr()).isNull();
        // 各正式代码分别使用自己的主档，原凭证信息不变
        assertFormalSnapshotFields("ip_adjust_security_snapshot_crmw");
        assertThat(count("SELECT COUNT(*) FROM ip_adjust_security_snapshot_crmw WHERE wind_code LIKE 'FORMAL.%'"
                + " AND crmw_scode='K.IB'")).isEqualTo(3);
        assertThat(count("SELECT COUNT(*) FROM ip_adjust_step")).isZero();
        // CRMW 在途申请逐市场写入明细，映射只记录一次。
        assertConversionAudit(temp.getId(), "001.IB", "FORMAL.IB");
        assertFormalGroupAudits(3);
    }

    /** 建立指定凭证和实际标的在 CRMW 池的当前状态。 */
    private void addCrmwState(String code, String credential, Long poolId) {
        jdbc.update("INSERT INTO ip_pool_status_crmw(security_code,security_short_name,security_type,crmw_scode,crmw_mktcode,crmw_stype"
                + ",target_pool_id,target_pool_name,pool_type,adjust_type,audit_status,adjuster_id,adjuster_name,is_deleted)"
                + " VALUES(?,?,'mtn',?,'NIB','crmw',?,'CRMW池','crmw','手工调整','20','1','原申请人',0)",
                code, code, credential, poolId);
    }

    /** 建立凭证 K.IB 与临时标的的 CRMW 当前记录及原审批申请。 */
    private IpAdjustLogBo addCrmwActiveAndPending() {
        // 配置本次 CRMW 目标池
        addCrmwPool(200L, "[]");
        jdbc.update("INSERT INTO ip_pool_status_crmw(security_code,security_short_name,security_type,crmw_scode,crmw_mktcode,crmw_stype,"
                + "target_pool_id,target_pool_name,pool_type,adjust_type,audit_status,is_deleted)"
                + " VALUES('001.IB','临时债','mtn','K.IB','NIB','crmw',200,'CRMW池','crmw','手工调整','20',0)");
        // 复用日志公共字段，使用独立的 CRMW 原批次和流程
        IpAdjustLogBo pending = baseLog("001.IB", 200L);
        pending.setPoolType("crmw");
        pending.setTargetPoolName("CRMW池");
        pending.setAdjustMode("调出");
        pending.setAuditStatus("00");
        pending.setAdjustBatchNo("CRMW_ORIGINAL");
        pending.setFlowId(23L);
        pending.setCrmwScode("K.IB");
        pending.setCrmwMktcode("NIB");
        pending.setCrmwStype("crmw");
        adjustMapper.addAdjustLog(pending);
        return pending;
    }

    /** 创建 CRMW 池，不重新配置容量、报告或冻结期等调库准入条件。 */
    private void addCrmwPool(Long id, String markets) {
        jdbc.update("INSERT INTO ip_investment_pool(id,pool_name,pool_type,pool_category,status,market_codes,is_deleted)"
                + " VALUES (?,'CRMW池','crmw','bond','enabled',? FORMAT JSON,0)", id, markets);
    }

    /** ABS 在途转正时，普通池和 CRMW 的正式快照各自保留原申请主体 */
    @Test
    public void pendingAbsConversionShouldCopyChosenIssuerToFormalSnapshots() throws Exception {
        setupGroup();
        jdbc.update("INSERT INTO dict_security_type VALUES ('abs','资产支持证券','bond',0)");
        jdbc.update("UPDATE rrs_securityinfo SET security_type='abs',abs_flag=1,coupon_rate='3.5' WHERE wind_code LIKE 'FORMAL.%'");
        addPool(100L, "[]", 10);
        addCrmwPool(200L, "[]");
        TempSecurityCodeReq req = addReq("001.IB");
        req.setTempSecurityType("abs");
        Long tempId = service.addTempSecurityCode(req).getId();

        IpAdjustLogBo ordinary = addPending("001.IB", 100L, "调入", "00");
        jdbc.update("UPDATE ip_adjust_log SET security_type='abs' WHERE id=?", ordinary.getId());
        AdjustSecuritySnapshotBo temporary = new AdjustSecuritySnapshotBo();
        temporary.setAdjustLogId(ordinary.getId());
        temporary.setWindCode("001.IB");
        temporary.setSecurityType("abs");
        temporary.setAbsFlag(1);
        temporary.setIssuerCode("C10001");
        temporary.setIssuer("已选主体");
        temporary.setInnerIssuerRating("2+");
        temporary.setRatingBondissuer("AA+");
        temporary.setRatingBondissuerAgency("R1");
        temporary.setAbsOriginatorName("普通候选");
        temporary.setCompanySelector("已选主体");
        temporary.setCouponRate("1.0");
        temporary.setIsDeleted(0);
        adjustMapper.addAdjustSecuritySnapshot(temporary);

        IpAdjustLogBo crmw = baseLog("001.IB", 200L);
        crmw.setSecurityType("abs");
        crmw.setPoolType("crmw");
        crmw.setAuditStatus("11");
        crmw.setAdjustBatchNo("CRMW_PENDING");
        crmw.setCrmwScode("K.IB");
        crmw.setCrmwStype("crmw");
        adjustMapper.addAdjustLog(crmw);
        AdjustSecuritySnapshotCrmwBo crmwTemporary = new AdjustSecuritySnapshotCrmwBo();
        BeanUtils.copyProperties(temporary, crmwTemporary, "id");
        crmwTemporary.setAdjustLogId(crmw.getId());
        crmwTemporary.setCrmwScode("K.IB");
        crmwTemporary.setCrmwStype("crmw");
        crmwTemporary.setAbsOriginatorName("已选主体");
        crmwTemporary.setCompanySelector(null);
        crmwMapper.addAdjustSecuritySnapshotCrmw(crmwTemporary);

        service.editTempSecurityCodeToUpdated(operation(tempId, "FORMAL.IB"));

        assertThat(count("SELECT COUNT(*) FROM ip_adjust_security_snapshot WHERE wind_code LIKE 'FORMAL.%'"
                + " AND abs_originator_name='普通候选' AND company_selector='已选主体'"
                + " AND issuer_code='C10001' AND issuer='已选主体' AND inner_issuer_rating='2+'"
                + " AND rating_bondissuer='AA+' AND rating_bondissuer_agency='R1' AND coupon_rate='3.5'")).isEqualTo(3);
        assertThat(count("SELECT COUNT(*) FROM ip_adjust_security_snapshot_crmw WHERE wind_code LIKE 'FORMAL.%'"
                + " AND abs_originator_name='已选主体' AND company_selector IS NULL"
                + " AND issuer_code='C10001' AND issuer='已选主体' AND inner_issuer_rating='2+'"
                + " AND rating_bondissuer='AA+' AND rating_bondissuer_agency='R1' AND coupon_rate='3.5'")).isEqualTo(3);
        assertThat(adjustMapper.querySecuritySnapshotDetailByAdjustLogId(ordinary.getId(), "001.IB").getCompanySelector())
                .isEqualTo("已选主体");
        assertThat(count("SELECT COUNT(*) FROM rrs_securityinfo WHERE wind_code LIKE 'FORMAL.%' AND issuer_code IS NULL"))
                .isEqualTo(3);

        AbsIdentityService approval = new AbsIdentityService();
        ReflectionTestUtils.setField(approval, "securityPoolAdjustMapper", adjustMapper);
        ordinary.setSecurityCode("FORMAL.IB");
        SecurityInfoBo approvalSecurity = new SecurityInfoBo();
        approval.restoreSnapshotSelection(approvalSecurity, ordinary, false);
        assertThat(approvalSecurity.getIssuerCode()).isEqualTo("C10001");
    }

    /** 已入池的临时 ABS 转正时，正式 ABS 的普通池/CRMW 快照与证券主档同步保留原已确认主体 */
    @Test
    public void activeAbsConversionShouldCopyChosenIssuerToFormalSnapshotsAndMaster() throws Exception {
        setupGroup();
        jdbc.update("INSERT INTO dict_security_type VALUES ('abs','资产支持证券','bond',0)");
        jdbc.update("UPDATE rrs_securityinfo SET security_type='abs',abs_flag=1,coupon_rate='3.5' WHERE wind_code LIKE 'FORMAL.%'");
        addPool(100L, "[]", 10);
        addCrmwPool(200L, "[]");
        TempSecurityCodeReq req = addReq("001.IB");
        req.setTempSecurityType("abs");
        Long tempId = service.addTempSecurityCode(req).getId();

        IpAdjustLogBo ordinary = addPending("001.IB", 100L, "调入", "20");
        jdbc.update("UPDATE ip_adjust_log SET security_type='abs' WHERE id=?", ordinary.getId());
        jdbc.update("INSERT INTO ip_pool_status (security_code,security_short_name,security_type,adjust_type,adjust_mode,"
                        + "adjust_batch_no,adjust_log_id,target_pool_id,target_pool_name,pool_type,audit_status,is_deleted)"
                        + " VALUES ('001.IB','临时债','abs','手工调整','调入',?,?,100,'普通池','credit_bond','20',0)",
                ordinary.getAdjustBatchNo(), ordinary.getId());
        AdjustSecuritySnapshotBo temporary = new AdjustSecuritySnapshotBo();
        temporary.setAdjustLogId(ordinary.getId());
        temporary.setWindCode("001.IB");
        temporary.setSecurityType("abs");
        temporary.setAbsFlag(1);
        temporary.setIssuerCode("C10001");
        temporary.setIssuer("已确认主体");
        temporary.setInnerIssuerRating("2+");
        temporary.setRatingBondissuer("AA+");
        temporary.setRatingBondissuerAgency("R1");
        temporary.setAbsOriginatorName("普通候选");
        temporary.setCompanySelector("已确认主体");
        temporary.setCouponRate("1.0");
        temporary.setIsDeleted(0);
        adjustMapper.addAdjustSecuritySnapshot(temporary);

        IpAdjustLogBo crmw = baseLog("001.IB", 200L);
        crmw.setSecurityType("abs");
        crmw.setPoolType("crmw");
        crmw.setAuditStatus("20");
        crmw.setAdjustBatchNo("CRMW_ACTIVE");
        crmw.setCrmwScode("K.IB");
        crmw.setCrmwStype("crmw");
        adjustMapper.addAdjustLog(crmw);
        jdbc.update("INSERT INTO ip_pool_status_crmw (security_code,security_short_name,security_type,crmw_scode,crmw_stype,"
                        + "adjust_type,adjust_mode,adjust_batch_no,adjust_log_id,target_pool_id,target_pool_name,pool_type,audit_status,is_deleted)"
                        + " VALUES ('001.IB','临时债','abs','K.IB','crmw','手工调整','调入','CRMW_ACTIVE',?,200,'CRMW池','crmw','20',0)",
                crmw.getId());
        AdjustSecuritySnapshotCrmwBo crmwTemporary = new AdjustSecuritySnapshotCrmwBo();
        BeanUtils.copyProperties(temporary, crmwTemporary, "id");
        crmwTemporary.setAdjustLogId(crmw.getId());
        crmwTemporary.setCrmwScode("K.IB");
        crmwTemporary.setCrmwStype("crmw");
        crmwTemporary.setAbsOriginatorName("已确认主体");
        crmwTemporary.setCompanySelector(null);
        crmwMapper.addAdjustSecuritySnapshotCrmw(crmwTemporary);

        service.editTempSecurityCodeToUpdated(operation(tempId, "FORMAL.IB"));

        assertThat(count("SELECT COUNT(*) FROM ip_adjust_security_snapshot WHERE wind_code LIKE 'FORMAL.%'"
                + " AND abs_originator_name='普通候选' AND company_selector='已确认主体'"
                + " AND issuer_code='C10001' AND issuer='已确认主体' AND inner_issuer_rating='2+'"
                + " AND rating_bondissuer='AA+' AND rating_bondissuer_agency='R1' AND coupon_rate='3.5'")).isEqualTo(3);
        assertThat(count("SELECT COUNT(*) FROM ip_adjust_security_snapshot_crmw WHERE wind_code LIKE 'FORMAL.%'"
                + " AND abs_originator_name='已确认主体' AND company_selector IS NULL"
                + " AND issuer_code='C10001' AND issuer='已确认主体' AND inner_issuer_rating='2+'"
                + " AND rating_bondissuer='AA+' AND rating_bondissuer_agency='R1' AND coupon_rate='3.5'")).isEqualTo(3);
        assertThat(count("SELECT COUNT(*) FROM rrs_securityinfo WHERE wind_code LIKE 'FORMAL.%'"
                + " AND issuer_code='C10001' AND issuer='已确认主体' AND inner_issuer_rating='2+'"
                + " AND rating_bondissuer='AA+' AND rating_bondissuer_agency='R1'")).isEqualTo(3);
    }

    /** 核对两类在途状态均逐码保存快照并沿用原批次。 */
    private void assertPendingInbound(String status) throws Exception {
        // 建立尚未落池的原申请及用户已填写的业务快照
        setupGroup();
        // 正式券的利率、到期日和分析不应被临时快照中的空值或旧值覆盖
        seedFormalSnapshotFields();
        // 配置本场景的普通目标池及容量
        addPool(100L, "[]", 10);
        // 通过新增入口登记本场景临时代码
        TempSecurityCodeDto temp = service.addTempSecurityCode(addReq("001.IB"));
        // 建立需要保留审批进度的原申请
        IpAdjustLogBo original = addPending("001.IB", 100L, "调入", status);
        AdjustSecuritySnapshotBo snapshot = new AdjustSecuritySnapshotBo();
        snapshot.setAdjustLogId(original.getId());
        snapshot.setWindCode("001.IB");
        snapshot.setIssuerAnalysis("原申请填写的分析");
        snapshot.setFundUse("临时用途");
        snapshot.setMaturityDate("20310101");
        snapshot.setIsDeleted(0);
        adjustMapper.addAdjustSecuritySnapshot(snapshot);
        // 通过转正入口提交选中的正式代码
        service.editTempSecurityCodeToUpdated(operation(temp.getId(), "FORMAL.IB"));
        // 核对实际写入数量，避免重复记账或部分落地
        assertThat(count("SELECT COUNT(*) FROM ip_pool_status")).isZero();
        // 核对实际写入数量，避免重复记账或部分落地
        assertThat(count("SELECT COUNT(*) FROM ip_adjust_step")).isZero();
        assertThat(adjustMapper.queryAdjustLogListForAudit(original.getId(), "ORIGINAL")).hasSize(3);
        // 核对实际写入数量，避免重复记账或部分落地
        assertThat(count("SELECT COUNT(*) FROM ip_adjust_log WHERE adjust_batch_no='ORIGINAL' AND audit_status='" + status + "'"))
                .isEqualTo(3);
        // 核对实际写入数量，避免重复记账或部分落地
        assertThat(count("SELECT COUNT(*) FROM ip_adjust_security_snapshot WHERE issuer_analysis='原申请填写的分析' AND wind_code LIKE 'FORMAL.%'"))
                .isZero();
        assertThat(jdbc.queryForObject("SELECT wind_code FROM ip_adjust_security_snapshot WHERE id=?", String.class, snapshot.getId()))
                .isEqualTo("001.IB");
        assertThat(adjustMapper.querySecuritySnapshotDetailByAdjustLogId(original.getId(), "001.IB").getIssuerAnalysis())
                .isEqualTo("原申请填写的分析");
        assertThat(adjustMapper.querySecuritySnapshotDetailByAdjustLogId(original.getId(), "FORMAL.IB").getCouponRate())
                .isEqualTo("3.5");
        assertThat(mapper.queryConversionSnapshot(original.getId()).getWindCode()).isEqualTo("FORMAL.IB");
        // 各市场快照均来自对应正式主档，原临时快照仍可按代码查询
        assertFormalSnapshotFields("ip_adjust_security_snapshot");
        assertThat(adjustMapper.queryLatestSecuritySnapshotDetailByWindCode("001.IB").getIssuerAnalysis())
                .isEqualTo("原申请填写的分析");
        // 普通池两种在途状态都逐市场记账，仍沿用原审批。
        assertConversionAudit(temp.getId(), "001.IB", "FORMAL.IB");
        assertFormalGroupAudits(3);
    }

    /** 人工在池信息转为正式证券时，定时入口也应使用正式主档并保留两类临时快照。 */
    @Test
    public void activeConversionShouldUseFormalMasterAndKeepTemporarySnapshots() throws Exception {
        // 建立各市场有差异的正式主档及两类临时持仓
        setupGroup();
        seedFormalSnapshotFields();
        addPool(100L, "[]", 10);
        addCrmwPool(200L, "[]");
        TempSecurityCodeDto temp = service.addTempSecurityCode(addReq("001.IB"));
        addActive("001.IB", 100L);
        Long activeLogId = jdbc.queryForObject("SELECT adjust_log_id FROM ip_pool_status WHERE security_code='001.IB'", Long.class);
        AdjustSecuritySnapshotBo temporary = new AdjustSecuritySnapshotBo();
        temporary.setAdjustLogId(activeLogId);
        temporary.setWindCode("001.IB");
        temporary.setIssuerAnalysis("临时在池分析");
        temporary.setCouponRate("1.0");
        temporary.setIsDeleted(0);
        adjustMapper.addAdjustSecuritySnapshot(temporary);
        IpAdjustLogBo crmwLog = baseLog("001.IB", 200L);
        crmwLog.setPoolType("crmw");
        crmwLog.setCrmwScode("K.IB");
        crmwLog.setCrmwStype("crmw");
        crmwLog.setAuditStatus("20");
        adjustMapper.addAdjustLog(crmwLog);
        crmwLog.setAdjustLogId(crmwLog.getId());
        crmwMapper.addPoolStatus(crmwLog);
        AdjustSecuritySnapshotCrmwBo crmwTemporary = new AdjustSecuritySnapshotCrmwBo();
        crmwTemporary.setAdjustLogId(crmwLog.getId());
        crmwTemporary.setWindCode("001.IB");
        crmwTemporary.setIssuerAnalysis("CRMW临时在池分析");
        crmwTemporary.setCouponRate("1.0");
        crmwTemporary.setIsDeleted(0);
        crmwMapper.addAdjustSecuritySnapshotCrmw(crmwTemporary);
        jdbc.update("UPDATE rrs_temp_security_code SET security_code='FORMAL.IB' WHERE id=?", temp.getId());

        service.editTempSecurityCodeToUpdatedByJob(temp.getId());

        // 新快照使用正式主档，历史临时快照内容和代码保持原样
        assertFormalSnapshotFields("ip_adjust_security_snapshot");
        assertFormalSnapshotFields("ip_adjust_security_snapshot_crmw");
        assertThat(adjustMapper.queryLatestSecuritySnapshotDetailByWindCode("001.IB").getIssuerAnalysis()).isEqualTo("临时在池分析");
        assertThat(crmwMapper.queryLatestSecuritySnapshotDetailByWindCode("001.IB").getIssuerAnalysis()).isEqualTo("CRMW临时在池分析");
        assertThat(activeCodes(100L)).containsExactly("FORMAL.IB", "FORMAL.SH", "FORMAL.SZ");
    }

    /** 转正后正常填写的新快照仍可带出，指定申请与临时代码继续读取自己的快照。 */
    @Test
    public void convertedSecurityShouldReadItsLaterSnapshotWithoutChangingOriginalApplication() throws Exception {
        // 先完成仅有在途申请的转正
        addPool(100L, "[]", 10);
        TempSecurityCodeDto temp = service.addTempSecurityCode(addReq("001.IB"));
        jdbc.update("UPDATE rrs_securityinfo SET coupon_rate='3.5' WHERE wind_code='FORMAL.IB'");
        IpAdjustLogBo original = addPending("001.IB", 100L, "调入", "00");
        AdjustSecuritySnapshotBo temporary = new AdjustSecuritySnapshotBo();
        temporary.setAdjustLogId(original.getId());
        temporary.setWindCode("001.IB");
        temporary.setCouponRate("1.0");
        temporary.setIsDeleted(0);
        adjustMapper.addAdjustSecuritySnapshot(temporary);
        service.editTempSecurityCodeToUpdated(operation(temp.getId(), "FORMAL.IB"));
        SecurityPoolAdjustService detailService = AbsIdentityTestSupport.withIdentity(new SecurityPoolAdjustService());
        ReflectionTestUtils.setField(detailService, "securityPoolAdjustMapper", adjustMapper);
        ReflectionTestUtils.setField(detailService, "securityMarketService", markets);
        SecurityPoolAdjustReq req = new SecurityPoolAdjustReq();
        req.setSecurityCode("FORMAL.IB");
        assertThat(detailService.querySecurityDetail(req).getCouponRate()).isEqualTo("3.5");
        // 模拟正式代码后续申请提交自己的业务值
        IpAdjustLogBo laterLog = baseLog("FORMAL.IB", 101L);
        laterLog.setAuditStatus("20");
        adjustMapper.addAdjustLog(laterLog);
        AdjustSecuritySnapshotBo later = new AdjustSecuritySnapshotBo();
        later.setAdjustLogId(laterLog.getId());
        later.setWindCode("FORMAL.IB");
        later.setCouponRate("4.2");
        later.setSubmitTime(new Date(System.currentTimeMillis() + 1000));
        later.setIsDeleted(0);
        adjustMapper.addAdjustSecuritySnapshot(later);

        assertThat(detailService.querySecurityDetail(req).getCouponRate()).isEqualTo("4.2");
        req.setAdjustLogId(original.getId());
        assertThat(detailService.querySecurityDetail(req).getCouponRate()).isEqualTo("3.5");
        req.setSecurityCode("001.IB");
        assertThat(detailService.querySecurityDetail(req).getCouponRate()).isEqualTo("1.0");
    }

    /** Wind 在途换码按目标主档新增两类快照，旧快照的代码和全部内容保持不变。 */
    @Test
    public void windCodeChangeShouldCreateMasterSnapshotsAndKeepOldSnapshots() {
        jdbc.update("UPDATE rrs_securityinfo SET coupon_rate='3.5',issue_amountplan=1000,maturity_date='20351231',"
                + "issuer_analysis='主档分析' WHERE wind_code='FORMAL.IB'");
        // 普通池和 CRMW 原业务值与主档不同，新代码必须使用主档值
        addPool(100L, "[]", 10);
        // 为 CRMW 标的准备独立目标池
        addCrmwPool(200L, "[]");
        // 创建普通池旧代码申请及旧快照
        IpAdjustLogBo ordinary = addPending("FORMAL.IB", 100L, "调入", "00");
        AdjustSecuritySnapshotBo snapshot = new AdjustSecuritySnapshotBo();
        snapshot.setAdjustLogId(ordinary.getId());
        snapshot.setWindCode("FORMAL.IB");
        snapshot.setCouponRate("7.0");
        snapshot.setIsDeleted(0);
        adjustMapper.addAdjustSecuritySnapshot(snapshot);
        // 创建同一证券在 CRMW 凭证下的旧申请
        IpAdjustLogBo crmw = baseLog("FORMAL.IB", 200L);
        crmw.setPoolType("crmw");
        crmw.setCrmwScode("K.IB");
        crmw.setCrmwStype("crmw");
        crmw.setAuditStatus("00");
        crmw.setAdjustBatchNo("CRMW_WIND");
        adjustMapper.addAdjustLog(crmw);
        AdjustSecuritySnapshotCrmwBo crmwSnapshot = new AdjustSecuritySnapshotCrmwBo();
        crmwSnapshot.setAdjustLogId(crmw.getId());
        crmwSnapshot.setWindCode("FORMAL.IB");
        crmwSnapshot.setCouponRate("8.0");
        crmwSnapshot.setIsDeleted(0);
        crmwMapper.addAdjustSecuritySnapshotCrmw(crmwSnapshot);
        Map<String, Object> oldSnapshot = jdbc.queryForMap("SELECT * FROM ip_adjust_security_snapshot WHERE id=?", snapshot.getId());
        Map<String, Object> oldCrmwSnapshot = jdbc.queryForMap("SELECT * FROM ip_adjust_security_snapshot_crmw WHERE id=?", crmwSnapshot.getId());
        when(markets.queryMarketCode("NEW.IB")).thenReturn("NIB");

        // 通过真实 Wind 事务入口完成换码
        assertThat(service.editWindCodeChangeByJob(windChange("SNAPSHOT", "OFFICIAL_ID", "FORMAL.IB", "NEW.IB")))
                .isEqualTo(WindCodeChangeResult.UPDATED);

        assertThat(jdbc.queryForMap("SELECT * FROM ip_adjust_security_snapshot WHERE id=?", snapshot.getId())).isEqualTo(oldSnapshot);
        assertThat(jdbc.queryForMap("SELECT * FROM ip_adjust_security_snapshot_crmw WHERE id=?", crmwSnapshot.getId())).isEqualTo(oldCrmwSnapshot);
        assertThat(adjustMapper.querySecuritySnapshotDetailByAdjustLogId(ordinary.getId(), "NEW.IB").getCouponRate()).isEqualTo("3.5");
        assertThat(adjustMapper.querySecuritySnapshotDetailByAdjustLogId(ordinary.getId(), "NEW.IB").getMaturityDate()).isEqualTo("20351231");
        assertThat(crmwMapper.querySecuritySnapshotDetailByAdjustLogId(crmw.getId(), "NEW.IB").getCouponRate()).isEqualTo("3.5");
        assertThat(crmwMapper.querySecuritySnapshotDetailByAdjustLogId(crmw.getId(), "NEW.IB").getIssuerAnalysis()).isEqualTo("主档分析");
        assertThat(mapper.queryCrmwConversionSnapshot(crmw.getId()).getCrmwScode()).isEqualTo("K.IB");
        assertThat(count("SELECT COUNT(*) FROM ip_adjust_security_snapshot")).isEqualTo(2);
        assertThat(count("SELECT COUNT(*) FROM ip_adjust_security_snapshot_crmw")).isEqualTo(2);
        // 重扫同一事件不再新增快照
        assertThat(service.editWindCodeChangeByJob(windChange("SNAPSHOT", "OFFICIAL_ID", "FORMAL.IB", "NEW.IB")))
                .isEqualTo(WindCodeChangeResult.ALREADY_COMPLETED);
        assertThat(count("SELECT COUNT(*) FROM ip_adjust_security_snapshot")).isEqualTo(2);
        assertThat(count("SELECT COUNT(*) FROM ip_adjust_security_snapshot_crmw")).isEqualTo(2);
    }

    /** Wind 处理临时来源的在途申请时，旧快照的空字段不能覆盖换码后的主档。 */
    @Test
    public void windTemporaryPendingShouldUseMasterInsteadOfEmptyOldSnapshot() throws Exception {
        // 准备临时来源主档及已由外部数据补齐的正式信息
        TempSecurityCodeDto temp = service.addTempSecurityCode(addReq("001.IB"));
        jdbc.update("UPDATE rrs_securityinfo SET sec_id='REAL_ID',coupon_rate='3.5',maturity_date='20351231' WHERE wind_code='001.IB'");
        // 建立原临时申请和字段尚未补齐的旧快照
        addPool(100L, "[]", 10);
        // 沿用原审批批次，保留真实日志 ID
        IpAdjustLogBo pending = addPending("001.IB", 100L, "调入", "00");
        AdjustSecuritySnapshotBo snapshot = new AdjustSecuritySnapshotBo();
        snapshot.setAdjustLogId(pending.getId());
        snapshot.setWindCode("001.IB");
        snapshot.setIsDeleted(0);
        adjustMapper.addAdjustSecuritySnapshot(snapshot);
        Map<String, Object> before = jdbc.queryForMap("SELECT * FROM ip_adjust_security_snapshot WHERE id=?", snapshot.getId());
        when(markets.queryMarketCode("001.IB")).thenReturn("NIB");
        when(markets.queryMarketCode("NEW.IB")).thenReturn("NIB");

        // Wind 入口也必须新增正式代码快照，不给原临时快照改码
        assertThat(service.editWindCodeChangeByJob(windChange("TEMP_SNAPSHOT", "REAL_ID", "001.IB", "NEW.IB")))
                .isEqualTo(WindCodeChangeResult.UPDATED);

        assertThat(mapper.queryTempSecurityCodeById(temp.getId()).getStatus()).isEqualTo("updated");
        assertThat(jdbc.queryForMap("SELECT * FROM ip_adjust_security_snapshot WHERE id=?", snapshot.getId())).isEqualTo(before);
        SecurityPoolAdjustService detailService = AbsIdentityTestSupport.withIdentity(new SecurityPoolAdjustService());
        ReflectionTestUtils.setField(detailService, "securityPoolAdjustMapper", adjustMapper);
        ReflectionTestUtils.setField(detailService, "securityMarketService", markets);
        SecurityPoolAdjustReq req = new SecurityPoolAdjustReq();
        req.setSecurityCode("NEW.IB");
        req.setAdjustLogId(pending.getId());
        assertThat(detailService.querySecurityDetail(req).getCouponRate()).isEqualTo("3.5");
        assertThat(detailService.querySecurityDetail(req).getMaturityDate()).isEqualTo("20351231");
        req.setAdjustLogId(null);
        assertThat(detailService.querySecurityDetail(req).getCouponRate()).isEqualTo("3.5");
        assertThat(count("SELECT COUNT(*) FROM ip_adjust_security_snapshot WHERE wind_code='001.IB'")).isEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM ip_adjust_security_snapshot WHERE wind_code='NEW.IB'")).isEqualTo(1);
    }

    /** 设置正式主档的空值、零值、非空业务信息及逐市场利率。 */
    private void seedFormalSnapshotFields() {
        jdbc.update("UPDATE rrs_securityinfo SET full_name='正式全称',issuer='正式发行人',issuer_code='FORMAL_COMP',"
                + "coupon_rate='3.5',issue_amountplan=1000,info_pledge_ratio=0,maturity_date='20351231',"
                + "issuer_analysis='正式主档分析',fund_use=NULL WHERE wind_code LIKE 'FORMAL.%'");
        jdbc.update("UPDATE rrs_securityinfo SET coupon_rate='4.1' WHERE wind_code='FORMAL.SZ'");
    }

    /** 核对两类快照均使用各正式市场主档，临时业务信息没有被复制。 */
    private void assertFormalSnapshotFields(String table) {
        assertThat(count("SELECT COUNT(*) FROM " + table + " WHERE wind_code LIKE 'FORMAL.%' AND issuer='正式发行人'"
                + " AND issuer_code='FORMAL_COMP' AND issue_amountplan=1000 AND info_pledge_ratio=0"
                + " AND maturity_date='20351231' AND issuer_analysis='正式主档分析' AND fund_use IS NULL")).isEqualTo(3);
        assertThat(jdbc.queryForObject("SELECT coupon_rate FROM " + table + " WHERE wind_code='FORMAL.SZ'", String.class))
                .isEqualTo("4.1");
        assertThat(jdbc.queryForObject("SELECT coupon_rate FROM " + table + " WHERE wind_code='FORMAL.IB'", String.class))
                .isEqualTo("3.5");
    }

    /** 建立三条独立证券主档及同券查询结果。 */
    private void setupGroup() {
        for (String suffix : Arrays.asList("SH", "SZ")) {
            jdbc.update("INSERT INTO rrs_securityinfo(wind_code,short_name,full_name,security_type,security_status,security_source)"
                    + " VALUES (?,?,'正式全称','mtn','L','official')", "FORMAL." + suffix, "正式" + suffix);
        }
        SecurityMarketDto sh = new SecurityMarketDto();
        sh.setWindCode("FORMAL.SH");
        sh.setMarketCode("SSE");
        SecurityMarketDto sz = new SecurityMarketDto();
        sz.setWindCode("FORMAL.SZ");
        sz.setMarketCode("SZSE");
        when(markets.queryRelatedMarketCodes("FORMAL.IB")).thenReturn(Arrays.asList(sh, sz));
        when(markets.queryMarketCode("FORMAL.SH")).thenReturn("SSE");
        when(markets.queryMarketCode("FORMAL.SZ")).thenReturn("SZSE");
    }

    /** 建立目标普通池，不配置报告和冻结期等新增申请条件。 */
    private void addPool(Long id, String marketCodes, int capacity) {
        jdbc.update("INSERT INTO ip_investment_pool(id,pool_name,pool_type,pool_category,status,market_codes,max_capacity,is_deleted)"
                + " VALUES (?,'测试普通池','credit_bond','bond','enabled',? FORMAT JSON,?,0)", id, marketCodes, capacity);
    }

    /** 建立原在池日志和真实池状态。 */
    private void addActive(String code, Long poolId) {
        // 复用实际 Mapper 建立已生效记录
        IpAdjustLogBo log = baseLog(code, poolId);
        log.setAuditStatus("20");
        log.setAdjustBatchNo("HISTORY");
        log.setFlowId(17L);
        adjustMapper.addAdjustLog(log);
        log.setAdjustLogId(log.getId());
        adjustMapper.addPoolStatus(log);
    }

    /** 建立原在途记录，不创建独立的新流程。 */
    private IpAdjustLogBo addPending(String code, Long poolId, String mode, String status) {
        // 沿用统一申请身份字段
        IpAdjustLogBo log = baseLog(code, poolId);
        log.setAuditStatus(status);
        log.setAdjustMode(mode);
        log.setAdjustBatchNo("ORIGINAL");
        log.setFlowId(9L);
        log.setFlowKey("originalFlow");
        adjustMapper.addAdjustLog(log);
        return log;
    }

    /** 构建可真实插入的日志公共字段。 */
    private IpAdjustLogBo baseLog(String code, Long poolId) {
        IpAdjustLogBo log = new IpAdjustLogBo();
        log.setSecurityCode(code);
        log.setSecurityShortName(code);
        log.setSecurityType("mtn");
        log.setAdjustType("手工调整");
        log.setAdjustMode("调入");
        log.setTargetPoolId(poolId);
        log.setTargetPoolName("测试普通池");
        log.setPoolType("credit_bond");
        log.setAdjusterId("1");
        log.setAdjusterName("测试人员");
        return log;
    }

    /** 验证正式代码历史拦截后，登记、主档、日志、池状态、步骤及快照全部保持原样。 */
    private void assertFormalHistoryRejected(Long tempId) {
        List<String> tables = Arrays.asList("rrs_temp_security_code", "rrs_securityinfo", "ip_adjust_log",
                "ip_pool_status", "ip_pool_status_crmw", "ip_adjust_step", "ip_adjust_security_snapshot",
                "ip_adjust_security_snapshot_crmw", "rrs_temp_security_code_update_log");
        List<List<Map<String, Object>>> before = new ArrayList<>();
        for (String table : tables) {
            before.add(jdbc.queryForList("SELECT * FROM " + table + " ORDER BY "
                    + ("rrs_securityinfo".equals(table) ? "wind_code" : "id")));
        }

        assertThatThrownBy(() -> service.editTempSecurityCodeToUpdated(operation(tempId, "FORMAL.IB")))
                .hasMessageContaining("已有调库操作记录", "FORMAL.");

        for (int index = 0; index < tables.size(); index++) {
            String table = tables.get(index);
            assertThat(jdbc.queryForList("SELECT * FROM " + table + " ORDER BY "
                    + ("rrs_securityinfo".equals(table) ? "wind_code" : "id")))
                    .as("前置拒绝后表 %s 保持不变", table).isEqualTo(before.get(index));
        }
    }

    /** 查询某池当前有效代码，验证不存在部分市场在池。 */
    private List<String> activeCodes(Long poolId) {
        return jdbc.queryForList("SELECT security_code FROM ip_pool_status WHERE target_pool_id=?"
                + " AND audit_status='20' AND is_deleted=0 ORDER BY security_code", String.class, poolId);
    }

    /** 查询隔离测试库中的实际记录数。 */
    private int count(String sql) {
        return jdbc.queryForObject(sql, Integer.class);
    }

    /** 从生产 Demo 提取指定表的完整 INSERT，保持字段和值的真实对应关系。 */
    private void executeDemoInsert(String file, String table) throws Exception {
        String sql = new String(Files.readAllBytes(Paths.get("sql", file)), StandardCharsets.UTF_8);
        Matcher insert = Pattern.compile("INSERT INTO `" + table + "`\\s*\\(.*?;", Pattern.DOTALL).matcher(sql);
        assertThat(insert.find()).as("Demo INSERT %s", table).isTrue();
        jdbc.execute(insert.group());
    }

    /** 验证转正后两类主档的 ID 及临时禁用状态。 */
    private void assertMasterIds() {
        assertThat(jdbc.queryForObject("SELECT sec_id FROM rrs_temp_security_code WHERE temp_security_code='001.IB'", String.class))
                .isEqualTo("TEMP_001.IB");
        assertThat(jdbc.queryForObject("SELECT sec_id FROM rrs_securityinfo WHERE wind_code='001.IB'", String.class))
                .isEqualTo("TEMP_001.IB");
        assertThat(jdbc.queryForObject("SELECT security_status FROM rrs_securityinfo WHERE wind_code='001.IB'", String.class))
                .isEqualTo("D");
        assertThat(jdbc.queryForObject("SELECT sec_id FROM rrs_securityinfo WHERE wind_code='FORMAL.IB'", String.class))
                .isEqualTo("OFFICIAL_ID");
    }

    /** 提取原始建表列定义，仅移除 H2 不支持的 MySQL 表选项。 */
    private void createSchema(String file) throws Exception {
        String sql = new String(Files.readAllBytes(Paths.get("sql", file)), StandardCharsets.UTF_8);
        Matcher matcher = Pattern.compile("CREATE TABLE\\s+`?\\w+`?\\s*\\(.*?\\)\\s*ENGINE\\s*=.*?;", Pattern.DOTALL)
                .matcher(sql);
        int count = 0;
        while (matcher.find()) {
            jdbc.execute(matcher.group().replaceFirst("(?s)\\)\\s*ENGINE.*$", ")"));
            count++;
        }
        assertThat(count).as("生产表结构 %s", file).isPositive();
    }

    /** 构造具有完整业务必填项的新增请求。 */
    private TempSecurityCodeReq addReq(String code) throws Exception {
        TempSecurityCodeReq req = new TempSecurityCodeReq();
        req.setTempSecurityCode(code);
        req.setTempSecurityFullName("测试临时证券全称");
        req.setTempSecurityShortName("测试临时证券");
        req.setTempSecurityMarket("NIB");
        req.setTempSecurityType("mtn");
        req.setTempCompanyCode("C10001");
        SimpleDateFormat dates = new SimpleDateFormat("yyyy-MM-dd");
        req.setTempIssueDate(dates.parse("2026-01-01"));
        req.setTempMaturityDate(dates.parse("2031-01-01"));
        return req;
    }

    /** 构造状态操作请求，临时字段及 ID 不由客户端传入。 */
    private TempSecurityCodeReq operation(Long id, String formalCode) {
        TempSecurityCodeReq req = new TempSecurityCodeReq();
        req.setId(id);
        req.setSecurityCode(formalCode);
        return req;
    }

    /** 为内存库提供生产 Mapper 使用的 MySQL 紧凑日期函数。 */
    public static String formatDate(Timestamp value, String pattern) {
        if (!"%Y%m%d".equals(pattern)) {
            throw new IllegalArgumentException("测试未支持的日期格式：" + pattern);
        }
        return value == null ? null : new SimpleDateFormat("yyyyMMdd").format(value);
    }
}
