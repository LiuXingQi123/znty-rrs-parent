package com.znty.rrs.service;

import com.znty.rrs.common.constants.BusinessSwitches;
import com.znty.rrs.entity.bo.CreditBondInnerRatingGradeBo;
import com.znty.rrs.entity.bo.CreditBondTermBucketBo;
import com.znty.rrs.entity.bo.InvestmentPoolBo;
import com.znty.rrs.entity.bo.IpAdjustLogBo;
import com.znty.rrs.entity.bo.IpGradeRuleAlertBo;
import com.znty.rrs.entity.bo.SecurityInfoBo;
import com.znty.rrs.entity.graderulealert.GradeRuleAlertScanDto;
import com.znty.rrs.entity.graderulealert.GradeRuleAlertReq;
import com.znty.rrs.entity.securitypooladjust.RelatedRatingCompanyDto;
import com.znty.rrs.entity.securitypooladjust.SecurityInfoDetailDto;
import com.znty.rrs.exception.BizException;
import com.znty.rrs.mapper.AbsIdentityMapper;
import com.znty.rrs.mapper.CreditBondGradeRuleMapper;
import com.znty.rrs.mapper.GradeRuleAlertMapper;
import com.znty.rrs.mapper.InvestmentPoolMapper;
import com.znty.rrs.mapper.SecurityPoolAdjustMapper;
import com.znty.rrs.schedule.ScheduledTaskResult;
import org.junit.Before;
import org.junit.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.BeanUtils;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.HashSet;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 验证分级规则扫描的评级来源口径（ABS 用主档发行人内评、担保债用快照担保人最新内评），以及旧待办的处理边界 */
public class GradeRuleAlertServiceTest {

    /** 证券与快照查询组件 */
    private SecurityPoolAdjustMapper securityMapper;
    /** 矩阵查询组件 */
    private CreditBondGradeRuleMapper gradeMapper;
    /** 提醒读写组件 */
    private GradeRuleAlertMapper alertMapper;
    /** Excel 入池保护查询 */
    private ExcelPoolExclusionService excelPoolExclusionService;
    /** ABS 主体提醒与状态组件 */
    private AbsIdentityMapper absIdentityMapper;
    /** 投资池查询组件 */
    private InvestmentPoolMapper poolMapper;
    /** 复用的证券池校验服务 */
    private SecurityPoolAdjustService securityService;
    /** ABS 主体联动依据摘要 */
    private AbsCompanySyncService absCompanySyncService;
    /** 本次扫描任务 */
    private GradeRuleAlertService alertService;
    /** 模拟主档，查询时返回副本，避免一次校验修改后污染后续记录 */
    private SecurityInfoBo master;
    /** 当前入库记录实际采用的主体快照 */
    private SecurityInfoDetailDto snapshot;

    /** 准备真实业务服务和隔离的主档、快照、评分及矩阵查询 */
    @Before
    public void setUp() {
        securityMapper = mock(SecurityPoolAdjustMapper.class);
        gradeMapper = mock(CreditBondGradeRuleMapper.class);
        alertMapper = mock(GradeRuleAlertMapper.class);
        excelPoolExclusionService = mock(ExcelPoolExclusionService.class);
        absIdentityMapper = mock(AbsIdentityMapper.class);
        poolMapper = mock(InvestmentPoolMapper.class);
        absCompanySyncService = mock(AbsCompanySyncService.class);
        securityService = AbsIdentityTestSupport.withIdentity(new SecurityPoolAdjustService());
        ReflectionTestUtils.setField(securityService, "securityPoolAdjustMapper", securityMapper);
        ReflectionTestUtils.setField(securityService, "creditBondGradeRuleMapper", gradeMapper);
        ReflectionTestUtils.setField(securityService, "investmentPoolMapper", poolMapper);
        alertService = new GradeRuleAlertService();
        ReflectionTestUtils.setField(alertService, "gradeRuleAlertMapper", alertMapper);
        ReflectionTestUtils.setField(alertService, "excelPoolExclusionService", excelPoolExclusionService);
        ReflectionTestUtils.setField(alertService, "securityPoolAdjustService", securityService);
        ReflectionTestUtils.setField(alertService, "securityPoolAdjustMapper", securityMapper);
        ReflectionTestUtils.setField(alertService, "absIdentityMapper", absIdentityMapper);
        ReflectionTestUtils.setField(alertService, "absCompanySyncService", absCompanySyncService);
        ReflectionTestUtils.setField(alertService, "investmentPoolMapper", poolMapper);

        master = new SecurityInfoBo();
        master.setWindCode("TEST_ABS.SH");
        master.setAbsFlag(1);
        master.setInnerIssuerRating("3");
        master.setDateExistsStr("6个月");
        when(securityMapper.querySecurityBoByCode("TEST_ABS.SH")).thenAnswer(invocation -> {
            SecurityInfoBo copy = new SecurityInfoBo();
            BeanUtils.copyProperties(master, copy);
            return copy;
        });
        when(securityMapper.querySecurityCurrentPoolIdList("TEST_ABS.SH"))
                .thenReturn(Arrays.asList(2L, 3L));
        snapshot = new SecurityInfoDetailDto();
        snapshot.setGuarantorId("SELECTED_A");
        snapshot.setGuarantor("入库自选权益人");
        snapshot.setInnerGuarantorRating("4");
        when(securityMapper.querySecuritySnapshotDetailByAdjustLogId(101L, "TEST_ABS.SH"))
                .thenReturn(snapshot);
        // 快照主体最新评分为 1，仅担保债场景使用；ABS 一律读主档发行人内评
        when(securityMapper.queryLatestRatingCompanyByCode("SELECTED_A")).thenReturn(rating("1"));
        when(poolMapper.queryPoolList()).thenReturn(Arrays.asList(pool(2L, 1), pool(3L, 2)));
        CreditBondTermBucketBo bucket = new CreditBondTermBucketBo();
        bucket.setBucketCode("LE_1");
        bucket.setMinTermYear(BigDecimal.ZERO);
        bucket.setMinInclusive(1);
        bucket.setMaxTermYear(BigDecimal.ONE);
        bucket.setMaxInclusive(1);
        when(gradeMapper.queryEnabledTermBucketList()).thenReturn(Collections.singletonList(bucket));
        for (String code : Arrays.asList("1", "2", "3")) {
            when(gradeMapper.queryAllowedPoolIdsByGradeAndBucket(code, "LE_1"))
                    .thenReturn(Collections.singletonList(2L));
        }
        List<CreditBondInnerRatingGradeBo> grades = new ArrayList<>();
        for (int i = 1; i <= 4; i++) {
            CreditBondInnerRatingGradeBo grade = new CreditBondInnerRatingGradeBo();
            grade.setGradeCode(String.valueOf(i));
            grade.setSortNo(i);
            grades.add(grade);
        }
        when(gradeMapper.queryEnabledRatingGradeList()).thenReturn(grades);
    }

    /** 定时扫描与人工调库共用开关，关闭时提醒强担保债的重点观察名单限制 */
    @Test
    public void taskShouldFollowStrongGuaranteeSwitch() {
        master.setAbsFlag(0);
        master.setGuarantFlag(1);
        when(securityMapper.querySecurityInRestrictedPool("TEST_ABS.SH")).thenReturn(true);
        when(poolMapper.queryPoolList()).thenReturn(Arrays.asList(pool(2L, 1), pool(3L, 2), pool(6L, 5)));
        when(alertMapper.queryGradedBondInPoolList()).thenReturn(Collections.singletonList(scan(2L, 101L)));

        ScheduledTaskResult result = alertService.execute();
        if (BusinessSwitches.STRONG_GUARANTEE_ENABLED) {
            assertThat(result.getMessage()).contains("本轮命中 0 条");
            verify(alertMapper, never()).addAlert(any(IpGradeRuleAlertBo.class));
        } else {
            assertThat(result.getMessage()).contains("本轮命中 1 条");
            ArgumentCaptor<IpGradeRuleAlertBo> captor = ArgumentCaptor.forClass(IpGradeRuleAlertBo.class);
            verify(alertMapper).addAlert(captor.capture());
            assertThat(captor.getValue().getFailReason()).contains("只能调入五级库或调出");
        }
    }

    /** ABS 直接取主档发行人内评，不读入库快照，也不再查一遍最新内评 */
    @Test
    public void absShouldUseMasterIssuerRating() {
        master.setIssuerCode("ABS_ISSUER");
        master.setInnerIssuerRating("1");
        assertThat(securityService.evaluateGradedInboundForPool("TEST_ABS.SH", 2L, 101L)).isNull();
        verify(gradeMapper).queryAllowedPoolIdsByGradeAndBucket("1", "LE_1");
        verify(securityMapper, never()).querySecuritySnapshotDetailByAdjustLogId(anyLong(), anyString());
        verify(securityMapper, never()).queryLatestRatingCompanyByCode(anyString());
        verify(securityMapper, never()).queryRelatedRatingCompanyList(anyString());
        verify(securityMapper, never()).querySelfSelectedRightsHolderByCode(anyString());
    }

    /** ABS 主档担保人字段残留评分时不影响矩阵取值 */
    @Test
    public void absShouldIgnoreStaleGuarantorField() {
        master.setInnerIssuerRating("1");
        master.setInnerGuarantorRating("4");
        assertThat(securityService.evaluateGradedInboundForPool("TEST_ABS.SH", 2L, 101L)).isNull();
        verify(gradeMapper).queryAllowedPoolIdsByGradeAndBucket("1", "LE_1");
        verify(gradeMapper, never()).queryAllowedPoolIdsByGradeAndBucket("4", "LE_1");
    }

    /** ABS 评级下调后仍要提醒，取的是主档发行人当前内评 */
    @Test
    public void absShouldAlertWhenIssuerRatingDowngrades() {
        master.setInnerIssuerRating("2");
        assertThat(securityService.evaluateGradedInboundForPool("TEST_ABS.SH", 2L, 101L))
                .contains("特殊债调整后的允许范围", "仅 2 级及更差");
    }

    /** ABS 主档发行人内评缺失或空白时都按无内评分提醒，不回退快照或担保人字段 */
    @Test
    public void absShouldAlertWhenIssuerRatingMissing() {
        master.setIssuerCode("ABS_ISSUER");
        master.setInnerGuarantorRating("1");
        master.setInnerIssuerRating(null);
        assertThat(securityService.evaluateGradedInboundForPool("TEST_ABS.SH", 2L, 101L))
                .contains("所选权益人无内评分", "ABS_ISSUER");
        master.setInnerIssuerRating(" ");
        assertThat(securityService.evaluateGradedInboundForPool("TEST_ABS.SH", 2L, 101L))
                .contains("所选权益人无内评分", "ABS_ISSUER");
        verify(gradeMapper, never()).queryAllowedPoolIdsByGradeAndBucket(anyString(), anyString());
        verify(securityMapper, never()).querySecuritySnapshotDetailByAdjustLogId(anyLong(), anyString());
    }

    /** 评级主体代码缺失时，定时任务直接生成并保存业务提示 */
    @Test
    public void taskShouldStoreBusinessReasonWhenAbsRatingCompanyIsMissing() {
        master.setInnerIssuerRating(null);
        for (String companyCode : Arrays.asList(null, "", " ")) {
            master.setIssuerCode(companyCode);
            assertThat(securityService.evaluateGradedInboundForPool("TEST_ABS.SH", 2L, 101L))
                    .isEqualTo("缺少入库评级主体代码，无法核实权益人内评");
        }
        when(alertMapper.queryGradedBondInPoolList()).thenReturn(Collections.singletonList(scan(2L, 101L)));

        alertService.execute();

        ArgumentCaptor<IpGradeRuleAlertBo> captor = ArgumentCaptor.forClass(IpGradeRuleAlertBo.class);
        verify(alertMapper).addAlert(captor.capture());
        assertThat(captor.getValue().getFailReason()).isEqualTo("缺少入库评级主体代码，无法核实权益人内评");
    }

    /** ABS 不再依赖来源日志与入库快照，历史缺失也不会中止整轮扫描 */
    @Test
    public void absShouldNotNeedEntryLogOrSnapshot() {
        master.setInnerIssuerRating("1");
        assertThat(securityService.evaluateGradedInboundForPool("TEST_ABS.SH", 2L, null)).isNull();
        assertThat(securityService.evaluateGradedInboundForPool("TEST_ABS.SH", 2L, 999L)).isNull();
        verify(securityMapper, never()).querySecuritySnapshotDetailByAdjustLogId(anyLong(), anyString());
    }

    /** 担保债同一只券在不同池沿用各自入库快照选定的担保人 */
    @Test
    public void guaranteedBondShouldUseSnapshotOfEachPoolEntry() {
        master.setAbsFlag(0);
        master.setGuarantFlag(1);
        SecurityInfoDetailDto other = new SecurityInfoDetailDto();
        other.setGuarantorId("SELECTED_B");
        when(securityMapper.querySecuritySnapshotDetailByAdjustLogId(102L, "TEST_ABS.SH")).thenReturn(other);
        when(securityMapper.queryLatestRatingCompanyByCode("SELECTED_B")).thenReturn(rating("2"));
        assertThat(securityService.evaluateGradedInboundForPool("TEST_ABS.SH", 2L, 101L)).isNull();
        assertThat(securityService.evaluateGradedInboundForPool("TEST_ABS.SH", 3L, 102L)).isNull();
        verify(securityMapper).queryLatestRatingCompanyByCode("SELECTED_A");
        verify(securityMapper).queryLatestRatingCompanyByCode("SELECTED_B");
    }

    /** 担保债担保人评级下调后仍要提醒，不能一直使用快照旧评分 */
    @Test
    public void guaranteedBondShouldAlertWhenGuarantorRatingDowngrades() {
        master.setAbsFlag(0);
        master.setGuarantFlag(1);
        snapshot.setInnerGuarantorRating("1");
        when(securityMapper.queryLatestRatingCompanyByCode("SELECTED_A")).thenReturn(rating("2"));
        // 担保人降到 2 档后矩阵最好池为二级库，一级库不再允许
        when(gradeMapper.queryAllowedPoolIdsByGradeAndBucket("2", "LE_1"))
                .thenReturn(Collections.singletonList(3L));
        assertThat(securityService.evaluateGradedInboundForPool("TEST_ABS.SH", 2L, 101L))
                .contains("特殊债调整后的允许范围", "仅 2 级及更差");
    }

    /** 担保债缺少来源日志时明确报出证券和池，不猜选担保人 */
    @Test
    public void guaranteedBondShouldRejectMissingEntryLog() {
        master.setAbsFlag(0);
        master.setGuarantFlag(1);
        assertThatThrownBy(() -> securityService.evaluateGradedInboundForPool("TEST_ABS.SH", 2L, null))
                .isInstanceOf(BizException.class)
                .hasMessage("证券[TEST_ABS.SH]当前池[2]缺少来源入库日志，无法确定评级主体");
    }

    /** 担保债缺少精确入库快照时不读取其他调库记录代替 */
    @Test
    public void guaranteedBondShouldRejectMissingExactEntrySnapshot() {
        master.setAbsFlag(0);
        master.setGuarantFlag(1);
        assertThatThrownBy(() -> securityService.evaluateGradedInboundForPool("TEST_ABS.SH", 2L, 999L))
                .isInstanceOf(BizException.class).hasMessageContaining("入库日志[999]")
                .hasMessageContaining("缺少入库证券快照");
        verify(securityMapper, never()).queryLatestSecuritySnapshotDetailByWindCode(anyString());
    }

    /** 担保债快照缺少担保人代码时不能按名称推断 */
    @Test
    public void guaranteedBondShouldRejectMissingGuarantorCode() {
        master.setAbsFlag(0);
        master.setGuarantFlag(1);
        snapshot.setGuarantorId(" ");
        assertThatThrownBy(() -> securityService.evaluateGradedInboundForPool("TEST_ABS.SH", 2L, 101L))
                .isInstanceOf(BizException.class).hasMessageContaining("入库日志[101]")
                .hasMessageContaining("缺少实际评级主体代码");
    }

    /** 非 ABS 担保债仍取发行主体与实际担保人最新内评的较优值 */
    @Test
    public void guaranteedBondShouldUseLatestSelectedGuarantor() {
        master.setAbsFlag(0);
        master.setGuarantFlag(1);
        master.setInnerGuarantorRating("1");
        when(securityMapper.queryLatestRatingCompanyByCode("SELECTED_A")).thenReturn(rating("2"));
        assertThat(securityService.evaluateGradedInboundForPool("TEST_ABS.SH", 2L, 101L)).isNull();
        verify(gradeMapper).queryAllowedPoolIdsByGradeAndBucket("2", "LE_1");
    }

    /** 担保人暂未评级时仍遵循人工规则，使用发行主体评分查矩阵 */
    @Test
    public void guaranteedBondWithoutGuarantorRatingShouldKeepIssuerRule() {
        master.setAbsFlag(0);
        master.setGuarantFlag(1);
        when(securityMapper.queryLatestRatingCompanyByCode("SELECTED_A")).thenReturn(null);
        assertThat(securityService.evaluateGradedInboundForPool("TEST_ABS.SH", 2L, 101L)).isNull();
        verify(gradeMapper).queryAllowedPoolIdsByGradeAndBucket("3", "LE_1");
    }

    /** 普通非担保债不增加快照依赖，保持原主体评分口径 */
    @Test
    public void ordinaryBondShouldKeepOriginalRatingSource() {
        master.setAbsFlag(0);
        master.setGuarantFlag(0);
        assertThat(securityService.evaluateGradedInboundForPool("TEST_ABS.SH", 2L, null)).isNull();
        verify(securityMapper, never()).querySecuritySnapshotDetailByAdjustLogId(anyLong(), anyString());
        verify(securityMapper, never()).queryLatestRatingCompanyByCode(anyString());
        verify(gradeMapper).queryAllowedPoolIdsByGradeAndBucket("3", "LE_1");
    }

    /** 不适用信用债分级库的品种保留原失败原因，不先因缺少快照而阻断 */
    @Test
    public void excludedBondShouldKeepOriginalFailure() {
        master.setAbsFlag(0);
        master.setGuarantFlag(1);
        master.setSecurityType("convertible_bond");
        assertThat(securityService.evaluateGradedInboundForPool("TEST_ABS.SH", 2L, null))
                .contains("不适用信用债分级库");
    }

    /** 原误报已合规时不再刷新待办，由原有本轮失效逻辑关闭旧提醒 */
    @Test
    public void taskShouldExpireOldFalseAlertWhenRatingAllows() {
        master.setInnerIssuerRating("1");
        when(alertMapper.queryGradedBondInPoolList()).thenReturn(Collections.singletonList(scan(2L, 101L)));
        when(alertMapper.editStaleOpenAlertInvalid(anyString())).thenReturn(1);
        ScheduledTaskResult result = alertService.execute();
        assertThat(result.isSuccess()).isTrue();
        assertThat(result.getMessage()).contains("本轮命中 0 条", "本轮失效 1 条");
        verify(gradeMapper).queryAllowedPoolIdsByGradeAndBucket("1", "LE_1");
        verify(alertMapper, never()).addAlert(any(IpGradeRuleAlertBo.class));
        verify(alertMapper).editStaleOpenAlertInvalid(anyString());
    }

    /** Excel 入池和主体跟随记录跳过复核，同券其他池仍复核，旧待办继续走失效处理 */
    @Test
    public void taskShouldSkipExcelProtectedPoolRecords() {
        master.setAbsFlag(0);
        master.setGuarantFlag(1);
        GradeRuleAlertScanDto excelEntry = scan(2L, null);
        excelEntry.setPoolStatusId(11L);
        GradeRuleAlertScanDto excelFollow = scan(2L, null);
        excelFollow.setPoolStatusId(12L);
        GradeRuleAlertScanDto manualEntry = scan(3L, 101L);
        manualEntry.setPoolStatusId(13L);
        when(alertMapper.queryGradedBondInPoolList()).thenReturn(Arrays.asList(excelEntry, excelFollow, manualEntry));
        when(excelPoolExclusionService.loadProtectedStatusIds(new HashSet<>(Arrays.asList(2L, 3L)), true))
                .thenReturn(new HashSet<>(Arrays.asList(11L, 12L)));
        when(gradeMapper.queryAllowedPoolIdsByGradeAndBucket("1", "LE_1")).thenReturn(Collections.emptyList());
        when(alertMapper.editStaleOpenAlertInvalid(anyString())).thenReturn(1);

        ScheduledTaskResult result = alertService.execute();

        assertThat(result.getMessage()).contains("本轮命中 1 条", "本轮失效 1 条");
        assertThat(result.getDetailLog()).contains("排除 Excel 入池保护记录 2 条");
        verify(securityMapper).querySecuritySnapshotDetailByAdjustLogId(101L, "TEST_ABS.SH");
        ArgumentCaptor<IpGradeRuleAlertBo> captor = ArgumentCaptor.forClass(IpGradeRuleAlertBo.class);
        verify(alertMapper).addAlert(captor.capture());
        assertThat(captor.getValue().getCurrentPoolId()).isEqualTo(3L);
        verify(alertMapper).editStaleOpenAlertInvalid(anyString());
    }

    /** 主档发行人内评确实缺失时生成可定位主体的待办，不改变池状态 */
    @Test
    public void taskShouldCreateAlertForActualMissingRating() {
        master.setIssuerCode("SELECTED_A");
        master.setInnerIssuerRating(null);
        when(alertMapper.queryGradedBondInPoolList()).thenReturn(Collections.singletonList(scan(2L, 101L)));
        ScheduledTaskResult result = alertService.execute();
        assertThat(result.getMessage()).contains("本轮命中 1 条");
        ArgumentCaptor<IpGradeRuleAlertBo> captor = ArgumentCaptor.forClass(IpGradeRuleAlertBo.class);
        verify(alertMapper).addAlert(captor.capture());
        assertThat(captor.getValue().getFailReason()).contains("SELECTED_A");
        assertThat(captor.getValue().getAlertStatus()).isEqualTo("00");
    }

    /** 重点观察名单债券的五级库满足完整规则时，提醒保留五级库或出库 */
    @Test
    public void taskShouldMentionLevelFiveWhenLevelFiveIsAllowed() {
        prepareRestrictedGuaranteedBond(true);
        when(alertMapper.queryGradedBondInPoolList()).thenReturn(Collections.singletonList(scan(3L, 101L)));

        alertService.execute();

        ArgumentCaptor<IpGradeRuleAlertBo> captor = ArgumentCaptor.forClass(IpGradeRuleAlertBo.class);
        verify(alertMapper).addAlert(captor.capture());
        assertThat(captor.getValue().getFailReason())
                .isEqualTo("重点观察名单已在库债券只能调入五级库或调出");
    }

    /** 重点观察名单债券的五级库不满足完整规则时，提醒只允许出库 */
    @Test
    public void taskShouldMentionOutboundOnlyWhenLevelFiveIsNotAllowed() {
        prepareRestrictedGuaranteedBond(false);
        when(alertMapper.queryGradedBondInPoolList()).thenReturn(Collections.singletonList(scan(3L, 101L)));

        alertService.execute();

        ArgumentCaptor<IpGradeRuleAlertBo> captor = ArgumentCaptor.forClass(IpGradeRuleAlertBo.class);
        verify(alertMapper).addAlert(captor.capture());
        assertThat(captor.getValue().getFailReason())
                .isEqualTo("重点观察名单已在库债券只能调出");
    }

    /** 担保债快照缺失时记录提示并跳过该条，保留已有待处理待办并继续复核其余记录 */
    @Test
    public void taskShouldSkipEntryWithMissingSnapshotAndContinue() {
        master.setAbsFlag(0);
        master.setGuarantFlag(1);
        when(securityMapper.queryLatestRatingCompanyByCode("SELECTED_A")).thenReturn(rating("2"));
        when(gradeMapper.queryAllowedPoolIdsByGradeAndBucket("2", "LE_1"))
                .thenReturn(Collections.singletonList(3L));
        IpGradeRuleAlertBo existingOpen = new IpGradeRuleAlertBo();
        existingOpen.setId(88L);
        existingOpen.setAlertStatus("00");
        when(alertMapper.queryOpenAlert("TEST_ABS.SH", 2L)).thenReturn(existingOpen);
        when(alertMapper.queryGradedBondInPoolList()).thenReturn(Arrays.asList(scan(2L, 999L), scan(2L, 101L)));

        ScheduledTaskResult result = alertService.execute();

        assertThat(result.isSuccess()).isTrue();
        assertThat(result.getMessage()).contains("本轮命中 1 条", "跳过异常数据 1 条");
        assertThat(result.getDetailLog()).contains("跳过异常数据", "入库日志[999]", "缺少入库证券快照");
        verify(alertMapper, times(2)).editAlertScan(any(IpGradeRuleAlertBo.class));
        assertThat(existingOpen.getLastScanTime()).isNotNull();
        verify(alertMapper).editStaleOpenAlertInvalid(anyString());
    }

    /** 同一依据已标记已处理时，下一轮扫描不再新增待办 */
    @Test
    public void taskShouldSkipAlertWhenSameBasisAlreadyProcessed() {
        master.setIssuerCode("SELECTED_A");
        master.setInnerIssuerRating(null);
        when(alertMapper.queryGradedBondInPoolList()).thenReturn(Collections.singletonList(scan(2L, 101L)));
        alertService.execute();
        ArgumentCaptor<IpGradeRuleAlertBo> captor = ArgumentCaptor.forClass(IpGradeRuleAlertBo.class);
        verify(alertMapper).addAlert(captor.capture());
        assertThat(captor.getValue().getContextKey()).isNotBlank();
        IpGradeRuleAlertBo processed = new IpGradeRuleAlertBo();
        processed.setAlertStatus("20");
        processed.setContextKey(captor.getValue().getContextKey());
        when(alertMapper.queryLatestGradeAlert("TEST_ABS.SH", 2L)).thenReturn(processed);

        ScheduledTaskResult result = alertService.execute();

        assertThat(result.getMessage()).contains("沿用已处理 1 条");
        verify(alertMapper, times(1)).addAlert(any(IpGradeRuleAlertBo.class));
    }

    /** 依据变化后仍要提醒，不能因为同券同池处理过就永久屏蔽 */
    @Test
    public void taskShouldAlertAgainWhenBasisChanged() {
        IpGradeRuleAlertBo processed = new IpGradeRuleAlertBo();
        processed.setAlertStatus("20");
        processed.setContextKey(GradeRuleAlertService.buildGradeContextKey("TEST_ABS.SH", 2L, 1, "旧原因"));
        when(alertMapper.queryLatestGradeAlert("TEST_ABS.SH", 2L)).thenReturn(processed);
        when(alertMapper.queryGradedBondInPoolList()).thenReturn(Collections.singletonList(scan(2L, 101L)));
        master.setInnerIssuerRating(null);

        ScheduledTaskResult result = alertService.execute();

        assertThat(result.getMessage()).contains("本轮命中 1 条", "沿用已处理 0 条");
        verify(alertMapper).addAlert(any(IpGradeRuleAlertBo.class));
    }

    /** 标记已处理时把当前依据摘要写回待办，供下一轮扫描沿用 */
    @Test
    public void processedAlertShouldBindCurrentBasis() {
        IpGradeRuleAlertBo alert = new IpGradeRuleAlertBo();
        alert.setId(5L);
        alert.setSecurityCode("BOND1.SH");
        alert.setCurrentPoolId(2L);
        alert.setCurrentSort(3);
        alert.setFailReason("内评不足");
        alert.setAlertStatus("00");
        when(alertMapper.queryAlertById(5L)).thenReturn(alert);
        when(alertMapper.editAlertProcessed(any(IpGradeRuleAlertBo.class))).thenReturn(1);

        GradeRuleAlertReq req = new GradeRuleAlertReq();
        req.setId(5L);
        req.setCurrentUserId("user");
        req.setCurrentUserName("研究员");
        alertService.editAlertProcessed(req);

        ArgumentCaptor<IpGradeRuleAlertBo> captor = ArgumentCaptor.forClass(IpGradeRuleAlertBo.class);
        verify(alertMapper).editAlertProcessed(captor.capture());
        assertThat(captor.getValue().getContextKey()).isEqualTo(
                GradeRuleAlertService.buildGradeContextKey("BOND1.SH", 2L, 3, "内评不足"));
    }

    /** ABS 主体联动提醒不能走普通标记已处理，避免覆盖 ABS 人工结论 */
    @Test
    public void shouldRejectProcessingAbsAlertAsGrade() {
        IpGradeRuleAlertBo alert = new IpGradeRuleAlertBo();
        alert.setId(6L);
        alert.setRuleType("absCompanySync");
        alert.setAlertStatus("00");
        when(alertMapper.queryAlertById(6L)).thenReturn(alert);

        GradeRuleAlertReq req = new GradeRuleAlertReq();
        req.setId(6L);

        assertThatThrownBy(() -> alertService.editAlertProcessed(req))
                .isInstanceOf(BizException.class).hasMessageContaining("确认主体");
        verify(alertMapper, never()).editAlertProcessed(any(IpGradeRuleAlertBo.class));
    }

    /** ABS 忽略入池同步删除自动调库日志和在池状态，不走普通调库删除入口 */    @Test
    public void absIgnoreShouldDeletePassiveInboundRecords() {
        IpGradeRuleAlertBo alert = new IpGradeRuleAlertBo();
        alert.setId(1L);
        alert.setSecurityCode("TEST_ABS.SH");
        alert.setCurrentPoolId(2L);
        alert.setRuleType("absCompanySync");
        alert.setAlertStatus("00");
        when(alertMapper.queryAlertById(1L)).thenReturn(alert);
        when(absIdentityMapper.editAbsAlertDecision(any(IpGradeRuleAlertBo.class))).thenReturn(1);

        GradeRuleAlertReq req = new GradeRuleAlertReq();
        req.setId(1L);
        req.setDecision("noNeed");
        req.setCurrentUserId("user");
        req.setCurrentUserName("研究员");
        alertService.processAbsAlert(req);

        verify(absIdentityMapper).deletePassiveInboundLog("TEST_ABS.SH", 2L);
        verify(absIdentityMapper).deletePassiveInboundStatus("TEST_ABS.SH", 2L);
        verify(securityMapper, never()).deletePoolStatusSoft(anyString(), anyLong());
    }

    /** 确认主体时才把待确认日志转为生效并写入池状态 */
    @Test
    public void absConfirmShouldPromotePendingInboundToPoolStatus() {
        IpGradeRuleAlertBo alert = new IpGradeRuleAlertBo();
        alert.setId(1L);
        alert.setSecurityCode("TEST_ABS.SH");
        alert.setCurrentPoolId(2L);
        alert.setCurrentPoolName("目标池");
        alert.setRuleType("absCompanySync");
        alert.setAlertStatus("00");
        IpAdjustLogBo pending = new IpAdjustLogBo();
        pending.setId(10L);
        pending.setSecurityCode("TEST_ABS.SH");
        pending.setSecurityShortName("测试ABS");
        pending.setSecurityType("abs");
        pending.setAdjustType("自动调整");
        pending.setAdjustMode("调入");
        pending.setAdjustBatchNo("BOND20260101000000001");
        pending.setTargetPoolId(2L);
        pending.setTargetPoolName("目标池");
        pending.setPoolType("forbidden");
        pending.setFlowType(AbsCompanySyncService.ABS_PENDING_FLOW_TYPE);
        pending.setAuditStatus("00");
        pending.setAdjusterId("0");
        pending.setAdjusterName("系统");
        pending.setAdjustReason("ABS主体自动联动入池（待确认）");
        pending.setSubmitTime(new Date());
        when(alertMapper.queryAlertById(1L)).thenReturn(alert);
        when(absIdentityMapper.queryPendingScheduledInboundLog("TEST_ABS.SH", 2L)).thenReturn(pending);
        when(absIdentityMapper.editPendingScheduledInboundApproved(10L,
                "ABS主体自动联动入池（研究员确认主体：C10001，已完成入池）")).thenReturn(1);
        when(absIdentityMapper.editApprovedIdentity(any(SecurityInfoBo.class))).thenReturn(1);
        when(absIdentityMapper.editAbsAlertDecision(any(IpGradeRuleAlertBo.class))).thenReturn(1);
        when(securityMapper.querySecurityCurrentPoolIdList("TEST_ABS.SH"))
                .thenReturn(Collections.singletonList(3L));
        when(securityMapper.addPoolStatus(any(IpAdjustLogBo.class))).thenReturn(1);
        when(securityMapper.queryAllPoolRelationList()).thenReturn(Collections.<com.znty.rrs.entity.bo.PoolRelationBo>emptyList());
        InvestmentPoolBo targetPool = new InvestmentPoolBo();
        targetPool.setId(2L);
        targetPool.setPoolName("目标池");
        targetPool.setPoolType("forbidden");
        InvestmentPoolBo oldPool = new InvestmentPoolBo();
        oldPool.setId(3L);
        oldPool.setPoolName("原池");
        when(poolMapper.queryPoolList()).thenReturn(Arrays.asList(targetPool, oldPool));

        AbsIdentityService identity = mock(AbsIdentityService.class);
        doAnswer(invocation -> {
            SecurityInfoBo selected = invocation.getArgument(0);
            selected.setIssuerCode(invocation.getArgument(1));
            selected.setIssuer(invocation.getArgument(2));
            selected.setInnerIssuerRating(invocation.getArgument(3));
            selected.setRatingBondissuer(invocation.getArgument(4));
            selected.setRatingBondissuerAgency(invocation.getArgument(5));
            return null;
        }).when(identity).applySelection(any(SecurityInfoBo.class), anyString(), anyString(),
                anyString(), anyString(), anyString());
        ReflectionTestUtils.setField(alertService, "absIdentityService", identity);
        when(securityMapper.querySecurityBoByCode("TEST_ABS.SH")).thenReturn(master);

        GradeRuleAlertReq req = new GradeRuleAlertReq();
        req.setId(1L);
        req.setDecision("confirm");
        req.setIssuerCode("C10001");
        req.setIssuerName("确认主体");
        req.setInnerIssuerRating("2");
        req.setRatingBondissuer("AA+");
        req.setRatingBondissuerAgency("R1");
        req.setCurrentUserId("user");
        req.setCurrentUserName("研究员");

        alertService.processAbsAlert(req);

        ArgumentCaptor<IpAdjustLogBo> statusCaptor = ArgumentCaptor.forClass(IpAdjustLogBo.class);
        verify(securityMapper).addPoolStatus(statusCaptor.capture());
        assertThat(statusCaptor.getValue().getAdjustLogId()).isEqualTo(10L);
        assertThat(statusCaptor.getValue().getSecurityShortName()).isEqualTo("测试ABS");
        assertThat(statusCaptor.getValue().getSecurityType()).isEqualTo("abs");
        assertThat(statusCaptor.getValue().getAdjustType()).isEqualTo("自动调整");
        assertThat(statusCaptor.getValue().getAdjustMode()).isEqualTo("调入");
        assertThat(statusCaptor.getValue().getTargetPoolId()).isEqualTo(2L);
        assertThat(statusCaptor.getValue().getTargetPoolName()).isEqualTo("目标池");
        assertThat(statusCaptor.getValue().getPoolType()).isEqualTo("forbidden");
        assertThat(statusCaptor.getValue().getFlowType())
                .isEqualTo(AbsCompanySyncService.ABS_PENDING_FLOW_TYPE);
        assertThat(statusCaptor.getValue().getAuditStatus()).isEqualTo("20");
        assertThat(statusCaptor.getValue().getAdjusterId()).isEqualTo("0");
        assertThat(statusCaptor.getValue().getAdjusterName()).isEqualTo("系统");
        assertThat(statusCaptor.getValue().getSubmitTime()).isNotNull();
        assertThat(statusCaptor.getValue().getAdjustReason())
                .isEqualTo("ABS主体自动联动入池（研究员确认主体：C10001，已完成入池）");
        verify(absIdentityMapper).editApprovedIdentity(any(SecurityInfoBo.class));
        verify(absIdentityMapper).editPendingScheduledInboundApproved(10L,
                "ABS主体自动联动入池（研究员确认主体：C10001，已完成入池）");
        // 确认主体后按新身份重算依据摘要，避免后续同主体同依据重复提醒
        verify(absCompanySyncService).resolveContextKey("TEST_ABS.SH", "C10001", 2L);
    }

    /** 创建本次扫描对应的在池记录 */
    private GradeRuleAlertScanDto scan(Long poolId, Long logId) {
        GradeRuleAlertScanDto row = new GradeRuleAlertScanDto();
        row.setSecurityCode("TEST_ABS.SH");
        row.setCurrentPoolId(poolId);
        row.setAdjustLogId(logId);
        return row;
    }

    /** 准备当前在二级库、命中重点观察名单的担保债扫描场景 */
    private void prepareRestrictedGuaranteedBond(boolean levelFiveAllowed) {
        master.setAbsFlag(0);
        master.setGuarantFlag(1);
        master.setInnerIssuerRating("3");
        when(securityMapper.querySecurityCurrentPoolIdList("TEST_ABS.SH"))
                .thenReturn(Collections.singletonList(3L));
        when(securityMapper.querySecurityInRestrictedPool("TEST_ABS.SH")).thenReturn(true);
        when(securityMapper.queryIssuerInRestrictedPool("TEST_ABS.SH")).thenReturn(false);
        when(securityMapper.queryLatestRatingCompanyByCode("SELECTED_A")).thenReturn(rating("2"));
        when(poolMapper.queryPoolList()).thenReturn(Arrays.asList(pool(2L, 1), pool(3L, 2), pool(6L, 5)));
        when(gradeMapper.queryAllowedPoolIdsByGradeAndBucket("2", "LE_1"))
                .thenReturn(levelFiveAllowed ? Collections.singletonList(3L) : Collections.<Long>emptyList());
    }

    /** 创建用于校验分级库范围的投资池 */
    private InvestmentPoolBo pool(Long id, int sort) {
        InvestmentPoolBo pool = new InvestmentPoolBo();
        pool.setId(id);
        pool.setPoolName(sort + "级库");
        pool.setPoolType("credit_bond");
        pool.setPoolLevel(2);
        pool.setInnerSort(sort);
        return pool;
    }

    /** 创建模拟的主体最新评分 */
    private RelatedRatingCompanyDto rating(String grade) {
        RelatedRatingCompanyDto rating = new RelatedRatingCompanyDto();
        rating.setInnerRating(grade);
        return rating;
    }
}
