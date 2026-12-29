package com.znty.rrs.service;

import com.znty.rrs.common.enums.RelationType;
import com.znty.rrs.entity.bo.FlowDefinitionBo;
import com.znty.rrs.entity.bo.AdjustSecuritySnapshotCrmwBo;
import com.znty.rrs.entity.bo.InvestmentPoolBo;
import com.znty.rrs.entity.bo.IpAdjustLogBo;
import com.znty.rrs.entity.bo.SecurityInfoBo;
import com.znty.rrs.entity.crmwpooladjust.AdjustCheckDto;
import com.znty.rrs.entity.crmwpooladjust.AdjustSharedData;
import com.znty.rrs.entity.crmwpooladjust.CrmwPoolAdjustReq;
import com.znty.rrs.entity.crmwpooladjust.CrmwPoolAdjustSubmitReq;
import com.znty.rrs.entity.crmwpooladjust.SecurityInfoDetailDto;
import com.znty.rrs.exception.BizException;
import com.znty.rrs.mapper.CrmwPoolAdjustMapper;
import com.znty.rrs.mapper.FlowMapper;
import com.znty.rrs.mapper.SecurityPoolAdjustMapper;
import org.junit.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

import java.lang.reflect.Constructor;
import java.math.BigDecimal;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * CRMW 池调库服务单元测试。
 *
 * <p>覆盖报告必填校验（{@code checkReportRequired}）与 CRMW组合校验（调入/调出均按凭证+标的组合判断在池），
 * 确认 CRMW 链路与证券池链路同构，并落实 CRMW 链路特有的组合键校验。
 */
public class CrmwPoolAdjustServiceTest {

    /** CRMW 新申请读取当前主档，历史查询仍可回填最近快照 */
    @Test
    public void querySecurityDetailShouldUseMasterOnlyForNewAdjustment() {
        CrmwPoolAdjustMapper mapper = mock(CrmwPoolAdjustMapper.class);
        SecurityPoolAdjustMapper securityMapper = mock(SecurityPoolAdjustMapper.class);
        SecurityPoolAdjustService securityService = new SecurityPoolAdjustService();
        ReflectionTestUtils.setField(securityService, "securityPoolAdjustMapper", securityMapper);
        CrmwPoolAdjustService service = AbsIdentityTestSupport.withIdentity(new CrmwPoolAdjustService());
        ReflectionTestUtils.setField(service, "crmwPoolAdjustMapper", mapper);
        ReflectionTestUtils.setField(service, "securityPoolAdjustService", securityService);
        ReflectionTestUtils.setField(service, "securityPoolAdjustMapper", securityMapper);
        ReflectionTestUtils.setField(service, "securityMarketService", mock(SecurityMarketService.class));

        SecurityInfoDetailDto master = new SecurityInfoDetailDto();
        master.setWindCode("BOND001");
        master.setSecurityType("mtn");
        master.setCouponRate("3.2");
        master.setDateExistsStr("2年");
        master.setDelistDate("20261126");
        SecurityInfoDetailDto snapshot = new SecurityInfoDetailDto();
        snapshot.setCouponRate("3.8");
        snapshot.setDateExistsStr("5年");
        when(mapper.querySecurityDetail("BOND001")).thenReturn(master);
        when(mapper.queryLatestSecuritySnapshotDetailByWindCode("BOND001")).thenReturn(snapshot);

        CrmwPoolAdjustReq req = new CrmwPoolAdjustReq();
        req.setSecurityCode("BOND001");
        req.setNewAdjustment(true);
        SecurityInfoDetailDto detail = service.querySecurityDetail(req);
        assertThat(detail.getCouponRate()).isEqualTo("3.2");
        assertThat(detail.getDateExistsStr()).isEqualTo("2年");
        verify(mapper, never()).queryLatestSecuritySnapshotDetailByWindCode("BOND001");

        req.setNewAdjustment(false);
        req.setAdjustLogId(123L);
        SecurityInfoDetailDto history = service.querySecurityDetail(req);
        assertThat(history.getCouponRate()).isEqualTo("3.8");
        assertThat(history.getDateExistsStr()).isEqualTo("2年");
        verify(mapper).querySecuritySnapshotDetailByAdjustLogId(123L, "BOND001");

        when(mapper.querySecuritySnapshotDetailByAdjustLogId(123L, "BOND001")).thenReturn(snapshot);
        assertThat(service.querySecurityDetail(req).getDateExistsStr()).isEqualTo("5年");

        snapshot.setDateExistsStr(null);
        assertThat(service.querySecurityDetail(req).getDateExistsStr()).isNull();
    }

    /** CRMW 标的证券应复用证券池调库的评级主体校验口径。 */
    @Test
    public void applySelectedGuarantorGradeShouldUseLatestGrade() {
        SecurityPoolAdjustService securityPoolAdjustService = mock(SecurityPoolAdjustService.class);
        CrmwPoolAdjustService service = AbsIdentityTestSupport.withIdentity(new CrmwPoolAdjustService());
        ReflectionTestUtils.setField(service, "securityPoolAdjustService", securityPoolAdjustService);
        SecurityInfoBo securityInfo = new SecurityInfoBo();
        securityInfo.setWindCode("BOND001");
        when(securityPoolAdjustService.applySelectedRatingCompany(
                securityInfo, "C10008", null, null)).thenAnswer(invocation -> {
                    securityInfo.setGuarantor("测试担保人");
                    securityInfo.setGuarantorId("C10008");
                    securityInfo.setInnerGuarantorRating("1");
                    return new SecurityPoolAdjustService.SelectedRatingCompanyData();
                });

        ReflectionTestUtils.invokeMethod(service, "applySelectedRatingCompany",
                securityInfo, "C10008", null, null);

        assertThat(securityInfo.getGuarantor()).isEqualTo("测试担保人");
        assertThat(securityInfo.getGuarantorId()).isEqualTo("C10008");
        assertThat(securityInfo.getInnerGuarantorRating()).isEqualTo("1");
    }

    /** CRMW 标的证券不允许提交不属于当前证券的评级主体。 */
    @Test
    public void applySelectedGuarantorGradeShouldRejectIneligibleGuarantor() {
        SecurityPoolAdjustService securityPoolAdjustService = mock(SecurityPoolAdjustService.class);
        CrmwPoolAdjustService service = AbsIdentityTestSupport.withIdentity(new CrmwPoolAdjustService());
        ReflectionTestUtils.setField(service, "securityPoolAdjustService", securityPoolAdjustService);
        SecurityInfoBo securityInfo = new SecurityInfoBo();
        securityInfo.setWindCode("BOND001");
        when(securityPoolAdjustService.applySelectedRatingCompany(
                securityInfo, "C10007", null, null))
                .thenThrow(new BizException("所选担保人不属于当前证券"));

        assertThatThrownBy(() -> ReflectionTestUtils.invokeMethod(
                service, "applySelectedRatingCompany", securityInfo, "C10007", null, null))
                .isInstanceOf(BizException.class)
                .hasMessage("所选担保人不属于当前证券");
    }

    /** CRMW 提交快照必须使用后端校验后的所选担保人 */
    @Test
    public void postSubmitProcessShouldUseSelectedGuarantorFromSharedData() throws Exception {
        CrmwPoolAdjustMapper mapper = mock(CrmwPoolAdjustMapper.class);
        CrmwPoolAdjustService service = AbsIdentityTestSupport.withIdentity(new CrmwPoolAdjustService());
        ReflectionTestUtils.setField(service, "crmwPoolAdjustMapper", mapper);
        SecurityInfoBo master = new SecurityInfoBo();
        master.setWindCode("BOND001");
        when(mapper.querySecurityBoByCode("BOND001")).thenReturn(master);

        SecurityInfoBo frontendInfo = new SecurityInfoBo();
        frontendInfo.setInnerGuarantorRating("前端旧评分");
        frontendInfo.setConvertValue(new BigDecimal("112.8123"));
        CrmwPoolAdjustSubmitReq req = new CrmwPoolAdjustSubmitReq();
        req.setSecurityCode("BOND001");
        req.setCrmwScode("CRMW001");
        req.setCrmwStype("crmw");
        req.setAdjusterId("1");
        req.setSecurityInfo(frontendInfo);

        SecurityInfoBo serverInfo = new SecurityInfoBo();
        serverInfo.setSecuritySource("temporary");
        serverInfo.setDelistDate("20991231");
        serverInfo.setDateExistsStr("2年");
        serverInfo.setGuarantor("当次选择担保人");
        serverInfo.setGuarantorId("C10008");
        serverInfo.setInnerGuarantorRating("1");
        Object shared = buildSubmitSharedData(serverInfo);

        ReflectionTestUtils.invokeMethod(service, "postSubmitProcess", req, shared,
                Collections.singletonList(100L));

        ArgumentCaptor<AdjustSecuritySnapshotCrmwBo> snapshotCaptor =
                ArgumentCaptor.forClass(AdjustSecuritySnapshotCrmwBo.class);
        verify(mapper).addAdjustSecuritySnapshotCrmw(snapshotCaptor.capture());
        assertThat(snapshotCaptor.getValue().getGuarantor()).isEqualTo("当次选择担保人");
        assertThat(snapshotCaptor.getValue().getGuarantorId()).isEqualTo("C10008");
        assertThat(snapshotCaptor.getValue().getInnerGuarantorRating()).isEqualTo("1");
        assertThat(snapshotCaptor.getValue().getDateExistsStr()).isEqualTo("2年");
        assertThat(snapshotCaptor.getValue().getConvertValue()).isEqualByComparingTo("112.8123");
    }

    /** 构建 CRMW 调库提交共享数据测试对象。 */
    private Object buildSubmitSharedData(SecurityInfoBo securityInfo) throws Exception {
        Class<?> sharedClass = Class.forName("com.znty.rrs.service.CrmwPoolAdjustService$SubmitSharedData");
        Constructor<?> constructor = sharedClass.getDeclaredConstructors()[0];
        constructor.setAccessible(true);
        return constructor.newInstance(
                securityInfo,
                new HashMap<Long, InvestmentPoolBo>(),
                Collections.<Long>emptySet(),
                new HashMap<Long, Map<String, List<Long>>>(),
                false,
                false,
                false,
                new HashMap<Long, Object>(),
                new CrmwPoolAdjustService.BatchNoContext());
    }

    /** 当前池查询必须使用完整 CRMW 凭证与标的证券组合键。 */
    @Test
    public void queryCrmwPoolStatusShouldUseCompleteCombinationKey() {
        CrmwPoolAdjustMapper mapper = mock(CrmwPoolAdjustMapper.class);
        CrmwPoolAdjustService service = AbsIdentityTestSupport.withIdentity(new CrmwPoolAdjustService());
        ReflectionTestUtils.setField(service, "crmwPoolAdjustMapper", mapper);
        ReflectionTestUtils.setField(service, "investmentPoolService", mock(InvestmentPoolService.class));
        CrmwPoolAdjustReq req = new CrmwPoolAdjustReq();
        req.setSecurityCode("BOND001");
        req.setCrmwScode("CRMW001");
        req.setCrmwStype("crmw");
        when(mapper.querySecurityPoolStatusList("BOND001", "CRMW001", "crmw"))
                .thenReturn(Collections.emptyList());
        when(mapper.queryIssuerPoolStatusList("BOND001")).thenReturn(Collections.emptyList());

        service.queryCrmwPoolStatus(req);

        verify(mapper).querySecurityPoolStatusList("BOND001", "CRMW001", "crmw");
    }

    /** CRMW 链路报告必填校验：限制为 any 且无报告时应抛出异常。 */
    @Test
    public void checkReportRequiredShouldFailWhenAnyAndNoReport() {
        CrmwPoolAdjustService service = AbsIdentityTestSupport.withIdentity(new CrmwPoolAdjustService());
        CrmwPoolAdjustSubmitReq.AdjustItem item = new CrmwPoolAdjustSubmitReq.AdjustItem();
        InvestmentPoolBo pool = new InvestmentPoolBo();
        pool.setId(10L);
        pool.setPoolName("CRMW报告池");
        try {
            ReflectionTestUtils.invokeMethod(service, "checkReportRequired", item, pool, "any", null);
        } catch (Exception e) {
            assertThat(e).isInstanceOf(BizException.class);
            assertThat(e.getMessage()).contains("要求研究报告");
            return;
        }
        throw new AssertionError("any 限制且无报告时应抛出异常");
    }

    /** CRMW 链路报告必填校验：限制为 internal 且选择了内部报告库附件时应通过。 */
    @Test
    public void checkReportRequiredShouldPassWhenInternalAndHasSourceAttachment() {
        CrmwPoolAdjustService service = AbsIdentityTestSupport.withIdentity(new CrmwPoolAdjustService());
        ReflectionTestUtils.setField(service, "sysAttachmentService", mock(SysAttachmentService.class));
        CrmwPoolAdjustSubmitReq.AdjustItem item = new CrmwPoolAdjustSubmitReq.AdjustItem();
        item.setCreditReportSourceAttachmentIds(Collections.singletonList(1L));
        InvestmentPoolBo pool = new InvestmentPoolBo();
        pool.setId(10L);
        pool.setPoolName("CRMW报告池");
        // internal 限制，已从内部报告库选择附件，应通过
        ReflectionTestUtils.invokeMethod(service, "checkReportRequired", item, pool, "internal", null);
    }

    /** CRMW组合校验（调入）：同一凭证+标的已在目标池时应抛出异常。 */
    @Test
    public void checkCrmwInboundCombinationShouldFailWhenComboAlreadyInPool() {
        CrmwPoolAdjustMapper mapper = mock(CrmwPoolAdjustMapper.class);
        CrmwPoolAdjustService service = AbsIdentityTestSupport.withIdentity(new CrmwPoolAdjustService());
        ReflectionTestUtils.setField(service, "crmwPoolAdjustMapper", mapper);
        // 组合已在池
        when(mapper.queryCrmwComboInPool(anyString(), anyString(), anyString(), anyLong())).thenReturn(true);
        try {
            ReflectionTestUtils.invokeMethod(service, "checkCrmwInboundCombination", buildCrmwReq(), buildItem());
        } catch (Exception e) {
            assertThat(e).isInstanceOf(BizException.class);
            assertThat(e.getMessage()).contains("组合已经在池");
            return;
        }
        throw new AssertionError("组合已在池时应抛出异常");
    }

    /** CRMW组合校验（调入）：同一凭证绑定其他标的时允许调入。 */
    @Test
    public void checkCrmwInboundCombinationShouldPassWhenSameCrmwDifferentBond() {
        CrmwPoolAdjustMapper mapper = mock(CrmwPoolAdjustMapper.class);
        CrmwPoolAdjustService service = AbsIdentityTestSupport.withIdentity(new CrmwPoolAdjustService());
        ReflectionTestUtils.setField(service, "crmwPoolAdjustMapper", mapper);
        // 本组合不在池（即使同凭证其它标的已在池）
        when(mapper.queryCrmwComboInPool(anyString(), anyString(), anyString(), anyLong())).thenReturn(false);
        ReflectionTestUtils.invokeMethod(service, "checkCrmwInboundCombination", buildCrmwReq(), buildItem());
    }

    /** CRMW组合校验（调出）：组合不在目标池时应抛出异常。 */
    @Test
    public void checkCrmwOutboundCombinationShouldFailWhenComboNotInPool() {
        CrmwPoolAdjustMapper mapper = mock(CrmwPoolAdjustMapper.class);
        CrmwPoolAdjustService service = AbsIdentityTestSupport.withIdentity(new CrmwPoolAdjustService());
        ReflectionTestUtils.setField(service, "crmwPoolAdjustMapper", mapper);
        // 组合不在池
        when(mapper.queryCrmwComboInPool(anyString(), anyString(), anyString(), anyLong())).thenReturn(false);
        try {
            ReflectionTestUtils.invokeMethod(service, "checkCrmwOutboundCombination", buildCrmwReq(), buildItem());
        } catch (Exception e) {
            assertThat(e).isInstanceOf(BizException.class);
            assertThat(e.getMessage()).contains("组合不在池");
            return;
        }
        throw new AssertionError("组合不在池时应抛出异常");
    }

    /** CRMW 证券信息合并不应清空页面不可编辑字段。 */
    @Test
    public void mergeSecurityInfoShouldKeepNonEditableFields() {
        CrmwPoolAdjustService service = AbsIdentityTestSupport.withIdentity(new CrmwPoolAdjustService());
        SecurityInfoBo current = new SecurityInfoBo();
        current.setShortName("原简称");
        current.setDateRepurchaseExists(new BigDecimal("1.0000"));
        current.setGuarantFlag(1);
        current.setGuarantType("连带责任担保");
        current.setAbsFlag(1);
        SecurityInfoBo changed = new SecurityInfoBo();
        changed.setShortName("新简称");

        ReflectionTestUtils.invokeMethod(service, "mergeSecurityInfo", current, changed);

        assertThat(current.getShortName()).isEqualTo("新简称");
        assertThat(current.getDateRepurchaseExists()).isEqualByComparingTo("1");
        assertThat(current.getGuarantFlag()).isEqualTo(1);
        assertThat(current.getGuarantType()).isEqualTo("连带责任担保");
        assertThat(current.getAbsFlag()).isEqualTo(1);
    }

    /** CRMW 调入状态写入数量异常时应阻断最终落池。 */
    @Test
    public void applyPoolStatusChangesShouldFailWhenInboundInsertCountUnexpected() {
        CrmwPoolAdjustMapper mapper = mock(CrmwPoolAdjustMapper.class);
        CrmwPoolAdjustService service = AbsIdentityTestSupport.withIdentity(new CrmwPoolAdjustService());
        ReflectionTestUtils.setField(service, "crmwPoolAdjustMapper", mapper);
        IpAdjustLogBo log = new IpAdjustLogBo();
        log.setId(1L);
        log.setCrmwScode("CRMW001");
        log.setAdjustMode("调入");
        log.setTargetPoolName("CRMW池");
        when(mapper.addPoolStatus(log)).thenReturn(0);

        assertThatThrownBy(() -> service.applyPoolStatusChanges(Collections.singletonList(log)))
                .isInstanceOf(BizException.class)
                .hasMessageContaining("入池状态写入异常");
    }

    /** CRMW 单笔手工调库审批通过时应回写分析文本、转换价值与转股溢价率到主档，批量与 Excel 不回写 */
    @Test
    public void applyPoolStatusChangesShouldSyncManualSnapshotToMaster() {
        CrmwPoolAdjustMapper mapper = mock(CrmwPoolAdjustMapper.class);
        CrmwPoolAdjustService service = AbsIdentityTestSupport.withIdentity(new CrmwPoolAdjustService());
        ReflectionTestUtils.setField(service, "crmwPoolAdjustMapper", mapper);

        IpAdjustLogBo manualLog = new IpAdjustLogBo();
        manualLog.setId(11L);
        manualLog.setSecurityCode("CB001.SH");
        manualLog.setCrmwScode("CRMW001.IB");
        manualLog.setAdjustType("手工调整");
        manualLog.setAdjustMode("调入");
        manualLog.setTargetPoolName("CRMW池");

        SecurityInfoDetailDto snapshot = new SecurityInfoDetailDto();
        snapshot.setWindCode("CB001.SH");
        snapshot.setValueAnalysis("价值分析");
        snapshot.setConvertValue(new BigDecimal("106.2500"));
        snapshot.setConvertPremiumRate(new BigDecimal("12.3500"));
        snapshot.setFundUse("募投项目");
        snapshot.setPromptReason("关注回售条款");
        snapshot.setIssuerAnalysis("综合证券分析");
        when(mapper.querySecuritySnapshotDetailByAdjustLogId(11L, "CB001.SH")).thenReturn(snapshot);
        when(mapper.addPoolStatus(manualLog)).thenReturn(1);
        when(mapper.addMainPoolStatus(manualLog)).thenReturn(1);

        service.applyPoolStatusChanges(Collections.singletonList(manualLog));
        verify(mapper).editSecurityInfoAnalysisFromSnapshot(snapshot);

        // 批量调整不应覆盖主档的分析内容和转股信息
        CrmwPoolAdjustMapper batchMapper = mock(CrmwPoolAdjustMapper.class);
        CrmwPoolAdjustService batchService = AbsIdentityTestSupport.withIdentity(new CrmwPoolAdjustService());
        ReflectionTestUtils.setField(batchService, "crmwPoolAdjustMapper", batchMapper);
        IpAdjustLogBo batchLog = new IpAdjustLogBo();
        batchLog.setId(12L);
        batchLog.setSecurityCode("CB001.SH");
        batchLog.setCrmwScode("CRMW001.IB");
        batchLog.setAdjustType("手动批量调整");
        batchLog.setAdjustMode("调入");
        when(batchMapper.addPoolStatus(batchLog)).thenReturn(1);
        when(batchMapper.addMainPoolStatus(batchLog)).thenReturn(1);

        batchService.applyPoolStatusChanges(Collections.singletonList(batchLog));
        verify(batchMapper, never()).editSecurityInfoAnalysisFromSnapshot(any());
    }

    /** 同一标的绑定多张凭证入 CRMW 池时，主表仅在首次入池新增，且出库到最后一条才软删主表记录 */
    @Test
    public void applyPoolStatusChangesShouldSyncMainPoolStatusByOneToManyRule() {
        CrmwPoolAdjustMapper mapper = mock(CrmwPoolAdjustMapper.class);
        CrmwPoolAdjustService service = AbsIdentityTestSupport.withIdentity(new CrmwPoolAdjustService());
        ReflectionTestUtils.setField(service, "crmwPoolAdjustMapper", mapper);

        IpAdjustLogBo in1 = new IpAdjustLogBo();
        in1.setId(1L);
        in1.setSecurityCode("BOND1.IB");
        in1.setCrmwScode("CRMW1.IB");
        in1.setCrmwStype("crmw");
        in1.setTargetPoolId(18L);
        in1.setTargetPoolName("CRMW库");
        in1.setAdjustMode("调入");

        IpAdjustLogBo in2 = new IpAdjustLogBo();
        in2.setId(2L);
        in2.setSecurityCode("BOND1.IB");
        in2.setCrmwScode("CRMW2.IB");
        in2.setCrmwStype("crmw");
        in2.setTargetPoolId(18L);
        in2.setTargetPoolName("CRMW库");
        in2.setAdjustMode("调入");

        when(mapper.addPoolStatus(any())).thenReturn(1);
        when(mapper.addMainPoolStatus(any())).thenReturn(1);

        // 首次入池：主表无记录，应新增主记录
        when(mapper.queryMainPoolStatusExists("BOND1.IB", 18L)).thenReturn(false);
        service.applyPoolStatusChanges(Collections.singletonList(in1));
        verify(mapper).addMainPoolStatus(in1);

        // 第二张凭证再入同池：主表已有记录，不新增也不更新
        when(mapper.queryMainPoolStatusExists("BOND1.IB", 18L)).thenReturn(true);
        service.applyPoolStatusChanges(Collections.singletonList(in2));
        verify(mapper, never()).addMainPoolStatus(in2);

        // 先出凭证 1：仍有凭证 2，不删主记录
        IpAdjustLogBo out1 = new IpAdjustLogBo();
        out1.setSecurityCode("BOND1.IB");
        out1.setCrmwScode("CRMW1.IB");
        out1.setCrmwStype("crmw");
        out1.setTargetPoolId(18L);
        out1.setAdjustMode("调出");
        when(mapper.deletePoolStatusSoft("BOND1.IB", "CRMW1.IB", "crmw", 18L)).thenReturn(1);
        when(mapper.queryCrmwComboCountBySecurityAndPool("BOND1.IB", 18L)).thenReturn(1);
        service.applyPoolStatusChanges(Collections.singletonList(out1));
        verify(mapper, never()).deleteMainPoolStatusSoft("BOND1.IB", 18L);

        // 再出凭证 2：剩余为 0，同步软删主记录
        IpAdjustLogBo out2 = new IpAdjustLogBo();
        out2.setSecurityCode("BOND1.IB");
        out2.setCrmwScode("CRMW2.IB");
        out2.setCrmwStype("crmw");
        out2.setTargetPoolId(18L);
        out2.setAdjustMode("调出");
        when(mapper.deletePoolStatusSoft("BOND1.IB", "CRMW2.IB", "crmw", 18L)).thenReturn(1);
        when(mapper.queryCrmwComboCountBySecurityAndPool("BOND1.IB", 18L)).thenReturn(0);
        service.applyPoolStatusChanges(Collections.singletonList(out2));
        verify(mapper).deleteMainPoolStatusSoft("BOND1.IB", 18L);
    }

    /** CRMW组合校验（调出）：组合在目标池时应通过。 */
    @Test
    public void checkCrmwOutboundCombinationShouldPassWhenComboInPool() {
        CrmwPoolAdjustMapper mapper = mock(CrmwPoolAdjustMapper.class);
        CrmwPoolAdjustService service = AbsIdentityTestSupport.withIdentity(new CrmwPoolAdjustService());
        ReflectionTestUtils.setField(service, "crmwPoolAdjustMapper", mapper);
        // 组合在池，应通过
        when(mapper.queryCrmwComboInPool(anyString(), anyString(), anyString(), anyLong())).thenReturn(true);
        ReflectionTestUtils.invokeMethod(service, "checkCrmwOutboundCombination", buildCrmwReq(), buildItem());
    }

    /** 验证 CRMW 调库链路命中特殊审批流程。 */
    @Test
    public void crmwAdjustShouldResolveSpecialInboundFlow() {
        FlowMapper flowMapper = mock(FlowMapper.class);
        CrmwPoolAdjustService service = AbsIdentityTestSupport.withIdentity(new CrmwPoolAdjustService());
        ReflectionTestUtils.setField(service, "flowMapper", flowMapper);
        when(flowMapper.queryActiveFlowByKey("bond:special-inbound"))
                .thenReturn(buildFlowDefinition(109L, "bond:special-inbound", "债券特殊策略入库流程"));

        AdjustSharedData shared = buildSpecialInboundShared(19L, 20L, "CRMW核心库", "CRMW关注库");
        AdjustCheckDto.FlowOption option = ReflectionTestUtils.invokeMethod(
                service, "resolveSpecialInboundFlowOption",
                buildPool(19L, "CRMW核心库"), shared);

        assertThat(option.getFlowType()).isEqualTo("specialInbound");
        assertThat(option.getFlowKey()).isEqualTo("bond:special-inbound");
    }

    /** 构建 CRMW 调库提交请求（含凭证与标的证券）。 */
    private CrmwPoolAdjustSubmitReq buildCrmwReq() {
        CrmwPoolAdjustSubmitReq req = new CrmwPoolAdjustSubmitReq();
        req.setSecurityCode("220205");
        req.setCrmwScode("012345");
        req.setCrmwStype("crmw");
        return req;
    }

    /** 构建调库项。 */
    private CrmwPoolAdjustSubmitReq.AdjustItem buildItem() {
        CrmwPoolAdjustSubmitReq.AdjustItem item = new CrmwPoolAdjustSubmitReq.AdjustItem();
        item.setTargetPoolId(10L);
        return item;
    }

    /** 构造特殊审批命中共享数据。 */
    private AdjustSharedData buildSpecialInboundShared(Long targetPoolId, Long currentPoolId,
                                                       String targetPoolName, String currentPoolName) {
        InvestmentPoolBo targetPool = buildPool(targetPoolId, targetPoolName);
        InvestmentPoolBo currentPool = buildPool(currentPoolId, currentPoolName);
        Map<Long, InvestmentPoolBo> poolMap = new HashMap<>();
        poolMap.put(targetPoolId, targetPool);
        poolMap.put(currentPoolId, currentPool);

        Map<String, List<Long>> targetRelations = new HashMap<>();
        targetRelations.put(RelationType.IN_MUTEX.getCode(), Collections.singletonList(currentPoolId));
        Map<Long, Map<String, List<Long>>> relationMap = new HashMap<>();
        relationMap.put(targetPoolId, targetRelations);

        AdjustSharedData shared = new AdjustSharedData();
        shared.setPoolMap(poolMap);
        shared.setCurrentPoolIds(Collections.singleton(currentPoolId));
        shared.setPoolRelationMap(relationMap);
        return shared;
    }

    private InvestmentPoolBo buildPool(Long id, String poolName) {
        InvestmentPoolBo pool = new InvestmentPoolBo();
        pool.setId(id);
        pool.setPoolName(poolName);
        return pool;
    }

    private FlowDefinitionBo buildFlowDefinition(Long id, String flowKey, String name) {
        FlowDefinitionBo flow = new FlowDefinitionBo();
        flow.setId(id);
        flow.setFlowKey(flowKey);
        flow.setName(name);
        return flow;
    }
}
