package com.znty.rrs.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.github.pagehelper.PageHelper;
import com.github.pagehelper.PageInterceptor;
import com.znty.rrs.common.PageResult;
import com.znty.rrs.entity.bo.*;
import com.znty.rrs.entity.excelimport.AssetExcelClearReq;
import com.znty.rrs.entity.excelimport.ExcelImportCheckReq;
import com.znty.rrs.entity.securitypoolexcelimport.SecurityPoolExcelImportCheckItemDto;
import com.znty.rrs.entity.securitypoolexcelimport.SecurityPoolExcelImportDto;
import com.znty.rrs.entity.securitypoolexcelimport.SecurityPoolExcelImportReq;
import com.znty.rrs.entity.stockpooladjust.*;
import com.znty.rrs.entity.investmentpool.InvestmentPoolDto;
import com.znty.rrs.entity.stockpoolexcelimport.*;
import java.io.ByteArrayOutputStream;
import com.znty.rrs.exception.BizException;
import com.znty.rrs.mapper.*;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.datasource.unpooled.UnpooledDataSource;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.LocalCacheScope;
import org.apache.ibatis.session.SqlSessionFactory;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.mybatis.spring.SqlSessionTemplate;
import org.mybatis.spring.transaction.SpringManagedTransactionFactory;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.mock.web.MockMultipartFile;
import org.mockito.AdditionalAnswers;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** 使用真实 Mapper、内存事务和主行锁验证股票Excel来源整批提交、复核和审批落池。 */
public class StockPoolAdjustExcelSubmitServiceTest {
    /** 每个测试独立的附件存储目录，结束后由 JUnit 清理。 */
    @Rule public TemporaryFolder uploadDirectory = new TemporaryFolder();
    /** 独立内存数据库。 */
    private JdbcTemplate jdbc;
    /** 事务管理器，所有写入通过服务代理提交。 */
    private DataSourceTransactionManager transactions;
    /** 真实股票调整 Mapper。 */
    private StockPoolAdjustMapper adjustments;
    /** 真实池规则和权限查询，仅路径展示隔离H2递归语法差异。 */
    private InvestmentPoolMapper pools;
    /** 真实申请服务。 */
    private StockPoolAdjustService apply;

    /** 真实审批服务。 */
    private StockPoolAdjustFlowService audit;
    /** 真实公共附件服务。 */
    private SysAttachmentService attachments;
    /** 流程配置使用受控节点，业务 Mapper 和事务均为真实实现。 */
    private FlowMapper flows;
    /** 内存 Mapper 会话模板。 */
    private SqlSessionTemplate session;
    /** 所有审批处理人，测试会签时增加第二位。 */
    private List<NodeApprovalHandlerBo> handlers;

    /** 创建六张股票表及依赖的公共表，仅在 H2 中执行 DDL。 */
    @Before public void setUp() throws Exception {
        // 防止使用模拟 Mapper 的其他测试遗留分页线程状态。
        PageHelper.clearPage();
        UnpooledDataSource source = new UnpooledDataSource("org.h2.Driver",
                "jdbc:h2:mem:stock" + System.nanoTime() + ";MODE=MySQL;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=10000", "sa", "");
        jdbc = new JdbcTemplate(source);
        transactions = new DataSourceTransactionManager(source);
        Configuration config = new Configuration(new Environment("test", new SpringManagedTransactionFactory(), source));
        config.setMapUnderscoreToCamelCase(true);
        config.setLocalCacheScope(LocalCacheScope.STATEMENT);
        PageInterceptor paging = new PageInterceptor();
        Properties properties = new Properties(); properties.setProperty("helperDialect", "h2");
        paging.setProperties(properties); config.addInterceptor(paging);
        for (String name : Arrays.asList("StockPoolAdjust", "InvestmentPool", "SysAttachment", "Report",
                "StockPoolExcelImport", "ExcelImportCheckSnapshot")) {
            String resource = "mapper/" + name + "Mapper.xml";
            try (InputStream stream = getClass().getClassLoader().getResourceAsStream(resource)) {
                new XMLMapperBuilder(stream, config, resource, config.getSqlFragments()).parse();
            }
        }
        SqlSessionFactory factory = new SqlSessionFactoryBuilder().build(config);
        session = new SqlSessionTemplate(factory);
        // 从真正的股票 DDL 提取建表，排除真实数据库 USE、清空及 MySQL 表选项。
        for (String name : Arrays.asList("stock/rrs_stockinfo_schema.sql", "stock/rrs_stock_pool_adjust_schema.sql",
                "rrs_pool_init_schema.sql", "rrs_sys_attachment_schema.sql", "rrs_import_temp_schema.sql")) {
            String ddl = new String(Files.readAllBytes(Paths.get("sql", name)), StandardCharsets.UTF_8);
            Matcher matcher = Pattern.compile("(?is)CREATE TABLE.*?;").matcher(ddl);
            while (matcher.find()) {
                String table = matcher.group().replaceAll("(?is)\\)\\s*ENGINE\\s*=.*", ")")
                        .replaceAll("(?i)\\bJSON\\b", "VARCHAR(4000)");
                jdbc.execute(table);
            }
        }
        sql("CREATE TABLE dict_security_type(security_type VARCHAR(32),security_type_name VARCHAR(60),category_type VARCHAR(20),sort_order INT,is_deleted INT)",
                "INSERT INTO dict_security_type VALUES('stock_a','A股','stock',1,0),('fund','基金','fund',2,0)",
                "CREATE SCHEMA ais_inv_analysis",
                "CREATE TABLE ais_inv_analysis.t_sys_user_role(user_id BIGINT,role_id BIGINT)",
                "CREATE TABLE ais_inv_analysis.t_sys_role(id BIGINT,enable INT)",
                "CREATE TABLE wf_flow_definition(id BIGINT PRIMARY KEY,flow_key VARCHAR(40),name VARCHAR(40),description VARCHAR(40),is_deleted INT)",
                "CREATE TABLE wf_flow_node(id BIGINT PRIMARY KEY,flow_id BIGINT)",
                "INSERT INTO wf_flow_definition VALUES(10,'stock_normal','股票一般','股票',0),(20,'stock_fast','股票快速','股票',0)",
                "INSERT INTO wf_flow_node VALUES(101,10),(102,10),(103,10),(104,10),(105,10),(201,20),(202,20),(205,20)");
        stock("600001.SH"); stock("600002.SH"); stock("600003.SH");
        for (int id=1; id<=3; id++) {
            jdbc.update("INSERT INTO ip_investment_pool(id,pool_name,pool_code,pool_type,pool_category,market_codes,variety_codes,status,is_deleted,in_flow_id,in_flow_key,out_flow_id,out_flow_key,simple_in_flow_id,simple_in_flow_key,simple_out_flow_id,simple_out_flow_key,in_report_restriction,out_report_restriction) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
                    id,"股票池"+id,"stock_"+id,"stock","stock","[\"SSE\"]","[\"stock\"]","enabled",0,10,"stock_normal",10,"stock_normal",20,"stock_fast",20,"stock_fast","none","none");
        }
        adjustments = session.getMapper(StockPoolAdjustMapper.class);
        pools = mock(InvestmentPoolMapper.class, AdditionalAnswers.delegatesTo(session.getMapper(InvestmentPoolMapper.class)));
        List<InvestmentPoolDto> pathsForDisplay = new ArrayList<>();
        for (long id = 1; id <= 3; id++) {
            InvestmentPoolDto row = new InvestmentPoolDto();
            row.setId(id); row.setPoolFullName("股票库/股票池" + id); pathsForDisplay.add(row);
        }
        doReturn(pathsForDisplay).when(pools).queryPoolFullNameList();
        InvestmentPoolService paths = mock(InvestmentPoolService.class);
        Map<Long,String> names = new HashMap<>(); names.put(1L,"股票池1"); names.put(2L,"股票池2"); names.put(3L,"股票池3");
        when(paths.queryPoolFullNameMap()).thenReturn(names);
        attachments = new SysAttachmentService();
        ReflectionTestUtils.setField(attachments,"sysAttachmentMapper",session.getMapper(SysAttachmentMapper.class));
        ReflectionTestUtils.setField(attachments,"storagePath",uploadDirectory.getRoot().getAbsolutePath());
        ReportService reports = new ReportService();
        ReflectionTestUtils.setField(reports,"reportMapper",session.getMapper(ReportMapper.class));
        ReflectionTestUtils.setField(reports,"sysAttachmentService",attachments);
        ReflectionTestUtils.setField(reports,"investmentPoolService",paths);
        flows = mock(FlowMapper.class); handlers = new ArrayList<>();
        configureFlow(10L,false,"preempt"); configureFlow(20L,true,"preempt");
        apply = new StockPoolAdjustService();
        ReflectionTestUtils.setField(apply,"stockPoolAdjustMapper",adjustments);
        ReflectionTestUtils.setField(apply,"investmentPoolMapper",pools);
        ReflectionTestUtils.setField(apply,"investmentPoolService",paths);
        ReflectionTestUtils.setField(apply,"flowMapper",flows);
        ReflectionTestUtils.setField(apply,"sysAttachmentService",attachments);
        ReflectionTestUtils.setField(apply,"reportService",reports);
        apply = transactional(apply);
        audit = new StockPoolAdjustFlowService();
        ReflectionTestUtils.setField(audit,"stockPoolAdjustMapper",adjustments);
        ReflectionTestUtils.setField(audit,"flowMapper",flows);
        ReflectionTestUtils.setField(audit,"stockPoolAdjustService",apply);
        ReflectionTestUtils.setField(audit,"sysAttachmentService",attachments);
        ReflectionTestUtils.setField(audit,"investmentPoolMapper",pools);
        audit = transactional(audit);
    }





















































    /** 联动池停用时保留关系项提示，整组可提交 */
    @Test public void disabledRelationPoolShouldRemainAdjustableWithWarning() throws Exception {
        sql("INSERT INTO ip_pool_relation(pool_id,relation_type,relation_pool_id,is_deleted) VALUES(1,'in_linked',2,0)",
                "UPDATE ip_investment_pool SET status='disabled' WHERE id=2");
        StockPoolExcelImportService imports = importService();
        StockPoolExcelImportReq req = upload(imports, false, true, "in", "600001.SH");
        StockPoolExcelImportDto checked = imports.checkImport(req);
        assertThat(checked.getCheckItems()).hasSize(2);
        assertThat(checked.getCheckItems()).anySatisfy(row -> {
            assertThat(row.getItemTag()).isEqualTo("linkage");
            assertThat(row.isCanAdjust()).isTrue();
            assertThat(row.getWarnings()).contains("投资池未启用");
        });
        imports.submitImport(req);
        assertThat(count("ip_adjust_log_stock")).isEqualTo(2);
        audit.submitAdjustAudit(auditReq(batchGroup("600001.SH"), "5", "approve"));
        assertThat(count("ip_pool_status_stock")).isEqualTo(2);
    }

    /** 市场不匹配和退市可勾选，已在目标池和在途的记录仍不可调整 */
    @Test
    public void stockExcelShouldShowMarketAndDelistingWarningsAndKeepStateBlockers() throws Exception {
        sql("UPDATE rrs_stockinfo SET market_code='HKEX',security_status='D' WHERE stock_code='600001.SH'",
                "INSERT INTO ip_pool_status_stock(stock_code,target_pool_id,audit_status,is_deleted) VALUES('600002.SH',2,'20',0)",
                "INSERT INTO ip_pool_relation(pool_id,relation_type,relation_pool_id,is_deleted) VALUES(1,'in_linked',2,0)");
        StockPoolExcelImportService imports = importService();
        StockPoolExcelImportReq req = upload(imports, false, false, "in", "600001.SH", "600002.SH");
        StockPoolExcelImportDto checked = imports.checkImport(req);
        assertThat(checked.isHasAdjustTips()).isTrue();
        assertThat(checked.getCheckItems()).filteredOn(StockPoolExcelImportCheckItemDto::isCanAdjust).singleElement()
                .satisfies(row -> assertThat(row.getWarnings()).contains("股票市场不在投资池允许范围内", "已终止或退市股票不能发起调库"));
        assertThat(checked.getCheckItems()).filteredOn(row -> !row.isCanAdjust()).singleElement()
                .satisfies(row -> assertThat(row.getFailReasons()).contains("股票已在目标投资池中"));
        assertThat(jdbc.queryForObject("SELECT chk_dscr FROM sys_imp_tmp_detl WHERE imp_id=? AND fld001='600001.SH'",
                String.class, req.getImpId())).contains("调整提示", "市场", "退市");

        assertThat(imports.submitImport(req).getLogIds()).hasSize(1);
        StockPoolExcelImportReq pendingReq = upload(imports, false, true, "in", "600001.SH");
        assertThat(imports.checkImport(pendingReq).getCheckItems()).hasSize(2).noneMatch(StockPoolExcelImportCheckItemDto::isCanAdjust);
        audit.submitAdjustAudit(auditReq(batchGroup("600001.SH"), "5", "approve"));
        assertThat(count("ip_pool_status_stock")).isEqualTo(2);
    }

    /** 独立清空先拦截整个失败批次，全部通过后才按专用流程写库 */
    @Test
    public void standaloneClearShouldUseDedicatedDirectFlowAndRejectLargerInvalidBatch() {
        importService();
        sql("INSERT INTO ip_pool_status_stock(stock_code,target_pool_id,audit_status,is_deleted) VALUES"
                + "('600001.SH',1,'20',0),('600002.SH',2,'20',0)",
                "UPDATE ip_investment_pool SET out_report_restriction='any' WHERE id=2");
        configureFlow(127L, true, "preempt");
        FlowDefinitionBo direct = flows.queryFlowById(127L);
        direct.setFlowKey("stock:no-approval");
        when(flows.queryActiveFlowByKey("stock:no-approval")).thenReturn(direct);
        AssetExcelClearService target = new AssetExcelClearService();
        ReflectionTestUtils.setField(target, "investmentPoolMapper", pools);
        ReflectionTestUtils.setField(target, "stockPoolExcelImportMapper", session.getMapper(StockPoolExcelImportMapper.class));
        ReflectionTestUtils.setField(target, "stockPoolAdjustService", apply);
        AssetExcelClearService clearing = transactional(target);
        AssetExcelClearReq req = new AssetExcelClearReq();
        req.setPoolIds(Arrays.asList(1L, 2L));
        req.setCurrentUserId("1");
        req.setCurrentUserName("管理员");
        assertThat(clearing.queryClearPoolList(req, "stock")).anyMatch(pool -> pool.getId() == 1L && pool.getMemberCount() == 1);

        assertThatThrownBy(() -> clearing.clearPools(req, "stock")).isInstanceOf(BizException.class)
                .hasMessageContaining("报告");
        assertThat(count("ip_adjust_log_stock")).isZero();
        assertThat(jdbc.queryForList("SELECT is_deleted FROM ip_pool_status_stock", Integer.class)).containsOnly(0);

        sql("UPDATE ip_investment_pool SET out_report_restriction='none' WHERE id=2");
        List<Long> ids = clearing.clearPools(req, "stock");
        assertThat(ids).hasSize(2);
        assertThat(jdbc.queryForList("SELECT audit_status FROM ip_adjust_log_stock", String.class)).containsOnly("20");
        assertThat(jdbc.queryForList("SELECT flow_key FROM ip_adjust_log_stock", String.class)).containsOnly("stock:no-approval");
        assertThat(jdbc.queryForList("SELECT adjust_type FROM ip_adjust_log_stock", String.class)).containsOnly("清空目标池");
        assertThat(jdbc.queryForList("SELECT is_deleted FROM ip_pool_status_stock", Integer.class)).containsOnly(1);
    }

    /** 显式调出已不在目标池的股票时只记录通过日志 */
    @Test
    public void excelShouldAllowDirectOutboundWhenStockIsAlreadyAbsent() throws Exception {
        sql("UPDATE ip_investment_pool SET batch_out_flow_id=20,batch_out_flow_key='stock_fast' WHERE id=1");
        StockPoolExcelImportService imports = importService();
        StockPoolExcelImportReq req = upload(imports, false, false, "out", "600001.SH");
        StockPoolExcelImportCheckItemDto row = imports.checkImport(req).getCheckItems().get(0);
        assertThat(row.isCanAdjust()).isTrue();
        assertThat(row.getWarnings()).contains("股票当前不在目标投资池中");

        assertThat(imports.submitImport(req).getLogIds()).hasSize(1);
        assertThat(jdbc.queryForObject("SELECT audit_status FROM ip_adjust_log_stock", String.class)).isEqualTo("20");
        assertThat(count("ip_pool_status_stock")).isZero();
    }

    /** 同股票不同顶级池组的目标池在写入前全部复核，来源行独立审批且提交不落池 */
    @Test public void importShouldPrepareAllSourcesBeforeWritingAndApplyOnlyAtApproval() throws Exception {
        StockPoolExcelImportService imports = importService();
        sql("INSERT INTO ip_investment_pool(id,pool_name,pool_category,status,is_deleted) VALUES(11,'股票库二','stock','enabled',0)",
                "UPDATE ip_investment_pool SET parent_id=11 WHERE id=2");
        StockPoolExcelImportReq req = upload(imports, false, false, "in", "600001.SH", "600001.SH");
        jdbc.update("UPDATE sys_imp_tmp_detl SET fld003='股票库二' WHERE imp_id=? AND fld004='股票池2'", req.getImpId());
        StockPoolExcelImportDto checked = imports.checkImport(req);
        assertThat(checked.getCheckItems()).allMatch(StockPoolExcelImportCheckItemDto::isCanAdjust);
        StockPoolExcelImportDto submitted = imports.submitImport(req);
        assertThat(submitted.getAdjustBatchNoList()).hasSize(2).doesNotHaveDuplicates();
        assertThat(jdbc.queryForList("SELECT adjust_type FROM ip_adjust_log_stock", String.class)).containsOnly("Excel导入");
        assertThat(jdbc.queryForList("SELECT audit_status FROM ip_adjust_log_stock", String.class)).containsOnly("00");
        assertThat(count("ip_pool_status_stock")).isZero();
        assertThatThrownBy(() -> imports.submitImport(req)).isInstanceOf(BizException.class).hasMessageContaining("已提交");
        for (int index = 0; index < submitted.getLogIds().size(); index++) {
            StockAdjustSubmitDto group = new StockAdjustSubmitDto();
            group.setAdjustLogIds(Collections.singletonList(submitted.getLogIds().get(index)));
            group.setAdjustBatchNos(Collections.singletonList(submitted.getAdjustBatchNoList().get(index)));
            audit.submitAdjustAudit(auditReq(group, "5", "approve"));
        }
        assertThat(count("ip_pool_status_stock")).isEqualTo(2);
    }

    /** 验证新版本分页、旧版本拒绝及整批提交 */
    @Test public void pagedImportShouldKeepWholeBatchSubmitAndRejectStaleVersion() throws Exception {
        StockPoolExcelImportService imports = importService();
        StockPoolExcelImportReq req = upload(imports, false, false, "in", "600001.SH", "600001.SH");
        req.setPagedCheckResults(true);
        StockPoolExcelImportDto checked = imports.checkImport(req);
        assertThat(checked.getCheckVersion()).isNotBlank();
        assertThat(checked.getCheckItems()).isNull();
        assertThat(checked.getCheckPassCount()).isEqualTo(2);
        req.setCheckVersion(checked.getCheckVersion());
        req.setPageSize(1);
        assertThat(imports.queryCheckPage(req).getTotal()).isEqualTo(2);
        assertThat(imports.queryCheckPage(req).getRecords()).hasSize(1);
        assertThat(jdbc.queryForObject("SELECT result_json FROM sys_imp_tmp", String.class))
                .contains("firstResultId", "lastResultId").doesNotContain("checkItems");
        StockPoolExcelImportDto rechecked = imports.checkImport(req);
        assertThat(rechecked.getCheckVersion()).isNotEqualTo(checked.getCheckVersion());
        assertThat(count("sys_imp_tmp_chk_detl")).isEqualTo(2);
        assertThatThrownBy(() -> imports.submitImport(req)).isInstanceOf(BizException.class)
                .hasMessageContaining("校验结果已更新");
        assertThat(count("ip_adjust_log_stock")).isZero();
        req.setCheckVersion(rechecked.getCheckVersion());
        assertThat(imports.submitImport(req).getLogIds()).hasSize(2);
        assertThat(jdbc.queryForList("SELECT audit_status FROM ip_adjust_log_stock", String.class)).containsOnly("00");
        assertThat(jdbc.queryForList("SELECT save_rslt FROM sys_imp_tmp_detl", String.class)).containsOnly("1");
        assertThat(count("ip_pool_status_stock")).isZero();
    }

    /** 仅提交跨页勾选的股票，回填对应来源及实际审批步骤 */
    @Test public void pagedImportShouldSubmitOnlySelectedResult() throws Exception {
        StockPoolExcelImportService imports = importService();
        StockPoolExcelImportReq req = upload(imports, false, false, "in", "600001.SH", "600002.SH");
        req.setPagedCheckResults(true);
        req.setCheckVersion(imports.checkImport(req).getCheckVersion());
        req.setSelectAllResults(false);
        assertThatThrownBy(() -> imports.submitImport(req)).isInstanceOf(BizException.class)
                .hasMessageContaining("没有可提交");
        req.setPageSize(1);
        req.setPageIndex(2);
        String secondId = imports.queryCheckPage(req).getRecords().get(0).get("checkResultId").asText();
        req.setSelectionResultIds(Collections.singletonList(secondId));
        StockPoolAdjustMapper observed = observeAdjustments();
        StockPoolExcelImportDto submitted = imports.submitImport(req);
        assertThat(submitted.getLogIds()).hasSize(1);
        assertThat(jdbc.queryForList("SELECT stock_code FROM ip_adjust_log_stock", String.class)).containsExactly("600002.SH");
        assertThat(jdbc.queryForList("SELECT save_rslt FROM sys_imp_tmp_detl ORDER BY row_no", String.class))
                .containsExactly("0", "1");
        assertThat(jdbc.queryForList("SELECT DISTINCT adjust_log_id FROM ip_adjust_step_stock", Long.class))
                .containsExactlyElementsOf(submitted.getLogIds());
        verify(observed).queryExcelStateList(anyList(), eq("1"), any());
        verify(observed, never()).queryStockHasPendingProcess(any(), any(), any());
        verify(observed, never()).queryStockByCode(any());
        verify(observed).addExcelAdjustLogList(anyList());
        verify(observed).addExcelAdjustStepList(anyList());
    }

    /** 弹性限制只提示，单独选中联动项时沿用来源流程并只写联动项 */
    @Test public void pagedImportShouldSubmitOnlyCompanionWithSoftWarning() throws Exception {
        sql("INSERT INTO ip_pool_relation(pool_id,relation_type,relation_pool_id,is_deleted) VALUES"
                        + "(1,'in_linked',2,0),(2,'in_soft_restrict',3,0)",
                "INSERT INTO ip_pool_status_stock(stock_code,target_pool_id,audit_status,is_deleted) VALUES"
                        + "('600001.SH',3,'20',0),('600002.SH',2,'20',0)",
                "CREATE ALIAS JSON_EXTRACT FOR '" + getClass().getName() + ".extractJsonArrayElements'");
        StockPoolExcelImportService imports = importService();
        StockPoolExcelImportReq req = upload(imports, false, true, "in", "600001.SH", "600002.SH");
        req.setPagedCheckResults(true);
        StockPoolExcelImportDto check = imports.checkImport(req);
        req.setCheckVersion(check.getCheckVersion());
        assertThat(check.isHasAdjustTips()).isTrue();
        req.setCheckFilter("tips");
        PageResult<ObjectNode> tips = imports.queryCheckPage(req);
        assertThat(tips.getTotal()).isEqualTo(1);
        ObjectNode companion = tips.getRecords().get(0);
        assertThat(companion.path("canAdjust").asBoolean()).isTrue();
        assertThat(companion.path("itemTag").asText()).isEqualTo("linkage");
        assertThat(companion.path("warnings").get(0).asText()).contains("弹性限制池");

        req.setCheckFilter("failed");
        String blocked = imports.queryCheckPage(req).getRecords().get(0).path("checkResultId").asText();
        req.setSelectAllResults(false);
        req.setSelectionResultIds(Collections.singletonList(blocked));
        assertThatThrownBy(() -> imports.submitImport(req)).isInstanceOf(BizException.class)
                .hasMessageContaining("提交项与当前校验结果不一致");

        req.setCheckFilter("");
        req.setFlowConfirmation(true);
        req.setSelectionResultIds(Collections.singletonList(companion.path("checkResultId").asText()));
        PageResult<ObjectNode> confirmation = imports.queryCheckPage(req);
        assertThat(confirmation.getTotal()).isEqualTo(1);
        assertThat(confirmation.getRecords().get(0).path("sourceDefaultFlowName").asText()).isEqualTo("股票流程");

        // H2 提供快照池名筛选使用的 MySQL JSON_VALUE 等效方法
        jdbc.execute("CREATE ALIAS JSON_VALUE FOR '"
                + StockPoolAdjustExcelSubmitServiceTest.class.getName() + ".readJsonValue'");
        // 已选主项即使被池名筛选隐藏，配套项仍能显示其名称和代码
        req.setSelectAllResults(true);
        req.setSelectionResultIds(Collections.emptyList());
        req.setCheckPoolName("股票池2");
        assertThat(imports.queryCheckPage(req).getRecords()).singleElement().satisfies(record ->
                assertThat(record.path("sourcePrimaryLabel").asText()).contains("600001.SH"));
        req.setSelectAllResults(false);
        req.setSelectionResultIds(Collections.singletonList(companion.path("checkResultId").asText()));
        req.setCheckPoolName(null);
        StockPoolExcelImportDto submitted = imports.submitImport(req);
        assertThat(submitted.getLogIds()).hasSize(1);
        assertThat(jdbc.queryForList("SELECT target_pool_id FROM ip_adjust_log_stock", Long.class)).containsExactly(2L);
        assertThat(jdbc.queryForList("SELECT adjust_type FROM ip_adjust_log_stock", String.class)).containsExactly("Excel导入");
        assertThat(jdbc.queryForList("SELECT DISTINCT adjust_log_id FROM ip_adjust_step_stock", Long.class))
                .containsExactlyElementsOf(submitted.getLogIds());
        assertThat(jdbc.queryForObject("SELECT ref_id FROM sys_imp_tmp_detl WHERE imp_id=? AND row_no=2",
                Long.class, req.getImpId())).isEqualTo(submitted.getLogIds().get(0));
    }

    /** 以目标规模验证真实 Mapper 分块入库、分页及跨批次隔离 */
    @Test public void snapshotShouldPageLargeResultAndIsolateBatches() {
        ExcelImportCheckSnapshotService service = snapshotService();
        SysImpTmpBo batch = new SysImpTmpBo();
        batch.setId(101L);
        List<StockPoolExcelImportCheckItemDto> rows = new ArrayList<>();
        for (int index = 1; index <= 20000; index++) {
            StockPoolExcelImportCheckItemDto row = new StockPoolExcelImportCheckItemDto();
            row.setStockCode("A" + index);
            row.setItemTag("manual");
            row.setSourceItemId((long) index);
            row.setCanAdjust(index <= 10000);
            row.setSelectedFlowKey("stock_normal");
            rows.add(row);
        }
        batch.setResultJson(service.replaceStockSnapshot(batch, rows));
        SysImpTmpBo other = new SysImpTmpBo();
        other.setId(102L);
        other.setResultJson(service.replaceStockSnapshot(other, rows.subList(0, 1)));
        ExcelImportCheckSnapshotService.SnapshotSummary summary =
                ExcelImportCheckSnapshotService.readSummary(new ObjectMapper(), batch);
        assertThat(summary.getCheckVersion()).matches("[0-9]{17}");
        StockPoolExcelImportReq req = new StockPoolExcelImportReq();
        req.setCheckVersion(summary.getCheckVersion());
        req.setCheckFilter("failed");
        req.setPageIndex(200);
        req.setPageSize(50);
        PageResult<ObjectNode> failures = service.queryCheckPage(batch, req, false);
        assertThat(failures.getTotal()).isEqualTo(10000);
        assertThat(failures.getRecords()).hasSize(50);
        assertThat(failures.getRecords().get(49).path("stockCode").asText()).isEqualTo("A20000");
        req.setCheckFilter("");
        req.setPageIndex(1);
        req.setFlowConfirmation(true);
        req.setFlowPrimaryOnly(true);
        req.setSelectionResultIds(Collections.singletonList(Long.toString(summary.getFirstResultId())));
        PageResult<ObjectNode> confirmation = service.queryCheckPage(batch, req, false);
        assertThat(confirmation.getTotal()).isEqualTo(9999);
        assertThat(confirmation.getRecords()).hasSize(50);
        assertThat(confirmation.getRecords().get(0).path("stockCode").asText()).isEqualTo("A2");

        req.setPageSize(4000);
        PageResult<ObjectNode> largeConfirmation = service.queryCheckPage(batch, req, false);
        assertThat(largeConfirmation.getPageSize()).isEqualTo(4000);
        assertThat(largeConfirmation.getRecords()).hasSize(4000);
        assertThat(largeConfirmation.getRecords().get(3999).path("stockCode").asText()).isEqualTo("A4001");

        req.setFlowConfirmation(false);
        req.setFlowPrimaryOnly(false);
        req.setPageSize(100001);
        PageResult<ObjectNode> largeCheckPage = service.queryCheckPage(batch, req, false);
        assertThat(largeCheckPage.getPageSize()).isEqualTo(100000);
        assertThat(largeCheckPage.getTotal()).isEqualTo(20000);
        assertThat(largeCheckPage.getRecords()).hasSize(20000);
        assertThat(largeCheckPage.getRecords().get(19999).path("stockCode").asText()).isEqualTo("A20000");
        assertThat(count("sys_imp_tmp_chk_detl")).isEqualTo(20001);
    }

    /** 重复校验使用更新的毫秒版本，并清除带备注的上一轮结果 */
    @Test public void snapshotShouldAdvanceTimeVersionAndRoundTripMemo() {
        String oldVersion = "20991231235959999";
        SysImpTmpBo batch = new SysImpTmpBo();
        batch.setId(109L);
        SysImpTmpChkDetlBo previous = new SysImpTmpChkDetlBo();
        previous.setImpTmpId(batch.getId());
        previous.setCheckVersion(oldVersion);
        previous.setMemo("上一轮备注");
        ExcelImportCheckSnapshotMapper mapper = session.getMapper(ExcelImportCheckSnapshotMapper.class);
        mapper.addCheckItemList(Collections.singletonList(previous));
        Long previousId = previous.getId();
        assertThat(mapper.queryCheckItemList(batch.getId(), oldVersion, previousId, previousId, null, false))
                .extracting(SysImpTmpChkDetlBo::getMemo).containsExactly("上一轮备注");
        batch.setResultJson("{\"checkVersion\":\"" + oldVersion + "\",\"firstResultId\":"
                + previousId + ",\"lastResultId\":" + previousId + "}");

        ExcelImportCheckSnapshotService service = snapshotService();
        StockPoolExcelImportCheckItemDto item = new StockPoolExcelImportCheckItemDto();
        item.setStockCode("STOCK-01");
        batch.setResultJson(service.replaceStockSnapshot(batch, Collections.singletonList(item)));

        ExcelImportCheckSnapshotService.SnapshotSummary summary =
                ExcelImportCheckSnapshotService.readSummary(new ObjectMapper(), batch);
        assertThat(summary.getCheckVersion()).isEqualTo("21000101000000000");
        assertThatThrownBy(() -> service.requireVersion(summary, oldVersion)).isInstanceOf(BizException.class);
        assertThat(jdbc.queryForList("SELECT check_version FROM sys_imp_tmp_chk_detl", String.class))
                .containsExactly(summary.getCheckVersion());
        assertThat(jdbc.queryForObject("SELECT memo FROM sys_imp_tmp_chk_detl", String.class)).isNull();
    }

    /** 校验快照中的说明达到 2000 字时仍原样写入 */
    @Test public void snapshotShouldKeepTwoThousandCharacterDescription() {
        ExcelImportCheckSnapshotService service = snapshotService();
        SysImpTmpBo batch = new SysImpTmpBo();
        batch.setId(107L);
        String description = String.join("", Collections.nCopies(1999, "校")) + "验";
        StockPoolExcelImportCheckItemDto item = new StockPoolExcelImportCheckItemDto();
        item.setStockCode("STOCK-01");
        item.setFailReasons(Collections.singletonList(description));

        batch.setResultJson(service.replaceStockSnapshot(batch, Collections.singletonList(item)));

        assertThat(jdbc.queryForObject("SELECT chk_dscr FROM sys_imp_tmp_chk_detl", String.class))
                .isEqualTo(description);
        ExcelImportCheckSnapshotService.SnapshotSummary summary =
                ExcelImportCheckSnapshotService.readSummary(new ObjectMapper(), batch);
        assertThat(service.queryStockSnapshot(batch, summary).get(0).getFailReasons()).containsExactly(description);
    }

    /** 原始导入行的 2000 字校验说明直接赋值并原样写回 */
    @Test public void sourceCheckShouldKeepTwoThousandCharacterDescription() {
        SysImpTmpDetlBo source = new SysImpTmpDetlBo();
        source.setId(108L);
        source.setChkRslt("2");
        String description = String.join("", Collections.nCopies(1999, "校")) + "验";
        source.setChkDscr(description);
        assertThat(source.getChkDscr()).isEqualTo(description);
        jdbc.update("INSERT INTO sys_imp_tmp_detl (id, imp_id, is_deleted) VALUES (108, 'IMP-SUMMARY', 0)");

        snapshotService().saveSourceChecks("IMP-SUMMARY", Collections.singletonList(source), false);

        assertThat(jdbc.queryForObject("SELECT chk_dscr FROM sys_imp_tmp_detl WHERE id = 108", String.class))
                .isEqualTo(description);
    }

    /** 20 万条结果中仅末条有提示，索引读回后仍可准确定位跨断点的大主键 */
    @Test public void securityIndexShouldFindSparseTipAtEndOfTwoHundredThousandRows() throws Exception {
        int size = 200000;
        SysImpTmpChkDetlBo row = new SysImpTmpChkDetlBo();
        row.setCanAdjust(true);
        SysImpTmpChkDetlBo last = new SysImpTmpChkDetlBo();
        last.setCanAdjust(true);
        last.setAdjustTips(true);
        List<SysImpTmpChkDetlBo> rows = new ArrayList<>(Collections.nCopies(size, row));
        rows.set(size - 1, last);
        SecurityCheckPageIndex index = SecurityCheckPageIndex.build(rows);
        long firstId = 9007199254740993L;
        for (int i = 0; i < size; i++) {
            index.recordId(i, firstId + i + (i < 100000 ? 0 : 77));
        }
        ObjectMapper json = new ObjectMapper();
        byte[] saved = json.writeValueAsBytes(index);
        assertThat(saved.length).isLessThan(70000);
        SecurityCheckPageIndex restored = json.readValue(saved, SecurityCheckPageIndex.class);
        long lastId = firstId + size - 1 + 77;
        SecurityPoolExcelImportReq req = new SecurityPoolExcelImportReq();
        req.setPageIndex(0);
        req.setPageSize(100);
        req.setCheckFilter("tips");
        BitSet scope = new BitSet();
        scope.set(0, size);
        PageResult<Long> tips = restored.queryPage(req, scope, size);
        assertThat(tips.getPageIndex()).isEqualTo(1);
        assertThat(tips.getTotal()).isEqualTo(1);
        assertThat(tips.getRecords()).containsExactly(lastId);
        req.setCheckFilter("passed");
        req.setPageIndex(20);
        req.setPageSize(10000);
        PageResult<Long> page = restored.queryPage(req, scope, size);
        assertThat(page.getTotal()).isEqualTo(size);
        assertThat(page.getRecords()).hasSize(10000).startsWith(lastId - 9999).endsWith(lastId);
        req.setPageIndex(Integer.MAX_VALUE);
        assertThat(restored.queryPage(req, scope, size).getRecords()).isEmpty();
    }

    /** 空校验快照即使带搜索条件也返回五个零，保留请求的页码 */
    @Test public void emptySecuritySnapshotShouldReturnFiveZeroCounts() {
        ExcelImportCheckSnapshotService service = snapshotService();
        SysImpTmpBo batch = new SysImpTmpBo();
        batch.setId(118L);
        batch.setResultJson(service.replaceSecuritySnapshot(batch, Collections.emptyList()));
        ObjectMapper json = new ObjectMapper();
        SecurityPoolExcelImportReq req = new SecurityPoolExcelImportReq();
        req.setCheckVersion(ExcelImportCheckSnapshotService.readSummary(json, batch).getCheckVersion());
        req.setCheckPoolName("债券池");
        req.setPageIndex(5);
        PageResult<ObjectNode> page = service.queryCheckPage(batch, req, true);
        assertThat(page.getPageIndex()).isEqualTo(5);
        assertThat(page.getRecords()).isEmpty();
        assertThat(page.getTotal()).isZero();
        assertThat(json.valueToTree(page).path("filterCounts")).isEqualTo(json.createObjectNode()
                .put("all", 0).put("passed", 0).put("failed", 0).put("partial", 0).put("tips", 0));
        assertThat(json.valueToTree(page).path("batchCounts")).isEqualTo(json.valueToTree(page).path("filterCounts"));
    }

    /** 首次请求直接带关键词时，同时返回整批数量和本次命中数量 */
    @Test public void firstSecuritySearchShouldReturnBothScopesWithoutLoadingAllRows() {
        ExcelImportCheckSnapshotService service = snapshotService();
        SysImpTmpBo batch = new SysImpTmpBo();
        batch.setId(121L);
        SecurityPoolExcelImportCheckItemDto passed = new SecurityPoolExcelImportCheckItemDto();
        passed.setSecurityCode("COMP-01");
        passed.setCanAdjust(true);
        passed.setFailReasons(Collections.singletonList("调整提示"));
        passed.setAdjustGroupKey("G");
        SecurityPoolExcelImportCheckItemDto failed = new SecurityPoolExcelImportCheckItemDto();
        failed.setSecurityCode("COMP-02");
        failed.setAdjustGroupKey("G");
        batch.setResultJson(service.replaceSecuritySnapshot(batch, Arrays.asList(passed, failed)));
        ObjectMapper json = new ObjectMapper();
        SecurityPoolExcelImportReq req = new SecurityPoolExcelImportReq();
        req.setCheckVersion(ExcelImportCheckSnapshotService.readSummary(json, batch).getCheckVersion());
        req.setCheckObjectCode("COMP-02");
        req.setCheckFilter("tips");
        PageResult<ObjectNode> page = service.queryCheckPage(batch, req, true);
        assertThat(page.getTotal()).isZero();
        JsonNode result = json.valueToTree(page);
        assertThat(result.path("batchCounts")).isEqualTo(json.createObjectNode()
                .put("all", 2).put("passed", 1).put("failed", 1).put("partial", 2).put("tips", 1));
        assertThat(result.path("filterCounts")).isEqualTo(json.createObjectNode()
                .put("all", 1).put("passed", 0).put("failed", 1).put("partial", 1).put("tips", 0));
    }

    /** 证券和主体的筛选按展示顺序分页，跨千行写入时允许其他批次占用中间的主键 */
    @Test public void securityFiltersShouldReadOnlyCurrentPageAcrossInsertBatches() throws Exception {
        ExcelImportCheckSnapshotService service = snapshotService();
        ExcelImportCheckSnapshotMapper mapper = session.getMapper(ExcelImportCheckSnapshotMapper.class);
        ExcelImportCheckSnapshotMapper tracked = mock(ExcelImportCheckSnapshotMapper.class, AdditionalAnswers.delegatesTo(mapper));
        ReflectionTestUtils.setField(service, "excelImportCheckSnapshotMapper", tracked);
        doAnswer(call -> {
            List<SysImpTmpChkDetlBo> chunk = call.getArgument(0);
            if (chunk.get(0).getSortNo() > 1) {
                SysImpTmpChkDetlBo other = new SysImpTmpChkDetlBo();
                other.setImpTmpId(120L);
                mapper.addCheckItemList(Collections.singletonList(other));
            }
            return mapper.addCheckItemList(chunk);
        }).when(tracked).addCheckItemList(anyList());
        List<SecurityPoolExcelImportCheckItemDto> rows = new ArrayList<>();
        for (int i = 0; i < 1005; i++) {
            SecurityPoolExcelImportCheckItemDto row = new SecurityPoolExcelImportCheckItemDto();
            row.setSecurityCode("COMP-" + i);
            row.setSelectedFlowKey("normal");
            row.setCanAdjust(i != 1000 && i != 1003);
            if (i == 999 || i == 1000 || i == 1002) {
                row.setFailReasons(Collections.singletonList("调整说明"));
            }
            if (i == 999 || i == 1000) {
                row.setAdjustGroupKey("COMP_GROUP");
            }
            rows.add(row);
        }
        SysImpTmpBo batch = new SysImpTmpBo();
        batch.setId(119L);
        batch.setResultJson(service.replaceSecuritySnapshot(batch, rows));
        ObjectMapper json = new ObjectMapper();
        SecurityPoolExcelImportReq req = new SecurityPoolExcelImportReq();
        req.setCheckVersion(ExcelImportCheckSnapshotService.readSummary(json, batch).getCheckVersion());
        req.setPageSize(3);
        req.setPageIndex(334);
        PageResult<ObjectNode> all = service.queryCheckPage(batch, req, true);
        assertThat(all.getTotal()).isEqualTo(1005);
        ObjectNode fullCounts = json.createObjectNode().put("all", 1005).put("passed", 1003)
                .put("failed", 2).put("partial", 2).put("tips", 2);
        assertThat(json.valueToTree(all).path("filterCounts")).isEqualTo(fullCounts);
        assertThat(json.valueToTree(all).path("batchCounts")).isEqualTo(fullCounts);
        assertThat(all.getRecords()).extracting(row -> row.path("securityCode").asText())
                .containsExactly("COMP-999", "COMP-1000", "COMP-1001");
        verify(tracked).queryCheckItemListByIds(eq(batch.getId()), eq(req.getCheckVersion()), argThat(ids -> ids.size() == 3));

        // 跨过分批插入的主键断点，正选和反选都只读取相同的 11 条快照
        ExcelImportCheckSnapshotService.SnapshotSummary saved = ExcelImportCheckSnapshotService.readSummary(json, batch);
        SecurityPoolExcelImportReq submit = new SecurityPoolExcelImportReq();
        submit.setCheckVersion(saved.getCheckVersion());
        List<Long> selectedIds = new ArrayList<>();
        List<String> exclusions = new ArrayList<>();
        for (int i = 0; i < rows.size(); i++) {
            if (!rows.get(i).isCanAdjust()) continue;
            long id = saved.getSecurityPageIndex().resultId(i);
            if (i < 8 || i >= 1001) selectedIds.add(id);
            else exclusions.add(Long.toString(id));
        }
        assertThat(selectedIds).hasSize(11);
        List<String> included = selectedIds.stream().map(String::valueOf).collect(Collectors.toList());
        Collections.reverse(included);
        submit.setSelectAllResults(false);
        submit.setSelectionResultIds(included);
        List<SecurityPoolExcelImportCheckItemDto> selected = service.querySecuritySubmission(batch, saved, submit, new HashMap<>());
        assertThat(selected).extracting(SecurityPoolExcelImportCheckItemDto::getSecurityCode).containsExactly(
                "COMP-0", "COMP-1", "COMP-2", "COMP-3", "COMP-4", "COMP-5", "COMP-6", "COMP-7",
                "COMP-1001", "COMP-1002", "COMP-1004");
        submit.setSelectAllResults(true);
        submit.setSelectionResultIds(exclusions);
        assertThat(service.querySecuritySubmission(batch, saved, submit, new HashMap<>())).hasSize(11);
        verify(tracked, times(2)).queryCheckItemListByIds(batch.getId(), req.getCheckVersion(), selectedIds);
        submit.setSelectAllResults(false);
        for (String invalid : Arrays.asList("bad", String.valueOf(saved.getFirstResultId() + 1000),
                String.valueOf(saved.getSecurityPageIndex().resultId(1000)), String.valueOf(saved.getLastResultId() + 1))) {
            submit.setSelectionResultIds(Collections.singletonList(invalid));
            assertThatThrownBy(() -> service.querySecuritySubmission(batch, saved, submit, new HashMap<>()))
                    .isInstanceOf(BizException.class);
        }

        req.setPageIndex(2);
        req.setPageSize(1);
        for (String filter : Arrays.asList("failed", "tips", "partial")) {
            req.setCheckFilter(filter);
            PageResult<ObjectNode> page = service.queryCheckPage(batch, req, true);
            assertThat(page.getTotal()).isEqualTo(2);
            assertThat(json.valueToTree(page).path("filterCounts")).isEqualTo(fullCounts);
            String expected = "failed".equals(filter) ? "COMP-1003" : "tips".equals(filter) ? "COMP-1002" : "COMP-1000";
            assertThat(page.getRecords()).extracting(row -> row.path("securityCode").asText()).containsExactly(expected);
        }
        req.setCheckFilter("passed");
        req.setPageIndex(1001);
        PageResult<ObjectNode> passed = service.queryCheckPage(batch, req, true);
        assertThat(passed.getTotal()).isEqualTo(1003);
        assertThat(passed.getRecords().get(0).path("securityCode").asText()).isEqualTo("COMP-1001");
        req.setPageIndex(1004);
        assertThat(service.queryCheckPage(batch, req, true).getRecords()).isEmpty();
        verify(tracked, never()).queryCheckItemList(anyLong(), anyString(), anyLong(), anyLong(), any(), anyBoolean());
        verify(tracked, never()).querySecurityFilterList(anyLong(), anyString(), anyLong(), anyLong());

        submit.setSelectAllResults(true);
        submit.setSelectionResultIds(exclusions);
        submit.setFlowConfirmation(true);
        submit.setPageSize(20);
        assertThat(service.queryCheckPage(batch, submit, true).getRecords()).hasSize(11);
        verify(tracked).queryCheckItemList(eq(batch.getId()), eq(req.getCheckVersion()), anyLong(), anyLong(),
                argThat(scope -> !scope.isSelectAllResults() && scope.getSelectionResultIds().size() == 11), eq(false));

        req.setCheckObjectCode("COMP-1000");
        req.setPageIndex(1);
        PageResult<ObjectNode> single = service.queryCheckPage(batch, req, true);
        assertThat(single.getTotal()).isZero();
        assertThat(json.valueToTree(single).path("filterCounts")).isEqualTo(json.createObjectNode()
                .put("all", 1).put("passed", 0).put("failed", 1).put("partial", 1).put("tips", 0));
        req.setIncludeGroupItems(true);
        PageResult<ObjectNode> group = service.queryCheckPage(batch, req, true);
        assertThat(group.getTotal()).isEqualTo(1);
        assertThat(group.getRecords().get(0).path("securityCode").asText()).isEqualTo("COMP-999");
        ObjectNode expandedCounts = json.createObjectNode().put("all", 2).put("passed", 1)
                .put("failed", 1).put("partial", 2).put("tips", 1);
        assertThat(json.valueToTree(group).path("filterCounts")).isEqualTo(expandedCounts);
        assertThat(json.valueToTree(group).path("batchCounts")).isEqualTo(fullCounts);
        req.setCheckFilter("partial");
        req.setPageIndex(2);
        PageResult<ObjectNode> partial = service.queryCheckPage(batch, req, true);
        assertThat(partial.getTotal()).isEqualTo(2);
        assertThat(partial.getRecords().get(0).path("securityCode").asText()).isEqualTo("COMP-1000");
        assertThat(json.valueToTree(partial).path("filterCounts")).isEqualTo(expandedCounts);
        req.setCheckObjectName("无匹配");
        PageResult<ObjectNode> empty = service.queryCheckPage(batch, req, true);
        assertThat(empty.getTotal()).isZero();
        assertThat(json.valueToTree(empty).path("filterCounts")).isEqualTo(json.createObjectNode()
                .put("all", 0).put("passed", 0).put("failed", 0).put("partial", 0).put("tips", 0));
        assertThat(json.valueToTree(empty).path("batchCounts")).isEqualTo(fullCounts);

        ObjectNode summary = (ObjectNode) json.readTree(batch.getResultJson());
        summary.put("submitted", true);
        batch.setResultJson(summary.toString());
        SecurityPoolExcelImportDto dto = ReflectionTestUtils.invokeMethod(
                new SecurityPoolExcelImportService(), "toTaskDto", batch, 0);
        summary.remove("securityPageIndex");
        assertThat(json.readTree(dto.getResultJson())).isEqualTo(summary);
        batch.setResultJson(summary.toString());
        jdbc.execute("CREATE ALIAS JSON_EXTRACT FOR '" + getClass().getName() + ".extractJsonArrayElements'");
        req.setCheckObjectName(null);
        req.setPageIndex(1);
        JsonNode oldSearch = json.valueToTree(service.queryCheckPage(batch, req, true));
        assertThat(oldSearch.path("filterCounts")).isEqualTo(expandedCounts);
        assertThat(oldSearch.path("batchCounts")).isEqualTo(fullCounts);
        req.setCheckObjectCode(null);
        req.setCheckFilter("failed");
        PageResult<ObjectNode> oldPage = service.queryCheckPage(batch, req, true);
        assertThat(oldPage.getTotal()).isEqualTo(2);
        assertThat(json.valueToTree(oldPage).path("filterCounts")).isEqualTo(fullCounts);
        assertThat(oldPage.getRecords().get(0).path("securityCode").asText()).isEqualTo("COMP-1000");
    }

    /** 配套项可以展示同页或被搜索条件隐藏的来源主项 */
    @Test public void companionConfirmationShouldShowSourcePrimaryAcrossPages() {
        ExcelImportCheckSnapshotService service = snapshotService();
        ExcelImportCheckSnapshotMapper mapper = session.getMapper(ExcelImportCheckSnapshotMapper.class);
        ExcelImportCheckSnapshotMapper tracked = mock(ExcelImportCheckSnapshotMapper.class, AdditionalAnswers.delegatesTo(mapper));
        ReflectionTestUtils.setField(service, "excelImportCheckSnapshotMapper", tracked);
        SysImpTmpBo batch = new SysImpTmpBo();
        batch.setId(110L);
        SecurityPoolExcelImportCheckItemDto primary = new SecurityPoolExcelImportCheckItemDto();
        primary.setSourceItemId(901L);
        primary.setSecurityShortName("24能源信用");
        primary.setSecurityCode("198103.SH");
        primary.setItemTag("manual");
        primary.setCanAdjust(true);
        SecurityPoolExcelImportCheckItemDto.FlowOptionDto flow = new SecurityPoolExcelImportCheckItemDto.FlowOptionDto();
        flow.setFlowKey("bond_normal");
        flow.setSelectable(true);
        primary.setFlowOptions(Collections.singletonList(flow));
        SecurityPoolExcelImportCheckItemDto companion = new SecurityPoolExcelImportCheckItemDto();
        companion.setSourceItemId(901L);
        companion.setSecurityCode("128103.SZ");
        companion.setItemTag("related");
        companion.setCanAdjust(true);
        batch.setResultJson(service.replaceSecuritySnapshot(batch, Arrays.asList(primary, companion)));
        ExcelImportCheckSnapshotService.SnapshotSummary summary =
                ExcelImportCheckSnapshotService.readSummary(new ObjectMapper(), batch);
        SecurityPoolExcelImportReq req = new SecurityPoolExcelImportReq();
        req.setCheckVersion(summary.getCheckVersion());
        req.setFlowConfirmation(true);
        req.setPageSize(2);

        PageResult<ObjectNode> first = service.queryCheckPage(batch, req, true);
        assertThat(new ObjectMapper().valueToTree(first).has("filterCounts")).isFalse();
        assertThat(new ObjectMapper().valueToTree(first).has("batchCounts")).isFalse();
        JsonNode samePage = first.getRecords().get(1).path("sourceCheckPrimary");
        assertThat(samePage.path("securityShortName").asText()).isEqualTo("24能源信用");
        assertThat(samePage.path("securityCode").asText()).isEqualTo("198103.SH");
        assertThat(samePage.path("selected").asBoolean()).isTrue();

        req.setPageSize(1);
        req.setPageIndex(2);
        PageResult<ObjectNode> second = service.queryCheckPage(batch, req, true);
        assertThat(second.getRecords().get(0).path("sourceCheckPrimary")).isEqualTo(samePage);

        req.setPageIndex(1);
        req.setCheckObjectCode("128103.SZ");
        PageResult<ObjectNode> filtered = service.queryCheckPage(batch, req, true);
        assertThat(filtered.getRecords().get(0).path("sourceCheckPrimary")).isEqualTo(samePage);

        req.setSelectionResultIds(Collections.singletonList(first.getRecords().get(0).path("checkResultId").asText()));
        JsonNode unselected = service.queryCheckPage(batch, req, true).getRecords().get(0).path("sourceCheckPrimary");
        assertThat(unselected.path("selected").asBoolean()).isFalse();
        assertThat(unselected.path("flowOptions").get(0).path("flowKey").asText()).isEqualTo("bond_normal");
        Map<Long, SecurityPoolExcelImportCheckItemDto> defaults = new HashMap<>();
        ExcelImportCheckReq.FlowChoice oldEdit = new ExcelImportCheckReq.FlowChoice();
        oldEdit.setResultId(Long.toString(summary.getFirstResultId()));
        oldEdit.setFlowKey("ignored");
        req.setFlowChoices(Collections.singletonList(oldEdit));
        assertThat(service.querySecuritySubmission(batch, summary, req, defaults))
                .extracting(SecurityPoolExcelImportCheckItemDto::getSecurityCode).containsExactly("128103.SZ");
        assertThat(defaults.get(901L).getSecurityCode()).isEqualTo("198103.SH");
        assertThat(defaults.get(901L).getFlowKey()).isNotEqualTo("ignored");
        verify(tracked, never()).queryCheckFlowPrimaryList(anyLong(), anyString(), anyLong(), anyLong(), anyList());
        oldEdit.setResultId(Long.toString(summary.getLastResultId() + 1));
        assertThatThrownBy(() -> service.querySecuritySubmission(batch, summary, req, new HashMap<>()))
                .isInstanceOf(BizException.class);
    }

    /** 证券改选使用候选项的标识，保留原服务器校验结果 */
    @Test public void securitySnapshotShouldKeepOptionKeyWhenChangingFlow() {
        ExcelImportCheckSnapshotService service = snapshotService();
        SysImpTmpBo batch = new SysImpTmpBo();
        batch.setId(105L);
        SecurityPoolExcelImportCheckItemDto row = new SecurityPoolExcelImportCheckItemDto();
        row.setSecurityCode("BOND-01");
        row.setCanAdjust(true);
        row.setSelectedFlowKey("original");
        SecurityPoolExcelImportCheckItemDto.FlowOptionDto option = new SecurityPoolExcelImportCheckItemDto.FlowOptionDto();
        option.setOptionKey("normal|new-flow");
        option.setFlowId(17L);
        option.setFlowKey("new-flow");
        option.setFlowType("normal");
        option.setSelectable(true);
        row.setFlowOptions(Collections.singletonList(option));
        batch.setResultJson(service.replaceSecuritySnapshot(batch, Collections.singletonList(row)));
        ExcelImportCheckSnapshotService.SnapshotSummary summary =
                ExcelImportCheckSnapshotService.readSummary(new ObjectMapper(), batch);
        SecurityPoolExcelImportReq req = new SecurityPoolExcelImportReq();
        List<SecurityPoolExcelImportCheckItemDto> stored = service.querySecuritySubmission(batch, summary, req, new HashMap<>());
        ExcelImportCheckReq.FlowChoice choice = new ExcelImportCheckReq.FlowChoice();
        choice.setResultId(stored.get(0).getCheckResultId());
        choice.setFlowId(17L);
        choice.setFlowKey("new-flow");
        choice.setFlowType("normal");
        req.setSelectAllResults(true);
        req.setFlowChoices(Collections.singletonList(choice));

        List<SecurityPoolExcelImportCheckItemDto> selection = service.querySecuritySubmission(batch, summary, req, new HashMap<>());
        assertThat(selection).hasSize(1);
        assertThat(selection.get(0).getFlowKey()).isEqualTo("new-flow");
        assertThat(selection.get(0).getSelectedFlowKey()).isEqualTo("normal|new-flow");
        assertThat(stored.get(0).getSelectedFlowKey()).isEqualTo("original");
    }

    /** 股票清空项参与流程确认，改选后按当前版本回显实际流程 */
    @Test public void stockSnapshotShouldPersistChangedFlowForClearItem() {
        ExcelImportCheckSnapshotService service = snapshotService();
        SysImpTmpBo batch = new SysImpTmpBo();
        batch.setId(106L);
        StockPoolExcelImportCheckItemDto row = new StockPoolExcelImportCheckItemDto();
        row.setStockCode("STOCK-01");
        row.setItemTag("clear");
        row.setCanAdjust(true);
        row.setSelectedFlowKey("original");
        StockAdjustCheckDto.FlowOption option = new StockAdjustCheckDto.FlowOption();
        option.setFlowId(17L);
        option.setFlowKey("new-flow");
        option.setFlowType("normal");
        option.setSelectable(true);
        row.setFlowOptions(Collections.singletonList(option));
        batch.setResultJson(service.replaceStockSnapshot(batch, Collections.singletonList(row)));
        ExcelImportCheckSnapshotService.SnapshotSummary summary =
                ExcelImportCheckSnapshotService.readSummary(new ObjectMapper(), batch);
        assertThat(summary.getCheckPrimaryCount()).isEqualTo(1);
        List<StockPoolExcelImportCheckItemDto> stored = service.queryStockSnapshot(batch, summary);
        ExcelImportCheckReq.FlowChoice choice = new ExcelImportCheckReq.FlowChoice();
        choice.setResultId(stored.get(0).getCheckResultId());
        choice.setFlowId(17L);
        choice.setFlowKey("new-flow");
        choice.setFlowType("normal");
        StockPoolExcelImportReq req = new StockPoolExcelImportReq();
        req.setFlowChoices(Collections.singletonList(choice));

        List<StockPoolExcelImportCheckItemDto> edits = service.resolveStockSelection(stored, req);
        service.saveStockSelectedFlows(batch, summary, edits, req.getFlowChoices());
        StockPoolExcelImportCheckItemDto saved = service.queryStockSnapshot(batch, summary).get(0);
        assertThat(saved.getSelectedFlowId()).isEqualTo(17L);
        assertThat(saved.getSelectedFlowKey()).isEqualTo("new-flow");
        assertThat(saved.getSelectedFlowType()).isEqualTo("normal");
    }

    /** 校验结果按三个字段组合筛选后再分页 */
    @Test public void snapshotShouldSearchDisplayedNamesAndCodesBeforePaging() {
        jdbc.execute("CREATE ALIAS JSON_VALUE FOR '"
                + StockPoolAdjustExcelSubmitServiceTest.class.getName() + ".readJsonValue'");
        ExcelImportCheckSnapshotService service = snapshotService();
        SysImpTmpBo batch = new SysImpTmpBo();
        batch.setId(103L);
        List<StockPoolExcelImportCheckItemDto> rows = new ArrayList<>();
        for (String code : Arrays.asList("A101", "A_02", "A_03", "A_04")) {
            StockPoolExcelImportCheckItemDto row = new StockPoolExcelImportCheckItemDto();
            row.setStockCode(code);
            row.setStockShortName("股 票" + code);
            row.setPoolName("股票库/" + ("A_04".equals(code) ? "其他库" : "基 础库"));
            row.setItemTag("manual");
            row.setCanAdjust(!"A_03".equals(code));
            rows.add(row);
        }
        batch.setResultJson(service.replaceStockSnapshot(batch, rows));
        StockPoolExcelImportReq req = new StockPoolExcelImportReq();
        req.setCheckVersion(ExcelImportCheckSnapshotService.readSummary(new ObjectMapper(), batch).getCheckVersion());
        req.setPageSize(1);
        req.setCheckObjectName(" 股 票 ");
        req.setCheckObjectCode("A_");
        req.setCheckPoolName(" 基 础库 ");
        PageResult<ObjectNode> firstPage = service.queryCheckPage(batch, req, false);
        assertThat(firstPage.getTotal()).isEqualTo(2);
        assertThat(firstPage.getRecords().get(0).path("stockCode").asText()).isEqualTo("A_02");
        req.setPageIndex(2);
        assertThat(service.queryCheckPage(batch, req, false).getRecords().get(0).path("stockCode").asText()).isEqualTo("A_03");
        req.setPageIndex(1);
        req.setCheckFilter("failed");
        assertThat(service.queryCheckPage(batch, req, false).getTotal()).isEqualTo(1);
        req.setCheckPoolName("基础库");
        assertThat(service.queryCheckPage(batch, req, false).getTotal()).isZero();
        req.setCheckFilter("");
        req.setCheckPoolName("基 础库");
        req.setFlowConfirmation(true);
        req.setSelectionResultIds(Collections.singletonList(firstPage.getRecords().get(0).path("checkResultId").asText()));
        assertThat(service.queryCheckPage(batch, req, false).getTotal()).isZero();
    }

    /** 调整提示筛选同时支持两种提示列表，排除不可调整项 */
    @Test public void snapshotShouldPageAdjustableItemsWithTipsOnly() {
        jdbc.execute("CREATE ALIAS JSON_EXTRACT FOR '"
                + StockPoolAdjustExcelSubmitServiceTest.class.getName() + ".extractJsonArrayElements'");
        ObjectMapper mapper = new ObjectMapper();
        StockPoolExcelImportCheckItemDto withReason = new StockPoolExcelImportCheckItemDto();
        withReason.setStockCode("REASON-01");
        withReason.setCanAdjust(true);
        withReason.setFailReasons(Collections.singletonList("目标池不在入库矩阵允许范围内"));
        StockPoolExcelImportCheckItemDto stock = new StockPoolExcelImportCheckItemDto();
        stock.setStockCode("STOCK-01");
        stock.setCanAdjust(true);
        stock.setItemTag("linkage");
        stock.setWarnings(Collections.singletonList("调整提示"));
        StockPoolExcelImportCheckItemDto ordinary = new StockPoolExcelImportCheckItemDto();
        ordinary.setStockCode("STOCK-02");
        ordinary.setCanAdjust(true);
        ordinary.setAdjustmentNote("Excel导入");
        ordinary.setWarnings(Collections.emptyList());
        StockPoolExcelImportCheckItemDto blocked = new StockPoolExcelImportCheckItemDto();
        blocked.setStockCode("BLOCKED-01");
        blocked.setFailReasons(Collections.singletonList("股票已在目标池"));

        SysImpTmpBo batch = new SysImpTmpBo();
        batch.setId(104L);
        ExcelImportCheckSnapshotService service = snapshotService();
        batch.setResultJson(service.replaceStockSnapshot(batch, Arrays.asList(withReason, stock, ordinary, blocked)));

        StockPoolExcelImportReq req = new StockPoolExcelImportReq();
        req.setCheckVersion(ExcelImportCheckSnapshotService.readSummary(mapper, batch).getCheckVersion());
        req.setCheckFilter("tips");
        req.setPageSize(1);
        PageResult<ObjectNode> first = service.queryCheckPage(batch, req, false);
        assertThat(first.getTotal()).isEqualTo(2);
        assertThat(first.getRecords()).hasSize(1);
        assertThat(first.getRecords().get(0).path("stockCode").asText()).isEqualTo("REASON-01");
        req.setPageIndex(2);
        assertThat(service.queryCheckPage(batch, req, false).getRecords().get(0).path("stockCode").asText()).isEqualTo("STOCK-01");
        req.setPageIndex(1);
        req.setCheckObjectCode("STOCK");
        PageResult<ObjectNode> matched = service.queryCheckPage(batch, req, false);
        assertThat(matched.getTotal()).isEqualTo(1);
        assertThat(matched.getRecords().get(0).path("stockCode").asText()).isEqualTo("STOCK-01");
    }

    /** 支持按部分可调整筛选整组，以及按关键词搜索时带出命中项所在的整组校验结果 */
    @Test public void snapshotShouldSupportPartialFilterAndIncludeGroupSearch() {
        List<StockPoolExcelImportCheckItemDto> rows = new ArrayList<>();
        String[][] specs = {
                {"G-PARTIAL", "BOND-P1", "债券甲1", "一级库", "1"},
                {"G-PARTIAL", "BOND-P2", "债券甲2", "二级库", "1"},
                {"G-PARTIAL", "BOND-P3", "债券甲3", "禁投库", "0"},
                {"G-ALL-PASS", "BOND-OK1", "债券乙1", "一级库", "1"},
                {"G-ALL-PASS", "BOND-OK2", "债券乙2", "二级库", "1"},
                {"G-ALL-FAIL", "BOND-NG1", "债券丙1", "一级库", "0"},
                {"G-ALL-FAIL", "BOND-NG2", "债券丙2", "二级库", "0"},
                {null, "BOND-SOLO", "独立券", "一级库", "0"}
        };
        for (String[] spec : specs) {
            StockPoolExcelImportCheckItemDto row = new StockPoolExcelImportCheckItemDto();
            row.setAdjustGroupKey(spec[0]);
            row.setStockCode(spec[1]);
            row.setStockShortName(spec[2]);
            row.setPoolName(spec[3]);
            row.setItemTag("manual");
            row.setCanAdjust("1".equals(spec[4]));
            rows.add(row);
        }
        SysImpTmpBo batch = new SysImpTmpBo();
        batch.setId(105L);
        ExcelImportCheckSnapshotService service = snapshotService();
        batch.setResultJson(service.replaceStockSnapshot(batch, rows));
        String version = ExcelImportCheckSnapshotService.readSummary(new ObjectMapper(), batch).getCheckVersion();

        // 1. 部分可调整筛选只返回同组既有通过又有失败的整组记录
        StockPoolExcelImportReq partialReq = new StockPoolExcelImportReq();
        partialReq.setCheckVersion(version);
        partialReq.setPageSize(20);
        partialReq.setCheckFilter("partial");
        PageResult<ObjectNode> partialPage = service.queryCheckPage(batch, partialReq, false);
        assertThat(partialPage.getTotal()).isEqualTo(3);
        assertThat(partialPage.getRecords()).extracting(node -> node.path("stockCode").asText())
                .containsExactly("BOND-P1", "BOND-P2", "BOND-P3");

        // 2. 不勾选含同组时，按代码搜索仅返回命中的单条记录
        StockPoolExcelImportReq singleReq = new StockPoolExcelImportReq();
        singleReq.setCheckVersion(version);
        singleReq.setPageSize(20);
        singleReq.setCheckObjectCode("BOND-P1");
        singleReq.setIncludeGroupItems(false);
        PageResult<ObjectNode> singlePage = service.queryCheckPage(batch, singleReq, false);
        assertThat(singlePage.getTotal()).isEqualTo(1);
        assertThat(singlePage.getRecords().get(0).path("stockCode").asText()).isEqualTo("BOND-P1");

        // 3. 勾选含同组时，按代码搜索带出命中项所在的整组记录（含通过与失败项）
        StockPoolExcelImportReq groupReq = new StockPoolExcelImportReq();
        groupReq.setCheckVersion(version);
        groupReq.setPageSize(20);
        groupReq.setCheckObjectCode("BOND-P1");
        groupReq.setIncludeGroupItems(true);
        PageResult<ObjectNode> groupPage = service.queryCheckPage(batch, groupReq, false);
        assertThat(groupPage.getTotal()).isEqualTo(3);
        assertThat(groupPage.getRecords()).extracting(node -> node.path("stockCode").asText())
                .containsExactly("BOND-P1", "BOND-P2", "BOND-P3");

        // 4. 含同组搜索可与部分可调整组合，全通过组不会被部分可调整命中
        StockPoolExcelImportReq combinedReq = new StockPoolExcelImportReq();
        combinedReq.setCheckVersion(version);
        combinedReq.setPageSize(20);
        combinedReq.setCheckFilter("partial");
        combinedReq.setCheckObjectCode("BOND-OK1");
        combinedReq.setIncludeGroupItems(true);
        assertThat(service.queryCheckPage(batch, combinedReq, false).getTotal()).isZero();

        // 5. 无分组标识的独立记录在勾选含同组时仍可按关键词正常命中
        StockPoolExcelImportReq soloReq = new StockPoolExcelImportReq();
        soloReq.setCheckVersion(version);
        soloReq.setPageSize(20);
        soloReq.setCheckObjectCode("BOND-SOLO");
        soloReq.setIncludeGroupItems(true);
        PageResult<ObjectNode> soloPage = service.queryCheckPage(batch, soloReq, false);
        assertThat(soloPage.getTotal()).isEqualTo(1);
        assertThat(soloPage.getRecords().get(0).path("stockCode").asText()).isEqualTo("BOND-SOLO");
    }

    /** H2 中提供测试所需的 MySQL 数组通配路径语义 */
    public static String extractJsonArrayElements(String json, String firstPath, String secondPath) throws Exception {
        ObjectMapper mapper = new ObjectMapper();
        JsonNode document = mapper.readTree(json);
        ArrayNode matched = mapper.createArrayNode();
        for (String path : Arrays.asList(firstPath, secondPath)) {
            JsonNode value = document.path(path.substring(2, path.length() - 3));
            if (value.isArray()) {
                matched.addAll((ArrayNode) value);
            }
        }
        return matched.isEmpty() ? null : matched.toString();
    }

    /** H2 中提供测试所需的 MySQL JSON 标量路径语义 */
    public static String readJsonValue(String json, String path) throws Exception {
        return new ObjectMapper().readTree(json).path(path.substring(2)).asText(null);
    }

    /** 通用快照使用真实 SQL 和同一个 H2 测试库 */
    private ExcelImportCheckSnapshotService snapshotService() {
        ExcelImportCheckSnapshotService service = new ExcelImportCheckSnapshotService();
        ReflectionTestUtils.setField(service, "objectMapper", new ObjectMapper());
        ReflectionTestUtils.setField(service, "excelImportCheckSnapshotMapper",
                session.getMapper(ExcelImportCheckSnapshotMapper.class));
        return service;
    }

    /** 调出API方向转换为内部调出编码，提交时仍保留当前成员。 */
    @Test public void outboundShouldUseInternalModeAndWaitForApproval() throws Exception {
        sql("INSERT INTO ip_pool_status_stock(stock_code,target_pool_id,audit_status,is_deleted) VALUES('600001.SH',1,'20',0)");
        StockPoolExcelImportService imports = importService();
        StockPoolExcelImportReq req = upload(imports, false, false, "out", "600001.SH");
        assertThat(imports.checkImport(req).getCheckItems().get(0).isCanAdjust()).isTrue();
        imports.submitImport(req);
        assertThat(jdbc.queryForObject("SELECT adjust_mode FROM ip_adjust_log_stock", String.class)).isEqualTo("调出");
        assertThat(jdbc.queryForObject("SELECT is_deleted FROM ip_pool_status_stock", Integer.class)).isZero();
        audit.submitAdjustAudit(auditReq(batchGroup("600001.SH"), "5", "approve"));
        assertThat(jdbc.queryForObject("SELECT is_deleted FROM ip_pool_status_stock", Integer.class)).isEqualTo(1);
    }

    /** 后一来源写入失败，先前日志、审批步骤及导入保存结果全部回滚。 */
    @Test public void secondSourceWriteFailureShouldRollBackEntireImport() throws Exception {
        StockPoolExcelImportService imports = importService();
        StockPoolExcelImportReq req = upload(imports, false, false, "in", "600001.SH", "600002.SH");
        imports.checkImport(req);
        String snapshot = jdbc.queryForObject("SELECT result_json FROM sys_imp_tmp", String.class);
        StockPoolAdjustMapper observed = observeAdjustments();
        doAnswer(call -> {
            List<StockAdjustStepBo> steps = call.getArgument(0);
            Long firstLog = steps.get(0).getAdjustLogId();
            List<StockAdjustStepBo> firstGroup = steps.stream().filter(step -> firstLog.equals(step.getAdjustLogId()))
                    .collect(Collectors.toList());
            adjustments.addExcelAdjustStepList(firstGroup);
            throw new IllegalStateException("模拟后续来源写入失败");
        }).when(observed).addExcelAdjustStepList(anyList());
        assertThatThrownBy(() -> imports.submitImport(req)).isInstanceOf(IllegalStateException.class);
        assertThat(count("ip_adjust_log_stock")).isZero();
        assertThat(count("ip_adjust_step_stock")).isZero();
        assertThat(count("ip_pool_status_stock")).isZero();
        assertThat(jdbc.queryForObject("SELECT save_rslt FROM sys_imp_tmp", String.class)).isEqualTo("0");
        assertThat(jdbc.queryForObject("SELECT result_json FROM sys_imp_tmp", String.class)).isEqualTo(snapshot);
    }

    /** 联动关闭只保存主项，开启后保存通过的关系项并由主项统一审批。 */
    @Test public void relationSwitchShouldUseSavedOptionsAndIncludeOnlyPassingRelations() throws Exception {
        sql("INSERT INTO ip_pool_relation(pool_id,relation_type,relation_pool_id,is_deleted) VALUES(1,'in_linked',2,0)");
        StockPoolExcelImportService imports = importService();
        StockPoolExcelImportReq req = upload(imports, false, false, "in", "600001.SH");
        assertThat(imports.checkImport(req).getCheckItems()).hasSize(1);
        req.setAllowLinkMutex(true);
        imports.submitImport(req);
        assertThat(count("ip_adjust_log_stock")).isEqualTo(1);
        req = upload(imports, false, true, "in", "600002.SH");
        assertThat(imports.checkImport(req).getCheckItems()).hasSize(2);
        imports.submitImport(req);
        assertThat(jdbc.queryForList("SELECT adjust_type FROM ip_adjust_log_stock WHERE stock_code='600002.SH'", String.class))
                .containsExactlyInAnyOrder("Excel导入", "联动调整");
    }

    /** 关闭联动和互斥时仍显示来源池提示 */
    @Test public void disabledRelationsShouldStillShowSourcePoolWarning() throws Exception {
        sql("INSERT INTO ip_pool_relation(pool_id,relation_type,relation_pool_id,is_deleted) VALUES(1,'source',2,0)");
        StockPoolExcelImportService imports = importService();
        StockPoolExcelImportReq req = upload(imports, false, false, "in", "600001.SH");
        StockPoolExcelImportCheckItemDto row = imports.checkImport(req).getCheckItems().get(0);
        assertThat(row.isCanAdjust()).isTrue();
        assertThat(row.getWarnings()).anyMatch(reason -> reason.contains("来源池"));
        assertThat(imports.submitImport(req).getLogIds()).hasSize(1);
    }

    /** 关系在校验后新增，提交必须要求重校验且不能写入旧有效集合。 */
    @Test public void changedRelationsShouldRejectStaleSnapshot() throws Exception {
        StockPoolExcelImportService imports = importService();
        StockPoolExcelImportReq req = upload(imports, false, true, "in", "600001.SH");
        imports.checkImport(req);
        sql("INSERT INTO ip_pool_relation(pool_id,relation_type,relation_pool_id,is_deleted) VALUES(1,'in_linked',2,0)");
        assertThatThrownBy(() -> imports.submitImport(req)).isInstanceOf(BizException.class).hasMessageContaining("关系项已变化");
        assertThat(count("ip_adjust_log_stock")).isZero();
    }

    /** 对齐债券：Excel 导入仅校验主项目标池的 excel_importable 权限，不叠加 adjustable 权限 */
    @Test public void shouldRequireBothPermissions() throws Exception {
        StockPoolExcelImportService imports = importService();
        StockPoolExcelImportReq req = upload(imports, false, false, "in", "600001.SH");
        req.setCurrentUserId("2");
        sql("INSERT INTO ip_pool_permission(pool_id,permission_type,handler_type,handler_id,is_deleted) VALUES(1,'adjustable','user',2,0)");
        assertThat(imports.checkImport(req).getCheckItems().get(0).getFailReasons()).anyMatch(value -> value.contains("Excel"));
        sql("INSERT INTO ip_pool_permission(pool_id,permission_type,handler_type,handler_id,is_deleted) VALUES(1,'excel_importable','user',2,0)");
        assertThat(imports.checkImport(req).getCheckItems().get(0).isCanAdjust()).isTrue();
        sql("DELETE FROM ip_pool_permission WHERE permission_type='adjustable'");
        assertThat(imports.checkImport(req).getCheckItems().get(0).isCanAdjust()).isTrue();
        sql("DELETE FROM ip_pool_permission WHERE permission_type='excel_importable'");
        assertThatThrownBy(() -> imports.submitImport(req)).isInstanceOf(BizException.class).hasMessageContaining("Excel");
        assertThat(count("ip_adjust_log_stock")).isZero();
    }

    /** 快速流程配置为一般入口及无人审批流程均不允许导入。 */
    @Test public void automaticGeneralFlowShouldBeRejectedWithoutChangingSingleFastFlow() throws Exception {
        StockPoolExcelImportService imports = importService();
        StockPoolExcelImportReq req = upload(imports, false, false, "in", "600001.SH");
        sql("UPDATE ip_investment_pool SET in_flow_id=20,in_flow_key='stock_fast' WHERE id=1");
        assertThat(imports.checkImport(req).getCheckItems().get(0).isCanAdjust()).isFalse();
        assertThat(count("ip_adjust_log_stock")).isZero();
        assertThat(status(apply.addAdjustLog(request("600002.SH", true, 1L)))).isEqualTo("20");
    }

    /** 批量候选默认推荐，支持跨行改选一般流程后一次提交 */
    @Test public void pagedExcelShouldRecommendBatchAndHonorChangedNormalFlow() throws Exception {
        sql("UPDATE ip_investment_pool SET batch_in_flow_id=10,batch_in_flow_key='stock_normal',"
                + "batch_in_flow_name='股票批量入库' WHERE id IN (1,2)");
        StockPoolExcelImportService imports = importService();
        StockPoolExcelImportReq req = upload(imports, false, false, "in", "600001.SH", "600002.SH");
        req.setPagedCheckResults(true);
        req.setCheckVersion(imports.checkImport(req).getCheckVersion());

        List<ObjectNode> rows = imports.queryCheckPage(req).getRecords();
        assertThat(rows).hasSize(2);
        for (ObjectNode row : rows) {
            assertThat(row.path("selectedFlowType").asText()).isEqualTo("batchInbound");
            JsonNode options = row.path("flowOptions");
            assertThat(options.get(0).path("flowName").asText()).isEqualTo("股票批量入库");
            assertThat(options.get(0).path("recommended").asBoolean()).isTrue();
            assertThat(options.get(1).path("flowType").asText()).isEqualTo("normalInbound");
            assertThat(options.get(1).path("recommended").asBoolean()).isFalse();
        }

        ExcelImportCheckReq.FlowChoice keepNormal = new ExcelImportCheckReq.FlowChoice();
        keepNormal.setResultId(rows.get(1).path("checkResultId").asText());
        keepNormal.setFlowId(10L);
        keepNormal.setFlowKey("stock_normal");
        keepNormal.setFlowType("normalInbound");
        req.setFlowChoices(Collections.singletonList(keepNormal));
        assertThat(imports.submitImport(req).getLogIds()).hasSize(2);
        assertThat(jdbc.queryForList("SELECT flow_type FROM ip_adjust_log_stock ORDER BY target_pool_id", String.class))
                .containsExactly("batchInbound", "normalInbound");
        assertThat(jdbc.queryForList("SELECT audit_status FROM ip_adjust_log_stock", String.class)).containsOnly("00");
    }

    /** 已配置的直通批量流程和一般流程同时可选，批量流程提交后直接入池 */
    @Test
    public void excelShouldOfferDirectBatchAndSaveApprovedInbound() throws Exception {
        sql("UPDATE ip_investment_pool SET batch_in_flow_id=20,batch_in_flow_key='stock_fast',"
                + "batch_in_flow_name='股票批量入库流程' WHERE id IN (1,2)");
        StockPoolExcelImportService imports = importService();
        StockPoolExcelImportReq req = upload(imports, false, false, "in", "600001.SH", "600002.SH");
        List<StockPoolExcelImportCheckItemDto> rows = imports.checkImport(req).getCheckItems();
        assertThat(rows).hasSize(2).allSatisfy(row -> {
            assertThat(row.getSelectedFlowType()).isEqualTo("batchInbound");
            assertThat(row.getFlowOptions()).extracting(option -> option.getFlowType())
                    .containsExactly("batchInbound", "normalInbound");
        });

        List<Long> ids = imports.submitImport(req).getLogIds();
        assertThat(ids).hasSize(2);
        assertThat(jdbc.queryForList("SELECT audit_status FROM ip_adjust_log_stock", String.class))
                .containsExactly("20", "20");
        assertThat(jdbc.queryForList("SELECT flow_type FROM ip_adjust_log_stock", String.class))
                .containsExactly("batchInbound", "batchInbound");
        assertThat(jdbc.queryForList("SELECT adjust_log_id FROM ip_pool_status_stock WHERE is_deleted=0", Long.class))
                .containsExactlyInAnyOrderElementsOf(ids);
        assertThat(jdbc.queryForList("SELECT node_type FROM ip_adjust_step_stock WHERE adjust_log_id=? ORDER BY id",
                String.class, ids.get(0))).containsExactly("start", "approval", "end");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ip_adjust_step_stock WHERE step_status='pending'",
                Integer.class)).isZero();
    }

    /** 直通调出结束当前在池记录并写入通过日志 */
    @Test
    public void excelShouldSaveApprovedDirectOutbound() throws Exception {
        sql("UPDATE ip_investment_pool SET batch_out_flow_id=20,batch_out_flow_key='stock_fast' WHERE id=1");
        sql("INSERT INTO ip_pool_status_stock(stock_code,target_pool_id,audit_status,is_deleted) VALUES('600001.SH',1,'20',0)");
        StockPoolExcelImportService imports = importService();
        StockPoolExcelImportReq req = upload(imports, false, false, "out", "600001.SH");
        assertThat(imports.checkImport(req).getCheckItems().get(0).getSelectedFlowType()).isEqualTo("batchOutbound");

        assertThat(imports.submitImport(req).getLogIds()).hasSize(1);
        assertThat(jdbc.queryForObject("SELECT audit_status FROM ip_adjust_log_stock", String.class)).isEqualTo("20");
        assertThat(jdbc.queryForObject("SELECT is_deleted FROM ip_pool_status_stock", Integer.class)).isEqualTo(1);
    }

    /** 目标池配置最大上限数量时不再产生容量告警，直通批量按 Excel 口径落池 */
    @Test
    public void excelShouldIgnoreMaxCapacityForDirectBatch() throws Exception {
        sql("UPDATE ip_investment_pool SET batch_in_flow_id=20,batch_in_flow_key='stock_fast',max_capacity=1 WHERE id=1");
        StockPoolExcelImportService imports = importService();
        StockPoolExcelImportReq req = upload(imports, false, false, "in", "600001.SH", "600002.SH");
        jdbc.update("UPDATE sys_imp_tmp_detl SET fld004='股票池1' WHERE imp_id=? AND fld001='600002.SH'", req.getImpId());
        sql("INSERT INTO ip_pool_status_stock(stock_code,target_pool_id,audit_status,is_deleted) VALUES('600003.SH',1,'20',0)");
        assertThat(imports.checkImport(req).getCheckItems()).hasSize(2).allSatisfy(row -> {
            assertThat(row.isCanAdjust()).isTrue();
            assertThat(row.getWarnings()).doesNotContain("目标投资池容量已满");
        });

        assertThat(imports.submitImport(req).getLogIds()).hasSize(2);
        assertThat(count("ip_adjust_log_stock")).isEqualTo(2);
        assertThat(count("ip_pool_status_stock")).isEqualTo(3);
    }

    /** 批量流程变更后旧快照不能提交，重新校验回退到可用的一般流程 */
    @Test public void excelShouldRejectStaleBatchChoiceAndFallBackToNormal() throws Exception {
        sql("UPDATE ip_investment_pool SET batch_in_flow_id=10 WHERE id=1");
        StockPoolExcelImportService imports = importService();
        StockPoolExcelImportReq req = upload(imports, false, false, "in", "600001.SH");
        assertThat(imports.checkImport(req).getCheckItems().get(0).getSelectedFlowType()).isEqualTo("batchInbound");
        // 批量流程改配未发布的定义，重新校验时回退到有效的一般流程
        sql("UPDATE ip_investment_pool SET batch_in_flow_id=99,batch_in_flow_key='stock_unpublished' WHERE id=1");
        assertThatThrownBy(() -> imports.submitImport(req)).isInstanceOf(BizException.class)
                .hasMessageContaining("所选的一般或批量审批流程已失效");
        assertThat(count("ip_adjust_log_stock")).isZero();
        StockPoolExcelImportCheckItemDto rechecked = imports.checkImport(req).getCheckItems().get(0);
        assertThat(rechecked.getSelectedFlowType()).isEqualTo("normalInbound");
        assertThat(rechecked.getFlowOptions()).hasSize(1);
    }

    /** 一般流程必须使用当前目标池的已发布版本与Key。 */
    @Test public void unpublishedAndMismatchedGeneralFlowShouldBeBlocked() throws Exception {
        StockPoolExcelImportService imports = importService();
        StockPoolExcelImportReq req = upload(imports, false, false, "in", "600001.SH");
        sql("UPDATE ip_investment_pool SET in_flow_key='wrong-key' WHERE id=1");
        assertThat(imports.checkImport(req).getCheckItems().get(0).isCanAdjust()).isFalse();
        sql("UPDATE ip_investment_pool SET in_flow_key='stock_normal' WHERE id=1");
        when(flows.queryFlowVersionByFlowIdList(10L, null)).thenReturn(Collections.emptyList());
        assertThat(imports.checkImport(req).getCheckItems().get(0).isCanAdjust()).isFalse();
        assertThat(count("ip_adjust_log_stock")).isZero();
    }

    /** 初始路由直接结束时，孤立人工节点不能使自动一般流程被误判为可导入。 */
    @Test public void unreachableManualNodeShouldNotMakeAutomaticFlowSelectable() throws Exception {
        StockPoolExcelImportService imports = importService();
        StockPoolExcelImportReq req = upload(imports, false, false, "in", "600001.SH");
        when(flows.queryFlowEdgeListByVersionId(10L)).thenReturn(Arrays.asList(
                edge(101, 102, "auto"), edge(102, 105, "submit"), edge(103, 105, "approve")));
        assertThat(imports.checkImport(req).getCheckItems().get(0).isCanAdjust()).isFalse();
        assertThatThrownBy(() -> imports.submitImport(req)).isInstanceOf(BizException.class);
        assertThat(count("ip_adjust_log_stock")).isZero();
    }

    /** 对齐债券：Excel 导入不因目标池报告限制阻断提交、驳回修改或终审 */
    @Test public void latestReportRequirementsShouldBlockSubmissionApprovalAndRejectedModification() throws Exception {
        // 修改后重提还需一位未参与审批的处理人。
        addHandler(106L, 103L, 6L);
        StockPoolExcelImportService imports = importService();
        StockPoolExcelImportReq req = upload(imports, false, false, "in", "600001.SH");
        sql("UPDATE ip_investment_pool SET in_report_restriction='any' WHERE id=1");
        imports.checkImport(req);
        imports.submitImport(req);
        StockAdjustSubmitDto group = batchGroup("600001.SH");
        audit.submitAdjustAudit(auditReq(group, "5", "reject"));
        assertThat(status(group)).isEqualTo("11");
        audit.submitAdjustAudit(auditReq(group, "1", "approve"));
        assertThat(status(group)).isEqualTo("00");
        audit.submitAdjustAudit(auditReq(group, "6", "approve"));
        assertThat(status(group)).isEqualTo("20");
        assertThat(count("ip_pool_status_stock")).isEqualTo(1);
    }

    /** Excel 评级限制在提交和终审沿用提示口径 */
    @Test public void excelRatingChangeShouldNotBlockFinalApproval() throws Exception {
        sql("UPDATE ip_investment_pool SET grade_astrict='buy' WHERE id=1",
                "INSERT INTO rrs_stock_rating(stock_code,rating_code,rating_date,is_deleted) VALUES('600001.SH','buy','2026-10-01',0)");
        StockPoolExcelImportService imports = importService();
        StockPoolExcelImportReq req = upload(imports, false, false, "in", "600001.SH");
        imports.checkImport(req); imports.submitImport(req);
        StockAdjustSubmitDto group = batchGroup("600001.SH");
        sql("INSERT INTO rrs_stock_rating(stock_code,rating_code,rating_date,is_deleted) VALUES('600001.SH','sell','2026-10-08',0)");
        audit.submitAdjustAudit(auditReq(group, "5", "approve"));
        assertThat(status(group)).isEqualTo("20");
        assertThat(count("ip_pool_status_stock")).isEqualTo(1);
    }

    /** 清空先保存调出申请，成员等待审批且不会提前释放容量；Excel 清空不受报告限制阻断 */
    @Test public void clearShouldSaveFirstWithoutFreeingCapacity() throws Exception {
        sql("INSERT INTO ip_pool_status_stock(stock_code,target_pool_id,audit_status,is_deleted) VALUES('600003.SH',1,'20',0)");
        StockPoolExcelImportService imports = importService();
        StockPoolExcelImportReq req = upload(imports, true, false, "in", "600001.SH");
        assertThat(imports.checkImport(req).getCheckItems()).hasSize(2);
        imports.submitImport(req);
        assertThat(jdbc.queryForList("SELECT adjust_type FROM ip_adjust_log_stock ORDER BY id", String.class)).containsExactly("Excel清空", "Excel导入");
        assertThat(jdbc.queryForObject("SELECT is_deleted FROM ip_pool_status_stock", Integer.class)).isZero();
        sql("UPDATE ip_investment_pool SET max_capacity=1 WHERE id=1");
        req = upload(imports, true, false, "in", "600002.SH");
        assertThat(imports.checkImport(req).getCheckItems()).anySatisfy(row -> {
            assertThat(row.getItemTag()).isEqualTo("manual");
            assertThat(row.isCanAdjust()).isTrue();
            assertThat(row.getWarnings()).doesNotContain("目标投资池容量已满");
        });
        sql("UPDATE ip_investment_pool SET out_report_restriction='any' WHERE id=1");
        StockAdjustSubmitDto clearing = batchGroup("600003.SH");
        audit.submitAdjustAudit(auditReq(clearing, "5", "approve"));
        assertThat(status(clearing)).isEqualTo("20");
    }

    /** 构造绑定真实通用临时表、股票服务及事务的导入编排。 */
    private StockPoolExcelImportService importService() {
        sql("INSERT INTO ip_investment_pool(id,pool_name,pool_category,status,is_deleted) VALUES(10,'股票库','stock','enabled',0)",
                "UPDATE ip_investment_pool SET parent_id=10 WHERE id IN (1,2,3)");
        StockPoolExcelImportService target = new StockPoolExcelImportService();
        ReflectionTestUtils.setField(target, "stockPoolExcelImportMapper", session.getMapper(StockPoolExcelImportMapper.class));
        ReflectionTestUtils.setField(target, "excelImportCheckSnapshotService", snapshotService());
        ReflectionTestUtils.setField(target, "stockPoolAdjustMapper", adjustments);
        ReflectionTestUtils.setField(target, "stockPoolAdjustService", apply);
        ReflectionTestUtils.setField(target, "investmentPoolMapper", pools);
        ReflectionTestUtils.setField(target, "sysAttachmentService", attachments);
        return transactional(target);
    }

    /** 上传真实四列文件，各来源按顺序映射不同目标池。 */
    private StockPoolExcelImportReq upload(StockPoolExcelImportService imports, boolean clear, boolean relations,
                                           String direction, String... codes) throws Exception {
        StockPoolExcelImportReq req = new StockPoolExcelImportReq();
        req.setCurrentUserId("1"); req.setCurrentUserName("管理员"); req.setDirection(direction);
        req.setClearTarget(clear); req.setAllowLinkMutex(relations);
        try (XSSFWorkbook book = new XSSFWorkbook(); ByteArrayOutputStream bytes = new ByteArrayOutputStream()) {
            book.createSheet("股票导入").createRow(0);
            String[] headers = {"父池名称", "子池名称", "股票名称", "股票代码"};
            for (int index = 0; index < 4; index++) {
                book.getSheetAt(0).getRow(0).createCell(index).setCellValue(headers[index]);
            }
            for (int row = 0; row < codes.length; row++) {
                book.getSheetAt(0).createRow(row + 1);
                String[] values = {"股票库", "股票池" + (row + 1), "名单名称", codes[row]};
                for (int column = 0; column < 4; column++) {
                    book.getSheetAt(0).getRow(row + 1).createCell(column).setCellValue(values[column]);
                }
            }
            book.write(bytes);
            req.setImpId(imports.uploadExcel(req, new MockMultipartFile("file", "股票.xlsx", "application/octet-stream", bytes.toByteArray()), null).getImpId());
        }
        return req;
    }

    /** 设置发布的一般/快速流程和对应节点、连线、用户。 */
    private void configureFlow(Long id,boolean fast,String strategy) {
        FlowDefinitionBo definition=new FlowDefinitionBo(); definition.setId(id); definition.setFlowKey(fast?"stock_fast":"stock_normal"); definition.setName("股票流程"); definition.setStatus("active");
        FlowVersionBo version=new FlowVersionBo(); version.setId(id); version.setStatus("active");
        List<FlowNodeBo> nodes=new ArrayList<>(); List<FlowEdgeBo> edges=new ArrayList<>(); List<NodeApprovalConfigBo> configs=new ArrayList<>();
        long base=id*10; nodes.add(node(base+1,id,"start","开始")); nodes.add(node(base+2,id,"approval","发起")); nodes.add(node(base+5,id,"end","结束"));
        configs.add(config(base+2,"initiator")); edges.add(edge(base+1,base+2,"auto"));
        if (fast) {
            edges.add(edge(base+2,base+5,"submit"));
        } else {
            nodes.add(node(base+3,id,"approval","审核")); nodes.add(node(base+4,id,"approval","修改"));
            configs.add(config(base+3,strategy)); configs.add(config(base+4,"initiator"));
            edges.add(edge(base+2,base+3,"submit")); edges.add(edge(base+3,base+5,"approve")); edges.add(edge(base+3,base+4,"reject"));
            edges.add(edge(base+4,base+3,"resubmit")); edges.add(edge(base+4,base+5,"reject"));
            handlers.removeIf(h -> h.getApprovalConfigId().equals(base+3)); addHandler(base+3,base+3,5L);
        }
        when(flows.queryFlowById(id)).thenReturn(definition); when(flows.queryFlowVersionByFlowIdList(id,null)).thenReturn(Collections.singletonList(version));
        when(flows.queryFlowNodeListByVersionId(id)).thenReturn(nodes); when(flows.queryFlowEdgeListByVersionId(id)).thenReturn(edges);
        when(flows.queryApprovalConfigListByVersionId(id)).thenReturn(configs);
        when(flows.queryApprovalHandlerListByVersionId(id)).thenAnswer(call -> new ArrayList<>(handlers));
        for (FlowNodeBo node : nodes) {
            when(flows.queryFlowNodeById(node.getId())).thenReturn(node);
        }
    }

    /** 创建流程节点。 */
    private FlowNodeBo node(long id,long version,String type,String label) { FlowNodeBo n=new FlowNodeBo();n.setId(id);n.setVersionId(version);n.setNodeId("n"+id);n.setNodeType(type);n.setLabel(label);n.setSortOrder((int)(id%10));return n; }
    /** 创建动作路由连线。 */
    private FlowEdgeBo edge(long from,long to,String action) { FlowEdgeBo e=new FlowEdgeBo();e.setFromNodeId(from);e.setToNodeId(to);e.setRouteAction(action);return e; }
    /** 创建审批配置。 */
    private NodeApprovalConfigBo config(long node,String strategy) { NodeApprovalConfigBo c=new NodeApprovalConfigBo();c.setId(node);c.setNodeId(node);c.setApprovalStrategy(strategy);return c; }
    /** 添加用户审批人。 */
    private void addHandler(long id,long config,long user) { NodeApprovalHandlerBo h=new NodeApprovalHandlerBo();h.setId(id);h.setApprovalConfigId(config);h.setHandlerType("user");h.setHandlerId(user);h.setHandlerName("审批人"+user);handlers.add(h); }
    /** 在内存数据库准备有效股票基础主行。 */
    private void stock(String code) { jdbc.update("INSERT INTO rrs_stockinfo(stock_code,stock_name,stock_short_name,industry_code,industry_name,security_type,security_status,market_code,is_deleted,previous_close_price) VALUES(?,?,?,?,?,?,?,?,?,?)",code,"股票"+code,"股票简称","A02","林业","stock_a","L","SSE",0,0); }
    /** 创建手工申请。 */
    private StockPoolAdjustSubmitReq request(String code,boolean fast,Long pool) { StockPoolAdjustSubmitReq q=new StockPoolAdjustSubmitReq();q.setStockCode(code);q.setAdjusterId("1");q.setAdjusterName("管理员");q.setItems(new ArrayList<>(Collections.singletonList(item(pool,"manual",fast,"调入"))));return q; }
    /** 查询批量提交后本股票的真实日志及独立批次，复用既有审核请求助手。 */
    private StockAdjustSubmitDto batchGroup(String code) {
        StockAdjustSubmitDto group = new StockAdjustSubmitDto();
        group.setAdjustLogIds(jdbc.queryForList("SELECT id FROM ip_adjust_log_stock WHERE stock_code=? ORDER BY id", Long.class, code));
        group.setAdjustBatchNos(jdbc.queryForList("SELECT DISTINCT adjust_batch_no FROM ip_adjust_log_stock WHERE stock_code=?", String.class, code));
        return group;
    }
    /** 保持真实 Mapper 行为，同时允许观察或模拟指定写入失败。 */
    private StockPoolAdjustMapper observeAdjustments() {
        StockPoolAdjustMapper observed = mock(StockPoolAdjustMapper.class, AdditionalAnswers.delegatesTo(adjustments));
        ReflectionTestUtils.setField(apply, "stockPoolAdjustMapper", observed);
        return observed;
    }
    /** 创建同组调整项。 */
    private StockPoolAdjustSubmitReq.AdjustItem item(Long pool,String tag,boolean fast,String direction) { StockPoolAdjustSubmitReq.AdjustItem i=new StockPoolAdjustSubmitReq.AdjustItem();i.setTargetPoolId(pool);i.setItemTag(tag);i.setAdjustMode(direction);i.setAdjustGroupKey("stock-group-1");i.setFlowId(fast?20L:10L);i.setFlowKey(fast?"stock_fast":"stock_normal");i.setFlowType((fast?"fast":"normal")+(direction.equals("调入")?"Inbound":"Outbound"));return i; }
    /** 从真实待办取得审核请求，未授权用户使用现存待办 ID 验证权限。 */
    private StockPoolAdjustAuditReq auditReq(StockAdjustSubmitDto submitted,String user,String action) { List<StockAdjustStepBo> steps=adjustments.queryAdjustStepByBatchList(submitted.getAdjustLogIds().get(0),submitted.getAdjustBatchNos().get(0));StockAdjustStepBo s=steps.stream().filter(row -> "pending".equals(row.getStepStatus()) && user.equals(row.getHandlerId())).findFirst().orElseGet(() -> steps.stream().filter(row -> "pending".equals(row.getStepStatus())).findFirst().get());StockPoolAdjustAuditReq req=new StockPoolAdjustAuditReq();req.setStepId(s.getId());req.setAdjustLogId(s.getAdjustLogId());req.setAdjustBatchNo(s.getAdjustBatchNo());req.setHandlerId(user);req.setHandlerName("用户"+user);req.setProcessAction(action);req.setProcessComment("处理意见");return req; }
    /** 当前批次状态。 */
    private String status(StockAdjustSubmitDto q) { return jdbc.queryForObject("SELECT audit_status FROM ip_adjust_log_stock WHERE id=?",String.class,q.getAdjustLogIds().get(0)); }
    /** 查询固定测试表行数。 */
    private int count(String table) { return jdbc.queryForObject("SELECT COUNT(*) FROM "+table,Integer.class); }
    /** 在 H2 执行固定测试数据准备。 */
    private void sql(String... commands) {
        for (String command : commands) {
            jdbc.execute(command);
        }
    }
    /** 使用服务注解创建真正事务代理。 */
    @SuppressWarnings("unchecked") private <T> T transactional(T target) { ProxyFactory proxy=new ProxyFactory(target);proxy.setProxyTargetClass(true);proxy.addAdvice(new TransactionInterceptor(transactions,new AnnotationTransactionAttributeSource()));return (T)proxy.getProxy(); }
}
