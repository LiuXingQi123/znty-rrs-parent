package com.znty.rrs.service;


import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.pagehelper.PageHelper;
import com.znty.rrs.entity.bo.FlowDefinitionBo;
import com.znty.rrs.entity.bo.InvestmentPoolBo;
import com.znty.rrs.entity.bo.SecurityInfoBo;
import com.znty.rrs.entity.bo.SysImpTmpBo;
import com.znty.rrs.entity.bo.SysImpTmpChkDetlBo;
import com.znty.rrs.entity.bo.SysImpTmpDetlBo;
import com.znty.rrs.entity.forbiddenpooladjust.ForbiddenPoolAdjustCheckReq;
import com.znty.rrs.entity.forbiddenpooladjust.ForbiddenPoolAdjustSubmitReq;
import com.znty.rrs.entity.forbiddenpooladjust.CompanyAdjustCheckContext;
import com.znty.rrs.entity.securitypoolexcelimport.SecurityPoolExcelImportDto;
import com.znty.rrs.entity.securitypoolexcelimport.SecurityPoolExcelImportItemDto;
import com.znty.rrs.entity.securitypoolexcelimport.PoolMemberDto;
import com.znty.rrs.entity.securitypoolexcelimport.CompanyImportMatchDto;
import com.znty.rrs.entity.securitypoolexcelimport.SecurityPoolExcelImportReq;
import com.znty.rrs.entity.securitypoolexcelimport.SecurityPoolExcelImportCheckItemDto;
import com.znty.rrs.entity.securitypoolexcelimport.SecurityPoolExcelImportItemPage;
import com.znty.rrs.entity.securitypoolexcelimport.SecurityPoolExcelImportItemPage.FilterCounts;
import com.znty.rrs.entity.securitypooladjust.AdjustCheckDto;
import com.znty.rrs.entity.securitypooladjust.AdjustCheckReq;
import com.znty.rrs.entity.securitypooladjust.BatchSecurityCheckData;
import com.znty.rrs.entity.securitypooladjust.AdjustSubmitDto;
import com.znty.rrs.entity.securitypooladjust.RelatedRatingCompanyDto;
import com.znty.rrs.entity.securitypooladjust.SelfSelectedRightsHolderDto;
import com.znty.rrs.entity.securitypooladjust.SecurityPoolAdjustSubmitReq;
import com.znty.rrs.exception.BizException;
import com.znty.rrs.mapper.BatchSecurityCheckMapper;
import com.znty.rrs.mapper.ExcelImportCheckSnapshotMapper;
import com.znty.rrs.mapper.FlowMapper;
import com.znty.rrs.mapper.InvestmentPoolMapper;
import com.znty.rrs.mapper.SecurityPoolAdjustMapper;
import com.znty.rrs.mapper.SecurityPoolExcelImportMapper;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.util.ReflectionTestUtils;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.HashMap;
import java.util.Date;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.anySet;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.times;

/**
 * 证券池 Excel 导入服务单元测试
 */
public class SecurityPoolExcelImportServiceTest {

    /** 清空入口独立于导入批次，证券、主体和配套项按单笔规则直通 */
    @Test
    public void clearPoolsShouldSubmitBothMemberTypesAndLinkedOutWithFixedFlow() {
        SecurityPoolExcelImportReq req = prepareClearRequest();
        PoolMemberDto company = clearMember("C1", "company");
        PoolMemberDto bond = clearMember("OLD.IB", "bond");
        when(importMapper.queryPoolMemberList(Collections.singletonList(16L))).thenReturn(Arrays.asList(company, bond));
        AdjustCheckDto companyCheck = clearCheckResult(company);
        AdjustCheckDto.CheckResultItem linked = clearCheckResult(company).getItems().get(0);
        linked.setTargetPoolId(17L);
        linked.setItemTag("linkage");
        linked.setAdjustGroupKey("COMP_16");
        companyCheck.getItems().get(0).setAdjustGroupKey("COMP_16");
        companyCheck.setItems(Arrays.asList(companyCheck.getItems().get(0), linked));
        when(forbiddenPoolAdjustService.checkCompanyAdjust(any(), any(CompanyAdjustCheckContext.class)))
                .thenReturn(companyCheck);
        when(batchSecurityCheckService.checkClearItem(any(), any())).thenReturn(clearCheckResult(bond));
        when(batchCompanyAdjustSubmitService.submit(anyList())).thenReturn(Collections.singletonList(101L));
        AdjustSubmitDto bondResult = new AdjustSubmitDto();
        bondResult.setLogIds(Collections.singletonList(102L));
        when(batchSecurityAdjustSubmitService.submit(anyList(), any(), eq(true)))
                .thenReturn(Collections.singletonList(bondResult));

        assertEquals(Arrays.asList(101L, 102L), service.clearPools(req));

        verify(importMapper).queryPoolMemberList(Collections.singletonList(16L));
        ArgumentCaptor<List<ForbiddenPoolAdjustSubmitReq>> companyRequests = ArgumentCaptor.forClass(List.class);
        verify(batchCompanyAdjustSubmitService).submit(companyRequests.capture());
        ForbiddenPoolAdjustSubmitReq submitted = companyRequests.getValue().get(0);
        assertEquals("清空目标池", submitted.getAdjustType());
        assertEquals(2, submitted.getItems().size());
        assertEquals("linkage", submitted.getItems().get(1).getItemTag());
        submitted.getItems().forEach(item -> {
            assertEquals("调出", item.getAdjustMode());
            assertEquals(Long.valueOf(112L), item.getFlowId());
            assertEquals("bond:no-approval", item.getFlowKey());
            assertEquals("normalOutbound", item.getFlowType());
        });
        ArgumentCaptor<List<SecurityPoolAdjustSubmitReq>> bondRequests = ArgumentCaptor.forClass(List.class);
        verify(batchSecurityAdjustSubmitService).submit(bondRequests.capture(), any(), eq(true));
        SecurityPoolAdjustSubmitReq.AdjustItem bondItem = bondRequests.getValue().get(0).getItems().get(0);
        assertEquals(Long.valueOf(112L), bondItem.getFlowId());
        assertEquals("bond:no-approval", bondItem.getFlowKey());
        assertEquals("normalOutbound", bondItem.getFlowType());
        verify(flowMapper).queryActiveFlowByKey("bond:no-approval");
    }

    /** 一项单笔出库失败时不提交其他成员 */
    @Test
    public void clearPoolsShouldBlockWholeSelectionOnRuleFailure() {
        SecurityPoolExcelImportReq req = prepareClearRequest();
        PoolMemberDto bond = clearMember("OLD.IB", "bond");
        when(importMapper.queryPoolMemberList(Collections.singletonList(16L))).thenReturn(Collections.singletonList(bond));
        AdjustCheckDto result = clearCheckResult(bond);
        result.getItems().get(0).setCanAdjust(false);
        result.getItems().get(0).setFailReasons(Collections.singletonList("目标投资池已锁定"));
        when(batchSecurityCheckService.checkClearItem(any(), any())).thenReturn(result);

        try {
            service.clearPools(req);
            fail("单笔出库规则阻断时应取消清空");
        } catch (BizException e) {
            assertTrue(e.getMessage().contains("观察池 / OLD.IB：目标投资池已锁定"));
        }
        verify(batchCompanyAdjustSubmitService, never()).submit(anyList());
        verify(batchSecurityAdjustSubmitService, never()).submit(anyList(), any(), eq(true));
    }

    /** 清空直通仍执行单笔出库的研究报告要求 */
    @Test
    public void clearPoolsShouldRequireReportUnlessHistoryExemptsMember() {
        SecurityPoolExcelImportReq req = prepareClearRequest();
        PoolMemberDto company = clearMember("C1", "company");
        when(importMapper.queryPoolMemberList(Collections.singletonList(16L))).thenReturn(Collections.singletonList(company));
        when(forbiddenPoolAdjustService.checkCompanyAdjust(any(), any(CompanyAdjustCheckContext.class)))
                .thenReturn(clearCheckResult(company));
        InvestmentPoolBo pool = investmentPoolMapper.queryPoolList().get(0);
        pool.setOutReportRestriction("internal");
        when(investmentPoolMapper.queryPoolByIdsList(Collections.singletonList(16L))).thenReturn(Collections.singletonList(pool));

        try {
            service.clearPools(req);
            fail("缺少必须报告时应取消清空");
        } catch (BizException e) {
            assertTrue(e.getMessage().contains("需提供调出研究报告"));
        }
        verify(batchCompanyAdjustSubmitService, never()).submit(anyList());

        when(importMapper.queryClearReportExemptCodes(Collections.singletonList("C1")))
                .thenReturn(Collections.singletonList("C1"));
        // 默认关闭6个月报告豁免开关时，仍拦截缺少调出报告的清空操作
        try {
            service.clearPools(req);
            fail("关闭6个月报告豁免开关时应取消清空");
        } catch (BizException e) {
            assertTrue(e.getMessage().contains("需提供调出研究报告"));
        }

        // 开启6个月报告豁免开关后，命中豁免允许清空
        ReflectionTestUtils.setField(service, "recentInboundReportExemptEnabled", true);
        when(batchCompanyAdjustSubmitService.submit(anyList())).thenReturn(Collections.singletonList(101L));
        assertEquals(Collections.singletonList(101L), service.clearPools(req));
    }

    /** 固定流程缺失或需要人工处理时，清空操作不写任何调库记录 */
    @Test
    public void clearPoolsShouldRequirePublishedDirectFlow() {
        SecurityPoolExcelImportReq req = prepareClearRequest();
        PoolMemberDto bond = clearMember("OLD.IB", "bond");
        when(importMapper.queryPoolMemberList(Collections.singletonList(16L))).thenReturn(Collections.singletonList(bond));
        when(batchSecurityCheckService.checkClearItem(any(), any())).thenReturn(clearCheckResult(bond));
        FlowDefinitionBo activeFlow = new FlowDefinitionBo();
        activeFlow.setId(112L);
        when(flowMapper.queryActiveFlowByKey("bond:no-approval")).thenReturn(null, activeFlow);
        when(securityPoolAdjustService.isDirectAdjustFlow(112L, "bond:no-approval")).thenReturn(false);

        for (int i = 0; i < 2; i++) {
            try {
                service.clearPools(req);
                fail("固定流程不可直通时应取消清空");
            } catch (BizException e) {
                assertTrue(e.getMessage().contains("需要已发布且可直通的「无需审核审批流程」"));
            }
        }
        verify(batchCompanyAdjustSubmitService, never()).submit(anyList());
        verify(batchSecurityAdjustSubmitService, never()).submit(anyList(), any(), eq(true));
    }

    private SecurityPoolExcelImportReq prepareClearRequest() {
        InvestmentPoolBo pool = new InvestmentPoolBo();
        pool.setId(16L);
        pool.setPoolName("观察池");
        pool.setPoolCategory("bond");
        pool.setStatus("enabled");
        pool.setVarietyCodes("[\"bond\",\"company\"]");
        when(investmentPoolMapper.queryPoolList()).thenReturn(Collections.singletonList(pool));
        SecurityPoolExcelImportReq req = new SecurityPoolExcelImportReq();
        req.setPoolIds(Collections.singletonList(16L));
        req.setCurrentUserId("1");
        return req;
    }

    private PoolMemberDto clearMember(String code, String type) {
        PoolMemberDto member = new PoolMemberDto();
        member.setTargetPoolId(16L);
        member.setSecurityCode(code);
        member.setSecurityShortName(code);
        member.setSecurityType(type);
        return member;
    }

    private AdjustCheckDto clearCheckResult(PoolMemberDto member) {
        AdjustCheckDto.CheckResultItem item = new AdjustCheckDto.CheckResultItem();
        item.setSecurityCode(member.getSecurityCode());
        item.setSecurityType(member.getSecurityType());
        item.setTargetPoolId(16L);
        item.setAdjustMode("调出");
        item.setItemTag("manual");
        item.setCanAdjust(true);
        AdjustCheckDto dto = new AdjustCheckDto();
        dto.setItems(Collections.singletonList(item));
        return dto;
    }

    private SecurityPoolExcelImportService service;
    private SecurityPoolExcelImportMapper importMapper;
    private InvestmentPoolMapper investmentPoolMapper;
    private FlowMapper flowMapper;
    private SecurityPoolAdjustService securityPoolAdjustService;
    private BatchSecurityAdjustSubmitService batchSecurityAdjustSubmitService;
    private BatchSecurityCheckService batchSecurityCheckService;
    private ForbiddenPoolAdjustService forbiddenPoolAdjustService;
    private BatchCompanyAdjustSubmitService batchCompanyAdjustSubmitService;
    private BatchCompanyAdjustCheckService batchCompanyAdjustCheckService;
    /** 模拟数据库按原条件返回的批量匹配结果 */
    private final Map<String, List<String>> companyMatches = new HashMap<>();

    @Before
    public void setUp() {
        service = AbsIdentityTestSupport.withIdentity(new SecurityPoolExcelImportService());
        importMapper = mock(SecurityPoolExcelImportMapper.class);
        investmentPoolMapper = mock(InvestmentPoolMapper.class);
        flowMapper = mock(FlowMapper.class);
        securityPoolAdjustService = mock(SecurityPoolAdjustService.class);
        FlowDefinitionBo clearFlow = new FlowDefinitionBo();
        clearFlow.setId(112L);
        when(flowMapper.queryActiveFlowByKey("bond:no-approval")).thenReturn(clearFlow);
        when(securityPoolAdjustService.isDirectAdjustFlow(112L, "bond:no-approval")).thenReturn(true);
        ReflectionTestUtils.setField(service, "flowMapper", flowMapper);
        ReflectionTestUtils.setField(service, "securityPoolAdjustService", securityPoolAdjustService);
        batchSecurityAdjustSubmitService = mock(BatchSecurityAdjustSubmitService.class);
        batchSecurityCheckService = mock(BatchSecurityCheckService.class);
        when(batchSecurityCheckService.loadExcelCheckData(anyList(), anyBoolean())).thenReturn(new BatchSecurityCheckData());
        when(batchSecurityCheckService.loadExcelRatingCandidates(anyList(), anyList())).thenReturn(new BatchSecurityCheckData());
        forbiddenPoolAdjustService = mock(ForbiddenPoolAdjustService.class);
        batchCompanyAdjustSubmitService = mock(BatchCompanyAdjustSubmitService.class);
        ReflectionTestUtils.setField(service, "batchCompanyAdjustSubmitService", batchCompanyAdjustSubmitService);
        ReflectionTestUtils.setField(service, "securityPoolExcelImportMapper", importMapper);
        ReflectionTestUtils.setField(service, "investmentPoolMapper", investmentPoolMapper);
        ReflectionTestUtils.setField(service, "batchSecurityCheckMapper", mock(BatchSecurityCheckMapper.class));
        ReflectionTestUtils.setField(service, "batchSecurityAdjustSubmitService", batchSecurityAdjustSubmitService);
        ReflectionTestUtils.setField(service, "batchSecurityCheckService", batchSecurityCheckService);
        ReflectionTestUtils.setField(service, "forbiddenPoolAdjustService", forbiddenPoolAdjustService);
        batchCompanyAdjustCheckService = mock(BatchCompanyAdjustCheckService.class);
        ReflectionTestUtils.setField(service, "batchCompanyAdjustCheckService", batchCompanyAdjustCheckService);
        when(batchCompanyAdjustCheckService.load(anyMap(), anySet(), anyBoolean())).thenAnswer(invocation ->
                new CompanyAdjustCheckContext(invocation.getArgument(0), Collections.emptyList(), Collections.emptyList()));
        when(batchCompanyAdjustCheckService.loadClear(anyList(), anySet())).thenReturn(
                new CompanyAdjustCheckContext(Collections.emptyMap(), Collections.emptyList(), Collections.emptyList()));
        when(importMapper.queryCompanyMatchList(anyInt(), anyList())).thenAnswer(invocation -> {
            int type = invocation.getArgument(0);
            List<String> values = invocation.getArgument(1);
            List<CompanyImportMatchDto> result = new ArrayList<>();
            for (String value : values) {
                for (String code : companyMatches.getOrDefault(type + "|" + value, Collections.emptyList())) {
                    CompanyImportMatchDto match = new CompanyImportMatchDto();
                    match.setLookupValue(value);
                    match.setCompanyCode(code);
                    match.setCompanyFullName("主体" + code + "有限公司");
                    match.setCompanyShortName("主体" + code);
                    result.add(match);
                }
            }
            return result;
        });
        companyMatches.put(1 + "|" + "C001", Collections.singletonList("C001"));
        companyMatches.put(1 + "|" + "C002", Collections.singletonList("C002"));
    }

    /** Mock Mapper 不消费 PageHelper 上下文，测试后主动清理。 */
    @After
    public void tearDown() {
        PageHelper.clearPage();
    }

    /** 主体明细按命中状态分页，整批摘要独立于关键字和选择的状态 */
    @Test
    public void companyItemPageShouldKeepBothCountsAndSkipOutOfRangeRows() {
        SysImpTmpBo batch = new SysImpTmpBo();
        batch.setImpId("C-PAGE");
        batch.setBizType("company_pool_excel");
        batch.setTotalCount(12);
        batch.setPassCount(7);
        batch.setFailCount(3);
        batch.setChkRslt("2");
        batch.setResultJson("{}");
        when(importMapper.queryBatchByImpId("C-PAGE")).thenReturn(batch);
        FilterCounts matched = new FilterCounts(4, 2, 1);
        when(importMapper.queryItemFilterCounts("C-PAGE", "C1", null)).thenReturn(matched);
        SecurityPoolExcelImportReq req = new SecurityPoolExcelImportReq();
        req.setImpId("C-PAGE");
        req.setKeyword(" C1 ");
        req.setPageIndex(2);
        req.setPageSize(1);
        req.setChkRslt("1");
        SecurityPoolExcelImportDto task = service.queryTask(req);
        SecurityPoolExcelImportItemPage page = (SecurityPoolExcelImportItemPage) task.getItems();
        assertEquals(new FilterCounts(12, 7, 3), page.getBatchCounts());
        assertEquals(matched, page.getFilterCounts());
        assertEquals(2L, page.getTotal());
        assertEquals(2, page.getPageIndex());
        assertEquals(Integer.valueOf(2), task.getPendingCount());
        verify(importMapper).queryItemPage("C-PAGE", "1", "C1", null);
        verify(importMapper).queryItemFilterCounts("C-PAGE", "C1", null);
        assertFalse(PageHelper.getLocalPage().isCount());
        PageHelper.clearPage();

        req.setChkRslt("2");
        SecurityPoolExcelImportItemPage empty = (SecurityPoolExcelImportItemPage) service.queryItemPage(req);
        assertEquals(1L, empty.getTotal());
        assertEquals(2, empty.getPageIndex());
        assertTrue(empty.getRecords().isEmpty());
        verify(importMapper, never()).queryItemPage("C-PAGE", "2", "C1", null);

        req.setKeyword(" ");
        req.setChkRslt("0");
        SecurityPoolExcelImportItemPage pending = (SecurityPoolExcelImportItemPage) service.queryItemPage(req);
        assertEquals(2L, pending.getTotal());
        assertEquals(pending.getBatchCounts(), pending.getFilterCounts());
        verify(importMapper, times(2)).queryItemFilterCounts(anyString(), any(), any());
    }

    /** 修改债券担保人后原来的通过和失败都清零，保留代码搜索范围内的待校验数量 */
    @Test
    public void editingGuarantorShouldResetCountsAndKeepCodeSearch() {
        SysImpTmpBo batch = new SysImpTmpBo();
        batch.setImpId("B-PAGE");
        batch.setBizType("security_pool_excel");
        batch.setTotalCount(5);
        batch.setPassCount(3);
        batch.setFailCount(2);
        when(importMapper.queryBatchByImpId("B-PAGE")).thenReturn(batch);
        SysImpTmpDetlBo row = new SysImpTmpDetlBo();
        row.setId(11L);
        row.setFld001("B001.IB");
        when(importMapper.queryItemById("B-PAGE", 11L)).thenReturn(row);
        when(importMapper.editRatingCompany(row)).thenReturn(1);
        row.setChkRslt("2");
        row.setChkDscr("旧失败原因");
        when(importMapper.queryItemFilterCounts("B-PAGE", "B00", null)).thenReturn(new FilterCounts(2, 1, 1));
        when(importMapper.queryItemPage("B-PAGE", null, "B00", null)).thenReturn(Collections.singletonList(row));
        BatchSecurityCheckData data = new BatchSecurityCheckData();
        SecurityInfoBo bond = new SecurityInfoBo();
        bond.setWindCode("B001.IB");
        bond.setGuarantFlag(1);
        data.securities.put("B001.IB", bond);
        data.ratingCompanies.put("B001.IB", buildRelatedCompanies("G1", "G2"));
        when(batchSecurityCheckService.loadExcelRatingCandidates(anyList(), anyList())).thenReturn(data);
        SecurityPoolExcelImportReq req = new SecurityPoolExcelImportReq();
        req.setImpId("B-PAGE");
        req.setItemId(11L);
        req.setCurrentUserId("1");
        req.setRelatedCompanyCode("G2");
        req.setKeyword(" B00 ");
        req.setChkRslt("2");
        SecurityPoolExcelImportDto task = service.editRatingCompany(req);
        SecurityPoolExcelImportItemPage page = (SecurityPoolExcelImportItemPage) task.getItems();
        verify(importMapper).editBatchCheckResult(batch);
        assertEquals("ratingEdited", batch.getFld004());
        assertEquals("0", page.getRecords().get(0).getChkRslt());
        assertEquals("2", page.getRecords().get(0).getSelectionStatus());
        assertEquals(null, page.getRecords().get(0).getChkDscr());
        req.setChkRslt("2");
        assertEquals(0L, service.queryItemPage(req).getTotal());
        req.setChkRslt("0");
        assertEquals(2L, service.queryItemPage(req).getTotal());
        verify(importMapper, times(2)).queryItemPage("B-PAGE", null, "B00", null);
        assertEquals(new FilterCounts(5, 0, 0), page.getBatchCounts());
        assertEquals(new FilterCounts(2, 0, 0), page.getFilterCounts());
        assertEquals(Integer.valueOf(5), task.getPendingCount());
        assertEquals(2L, page.getTotal());
        assertEquals("G2", page.getRecords().get(0).getRelatedCompanyCode());
        assertEquals(2, page.getRecords().get(0).getRelatedRatingCompanies().size());
    }

    /** 大批次连续保存两次只回显当前行，不重新查页、计数或加载整页候选 */
    @Test
    public void editingSingleRatingShouldReuseCurrentCandidatesAndSkipPageQueries() {
        SysImpTmpBo batch = new SysImpTmpBo();
        batch.setImpId("B-EDIT");
        batch.setBizType("security_pool_excel");
        batch.setTotalCount(87639);
        when(importMapper.queryBatchByImpId("B-EDIT")).thenReturn(batch);
        SysImpTmpDetlBo row = new SysImpTmpDetlBo();
        row.setId(5L);
        row.setFld001("B001.IB");
        row.setChkRslt("1");
        when(importMapper.queryItemById("B-EDIT", 5L)).thenReturn(row);
        when(importMapper.editRatingCompany(row)).thenReturn(1);
        BatchSecurityCheckData data = new BatchSecurityCheckData();
        SecurityInfoBo bond = new SecurityInfoBo();
        bond.setWindCode("B001.IB");
        bond.setGuarantFlag(1);
        data.securities.put("B001.IB", bond);
        data.ratingCompanies.put("B001.IB", buildRelatedCompanies("G1", "G2"));
        when(batchSecurityCheckService.loadExcelRatingCandidates(anyList(), anyList())).thenReturn(data);
        SecurityPoolExcelImportReq req = new SecurityPoolExcelImportReq();
        req.setImpId("B-EDIT");
        req.setItemId(5L);
        req.setCurrentUserId("1");
        req.setPageSize(4000);
        req.setBondType("guaranteed");
        req.setReturnEditedItemOnly(true);
        for (String code : Arrays.asList("G2", "G1")) {
            req.setRelatedCompanyCode(code);
            SecurityPoolExcelImportDto task = service.editRatingCompany(req);
            assertEquals(null, task.getItems());
            assertEquals(87639, task.getPendingCount().intValue());
            assertEquals(code, task.getEditedItem().getRelatedCompanyCode());
            assertEquals("0", task.getEditedItem().getChkRslt());
            assertEquals("1", task.getEditedItem().getSelectionStatus());
            assertEquals(2, task.getEditedItem().getRelatedRatingCompanies().size());
        }
        verify(importMapper, times(2)).editRatingCompany(row);
        verify(importMapper, times(2)).queryBatchByImpId("B-EDIT");
        verify(batchSecurityCheckService, times(2)).loadExcelRatingCandidates(anyList(), anyList());
        verify(importMapper, never()).queryItemPage(anyString(), any(), any(), any());
        verify(importMapper, never()).queryItemFilterCounts(anyString(), any(), any());
        verify(importMapper, never()).queryBatchItemList(anyString());
    }

    /** 3000 个主体分三批匹配，重新校验时按当前数据再次查询 */
    @Test
    public void checkCompany_ShouldBatchThousandsOfMatchesAndRefreshNextRequest() {
        List<SysImpTmpDetlBo> rows = new ArrayList<>();
        for (int i = 0; i < 3000; i++) {
            SysImpTmpDetlBo row = new SysImpTmpDetlBo();
            row.setId((long) i + 1);
            row.setFld005("CREDIT" + i);
            row.setFld001("INVALID" + i);
            row.setFld004("观察池");
            rows.add(row);
            companyMatches.put("0|CREDIT" + i, Collections.singletonList("COMP" + i));
        }
        // 使用已上传的主体明细验证分批匹配与查询次数
        SecurityPoolExcelImportReq req = prepareCompanyCheck("out", rows);
        SecurityPoolExcelImportDto result = service.checkImport(req);
        assertEquals(3000, result.getPassCount().intValue());
        assertEquals(0, result.getPendingCount().intValue());
        assertEquals(3000L, result.getItems().getTotal());
        assertEquals(20, result.getItems().getRecords().size());
        SecurityPoolExcelImportItemPage page = (SecurityPoolExcelImportItemPage) result.getItems();
        assertEquals(new FilterCounts(3000, 3000, 0), page.getFilterCounts());
        assertEquals(page.getBatchCounts(), page.getFilterCounts());
        verify(importMapper, never()).queryItemFilterCounts(anyString(), any(), any());
        verify(importMapper, never()).queryItemPage(anyString(), any(), any(), any());
        ArgumentCaptor<List<String>> chunks = ArgumentCaptor.forClass(List.class);
        verify(importMapper, times(2)).queryCompanyMatchList(eq(0), chunks.capture());
        assertEquals(2000, chunks.getAllValues().get(0).size());
        assertEquals(1000, chunks.getAllValues().get(1).size());
        verify(importMapper, never()).queryCompanyMatchList(eq(1), anyList());
        verify(importMapper, never()).queryCompanyMatchList(eq(2), anyList());
        verify(batchCompanyAdjustCheckService, times(1)).load(anyMap(), anySet(), anyBoolean());
        companyMatches.put("0|CREDIT0", Collections.singletonList("CHANGED_COMP"));
        service.checkImport(req);
        assertEquals("CHANGED_COMP", rows.get(0).getFld001());
        verify(importMapper, times(4)).queryCompanyMatchList(eq(0), anyList());
        verify(batchCompanyAdjustCheckService, times(2)).load(anyMap(), anySet(), anyBoolean());
    }

    /** 1001 行明细分两批回写，并在批次摘要之前保存 */
    @Test
    public void checkCompany_ShouldWriteDetailInBatchesOfUpToOneThousand() {
        List<SysImpTmpDetlBo> rows = new ArrayList<>();
        for (int i = 0; i < 1001; i++) {
            String code = "COMP" + i;
            SysImpTmpDetlBo row = new SysImpTmpDetlBo();
            row.setId((long) i + 1);
            row.setFld001(code);
            row.setFld004("观察池");
            rows.add(row);
            companyMatches.put("1|" + code, Collections.singletonList(code));
        }
        SecurityPoolExcelImportReq req = prepareCompanyCheck("in", rows);

        SecurityPoolExcelImportDto result = service.checkImport(req);

        assertEquals(1001, result.getPassCount().intValue());
        InOrder writes = inOrder(importMapper);
        writes.verify(importMapper).editItemCheckResultList(
                eq(req.getImpId()), eq(rows.subList(0, 1000)), any(Date.class));
        writes.verify(importMapper).editItemCheckResultList(
                eq(req.getImpId()), eq(rows.subList(1000, 1001)), any(Date.class));
        writes.verify(importMapper).editBatchCheckResult(any(SysImpTmpBo.class));
        verify(importMapper, times(2)).editItemCheckResultList(eq(req.getImpId()), anyList(), any(Date.class));
    }

    /** 相同目标池的权限拒绝在当前批次复用，不影响每行失败结果。 */
    @Test
    public void checkCompany_ShouldReusePoolPermissionDenialWithinRequest() {
        List<SysImpTmpDetlBo> rows = new ArrayList<>();
        for (String code : Arrays.asList("C001", "C002")) {
            SysImpTmpDetlBo row = new SysImpTmpDetlBo();
            row.setId((long) rows.size() + 1);
            row.setFld001(code);
            row.setFld004("观察池");
            rows.add(row);
        }
        SecurityPoolExcelImportReq req = prepareCompanyCheck("in", rows);
        req.setCurrentUserId("2");
        SecurityPoolExcelImportDto result = service.checkImport(req);
        assertEquals(2, result.getFailCount().intValue());
        assertTrue(rows.get(0).getChkDscr().contains("无权"));
        assertTrue(rows.get(1).getChkDscr().contains("无权"));
        verify(investmentPoolMapper, times(1)).queryUserRoleIdList(2L);
        verify(investmentPoolMapper, times(1)).queryPermissionListByType("excel_importable");
        verify(batchCompanyAdjustCheckService, never()).load(anyMap(), anySet(), anyBoolean());
    }

    /** 空代码按名称匹配并持久化，首尾空格不影响匹配，同名跨池只查询一次。 */
    @Test
    public void uploadCompany_ShouldResolveMissingCodeByName() throws Exception {
        companyMatches.put(2 + "|" + "测试主体", Collections.singletonList("C001"));
        // 使用真实 Excel 上传覆盖解析、匹配及写入流程
        List<SysImpTmpDetlBo> rows = uploadCompanyRows(new String[][]{
                {"", "观察池", " 测试主体 ", " "}, {"", "禁投池", "测试主体", ""}});

        assertEquals("C001", rows.get(0).getFld001());
        assertEquals("C001", rows.get(1).getFld001());
        assertEquals("0", rows.get(0).getChkRslt());
        verify(importMapper, times(1)).queryCompanyMatchList(eq(2), eq(Collections.singletonList("测试主体")));
    }

    /** 无匹配、重名和代码名称均为空时给出明确行级错误。 */
    @Test
    public void uploadCompany_ShouldExplainNameMatchingFailures() throws Exception {
        companyMatches.put(2 + "|" + "重名主体", Arrays.asList("C001", "C002"));
        // 上传三种不能唯一定位主体的行
        List<SysImpTmpDetlBo> rows = uploadCompanyRows(new String[][]{
                {"", "观察池", "不存在主体", ""}, {"", "观察池", "重名主体", ""},
                {"", "观察池", " ", ""}});

        assertTrue(rows.get(0).getChkDscr().contains("未找到主体"));
        assertEquals("主体全称[重名主体]匹配多个主体代码，请核对主体信息", rows.get(1).getChkDscr());
        assertEquals("统一社会信用代码、主体代码和主体全称均为空", rows.get(2).getChkDscr());
        for (SysImpTmpDetlBo row : rows) {
            assertEquals("3", row.getChkRslt());
        }
        verify(forbiddenPoolAdjustService, never()).checkCompanyExcelAdjust(any(), any(), anyBoolean());
    }

    /** 已填主体代码命中时优先采用，不再查询名称。 */
    @Test
    public void uploadCompany_ShouldKeepProvidedCode() throws Exception {
        // 代码命中后不因名称不同而改用其他主体
        List<SysImpTmpDetlBo> rows = uploadCompanyRows(new String[][]{
                {"", "观察池", "其他主体", "C001"}, {"", "观察池", "", "C002"}});

        assertEquals("C001", rows.get(0).getFld001());
        assertEquals("C002", rows.get(1).getFld001());
        verify(importMapper, never()).queryCompanyMatchList(eq(2), anyList());
    }

    /** 名称回填后仍识别与显式代码行的重复。 */
    @Test
    public void uploadCompany_ShouldDetectDuplicateAfterNameMatching() throws Exception {
        companyMatches.put(2 + "|" + "测试主体", Collections.singletonList("C001"));
        // 同一主体通过代码和名称分别导入同一子池
        List<SysImpTmpDetlBo> rows = uploadCompanyRows(new String[][]{
                {"", "观察池", "测试主体", "C001"}, {"", "观察池", "测试主体", ""}});

        assertEquals("C001", rows.get(1).getFld001());
        assertEquals("3", rows.get(1).getChkRslt());
        assertEquals("Excel 内相同主体代码与子池重复", rows.get(1).getChkDscr());
    }

    /** 调入和调出重新校验均能回填代码，复用完整主体规则并保存回填结果。 */
    @Test
    public void checkCompany_ShouldResolveMissingCodeForBothDirections() {
        companyMatches.put(2 + "|" + "测试主体", Collections.singletonList("C001"));
        for (String direction : Arrays.asList("in", "out")) {
            SysImpTmpDetlBo item = new SysImpTmpDetlBo();
            item.setId("in".equals(direction) ? 101L : 102L);
            item.setFld002("测试主体");
            item.setFld004("观察池");
            // 构造主体批次并使用完整服务的模拟结果
            SecurityPoolExcelImportReq req = prepareCompanyCheck(direction, Collections.singletonList(item));

            SecurityPoolExcelImportDto result = service.checkImport(req);

            assertEquals("C001", item.getFld001());
            assertEquals("1", item.getChkRslt());
            assertEquals(1, result.getPassCount().intValue());
            verify(importMapper).editItemCheckResultList(
                    eq(req.getImpId()), eq(Collections.singletonList(item)), any(Date.class));
        }
        verify(forbiddenPoolAdjustService, times(2)).checkCompanyExcelAdjust(any(), any(), anyBoolean());
    }

    /** 重新校验不能绕过名称歧义和重复检查。 */
    @Test
    public void checkCompany_ShouldRejectAmbiguousMissingAndDuplicateRows() {
        companyMatches.put(2 + "|" + "重名主体", Arrays.asList("C002", "C003"));
        companyMatches.put(2 + "|" + "测试主体", Collections.singletonList("C001"));
        List<SysImpTmpDetlBo> rows = new ArrayList<>();
        for (String name : Arrays.asList("测试主体", "测试主体", "重名主体", "不存在主体", "")) {
            SysImpTmpDetlBo row = new SysImpTmpDetlBo();
            row.setId((long) rows.size() + 1);
            row.setFld002(name);
            row.setFld004("观察池");
            rows.add(row);
        }
        // 先用显式代码导入，第二行名称匹配后应判重
        rows.get(0).setFld001("C001");
        SecurityPoolExcelImportReq req = prepareCompanyCheck("in", rows);

        service.checkImport(req);

        assertEquals("1", rows.get(0).getChkRslt());
        assertEquals("Excel 内相同主体代码与子池重复", rows.get(1).getChkDscr());
        assertTrue(rows.get(2).getChkDscr().contains("匹配多个主体代码"));
        assertTrue(rows.get(3).getChkDscr().contains("未找到主体"));
        assertEquals("统一社会信用代码、主体代码和主体全称均为空", rows.get(4).getChkDscr());
        verify(forbiddenPoolAdjustService, times(1)).checkCompanyExcelAdjust(any(), any(), anyBoolean());
        verify(importMapper).editItemCheckResultList(eq(req.getImpId()), eq(rows), any(Date.class));
    }

    /** 主体代码未命中时继续按名称查找，采用匹配后的主体代码校验。 */
    @Test
    public void checkCompany_ShouldFallbackFromMissingCodeToName() {
        SysImpTmpDetlBo item = new SysImpTmpDetlBo();
        item.setId(103L);
        item.setFld001("INVALID");
        item.setFld002("测试主体");
        item.setFld004("观察池");
        // 名称匹配成功后交给完整主体服务校验
        SecurityPoolExcelImportReq req = prepareCompanyCheck("in", Collections.singletonList(item));
        companyMatches.put(2 + "|" + "测试主体", Collections.singletonList("C001"));

        service.checkImport(req);

        assertEquals("C001", item.getFld001());
        assertEquals("1", item.getChkRslt());
        verify(importMapper).queryCompanyMatchList(eq(1), eq(Collections.singletonList("INVALID")));
        verify(importMapper).queryCompanyMatchList(eq(2), eq(Collections.singletonList("测试主体")));
    }

    /** 信用代码命中后优先采用，忽略冲突的主体代码和名称，并保留信用代码供预览。 */
    @Test
    public void uploadCompany_ShouldPreferCreditCode() throws Exception {
        companyMatches.put(0 + "|" + "91320100100010001B", Collections.singletonList("C001"));
        // 使用五列模板验证新列读取与优先级
        List<SysImpTmpDetlBo> rows = uploadCompanyRows(new String[][]{
                {"", "观察池", " 91320100100010001B ", "其他主体", "C002"}});
        assertEquals("C001", rows.get(0).getFld001());
        assertEquals("91320100100010001B", rows.get(0).getFld005());
        assertEquals("0", rows.get(0).getChkRslt());
        verify(importMapper, never()).queryCompanyMatchList(eq(1), anyList());
        verify(importMapper, never()).queryCompanyMatchList(eq(2), anyList());
    }

    /** 信用代码未命中则继续主体代码，主体代码命中后不查询名称。 */
    @Test
    public void uploadCompany_ShouldFallbackFromCreditToCode() throws Exception {
        // 信用代码不存在，但主体代码有效
        List<SysImpTmpDetlBo> rows = uploadCompanyRows(new String[][]{
                {"", "观察池", "NOT_FOUND", "其他主体", "C002"}});
        assertEquals("C002", rows.get(0).getFld001());
        assertEquals("0", rows.get(0).getChkRslt());
        verify(importMapper).queryCompanyMatchList(eq(0), eq(Collections.singletonList("NOT_FOUND")));
        verify(importMapper).queryCompanyMatchList(eq(1), eq(Collections.singletonList("C002")));
        verify(importMapper, never()).queryCompanyMatchList(eq(2), anyList());
    }

    /** 前两级未命中时按主体全称精确匹配。 */
    @Test
    public void uploadCompany_ShouldFallbackThroughAllThreeKeys() throws Exception {
        companyMatches.put(2 + "|" + "测试主体", Collections.singletonList("C001"));
        // 三个查询字段均填写，前两个不存在
        List<SysImpTmpDetlBo> rows = uploadCompanyRows(new String[][]{
                {"", "观察池", "NOT_FOUND", "测试主体", "INVALID"}});
        assertEquals("C001", rows.get(0).getFld001());
        assertEquals("0", rows.get(0).getChkRslt());
        verify(importMapper).queryCompanyMatchList(eq(0), eq(Collections.singletonList("NOT_FOUND")));
        verify(importMapper).queryCompanyMatchList(eq(1), eq(Collections.singletonList("INVALID")));
        verify(importMapper).queryCompanyMatchList(eq(2), eq(Collections.singletonList("测试主体")));
    }

    /** 信用代码异常一对多时明确报错，不使用低优先级条件掩盖数据问题。 */
    @Test
    public void uploadCompany_ShouldRejectAmbiguousCreditCode() throws Exception {
        companyMatches.put(0 + "|" + "DUPLICATE", Arrays.asList("C001", "C002"));
        // 即使主体代码有效，也不能绕过信用代码一对多错误
        List<SysImpTmpDetlBo> rows = uploadCompanyRows(new String[][]{
                {"", "观察池", "DUPLICATE", "测试主体", "C002"}});
        assertEquals("3", rows.get(0).getChkRslt());
        assertTrue(rows.get(0).getChkDscr().contains("统一社会信用代码[DUPLICATE]匹配多个主体代码"));
        verify(importMapper, never()).queryCompanyMatchList(eq(1), anyList());
        verify(importMapper, never()).queryCompanyMatchList(eq(2), anyList());
    }

    /** 三个条件全部未命中时按行保留失败原因。 */
    @Test
    public void uploadCompany_ShouldFailWhenAllKeysMiss() throws Exception {
        // 错误数据不阻断整个文件的预览
        List<SysImpTmpDetlBo> rows = uploadCompanyRows(new String[][]{
                {"", "观察池", "NOT_FOUND", "不存在主体", "INVALID"}});
        assertEquals("3", rows.get(0).getChkRslt());
        assertTrue(rows.get(0).getChkDscr().contains("均未匹配"));
    }

    /** 重新校验仍优先信用代码，并把最终主体代码交给完整调库服务。 */
    @Test
    public void checkCompany_ShouldUseCreditCodeBeforeProvidedCompanyCode() {
        SysImpTmpDetlBo item = new SysImpTmpDetlBo();
        item.setId(104L);
        item.setFld001("C002");
        item.setFld002("其他主体");
        item.setFld004("观察池");
        item.setFld005("91320100100010001B");
        companyMatches.put(0 + "|" + "91320100100010001B", Collections.singletonList("C001"));
        // 构造重新校验请求，完整服务应收到优先命中的主体
        SecurityPoolExcelImportReq req = prepareCompanyCheck("in", Collections.singletonList(item));
        SecurityPoolExcelImportDto result = service.checkImport(req);
        assertEquals("C001", item.getFld001());
        assertEquals("1", item.getChkRslt());
        assertEquals("91320100100010001B", result.getItems().getRecords().get(0).getUnifiedSocialCreditCode());
        verify(importMapper, never()).queryCompanyMatchList(eq(1), anyList());
        verify(importMapper, never()).queryCompanyMatchList(eq(2), anyList());
    }

    /** 证券上传必须填写父池，根池允许父池和子池填写同名 */
    @Test
    public void uploadSecurityShouldRequireParentPoolName() throws Exception {
        List<SysImpTmpDetlBo> rows = uploadRows("security",
                new String[]{"父池名称", "子池名称", "证券名称", "证券代码"}, new String[][]{
                        {"", "CRMW库", "测试凭证一", "CRMW001.IB"},
                        {"CRMW库", "CRMW库", "测试凭证二", "CRMW002.IB"}
                });
        assertEquals("3", rows.get(0).getChkRslt());
        assertTrue(rows.get(0).getChkDscr().contains("父池名称为空"));
        assertEquals("0", rows.get(1).getChkRslt());
    }

    /** 同池证券代码仅大小写不同时，上传按重复处理 */
    @Test
    public void uploadSecurityShouldDetectDuplicateCodeIgnoringCase() throws Exception {
        List<SysImpTmpDetlBo> rows = uploadRows("security",
                new String[]{"父池名称", "子池名称", "证券名称", "证券代码"}, new String[][]{
                        {"债券库", "一级库", "测试债", "110001.sh"},
                        {"债券库", "一级库", "测试债", "110001.SH"},
                        {"债券库", "二级库", "测试债", "110001.Sh"}
                });
        assertEquals("0", rows.get(0).getChkRslt());
        assertEquals("3", rows.get(1).getChkRslt());
        assertTrue(rows.get(1).getChkDscr().contains("相同证券代码与子池重复"));
        assertEquals("0", rows.get(2).getChkRslt());
    }

    /** 构造主体 Excel，并捕获上传写入的明细 */
    private List<SysImpTmpDetlBo> uploadCompanyRows(String[][] values) throws Exception {
        String[][] normalized = new String[values.length][];
        for (int i = 0; i < values.length; i++) {
            normalized[i] = Arrays.copyOf(values[i], values[i].length);
            if (normalized[i].length >= 2 && (normalized[i][0] == null || normalized[i][0].isEmpty())) {
                normalized[i][0] = normalized[i][1];
            }
        }
        String[] columns = normalized[0].length == 5
                ? new String[]{"父池名称", "子池名称", "统一社会信用代码", "主体全称", "主体代码"}
                : new String[]{"父池名称", "子池名称", "主体全称", "主体代码"};
        return uploadRows("company", columns, normalized);
    }

    /** 构造指定模板的 Excel，并捕获上传写入的明细 */
    private List<SysImpTmpDetlBo> uploadRows(String importType, String[] columns, String[][] values) throws Exception {
        List<SysImpTmpDetlBo> savedRows = new ArrayList<>();
        SysImpTmpBo[] savedBatch = new SysImpTmpBo[1];
        SysAttachmentService attachmentService = mock(SysAttachmentService.class);
        ReflectionTestUtils.setField(service, "sysAttachmentService", attachmentService);
        when(attachmentService.resolveUploadOriginalFileName(any(), any())).thenReturn("主体.xlsx");
        when(importMapper.addBatch(any())).thenAnswer(invocation -> {
            savedBatch[0] = invocation.getArgument(0);
            return 1;
        });
        when(importMapper.addItemList(anyList())).thenAnswer(invocation -> {
            savedRows.addAll(invocation.getArgument(0));
            return 1;
        });
        when(importMapper.queryBatchByImpId(anyString())).thenAnswer(invocation -> savedBatch[0]);
        when(importMapper.queryItemPage(anyString(), any(), any(), any())).thenReturn(savedRows);
        try (Workbook workbook = new XSSFWorkbook(); ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            Sheet sheet = workbook.createSheet(importType);
            Row header = sheet.createRow(0);
            for (int i = 0; i < columns.length; i++) {
                header.createCell(i).setCellValue(columns[i]);
            }
            for (int i = 0; i < values.length; i++) {
                Row row = sheet.createRow(i + 1);
                for (int j = 0; j < values[i].length; j++) {
                    row.createCell(j).setCellValue(values[i][j]);
                }
            }
            workbook.write(output);
            SecurityPoolExcelImportReq req = new SecurityPoolExcelImportReq();
            req.setImportType(importType);
            req.setDirection("in");
            req.setCurrentUserId("1");
            SecurityPoolExcelImportDto task = service.uploadExcel(req, new MockMultipartFile("file", "导入.xlsx",
                    "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", output.toByteArray()));
            SecurityPoolExcelImportItemPage page = (SecurityPoolExcelImportItemPage) task.getItems();
            int failures = (int) savedRows.stream().filter(row -> "3".equals(row.getChkRslt())).count();
            assertEquals(FilterCounts.forBatch(savedRows.size(), 0, failures, false), page.getBatchCounts());
            assertEquals(page.getBatchCounts(), page.getFilterCounts());
            assertEquals(Integer.valueOf(savedRows.size() - failures), task.getPendingCount());
            verify(importMapper, never()).queryItemFilterCounts(anyString(), any(), any());
        }
        return savedRows;
    }

    /** 验证主体导入无需清空目标池即可推荐对应方向的批量流程 */
    @Test
    public void checkCompany_ShouldRecommendConfiguredBatchFlowAndKeepSingleFlow() {
        SysImpTmpDetlBo row = new SysImpTmpDetlBo();
        row.setId(1L);
        row.setRowNo(2);
        row.setFld001("C001");
        row.setFld004("观察池");

        for (String direction : Arrays.asList("in", "out")) {
            SecurityPoolExcelImportReq req = prepareCompanyCheck(direction, Collections.singletonList(row));
            InvestmentPoolBo pool = importMapper.queryEnabledLeafPoolByParentAndChildName("观察池", "观察池", false);
            boolean inbound = "in".equals(direction);
            String normalType = inbound ? "normalInbound" : "normalOutbound";
            String batchType = inbound ? "batchInbound" : "batchOutbound";

            SecurityPoolExcelImportCheckItemDto single = service.checkImport(req).getCheckItems().get(0);
            assertEquals(1, single.getFlowOptions().size());
            assertEquals(normalType, single.getFlowType());
            assertTrue(single.getFlowOptions().get(0).isRecommended());

            pool.setBatchInFlowId(20L);
            pool.setBatchOutFlowKey("pool:batch-out");
            SecurityPoolExcelImportCheckItemDto combined = service.checkImport(req).getCheckItems().get(0);
            assertEquals(2, combined.getFlowOptions().size());
            assertEquals(batchType, combined.getFlowType());
            assertEquals(inbound ? Long.valueOf(20L) : null, combined.getFlowId());
            assertEquals(inbound ? null : "pool:batch-out", combined.getFlowKey());
            assertTrue(combined.getFlowOptions().get(0).isRecommended());
            assertEquals(normalType, combined.getFlowOptions().get(1).getFlowType());
            assertTrue(combined.getFlowOptions().get(1).isSelectable());
            assertFalse(combined.getFlowOptions().get(1).isRecommended());
        }

        verify(importMapper, never()).queryPoolMemberList(anyList());
        verify(investmentPoolMapper, never()).queryPoolById(any());
    }

    /** 主体 Excel 名单内调入和调出均保留调整提示并按所选流程提交 */
    @Test
    public void companyImportShouldKeepWarningsAndSubmitBothDirections() {
        for (String direction : Arrays.asList("in", "out")) {
            boolean inbound = "in".equals(direction);
            SysImpTmpDetlBo row = new SysImpTmpDetlBo();
            row.setId(1L);
            row.setRowNo(2);
            row.setFld001("C001");
            row.setFld004("观察池");
            SecurityPoolExcelImportReq req = prepareCompanyCheck(direction, Collections.singletonList(row));
            InvestmentPoolBo pool = importMapper.queryEnabledLeafPoolByParentAndChildName("观察池", "观察池", false);
            pool.setBatchInFlowId(20L);
            pool.setBatchOutFlowId(21L);
            PoolMemberDto company = new PoolMemberDto();
            company.setSecurityCode("C001");
            company.setSecurityType("company");
            AdjustCheckDto checked = clearCheckResult(company);
            List<String> tips = Collections.singletonList("目标投资池已锁定");
            checked.getItems().get(0).setAdjustMode(inbound ? "调入" : "调出");
            checked.getItems().get(0).setFailReasons(tips);
            doReturn(checked).when(forbiddenPoolAdjustService)
                    .checkCompanyExcelAdjust(any(), any(CompanyAdjustCheckContext.class), anyBoolean());
            when(batchCompanyAdjustSubmitService.submit(anyList())).thenReturn(Collections.singletonList(101L));

            SecurityPoolExcelImportDto dto = service.checkImport(req);
            assertEquals("1", row.getChkRslt());
            assertTrue(row.getChkDscr().contains("调整提示"));
            SecurityPoolExcelImportCheckItemDto choice = dto.getCheckItems().get(0);
            assertTrue(choice.isCanAdjust());
            assertEquals(tips, choice.getFailReasons());
            assertEquals(Long.valueOf(inbound ? 20L : 21L), choice.getFlowId());

            req.setCheckItems(dto.getCheckItems());
            choice.setTargetPoolId(23L);
            try {
                service.submitImport(req);
                fail("提交校验结果以外的目标池应失败");
            } catch (BizException ex) {
                assertTrue(ex.getMessage().contains("来源导入明细不一致"));
            }
            choice.setTargetPoolId(16L);
            SecurityPoolExcelImportDto submitted = service.submitImport(req);
            assertEquals(Collections.singletonList(101L), submitted.getLogIds());
            assertEquals(tips, submitted.getCheckItems().get(0).getFailReasons());
        }

        ArgumentCaptor<List<ForbiddenPoolAdjustSubmitReq>> requests = ArgumentCaptor.forClass(List.class);
        verify(batchCompanyAdjustSubmitService, times(2)).submit(requests.capture());
        for (List<ForbiddenPoolAdjustSubmitReq> batch : requests.getAllValues()) {
            assertEquals(1, batch.size());
            assertEquals("Excel导入", batch.get(0).getAdjustType());
        }
        assertEquals(Long.valueOf(20L), requests.getAllValues().get(0).get(0).getItems().get(0).getFlowId());
        assertEquals(Long.valueOf(21L), requests.getAllValues().get(1).get(0).getItems().get(0).getFlowId());
    }

    /** 正常联动显示普通说明，实际校验提示仍合并去重 */
    @Test
    public void mapCompanyCheckResult_ShouldKeepNormalLinkageNoteAndActualTips() {
        InvestmentPoolBo pool = new InvestmentPoolBo();
        pool.setId(23L);
        AdjustCheckDto.CheckResultItem row = new AdjustCheckDto.CheckResultItem();
        row.setTargetPoolId(17L);
        row.setAdjustMode("调入");
        row.setItemTag("linkage");
        row.setCanAdjust(true);
        SecurityPoolExcelImportCheckItemDto result = ReflectionTestUtils.invokeMethod(
                service, "mapCompanyCheckResult", null, row, "C10003", pool);
        assertTrue(result.isCanAdjust());
        assertTrue(result.getFailReasons().isEmpty());
        assertEquals("联动调整调入", result.getAdjustNote());

        String warning = "评级缺失，请核对主体资料";
        String existingTip = "目标池命中弹性禁投提示";
        row.setFailReasons(Collections.singletonList(existingTip));
        row.setWarnings(Arrays.asList(warning, existingTip));

        result = ReflectionTestUtils.invokeMethod(
                service, "mapCompanyCheckResult", null, row, "C10003", pool);
        assertTrue(result.isCanAdjust());
        assertEquals(Arrays.asList(existingTip, warning), result.getFailReasons());
        assertEquals("联动调整调入", result.getAdjustNote());
    }

    /** 单笔候选为空时，主体导入只使用已配置的批量流程 */
    @Test
    public void mapCompanyCheckResult_ShouldOnlyAddConfiguredBatchWhenSingleFlowsAreEmpty() {
        InvestmentPoolBo pool = new InvestmentPoolBo();
        pool.setId(16L);
        pool.setInFlowId(10L);
        AdjustCheckDto.CheckResultItem row = new AdjustCheckDto.CheckResultItem();
        row.setTargetPoolId(16L);
        row.setAdjustMode("调入");
        row.setItemTag("manual");
        row.setCanAdjust(true);
        row.setFlowOptions(Collections.emptyList());

        SecurityPoolExcelImportCheckItemDto withoutBatch = ReflectionTestUtils.invokeMethod(
                service, "mapCompanyCheckResult", null, row, "C001", pool);
        assertTrue(withoutBatch.getFlowOptions().isEmpty());

        pool.setBatchInFlowId(20L);
        SecurityPoolExcelImportCheckItemDto withBatch = ReflectionTestUtils.invokeMethod(
                service, "mapCompanyCheckResult", null, row, "C001", pool);
        assertEquals(1, withBatch.getFlowOptions().size());
        assertTrue(withBatch.getFlowOptions().get(0).isRecommended());
        assertEquals("batchInbound", withBatch.getFlowType());
        assertEquals(Long.valueOf(20L), withBatch.getFlowId());
    }

    /** 首次只选 11 行和按上次通过范围重查，都不能加载或重写整批 */
    @Test
    public void onlyReadAndUpdateElevenOf87639OnFirstCheckAndRecheck() {
        List<SysImpTmpDetlBo> rows = new ArrayList<>();
        List<Long> ids = new ArrayList<>();
        for (int i = 1; i <= 11; i++) {
            SysImpTmpDetlBo row = new SysImpTmpDetlBo();
            row.setId(70000L + i);
            row.setFld005("CREDIT" + i);
            row.setFld004("观察池");
            row.setChkRslt("0");
            rows.add(row);
            ids.add(row.getId());
            companyMatches.put("0|CREDIT" + i, Collections.singletonList("COMP" + i));
        }
        SecurityPoolExcelImportReq req = prepareCompanyCheck("out", rows);
        SysImpTmpBo batch = importMapper.queryBatchByImpId(req.getImpId());
        batch.setTotalCount(87639);
        when(importMapper.queryItemsByIds(req.getImpId(), ids)).thenReturn(rows);
        when(importMapper.queryItemSelectionIds(req.getImpId(), "passed")).thenReturn(ids);
        req.setItemSelectionMode("none");
        req.setItemSelectionIds(ids);
        req.setDeferItemPage(true);
        req.setPageSize(4000);
        for (int i = 0; i < 2; i++) {
            SecurityPoolExcelImportDto result = service.checkImport(req);
            assertEquals(11, result.getCheckItems().size());
            assertEquals(11, result.getPassCount().intValue());
            assertEquals(87628, result.getPendingCount().intValue());
            assertEquals(null, result.getItems());
            req.setItemSelectionMode("passed");
            req.setItemSelectionIds(Collections.emptyList());
        }
        verify(importMapper, times(2)).queryItemsByIds(req.getImpId(), ids);
        verify(importMapper, times(2)).editItemCheckResultList(eq(req.getImpId()), eq(rows), any(Date.class));
        verify(importMapper, never()).queryBatchItemList(anyString());
        verify(importMapper, never()).queryItemPage(anyString(), any(), any(), any());
        verify(importMapper, never()).resetItemStatusByIds(anyString(), anyList(), any(Date.class));
    }

    /** 只对勾选的主体去重和生成提交候选，未选失败行仍可查看原因 */
    @Test
    public void checkSelectedCompaniesShouldExcludeUncheckedRowsBeforeMatching() {
        List<SysImpTmpDetlBo> rows = new ArrayList<>();
        for (int i = 1; i <= 3; i++) {
            SysImpTmpDetlBo row = new SysImpTmpDetlBo();
            row.setId((long) i);
            row.setFld005("CREDIT");
            row.setFld004("观察池");
            row.setChkRslt(i == 1 ? "1" : (i == 2 ? "2" : "3"));
            rows.add(row);
        }
        companyMatches.put("0|CREDIT", Collections.singletonList("COMP1"));
        SecurityPoolExcelImportReq req = prepareCompanyCheck("out", rows);
        SysImpTmpBo checkedBatch = importMapper.queryBatchByImpId(req.getImpId());
        checkedBatch.setChkRslt("2");
        checkedBatch.setResultJson("{}");
        req.setItemSelectionMode("eligible");
        req.setItemSelectionIds(Arrays.asList(1L, 2L));
        when(importMapper.queryItemSelectionIds(req.getImpId(), "eligible")).thenReturn(Collections.singletonList(1L));
        when(importMapper.queryItemSelectionIds(req.getImpId(), "invalidated")).thenReturn(Arrays.asList(1L, 2L));
        when(importMapper.queryItemsByIds(req.getImpId(), Collections.singletonList(2L)))
                .thenReturn(Collections.singletonList(rows.get(1)));
        SecurityPoolExcelImportDto result = service.checkImport(req);
        verify(importMapper).resetItemStatusByIds(eq(req.getImpId()), eq(Collections.singletonList(1L)), any(Date.class));
        assertEquals("1", rows.get(1).getChkRslt());
        assertEquals("3", rows.get(2).getChkRslt());
        assertEquals(1, result.getPassCount().intValue());
        assertEquals(0, result.getFailCount().intValue());
        assertEquals(2, result.getPendingCount().intValue());
        assertEquals(1, result.getCheckItems().size());
        assertEquals(Long.valueOf(2), result.getCheckItems().get(0).getSourceItemId());
        verify(forbiddenPoolAdjustService).checkCompanyExcelAdjust(any(), any(), anyBoolean());
    }

    /** 空选和其他批次的主键都不能触发整批校验 */
    @Test
    public void rejectEmptyOrForeignItemSelection() {
        SysImpTmpDetlBo row = new SysImpTmpDetlBo();
        row.setId(10L);
        SecurityPoolExcelImportReq req = prepareCompanyCheck("out", Collections.singletonList(row));
        req.setItemSelectionMode("none");
        assertEquals("请至少勾选一条导入明细", assertThrows(BizException.class, () -> service.checkImport(req)).getMessage());
        req.setItemSelectionIds(Collections.singletonList(11L));
        assertEquals("勾选的导入明细不属于当前批次", assertThrows(BizException.class, () -> service.checkImport(req)).getMessage());
    }

    /** 构造主体批次、池及完整主体校验返回结果 */
    private SecurityPoolExcelImportReq prepareCompanyCheck(String direction, List<SysImpTmpDetlBo> rows) {
        SysImpTmpBo batch = new SysImpTmpBo();
        batch.setImpId("COMPANY_" + direction);
        batch.setTotalCount(rows.size());
        batch.setPassCount((int) rows.stream().filter(row -> "1".equals(row.getChkRslt())).count());
        batch.setFailCount((int) rows.stream().filter(row -> "2".equals(row.getChkRslt())).count());
        batch.setBizType("company_pool_excel");
        batch.setFld001(direction);
        batch.setSaveRslt("0");
        batch.setOptionJson("{\"clearTarget\":false,\"allowLinkMutex\":false,\"importType\":\"company\"}");
        when(importMapper.queryBatchByImpId(batch.getImpId())).thenReturn(batch);
        when(importMapper.queryBatchItemList(batch.getImpId())).thenReturn(rows);
        when(importMapper.queryItemPage(eq(batch.getImpId()), any(), any(), any())).thenReturn(rows);
        InvestmentPoolBo pool = new InvestmentPoolBo();
        pool.setId(16L);
        pool.setPoolName("观察池");
        pool.setPoolType("observe");
        for (SysImpTmpDetlBo row : rows) {
            if ((row.getFld003() == null || row.getFld003().isEmpty())
                    && row.getFld004() != null && !row.getFld004().isEmpty()) {
                row.setFld003(row.getFld004());
            }
        }
        when(importMapper.queryEnabledLeafPoolByParentAndChildName("观察池", "观察池", false)).thenReturn(pool);
        doAnswer(invocation -> {
            ForbiddenPoolAdjustCheckReq checkReq = invocation.getArgument(0);
            AdjustCheckDto.CheckResultItem result = new AdjustCheckDto.CheckResultItem();
            result.setSecurityCode(checkReq.getCompanyCode());
            result.setSecurityShortName("测试主体");
            result.setSecurityType("company");
            result.setTargetPoolId(16L);
            result.setAdjustMode(checkReq.getItems().get(0).getAdjustMode());
            result.setItemTag("manual");
            result.setCanAdjust(true);
            AdjustCheckDto.FlowOption normal = new AdjustCheckDto.FlowOption();
            normal.setFlowType("调入".equals(result.getAdjustMode()) ? "normalInbound" : "normalOutbound");
            normal.setFlowId(10L);
            normal.setSelectable(true);
            normal.setRecommended(true);
            result.setFlowOptions(Collections.singletonList(normal));
            AdjustCheckDto dto = new AdjustCheckDto();
            dto.setItems(Collections.singletonList(result));
            return dto;
        }).when(forbiddenPoolAdjustService).checkCompanyExcelAdjust(any(), any(), anyBoolean());
        SecurityPoolExcelImportReq req = new SecurityPoolExcelImportReq();
        req.setImpId(batch.getImpId());
        req.setCurrentUserId("1");
        return req;
    }

    @Test
    public void uploadExcel_MissingDirection_Throws() {
        SecurityPoolExcelImportReq req = new SecurityPoolExcelImportReq();
        req.setCurrentUserId("1");
        MockMultipartFile file = new MockMultipartFile("file", "a.xlsx",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", new byte[]{1});
        try {
            service.uploadExcel(req, file);
            fail();
        } catch (BizException e) {
            assertEquals("调整方向必须为 in 或 out", e.getMessage());
        }
    }

    @Test
    public void cancelImport_AlreadySubmitted_Throws() {
        SysImpTmpBo batch = new SysImpTmpBo();
        batch.setImpId("IMP1");
        batch.setSaveRslt("1");
        when(importMapper.queryBatchByImpId("IMP1")).thenReturn(batch);

        SecurityPoolExcelImportReq req = new SecurityPoolExcelImportReq();
        req.setImpId("IMP1");
        try {
            service.cancelImport(req);
            fail();
        } catch (BizException e) {
            assertEquals("该批次已提交，不能取消", e.getMessage());
        }
        verify(importMapper, never()).deleteItemsByImpIdSoft(anyString());
    }

    /** 缺少服务器校验快照时拒绝证券 Excel 导入提交。 */
    @Test
    public void submitImport_WhenCheckSnapshotMissing_Throws() {
        SysImpTmpBo batch = new SysImpTmpBo();
        batch.setImpId("IMP2");
        batch.setChkRslt("2");
        batch.setFailCount(1);
        batch.setSaveRslt("0");
        batch.setResultJson(null);
        when(importMapper.queryBatchByImpId("IMP2")).thenReturn(batch);

        SecurityPoolExcelImportReq req = new SecurityPoolExcelImportReq();
        req.setImpId("IMP2");
        req.setCurrentUserId("1");
        req.setAdjustReason("测试");
        try {
            service.submitImport(req);
            fail();
        } catch (BizException e) {
            assertEquals("请先校验，修改主体选择后需要重新校验", e.getMessage());
        }
    }

    /** 提交按明细核对快照，空选或篡改校验结果时不写库 */
    @Test
    public void submitImportShouldOnlyUseSelectedItemsFromSnapshot() {
        SecurityPoolExcelImportCheckItemDto main = selectionItem(10L, 23L, "manual", true);
        SecurityPoolExcelImportCheckItemDto linked = selectionItem(10L, 17L, "linkage", true);
        SecurityPoolExcelImportCheckItemDto other = selectionItem(11L, 15L, "manual", true);
        SecurityPoolExcelImportCheckItemDto failed = selectionItem(12L, 17L, "mutex", false);
        SysImpTmpBo batch = new SysImpTmpBo();
        batch.setImpId("IMP_SELECT");
        batch.setChkRslt("2");
        batch.setSaveRslt("0");
        batch.setResultJson(ReflectionTestUtils.invokeMethod(service, "buildCheckResultJson",
                Arrays.asList(main, linked, other, failed), 3, 1, true, "company"));
        when(importMapper.queryBatchByImpId("IMP_SELECT")).thenReturn(batch);

        SecurityPoolExcelImportReq req = new SecurityPoolExcelImportReq();
        req.setImpId("IMP_SELECT");
        assertEquals("请先勾选要提交的调库项", assertThrows(BizException.class, () -> service.submitImport(req)).getMessage());
        req.setCheckItems(Collections.emptyList());
        assertEquals("请先勾选要提交的调库项", assertThrows(BizException.class, () -> service.submitImport(req)).getMessage());
        failed.setCanAdjust(true);
        req.setCheckItems(Collections.singletonList(failed));
        assertTrue(assertThrows(BizException.class, () -> service.submitImport(req)).getMessage().contains("未通过校验"));
        req.setCheckItems(Arrays.asList(main, main));
        assertTrue(assertThrows(BizException.class, () -> service.submitImport(req)).getMessage().contains("来源导入明细不一致"));
        verify(importMapper, never()).editBatchSaveResult(any());

        main.setFlowId(112L);
        req.setCheckItems(Collections.singletonList(main));
        List<SecurityPoolExcelImportCheckItemDto> selected = ReflectionTestUtils.invokeMethod(
                service, "filterSubmittableCheckItems", req, batch, null);
        assertEquals(1, selected.size());
        assertEquals(Long.valueOf(10L), selected.get(0).getSourceItemId());
        assertEquals(Long.valueOf(112L), selected.get(0).getFlowId());
    }

    /** 证券和主体从 87639 个可调整项中跨页勾选 11 项，只查、只提交、只回写对应行 */
    @Test
    public void pagedSubmitShouldOnlyReadAndSaveElevenSelectedResults() throws Exception {
        ObjectMapper json = new ObjectMapper();
        ExcelImportCheckSnapshotMapper snapshots = mock(ExcelImportCheckSnapshotMapper.class);
        ExcelImportCheckSnapshotService snapshotService = new ExcelImportCheckSnapshotService();
        ReflectionTestUtils.setField(snapshotService, "objectMapper", json);
        ReflectionTestUtils.setField(snapshotService, "excelImportCheckSnapshotMapper", snapshots);
        ReflectionTestUtils.setField(service, "excelImportCheckSnapshotService", snapshotService);
        BitSet passed = new BitSet();
        passed.set(0, 87639);
        SecurityCheckPageIndex index = new SecurityCheckPageIndex();
        index.recordId(0, 100001L);
        index.setPassed(passed.toByteArray());
        ExcelImportCheckSnapshotService.SnapshotSummary summary = new ExcelImportCheckSnapshotService.SnapshotSummary();
        summary.setCheckVersion("20261216174359001");
        summary.setCheckPassCount(87639);
        summary.setSecurityPageIndex(index);
        summary.setFirstResultId(100001L);
        summary.setLastResultId(187639L);
        for (String type : Arrays.asList("company", "security")) {
            boolean bond = "security".equals(type);
            SysImpTmpBo batch = new SysImpTmpBo();
            batch.setId(bond ? 22L : 11L);
            batch.setImpId("IMP_11_" + type);
            batch.setOptionJson("{\"importType\":\"" + type + "\"}");
            batch.setChkRslt("1");
            batch.setTotalCount(87639);
            batch.setPassCount(87639);
            batch.setFailCount(0);
            batch.setResultJson(json.writeValueAsString(summary));
            when(importMapper.queryBatchByImpId(batch.getImpId())).thenReturn(batch);
            List<Long> sourceIds = new ArrayList<>();
            List<Long> resultIds = new ArrayList<>();
            List<String> selection = new ArrayList<>();
            List<SysImpTmpChkDetlBo> results = new ArrayList<>();
            List<SysImpTmpDetlBo> sources = new ArrayList<>();
            for (int i = 0; i < 11; i++) {
                long sourceId = 1L + i * 8763L;
                String code = bond ? (110001 + i) + ".SH" : "C" + (10001 + i);
                SecurityPoolExcelImportCheckItemDto item = selectionItem(sourceId, 23L, "manual", true);
                item.setSourceSecurityCode(code);
                item.setSecurityCode(code);
                item.setFlowId(112L);
                item.setFlowKey("bond:no-approval");
                SysImpTmpChkDetlBo row = new SysImpTmpChkDetlBo();
                row.setId(100000L + sourceId);
                row.setSourceItemId(sourceId);
                row.setFlowPrimary(true);
                row.setSnapshotJson(json.writeValueAsString(item));
                results.add(row);
                resultIds.add(row.getId());
                selection.add(row.getId().toString());
                SysImpTmpDetlBo source = new SysImpTmpDetlBo();
                source.setId(sourceId);
                source.setFld001(code);
                source.setFld009("23");
                source.setChkRslt("1");
                sources.add(source);
                sourceIds.add(sourceId);
            }
            when(snapshots.queryCheckItemListByIds(batch.getId(), summary.getCheckVersion(), resultIds)).thenReturn(results);
            if (bond) when(importMapper.queryItemsByIds(batch.getImpId(), sourceIds)).thenReturn(sources);
            SecurityPoolExcelImportReq req = new SecurityPoolExcelImportReq();
            req.setImpId(batch.getImpId());
            req.setCheckVersion(summary.getCheckVersion());
            req.setCurrentUserId("1");
            req.setSelectAllResults(false);
            req.setSelectionResultIds(selection);
            service.submitImport(req);
            verify(snapshots).queryCheckItemListByIds(batch.getId(), summary.getCheckVersion(), resultIds);
            verify(importMapper).queryBatchByImpId(batch.getImpId());
            verify(importMapper, times(bond ? 1 : 0)).queryItemsByIds(eq(batch.getImpId()), anyList());
            verify(importMapper).editItemSaveResultByIds(eq(batch.getImpId()), eq(sourceIds), any());
            verify(importMapper).editBatchSaveResult(batch);
        }
        verify(snapshots, never()).queryCheckItemList(anyLong(), anyString(), anyLong(), anyLong(), any(), anyBoolean());
        verify(importMapper, never()).queryBatchItemList(anyString());
        ArgumentCaptor<List<ForbiddenPoolAdjustSubmitReq>> companies = ArgumentCaptor.forClass(List.class);
        ArgumentCaptor<List<SecurityPoolAdjustSubmitReq>> bonds = ArgumentCaptor.forClass(List.class);
        verify(batchCompanyAdjustSubmitService).submit(companies.capture());
        verify(batchSecurityAdjustSubmitService).submit(bonds.capture(), any(), eq(false));
        assertEquals(11, companies.getValue().size());
        assertEquals(11, bonds.getValue().size());
    }

    /** 只勾选配套项时，主体和证券均只提交该项，并使用来源主项的默认流程 */
    @Test
    public void submitImportShouldStartFlowOnSelectedCompanionWithoutSubmittingOriginal() {
        SecurityPoolExcelImportCheckItemDto main = selectionItem(10L, 23L, "manual", true);
        main.setSelectedFlowKey("bond:no-approval");
        main.setFlowId(112L);
        main.setFlowKey("bond:no-approval");
        main.setFlowType("normalInbound");
        SecurityPoolExcelImportCheckItemDto linked = selectionItem(10L, 17L, "linkage", true);
        SecurityPoolExcelImportReq req = new SecurityPoolExcelImportReq();
        req.setCurrentUserId("1");

        for (String type : Arrays.asList("company", "security")) {
            SysImpTmpBo batch = new SysImpTmpBo();
            batch.setImpId("IMP_SELECT_" + type);
            batch.setOptionJson("{\"importType\":\"" + type + "\"}");
            batch.setChkRslt("1");
            batch.setSaveRslt("0");
            String code = "company".equals(type) ? "C10003" : "110001.SH";
            main.setSecurityCode(code);
            main.setSourceSecurityCode(code);
            linked.setSecurityCode(code);
            linked.setSourceSecurityCode(code);
            batch.setResultJson(ReflectionTestUtils.invokeMethod(service, "buildCheckResultJson",
                    Arrays.asList(main, linked), 2, 0, true, type));
            when(importMapper.queryBatchByImpId(batch.getImpId())).thenReturn(batch);
            if ("security".equals(type)) {
                SysImpTmpDetlBo source = new SysImpTmpDetlBo();
                source.setId(10L);
                source.setFld001(code);
                source.setChkRslt("1");
                source.setFld009("23");
                when(importMapper.queryItemsByIds(batch.getImpId(), Collections.singletonList(10L))).thenReturn(Collections.singletonList(source));
                when(batchSecurityCheckService.loadExcelRatingCandidates(eq(Collections.singletonList(code)), anyList()))
                        .thenReturn(new BatchSecurityCheckData());
            }
            req.setImpId(batch.getImpId());
            req.setCheckItems(Collections.singletonList(linked));
            service.submitImport(req);
            verify(importMapper).editItemSaveResultByIds(eq(batch.getImpId()), eq(Collections.singletonList(10L)), any());
        }
        ArgumentCaptor<List<ForbiddenPoolAdjustSubmitReq>> companyRequests = ArgumentCaptor.forClass(List.class);
        ArgumentCaptor<List<SecurityPoolAdjustSubmitReq>> bondRequests = ArgumentCaptor.forClass(List.class);
        verify(batchCompanyAdjustSubmitService).submit(companyRequests.capture());
        verify(batchSecurityAdjustSubmitService).submit(bondRequests.capture(), any(), eq(false));
        List<ForbiddenPoolAdjustSubmitReq.AdjustItem> companyItems = companyRequests.getValue().get(0).getItems();
        List<SecurityPoolAdjustSubmitReq.AdjustItem> bondItems = bondRequests.getValue().get(0).getItems();
        assertEquals(1, companyItems.size());
        assertEquals(1, bondItems.size());
        assertEquals(Long.valueOf(17L), companyItems.get(0).getTargetPoolId());
        assertEquals(Long.valueOf(17L), bondItems.get(0).getTargetPoolId());
        assertEquals("manual", companyItems.get(0).getItemTag());
        assertEquals("manual", bondItems.get(0).getItemTag());
        assertEquals(Long.valueOf(112L), companyItems.get(0).getFlowId());
        assertEquals(Long.valueOf(112L), bondItems.get(0).getFlowId());
    }

    /** 只选同券关联市场时，沿用来源流程且通过实际提交的同券复核 */
    @Test
    public void submitSecurityImportShouldAllowRelatedMarketsWithoutOriginal() {
        SysImpTmpBo batch = new SysImpTmpBo();
        batch.setImpId("IMP_RELATED_ONLY");
        batch.setOptionJson("{\"importType\":\"security\"}");
        batch.setChkRslt("1");
        batch.setSaveRslt("0");
        SecurityPoolExcelImportCheckItemDto main = selectionItem(10L, 23L, "manual", true);
        main.setSecurityCode("A.IB");
        main.setSelectedFlowKey("bond:normal");
        main.setFlowId(112L);
        main.setFailReasons(Collections.singletonList("债券已到期"));

        SecurityPoolExcelImportCheckItemDto relatedB = selectionItem(10L, 23L, "related", true);
        relatedB.setSecurityCode("A.SH");
        SecurityPoolExcelImportCheckItemDto relatedC = selectionItem(10L, 23L, "related", true);
        relatedC.setSecurityCode("A.SZ");
        List<SecurityPoolExcelImportCheckItemDto> snapshot = Arrays.asList(main, relatedB, relatedC);
        snapshot.forEach(item -> item.setSourceSecurityCode("A.IB"));
        batch.setResultJson(ReflectionTestUtils.invokeMethod(service, "buildCheckResultJson",
                snapshot, 3, 0, true, "security"));
        when(importMapper.queryBatchByImpId(batch.getImpId())).thenReturn(batch);

        SysImpTmpDetlBo source = new SysImpTmpDetlBo();
        source.setId(10L);
        source.setFld001("A.IB");
        source.setFld009("23");
        source.setChkRslt("1");
        when(importMapper.queryItemsByIds(batch.getImpId(), Collections.singletonList(10L))).thenReturn(Collections.singletonList(source));
        when(batchSecurityCheckService.loadExcelRatingCandidates(eq(Collections.singletonList("A.IB")), anyList()))
                .thenReturn(new BatchSecurityCheckData());

        SecurityPoolExcelImportReq req = new SecurityPoolExcelImportReq();
        req.setImpId(batch.getImpId());
        req.setCurrentUserId("1");
        req.setCheckItems(Arrays.asList(relatedB, relatedC));
        service.submitImport(req);

        ArgumentCaptor<List<SecurityPoolAdjustSubmitReq>> requests = ArgumentCaptor.forClass(List.class);
        verify(batchSecurityAdjustSubmitService).submit(requests.capture(), any(), eq(false));
        SecurityPoolAdjustSubmitReq submitted = requests.getValue().get(0);
        List<SecurityPoolAdjustSubmitReq.AdjustItem> items = submitted.getItems();
        assertEquals(2, items.size());
        assertEquals("A.SH", items.get(0).getSecurityCode());
        assertEquals("manual", items.get(0).getItemTag());
        assertEquals(Long.valueOf(112L), items.get(0).getFlowId());
        assertEquals("A.SZ", items.get(1).getSecurityCode());
        assertEquals("related", items.get(1).getItemTag());

        SecurityPoolAdjustService adjustService = new SecurityPoolAdjustService();
        ReflectionTestUtils.setField(adjustService, "securityPoolAdjustMapper", mock(SecurityPoolAdjustMapper.class));
        SecurityInfoBo mainSecurity = new SecurityInfoBo();
        mainSecurity.setWindCode("A.IB");
        ReflectionTestUtils.invokeMethod(adjustService, "validateRelatedInboundItemsOnSubmit", submitted, mainSecurity, null);
    }

    private SecurityPoolExcelImportCheckItemDto selectionItem(Long sourceItemId, Long poolId, String itemTag,
                                                              boolean canAdjust) {
        SecurityPoolExcelImportCheckItemDto item = new SecurityPoolExcelImportCheckItemDto();
        item.setSourceItemId(sourceItemId);
        item.setTargetPoolId(poolId);
        item.setSecurityCode("C10003");
        item.setAdjustMode("调入");
        item.setItemTag(itemTag);
        item.setCanAdjust(canAdjust);
        return item;
    }

    @Test
    public void checkImport_PassWhenSecurityOkAndNotInPool() {
        assertSecurityImportWithTips(Collections.emptyList(), "110001.SH");
    }

    @Test
    public void checkAndSubmitShouldKeepWarningsAndAcceptOriginallyFailedSecurity() {
        assertSecurityImportWithTips(Arrays.asList("证券当前在调入限制池中：债券禁止库", "证券当前在禁止池中"),
                "110001.sh");
    }

    /** 自选主体按本次批量查询的结果匹配历史编码 */
    @Test
    public void submitShouldResolveLegacySelfSelectedCompanyCode() {
        SecurityInfoBo master = new SecurityInfoBo();
        master.setWindCode("ABS1");
        master.setSecurityType("abs");
        master.setAbsFlag(1);
        BatchSecurityCheckData data = new BatchSecurityCheckData();
        data.securities.put("ABS1", master);
        SelfSelectedRightsHolderDto candidate = new SelfSelectedRightsHolderDto();
        candidate.setCompanyCode("C001");
        candidate.setCompanyName("测试权益人");
        data.selfSelectedCompanies.put("C001", candidate);
        SysImpTmpDetlBo item = new SysImpTmpDetlBo();
        item.setFld001("ABS1");
        item.setFld013("c001");
        SecurityPoolAdjustSubmitReq req = new SecurityPoolAdjustSubmitReq();

        ReflectionTestUtils.invokeMethod(service, "applyImportedRatingCompany", req, item, data);

        assertEquals("C001", req.getSelfSelectedRightsHolderCode());
        assertEquals("测试权益人", req.getSelectedRatingCompany().getCompanyName());
    }

    /** 同批 ABS 多主体全部作为不可调整行返回，其他独立证券仍通过 */
    @Test
    public void conflictingAbsRowsShouldReturnReasonsWithoutAbortingImportCheck() {
        AbsIdentityService identity = new AbsIdentityService();
        ReflectionTestUtils.setField(service, "absIdentityService", identity);
        SecurityInfoBo abs = new SecurityInfoBo();
        abs.setWindCode("ABS1");
        abs.setSecurityType("abs");
        abs.setAbsFlag(1);
        RelatedRatingCompanyDto first = new RelatedRatingCompanyDto();
        first.setCompanyCode("A");
        RelatedRatingCompanyDto second = new RelatedRatingCompanyDto();
        second.setCompanyCode("B");
        BatchSecurityCheckData data = new BatchSecurityCheckData();
        data.securities.put("ABS1", abs);
        data.excelSecurityCodes.put("ABS1", "ABS1");
        data.ratingCompanies.put("ABS1", Arrays.asList(first, second));
        when(batchSecurityCheckService.loadExcelCheckData(anyList(), eq(false))).thenReturn(data);
        when(batchSecurityCheckService.findConflictingAbsCodes(anyList(), eq(data))).thenCallRealMethod();
        InvestmentPoolBo pool = new InvestmentPoolBo();
        pool.setId(101L);
        when(importMapper.queryEnabledLeafPoolByParentAndChildName("父池", "子池", true)).thenReturn(pool);
        InvestmentPoolBo otherPool = new InvestmentPoolBo();
        otherPool.setId(102L);
        when(importMapper.queryEnabledLeafPoolByParentAndChildName("父池", "另一子池", true)).thenReturn(otherPool);
        List<SysImpTmpDetlBo> rows = new ArrayList<>();
        for (int index = 0; index < 3; index++) {
            SysImpTmpDetlBo row = new SysImpTmpDetlBo();
            row.setId((long) index + 1);
            row.setFld001(index == 2 ? "OTHER" : "ABS1");
            row.setFld003("父池");
            row.setFld004(index == 1 ? "另一子池" : "子池");
            if (index < 2) row.setFld011(index == 0 ? "A" : "B");
            rows.add(row);
        }
        when(batchSecurityCheckService.checkExcelItem(any(), any())).thenAnswer(invocation -> {
            AdjustCheckDto.CheckResultItem item = new AdjustCheckDto.CheckResultItem();
            item.setItemTag("manual");
            item.setCanAdjust(true);
            AdjustCheckDto result = new AdjustCheckDto();
            result.setItems(Collections.singletonList(item));
            return result;
        });
        SecurityPoolExcelImportService.SecurityImportCheckResult checked = ReflectionTestUtils.invokeMethod(service,
                "checkSecurityImport", rows, true, false, "1", new Date());
        List<SecurityPoolExcelImportCheckItemDto> result = checked.items;
        assertEquals(3, result.size());
        for (SecurityPoolExcelImportCheckItemDto item : result.subList(0, 2)) {
            assertTrue(!item.isCanAdjust());
            assertTrue(item.getFailReasons().get(0).contains("同批申请中选择了不同主体"));
        }
        assertTrue(result.get(2).isCanAdjust());
        assertEquals("2", rows.get(0).getChkRslt());
        assertEquals("2", rows.get(1).getChkRslt());
        assertEquals("1", rows.get(2).getChkRslt());

        // 一行的池名称错误不掩盖同一 ABS 的不同主体选择
        rows.get(1).setFld004(null);
        checked = ReflectionTestUtils.invokeMethod(service,
                "checkSecurityImport", rows, true, false, "1", new Date());
        result = checked.items;
        assertEquals(3, result.size());
        assertTrue(result.get(0).getFailReasons().get(0).contains("同批申请中选择了不同主体"));
        assertTrue(result.get(1).getFailReasons().contains("子池名称为空"));
        assertTrue(result.get(2).isCanAdjust());

        // 只有后出现的同码同子池行失败，大小写与外围空格不影响去重
        rows.get(1).setFld001(" abs1 ");
        rows.get(1).setFld004(" 子池 ");
        checked = ReflectionTestUtils.invokeMethod(service,
                "checkSecurityImport", rows, true, false, "1", new Date());
        result = checked.items;
        assertEquals(3, result.size());
        assertTrue(result.get(0).isCanAdjust());
        assertFalse(result.get(1).isCanAdjust());
        assertEquals(Collections.singletonList("Excel 内相同证券代码与子池重复"), result.get(1).getFailReasons());
        assertTrue(result.get(2).isCanAdjust());
        assertEquals("1", rows.get(0).getChkRslt());
        assertEquals("2", rows.get(1).getChkRslt());
        assertEquals("Excel 内相同证券代码与子池重复", rows.get(1).getChkDscr());
    }

    /** 证券导入复用同池关联结果，不占用其他目标池的明细 */
    @Test
    public void securityImportReusesExpandedMarketsOnlyWithinTargetPool() {
        InvestmentPoolBo firstPool = new InvestmentPoolBo();
        firstPool.setId(101L);
        InvestmentPoolBo secondPool = new InvestmentPoolBo();
        secondPool.setId(102L);
        when(importMapper.queryEnabledLeafPoolByParentAndChildName("父池", "子池", true)).thenReturn(firstPool);
        when(importMapper.queryEnabledLeafPoolByParentAndChildName("父池", "另一子池", true)).thenReturn(secondPool);
        when(batchSecurityCheckService.loadExcelCheckData(anyList(), eq(false))).thenReturn(new BatchSecurityCheckData());
        List<String> codes = Arrays.asList("A.IB", "A.SH", "A.SZ");
        List<SysImpTmpDetlBo> rows = new ArrayList<>();
        for (String code : Arrays.asList("A.IB", "A.SH", "A.SZ", "A.SH")) {
            SysImpTmpDetlBo row = new SysImpTmpDetlBo();
            row.setId(rows.size() + 1L);
            row.setRowNo(rows.size() + 2);
            row.setFld001(code);
            row.setFld003("父池");
            row.setFld004(rows.size() == 3 ? "另一子池" : "子池");
            rows.add(row);
        }
        when(batchSecurityCheckService.checkExcelItem(any(), any())).thenAnswer(call -> {
            AdjustCheckReq request = call.getArgument(0);
            List<AdjustCheckDto.CheckResultItem> resultItems = new ArrayList<>();
            for (String code : codes) {
                AdjustCheckDto.CheckResultItem resultItem = new AdjustCheckDto.CheckResultItem();
                resultItem.setSecurityCode(code);
                resultItem.setTargetPoolId(request.getItems().get(0).getTargetPoolId());
                resultItem.setAdjustMode("调入");
                resultItem.setItemTag(code.equals(request.getSecurityCode()) ? "manual" : "related");
                resultItem.setCanAdjust(true);
                resultItem.setFailReasons("A.SZ".equals(code) ? Collections.singletonList("债券已到期") : Collections.emptyList());
                resultItems.add(resultItem);
            }
            AdjustCheckDto result = new AdjustCheckDto();
            result.setItems(resultItems);
            return result;
        });

        SecurityPoolExcelImportService.SecurityImportCheckResult expanded = ReflectionTestUtils.invokeMethod(service,
                "checkSecurityImport", rows, true, true, "1", new Date());
        assertEquals(6, expanded.items.size());
        assertTrue(expanded.items.subList(0, 3).stream().allMatch(item -> item.getSourceItemId() == 1L));
        assertEquals(Collections.singletonList("债券已到期"), expanded.items.get(2).getFailReasons());
        assertEquals("已并入第2行同券组", rows.get(2).getChkDscr());
        assertEquals(Long.valueOf(102L), expanded.items.get(3).getTargetPoolId());
        verify(batchSecurityCheckService, times(2)).checkExcelItem(any(), any());

        SecurityPoolExcelImportService.SecurityImportCheckResult manual = ReflectionTestUtils.invokeMethod(service,
                "checkSecurityImport", rows, true, false, "1", new Date());
        assertEquals(4, manual.items.size());
        assertTrue(manual.items.stream().allMatch(item -> "manual".equals(item.getItemTag())));
    }

    /** 使用真实导入编排验证来源明细、校验快照和提交参数保持一致 */
    private void assertSecurityImportWithTips(List<String> tips, String inputCode) {
        SysImpTmpBo batch = new SysImpTmpBo();
        batch.setImpId("IMP3");
        batch.setFld001("in");
        batch.setSaveRslt("0");
        batch.setOpterId("1");
        batch.setOptionJson("{\"clearTarget\":false,\"allowLinkMutex\":false,\"importType\":\"security\"}");
        batch.setBizType("security_pool_excel");
        when(importMapper.queryBatchByImpId("IMP3")).thenReturn(batch);

        SysImpTmpDetlBo item = new SysImpTmpDetlBo();
        item.setId(10L);
        item.setImpId("IMP3");
        item.setFld001(inputCode);
        item.setFld003("信用债大库");
        item.setFld004("一级库");
        item.setChkRslt("0");
        List<SysImpTmpDetlBo> items = new ArrayList<>();
        items.add(item);
        when(importMapper.queryBatchItemList("IMP3")).thenReturn(items);

        InvestmentPoolBo pool = new InvestmentPoolBo();
        pool.setId(5L);
        pool.setPoolName("一级库");
        pool.setPoolType("credit_bond");
        pool.setLockFlag(0);
        pool.setBatchInFlowId(12L);
        pool.setBatchInFlowKey("bond:inbound");
        when(importMapper.queryEnabledLeafPoolByParentAndChildName("信用债大库", "一级库", true))
                .thenReturn(pool);

        AdjustCheckDto.CheckResultItem ri = new AdjustCheckDto.CheckResultItem();
        ri.setSecurityCode("110001.SH");
        ri.setSecurityShortName("测试债");
        ri.setSecurityType("bond");
        ri.setSourceSecurityCode("110001.SH");
        ri.setTargetPoolId(5L);
        ri.setPoolName("信用债大库/一级库");
        ri.setPoolType("credit_bond");
        ri.setAdjustMode("调入");
        ri.setItemTag("manual");
        ri.setAdjustGroupKey("5_调入");
        ri.setCanAdjust(true);
        ri.setFailReasons(new ArrayList<>(tips));
        AdjustCheckDto.FlowOption normal = new AdjustCheckDto.FlowOption();
        normal.setFlowId(12L);
        normal.setFlowKey("bond:inbound");
        normal.setFlowType("normalInbound");
        normal.setSelectable(true);
        ri.setFlowOptions(Collections.singletonList(normal));
        AdjustCheckDto checkDto = new AdjustCheckDto();
        checkDto.setItems(Collections.singletonList(ri));
        when(batchSecurityCheckService.checkExcelItem(any(AdjustCheckReq.class), any())).thenReturn(checkDto);
        BatchSecurityCheckData data = new BatchSecurityCheckData();
        data.excelSecurityCodes.put("110001.SH", "110001.SH");
        SecurityInfoBo master = new SecurityInfoBo();
        master.setWindCode("110001.SH");
        master.setSecurityType("bond");
        data.securities.put(master.getWindCode(), master);
        when(batchSecurityCheckService.loadExcelCheckData(anyList(), eq(false))).thenAnswer(invocation -> {
            List<AdjustCheckReq> checks = invocation.getArgument(0);
            assertEquals(inputCode, checks.get(0).getSecurityCode());
            checks.get(0).setSecurityCode(data.resolveExcelSecurityCode(inputCode));
            return data;
        });

        batch.setPassCount(1);
        batch.setFailCount(0);
        batch.setChkRslt("1");
        batch.setTotalCount(1);

        SecurityPoolExcelImportReq req = new SecurityPoolExcelImportReq();
        req.setImpId("IMP3");
        req.setCurrentUserId("1");
        req.setPageIndex(1);
        req.setPageSize(20);
        if (!tips.isEmpty()) {
            // 评级编辑后仍按上次通过的行还原勾选，排除另一行，不能参与去重和落库
            batch.setFld004("ratingEdited");
            item.setChkRslt("1");
            SysImpTmpDetlBo skipped = new SysImpTmpDetlBo();
            skipped.setId(11L);
            skipped.setFld001(inputCode);
            skipped.setFld003(item.getFld003());
            skipped.setFld004(item.getFld004());
            skipped.setChkRslt("1");
            items.add(skipped);
            batch.setTotalCount(2);
            req.setItemSelectionMode("passed");
            req.setItemSelectionIds(Collections.singletonList(11L));
            req.setDeferItemPage(true);
            when(importMapper.queryItemSelectionIds("IMP3", "passed")).thenReturn(Arrays.asList(10L, 11L));
            when(importMapper.queryItemSelectionIds("IMP3", "invalidated")).thenReturn(Arrays.asList(10L, 11L));
            when(importMapper.queryItemsByIds("IMP3", Collections.singletonList(10L))).thenReturn(Collections.singletonList(item));
        }
        when(importMapper.queryItemPage(anyString(), any(), any(), any()))
                .thenReturn(Collections.<SysImpTmpDetlBo>emptyList());

        SecurityPoolExcelImportDto dto = service.checkImport(req);
        assertNotNull(dto);
        verify(batchSecurityCheckService).checkExcelItem(any(AdjustCheckReq.class), any());
        verify(importMapper).editItemCheckResultList(eq("IMP3"), eq(Collections.singletonList(item)), any(Date.class));
        verify(importMapper).editBatchCheckResult(any(SysImpTmpBo.class));
        verify(forbiddenPoolAdjustService, never()).checkCompanyExcelAdjust(any(), any(), anyBoolean());
        assertEquals("1", item.getChkRslt());
        assertEquals("110001.SH", item.getFld001());
        assertEquals(1, dto.getCheckPassCount().intValue());
        assertEquals(0, dto.getCheckFailCount().intValue());
        assertEquals(items.size() - 1, dto.getPendingCount().intValue());
        assertEquals(null, batch.getFld004());
        if (tips.isEmpty()) {
            assertEquals(items.size(), dto.getItems().getTotal());
            assertEquals(1, dto.getItems().getPageIndex());
            assertEquals(20, dto.getItems().getPageSize());
            assertEquals("bond", dto.getItems().getRecords().get(0).getSecurityType());
            assertEquals("110001.SH", dto.getItems().getRecords().get(0).getSecurityCode());
            assertEquals(null, dto.getItems().getRecords().get(0).getSecurityName());
            verify(batchSecurityCheckService).completeExcelRatingCandidates(
                    eq(data), eq(Collections.singletonList("110001.SH")), eq(Collections.emptyList()));
        } else {
            assertEquals(null, dto.getItems());
            verify(importMapper).resetItemStatusByIds(eq("IMP3"), eq(Collections.singletonList(11L)), any(Date.class));
            verify(batchSecurityCheckService, never()).completeExcelRatingCandidates(any(), anyList(), anyList());
        }
        assertEquals("测试债", dto.getCheckItems().get(0).getSecurityShortName());
        verify(importMapper).queryBatchByImpId("IMP3");
        verify(importMapper, never()).queryItemPage(anyString(), any(), any(), any());
        verify(batchSecurityCheckService, never()).loadExcelRatingCandidates(anyList(), anyList());
        if (!tips.isEmpty()) {
            assertTrue(item.getChkDscr().contains("调整提示"));
            assertEquals(tips, dto.getCheckItems().get(0).getFailReasons());
            assertTrue(batch.getResultJson().contains("证券当前在禁止池中"));
            SecurityPoolExcelImportCheckItemDto chosen = dto.getCheckItems().get(0);
            assertEquals("batchInbound", chosen.getFlowType());
            chosen.setFlowType("normalInbound");
            chosen.setSelectedFlowKey("0_bond:inbound_1");
            req.setCheckItems(dto.getCheckItems());
            req.setCurrentUserName("测试研究员");
            SecurityPoolExcelImportDto submitted = service.submitImport(req);
            verify(batchSecurityCheckService).loadExcelRatingCandidates(
                    Collections.singletonList("110001.SH"), Collections.emptyList());
            verify(importMapper).editItemSaveResultByIds(eq("IMP3"), eq(Collections.singletonList(10L)), any(Date.class));
            verify(importMapper, never()).queryBatchItemList("IMP3");
            verify(importMapper, times(2)).queryItemsByIds("IMP3", Collections.singletonList(10L));
            ArgumentCaptor<List<SecurityPoolAdjustSubmitReq>> requests = ArgumentCaptor.forClass(List.class);
            verify(batchSecurityAdjustSubmitService).submit(requests.capture(), any(), eq(false));
            assertEquals(1, requests.getValue().size());
            assertEquals("110001.SH", requests.getValue().get(0).getSecurityCode());
            assertEquals("Excel导入", requests.getValue().get(0).getAdjustType());
            assertEquals(Long.valueOf(5), requests.getValue().get(0).getItems().get(0).getTargetPoolId());
            assertEquals("normalInbound", requests.getValue().get(0).getItems().get(0).getFlowType());
            assertEquals("0_bond:inbound_1", submitted.getCheckItems().get(0).getSelectedFlowKey());
            assertEquals(tips, submitted.getCheckItems().get(0).getFailReasons());
            assertEquals("batchInbound", service.queryTask(req).getCheckItems().get(0).getFlowType());
        }
    }

    /** Excel 保留单券快速候选和豁免信息，同时默认选择配置的批量流程 */
    @Test
    public void mapSecurityCheckResult_ShouldRecommendBatchAndKeepFastExemption() {
        InvestmentPoolBo pool = new InvestmentPoolBo();
        pool.setId(5L);
        pool.setBatchInFlowId(10L);
        pool.setBatchInFlowKey("bond:batch-inbound");
        pool.setBatchInFlowName("债券批量入库流程");
        AdjustCheckDto.FlowOption fast = new AdjustCheckDto.FlowOption();
        fast.setFlowId(11L);
        fast.setFlowKey("bond:simple-inbound");
        fast.setFlowType("simpleInbound");
        fast.setSelectable(true);
        fast.setRecommended(true);
        fast.setMaterialExemptionType("productSource");
        AdjustCheckDto.FlowOption normal = new AdjustCheckDto.FlowOption();
        normal.setFlowType("normalInbound");
        normal.setSelectable(true);
        AdjustCheckDto.CheckResultItem row = new AdjustCheckDto.CheckResultItem();
        row.setTargetPoolId(5L);
        row.setAdjustMode("调入");
        row.setItemTag("manual");
        row.setCanAdjust(true);
        row.setFlowOptions(Arrays.asList(fast, normal));
        row.setMaterialExemptionType("productSource");

        SecurityPoolExcelImportCheckItemDto result = ReflectionTestUtils.invokeMethod(service,
                "mapSecurityCheckResult", null, row, "108008901.IB", pool, "in");

        assertEquals(3, result.getFlowOptions().size());
        assertEquals("batchInbound", result.getFlowType());
        assertEquals("productSource", result.getMaterialExemptionType());
        assertEquals(Long.valueOf(10L), result.getFlowId());
        assertTrue(result.getFlowOptions().get(0).isRecommended());
        assertEquals(null, result.getFlowOptions().get(0).getMaterialExemptionType());
        assertEquals("productSource", result.getFlowOptions().get(1).getMaterialExemptionType());
        assertEquals(false, result.getFlowOptions().get(1).isRecommended());
        assertTrue(fast.isRecommended());
        verify(investmentPoolMapper, never()).queryPoolById(any());

        row.setCanAdjust(false);
        SecurityPoolExcelImportCheckItemDto failed = ReflectionTestUtils.invokeMethod(service,
                "mapSecurityCheckResult", null, row, "108008901.IB", pool, "in");
        assertEquals(2, failed.getFlowOptions().size());
    }

    /** 清空出库仅对未占用的 ABS 默认选择首个权益人 */
    @Test
    public void applyDefaultRatingCompany_ShouldDefaultOnlyAbsRightsHolder() {
        SecurityInfoBo absSecurity = new SecurityInfoBo();
        absSecurity.setAbsFlag(1);
        BatchSecurityCheckData data = new BatchSecurityCheckData();
        data.securities.put("ABS001.IB", absSecurity);
        data.ratingCompanies.put("ABS001.IB", buildRelatedCompanies("RIGHTS_FIRST", "RIGHTS_SECOND"));

        AdjustCheckReq absReq = new AdjustCheckReq();
        absReq.setSecurityCode("ABS001.IB");
        ReflectionTestUtils.invokeMethod(service, "applyClearRatingCompany", absReq, data);

        assertEquals("RIGHTS_FIRST", absReq.getRightsHolderCode());
        assertEquals(null, absReq.getGuarantorCode());

        BatchSecurityCheckData.Row occupied = new BatchSecurityCheckData.Row();
        occupied.setCompanyCode("OCCUPIED");
        data.absIdentities.put("ABS001.IB", Collections.singletonList(occupied));
        absReq.setRightsHolderCode(null);
        ReflectionTestUtils.invokeMethod(service, "applyClearRatingCompany", absReq, data);
        assertEquals("OCCUPIED", absReq.getSelfSelectedRightsHolderCode());

        SecurityInfoBo normalSecurity = new SecurityInfoBo();
        normalSecurity.setAbsFlag(0);
        normalSecurity.setGuarantFlag(1);
        data.securities.put("BOND001.IB", normalSecurity);
        data.ratingCompanies.put("BOND001.IB", buildRelatedCompanies("GUARANTOR_FIRST", "GUARANTOR_SECOND"));

        SecurityPoolAdjustSubmitReq normalReq = new SecurityPoolAdjustSubmitReq();
        normalReq.setSecurityCode("BOND001.IB");
        ReflectionTestUtils.invokeMethod(service, "applyDefaultRatingCompany", normalReq, data, Collections.emptyMap());

        assertEquals(null, normalReq.getGuarantorCode());
        assertEquals(null, normalReq.getRightsHolderCode());
    }

    /** 上传时初始化担保人首项，ABS 担保人和权益人分别保存 */
    @Test
    public void uploadShouldDefaultGuarantorInBothBondTypes() {
        BatchSecurityCheckData data = new BatchSecurityCheckData();
        SecurityInfoBo abs = new SecurityInfoBo();
        abs.setWindCode("ABS001.IB");
        abs.setAbsFlag(1);
        abs.setGuarantFlag(1);
        data.securities.put("ABS001.IB", abs);
        data.ratingCompanies.put("ABS001.IB", buildRelatedCompanies("G1", "G2"));
        SecurityInfoBo bond = new SecurityInfoBo();
        bond.setWindCode("BOND001.IB");
        bond.setGuarantFlag(1);
        bond.setGuarantorId("G2");
        data.securities.put("BOND001.IB", bond);
        data.ratingCompanies.put("BOND001.IB", buildRelatedCompanies("G1", "G2"));
        when(batchSecurityCheckService.loadExcelRatingCandidates(anyList(), anyList())).thenReturn(data);
        SysImpTmpDetlBo absItem = new SysImpTmpDetlBo();
        absItem.setFld001("ABS001.IB");
        SysImpTmpDetlBo bondItem = new SysImpTmpDetlBo();
        bondItem.setFld001("BOND001.IB");

        ReflectionTestUtils.invokeMethod(service, "initializeRatingCompanies", Arrays.asList(absItem, bondItem));

        assertEquals("1", absItem.getFld015());
        assertEquals("1", absItem.getFld016());
        assertEquals("1", bondItem.getFld015());
        assertEquals("0", bondItem.getFld016());
        assertEquals("G1", absItem.getFld020());
        assertEquals("G1", absItem.getFld011());
        assertEquals("G2", bondItem.getFld011());
        assertEquals(null, bondItem.getFld020());
    }

    /** 导入明细空选行不取主档历史评分 */
    @Test
    public void importedRowsShouldKeepEmptyRatingWhenUnselected() {
        BatchSecurityCheckData data = new BatchSecurityCheckData();
        SecurityPoolExcelImportItemDto empty = new SecurityPoolExcelImportItemDto();
        empty.setSecurityCode("ABS2");
        SecurityInfoBo bond = new SecurityInfoBo();
        bond.setWindCode("ABS2");
        bond.setAbsFlag(1);
        bond.setInnerIssuerRating("2");
        data.securities.put("ABS2", bond);
        ReflectionTestUtils.invokeMethod(service, "fillLoadedRatingCompanies", Collections.singletonList(empty), data);
        assertEquals(null, empty.getRatingCompanyInnerRating());
    }

    /** ABS 导入按行分别传递担保人编码和普通权益人编码 */
    @Test
    public void applyImportedRatingCompanyShouldKeepAbsGuarantorSeparate() {
        SecurityInfoBo security = new SecurityInfoBo();
        security.setWindCode("ABS001.IB");
        security.setAbsFlag(1);
        security.setGuarantFlag(1);
        BatchSecurityCheckData data = new BatchSecurityCheckData();
        data.securities.put("ABS001.IB", security);
        data.ratingCompanies.put("ABS001.IB", buildRelatedCompanies("RIGHTS", "GUARANTOR"));
        SysImpTmpDetlBo item = new SysImpTmpDetlBo();
        item.setFld001("ABS001.IB");
        item.setFld011("RIGHTS");
        item.setFld020("GUARANTOR");
        AdjustCheckReq check = new AdjustCheckReq();
        check.setSecurityCode("ABS001.IB");

        ReflectionTestUtils.invokeMethod(service, "applyImportedRatingCompany", check, item, data);
        SecurityPoolAdjustSubmitReq submit = new SecurityPoolAdjustSubmitReq();
        ReflectionTestUtils.invokeMethod(service, "applyImportedRatingCompany", submit, item, data);

        assertEquals("RIGHTS", check.getRightsHolderCode());
        assertEquals("GUARANTOR", check.getGuarantorCode());
        assertEquals("RIGHTS", submit.getRightsHolderCode());
        assertEquals("GUARANTOR", submit.getGuarantorCode());

        // 清空权益人后仍保留单独选择的担保人，校验和提交都不再补首项
        item.setFld011(null);
        ReflectionTestUtils.invokeMethod(service, "applyImportedRatingCompany", check, item, data);
        ReflectionTestUtils.invokeMethod(service, "applyImportedRatingCompany", submit, item, data);
        assertEquals(null, check.getRightsHolderCode());
        assertEquals(null, submit.getSelectedRatingCompany().getCompanyCode());
        assertEquals(null, submit.getSelectedRatingCompany().getInnerRating());
        assertEquals("GUARANTOR", submit.getGuarantorCode());
        item.setFld020(null);
        assertThrows(BizException.class, () -> ReflectionTestUtils.invokeMethod(
                service, "applyImportedRatingCompany", submit, item, data));
    }

    /** 构造已按关联主体接口顺序返回的测试数据。 */
    private List<RelatedRatingCompanyDto> buildRelatedCompanies(String firstCode, String secondCode) {
        RelatedRatingCompanyDto first = new RelatedRatingCompanyDto();
        first.setCompanyCode(firstCode);
        RelatedRatingCompanyDto second = new RelatedRatingCompanyDto();
        second.setCompanyCode(secondCode);
        List<RelatedRatingCompanyDto> companies = new ArrayList<>();
        companies.add(first);
        companies.add(second);
        return companies;
    }

    @Test
    public void queryTask_NotFound_Throws() {
        when(importMapper.queryBatchByImpId("NOPE")).thenReturn(null);
        SecurityPoolExcelImportReq req = new SecurityPoolExcelImportReq();
        req.setImpId("NOPE");
        try {
            service.queryTask(req);
            fail();
        } catch (BizException e) {
            assertEquals("导入批次不存在或已取消", e.getMessage());
        }
    }
}
