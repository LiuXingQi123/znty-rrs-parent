package com.znty.rrs.service;

import com.znty.rrs.entity.scripttool.ScriptToolReq;
import com.znty.rrs.entity.scripttool.ScriptTaskDto;
import com.znty.rrs.entity.scripttool.ScriptExecuteResultDto;
import com.znty.rrs.exception.BizException;
import org.junit.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.io.File;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import javax.sql.DataSource;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.ArgumentMatchers.anyString;

/**
 * 脚本工具服务测试。
 */
public class ScriptToolServiceTest {

    /** 主体审批通过演示场景只生成主体日志、审批步骤和池状态 */
    @Test
    public void approvedCompanySceneShouldOnlyWriteCompanyStates() {
        ScriptToolService service = new ScriptToolService();
        List<String> statements = ReflectionTestUtils.invokeMethod(service, "buildDemoSceneStatements", "forbidden-company-approved");
        String sql = String.join("\n", statements);
        assertTrue(sql.contains("SELECT s.COMP_ID, s.COMP_NAME, 'company'"));
        assertTrue(sql.contains("s.COMP_ID = 'C10006'"));
        assertTrue(sql.contains("FROM ais_inv_ods.wind_compintroduction s INNER JOIN ip_investment_pool p ON p.id = 15"));
        assertTrue(sql.contains("SELECT l.security_code, l.security_short_name, l.security_type, '联动调整'"));
        assertTrue(sql.contains("FROM ip_adjust_log l INNER JOIN ip_investment_pool p ON p.id = 17"));
        assertTrue(sql.contains("INSERT INTO ip_pool_status ("));
        assertTrue(sql.contains("INSERT INTO ip_adjust_step ("));
        assertFalse(sql.contains("rrs_securityinfo"));
        assertFalse(sql.contains("INSERT INTO ip_adjust_security_snapshot"));
    }

    /** ABS 演示场景继续采用证券主档生成证券快照 */
    @Test
    public void pendingAbsSceneShouldStillWriteSecuritySnapshot() {
        ScriptToolService service = new ScriptToolService();
        List<String> statements = ReflectionTestUtils.invokeMethod(service, "buildDemoSceneStatements", "forbidden-abs-pending");
        assertTrue(statements.stream().anyMatch(sql -> sql.startsWith("INSERT INTO ip_adjust_security_snapshot (")));
    }

    /** 验证分类批次覆盖范围与依赖顺序，全库不得遗漏或重复脚本。 */
    @Test
    public void shouldExposeBondAndFullDatabaseInitializationPairs() {
        ScriptToolService service = new ScriptToolService();
        ReflectionTestUtils.setField(service, "sqlPath", "sql");
        List<ScriptTaskDto> tasks = service.queryScriptTaskList(new ScriptToolReq());
        for (String type : Arrays.asList("SCHEMA", "DEMO")) {
            ScriptTaskDto all = tasks.stream().filter(task -> ("INIT_ALL_" + type).equals(task.getTaskCode())).findFirst().get();
            ScriptTaskDto bond = tasks.stream().filter(task -> ("INIT_BOND_" + type).equals(task.getTaskCode())).findFirst().get();
            List<?> registered = ReflectionTestUtils.invokeMethod(service,
                    "SCHEMA".equals(type) ? "querySchemaFiles" : "queryDemoFiles");
            assertEquals(new HashSet<>(registered), new HashSet<>(all.getItems()));
            assertEquals(registered.size(), all.getItems().size());
            String suffix = "SCHEMA".equals(type) ? "schema.sql" : "demo_data.sql";
            assertTrue(bond.getItems().contains("rrs_external_import_" + suffix));
            assertTrue(bond.getItems().contains("rrs_security_pool_adjust_" + suffix));
            assertTrue(bond.getItems().stream().noneMatch(file -> file.startsWith("ais_") || file.startsWith("fund/") || file.startsWith("stock/")));
            assertEquals(all.getTaskCode(), all.getConfirmText());
            assertEquals(bond.getTaskCode(), bond.getConfirmText());
            assertTrue(all.getTableCount() > bond.getTableCount());
            // 公共附件表先于股票建表中的附件清理，公共自选数据先于股票自选追加
            assertTrue(all.getItems().indexOf("rrs_sys_attachment_" + suffix)
                    < all.getItems().indexOf("stock/rrs_stock_pool_adjust_" + suffix));
            assertTrue(all.getItems().indexOf("rrs_my_security_pool_" + suffix)
                    < all.getItems().indexOf("stock/rrs_stock_pool_adjust_" + suffix));
            assertTrue(all.getItems().indexOf("rrs_pool_init_" + suffix)
                    < all.getItems().indexOf("fund/rrs_fund_pool_adjust_" + suffix));
        }
    }

    /** 直接对照本地 SQL 目录，验证全库任务包含 AIS 及资产子目录的全部初始化脚本。 */
    @Test
    public void shouldIncludeEveryLocalInitializationScriptInFullDatabaseTasks() {
        ScriptToolService service = new ScriptToolService();
        ReflectionTestUtils.setField(service, "sqlPath", "sql");
        List<ScriptTaskDto> tasks = service.queryScriptTaskList(new ScriptToolReq());
        File sqlDir = new File("sql");
        Set<String> sqlFiles = new HashSet<>();
        // 递归读取磁盘文件，避免仅用注册清单自身证明全量覆盖。
        collectSqlRelativePaths(sqlDir, sqlDir, sqlFiles);
        assertFalse(sqlFiles.isEmpty());
        for (String type : Arrays.asList("SCHEMA", "DEMO")) {
            String suffix = "SCHEMA".equals(type) ? "_schema.sql" : "_demo_data.sql";
            Set<String> expected = new HashSet<>();
            for (String file : sqlFiles) {
                if (file.endsWith(suffix)) {
                    expected.add(file);
                }
            }
            ScriptTaskDto all = tasks.stream().filter(task -> ("INIT_ALL_" + type).equals(task.getTaskCode())).findFirst().get();
            assertEquals(expected, new HashSet<>(all.getItems()));
            assertEquals(expected.size(), all.getItems().size());
            assertTrue(all.getItems().contains("ais_inv_analysis" + suffix));
            assertTrue(all.getItems().contains("ais_inv_ods" + suffix));
            assertTrue(all.getItems().stream().anyMatch(file -> file.startsWith("fund/")));
            assertTrue(all.getItems().stream().anyMatch(file -> file.startsWith("stock/")));
            assertTrue(all.getExcludedItems() == null || all.getExcludedItems().isEmpty());
        }
    }

    /** 使用模拟连接执行实际白名单文件，验证展示清单与执行结果完全一致。 */
    @Test
    public void shouldExecuteNewInitializationTasksInAdvertisedOrder() throws Exception {
        ScriptToolService service = new ScriptToolService();
        ReflectionTestUtils.setField(service, "sqlPath", "sql");
        DataSource source = mock(DataSource.class);
        Connection connection = mock(Connection.class);
        Statement statement = mock(Statement.class);
        when(source.getConnection()).thenReturn(connection);
        when(connection.createStatement()).thenReturn(statement);
        when(connection.prepareStatement(anyString())).thenReturn(mock(PreparedStatement.class));
        ReflectionTestUtils.setField(service, "dataSource", source);
        List<ScriptTaskDto> tasks = service.queryScriptTaskList(new ScriptToolReq());
        for (String code : Arrays.asList("INIT_BOND_SCHEMA", "INIT_BOND_DEMO", "INIT_ALL_SCHEMA", "INIT_ALL_DEMO")) {
            ScriptTaskDto task = tasks.stream().filter(item -> code.equals(item.getTaskCode())).findFirst().get();
            ScriptToolReq req = new ScriptToolReq();
            req.setTaskCode(code);
            req.setConfirmText(code);
            ScriptExecuteResultDto result = service.executeScriptTask(req);
            assertEquals(result.getErrorMessage(), "success", result.getStatus());
            assertEquals(task.getItems(), result.getExecutedItems());
        }
        verify(statement, atLeastOnce()).execute(anyString());
    }

    /** 新增批量任务也必须验证各自确认文本，错误确认不得获取数据库连接。 */
    @Test
    public void shouldRejectWrongConfirmationForNewInitializationTasks() throws Exception {
        ScriptToolService service = new ScriptToolService();
        ReflectionTestUtils.setField(service, "sqlPath", "sql");
        DataSource source = mock(DataSource.class);
        ReflectionTestUtils.setField(service, "dataSource", source);
        for (String code : Arrays.asList("INIT_BOND_SCHEMA", "INIT_BOND_DEMO", "INIT_ALL_SCHEMA", "INIT_ALL_DEMO")) {
            ScriptToolReq req = new ScriptToolReq();
            req.setTaskCode(code);
            req.setConfirmText("INIT_SCHEMA");
            try {
                service.executeScriptTask(req);
                fail("必须使用当前任务的确认文本");
            } catch (BizException e) {
                assertTrue(e.getMessage().contains("确认文本不正确"));
            }
        }
        verify(source, never()).getConnection();
    }

    /** 验证结构差异检查能够解析项目关键表，且与可清空表白名单一致。 */
    @Test
    public void shouldParseAllSchemaTables() {
        ScriptToolService service = new ScriptToolService();
        ReflectionTestUtils.setField(service, "sqlPath", "sql");

        // 解析全部建表脚本中的期望结构
        Map<?, ?> tables = ReflectionTestUtils.invokeMethod(service, "queryExpectedSchemaTables");
        // 查询环境检查复用的项目表白名单
        Map<?, ?> healthTables = ReflectionTestUtils.invokeMethod(service, "queryClearTableMap");

        assertTrue(tables.containsKey("znty_rrs.rrs_securityinfo"));
        assertTrue(tables.containsKey("ais_inv_ods.wind_windcustomcode"));
        assertTrue(tables.containsKey("ais_inv_ods.wind_cbondchangewindcode"));
        assertTrue(tables.containsKey("ais_inv_ods.wind_compintroduction"));
        assertTrue(tables.containsKey("ais_inv_analysis.t_sys_resource"));
        assertTrue(tables.containsKey("ais_inv_analysis.t_sys_permission"));
        assertTrue(tables.containsKey("ais_inv_analysis.company_observer_view"));
        assertTrue(tables.containsKey("znty_rrs.rrs_fundinfo"));
        assertTrue(tables.containsKey("znty_rrs.rrs_fund_nav"));
        assertTrue(tables.containsKey("znty_rrs.ip_adjust_log_fund"));
        assertTrue(tables.containsKey("znty_rrs.ip_adjust_step_fund"));
        assertTrue(tables.containsKey("znty_rrs.ip_pool_status_fund"));
        assertTrue(tables.containsKey("znty_rrs.dict_external_rating_agency"));
        assertTrue(tables.containsKey("znty_rrs.rrs_temp_security_code"));
        assertTrue(tables.containsKey("znty_rrs.rrs_temp_fund_code"));
        assertTrue(tables.containsKey("znty_rrs.rrs_temp_fund_code_evt"));
        assertTrue(tables.containsKey("znty_rrs.rrs_temp_fund_code_update_log"));
        assertTrue(tables.containsKey("znty_rrs.ip_adjust_log"));
        assertTrue(tables.containsKey("znty_rrs.ip_adjust_security_snapshot"));
        assertTrue(tables.containsKey("znty_rrs.ip_adjust_security_snapshot_crmw"));
        assertTrue(tables.containsKey("znty_rrs.ip_adjust_fund_snapshot"));
        assertTrue(tables.containsKey("znty_rrs.ip_adjust_stock_snapshot"));
        // 验证共用自选表 security_code 已扩宽至 VARCHAR(100) 兼容基金/股票/债券长代码
        Object mySecurityTable = tables.get("znty_rrs.my_security_pool");
        Map<?, ?> mySecurityColumns = (Map<?, ?>) ReflectionTestUtils.getField(mySecurityTable, "columns");
        assertEquals("varchar(100)|YES|", mySecurityColumns.get("security_code"));
        assertEquals(tables.keySet(), healthTables.keySet());
    }

    /** Wind 代码变更表严格保留截图的八列，变更日期按用户补充为八位字符串。 */
    @Test
    public void shouldPreserveWindCodeChangeSourceSchema() {
        ScriptToolService service = new ScriptToolService();
        ReflectionTestUtils.setField(service, "sqlPath", "sql");
        // 从实际注册脚本读取表定义，防止公共字段规则污染外部源结构。
        Map<?, ?> tables = ReflectionTestUtils.invokeMethod(service, "queryExpectedSchemaTables");
        Object table = tables.get("ais_inv_ods.wind_cbondchangewindcode");
        Map<?, ?> columns = (Map<?, ?>) ReflectionTestUtils.getField(table, "columns");
        assertEquals(Arrays.asList("object_id", "s_info_windcode", "s_info_oldwindcode",
                "s_info_newwindcode", "change_date", "sec_id", "opdate", "opmode"),
                new ArrayList<>(columns.keySet()));
        assertEquals("varchar(100)|NO|", columns.get("object_id"));
        assertEquals("varchar(40)|YES|", columns.get("s_info_windcode"));
        assertEquals("varchar(40)|YES|", columns.get("s_info_oldwindcode"));
        assertEquals("varchar(40)|YES|", columns.get("s_info_newwindcode"));
        assertEquals("varchar(8)|YES|", columns.get("change_date"));
        assertEquals("varchar(10)|YES|", columns.get("sec_id"));
        assertEquals("varchar(20)|YES|", columns.get("opdate"));
        assertEquals("varchar(1)|YES|", columns.get("opmode"));
        assertTrue(((Map<?, ?>) ReflectionTestUtils.getField(table, "indexes")).isEmpty());
        assertEquals("innodb", ReflectionTestUtils.getField(table, "engine"));
        assertEquals("utf8_general_ci", ReflectionTestUtils.getField(table, "collation"));
    }

    /** 公司简介表严格保留截图的 26 列、类型、顺序和可空性，不增加额外主键或字段。 */
    @Test
    public void shouldPreserveWindCompanyIntroductionSourceSchema() {
        ScriptToolService service = new ScriptToolService();
        ReflectionTestUtils.setField(service, "sqlPath", "sql");
        // 解析真实 ODS 建表脚本，验证字段结构与截图一致
        Map<?, ?> tables = ReflectionTestUtils.invokeMethod(service, "queryExpectedSchemaTables");
        Object table = tables.get("ais_inv_ods.wind_compintroduction");
        Map<?, ?> columns = (Map<?, ?>) ReflectionTestUtils.getField(table, "columns");
        List<String> names = Arrays.asList("comp_id", "comp_name", "comp_sname", "comp_name_eng", "comp_snameeng",
                "province", "city", "address", "office", "registernumber", "regcapital", "currencycode",
                "founddate", "enddate", "comp_type", "comp_property", "country", "company_type",
                "s_info_totalemployees", "s_info_org_code", "is_listed", "s_info_comptype", "is_registered",
                "district", "opdate", "opmode");
        List<String> types = Arrays.asList("varchar(40)", "varchar(200)", "varchar(100)", "varchar(100)", "varchar(100)",
                "varchar(30)", "varchar(50)", "varchar(500)", "varchar(400)", "varchar(30)", "float", "varchar(10)",
                "varchar(8)", "varchar(8)", "varchar(100)", "varchar(100)", "varchar(20)", "varchar(10)",
                "bigintunsigned", "varchar(30)", "varchar(1)", "varchar(20)", "varchar(1)", "varchar(100)",
                "date", "varchar(1)");
        assertEquals(names, new ArrayList<>(columns.keySet()));
        for (int i = 0; i < names.size(); i++) {
            assertEquals(names.get(i), types.get(i) + "|YES|", columns.get(names.get(i)));
        }
        assertTrue(((Map<?, ?>) ReflectionTestUtils.getField(table, "indexes")).isEmpty());
        assertEquals("innodb", ReflectionTestUtils.getField(table, "engine"));
        assertEquals("utf8_general_ci", ReflectionTestUtils.getField(table, "collation"));
    }

    /** 验证 sql/ 目录业务脚本均已注册到 schema/demo 白名单（排除只读工具脚本）。 */
    @Test
    public void shouldRegisterAllSqlFilesExceptToolScripts() {
        ScriptToolService service = new ScriptToolService();
        ReflectionTestUtils.setField(service, "sqlPath", "sql");

        @SuppressWarnings("unchecked")
        List<String> schemaFiles = (List<String>) ReflectionTestUtils.invokeMethod(service, "querySchemaFiles");
        @SuppressWarnings("unchecked")
        List<String> demoFiles = (List<String>) ReflectionTestUtils.invokeMethod(service, "queryDemoFiles");
        @SuppressWarnings("unchecked")
        List<String> excluded = (List<String>) ReflectionTestUtils.invokeMethod(service, "querySqlFilesExcludedFromRegistration");

        Set<String> registered = new HashSet<>();
        registered.addAll(schemaFiles);
        registered.addAll(demoFiles);
        registered.addAll(excluded);
        // 股票仅保留完整建表和 Demo，不提供旧数据迁移脚本。
        assertFalse(registered.contains("stock/rrs_stock_pool_market_migration.sql"));
        assertFalse(new File("sql/stock/rrs_stock_pool_market_migration.sql").exists());
        assertTrue(schemaFiles.contains("stock/rrs_stockinfo_schema.sql"));
        assertTrue(schemaFiles.contains("stock/rrs_stock_pool_adjust_schema.sql"));
        assertTrue(demoFiles.contains("stock/rrs_stockinfo_demo_data.sql"));
        assertTrue(demoFiles.contains("stock/rrs_stock_pool_adjust_demo_data.sql"));

        File sqlDir = new File("sql");
        assertTrue("sql 目录应存在: " + sqlDir.getAbsolutePath(), sqlDir.isDirectory());
        Set<String> sqlFiles = new HashSet<>();
        collectSqlRelativePaths(sqlDir, sqlDir, sqlFiles);
        assertTrue(!sqlFiles.isEmpty());
        for (String sqlFile : sqlFiles) {
            assertTrue("未注册到 ScriptTool 白名单: " + sqlFile, registered.contains(sqlFile));
        }
        assertTrue(schemaFiles.contains("rrs_adjust_snapshot_schema.sql"));
        assertTrue(schemaFiles.contains("rrs_grade_rule_alert_schema.sql"));
        assertTrue(schemaFiles.contains("rrs_scheduled_task_schema.sql"));
        assertTrue(schemaFiles.contains("fund/rrs_fundinfo_schema.sql"));
        assertTrue(schemaFiles.contains("fund/rrs_fund_nav_schema.sql"));
        assertTrue(schemaFiles.contains("fund/rrs_fund_pool_adjust_schema.sql"));
        assertTrue(schemaFiles.contains("fund/rrs_temp_fund_code_schema.sql"));
        // 仅保留完整建表和演示脚本，不再注册动态字段升级文件
        assertFalse(registered.contains("fund/rrs_temp_fund_code_upgrade.sql"));
        assertFalse(new File("sql/fund/rrs_temp_fund_code_upgrade.sql").exists());
        assertTrue(demoFiles.contains("fund/rrs_fundinfo_demo_data.sql"));
        assertTrue(demoFiles.contains("fund/rrs_fund_nav_demo_data.sql"));
        assertTrue(demoFiles.contains("fund/rrs_fund_pool_adjust_demo_data.sql"));
        assertFalse(new File("sql/rrs_fundinfo_schema.sql").exists());
        assertFalse(new File("sql/rrs_fundinfo_demo_data.sql").exists());
    }

    /** 验证主库批量任务排除外部导入表与基金表，且分别拆为独立任务。 */
    @Test
    public void shouldExcludeIndependentDataAndSplitTasks() {
        ScriptToolService service = new ScriptToolService();
        ReflectionTestUtils.setField(service, "sqlPath", "sql");

        // 构建数据初始化任务白名单
        Map<?, ?> taskMap = ReflectionTestUtils.invokeMethod(service, "queryTaskMap");
        Object initSchema = taskMap.get("INIT_SCHEMA");
        Object initDemo = taskMap.get("INIT_DEMO");
        Object resetAll = taskMap.get("RESET_ALL");
        Object externalImportSchema = taskMap.get("INIT_EXTERNAL_IMPORT_SCHEMA");
        Object externalImportDemo = taskMap.get("INIT_EXTERNAL_IMPORT_DEMO");
        Object fundSchema = taskMap.get("INIT_FUND_SCHEMA");
        Object fundDemo = taskMap.get("INIT_FUND_DEMO");
        Object aisSchema = taskMap.get("INIT_AIS_SCHEMA");
        Object aisDemo = taskMap.get("INIT_AIS_DEMO");
        Object clearFlow = taskMap.get("CLEAR_ADJUST_FLOW");

        assertTrue(initSchema != null);
        assertTrue(initDemo != null);
        assertTrue(resetAll != null);
        assertTrue(externalImportSchema != null);
        assertTrue(externalImportDemo != null);
        assertTrue(fundSchema != null);
        assertTrue(fundDemo != null);
        assertTrue(aisSchema != null);
        assertTrue(aisDemo != null);
        assertTrue(clearFlow != null);
        assertFalse(taskMap.containsKey("MIGRATE_STOCK_HK_MARKET"));
        assertTrue(taskMap.get("INIT_AIS") == null);
        assertTrue(taskMap.get("INIT_SECURITYINFO_SCHEMA") == null);
        // 完整重建任务排在列表首位，便于前端通栏展示
        assertEquals("RESET_ALL", taskMap.keySet().iterator().next());

        @SuppressWarnings("unchecked")
        List<String> schemaItems = (List<String>) ReflectionTestUtils.getField(initSchema, "items");
        @SuppressWarnings("unchecked")
        List<String> demoItems = (List<String>) ReflectionTestUtils.getField(initDemo, "items");
        @SuppressWarnings("unchecked")
        List<String> resetItems = (List<String>) ReflectionTestUtils.getField(resetAll, "items");
        @SuppressWarnings("unchecked")
        List<String> excluded = (List<String>) ReflectionTestUtils.getField(initSchema, "excludedItems");
        @SuppressWarnings("unchecked")
        List<String> externalSchemaItems = (List<String>) ReflectionTestUtils.getField(externalImportSchema, "items");
        @SuppressWarnings("unchecked")
        List<String> fundSchemaItems = (List<String>) ReflectionTestUtils.getField(fundSchema, "items");
        @SuppressWarnings("unchecked")
        List<String> fundDemoItems = (List<String>) ReflectionTestUtils.getField(fundDemo, "items");
        Integer schemaTableCount = (Integer) ReflectionTestUtils.getField(initSchema, "tableCount");
        Integer clearTableCount = (Integer) ReflectionTestUtils.getField(clearFlow, "tableCount");
        Integer externalImportTableCount = (Integer) ReflectionTestUtils.getField(externalImportSchema, "tableCount");
        Integer fundSchemaTableCount = (Integer) ReflectionTestUtils.getField(fundSchema, "tableCount");
        Integer fundDemoTableCount = (Integer) ReflectionTestUtils.getField(fundDemo, "tableCount");
        @SuppressWarnings("unchecked")
        List<String> unseededTables = (List<String>) ReflectionTestUtils.getField(initDemo, "unseededTables");
        @SuppressWarnings("unchecked")
        List<String> clearItems = (List<String>) ReflectionTestUtils.getField(clearFlow, "items");

        assertTrue(!schemaItems.contains("rrs_external_import_schema.sql"));
        assertTrue(!schemaItems.contains("fund/rrs_fundinfo_schema.sql"));
        assertTrue(!schemaItems.contains("fund/rrs_fund_nav_schema.sql"));
        assertTrue(!schemaItems.contains("fund/rrs_fund_pool_adjust_schema.sql"));
        assertTrue(!demoItems.contains("rrs_external_import_demo_data.sql"));
        assertTrue(!demoItems.contains("fund/rrs_fundinfo_demo_data.sql"));
        assertTrue(!demoItems.contains("fund/rrs_fund_nav_demo_data.sql"));
        assertTrue(!demoItems.contains("fund/rrs_fund_pool_adjust_demo_data.sql"));
        assertTrue(!demoItems.contains("ais_inv_analysis_demo_data.sql"));
        assertTrue(!demoItems.contains("ais_inv_ods_demo_data.sql"));
        assertTrue(!resetItems.contains("rrs_external_import_schema.sql"));
        assertTrue(!resetItems.contains("rrs_external_import_demo_data.sql"));
        assertTrue(!resetItems.contains("fund/rrs_fundinfo_schema.sql"));
        assertTrue(!resetItems.contains("fund/rrs_fund_nav_schema.sql"));
        assertTrue(!resetItems.contains("fund/rrs_fund_pool_adjust_schema.sql"));
        assertTrue(!resetItems.contains("fund/rrs_fundinfo_demo_data.sql"));
        assertTrue(!resetItems.contains("fund/rrs_fund_nav_demo_data.sql"));
        assertTrue(!resetItems.contains("fund/rrs_fund_pool_adjust_demo_data.sql"));
        assertTrue(!resetItems.contains("ais_inv_analysis_demo_data.sql"));
        assertTrue(!resetItems.contains("ais_inv_ods_demo_data.sql"));
        assertTrue(schemaItems.contains("rrs_adjust_snapshot_schema.sql"));
        assertTrue(externalSchemaItems.contains("rrs_external_import_schema.sql"));
        assertEquals(Arrays.asList("fund/rrs_fundinfo_schema.sql", "fund/rrs_temp_fund_code_schema.sql",
                "fund/rrs_fund_nav_schema.sql", "fund/rrs_fund_pool_adjust_schema.sql"), fundSchemaItems);
        assertEquals(Arrays.asList("fund/rrs_fundinfo_demo_data.sql", "fund/rrs_temp_fund_code_demo_data.sql",
                "fund/rrs_fund_nav_demo_data.sql", "fund/rrs_fund_pool_adjust_demo_data.sql"), fundDemoItems);
        // 已移除的动态字段升级文件不属于初始化任务或已排除清单
        assertFalse(fundSchemaItems.contains("fund/rrs_temp_fund_code_upgrade.sql"));
        assertFalse(schemaItems.contains("fund/rrs_temp_fund_code_upgrade.sql"));
        assertFalse(resetItems.contains("fund/rrs_temp_fund_code_upgrade.sql"));
        assertFalse(excluded.contains("fund/rrs_temp_fund_code_upgrade.sql"));
        // 主库批量任务「已排除」须标出 AIS、外部导入与基金脚本，便于页面展示
        assertTrue(excluded.contains("ais_inv_analysis_demo_data.sql"));
        assertTrue(excluded.contains("ais_inv_ods_demo_data.sql"));
        assertTrue(excluded.contains("ais_inv_analysis_schema.sql"));
        assertTrue(excluded.contains("ais_inv_ods_schema.sql"));
        assertTrue(excluded.contains("rrs_external_import_schema.sql"));
        assertTrue(excluded.contains("rrs_external_import_demo_data.sql"));
        assertTrue(excluded.contains("fund/rrs_fundinfo_schema.sql"));
        assertTrue(excluded.contains("fund/rrs_fund_nav_schema.sql"));
        assertTrue(excluded.contains("fund/rrs_fund_pool_adjust_schema.sql"));
        assertTrue(excluded.contains("fund/rrs_fundinfo_demo_data.sql"));
        assertTrue(excluded.contains("fund/rrs_fund_nav_demo_data.sql"));
        assertTrue(excluded.contains("fund/rrs_fund_pool_adjust_demo_data.sql"));
        @SuppressWarnings("unchecked")
        List<String> resetExcluded = (List<String>) ReflectionTestUtils.getField(resetAll, "excludedItems");
        assertTrue(resetExcluded.contains("ais_inv_analysis_demo_data.sql"));
        assertTrue(resetExcluded.contains("ais_inv_ods_demo_data.sql"));
        // 表数/文件数随脚本增减变化，只断言与清单动态一致，避免硬编码漂移
        assertTrue(schemaTableCount != null && schemaTableCount > 0);
        assertEquals(Integer.valueOf(1), externalImportTableCount);
        assertEquals(Integer.valueOf(9), fundSchemaTableCount);
        assertEquals(Integer.valueOf(10), fundDemoTableCount);
        assertEquals(Integer.valueOf(clearItems.size()), clearTableCount);
        assertTrue(clearItems.contains("ip_adjust_security_snapshot"));
        assertTrue(clearItems.contains("ip_adjust_security_snapshot_crmw"));
        assertTrue(!clearItems.contains("ip_adjust_log_fund"));
        assertTrue(!clearItems.contains("ip_adjust_step_fund"));
        assertTrue(!clearItems.contains("ip_pool_status_fund"));
        assertTrue(!clearItems.contains("ip_adjust_fund_snapshot"));
        assertTrue(clearItems.contains("rrs_temp_fund_code_update_log"));
        assertFalse(clearItems.contains("rrs_temp_fund_code"));
        assertFalse(clearItems.contains("rrs_temp_fund_code_evt"));
        assertEquals(schemaItems.size(), ((List<?>) ReflectionTestUtils.invokeMethod(service, "queryRrsSchemaFiles")).size());
        // 导入临时表不灌数据，申请快照随调库 Demo 一起初始化
        assertTrue(unseededTables.contains("sys_imp_tmp"));
        assertTrue(unseededTables.contains("sys_imp_tmp_detl"));
        assertFalse(unseededTables.contains("ip_adjust_security_snapshot"));
        assertFalse(unseededTables.contains("ip_adjust_security_snapshot_crmw"));
        assertTrue(unseededTables.size() >= 2);
    }

    /** 验证 Demo 场景清单覆盖主要业务链路。 */
    @Test
    public void shouldExposeExpandedDemoScenes() {
        ScriptToolService service = new ScriptToolService();
        @SuppressWarnings("unchecked")
        Map<String, ?> sceneMap = (Map<String, ?>) ReflectionTestUtils.invokeMethod(service, "queryDemoSceneMap");
        assertTrue(sceneMap.size() >= 14);
        assertTrue(sceneMap.containsKey("security-pending-review"));
        assertTrue(sceneMap.containsKey("security-final-reject"));
        assertTrue(sceneMap.containsKey("security-outbound-approved"));
        assertTrue(sceneMap.containsKey("security-withdrawn"));
        assertTrue(sceneMap.containsKey("forbidden-company-pending"));
        assertTrue(sceneMap.containsKey("forbidden-observe-pending"));
        assertTrue(sceneMap.containsKey("forbidden-restricted-pending"));
        assertTrue(sceneMap.containsKey("forbidden-company-approved"));
        assertTrue(sceneMap.containsKey("forbidden-abs-pending"));
        assertTrue(sceneMap.containsKey("crmw-pending-review"));
        assertTrue(sceneMap.containsKey("crmw-approved-history"));
        assertTrue(sceneMap.containsKey("grade-rule-alert-pending"));
        @SuppressWarnings("unchecked")
        List<String> forbiddenSql = (List<String>) ReflectionTestUtils.invokeMethod(service, "buildDemoSceneStatements", "forbidden-company-pending");
        assertTrue(forbiddenSql.toString().contains("wf_flow_definition f ON f.id = 113"));
        assertTrue(forbiddenSql.toString().contains("n.flow_id = 113"));
    }

    /** 验证模块编码/名称映射覆盖新模块。 */
    @Test
    public void shouldResolveModuleNamesForNewModules() {
        ScriptToolService service = new ScriptToolService();
        assertEquals("scheduled-task", ReflectionTestUtils.invokeMethod(service, "resolveModuleCode", "rrs_scheduled_task_schema.sql"));
        assertEquals("定时任务配置", ReflectionTestUtils.invokeMethod(service, "resolveModuleName", "rrs_scheduled_task_demo_data.sql"));
        assertEquals("import-temp", ReflectionTestUtils.invokeMethod(service, "resolveModuleCode", "rrs_import_temp_schema.sql"));
        assertEquals("Excel 导入临时表", ReflectionTestUtils.invokeMethod(service, "resolveModuleName", "rrs_import_temp_schema.sql"));
        assertEquals("adjust-snapshot", ReflectionTestUtils.invokeMethod(service, "resolveModuleCode", "rrs_adjust_snapshot_schema.sql"));
        assertEquals("调库信息快照", ReflectionTestUtils.invokeMethod(service, "resolveModuleName", "rrs_adjust_snapshot_schema.sql"));
        assertEquals("fund-info", ReflectionTestUtils.invokeMethod(service, "resolveModuleCode", "fund/rrs_fundinfo_schema.sql"));
        assertEquals("基金基础信息", ReflectionTestUtils.invokeMethod(service, "resolveModuleName", "fund/rrs_fundinfo_demo_data.sql"));
        assertEquals("fund-nav", ReflectionTestUtils.invokeMethod(service, "resolveModuleCode", "fund/rrs_fund_nav_schema.sql"));
        assertEquals("基金净值数据", ReflectionTestUtils.invokeMethod(service, "resolveModuleName", "fund/rrs_fund_nav_demo_data.sql"));
        assertEquals("fund-adjust", ReflectionTestUtils.invokeMethod(service, "resolveModuleCode", "fund/rrs_fund_pool_adjust_schema.sql"));
        assertEquals("基金调库数据", ReflectionTestUtils.invokeMethod(service, "resolveModuleName", "fund/rrs_fund_pool_adjust_demo_data.sql"));
        Map<?, ?> moduleTaskMap = ReflectionTestUtils.invokeMethod(service, "queryModuleTaskMap");
        assertTrue(moduleTaskMap.containsKey("fund-info"));
        assertTrue(moduleTaskMap.containsKey("fund-nav"));
        assertTrue(moduleTaskMap.containsKey("fund-adjust"));
        assertTrue(moduleTaskMap.containsKey("temp-fund-code"));
        // 完整建表脚本与演示脚本均归属普通临时代码模块
        assertEquals("temp-fund-code", ReflectionTestUtils.invokeMethod(service,
                "resolveModuleCode", "fund/rrs_temp_fund_code_schema.sql"));
        assertEquals("基金临时代码", ReflectionTestUtils.invokeMethod(service,
                "resolveModuleName", "fund/rrs_temp_fund_code_demo_data.sql"));
        // 移除动态升级后不再向脚本工具暴露独立升级入口
        assertFalse(moduleTaskMap.containsKey("temp-fund-code-upgrade"));
    }

    /** 验证关闭开关后写操作被拒绝。 */
    @Test
    public void shouldRejectWriteWhenScriptToolDisabled() {
        ScriptToolService service = new ScriptToolService();
        ReflectionTestUtils.setField(service, "scriptEnabled", Boolean.FALSE);
        ScriptToolReq req = new ScriptToolReq();
        req.setTaskCode("INIT_SCHEMA");
        req.setConfirmText("INIT_SCHEMA");
        try {
            service.executeScriptTask(req);
            org.junit.Assert.fail("关闭开关后应拒绝执行");
        } catch (BizException e) {
            assertTrue(e.getMessage().contains("脚本工具已禁用"));
        }
        assertFalse(service.isScriptToolEnabled());
    }

    /** 验证重置选中表时会执行带前置注释的 Demo 插入语句。 */
    @Test
    public void shouldExecuteCommentedDemoInsertForSelectedTable() throws Exception {
        ScriptToolService service = new ScriptToolService();
        Statement statement = mock(Statement.class);
        List<String> statements = Arrays.asList(
                "-- 选择数据库\nUSE `znty_rrs`",
                "-- 恢复调库日志演示数据\nINSERT INTO `ip_adjust_log` (`id`) VALUES (1)",
                "-- 未选中的证券主数据\nINSERT INTO `rrs_securityinfo` (`wind_code`) VALUES ('TMP001')"
        );
        Set<String> selectedTableKeys = new HashSet<>(Collections.singletonList("znty_rrs.ip_adjust_log"));
        List<String> executedItems = new ArrayList<>();

        // 执行选中表对应的 Demo 数据语句
        ReflectionTestUtils.invokeMethod(service, "executeSelectedDemoStatements", statement, statements,
                "rrs_security_pool_adjust_demo_data.sql", selectedTableKeys, executedItems);

        verify(statement, atLeastOnce()).execute("USE `znty_rrs`");
        verify(statement).execute("INSERT INTO `ip_adjust_log` (`id`) VALUES (1)");
        verify(statement, never()).execute("INSERT INTO `rrs_securityinfo` (`wind_code`) VALUES ('TMP001')");
        assertEquals(Collections.singletonList(
                "rrs_security_pool_adjust_demo_data.sql -> znty_rrs.ip_adjust_log"), executedItems);
    }

    /** 验证基金调库运行态一键清空任务已注册，且仅清理基金四张运行表与基金日志附件关联 */
    @Test
    public void shouldRegisterAndExecuteClearFundAdjustFlowTask() throws Exception {
        ScriptToolService service = new ScriptToolService();
        ReflectionTestUtils.setField(service, "sqlPath", "sql");
        DataSource source = mock(DataSource.class);
        Connection connection = mock(Connection.class);
        Statement statement = mock(Statement.class);
        when(source.getConnection()).thenReturn(connection);
        when(connection.createStatement()).thenReturn(statement);
        when(connection.prepareStatement(anyString())).thenReturn(mock(PreparedStatement.class));
        ReflectionTestUtils.setField(service, "dataSource", source);

        List<ScriptTaskDto> tasks = service.queryScriptTaskList(new ScriptToolReq());
        ScriptTaskDto clearFund = tasks.stream()
                .filter(task -> "CLEAR_FUND_ADJUST_FLOW".equals(task.getTaskCode()))
                .findFirst()
                .orElse(null);
        assertTrue("应注册 CLEAR_FUND_ADJUST_FLOW 任务", clearFund != null);
        assertEquals("CLEAR_FUND_ADJUST_FLOW", clearFund.getConfirmText());
        assertEquals(Integer.valueOf(5), clearFund.getTableCount());
        assertEquals(Arrays.asList("ip_adjust_fund_snapshot", "ip_adjust_step_fund", "ip_pool_status_fund",
                "ip_adjust_log_fund", "sys_attachment(table_name=ip_adjust_log_fund)"), clearFund.getItems());

        ScriptToolReq req = new ScriptToolReq();
        req.setTaskCode("CLEAR_FUND_ADJUST_FLOW");
        req.setConfirmText("CLEAR_FUND_ADJUST_FLOW");
        ScriptExecuteResultDto result = service.executeScriptTask(req);
        assertEquals(result.getErrorMessage(), "success", result.getStatus());
        verify(statement).execute("DELETE FROM `znty_rrs`.`sys_attachment` WHERE `table_name` = 'ip_adjust_log_fund'");
        verify(statement).execute("TRUNCATE TABLE `ip_adjust_fund_snapshot`");
        verify(statement).execute("TRUNCATE TABLE `ip_adjust_step_fund`");
        verify(statement).execute("TRUNCATE TABLE `ip_pool_status_fund`");
        verify(statement).execute("TRUNCATE TABLE `ip_adjust_log_fund`");
    }

    /** 验证业务完整性规则覆盖基金/股票运行态及快照，且 my-security 按证券大类核对债券/基金/股票主档不误报 */
    @Test
    public void shouldCoverFundStockIntegrityRulesAndMultiAssetMySecurityCheck() throws Exception {
        ScriptToolService service = new ScriptToolService();
        @SuppressWarnings("unchecked")
        List<?> rules = (List<?>) ReflectionTestUtils.invokeMethod(service, "queryIntegrityRules");
        Set<String> codes = new HashSet<>();
        String mySecuritySql = null;
        for (Object rule : rules) {
            String code = (String) ReflectionTestUtils.getField(rule, "code");
            codes.add(code);
            if ("my-security".equals(code)) {
                mySecuritySql = (String) ReflectionTestUtils.getField(rule, "sql");
            }
        }
        for (String expectedCode : Arrays.asList(
                "fund-adjust-step-log", "fund-adjust-step-batch", "fund-pool-status-log",
                "fund-adjust-snapshot-log", "fund-pool-status-audit", "fund-pool-status-duplicate",
                "fund-pool-status-pool",
                "stock-adjust-step-log", "stock-adjust-step-batch", "stock-pool-status-log",
                "stock-adjust-snapshot-log", "stock-pool-status-audit", "stock-pool-status-duplicate",
                "stock-pool-status-pool",
                "my-security")) {
            assertTrue("缺少健康检查规则: " + expectedCode, codes.contains(expectedCode));
        }
        assertTrue(mySecuritySql != null && mySecuritySql.contains("rrs_fundinfo") && mySecuritySql.contains("rrs_stockinfo"));

        // Java 11+ 环境在内存库实测 my-security SQL：债券/基金/股票有效收藏均不触发警告，仅缺失主档的记录命中
        String version = System.getProperty("java.specification.version");
        int major = Integer.parseInt(version.startsWith("1.") ? version.substring(2) : version);
        if (major >= 11) {
            try (Connection conn = DriverManager.getConnection(
                    "jdbc:h2:mem:my_sec_integrity_" + System.nanoTime() + ";MODE=MySQL;DATABASE_TO_UPPER=false",
                    "sa", "");
                 Statement stmt = conn.createStatement()) {
                stmt.execute("CREATE SCHEMA znty_rrs");
                stmt.execute("CREATE TABLE znty_rrs.dict_security_type (security_type VARCHAR(64), category_type VARCHAR(32), is_deleted INT)");
                stmt.execute("CREATE TABLE znty_rrs.rrs_securityinfo (wind_code VARCHAR(100))");
                stmt.execute("CREATE TABLE znty_rrs.rrs_fundinfo (fund_code VARCHAR(100), is_deleted INT)");
                stmt.execute("CREATE TABLE znty_rrs.rrs_stockinfo (stock_code VARCHAR(100), is_deleted INT)");
                stmt.execute("CREATE TABLE znty_rrs.my_security_pool (security_code VARCHAR(100), security_type VARCHAR(32))");
                stmt.execute("INSERT INTO znty_rrs.dict_security_type VALUES ('mtn','bond',0),('open_fund','fund',0),('a_share','stock',0)");
                stmt.execute("INSERT INTO znty_rrs.rrs_securityinfo VALUES ('MTN001.IB')");
                stmt.execute("INSERT INTO znty_rrs.rrs_fundinfo VALUES ('FUND_LONG_CODE_000000000000000000000001.OF',0)");
                stmt.execute("INSERT INTO znty_rrs.rrs_stockinfo VALUES ('600001.SH',0)");
                stmt.execute("INSERT INTO znty_rrs.my_security_pool VALUES ('MTN001.IB','mtn'),('FUND_LONG_CODE_000000000000000000000001.OF','open_fund'),('600001.SH','a_share')");
                try (ResultSet rs = stmt.executeQuery(mySecuritySql)) {
                    assertTrue(rs.next());
                    assertEquals(0L, rs.getLong(1));
                }
                // 插入一条缺失基金主档的孤儿收藏，应精准检出 1 条异常
                stmt.execute("INSERT INTO znty_rrs.my_security_pool VALUES ('MISSING_FUND.OF','open_fund')");
                try (ResultSet rs = stmt.executeQuery(mySecuritySql)) {
                    assertTrue(rs.next());
                    assertEquals(1L, rs.getLong(1));
                }
            }
        }
    }

    /** 递归收集 sql/ 目录下的 SQL 相对路径，并统一使用正斜杠。 */
    private static void collectSqlRelativePaths(File root, File current, Set<String> result) {
        File[] files = current.listFiles();
        if (files == null) {
            return;
        }
        for (File file : files) {
            if (file.isDirectory()) {
                collectSqlRelativePaths(root, file, result);
            } else if (file.getName().endsWith(".sql")) {
                String relativePath = root.toPath().relativize(file.toPath()).toString();
                result.add(relativePath.replace(File.separatorChar, '/'));
            }
        }
    }
}
