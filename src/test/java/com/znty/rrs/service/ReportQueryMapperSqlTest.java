package com.znty.rrs.service;

import com.github.pagehelper.PageInterceptor;
import com.znty.rrs.common.PageResult;
import com.znty.rrs.entity.mymatters.BusinessDomainDto;
import com.znty.rrs.entity.reportquery.ReportQueryDownloadReq;
import com.znty.rrs.entity.reportquery.ReportQueryReq;
import com.znty.rrs.entity.reportquery.ReportQueryRowDto;
import com.znty.rrs.exception.BizException;
import com.znty.rrs.mapper.BusinessPermissionMapper;
import com.znty.rrs.mapper.ReportQueryMapper;
import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.datasource.unpooled.UnpooledDataSource;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSession;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.junit.After;
import org.junit.Assume;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.util.StreamUtils;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Properties;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.zip.ZipInputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 使用真实 SQL 验证研报分页、附件范围与下载内容
 */
public class ReportQueryMapperSqlTest {

    /** 附件临时目录 */
    @Rule
    public TemporaryFolder storage = new TemporaryFolder();

    /** 内存数据库 */
    private JdbcTemplate jdbc;

    /** 真实 Mapper 会话 */
    private SqlSession session;

    /** 使用真实 Mapper 和附件目录的研报查询服务 */
    private ReportQueryService service;

    /** 在内存库加载实际建表语句和 Mapper，并准备研报及附件样例 */
    @Before
    public void setUp() throws Exception {
        Assume.assumeTrue("H2 2.3 需要 Java 11 以上", !System.getProperty("java.specification.version").startsWith("1."));
        UnpooledDataSource source = new UnpooledDataSource("org.h2.Driver",
                "jdbc:h2:mem:report_query_" + System.nanoTime() + ";MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", "");
        jdbc = new JdbcTemplate(source);
        String ddl = new String(Files.readAllBytes(Paths.get("sql", "rrs_sys_attachment_schema.sql")), StandardCharsets.UTF_8);
        Matcher matcher = Pattern.compile("(?is)CREATE TABLE.*?;").matcher(ddl);
        while (matcher.find()) {
            jdbc.execute(matcher.group().replaceAll("(?is)\\)\\s*ENGINE\\s*=.*", ")"));
        }

        Configuration config = new Configuration(new Environment("test", new JdbcTransactionFactory(), source));
        config.setMapUnderscoreToCamelCase(true);
        PageInterceptor paging = new PageInterceptor();
        Properties properties = new Properties();
        properties.setProperty("helperDialect", "mysql");
        paging.setProperties(properties);
        config.addInterceptor(paging);
        String resource = "mapper/ReportQueryMapper.xml";
        try (InputStream stream = getClass().getClassLoader().getResourceAsStream(resource)) {
            new XMLMapperBuilder(stream, config, resource, config.getSqlFragments()).parse();
        }
        session = new SqlSessionFactoryBuilder().build(config).openSession(true);

        SysAttachmentService attachments = new SysAttachmentService();
        ReflectionTestUtils.setField(attachments, "storagePath", storage.getRoot().getAbsolutePath());
        BusinessPermissionMapper businessPermissionMapper = mock(BusinessPermissionMapper.class);
        when(businessPermissionMapper.queryBusinessDomainList(1L)).thenReturn(domains("bond", "fund", "stock"));
        when(businessPermissionMapper.queryBusinessDomainList(2L)).thenReturn(domains("bond"));
        when(businessPermissionMapper.queryBusinessDomainList(3L)).thenReturn(domains("fund"));
        when(businessPermissionMapper.queryBusinessDomainList(4L)).thenReturn(domains("stock"));
        when(businessPermissionMapper.queryBusinessDomainList(5L)).thenReturn(Collections.emptyList());
        when(businessPermissionMapper.queryBusinessDomainList(6L)).thenReturn(domains("bond", "fund"));

        service = new ReportQueryService();
        ReflectionTestUtils.setField(service, "reportQueryMapper", session.getMapper(ReportQueryMapper.class));
        ReflectionTestUtils.setField(service, "businessPermissionMapper", businessPermissionMapper);
        ReflectionTestUtils.setField(service, "sysAttachmentService", attachments);

        jdbc.update("INSERT INTO rrs_report_in (id,report_title,author_name,report_type,security_type,"
                + "security_code,company_code,is_deleted,crte_time) VALUES "
                + "(20,'债券信评研报','张明远','bond_in_report','bond','108008901.IB','c10008',0,'2026-05-31 23:59:59'),"
                + "(21,'债券存量研报','李思涵','bond_in_report','bond','108008901.IB','c10008',0,'2026-05-30 09:00:00'),"
                + "(22,'基金研报','张明远','fund_in_report','fund','000001','c10009',0,'2026-06-01 09:00:00'),"
                + "(23,'已删除研报','张明远','bond_in_report','bond','108008901.IB','c10008',1,'2026-05-31 09:00:00'),"
                + "(24,'其他研报','李思涵','other_report','other','000002','c10010',0,'2026-06-02 09:00:00'),"
                + "(25,'另一主体研报','李思涵','fund_in_report','fund','000003','c20001',0,'2026-06-03 09:00:00'),"
                + "(26,'发行主体研报','张明远','bond_in_report','company',NULL,'c30001',0,'2026-06-04 09:00:00'),"
                + "(27,'股票深度研报','李思涵','stock_in_report','stock','600000.SH','c40001',0,'2026-06-05 09:00:00')");
        jdbc.update("INSERT INTO sys_attachment (id,table_name,main_id,attachment_category,original_file_name,file_name,is_deleted) VALUES "
                + "(1,'rrs_report_in',20,'report_in','信评.pdf','one.pdf',0),"
                + "(2,'rrs_report_in',20,'report_in',?,'two.pdf',0),"
                + "(3,'rrs_report_in',21,'report_in','已删.pdf','removed.pdf',1),"
                + "(4,'rrs_report_out',20,'report_out','外部.pdf','outside.pdf',0),"
                + "(5,'rrs_report_in',20,'material_hand','其他材料.pdf','material.pdf',0),"
                + "(6,'rrs_report_in',23,'report_in','已删除报告.pdf','deleted-report.pdf',0),"
                + "(7,'ip_adjust_log',20,'material_hand','调库材料.pdf','adjust-material.pdf',0),"
                + "(8,'rrs_report_in',22,'report_in','基金.pdf','fund.pdf',0)", "旧目录\\信评.pdf");
    }

    /** 构造业务域列表 */
    private List<BusinessDomainDto> domains(String... codes) {
        return Arrays.stream(codes).map(code -> {
            BusinessDomainDto dto = new BusinessDomainDto();
            dto.setBusinessDomain(code);
            return dto;
        }).collect(Collectors.toList());
    }

    /** 关闭测试会话并释放内存库 */
    @After
    public void tearDown() {
        if (session != null) session.close();
        if (jdbc != null) jdbc.execute("SET DB_CLOSE_DELAY 0");
    }

    /** 验证附件按行分页，无有效附件的报告仍显示一行 */
    @Test
    public void shouldPageByAttachmentAndKeepReportsWithoutAnActiveFile() {
        ReportQueryReq allReq = new ReportQueryReq();
        allReq.setCurrentUserId("1");
        assertThat(service.queryReportPage(allReq).getTotal()).isEqualTo(9);

        ReportQueryReq req = new ReportQueryReq();
        req.setCurrentUserId("1");
        req.setReportTitle("债券");
        req.setSecurityCode("1080089");
        req.setReportTypes(Collections.singletonList("bond_in_report"));
        req.setCrteTimeStart("2026-05-30");
        req.setCrteTimeEnd("2026-05-31");
        req.setPageSize(1);
        PageResult<ReportQueryRowDto> page = service.queryReportPage(req);
        assertThat(page.getTotal()).isEqualTo(4);
        assertThat(page.getRecords()).extracting(ReportQueryRowDto::getReportId).containsExactly(20L);
        assertThat(page.getRecords()).extracting(ReportQueryRowDto::getAttachmentId).containsExactly(1L);

        req.setPageIndex(2);
        assertThat(service.queryReportPage(req).getRecords())
                .extracting(ReportQueryRowDto::getAttachmentId).containsExactly(2L);

        req.setPageIndex(3);
        assertThat(service.queryReportPage(req).getRecords())
                .extracting(ReportQueryRowDto::getAttachmentId).containsExactly(5L);

        req.setPageIndex(4);
        ReportQueryRowDto withoutFile = service.queryReportPage(req).getRecords().get(0);
        assertThat(withoutFile.getReportId()).isEqualTo(21L);
        assertThat(withoutFile.getAttachmentId()).isNull();
    }

    /** 验证主体编码按前缀匹配，报告类型匹配所选类型中的任一个 */
    @Test
    public void shouldFilterByCompanyPrefixAndAnySelectedReportType() {
        ReportQueryReq req = new ReportQueryReq();
        req.setCurrentUserId("1");
        req.setCompanyCode("c100");
        req.setReportTypes(Arrays.asList("bond_in_report", "fund_in_report"));
        assertThat(service.queryReportPage(req).getRecords())
                .extracting(ReportQueryRowDto::getReportId).containsExactly(22L, 20L, 20L, 20L, 21L);

        req.setReportTypes(Collections.emptyList());
        assertThat(service.queryReportPage(req).getRecords())
                .extracting(ReportQueryRowDto::getReportId).containsExactly(24L, 22L, 20L, 20L, 20L, 21L);
    }

    /** 验证作者包含查询与证券大类精确筛选同时生效 */
    @Test
    public void shouldFilterByAuthorSubstringAndSecurityType() {
        ReportQueryReq req = new ReportQueryReq();
        req.setCurrentUserId("1");
        req.setAuthorName("明远");
        req.setSecurityType("bond");
        assertThat(service.queryReportPage(req).getRecords())
                .extracting(ReportQueryRowDto::getReportId).containsExactly(20L, 20L, 20L);

        req.setSecurityType("fund");
        assertThat(service.queryReportPage(req).getRecords())
                .extracting(ReportQueryRowDto::getReportId).containsExactly(22L);
    }

    /** 验证按业务域权限隔离可见研报范围，无权限用户返回空结果 */
    @Test
    public void shouldRestrictVisibleReportsByUserBusinessDomains() {
        ReportQueryReq bondReq = new ReportQueryReq();
        bondReq.setCurrentUserId("2");
        assertThat(service.queryReportPage(bondReq).getRecords())
                .extracting(ReportQueryRowDto::getReportId)
                .containsExactly(26L, 24L, 20L, 20L, 20L, 21L);

        ReportQueryReq fundReq = new ReportQueryReq();
        fundReq.setCurrentUserId("3");
        assertThat(service.queryReportPage(fundReq).getRecords())
                .extracting(ReportQueryRowDto::getReportId)
                .containsExactly(25L, 24L, 22L);

        ReportQueryReq stockReq = new ReportQueryReq();
        stockReq.setCurrentUserId("4");
        assertThat(service.queryReportPage(stockReq).getRecords())
                .extracting(ReportQueryRowDto::getReportId)
                .containsExactly(27L, 24L);

        ReportQueryReq multiReq = new ReportQueryReq();
        multiReq.setCurrentUserId("6");
        assertThat(service.queryReportPage(multiReq).getRecords())
                .extracting(ReportQueryRowDto::getReportId)
                .containsExactly(26L, 25L, 24L, 22L, 20L, 20L, 20L, 21L);

        ReportQueryReq noPermReq = new ReportQueryReq();
        noPermReq.setCurrentUserId("5");
        PageResult<ReportQueryRowDto> empty = service.queryReportPage(noPermReq);
        assertThat(empty.getTotal()).isEqualTo(0);
        assertThat(empty.getRecords()).isEmpty();

        ReportQueryReq invalidUserReq = new ReportQueryReq();
        invalidUserReq.setCurrentUserId("");
        assertThatThrownBy(() -> service.queryReportPage(invalidUserReq))
                .isInstanceOf(BizException.class).hasMessage("当前用户 ID 无效");
    }

    /** 验证单个附件返回原文件，多选打包时保留同名文件和手工附件 */
    @Test
    public void shouldReturnOriginalFileOrZipWithBothSameNamedFiles() throws Exception {
        Path root = storage.getRoot().toPath();
        byte[] first = {1, 2, 3};
        byte[] second = {4, 5, 6};
        byte[] manual = {7, 8, 9};
        Files.write(root.resolve("one.pdf"), first);
        Files.write(root.resolve("two.pdf"), second);
        Files.write(root.resolve("material.pdf"), manual);

        ReportQueryDownloadReq req = new ReportQueryDownloadReq();
        req.setCurrentUserId("1");
        req.setAttachmentIds(Arrays.asList(1L, 1L));
        assertThat(service.downloadAttachments(req)).isEqualTo(first);

        req.setAttachmentIds(Collections.singletonList(5L));
        assertThat(service.downloadAttachments(req)).isEqualTo(manual);

        req.setAttachmentIds(Arrays.asList(1L, 2L, 5L));
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(service.downloadAttachments(req)))) {
            assertThat(zip.getNextEntry().getName()).isEqualTo("信评.pdf");
            assertThat(StreamUtils.copyToByteArray(zip)).isEqualTo(first);
            assertThat(zip.getNextEntry().getName()).isEqualTo("信评 (2).pdf");
            assertThat(StreamUtils.copyToByteArray(zip)).isEqualTo(second);
            assertThat(zip.getNextEntry().getName()).isEqualTo("其他材料.pdf");
            assertThat(StreamUtils.copyToByteArray(zip)).isEqualTo(manual);
            assertThat(zip.getNextEntry()).isNull();
        }
    }

    /** 验证无效、已删除、不属于内部研报或越权的附件无法下载 */
    @Test
    public void shouldRejectUnavailableOrUnrelatedFiles() {
        ReportQueryDownloadReq req = new ReportQueryDownloadReq();
        req.setCurrentUserId("1");
        req.setAttachmentIds(Collections.emptyList());
        assertThatThrownBy(() -> service.downloadAttachments(req))
                .isInstanceOf(BizException.class).hasMessageContaining("请选择有效的研报附件");

        for (long invalidId : new long[]{3, 4, 6, 7, 999}) {
            req.setAttachmentIds(Arrays.asList(1L, invalidId));
            assertThatThrownBy(() -> service.downloadAttachments(req))
                    .isInstanceOf(BizException.class).hasMessageContaining("已失效");
        }

        // 仅拥有债券业务域的用户无法下载基金研报附件
        ReportQueryDownloadReq crossDomainReq = new ReportQueryDownloadReq();
        crossDomainReq.setCurrentUserId("2");
        crossDomainReq.setAttachmentIds(Collections.singletonList(8L));
        assertThatThrownBy(() -> service.downloadAttachments(crossDomainReq))
                .isInstanceOf(BizException.class).hasMessageContaining("无权访问");

        // 无业务域权限的用户无法下载任何附件
        ReportQueryDownloadReq noPermReq = new ReportQueryDownloadReq();
        noPermReq.setCurrentUserId("5");
        noPermReq.setAttachmentIds(Collections.singletonList(1L));
        assertThatThrownBy(() -> service.downloadAttachments(noPermReq))
                .isInstanceOf(BizException.class).hasMessageContaining("无权下载");
    }

    /** 验证单个和批量下载都能提示缺失附件的报告标题、文件名和 ID */
    @Test
    public void shouldIdentifyTheMissingAttachmentInSingleAndBatchDownloads() throws Exception {
        ReportQueryDownloadReq req = new ReportQueryDownloadReq();
        req.setCurrentUserId("1");
        req.setAttachmentIds(Collections.singletonList(1L));
        assertThatThrownBy(() -> service.downloadAttachments(req))
                .isInstanceOf(BizException.class)
                .hasMessage("附件文件不存在，报告标题：债券信评研报，附件名称：信评.pdf，附件 ID：1");

        Files.write(storage.getRoot().toPath().resolve("one.pdf"), new byte[]{1, 2, 3});
        req.setAttachmentIds(Arrays.asList(1L, 5L));
        assertThatThrownBy(() -> service.downloadAttachments(req))
                .isInstanceOf(BizException.class)
                .hasMessage("附件文件不存在，报告标题：债券信评研报，附件名称：其他材料.pdf，附件 ID：5");
    }
}
