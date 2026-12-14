package com.znty.rrs.service;

import com.github.pagehelper.PageHelper;
import com.github.pagehelper.PageInterceptor;
import com.znty.rrs.entity.bo.FlowDefinitionBo;
import com.znty.rrs.entity.bo.FlowEdgeBo;
import com.znty.rrs.entity.bo.FlowNodeBo;
import com.znty.rrs.entity.bo.FlowVersionBo;
import com.znty.rrs.entity.bo.FundAdjustLogBo;
import com.znty.rrs.entity.bo.FundInfoBo;
import com.znty.rrs.entity.bo.NodeApprovalConfigBo;
import com.znty.rrs.entity.bo.NodeApprovalHandlerBo;
import com.znty.rrs.entity.fundpooladjust.FundAdjustSubmitDto;
import com.znty.rrs.entity.fundpooladjust.FundInfoDto;
import com.znty.rrs.entity.fundpooladjust.FundPoolAdjustReq;
import com.znty.rrs.entity.fundpooladjust.FundPoolAdjustSubmitReq;
import com.znty.rrs.mapper.FlowMapper;
import com.znty.rrs.mapper.FundPoolAdjustMapper;
import com.znty.rrs.mapper.InvestmentPoolMapper;
import com.znty.rrs.mapper.SysAttachmentMapper;
import com.znty.rrs.mapper.TempFundCodeMapper;
import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.datasource.unpooled.UnpooledDataSource;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.LocalCacheScope;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.junit.After;
import org.junit.Assume;
import org.junit.Before;
import org.junit.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.mybatis.spring.transaction.SpringManagedTransactionFactory;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** 使用生产建表脚本与真实 XML 验证基金单笔快照落表、历史读快照、新发起读主档及批量/无快照回退逻辑 */
public class FundPoolAdjustSnapshotPersistenceTest {
    /** 内存数据库操作组件 */
    private JdbcTemplate jdbc;
    /** 生产基金调整 Mapper */
    private FundPoolAdjustMapper fundMapper;
    /** 带真实事务代理的基金池调整服务 */
    private FundPoolAdjustService service;

    /** 创建隔离内存库并加载生产建表脚本与 Mapper XML */
    @Before
    public void setUp() throws Exception {
        PageHelper.clearPage();
        String version = System.getProperty("java.specification.version");
        int major = Integer.parseInt(version.startsWith("1.") ? version.substring(2) : version);
        Assume.assumeTrue("H2 2.3.232 持久化测试需 Java 11 以上运行时", major >= 11);
        UnpooledDataSource source = new UnpooledDataSource("org.h2.Driver",
                "jdbc:h2:mem:fund_snap_" + UUID.randomUUID()
                        + ";MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_UPPER=false;LOCK_TIMEOUT=10000", "sa", "");
        jdbc = new JdbcTemplate(source);
        for (String name : Arrays.asList("fund/rrs_fundinfo_schema.sql", "fund/rrs_fund_pool_adjust_schema.sql",
                "rrs_pool_init_schema.sql", "rrs_sys_attachment_schema.sql")) {
            String ddl = new String(Files.readAllBytes(Paths.get("sql", name)), StandardCharsets.UTF_8);
            Matcher matcher = Pattern.compile("(?is)CREATE TABLE.*?;").matcher(ddl);
            while (matcher.find()) {
                String table = matcher.group().replaceAll("(?is)\\)\\s*ENGINE\\s*=.*", ")")
                        .replaceAll("(?i)\\bJSON\\b", "VARCHAR(4000)");
                jdbc.execute(table);
            }
        }
        jdbc.execute("CREATE TABLE dict_security_type (id BIGINT PRIMARY KEY,security_type VARCHAR(64)"
                + ",security_type_name VARCHAR(100),category_type VARCHAR(32),sort_order INT,is_deleted INT)");
        jdbc.execute("INSERT INTO dict_security_type VALUES (1,'open_fund','开放式基金','fund',1,0)");
        jdbc.update("INSERT INTO ip_investment_pool(id,pool_name,pool_code,pool_type,pool_category,market_codes,variety_codes"
                        + ",status,is_deleted,in_flow_id,in_flow_key,out_flow_id,out_flow_key,simple_in_flow_id"
                        + ",simple_in_flow_key,simple_out_flow_id,simple_out_flow_key,in_report_restriction"
                        + ",out_report_restriction) VALUES (1,'基金基础池','fund_1','fund','fund','[\"OTC\"]','[\"fund\"]'"
                        + ",'enabled',0,10,'fund_normal',10,'fund_normal',20,'fund_fast',20,'fund_fast','none','none')");
        jdbc.update("INSERT INTO rrs_fundinfo(fund_code,fund_name,fund_short_name,security_type,market_code"
                + ",fund_manager_names,fund_administrator,latest_nav,accumulated_nav,latest_scale,security_status"
                + ",security_source,source_system,is_deleted,crte_time,updt_time)"
                + " VALUES ('FUND001.OF','快照前基金全称','快照前简称','open_fund','OTC','张经理','恒泰资管'"
                + ",1.2345,1.5678,123.4500,'L','official','WIND',0,NOW(),NOW())");

        Configuration config = new Configuration(new Environment("test", new SpringManagedTransactionFactory(), source));
        config.setMapUnderscoreToCamelCase(true);
        config.setLocalCacheScope(LocalCacheScope.STATEMENT);
        PageInterceptor paging = new PageInterceptor();
        Properties props = new Properties();
        props.setProperty("helperDialect", "h2");
        paging.setProperties(props);
        config.addInterceptor(paging);
        for (String name : Arrays.asList("FundPoolAdjustMapper.xml", "InvestmentPoolMapper.xml", "SysAttachmentMapper.xml")) {
            try (InputStream xml = getClass().getResourceAsStream("/mapper/" + name)) {
                new XMLMapperBuilder(xml, config, name, config.getSqlFragments()).parse();
            }
        }
        SqlSessionTemplate session = new SqlSessionTemplate(new SqlSessionFactoryBuilder().build(config));
        fundMapper = session.getMapper(FundPoolAdjustMapper.class);
        InvestmentPoolMapper poolMapper = session.getMapper(InvestmentPoolMapper.class);
        SysAttachmentService attachmentService = new SysAttachmentService();
        ReflectionTestUtils.setField(attachmentService, "sysAttachmentMapper", session.getMapper(SysAttachmentMapper.class));
        InvestmentPoolService poolService = mock(InvestmentPoolService.class);
        Map<Long, String> poolNames = new HashMap<>();
        poolNames.put(1L, "基金基础池");
        when(poolService.queryPoolFullNameMap()).thenReturn(poolNames);
        FlowMapper flowMapper = mockFlowMapper();

        FundPoolAdjustService target = new FundPoolAdjustService();
        ReflectionTestUtils.setField(target, "fundPoolAdjustMapper", fundMapper);
        ReflectionTestUtils.setField(target, "investmentPoolMapper", poolMapper);
        ReflectionTestUtils.setField(target, "investmentPoolService", poolService);
        ReflectionTestUtils.setField(target, "flowMapper", flowMapper);
        ReflectionTestUtils.setField(target, "sysAttachmentService", attachmentService);
        ReflectionTestUtils.setField(target, "tempFundCodeMapper", mock(TempFundCodeMapper.class));
        DataSourceTransactionManager txManager = new DataSourceTransactionManager(source);
        ProxyFactory proxy = new ProxyFactory(target);
        proxy.setProxyTargetClass(true);
        proxy.addAdvice(new TransactionInterceptor(txManager, new AnnotationTransactionAttributeSource()));
        service = (FundPoolAdjustService) proxy.getProxy();
    }

    /** 释放内存测试库 */
    @After
    public void tearDown() {
        PageHelper.clearPage();
        if (jdbc != null) {
            jdbc.execute("SET DB_CLOSE_DELAY 0");
        }
    }

    /** 验证单笔基金调库保存快照；详情/审核读快照、新发起读实时主档；无快照日志自动回退主档 */
    @Test
    public void shouldPersistSnapshotOnSingleAdjustAndRespectNewAdjustmentFlag() {
        FundPoolAdjustSubmitReq submitReq = new FundPoolAdjustSubmitReq();
        submitReq.setFundCode("FUND001.OF");
        submitReq.setFundScore(new BigDecimal("88.50"));
        submitReq.setFundInvestmentType("bond_hybrid");
        submitReq.setNeedRiskLeaderApproval(0);
        submitReq.setAdjusterId("1");
        submitReq.setAdjusterName("管理员");
        submitReq.setAdjustReason("单笔调入快照测试");
        FundPoolAdjustSubmitReq.AdjustItem item = new FundPoolAdjustSubmitReq.AdjustItem();
        item.setTargetPoolId(1L);
        item.setItemTag("manual");
        item.setAdjustMode("调入");
        item.setAdjustGroupKey("fund-group-1");
        item.setFlowId(10L);
        item.setFlowKey("fund_normal");
        item.setFlowType("normalInbound");
        submitReq.setItems(Collections.singletonList(item));

        FundAdjustSubmitDto submitted = service.addAdjustLog(submitReq);
        Long logId = submitted.getAdjustLogIds().get(0);
        String batchNo = submitted.getAdjustBatchNos().get(0);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ip_adjust_fund_snapshot", Integer.class)).isEqualTo(1);

        // 发起后变更基金主档净值、规模与经理，验证历史快照不受影响
        jdbc.update("UPDATE rrs_fundinfo SET fund_name='实时最新基金全称',fund_manager_names='李新经理'"
                + ",latest_nav=2.9999,latest_scale=999.9900 WHERE fund_code='FUND001.OF'");

        FundPoolAdjustReq byLogId = new FundPoolAdjustReq();
        byLogId.setFundCode("FUND001.OF");
        byLogId.setAdjustLogId(logId);
        FundInfoDto snapshotByLog = service.queryFundDetail(byLogId);
        assertThat(snapshotByLog.getFundName()).isEqualTo("快照前基金全称");
        assertThat(snapshotByLog.getFundManagerNames()).isEqualTo("张经理");
        assertThat(snapshotByLog.getLatestNav()).isEqualByComparingTo("1.2345");
        assertThat(snapshotByLog.getLatestScale()).isEqualByComparingTo("123.4500");

        FundPoolAdjustReq byBatchNo = new FundPoolAdjustReq();
        byBatchNo.setFundCode("FUND001.OF");
        byBatchNo.setAdjustBatchNo(batchNo);
        FundInfoDto snapshotByBatch = service.queryFundDetail(byBatchNo);
        assertThat(snapshotByBatch.getFundName()).isEqualTo("快照前基金全称");
        assertThat(snapshotByBatch.getLatestNav()).isEqualByComparingTo("1.2345");

        // 新发起显式传 newAdjustment=true，直接读取最新主档
        FundPoolAdjustReq newReq = new FundPoolAdjustReq();
        newReq.setFundCode("FUND001.OF");
        newReq.setNewAdjustment(Boolean.TRUE);
        FundInfoDto liveMaster = service.queryFundDetail(newReq);
        assertThat(liveMaster.getFundName()).isEqualTo("实时最新基金全称");
        assertThat(liveMaster.getFundManagerNames()).isEqualTo("李新经理");
        assertThat(liveMaster.getLatestNav()).isEqualByComparingTo("2.9999");
        assertThat(liveMaster.getLatestScale()).isEqualByComparingTo("999.9900");

        // 模拟批量/Excel/历史存量无快照日志，查询时回退主档
        FundAdjustLogBo legacyLog = new FundAdjustLogBo();
        legacyLog.setFundCode("FUND001.OF");
        legacyLog.setFundName("批量基金");
        legacyLog.setFundShortName("批量简称");
        legacyLog.setSecurityType("open_fund");
        legacyLog.setAdjustType("手工批量调整");
        legacyLog.setAdjustMode("调入");
        legacyLog.setAdjustBatchNo("FUNDBATCH001");
        legacyLog.setTargetPoolId(1L);
        legacyLog.setTargetPoolName("基金基础池");
        legacyLog.setPoolType("fund");
        legacyLog.setAuditStatus("20");
        legacyLog.setAdjusterId("1");
        legacyLog.setAdjusterName("管理员");
        fundMapper.addAdjustLog(legacyLog);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ip_adjust_fund_snapshot", Integer.class)).isEqualTo(1);

        FundPoolAdjustReq fallbackReq = new FundPoolAdjustReq();
        fallbackReq.setFundCode("FUND001.OF");
        fallbackReq.setAdjustLogId(legacyLog.getId());
        FundInfoDto fallbackDetail = service.queryFundDetail(fallbackReq);
        assertThat(fallbackDetail.getFundName()).isEqualTo("实时最新基金全称");
        assertThat(fallbackDetail.getLatestNav()).isEqualByComparingTo("2.9999");
    }

    /** 验证临时基金占位判断同时识别 security_source='temporary' 与历史 source_system='temporary' */
    @Test
    public void shouldRecognizeTemporaryFundMasterBySecuritySource() {
        FundInfoBo bySecuritySource = new FundInfoBo();
        bySecuritySource.setSecuritySource("temporary");
        bySecuritySource.setSourceSystem("MANUAL");
        assertThat((Boolean) ReflectionTestUtils.invokeMethod(service, "isTemporaryFundMaster", bySecuritySource))
                .isTrue();

        FundInfoBo official = new FundInfoBo();
        official.setSecuritySource("official");
        official.setSourceSystem("WIND");
        assertThat((Boolean) ReflectionTestUtils.invokeMethod(service, "isTemporaryFundMaster", official))
                .isFalse();
    }

    /** 构造最小一般入库流程定义供单笔发起测试使用 */
    private FlowMapper mockFlowMapper() {
        FlowMapper flows = mock(FlowMapper.class);
        FlowDefinitionBo def = new FlowDefinitionBo();
        def.setId(10L);
        def.setFlowKey("fund_normal");
        def.setName("基金一般入库");
        def.setStatus("active");
        FlowVersionBo ver = new FlowVersionBo();
        ver.setId(10L);
        ver.setStatus("active");
        List<FlowNodeBo> nodes = new ArrayList<>();
        nodes.add(node(101L, 10L, "start", "开始", 1));
        nodes.add(node(102L, 10L, "approval", "发起", 2));
        nodes.add(node(103L, 10L, "approval", "审核", 3));
        nodes.add(node(105L, 10L, "end", "结束", 4));
        List<NodeApprovalConfigBo> configs = new ArrayList<>();
        configs.add(config(102L, "initiator"));
        configs.add(config(103L, "preempt"));
        List<FlowEdgeBo> edges = new ArrayList<>();
        edges.add(edge(101L, 102L, "auto"));
        edges.add(edge(102L, 103L, "submit"));
        edges.add(edge(103L, 105L, "approve"));
        NodeApprovalHandlerBo handler = new NodeApprovalHandlerBo();
        handler.setId(103L);
        handler.setApprovalConfigId(103L);
        handler.setHandlerType("user");
        handler.setHandlerId(5L);
        handler.setHandlerName("审批人5");
        when(flows.queryFlowById(10L)).thenReturn(def);
        when(flows.queryFlowVersionByFlowIdList(10L, null)).thenReturn(Collections.singletonList(ver));
        when(flows.queryFlowNodeListByVersionId(10L)).thenReturn(nodes);
        when(flows.queryFlowEdgeListByVersionId(10L)).thenReturn(edges);
        when(flows.queryApprovalConfigListByVersionId(10L)).thenReturn(configs);
        when(flows.queryApprovalHandlerListByVersionId(10L)).thenReturn(Collections.singletonList(handler));
        for (FlowNodeBo n : nodes) {
            when(flows.queryFlowNodeById(n.getId())).thenReturn(n);
        }
        return flows;
    }

    /** 构造流程节点 */
    private FlowNodeBo node(long id, long versionId, String type, String label, int order) {
        FlowNodeBo n = new FlowNodeBo();
        n.setId(id);
        n.setVersionId(versionId);
        n.setNodeId("n" + id);
        n.setNodeType(type);
        n.setLabel(label);
        n.setSortOrder(order);
        return n;
    }

    /** 构造节点审批配置 */
    private NodeApprovalConfigBo config(long nodeId, String strategy) {
        NodeApprovalConfigBo c = new NodeApprovalConfigBo();
        c.setId(nodeId);
        c.setNodeId(nodeId);
        c.setApprovalStrategy(strategy);
        return c;
    }

    /** 构造流程连线 */
    private FlowEdgeBo edge(long from, long to, String action) {
        FlowEdgeBo e = new FlowEdgeBo();
        e.setFromNodeId(from);
        e.setToNodeId(to);
        e.setRouteAction(action);
        return e;
    }
}
