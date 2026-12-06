package com.znty.rrs.service;

import com.github.pagehelper.Page;
import com.github.pagehelper.PageHelper;
import com.github.pagehelper.PageInterceptor;
import com.znty.rrs.entity.mymatters.MyMattersReq;
import com.znty.rrs.entity.mymatters.MyMattersDto;
import com.znty.rrs.mapper.BusinessPermissionMapper;
import java.io.InputStream;
import java.sql.Connection;
import java.sql.Statement;
import java.util.List;
import java.util.Properties;
import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.datasource.unpooled.UnpooledDataSource;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.LocalCacheScope;
import org.apache.ibatis.session.SqlSession;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import static org.assertj.core.api.Assertions.*;

/** 在内存数据库执行入口及债券/基金 Mapper，验证入口去重和事项范围隔离。 */
public class MyMattersMapperSqlTest {
    /** 内存数据库会话 */
    private SqlSession session;
    /** 仅用于页面入口的业务选项查询 */
    private BusinessPermissionMapper entries;

    /** 构造真实 Mapper 和按业务分表的内存测试数据。 */
    @Before
    public void setUp() throws Exception {
        UnpooledDataSource source = new UnpooledDataSource("org.h2.Driver",
                "jdbc:h2:mem:matters" + System.nanoTime() + ";MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", "");
        Configuration config = new Configuration(new Environment("test", new JdbcTransactionFactory(), source));
        config.setMapUnderscoreToCamelCase(true);
        PageInterceptor paging = new PageInterceptor();
        Properties properties = new Properties();
        properties.setProperty("helperDialect", "h2");
        paging.setProperties(properties);
        config.addInterceptor(paging);
        // 在同一测试会话中模拟下一次进入页面时重新读取角色关系。
        config.setLocalCacheScope(LocalCacheScope.STATEMENT);
        for (String name : new String[]{"BusinessPermission", "BondMyMatters", "FundMyMatters", "StockMyMatters"}) {
            String resource = "mapper/" + name + "Mapper.xml";
            try (InputStream in = getClass().getClassLoader().getResourceAsStream(resource)) {
                new XMLMapperBuilder(in, config, resource, config.getSqlFragments()).parse();
            }
        }
        session = new SqlSessionFactoryBuilder().build(config).openSession(true);
        entries = session.getMapper(BusinessPermissionMapper.class);
        // 初始化现有 AIS 角色关系和领域运行表，不创建业务授权表
        sql("CREATE SCHEMA ais_inv_analysis",
                "CREATE TABLE ais_inv_analysis.t_sys_user_role(user_id BIGINT, role_id BIGINT)",
                "CREATE TABLE ais_inv_analysis.t_sys_role(id BIGINT PRIMARY KEY, enable INT, parent_id BIGINT, name VARCHAR(40))",
                "CREATE TABLE wf_flow_definition(id BIGINT PRIMARY KEY, flow_key VARCHAR(20), name VARCHAR(40), description VARCHAR(40), is_deleted INT)",
                "CREATE TABLE wf_flow_node(id BIGINT PRIMARY KEY, flow_id BIGINT, version_id BIGINT, node_type VARCHAR(20))",
                "CREATE TABLE wf_flow_edge(id BIGINT PRIMARY KEY, version_id BIGINT, from_node_id BIGINT, route_action VARCHAR(20))",
                "CREATE TABLE wf_node_approval_config(node_id BIGINT, approval_strategy VARCHAR(20))",
                "CREATE TABLE dict_security_type(security_type VARCHAR(20), category_type VARCHAR(20), is_deleted INT)",
                "INSERT INTO wf_flow_definition VALUES(1,'bond','债券流程','债券',0),(2,'fund','基金流程','基金',0),(3,'stock','股票流程','股票',0)",
                "INSERT INTO wf_flow_node VALUES(1,1,1,'approval'),(2,2,2,'approval'),(3,3,3,'approval')",
                "INSERT INTO dict_security_type VALUES('bond','bond',0)",
                "INSERT INTO ais_inv_analysis.t_sys_role(id, enable, parent_id, name) VALUES"
                        + "(10,1,NULL,'固定收益研究部'),(20,1,NULL,'基金研究'),(30,1,NULL,'权益研究部'),"
                        + "(1,1,10,'固收研究组'),(7,1,20,'基金研究组'),(8,1,30,'权益研究组'),"
                        + "(9,0,20,'停用基金组'),(99,1,7,'基金子组')",
                "INSERT INTO ais_inv_analysis.t_sys_user_role VALUES(2,1),(2,7),(2,7),(2,8),(4,1),(4,8),(5,9),(6,99)");
        for (String suffix : new String[]{"", "_fund", "_stock"}) {
            // 创建当前业务独立的日志和步骤表
            sql("CREATE TABLE ip_adjust_log" + suffix + "(id BIGINT PRIMARY KEY, security_code VARCHAR(40), security_short_name VARCHAR(40), security_type VARCHAR(20), crmw_scode VARCHAR(40), fund_code VARCHAR(40), fund_short_name VARCHAR(40), stock_code VARCHAR(40), stock_short_name VARCHAR(40), target_pool_id BIGINT, target_pool_name VARCHAR(40), adjust_batch_no VARCHAR(40), audit_status VARCHAR(10), adjuster_id VARCHAR(20), adjuster_name VARCHAR(40), adjust_mode VARCHAR(10), pool_type VARCHAR(20), flow_id BIGINT, is_deleted INT)",
                "CREATE TABLE ip_adjust_step" + suffix + "(id BIGINT PRIMARY KEY, adjust_log_id BIGINT, adjust_batch_no VARCHAR(40), flow_node_id BIGINT, node_label VARCHAR(40), step_status VARCHAR(20), handler_id VARCHAR(20), start_time TIMESTAMP, approval_strategy VARCHAR(20))");
            for (int id=1; id<=4; id++) {
                int flow = suffix.isEmpty() ? 1 : suffix.equals("_fund") ? 2 : 3;
                // 插入本人和其他人的待处理、已完成及发起记录
                sql("INSERT INTO ip_adjust_log" + suffix + " VALUES(" + id + ",'B" + id + "','债券" + id + "','bond',NULL,'F" + id + "','基金" + id + "','S" + id + "','股票" + id + "',1,'池','batch" + id + "','00','" + (id==3 ? "2" : "9") + "','发起人','in','bond'," + flow + ",0)",
                    "INSERT INTO ip_adjust_step" + suffix + " VALUES(" + id + "," + id + ",'batch" + id + "'," + flow + ",'审核','" + (id>=3 ? "approve" : "pending") + "','" + (id==1 || id==3 ? "2" : "9") + "',CURRENT_TIMESTAMP,'all')");
            }
        }
    }

    /** 关闭当前测试的数据库会话。 */
    @After
    public void tearDown() {
        if (session != null) {
            session.close();
        }
    }

    /** 按启用角色的直属部门匹配业务，多部门按债券、股票、基金顺序取首个 */
    @Test public void shouldQueryBusinessDomainFromEnabledRolesInOrder() throws Exception {
        sql("INSERT INTO ais_inv_analysis.t_sys_role VALUES"
                        + "(101,1,NULL,'固定收益研究部'),(102,1,NULL,'权益研究部'),(103,1,NULL,'基金研究'),"
                        + "(111,1,101,'债券组'),(112,1,102,'股票组'),(113,1,103,'基金组'),"
                        + "(114,0,101,'停用组'),(115,1,111,'债券子组')",
                "INSERT INTO ais_inv_analysis.t_sys_user_role VALUES"
                        + "(11,111),(11,112),(11,113),(12,112),(12,113),(12,114),(13,113),(14,114),(15,101),(15,115)");

        assertThat(entries.queryBusinessDomainByRole(11L)).isEqualTo("bond");
        assertThat(entries.queryBusinessDomainByRole(12L)).isEqualTo("stock");
        assertThat(entries.queryBusinessDomainByRole(13L)).isEqualTo("fund");
        assertThat(entries.queryBusinessDomainByRole(14L)).isEqualTo("other");
        assertThat(entries.queryBusinessDomainByRole(15L)).isEqualTo("other");
        assertThat(entries.queryBusinessDomainByRole(16L)).isEqualTo("other");
    }

    /** 多角色和重复关联只返回一份业务选项，禁用和非直属角色不产生入口。 */
    @Test public void unionShouldDeduplicateAndRespectEffectiveDirectRoles() throws Exception {
        assertThat(entries.queryBusinessDomainList(2L)).extracting("businessDomain").containsExactly("bond","fund","stock");
        assertThat(entries.queryBusinessDomainList(4L)).extracting("businessDomain").containsExactly("bond","stock");
        assertThat(entries.queryBusinessDomainList(5L)).isEmpty();
        assertThat(entries.queryBusinessDomainList(6L)).isEmpty();
        assertThat(entries.queryBusinessDomainList(10000L)).isEmpty();
        // 为当前用户增加同部门重复角色，入口列表仍保持去重
        sql("INSERT INTO ais_inv_analysis.t_sys_role(id, enable, parent_id, name) VALUES(11,1,10,'固收研究二组')",
                "INSERT INTO ais_inv_analysis.t_sys_user_role VALUES(2,11),(2,11)");
        assertThat(entries.queryBusinessDomainList(2L)).extracting("businessDomain").containsExactly("bond","fund","stock");
        // 停用其中一个债券子角色，另一个同部门启用子角色继续提供入口
        sql("UPDATE ais_inv_analysis.t_sys_role SET enable=0 WHERE id=11");
        assertThat(entries.queryBusinessDomainList(2L)).extracting("businessDomain").containsExactly("bond","fund","stock");
        // 停用用户 4 的全部直属角色后，入口列表为空
        sql("UPDATE ais_inv_analysis.t_sys_role SET enable=0 WHERE id IN (1,8)");
        assertThat(entries.queryBusinessDomainList(4L)).isEmpty();
    }

    /** 管理员直授无需角色，且管理员与部门角色重叠时只展示一次。 */
    @Test public void directUserPermissionsShouldNotDependOnRoles() throws Exception {
        assertThat(entries.queryBusinessDomainList(1L)).extracting("businessDomain").containsExactly("bond","fund","stock");
        assertThat(entries.queryBusinessDomainList(3L)).isEmpty();
        // 将管理员加入基金研究组，验证相同业务仍然去重
        sql("INSERT INTO ais_inv_analysis.t_sys_user_role VALUES(1,7),(1,7)");
        assertThat(entries.queryBusinessDomainList(1L)).extracting("businessDomain").containsExactly("bond","fund","stock");
        // 停用基金研究组，验证管理员直授不随角色撤销而消失
        sql("UPDATE ais_inv_analysis.t_sys_role SET enable=0 WHERE id=7");
        assertThat(entries.queryBusinessDomainList(1L)).extracting("businessDomain").containsExactly("bond","fund","stock");
    }

    /** 普通用户在每个业务内只读取本人处理及本人发起的事项。 */
    @Test public void eachDomainShouldRestrictPendingCompletedAndInitiated() {
        for (String domain : new String[]{"bond","fund","stock"}) {
            // 构造普通用户的当前业务查询
            MyMattersReq req = request(domain,"pending","2");
            assertThat(rows(domain,"queryMyMattersPage",req)).extracting("adjustLogId").containsExactly(1L);
            req.setStepStatus("completed");
            assertThat(rows(domain,"queryMyMattersPage",req)).extracting("adjustLogId").containsExactly(3L);
            assertThat(rows(domain,"queryMyInitiatedMattersPage",req)).extracting("adjustLogId").containsExactly(3L);
            req.setCurrentUserId("4");
            req.setStepStatus("pending");
            assertThat(rows(domain,"queryMyMattersPage",req)).isEmpty();
        }
    }

    /** 相同目标池下，单券凭证走证券审批，带凭证代码的组合走 CRMW 审批 */
    @Test
    public void crmwPoolShouldRouteByAdjustmentObject() throws Exception {
        sql("INSERT INTO dict_security_type VALUES('crmw','bond',0)",
                "UPDATE ip_adjust_log SET pool_type='crmw', target_pool_id=18, security_type='crmw', adjuster_id='2' WHERE id=1",
                "UPDATE ip_adjust_log SET pool_type='crmw', target_pool_id=18, crmw_scode='CRMW.IB', adjuster_id='2' WHERE id=2");

        MyMattersReq req = request("bond", "pending", "1");
        assertThat(rows("bond", "queryMyMattersPage", req)).extracting(MyMattersDto::getBusinessScene)
                .containsExactly("crmwAdjust", "securityAdjust");

        req.setCurrentUserId("2");
        assertThat(rows("bond", "queryMyInitiatedMattersPage", req)).extracting(MyMattersDto::getBusinessScene)
                .contains("crmwAdjust", "securityAdjust");
    }

    /** 原管理员 ID 可查全量事项，但本人发起列表不扩大；边界外 ID 仍按本人范围。 */
    @Test public void globalAdminIdsShouldControlMatterScopeWithoutEntryPermission() {
        for (String domain : new String[]{"bond", "fund", "stock"}) {
            for (String userId : new String[]{"1", "10000", "10100"}) {
                // 构造管理员查询，独立验证全量范围和本人发起范围
                MyMattersReq req = request(domain, "pending", userId);
                assertThat(rows(domain, "queryMyMattersPage", req)).extracting("adjustLogId").containsExactly(2L, 1L);
                req.setStepStatus("completed");
                assertThat(rows(domain, "queryMyMattersPage", req)).extracting("adjustLogId").containsExactly(4L, 3L);
                assertThat(rows(domain, "queryMyInitiatedMattersPage", req)).isEmpty();
            }
            for (String userId : new String[]{"9999", "10101"}) {
                // 验证管理员区间之外的用户不能读取他人待办
                MyMattersReq req = request(domain, "pending", userId);
                assertThat(rows(domain, "queryMyMattersPage", req)).isEmpty();
            }
        }
    }

    /** 跨业务角色仅提供入口，不赋予全量事项查询能力。 */
    @Test public void entryRoleShouldNotExpandPersonalMatterScope() throws Exception {
        // 用户 2 同时拥有三个部门的直属角色，事项范围仍然只按用户 ID 计算
        assertThat(entries.queryBusinessDomainList(2L)).extracting("businessDomain").containsExactly("bond", "fund", "stock");
        for (String domain : new String[]{"bond", "fund", "stock"}) {
            // 构造跨业务角色成员的普通查询
            MyMattersReq req = request(domain, "pending", "2");
            assertThat(rows(domain, "queryMyMattersPage", req)).extracting("adjustLogId").containsExactly(1L);
            req.setStepStatus("completed");
            assertThat(rows(domain, "queryMyMattersPage", req)).extracting("adjustLogId").containsExactly(3L);
        }
    }

    /** 已完成按整批结束判断，检索和流程选项始终使用当前业务数据。 */
    @Test public void completedShouldWaitForWholeBatchAndFiltersShouldStayInDomain() throws Exception {
        // 构造同批次未结束步骤，验证已完成列表不能提前显示
        sql("INSERT INTO ip_adjust_step_fund VALUES(99,4,'batch3',2,'会签','pending','9',CURRENT_TIMESTAMP,'all')");
        // 构造本人已完成基金事项查询
        MyMattersReq req=request("fund","completed","2");
        assertThat(rows("fund","queryMyMattersPage",req)).isEmpty();
        req.setStepStatus("pending"); req.setSecurityCode("F1");
        assertThat(rows("fund","queryMyMattersPage",req)).extracting("businessDomain","objectCode","businessScene")
                .containsExactly(tuple("fund","F1","fundAdjust"));
        req.setSecurityCode("B1");
        assertThat(rows("fund","queryMyMattersPage",req)).isEmpty();
        // 构造债券请求，验证流程选项不混入基金
        req=request("bond","pending","2");
        assertThat(session.selectList("com.znty.rrs.mapper.BondMyMattersMapper.queryFlowOptionList",req)).extracting("flowId").containsExactly(1L);
        // 构造基金请求，验证流程选项不混入债券
        req=request("fund","pending","2");
        assertThat(session.selectList("com.znty.rrs.mapper.FundMyMattersMapper.queryFlowOptionList",req)).extracting("flowId").containsExactly(2L);
    }

    /** 角色变化只更新下一次入口结果，不影响已明确指定业务的本人事项查询。 */
    @Test public void entryChangesShouldNotBecomeMatterAuthorization() throws Exception {
        assertThat(entries.queryBusinessDomainList(2L)).extracting("businessDomain").containsExactly("bond", "fund", "stock");
        // 停用债券角色后只有基金和股票入口继续显示
        sql("UPDATE ais_inv_analysis.t_sys_role SET enable=0 WHERE id=1");
        assertThat(entries.queryBusinessDomainList(2L)).extracting("businessDomain").containsExactly("fund", "stock");
        // 重新启用恢复入口，删除关联后再次隐藏债券入口
        sql("UPDATE ais_inv_analysis.t_sys_role SET enable=1 WHERE id=1");
        assertThat(entries.queryBusinessDomainList(2L)).extracting("businessDomain").containsExactly("bond", "fund", "stock");
        // 删除债券角色的人员关联
        sql("DELETE FROM ais_inv_analysis.t_sys_user_role WHERE user_id=2 AND role_id=1");
        assertThat(entries.queryBusinessDomainList(2L)).extracting("businessDomain").containsExactly("fund", "stock");
        // 删除基金和股票关联后隐藏所有入口
        sql("DELETE FROM ais_inv_analysis.t_sys_user_role WHERE user_id=2 AND role_id IN (7, 8)");
        assertThat(entries.queryBusinessDomainList(2L)).isEmpty();
        for (String domain : new String[]{"bond", "fund", "stock"}) {
            // 没有入口的用户仍可按原本人事项关系执行领域查询
            MyMattersReq req = request(domain, "pending", "2");
            assertThat(rows(domain, "queryMyMattersPage", req)).extracting("adjustLogId").containsExactly(1L);
        }
        // 启用此前禁用的基金角色，其成员的下一次入口结果随之更新
        sql("UPDATE ais_inv_analysis.t_sys_role SET enable=1 WHERE id=9");
        assertThat(entries.queryBusinessDomainList(5L)).extracting("businessDomain").containsExactly("fund");
    }

    /** 管理员的全量事项在各自业务内独立计数和分页。 */
    @Test public void paginationShouldCountAndPageEachBusinessIndependently() {
        for (String domain : new String[]{"bond", "fund", "stock"}) {
            // 构造管理员的当前业务分页查询
            MyMattersReq req = request(domain, "pending", "1");
            Page<MyMattersDto> first = PageHelper.startPage(1, 1);
            assertThat(rows(domain, "queryMyMattersPage", req)).extracting("adjustLogId").containsExactly(2L);
            assertThat(first.getTotal()).isEqualTo(2);
            Page<MyMattersDto> second = PageHelper.startPage(2, 1);
            assertThat(rows(domain, "queryMyMattersPage", req)).extracting("adjustLogId").containsExactly(1L);
            assertThat(second.getTotal()).isEqualTo(2);
        }
    }

    /** 处理资格来自本人实际待办，不因流程中或曾经参与而自动获得。 */
    @Test public void processingEligibilityShouldUseActualPendingSteps() {
        for (String domain : new String[]{"bond", "fund", "stock"}) {
            // 查询本人待办，普通审批人可以处理他人发起的申请
            MyMattersReq req = request(domain, "pending", "2");
            assertThat(rows(domain, "queryMyMattersPage", req)).extracting("canProcess").containsExactly(true);
            req.setStepStatus("completed");
            // 曾经处理或发起但已经没有待办，只允许查看
            assertThat(rows(domain, "queryMyMattersPage", req)).extracting("canProcess").containsExactly(false);
            assertThat(rows(domain, "queryMyInitiatedMattersPage", req)).extracting("canProcess").containsExactly(false);
        }
    }

    /** 我发起的按发起人回避、提交/修改路由、会签待办和终态共同判断。 */
    @Test public void initiatedEligibilityShouldRespectSemanticNodesAndTerminalStatus() throws Exception {
        // 创建真实提交/修改语义节点；普通审批节点不具备发起人处理语义
        sql("INSERT INTO wf_flow_node VALUES(10,1,10,'approval'),(11,1,10,'approval')",
                "INSERT INTO wf_flow_edge VALUES(10,10,10,'resubmit'),(11,10,11,'submit')",
                "INSERT INTO wf_node_approval_config VALUES(10,'initiator'),(11,'initiator')");
        for (String domain : new String[]{"bond", "fund", "stock"}) {
            String suffix = domain.equals("bond") ? "" : "_" + domain;
            // 本人发起且仍在流程中，但本人不能审批自己的后续节点，也不能处理他人待办
            sql("UPDATE ip_adjust_log" + suffix + " SET adjuster_id='2' WHERE id IN (1,2)");
            // 构造本人发起事项请求
            MyMattersReq req = request(domain, null, "2");
            assertThat(rows(domain, "queryMyInitiatedMattersPage", req)).extracting("canProcess")
                    .containsExactly(false, false, false);
            // 会签最新步骤属于别人，本人仍有驳回修改待办，应该可以处理
            sql("UPDATE ip_adjust_log" + suffix + " SET audit_status='11' WHERE id=1",
                    "INSERT INTO ip_adjust_step" + suffix + " VALUES(101,1,'batch1',10,'修改','pending','2',CURRENT_TIMESTAMP,'initiator')",
                    "INSERT INTO ip_adjust_step" + suffix + " VALUES(102,1,'batch1',10,'修改','pending','9',CURRENT_TIMESTAMP,'initiator')");
            assertThat(rows(domain, "queryMyInitiatedMattersPage", req)).extracting("adjustLogId", "stepId", "canProcess")
                    .contains(tuple(1L, 102L, true));
            // 发起提交节点允许本人处理
            sql("INSERT INTO ip_adjust_step" + suffix + " VALUES(103,2,'batch2',11,'提交','pending','2',CURRENT_TIMESTAMP,'initiator')");
            assertThat(rows(domain, "queryMyInitiatedMattersPage", req)).extracting("adjustLogId", "canProcess")
                    .contains(tuple(2L, true));
            // 处理资格按同批次查询，代表记录上的本人待办已结束时也能识别批内其他记录的本人待办
            sql("UPDATE ip_adjust_step" + suffix + " SET step_status='approve' WHERE id=101",
                    "INSERT INTO ip_adjust_step" + suffix + " VALUES(104,2,'batch1',10,'修改','pending','2',CURRENT_TIMESTAMP,'initiator')");
            assertThat(rows(domain, "queryMyInitiatedMattersPage", req)).extracting("adjustLogId", "canProcess")
                    .contains(tuple(1L, true));
            // 全部本人待办完成后仅可查看，其他会签人仍有待办也不授予处理资格
            sql("UPDATE ip_adjust_step" + suffix + " SET step_status='approve' WHERE handler_id='2'");
            assertThat(rows(domain, "queryMyInitiatedMattersPage", req)).extracting("canProcess")
                    .containsOnly(false);
            // 即使残留待办，终态及 O32 预留状态也不得显示人工处理入口
            sql("UPDATE ip_adjust_step" + suffix + " SET step_status='pending' WHERE id=101");
            for (String status : new String[]{"20", "21", "99", "-1", "32"}) {
                sql("UPDATE ip_adjust_log" + suffix + " SET audit_status='" + status + "' WHERE id=1");
                assertThat(rows(domain, "queryMyInitiatedMattersPage", req)).extracting("adjustLogId", "canProcess")
                        .contains(tuple(1L, false));
            }
        }
    }

    /** 管理员沿用原 ID 区间代办他人或无人待办，普通发起人无待办时只读。 */
    @Test public void initiatedEligibilityShouldRespectAdminBoundaries() throws Exception {
        for (String domain : new String[]{"bond", "fund", "stock"}) {
            String suffix = domain.equals("bond") ? "" : "_" + domain;
            // 验证没有处理人的待办仅管理员可接管
            sql("UPDATE ip_adjust_step" + suffix + " SET handler_id=NULL WHERE id=2");
            for (String userId : new String[]{"1", "10000", "10100", "9999", "10101", "2"}) {
                sql("UPDATE ip_adjust_log" + suffix + " SET adjuster_id='" + userId + "' WHERE id=2");
                // 按本人发起范围查询并验证处理资格不受入口角色扩张
                MyMattersReq req = request(domain, null, userId);
                boolean admin = userId.equals("1") || userId.equals("10000") || userId.equals("10100");
                assertThat(rows(domain, "queryMyInitiatedMattersPage", req)).extracting("adjustLogId", "canProcess")
                        .contains(tuple(2L, admin));
            }
        }
    }

    /** 构造指定业务、步骤状态和当前用户的查询请求。 */
    private MyMattersReq request(String domain,String status,String userId) {
        MyMattersReq req=new MyMattersReq(); req.setBusinessDomain(domain); req.setCurrentUserId(userId);
        req.setStepStatus(status); return req;
    }
    /** 执行指定业务的事项 Mapper 查询。 */
    private List<MyMattersDto> rows(String domain,String method,MyMattersReq req) {
        return session.selectList("com.znty.rrs.mapper." + (domain.equals("bond") ? "Bond" : domain.equals("fund") ? "Fund" : "Stock") + "MyMattersMapper." + method,req);
    }
    /** 在当前连接执行测试数据准备及角色关系变更。 */
    private void sql(String... statements) throws Exception {
        Connection connection=session.getConnection();
        try (Statement statement=connection.createStatement()) {
            for (String sql : statements) {
                statement.execute(sql);
            }
        }
    }
}
