package com.znty.rrs.service;

import com.znty.rrs.entity.schedule.HsPoolExportRowDto;
import com.znty.rrs.mapper.HsPoolExcelExportMapper;
import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.datasource.pooled.PooledDataSource;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSession;
import org.apache.ibatis.session.SqlSessionFactory;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.InputStream;
import java.sql.Connection;
import java.sql.Statement;
import java.text.SimpleDateFormat;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 恒生池增量导出 SQL 集成测试（基于 H2 MySQL 兼容模式）
 */
public class HsPoolIncrementExportPersistenceTest {

    private SqlSession sqlSession;
    private HsPoolExcelExportMapper mapper;
    private Connection connection;

    @Before
    public void setUp() throws Exception {
        PooledDataSource dataSource = new PooledDataSource(
                "org.h2.Driver",
                "jdbc:h2:mem:hs_inc_" + UUID.randomUUID().toString().replace("-", "")
                        + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
                "sa",
                "");

        connection = dataSource.getConnection();
        try (Statement stmt = connection.createStatement()) {
            stmt.execute("CREATE TABLE ip_adjust_log ("
                    + "id BIGINT PRIMARY KEY, security_code VARCHAR(32), security_short_name VARCHAR(128), "
                    + "security_type VARCHAR(32), crmw_name VARCHAR(128), crmw_scode VARCHAR(32), "
                    + "adjust_mode VARCHAR(8), target_pool_id BIGINT, audit_status VARCHAR(4), "
                    + "export_flag INT, audit_time DATETIME, entry_time DATETIME, is_deleted TINYINT)");
            stmt.execute("CREATE TABLE ip_pool_status ("
                    + "id BIGINT PRIMARY KEY, target_pool_id BIGINT, security_code VARCHAR(32), "
                    + "audit_status VARCHAR(4), is_deleted TINYINT)");
            stmt.execute("CREATE TABLE ip_pool_status_crmw ("
                    + "id BIGINT PRIMARY KEY, target_pool_id BIGINT, crmw_scode VARCHAR(32), "
                    + "crmw_name VARCHAR(128), adjust_log_id BIGINT, audit_status VARCHAR(4), "
                    + "submit_time DATETIME, audit_time DATETIME, entry_time DATETIME, is_deleted TINYINT)");
            stmt.execute("CREATE TABLE rrs_securityinfo ("
                    + "wind_code VARCHAR(32) PRIMARY KEY, short_name VARCHAR(128), "
                    + "security_source VARCHAR(32), security_status VARCHAR(8), list_date VARCHAR(10))");
            stmt.execute("CREATE TABLE dict_security_type ("
                    + "security_type VARCHAR(32) PRIMARY KEY, category_type VARCHAR(32), is_deleted TINYINT)");
            stmt.execute("CREATE TABLE rrs_temp_security_code ("
                    + "id BIGINT PRIMARY KEY, temp_security_code VARCHAR(32), security_code VARCHAR(32), "
                    + "status VARCHAR(32), update_time DATETIME, is_deleted TINYINT)");
        }

        Configuration configuration = new Configuration();
        configuration.setMapUnderscoreToCamelCase(true);
        configuration.setEnvironment(new Environment("test", new JdbcTransactionFactory(), dataSource));
        String resource = "mapper/HsPoolExcelExportMapper.xml";
        try (InputStream stream = getClass().getClassLoader().getResourceAsStream(resource)) {
            new XMLMapperBuilder(stream, configuration, resource, configuration.getSqlFragments()).parse();
        }
        SqlSessionFactory factory = new SqlSessionFactoryBuilder().build(configuration);
        sqlSession = factory.openSession(true);
        mapper = sqlSession.getMapper(HsPoolExcelExportMapper.class);

        try (Statement stmt = connection.createStatement()) {
            // 字典
            stmt.execute("INSERT INTO dict_security_type VALUES ('credit_bond', 'bond', 0), ('company', 'company', 0)");
            // 证券主档
            stmt.execute("INSERT INTO rrs_securityinfo VALUES "
                    + "('B001.SH', '正式债1', 'official', 'L', '20200101'),"
                    + "('B002.SH', '失效临时债', 'temporary', 'D', '20261220'),"
                    + "('B003.SH', '转正债', 'official', 'L', '20261220'),"
                    + "('B004.SH', '新发债未来上市', 'official', 'L', '20261230'),"
                    + "('B005.SH', '老债', 'official', 'L', '20260101'),"
                    + "('CRMW01.IB', '凭证1', 'official', 'L', '20261220'),"
                    + "('CRMW02.IB', '凭证2', 'official', 'L', '20261220')");
            // 主查询数据（池 1）
            stmt.execute("INSERT INTO ip_adjust_log VALUES "
                    // 1: export_flag=NULL, 09:00 调入 (应命中, 排第1)
                    + "(1, 'B001.SH', '旧名', 'credit_bond', NULL, NULL, '调入', 1, '20', NULL, '2026-12-24 09:00:00', '2026-12-24 09:00:00', 0),"
                    // 2: export_flag=0, 15:00 调出 (应命中, 排第2, 操作类型=删除)
                    + "(2, 'B001.SH', '旧名', 'credit_bond', NULL, NULL, '调出', 1, '20', 0, '2026-12-24 15:00:00', '2026-12-24 15:00:00', 0),"
                    // 3: export_flag=1 (onlyUnexported=true 时排除)
                    + "(3, 'B001.SH', '旧名', 'credit_bond', NULL, NULL, '调入', 1, '20', 1, '2026-12-23 10:00:00', '2026-12-23 10:00:00', 0),"
                    // 4: audit_status=00 (主查询排除)
                    + "(4, 'B001.SH', '旧名', 'credit_bond', NULL, NULL, '调入', 1, '00', NULL, '2026-12-24 11:00:00', NULL, 0),"
                    // 5: 失效临时债 temporary+D (主查询排除)
                    + "(5, 'B002.SH', '临时债', 'credit_bond', NULL, NULL, '调出', 1, '20', NULL, '2026-12-24 12:00:00', '2026-12-24 12:00:00', 0),"
                    // 6: CRMW 主查询调出 (应命中, 排第3)
                    + "(6, 'B001.SH', '旧名', 'company', '旧CRMW', 'CRMW01.IB', '调出', 1, '20', NULL, '2026-12-24 16:00:00', '2026-12-24 16:00:00', 0),"
                    // 7,8: 临时代码转正债历史已导出调入（两笔，应只取最新 8）
                    + "(7, 'B003.SH', '旧转正债', 'credit_bond', NULL, NULL, '调入', 1, '20', 1, '2026-12-10 09:00:00', '2026-12-10 09:00:00', 0),"
                    + "(8, 'B003.SH', '旧转正债', 'credit_bond', NULL, NULL, '调入', 1, '00', 1, '2026-12-15 09:00:00', NULL, 0),"
                    // 9: 新发债未来上市，历史已导出调入
                    + "(9, 'B004.SH', '新发债', 'credit_bond', NULL, NULL, '调入', 1, '20', 1, '2026-12-18 09:00:00', '2026-12-18 09:00:00', 0),"
                    // 10: 老债历史已导出调入（超过14天不命中新发债）
                    + "(10, 'B005.SH', '老债', 'credit_bond', NULL, NULL, '调入', 1, '20', 1, '2026-12-18 09:00:00', '2026-12-18 09:00:00', 0)");
            // 在池状态（B003, B004, B005 在池）
            stmt.execute("INSERT INTO ip_pool_status VALUES "
                    + "(1, 1, 'B003.SH', '20', 0),"
                    + "(2, 1, 'B004.SH', '20', 0),"
                    + "(3, 1, 'B005.SH', '20', 0)");
            // 临时代码表（B003 在14天内已转正）
            stmt.execute("INSERT INTO rrs_temp_security_code VALUES "
                    + "(1, 'TMP003.SH', 'B003.SH', 'updated', '2026-12-20 10:00:00', 0),"
                    + "(2, 'TMP005.SH', 'B005.SH', 'updated', '2026-11-01 10:00:00', 0)");
            // CRMW 在池表（CRMW01 两条，最新一条 audit_time 更晚；CRMW02 超期）
            stmt.execute("INSERT INTO ip_pool_status_crmw VALUES "
                    + "(1, 1, 'CRMW01.IB', '凭证1旧', 101, '20', '2026-12-18 08:00:00', '2026-12-18 09:00:00', '2026-12-18 09:00:00', 0),"
                    + "(2, 1, 'CRMW01.IB', '凭证1新', 102, '20', '2026-12-22 10:00:00', '2026-12-22 10:00:00', '2026-12-22 10:00:00', 0),"
                    + "(3, 1, 'CRMW02.IB', '凭证2', 103, '20', '2026-11-01 10:00:00', '2026-11-01 11:00:00', '2026-11-01 11:00:00', 0)");
        }
    }

    @After
    public void tearDown() throws Exception {
        if (sqlSession != null) {
            sqlSession.close();
        }
        if (connection != null) {
            connection.close();
        }
    }

    @Test
    public void incrementMainQueryShouldFilterAndOrderProperly() throws Exception {
        List<HsPoolExportRowDto> rows = mapper.queryIncrementMainRowList(
                Collections.singletonList(1L), null, null, true);
        assertThat(rows).hasSize(3);
        assertThat(rows.get(0).getAdjustLogId()).isEqualTo(1L);
        assertThat(rows.get(0).getOperationType()).isEqualTo("");
        assertThat(rows.get(1).getAdjustLogId()).isEqualTo(2L);
        assertThat(rows.get(1).getOperationType()).isEqualTo("删除");
        assertThat(rows.get(2).getAdjustLogId()).isEqualTo(6L);
        assertThat(rows.get(2).getSecurityCode()).isEqualTo("CRMW01.IB");
        assertThat(rows.get(2).getOperationType()).isEqualTo("删除");

        // 手动模式关闭 onlyUnexported 并限定时间区间
        SimpleDateFormat fmt = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss");
        Date start = fmt.parse("2026-12-23 00:00:00");
        Date end = fmt.parse("2026-12-24 10:00:00");
        List<HsPoolExportRowDto> manualRows = mapper.queryIncrementMainRowList(
                Collections.singletonList(1L), start, end, false);
        assertThat(manualRows).extracting(HsPoolExportRowDto::getAdjustLogId).containsExactly(3L, 1L);
    }

    @Test
    public void repeatQueriesAndExportFlagUpdateShouldWorkProperly() throws Exception {
        SimpleDateFormat fmt = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss");
        Date repeatStart = fmt.parse("2026-12-10 00:00:00");

        // 临时代码转正：只命中 B003 且取最新一条 id=8（含 audit_status=00）
        List<HsPoolExportRowDto> tempRows = mapper.queryIncrementTempChangedRowList(
                Collections.singletonList(1L), repeatStart);
        assertThat(tempRows).hasSize(1);
        assertThat(tempRows.get(0).getSecurityCode()).isEqualTo("B003.SH");
        assertThat(tempRows.get(0).getAdjustLogId()).isEqualTo(8L);
        assertThat(tempRows.get(0).getOperationType()).isEqualTo("");

        // 新发债上市：命中 B003 和未来上市 B004，排除老债 B005
        List<HsPoolExportRowDto> newBondRows = mapper.queryIncrementNewBondRowList(
                Collections.singletonList(1L), "20261210");
        assertThat(newBondRows).extracting(HsPoolExportRowDto::getSecurityCode)
                .containsExactly("B003.SH", "B004.SH");

        // CRMW 在池：命中 CRMW01 且按 submit_time 倒序正确选中 id=2（adjustLogId=102）
        List<HsPoolExportRowDto> crmwRows = mapper.queryIncrementCrmwLatestRowList(
                Collections.singletonList(1L), repeatStart);
        assertThat(crmwRows).hasSize(1);
        assertThat(crmwRows.get(0).getSecurityCode()).isEqualTo("CRMW01.IB");
        assertThat(crmwRows.get(0).getAdjustLogId()).isEqualTo(102L);
        assertThat(crmwRows.get(0).getSecurityShortName()).isEqualTo("凭证1");

        // 批量回填 export_flag=1 后，主查询不再返回 1、2、6
        int updated = mapper.updateAdjustLogExportFlag(Arrays.asList(1L, 2L, 6L));
        assertThat(updated).isEqualTo(3);
        List<HsPoolExportRowDto> afterUpdate = mapper.queryIncrementMainRowList(
                Collections.singletonList(1L), null, null, true);
        assertThat(afterUpdate).isEmpty();
    }
}
