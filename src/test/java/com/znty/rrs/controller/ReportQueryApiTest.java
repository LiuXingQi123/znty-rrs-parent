package com.znty.rrs.controller;

import com.znty.rrs.common.PageResult;
import com.znty.rrs.entity.reportquery.ReportQueryDownloadReq;
import com.znty.rrs.entity.reportquery.ReportQueryReq;
import com.znty.rrs.entity.reportquery.ReportQueryRowDto;
import com.znty.rrs.service.ReportQueryService;
import org.junit.Before;
import org.junit.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.Collections;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 研报查询接口测试
 */
public class ReportQueryApiTest extends ControllerApiTestSupport {

    /** 接口测试客户端 */
    private MockMvc mockMvc;

    /** 研报查询服务 */
    private ReportQueryService service;

    /** 搭建接口测试环境，用替身服务验证请求和返回值 */
    @Before
    public void setUp() {
        service = mock(ReportQueryService.class);
        ReportQueryController controller = new ReportQueryController();
        ReflectionTestUtils.setField(controller, "reportQueryService", service);
        mockMvc = MockMvcBuilders.standaloneSetup(controller).build();
    }

    /** 验证筛选条件传给查询服务，接口返回报告 ID、附件 ID 和总行数 */
    @Test
    public void shouldReturnReportAndAttachmentIdsWithPageTotal() throws Exception {
        ReportQueryRowDto row = new ReportQueryRowDto();
        row.setReportId(20L);
        row.setAttachmentId(1L);
        when(service.queryReportPage(any(ReportQueryReq.class)))
                .thenReturn(new PageResult<>(Collections.singletonList(row), 3, 1, 1));

        postJson(mockMvc, "/api/v1/reportQuery/queryReportPage",
                "{\"currentUserId\":\"1\",\"reportTitle\":\"研报\",\"authorName\":\"明远\",\"reportTypes\":[\"bond_in_report\",\"fund_in_report\"],"
                        + "\"securityType\":\"bond\",\"companyCode\":\"c100\",\"pageSize\":1}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.records[0].reportId").value(20))
                .andExpect(jsonPath("$.data.records[0].attachmentId").value(1))
                .andExpect(jsonPath("$.data.total").value(3));
        ArgumentCaptor<ReportQueryReq> req = ArgumentCaptor.forClass(ReportQueryReq.class);
        verify(service).queryReportPage(req.capture());
        assertThat(req.getValue().getCurrentUserId()).isEqualTo("1");
        assertThat(req.getValue().getReportTitle()).isEqualTo("研报");
        assertThat(req.getValue().getAuthorName()).isEqualTo("明远");
        assertThat(req.getValue().getReportTypes()).containsExactly("bond_in_report", "fund_in_report");
        assertThat(req.getValue().getSecurityType()).isEqualTo("bond");
        assertThat(req.getValue().getCompanyCode()).isEqualTo("c100");
        assertThat(req.getValue().getPageSize()).isEqualTo(1);
    }

    /** 验证下载接口接收当前用户和勾选的附件 ID，并以 Base64 返回文件内容 */
    @Test
    public void shouldDownloadSelectedAttachmentsAsBase64() throws Exception {
        when(service.downloadAttachments(any(ReportQueryDownloadReq.class))).thenReturn(new byte[]{1, 2, 3});

        postJson(mockMvc, "/api/v1/reportQuery/downloadAttachments", "{\"currentUserId\":\"1\",\"attachmentIds\":[1,2]}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data").value("AQID"));
        ArgumentCaptor<ReportQueryDownloadReq> req = ArgumentCaptor.forClass(ReportQueryDownloadReq.class);
        verify(service).downloadAttachments(req.capture());
        assertThat(req.getValue().getCurrentUserId()).isEqualTo("1");
        assertThat(req.getValue().getAttachmentIds()).containsExactly(1L, 2L);
    }
}
