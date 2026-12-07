package com.znty.rrs.controller;

import com.znty.rrs.common.PageResult;
import com.znty.rrs.entity.report.ReportDto;
import com.znty.rrs.entity.report.ReportReq;
import com.znty.rrs.entity.sysattachment.SysAttachmentDto;
import com.znty.rrs.service.ReportService;
import org.junit.Before;
import org.junit.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.Arrays;
import java.util.Collections;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 报告库查询接口测试
 */
public class ReportApiTest extends ControllerApiTestSupport {

    /** 接口测试客户端 */
    private MockMvc mockMvc;

    /** 报告库查询服务 */
    private ReportService reportService;

    /** 初始化测试环境 */
    @Before
    public void setUp() {
        reportService = mock(ReportService.class);
        when(reportService.queryInReportPage(any(ReportReq.class)))
                .thenReturn(new PageResult<ReportDto>(Collections.<ReportDto>emptyList(), 0, 1, 20));
        when(reportService.queryOutReportPage(any(ReportReq.class)))
                .thenReturn(new PageResult<ReportDto>(Collections.<ReportDto>emptyList(), 0, 1, 20));
        ReportController controller = new ReportController();
        ReflectionTestUtils.setField(controller, "reportService", reportService);
        mockMvc = MockMvcBuilders.standaloneSetup(controller).build();
    }

    /** 验证内部报告分页查询接口可用 */
    @Test
    public void shouldSupportInternalReportQuery() throws Exception {
        assertPostSuccess(mockMvc, "/api/v1/reports/queryInReportPage", "{}");
    }

    /** 验证外部报告分页查询接口可用 */
    @Test
    public void shouldSupportExternalReportQuery() throws Exception {
        assertPostSuccess(mockMvc, "/api/v1/reports/queryOutReportPage", "{}");
    }

    /** 报告详情接口完整返回两个附件并传递明确身份。 */
    @Test
    public void shouldQueryReportDetailWithAllAttachments() throws Exception {
        ReportDto report = new ReportDto();
        report.setId(20L);
        SysAttachmentDto first = new SysAttachmentDto();
        first.setId(1L);
        SysAttachmentDto second = new SysAttachmentDto();
        second.setId(2L);
        report.setAttachments(Arrays.asList(first, second));
        when(reportService.queryReportDetail(any(ReportReq.class))).thenReturn(report);
        postJson(mockMvc, "/api/v1/reports/queryReportDetail", "{\"reportId\":20,\"source\":\"external\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.attachments.length()").value(2));
        ArgumentCaptor<ReportReq> captor = ArgumentCaptor.forClass(ReportReq.class);
        verify(reportService).queryReportDetail(captor.capture());
        assertThat(captor.getValue().getReportId()).isEqualTo(20L);
        assertThat(captor.getValue().getSource()).isEqualTo("external");
    }

    /** 验证筛选条件可以传递到服务层 */
    @Test
    public void shouldPassReportFiltersToService() throws Exception {
        assertPostSuccess(mockMvc, "/api/v1/reports/queryInReportPage",
                "{\"currentUserId\":\"2\",\"reportTitle\":\"入库\",\"securityCode\":\"1020\",\"reportType\":\"bond_in_report\",\"crteTimeStart\":\"2026-05-01\",\"crteTimeEnd\":\"2026-06-01\"}");

        ArgumentCaptor<ReportReq> captor = ArgumentCaptor.forClass(ReportReq.class);
        verify(reportService).queryInReportPage(captor.capture());
        ReportReq req = captor.getValue();
        assertThat(req.getCurrentUserId()).isEqualTo("2");
        assertThat(req.getReportTitle()).isEqualTo("入库");
        assertThat(req.getSecurityCode()).isEqualTo("1020");
        assertThat(req.getReportType()).isEqualTo("bond_in_report");
        assertThat(req.getCrteTimeStart()).isEqualTo("2026-05-01");
        assertThat(req.getCrteTimeEnd()).isEqualTo("2026-06-01");
    }

    /** 验证外部报告筛选条件可以传递到服务层 */
    @Test
    public void shouldPassOutReportFiltersToService() throws Exception {
        assertPostSuccess(mockMvc, "/api/v1/reports/queryOutReportPage",
                "{\"currentUserId\":\"3\",\"reportTitle\":\"出库\",\"securityCode\":\"601318\",\"reportType\":\"stock_out_report\",\"crteTimeStart\":\"2026-06-01\",\"crteTimeEnd\":\"2026-06-30\"}");

        ArgumentCaptor<ReportReq> captor = ArgumentCaptor.forClass(ReportReq.class);
        verify(reportService).queryOutReportPage(captor.capture());
        ReportReq req = captor.getValue();
        assertThat(req.getCurrentUserId()).isEqualTo("3");
        assertThat(req.getReportTitle()).isEqualTo("出库");
        assertThat(req.getSecurityCode()).isEqualTo("601318");
        assertThat(req.getReportType()).isEqualTo("stock_out_report");
        assertThat(req.getCrteTimeStart()).isEqualTo("2026-06-01");
        assertThat(req.getCrteTimeEnd()).isEqualTo("2026-06-30");
    }

    /** 验证报告分页接口返回附件列表 */
    @Test
    public void shouldReturnReportAttachments() throws Exception {
        ReportDto report = new ReportDto();
        report.setId(1L);
        SysAttachmentDto attachment = new SysAttachmentDto();
        attachment.setId(10L);
        attachment.setMainId(1L);
        attachment.setOriginalFileName("报告附件.pdf");
        report.setAttachments(Arrays.asList(attachment));
        when(reportService.queryInReportPage(any(ReportReq.class)))
                .thenReturn(new PageResult<ReportDto>(Arrays.asList(report), 1, 1, 20));

        postJson(mockMvc, "/api/v1/reports/queryInReportPage", "{}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.records[0].attachments[0].mainId").value(1))
                .andExpect(jsonPath("$.data.records[0].attachments[0].originalFileName").value("报告附件.pdf"));
    }
}
