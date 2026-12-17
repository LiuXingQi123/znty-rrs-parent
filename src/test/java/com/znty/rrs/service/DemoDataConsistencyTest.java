package com.znty.rrs.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.znty.rrs.entity.bo.UserBo;
import com.znty.rrs.entity.mymatters.MyMattersDto;
import com.znty.rrs.entity.mymatters.MyMattersReq;
import com.znty.rrs.mapper.BondMyMattersMapper;
import com.znty.rrs.mapper.ForbiddenPoolAdjustMapper;
import com.znty.rrs.mapper.FlowMapper;
import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.datasource.unpooled.UnpooledDataSource;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSession;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.junit.Assume;
import org.junit.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/** 基础 Demo 的跨表业务一致性测试，不连接或修改业务数据库。 */
public class DemoDataConsistencyTest {

    /**
     * 检查每条 Demo 任务说明能否写入定时任务配置表
     */
    @Test
    public void scheduledTaskDemoDescriptionsShouldFitSchema() throws Exception {
        // 1. 从建表脚本读取字段上限，避免在测试里另写一份长度限制
        String schema = readStatement("rrs_scheduled_task_schema.sql", "CREATE TABLE", "sys_scheduled_task");
        Matcher column = Pattern.compile("`description`\\s+VARCHAR\\((\\d+)\\)").matcher(schema);
        assertThat(column.find()).as("定时任务说明字段的长度").isTrue();
        int maxLength = Integer.parseInt(column.group(1));

        // 2. 按 MySQL 保存时的长度检查每条说明，失败时指出任务编码
        for (Map<String, String> task : readRows("rrs_scheduled_task_demo_data.sql", "sys_scheduled_task")) {
            String description = task.get("description");
            if (description != null) {
                // MySQL 将脚本中的换行转义保存为一个字符
                assertThat(description.replace("\\n", "\n").length())
                        .as("定时任务 %s 的说明长度", task.get("task_code")).isLessThanOrEqualTo(maxLength);
            }
        }
    }

    /** 含权普通债保留行权日，转债的手填转换价值在主档和申请快照中一致 */
    @Test
    public void bondDemoShouldKeepExerciseDateSeparateFromConvertValue() throws Exception {
        // 1. 核对普通含权债的行权日和两只转债的手填金额
        Map<String, Map<String, String>> securities = index(
                readRows("rrs_external_import_demo_data.sql", "rrs_securityinfo"), "wind_code");
        assertThat(securities.get("HQB001.IB")).containsEntry("inright_flag", "1")
                .containsEntry("date_next", "20270618").containsEntry("convert_value", null);
        assertThat(securities.get("CB001.SH").get("convert_value")).isEqualTo("106.2500");
        assertThat(securities.get("CB002.SZ").get("convert_value")).isEqualTo("112.8000");
        // 2. 核对证券池示例快照与对应主档的转换价值
        Map<String, Map<String, String>> snapshots = index(
                readRows("rrs_security_pool_adjust_demo_data.sql", "ip_adjust_security_snapshot"), "adjust_log_id");
        assertThat(snapshots.get("45")).containsEntry("wind_code", "CB002.SZ")
                .containsEntry("convert_value", securities.get("CB002.SZ").get("convert_value"));
        // 3. 按实际标的证券核对 CRMW 示例快照
        for (Map<String, String> row : readRows("rrs_security_pool_adjust_demo_data.sql", "ip_adjust_security_snapshot_crmw")) {
            assertThat(row).containsEntry("convert_value", securities.get(row.get("wind_code")).get("convert_value"));
        }
    }

    /** 从未成功的 ABS 五字段留空，曾成功入库的 ABS 主档保留上次选定的权益人五字段 */
    @Test
    public void absDemoShouldMatchSuccessfulInboundHistory() throws Exception {
        // 曾成功入库的 ABS 全部出库后主档仍保留上次权益人五字段（供预选和定时任务读取，不再清空）
        Set<String> successfulCodes = new HashSet<>();
        for (Map<String, String> log : readRows("rrs_security_pool_adjust_demo_data.sql", "ip_adjust_log")) {
            if ("20".equals(log.get("audit_status")) && "调入".equals(log.get("adjust_mode"))) {
                successfulCodes.add(log.get("security_code"));
            }
        }
        int checked = 0;
        for (Map<String, String> security : readRows("rrs_external_import_demo_data.sql", "rrs_securityinfo")) {
            if (!"1".equals(security.get("abs_flag"))) {
                continue;
            }
            for (String field : new String[]{"issuer", "issuer_code", "rating_bondissuer",
                    "rating_bondissuer_agency", "inner_issuer_rating"}) {
                if (successfulCodes.contains(security.get("wind_code"))) {
                    assertThat(security.get(field)).as("曾成功入库 ABS %s 的 %s", security.get("wind_code"), field).isNotBlank();
                } else {
                    assertThat(security.get(field)).as("未生效 ABS %s 的 %s", security.get("wind_code"), field).isNull();
                }
            }
            checked++;
        }
        assertThat(checked).as("保留全部七条 ABS 样本").isEqualTo(7);

        Map<String, String> absGuaranteed = null;
        for (Map<String, String> security : readRows("rrs_external_import_demo_data.sql", "rrs_securityinfo")) {
            if ("ABG001.IB".equals(security.get("wind_code"))) {
                absGuaranteed = security;
                break;
            }
        }
        assertThat(absGuaranteed).as("ABS+担保债样本").isNotNull();
        assertThat(absGuaranteed.get("security_type")).isEqualTo("abs");
        assertThat(absGuaranteed.get("abs_flag")).isEqualTo("1");
        assertThat(absGuaranteed.get("guarant_flag")).isEqualTo("1");
        assertThat(absGuaranteed.get("guarantor_id")).isEqualTo("C10010");
        assertThat(absGuaranteed.get("inner_guarantor_rating")).isEqualTo("1");
        assertThat(absGuaranteed.get("issuer_code")).isNull();
    }

    /** Demo 中同一主体代码的名称统一使用主体表全称，专用简称字段保持原样 */
    @Test
    public void companyNamesShouldMatchCompanyMasterData() throws Exception {
        // 以 AIS 主体表为准，核对证券、评级、主体池和临时代码的名称
        Map<String, Map<String, String>> companies = index(readRows("ais_inv_analysis_demo_data.sql", "t_inv_company"), "code");
        for (String[] source : new String[][]{
                {"rrs_external_import_demo_data.sql", "rrs_securityinfo", "issuer_code", "issuer"},
                {"ais_inv_analysis_demo_data.sql", "v_inv_grade_result", "windcode", "windname"},
                {"ais_inv_ods_demo_data.sql", "wind_compintroduction", "COMP_ID", "COMP_NAME"},
                {"ais_inv_ods_demo_data.sql", "wind_cbondissuer", "s_info_compcode", "s_info_compname"},
                {"ais_inv_ods_demo_data.sql", "wind_cbondissuerrating", "s_info_compcode", "s_info_compname"},
                {"rrs_security_pool_adjust_demo_data.sql", "ip_pool_status", "security_code", "security_short_name"},
                {"rrs_security_pool_adjust_demo_data.sql", "ip_adjust_log", "security_code", "security_short_name"},
                {"rrs_temp_security_code_demo_data.sql", "rrs_temp_security_code", "temp_company_code", "temp_company_name_snapshot"}}) {
            // 只核对主体对象，证券名称和 ODS 独有的未发债主体不属于 AIS 名称对照范围
            for (Map<String, String> row : readRows(source[0], source[1])) {
                String code = row.get(source[2]);
                if ("security_code".equals(source[2]) && !"company".equals(row.get("security_type"))) {
                    continue;
                }
                if ("wind_compintroduction".equals(source[1]) && !companies.containsKey(code)) {
                    continue;
                }
                if (code == null) {
                    assertThat(row.get(source[3])).as("%s 无主体代码时不应有名称", source[1]).isNull();
                    continue;
                }
                assertThat(companies).as("%s 的主体代码 %s", source[1], code).containsKey(code);
                assertThat(row.get(source[3])).as("%s 主体 %s 的名称", source[1], code)
                        .isEqualTo(companies.get(code).get("full_name"));
            }
        }
    }

    /** 主档中的担保人代码、名称和评分须按逗号位置对应，并与该主体最新内评一致 */
    @Test
    public void guarantorColumnsShouldMatchLatestRatingsByPosition() throws Exception {
        // 担保人也使用主体表全称，不能仅靠两个来源同时使用相同简称通过检查
        Map<String, Map<String, String>> companies = index(readRows("ais_inv_analysis_demo_data.sql", "t_inv_company"), "code");
        // 汇总调库实际读取的每个主体最新评分，不能拿连续分数或发行主体评分代替
        Map<String, Map<String, String>> latestRatings = new HashMap<>();
        for (Map<String, String> grade : readRows("ais_inv_analysis_demo_data.sql", "v_inv_grade_result")) {
            Map<String, String> previous = latestRatings.get(grade.get("windcode"));
            if (previous == null || grade.get("ts").compareTo(previous.get("ts")) > 0) {
                latestRatings.put(grade.get("windcode"), grade);
            }
        }
        boolean hasMultipleGuarantors = false;
        for (Map<String, String> security : readRows("rrs_external_import_demo_data.sql", "rrs_securityinfo")) {
            String code = security.get("wind_code");
            String idsText = security.get("guarantor_id");
            String namesText = security.get("guarantor");
            String ratingsText = security.get("inner_guarantor_rating");
            if (idsText == null && namesText == null && ratingsText == null) {
                assertThat(security.get("guarant_flag")).as("担保债 %s 必须有担保人信息", code).isNotEqualTo("1");
                continue;
            }
            assertThat(idsText).as("%s 担保人代码", code).isNotBlank();
            assertThat(namesText).as("%s 担保人名称", code).isNotBlank();
            assertThat(ratingsText).as("%s 担保人评分", code).isNotBlank();
            String[] ids = idsText.split(",", -1);
            String[] names = namesText.split(",", -1);
            String[] ratings = ratingsText.split(",", -1);
            assertThat(names).as("%s 名称与代码数量", code).hasSize(ids.length);
            assertThat(ratings).as("%s 评分与代码数量", code).hasSize(ids.length);
            hasMultipleGuarantors |= ids.length > 1;
            for (int i = 0; i < ids.length; i++) {
                assertThat(ids[i]).as("%s 第 %s 个担保人代码", code, i + 1).isNotBlank();
                assertThat(latestRatings).as("%s 担保人 %s 必须有内评记录", code, ids[i]).containsKey(ids[i]);
                Map<String, String> latest = latestRatings.get(ids[i]);
                assertThat(companies).as("%s 担保人 %s 的主体记录", code, ids[i]).containsKey(ids[i]);
                assertThat(names[i]).as("%s 担保人 %s 的主体全称", code, ids[i]).isEqualTo(companies.get(ids[i]).get("full_name"));
                assertThat(names[i]).as("%s 担保人 %s 的名称", code, ids[i]).isEqualTo(latest.get("windname"));
                assertThat(ratings[i]).as("%s 担保人 %s 的最新评分", code, ids[i]).isEqualTo(latest.get("total_score"));
            }
        }
        assertThat(hasMultipleGuarantors).as("Demo 应保留多担保人按位置对应的样本").isTrue();
    }

    /** 在独立 H2 库执行原始建表和 INSERT 两次，校验 SQL 语法及重置后的流程关联。 */
    @Test
    public void demoInsertsShouldExecuteRepeatedly() throws Exception {
        String version = System.getProperty("java.specification.version");
        int major = Integer.parseInt(version.startsWith("1.") ? version.substring(2) : version);
        Assume.assumeTrue("H2 2.3.232 需要 Java 11 以上运行时", major >= 11);
        String url = "jdbc:h2:mem:demo_" + UUID.randomUUID() + ";MODE=MySQL;DATABASE_TO_UPPER=false";
        try (Connection connection = DriverManager.getConnection(url)) {
            connection.createStatement().execute("CREATE SCHEMA znty_rrs");
            connection.createStatement().execute("CREATE SCHEMA ais_inv_analysis");
            connection.createStatement().execute("CREATE SCHEMA ais_inv_ods");
            String[][] tables = {{"ais_inv_analysis", "ais_inv_analysis", "t_sys_role"},
                    {"ais_inv_analysis", "ais_inv_analysis", "t_sys_user"},
                    {"ais_inv_analysis", "ais_inv_analysis", "t_sys_user_role"},
                    {"znty_rrs", "rrs_flow_definition", "wf_flow_definition"},
                    {"znty_rrs", "rrs_flow_definition", "wf_flow_version"},
                    {"znty_rrs", "rrs_flow_definition", "wf_flow_node"},
                    {"znty_rrs", "rrs_flow_definition", "wf_node_approval_handler"},
                    {"znty_rrs", "rrs_security_pool_adjust", "ip_adjust_log"},
                    {"znty_rrs", "rrs_security_pool_adjust", "ip_pool_status"},
                    {"znty_rrs", "rrs_security_pool_adjust", "ip_adjust_step"},
                    {"znty_rrs", "rrs_crmw_pool_status", "ip_pool_status_crmw"},
                    {"znty_rrs", "rrs_external_import", "rrs_securityinfo"},
                    {"znty_rrs", "rrs_dict", "dict_security_type"},
                    {"ais_inv_ods", "ais_inv_ods", "wind_cbondissuer"},
                    {"ais_inv_ods", "ais_inv_ods", "wind_compintroduction"}};
            for (String[] table : tables) {
                connection.setSchema(table[0]);
                // 只移除 H2 不支持的 MySQL 表选项，其余使用真实 DDL
                String ddl = readStatement(table[1] + "_schema.sql", "CREATE TABLE", table[2]);
                connection.createStatement().execute(ddl.replaceAll("(?s)\\)\\s*ENGINE\\s*=.*", ")"));
            }
            for (int run = 0; run < 2; run++) {
                for (String[] table : tables) {
                    connection.setSchema(table[0]);
                    connection.createStatement().execute("TRUNCATE TABLE `" + table[2] + "`");
                    // 使用原始 INSERT 验证重复初始化，不接触运行中的 MySQL
                    connection.createStatement().execute(readStatement(table[1] + "_demo_data.sql", "INSERT INTO", table[2]));
                }
                try (Statement statement = connection.createStatement();
                     ResultSet result = statement.executeQuery("SELECT COUNT(*) FROM znty_rrs.ip_adjust_step s"
                             + " LEFT JOIN znty_rrs.wf_flow_node n ON n.id = s.flow_node_id"
                             + " LEFT JOIN znty_rrs.wf_flow_definition f ON f.id = n.flow_id"
                             + " WHERE f.name IS NULL OR f.name = ''")) {
                    assertThat(result.next()).isTrue();
                    assertThat(result.getInt(1)).isZero();
                }
                // 用真实事项查询和详情主数据查询验证点击后的业务路由
                verifyMatterDetailObjects(url);
            }
        }
    }

    /** 主体调整仅进入四类风险池，证券调整的代码和类型必须存在于证券主档。 */
    @Test
    public void adjustmentObjectsShouldMatchSupportedPoolsAndMasterData() throws Exception {
        // 读取各业务实际使用的主数据及类型字典
        Map<String, Map<String, String>> securities = index(readRows("rrs_external_import_demo_data.sql", "rrs_securityinfo"), "wind_code");
        Map<String, Map<String, String>> types = index(readRows("rrs_dict_demo_data.sql", "dict_security_type"), "security_type");
        Set<String> companies = new HashSet<>();
        for (Map<String, String> issuer : readRows("ais_inv_ods_demo_data.sql", "wind_cbondissuer")) {
            companies.add(issuer.get("s_info_compcode"));
        }
        for (Map<String, String> log : readRows("rrs_security_pool_adjust_demo_data.sql", "ip_adjust_log")) {
            String type = log.get("security_type");
            String code = log.get("security_code");
            assertThat(types.keySet()).as("日志 %s 的类型", log.get("id")).contains(type);
            if ("company".equals(types.get(type).get("category_type"))) {
                assertThat(companies).as("主体详情代码 %s", code).contains(code);
                assertThat(log.get("target_pool_id")).as("主体 %s 不能进入证券池", code).isIn("15", "16", "17", "23");
                assertThat(log.get("pool_type")).isIn("forbidden", "observe", "blacklist", "restricted");
                assertThat(log.get("flow_key")).isIn("company:forbidden-inbound", "company:forbidden-outbound", "bond:no-approval");
            } else {
                assertThat(securities.keySet()).as("证券详情代码 %s", code).contains(code);
                assertThat(log.get("security_type")).isEqualTo(securities.get(code).get("security_type"));
                if ("crmw".equals(log.get("pool_type"))) {
                    assertThat(securities.keySet()).contains(log.get("crmw_scode"));
                    assertThat(securities.get(log.get("crmw_scode")).get("security_type")).isEqualTo("crmw");
                }
            }
        }
    }

    /** 实际查询待办、已办和我发起的，再按查询返回的场景查详情对象。 */
    private void verifyMatterDetailObjects(String url) throws Exception {
        UnpooledDataSource source = new UnpooledDataSource("org.h2.Driver", url + ";SCHEMA=znty_rrs", null, null);
        Configuration config = new Configuration(new Environment("demo", new JdbcTransactionFactory(), source));
        config.setMapUnderscoreToCamelCase(true);
        for (String mapper : new String[]{"BondMyMatters", "ForbiddenPoolAdjust", "Flow"}) {
            String resource = "mapper/" + mapper + "Mapper.xml";
            try (InputStream input = getClass().getClassLoader().getResourceAsStream(resource)) {
                new XMLMapperBuilder(input, config, resource, config.getSqlFragments()).parse();
            }
        }
        try (SqlSession session = new SqlSessionFactoryBuilder().build(config).openSession()) {
            FlowMapper flow = session.getMapper(FlowMapper.class);
            assertThat(flow.queryUserList(null, "管理员")).extracting(UserBo::getRoleName).containsExactly("系统管理员");
            for (Long roleId : Arrays.asList(2L, 11L, 12L, 13L, 14L)) {
                assertThat(flow.queryUserList(Arrays.asList(roleId), null)).hasSizeGreaterThanOrEqualTo(3);
            }
            BondMyMattersMapper matters = session.getMapper(BondMyMattersMapper.class);
            ForbiddenPoolAdjustMapper details = session.getMapper(ForbiddenPoolAdjustMapper.class);
            MyMattersReq req = new MyMattersReq();
            req.setBusinessDomain("bond");
            req.setCurrentUserId("1");
            List<MyMattersDto> initiated = matters.queryMyInitiatedMattersPage(req);
            assertThat(initiated).extracting(MyMattersDto::getSecurityCode).contains("C10001", "C10002");
            List<MyMattersDto> rows = new ArrayList<>(initiated);
            for (String status : new String[]{"pending", "completed"}) {
                req.setStepStatus(status);
                rows.addAll(matters.queryMyMattersPage(req));
            }
            for (MyMattersDto row : rows) {
                assertThat(row.getFlowName()).isNotBlank();
                if ("forbiddenCompanyAdjust".equals(row.getBusinessScene())) {
                    assertThat(details.queryCompanyDetail(row.getSecurityCode())).isNotNull();
                } else {
                    assertThat(details.querySecurityBoByCode(row.getSecurityCode()))
                            .as("事项 %s 的 %s 路由必须查到详情对象", row.getAdjustLogId(), row.getBusinessScene()).isNotNull();
                }
            }
        }
    }

    /** 系统管理员只关联管理角色，不作为业务审批角色成员。 */
    @Test
    public void administratorShouldOnlyBelongToSystemAdministratorRole() throws Exception {
        // 按实际关联表检查管理员的角色归属
        Map<String, Map<String, String>> roles = index(readRows("ais_inv_analysis_demo_data.sql", "t_sys_role"), "id");
        List<String> adminRoles = new ArrayList<>();
        for (Map<String, String> member : readRows("ais_inv_analysis_demo_data.sql", "t_sys_user_role")) {
            if ("1".equals(member.get("user_id"))) {
                adminRoles.add(roles.get(member.get("role_id")).get("name"));
            }
        }
        assertThat(adminRoles).containsExactly("系统管理员");
    }

    /** 角色和成员不重复配置，画布与归一化表一致，每个非发起节点至少有三名候选人。 */
    @Test
    public void approvalCandidatesShouldBeSufficientAndNotRedundant() throws Exception {
        // 按启用角色及子角色展开有效用户，并索引双存储的审批配置
        Map<String, Set<String>> roleUsers = expandedRoleUsers();
        Map<String, Map<String, String>> nodes = index(readRows("rrs_flow_definition_demo_data.sql", "wf_flow_node"), "id");
        Map<String, Map<String, String>> configs = index(readRows("rrs_flow_definition_demo_data.sql", "wf_node_approval_config"), "node_id");
        List<Map<String, String>> handlers = readRows("rrs_flow_definition_demo_data.sql", "wf_node_approval_handler");
        ObjectMapper mapper = new ObjectMapper();
        int checked = 0;
        for (Map<String, String> version : readRows("rrs_flow_definition_demo_data.sql", "wf_flow_version")) {
            for (JsonNode node : mapper.readTree(version.get("canvas_nodes"))) {
                if (!"approval".equals(node.path("type").asText())) {
                    continue;
                }
                String databaseNodeId = null;
                for (Map<String, String> normalized : nodes.values()) {
                    if (version.get("id").equals(normalized.get("version_id"))
                            && node.path("id").asText().equals(normalized.get("node_id"))) {
                        databaseNodeId = normalized.get("id");
                    }
                }
                Map<String, String> config = configs.get(databaseNodeId);
                assertThat(config).as("画布节点 %s/%s", version.get("id"), node.path("id")).isNotNull();
                assertThat(config.get("approval_strategy")).isEqualTo(node.path("approvalStrategy").asText());
                Set<String> selected = new HashSet<>();
                Set<String> selectedUsers = new HashSet<>();
                Set<String> coveredUsers = new HashSet<>();
                for (JsonNode handler : node.path("approvalPersons")) {
                    String id = handler.path("handlerId").asText();
                    String type = handler.path("handlerType").asText();
                    assertThat(selected.add(type + ":" + id)).as("重复处理人 %s", handler).isTrue();
                    if ("role".equals(type)) {
                        assertThat(roleUsers).containsKey(id);
                        coveredUsers.addAll(roleUsers.get(id));
                    } else {
                        selectedUsers.add(id);
                    }
                }
                for (String id : selectedUsers) {
                    assertThat(coveredUsers).as("节点 %s 重复配置角色成员 %s", config.get("id"), id).doesNotContain(id);
                }
                Set<String> normalizedSelection = new HashSet<>();
                for (Map<String, String> handler : handlers) {
                    if (config.get("id").equals(handler.get("approval_config_id"))) {
                        assertThat(normalizedSelection.add(handler.get("handler_type") + ":" + handler.get("handler_id"))).isTrue();
                    }
                }
                assertThat(normalizedSelection).isEqualTo(selected);
                if ("initiator".equals(config.get("approval_strategy"))) {
                    assertThat(selected).isEmpty();
                } else {
                    coveredUsers.addAll(selectedUsers);
                    assertThat(coveredUsers).as("节点 %s 候选人", config.get("id")).hasSizeGreaterThanOrEqualTo(3).doesNotContain("1");
                    checked++;
                }
            }
        }
        assertThat(checked).isPositive();
    }

    /** 历史审批及待办的具体人员必须属于该步骤的候选范围。 */
    @Test
    public void approvalStepHandlersShouldBelongToConfiguredCandidates() throws Exception {
        // 从角色配置构建每个节点实际可处理的用户集合
        Map<String, Set<String>> roleUsers = expandedRoleUsers();
        Map<String, Map<String, String>> configs = index(readRows("rrs_flow_definition_demo_data.sql", "wf_node_approval_config"), "id");
        Map<String, Set<String>> nodeUsers = new HashMap<>();
        for (Map<String, String> handler : readRows("rrs_flow_definition_demo_data.sql", "wf_node_approval_handler")) {
            String nodeId = configs.get(handler.get("approval_config_id")).get("node_id");
            Set<String> candidates = nodeUsers.computeIfAbsent(nodeId, key -> new HashSet<>());
            if ("role".equals(handler.get("handler_type"))) {
                candidates.addAll(roleUsers.get(handler.get("handler_id")));
            } else {
                candidates.add(handler.get("handler_id"));
            }
        }
        for (String[] domain : new String[][]{{"rrs_security_pool_adjust_demo_data.sql", ""},
                {"fund/rrs_fund_pool_adjust_demo_data.sql", "_fund"}, {"stock/rrs_stock_pool_adjust_demo_data.sql", "_stock"}}) {
            for (Map<String, String> step : readRows(domain[0], "ip_adjust_step" + domain[1])) {
                if ("approval".equals(step.get("node_type")) && !"initiator".equals(step.get("approval_strategy"))
                        && step.get("handler_id") != null) {
                    assertThat(nodeUsers.get(step.get("flow_node_id"))).as("%s 步骤 %s", domain[0], step.get("flow_node_id"))
                            .contains(step.get("handler_id"));
                }
            }
        }
    }

    /** 将有效成员向父角色展开，与候选人员查询的子角色口径保持一致。 */
    private Map<String, Set<String>> expandedRoleUsers() throws Exception {
        // 校验角色和用户引用，再沿父角色链汇总成员
        Map<String, Map<String, String>> roles = index(readRows("ais_inv_analysis_demo_data.sql", "t_sys_role"), "id");
        Map<String, Map<String, String>> users = index(readRows("ais_inv_analysis_demo_data.sql", "t_sys_user"), "id");
        Map<String, Set<String>> result = new HashMap<>();
        for (Map<String, String> role : roles.values()) {
            if ("1".equals(role.get("enable"))) {
                result.put(role.get("id"), new HashSet<>());
            }
        }
        Set<String> unique = new HashSet<>();
        for (Map<String, String> member : readRows("ais_inv_analysis_demo_data.sql", "t_sys_user_role")) {
            String userId = member.get("user_id");
            String roleId = member.get("role_id");
            assertThat(users).containsKey(userId);
            assertThat(users.get(userId).get("dr")).isEqualTo("0");
            assertThat(unique.add(roleId + ":" + userId)).as("重复角色成员 %s", member.get("id")).isTrue();
            Set<String> visited = new HashSet<>();
            while (roleId != null) {
                assertThat(visited.add(roleId)).as("角色父子循环 %s", roleId).isTrue();
                assertThat(result).containsKey(roleId);
                result.get(roleId).add(userId);
                roleId = roles.get(roleId).get("parent_id");
            }
        }
        return result;
    }

    /** 审批画布及归一化处理人必须引用 AIS 中同名的真实角色/用户。 */
    @Test
    public void approvalHandlersShouldMatchAisIdentity() throws Exception {
        // 建立实际角色和用户名称索引
        Map<String, Map<String, String>> roles = index(readRows("ais_inv_analysis_demo_data.sql", "t_sys_role"), "id");
        Map<String, Map<String, String>> users = index(readRows("ais_inv_analysis_demo_data.sql", "t_sys_user"), "id");
        for (Map<String, String> handler : readRows("rrs_flow_definition_demo_data.sql", "wf_node_approval_handler")) {
            Map<String, Map<String, String>> identities = "role".equals(handler.get("handler_type")) ? roles : users;
            assertThat(identities).as("处理人 %s", handler).containsKey(handler.get("handler_id"));
            assertThat(handler.get("handler_name")).isEqualTo(identities.get(handler.get("handler_id")).get("name"));
        }
        ObjectMapper mapper = new ObjectMapper();
        for (Map<String, String> version : readRows("rrs_flow_definition_demo_data.sql", "wf_flow_version")) {
            for (JsonNode node : mapper.readTree(version.get("canvas_nodes"))) {
                JsonNode handlers = node.get("approvalPersons");
                if (handlers == null) {
                    continue;
                }
                for (JsonNode handler : handlers) {
                    Map<String, Map<String, String>> identities = "role".equals(handler.path("handlerType").asText()) ? roles : users;
                    String id = handler.path("handlerId").asText();
                    assertThat(identities).as("流程 %s 节点 %s", version.get("id"), node.path("id")).containsKey(id);
                    assertThat(handler.path("handlerName").asText()).isEqualTo(identities.get(id).get("name"));
                }
            }
        }
    }

    /** 同 ISIN 的全部市场代码必须拥有相同的在池集合，含全部不在池场景。 */
    @Test
    public void sameBondShouldHaveSamePoolsAcrossMarkets() throws Exception {
        // 按实际 Wind ISIN 构建同券市场代码分组
        Map<String, List<String>> groups = new HashMap<>();
        for (Map<String, String> security : readRows("ais_inv_ods_demo_data.sql", "wind_windcustomcode")) {
            String isin = security.get("S_INFO_ISINCODE");
            groups.computeIfAbsent(isin, key -> new ArrayList<>()).add(security.get("S_INFO_WINDCODE"));
        }
        // 汇总真实有效的当前池状态
        Map<String, Set<String>> pools = activePools(readRows("rrs_security_pool_adjust_demo_data.sql", "ip_pool_status"));
        int multiMarketGroups = 0;
        for (List<String> codes : groups.values()) {
            if (codes.size() < 2) {
                continue;
            }
            multiMarketGroups++;
            Set<String> expected = pools.getOrDefault(codes.get(0), new HashSet<>());
            for (String code : codes) {
                assertThat(pools.getOrDefault(code, new HashSet<>())).as("同券代码 %s", codes).isEqualTo(expected);
            }
        }
        assertThat(multiMarketGroups).isEqualTo(3);
    }

    /** 在独立 H2 库重复执行基金、股票及配套池/报告/自选 Demo 脚本，验证零语法错误且所有基金/股票完整性规则均为 0 异常 */
    @Test
    public void fundAndStockDemoScriptsShouldExecuteRepeatedlyAndPassIntegrityChecks() throws Exception {
        String version = System.getProperty("java.specification.version");
        int major = Integer.parseInt(version.startsWith("1.") ? version.substring(2) : version);
        Assume.assumeTrue("H2 2.3.232 需要 Java 11 以上运行时", major >= 11);
        String url = "jdbc:h2:mem:fund_stock_demo_" + UUID.randomUUID() + ";MODE=MySQL;DATABASE_TO_UPPER=false";
        List<String> schemaFiles = Arrays.asList(
                "rrs_dict_schema.sql",
                "rrs_pool_init_schema.sql",
                "rrs_sys_attachment_schema.sql",
                "rrs_my_security_pool_schema.sql",
                "rrs_external_import_schema.sql",
                "fund/rrs_fundinfo_schema.sql",
                "fund/rrs_temp_fund_code_schema.sql",
                "fund/rrs_fund_nav_schema.sql",
                "fund/rrs_fund_pool_adjust_schema.sql",
                "stock/rrs_stockinfo_schema.sql",
                "stock/rrs_stock_pool_adjust_schema.sql"
        );
        List<String> demoFiles = Arrays.asList(
                "rrs_dict_demo_data.sql",
                "rrs_pool_init_demo_data.sql",
                "rrs_sys_attachment_demo_data.sql",
                "rrs_my_security_pool_demo_data.sql",
                "rrs_external_import_demo_data.sql",
                "fund/rrs_fundinfo_demo_data.sql",
                "fund/rrs_temp_fund_code_demo_data.sql",
                "fund/rrs_fund_nav_demo_data.sql",
                "fund/rrs_fund_pool_adjust_demo_data.sql",
                "stock/rrs_stockinfo_demo_data.sql",
                "stock/rrs_stock_pool_adjust_demo_data.sql"
        );
        try (Connection conn = DriverManager.getConnection(url); Statement stmt = conn.createStatement()) {
            stmt.execute("CREATE SCHEMA znty_rrs");
            conn.setSchema("znty_rrs");
            for (String file : schemaFiles) {
                String sql = new String(Files.readAllBytes(Paths.get("sql", file)), StandardCharsets.UTF_8);
                Matcher matcher = Pattern.compile("(?is)CREATE TABLE.*?;").matcher(sql);
                while (matcher.find()) {
                    String ddl = matcher.group()
                            .replaceAll("(?is)\\)\\s*ENGINE\\s*=.*", ")")
                            .replaceAll("(?i)\\bJSON\\b", "VARCHAR(4000)");
                    stmt.execute(ddl);
                }
            }
            // 重复执行两轮 Demo 初始化，校验幂等性与外键/表列对齐
            for (int run = 0; run < 2; run++) {
                for (String file : demoFiles) {
                    String raw = new String(Files.readAllBytes(Paths.get("sql", file)), StandardCharsets.UTF_8)
                            .replaceAll("(?m)^\\s*--[^\\r\\n]*", "");
                    for (String part : raw.split(";")) {
                        String trimmed = part.trim();
                        if (trimmed.isEmpty() || trimmed.toUpperCase().startsWith("CREATE DATABASE")
                                || trimmed.toUpperCase().startsWith("USE ")
                                || trimmed.toUpperCase().startsWith("SET NAMES")) {
                            continue;
                        }
                        // 将 MySQL DATE_SUB(NOW(), INTERVAL N DAY) 兼容转为 H2 可执行的 DATEADD
                        String h2Sql = trimmed.replaceAll("(?i)DATE_SUB\\(\\s*NOW\\(\\)\\s*,\\s*INTERVAL\\s+(\\d+)\\s+DAY\\s*\\)",
                                "DATEADD('DAY', -$1, CURRENT_TIMESTAMP)");
                        stmt.execute(h2Sql);
                    }
                }
            }
            // 核验核心测试样本均已成功灌入
            assertQueryCountAtLeast(stmt, "SELECT COUNT(*) FROM znty_rrs.rrs_fundinfo", 18);
            assertQueryCountAtLeast(stmt, "SELECT COUNT(*) FROM znty_rrs.rrs_fund_nav", 24);
            assertQueryCountAtLeast(stmt, "SELECT COUNT(*) FROM znty_rrs.rrs_temp_fund_code", 5);
            assertQueryCountAtLeast(stmt, "SELECT COUNT(*) FROM znty_rrs.ip_adjust_log_fund", 18);
            assertQueryCountAtLeast(stmt, "SELECT COUNT(*) FROM znty_rrs.ip_adjust_fund_snapshot", 10);
            assertQueryCountAtLeast(stmt, "SELECT COUNT(*) FROM znty_rrs.rrs_stockinfo", 22);
            assertQueryCountAtLeast(stmt, "SELECT COUNT(*) FROM znty_rrs.rrs_stock_rating", 35);
            assertQueryCountAtLeast(stmt, "SELECT COUNT(*) FROM znty_rrs.ip_adjust_log_stock", 35);
            assertQueryCountAtLeast(stmt, "SELECT COUNT(*) FROM znty_rrs.ip_adjust_stock_snapshot", 25);
            assertQueryCountAtLeast(stmt, "SELECT COUNT(*) FROM znty_rrs.rrs_report_in WHERE security_type = 'fund'", 6);
            assertQueryCountAtLeast(stmt, "SELECT COUNT(*) FROM znty_rrs.rrs_report_in WHERE security_type = 'stock'", 6);

            // 实跑 ScriptToolService 的全部基金、股票及 my-security 完整性规则，确认 0 异常
            ScriptToolService scriptToolService = new ScriptToolService();
            @SuppressWarnings("unchecked")
            List<?> rules = (List<?>) ReflectionTestUtils.invokeMethod(
                    scriptToolService, "queryIntegrityRules");
            int checkedRules = 0;
            for (Object rule : rules) {
                String code = (String) ReflectionTestUtils.getField(rule, "code");
                if (code.startsWith("fund-") || code.startsWith("stock-") || "my-security".equals(code)) {
                    String sql = (String) ReflectionTestUtils.getField(rule, "sql");
                    try (ResultSet rs = stmt.executeQuery(sql)) {
                        assertThat(rs.next()).isTrue();
                        assertThat(rs.getLong(1)).as("健康检查规则 %s 必须为 0 异常", code).isZero();
                    }
                    checkedRules++;
                }
            }
            assertThat(checkedRules).isEqualTo(15);
        }
    }

    /** 校验查询行数不少于期望下限 */
    private void assertQueryCountAtLeast(Statement stmt, String sql, long minCount) throws Exception {
        try (ResultSet rs = stmt.executeQuery(sql)) {
            assertThat(rs.next()).isTrue();
            assertThat(rs.getLong(1)).as("SQL行数校验: %s", sql).isGreaterThanOrEqualTo(minCount);
        }
    }

    /**
     * 检查 C10003 具备黑名单质押库调入资格，且保留三条待同步的同券代码
     */
    @Test
    public void crossMarketCompanyShouldBeEligibleForPledgeBlacklist() throws Exception {
        // 1. 按机构编码查找有效字典配置，核对初始化当天的 AA- 外评
        Map<String, Map<String, String>> agencies = index(
                readRows("rrs_dict_demo_data.sql", "dict_external_rating_agency"), "b_info_creditratingagency");
        // 外评机构必须在字典中启用，评级日期随 Demo 初始化更新
        assertThat(readRows("ais_inv_ods_demo_data.sql", "wind_cbondissuerrating")).anySatisfy(rating -> {
            assertThat(rating.get("s_info_compcode")).isEqualTo("C10003");
            assertThat(rating.get("b_info_creditrating")).isEqualTo("AA-");
            assertThat(rating.get("ann_dt")).isEqualTo("DATE_FORMAT(CURDATE(), '%Y%m%d')");
            assertThat(agencies).containsKey(rating.get("b_info_creditratingagency"));
            assertThat(agencies.get(rating.get("b_info_creditratingagency")).get("is_deleted")).isEqualTo("0");
        });

        // 2. 从 Wind 同券数据中找出 C10003 旗下的三个市场代码
        List<String> codes = new ArrayList<>();
        // 同时按主体与 ISIN 筛选，避免把主体的其他债券算进来
        for (Map<String, String> security : readRows("ais_inv_ods_demo_data.sql", "wind_windcustomcode")) {
            if ("C10003".equals(security.get("S_INFO_COMPCODE")) && "CNDEMO000319".equals(security.get("S_INFO_ISINCODE"))) {
                codes.add(security.get("S_INFO_WINDCODE"));
            }
        }
        assertThat(codes).containsExactlyInAnyOrder("XYB003.IB", "198103.SH", "128103.SZ");
        // 3. 只看已生效的池状态，确认主体和三条券都留待调入 17 池
        codes.add("C10003");
        // 从 Demo 在池记录中提取有效池状态
        Map<String, Set<String>> pools = activePools(readRows("rrs_security_pool_adjust_demo_data.sql", "ip_pool_status"));
        for (String code : codes) {
            assertThat(pools.getOrDefault(code, new HashSet<>())).as("%s 应保留调入 17 池的空间", code).doesNotContain("17");
        }
    }

    /** 调库记录、步骤和流程定义必须相互对应，确保我的事宜可显示流程名。 */
    @Test
    public void adjustmentStepsShouldReferenceTheirFlow() throws Exception {
        // 索引真实流程和节点，校验日志及步骤的关联
        Map<String, Map<String, String>> flows = index(readRows("rrs_flow_definition_demo_data.sql", "wf_flow_definition"), "id");
        Map<String, Map<String, String>> nodes = index(readRows("rrs_flow_definition_demo_data.sql", "wf_flow_node"), "id");
        Map<String, Map<String, String>> users = index(readRows("ais_inv_analysis_demo_data.sql", "t_sys_user"), "id");
        for (String[] domain : new String[][]{{"rrs_security_pool_adjust_demo_data.sql", ""},
                {"fund/rrs_fund_pool_adjust_demo_data.sql", "_fund"}, {"stock/rrs_stock_pool_adjust_demo_data.sql", "_stock"}}) {
            // 读取各业务独立日志与步骤
            Map<String, Map<String, String>> logs = index(readRows(domain[0], "ip_adjust_log" + domain[1]), "id");
            Set<String> stepBatches = new HashSet<>();
            for (Map<String, String> step : readRows(domain[0], "ip_adjust_step" + domain[1])) {
                Map<String, String> log = logs.get(step.get("adjust_log_id"));
                assertThat(log).as("步骤对应日志 %s", step).isNotNull();
                Map<String, String> node = nodes.get(step.get("flow_node_id"));
                assertThat(node).as("步骤对应流程节点 %s", step).isNotNull();
                assertThat(node.get("flow_id")).isEqualTo(log.get("flow_id"));
                assertThat(step.get("node_code")).isEqualTo(node.get("node_id"));
                assertThat(step.get("node_label")).isEqualTo(node.get("label"));
                assertThat(step.get("adjust_batch_no")).isEqualTo(log.get("adjust_batch_no"));
                if (step.get("handler_id") != null) {
                    assertThat(users).containsKey(step.get("handler_id"));
                    assertThat(step.get("handler_name")).isEqualTo(users.get(step.get("handler_id")).get("name"));
                }
                if ("pending".equals(step.get("step_status"))) {
                    assertThat(log.get("audit_status")).isIn("00", "11");
                    assertThat(step.get("process_time")).isNull();
                }
                stepBatches.add(step.get("adjust_batch_no"));
            }
            for (Map<String, String> log : logs.values()) {
                assertThat(flows).as("调库日志 %s", log).containsKey(log.get("flow_id"));
                assertThat(log.get("flow_key")).isEqualTo(flows.get(log.get("flow_id")).get("flow_key"));
                assertThat(flows.get(log.get("flow_id")).get("name")).isNotBlank();
                if (!"-1".equals(log.get("audit_status"))) {
                    assertThat(stepBatches).as("有效调库批次必须有流程步骤 %s", log.get("id")).contains(log.get("adjust_batch_no"));
                }
            }
        }
    }

    /** 池状态只能引用同对象、同池、同批次的已通过调入日志。 */
    @Test
    public void currentPoolsShouldMatchApprovedLogs() throws Exception {
        for (String[] domain : new String[][]{{"rrs_security_pool_adjust_demo_data.sql", "ip_pool_status", "security_code", ""},
                {"rrs_crmw_pool_status_demo_data.sql", "ip_pool_status_crmw", "security_code", ""},
                {"fund/rrs_fund_pool_adjust_demo_data.sql", "ip_pool_status_fund", "fund_code", "_fund"},
                {"stock/rrs_stock_pool_adjust_demo_data.sql", "ip_pool_status_stock", "stock_code", "_stock"}}) {
            String logFile = domain[3].isEmpty() ? "rrs_security_pool_adjust_demo_data.sql" : domain[0];
            // 按业务选择日志，避免跨业务同 ID 误关联
            Map<String, Map<String, String>> logs = index(readRows(logFile, "ip_adjust_log" + domain[3]), "id");
            Set<String> unique = new HashSet<>();
            for (Map<String, String> status : readRows(domain[0], domain[1])) {
                if (!"0".equals(status.get("is_deleted"))) {
                    continue;
                }
                Map<String, String> log = logs.get(status.get("adjust_log_id"));
                assertThat(log).as("池状态来源日志 %s", status).isNotNull();
                assertThat(log.get("audit_status")).isEqualTo("20");
                assertThat(log.get("adjust_mode")).isEqualTo("调入");
                for (String field : new String[]{domain[2], "target_pool_id", "adjust_batch_no", "flow_id", "flow_key", "pool_type", "crmw_scode"}) {
                    assertThat(status.get(field)).as("池状态字段 %s", field).isEqualTo(log.get(field));
                }
                assertThat(unique.add(status.get(domain[2]) + ":" + status.get("crmw_scode") + ":" + status.get("target_pool_id"))).isTrue();
            }
        }
    }

    /** 禁止库主体必须联动黑名单质押库，旗下未到期债券同步进入两个池。 */
    @Test
    public void forbiddenCompanyShouldSynchronizeItsBonds() throws Exception {
        // 汇总主体及债券当前所在池
        Map<String, Set<String>> pools = activePools(readRows("rrs_security_pool_adjust_demo_data.sql", "ip_pool_status"));
        List<Map<String, String>> securities = readRows("rrs_external_import_demo_data.sql", "rrs_securityinfo");
        for (Map<String, String> company : readRows("ais_inv_analysis_demo_data.sql", "t_inv_company")) {
            String code = company.get("code");
            if (!pools.getOrDefault(code, new HashSet<>()).contains("15")) {
                continue;
            }
            assertThat(pools.get(code)).contains("17");
            for (Map<String, String> bond : securities) {
                if (code.equals(bond.get("issuer_code")) && !"D".equals(bond.get("security_status"))) {
                    assertThat(pools.get(bond.get("wind_code"))).as("禁止库主体旗下债券 %s", bond.get("wind_code")).contains("15", "17");
                }
            }
        }
    }

    /** 汇总未删除且已审批通过的证券池集合。 */
    private Map<String, Set<String>> activePools(List<Map<String, String>> rows) {
        Map<String, Set<String>> result = new HashMap<>();
        for (Map<String, String> row : rows) {
            if ("0".equals(row.get("is_deleted")) && "20".equals(row.get("audit_status"))) {
                result.computeIfAbsent(row.get("security_code"), key -> new HashSet<>()).add(row.get("target_pool_id"));
            }
        }
        return result;
    }

    /** 按业务字段建立索引并拒绝重复 ID。 */
    private Map<String, Map<String, String>> index(List<Map<String, String>> rows, String field) {
        Map<String, Map<String, String>> result = new LinkedHashMap<>();
        for (Map<String, String> row : rows) {
            assertThat(result.put(row.get(field), row)).as("重复 %s=%s", field, row.get(field)).isNull();
        }
        return result;
    }

    /** 读取原始 INSERT；按 SQL 引号和括号分层，兼容 JSON 和日期函数。 */
    private List<Map<String, String>> readRows(String file, String table) throws Exception {
        String sql = new String(Files.readAllBytes(Paths.get("sql", file)), StandardCharsets.UTF_8)
                .replaceAll("(?m)^\\s*--[^\\r\\n]*", "");
        Matcher matcher = Pattern.compile("(?s)INSERT INTO\\s+`?" + table + "`?\\s*\\((.*?)\\)\\s*VALUES\\s*(.*?);").matcher(sql);
        assertThat(matcher.find()).as("%s 中应包含 %s 的 INSERT", file, table).isTrue();
        // 拆分列和记录，并将 SQL NULL 保留为空值
        List<String> columns = splitValues(matcher.group(1));
        List<Map<String, String>> rows = new ArrayList<>();
        for (String tuple : splitValues(matcher.group(2))) {
            // 解析每一条记录的原始列值
            List<String> values = splitValues(tuple.substring(1, tuple.length() - 1));
            assertThat(values).as("%s %s 的列数", file, table).hasSize(columns.size());
            Map<String, String> row = new LinkedHashMap<>();
            for (int i = 0; i < columns.size(); i++) {
                String value = values.get(i);
                if (value.startsWith("'")) {
                    value = value.substring(1, value.length() - 1).replace("''", "'");
                } else if ("NULL".equals(value)) {
                    value = null;
                }
                row.put(columns.get(i).replace("`", ""), value);
            }
            rows.add(row);
        }
        return rows;
    }

    /** 仅拆分括号和单引号之外的逗号。 */
    private List<String> splitValues(String source) {
        List<String> values = new ArrayList<>();
        int depth = 0;
        int start = 0;
        boolean quoted = false;
        for (int i = 0; i < source.length(); i++) {
            char ch = source.charAt(i);
            if (ch == '\'') {
                if (quoted && i + 1 < source.length() && source.charAt(i + 1) == '\'') {
                    i++;
                } else {
                    quoted = !quoted;
                }
            } else if (!quoted) {
                if (ch == '(') {
                    depth++;
                } else if (ch == ')') {
                    depth--;
                } else if (ch == ',' && depth == 0) {
                    values.add(source.substring(start, i).trim());
                    start = i + 1;
                }
            }
        }
        values.add(source.substring(start).trim());
        return values;
    }

    /** 提取原始 SQL 中单张表的一条语句。 */
    private String readStatement(String file, String operation, String table) throws Exception {
        String sql = new String(Files.readAllBytes(Paths.get("sql", file)), StandardCharsets.UTF_8);
        Matcher matcher = Pattern.compile("(?s)" + operation + "\\s+`?" + table + "`?\\s*\\(.*?;").matcher(sql);
        assertThat(matcher.find()).as("%s %s", operation, table).isTrue();
        return matcher.group();
    }
}
