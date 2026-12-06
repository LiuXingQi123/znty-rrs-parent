package com.znty.rrs.service;

import com.znty.rrs.common.PageResult;
import com.znty.rrs.entity.mymatters.BusinessDomainDto;
import com.znty.rrs.entity.reportquery.ReportQueryDownloadReq;
import com.znty.rrs.entity.reportquery.ReportQueryReq;
import com.znty.rrs.entity.reportquery.ReportQueryRowDto;
import com.znty.rrs.exception.BizException;
import com.znty.rrs.mapper.BusinessPermissionMapper;
import com.znty.rrs.mapper.ReportQueryMapper;
import org.junit.Before;
import org.junit.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 研报查询服务权限控制单元测试
 */
public class ReportQueryServiceTest {

    /** 研报查询 Mapper 替身 */
    private ReportQueryMapper reportQueryMapper;

    /** 业务权限 Mapper 替身 */
    private BusinessPermissionMapper businessPermissionMapper;

    /** 待测研报查询服务 */
    private ReportQueryService service;

    /** 初始化服务和依赖替身 */
    @Before
    public void setUp() {
        reportQueryMapper = mock(ReportQueryMapper.class);
        businessPermissionMapper = mock(BusinessPermissionMapper.class);
        service = new ReportQueryService();
        ReflectionTestUtils.setField(service, "reportQueryMapper", reportQueryMapper);
        ReflectionTestUtils.setField(service, "businessPermissionMapper", businessPermissionMapper);
        ReflectionTestUtils.setField(service, "sysAttachmentService", mock(SysAttachmentService.class));
    }

    /** 构造业务域列表 */
    private List<BusinessDomainDto> domains(String... codes) {
        return Arrays.stream(codes).map(code -> {
            BusinessDomainDto dto = new BusinessDomainDto();
            dto.setBusinessDomain(code);
            return dto;
        }).collect(Collectors.toList());
    }

    /** 验证 bond/fund/stock 业务域正确映射为允许访问的证券类型 */
    @Test
    @SuppressWarnings("unchecked")
    public void shouldMapBusinessDomainsToAllowedSecurityTypes() {
        when(businessPermissionMapper.queryBusinessDomainList(2L)).thenReturn(domains("bond"));
        when(businessPermissionMapper.queryBusinessDomainList(3L)).thenReturn(domains("fund"));
        when(businessPermissionMapper.queryBusinessDomainList(4L)).thenReturn(domains("stock"));
        when(businessPermissionMapper.queryBusinessDomainList(6L)).thenReturn(domains("bond", "fund"));
        when(reportQueryMapper.queryReportPage(any(ReportQueryReq.class), anyList())).thenReturn(Collections.emptyList());

        ReportQueryReq bondReq = new ReportQueryReq();
        bondReq.setCurrentUserId("2");
        service.queryReportPage(bondReq);
        ArgumentCaptor<List<String>> bondCaptor = ArgumentCaptor.forClass(List.class);
        verify(reportQueryMapper).queryReportPage(eq(bondReq), bondCaptor.capture());
        assertThat(bondCaptor.getValue()).containsExactly("bond", "company", "other");

        ReportQueryReq fundReq = new ReportQueryReq();
        fundReq.setCurrentUserId("3");
        service.queryReportPage(fundReq);
        ArgumentCaptor<List<String>> fundCaptor = ArgumentCaptor.forClass(List.class);
        verify(reportQueryMapper).queryReportPage(eq(fundReq), fundCaptor.capture());
        assertThat(fundCaptor.getValue()).containsExactly("fund", "other");

        ReportQueryReq stockReq = new ReportQueryReq();
        stockReq.setCurrentUserId("4");
        service.queryReportPage(stockReq);
        ArgumentCaptor<List<String>> stockCaptor = ArgumentCaptor.forClass(List.class);
        verify(reportQueryMapper).queryReportPage(eq(stockReq), stockCaptor.capture());
        assertThat(stockCaptor.getValue()).containsExactly("stock", "other");

        ReportQueryReq multiReq = new ReportQueryReq();
        multiReq.setCurrentUserId("6");
        service.queryReportPage(multiReq);
        ArgumentCaptor<List<String>> multiCaptor = ArgumentCaptor.forClass(List.class);
        verify(reportQueryMapper).queryReportPage(eq(multiReq), multiCaptor.capture());
        assertThat(multiCaptor.getValue()).containsExactly("bond", "company", "other", "fund");
    }

    /** 验证无业务域权限时直接返回空页且拒绝下载，无效用户 ID 时抛异常 */
    @Test
    public void shouldReturnEmptyOrRejectWhenNoDomainPermissionOrInvalidUser() {
        when(businessPermissionMapper.queryBusinessDomainList(5L)).thenReturn(Collections.emptyList());

        ReportQueryReq noPermReq = new ReportQueryReq();
        noPermReq.setCurrentUserId("5");
        PageResult<ReportQueryRowDto> result = service.queryReportPage(noPermReq);
        assertThat(result.getTotal()).isEqualTo(0L);
        assertThat(result.getRecords()).isEmpty();
        verify(reportQueryMapper, never()).queryReportPage(any(ReportQueryReq.class), anyList());

        ReportQueryDownloadReq noPermDownload = new ReportQueryDownloadReq();
        noPermDownload.setCurrentUserId("5");
        noPermDownload.setAttachmentIds(Collections.singletonList(1L));
        assertThatThrownBy(() -> service.downloadAttachments(noPermDownload))
                .isInstanceOf(BizException.class).hasMessage("当前用户无权下载所选研报附件");

        ReportQueryReq invalidReq = new ReportQueryReq();
        invalidReq.setCurrentUserId("abc");
        assertThatThrownBy(() -> service.queryReportPage(invalidReq))
                .isInstanceOf(BizException.class).hasMessage("当前用户 ID 无效");
    }

    /** 验证下载附件时将允许的证券类型传给 Mapper，未全部命中时提示失效或无权访问 */
    @Test
    public void shouldPassAllowedSecurityTypesWhenDownloadingAttachments() {
        when(businessPermissionMapper.queryBusinessDomainList(2L)).thenReturn(domains("bond"));
        when(reportQueryMapper.queryReportAttachmentsByIds(
                eq(Collections.singletonList(8L)), eq(Arrays.asList("bond", "company", "other"))))
                .thenReturn(Collections.emptyList());

        ReportQueryDownloadReq req = new ReportQueryDownloadReq();
        req.setCurrentUserId("2");
        req.setAttachmentIds(Collections.singletonList(8L));
        assertThatThrownBy(() -> service.downloadAttachments(req))
                .isInstanceOf(BizException.class).hasMessageContaining("无权访问");
    }
}
