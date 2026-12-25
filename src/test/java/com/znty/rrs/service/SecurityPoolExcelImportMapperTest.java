package com.znty.rrs.service;

import com.znty.rrs.entity.bo.SysImpTmpBo;
import com.znty.rrs.entity.bo.SysImpTmpDetlBo;
import com.znty.rrs.mapper.SecurityPoolExcelImportMapper;
import com.znty.rrs.mapper.ForbiddenPoolAdjustMapper;
import com.znty.rrs.entity.forbiddenpooladjust.ForbiddenPoolAdjustReq;
import com.znty.rrs.entity.securitypoolexcelimport.CompanyImportMatchDto;
import com.znty.rrs.entity.securitypoolexcelimport.PoolMemberDto;
import com.znty.rrs.entity.securitypoolexcelimport.SecurityPoolExcelImportItemPage.FilterCounts;
import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.datasource.unpooled.UnpooledDataSource;
import org.apache.ibatis.io.Resources;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSession;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.junit.Assume;
import org.junit.Test;

import java.io.InputStream;
import java.sql.Statement;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.Collections;
import java.util.List;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/** 使用真实 Mapper 验证主体名称精确匹配、代码去重和回填持久化。 */
public class SecurityPoolExcelImportMapperTest {

    /** 仅按本批有效的代码前缀统计三种明细状态，未命中时各项返回零 */
    @Test
    public void itemCountsShouldMatchOnlyActiveRowsWithCodePrefix() throws Exception {
        try (SqlSession session = openSession("excel_item_counts");
             Statement statement = session.getConnection().createStatement()) {
            statement.execute("CREATE TABLE sys_imp_tmp_detl (imp_id VARCHAR(32), fld001 VARCHAR(32),"
                    + " chk_rslt VARCHAR(2), is_deleted INT, fld015 VARCHAR(1), fld016 VARCHAR(1))");
            statement.execute("INSERT INTO sys_imp_tmp_detl VALUES "
                    + "('IMP', 'C11', '0', 0, '1', '1'), ('IMP', 'C12', '1', 0, '1', '0'),"
                    + " ('IMP', 'C13', '1', 0, '0', '1'), ('IMP', 'C14', '2', 0, '0', '0'),"
                    + " ('IMP', 'XC15', '0', 0, '0', '1'), ('IMP', 'C16', '2', 1, '1', '1'),"
                    + " ('OTHER', 'C17', '0', 0, '1', '1')");
            SecurityPoolExcelImportMapper mapper = session.getMapper(SecurityPoolExcelImportMapper.class);
            assertThat(mapper.queryItemFilterCounts("IMP", "C1", null)).isEqualTo(new FilterCounts(4, 2, 1));
            assertThat(mapper.queryItemFilterCounts("IMP", "NO_MATCH", null)).isEqualTo(new FilterCounts(0, 0, 0));
            assertThat(mapper.queryItemFilterCounts("IMP", null, "guaranteed")).isEqualTo(new FilterCounts(2, 1, 0));
            assertThat(mapper.queryItemFilterCounts("IMP", null, "abs")).isEqualTo(new FilterCounts(3, 1, 0));
            assertThat(mapper.queryItemFilterCounts("IMP", "C1", "abs")).isEqualTo(new FilterCounts(2, 1, 0));
        }
    }

    /** 旧单条 SQL 与新批量 SQL 对相同条件返回相同主体代码，保留优先级判断所需的歧义信息。 */
    @Test
    public void batchMatchesShouldEqualPreviousSingleQueries() throws Exception {
        // 在隔离测试库对照精确匹配、大小写、重名、空编码及名称特殊字符
        try (SqlSession session = openSession("company_batch_equivalence")) {
            try (Statement statement = session.getConnection().createStatement()) {
                statement.execute("CREATE SCHEMA ais_inv_ods");
                statement.execute("SET IGNORECASE TRUE");
                statement.execute("CREATE TABLE ais_inv_ods.wind_compintroduction "
                        + "(COMP_ID VARCHAR(40), COMP_NAME VARCHAR(200), COMP_SNAME VARCHAR(100), REGISTERNUMBER VARCHAR(30))");
                statement.execute("INSERT INTO ais_inv_ods.wind_compintroduction VALUES "
                        + "('C001', 'Alpha有限公司', 'Alpha', 'CREDIT001'),"
                        + " ('C001', 'Alpha有限公司', 'Alpha', 'CREDIT001'),"
                        + " ('C002', '重名主体', '重名一', 'DUPLICATE'), ('C003', '重名主体', '重名二', 'DUPLICATE'),"
                        + " ('C004', '没有简称有限公司', NULL, NULL), ('C005', '名称%_主体', '特殊主体', 'CREDIT005'),"
                        + " (NULL, '空编码主体', NULL, NULL), ('', '空编码主体', NULL, NULL), ('   ', '空编码主体', NULL, NULL)");
            }
            SecurityPoolExcelImportMapper mapper = session.getMapper(SecurityPoolExcelImportMapper.class);
            List<List<String>> inputs = Arrays.asList(
                    Arrays.asList("CREDIT001", "credit001", "DUPLICATE", "CREDIT005", "MISSING", "CREDIT%", ""),
                    Arrays.asList("C001", "c001", "C004", "C00", "C00%", "MISSING", ""),
                    Arrays.asList("Alpha有限公司", "alpha有限公司", "Alpha", "重名主体", "没有简称有限公司",
                            "名称%_主体", "名称", "空编码主体", "MISSING", ""));
            String[] conditions = {"c.REGISTERNUMBER = ?", "c.COMP_ID = ?", "(c.COMP_NAME = ? OR c.COMP_SNAME = ?)"};
            for (int type = 0; type < conditions.length; type++) {
                List<CompanyImportMatchDto> matches = mapper.queryCompanyMatchList(type, inputs.get(type));
                String previousSql = "SELECT DISTINCT c.COMP_ID FROM ais_inv_ods.wind_compintroduction c WHERE "
                        + conditions[type] + " AND c.COMP_ID IS NOT NULL AND TRIM(c.COMP_ID) != '' LIMIT 2";
                for (String value : inputs.get(type)) {
                    List<String> previous = new ArrayList<>();
                    try (PreparedStatement statement = session.getConnection().prepareStatement(previousSql)) {
                        statement.setString(1, value);
                        if (type == 2) {
                            statement.setString(2, value);
                        }
                        try (ResultSet rows = statement.executeQuery()) {
                            while (rows.next()) {
                                previous.add(rows.getString(1));
                            }
                        }
                    }
                    List<String> current = matches.stream().filter(match -> value.equals(match.getLookupValue()))
                            .map(CompanyImportMatchDto::getCompanyCode).distinct().limit(2).collect(Collectors.toList());
                    assertThat(current).as("lookupType=%s, value=%s", type, value)
                            .containsExactlyInAnyOrderElementsOf(previous);
                }
            }
        }
    }

    /** 同主体多券去重，同名不同代码保留歧义，空代码和模糊名称不命中。 */
    @Test
    public void shouldMatchExactNameAndDistinctNonEmptyCodes() throws Exception {
        // 使用与项目 H2 版本兼容的运行时建立测试数据库
        try (SqlSession session = openSession("company_excel_name")) {
            try (Statement statement = session.getConnection().createStatement()) {
                statement.execute("CREATE SCHEMA ais_inv_ods");
                // 模拟源表不区分大小写的排序规则，原查询值仍须分别返回
                statement.execute("SET IGNORECASE TRUE");
                statement.execute("CREATE TABLE ais_inv_ods.wind_compintroduction "
                        + "(COMP_ID VARCHAR(40), COMP_NAME VARCHAR(200), COMP_SNAME VARCHAR(100), REGISTERNUMBER VARCHAR(30))");
                statement.execute("INSERT INTO ais_inv_ods.wind_compintroduction VALUES "
                        + "('C001', '测试主体有限公司', '测试主体', 'CREDIT001'), ('C001', '测试主体有限公司', '测试主体', 'CREDIT001'),"
                        + " ('C002', '测试主体子公司', '子公司', NULL),"
                        + " ('C003', '重名主体', '重名一', 'DUPLICATE'), ('C004', '重名主体', '重名二', 'DUPLICATE'),"
                        + " (NULL, '空代码主体', NULL, NULL), ('', '空代码主体', NULL, NULL), ('   ', '空代码主体', NULL, NULL)");
            }
            SecurityPoolExcelImportMapper mapper = session.getMapper(SecurityPoolExcelImportMapper.class);
            assertThat(matchedCodes(mapper, 2, "测试主体")).containsExactly("C001");
            assertThat(matchedCodes(mapper, 2, "测试主体有限公司")).containsExactly("C001");
            assertThat(matchedCodes(mapper, 2, "重名主体")).containsExactlyInAnyOrder("C003", "C004");
            assertThat(matchedCodes(mapper, 2, "空代码主体")).isEmpty();
            assertThat(matchedCodes(mapper, 2, "测试主")).isEmpty();
            assertThat(matchedCodes(mapper, 2, "测试%主体")).isEmpty();
            assertThat(matchedCodes(mapper, 0, "CREDIT001")).containsExactly("C001");
            assertThat(matchedCodes(mapper, 0, "DUPLICATE")).containsExactlyInAnyOrder("C003", "C004");
            assertThat(matchedCodes(mapper, 0, "MISSING")).isEmpty();
            assertThat(matchedCodes(mapper, 1, "C002")).containsExactly("C002");
            assertThat(matchedCodes(mapper, 1, "C00")).isEmpty();
            List<String> values = new ArrayList<>(Arrays.asList("C001", "C002"));
            for (int i = 2; i < 500; i++) {
                values.add("MISSING" + i);
            }
            List<CompanyImportMatchDto> batch = mapper.queryCompanyMatchList(1, values);
            assertThat(batch).extracting(CompanyImportMatchDto::getCompanyCode).containsOnly("C001", "C002");
            assertThat(batch).extracting(CompanyImportMatchDto::getLookupValue).containsOnly("C001", "C002");
            assertThat(batch.stream().filter(row -> "C001".equals(row.getCompanyCode())).findFirst().get().getCompanyFullName())
                    .isEqualTo("测试主体有限公司");
            assertThat(batch.stream().filter(row -> "C001".equals(row.getCompanyCode())).findFirst().get().getCompanyShortName())
                    .isEqualTo("测试主体");
            List<CompanyImportMatchDto> caseMatches = mapper.queryCompanyMatchList(0, Arrays.asList("credit001", "CREDIT001"));
            assertThat(caseMatches).extracting(CompanyImportMatchDto::getLookupValue).containsOnly("credit001", "CREDIT001");
            assertThat(caseMatches).extracting(CompanyImportMatchDto::getCompanyCode).containsOnly("C001");
        }
    }

    /** 一次查询 1000 个主体代码时，能匹配首尾条件 */
    @Test
    public void shouldMatchOneThousandCompanyCodesInOneQuery() throws Exception {
        try (SqlSession session = openSession("company_excel_match_limit")) {
            try (Statement statement = session.getConnection().createStatement()) {
                statement.execute("CREATE SCHEMA ais_inv_ods");
                statement.execute("CREATE TABLE ais_inv_ods.wind_compintroduction "
                        + "(COMP_ID VARCHAR(40), COMP_NAME VARCHAR(200), COMP_SNAME VARCHAR(100), REGISTERNUMBER VARCHAR(30))");
                statement.execute("INSERT INTO ais_inv_ods.wind_compintroduction VALUES "
                        + "('C0', '首个主体', NULL, NULL), ('C999', '最后一个主体', NULL, NULL)");
            }
            List<String> values = new ArrayList<>();
            for (int i = 0; i < 1000; i++) {
                values.add("C" + i);
            }
            SecurityPoolExcelImportMapper mapper = session.getMapper(SecurityPoolExcelImportMapper.class);
            assertThat(mapper.queryCompanyMatchList(1, values))
                    .extracting(CompanyImportMatchDto::getLookupValue)
                    .containsExactlyInAnyOrder("C0", "C999");
        }
    }

    /** 未发债主体的详情和提交信息由公司简介返回，旧发行人记录不能覆盖主体身份。 */
    @Test
    public void shouldResolveUnissuedCompanyForCheckAndSubmit() throws Exception {
        // 新表有主体而旧发行人表没有该主体，完整调库仍应取得基础信息
        try (SqlSession session = openSession("company_excel_unissued")) {
            try (Statement statement = session.getConnection().createStatement()) {
                statement.execute("CREATE SCHEMA ais_inv_ods");
                statement.execute("CREATE TABLE ais_inv_ods.wind_compintroduction "
                        + "(COMP_ID VARCHAR(40), COMP_NAME VARCHAR(200), COMP_SNAME VARCHAR(100), COMP_TYPE VARCHAR(100),"
                        + " ADDRESS VARCHAR(500), REGISTERNUMBER VARCHAR(30), COMP_PROPERTY VARCHAR(100),"
                        + " PROVINCE VARCHAR(30), CITY VARCHAR(50), FOUNDDATE VARCHAR(8))");
                statement.execute("INSERT INTO ais_inv_ods.wind_compintroduction VALUES "
                        + "('C10011', '未发债主体有限公司', '未发债主体', '有限责任公司', '北京市海淀区',"
                        + " 'DEMO_CREDIT', '国有企业', '北京市', '北京市', '20010101')");
                statement.execute("CREATE TABLE dict_security_type (security_type VARCHAR(30), category_type VARCHAR(20), is_deleted INT)");
                statement.execute("INSERT INTO dict_security_type VALUES ('bond','bond',0), ('crmw','bond',0)");
                statement.execute("CREATE TABLE ip_pool_status (security_code VARCHAR(40), security_type VARCHAR(20),"
                        + " target_pool_id BIGINT, audit_status VARCHAR(2), is_deleted INT, security_short_name VARCHAR(200))");
                 statement.execute("CREATE TABLE rrs_securityinfo (wind_code VARCHAR(40), short_name VARCHAR(200), security_type VARCHAR(20))");
                statement.execute("INSERT INTO ip_pool_status VALUES ('C10011', 'company', 16, '20', 0, '池内主体名称'),"
                        + " ('BOND001', 'bond', 16, '20', 0, '债券'), ('C10012', 'company', 16, '00', 0, '在途主体')");
            }
            ForbiddenPoolAdjustMapper mapper = session.getMapper(ForbiddenPoolAdjustMapper.class);
            assertThat(mapper.queryCompanyDetail("C10011").getCompanyShortName()).isEqualTo("未发债主体");
            assertThat(mapper.queryCompanyDetail("C10011").getCompanyFullName()).isEqualTo("未发债主体有限公司");
            assertThat(mapper.queryCompanySecurityBoByCode("C10011").getWindCode()).isEqualTo("C10011");
            assertThat(mapper.queryCompanySecurityBoByCode("C10011").getFullName()).isEqualTo("未发债主体有限公司");
            assertThat(mapper.queryCompanySecurityBoByCode("C10011").getShortName()).isEqualTo("未发债主体");
            assertThat(mapper.queryCompanyDetail("MISSING")).isNull();
            ForbiddenPoolAdjustReq req = new ForbiddenPoolAdjustReq();
            req.setCompanyFullName("未发债主体有限公司");
            req.setRegisterNumber("DEMO_CREDIT");
            assertThat(mapper.queryCompanyPage(req)).hasSize(1);
            assertThat(mapper.queryCompanyPage(req).get(0).getRegisterNumber()).isEqualTo("DEMO_CREDIT");
            assertThat(mapper.queryCompanyPage(req).get(0).getCompProperty()).isEqualTo("国有企业");
            assertThat(mapper.queryCompanyPage(req).get(0).getFoundDate()).isEqualTo("20010101");
            req.setRegisterNumber("MISSING");
            assertThat(mapper.queryCompanyPage(req)).isEmpty();
            SecurityPoolExcelImportMapper importMapper = session.getMapper(SecurityPoolExcelImportMapper.class);
            assertThat(importMapper.queryPoolMemberList(Collections.singletonList(16L))).extracting(PoolMemberDto::getSecurityCode)
                    .containsExactly("BOND001", "C10011");
            assertThat(importMapper.queryPoolMemberList(Collections.singletonList(16L)).get(1).getSecurityShortName()).isEqualTo("池内主体名称");
            try (Statement statement = session.getConnection().createStatement()) {
                statement.execute("UPDATE ais_inv_ods.wind_compintroduction SET COMP_SNAME = NULL WHERE COMP_ID = 'C10011'");
            }
            // JDBC 直接修改测试数据后清理 MyBatis 会话缓存，验证数据库中的空简称
            session.clearCache();
            assertThat(mapper.queryCompanySecurityBoByCode("C10011").getFullName()).isEqualTo("未发债主体有限公司");
            assertThat(mapper.queryCompanySecurityBoByCode("C10011").getShortName()).isNull();
            try (Statement statement = session.getConnection().createStatement()) {
                statement.execute("DROP TABLE ais_inv_ods.wind_compintroduction");
            }
            assertThat(importMapper.queryPoolMemberList(Collections.singletonList(16L))).hasSize(2);
        }
    }

    /** 证券导入按同名父子列定位根叶子池，清空包含普通池状态表里的主体及 CRMW 凭证 */
    @Test
    public void shouldResolveCrmwRootAndFindSingleSecurityMembers() throws Exception {
        try (SqlSession session = openSession("crmw_single_security_excel")) {
            try (Statement statement = session.getConnection().createStatement()) {
                statement.execute("CREATE TABLE ip_investment_pool (id BIGINT, parent_id BIGINT, pool_code VARCHAR(30), "
                        + "pool_name VARCHAR(30), pool_type VARCHAR(30), pool_category VARCHAR(32), pool_level INT, market_codes VARCHAR(30), "
                        + "variety_codes VARCHAR(30), hs_pool_name VARCHAR(30), in_flow_id BIGINT, in_flow_key VARCHAR(30), "
                        + "in_flow_name VARCHAR(30), out_flow_id BIGINT, out_flow_key VARCHAR(30), out_flow_name VARCHAR(30), "
                        + "simple_in_flow_id BIGINT, simple_in_flow_key VARCHAR(30), simple_out_flow_id BIGINT, "
                        + "simple_out_flow_key VARCHAR(30), batch_in_flow_id BIGINT, batch_in_flow_key VARCHAR(30), "
                        + "batch_in_flow_name VARCHAR(30), batch_out_flow_id BIGINT, batch_out_flow_key VARCHAR(30), "
                        + "batch_out_flow_name VARCHAR(30), max_capacity INT, lock_flag INT, open_day_adjust INT, "
                        + "status VARCHAR(20), is_deleted INT, crte_time TIMESTAMP, updt_time TIMESTAMP)");
                statement.execute("INSERT INTO ip_investment_pool (id, pool_name, pool_type, pool_category, status, is_deleted) VALUES "
                        + "(18, 'CRMW库', 'crmw', 'bond', 'enabled', 0), (19, '普通池', 'bond_product', 'bond', 'enabled', 0), "
                        + "(20, '产品库', 'bond_product', 'bond', 'enabled', 0)");
                statement.execute("INSERT INTO ip_investment_pool (id, parent_id, pool_name, pool_type, pool_category, status, is_deleted) "
                        + "VALUES (21, 20, '产品子池', 'bond_product', 'bond', 'enabled', 0)");
                statement.execute("CREATE TABLE dict_security_type (security_type VARCHAR(30), category_type VARCHAR(20), is_deleted INT)");
                statement.execute("INSERT INTO dict_security_type VALUES ('bond','bond',0), ('crmw','bond',0)");
                statement.execute("CREATE TABLE ip_pool_status (security_code VARCHAR(30), security_type VARCHAR(20), "
                        + "target_pool_id BIGINT, audit_status VARCHAR(10), is_deleted INT, security_short_name VARCHAR(30))");
                statement.execute("CREATE TABLE rrs_securityinfo (wind_code VARCHAR(30), short_name VARCHAR(30), security_type VARCHAR(20))");
                statement.execute("INSERT INTO rrs_securityinfo VALUES ('CRMW.IB', '凭证', 'crmw'), ('C001', '主体', 'company')");
                statement.execute("INSERT INTO ip_pool_status VALUES ('CRMW.IB', 'crmw', 18, '20', 0, '原凭证'),"
                        + " ('C001', 'company', 18, '20', 0, '原主体'), ('C002', 'company', 18, '20', 1, '已退出主体'),"
                        + " ('OTHER.IB', 'bond', 19, '20', 0, '其他池证券')");
            }

            SecurityPoolExcelImportMapper mapper = session.getMapper(SecurityPoolExcelImportMapper.class);
            assertThat(mapper.queryEnabledLeafPoolByParentAndChildName("CRMW库", "CRMW库", true).getId()).isEqualTo(18L);
            assertThat(mapper.queryEnabledLeafPoolByParentAndChildName("普通池", "普通池", true).getId()).isEqualTo(19L);
            assertThat(mapper.queryEnabledLeafPoolByParentAndChildName("产品库", "产品子池", true).getId()).isEqualTo(21L);
            assertThat(mapper.queryEnabledLeafPoolByParentAndChildName("产品库", "产品库", true)).isNull();
            assertThat(mapper.queryEnabledLeafPoolByParentAndChildName("产品子池", "产品子池", true)).isNull();
            assertThat(mapper.queryEnabledLeafPoolByParentAndChildName(null, "CRMW库", true)).isNull();
            assertThat(mapper.queryEnabledLeafPoolByParentAndChildName("CRMW库", "CRMW库", false)).isNull();
            assertThat(mapper.queryEnabledLeafPoolByParentAndChildName("普通池", "普通池", false).getId()).isEqualTo(19L);
            assertThat(mapper.queryEnabledLeafPoolByParentAndChildName(null, "普通池", false)).isNull();
            assertThat(mapper.queryClearPoolSummaryList(Arrays.asList(18L, 21L))).hasSize(2);
            assertThat(mapper.queryClearPoolSummaryList(Collections.singletonList(18L)).get(0).getCompanyCount()).isEqualTo(1L);
            assertThat(mapper.queryClearPoolSummaryList(Collections.singletonList(18L)).get(0).getBondCount()).isEqualTo(1L);
            List<PoolMemberDto> members = mapper.queryPoolMemberList(Collections.singletonList(18L));
            assertThat(members).extracting(PoolMemberDto::getSecurityCode).containsExactly("C001", "CRMW.IB");
            assertThat(members).extracting(PoolMemberDto::getSecurityShortName).containsExactly("原主体", "凭证");
        }
    }

    /** 清空的报告豁免按主体自身及债券发行人批量匹配 */
    @Test
    public void clearReportExemptionShouldUseCompanyAndBondIssuerHistory() throws Exception {
        try (SqlSession session = openSession("clear_report_exempt");
             Statement statement = session.getConnection().createStatement()) {
            statement.execute("CREATE TABLE ip_adjust_log (id BIGINT, security_code VARCHAR(40), security_type VARCHAR(20),"
                    + " adjust_mode VARCHAR(10), audit_status VARCHAR(4), is_deleted INT, entry_time TIMESTAMP)");
            statement.execute("CREATE TABLE sys_attachment (main_id BIGINT, table_name VARCHAR(40),"
                    + " attachment_category VARCHAR(40), is_deleted INT)");
            statement.execute("CREATE TABLE rrs_securityinfo (wind_code VARCHAR(40), issuer_code VARCHAR(40))");
            statement.execute("INSERT INTO ip_adjust_log VALUES (1, 'C1', 'company', '调入', '20', 0, NOW()),"
                    + " (2, 'OLD.IB', 'bond', '调入', '20', 0, NOW()),"
                    + " (3, 'C2', 'company', '调入', '20', 0, TIMESTAMPADD(DAY, -181, NOW()))");
            statement.execute("INSERT INTO sys_attachment VALUES (1, 'ip_adjust_log', 'credit_report_in', 0),"
                    + " (2, 'ip_adjust_log', 'credit_report_hand', 0), (3, 'ip_adjust_log', 'credit_report_in', 0)");
            statement.execute("INSERT INTO rrs_securityinfo VALUES ('OLD.IB', 'C3'), ('NEW.IB', 'C3'), ('OTHER.IB', 'C1')");
            SecurityPoolExcelImportMapper mapper = session.getMapper(SecurityPoolExcelImportMapper.class);
            assertThat(mapper.queryClearReportExemptCodes(Arrays.asList("C1", "C2", "NEW.IB", "OTHER.IB")))
                    .containsExactlyInAnyOrder("C1", "NEW.IB");
        }
    }

    /** 真实大批次中仅主键命中的十一行参与校验，按原始行号返回 */
    @Test
    public void sparseSelectionShouldOnlyReadAndWriteElevenRows() throws Exception {
        try (SqlSession session = openSession("excel_sparse_items");
             Statement statement = session.getConnection().createStatement()) {
            statement.execute("CREATE TABLE sys_imp_tmp_detl (id BIGINT PRIMARY KEY, imp_id VARCHAR(32), row_no INT,"
                    + " chk_rslt VARCHAR(2), chk_dscr VARCHAR(128), fld001 VARCHAR(32), fld009 VARCHAR(32),"
                    + " fld010 VARCHAR(32), fld011 VARCHAR(32), fld012 VARCHAR(32), fld013 VARCHAR(32),"
                    + " fld014 VARCHAR(32), fld017 VARCHAR(2), updt_time TIMESTAMP, is_deleted INT)");
            statement.execute("INSERT INTO sys_imp_tmp_detl (id, imp_id, row_no, chk_rslt, is_deleted)"
                    + " SELECT X, 'IMP', 87640 - X, '0', 0 FROM SYSTEM_RANGE(1, 87639)");
            SecurityPoolExcelImportMapper mapper = session.getMapper(SecurityPoolExcelImportMapper.class);
            List<Long> ids = Arrays.asList(3L, 51L, 70L, 90L, 180L, 3000L, 4500L, 6734L, 87460L, 87621L, 87639L);
            List<SysImpTmpDetlBo> selected = mapper.queryItemsByIds("IMP", ids);
            assertThat(selected).hasSize(11);
            assertThat(selected.get(0).getRowNo()).isEqualTo(1);
            assertThat(mapper.queryItemsByIds("OTHER", ids)).isEmpty();
            selected.forEach(row -> row.setChkRslt("1"));
            assertThat(mapper.editItemCheckResultList("IMP", selected, new Date())).isEqualTo(11);
            assertThat(mapper.queryItemSelectionIds("IMP", "passed")).containsExactlyInAnyOrderElementsOf(ids);
            try (ResultSet result = statement.executeQuery("SELECT COUNT(*) FROM sys_imp_tmp_detl"
                    + " WHERE chk_rslt = '0' AND updt_time IS NULL")) {
                assertThat(result.next()).isTrue();
                assertThat(result.getInt(1)).isEqualTo(87628);
            }
            assertThat(mapper.resetItemStatusByIds("IMP", Collections.singletonList(3L), new Date())).isEqualTo(1);
            assertThat(mapper.queryItemSelectionIds("IMP", "invalidated")).hasSize(10).doesNotContain(3L);
        }
    }

    /** 批量校验保留各行校验结果和空值，提交只更新同批未删除的指定行 */
    @Test
    public void shouldPersistBatchCheckAndSaveResultsWithinImport() throws Exception {
        try (SqlSession session = openSession("excel_batch_results")) {
            try (Statement statement = session.getConnection().createStatement()) {
                statement.execute("CREATE TABLE sys_imp_tmp_detl (id BIGINT, imp_id VARCHAR(32),"
                        + " chk_rslt VARCHAR(2), chk_dscr VARCHAR(128), fld001 VARCHAR(32),"
                        + " fld009 VARCHAR(32), fld010 VARCHAR(32), fld011 VARCHAR(32), fld012 VARCHAR(128),"
                        + " fld013 VARCHAR(32), fld014 VARCHAR(128), fld017 VARCHAR(2), updt_time TIMESTAMP, is_deleted INT,"
                        + " save_rslt VARCHAR(2), save_dscr VARCHAR(128), ref_id BIGINT)");
                statement.execute("INSERT INTO sys_imp_tmp_detl (id, imp_id, is_deleted, fld001, fld011, ref_id)"
                        + " VALUES (1, 'IMP1', 0, 'OLD', 'OLD', 42), (2, 'IMP1', 0, 'OLD', 'OLD', NULL),"
                        + " (3, 'IMP2', 0, 'OLD', 'OLD', NULL), (4, 'IMP1', 1, 'OLD', 'OLD', NULL),"
                        + " (5, 'IMP1', 0, 'OLD', 'OLD', NULL)");
            }
            SecurityPoolExcelImportMapper mapper = session.getMapper(SecurityPoolExcelImportMapper.class);
            SysImpTmpDetlBo valid = new SysImpTmpDetlBo();
            valid.setId(1L);
            valid.setFld001("C001");
            valid.setChkRslt("1");
            valid.setFld009("16");
            SysImpTmpDetlBo invalid = new SysImpTmpDetlBo();
            invalid.setId(2L);
            invalid.setFld001("C002");
            invalid.setChkRslt("2");
            invalid.setChkDscr("目标池不存在");
            invalid.setFld011("C003");
            SysImpTmpDetlBo otherImport = new SysImpTmpDetlBo();
            otherImport.setId(3L);
            SysImpTmpDetlBo deleted = new SysImpTmpDetlBo();
            deleted.setId(4L);

            Date now = new Date(1234000L);
            assertThat(mapper.editItemCheckResultList("IMP1", Arrays.asList(valid, invalid, otherImport, deleted), now))
                    .isEqualTo(2);
            SysImpTmpDetlBo saved = mapper.queryItemById("IMP1", 1L);
            assertThat(saved.getFld001()).isEqualTo("C001");
            assertThat(saved.getChkRslt()).isEqualTo("1");
            assertThat(saved.getFld009()).isEqualTo("16");
            assertThat(saved.getFld011()).isNull();
            assertThat(saved.getUpdtTime()).isEqualTo(now);
            SysImpTmpDetlBo failed = mapper.queryItemById("IMP1", 2L);
            assertThat(failed.getFld001()).isEqualTo("C002");
            assertThat(failed.getChkRslt()).isEqualTo("2");
            assertThat(failed.getChkDscr()).isEqualTo("目标池不存在");
            assertThat(failed.getFld011()).isEqualTo("C003");
            assertThat(mapper.queryItemById("IMP2", 3L).getFld001()).isEqualTo("OLD");
            assertThat(mapper.queryItemById("IMP1", 5L).getFld001()).isEqualTo("OLD");

            Date submitTime = new Date(2345000L);
            assertThat(mapper.editItemSaveResultByIds("IMP1", Arrays.asList(1L, 3L, 4L), submitTime)).isEqualTo(1);
            saved = mapper.queryItemById("IMP1", 1L);
            assertThat(saved.getSaveRslt()).isEqualTo("1");
            assertThat(saved.getSaveDscr()).isEqualTo("提交成功");
            assertThat(saved.getRefId()).isEqualTo(42L);
            assertThat(saved.getUpdtTime()).isEqualTo(submitTime);
            assertThat(mapper.queryItemById("IMP1", 2L).getSaveRslt()).isNull();
            assertThat(mapper.queryItemById("IMP2", 3L).getSaveRslt()).isNull();

            // 批次标记待校验后，明细表仍保留原状态作为勾选基准
            try (Statement statement = session.getConnection().createStatement()) {
                statement.execute("CREATE TABLE sys_imp_tmp (imp_id VARCHAR(32), is_deleted INT, pass_count INT,"
                        + " fail_count INT, chk_rslt VARCHAR(2), chk_dscr VARCHAR(128), fld004 VARCHAR(32),"
                        + " result_json VARCHAR(1024), updt_time TIMESTAMP)");
                statement.execute("INSERT INTO sys_imp_tmp (imp_id, is_deleted) VALUES ('IMP1', 0)");
                SysImpTmpBo batch = new SysImpTmpBo();
                batch.setImpId("IMP1");
                batch.setFld004("ratingEdited");
                batch.setChkRslt("0");
                mapper.editBatchCheckResult(batch);
                try (ResultSet result = statement.executeQuery("SELECT fld004 FROM sys_imp_tmp WHERE imp_id = 'IMP1'")) {
                    assertThat(result.next()).isTrue();
                    assertThat(result.getString(1)).isEqualTo("ratingEdited");
                }
                assertThat(mapper.queryItemById("IMP1", 1L).getChkRslt()).isEqualTo("1");
                assertThat(mapper.queryItemById("IMP1", 2L).getChkRslt()).isEqualTo("2");
            }
        }
    }

    /** 查询匹配出的不同主体代码。 */
    private List<String> matchedCodes(SecurityPoolExcelImportMapper mapper, int type, String value) {
        return mapper.queryCompanyMatchList(type, Collections.singletonList(value)).stream()
                .map(match -> match.getCompanyCode()).distinct().collect(Collectors.toList());
    }

    /** 加载真实导入 Mapper，按测试名称隔离 H2 数据库。 */
    private SqlSession openSession(String name) throws Exception {
        String version = System.getProperty("java.specification.version");
        int major = Integer.parseInt(version.startsWith("1.") ? version.substring(2) : version);
        Assume.assumeTrue("H2 2.3.232 持久化测试需 Java 11 以上运行时", major >= 11);
        Configuration configuration = new Configuration(new Environment("test", new JdbcTransactionFactory(),
                new UnpooledDataSource("org.h2.Driver", "jdbc:h2:mem:" + name + ";MODE=MySQL", "sa", "")));
        configuration.setMapUnderscoreToCamelCase(true);
        String resource = "mapper/SecurityPoolExcelImportMapper.xml";
        try (InputStream input = Resources.getResourceAsStream(resource)) {
            new XMLMapperBuilder(input, configuration, resource, configuration.getSqlFragments()).parse();
        }
        resource = "mapper/ForbiddenPoolAdjustMapper.xml";
        try (InputStream input = Resources.getResourceAsStream(resource)) {
            new XMLMapperBuilder(input, configuration, resource, configuration.getSqlFragments()).parse();
        }
        return new SqlSessionFactoryBuilder().build(configuration).openSession(true);
    }
}
