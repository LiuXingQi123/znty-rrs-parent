package com.znty.rrs.service;

import com.znty.rrs.entity.schedule.WindCodeChangeDto;
import com.znty.rrs.mapper.WindCodeSyncMapper;
import com.znty.rrs.mapper.TempSecurityCodeMapper;
import com.znty.rrs.mapper.SecurityPoolAdjustMapper;
import com.znty.rrs.mapper.CrmwPoolAdjustMapper;
import com.znty.rrs.mapper.SecurityMarketMapper;
import com.znty.rrs.mapper.ScheduledTaskMapper;
import com.znty.rrs.schedule.ScheduledTaskResult;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSession;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.junit.Assume;
import org.junit.Before;
import org.junit.After;
import org.junit.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.mybatis.spring.transaction.SpringManagedTransactionFactory;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;

import static org.assertj.core.api.Assertions.assertThat;

/** 使用真实 DDL、Demo 和 Mapper 验证 Wind 换码样例，不连接业务数据库。 */
public class WindCodeChangeDemoDataTest {

    /** 每条测试独立的内存数据库。 */
    private DriverManagerDataSource source;
    /** Demo 数据及结果校验入口。 */
    private JdbcTemplate jdbc;
    /** 通过生产 Mapper 校验历史码市场 */
    private SecurityMarketService markets;
    /** 与 Wind 任务共用事务代理和真实 Mapper 的普通转正任务 */
    private BondTempCodeReplaceService bondReplaceTask;

    /** 创建真实列定义和日期函数，不连接业务数据库。 */
    @Before
    public void setUp() throws Exception {
        String version = System.getProperty("java.specification.version");
        int major = Integer.parseInt(version.startsWith("1.") ? version.substring(2) : version);
        Assume.assumeTrue("H2 2.3.232 需要 Java 11 以上运行时", major >= 11);
        source = new DriverManagerDataSource();
        source.setDriverClassName("org.h2.Driver");
        source.setUrl("jdbc:h2:mem:wind_change_demo_" + UUID.randomUUID()
                + ";MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_UPPER=false");
        jdbc = new JdbcTemplate(source);
        jdbc.execute("CREATE SCHEMA ais_inv_ods");
        jdbc.execute("CREATE ALIAS IF NOT EXISTS UTC_TIMESTAMP FOR '"
                + WindCodeChangeDemoDataTest.class.getName() + ".utcTimestamp'");
        jdbc.execute("CREATE ALIAS DATE_FORMAT FOR '"
                + WindCodeChangeDemoDataTest.class.getName() + ".formatDate'");
        // 模拟页面保存的扫描参数，任务通过实际 Mapper 读取。
        createTable(jdbc, "rrs_scheduled_task_schema.sql", "sys_scheduled_task", "sys_scheduled_task");
        jdbc.update("INSERT INTO sys_scheduled_task(task_code,param_json,is_deleted) VALUES(?,?,0)",
                WindCodeSyncService.TASK_CODE, "{\"scanDays\":1}");
        // 使用生产列定义，保留 ODS 的 SEC_ID 长度约束。
        createTable(jdbc, "rrs_external_import_schema.sql", "rrs_securityinfo", "rrs_securityinfo");
        // 建立真实的 Wind 身份参考表。
        createTable(jdbc, "ais_inv_ods_schema.sql", "wind_windcustomcode", "ais_inv_ods.wind_windcustomcode");
        // 建立本次补充 Demo 的事件表。
        createTable(jdbc, "ais_inv_ods_schema.sql", "wind_cbondchangewindcode", "ais_inv_ods.wind_cbondchangewindcode");
        // 四类分支使用同一份临时代码原始登记和转换历史。
        createTable(jdbc, "rrs_temp_security_code_schema.sql", "rrs_temp_security_code", "rrs_temp_security_code");
        // 保留已有转正日志，验证再次换码不会覆盖历史。
        createTable(jdbc, "rrs_temp_security_code_schema.sql", "rrs_temp_security_code_update_log", "rrs_temp_security_code_update_log");
    }

    /** 用完即释放内存库。 */
    @After
    public void tearDown() {
        if (jdbc != null) {
            jdbc.execute("SET DB_CLOSE_DELAY 0");
        }
    }

    /** 验证重复初始化、数据库日期窗口、同券最新记录及历史过滤样例。 */
    @Test
    public void demoShouldProvideUsableChangesWithinCurrentWindow() throws Exception {
        Configuration config = new Configuration(new Environment("demo", new JdbcTransactionFactory(), source));
        config.setMapUnderscoreToCamelCase(true);
        try (InputStream xml = getClass().getResourceAsStream("/mapper/WindCodeSyncMapper.xml")) {
            new XMLMapperBuilder(xml, config, "WindCodeSyncMapper.xml", config.getSqlFragments()).parse();
        }
        String from = jdbc.queryForObject("SELECT DATE_FORMAT(NOW() - INTERVAL '1' DAY, '%Y%m%d')", String.class);
        String to = jdbc.queryForObject("SELECT DATE_FORMAT(NOW(), '%Y%m%d')", String.class);
        for (int run = 0; run < 2; run++) {
            // 每次使用原始清空和 INSERT 语句，验证单表初始化不依赖额外会话变量。
            resetDemo(jdbc, "rrs_external_import_demo_data.sql", "rrs_securityinfo", "rrs_securityinfo");
            // 恢复三市场证券的原始 Wind 身份。
            resetDemo(jdbc, "ais_inv_ods_demo_data.sql", "wind_windcustomcode", "ais_inv_ods.wind_windcustomcode");
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM rrs_securityinfo s LEFT JOIN ais_inv_ods.wind_windcustomcode w"
                    + " ON w.S_INFO_WINDCODE=s.wind_code WHERE w.S_INFO_WINDCODE IS NULL", Integer.class)).isZero();
            // 原样执行日期表达式，验证重复初始化不会追加记录。
            resetDemo(jdbc, "ais_inv_ods_demo_data.sql", "wind_cbondchangewindcode", "ais_inv_ods.wind_cbondchangewindcode");
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ais_inv_ods.wind_cbondchangewindcode", Integer.class))
                    .isEqualTo(17);
            try (SqlSession session = new SqlSessionFactoryBuilder().build(config).openSession(true)) {
                WindCodeSyncMapper mapper = session.getMapper(WindCodeSyncMapper.class);
                List<WindCodeChangeDto> candidates = mapper.queryRecentWindCodeChangeList(1);
                assertThat(candidates).extracting(WindCodeChangeDto::getObjectId).containsExactlyInAnyOrder(
                        "WCH_DEMO_001", "WCH_DEMO_003", "WCH_DEMO_004", "WCH_DEMO_005", "WCH_DEMO_006",
                        "WCH_DEMO_009", "WCH_DEMO_010", "WCH_DEMO_011", "WCH_DEMO_012", "WCH_DEMO_013", "WCH_DEMO_014",
                        "WCH_DEMO_016", "WCH_DEMO_017");
                for (WindCodeChangeDto change : candidates) {
                    assertThat(change.getChangeDate()).matches("\\d{8}");
                    assertThat(change.getSecId()).hasSizeLessThanOrEqualTo(10);
                    if ("WCH_DEMO_016".equals(change.getObjectId())) {
                        assertThat(change.getSecId()).isEqualTo("S77052872");
                        assertThat(change.getOldWindCode()).isEqualTo("102684582.IB");
                        assertThat(change.getNewWindCode()).isEqualTo("q26111727.IB");
                    } else {
                        String oldCode = change.getOldWindCode();
                        int marketSeparator = oldCode.lastIndexOf('.');
                        assertThat(change.getNewWindCode()).as("%s 仅变化数字末位", change.getObjectId())
                                .matches(Pattern.quote(oldCode.substring(0, marketSeparator - 1))
                                        + "\\d" + Pattern.quote(oldCode.substring(marketSeparator)))
                                .isNotEqualTo(oldCode);
                    }
                    if ("WCH_DEMO_006".equals(change.getObjectId())) {
                        assertThat(mapper.querySecurityBySecId(change.getSecId())).isNull();
                    } else {
                        assertThat(mapper.querySecurityBySecId(change.getSecId())).isNotNull();
                    }
                }
                assertThat(candidates).extracting(WindCodeChangeDto::getChangeDate).containsOnly(to);
                assertThat(candidates).filteredOn(change -> "S9001003".equals(change.getSecId()))
                        .extracting(WindCodeChangeDto::getObjectId).containsExactly("WCH_DEMO_003");
                assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ais_inv_ods.wind_cbondchangewindcode"
                        + " WHERE SEC_ID='S9001003' AND S_INFO_WINDCODE='XYB007.IB'", Integer.class)).isEqualTo(2);
            }
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ais_inv_ods.wind_cbondchangewindcode c"
                    + " JOIN rrs_securityinfo s ON s.sec_id=c.SEC_ID"
                    + " JOIN ais_inv_ods.wind_windcustomcode w ON w.S_INFO_WINDCODE=s.wind_code"
                    + " AND w.S_INFO_ASHARECODE=c.SEC_ID"
                    + " WHERE c.OBJECT_ID BETWEEN 'WCH_DEMO_001' AND 'WCH_DEMO_005'", Integer.class)).isEqualTo(5);
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ais_inv_ods.wind_cbondchangewindcode c"
                    + " JOIN rrs_securityinfo s ON s.wind_code=c.S_INFO_NEWWINDCODE"
                    + " WHERE c.S_INFO_OLDWINDCODE != c.S_INFO_NEWWINDCODE AND c.CHANGE_DATE >= ?", Integer.class, from)).isZero();
            assertThat(jdbc.queryForObject("SELECT COUNT(*)-COUNT(DISTINCT sec_id) FROM rrs_securityinfo", Integer.class)).isZero();
        }
    }

    /** 原始 Demo 全链路执行，验证四类来源、出入池、在途和二次执行幂等。 */
    @Test
    public void demoShouldExecuteAllBranchesAndSkipCompletedEvents() throws Exception {
        // 模拟生产库对证券 SEC_ID 的唯一约束
        jdbc.execute("ALTER TABLE rrs_securityinfo ADD CONSTRAINT uq_wind_demo_sec_id UNIQUE (sec_id)");
        // 加载实际池配置、调库流水、步骤和快照结构
        createConversionTables();
        // 装载真实主档、登记和已有转换历史。
        resetDemo(jdbc, "rrs_external_import_demo_data.sql", "rrs_securityinfo", "rrs_securityinfo");
        // 登记保留创建时的临时身份，主档使用已映射的真实 SEC_ID。
        resetDemo(jdbc, "rrs_temp_security_code_demo_data.sql", "rrs_temp_security_code", "rrs_temp_security_code");
        // 原转正日志也纳入历史保护校验。
        resetDemo(jdbc, "rrs_temp_security_code_demo_data.sql", "rrs_temp_security_code_update_log", "rrs_temp_security_code_update_log");
        // 建立普通池与 CRMW 的正式配置。
        resetDemo(jdbc, "rrs_pool_init_demo_data.sql", "ip_investment_pool", "ip_investment_pool");
        // 保留现有互斥和联动关系，验证实际转换条件。
        resetDemo(jdbc, "rrs_pool_init_demo_data.sql", "ip_pool_relation", "ip_pool_relation");
        for (String table : Arrays.asList("ip_pool_status", "ip_adjust_log", "ip_adjust_step")) {
            // 装载原在池持仓、在途申请及审批步骤。
            resetDemo(jdbc, "rrs_security_pool_adjust_demo_data.sql", table, table);
        }
        // MTN001.IB 同时作为普通池证券和 CRMW 标的。
        resetDemo(jdbc, "rrs_crmw_pool_status_demo_data.sql", "ip_pool_status_crmw", "ip_pool_status_crmw");
        // 字典 Demo 使用未加反引号的表名，保留原 INSERT。
        jdbc.execute(extractStatement("rrs_dict_demo_data.sql", "INSERT INTO", "dict_security_type"));
        // 真实事件含连续换码、主档缺失及两类过滤记录。
        resetDemo(jdbc, "ais_inv_ods_demo_data.sql", "wind_cbondchangewindcode", "ais_inv_ods.wind_cbondchangewindcode");
        // 确认未调库样本初始是临时主档，且只有待转正登记
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM rrs_securityinfo WHERE wind_code='WCTMP002.IB'"
                + " AND sec_id='S9001052' AND security_source='temporary' AND security_status='L'", Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM rrs_temp_security_code WHERE id=5"
                + " AND temp_security_code='WCTMP002.IB' AND status='temporary' AND security_code IS NULL", Integer.class)).isEqualTo(1);
        // 生产 Mapper、市场查询和事务代理均参与本次执行。
        WindCodeSyncService task = createTask();
        ScheduledTaskResult first = task.execute();
        assertThat(first.isSuccess()).isTrue();
        assertThat(first.getMessage()).as(first.getDetailLog()).isEqualTo("成功 12 条，主档缺失跳过 1 条，已是新码跳过 0 条，重复跳过 0 条，失败 0 条");
        assertThat(first.getDetailLog()).contains("特别提示", "SEC_ID=S9999999").doesNotContain("[ERROR]");
        assertThat(first.getDetailLog()).contains("换码成功：SEC_ID=S9001046", "变更记录旧代码=PPN000.IB");
        assertThat(first.getAffectedCount()).isEqualTo(12);
        assertThat(jdbc.queryForList("SELECT wind_code FROM rrs_securityinfo WHERE sec_id IN ('S9001003','S9001001','S9001002') ORDER BY sec_id", String.class))
                .containsExactly("198106.SH", "128106.SZ", "XYB007.IB");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM rrs_securityinfo WHERE wind_code='XYB006.IB'", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ip_adjust_log WHERE security_code='XYB006.IB'", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM rrs_temp_security_code WHERE temp_security_code='XYB006.IB'", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT memo FROM rrs_temp_security_code WHERE temp_security_code='XYB001.IB'"
                + " AND security_code='XYB007.IB' AND status='updated'", String.class))
                .contains(":XYB006.IB:XYB007.IB:");
        assertThat(jdbc.queryForObject("SELECT security_source FROM rrs_securityinfo WHERE wind_code='108008906.IB'", String.class))
                .isEqualTo("official");
        assertThat(jdbc.queryForObject("SELECT security_source FROM rrs_securityinfo WHERE sec_id='S9001050'", String.class))
                .isEqualTo("temp_converted");
        assertThat(jdbc.queryForObject("SELECT wind_code FROM rrs_securityinfo WHERE sec_id='S9001050'", String.class))
                .isEqualTo("WCTMP006.IB");
        assertThat(jdbc.queryForObject("SELECT market FROM rrs_securityinfo WHERE sec_id='S9001050'", String.class)).isEqualTo("NIB");
        assertThat(jdbc.queryForObject("SELECT memo FROM rrs_temp_security_code WHERE id=4", String.class))
                .startsWith("Wind待转正样例：").contains("[wind_code_sync:");
        assertThat(jdbc.queryForObject("SELECT sec_id FROM rrs_temp_security_code WHERE id=4", String.class)).isEqualTo("TEMP_WCTMP001.IB");
        assertThat(jdbc.queryForObject("SELECT security_code FROM rrs_temp_security_code WHERE id=4 AND status='updated'", String.class))
                .isEqualTo("WCTMP006.IB");
        assertThat(jdbc.queryForObject("SELECT security_source FROM rrs_securityinfo WHERE wind_code='ABN007.IB'", String.class))
                .isEqualTo("temp_converted");
        assertThat(jdbc.queryForObject("SELECT security_code FROM rrs_temp_security_code WHERE id=2 AND temp_security_code='TMP002.IB'", String.class))
                .isEqualTo("ABN002.IB");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM rrs_temp_security_code_update_log WHERE temp_security_code='TMP002.IB' AND security_code='ABN002.IB'", Integer.class))
                .isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM rrs_temp_security_code WHERE temp_security_code='ABN002.IB' AND security_code='ABN007.IB' AND oprt_source='job'", Integer.class))
                .isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM rrs_temp_security_code WHERE temp_security_code='WCDMISS001.IB'", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM rrs_securityinfo WHERE sec_id='S9999999'", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT wind_code FROM rrs_securityinfo WHERE sec_id='S9001046'", String.class)).isEqualTo("PPN006.IB");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM rrs_securityinfo WHERE wind_code='PPN000.IB'", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM rrs_temp_security_code WHERE temp_security_code='PPN000.IB'", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM rrs_temp_security_code WHERE temp_security_code='PPN001.IB'"
                + " AND security_code='PPN006.IB' AND status='updated'", Integer.class)).isEqualTo(1);
        // 检查普通池与 CRMW 标的均完成旧出新入，并保留终态旧流水。
        assertPoolMove("MTN001.IB", "MTN006.IB", "ip_pool_status", 4L);
        // CRMW 凭证保持原代码，只换标的。
        assertPoolMove("MTN001.IB", "MTN006.IB", "ip_pool_status_crmw", 18L);
        assertThat(jdbc.queryForObject("SELECT crmw_scode FROM ip_pool_status_crmw WHERE security_code='MTN006.IB' AND is_deleted=0", String.class))
                .isEqualTo("CRMW001.IB");
        assertThat(jdbc.queryForObject("SELECT security_code FROM ip_adjust_log WHERE id=1", String.class)).isEqualTo("MTN001.IB");
        assertThat(jdbc.queryForObject("SELECT security_code FROM ip_adjust_log WHERE id=8 AND audit_status='00' AND adjust_batch_no='BOND20260710001' AND flow_id=101", String.class))
                .isEqualTo("GSB006.SH");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ip_adjust_step WHERE adjust_log_id=8", Integer.class)).isGreaterThan(0);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ip_pool_status WHERE security_code='GSB006.SH' AND is_deleted=0", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ip_adjust_security_snapshot WHERE adjust_log_id=8 AND wind_code='GSB006.SH'", Integer.class))
                .isEqualTo(1);
        // 主体同步后的待转正样本已在观察池，换码也必须按真实持仓旧出新入
        assertPoolMove("WCTMP001.IB", "WCTMP006.IB", "ip_pool_status", 16L);
        assertThat(jdbc.queryForObject("SELECT security_source FROM rrs_securityinfo WHERE wind_code='WCTMP001.IB'", String.class))
                .isEqualTo("temporary");
        assertThat(jdbc.queryForObject("SELECT security_status FROM rrs_securityinfo WHERE wind_code='WCTMP001.IB'", String.class))
                .isEqualTo("D");
        assertThat(jdbc.queryForObject("SELECT sec_id FROM rrs_securityinfo WHERE wind_code='WCTMP001.IB'", String.class))
                .isEqualTo("TEMP_WCTMP001.IB");
        // 未调库的临时中票转正后保留旧主档，新码承接正式 SEC_ID
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM rrs_securityinfo WHERE wind_code='WCTMP002.IB'"
                + " AND sec_id='TEMP_WCTMP002.IB' AND security_source='temporary' AND security_status='D'", Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM rrs_securityinfo WHERE wind_code='WCTMP007.IB'"
                + " AND sec_id='S9001052' AND security_source='temp_converted' AND security_status='L'", Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT memo FROM rrs_temp_security_code WHERE id=5 AND sec_id='TEMP_WCTMP002.IB'"
                + " AND status='updated' AND security_code='WCTMP007.IB' AND oprt_source='job'", String.class))
                .contains("[wind_code_sync:S9001052:WCTMP002.IB:WCTMP007.IB:");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM rrs_temp_security_code_update_log"
                + " WHERE replace_table_name='rrs_temp_security_code' AND replace_record_id=5"
                + " AND temp_security_code='WCTMP002.IB' AND security_code='WCTMP007.IB'", Integer.class)).isEqualTo(1);
        for (String table : Arrays.asList("ip_adjust_log", "ip_pool_status", "ip_pool_status_crmw")) {
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM " + table
                    + " WHERE security_code IN ('WCTMP002.IB','WCTMP007.IB')", Integer.class)).as(table).isZero();
        }
        for (String table : Arrays.asList("ip_adjust_security_snapshot", "ip_adjust_security_snapshot_crmw")) {
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM " + table
                    + " WHERE wind_code IN ('WCTMP002.IB','WCTMP007.IB')", Integer.class)).as(table).isZero();
        }
        // 已转正且没有在池记录的资产证券化样本仍只改主档和登记
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ip_adjust_log WHERE security_code IN ('ABN002.IB','ABN007.IB')", Integer.class)).isZero();
        // 反向换码创建此前缺失的目标码，沿用退市状态并保留原转正历史
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM rrs_securityinfo WHERE wind_code='q26111727.IB'"
                + " AND sec_id='S77052872' AND security_source='temp_converted' AND security_status='D'", Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT sec_id FROM rrs_securityinfo WHERE wind_code='102684582.IB'", String.class))
                .isEqualTo("TEMP_102684582.IB");
        assertThat(jdbc.queryForObject("SELECT security_code FROM rrs_temp_security_code WHERE id=6", String.class))
                .isEqualTo("102684582.IB");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM rrs_temp_security_code WHERE temp_security_code='102684582.IB'"
                + " AND security_code='q26111727.IB' AND status='updated' AND oprt_source='job'", Integer.class)).isEqualTo(1);
        Map<String, Integer> before = new LinkedHashMap<>();
        for (String table : Arrays.asList("rrs_securityinfo", "rrs_temp_security_code", "rrs_temp_security_code_update_log",
                "ip_adjust_log", "ip_pool_status", "ip_pool_status_crmw", "ip_adjust_step",
                "ip_adjust_security_snapshot", "ip_adjust_security_snapshot_crmw")) {
            before.put(table, jdbc.queryForObject("SELECT COUNT(*) FROM " + table, Integer.class));
        }
        ScheduledTaskResult second = task.execute();
        assertThat(second.isSuccess()).isTrue();
        assertThat(second.getMessage()).as(second.getDetailLog()).isEqualTo("成功 0 条，主档缺失跳过 1 条，已是新码跳过 0 条，重复跳过 12 条，失败 0 条");
        for (Map.Entry<String, Integer> entry : before.entrySet()) {
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM " + entry.getKey(), Integer.class)).as(entry.getKey())
                    .isEqualTo(entry.getValue());
        }
    }

    /** 四次逐笔运行 Wind 任务，换回历史码时重建主档并保留独立登记 */
    @Test
    public void windTaskShouldReturnToPreviouslyUsedCodes() throws Exception {
        jdbc.execute("ALTER TABLE rrs_securityinfo ADD CONSTRAINT uq_wind_demo_sec_id UNIQUE (sec_id)");
        // 建立换码所需的池、日志及快照表
        createConversionTables();
        jdbc.update("UPDATE sys_scheduled_task SET param_json=? WHERE task_code=?",
                "{\"scanDays\":5}", WindCodeSyncService.TASK_CODE);
        Timestamp originalCreateTime = Timestamp.valueOf("2026-01-01 08:00:00");
        jdbc.update("INSERT INTO rrs_securityinfo(wind_code,sec_id,short_name,security_type,security_source,security_status,create_time)"
                + " VALUES ('A.IB','CYCLE001','循环换码测试','mtn','temporary','L',?)", originalCreateTime);
        jdbc.update("INSERT INTO rrs_temp_security_code(sec_id,temp_security_code,temp_security_full_name,temp_security_short_name,"
                + "temp_security_type,temp_security_market,status,is_deleted)"
                + " VALUES ('TEMP_A.IB','A.IB','循环换码测试全称','循环换码测试','mtn','NIB','temporary',0)");
        // 通过实际的任务入口和生产 Mapper 逐条执行，以不同日期区分最新事件
        WindCodeSyncService task = createTask();
        List<String> codes = Arrays.asList("A.IB", "B.IB", "C.IB", "B.IB", "A.IB");
        for (int i = 0; i < codes.size() - 1; i++) {
            String oldCode = codes.get(i);
            String newCode = codes.get(i + 1);
            jdbc.update("INSERT INTO ais_inv_ods.wind_cbondchangewindcode"
                    + " (OBJECT_ID,S_INFO_WINDCODE,S_INFO_OLDWINDCODE,S_INFO_NEWWINDCODE,CHANGE_DATE,SEC_ID)"
                    + " VALUES (?, ?, ?, ?, DATE_FORMAT(TIMESTAMPADD(DAY, ?, NOW()), '%Y%m%d'), 'CYCLE001')",
                    "CYCLE_" + i, newCode, oldCode, newCode, i - 3);
            // 模拟换码期间最新主档资料更新，返回历史码时应保留最新资料
            jdbc.update("UPDATE rrs_securityinfo SET coupon_rate=? WHERE sec_id='CYCLE001'", "3." + i);
            if ("A.IB".equals(newCode)) {
                // 区分当前 B 与历史 A 的创建时间，验证重建 A 时保留自身时间
                jdbc.update("UPDATE rrs_securityinfo SET create_time=? WHERE sec_id='CYCLE001'",
                        Timestamp.valueOf("2026-02-02 08:00:00"));
            }
            ScheduledTaskResult result = task.execute();
            assertThat(result.getAffectedCount()).as(result.getDetailLog()).isEqualTo(1);
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM rrs_securityinfo WHERE sec_id='CYCLE001' AND wind_code=?"
                    + " AND security_source='temp_converted' AND security_status='L' AND coupon_rate=?",
                    Integer.class, newCode, "3." + i)).isEqualTo(1);
        }
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM rrs_securityinfo", Integer.class)).isEqualTo(3);
        assertThat(jdbc.queryForObject("SELECT create_time FROM rrs_securityinfo WHERE wind_code='A.IB'", Timestamp.class))
                .isEqualTo(originalCreateTime);
        assertThat(jdbc.queryForList("SELECT sec_id FROM rrs_securityinfo WHERE security_source='temporary'"
                + " AND security_status='D' ORDER BY wind_code", String.class)).containsExactly("TEMP_B.IB", "TEMP_C.IB");
        assertThat(jdbc.queryForList("SELECT CONCAT(temp_security_code, '->', security_code)"
                + " FROM rrs_temp_security_code WHERE status='updated' ORDER BY id", String.class))
                .containsExactly("A.IB->B.IB", "B.IB->C.IB", "C.IB->B.IB", "B.IB->A.IB");
        assertThat(jdbc.queryForObject("SELECT security_code FROM rrs_temp_security_code WHERE sec_id='TEMP_A.IB'", String.class))
                .isEqualTo("B.IB");
        assertThat(markets.queryMarketCode("B.IB")).isEqualTo("NIB");
        assertThat(task.execute().getMessage()).contains("重复跳过 1 条");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM rrs_temp_security_code_update_log", Integer.class)).isEqualTo(4);
    }

    /** 三种起点分别通过实际定时任务逐步换回最初的临时代码 */
    @Test
    public void scheduledTasksShouldRoundTripAllThreeStartingSources() throws Exception {
        jdbc.execute("ALTER TABLE rrs_securityinfo ADD CONSTRAINT uq_roundtrip_sec_id UNIQUE (sec_id)");
        createConversionTables();
        jdbc.update("UPDATE sys_scheduled_task SET param_json=? WHERE task_code=?",
                "{\"scanDays\":5}", WindCodeSyncService.TASK_CODE);
        jdbc.update("INSERT INTO rrs_securityinfo(wind_code,sec_id,short_name,security_type,security_source,security_status,market)"
                + " VALUES ('T1.IB','ROUND1','库内原始代码','mtn','official','L','NIB')"
                + ", ('T2.IB','TEMP_T2.IB','页面临时代码','mtn','temporary','L','NIB')"
                + ", ('A2.IB','ROUND2','预先入库的正式码','mtn','official','L','NIB')"
                + ", ('T3.IB','ROUND3','已匹配正式标识的临时代码','mtn','temporary','L','NIB')");
        jdbc.update("INSERT INTO rrs_temp_security_code(sec_id,temp_security_code,temp_security_full_name,temp_security_short_name,temp_security_type,"
                + "temp_security_market,security_code,status,is_deleted)"
                + " VALUES ('TEMP_T2.IB','T2.IB','页面临时代码全称','页面临时代码','mtn','NIB','A2.IB','temporary',0)"
                + ", ('TEMP_T3.IB','T3.IB','已匹配正式标识的临时代码全称','已匹配正式标识的临时代码','mtn','NIB',NULL,'temporary',0)");
        WindCodeSyncService windTask = createTask();

        // 页面临时代码先由普通任务使用已入库的正式主档，另外两组先由 Wind 生成新主档
        ScheduledTaskResult ordinaryResult = bondReplaceTask.execute();
        assertThat(ordinaryResult.getAffectedCount()).as(ordinaryResult.getDetailLog()).isEqualTo(1);
        assertThat(ordinaryResult.getDetailLog()).contains("待替换候选 1 条");
        insertWindChange("ROUND1", "T1.IB", "A1.IB", -3);
        insertWindChange("ROUND3", "T3.IB", "A3.IB", -3);
        ScheduledTaskResult firstWindResult = windTask.execute();
        assertThat(firstWindResult.getAffectedCount()).as(firstWindResult.getDetailLog()).isEqualTo(2);

        List<String> steps = Arrays.asList("A", "B", "A", "T");
        for (int step = 0; step < steps.size(); step++) {
            if (step > 0) {
                for (int number = 1; number <= 3; number++) {
                    insertWindChange("ROUND" + number, steps.get(step - 1) + number + ".IB",
                            steps.get(step) + number + ".IB", step - 3);
                }
                ScheduledTaskResult result = windTask.execute();
                assertThat(result.getAffectedCount()).as(result.getDetailLog()).isEqualTo(3);
                assertThat(result.getMessage()).contains("失败 0 条");
            }
            for (int number = 1; number <= 3; number++) {
                assertThat(jdbc.queryForObject("SELECT wind_code FROM rrs_securityinfo WHERE sec_id=?",
                        String.class, "ROUND" + number)).isEqualTo(steps.get(step) + number + ".IB");
            }
        }
        assertThat(jdbc.queryForList("SELECT CONCAT(wind_code, '/', sec_id, '/', security_source, '/', security_status)"
                + " FROM rrs_securityinfo WHERE wind_code LIKE 'T%' ORDER BY wind_code", String.class))
                .containsExactly("T1.IB/ROUND1/official/L", "T2.IB/ROUND2/official/L", "T3.IB/ROUND3/temp_converted/L");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM rrs_securityinfo", Integer.class)).isEqualTo(9);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM rrs_temp_security_code WHERE status='updated'", Integer.class))
                .isEqualTo(12);
    }

    /** 同日操作时间并列且目标不同时，任务报告冲突 */
    @Test
    public void windTaskShouldBlockSameDayReverseAfterFirstChange() throws Exception {
        createConversionTables();
        jdbc.update("INSERT INTO rrs_securityinfo(wind_code,sec_id,short_name,security_type,security_source,security_status,market)"
                + " VALUES ('A.IB','SAME_DAY','同日反向换码','mtn','official','L','NIB')");
        WindCodeSyncService task = createTask();
        insertWindChange("SAME_DAY", "A.IB", "B.IB", 0);
        assertThat(task.execute().getAffectedCount()).isEqualTo(1);

        insertWindChange("SAME_DAY", "B.IB", "A.IB", 0);
        ScheduledTaskResult result = task.execute();
        assertThat(result.getAffectedCount()).isZero();
        assertThat(result.getDetailLog()).contains("同一 SEC_ID 的最新日期存在不同变更");
        assertThat(jdbc.queryForObject("SELECT wind_code FROM rrs_securityinfo WHERE sec_id='SAME_DAY'", String.class))
                .isEqualTo("B.IB");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM rrs_temp_security_code", Integer.class)).isEqualTo(1);
    }

    /** 同日按 OPDATE 连续换码，操作时间不同的相同方向事件独立处理 */
    @Test
    public void windTaskShouldUseLatestOperationTimeForSameDayChanges() throws Exception {
        createConversionTables();
        jdbc.update("INSERT INTO rrs_securityinfo(wind_code,sec_id,short_name,security_type,security_source,security_status,market)"
                + " VALUES ('A.IB','SAME_DAY','同日循环换码','mtn','official','L','NIB')");
        WindCodeSyncService task = createTask();
        String today = jdbc.queryForObject("SELECT DATE_FORMAT(NOW(), '%Y%m%d')", String.class);
        String date = today.substring(0, 4) + "-" + today.substring(4, 6) + "-" + today.substring(6);

        insertWindChange("SAME_DAY", "A.IB", "B.IB", 0, date + " 09:00:00");
        assertThat(task.execute().getAffectedCount()).isEqualTo(1);
        insertWindChange("SAME_DAY", "B.IB", "A.IB", 0, date + " 10:00:00");
        ScheduledTaskResult reverse = task.execute();
        assertThat(reverse.getAffectedCount()).as(reverse.getDetailLog()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT wind_code FROM rrs_securityinfo WHERE sec_id='SAME_DAY'", String.class))
                .isEqualTo("A.IB");

        insertWindChange("SAME_DAY", "A.IB", "B.IB", 0, date + " 11:00:00");
        ScheduledTaskResult last = task.execute();
        assertThat(last.getAffectedCount()).as(last.getDetailLog()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT wind_code FROM rrs_securityinfo WHERE sec_id='SAME_DAY'", String.class))
                .isEqualTo("B.IB");
        assertThat(task.execute().getMessage()).contains("重复跳过 1 条");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM rrs_temp_security_code WHERE status='updated'", Integer.class))
                .isEqualTo(3);
    }

    /** 同日 OPDATE 并列时报冲突，出现更晚的操作时间后可继续处理 */
    @Test
    public void windTaskShouldBlockEqualOperationTimesUntilNewerEventArrives() throws Exception {
        createConversionTables();
        jdbc.update("INSERT INTO rrs_securityinfo(wind_code,sec_id,short_name,security_type,security_source,security_status,market)"
                + " VALUES ('A.IB','OP_TIE','同时间目标冲突','mtn','official','L','NIB')");
        WindCodeSyncService task = createTask();
        String now = jdbc.queryForObject("SELECT DATE_FORMAT(NOW(), '%Y-%m-%d %H:%i:%s')", String.class);
        String date = now.substring(0, 10);
        insertWindChange("OP_TIE", "A.IB", "B.IB", 0, date + " 09:00:00");
        insertWindChange("OP_TIE", "B.IB", "C.IB", 0, date + " 09:00:00");

        ScheduledTaskResult conflict = task.execute();
        assertThat(conflict.getAffectedCount()).isZero();
        assertThat(conflict.getDetailLog()).contains("同一 SEC_ID 的最新日期存在不同变更");
        assertThat(jdbc.queryForObject("SELECT wind_code FROM rrs_securityinfo WHERE sec_id='OP_TIE'", String.class))
                .isEqualTo("A.IB");

        insertWindChange("OP_TIE", "B.IB", "C.IB", 0, date + " 10:00:00");
        ScheduledTaskResult resolved = task.execute();
        assertThat(resolved.getAffectedCount()).as(resolved.getDetailLog()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT wind_code FROM rrs_securityinfo WHERE sec_id='OP_TIE'", String.class))
                .isEqualTo("C.IB");
    }

    /** 按相对数据库日期写入一条 Wind 事件 */
    private void insertWindChange(String secId, String oldCode, String newCode, int dayOffset) {
        insertWindChange(secId, oldCode, newCode, dayOffset, null);
    }

    /** 同日事件可另指定操作时间 */
    private void insertWindChange(String secId, String oldCode, String newCode, int dayOffset, String opDate) {
        jdbc.update("INSERT INTO ais_inv_ods.wind_cbondchangewindcode"
                + " (OBJECT_ID,S_INFO_WINDCODE,S_INFO_OLDWINDCODE,S_INFO_NEWWINDCODE,CHANGE_DATE,SEC_ID,OPDATE)"
                + " VALUES (?, ?, ?, ?, DATE_FORMAT(TIMESTAMPADD(DAY, ?, NOW()), '%Y%m%d'), ?, ?)",
                secId + "_" + oldCode + "_" + newCode + "_" + dayOffset + "_" + opDate,
                newCode, oldCode, newCode, dayOffset, secId, opDate);
    }

    /** 使用生产表结构建好换码涉及的业务表 */
    private void createConversionTables() throws Exception {
        for (String file : Arrays.asList("rrs_pool_init_schema.sql", "rrs_security_pool_adjust_schema.sql",
                "rrs_crmw_pool_status_schema.sql", "rrs_adjust_snapshot_schema.sql", "rrs_dict_schema.sql")) {
            String sql = new String(Files.readAllBytes(Paths.get("sql", file)), StandardCharsets.UTF_8);
            Matcher tables = Pattern.compile("CREATE TABLE `([^`]+)`").matcher(sql);
            while (tables.find()) {
                // 按表执行生产 DDL，保留真实字段
                createTable(jdbc, file, tables.group(1), tables.group(1));
            }
        }
    }

    /** 验证持仓已替换，并有审批通过的旧码出库、新码入库流水。 */
    private void assertPoolMove(String oldCode, String newCode, String table, Long poolId) {
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM " + table + " WHERE security_code=? AND target_pool_id=? AND is_deleted=0", Integer.class, oldCode, poolId)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM " + table + " WHERE security_code=? AND target_pool_id=? AND is_deleted=0", Integer.class, newCode, poolId)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ip_adjust_log WHERE security_code=? AND target_pool_id=? AND adjust_mode='调出' AND audit_status='20'", Integer.class, oldCode, poolId)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ip_adjust_log WHERE security_code=? AND target_pool_id=? AND adjust_mode='调入' AND audit_status='20'", Integer.class, newCode, poolId)).isEqualTo(1);
    }

    /** 装配实际 Mapper 与市场服务，使用 Spring 事务代理保持单事件事务语义。 */
    private WindCodeSyncService createTask() throws Exception {
        Configuration config = new Configuration(new Environment("demo", new SpringManagedTransactionFactory(), source));
        config.setMapUnderscoreToCamelCase(true);
        for (String name : Arrays.asList("ScheduledTaskMapper", "WindCodeSyncMapper", "TempSecurityCodeMapper", "SecurityPoolAdjustMapper",
                "CrmwPoolAdjustMapper", "SecurityMarketMapper")) {
            try (InputStream xml = getClass().getResourceAsStream("/mapper/" + name + ".xml")) {
                new XMLMapperBuilder(xml, config, name + ".xml", config.getSqlFragments()).parse();
            }
        }
        SqlSessionTemplate session = new SqlSessionTemplate(new SqlSessionFactoryBuilder().build(config));
        markets = new SecurityMarketService();
        ReflectionTestUtils.setField(markets, "securityMarketMapper", session.getMapper(SecurityMarketMapper.class));
        TempSecurityCodeBusinessConverter converter = new TempSecurityCodeBusinessConverter();
        ReflectionTestUtils.setField(converter, "tempSecurityCodeMapper", session.getMapper(TempSecurityCodeMapper.class));
        ReflectionTestUtils.setField(converter, "securityPoolAdjustMapper", session.getMapper(SecurityPoolAdjustMapper.class));
        ReflectionTestUtils.setField(converter, "crmwPoolAdjustMapper", session.getMapper(CrmwPoolAdjustMapper.class));
        ReflectionTestUtils.setField(converter, "securityMarketService", markets);
        TempSecurityCodeService target = new TempSecurityCodeService();
        ReflectionTestUtils.setField(target, "tempSecurityCodeMapper", session.getMapper(TempSecurityCodeMapper.class));
        ReflectionTestUtils.setField(target, "windCodeSyncMapper", session.getMapper(WindCodeSyncMapper.class));
        ReflectionTestUtils.setField(target, "securityMarketService", markets);
        ReflectionTestUtils.setField(target, "businessConverter", converter);
        ProxyFactory proxy = new ProxyFactory(target);
        proxy.setProxyTargetClass(true);
        proxy.addAdvice(new TransactionInterceptor(new DataSourceTransactionManager(source), new AnnotationTransactionAttributeSource()));
        WindCodeSyncService task = new WindCodeSyncService();
        TempSecurityCodeService conversionService = (TempSecurityCodeService) proxy.getProxy();
        ReflectionTestUtils.setField(task, "scheduledTaskMapper", session.getMapper(ScheduledTaskMapper.class));
        ReflectionTestUtils.setField(task, "windCodeSyncMapper", session.getMapper(WindCodeSyncMapper.class));
        ReflectionTestUtils.setField(task, "tempSecurityCodeService", conversionService);
        bondReplaceTask = new BondTempCodeReplaceService();
        ReflectionTestUtils.setField(bondReplaceTask, "tempSecurityCodeMapper", session.getMapper(TempSecurityCodeMapper.class));
        ReflectionTestUtils.setField(bondReplaceTask, "tempSecurityCodeService", conversionService);
        return task;
    }

    /** 为 H2 提供 MySQL UTC_TIMESTAMP 的无时区墙上时间语义。 */
    public static Timestamp utcTimestamp() {
        return Timestamp.valueOf(LocalDateTime.now(ZoneOffset.UTC));
    }

    /** 为 H2 提供本 Demo 使用的 MySQL 日期格式化函数。 */
    public static String formatDate(Timestamp value, String pattern) {
        if ("%Y%m%d".equals(pattern)) {
            return value.toLocalDateTime().toLocalDate().format(DateTimeFormatter.BASIC_ISO_DATE);
        }
        if ("%Y-%m-%d %H:%i:%s".equals(pattern)) {
            return value.toLocalDateTime().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"));
        }
        throw new IllegalArgumentException("未支持的测试日期格式：" + pattern);
    }

    /** 仅移除 H2 不支持的 MySQL 表选项，其余保留生产 DDL。 */
    private void createTable(JdbcTemplate jdbc, String file, String table, String qualifiedTable) throws Exception {
        // 提取对应表结构。
        String ddl = extractStatement(file, "CREATE TABLE", table);
        jdbc.execute(ddl.replaceAll("(?s)\\)\\s*ENGINE.*", ")")
                .replace("CREATE TABLE `" + table + "`", "CREATE TABLE " + qualifiedTable));
    }

    /** 执行指定表的初始化语句，JSON 字面量仅补充 H2 所需的类型提示。 */
    private void resetDemo(JdbcTemplate jdbc, String file, String table, String qualifiedTable) throws Exception {
        // 提取本表在 Demo 中明确声明的清空范围。
        String truncate = extractStatement(file, "TRUNCATE TABLE", table);
        jdbc.execute(truncate.replace("`" + table + "`", qualifiedTable));
        // 原样执行插入内容，包括动态日期表达式。
        String insert = extractStatement(file, "INSERT INTO", table);
        if ("ip_investment_pool".equals(table)) {
            // MySQL 向 JSON 列写入数组文本会解析为数组，H2 需显式声明 FORMAT JSON。
            insert = insert.replaceAll("('\\[[^']*\\]')", "$1 FORMAT JSON");
        }
        jdbc.execute(insert.replace("INSERT INTO `" + table + "`", "INSERT INTO " + qualifiedTable));
    }

    /** 按 UTF-8 从原始脚本提取指定语句。 */
    private String extractStatement(String file, String operation, String table) throws Exception {
        String sql = new String(Files.readAllBytes(Paths.get("sql", file)), StandardCharsets.UTF_8);
        Matcher matcher = Pattern.compile("(?s)" + operation + "\\s+`?" + table + "`?\\s*\\(.*?;").matcher(sql);
        if ("TRUNCATE TABLE".equals(operation)) {
            matcher = Pattern.compile("(?s)" + operation + "\\s+`" + table + "`.*?;").matcher(sql);
        }
        assertThat(matcher.find()).as("%s %s", operation, table).isTrue();
        return matcher.group();
    }
}
