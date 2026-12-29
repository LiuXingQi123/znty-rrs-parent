package com.znty.rrs.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.znty.rrs.common.constants.BusinessSwitches;
import com.znty.rrs.common.enums.AttachmentPurpose;
import com.znty.rrs.common.enums.AttachmentCategory;
import com.znty.rrs.common.enums.RelationType;
import com.znty.rrs.common.util.CreditBondSpecialInboundRule;

import com.znty.rrs.mapper.SecurityPoolAdjustMapper;
import com.znty.rrs.mapper.InvestmentPoolMapper;
import com.znty.rrs.mapper.FlowMapper;
import com.znty.rrs.mapper.CreditBondGradeRuleMapper;
import com.znty.rrs.entity.securitypooladjust.AdjustLogDto;
import com.znty.rrs.entity.securitypooladjust.AdjustCheckContext;
import com.znty.rrs.entity.securitypooladjust.AdjustCheckDto;
import com.znty.rrs.entity.securitypooladjust.AdjustCheckReq;
import com.znty.rrs.entity.securitypooladjust.AdjustSharedData;
import com.znty.rrs.entity.bo.FlowDefinitionBo;
import com.znty.rrs.entity.bo.FlowEdgeBo;
import com.znty.rrs.entity.bo.FlowNodeBo;
import com.znty.rrs.entity.bo.InvestmentPoolBo;
import com.znty.rrs.entity.bo.CreditBondTermBucketBo;
import com.znty.rrs.entity.bo.CreditBondInnerRatingGradeBo;
import com.znty.rrs.entity.bo.AdjustSecuritySnapshotBo;
import com.znty.rrs.entity.bo.IpAdjustLogBo;
import com.znty.rrs.entity.bo.IpAdjustStepBo;
import com.znty.rrs.entity.bo.NodeApprovalConfigBo;
import com.znty.rrs.entity.bo.NodeApprovalHandlerBo;
import com.znty.rrs.entity.securitypooladjust.PoolDto;
import com.znty.rrs.entity.bo.PoolPermissionBo;
import com.znty.rrs.entity.bo.SecurityInfoBo;
import com.znty.rrs.entity.common.SecurityMarketDto;
import com.znty.rrs.entity.securitypooladjust.SecurityPoolAdjustReq;
import com.znty.rrs.entity.securitypooladjust.SecurityPoolAdjustSubmitReq;
import com.znty.rrs.entity.securitypooladjust.SecurityInfoDetailDto;
import com.znty.rrs.entity.securitypooladjust.RatingCompanySelectionReq;
import com.znty.rrs.entity.securitypooladjust.RelatedRatingCompanyDto;
import com.znty.rrs.entity.securitypooladjust.SelfSelectedRightsHolderDto;
import com.znty.rrs.entity.securitypooladjust.SelfSelectedRightsHolderReq;
import com.znty.rrs.exception.BizException;
import java.lang.reflect.Constructor;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** SecurityPoolAdjustServiceStepTest 测试类。 */
public class SecurityPoolAdjustServiceStepTest {

    /** 普通证券池调整在调入和调出两个方向均排除 CRMW 池 */
    @Test
    public void shouldExcludeCrmwPoolForBothDirections() {
        SecurityPoolAdjustService service = AbsIdentityTestSupport.withIdentity(new SecurityPoolAdjustService());
        InvestmentPoolMapper poolMapper = mock(InvestmentPoolMapper.class);
        SecurityPoolAdjustMapper securityMapper = mock(SecurityPoolAdjustMapper.class);
        ReflectionTestUtils.setField(service, "investmentPoolMapper", poolMapper);
        ReflectionTestUtils.setField(service, "securityPoolAdjustMapper", securityMapper);
        InvestmentPoolBo productPool = new InvestmentPoolBo();
        productPool.setId(102L);
        productPool.setPoolType("bond_product");
        productPool.setPoolCategory("bond");
        productPool.setVarietyCodes("[\"bond\"]");
        InvestmentPoolBo crmwPool = new InvestmentPoolBo();
        crmwPool.setId(900L);
        crmwPool.setPoolType("crmw");
        crmwPool.setPoolCategory("bond");
        crmwPool.setVarietyCodes("[\"bond\"]");
        when(poolMapper.queryPoolList()).thenReturn(Arrays.asList(productPool, crmwPool));
        when(poolMapper.queryMutexRelationList()).thenReturn(Collections.emptyList());
        when(securityMapper.queryPoolCurrentCountList()).thenReturn(Collections.emptyList());
        SecurityPoolAdjustReq req = new SecurityPoolAdjustReq();
        req.setCurrentUserId("1");
        req.setSecurityCode("C1");
        for (String securityType : new String[]{"mtn", "crmw"}) {
            SecurityInfoBo securityInfo = new SecurityInfoBo();
            securityInfo.setSecurityType(securityType);
            req.setSecurityInfo(securityInfo);
            for (String direction : new String[]{"in", "out"}) {
                req.setAdjustDirection(direction);
                assertThat(service.queryAdjustPoolList(req)).extracting(PoolDto::getId).containsExactly(102L);
            }
        }
    }

    /** 符合主体类型但暂无评分的担保人允许参与调库，评分保持为空。 */
    @Test
    public void applySelectedRatingCompanyShouldKeepEligibleGuarantorWithoutGrade() {
        SecurityPoolAdjustMapper mapper = mock(SecurityPoolAdjustMapper.class);
        SecurityPoolAdjustService service = AbsIdentityTestSupport.withIdentity(new SecurityPoolAdjustService());
        ReflectionTestUtils.setField(service, "securityPoolAdjustMapper", mapper);
        SecurityInfoBo securityInfo = new SecurityInfoBo();
        securityInfo.setWindCode("DBB002.IB");
        RelatedRatingCompanyDto guarantor = new RelatedRatingCompanyDto();
        guarantor.setCompanyCode("C10008");
        guarantor.setCompanyName("测试担保人");
        when(mapper.queryRelatedRatingCompanyList("DBB002.IB"))
                .thenReturn(Collections.singletonList(guarantor));

        ReflectionTestUtils.invokeMethod(service, "applySelectedRatingCompany",
                securityInfo, "C10008", null, null);

        assertThat(securityInfo.getGuarantor()).isEqualTo("测试担保人");
        assertThat(securityInfo.getGuarantorId()).isEqualTo("C10008");
        assertThat(securityInfo.getInnerGuarantorRating()).isNull();
    }

    /** 主体类型不符合要求的担保人即使存在于原始逗号串中也不得参与调库。 */
    @Test
    public void applySelectedRatingCompanyShouldRejectIneligibleGuarantor() {
        SecurityPoolAdjustMapper mapper = mock(SecurityPoolAdjustMapper.class);
        SecurityPoolAdjustService service = AbsIdentityTestSupport.withIdentity(new SecurityPoolAdjustService());
        ReflectionTestUtils.setField(service, "securityPoolAdjustMapper", mapper);
        SecurityInfoBo securityInfo = new SecurityInfoBo();
        securityInfo.setWindCode("DBB002.IB");
        when(mapper.queryRelatedRatingCompanyList("DBB002.IB")).thenReturn(Collections.emptyList());

        assertThatThrownBy(() -> ReflectionTestUtils.invokeMethod(
                service, "applySelectedRatingCompany", securityInfo, "C10007", null, null))
                .isInstanceOf(BizException.class)
                .hasMessage("所选担保人不属于当前证券");
    }

    /** ABS 自选权益人优先于普通权益人，且直接作为矩阵内评来源。 */
    @Test
    public void absShouldPreferSelfSelectedRightsHolder() {
        SecurityPoolAdjustMapper mapper = mock(SecurityPoolAdjustMapper.class);
        SecurityPoolAdjustService service = AbsIdentityTestSupport.withIdentity(new SecurityPoolAdjustService());
        ReflectionTestUtils.setField(service, "securityPoolAdjustMapper", mapper);
        SecurityInfoBo securityInfo = new SecurityInfoBo();
        securityInfo.setWindCode("ABS001.IB");
        securityInfo.setAbsFlag(1);
        securityInfo.setInnerIssuerRating("1");
        RelatedRatingCompanyDto related = new RelatedRatingCompanyDto();
        related.setCompanyCode("C10001");
        related.setCompanyName("普通权益人");
        related.setInnerRating("3");
        SelfSelectedRightsHolderDto selfSelected = new SelfSelectedRightsHolderDto();
        selfSelected.setCompanyCode("C20001");
        selfSelected.setCompanyName("自选权益人");
        selfSelected.setInnerRating("2");
        when(mapper.queryRelatedRatingCompanyList("ABS001.IB"))
                .thenReturn(Collections.singletonList(related));
        when(mapper.querySelfSelectedRightsHolderByCode("C20001")).thenReturn(selfSelected);

        ReflectionTestUtils.invokeMethod(service, "applySelectedRatingCompany",
                securityInfo, null, "C10001", "C20001");

        // ABS 的权益人写入发行人字段，不再占用担保人字段
        assertThat(securityInfo.getIssuer()).isEqualTo("自选权益人");
        assertThat(securityInfo.getIssuerCode()).isEqualTo("C20001");
        assertThat(securityInfo.getInnerIssuerRating()).isEqualTo("2");
        assertThat(securityInfo.getGuarantor()).isNull();
        assertThat(securityInfo.getGuarantorId()).isNull();
        assertThat(securityInfo.getInnerGuarantorRating()).isNull();
        assertThat((String) ReflectionTestUtils.invokeMethod(service, "resolveMatrixGradeCode", securityInfo))
                .isEqualTo("2");
    }

    /** 未选权益人时不取关联主体首条，独立保留担保人 */
    @Test
    public void absShouldKeepGuarantorWithoutSelectingIssuer() {
        SecurityPoolAdjustMapper mapper = mock(SecurityPoolAdjustMapper.class);
        SecurityPoolAdjustService service = AbsIdentityTestSupport.withIdentity(new SecurityPoolAdjustService());
        ReflectionTestUtils.setField(service, "securityPoolAdjustMapper", mapper);
        SecurityInfoBo securityInfo = new SecurityInfoBo();
        securityInfo.setWindCode("ABS001.IB");
        securityInfo.setAbsFlag(1);
        securityInfo.setGuarantFlag(1);
        securityInfo.setGuarantorId("G10001");
        securityInfo.setGuarantor("担保主体");
        securityInfo.setInnerGuarantorRating("1");
        RelatedRatingCompanyDto firstCompany = new RelatedRatingCompanyDto();
        firstCompany.setCompanyCode("C10001");
        firstCompany.setCompanyName("接口首条主体");
        firstCompany.setInnerRating("3");
        RelatedRatingCompanyDto savedGuarantor = new RelatedRatingCompanyDto();
        savedGuarantor.setCompanyCode("G10001");
        savedGuarantor.setCompanyName("担保主体");
        savedGuarantor.setInnerRating("1");
        when(mapper.queryRelatedRatingCompanyList("ABS001.IB"))
                .thenReturn(Arrays.asList(firstCompany, savedGuarantor));

        ReflectionTestUtils.invokeMethod(service, "applySelectedRatingCompany",
                securityInfo, null, null, null);

        assertThat(securityInfo.getIssuerCode()).isNull();
        assertThat(securityInfo.getIssuer()).isNull();
        assertThat(securityInfo.getInnerIssuerRating()).isNull();
        assertThat(securityInfo.getGuarantorId()).isEqualTo("G10001");
        assertThat(securityInfo.getGuarantor()).isEqualTo("担保主体");
        assertThat(securityInfo.getInnerGuarantorRating()).isEqualTo("1");
    }

    /** ABS 担保债独立选取担保人，切换担保人不影响已选权益人与内评 */
    @Test
    public void guaranteedAbsShouldKeepGuarantorAndRightsHolderSeparate() {
        SecurityPoolAdjustMapper mapper = mock(SecurityPoolAdjustMapper.class);
        SecurityPoolAdjustService service = AbsIdentityTestSupport.withIdentity(new SecurityPoolAdjustService());
        ReflectionTestUtils.setField(service, "securityPoolAdjustMapper", mapper);
        SecurityInfoBo security = new SecurityInfoBo();
        security.setWindCode("ABS001.IB");
        security.setAbsFlag(1);
        security.setGuarantFlag(1);
        RelatedRatingCompanyDto first = new RelatedRatingCompanyDto();
        first.setCompanyCode("G1");
        first.setCompanyName("担保人一");
        first.setInnerRating("1");
        RelatedRatingCompanyDto second = new RelatedRatingCompanyDto();
        second.setCompanyCode("G2");
        second.setCompanyName("担保人二");
        second.setInnerRating("2");
        when(mapper.queryRelatedRatingCompanyList("ABS001.IB")).thenReturn(Arrays.asList(first, second));
        RatingCompanySelectionReq rightsHolder = new RatingCompanySelectionReq();
        rightsHolder.setCompanyCode("R1");
        rightsHolder.setCompanyName("当前权益人");
        rightsHolder.setInnerRating("3");

        service.applySelectedRatingCompany(security, "G1", "R1", null, rightsHolder);
        assertThat(security.getInnerGuarantorRating()).isEqualTo("1");
        service.applySelectedRatingCompany(security, "G2", "R1", null, rightsHolder);

        assertThat(security.getGuarantorId()).isEqualTo("G2");
        assertThat(security.getGuarantor()).isEqualTo("担保人二");
        assertThat(security.getInnerGuarantorRating()).isEqualTo("2");
        assertThat(security.getIssuerCode()).isEqualTo("R1");
        assertThat(security.getInnerIssuerRating()).isEqualTo("3");
        assertThatThrownBy(() -> service.applySelectedRatingCompany(security, "OTHER", "R1", null, rightsHolder))
                .isInstanceOf(BizException.class).hasMessage("所选担保人不属于当前证券");
    }

    /** 没有关联主体也可以提交空选择 */
    @Test
    public void absShouldAllowNoRelatedCompany() {
        SecurityPoolAdjustMapper mapper = mock(SecurityPoolAdjustMapper.class);
        SecurityPoolAdjustService service = AbsIdentityTestSupport.withIdentity(new SecurityPoolAdjustService());
        ReflectionTestUtils.setField(service, "securityPoolAdjustMapper", mapper);
        SecurityInfoBo securityInfo = new SecurityInfoBo();
        securityInfo.setWindCode("ABS001.IB");
        securityInfo.setAbsFlag(1);
        when(mapper.queryRelatedRatingCompanyList("ABS001.IB")).thenReturn(Collections.emptyList());

        securityInfo.setIssuerCode("OLD");
        securityInfo.setInnerIssuerRating("1");
        securityInfo.setRatingBondissuer("AAA");
        securityInfo.setRatingBondissuerAgency("历史机构");
        service.applySelectedRatingCompany(securityInfo, null, null, null);
        assertThat(securityInfo.getIssuerCode()).isNull();
        assertThat(securityInfo.getInnerIssuerRating()).isNull();
        assertThat(securityInfo.getRatingBondissuer()).isNull();
        assertThat(securityInfo.getRatingBondissuerAgency()).isNull();
    }

    /** 仅担保债初始化担保人，优先回显有效的已保存值 */
    @Test
    public void guaranteedBondShouldInitializeGuarantorOnMissingSelection() {
        SecurityPoolAdjustMapper mapper = mock(SecurityPoolAdjustMapper.class);
        SecurityPoolAdjustService service = AbsIdentityTestSupport.withIdentity(new SecurityPoolAdjustService());
        ReflectionTestUtils.setField(service, "securityPoolAdjustMapper", mapper);
        RelatedRatingCompanyDto first = new RelatedRatingCompanyDto();
        first.setCompanyCode("G1");
        first.setCompanyName("首个担保人");
        first.setInnerRating("1");
        RelatedRatingCompanyDto second = new RelatedRatingCompanyDto();
        second.setCompanyCode("G2");
        second.setCompanyName("已有担保人");
        second.setInnerRating("2");
        when(mapper.queryRelatedRatingCompanyList("BOND001.IB")).thenReturn(Arrays.asList(first, second));
        SecurityInfoBo security = new SecurityInfoBo();
        security.setWindCode("BOND001.IB");
        security.setGuarantFlag(0);

        ReflectionTestUtils.invokeMethod(service, "applySelectedRatingCompany", security, null, null, null);
        assertThat(security.getGuarantorId()).isNull();
        verify(mapper, never()).queryRelatedRatingCompanyList("BOND001.IB");

        security.setGuarantFlag(1);
        ReflectionTestUtils.invokeMethod(service, "applySelectedRatingCompany", security, null, null, null);
        assertThat(security.getGuarantorId()).isEqualTo("G1");
        assertThat(security.getInnerGuarantorRating()).isEqualTo("1");

        security.setGuarantorId("G2");
        ReflectionTestUtils.invokeMethod(service, "applySelectedRatingCompany", security, null, null, null);
        assertThat(security.getGuarantorId()).isEqualTo("G2");
        assertThat(security.getInnerGuarantorRating()).isEqualTo("2");
    }

    /** 非担保债即使选择关系主体，矩阵仍只使用债务主体内评。 */
    @Test
    public void nonGuaranteedBondShouldUseIssuerRatingOnly() {
        SecurityPoolAdjustService service = AbsIdentityTestSupport.withIdentity(new SecurityPoolAdjustService());
        SecurityInfoBo securityInfo = new SecurityInfoBo();
        securityInfo.setGuarantFlag(0);
        securityInfo.setInnerIssuerRating("3");
        securityInfo.setInnerGuarantorRating("1");

        assertThat((String) ReflectionTestUtils.invokeMethod(service, "resolveMatrixGradeCode", securityInfo))
                .isEqualTo("3");
    }

    /** 非 ABS 担保债使用债务主体与所选担保人内评较优值。 */
    @Test
    public void guaranteedBondShouldUseBetterRating() {
        SecurityPoolAdjustService service = AbsIdentityTestSupport.withIdentity(new SecurityPoolAdjustService());
        CreditBondGradeRuleMapper gradeRuleMapper = mock(CreditBondGradeRuleMapper.class);
        ReflectionTestUtils.setField(service, "creditBondGradeRuleMapper", gradeRuleMapper);
        CreditBondInnerRatingGradeBo gradeOne = new CreditBondInnerRatingGradeBo();
        gradeOne.setGradeCode("1");
        gradeOne.setSortNo(1);
        CreditBondInnerRatingGradeBo gradeThree = new CreditBondInnerRatingGradeBo();
        gradeThree.setGradeCode("3");
        gradeThree.setSortNo(3);
        when(gradeRuleMapper.queryEnabledRatingGradeList())
                .thenReturn(Arrays.asList(gradeOne, gradeThree));
        SecurityInfoBo securityInfo = new SecurityInfoBo();
        securityInfo.setGuarantFlag(1);
        securityInfo.setInnerIssuerRating("3");
        securityInfo.setInnerGuarantorRating("1");

        assertThat((String) ReflectionTestUtils.invokeMethod(service, "resolveMatrixGradeCode", securityInfo))
                .isEqualTo("1");
    }

    /** ABS 权益人一档不属于强担保，不能豁免重点观察名单新增限制。 */
    @Test
    public void absRightsHolderShouldNotTriggerStrongGuaranteeExemption() {
        SecurityInfoBo securityInfo = new SecurityInfoBo();
        securityInfo.setAbsFlag(1);
        securityInfo.setGuarantFlag(1);
        securityInfo.setInnerIssuerRating("1");
        securityInfo.setInnerGuarantorRating("1");

        assertThat(CreditBondSpecialInboundRule.checkRestricted(securityInfo, true, null, 1, true))
                .isEqualTo("重点观察名单原则上不得新增入库信用债分级库");
    }

    /** 提交快照中的担保人名称、代码和内评必须使用后端校验后的所选担保人。 */
    @Test
    public void postSubmitProcessShouldUseLatestGuarantorGradeFromSharedData() throws Exception {
        SecurityPoolAdjustMapper mapper = mock(SecurityPoolAdjustMapper.class);
        SecurityPoolAdjustService service = AbsIdentityTestSupport.withIdentity(new SecurityPoolAdjustService());
        ReflectionTestUtils.setField(service, "securityPoolAdjustMapper", mapper);

        SecurityInfoBo master = new SecurityInfoBo();
        master.setWindCode("110010123");
        when(mapper.querySecurityBoByCode("110010123")).thenReturn(master);

        SecurityInfoBo frontendInfo = new SecurityInfoBo();
        frontendInfo.setInnerGuarantorRating("前端旧评分");
        SecurityPoolAdjustSubmitReq req = new SecurityPoolAdjustSubmitReq();
        req.setSecurityCode("110010123");
        req.setAdjusterId("1");
        req.setSecurityInfo(frontendInfo);

        Object shared = buildSubmitSharedData();
        SecurityInfoBo serverInfo = (SecurityInfoBo) ReflectionTestUtils.getField(shared, "securityInfo");
        serverInfo.setGuarantor("当次选择担保人");
        serverInfo.setGuarantorId("C10008");
        serverInfo.setInnerGuarantorRating("1");
        SecurityInfoBo absSecurity = new SecurityInfoBo();
        absSecurity.setWindCode("ABS001.IB");
        absSecurity.setAbsFlag(1);
        RelatedRatingCompanyDto related = new RelatedRatingCompanyDto();
        related.setCompanyCode("C10001");
        related.setCompanyName("普通权益人");
        SelfSelectedRightsHolderDto selfSelected = new SelfSelectedRightsHolderDto();
        selfSelected.setCompanyCode("C20001");
        selfSelected.setCompanyName("自选权益人");
        selfSelected.setInnerRating("1");
        when(mapper.queryRelatedRatingCompanyList("ABS001.IB"))
                .thenReturn(Collections.singletonList(related));
        when(mapper.querySelfSelectedRightsHolderByCode("C20001")).thenReturn(selfSelected);
        Object selected = ReflectionTestUtils.invokeMethod(service, "applySelectedRatingCompany",
                absSecurity, null, "C10001", "C20001");
        ReflectionTestUtils.setField(shared, "selectedRatingCompany", selected);
        putSubmittedLog(shared, 100L, "110010123");

        ReflectionTestUtils.invokeMethod(service, "postSubmitProcess", req, shared);

        ArgumentCaptor<AdjustSecuritySnapshotBo> snapshotCaptor =
                ArgumentCaptor.forClass(AdjustSecuritySnapshotBo.class);
        verify(mapper).addAdjustSecuritySnapshot(snapshotCaptor.capture());
        assertThat(snapshotCaptor.getValue().getGuarantor()).isEqualTo("当次选择担保人");
        assertThat(snapshotCaptor.getValue().getGuarantorId()).isEqualTo("C10008");
        assertThat(snapshotCaptor.getValue().getInnerGuarantorRating()).isEqualTo("1");
        assertThat(snapshotCaptor.getValue().getAbsOriginatorName()).isEqualTo("普通权益人");
        assertThat(snapshotCaptor.getValue().getCompanySelector()).isEqualTo("自选权益人");
        assertThat(req.getSecurityInfo().getGuarantor()).isEqualTo("当次选择担保人");
        assertThat(req.getSecurityInfo().getGuarantorId()).isEqualTo("C10008");
        assertThat(req.getSecurityInfo().getInnerGuarantorRating()).isEqualTo("1");
    }

    /** 多市场关联码各自成日志，快照必须按各自证券代码保存，不能统一记成主码 */
    @Test
    public void postSubmitProcessShouldSaveSnapshotWithEachLogSecurityCode() throws Exception {
        SecurityPoolAdjustMapper mapper = mock(SecurityPoolAdjustMapper.class);
        SecurityPoolAdjustService service = AbsIdentityTestSupport.withIdentity(new SecurityPoolAdjustService());
        ReflectionTestUtils.setField(service, "securityPoolAdjustMapper", mapper);

        SecurityInfoBo frontendInfo = new SecurityInfoBo();
        frontendInfo.setWindCode("A.IB");
        SecurityPoolAdjustSubmitReq req = new SecurityPoolAdjustSubmitReq();
        req.setSecurityCode("A.IB");
        req.setAdjusterId("1");
        req.setSecurityInfo(frontendInfo);

        Object shared = buildSubmitSharedData();
        putSubmittedLog(shared, 100L, "A.IB");
        putSubmittedLog(shared, 101L, "A.SH");
        putSubmittedLog(shared, 102L, "A.SZ");

        ReflectionTestUtils.invokeMethod(service, "postSubmitProcess", req, shared);

        ArgumentCaptor<AdjustSecuritySnapshotBo> snapshotCaptor =
                ArgumentCaptor.forClass(AdjustSecuritySnapshotBo.class);
        verify(mapper, times(3)).addAdjustSecuritySnapshot(snapshotCaptor.capture());
        Map<Long, String> logCodeMap = new HashMap<>();
        for (AdjustSecuritySnapshotBo snapshot : snapshotCaptor.getAllValues()) {
            logCodeMap.put(snapshot.getAdjustLogId(), snapshot.getWindCode());
        }
        assertThat(logCodeMap).containsEntry(100L, "A.IB")
                .containsEntry(101L, "A.SH")
                .containsEntry(102L, "A.SZ");
    }

    /** 验证调库记录返回流程名称及审批改判入口依赖的字段 */
    @Test
    public void queryAdjustLogListShouldReturnFlowNameAndRedirectFields() {
        SecurityPoolAdjustMapper mapper = mock(SecurityPoolAdjustMapper.class);
        InvestmentPoolService investmentPoolService = mock(InvestmentPoolService.class);
        SecurityPoolAdjustService service = AbsIdentityTestSupport.withIdentity(new SecurityPoolAdjustService());
        ReflectionTestUtils.setField(service, "securityPoolAdjustMapper", mapper);
        ReflectionTestUtils.setField(service, "sysAttachmentService", mock(SysAttachmentService.class));
        ReflectionTestUtils.setField(service, "investmentPoolService", investmentPoolService);

        IpAdjustLogBo log = new IpAdjustLogBo();
        log.setId(10L);
        log.setSecurityCode("110010123");
        log.setSecurityShortName("测试债");
        log.setTargetPoolId(3L);
        log.setPoolType("credit_bond");
        log.setAdjustMode("调入");
        log.setFlowName("信用债入库审批流程");
        log.setFlowType("normalInbound");
        when(mapper.queryAdjustLogList("110010123", null)).thenReturn(Collections.singletonList(log));
        when(investmentPoolService.queryPoolFullNameMap()).thenReturn(Collections.singletonMap(3L, "信用债大库/二级库"));

        SecurityPoolAdjustReq req = new SecurityPoolAdjustReq();
        req.setSecurityCode("110010123");

        List<AdjustLogDto> result = service.queryAdjustLogList(req);

        assertThat(result).hasSize(1);
        assertThat(result.get(0).getFlowName()).isEqualTo("信用债入库审批流程");
        assertThat(result.get(0).getSecurityCode()).isEqualTo("110010123");
        assertThat(result.get(0).getFlowType()).isEqualTo("normalInbound");
        JsonNode json = new ObjectMapper().valueToTree(result);
        assertThat(json.get(0).path("poolType").asText()).isEqualTo("credit_bond");
        assertThat(json.get(0).path("adjustMode").asText()).isEqualTo("调入");
    }

    /** 查询调库记录时仅应传入当前证券编码，不以批次号扩大查询范围。 */
    @Test
    public void queryAdjustLogListShouldQueryCurrentSecurityHistoryOnly() {
        SecurityPoolAdjustMapper mapper = mock(SecurityPoolAdjustMapper.class);
        InvestmentPoolService investmentPoolService = mock(InvestmentPoolService.class);
        SecurityPoolAdjustService service = AbsIdentityTestSupport.withIdentity(new SecurityPoolAdjustService());
        ReflectionTestUtils.setField(service, "securityPoolAdjustMapper", mapper);
        ReflectionTestUtils.setField(service, "investmentPoolService", investmentPoolService);

        IpAdjustLogBo manual = new IpAdjustLogBo();
        manual.setId(1L);
        manual.setSecurityCode("101.IB");
        manual.setAdjustType("手工调整");
        manual.setAdjustBatchNo("BATCH_REL");
        manual.setTargetPoolId(2L);
        when(mapper.queryAdjustLogList("101.IB", null)).thenReturn(Collections.singletonList(manual));
        when(investmentPoolService.queryPoolFullNameMap())
                .thenReturn(Collections.singletonMap(2L, "信用债大库/一级库"));

        SecurityPoolAdjustReq req = new SecurityPoolAdjustReq();
        req.setSecurityCode("101.IB");
        List<AdjustLogDto> result = service.queryAdjustLogList(req);

        assertThat(result).hasSize(1);
        assertThat(result).extracting(AdjustLogDto::getSecurityCode).containsExactly("101.IB");
        verify(mapper).queryAdjustLogList("101.IB", null);
    }

    /** 验证 checkInConditionsShouldShowPendingProcessNodeLabel 测试场景。 */
    @Test
    public void checkInConditionsShouldShowPendingProcessNodeLabel() {
        SecurityPoolAdjustService service = AbsIdentityTestSupport.withIdentity(new SecurityPoolAdjustService());
        SecurityPoolAdjustMapper mapper = mock(SecurityPoolAdjustMapper.class);
        ReflectionTestUtils.setField(service, "securityPoolAdjustMapper", mapper);
        AdjustCheckContext ctx = new AdjustCheckContext();
        ctx.setSecurityInfo(new SecurityInfoBo());
        ctx.setHasPendingProcess(true);
        ctx.setPendingProcessNodeLabel("研究员B复核");
        ctx.setCurrentPoolIds(Collections.<Long>emptySet());
        ctx.setRequestInPoolIds(Collections.<Long>emptySet());
        ctx.setTargetPoolRelations(Collections.<String, List<Long>>emptyMap());
        ctx.setPoolMap(Collections.<Long, InvestmentPoolBo>emptyMap());

        List<String> failures = service.checkInConditions(ctx);

        assertThat(failures).contains("证券存在进行中的调库流程（当前节点：研究员B复核）");
    }

    /** 验证目标池已锁定时调入校验应失败。 */
    @Test
    public void checkInConditionsShouldFailWhenPoolLocked() {
        SecurityPoolAdjustService service = AbsIdentityTestSupport.withIdentity(new SecurityPoolAdjustService());
        SecurityPoolAdjustMapper mapper = mock(SecurityPoolAdjustMapper.class);
        ReflectionTestUtils.setField(service, "securityPoolAdjustMapper", mapper);
        // 构建已锁定目标池
        InvestmentPoolBo pool = new InvestmentPoolBo();
        pool.setId(1L);
        pool.setLockFlag(1);
        AdjustCheckContext ctx = new AdjustCheckContext();
        ctx.setSecurityInfo(new SecurityInfoBo());
        ctx.setTargetPool(pool);
        ctx.setCurrentPoolIds(Collections.<Long>emptySet());
        ctx.setRequestInPoolIds(Collections.<Long>emptySet());
        ctx.setRequestOutPoolIds(Collections.<Long>emptySet());
        ctx.setTargetPoolRelations(Collections.<String, List<Long>>emptyMap());
        ctx.setPoolMap(Collections.<Long, InvestmentPoolBo>singletonMap(1L, pool));

        List<String> failures = service.checkInConditions(ctx);

        assertThat(failures).contains("目标投资池已锁定");
    }

    /** 验证目标池配置冻结期且证券仍在冻结期内时调出校验应失败。 */
    @Test
    public void checkOutConditionsShouldFailWhenFrozen() {
        SecurityPoolAdjustService service = AbsIdentityTestSupport.withIdentity(new SecurityPoolAdjustService());
        // 构建配置30天冻结期的目标池
        InvestmentPoolBo pool = new InvestmentPoolBo();
        pool.setId(1L);
        pool.setFrozenPeriodIn(30);
        AdjustCheckContext ctx = new AdjustCheckContext();
        ctx.setSecurityInfo(new SecurityInfoBo());
        ctx.setTargetPool(pool);
        // 证券当前在目标池中（调出前置）
        Set<Long> currentPoolIds = new HashSet<>();
        currentPoolIds.add(1L);
        ctx.setCurrentPoolIds(currentPoolIds);
        ctx.setRequestInPoolIds(Collections.<Long>emptySet());
        ctx.setRequestOutPoolIds(Collections.<Long>emptySet());
        ctx.setTargetPoolRelations(Collections.<String, List<Long>>emptyMap());
        ctx.setPoolMap(Collections.<Long, InvestmentPoolBo>singletonMap(1L, pool));
        // 入池时间为当前时间，仍在30天冻结期内
        ctx.setTargetPoolEntryTime(new Date());

        List<String> failures = service.checkOutConditions(ctx);

        assertThat(failures).contains("证券仍在目标投资池冻结期内");
    }

    /** 验证证券品种不在目标池配置的投资品种内时调入校验应失败。 */
    @Test
    public void checkInConditionsShouldFailWhenVarietyMismatch() {
        SecurityPoolAdjustMapper mapper = mock(SecurityPoolAdjustMapper.class);
        SecurityPoolAdjustService service = AbsIdentityTestSupport.withIdentity(new SecurityPoolAdjustService());
        ReflectionTestUtils.setField(service, "securityPoolAdjustMapper", mapper);
        // 目标池仅允许 bond，证券品种为 fund
        InvestmentPoolBo pool = new InvestmentPoolBo();
        pool.setId(1L);
        pool.setPoolName("信用债大库");
        pool.setVarietyCodes("[\"bond\"]");
        SecurityInfoBo sec = new SecurityInfoBo();
        sec.setSecurityType("fund_type");
        when(mapper.queryCategoryTypeBySecurityType("fund_type")).thenReturn("fund");
        AdjustCheckContext ctx = new AdjustCheckContext();
        ctx.setSecurityInfo(sec);
        ctx.setTargetPool(pool);
        ctx.setCurrentPoolIds(Collections.<Long>emptySet());
        ctx.setRequestInPoolIds(Collections.<Long>emptySet());
        ctx.setRequestOutPoolIds(Collections.<Long>emptySet());
        ctx.setTargetPoolRelations(Collections.<String, List<Long>>emptyMap());
        ctx.setPoolMap(Collections.<Long, InvestmentPoolBo>singletonMap(1L, pool));

        List<String> failures = service.checkInConditions(ctx);

        assertThat(failures).contains("证券不在本池投资品种范围内");
    }

    /** 验证证券市场不在目标池配置的投资市场内时调入校验应失败。 */
    @Test
    public void checkInConditionsShouldFailWhenMarketMismatch() {
        SecurityPoolAdjustMapper mapper = mock(SecurityPoolAdjustMapper.class);
        SecurityPoolAdjustService service = AbsIdentityTestSupport.withIdentity(new SecurityPoolAdjustService());
        ReflectionTestUtils.setField(service, "securityPoolAdjustMapper", mapper);
        SecurityMarketService markets = mock(SecurityMarketService.class);
        ReflectionTestUtils.setField(service, "securityMarketService", markets);
        // 目标池仅允许 SSE（沪市），证券仅在深市
        InvestmentPoolBo pool = new InvestmentPoolBo();
        pool.setId(1L);
        pool.setPoolName("沪市池");
        pool.setMarketCodes("[\"SSE\"]");
        SecurityInfoBo sec = new SecurityInfoBo();
        AdjustCheckContext ctx = new AdjustCheckContext();
        ctx.setSecurityInfo(sec);
        ctx.setTargetPool(pool);
        ctx.setCurrentPoolIds(Collections.<Long>emptySet());
        ctx.setRequestInPoolIds(Collections.<Long>emptySet());
        ctx.setRequestOutPoolIds(Collections.<Long>emptySet());
        ctx.setTargetPoolRelations(Collections.<String, List<Long>>emptyMap());
        ctx.setPoolMap(Collections.<Long, InvestmentPoolBo>singletonMap(1L, pool));

        List<String> failures = service.checkInConditions(ctx);

        assertThat(failures).contains("证券不在本池投资市场范围内");
    }

    /** 验证目标池来源池限制可由本次同批调入来源池满足。 */
    @Test
    public void checkInConditionsShouldPassWhenSourcePoolIncludedInRequest() {
        SecurityPoolAdjustService service = buildServiceWithMapper();
        AdjustCheckContext ctx = buildSourcePoolContext();
        ctx.setCurrentPoolIds(Collections.<Long>emptySet());
        ctx.setRequestInPoolIds(new HashSet<Long>(Collections.singletonList(2L)));

        List<String> failures = service.checkInConditions(ctx);

        assertThat(failures).isEmpty();
    }

    /** 验证目标池来源池限制未被当前池或本次请求满足时应失败。 */
    @Test
    public void checkInConditionsShouldFailWhenSourcePoolNotSatisfied() {
        SecurityPoolAdjustService service = buildServiceWithMapper();
        AdjustCheckContext ctx = buildSourcePoolContext();
        ctx.setCurrentPoolIds(Collections.<Long>emptySet());
        ctx.setRequestInPoolIds(Collections.<Long>emptySet());

        List<String> failures = service.checkInConditions(ctx);

        assertThat(failures).contains("目标池配置了来源池限制，证券须先在以下池中：信用债大库/一级库");
    }

    /** 验证证券当前已在来源池时来源池限制仍按原逻辑通过。 */
    @Test
    public void checkInConditionsShouldPassWhenSecurityAlreadyInSourcePool() {
        SecurityPoolAdjustService service = buildServiceWithMapper();
        AdjustCheckContext ctx = buildSourcePoolContext();
        ctx.setCurrentPoolIds(new HashSet<Long>(Collections.singletonList(2L)));
        ctx.setRequestInPoolIds(Collections.<Long>emptySet());

        List<String> failures = service.checkInConditions(ctx);

        assertThat(failures).isEmpty();
    }

    /** 构建仅用于来源池限制校验的服务实例。 */
    private SecurityPoolAdjustService buildServiceWithMapper() {
        SecurityPoolAdjustService service = AbsIdentityTestSupport.withIdentity(new SecurityPoolAdjustService());
        ReflectionTestUtils.setField(service, "securityPoolAdjustMapper", mock(SecurityPoolAdjustMapper.class));
        return service;
    }

    /** 构建配置来源池限制的调库校验上下文。 */
    private AdjustCheckContext buildSourcePoolContext() {
        InvestmentPoolBo targetPool = new InvestmentPoolBo();
        targetPool.setId(1L);
        targetPool.setPoolName("信用债大库/二级库");
        targetPool.setPoolCategory("bond");
        InvestmentPoolBo sourcePool = new InvestmentPoolBo();
        sourcePool.setId(2L);
        sourcePool.setPoolName("信用债大库/一级库");
        sourcePool.setPoolCategory("bond");
        Map<String, List<Long>> relations = new HashMap<>();
        relations.put(RelationType.SOURCE.getCode(), Collections.singletonList(2L));
        Map<Long, InvestmentPoolBo> poolMap = new HashMap<>();
        poolMap.put(1L, targetPool);
        poolMap.put(2L, sourcePool);
        SecurityInfoBo sec = new SecurityInfoBo();
        sec.setWindCode("110010123");
        AdjustCheckContext ctx = new AdjustCheckContext();
        ctx.setSecurityInfo(sec);
        ctx.setTargetPool(targetPool);
        ctx.setRequestOutPoolIds(Collections.<Long>emptySet());
        ctx.setTargetPoolRelations(relations);
        ctx.setPoolMap(poolMap);
        return ctx;
    }

    /** 验证债券已到期时调入校验应失败（类型特有 checkBondIn）。 */
    @Test
    public void checkInConditionsShouldFailWhenBondMaturity() {
        SecurityPoolAdjustService service = AbsIdentityTestSupport.withIdentity(new SecurityPoolAdjustService());
        SecurityPoolAdjustMapper mapper = mock(SecurityPoolAdjustMapper.class);
        ReflectionTestUtils.setField(service, "securityPoolAdjustMapper", mapper);
        InvestmentPoolBo pool = new InvestmentPoolBo();
        pool.setId(1L);
        SecurityInfoBo sec = new SecurityInfoBo();
        sec.setMaturityDate("20991231");
        sec.setDelistDate("20200101");
        sec.setSecurityStatus("L");
        AdjustCheckContext ctx = new AdjustCheckContext();
        ctx.setSecurityInfo(sec);
        ctx.setTargetPool(pool);
        ctx.setCategoryType("bond");
        ctx.setCurrentPoolIds(Collections.<Long>emptySet());
        ctx.setRequestInPoolIds(Collections.<Long>emptySet());
        ctx.setRequestOutPoolIds(Collections.<Long>emptySet());
        ctx.setTargetPoolRelations(Collections.<String, List<Long>>emptyMap());
        ctx.setPoolMap(Collections.<Long, InvestmentPoolBo>singletonMap(1L, pool));

        assertThat(service.checkInConditions(ctx)).doesNotContain("债券已到期");
        sec.setDelistDate("20991231");
        sec.setSecurityStatus("D");
        assertThat(service.checkInConditions(ctx)).contains("债券已到期");
    }

    /** 验证股票已退市时调入校验应失败（类型特有 checkStockIn）。 */
    @Test
    public void checkInConditionsShouldFailWhenStockDelist() {
        SecurityPoolAdjustService service = AbsIdentityTestSupport.withIdentity(new SecurityPoolAdjustService());
        SecurityPoolAdjustMapper mapper = mock(SecurityPoolAdjustMapper.class);
        ReflectionTestUtils.setField(service, "securityPoolAdjustMapper", mapper);
        InvestmentPoolBo pool = new InvestmentPoolBo();
        pool.setId(1L);
        SecurityInfoBo sec = new SecurityInfoBo();
        sec.setDelistDate("20200101");
        sec.setSecurityStatus("L");
        AdjustCheckContext ctx = new AdjustCheckContext();
        ctx.setSecurityInfo(sec);
        ctx.setTargetPool(pool);
        ctx.setCategoryType("stock");
        ctx.setCurrentPoolIds(Collections.<Long>emptySet());
        ctx.setRequestInPoolIds(Collections.<Long>emptySet());
        ctx.setRequestOutPoolIds(Collections.<Long>emptySet());
        ctx.setTargetPoolRelations(Collections.<String, List<Long>>emptyMap());
        ctx.setPoolMap(Collections.<Long, InvestmentPoolBo>singletonMap(1L, pool));

        assertThat(service.checkInConditions(ctx)).doesNotContain("股票已退市");
        sec.setDelistDate(null);
        sec.setSecurityStatus("D");
        assertThat(service.checkInConditions(ctx)).contains("股票已退市");
    }

    /** 验证证券在全局禁投池时调入校验应失败。 */
    @Test
    public void checkInConditionsShouldFailWhenInForbiddenPool() {
        SecurityPoolAdjustMapper mapper = mock(SecurityPoolAdjustMapper.class);
        SecurityPoolAdjustService service = AbsIdentityTestSupport.withIdentity(new SecurityPoolAdjustService());
        ReflectionTestUtils.setField(service, "securityPoolAdjustMapper", mapper);
        InvestmentPoolBo pool = new InvestmentPoolBo();
        pool.setId(1L);
        SecurityInfoBo sec = new SecurityInfoBo();
        sec.setWindCode("110010123");
        when(mapper.querySecurityInForbiddenPool("110010123")).thenReturn(true);
        AdjustCheckContext ctx = new AdjustCheckContext();
        ctx.setSecurityInfo(sec);
        ctx.setTargetPool(pool);
        ctx.setCurrentPoolIds(Collections.<Long>emptySet());
        ctx.setRequestInPoolIds(Collections.<Long>emptySet());
        ctx.setRequestOutPoolIds(Collections.<Long>emptySet());
        ctx.setTargetPoolRelations(Collections.<String, List<Long>>emptyMap());
        ctx.setPoolMap(Collections.<Long, InvestmentPoolBo>singletonMap(1L, pool));

        List<String> failures = service.checkInConditions(ctx);

        assertThat(failures).contains("证券当前在禁止池中");
    }

    /** 证券池联动调入 15 或 23 时，黑名单质押库应按本批次预计状态通过三条件校验。 */
    @Test
    public void checkInConditionsShouldUseProjectedConditionPoolForBlacklist() {
        SecurityPoolAdjustMapper mapper = mock(SecurityPoolAdjustMapper.class);
        PledgeBlacklistRuleService blacklistRuleService = mock(PledgeBlacklistRuleService.class);
        SecurityPoolAdjustService service = AbsIdentityTestSupport.withIdentity(new SecurityPoolAdjustService());
        ReflectionTestUtils.setField(service, "securityPoolAdjustMapper", mapper);
        ReflectionTestUtils.setField(service, "pledgeBlacklistRuleService", blacklistRuleService);

        InvestmentPoolBo blacklistPool = new InvestmentPoolBo();
        blacklistPool.setId(PledgeBlacklistRuleService.BLACKLIST_POOL_ID);
        blacklistPool.setPoolCategory("bond");
        SecurityInfoBo security = new SecurityInfoBo();
        security.setWindCode("BOND-BLACKLIST-001");
        security.setIssuerCode("C-BLACKLIST-001");
        AdjustCheckContext ctx = new AdjustCheckContext();
        ctx.setSecurityInfo(security);
        ctx.setTargetPool(blacklistPool);
        ctx.setCurrentPoolIds(Collections.<Long>emptySet());
        ctx.setRequestOutPoolIds(Collections.<Long>emptySet());
        ctx.setTargetPoolRelations(Collections.<String, List<Long>>emptyMap());
        ctx.setPoolMap(Collections.singletonMap(blacklistPool.getId(), blacklistPool));
        when(mapper.querySecurityInForbiddenPool(security.getWindCode())).thenReturn(false);

        ctx.setRequestInPoolIds(Collections.singleton(PledgeBlacklistRuleService.FORBIDDEN_POOL_ID));
        assertThat(service.checkInConditions(ctx)).isEmpty();
        verify(blacklistRuleService).validate(security.getIssuerCode(), "调入",
                Collections.singleton(PledgeBlacklistRuleService.FORBIDDEN_POOL_ID),
                Collections.<Long>emptySet());

        ctx.setRequestInPoolIds(Collections.singleton(PledgeBlacklistRuleService.KEY_WATCH_POOL_ID));
        assertThat(service.checkInConditions(ctx)).isEmpty();
        verify(blacklistRuleService).validate(security.getIssuerCode(), "调入",
                Collections.singleton(PledgeBlacklistRuleService.KEY_WATCH_POOL_ID),
                Collections.<Long>emptySet());
    }

    /** 验证债券不应被股票入池评级限制误拦截。 */
    @Test
    public void checkInConditionsShouldNotFailBondWhenGradeAstrictConfigured() {
        SecurityPoolAdjustMapper mapper = mock(SecurityPoolAdjustMapper.class);
        SecurityPoolAdjustService service = AbsIdentityTestSupport.withIdentity(new SecurityPoolAdjustService());
        ReflectionTestUtils.setField(service, "securityPoolAdjustMapper", mapper);
        InvestmentPoolBo pool = new InvestmentPoolBo();
        pool.setId(1L);
        pool.setPoolCategory("bond");
        pool.setGradeAstrict("1,2");
        SecurityInfoBo sec = new SecurityInfoBo();
        sec.setWindCode("110010123");
        sec.setRatingBond("A");
        AdjustCheckContext ctx = new AdjustCheckContext();
        ctx.setSecurityInfo(sec);
        ctx.setTargetPool(pool);
        ctx.setCategoryType("bond");
        ctx.setCurrentPoolIds(Collections.<Long>emptySet());
        ctx.setRequestInPoolIds(Collections.<Long>emptySet());
        ctx.setRequestOutPoolIds(Collections.<Long>emptySet());
        ctx.setTargetPoolRelations(Collections.<String, List<Long>>emptyMap());
        ctx.setPoolMap(Collections.<Long, InvestmentPoolBo>singletonMap(1L, pool));

        List<String> failures = service.checkInConditions(ctx);

        assertThat(failures).isEmpty();
    }

    /** 验证股票评级来源未接入时，股票入池评级限制暂不强拦。 */
    @Test
    public void checkInConditionsShouldSkipStockGradeAstrictWhenRatingSourceMissing() {
        SecurityPoolAdjustMapper mapper = mock(SecurityPoolAdjustMapper.class);
        SecurityPoolAdjustService service = AbsIdentityTestSupport.withIdentity(new SecurityPoolAdjustService());
        ReflectionTestUtils.setField(service, "securityPoolAdjustMapper", mapper);
        InvestmentPoolBo pool = new InvestmentPoolBo();
        pool.setId(1L);
        pool.setPoolCategory("bond");
        pool.setGradeAstrict("1,2");
        SecurityInfoBo sec = new SecurityInfoBo();
        sec.setWindCode("600000.SH");
        AdjustCheckContext ctx = new AdjustCheckContext();
        ctx.setSecurityInfo(sec);
        ctx.setTargetPool(pool);
        ctx.setCategoryType("stock");
        ctx.setCurrentPoolIds(Collections.<Long>emptySet());
        ctx.setRequestInPoolIds(Collections.<Long>emptySet());
        ctx.setRequestOutPoolIds(Collections.<Long>emptySet());
        ctx.setTargetPoolRelations(Collections.<String, List<Long>>emptyMap());
        ctx.setPoolMap(Collections.<Long, InvestmentPoolBo>singletonMap(1L, pool));

        List<String> failures = service.checkInConditions(ctx);

        assertThat(failures).isEmpty();
    }

    /** 验证跨大类目标池在调入和调出校验中均会被阻断 */
    @Test
    public void checkConditionsShouldBlockNonBondPoolCategory() {
        SecurityPoolAdjustService service = buildServiceWithMapper();
        InvestmentPoolBo stockPool = buildPool(1L, null, "公司股票库");
        stockPool.setPoolCategory("stock");
        SecurityInfoBo sec = new SecurityInfoBo();
        sec.setWindCode("110010123");
        AdjustCheckContext ctx = new AdjustCheckContext();
        ctx.setSecurityInfo(sec);
        ctx.setTargetPool(stockPool);
        ctx.setCurrentPoolIds(Collections.singleton(1L));
        ctx.setRequestInPoolIds(Collections.<Long>emptySet());
        ctx.setRequestOutPoolIds(Collections.<Long>emptySet());
        ctx.setTargetPoolRelations(Collections.<String, List<Long>>emptyMap());
        ctx.setPoolMap(Collections.singletonMap(1L, stockPool));

        assertThat(service.checkInConditions(ctx)).contains("目标投资池不属于债券大类");
        assertThat(service.checkOutConditions(ctx)).contains("目标投资池不属于债券大类");
    }

    /** 行业限制校验：证券行业与池配置不符时应返回失败原因。 */
    @Test
    public void inCheckIndustryShouldFailWhenMismatch() {
        SecurityPoolAdjustService service = AbsIdentityTestSupport.withIdentity(new SecurityPoolAdjustService());
        InvestmentPoolBo pool = new InvestmentPoolBo();
        pool.setIndustryCode("制造业");
        SecurityInfoBo sec = new SecurityInfoBo();
        sec.setIndustryName("金融业");
        AdjustCheckContext ctx = new AdjustCheckContext();
        ctx.setTargetPool(pool);
        ctx.setSecurityInfo(sec);
        String failure = ReflectionTestUtils.invokeMethod(service, "inCheckIndustry", ctx);
        assertThat(failure).isEqualTo("证券行业与目标池行业配置不一致");
    }

    /** 行业限制校验：证券行业匹配时应通过。 */
    @Test
    public void inCheckIndustryShouldPassWhenMatch() {
        SecurityPoolAdjustService service = AbsIdentityTestSupport.withIdentity(new SecurityPoolAdjustService());
        InvestmentPoolBo pool = new InvestmentPoolBo();
        pool.setIndustryCode("制造业");
        SecurityInfoBo sec = new SecurityInfoBo();
        sec.setIndustryName("制造业");
        AdjustCheckContext ctx = new AdjustCheckContext();
        ctx.setTargetPool(pool);
        ctx.setSecurityInfo(sec);
        String failure = ReflectionTestUtils.invokeMethod(service, "inCheckIndustry", ctx);
        assertThat(failure).isNull();
    }

    /** 行业限制校验：industry_exponent!=0（行业指数模式）时应跳过。 */
    @Test
    public void inCheckIndustryShouldSkipWhenExponentNonZero() {
        SecurityPoolAdjustService service = AbsIdentityTestSupport.withIdentity(new SecurityPoolAdjustService());
        InvestmentPoolBo pool = new InvestmentPoolBo();
        pool.setIndustryCode("制造业");
        pool.setIndustryExponent(1);
        SecurityInfoBo sec = new SecurityInfoBo();
        sec.setIndustryName("金融业");
        AdjustCheckContext ctx = new AdjustCheckContext();
        ctx.setTargetPool(pool);
        ctx.setSecurityInfo(sec);
        String failure = ReflectionTestUtils.invokeMethod(service, "inCheckIndustry", ctx);
        assertThat(failure).isNull();
    }

    /** 基金评分校验：未传 fundRate 时应返回失败原因。 */
    @Test
    public void inCheckFundRateShouldFailWhenFundRateMissing() {
        SecurityPoolAdjustService service = AbsIdentityTestSupport.withIdentity(new SecurityPoolAdjustService());
        InvestmentPoolBo pool = new InvestmentPoolBo();
        pool.setPoolName("基金池");
        pool.setFundRateLimit("3<=#rate<=8");
        AdjustCheckContext ctx = new AdjustCheckContext();
        ctx.setTargetPool(pool);
        // 未传 fundRate
        String failure = ReflectionTestUtils.invokeMethod(service, "inCheckFundRate", ctx);
        assertThat(failure).isEqualTo("基金池的评分，必须在3<=基金评分<=8");
    }

    /** 基金评分校验：fundRate 在范围内时应通过。 */
    @Test
    public void inCheckFundRateShouldPassWhenWithinRange() {
        SecurityPoolAdjustService service = AbsIdentityTestSupport.withIdentity(new SecurityPoolAdjustService());
        InvestmentPoolBo pool = new InvestmentPoolBo();
        pool.setPoolName("基金池");
        pool.setFundRateLimit("3<=#rate<=8");
        AdjustCheckContext ctx = new AdjustCheckContext();
        ctx.setTargetPool(pool);
        ctx.setFundRate("5");
        String failure = ReflectionTestUtils.invokeMethod(service, "inCheckFundRate", ctx);
        assertThat(failure).isNull();
    }

    /** 基金评分校验：fundRate 超过上限时应返回失败原因。 */
    @Test
    public void inCheckFundRateShouldFailWhenAboveUpper() {
        SecurityPoolAdjustService service = AbsIdentityTestSupport.withIdentity(new SecurityPoolAdjustService());
        InvestmentPoolBo pool = new InvestmentPoolBo();
        pool.setPoolName("基金池");
        pool.setFundRateLimit("3<=#rate<=8");
        AdjustCheckContext ctx = new AdjustCheckContext();
        ctx.setTargetPool(pool);
        ctx.setFundRate("10");
        String failure = ReflectionTestUtils.invokeMethod(service, "inCheckFundRate", ctx);
        assertThat(failure).isEqualTo("基金池的评分，必须在3<=基金评分<=8");
    }

    /** 基金评分校验：池未配置 fund_rate_limit 时应跳过。 */
    @Test
    public void inCheckFundRateShouldSkipWhenNoLimit() {
        SecurityPoolAdjustService service = AbsIdentityTestSupport.withIdentity(new SecurityPoolAdjustService());
        InvestmentPoolBo pool = new InvestmentPoolBo();
        pool.setPoolName("基金池");
        AdjustCheckContext ctx = new AdjustCheckContext();
        ctx.setTargetPool(pool);
        ctx.setFundRate("5");
        String failure = ReflectionTestUtils.invokeMethod(service, "inCheckFundRate", ctx);
        assertThat(failure).isNull();
    }

    /** 开放日校验：启用开放日且当日不在开放区间时应返回失败原因。 */
    @Test
    public void inCheckOpenDayShouldFailWhenNotInOpenDay() {
        SecurityPoolAdjustMapper mapper = mock(SecurityPoolAdjustMapper.class);
        SecurityPoolAdjustService service = AbsIdentityTestSupport.withIdentity(new SecurityPoolAdjustService());
        ReflectionTestUtils.setField(service, "securityPoolAdjustMapper", mapper);
        InvestmentPoolBo pool = new InvestmentPoolBo();
        pool.setId(1L);
        pool.setOpenDayAdjust(1);
        AdjustCheckContext ctx = new AdjustCheckContext();
        ctx.setTargetPool(pool);
        // 当日不在开放区间
        when(mapper.queryPoolInOpenDay(any(Long.class), any(String.class))).thenReturn(false);
        String failure = ReflectionTestUtils.invokeMethod(service, "inCheckOpenDay", ctx);
        assertThat(failure).isEqualTo("当前不在本池开放日内");
    }

    /** 开放日校验：启用开放日且当日在开放区间时应通过。 */
    @Test
    public void inCheckOpenDayShouldPassWhenInOpenDay() {
        SecurityPoolAdjustMapper mapper = mock(SecurityPoolAdjustMapper.class);
        SecurityPoolAdjustService service = AbsIdentityTestSupport.withIdentity(new SecurityPoolAdjustService());
        ReflectionTestUtils.setField(service, "securityPoolAdjustMapper", mapper);
        InvestmentPoolBo pool = new InvestmentPoolBo();
        pool.setId(1L);
        pool.setOpenDayAdjust(1);
        AdjustCheckContext ctx = new AdjustCheckContext();
        ctx.setTargetPool(pool);
        // 当日在开放区间
        when(mapper.queryPoolInOpenDay(any(Long.class), any(String.class))).thenReturn(true);
        String failure = ReflectionTestUtils.invokeMethod(service, "inCheckOpenDay", ctx);
        assertThat(failure).isNull();
    }

    /** 开放日校验：未启用开放日（open_day_adjust 空/0）时应跳过，不查开放日表。 */
    @Test
    public void inCheckOpenDayShouldSkipWhenNotEnabled() {
        SecurityPoolAdjustMapper mapper = mock(SecurityPoolAdjustMapper.class);
        SecurityPoolAdjustService service = AbsIdentityTestSupport.withIdentity(new SecurityPoolAdjustService());
        ReflectionTestUtils.setField(service, "securityPoolAdjustMapper", mapper);
        InvestmentPoolBo pool = new InvestmentPoolBo();
        pool.setId(1L);
        AdjustCheckContext ctx = new AdjustCheckContext();
        ctx.setTargetPool(pool);
        String failure = ReflectionTestUtils.invokeMethod(service, "inCheckOpenDay", ctx);
        assertThat(failure).isNull();
        verify(mapper, never()).queryPoolInOpenDay(any(Long.class), any(String.class));
    }

    /** 主体债入库规则：目标池在矩阵允许列表内时应通过。 */
    @Test
    public void inCheckMainGradeRuleShouldPassWhenTargetPoolAllowed() {
        SecurityPoolAdjustMapper mapper = mock(SecurityPoolAdjustMapper.class);
        CreditBondGradeRuleMapper gradeRuleMapper = mock(CreditBondGradeRuleMapper.class);
        SecurityPoolAdjustService service = AbsIdentityTestSupport.withIdentity(new SecurityPoolAdjustService());
        ReflectionTestUtils.setField(service, "securityPoolAdjustMapper", mapper);
        ReflectionTestUtils.setField(service, "creditBondGradeRuleMapper", gradeRuleMapper);
        InvestmentPoolBo pool = new InvestmentPoolBo();
        pool.setId(2L);
        pool.setPoolType("credit_bond");
        pool.setPoolName("一级库");
        SecurityInfoBo sec = new SecurityInfoBo();
        sec.setSecurityType("corporate_bond");
        sec.setInnerIssuerRating("1");
        // date_exists_str 解析后大于 5 年 → GT_5
        sec.setDateExistsStr("5年1天");
        AdjustCheckContext ctx = new AdjustCheckContext();
        ctx.setTargetPool(pool);
        ctx.setSecurityInfo(sec);
        ctx.setPoolMap(Collections.singletonMap(2L, pool));
        // 期限档 GT_5：剩余期限年 > 5
        CreditBondTermBucketBo gt5 = new CreditBondTermBucketBo();
        gt5.setBucketCode("GT_5");
        gt5.setMinTermYear(new BigDecimal("5"));
        gt5.setMinInclusive(0);
        when(gradeRuleMapper.queryEnabledTermBucketList()).thenReturn(Collections.singletonList(gt5));
        when(gradeRuleMapper.queryAllowedPoolIdsByGradeAndBucket(any(String.class), any(String.class)))
                .thenReturn(Collections.singletonList(2L));
        String failure = ReflectionTestUtils.invokeMethod(service, "inCheckMainGradeRule", ctx);
        assertThat(failure).isNull();
    }

    /** 主体债入库规则：目标池不在矩阵允许列表时应返回失败原因。 */
    @Test
    public void inCheckMainGradeRuleShouldFailWhenTargetPoolNotAllowed() {
        SecurityPoolAdjustMapper mapper = mock(SecurityPoolAdjustMapper.class);
        CreditBondGradeRuleMapper gradeRuleMapper = mock(CreditBondGradeRuleMapper.class);
        SecurityPoolAdjustService service = AbsIdentityTestSupport.withIdentity(new SecurityPoolAdjustService());
        ReflectionTestUtils.setField(service, "securityPoolAdjustMapper", mapper);
        ReflectionTestUtils.setField(service, "creditBondGradeRuleMapper", gradeRuleMapper);
        InvestmentPoolBo targetPool = new InvestmentPoolBo();
        targetPool.setId(5L);
        targetPool.setPoolType("credit_bond");
        targetPool.setPoolName("五级库");
        SecurityInfoBo sec = new SecurityInfoBo();
        sec.setSecurityType("corporate_bond");
        sec.setInnerIssuerRating("4");
        // date_exists_str 解析后大于 5 年，与 GT_5 档匹配
        sec.setDateExistsStr("5年1天");
        // 池名映射（允许池 2/3 + 目标池 5）
        Map<Long, InvestmentPoolBo> poolMap = new HashMap<>();
        InvestmentPoolBo p2 = new InvestmentPoolBo(); p2.setId(2L); p2.setPoolName("一级库"); poolMap.put(2L, p2);
        InvestmentPoolBo p3 = new InvestmentPoolBo(); p3.setId(3L); p3.setPoolName("二级库"); poolMap.put(3L, p3);
        poolMap.put(5L, targetPool);
        AdjustCheckContext ctx = new AdjustCheckContext();
        ctx.setTargetPool(targetPool);
        ctx.setSecurityInfo(sec);
        ctx.setPoolMap(poolMap);
        CreditBondTermBucketBo gt5 = new CreditBondTermBucketBo();
        gt5.setBucketCode("GT_5");
        gt5.setMinTermYear(new BigDecimal("5"));
        gt5.setMinInclusive(0);
        when(gradeRuleMapper.queryEnabledTermBucketList()).thenReturn(Collections.singletonList(gt5));
        // 矩阵允许一/二级库，不含五级库
        when(gradeRuleMapper.queryAllowedPoolIdsByGradeAndBucket(any(String.class), any(String.class)))
                .thenReturn(Arrays.asList(2L, 3L));
        String failure = ReflectionTestUtils.invokeMethod(service, "inCheckMainGradeRule", ctx);
        assertThat(failure).isEqualTo("目标池「五级库」不在入库矩阵允许范围内（允许：一级库、二级库）");
    }

    /** 主体债入库规则：矩阵允许池列表为空时应返回失败原因。 */
    @Test
    public void inCheckMainGradeRuleShouldFailWhenAllowedPoolsEmpty() {
        SecurityPoolAdjustMapper mapper = mock(SecurityPoolAdjustMapper.class);
        CreditBondGradeRuleMapper gradeRuleMapper = mock(CreditBondGradeRuleMapper.class);
        SecurityPoolAdjustService service = AbsIdentityTestSupport.withIdentity(new SecurityPoolAdjustService());
        ReflectionTestUtils.setField(service, "securityPoolAdjustMapper", mapper);
        ReflectionTestUtils.setField(service, "creditBondGradeRuleMapper", gradeRuleMapper);
        InvestmentPoolBo pool = new InvestmentPoolBo();
        pool.setId(2L);
        pool.setPoolType("credit_bond");
        pool.setPoolName("一级库");
        SecurityInfoBo sec = new SecurityInfoBo();
        sec.setSecurityType("corporate_bond");
        sec.setInnerIssuerRating("1");
        sec.setDateExistsStr("5年1天");
        AdjustCheckContext ctx = new AdjustCheckContext();
        ctx.setTargetPool(pool);
        ctx.setSecurityInfo(sec);
        ctx.setPoolMap(Collections.singletonMap(2L, pool));
        CreditBondTermBucketBo gt5 = new CreditBondTermBucketBo();
        gt5.setBucketCode("GT_5");
        gt5.setMinTermYear(new BigDecimal("5"));
        gt5.setMinInclusive(0);
        when(gradeRuleMapper.queryEnabledTermBucketList()).thenReturn(Collections.singletonList(gt5));
        when(gradeRuleMapper.queryAllowedPoolIdsByGradeAndBucket(any(String.class), any(String.class)))
                .thenReturn(Collections.<Long>emptyList());
        String failure = ReflectionTestUtils.invokeMethod(service, "inCheckMainGradeRule", ctx);
        assertThat(failure).isEqualTo("主体债入库矩阵未配置允许池");
    }

    /** 调入校验可同时收集多条失败原因（到期 + 池锁定），供前端分条展示。 */
    @Test
    public void checkInConditionsShouldCollectMultipleFailReasons() {
        SecurityPoolAdjustService service = AbsIdentityTestSupport.withIdentity(new SecurityPoolAdjustService());
        SecurityPoolAdjustMapper mapper = mock(SecurityPoolAdjustMapper.class);
        ReflectionTestUtils.setField(service, "securityPoolAdjustMapper", mapper);
        when(mapper.querySecurityInForbiddenPool(any(String.class))).thenReturn(false);
        InvestmentPoolBo pool = new InvestmentPoolBo();
        pool.setId(2L);
        pool.setPoolName("一级库");
        pool.setLockFlag(1);
        SecurityInfoBo sec = new SecurityInfoBo();
        sec.setWindCode("101.IB");
        sec.setSecurityType("corporate_bond");
        // 摘牌日早于今日
        sec.setMaturityDate("20991231");
        sec.setSecurityStatus("D");
        AdjustCheckContext ctx = new AdjustCheckContext();
        ctx.setTargetPool(pool);
        ctx.setSecurityInfo(sec);
        ctx.setCategoryType("bond");
        ctx.setCurrentPoolIds(Collections.<Long>emptySet());
        ctx.setRequestInPoolIds(Collections.<Long>emptySet());
        ctx.setRequestOutPoolIds(Collections.<Long>emptySet());
        ctx.setTargetPoolRelations(Collections.<String, List<Long>>emptyMap());
        ctx.setPoolMap(Collections.<Long, InvestmentPoolBo>singletonMap(2L, pool));
        List<String> failures = service.checkInConditions(ctx);
        assertThat(failures).contains("目标投资池已锁定", "债券已到期");
        assertThat(failures.size()).isGreaterThanOrEqualTo(2);
    }

    /** 未选权益人的正式和临时 ABS 仅在分级库受限，放开规则时继续允许调入 */
    @Test
    public void emptyAbsSelectionShouldNotUseTemporaryGradeOrGuarantor() {
        SecurityPoolAdjustService service = AbsIdentityTestSupport.withIdentity(new SecurityPoolAdjustService());
        InvestmentPoolBo pool = new InvestmentPoolBo();
        pool.setId(2L);
        SecurityInfoBo sec = new SecurityInfoBo();
        sec.setAbsFlag(1);
        sec.setGuarantFlag(1);
        sec.setInnerGuarantorRating("1");
        AdjustCheckContext ctx = new AdjustCheckContext();
        ctx.setTargetPool(pool);
        ctx.setSecurityInfo(sec);
        for (String source : Arrays.asList("formal", "temporary")) {
            sec.setSecuritySource(source);
            pool.setPoolType("credit_bond");
            ctx.setReleaseRules(false);
            String reason = ReflectionTestUtils.invokeMethod(service, "inCheckMainGradeRule", ctx);
            assertThat(reason).contains("未选择权益人");
            ctx.setReleaseRules(true);
            assertThat((String) ReflectionTestUtils.invokeMethod(service, "inCheckMainGradeRule", ctx)).isNull();
            ctx.setReleaseRules(false);
            pool.setPoolType("observe");
            assertThat((String) ReflectionTestUtils.invokeMethod(service, "inCheckMainGradeRule", ctx)).isNull();
        }
    }

    /** 主体债入库规则：主体无内评分时应返回失败原因。 */
    @Test
    public void inCheckMainGradeRuleShouldFailWhenNoGrade() {
        SecurityPoolAdjustMapper mapper = mock(SecurityPoolAdjustMapper.class);
        CreditBondGradeRuleMapper gradeRuleMapper = mock(CreditBondGradeRuleMapper.class);
        SecurityPoolAdjustService service = AbsIdentityTestSupport.withIdentity(new SecurityPoolAdjustService());
        ReflectionTestUtils.setField(service, "securityPoolAdjustMapper", mapper);
        ReflectionTestUtils.setField(service, "creditBondGradeRuleMapper", gradeRuleMapper);
        InvestmentPoolBo pool = new InvestmentPoolBo();
        pool.setId(2L);
        pool.setPoolType("credit_bond");
        SecurityInfoBo sec = new SecurityInfoBo();
        sec.setSecurityType("corporate_bond");
        // 主体无内评分
        AdjustCheckContext ctx = new AdjustCheckContext();
        ctx.setTargetPool(pool);
        ctx.setSecurityInfo(sec);
        String failure = ReflectionTestUtils.invokeMethod(service, "inCheckMainGradeRule", ctx);
        assertThat(failure).isEqualTo("主体无内评分");
    }

    /** 主体债入库规则：剩余期限为空时按最长档 GT_5 继续走矩阵，不跳过。 */
    @Test
    public void inCheckMainGradeRuleShouldDefaultLongestBucketWhenTermMissing() {
        SecurityPoolAdjustMapper mapper = mock(SecurityPoolAdjustMapper.class);
        CreditBondGradeRuleMapper gradeRuleMapper = mock(CreditBondGradeRuleMapper.class);
        SecurityPoolAdjustService service = AbsIdentityTestSupport.withIdentity(new SecurityPoolAdjustService());
        ReflectionTestUtils.setField(service, "securityPoolAdjustMapper", mapper);
        ReflectionTestUtils.setField(service, "creditBondGradeRuleMapper", gradeRuleMapper);
        InvestmentPoolBo pool = new InvestmentPoolBo();
        pool.setId(2L);
        pool.setPoolType("credit_bond");
        pool.setPoolName("一级库");
        SecurityInfoBo sec = new SecurityInfoBo();
        sec.setSecurityType("corporate_bond");
        sec.setInnerIssuerRating("1");
        AdjustCheckContext ctx = new AdjustCheckContext();
        ctx.setTargetPool(pool);
        ctx.setSecurityInfo(sec);
        ctx.setPoolMap(Collections.singletonMap(2L, pool));
        CreditBondTermBucketBo le1 = new CreditBondTermBucketBo();
        le1.setBucketCode("LE_1");
        le1.setMaxTermYear(new BigDecimal("1"));
        le1.setMaxInclusive(1);
        CreditBondTermBucketBo gt5 = new CreditBondTermBucketBo();
        gt5.setBucketCode("GT_5");
        gt5.setMinTermYear(new BigDecimal("5"));
        gt5.setMinInclusive(0);
        when(gradeRuleMapper.queryEnabledTermBucketList()).thenReturn(Arrays.asList(le1, gt5));
        when(gradeRuleMapper.queryAllowedPoolIdsByGradeAndBucket("1", "GT_5"))
                .thenReturn(Collections.singletonList(2L));
        String failure = ReflectionTestUtils.invokeMethod(service, "inCheckMainGradeRule", ctx);
        assertThat(failure).isNull();
        verify(gradeRuleMapper).queryAllowedPoolIdsByGradeAndBucket("1", "GT_5");
    }

    /** 主体债入库规则：已算出期限但落不进任何档时失败，不兜底最长档。 */
    @Test
    public void inCheckMainGradeRuleShouldFailWhenTermDoesNotMatchAnyBucket() {
        SecurityPoolAdjustMapper mapper = mock(SecurityPoolAdjustMapper.class);
        CreditBondGradeRuleMapper gradeRuleMapper = mock(CreditBondGradeRuleMapper.class);
        SecurityPoolAdjustService service = AbsIdentityTestSupport.withIdentity(new SecurityPoolAdjustService());
        ReflectionTestUtils.setField(service, "securityPoolAdjustMapper", mapper);
        ReflectionTestUtils.setField(service, "creditBondGradeRuleMapper", gradeRuleMapper);
        InvestmentPoolBo pool = new InvestmentPoolBo();
        pool.setId(2L);
        pool.setPoolType("credit_bond");
        pool.setPoolName("一级库");
        SecurityInfoBo sec = new SecurityInfoBo();
        sec.setSecurityType("corporate_bond");
        sec.setInnerIssuerRating("1");
        // date_exists_str 为 2 年：LE_1（≤1）与 GT_5（>5）之间缺口
        sec.setDateExistsStr("2年");
        AdjustCheckContext ctx = new AdjustCheckContext();
        ctx.setTargetPool(pool);
        ctx.setSecurityInfo(sec);
        ctx.setPoolMap(Collections.singletonMap(2L, pool));
        CreditBondTermBucketBo le1 = new CreditBondTermBucketBo();
        le1.setBucketCode("LE_1");
        le1.setMaxTermYear(new BigDecimal("1"));
        le1.setMaxInclusive(1);
        CreditBondTermBucketBo gt5 = new CreditBondTermBucketBo();
        gt5.setBucketCode("GT_5");
        gt5.setMinTermYear(new BigDecimal("5"));
        gt5.setMinInclusive(0);
        when(gradeRuleMapper.queryEnabledTermBucketList()).thenReturn(Arrays.asList(le1, gt5));
        String failure = ReflectionTestUtils.invokeMethod(service, "inCheckMainGradeRule", ctx);
        assertThat(failure).isEqualTo("无法匹配债券期限档");
        verify(gradeRuleMapper, never()).queryAllowedPoolIdsByGradeAndBucket(any(String.class), any(String.class));
    }

    /** 主体债入库规则：临时代码无内评默认最低档 4 再走矩阵。 */
    @Test
    public void inCheckMainGradeRuleShouldDefaultGrade4WhenTemporaryNoGrade() {
        SecurityPoolAdjustMapper mapper = mock(SecurityPoolAdjustMapper.class);
        CreditBondGradeRuleMapper gradeRuleMapper = mock(CreditBondGradeRuleMapper.class);
        SecurityPoolAdjustService service = AbsIdentityTestSupport.withIdentity(new SecurityPoolAdjustService());
        ReflectionTestUtils.setField(service, "securityPoolAdjustMapper", mapper);
        ReflectionTestUtils.setField(service, "creditBondGradeRuleMapper", gradeRuleMapper);
        InvestmentPoolBo pool = new InvestmentPoolBo();
        pool.setId(2L);
        pool.setPoolType("credit_bond");
        pool.setPoolName("一级库");
        SecurityInfoBo sec = new SecurityInfoBo();
        sec.setSecurityType("corporate_bond");
        sec.setSecuritySource("temporary");
        // date_exists_str 解析后大于 5 年，与 GT_5 档匹配
        sec.setDateExistsStr("5年1天");
        AdjustCheckContext ctx = new AdjustCheckContext();
        ctx.setTargetPool(pool);
        ctx.setSecurityInfo(sec);
        ctx.setPoolMap(Collections.singletonMap(2L, pool));
        CreditBondTermBucketBo gt5 = new CreditBondTermBucketBo();
        gt5.setBucketCode("GT_5");
        gt5.setMinTermYear(new BigDecimal("5"));
        gt5.setMinInclusive(0);
        when(gradeRuleMapper.queryEnabledTermBucketList()).thenReturn(Collections.singletonList(gt5));
        when(gradeRuleMapper.queryAllowedPoolIdsByGradeAndBucket("4", "GT_5"))
                .thenReturn(Collections.singletonList(2L));
        String failure = ReflectionTestUtils.invokeMethod(service, "inCheckMainGradeRule", ctx);
        assertThat(failure).isNull();
        verify(gradeRuleMapper).queryAllowedPoolIdsByGradeAndBucket("4", "GT_5");
    }

    /** 永续债发债主体内评 1 档：按矩阵最好档下调一级，只留那一档。 */
    @Test
    public void inCheckMainGradeRulePerpetualIssuerGradeOneAllowsOnlyExactDowngrade() {
        SecurityPoolAdjustMapper mapper = mock(SecurityPoolAdjustMapper.class);
        CreditBondGradeRuleMapper gradeRuleMapper = mock(CreditBondGradeRuleMapper.class);
        SecurityPoolAdjustService service = AbsIdentityTestSupport.withIdentity(new SecurityPoolAdjustService());
        ReflectionTestUtils.setField(service, "securityPoolAdjustMapper", mapper);
        ReflectionTestUtils.setField(service, "creditBondGradeRuleMapper", gradeRuleMapper);
        InvestmentPoolBo level1 = new InvestmentPoolBo();
        level1.setId(2L);
        level1.setPoolType("credit_bond");
        level1.setPoolName("一级库");
        level1.setInnerSort(1);
        InvestmentPoolBo level2 = new InvestmentPoolBo();
        level2.setId(3L);
        level2.setPoolType("credit_bond");
        level2.setPoolName("二级库");
        level2.setInnerSort(2);
        InvestmentPoolBo level3 = new InvestmentPoolBo();
        level3.setId(4L);
        level3.setPoolType("credit_bond");
        level3.setPoolName("三级库");
        level3.setInnerSort(3);
        Map<Long, InvestmentPoolBo> poolMap = new HashMap<Long, InvestmentPoolBo>();
        poolMap.put(2L, level1);
        poolMap.put(3L, level2);
        poolMap.put(4L, level3);
        SecurityInfoBo sec = new SecurityInfoBo();
        sec.setSecurityType("corporate_bond");
        sec.setYxFlag(1);
        sec.setInnerIssuerRating("1");
        sec.setDateExistsStr("5年1天");
        CreditBondTermBucketBo gt5 = new CreditBondTermBucketBo();
        gt5.setBucketCode("GT_5");
        gt5.setMinTermYear(new BigDecimal("5"));
        gt5.setMinInclusive(0);
        when(gradeRuleMapper.queryEnabledTermBucketList()).thenReturn(Collections.singletonList(gt5));
        when(gradeRuleMapper.queryAllowedPoolIdsByGradeAndBucket("1", "GT_5"))
                .thenReturn(Collections.singletonList(2L));
        AdjustCheckContext passCtx = new AdjustCheckContext();
        passCtx.setTargetPool(level2);
        passCtx.setSecurityInfo(sec);
        passCtx.setPoolMap(poolMap);
        String passFailure = ReflectionTestUtils.invokeMethod(service, "inCheckMainGradeRule", passCtx);
        assertThat(passFailure).isNull();
        AdjustCheckContext failLevelOne = new AdjustCheckContext();
        failLevelOne.setTargetPool(level1);
        failLevelOne.setSecurityInfo(sec);
        failLevelOne.setPoolMap(poolMap);
        String failOne = ReflectionTestUtils.invokeMethod(service, "inCheckMainGradeRule", failLevelOne);
        assertThat(failOne).isEqualTo("目标池「一级库」不在特殊债调整后的允许范围内（仅 2 级）");
        AdjustCheckContext failCtx = new AdjustCheckContext();
        failCtx.setTargetPool(level3);
        failCtx.setSecurityInfo(sec);
        failCtx.setPoolMap(poolMap);
        String failFailure = ReflectionTestUtils.invokeMethod(service, "inCheckMainGradeRule", failCtx);
        assertThat(failFailure).isEqualTo("目标池「三级库」不在特殊债调整后的允许范围内（仅 2 级）");
    }

    /** 私募债发债主体内评 1 档：只能调入一级库，五级不可过。 */
    @Test
    public void inCheckMainGradeRulePrivateIssuerGradeOneAllowsOnlyLevelOne() {
        SecurityPoolAdjustMapper mapper = mock(SecurityPoolAdjustMapper.class);
        CreditBondGradeRuleMapper gradeRuleMapper = mock(CreditBondGradeRuleMapper.class);
        SecurityPoolAdjustService service = AbsIdentityTestSupport.withIdentity(new SecurityPoolAdjustService());
        ReflectionTestUtils.setField(service, "securityPoolAdjustMapper", mapper);
        ReflectionTestUtils.setField(service, "creditBondGradeRuleMapper", gradeRuleMapper);
        InvestmentPoolBo level1 = new InvestmentPoolBo();
        level1.setId(2L);
        level1.setPoolType("credit_bond");
        level1.setPoolName("一级库");
        level1.setInnerSort(1);
        InvestmentPoolBo level5 = new InvestmentPoolBo();
        level5.setId(6L);
        level5.setPoolType("credit_bond");
        level5.setPoolName("五级库");
        level5.setInnerSort(5);
        Map<Long, InvestmentPoolBo> poolMap = new HashMap<Long, InvestmentPoolBo>();
        poolMap.put(2L, level1);
        poolMap.put(6L, level5);
        SecurityInfoBo sec = new SecurityInfoBo();
        sec.setSecurityType("corporate_bond");
        sec.setPrivateFlag(1);
        sec.setInnerIssuerRating("1");
        sec.setDateExistsStr("5年1天");
        CreditBondTermBucketBo gt5 = new CreditBondTermBucketBo();
        gt5.setBucketCode("GT_5");
        gt5.setMinTermYear(new BigDecimal("5"));
        gt5.setMinInclusive(0);
        when(gradeRuleMapper.queryEnabledTermBucketList()).thenReturn(Collections.singletonList(gt5));
        when(gradeRuleMapper.queryAllowedPoolIdsByGradeAndBucket("1", "GT_5"))
                .thenReturn(Collections.singletonList(2L));
        AdjustCheckContext passCtx = new AdjustCheckContext();
        passCtx.setTargetPool(level1);
        passCtx.setSecurityInfo(sec);
        passCtx.setPoolMap(poolMap);
        String passFailure = ReflectionTestUtils.invokeMethod(service, "inCheckMainGradeRule", passCtx);
        assertThat(passFailure).isNull();
        AdjustCheckContext failCtx = new AdjustCheckContext();
        failCtx.setTargetPool(level5);
        failCtx.setSecurityInfo(sec);
        failCtx.setPoolMap(poolMap);
        String failFailure = ReflectionTestUtils.invokeMethod(service, "inCheckMainGradeRule", failCtx);
        assertThat(failFailure).isEqualTo("目标池「五级库」不在特殊债调整后的允许范围内（仅 1 级）");
    }

    /** 次级债发债主体内评 1 档：只能调入一级库。 */
    @Test
    public void inCheckMainGradeRuleSubordinatedIssuerGradeOneAllowsOnlyLevelOne() {
        SecurityPoolAdjustMapper mapper = mock(SecurityPoolAdjustMapper.class);
        CreditBondGradeRuleMapper gradeRuleMapper = mock(CreditBondGradeRuleMapper.class);
        SecurityPoolAdjustService service = AbsIdentityTestSupport.withIdentity(new SecurityPoolAdjustService());
        ReflectionTestUtils.setField(service, "securityPoolAdjustMapper", mapper);
        ReflectionTestUtils.setField(service, "creditBondGradeRuleMapper", gradeRuleMapper);
        InvestmentPoolBo level1 = new InvestmentPoolBo();
        level1.setId(2L);
        level1.setPoolType("credit_bond");
        level1.setPoolName("一级库");
        level1.setInnerSort(1);
        InvestmentPoolBo level2 = new InvestmentPoolBo();
        level2.setId(3L);
        level2.setPoolType("credit_bond");
        level2.setPoolName("二级库");
        level2.setInnerSort(2);
        Map<Long, InvestmentPoolBo> poolMap = new HashMap<Long, InvestmentPoolBo>();
        poolMap.put(2L, level1);
        poolMap.put(3L, level2);
        SecurityInfoBo sec = new SecurityInfoBo();
        sec.setSecurityType("corporate_bond");
        sec.setCjFlag(1);
        sec.setInnerIssuerRating("1");
        sec.setDateExistsStr("5年1天");
        CreditBondTermBucketBo gt5 = new CreditBondTermBucketBo();
        gt5.setBucketCode("GT_5");
        gt5.setMinTermYear(new BigDecimal("5"));
        gt5.setMinInclusive(0);
        when(gradeRuleMapper.queryEnabledTermBucketList()).thenReturn(Collections.singletonList(gt5));
        when(gradeRuleMapper.queryAllowedPoolIdsByGradeAndBucket("1", "GT_5"))
                .thenReturn(Collections.singletonList(2L));
        AdjustCheckContext passCtx = new AdjustCheckContext();
        passCtx.setTargetPool(level1);
        passCtx.setSecurityInfo(sec);
        passCtx.setPoolMap(poolMap);
        String passFailure = ReflectionTestUtils.invokeMethod(service, "inCheckMainGradeRule", passCtx);
        assertThat(passFailure).isNull();
        AdjustCheckContext failCtx = new AdjustCheckContext();
        failCtx.setTargetPool(level2);
        failCtx.setSecurityInfo(sec);
        failCtx.setPoolMap(poolMap);
        String failFailure = ReflectionTestUtils.invokeMethod(service, "inCheckMainGradeRule", failCtx);
        assertThat(failFailure).isEqualTo("目标池「二级库」不在特殊债调整后的允许范围内（仅 1 级）");
    }

    /** 可调入库：无内评时直接去掉信用债大库（含 1～5 级），保留其他类型池。 */
    @Test
    public void filterInboundByGradeRuleShouldExcludeCreditBondWhenNoGrade() {
        SecurityPoolAdjustMapper adjustMapper = mock(SecurityPoolAdjustMapper.class);
        CreditBondGradeRuleMapper gradeRuleMapper = mock(CreditBondGradeRuleMapper.class);
        SecurityPoolAdjustService service = AbsIdentityTestSupport.withIdentity(new SecurityPoolAdjustService());
        ReflectionTestUtils.setField(service, "securityPoolAdjustMapper", adjustMapper);
        ReflectionTestUtils.setField(service, "creditBondGradeRuleMapper", gradeRuleMapper);

        InvestmentPoolBo creditRoot = buildPool(10L, null, "信用债大库");
        creditRoot.setPoolType("credit_bond");
        InvestmentPoolBo level1 = buildPool(11L, 10L, "一级库");
        level1.setPoolType("credit_bond");
        InvestmentPoolBo level5 = buildPool(15L, 10L, "五级库");
        level5.setPoolType("credit_bond");
        InvestmentPoolBo specialRoot = buildPool(20L, null, "专户产品");
        specialRoot.setPoolType("special_account");
        InvestmentPoolBo specialLeaf = buildPool(21L, 20L, "专户一级");
        specialLeaf.setPoolType("special_account");
        List<InvestmentPoolBo> pools = Arrays.asList(creditRoot, level1, level5, specialRoot, specialLeaf);

        SecurityInfoBo sec = new SecurityInfoBo();
        sec.setSecurityType("corporate_bond");
        // 主体无内评分
        when(adjustMapper.querySecurityBoByCode("NO_GRADE.IB")).thenReturn(sec);
        when(adjustMapper.querySecurityInObservePool("NO_GRADE.IB")).thenReturn(false);
        when(adjustMapper.queryIssuerInObservePool("NO_GRADE.IB")).thenReturn(false);

        SecurityPoolAdjustReq req = new SecurityPoolAdjustReq();
        req.setSecurityCode("NO_GRADE.IB");
        req.setReleaseRules(false);

        List<InvestmentPoolBo> result = ReflectionTestUtils.invokeMethod(
                service, "filterInboundByGradeRule", pools, req);

        assertThat(result).extracting(InvestmentPoolBo::getId).containsExactly(20L, 21L);
        verify(gradeRuleMapper, never()).queryAllowedPoolIdsByGradeAndBucket(any(String.class), any(String.class));
    }

    /** 可调入库：剩余期限为空时按最长档 GT_5 走矩阵，不放开全部信用债分级库。 */
    @Test
    public void filterInboundByGradeRuleShouldDefaultLongestBucketWhenTermMissing() {
        SecurityPoolAdjustMapper adjustMapper = mock(SecurityPoolAdjustMapper.class);
        CreditBondGradeRuleMapper gradeRuleMapper = mock(CreditBondGradeRuleMapper.class);
        SecurityPoolAdjustService service = AbsIdentityTestSupport.withIdentity(new SecurityPoolAdjustService());
        ReflectionTestUtils.setField(service, "securityPoolAdjustMapper", adjustMapper);
        ReflectionTestUtils.setField(service, "creditBondGradeRuleMapper", gradeRuleMapper);

        InvestmentPoolBo creditRoot = buildPool(10L, null, "信用债大库");
        creditRoot.setPoolType("credit_bond");
        InvestmentPoolBo level1 = buildPool(11L, 10L, "一级库");
        level1.setPoolType("credit_bond");
        level1.setPoolLevel(2);
        level1.setInnerSort(1);
        InvestmentPoolBo level5 = buildPool(15L, 10L, "五级库");
        level5.setPoolType("credit_bond");
        level5.setPoolLevel(2);
        level5.setInnerSort(5);
        InvestmentPoolBo specialRoot = buildPool(20L, null, "专户产品");
        specialRoot.setPoolType("special_account");
        InvestmentPoolBo specialLeaf = buildPool(21L, 20L, "专户一级");
        specialLeaf.setPoolType("special_account");
        List<InvestmentPoolBo> pools = Arrays.asList(creditRoot, level1, level5, specialRoot, specialLeaf);

        SecurityInfoBo sec = new SecurityInfoBo();
        sec.setSecurityType("corporate_bond");
        sec.setInnerIssuerRating("1");
        when(adjustMapper.querySecurityBoByCode("NO_TERM.IB")).thenReturn(sec);
        when(adjustMapper.querySecurityInObservePool("NO_TERM.IB")).thenReturn(false);
        when(adjustMapper.queryIssuerInObservePool("NO_TERM.IB")).thenReturn(false);
        CreditBondTermBucketBo le1 = new CreditBondTermBucketBo();
        le1.setBucketCode("LE_1");
        le1.setMaxTermYear(new BigDecimal("1"));
        le1.setMaxInclusive(1);
        CreditBondTermBucketBo gt5 = new CreditBondTermBucketBo();
        gt5.setBucketCode("GT_5");
        gt5.setMinTermYear(new BigDecimal("5"));
        gt5.setMinInclusive(0);
        when(gradeRuleMapper.queryEnabledTermBucketList()).thenReturn(Arrays.asList(le1, gt5));
        when(gradeRuleMapper.queryAllowedPoolIdsByGradeAndBucket("1", "GT_5"))
                .thenReturn(Collections.singletonList(11L));

        SecurityPoolAdjustReq req = new SecurityPoolAdjustReq();
        req.setSecurityCode("NO_TERM.IB");
        req.setReleaseRules(false);

        List<InvestmentPoolBo> result = ReflectionTestUtils.invokeMethod(
                service, "filterInboundByGradeRule", pools, req);

        assertThat(result).extracting(InvestmentPoolBo::getId).containsExactly(10L, 11L, 20L, 21L);
        verify(gradeRuleMapper).queryAllowedPoolIdsByGradeAndBucket("1", "GT_5");
    }

    /** 可调入库：普通债按矩阵精确池，匹配 2、3 级只留 2、3。 */
    @Test
    public void filterInboundByGradeRuleShouldKeepExactMatrixLevelsForOrdinaryBond() {
        SecurityPoolAdjustMapper adjustMapper = mock(SecurityPoolAdjustMapper.class);
        CreditBondGradeRuleMapper gradeRuleMapper = mock(CreditBondGradeRuleMapper.class);
        SecurityPoolAdjustService service = AbsIdentityTestSupport.withIdentity(new SecurityPoolAdjustService());
        ReflectionTestUtils.setField(service, "securityPoolAdjustMapper", adjustMapper);
        ReflectionTestUtils.setField(service, "creditBondGradeRuleMapper", gradeRuleMapper);
        List<InvestmentPoolBo> pools = buildCreditBondTreeWithSpecial();
        SecurityInfoBo sec = new SecurityInfoBo();
        sec.setSecurityType("corporate_bond");
        sec.setInnerIssuerRating("2");
        sec.setDateExistsStr("2年");
        when(adjustMapper.querySecurityBoByCode("ORD.IB")).thenReturn(sec);
        CreditBondTermBucketBo gt1 = new CreditBondTermBucketBo();
        gt1.setBucketCode("GT_1_LE_3");
        gt1.setMinTermYear(new BigDecimal("1"));
        gt1.setMinInclusive(0);
        gt1.setMaxTermYear(new BigDecimal("3"));
        gt1.setMaxInclusive(1);
        when(gradeRuleMapper.queryEnabledTermBucketList()).thenReturn(Collections.singletonList(gt1));
        when(gradeRuleMapper.queryAllowedPoolIdsByGradeAndBucket("2", "GT_1_LE_3"))
                .thenReturn(Arrays.asList(12L, 13L));
        SecurityPoolAdjustReq req = new SecurityPoolAdjustReq();
        req.setSecurityCode("ORD.IB");
        List<InvestmentPoolBo> result = ReflectionTestUtils.invokeMethod(
                service, "filterInboundByGradeRule", pools, req);
        assertThat(result).extracting(InvestmentPoolBo::getId).containsExactly(10L, 12L, 13L, 20L, 21L);
    }

    /** 可调入库：私募非 1 档，矩阵仅一级时下调后开放 2～5。 */
    @Test
    public void filterInboundByGradeRuleShouldOpenTwoToFiveWhenPrivateDowngradeFromLevelOne() {
        SecurityPoolAdjustMapper adjustMapper = mock(SecurityPoolAdjustMapper.class);
        CreditBondGradeRuleMapper gradeRuleMapper = mock(CreditBondGradeRuleMapper.class);
        SecurityPoolAdjustService service = AbsIdentityTestSupport.withIdentity(new SecurityPoolAdjustService());
        ReflectionTestUtils.setField(service, "securityPoolAdjustMapper", adjustMapper);
        ReflectionTestUtils.setField(service, "creditBondGradeRuleMapper", gradeRuleMapper);
        List<InvestmentPoolBo> pools = buildCreditBondTreeWithSpecial();
        SecurityInfoBo sec = new SecurityInfoBo();
        sec.setSecurityType("corporate_bond");
        sec.setPrivateFlag(1);
        sec.setInnerIssuerRating("2");
        sec.setDateExistsStr("5年1天");
        when(adjustMapper.querySecurityBoByCode("PPB.IB")).thenReturn(sec);
        CreditBondTermBucketBo gt5 = new CreditBondTermBucketBo();
        gt5.setBucketCode("GT_5");
        gt5.setMinTermYear(new BigDecimal("5"));
        gt5.setMinInclusive(0);
        when(gradeRuleMapper.queryEnabledTermBucketList()).thenReturn(Collections.singletonList(gt5));
        when(gradeRuleMapper.queryAllowedPoolIdsByGradeAndBucket("2", "GT_5"))
                .thenReturn(Collections.singletonList(11L));
        SecurityPoolAdjustReq req = new SecurityPoolAdjustReq();
        req.setSecurityCode("PPB.IB");
        List<InvestmentPoolBo> result = ReflectionTestUtils.invokeMethod(
                service, "filterInboundByGradeRule", pools, req);
        assertThat(result).extracting(InvestmentPoolBo::getId).containsExactly(10L, 12L, 13L, 14L, 15L, 20L, 21L);
    }

    /** 可调入库：私募非 1 档，矩阵最好档为 2 时下调后开放 3～5。 */
    @Test
    public void filterInboundByGradeRuleShouldOpenThreeToFiveWhenPrivateBestIsTwo() {
        SecurityPoolAdjustMapper adjustMapper = mock(SecurityPoolAdjustMapper.class);
        CreditBondGradeRuleMapper gradeRuleMapper = mock(CreditBondGradeRuleMapper.class);
        SecurityPoolAdjustService service = AbsIdentityTestSupport.withIdentity(new SecurityPoolAdjustService());
        ReflectionTestUtils.setField(service, "securityPoolAdjustMapper", adjustMapper);
        ReflectionTestUtils.setField(service, "creditBondGradeRuleMapper", gradeRuleMapper);
        List<InvestmentPoolBo> pools = buildCreditBondTreeWithSpecial();
        SecurityInfoBo sec = new SecurityInfoBo();
        sec.setSecurityType("corporate_bond");
        sec.setPrivateFlag(1);
        sec.setInnerIssuerRating("2");
        sec.setDateExistsStr("5年1天");
        when(adjustMapper.querySecurityBoByCode("PPB2.IB")).thenReturn(sec);
        CreditBondTermBucketBo gt5 = new CreditBondTermBucketBo();
        gt5.setBucketCode("GT_5");
        gt5.setMinTermYear(new BigDecimal("5"));
        gt5.setMinInclusive(0);
        when(gradeRuleMapper.queryEnabledTermBucketList()).thenReturn(Collections.singletonList(gt5));
        when(gradeRuleMapper.queryAllowedPoolIdsByGradeAndBucket("2", "GT_5"))
                .thenReturn(Arrays.asList(12L, 13L, 14L, 15L));
        SecurityPoolAdjustReq req = new SecurityPoolAdjustReq();
        req.setSecurityCode("PPB2.IB");
        List<InvestmentPoolBo> result = ReflectionTestUtils.invokeMethod(
                service, "filterInboundByGradeRule", pools, req);
        assertThat(result).extracting(InvestmentPoolBo::getId).containsExactly(10L, 13L, 14L, 15L, 20L, 21L);
    }

    /** 可调入库：私募 1 档只能调入一级库。 */
    @Test
    public void filterInboundByGradeRuleShouldKeepOnlyLevelOneWhenPrivateGradeOne() {
        SecurityPoolAdjustMapper adjustMapper = mock(SecurityPoolAdjustMapper.class);
        CreditBondGradeRuleMapper gradeRuleMapper = mock(CreditBondGradeRuleMapper.class);
        SecurityPoolAdjustService service = AbsIdentityTestSupport.withIdentity(new SecurityPoolAdjustService());
        ReflectionTestUtils.setField(service, "securityPoolAdjustMapper", adjustMapper);
        ReflectionTestUtils.setField(service, "creditBondGradeRuleMapper", gradeRuleMapper);
        List<InvestmentPoolBo> pools = buildCreditBondTreeWithSpecial();
        SecurityInfoBo sec = new SecurityInfoBo();
        sec.setSecurityType("corporate_bond");
        sec.setPrivateFlag(1);
        sec.setInnerIssuerRating("1");
        sec.setDateExistsStr("5年1天");
        when(adjustMapper.querySecurityBoByCode("PPB1.IB")).thenReturn(sec);
        CreditBondTermBucketBo gt5 = new CreditBondTermBucketBo();
        gt5.setBucketCode("GT_5");
        gt5.setMinTermYear(new BigDecimal("5"));
        gt5.setMinInclusive(0);
        when(gradeRuleMapper.queryEnabledTermBucketList()).thenReturn(Collections.singletonList(gt5));
        when(gradeRuleMapper.queryAllowedPoolIdsByGradeAndBucket("1", "GT_5"))
                .thenReturn(Collections.singletonList(11L));
        SecurityPoolAdjustReq req = new SecurityPoolAdjustReq();
        req.setSecurityCode("PPB1.IB");
        List<InvestmentPoolBo> result = ReflectionTestUtils.invokeMethod(
                service, "filterInboundByGradeRule", pools, req);
        assertThat(result).extracting(InvestmentPoolBo::getId)
                .containsExactly(10L, 11L, 20L, 21L);
    }

    /** 可调入库：永续+次级+私募+担保时担保覆盖，按担保债从矩阵最好档开到五级。 */
    @Test
    public void filterInboundByGradeRuleShouldFollowGuaranteeWhenOverlappingSpecialTypes() {
        SecurityPoolAdjustMapper adjustMapper = mock(SecurityPoolAdjustMapper.class);
        CreditBondGradeRuleMapper gradeRuleMapper = mock(CreditBondGradeRuleMapper.class);
        SecurityPoolAdjustService service = AbsIdentityTestSupport.withIdentity(new SecurityPoolAdjustService());
        ReflectionTestUtils.setField(service, "securityPoolAdjustMapper", adjustMapper);
        ReflectionTestUtils.setField(service, "creditBondGradeRuleMapper", gradeRuleMapper);
        List<InvestmentPoolBo> pools = buildCreditBondTreeWithSpecial();
        SecurityInfoBo sec = new SecurityInfoBo();
        sec.setSecurityType("corporate_bond");
        sec.setPrivateFlag(1);
        sec.setCjFlag(1);
        sec.setYxFlag(1);
        sec.setGuarantFlag(1);
        sec.setInnerIssuerRating("2");
        sec.setDateExistsStr("5年1天");
        when(adjustMapper.querySecurityBoByCode("OVLP.IB")).thenReturn(sec);
        CreditBondTermBucketBo gt5 = new CreditBondTermBucketBo();
        gt5.setBucketCode("GT_5");
        gt5.setMinTermYear(new BigDecimal("5"));
        gt5.setMinInclusive(0);
        when(gradeRuleMapper.queryEnabledTermBucketList()).thenReturn(Collections.singletonList(gt5));
        when(gradeRuleMapper.queryAllowedPoolIdsByGradeAndBucket("2", "GT_5"))
                .thenReturn(Arrays.asList(12L, 13L));
        SecurityPoolAdjustReq req = new SecurityPoolAdjustReq();
        req.setSecurityCode("OVLP.IB");
        List<InvestmentPoolBo> result = ReflectionTestUtils.invokeMethod(
                service, "filterInboundByGradeRule", pools, req);
        assertThat(result).extracting(InvestmentPoolBo::getId)
                .containsExactly(10L, 12L, 13L, 14L, 15L, 20L, 21L);
    }

    /** 可调入库：可转债 / 可交换债 / CRMW 去掉信用债 1～5。 */
    @Test
    public void filterInboundByGradeRuleShouldExcludeGradedWhenConvertibleOrCrmw() {
        SecurityPoolAdjustMapper adjustMapper = mock(SecurityPoolAdjustMapper.class);
        CreditBondGradeRuleMapper gradeRuleMapper = mock(CreditBondGradeRuleMapper.class);
        SecurityPoolAdjustService service = AbsIdentityTestSupport.withIdentity(new SecurityPoolAdjustService());
        ReflectionTestUtils.setField(service, "securityPoolAdjustMapper", adjustMapper);
        ReflectionTestUtils.setField(service, "creditBondGradeRuleMapper", gradeRuleMapper);
        List<InvestmentPoolBo> pools = buildCreditBondTreeWithSpecial();
        SecurityInfoBo conv = new SecurityInfoBo();
        conv.setSecurityType("convertible_bond");
        conv.setInnerIssuerRating("1");
        when(adjustMapper.querySecurityBoByCode("CB.SH")).thenReturn(conv);
        SecurityPoolAdjustReq req = new SecurityPoolAdjustReq();
        req.setSecurityCode("CB.SH");
        List<InvestmentPoolBo> result = ReflectionTestUtils.invokeMethod(
                service, "filterInboundByGradeRule", pools, req);
        assertThat(result).extracting(InvestmentPoolBo::getId).containsExactly(20L, 21L);
        verify(gradeRuleMapper, never()).queryAllowedPoolIdsByGradeAndBucket(any(String.class), any(String.class));
    }

    /** 主体债入库规则：目标池非信用债大库时应跳过。 */
    @Test
    public void inCheckMainGradeRuleShouldSkipWhenNotCreditBondPool() {
        SecurityPoolAdjustMapper mapper = mock(SecurityPoolAdjustMapper.class);
        CreditBondGradeRuleMapper gradeRuleMapper = mock(CreditBondGradeRuleMapper.class);
        SecurityPoolAdjustService service = AbsIdentityTestSupport.withIdentity(new SecurityPoolAdjustService());
        ReflectionTestUtils.setField(service, "securityPoolAdjustMapper", mapper);
        ReflectionTestUtils.setField(service, "creditBondGradeRuleMapper", gradeRuleMapper);
        InvestmentPoolBo pool = new InvestmentPoolBo();
        pool.setId(2L);
        pool.setPoolType("special_account");
        SecurityInfoBo sec = new SecurityInfoBo();
        sec.setInnerIssuerRating("1");
        AdjustCheckContext ctx = new AdjustCheckContext();
        ctx.setTargetPool(pool);
        ctx.setSecurityInfo(sec);
        String failure = ReflectionTestUtils.invokeMethod(service, "inCheckMainGradeRule", ctx);
        assertThat(failure).isNull();
        verify(gradeRuleMapper, never()).queryAllowedPoolIdsByGradeAndBucket(any(String.class), any(String.class));
    }

    /** 永续债发债主体内评 1 档：按矩阵下调一级，不能进一级库。 */
    @Test
    public void inCheckMainGradeRuleShouldRejectPerpetualIssuerGradeOneIntoLevelOne() {
        CreditBondGradeRuleMapper gradeRuleMapper = mock(CreditBondGradeRuleMapper.class);
        SecurityPoolAdjustService service = AbsIdentityTestSupport.withIdentity(new SecurityPoolAdjustService());
        ReflectionTestUtils.setField(service, "creditBondGradeRuleMapper", gradeRuleMapper);
        InvestmentPoolBo level1 = new InvestmentPoolBo();
        level1.setId(2L);
        level1.setPoolType("credit_bond");
        level1.setPoolName("一级库");
        level1.setPoolLevel(2);
        level1.setInnerSort(1);
        SecurityInfoBo sec = new SecurityInfoBo();
        sec.setSecurityType("corporate_bond");
        sec.setInnerIssuerRating("1");
        sec.setYxFlag(1);
        sec.setDateExistsStr("5年1天");
        AdjustCheckContext ctx = new AdjustCheckContext();
        ctx.setTargetPool(level1);
        ctx.setSecurityInfo(sec);
        ctx.setPoolMap(Collections.singletonMap(2L, level1));
        CreditBondTermBucketBo gt5 = new CreditBondTermBucketBo();
        gt5.setBucketCode("GT_5");
        gt5.setMinTermYear(new BigDecimal("5"));
        gt5.setMinInclusive(0);
        when(gradeRuleMapper.queryEnabledTermBucketList()).thenReturn(Collections.singletonList(gt5));
        when(gradeRuleMapper.queryAllowedPoolIdsByGradeAndBucket(any(String.class), any(String.class)))
                .thenReturn(Collections.singletonList(2L));
        String failure = ReflectionTestUtils.invokeMethod(service, "inCheckMainGradeRule", ctx);
        assertThat(failure).isEqualTo("目标池「一级库」不在特殊债调整后的允许范围内（仅 2 级）");
    }

    /** 已在观察池：矩阵最好档及更差档，一级库在矩阵内应通过。 */
    @Test
    public void inCheckMainGradeRuleShouldCapObserveAtStandardBest() {
        CreditBondGradeRuleMapper gradeRuleMapper = mock(CreditBondGradeRuleMapper.class);
        SecurityPoolAdjustService service = AbsIdentityTestSupport.withIdentity(new SecurityPoolAdjustService());
        ReflectionTestUtils.setField(service, "creditBondGradeRuleMapper", gradeRuleMapper);
        InvestmentPoolBo level1 = new InvestmentPoolBo();
        level1.setId(2L);
        level1.setPoolType("credit_bond");
        level1.setPoolName("一级库");
        level1.setPoolLevel(2);
        level1.setInnerSort(1);
        SecurityInfoBo sec = new SecurityInfoBo();
        sec.setSecurityType("corporate_bond");
        sec.setInnerIssuerRating("1");
        sec.setDateExistsStr("5年1天");
        AdjustCheckContext ctx = new AdjustCheckContext();
        ctx.setTargetPool(level1);
        ctx.setSecurityInfo(sec);
        ctx.setSecurityInObservePool(true);
        ctx.setPoolMap(Collections.singletonMap(2L, level1));
        CreditBondTermBucketBo gt5 = new CreditBondTermBucketBo();
        gt5.setBucketCode("GT_5");
        gt5.setMinTermYear(new BigDecimal("5"));
        gt5.setMinInclusive(0);
        when(gradeRuleMapper.queryEnabledTermBucketList()).thenReturn(Collections.singletonList(gt5));
        when(gradeRuleMapper.queryAllowedPoolIdsByGradeAndBucket(any(String.class), any(String.class)))
                .thenReturn(Collections.singletonList(2L));
        String failure = ReflectionTestUtils.invokeMethod(service, "inCheckMainGradeRule", ctx);
        assertThat(failure).isNull();
        verify(gradeRuleMapper).queryAllowedPoolIdsByGradeAndBucket(any(String.class), any(String.class));
    }

    /** 已在观察池与担保债同一分支：矩阵最好档及更差档均可入。 */
    @Test
    public void inCheckMainGradeRuleShouldAllowObserveWorseThanMatrixBest() {
        CreditBondGradeRuleMapper gradeRuleMapper = mock(CreditBondGradeRuleMapper.class);
        SecurityPoolAdjustService service = AbsIdentityTestSupport.withIdentity(new SecurityPoolAdjustService());
        ReflectionTestUtils.setField(service, "creditBondGradeRuleMapper", gradeRuleMapper);
        InvestmentPoolBo level5 = new InvestmentPoolBo();
        level5.setId(6L);
        level5.setPoolType("credit_bond");
        level5.setPoolName("五级库");
        level5.setPoolLevel(2);
        level5.setInnerSort(5);
        InvestmentPoolBo level1 = new InvestmentPoolBo();
        level1.setId(2L);
        level1.setPoolType("credit_bond");
        level1.setPoolName("一级库");
        level1.setInnerSort(1);
        SecurityInfoBo sec = new SecurityInfoBo();
        sec.setSecurityType("corporate_bond");
        sec.setInnerIssuerRating("1");
        sec.setDateExistsStr("5年1天");
        Map<Long, InvestmentPoolBo> poolMap = new HashMap<Long, InvestmentPoolBo>();
        poolMap.put(2L, level1);
        poolMap.put(6L, level5);
        AdjustCheckContext ctx = new AdjustCheckContext();
        ctx.setTargetPool(level5);
        ctx.setSecurityInfo(sec);
        ctx.setSecurityInObservePool(true);
        ctx.setPoolMap(poolMap);
        CreditBondTermBucketBo gt5 = new CreditBondTermBucketBo();
        gt5.setBucketCode("GT_5");
        gt5.setMinTermYear(new BigDecimal("5"));
        gt5.setMinInclusive(0);
        when(gradeRuleMapper.queryEnabledTermBucketList()).thenReturn(Collections.singletonList(gt5));
        when(gradeRuleMapper.queryAllowedPoolIdsByGradeAndBucket(any(String.class), any(String.class)))
                .thenReturn(Collections.singletonList(2L));
        String failure = ReflectionTestUtils.invokeMethod(service, "inCheckMainGradeRule", ctx);
        assertThat(failure).isNull();
    }

    /** 可转债调入信用债分级库应失败。 */
    @Test
    public void inCheckMainGradeRuleShouldFailWhenConvertibleTargetsGradedPool() {
        SecurityPoolAdjustService service = AbsIdentityTestSupport.withIdentity(new SecurityPoolAdjustService());
        InvestmentPoolBo pool = new InvestmentPoolBo();
        pool.setId(2L);
        pool.setPoolType("credit_bond");
        pool.setPoolName("一级库");
        SecurityInfoBo sec = new SecurityInfoBo();
        sec.setSecurityType("convertible_bond");
        AdjustCheckContext ctx = new AdjustCheckContext();
        ctx.setTargetPool(pool);
        ctx.setSecurityInfo(sec);
        String failure = ReflectionTestUtils.invokeMethod(service, "inCheckMainGradeRule", ctx);
        assertThat(failure).isEqualTo("可转债、可交换债、信用风险缓释工具不适用信用债分级库");
    }

    /** 已在重点观察名单原则上不得新增进入分级库。 */
    @Test
    public void inCheckMainGradeRuleShouldBlockRestrictedNewInbound() {
        SecurityPoolAdjustService service = AbsIdentityTestSupport.withIdentity(new SecurityPoolAdjustService());
        InvestmentPoolBo level1 = new InvestmentPoolBo();
        level1.setId(2L);
        level1.setPoolType("credit_bond");
        level1.setPoolName("一级库");
        level1.setPoolLevel(2);
        level1.setInnerSort(1);
        SecurityInfoBo sec = new SecurityInfoBo();
        sec.setSecurityType("corporate_bond");
        sec.setInnerIssuerRating("1");
        AdjustCheckContext ctx = new AdjustCheckContext();
        ctx.setTargetPool(level1);
        ctx.setSecurityInfo(sec);
        ctx.setSecurityInRestrictedPool(true);
        ctx.setCurrentPoolIds(Collections.<Long>emptySet());
        ctx.setPoolMap(Collections.singletonMap(2L, level1));
        String failure = ReflectionTestUtils.invokeMethod(service, "inCheckMainGradeRule", ctx);
        assertThat(failure).contains("不得新增入库");
    }

    /** 强担保是否豁免重点观察名单的池间调入限制，由统一常量决定 */
    @Test
    public void checkInConditionsShouldAllowStrongGuaranteeInRestrictedPool() {
        SecurityPoolAdjustMapper mapper = mock(SecurityPoolAdjustMapper.class);
        SecurityPoolAdjustService service = AbsIdentityTestSupport.withIdentity(new SecurityPoolAdjustService());
        ReflectionTestUtils.setField(service, "securityPoolAdjustMapper", mapper);
        when(mapper.querySecurityInForbiddenPool("STRONG_GUARANTEE.IB")).thenReturn(false);

        SecurityInfoBo sec = new SecurityInfoBo();
        sec.setWindCode("STRONG_GUARANTEE.IB");
        sec.setSecurityType("corporate_bond");
        sec.setGuarantFlag(1);
        sec.setInnerGuarantorRating("1");
        AdjustCheckContext ctx = buildRestrictedInboundContext(sec);
        ctx.setReleaseRules(true);

        List<String> failures = service.checkInConditions(ctx);
        if (BusinessSwitches.STRONG_GUARANTEE_ENABLED) {
            assertThat(failures).doesNotContain("证券当前在调入限制池中：重点观察名单");
        } else {
            assertThat(failures).contains("证券当前在调入限制池中：重点观察名单");
        }
    }

    /** 强担保不豁免重点观察名单之外的其他调入限制池。 */
    @Test
    public void checkInConditionsShouldStillBlockStrongGuaranteeInOtherRestrictPool() {
        SecurityPoolAdjustMapper mapper = mock(SecurityPoolAdjustMapper.class);
        SecurityPoolAdjustService service = AbsIdentityTestSupport.withIdentity(new SecurityPoolAdjustService());
        ReflectionTestUtils.setField(service, "securityPoolAdjustMapper", mapper);
        when(mapper.querySecurityInForbiddenPool("STRONG_OTHER_RESTRICT.IB")).thenReturn(false);

        SecurityInfoBo sec = new SecurityInfoBo();
        sec.setWindCode("STRONG_OTHER_RESTRICT.IB");
        sec.setSecurityType("corporate_bond");
        sec.setGuarantFlag(1);
        sec.setInnerGuarantorRating("1");
        AdjustCheckContext ctx = buildRestrictedInboundContext(sec);
        InvestmentPoolBo otherRestrictPool = new InvestmentPoolBo();
        otherRestrictPool.setId(24L);
        otherRestrictPool.setPoolType("blacklist");
        otherRestrictPool.setPoolName("其他限制池");
        ctx.getPoolMap().put(otherRestrictPool.getId(), otherRestrictPool);
        ctx.setCurrentPoolIds(new HashSet<>(Arrays.asList(23L, otherRestrictPool.getId())));
        Map<String, List<Long>> relations = new HashMap<>();
        relations.put(RelationType.IN_RESTRICT.getCode(), Arrays.asList(23L, otherRestrictPool.getId()));
        ctx.setTargetPoolRelations(relations);
        ctx.setReleaseRules(true);

        List<String> failures = service.checkInConditions(ctx);

        assertThat(failures).anyMatch(reason -> reason.contains("证券当前在调入限制池中：")
                && reason.contains("其他限制池"));
    }

    /** 普通担保债或担保人内评非 1 档时，重点观察名单仍按调入限制池拦截。 */
    @Test
    public void checkInConditionsShouldBlockNonStrongGuaranteeInRestrictedPool() {
        SecurityPoolAdjustMapper mapper = mock(SecurityPoolAdjustMapper.class);
        SecurityPoolAdjustService service = AbsIdentityTestSupport.withIdentity(new SecurityPoolAdjustService());
        ReflectionTestUtils.setField(service, "securityPoolAdjustMapper", mapper);
        when(mapper.querySecurityInForbiddenPool("ORDINARY_GUARANTEE.IB")).thenReturn(false);

        SecurityInfoBo sec = new SecurityInfoBo();
        sec.setWindCode("ORDINARY_GUARANTEE.IB");
        sec.setSecurityType("corporate_bond");
        sec.setGuarantFlag(1);
        sec.setInnerGuarantorRating("2");
        AdjustCheckContext ctx = buildRestrictedInboundContext(sec);
        ctx.setReleaseRules(true);

        List<String> failures = service.checkInConditions(ctx);

        assertThat(failures).contains("证券当前在调入限制池中：重点观察名单");
    }

    /** 强担保债同时在禁止池中时，仍由全局禁止池校验拦截。 */
    @Test
    public void checkInConditionsShouldStillBlockStrongGuaranteeInForbiddenPool() {
        SecurityPoolAdjustMapper mapper = mock(SecurityPoolAdjustMapper.class);
        SecurityPoolAdjustService service = AbsIdentityTestSupport.withIdentity(new SecurityPoolAdjustService());
        ReflectionTestUtils.setField(service, "securityPoolAdjustMapper", mapper);
        when(mapper.querySecurityInForbiddenPool("STRONG_FORBIDDEN.IB")).thenReturn(true);

        SecurityInfoBo sec = new SecurityInfoBo();
        sec.setWindCode("STRONG_FORBIDDEN.IB");
        sec.setSecurityType("corporate_bond");
        sec.setGuarantFlag(1);
        sec.setInnerGuarantorRating("1");
        AdjustCheckContext ctx = buildRestrictedInboundContext(sec);
        ctx.setReleaseRules(true);

        List<String> failures = service.checkInConditions(ctx);

        assertThat(failures).contains("证券当前在禁止池中");
    }

    /** 关闭强担保豁免时先拦截重点观察名单，非重点观察债仍继续校验矩阵 */
    @Test
    public void inCheckMainGradeRuleShouldStillApplyMatrixForStrongGuarantee() {
        CreditBondGradeRuleMapper gradeRuleMapper = mock(CreditBondGradeRuleMapper.class);
        SecurityPoolAdjustService service = AbsIdentityTestSupport.withIdentity(new SecurityPoolAdjustService());
        ReflectionTestUtils.setField(service, "creditBondGradeRuleMapper", gradeRuleMapper);
        InvestmentPoolBo level1 = new InvestmentPoolBo();
        level1.setId(2L);
        level1.setPoolType("credit_bond");
        level1.setPoolName("一级库");
        level1.setPoolLevel(2);
        level1.setInnerSort(1);
        SecurityInfoBo sec = new SecurityInfoBo();
        sec.setSecurityType("corporate_bond");
        sec.setInnerIssuerRating("2");
        sec.setGuarantFlag(1);
        sec.setInnerGuarantorRating("1");
        AdjustCheckContext ctx = new AdjustCheckContext();
        ctx.setTargetPool(level1);
        ctx.setSecurityInfo(sec);
        ctx.setSecurityInRestrictedPool(true);
        ctx.setCurrentPoolIds(Collections.<Long>emptySet());
        ctx.setPoolMap(Collections.singletonMap(2L, level1));
        CreditBondTermBucketBo gt5 = new CreditBondTermBucketBo();
        gt5.setBucketCode("GT_5");
        gt5.setMinTermYear(new BigDecimal("5"));
        gt5.setMinInclusive(0);
        when(gradeRuleMapper.queryEnabledTermBucketList()).thenReturn(Collections.singletonList(gt5));
        when(gradeRuleMapper.queryAllowedPoolIdsByGradeAndBucket(any(String.class), any(String.class)))
                .thenReturn(Collections.<Long>emptyList());

        if (!BusinessSwitches.STRONG_GUARANTEE_ENABLED) {
            String restrictedFailure = ReflectionTestUtils.invokeMethod(service, "inCheckMainGradeRule", ctx);
            assertThat(restrictedFailure).isEqualTo("重点观察名单原则上不得新增入库信用债分级库");
            ctx.setSecurityInRestrictedPool(false);
        }
        String failure = ReflectionTestUtils.invokeMethod(service, "inCheckMainGradeRule", ctx);
        assertThat(failure).isEqualTo("主体债入库矩阵未配置允许池");
        verify(gradeRuleMapper).queryAllowedPoolIdsByGradeAndBucket("2", "GT_5");
    }

    /** 境外债目标池不走主体评分档套件（对齐老 polidEnum）。 */
    @Test
    public void inCheckMainGradeRuleShouldSkipWhenOffshoreBondPool() {
        SecurityPoolAdjustService service = AbsIdentityTestSupport.withIdentity(new SecurityPoolAdjustService());
        InvestmentPoolBo offshoreL1 = new InvestmentPoolBo();
        offshoreL1.setId(24L);
        offshoreL1.setPoolType("offshore_bond");
        offshoreL1.setPoolName("境外债一级库");
        offshoreL1.setInnerSort(1);
        offshoreL1.setPoolLevel(2);
        SecurityInfoBo sec = new SecurityInfoBo();
        sec.setSecurityType("corporate_bond");
        // 无内评：若误入评分档套件会失败；跳过后应直接通过
        AdjustCheckContext ctx = new AdjustCheckContext();
        ctx.setTargetPool(offshoreL1);
        ctx.setSecurityInfo(sec);
        ctx.setPoolMap(Collections.singletonMap(24L, offshoreL1));
        String failure = ReflectionTestUtils.invokeMethod(service, "inCheckMainGradeRule", ctx);
        assertThat(failure).isNull();
    }

    /** 验证 queryAdjustPoolListShouldSkipPermissionFilterForAdmin 测试场景。 */
    @Test
    public void queryAdjustPoolListShouldSkipPermissionFilterForAdmin() {
        InvestmentPoolMapper mapper = mock(InvestmentPoolMapper.class);
        SecurityPoolAdjustMapper adjustMapper = mock(SecurityPoolAdjustMapper.class);
        SecurityPoolAdjustService service = AbsIdentityTestSupport.withIdentity(new SecurityPoolAdjustService());
        ReflectionTestUtils.setField(service, "investmentPoolMapper", mapper);
        ReflectionTestUtils.setField(service, "securityPoolAdjustMapper", adjustMapper);
        InvestmentPoolBo rootPool = buildPool(1L, null, "根库");
        InvestmentPoolBo levelOnePool = buildPool(2L, 1L, "一级库");
        levelOnePool.setPoolCategory("bond");
        levelOnePool.setVarietyCodes("[\"bond\"]");
        when(mapper.queryPoolList()).thenReturn(Arrays.asList(rootPool, levelOnePool));
        when(mapper.queryMutexRelationList()).thenReturn(Collections.emptyList());
        PoolDto poolCount = new PoolDto();
        poolCount.setId(2L);
        poolCount.setCurrentCount(3);
        when(adjustMapper.queryPoolCurrentCountList()).thenReturn(Collections.singletonList(poolCount));

        SecurityPoolAdjustReq req = new SecurityPoolAdjustReq();
        req.setCurrentUserId("1");

        List<PoolDto> result = service.queryAdjustPoolList(req);

        assertThat(result).extracting(PoolDto::getId).containsExactly(1L, 2L);
        assertThat(result).extracting(PoolDto::getCurrentCount).containsExactly(0, 3);
        verify(mapper, never()).queryPermissionListByType(anyString());
        verify(mapper, never()).queryUserRoleIdList(anyLong());
    }

    /** 选池只保留归属债券大类的池，并带上其祖先 */
    @Test
    public void queryAdjustPoolListShouldKeepBondVarietyAndAncestors() {
        InvestmentPoolMapper mapper = mock(InvestmentPoolMapper.class);
        SecurityPoolAdjustMapper adjustMapper = mock(SecurityPoolAdjustMapper.class);
        SecurityPoolAdjustService service = AbsIdentityTestSupport.withIdentity(new SecurityPoolAdjustService());
        ReflectionTestUtils.setField(service, "investmentPoolMapper", mapper);
        ReflectionTestUtils.setField(service, "securityPoolAdjustMapper", adjustMapper);
        InvestmentPoolBo root = buildPool(1L, null, "根库");
        root.setPoolCategory("stock");
        root.setVarietyCodes("[\"stock\"]");
        InvestmentPoolBo bondPool = buildPool(2L, 1L, "债券库");
        bondPool.setPoolCategory("bond");
        bondPool.setVarietyCodes("[\"bond\"]");
        InvestmentPoolBo stockPool = buildPool(3L, 1L, "股票库");
        stockPool.setPoolCategory("stock");
        stockPool.setVarietyCodes("[\"stock\"]");
        when(mapper.queryPoolList()).thenReturn(Arrays.asList(root, bondPool, stockPool));
        when(mapper.queryMutexRelationList()).thenReturn(Collections.emptyList());
        when(adjustMapper.queryPoolCurrentCountList()).thenReturn(Collections.<PoolDto>emptyList());

        SecurityPoolAdjustReq req = new SecurityPoolAdjustReq();
        req.setCurrentUserId("1");

        List<PoolDto> result = service.queryAdjustPoolList(req);

        assertThat(result).extracting(PoolDto::getId).containsExactly(1L, 2L);
    }

    /** 验证 filterAdjustablePoolsByUserShouldKeepAncestors 测试场景。 */
    @Test
    public void filterAdjustablePoolsByUserShouldKeepAncestors() {
        InvestmentPoolMapper mapper = mock(InvestmentPoolMapper.class);
        SecurityPoolAdjustService service = AbsIdentityTestSupport.withIdentity(new SecurityPoolAdjustService());
        ReflectionTestUtils.setField(service, "investmentPoolMapper", mapper);
        List<InvestmentPoolBo> pools = Arrays.asList(
                // 构建投资池测试数据
                buildPool(1L, null, "根库"),
                // 构建投资池测试数据
                buildPool(2L, 1L, "信用债"),
                // 构建投资池测试数据
                buildPool(3L, 2L, "一级库"),
                // 构建投资池测试数据
                buildPool(4L, 1L, "专户产品"),
                // 构建投资池测试数据
                buildPool(5L, 4L, "二级库"),
                // 构建投资池测试数据
                buildPool(6L, 1L, "未授权库"));
        when(mapper.queryUserRoleIdList(2001L)).thenReturn(Collections.singletonList(20L));
        when(mapper.queryPermissionListByType("adjustable")).thenReturn(Arrays.asList(
                // 构建投资池权限测试数据
                buildPermission(3L, "user", 2001L),
                // 构建投资池权限测试数据
                buildPermission(5L, "role", 20L),
                // 构建投资池权限测试数据
                buildPermission(6L, "user", 3001L)));

        List<InvestmentPoolBo> result = ReflectionTestUtils.invokeMethod(service, "filterAdjustablePoolsByUser", pools, 2001L);

        assertThat(result).extracting(InvestmentPoolBo::getId).containsExactly(1L, 2L, 3L, 4L, 5L);
    }

    /** 验证 createInitialStepsShouldCreatePendingStepForEachPreemptHandler 测试场景。 */
    @Test
    public void createInitialStepsShouldCreatePendingStepForEachPreemptHandler() throws Exception {
        SecurityPoolAdjustMapper mapper = mock(SecurityPoolAdjustMapper.class);
        SecurityPoolAdjustService service = AbsIdentityTestSupport.withIdentity(new SecurityPoolAdjustService());
        ReflectionTestUtils.setField(service, "securityPoolAdjustMapper", mapper);
        ReflectionTestUtils.setField(service, "sysAttachmentService", mock(SysAttachmentService.class));

        // 构建流程节点测试数据
        FlowNodeBo start = buildNode(1L, "start", "start", 1);
        // 构建流程节点测试数据
        FlowNodeBo approval = buildNode(2L, "approval", "approval", 2);
        // 构建审批配置测试数据
        NodeApprovalConfigBo config = buildConfig(20L, approval.getId(), "preempt");
        // 构建流程快照测试数据
        Object snapshot = buildSnapshot(
                Arrays.asList(start, approval),
                // 构建流程连线测试数据
                Arrays.asList(buildEdge(start.getId(), approval.getId())),
                Arrays.asList(config),
                // 构建审批处理人映射测试数据
                buildHandlerMap(config.getId(), 5));

        ReflectionTestUtils.invokeMethod(service, "createInitialSteps", 100L, null, snapshot, "1", "admin");

        ArgumentCaptor<IpAdjustStepBo> captor = ArgumentCaptor.forClass(IpAdjustStepBo.class);
        verify(mapper, times(6)).addAdjustStep(captor.capture());
        List<IpAdjustStepBo> steps = captor.getAllValues();

        assertThat(steps.get(0).getNodeType()).isEqualTo("start");
        assertThat(steps.get(0).getStepStatus()).isEqualTo("auto_process");
        assertThat(steps.subList(1, 6)).extracting(IpAdjustStepBo::getStepStatus)
                .containsOnly("pending");
        assertThat(steps.subList(1, 6)).extracting(IpAdjustStepBo::getApprovalStrategy)
                .containsOnly("preempt");
        assertThat(steps.subList(1, 6)).extracting(IpAdjustStepBo::getHandlerId)
                .containsExactly("1", "2", "3", "4", "5");
    }

    /** 验证 createInitialStepsShouldApproveInitiatorThenCreateConfiguredPendingSteps 测试场景。 */
    @Test
    public void createInitialStepsShouldApproveInitiatorThenCreateConfiguredPendingSteps() throws Exception {
        SecurityPoolAdjustMapper mapper = mock(SecurityPoolAdjustMapper.class);
        SecurityPoolAdjustService service = AbsIdentityTestSupport.withIdentity(new SecurityPoolAdjustService());
        ReflectionTestUtils.setField(service, "securityPoolAdjustMapper", mapper);
        ReflectionTestUtils.setField(service, "sysAttachmentService", mock(SysAttachmentService.class));

        // 构建流程节点测试数据
        FlowNodeBo start = buildNode(1L, "start", "start", 1);
        // 构建流程节点测试数据
        FlowNodeBo initiator = buildNode(2L, "initiator", "approval", 2);
        // 构建流程节点测试数据
        FlowNodeBo approval = buildNode(3L, "approval", "approval", 3);
        // 构建审批配置测试数据
        NodeApprovalConfigBo initiatorConfig = buildConfig(20L, initiator.getId(), "initiator");
        // 构建审批配置测试数据
        NodeApprovalConfigBo approvalConfig = buildConfig(30L, approval.getId(), "preempt");
        // 构建流程快照测试数据
        Object snapshot = buildSnapshot(
                Arrays.asList(start, initiator, approval),
                // 构建流程连线测试数据
                Arrays.asList(buildEdge(start.getId(), initiator.getId()),
                        buildEdge(initiator.getId(), approval.getId(), "submit")),
                Arrays.asList(initiatorConfig, approvalConfig),
                // 构建审批处理人映射测试数据
                buildHandlerMap(approvalConfig.getId(), 2));

        ReflectionTestUtils.invokeMethod(service, "createInitialSteps", 100L, null, snapshot, "1", "admin");

        ArgumentCaptor<IpAdjustStepBo> captor = ArgumentCaptor.forClass(IpAdjustStepBo.class);
        verify(mapper, times(4)).addAdjustStep(captor.capture());
        List<IpAdjustStepBo> steps = captor.getAllValues();

        assertThat(steps.get(1).getFlowNodeId()).isEqualTo(initiator.getId());
        assertThat(steps.get(1).getApprovalStrategy()).isEqualTo("initiator");
        assertThat(steps.get(1).getStepStatus()).isEqualTo("submit");
        assertThat(steps.get(1).getHandlerId()).isEqualTo("1");
        assertThat(steps.subList(2, 4)).extracting(IpAdjustStepBo::getStepStatus)
                .containsOnly("pending");
        assertThat(steps.subList(2, 4)).extracting(IpAdjustStepBo::getHandlerId)
                .containsExactly("1", "2");
    }

    /** 验证 createInitialStepsShouldSkipSubmitterNodeEvenWhenOldConfigIsPreempt 测试场景。 */
    @Test
    public void createInitialStepsShouldSkipSubmitterNodeWhenInitiatorStrategy() throws Exception {
        SecurityPoolAdjustMapper mapper = mock(SecurityPoolAdjustMapper.class);
        SecurityPoolAdjustService service = AbsIdentityTestSupport.withIdentity(new SecurityPoolAdjustService());
        ReflectionTestUtils.setField(service, "securityPoolAdjustMapper", mapper);

        // 构建流程节点测试数据
        FlowNodeBo start = buildNode(1L, "n1", "start", 1);
        // 构建流程节点测试数据
        FlowNodeBo submitter = buildNode(2L, "n2", "approval", 2);
        submitter.setLabel("研究员A发起");
        submitter.setSubLabel("researcher-a");
        // 构建流程节点测试数据
        FlowNodeBo reviewer = buildNode(3L, "n3", "approval", 3);
        reviewer.setLabel("研究员B复核");
        // 构建审批配置测试数据
        NodeApprovalConfigBo submitterConfig = buildConfig(20L, submitter.getId(), "initiator");
        // 构建审批配置测试数据
        NodeApprovalConfigBo reviewerConfig = buildConfig(30L, reviewer.getId(), "preempt");
        // 构建流程快照测试数据
        Object snapshot = buildSnapshot(
                Arrays.asList(start, submitter, reviewer),
                // 构建流程连线测试数据
                Arrays.asList(buildEdge(start.getId(), submitter.getId()),
                        buildEdge(submitter.getId(), reviewer.getId(), "submit")),
                Arrays.asList(submitterConfig, reviewerConfig),
                // 构建审批处理人映射测试数据
                buildHandlerMap(reviewerConfig.getId(), 2));

        ReflectionTestUtils.invokeMethod(service, "createInitialSteps", 100L, null, snapshot, "1", "admin");

        ArgumentCaptor<IpAdjustStepBo> captor = ArgumentCaptor.forClass(IpAdjustStepBo.class);
        verify(mapper, times(4)).addAdjustStep(captor.capture());
        List<IpAdjustStepBo> steps = captor.getAllValues();

        assertThat(steps.get(0).getFlowNodeId()).isEqualTo(start.getId());
        assertThat(steps.get(0).getHandlerId()).isNull();
        assertThat(steps.get(1).getFlowNodeId()).isEqualTo(submitter.getId());
        assertThat(steps.get(1).getStepStatus()).isEqualTo("submit");
        assertThat(steps.get(1).getHandlerId()).isEqualTo("1");
        assertThat(steps.subList(2, 4)).extracting(IpAdjustStepBo::getFlowNodeId)
                .containsOnly(reviewer.getId());
        assertThat(steps.subList(2, 4)).extracting(IpAdjustStepBo::getStepStatus)
                .containsOnly("pending");
        assertThat(steps.subList(2, 4)).extracting(IpAdjustStepBo::getHandlerId)
                .containsExactly("1", "2");
    }

    /** 验证 initiator 节点缺少 submit 出边时不作为发起节点自动处理。 */
    @Test
    public void createInitialStepsShouldCreatePendingWhenInitiatorHasNoSubmitRoute() throws Exception {
        SecurityPoolAdjustMapper mapper = mock(SecurityPoolAdjustMapper.class);
        SecurityPoolAdjustService service = AbsIdentityTestSupport.withIdentity(new SecurityPoolAdjustService());
        ReflectionTestUtils.setField(service, "securityPoolAdjustMapper", mapper);

        // 构建流程节点测试数据
        FlowNodeBo start = buildNode(1L, "n1", "start", 1);
        // 构建流程节点测试数据
        FlowNodeBo submitter = buildNode(2L, "n2", "approval", 2);
        submitter.setLabel("研究员A发起");
        submitter.setSubLabel("researcher-a");
        // 构建流程节点测试数据
        FlowNodeBo reviewer = buildNode(3L, "n3", "approval", 3);
        reviewer.setLabel("研究员B复核");
        // 构建审批配置测试数据
        NodeApprovalConfigBo submitterConfig = buildConfig(20L, submitter.getId(), "initiator");
        // 构建审批配置测试数据
        NodeApprovalConfigBo reviewerConfig = buildConfig(30L, reviewer.getId(), "preempt");
        // 构建流程快照测试数据
        Object snapshot = buildSnapshot(
                Arrays.asList(start, submitter, reviewer),
                // 构建流程连线测试数据
                Collections.singletonList(buildEdge(start.getId(), submitter.getId())),
                Arrays.asList(submitterConfig, reviewerConfig),
                // 构建审批处理人映射测试数据
                buildHandlerMap(reviewerConfig.getId(), 2));

        ReflectionTestUtils.invokeMethod(service, "createInitialSteps", 100L, null, snapshot, "1", "admin");

        ArgumentCaptor<IpAdjustStepBo> captor = ArgumentCaptor.forClass(IpAdjustStepBo.class);
        verify(mapper, times(2)).addAdjustStep(captor.capture());
        List<IpAdjustStepBo> steps = captor.getAllValues();
        assertThat(steps.get(0).getNodeType()).isEqualTo("start");
        assertThat(steps.get(1).getFlowNodeId()).isEqualTo(submitter.getId());
        assertThat(steps.get(1).getStepStatus()).isEqualTo("pending");
    }

    /** 验证 executeInboundSubmitShouldTreatMissingFlowAsDirect 测试场景。 */
    @Test
    public void executeInboundSubmitShouldTreatMissingFlowAsDirect() throws Exception {
        SecurityPoolAdjustMapper mapper = mock(SecurityPoolAdjustMapper.class);
        SecurityPoolAdjustService service = AbsIdentityTestSupport.withIdentity(new SecurityPoolAdjustService());
        ReflectionTestUtils.setField(service, "securityPoolAdjustMapper", mapper);
        ReflectionTestUtils.setField(service, "sysAttachmentService", mock(SysAttachmentService.class));
        doAnswer(invocation -> {
            IpAdjustLogBo bo = (IpAdjustLogBo) invocation.getArguments()[0];
            bo.setId(99L);
            return 1;
        }).when(mapper).addAdjustLog(any(IpAdjustLogBo.class));

        SecurityPoolAdjustSubmitReq req = new SecurityPoolAdjustSubmitReq();
        req.setSecurityCode("S001");
        req.setSecurityShortName("test");
        req.setSecurityType("bond");
        req.setAdjustType("manual");
        req.setAdjusterId("1");
        req.setAdjusterName("admin");

        SecurityPoolAdjustSubmitReq.AdjustItem item = new SecurityPoolAdjustSubmitReq.AdjustItem();
        item.setAdjustMode("\u8c03\u5165");
        item.setTargetPoolId(10L);
        item.setTargetPoolName("pool");
        item.setPoolType("special_account");
        item.setItemTag("manual");
        item.setAdjustGroupKey("manual_10_调入");
        req.setItems(Collections.singletonList(item));

        // 构建调库提交共享数据测试数据
        Object shared = buildSubmitSharedData();

        List<IpAdjustLogBo> directApplyLogs = new ArrayList<>();
        List<Long> result = ReflectionTestUtils.invokeMethod(
                service, "executeInboundSubmit", req, shared, null, directApplyLogs);

        ArgumentCaptor<IpAdjustLogBo> logCaptor = ArgumentCaptor.forClass(IpAdjustLogBo.class);
        verify(mapper).addAdjustLog(logCaptor.capture());
        assertThat(logCaptor.getValue().getAuditStatus()).isEqualTo("20");
        assertThat(logCaptor.getValue().getAdjustBatchNo()).matches("BOND\\d{17}3001");
        assertThat(logCaptor.getValue().getAdjustBatchNo()).endsWith("3001");
        assertThat(directApplyLogs).containsExactly(logCaptor.getValue());
        Map<?, ?> submittedLogs = (Map<?, ?>) ReflectionTestUtils.getField(shared, "submittedLogs");
        assertThat(submittedLogs).hasSize(1);
        assertThat(submittedLogs.values().iterator().next()).isSameAs(logCaptor.getValue());
        assertThat(result).containsExactly(99L);
    }

    /** 验证 executeOutboundSubmitShouldCreateLogWhenFlowIsDirect 测试场景。 */
    @Test
    public void executeOutboundSubmitShouldCreateLogWhenFlowIsDirect() throws Exception {
        SecurityPoolAdjustMapper mapper = mock(SecurityPoolAdjustMapper.class);
        SecurityPoolAdjustService service = AbsIdentityTestSupport.withIdentity(new SecurityPoolAdjustService());
        ReflectionTestUtils.setField(service, "securityPoolAdjustMapper", mapper);
        ReflectionTestUtils.setField(service, "sysAttachmentService", mock(SysAttachmentService.class));
        doAnswer(invocation -> {
            IpAdjustLogBo bo = (IpAdjustLogBo) invocation.getArguments()[0];
            bo.setId(88L);
            return 1;
        }).when(mapper).addAdjustLog(any(IpAdjustLogBo.class));

        SecurityPoolAdjustSubmitReq req = new SecurityPoolAdjustSubmitReq();
        req.setSecurityCode("S001");
        req.setSecurityShortName("test");
        req.setSecurityType("bond");
        req.setAdjustType("manual");
        req.setAdjusterId("1");
        req.setAdjusterName("admin");

        SecurityPoolAdjustSubmitReq.AdjustItem item = new SecurityPoolAdjustSubmitReq.AdjustItem();
        item.setAdjustMode("\u8c03\u51fa");
        item.setTargetPoolId(10L);
        item.setTargetPoolName("pool");
        item.setPoolType("special_account");
        item.setItemTag("manual");
        item.setAdjustGroupKey("manual_10_调出");
        req.setItems(Collections.singletonList(item));

        // 构建调库提交共享数据测试数据
        Object shared = buildSubmitSharedData();

        List<IpAdjustLogBo> directApplyLogs = new ArrayList<>();
        List<Long> result = ReflectionTestUtils.invokeMethod(
                service, "executeOutboundSubmit", req, shared, null, directApplyLogs);

        ArgumentCaptor<IpAdjustLogBo> captor = ArgumentCaptor.forClass(IpAdjustLogBo.class);
        verify(mapper).addAdjustLog(captor.capture());
        assertThat(captor.getValue().getAuditStatus()).isEqualTo("20");
        assertThat(captor.getValue().getAdjustBatchNo()).endsWith("3001");
        assertThat(directApplyLogs).containsExactly(captor.getValue());
        assertThat(result).containsExactly(88L);
    }

    /** 目标池为空时报告必填校验应跳过。 */
    @Test
    public void checkReportRequiredShouldSkipWhenPoolNull() {
        SecurityPoolAdjustService service = AbsIdentityTestSupport.withIdentity(new SecurityPoolAdjustService());
        SecurityPoolAdjustSubmitReq.AdjustItem item = new SecurityPoolAdjustSubmitReq.AdjustItem();
        // 池为空时直接跳过，不校验报告
        ReflectionTestUtils.invokeMethod(service, "checkReportRequired", item, null, "any", "");
    }

    /** 限制为 none 时报告必填校验应通过。 */
    @Test
    public void checkReportRequiredShouldPassWhenNone() {
        SecurityPoolAdjustService service = AbsIdentityTestSupport.withIdentity(new SecurityPoolAdjustService());
        SecurityPoolAdjustSubmitReq.AdjustItem item = new SecurityPoolAdjustSubmitReq.AdjustItem();
        InvestmentPoolBo pool = buildPool(10L, null, "报告池");
        // none=不限制，无报告也应通过
        ReflectionTestUtils.invokeMethod(service, "checkReportRequired", item, pool, "none", "");
    }

    /** 限制为 any 且无报告时应抛出异常。 */
    @Test
    public void checkReportRequiredShouldFailWhenAnyAndNoReport() {
        SecurityPoolAdjustService service = AbsIdentityTestSupport.withIdentity(new SecurityPoolAdjustService());
        SecurityPoolAdjustSubmitReq.AdjustItem item = new SecurityPoolAdjustSubmitReq.AdjustItem();
        InvestmentPoolBo pool = buildPool(10L, null, "报告池");
        try {
            ReflectionTestUtils.invokeMethod(service, "checkReportRequired", item, pool, "any", "");
        } catch (Exception e) {
            assertThat(e).isInstanceOf(BizException.class);
            assertThat(e.getMessage()).contains("要求研究报告");
            return;
        }
        throw new AssertionError("any 限制且无报告时应抛出异常");
    }

    /** 限制为 any 且已上传报告文件时应通过。 */
    @Test
    public void checkReportRequiredShouldPassWhenAnyAndHasFileReport() {
        SecurityPoolAdjustService service = AbsIdentityTestSupport.withIdentity(new SecurityPoolAdjustService());
        SecurityPoolAdjustSubmitReq.AdjustItem item = new SecurityPoolAdjustSubmitReq.AdjustItem();
        item.setCreditReportFileIndexes(Collections.singletonList(0));
        InvestmentPoolBo pool = buildPool(10L, null, "报告池");
        // any 限制，已上传报告文件，应通过
        ReflectionTestUtils.invokeMethod(service, "checkReportRequired", item, pool, "any", "");
    }

    /** 限制为 internal 且仅有上传文件（非内部报告库）时应抛出异常。 */
    @Test
    public void checkReportRequiredShouldFailWhenInternalAndOnlyFile() {
        SecurityPoolAdjustService service = AbsIdentityTestSupport.withIdentity(new SecurityPoolAdjustService());
        SecurityPoolAdjustSubmitReq.AdjustItem item = new SecurityPoolAdjustSubmitReq.AdjustItem();
        item.setCreditReportFileIndexes(Collections.singletonList(0));
        InvestmentPoolBo pool = buildPool(10L, null, "报告池");
        try {
            ReflectionTestUtils.invokeMethod(service, "checkReportRequired", item, pool, "internal", "");
        } catch (Exception e) {
            assertThat(e).isInstanceOf(BizException.class);
            assertThat(e.getMessage()).contains("要求内部研究报告");
            return;
        }
        throw new AssertionError("internal 限制且仅上传文件时应抛出异常");
    }

    /** 限制为 internal 且选择了内部报告库附件时应通过。 */
    @Test
    public void checkReportRequiredShouldPassWhenInternalAndHasSourceAttachment() {
        SecurityPoolAdjustService service = AbsIdentityTestSupport.withIdentity(new SecurityPoolAdjustService());
        SysAttachmentService attachmentService = mock(SysAttachmentService.class);
        ReflectionTestUtils.setField(service, "sysAttachmentService", attachmentService);
        SecurityPoolAdjustSubmitReq.AdjustItem item = new SecurityPoolAdjustSubmitReq.AdjustItem();
        item.setCreditReportSourceAttachmentIds(Collections.singletonList(1L));
        InvestmentPoolBo pool = buildPool(10L, null, "报告池");
        // internal 限制，已从内部报告库选择附件，应通过
        ReflectionTestUtils.invokeMethod(service, "checkReportRequired", item, pool, "internal", "");
        verify(attachmentService).validateCreditReportSources(Collections.singletonList(1L), true);
    }

    /** 调入提交应按目标池 in_report_restriction 校验报告。 */
    @Test
    public void executeInboundSubmitShouldCheckInReportRestriction() throws Exception {
        SecurityPoolAdjustMapper mapper = mock(SecurityPoolAdjustMapper.class);
        SecurityPoolAdjustService service = AbsIdentityTestSupport.withIdentity(new SecurityPoolAdjustService());
        ReflectionTestUtils.setField(service, "securityPoolAdjustMapper", mapper);
        ReflectionTestUtils.setField(service, "sysAttachmentService", mock(SysAttachmentService.class));

        SecurityPoolAdjustSubmitReq req = new SecurityPoolAdjustSubmitReq();
        req.setSecurityCode("S001");
        req.setSecurityShortName("test");
        req.setSecurityType("bond");
        req.setAdjustType("manual");
        req.setAdjusterId("1");
        req.setAdjusterName("admin");
        SecurityPoolAdjustSubmitReq.AdjustItem item = new SecurityPoolAdjustSubmitReq.AdjustItem();
        item.setAdjustMode("调入");
        item.setTargetPoolId(10L);
        item.setTargetPoolName("报告池");
        item.setPoolType("credit_bond");
        item.setItemTag("manual");
        item.setAdjustGroupKey("manual_10_调入");
        req.setItems(Collections.singletonList(item));

        // 构建调库提交共享数据测试数据
        Object shared = buildSubmitSharedData();
        InvestmentPoolBo pool = buildPool(10L, null, "报告池");
        // 仅配置 in_report_restriction=any，out_report_restriction 留空，区分调入/调出取值
        pool.setInReportRestriction("any");
        ReflectionTestUtils.setField(shared, "poolMap", Collections.singletonMap(10L, pool));

        try {
            ReflectionTestUtils.invokeMethod(service, "executeInboundSubmit", req, shared, null,
                    new ArrayList<IpAdjustLogBo>());
        } catch (Exception e) {
            assertThat(e).isInstanceOf(BizException.class);
            assertThat(e.getMessage()).contains("要求研究报告");
            return;
        }
        throw new AssertionError("调入目标池要求报告时应抛出异常");
    }

    /** 调出提交应按目标池 out_report_restriction 校验报告。 */
    @Test
    public void executeOutboundSubmitShouldCheckOutReportRestriction() throws Exception {
        SecurityPoolAdjustMapper mapper = mock(SecurityPoolAdjustMapper.class);
        SecurityPoolAdjustService service = AbsIdentityTestSupport.withIdentity(new SecurityPoolAdjustService());
        ReflectionTestUtils.setField(service, "securityPoolAdjustMapper", mapper);
        ReflectionTestUtils.setField(service, "sysAttachmentService", mock(SysAttachmentService.class));

        SecurityPoolAdjustSubmitReq req = new SecurityPoolAdjustSubmitReq();
        req.setSecurityCode("S001");
        req.setSecurityShortName("test");
        req.setSecurityType("bond");
        req.setAdjustType("manual");
        req.setAdjusterId("1");
        req.setAdjusterName("admin");
        SecurityPoolAdjustSubmitReq.AdjustItem item = new SecurityPoolAdjustSubmitReq.AdjustItem();
        item.setAdjustMode("调出");
        item.setTargetPoolId(10L);
        item.setTargetPoolName("报告池");
        item.setPoolType("credit_bond");
        item.setItemTag("manual");
        item.setAdjustGroupKey("manual_10_调出");
        req.setItems(Collections.singletonList(item));

        // 构建调库提交共享数据测试数据
        Object shared = buildSubmitSharedData();
        InvestmentPoolBo pool = buildPool(10L, null, "报告池");
        // 仅配置 out_report_restriction=any，in_report_restriction 留空，区分调入/调出取值
        pool.setOutReportRestriction("any");
        ReflectionTestUtils.setField(shared, "poolMap", Collections.singletonMap(10L, pool));

        try {
            ReflectionTestUtils.invokeMethod(service, "executeOutboundSubmit", req, shared, null,
                    new ArrayList<IpAdjustLogBo>());
        } catch (Exception e) {
            assertThat(e).isInstanceOf(BizException.class);
            assertThat(e.getMessage()).contains("要求研究报告");
            return;
        }
        throw new AssertionError("调出目标池要求报告时应抛出异常");
    }

    /** 验证共享批次号上下文下连续提交应递增批次号。 */
    @Test
    public void executeInboundSubmitShouldIncreaseBatchNoWithSharedContext() throws Exception {
        SecurityPoolAdjustMapper mapper = mock(SecurityPoolAdjustMapper.class);
        SecurityPoolAdjustService service = AbsIdentityTestSupport.withIdentity(new SecurityPoolAdjustService());
        ReflectionTestUtils.setField(service, "securityPoolAdjustMapper", mapper);
        ReflectionTestUtils.setField(service, "sysAttachmentService", mock(SysAttachmentService.class));
        doAnswer(invocation -> {
            IpAdjustLogBo bo = (IpAdjustLogBo) invocation.getArguments()[0];
            bo.setId(99L);
            return 1;
        }).when(mapper).addAdjustLog(any(IpAdjustLogBo.class));

        Object batchNoContext = buildBatchNoContext();
        SecurityPoolAdjustSubmitReq firstReq = buildDirectInboundSubmitReq("S001", "S001_manual_10_调入");
        SecurityPoolAdjustSubmitReq secondReq = buildDirectInboundSubmitReq("S002", "S002_manual_10_调入");

        Object firstShared = buildSubmitSharedData(batchNoContext);
        Object secondShared = buildSubmitSharedData(batchNoContext);

        ReflectionTestUtils.invokeMethod(service, "executeInboundSubmit", firstReq, firstShared, null,
                new ArrayList<IpAdjustLogBo>());
        ReflectionTestUtils.invokeMethod(service, "executeInboundSubmit", secondReq, secondShared, null,
                new ArrayList<IpAdjustLogBo>());

        ArgumentCaptor<IpAdjustLogBo> logCaptor = ArgumentCaptor.forClass(IpAdjustLogBo.class);
        verify(mapper, times(2)).addAdjustLog(logCaptor.capture());
        assertThat(logCaptor.getAllValues()).extracting(IpAdjustLogBo::getAdjustBatchNo)
                .doesNotHaveDuplicates();
        assertThat(logCaptor.getAllValues().get(0).getAdjustBatchNo()).matches("BOND\\d{17}3001");
        assertThat(logCaptor.getAllValues().get(1).getAdjustBatchNo()).matches("BOND\\d{17}3002");
        assertThat(logCaptor.getAllValues().get(0).getAdjustBatchNo()).endsWith("3001");
        assertThat(logCaptor.getAllValues().get(1).getAdjustBatchNo()).endsWith("3002");
    }

    /** 验证普通提交应同时绑定本地上传附件和报告库来源附件。 */
    @Test
    public void bindSubmitAttachmentsShouldBindUploadedFilesAndCopyReportSources() {
        SysAttachmentService attachmentService = mock(SysAttachmentService.class);
        SecurityPoolAdjustService service = AbsIdentityTestSupport.withIdentity(new SecurityPoolAdjustService());
        ReflectionTestUtils.setField(service, "sysAttachmentService", attachmentService);

        SecurityPoolAdjustSubmitReq.AdjustItem item = new SecurityPoolAdjustSubmitReq.AdjustItem();
        item.setCreditReportFileIndexes(Collections.singletonList(0));
        item.setMaterialFileIndexes(Collections.singletonList(1));
        item.setCreditReportSourceAttachmentIds(Collections.singletonList(7L));
        item.setMaterialSourceAttachmentIds(Collections.singletonList(8L));

        ReflectionTestUtils.invokeMethod(service, "bindSubmitAttachments", 88L, item, null, "1");

        verify(attachmentService).bindAttachments(88L, Collections.singletonList(0),
                AttachmentCategory.CREDIT_REPORT_HAND.getCode(), null);
        verify(attachmentService).bindAttachments(88L, Collections.singletonList(1),
                AttachmentCategory.MATERIAL_HAND.getCode(), null);
        verify(attachmentService).copyReportAttachments(88L, Collections.singletonList(7L),
                AttachmentPurpose.CREDIT_REPORT.getCode(), "1");
        verify(attachmentService).copyReportAttachments(88L, Collections.singletonList(8L),
                AttachmentPurpose.MATERIAL.getCode(), "1");
    }

    /** 验证白名单直通流程应记录调入批次号及流程步骤。 */
    @Test
    public void executeInboundSubmitShouldCreateStepsWithBatchNoForWhitelistFlow() throws Exception {
        SecurityPoolAdjustMapper mapper = mock(SecurityPoolAdjustMapper.class);
        SecurityPoolAdjustService service = AbsIdentityTestSupport.withIdentity(new SecurityPoolAdjustService());
        ReflectionTestUtils.setField(service, "securityPoolAdjustMapper", mapper);
        ReflectionTestUtils.setField(service, "sysAttachmentService", mock(SysAttachmentService.class));
        doAnswer(invocation -> {
            IpAdjustLogBo bo = (IpAdjustLogBo) invocation.getArguments()[0];
            bo.setId(111L);
            return 1;
        }).when(mapper).addAdjustLog(any(IpAdjustLogBo.class));

        FlowNodeBo start = buildNode(10601L, "n1", "start", 1);
        FlowNodeBo submitter = buildNode(10602L, "n2", "approval", 2);
        submitter.setLabel("研究员A发起");
        FlowNodeBo end = buildNode(10603L, "n3", "end", 3);
        NodeApprovalConfigBo submitterConfig = buildConfig(111L, submitter.getId(), "initiator");
        Object snapshot = buildSnapshot(
                Arrays.asList(start, submitter, end),
                Arrays.asList(buildEdge(start.getId(), submitter.getId()),
                        buildEdge(submitter.getId(), end.getId(), "submit")),
                Collections.singletonList(submitterConfig),
                Collections.<Long, List<NodeApprovalHandlerBo>>emptyMap());
        Map<Long, Object> snapshotMap = new HashMap<>();
        snapshotMap.put(111L, snapshot);

        SecurityPoolAdjustSubmitReq req = new SecurityPoolAdjustSubmitReq();
        req.setSecurityCode("S001");
        req.setSecurityShortName("test");
        req.setSecurityType("bond");
        req.setAdjustType("manual");
        req.setAdjusterId("1");
        req.setAdjusterName("admin");
        SecurityPoolAdjustSubmitReq.AdjustItem item = new SecurityPoolAdjustSubmitReq.AdjustItem();
        item.setAdjustMode("调入");
        item.setTargetPoolId(10L);
        item.setTargetPoolName("pool");
        item.setPoolType("credit_bond");
        item.setItemTag("manual");
        item.setAdjustGroupKey("manual_10_调入");
        item.setFlowId(111L);
        item.setFlowKey("bond:whitelist-inbound");
        item.setFlowType("whitelistInbound");
        req.setItems(Collections.singletonList(item));

        // 构建包含白名单流程快照的提交共享数据
        Object shared = buildSubmitSharedData(snapshotMap);
        ReflectionTestUtils.invokeMethod(service, "executeInboundSubmit", req, shared, null,
                new ArrayList<IpAdjustLogBo>());

        ArgumentCaptor<IpAdjustLogBo> logCaptor = ArgumentCaptor.forClass(IpAdjustLogBo.class);
        ArgumentCaptor<IpAdjustStepBo> stepCaptor = ArgumentCaptor.forClass(IpAdjustStepBo.class);
        verify(mapper).addAdjustLog(logCaptor.capture());
        verify(mapper, times(3)).addAdjustStep(stepCaptor.capture());
        String batchNo = logCaptor.getValue().getAdjustBatchNo();
        assertThat(batchNo).endsWith("1");
        assertThat(stepCaptor.getAllValues()).extracting(IpAdjustStepBo::getAdjustBatchNo)
                .containsOnly(batchNo);
    }

    /** 验证信用债在库调整应按上调或下调流程编码获取流程。 */
    @Test
    public void resolveAdjustFlowOptionsShouldQueryFlowByCreditBondAdjustDirection() {
        FlowMapper flowMapper = mock(FlowMapper.class);
        SecurityPoolAdjustService service = AbsIdentityTestSupport.withIdentity(new SecurityPoolAdjustService());
        ReflectionTestUtils.setField(service, "flowMapper", flowMapper);
        FlowDefinitionBo upgradeFlow = buildFlowDefinition(101L, "bond:standard-upgrade", "债券标准升库流程");
        FlowDefinitionBo downgradeFlow = buildFlowDefinition(102L, "bond:standard-downgrade", "债券标准降库流程");
        when(flowMapper.queryActiveFlowByKey("bond:standard-upgrade")).thenReturn(upgradeFlow);
        when(flowMapper.queryActiveFlowByKey("bond:standard-downgrade")).thenReturn(downgradeFlow);

        // 校验目标池层级高于当前池时使用上调流程
        AdjustCheckDto.FlowOption upgradeOption = resolveCreditBondFlowOption(service, 1, 2);
        assertThat(upgradeOption.getFlowType()).isEqualTo("upgradeInbound");
        assertThat(upgradeOption.getFlowId()).isEqualTo(101L);
        assertThat(upgradeOption.getFlowKey()).isEqualTo("bond:standard-upgrade");

        // 校验目标池层级低于当前池时使用下调流程
        AdjustCheckDto.FlowOption downgradeOption = resolveCreditBondFlowOption(service, 3, 2);
        assertThat(downgradeOption.getFlowType()).isEqualTo("downgradeInbound");
        assertThat(downgradeOption.getFlowId()).isEqualTo(102L);
        assertThat(downgradeOption.getFlowKey()).isEqualTo("bond:standard-downgrade");
    }

    /** 验证非信用债目标池、当前已在调入互斥池时应优先返回特殊审批流程。 */
    @Test
    public void resolveAdjustFlowOptionsShouldPreferSpecialInboundWhenCurrentPoolInMutex() {
        FlowMapper flowMapper = mock(FlowMapper.class);
        SecurityPoolAdjustService service = AbsIdentityTestSupport.withIdentity(new SecurityPoolAdjustService());
        ReflectionTestUtils.setField(service, "flowMapper", flowMapper);
        FlowDefinitionBo specialFlow = buildFlowDefinition(109L, "bond:special-inbound", "债券特殊策略入库流程");
        when(flowMapper.queryActiveFlowByKey("bond:special-inbound")).thenReturn(specialFlow);

        AdjustSharedData shared = buildSpecialInboundShared(2L, 3L, "专户产品/一级库", "专户产品/二级库");
        InvestmentPoolBo targetPool = shared.getPoolMap().get(2L);
        targetPool.setPoolType("special_account");
        targetPool.setInFlowId(105L);
        targetPool.setInFlowKey("bond:fast-inbound");
        InvestmentPoolBo currentPool = shared.getPoolMap().get(3L);
        currentPool.setPoolType("special_account");

        AdjustCheckDto.CheckResultItem item = buildManualInboundItem(2L);
        List<AdjustCheckDto.FlowOption> options = ReflectionTestUtils.invokeMethod(
                service, "resolveAdjustFlowOptionsForItem", new AdjustCheckReq(), shared, item);

        assertThat(options).hasSize(1);
        AdjustCheckDto.FlowOption option = options.get(0);
        assertThat(option.getFlowType()).isEqualTo("specialInbound");
        assertThat(option.getFlowKey()).isEqualTo("bond:special-inbound");
        assertThat(option.getFlowId()).isEqualTo(109L);
        assertThat(option.isRecommended()).isTrue();
        assertThat(option.getMatchReasons().get(0)).contains("专户产品/二级库");
    }

    /** 验证信用债大库默认排除互斥特殊审批，即使当前在调入互斥池仍走升降级/默认等流程。 */
    @Test
    public void resolveAdjustFlowOptionsShouldSkipSpecialInboundForCreditBondPool() {
        FlowMapper flowMapper = mock(FlowMapper.class);
        SecurityPoolAdjustService service = AbsIdentityTestSupport.withIdentity(new SecurityPoolAdjustService());
        ReflectionTestUtils.setField(service, "flowMapper", flowMapper);
        when(flowMapper.queryActiveFlowByKey("bond:special-inbound"))
                .thenReturn(buildFlowDefinition(109L, "bond:special-inbound", "债券特殊策略入库流程"));
        when(flowMapper.queryActiveFlowByKey("bond:standard-upgrade"))
                .thenReturn(buildFlowDefinition(101L, "bond:standard-upgrade", "债券标准升库流程"));

        AdjustSharedData shared = buildSpecialInboundShared(2L, 3L, "信用债大库/一级库", "信用债大库/三级库");
        InvestmentPoolBo targetPool = shared.getPoolMap().get(2L);
        targetPool.setPoolType("credit_bond");
        targetPool.setParentId(1L);
        targetPool.setInnerSort(1);
        InvestmentPoolBo currentPool = shared.getPoolMap().get(3L);
        currentPool.setPoolType("credit_bond");
        currentPool.setParentId(1L);
        currentPool.setInnerSort(3);
        shared.getPoolMap().put(1L, buildPool(1L, null, "信用债大库"));

        List<AdjustCheckDto.FlowOption> options = ReflectionTestUtils.invokeMethod(
                service, "resolveAdjustFlowOptionsForItem", new AdjustCheckReq(), shared, buildManualInboundItem(2L));

        assertThat(options).isNotEmpty();
        assertThat(options.get(0).getFlowType()).isNotEqualTo("specialInbound");
        assertThat(options.get(0).getFlowType()).isEqualTo("upgradeInbound");
    }

    /** 验证特殊审批流程未启用时应回退原有流程选择。 */
    @Test
    public void resolveAdjustFlowOptionsShouldFallbackWhenSpecialInboundFlowMissing() {
        FlowMapper flowMapper = mock(FlowMapper.class);
        SecurityPoolAdjustService service = AbsIdentityTestSupport.withIdentity(new SecurityPoolAdjustService());
        ReflectionTestUtils.setField(service, "flowMapper", flowMapper);
        when(flowMapper.queryActiveFlowByKey("bond:special-inbound")).thenReturn(null);

        AdjustSharedData shared = buildSpecialInboundShared(2L, 3L, "境外债库", "专户产品/二级库");
        InvestmentPoolBo targetPool = shared.getPoolMap().get(2L);
        targetPool.setPoolType("offshore_bond");
        targetPool.setInFlowId(105L);
        targetPool.setInFlowKey("bond:fast-inbound");
        targetPool.setInFlowName("债券快速入库流程");

        List<AdjustCheckDto.FlowOption> options = ReflectionTestUtils.invokeMethod(
                service, "resolveAdjustFlowOptionsForItem", new AdjustCheckReq(), shared, buildManualInboundItem(2L));

        assertThat(options).hasSize(1);
        assertThat(options.get(0).getFlowType()).isEqualTo("normalInbound");
        assertThat(options.get(0).getFlowKey()).isEqualTo("bond:fast-inbound");
    }

    /** 验证单券调库链路命中特殊审批流程（非信用债目标池；批量校验已委托本服务）。 */
    @Test
    public void batchAdjustShouldResolveSpecialInboundFlow() {
        FlowMapper flowMapper = mock(FlowMapper.class);
        SecurityPoolAdjustService service = AbsIdentityTestSupport.withIdentity(new SecurityPoolAdjustService());
        ReflectionTestUtils.setField(service, "flowMapper", flowMapper);
        when(flowMapper.queryActiveFlowByKey("bond:special-inbound"))
                .thenReturn(buildFlowDefinition(109L, "bond:special-inbound", "债券特殊策略入库流程"));

        InvestmentPoolBo targetPool = buildPool(2L, 1L, "专户一级库");
        targetPool.setPoolType("special_account");
        AdjustCheckDto.FlowOption option = ReflectionTestUtils.invokeMethod(
                service, "resolveSpecialInboundFlowOption",
                targetPool,
                buildSpecialInboundShared(2L, 3L, "专户一级库", "专户二级库"));

        assertThat(option.getFlowType()).isEqualTo("specialInbound");
        assertThat(option.getFlowKey()).isEqualTo("bond:special-inbound");
    }

    /** 验证单券调库：信用债大库目标池不命中互斥特殊审批（批量校验已委托本服务）。 */
    @Test
    public void batchAdjustShouldSkipSpecialInboundForCreditBondPool() {
        FlowMapper flowMapper = mock(FlowMapper.class);
        SecurityPoolAdjustService service = AbsIdentityTestSupport.withIdentity(new SecurityPoolAdjustService());
        ReflectionTestUtils.setField(service, "flowMapper", flowMapper);
        when(flowMapper.queryActiveFlowByKey("bond:special-inbound"))
                .thenReturn(buildFlowDefinition(109L, "bond:special-inbound", "债券特殊策略入库流程"));

        InvestmentPoolBo targetPool = buildPool(2L, 1L, "一级库");
        targetPool.setPoolType("credit_bond");
        AdjustCheckDto.FlowOption option = ReflectionTestUtils.invokeMethod(
                service, "resolveSpecialInboundFlowOption",
                targetPool,
                buildSpecialInboundShared(2L, 3L, "一级库", "二级库"));

        assertThat(option).isNull();
    }

    /** 验证禁投池调整链路命中特殊审批流程。 */
    @Test
    public void forbiddenAdjustShouldResolveSpecialInboundFlow() {
        FlowMapper flowMapper = mock(FlowMapper.class);
        ForbiddenPoolAdjustService service = AbsIdentityTestSupport.withIdentity(new ForbiddenPoolAdjustService());
        ReflectionTestUtils.setField(service, "flowMapper", flowMapper);
        when(flowMapper.queryActiveFlowByKey("bond:special-inbound"))
                .thenReturn(buildFlowDefinition(109L, "bond:special-inbound", "债券特殊策略入库流程"));

        AdjustCheckDto.FlowOption option = ReflectionTestUtils.invokeMethod(
                service, "resolveSpecialInboundFlowOption",
                buildPool(15L, null, "禁投池"),
                buildSpecialInboundShared(15L, 16L, "禁投池", "观察池"));

        assertThat(option.getFlowType()).isEqualTo("specialInbound");
        assertThat(option.getFlowKey()).isEqualTo("bond:special-inbound");
    }

    /** 验证互斥调出失败时应反阻断同组手工调入，避免双池。 */
    @Test
    public void executeInAdjustCheckShouldBlockManualWhenMutexOutboundFails() {
        SecurityPoolAdjustMapper mapper = mock(SecurityPoolAdjustMapper.class);
        SecurityPoolAdjustService service = AbsIdentityTestSupport.withIdentity(new SecurityPoolAdjustService());
        ReflectionTestUtils.setField(service, "securityPoolAdjustMapper", mapper);
        when(mapper.queryPoolCurrentCount(any(Long.class))).thenReturn(1);

        InvestmentPoolBo targetPool = buildPool(2L, 1L, "一级库");
        targetPool.setPoolType("credit_bond");
        InvestmentPoolBo mutexPool = buildPool(5L, 1L, "四级库");
        mutexPool.setPoolType("credit_bond");
        mutexPool.setLockFlag(1);
        Map<Long, InvestmentPoolBo> poolMap = new HashMap<>();
        poolMap.put(targetPool.getId(), targetPool);
        poolMap.put(mutexPool.getId(), mutexPool);

        Map<String, List<Long>> targetRelations = new HashMap<>();
        targetRelations.put("in_mutex", Collections.singletonList(mutexPool.getId()));
        Map<Long, Map<String, List<Long>>> relationMap = new HashMap<>();
        relationMap.put(targetPool.getId(), targetRelations);

        AdjustSharedData shared = new AdjustSharedData();
        shared.setSecurityInfo(new SecurityInfoBo());
        shared.setPoolMap(poolMap);
        shared.setCurrentPoolIds(new HashSet<>(Collections.singletonList(mutexPool.getId())));
        shared.setPoolRelationMap(relationMap);
        shared.setRequestInPoolIds(Collections.singleton(targetPool.getId()));
        shared.setRequestOutPoolIds(Collections.<Long>emptySet());

        AdjustCheckReq.CheckItem item = new AdjustCheckReq.CheckItem();
        item.setTargetPoolId(targetPool.getId());
        item.setPoolType("credit_bond");
        item.setAdjustMode("调入");
        AdjustCheckReq req = new AdjustCheckReq();
        req.setItems(Collections.singletonList(item));
        Set<String> coveredKeys = new HashSet<>();
        coveredKeys.add(targetPool.getId() + "_调入");

        List<AdjustCheckDto.CheckResultItem> results = ReflectionTestUtils.invokeMethod(
                service, "executeInAdjustCheck", req, shared, coveredKeys);

        assertThat(results).hasSize(2);
        assertThat(results.get(1).getItemTag()).isEqualTo("mutex");
        assertThat(results.get(1).isCanAdjust()).isFalse();
        assertThat(results.get(1).getFailReasons().get(0)).contains("锁定");
        assertThat(results.get(0).getItemTag()).isEqualTo("manual");
        assertThat(results.get(0).isCanAdjust()).isFalse();
        assertThat(results.get(0).getFailReasons().get(0)).contains("配套互斥调出未通过");
        // 互斥子原因拆成独立列表项（锁定原因单独一条）
        boolean hasLockReason = false;
        for (String r : results.get(0).getFailReasons()) {
            if (r != null && r.contains("锁定")) {
                hasLockReason = true;
                break;
            }
        }
        assertThat(hasLockReason).isTrue();
    }

    /** 验证手工调入失败时应同步阻断派生的互斥调出项。 */
    @Test
    public void executeInAdjustCheckShouldBlockMutexOutboundWhenManualInboundFails() {
        SecurityPoolAdjustMapper mapper = mock(SecurityPoolAdjustMapper.class);
        SecurityPoolAdjustService service = AbsIdentityTestSupport.withIdentity(new SecurityPoolAdjustService());
        ReflectionTestUtils.setField(service, "securityPoolAdjustMapper", mapper);
        when(mapper.queryPoolCurrentCount(any(Long.class))).thenReturn(1);

        InvestmentPoolBo rootPool = buildPool(1L, null, "信用债大库");
        InvestmentPoolBo currentPool = buildPool(2L, 1L, "二级库");
        InvestmentPoolBo targetPool = buildPool(3L, 1L, "三级库");
        InvestmentPoolBo forbiddenPool = buildPool(4L, null, "禁投池");
        Map<Long, InvestmentPoolBo> poolMap = new HashMap<>();
        poolMap.put(rootPool.getId(), rootPool);
        poolMap.put(currentPool.getId(), currentPool);
        poolMap.put(targetPool.getId(), targetPool);
        poolMap.put(forbiddenPool.getId(), forbiddenPool);

        Map<String, List<Long>> targetRelations = new HashMap<>();
        targetRelations.put("in_restrict", Collections.singletonList(forbiddenPool.getId()));
        targetRelations.put("in_mutex", Collections.singletonList(currentPool.getId()));
        Map<Long, Map<String, List<Long>>> relationMap = new HashMap<>();
        relationMap.put(targetPool.getId(), targetRelations);

        Set<Long> currentPoolIds = new HashSet<>(Arrays.asList(currentPool.getId(), forbiddenPool.getId()));
        AdjustSharedData shared = new AdjustSharedData();
        shared.setSecurityInfo(new SecurityInfoBo());
        shared.setPoolMap(poolMap);
        shared.setCurrentPoolIds(currentPoolIds);
        shared.setPoolRelationMap(relationMap);
        shared.setRequestInPoolIds(Collections.singleton(targetPool.getId()));
        shared.setRequestOutPoolIds(Collections.<Long>emptySet());

        AdjustCheckReq.CheckItem item = new AdjustCheckReq.CheckItem();
        item.setTargetPoolId(targetPool.getId());
        item.setPoolType("credit_bond");
        item.setAdjustMode("调入");
        AdjustCheckReq req = new AdjustCheckReq();
        req.setItems(Collections.singletonList(item));
        Set<String> coveredKeys = new HashSet<>();
        coveredKeys.add(targetPool.getId() + "_调入");

        List<AdjustCheckDto.CheckResultItem> results = ReflectionTestUtils.invokeMethod(
                service, "executeInAdjustCheck", req, shared, coveredKeys);

        assertThat(results).hasSize(2);
        assertThat(results.get(0).isCanAdjust()).isFalse();
        assertThat(results.get(0).getFailReasons()).contains(
                "证券当前在调入限制池中：禁投池");
        assertThat(results.get(1).getItemTag()).isEqualTo("mutex");
        assertThat(results.get(1).isCanAdjust()).isFalse();
        assertThat(results.get(1).getFailReasons().get(0))
                .isEqualTo("关联手工调入项“信用债大库/三级库”校验未通过");
    }

    /** 构造信用债在库调整场景并获取流程候选项。 */
    private AdjustCheckDto.FlowOption resolveCreditBondFlowOption(
            SecurityPoolAdjustService service, int targetSort, int currentSort) {
        InvestmentPoolBo targetPool = buildPool(2L, 1L, "目标池");
        targetPool.setPoolType("credit_bond");
        targetPool.setInnerSort(targetSort);
        InvestmentPoolBo currentPool = buildPool(3L, 1L, "当前池");
        currentPool.setPoolType("credit_bond");
        currentPool.setInnerSort(currentSort);

        Map<Long, InvestmentPoolBo> poolMap = new HashMap<>();
        poolMap.put(targetPool.getId(), targetPool);
        poolMap.put(currentPool.getId(), currentPool);
        AdjustSharedData shared = new AdjustSharedData();
        shared.setPoolMap(poolMap);
        shared.setCurrentPoolIds(Collections.singleton(currentPool.getId()));

        AdjustCheckDto.CheckResultItem item = new AdjustCheckDto.CheckResultItem();
        item.setTargetPoolId(targetPool.getId());
        item.setAdjustMode("调入");
        item.setItemTag("manual");
        item.setCanAdjust(true);

        List<AdjustCheckDto.FlowOption> options = ReflectionTestUtils.invokeMethod(
                service, "resolveAdjustFlowOptionsForItem", new AdjustCheckReq(), shared, item);
        return options.get(0);
    }

    /** 构造手工调入流程候选项测试行。 */
    private AdjustCheckDto.CheckResultItem buildManualInboundItem(Long targetPoolId) {
        AdjustCheckDto.CheckResultItem item = new AdjustCheckDto.CheckResultItem();
        item.setTargetPoolId(targetPoolId);
        item.setAdjustMode("调入");
        item.setItemTag("manual");
        item.setCanAdjust(true);
        return item;
    }

    /** 构造特殊审批命中共享数据。 */
    private AdjustSharedData buildSpecialInboundShared(Long targetPoolId, Long currentPoolId,
                                                       String targetPoolName, String currentPoolName) {
        InvestmentPoolBo targetPool = buildPool(targetPoolId, null, targetPoolName);
        InvestmentPoolBo currentPool = buildPool(currentPoolId, null, currentPoolName);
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

    /** 构建流程定义测试数据。 */
    private FlowDefinitionBo buildFlowDefinition(Long id, String flowKey, String name) {
        FlowDefinitionBo flow = new FlowDefinitionBo();
        flow.setId(id);
        flow.setFlowKey(flowKey);
        flow.setName(name);
        return flow;
    }

    private Object buildSnapshot(List<FlowNodeBo> nodes, List<FlowEdgeBo> edges,
                                 List<NodeApprovalConfigBo> configs,
                                 Map<Long, List<NodeApprovalHandlerBo>> handlerMap) throws Exception {
        Map<Long, FlowNodeBo> nodeMap = new LinkedHashMap<>();
        for (FlowNodeBo node : nodes) {
            nodeMap.put(node.getId(), node);
        }
        Map<Long, NodeApprovalConfigBo> configMap = new HashMap<>();
        for (NodeApprovalConfigBo config : configs) {
            configMap.put(config.getNodeId(), config);
        }
        Class<?> snapshotClass = Class.forName("com.znty.rrs.service.SecurityPoolCheckRules$FlowSnapshot");
        Constructor<?> constructor = snapshotClass.getDeclaredConstructors()[0];
        constructor.setAccessible(true);
        return constructor.newInstance(null, null, nodeMap, edges, configMap, handlerMap);
    }

    /** 构建调库提交共享数据测试数据。 */
    private Object buildSubmitSharedData() throws Exception {
        return buildSubmitSharedData(new HashMap<Long, Object>());
    }

    /** 构建提交共享数据中的一条调库记录，用于按日志写快照的校验。 */
    @SuppressWarnings("unchecked")
    private void putSubmittedLog(Object shared, Long logId, String securityCode) {
        IpAdjustLogBo log = new IpAdjustLogBo();
        log.setId(logId);
        log.setSecurityCode(securityCode);
        Map<Long, IpAdjustLogBo> submittedLogs =
                (Map<Long, IpAdjustLogBo>) ReflectionTestUtils.getField(shared, "submittedLogs");
        submittedLogs.put(logId, log);
    }

    /** 构建包含流程快照的调库提交共享数据测试数据。 */
    private Object buildSubmitSharedData(Map<Long, Object> snapshotMap) throws Exception {
        Object batchNoContext = buildBatchNoContext();
        return buildSubmitSharedData(snapshotMap, batchNoContext);
    }

    /** 构建指定批次号上下文的调库提交共享数据测试数据。 */
    private Object buildSubmitSharedData(Object batchNoContext) throws Exception {
        return buildSubmitSharedData(new HashMap<Long, Object>(), batchNoContext);
    }

    /** 构建批次号上下文测试数据。 */
    private Object buildBatchNoContext() throws Exception {
        Class<?> batchNoClass = Class.forName("com.znty.rrs.service.SecurityPoolAdjustService$BatchNoContext");
        Constructor<?> batchNoConstructor = batchNoClass.getDeclaredConstructors()[0];
        batchNoConstructor.setAccessible(true);
        return batchNoConstructor.newInstance();
    }

    /** 构建包含流程快照和批次号上下文的调库提交共享数据测试数据。 */
    private Object buildSubmitSharedData(Map<Long, Object> snapshotMap, Object batchNoContext) throws Exception {
        Class<?> sharedClass = Class.forName("com.znty.rrs.service.SecurityPoolAdjustService$SubmitSharedData");
        Constructor<?> constructor = sharedClass.getDeclaredConstructors()[0];
        constructor.setAccessible(true);
        return constructor.newInstance(
                new SecurityInfoBo(),
                new HashMap<Long, InvestmentPoolBo>(),
                Collections.<Long>emptySet(),
                new HashMap<Long, Map<String, List<Long>>>(),
                snapshotMap,
                batchNoContext,
                null);
    }

    /** 构建直通调入提交请求。 */
    private SecurityPoolAdjustSubmitReq buildDirectInboundSubmitReq(String securityCode, String groupKey) {
        SecurityPoolAdjustSubmitReq req = new SecurityPoolAdjustSubmitReq();
        req.setSecurityCode(securityCode);
        req.setSecurityShortName("test");
        req.setSecurityType("bond");
        req.setAdjustType("manual");
        req.setAdjusterId("1");
        req.setAdjusterName("admin");

        SecurityPoolAdjustSubmitReq.AdjustItem item = new SecurityPoolAdjustSubmitReq.AdjustItem();
        item.setAdjustMode("调入");
        item.setTargetPoolId(10L);
        item.setTargetPoolName("pool");
        item.setPoolType("special_account");
        item.setItemTag("manual");
        item.setAdjustGroupKey(groupKey);
        req.setItems(Collections.singletonList(item));
        return req;
    }

    /** 构建流程节点测试数据。 */
    private FlowNodeBo buildNode(Long id, String nodeId, String nodeType, Integer sortOrder) {
        FlowNodeBo node = new FlowNodeBo();
        node.setId(id);
        node.setNodeId(nodeId);
        node.setNodeType(nodeType);
        node.setLabel(nodeId);
        node.setSortOrder(sortOrder);
        return node;
    }

    /** 构建流程连线测试数据。 */
    private FlowEdgeBo buildEdge(Long fromNodeId, Long toNodeId) {
        return buildEdge(fromNodeId, toNodeId, null);
    }

    /** 构建流程连线测试数据。 */
    private FlowEdgeBo buildEdge(Long fromNodeId, Long toNodeId, String routeAction) {
        FlowEdgeBo edge = new FlowEdgeBo();
        edge.setFromNodeId(fromNodeId);
        edge.setToNodeId(toNodeId);
        edge.setRouteAction(routeAction);
        return edge;
    }

    /** 构建投资池测试数据。 */
    private InvestmentPoolBo buildPool(Long id, Long parentId, String poolName) {
        InvestmentPoolBo pool = new InvestmentPoolBo();
        pool.setId(id);
        pool.setParentId(parentId);
        pool.setPoolName(poolName);
        pool.setPoolCategory("bond");
        return pool;
    }

    /** 信用债根 + 1～5 级叶子 + 专户，供选池过滤测试。 */
    private List<InvestmentPoolBo> buildCreditBondTreeWithSpecial() {
        InvestmentPoolBo creditRoot = buildPool(10L, null, "信用债大库");
        creditRoot.setPoolType("credit_bond");
        creditRoot.setPoolLevel(1);
        List<InvestmentPoolBo> pools = new ArrayList<InvestmentPoolBo>();
        pools.add(creditRoot);
        String[] names = new String[] {"一级库", "二级库", "三级库", "四级库", "五级库"};
        for (int i = 1; i <= 5; i++) {
            InvestmentPoolBo level = buildPool(10L + i, 10L, names[i - 1]);
            level.setPoolType("credit_bond");
            level.setPoolLevel(2);
            level.setInnerSort(i);
            pools.add(level);
        }
        InvestmentPoolBo specialRoot = buildPool(20L, null, "专户产品");
        specialRoot.setPoolType("special_account");
        InvestmentPoolBo specialLeaf = buildPool(21L, 20L, "专户一级");
        specialLeaf.setPoolType("special_account");
        pools.add(specialRoot);
        pools.add(specialLeaf);
        return pools;
    }

    /** 构建投资池权限测试数据。 */
    private PoolPermissionBo buildPermission(Long poolId, String handlerType, Long handlerId) {
        PoolPermissionBo permission = new PoolPermissionBo();
        permission.setPoolId(poolId);
        permission.setPermissionType("adjustable");
        permission.setHandlerType(handlerType);
        permission.setHandlerId(handlerId);
        return permission;
    }

    /** 构建审批配置测试数据。 */
    private NodeApprovalConfigBo buildConfig(Long id, Long nodeId, String approvalStrategy) {
        NodeApprovalConfigBo config = new NodeApprovalConfigBo();
        config.setId(id);
        config.setNodeId(nodeId);
        config.setApprovalStrategy(approvalStrategy);
        return config;
    }

    /** 构建审批处理人映射测试数据。 */
    private Map<Long, List<NodeApprovalHandlerBo>> buildHandlerMap(Long configId, int count) {
        Map<Long, List<NodeApprovalHandlerBo>> map = new HashMap<>();
        List<NodeApprovalHandlerBo> handlers = new ArrayList<>();
        for (long i = 1; i <= count; i++) {
            NodeApprovalHandlerBo handler = new NodeApprovalHandlerBo();
            handler.setApprovalConfigId(configId);
            handler.setHandlerType("user");
            handler.setHandlerId(i);
            handler.setHandlerName("user" + i);
            handlers.add(handler);
        }
        map.put(configId, handlers);
        return map;
    }

    /** 白名单流程关闭时，不构建候选项，也不执行白名单条件或流程定义查询。 */
    @Test
    public void resolveAdjustFlowOptionsShouldSkipWhitelistWhenDisabled() {
        SecurityPoolAdjustMapper mapper = mock(SecurityPoolAdjustMapper.class);
        FlowMapper flowMapper = mock(FlowMapper.class);
        SecurityPoolAdjustService service = AbsIdentityTestSupport.withIdentity(new SecurityPoolAdjustService());
        ReflectionTestUtils.setField(service, "securityPoolAdjustMapper", mapper);
        ReflectionTestUtils.setField(service, "flowMapper", flowMapper);

        InvestmentPoolBo targetPool = buildPool(2L, null, "信用债大库/一级库");
        targetPool.setPoolType("credit_bond");
        targetPool.setInFlowId(101L);
        targetPool.setInFlowKey("bond:standard-inbound");
        targetPool.setInFlowName("债券一般入库流程");
        SecurityInfoBo securityInfo = new SecurityInfoBo();
        securityInfo.setDateExists(new BigDecimal("365"));
        securityInfo.setSecurityType("bond");
        AdjustSharedData shared = new AdjustSharedData();
        shared.setSecurityInfo(securityInfo);
        shared.setPoolMap(Collections.singletonMap(2L, targetPool));
        shared.setCurrentPoolIds(Collections.<Long>emptySet());
        shared.setPoolRelationMap(Collections.<Long, Map<String, List<Long>>>emptyMap());
        AdjustCheckReq req = new AdjustCheckReq();
        req.setSecurityCode("TEST001.IB");

        List<AdjustCheckDto.FlowOption> options = ReflectionTestUtils.invokeMethod(
                service, "resolveAdjustFlowOptionsForItem", req, shared, buildManualInboundItem(2L));

        assertThat(options).extracting(AdjustCheckDto.FlowOption::getFlowType)
                .doesNotContain("whitelistInbound");
        verify(mapper, never()).queryCategoryTypeBySecurityType(anyString());
        verify(flowMapper, never()).queryActiveFlowByKey("bond:whitelist-inbound");
    }

    // ===== 白名单流程 5 条件判断测试（isWhitelistFlowMatched，开关恢复后复用）=====

    /** 验证白名单条件1：date_exists_str 解析后超过3年时不命中。 */
    @Test
    public void isWhitelistFlowMatchedShouldFailWhenDateExistsStrOver3Years() {
        SecurityPoolAdjustMapper mapper = mock(SecurityPoolAdjustMapper.class);
        SecurityPoolAdjustService service = AbsIdentityTestSupport.withIdentity(new SecurityPoolAdjustService());
        ReflectionTestUtils.setField(service, "securityPoolAdjustMapper", mapper);
        when(mapper.queryCategoryTypeBySecurityType("bond")).thenReturn("bond");
        // date_exists_str 解析后大于 3 年
        AdjustSharedData shared = buildWhitelistShared("3年1天", 0, 0, "公募", "bond", 0);
        List<String> matchReasons = new ArrayList<>();
        List<String> unmatchReasons = new ArrayList<>();
        Boolean result = ReflectionTestUtils.invokeMethod(service, "isWhitelistFlowMatched",
                new AdjustCheckReq(), shared, matchReasons, unmatchReasons);
        assertThat(result).isFalse();
        assertTrue(unmatchReasons.stream().anyMatch(s -> s.contains("超过 3 年")));
    }

    /** 验证白名单条件1：date_exists_str 恰好3年时期限条件命中。 */
    @Test
    public void isWhitelistFlowMatchedShouldMatchTermWhenDateExistsStrEquals3Years() {
        SecurityPoolAdjustMapper mapper = mock(SecurityPoolAdjustMapper.class);
        SecurityPoolAdjustService service = AbsIdentityTestSupport.withIdentity(new SecurityPoolAdjustService());
        ReflectionTestUtils.setField(service, "securityPoolAdjustMapper", mapper);
        when(mapper.queryCategoryTypeBySecurityType("bond")).thenReturn("bond");
        AdjustSharedData shared = buildWhitelistShared("3年", 0, 0, "公募", "bond", 0);
        List<String> matchReasons = new ArrayList<>();
        List<String> unmatchReasons = new ArrayList<>();
        ReflectionTestUtils.invokeMethod(service, "isWhitelistFlowMatched",
                new AdjustCheckReq(), shared, matchReasons, unmatchReasons);
        assertTrue(matchReasons.stream().anyMatch(s -> s.contains("未超过 3 年")));
        assertThat(unmatchReasons.stream().anyMatch(s -> s.contains("超过 3 年"))).isFalse();
    }

    /** 验证白名单条件2：永续债时不命中。 */
    @Test
    public void isWhitelistFlowMatchedShouldFailWhenPerpetual() {
        SecurityPoolAdjustMapper mapper = mock(SecurityPoolAdjustMapper.class);
        SecurityPoolAdjustService service = AbsIdentityTestSupport.withIdentity(new SecurityPoolAdjustService());
        ReflectionTestUtils.setField(service, "securityPoolAdjustMapper", mapper);
        when(mapper.queryCategoryTypeBySecurityType("bond")).thenReturn("bond");
        AdjustSharedData shared = buildWhitelistShared("1年4个月15天", 1, 0, "公募", "bond", 0);
        List<String> matchReasons = new ArrayList<>();
        List<String> unmatchReasons = new ArrayList<>();
        Boolean result = ReflectionTestUtils.invokeMethod(service, "isWhitelistFlowMatched",
                new AdjustCheckReq(), shared, matchReasons, unmatchReasons);
        assertThat(result).isFalse();
        assertTrue(unmatchReasons.stream().anyMatch(s -> s.contains("永续债")));
    }

    /** 验证白名单条件2：ABS债时不命中。 */
    @Test
    public void isWhitelistFlowMatchedShouldFailWhenAbs() {
        SecurityPoolAdjustMapper mapper = mock(SecurityPoolAdjustMapper.class);
        SecurityPoolAdjustService service = AbsIdentityTestSupport.withIdentity(new SecurityPoolAdjustService());
        ReflectionTestUtils.setField(service, "securityPoolAdjustMapper", mapper);
        when(mapper.queryCategoryTypeBySecurityType("bond")).thenReturn("bond");
        AdjustSharedData shared = buildWhitelistShared("1年4个月15天", 0, 1, "公募", "bond", 0);
        List<String> matchReasons = new ArrayList<>();
        List<String> unmatchReasons = new ArrayList<>();
        Boolean result = ReflectionTestUtils.invokeMethod(service, "isWhitelistFlowMatched",
                new AdjustCheckReq(), shared, matchReasons, unmatchReasons);
        assertThat(result).isFalse();
        assertTrue(unmatchReasons.stream().anyMatch(s -> s.contains("ABS")));
    }

    /** 验证白名单条件3：非债券类时不命中。 */
    @Test
    public void isWhitelistFlowMatchedShouldFailWhenNotBondCategory() {
        SecurityPoolAdjustMapper mapper = mock(SecurityPoolAdjustMapper.class);
        SecurityPoolAdjustService service = AbsIdentityTestSupport.withIdentity(new SecurityPoolAdjustService());
        ReflectionTestUtils.setField(service, "securityPoolAdjustMapper", mapper);
        when(mapper.queryCategoryTypeBySecurityType("stock")).thenReturn("stock");
        AdjustSharedData shared = buildWhitelistShared("1年4个月15天", 0, 0, "公募", "stock", 0);
        List<String> matchReasons = new ArrayList<>();
        List<String> unmatchReasons = new ArrayList<>();
        Boolean result = ReflectionTestUtils.invokeMethod(service, "isWhitelistFlowMatched",
                new AdjustCheckReq(), shared, matchReasons, unmatchReasons);
        assertThat(result).isFalse();
        assertTrue(unmatchReasons.stream().anyMatch(s -> s.contains("不属于债券类")));
    }

    /** 验证白名单条件5：担保债时不命中。 */
    @Test
    public void isWhitelistFlowMatchedShouldFailWhenGuaranteed() {
        SecurityPoolAdjustMapper mapper = mock(SecurityPoolAdjustMapper.class);
        SecurityPoolAdjustService service = AbsIdentityTestSupport.withIdentity(new SecurityPoolAdjustService());
        ReflectionTestUtils.setField(service, "securityPoolAdjustMapper", mapper);
        when(mapper.queryCategoryTypeBySecurityType("bond")).thenReturn("bond");
        AdjustSharedData shared = buildWhitelistShared("1年4个月15天", 0, 0, "公募", "bond", 1);
        List<String> matchReasons = new ArrayList<>();
        List<String> unmatchReasons = new ArrayList<>();
        Boolean result = ReflectionTestUtils.invokeMethod(service, "isWhitelistFlowMatched",
                new AdjustCheckReq(), shared, matchReasons, unmatchReasons);
        assertThat(result).isFalse();
        assertTrue(unmatchReasons.stream().anyMatch(s -> s.contains("担保债")));
    }

    /** 验证白名单其它条件满足时仅条件4（白名单池未配置）不命中。 */
    @Test
    public void isWhitelistFlowMatchedShouldOnlyFailOnWhitelistPoolWhenOthersMatch() {
        SecurityPoolAdjustMapper mapper = mock(SecurityPoolAdjustMapper.class);
        SecurityPoolAdjustService service = AbsIdentityTestSupport.withIdentity(new SecurityPoolAdjustService());
        ReflectionTestUtils.setField(service, "securityPoolAdjustMapper", mapper);
        when(mapper.queryCategoryTypeBySecurityType("bond")).thenReturn("bond");
        AdjustSharedData shared = buildWhitelistShared("1年4个月15天", 0, 0, "公募", "bond", 0);
        List<String> matchReasons = new ArrayList<>();
        List<String> unmatchReasons = new ArrayList<>();
        Boolean result = ReflectionTestUtils.invokeMethod(service, "isWhitelistFlowMatched",
                new AdjustCheckReq(), shared, matchReasons, unmatchReasons);
        // WHITELIST_POOL_IDS 常量空集，条件4恒 false，整体不命中
        assertThat(result).isFalse();
        assertTrue(unmatchReasons.stream().anyMatch(s -> s.contains("白名单池未配置")));
        assertTrue(matchReasons.stream().anyMatch(s -> s.contains("非永续债")));
    }

    /** 验证简易流程：标准券唯一准入一级库，且同主体180天内有非简易入库和信评报告记录时命中。 */
    @Test
    public void isSimpleInboundFlowMatchedShouldPassWithUniqueLevelAndRecentReport() {
        SecurityPoolAdjustMapper mapper = mock(SecurityPoolAdjustMapper.class);
        CreditBondGradeRuleMapper gradeRuleMapper = mock(CreditBondGradeRuleMapper.class);
        SecurityPoolAdjustService service = AbsIdentityTestSupport.withIdentity(new SecurityPoolAdjustService());
        ReflectionTestUtils.setField(service, "securityPoolAdjustMapper", mapper);
        ReflectionTestUtils.setField(service, "creditBondGradeRuleMapper", gradeRuleMapper);
        // 构建唯一的信用债一级库目标
        InvestmentPoolBo targetPool = buildPool(2L, 1L, "一级库");
        targetPool.setPoolType("credit_bond");
        targetPool.setInnerSort(1);
        targetPool.setPoolLevel(2);
        AdjustSharedData shared = new AdjustSharedData();
        SecurityInfoBo sec = new SecurityInfoBo();
        sec.setWindCode("110010123");
        sec.setSecurityType("bond");
        sec.setIssueType("公募");
        sec.setInnerIssuerRating("1");
        sec.setDateExistsStr("2年");
        sec.setStdCreditFlag(1);
        sec.setStdClauseFlag(1);
        shared.setSecurityInfo(sec);
        shared.setPoolMap(Collections.singletonMap(targetPool.getId(), targetPool));
        shared.setCurrentPoolIds(Collections.emptySet());
        CreditBondTermBucketBo bucket = new CreditBondTermBucketBo();
        bucket.setBucketCode("ALL");
        bucket.setMinTermYear(BigDecimal.ZERO);
        bucket.setMinInclusive(1);
        when(gradeRuleMapper.queryEnabledTermBucketList()).thenReturn(Collections.singletonList(bucket));
        when(gradeRuleMapper.queryAllowedPoolIdsByGradeAndBucket("1", "ALL"))
                .thenReturn(Collections.singletonList(targetPool.getId()));
        when(mapper.queryIssuerHasNonSimpleCreditBondInboundWithinDays("110010123", 180)).thenReturn(true);
        when(mapper.queryIssuerHasRecentCreditReportWithinDays("110010123", 180)).thenReturn(true);
        when(mapper.queryIssuerHasRecentAnalysisWithinDays("110010123", 180)).thenReturn(true);
        AdjustCheckReq req = new AdjustCheckReq();
        req.setSecurityCode("110010123");
        List<String> matchReasons = new ArrayList<>();
        List<String> unmatchReasons = new ArrayList<>();
        Boolean result = ReflectionTestUtils.invokeMethod(service, "isSimpleInboundFlowMatched",
                req, shared, targetPool, matchReasons, unmatchReasons);
        assertThat(result).isTrue();
        assertThat(matchReasons).isNotEmpty();
        assertTrue(unmatchReasons.isEmpty());
    }

    /** 验证证券信息合并不会清空页面不可编辑字段。 */
    @Test
    public void mergeSecurityInfoShouldKeepNonEditableFields() {
        SecurityPoolAdjustService service = AbsIdentityTestSupport.withIdentity(new SecurityPoolAdjustService());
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

    /** 验证最终落池时调入写入结果异常会阻断事务。 */
    @Test
    public void applyPoolStatusChangesShouldFailWhenInboundInsertCountUnexpected() {
        SecurityPoolAdjustMapper mapper = mock(SecurityPoolAdjustMapper.class);
        SecurityPoolAdjustService service = AbsIdentityTestSupport.withIdentity(new SecurityPoolAdjustService());
        ReflectionTestUtils.setField(service, "securityPoolAdjustMapper", mapper);
        IpAdjustLogBo log = new IpAdjustLogBo();
        log.setId(1L);
        log.setSecurityCode("S001");
        log.setAdjustMode("调入");
        log.setTargetPoolName("一级库");
        when(mapper.addPoolStatus(log)).thenReturn(0);

        assertThatThrownBy(() -> service.applyPoolStatusChanges(Collections.singletonList(log)))
                .isInstanceOf(BizException.class)
                .hasMessageContaining("入池状态写入异常");
    }

    // ===== 节点语义 approval_strategy 判断测试（isInitiatorStep）=====

    /** 验证发起人节点 approval_strategy=initiator 时 isInitiatorStep 返回 true。 */
    @Test
    public void isInitiatorStepShouldReturnTrueWhenInitiatorStrategy() throws Exception {
        SecurityPoolAdjustService service = AbsIdentityTestSupport.withIdentity(new SecurityPoolAdjustService());
        FlowNodeBo node = new FlowNodeBo();
        node.setId(1L);
        node.setNodeType("approval");
        NodeApprovalConfigBo config = new NodeApprovalConfigBo();
        config.setNodeId(node.getId());
        config.setApprovalStrategy("initiator");
        Object snapshot = buildSnapshot(Collections.singletonList(node),
                Collections.singletonList(buildEdge(node.getId(), 2L, "submit")),
                Collections.singletonList(config),
                Collections.<Long, List<NodeApprovalHandlerBo>>emptyMap());
        Boolean result = ReflectionTestUtils.invokeMethod(
                service, "isInitiatorStep", snapshot, node, config, null, null);
        assertThat(result).isTrue();
    }

    /** 验证 approval_strategy=preempt 时 isInitiatorStep 返回 false。 */
    @Test
    public void isInitiatorStepShouldReturnFalseWhenNotInitiator() throws Exception {
        SecurityPoolAdjustService service = AbsIdentityTestSupport.withIdentity(new SecurityPoolAdjustService());
        FlowNodeBo node = new FlowNodeBo();
        node.setId(1L);
        node.setNodeType("approval");
        NodeApprovalConfigBo config = new NodeApprovalConfigBo();
        config.setNodeId(node.getId());
        config.setApprovalStrategy("preempt");
        Object snapshot = buildSnapshot(Collections.singletonList(node),
                Collections.singletonList(buildEdge(node.getId(), 2L, "submit")),
                Collections.singletonList(config),
                Collections.<Long, List<NodeApprovalHandlerBo>>emptyMap());
        Boolean result = ReflectionTestUtils.invokeMethod(
                service, "isInitiatorStep", snapshot, node, config, null, null);
        assertThat(result).isFalse();
    }

    /** 构建白名单测试共享数据（remainTermText 对应 date_exists_str）。 */
    private AdjustSharedData buildWhitelistShared(String remainTermText, int yxFlag, int absFlag,
                                                  String issueType, String securityType, int guarantFlag) {
        AdjustSharedData shared = new AdjustSharedData();
        SecurityInfoBo sec = new SecurityInfoBo();
        // 故意给出冲突的总天数，验证白名单年口径只读取 date_exists_str
        sec.setDateExists(new BigDecimal("9999"));
        if (remainTermText != null) {
            sec.setDateExistsStr(remainTermText);
        }
        sec.setYxFlag(yxFlag);
        sec.setAbsFlag(absFlag);
        sec.setIssueType(issueType);
        sec.setSecurityType(securityType);
        sec.setGuarantFlag(guarantFlag);
        shared.setSecurityInfo(sec);
        return shared;
    }

    /** 构建当前在重点观察名单、准备调入信用债大库的校验上下文。 */
    private AdjustCheckContext buildRestrictedInboundContext(SecurityInfoBo securityInfo) {
        InvestmentPoolBo targetPool = new InvestmentPoolBo();
        targetPool.setId(2L);
        targetPool.setPoolType("credit_bond");
        targetPool.setPoolName("信用债大库");
        InvestmentPoolBo restrictedPool = new InvestmentPoolBo();
        restrictedPool.setId(23L);
        restrictedPool.setPoolType("restricted");
        restrictedPool.setPoolName("重点观察名单");
        Map<Long, InvestmentPoolBo> poolMap = new HashMap<>();
        poolMap.put(targetPool.getId(), targetPool);
        poolMap.put(restrictedPool.getId(), restrictedPool);

        AdjustCheckContext ctx = new AdjustCheckContext();
        ctx.setSecurityInfo(securityInfo);
        ctx.setTargetPool(targetPool);
        ctx.setPoolMap(poolMap);
        ctx.setCurrentPoolIds(Collections.singleton(restrictedPool.getId()));
        ctx.setTargetPoolRelations(Collections.singletonMap(
                RelationType.IN_RESTRICT.getCode(), Collections.singletonList(restrictedPool.getId())));
        ctx.setRequestInPoolIds(Collections.<Long>emptySet());
        ctx.setRequestOutPoolIds(Collections.<Long>emptySet());
        ctx.setCategoryType("bond");
        ctx.setSecurityInRestrictedPool(true);
        return ctx;
    }

    // ===== 多市场关联码（itemTag=related）=====

    /** 关联码解析：带后缀、去自身、去重。 */
    @Test
    public void resolveRelatedSecurityCodesShouldSkipSelfAndEmpty() {
        SecurityPoolAdjustService service = AbsIdentityTestSupport.withIdentity(new SecurityPoolAdjustService());
        SecurityInfoBo main = new SecurityInfoBo();
        main.setWindCode("101.IB");
        SecurityMarketService markets = mock(SecurityMarketService.class);
        ReflectionTestUtils.setField(service, "securityMarketService", markets);
        List<SecurityMarketDto> related = new ArrayList<>();
        SecurityMarketDto related0 = new SecurityMarketDto();
        related0.setWindCode("101.SH");
        related.add(related0);
        SecurityMarketDto related1 = new SecurityMarketDto();
        related1.setWindCode("101.SZ");
        related.add(related1);
        when(markets.queryRelatedMarketCodes("101.IB")).thenReturn(related);


        @SuppressWarnings("unchecked")
        List<String> codes = ReflectionTestUtils.invokeMethod(service, "resolveRelatedSecurityCodes", main);
        assertThat(codes).containsExactly("101.SH", "101.SZ");
    }

    /** 校验扩批：主券调入后为关联码生成 related 项；不存在主数据的关联码标记失败。 */
    @Test
    public void expandRelatedMarketCodeItemsShouldAddRelatedRows() {
        SecurityPoolAdjustMapper mapper = mock(SecurityPoolAdjustMapper.class);
        SecurityPoolAdjustService service = AbsIdentityTestSupport.withIdentity(new SecurityPoolAdjustService());
        ReflectionTestUtils.setField(service, "securityPoolAdjustMapper", mapper);
        ReflectionTestUtils.setField(service, "ratingDowngradeChecker", mock(RatingDowngradeChecker.class));

        SecurityInfoBo main = new SecurityInfoBo();
        main.setWindCode("101.IB");
        SecurityMarketService markets = mock(SecurityMarketService.class);
        ReflectionTestUtils.setField(service, "securityMarketService", markets);
        List<SecurityMarketDto> related = new ArrayList<>();
        SecurityMarketDto related0 = new SecurityMarketDto();
        related0.setWindCode("101.SH");
        related.add(related0);
        SecurityMarketDto related1 = new SecurityMarketDto();
        related1.setWindCode("MISSING.SZ");
        related.add(related1);
        when(markets.queryRelatedMarketCodes("101.IB")).thenReturn(related);

        main.setShortName("主券");
        main.setSecurityType("mtn");

        SecurityInfoBo relatedSh = new SecurityInfoBo();
        relatedSh.setWindCode("101.SH");
        relatedSh.setShortName("沪市券");
        relatedSh.setSecurityType("mtn");

        when(mapper.querySecurityBoByCode("101.SH")).thenReturn(relatedSh);
        when(mapper.querySecurityBoByCode("MISSING.SZ")).thenReturn(null);
        when(mapper.querySecurityCurrentPoolIdList("101.SH")).thenReturn(Collections.emptyList());
        when(mapper.querySecurityHasPendingProcess("101.SH")).thenReturn(false);
        when(mapper.querySecurityPendingProcessNodeLabel("101.SH")).thenReturn(null);
        when(mapper.queryPendingManualTargetPoolIdList("101.SH", null)).thenReturn(Collections.emptyList());
        when(mapper.querySecurityInObservePool("101.SH")).thenReturn(false);
        when(mapper.queryIssuerInObservePool("101.SH")).thenReturn(false);
        when(mapper.querySecurityInForbiddenPool("101.SH")).thenReturn(false);
        when(mapper.queryPoolCurrentCount(2L)).thenReturn(0);
        when(mapper.queryCategoryTypeBySecurityType("mtn")).thenReturn("bond");

        InvestmentPoolBo pool = buildPool(2L, 1L, "一级库");
        pool.setPoolType("credit_bond");
        pool.setVarietyCodes("[\"bond\"]");
        pool.setMaxCapacity(null);
        Map<Long, InvestmentPoolBo> poolMap = new HashMap<>();
        poolMap.put(1L, buildPool(1L, null, "信用债大库"));
        poolMap.put(2L, pool);

        AdjustSharedData shared = new AdjustSharedData();
        shared.setSecurityInfo(main);
        shared.setPoolMap(poolMap);
        shared.setCurrentPoolIds(Collections.emptySet());
        shared.setPoolRelationMap(Collections.emptyMap());
        shared.setPendingPoolGroupIds(Collections.emptySet());
        shared.setRequestInPoolIds(Collections.singleton(2L));
        shared.setRequestOutPoolIds(Collections.emptySet());

        AdjustCheckDto.CheckResultItem manual = new AdjustCheckDto.CheckResultItem();
        manual.setTargetPoolId(2L);
        manual.setPoolName("信用债大库/一级库");
        manual.setPoolType("credit_bond");
        manual.setAdjustMode("调入");
        manual.setItemTag("manual");
        manual.setAdjustGroupKey("manual_2_调入");
        manual.setCanAdjust(true);
        manual.setFailReasons(new ArrayList<>());
        List<AdjustCheckDto.CheckResultItem> resultItems = new ArrayList<>();
        resultItems.add(manual);

        AdjustCheckReq req = new AdjustCheckReq();
        req.setSecurityCode("101.IB");
        req.setItems(Collections.singletonList(new AdjustCheckReq.CheckItem()));

        ReflectionTestUtils.invokeMethod(service, "expandRelatedMarketCodeItems", req, shared, resultItems);

        assertThat(resultItems).hasSize(3);
        assertThat(resultItems.get(0).getSecurityCode()).isEqualTo("101.IB");
        assertThat(resultItems.get(0).getItemTag()).isEqualTo("manual");

        AdjustCheckDto.CheckResultItem relatedOk = resultItems.get(1);
        assertThat(relatedOk.getItemTag()).isEqualTo("related");
        assertThat(relatedOk.getSecurityCode()).isEqualTo("101.SH");
        assertThat(relatedOk.getSecurityShortName()).isEqualTo("沪市券");
        assertThat(relatedOk.getSourceSecurityCode()).isEqualTo("101.IB");
        assertThat(relatedOk.getAdjustGroupKey()).isEqualTo("manual_2_调入");
        assertThat(relatedOk.getTargetPoolId()).isEqualTo(2L);
        assertThat(relatedOk.getAdjustMode()).isEqualTo("调入");
        // 存在主数据的关联码会走完整校验；此处只断言已生成独立 related 项
        assertThat(relatedOk.getFailReasons()).isNotNull();

        AdjustCheckDto.CheckResultItem relatedMissing = resultItems.get(2);
        assertThat(relatedMissing.getSecurityCode()).isEqualTo("MISSING.SZ");
        assertThat(relatedMissing.isCanAdjust()).isFalse();
        assertThat(relatedMissing.getFailReasons().get(0)).contains("在系统中不存在");
    }

    /** 新发起调库直接读取主档和期限，证券分析仍按同发行人回填 */
    @Test
    public void queryNewAdjustmentDetailShouldUseMasterAndDefaultLatestIssuerAnalysis() {
        SecurityPoolAdjustMapper mapper = mock(SecurityPoolAdjustMapper.class);
        SecurityMarketService marketService = mock(SecurityMarketService.class);
        SecurityPoolAdjustService service = AbsIdentityTestSupport.withIdentity(new SecurityPoolAdjustService());
        ReflectionTestUtils.setField(service, "securityPoolAdjustMapper", mapper);
        ReflectionTestUtils.setField(service, "securityMarketService", marketService);

        SecurityInfoDetailDto master = new SecurityInfoDetailDto();
        master.setWindCode("BOND1.IB");
        master.setSecurityType("bond");
        master.setIssuerCode("C10001");
        master.setMaturityDate("20991231");
        master.setCouponRate("3.2");
        master.setDateExistsStr("2年");
        when(mapper.querySecurityDetail("BOND1.IB")).thenReturn(master);
        when(mapper.queryLatestAnalysisByIssuerWithinDays("BOND1.IB", 180))
                .thenReturn("同发行人最新证券分析内容");

        SecurityPoolAdjustReq req = new SecurityPoolAdjustReq();
        req.setSecurityCode("BOND1.IB");
        req.setNewAdjustment(true);

        SecurityInfoDetailDto detail = service.querySecurityDetail(req);

        assertThat(detail.getCouponRate()).isEqualTo("3.2");
        assertThat(detail.getDateExistsStr()).isEqualTo("2年");
        assertThat(detail.getIssuerAnalysis()).isEqualTo("同发行人最新证券分析内容");
        verify(mapper, never()).queryLatestSecuritySnapshotDetailByWindCode("BOND1.IB");
        verify(mapper).queryLatestAnalysisByIssuerWithinDays("BOND1.IB", 180);
    }

    /** 有本笔快照时严格取快照期限（空也留白），缺少本笔快照时取主档期限 */
    @Test
    public void queryHistoryDetailShouldUseSnapshotTermOrMasterWhenNoSnapshot() {
        SecurityPoolAdjustMapper mapper = mock(SecurityPoolAdjustMapper.class);
        SecurityPoolAdjustService service = AbsIdentityTestSupport.withIdentity(new SecurityPoolAdjustService());
        ReflectionTestUtils.setField(service, "securityPoolAdjustMapper", mapper);
        ReflectionTestUtils.setField(service, "securityMarketService", mock(SecurityMarketService.class));

        SecurityInfoDetailDto master = new SecurityInfoDetailDto();
        master.setWindCode("BOND1.IB");
        master.setSecurityType("bond");
        master.setFullName("当前主档名称");
        master.setCouponRate("3.2");
        master.setDateExistsStr("2年");
        master.setDelistDate("20261206");
        SecurityInfoDetailDto snapshot = new SecurityInfoDetailDto();
        snapshot.setCouponRate("3.8");
        snapshot.setDateExistsStr("5年");
        when(mapper.querySecurityDetail("BOND1.IB")).thenReturn(master);
        when(mapper.queryLatestSecuritySnapshotDetailByWindCode("BOND1.IB")).thenReturn(snapshot);

        SecurityPoolAdjustReq req = new SecurityPoolAdjustReq();
        req.setSecurityCode("BOND1.IB");
        req.setAdjustLogId(123L);

        // 1. 缺少本笔快照时，其他可编辑字段可用最近快照补充，证券期限取主档
        SecurityInfoDetailDto detail = service.querySecurityDetail(req);
        assertThat(detail.getFullName()).isEqualTo("当前主档名称");
        assertThat(detail.getCouponRate()).isEqualTo("3.8");
        assertThat(detail.getDateExistsStr()).isEqualTo("2年");
        verify(mapper).querySecuritySnapshotDetailByAdjustLogId(123L, "BOND1.IB");

        // 2. 存在本笔快照时，严格取本笔快照的期限（快照为空则留白，不回退主档）
        when(mapper.querySecuritySnapshotDetailByAdjustLogId(123L, "BOND1.IB")).thenReturn(snapshot);
        assertThat(service.querySecurityDetail(req).getDateExistsStr()).isEqualTo("5年");

        snapshot.setDateExistsStr(null);
        assertThat(service.querySecurityDetail(req).getDateExistsStr()).isNull();

        // 3. 无 adjustLogId 时无本笔快照，证券期限直接取主档
        req.setAdjustLogId(null);
        assertThat(service.querySecurityDetail(req).getDateExistsStr()).isEqualTo("2年");
    }

    /** 自选权益人列表查询采用两段式补全内外评，空列表不查评级，返回结果写入候选缓存 */
    @Test
    public void querySelfSelectedRightsHolderListShouldEnrichRatingsAndRememberCache() {
        SecurityPoolAdjustMapper mapper = mock(SecurityPoolAdjustMapper.class);
        SecurityPoolAdjustService service = new SecurityPoolAdjustService();
        AbsIdentityService identityService = new AbsIdentityService();
        ReflectionTestUtils.setField(service, "securityPoolAdjustMapper", mapper);
        ReflectionTestUtils.setField(service, "absIdentityService", identityService);

        SelfSelectedRightsHolderDto c1 = new SelfSelectedRightsHolderDto();
        c1.setCompanyCode("C10001");
        c1.setCompanyName("公司简介名1");
        SelfSelectedRightsHolderDto c1DupLower = new SelfSelectedRightsHolderDto();
        c1DupLower.setCompanyCode("c10001");
        c1DupLower.setCompanyName("重复小写编码");
        SelfSelectedRightsHolderDto c2 = new SelfSelectedRightsHolderDto();
        c2.setCompanyCode("C10002");
        c2.setCompanyName("无内评公司2");
        when(mapper.querySelfSelectedRightsHolderList("C100", "公司")).thenReturn(Arrays.asList(c1, c1DupLower, c2));

        SelfSelectedRightsHolderDto grade1 = new SelfSelectedRightsHolderDto();
        grade1.setCompanyCode("c10001");
        grade1.setCompanyName("内评覆盖名1");
        grade1.setInnerRating("2+");
        Date ratingTime = new Date();
        grade1.setRatingTime(ratingTime);
        when(mapper.querySelfSelectedInnerGradeList(Arrays.asList("C10001", "C10002")))
                .thenReturn(Collections.singletonList(grade1));

        SelfSelectedRightsHolderDto outer1 = new SelfSelectedRightsHolderDto();
        outer1.setCompanyCode("c10001");
        outer1.setRatingBondissuer("AAA");
        outer1.setRatingBondissuerAgency("R1");
        when(mapper.querySelfSelectedOuterRatingList(Arrays.asList("C10001", "C10002")))
                .thenReturn(Collections.singletonList(outer1));

        SelfSelectedRightsHolderReq req = new SelfSelectedRightsHolderReq();
        req.setCompanyCode("C100");
        req.setCompanyName("公司");
        List<SelfSelectedRightsHolderDto> result = service.querySelfSelectedRightsHolderList(req);

        assertThat(result).hasSize(2);
        assertThat(result.get(0).getCompanyCode()).isEqualTo("C10001");
        assertThat(result.get(0).getCompanyName()).isEqualTo("内评覆盖名1");
        assertThat(result.get(0).getInnerRating()).isEqualTo("2+");
        assertThat(result.get(0).getRatingTime()).isEqualTo(ratingTime);
        assertThat(result.get(0).getRatingBondissuer()).isEqualTo("AAA");
        assertThat(result.get(0).getRatingBondissuerAgency()).isEqualTo("R1");
        assertThat(result.get(1).getCompanyName()).isEqualTo("无内评公司2");
        assertThat(result.get(1).getInnerRating()).isNull();
        assertThat(result.get(1).getRatingBondissuer()).isNull();
        assertThat(identityService.findSelf("C10001").getInnerRating()).isEqualTo("2+");
        assertThat(identityService.findSelf("C10002").getCompanyName()).isEqualTo("无内评公司2");

        // 空命中结果直接返回空列表，不再发起内外评批量查询
        when(mapper.querySelfSelectedRightsHolderList("EMPTY", null)).thenReturn(Collections.emptyList());
        SelfSelectedRightsHolderReq emptyReq = new SelfSelectedRightsHolderReq();
        emptyReq.setCompanyCode("EMPTY");
        assertThat(service.querySelfSelectedRightsHolderList(emptyReq)).isEmpty();
        verify(mapper, times(1)).querySelfSelectedInnerGradeList(anyList());
        verify(mapper, times(1)).querySelfSelectedOuterRatingList(anyList());
    }
}
