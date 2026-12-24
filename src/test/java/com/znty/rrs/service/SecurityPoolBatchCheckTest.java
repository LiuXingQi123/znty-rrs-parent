package com.znty.rrs.service;

import com.znty.rrs.common.enums.AdjustMode;
import com.znty.rrs.common.enums.FlowType;
import com.znty.rrs.entity.bo.InvestmentPoolBo;
import com.znty.rrs.entity.bo.PoolRelationBo;
import com.znty.rrs.entity.bo.SecurityInfoBo;
import com.znty.rrs.entity.common.SecurityMarketMappingDto;
import com.znty.rrs.entity.securitypooladjust.AdjustCheckDto;
import com.znty.rrs.entity.securitypooladjust.AdjustCheckReq;
import com.znty.rrs.entity.securitypooladjust.BatchSecurityCheckData;
import com.znty.rrs.entity.securitypooladjust.BatchSecurityCheckData.Row;
import com.znty.rrs.entity.securitypooladjust.BatchSecurityCheckData.ScheduledSecurity;
import com.znty.rrs.entity.securitypooladjust.RelatedRatingCompanyDto;
import com.znty.rrs.entity.securitypooladjust.SelfSelectedRightsHolderDto;
import com.znty.rrs.exception.BizException;
import com.znty.rrs.mapper.BatchSecurityCheckMapper;
import com.znty.rrs.service.BatchSecurityCheckService.ScheduledInboundCheck;
import com.znty.rrs.mapper.FlowMapper;
import com.znty.rrs.mapper.InvestmentPoolMapper;
import com.znty.rrs.mapper.SecurityMarketMapper;
import com.znty.rrs.mapper.SecurityPoolAdjustMapper;
import org.junit.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

/** 验证批次数据库取数和页面、任务共同遵循的准入约束 */
public class SecurityPoolBatchCheckTest {

    /** 整批请求的必填项先在批量服务检查，再读取校验数据 */
    @Test
    public void rejectsIncompleteRequestsBeforeLoadingBatchData() {
        BatchSecurityCheckService service = new BatchSecurityCheckService();
        AdjustCheckReq missingCode = request(null);
        AdjustCheckReq missingItems = new AdjustCheckReq();
        missingItems.setSecurityCode("B2");

        assertThatThrownBy(() -> service.checkSecurityBatch(Arrays.asList(request("B1"), missingCode)))
                .isInstanceOf(BizException.class).hasMessage("证券代码不能为空");
        assertThatThrownBy(() -> service.checkSecurityBatch(Arrays.asList(request("B1"), missingItems)))
                .isInstanceOf(BizException.class).hasMessage("调库项不能为空");
    }

    /** 同池同方向只保留首个主项，展开各市场一次并保留其他请求的位置 */
    @Test
    public void pageMergesThreeRelatedSelectionsInRequestOrder() {
        Fixture fixture = new Fixture();
        fixture.relateMarkets("A.IB", "A.SH", "A.SZ");
        List<AdjustCheckDto> results = fixture.service.checkSecurityBatch(Arrays.asList(
                request("A.SH"), request("OTHER.IB"), request("A.SZ"), request("A.IB")));

        assertThat(results).hasSize(4);
        List<AdjustCheckDto.CheckResultItem> group = results.get(0).getItems();
        assertThat(group).extracting(AdjustCheckDto.CheckResultItem::getSecurityCode)
                .containsExactly("A.SH", "A.IB", "A.SZ");
        assertThat(group).extracting(AdjustCheckDto.CheckResultItem::getItemTag)
                .containsExactly("manual", "related", "related");
        assertThat(group).allMatch(item -> item.isCanAdjust() && "A.SH".equals(item.getSourceSecurityCode())
                && group.get(0).getAdjustGroupKey().equals(item.getAdjustGroupKey()));
        assertThat(results.get(1).getItems()).extracting(AdjustCheckDto.CheckResultItem::getSecurityCode)
                .containsExactly("OTHER.IB");
        assertThat(results.get(2).getItems()).isEmpty();
        assertThat(results.get(3).getItems()).isEmpty();
        verify(fixture.batch).queryRelatedCodes(anyList(), anyList());
    }

    /** 合并后仍显示未勾选的到期关联券，其他市场可调整 */
    @Test
    public void pageKeepsExpiredRelatedMarketAsAnOwnFailedRow() {
        Fixture fixture = new Fixture();
        fixture.relateMarkets("A.IB", "A.SH", "A.SZ");
        SecurityInfoBo expired = bond("A.IB");
        expired.setSecurityStatus("D");
        when(fixture.batch.querySecurities(anyList()))
                .thenReturn(Arrays.asList(expired, bond("A.SH"), bond("A.SZ")));

        List<AdjustCheckDto> results = fixture.service.checkSecurityBatch(
                Arrays.asList(request("A.SH"), request("A.SZ")));

        List<AdjustCheckDto.CheckResultItem> group = results.get(0).getItems();
        assertThat(group).extracting(AdjustCheckDto.CheckResultItem::getSecurityCode)
                .containsExactly("A.SH", "A.IB", "A.SZ");
        assertThat(group).extracting(AdjustCheckDto.CheckResultItem::isCanAdjust)
                .containsExactly(true, false, true);
        assertThat(group.get(1).getFailReasons()).contains("债券已到期");
        assertThat(results.get(1).getItems()).isEmpty();
    }

    /** 主体选择不一致只阻断本组，空值与空白采用同一口径 */
    @Test
    public void pageBlocksOnlyTheMergedGroupWithDifferentCompanySelections() {
        Fixture fixture = new Fixture();
        fixture.relateMarkets("A.IB", "A.SH", "A.SZ");
        AdjustCheckReq shanghai = request("A.SH");
        shanghai.setGuarantorCode("C200");
        AdjustCheckReq shenzhen = request("A.SZ");
        shenzhen.setGuarantorCode(" ");
        List<AdjustCheckDto> results = fixture.service.checkSecurityBatch(
                Arrays.asList(request("A.IB"), shanghai, shenzhen, request("OTHER.IB")));

        assertThat(results.get(0).getItems()).hasSize(3).allSatisfy(item -> {
            assertThat(item.isCanAdjust()).isFalse();
            assertThat(item.getFailReasons()).contains("同券证券[A.IB、A.SH]选择的担保人或权益人不一致，请统一后重新校验");
        });
        assertThat(results.get(1).getItems()).isEmpty();
        assertThat(results.get(2).getItems()).isEmpty();
        assertThat(results.get(3).getItems()).singleElement()
                .satisfies(item -> assertThat(item.isCanAdjust()).isTrue());

        results = fixture.service.checkSecurityBatch(Arrays.asList(request("A.IB"), shenzhen));
        assertThat(results.get(0).getItems()).hasSize(3).allMatch(AdjustCheckDto.CheckResultItem::isCanAdjust);
    }

    /** 同券在不同池或不同方向的请求分别校验 */
    @Test
    public void pageKeepsOtherPoolsAndDirectionsAsSeparateRequests() {
        Fixture fixture = new Fixture();
        fixture.relateMarkets("A.IB", "A.SH", "A.SZ");
        InvestmentPoolBo otherPool = new InvestmentPoolBo();
        otherPool.setId(10L);
        otherPool.setStatus("enabled");
        otherPool.setPoolCategory("bond");
        otherPool.setPoolType("observe");
        when(fixture.pools.queryPoolList()).thenReturn(Arrays.asList(fixture.target, otherPool));
        AdjustCheckReq otherDirection = request("A.SH");
        otherDirection.getItems().get(0).setAdjustMode(AdjustMode.OUT.getCode());
        AdjustCheckReq otherTarget = request("A.SZ");
        otherTarget.getItems().get(0).setTargetPoolId(10L);

        List<AdjustCheckDto> results = fixture.service.checkSecurityBatch(
                Arrays.asList(request("A.IB"), otherDirection, otherTarget));

        assertThat(results).hasSize(3).allSatisfy(result -> assertThat(result.getItems()).hasSize(3));
    }

    /** 1000 只券同池检查，每类证券查询只分成两批 */
    @Test
    public void loadsOneThousandBondsInTwoChunks() {
        Fixture fixture = new Fixture();
        List<AdjustCheckReq> requests = IntStream.range(0, 1000)
                .mapToObj(i -> request("B" + i)).collect(Collectors.toList());

        List<AdjustCheckDto> results = fixture.service.checkSecurityBatch(requests);

        assertThat(results).hasSize(1000).allSatisfy(result ->
                assertThat(result.getItems()).singleElement().satisfies(item -> assertThat(item.isCanAdjust()).isTrue()));
        verify(fixture.pools).queryPoolList();
        verify(fixture.batch).queryPoolRelations();
        verify(fixture.batch).queryPoolCounts(any());
        verify(fixture.batch, times(2)).querySecurities(anyList());
        verify(fixture.batch, times(3)).queryActiveStates(anyList());
        verify(fixture.batch, times(2)).queryPendingPools(anyList());
        verify(fixture.batch, times(2)).queryPendingLabels(anyList());
        verify(fixture.batch, times(2)).queryRelatedCodes(anyList(), anyList());
        verify(fixture.market, times(2)).queryMarketMappingList(anyList());
        verifyNoInteractions(fixture.adjust);
    }

    /** 目标池配置了批量流程时，页面调入和调出仍沿用单笔候选及推荐 */
    @Test
    public void pageKeepsSingleFlowRecommendationsForBothDirections() {
        Fixture fixture = new Fixture();
        fixture.target.setInFlowId(11L);
        fixture.target.setOutFlowId(12L);
        fixture.target.setBatchInFlowId(21L);
        fixture.target.setBatchOutFlowId(22L);
        AdjustCheckReq inbound = request("B1");
        AdjustCheckReq outbound = request("B2");
        outbound.getItems().get(0).setAdjustMode(AdjustMode.OUT.getCode());
        Row existing = new Row();
        existing.setSecurityCode("B2");
        existing.setPoolId(fixture.target.getId());
        when(fixture.batch.queryActiveStates(anyList())).thenReturn(Collections.singletonList(existing));

        List<AdjustCheckDto> results = fixture.service.checkSecurityBatch(Arrays.asList(inbound, outbound));

        assertThat(results.get(0).getItems()).singleElement().satisfies(item -> {
            assertThat(item.isCanAdjust()).isTrue();
            assertThat(item.getFlowOptions()).singleElement().satisfies(option -> {
                assertThat(option.getFlowType()).isEqualTo(FlowType.NORMAL_INBOUND.getCode());
                assertThat(option.getFlowId()).isEqualTo(11L);
                assertThat(option.isRecommended()).isTrue();
            });
        });
        assertThat(results.get(1).getItems()).singleElement().satisfies(item -> {
            assertThat(item.isCanAdjust()).isTrue();
            assertThat(item.getFlowOptions()).singleElement().satisfies(option -> {
                assertThat(option.getFlowType()).isEqualTo(FlowType.NORMAL_OUTBOUND.getCode());
                assertThat(option.getFlowId()).isEqualTo(12L);
                assertThat(option.isRecommended()).isTrue();
            });
        });
    }

    /** 千行 Excel 复用整批数据，原业务失败仍作为调整提示 */
    @Test
    public void excelUsesTwoChunksAndKeepsBusinessWarnings() {
        Fixture fixture = new Fixture();
        List<AdjustCheckReq> requests = IntStream.range(0, 1000)
                .mapToObj(i -> request("B" + i)).collect(Collectors.toList());
        InvestmentPoolBo forbidden = new InvestmentPoolBo();
        forbidden.setId(15L);
        forbidden.setPoolCategory("bond");
        forbidden.setPoolType("forbidden");
        forbidden.setIsDeleted(0);
        when(fixture.pools.queryPoolList()).thenReturn(Arrays.asList(fixture.target, forbidden));
        Row blocked = new Row();
        blocked.setSecurityCode("B0");
        blocked.setPoolId(15L);
        List<String> firstChunk = requests.subList(0, 500).stream()
                .map(AdjustCheckReq::getSecurityCode).collect(Collectors.toList());
        when(fixture.batch.queryActiveStates(firstChunk)).thenReturn(Collections.singletonList(blocked));

        BatchSecurityCheckData data = fixture.service.loadExcelCheckData(requests, false);
        List<AdjustCheckDto> results = requests.stream().map(req -> fixture.service.checkExcelItem(req, data))
                .collect(Collectors.toList());

        assertThat(results).hasSize(1000);
        assertThat(results.get(0).getItems()).singleElement().satisfies(item -> {
            assertThat(item.isCanAdjust()).isTrue();
            assertThat(item.getFailReasons()).contains("证券当前在禁止池中");
        });
        assertThat(results.get(999).getItems()).singleElement().satisfies(item -> {
            assertThat(item.isCanAdjust()).isTrue();
            assertThat(item.getFailReasons()).isEmpty();
        });
        verify(fixture.pools).queryPoolList();
        verify(fixture.batch, times(2)).querySecurities(anyList());
        verify(fixture.batch, times(2)).queryRatingCompanies(anyList());
        verify(fixture.batch, times(2)).queryPendingPools(anyList());
        verifyNoInteractions(fixture.adjust);
    }

    /** Excel 按主档实际代码匹配大小写不同的输入，并复用已查主档 */
    @Test
    public void excelResolvesMasterCodeBeforeLoadingCandidatesAndRelatedSecurities() {
        Fixture fixture = new Fixture();
        SecurityInfoBo master = new SecurityInfoBo();
        master.setWindCode("CRMW001.Ib");
        master.setSecurityType("mtn");
        master.setIssuerCode("ISSUER");
        List<String> inputs = Arrays.asList("crmw001.ib", "CRMW001.IB");
        List<String> masterCodes = Collections.singletonList(master.getWindCode());
        when(fixture.batch.querySecurities(inputs)).thenReturn(Collections.singletonList(master));
        RelatedRatingCompanyDto candidate = new RelatedRatingCompanyDto();
        candidate.setSecurityCode(master.getWindCode());
        candidate.setCompanyCode("GUARANTOR");
        when(fixture.batch.queryRatingCompanies(masterCodes)).thenReturn(Collections.singletonList(candidate));

        BatchSecurityCheckData preview = fixture.service.loadExcelRatingCandidates(inputs, Collections.emptyList());
        assertThat(preview.resolveExcelSecurityCode(inputs.get(0))).isEqualTo(master.getWindCode());
        assertThat(preview.ratingCompanies.get(master.getWindCode())).containsExactly(candidate);

        List<AdjustCheckReq> requests = Arrays.asList(request(inputs.get(0)), request(inputs.get(1)));
        BatchSecurityCheckData data = fixture.service.loadExcelCheckData(requests, false);
        for (AdjustCheckReq request : requests) {
            assertThat(request.getSecurityCode()).isEqualTo(master.getWindCode());
            assertThat(fixture.service.checkExcelItem(request, data).getItems()).singleElement().satisfies(item -> {
                assertThat(item.isCanAdjust()).isTrue();
                assertThat(item.getSecurityCode()).isEqualTo(master.getWindCode());
            });
        }
        verify(fixture.batch, times(2)).querySecurities(anyList());
        verify(fixture.batch, times(2)).queryRatingCompanies(masterCodes);
        verify(fixture.batch).queryRelatedCodes(eq(masterCodes), anyList());
        verify(fixture.market).queryMarketMappingList(masterCodes);
        verifyNoInteractions(fixture.adjust);
    }

    /** 首屏沿用本次校验的候选，仅补查池名或权限校验未通过的行及其展示信息 */
    @Test
    public void excelFirstPageOnlyCompletesMissingRatingData() {
        Fixture fixture = new Fixture();
        SecurityInfoBo abs = new SecurityInfoBo();
        abs.setWindCode("ABS.IB");
        abs.setSecurityType("abs");
        abs.setAbsFlag(1);
        SecurityInfoBo skipped = new SecurityInfoBo();
        skipped.setWindCode("SKIPPED.IB");
        skipped.setSecurityType("mtn");
        List<String> checkedCodes = Arrays.asList("abs.ib", "NOT_FOUND");
        List<String> checkedCandidates = Arrays.asList("ABS.IB", "NOT_FOUND");
        List<String> skippedInput = Collections.singletonList("skipped.ib");
        List<String> skippedCodes = Collections.singletonList("SKIPPED.IB");
        when(fixture.batch.querySecurities(checkedCodes)).thenReturn(Collections.singletonList(abs));
        when(fixture.batch.querySecurities(skippedInput)).thenReturn(Collections.singletonList(skipped));
        RelatedRatingCompanyDto related = new RelatedRatingCompanyDto();
        related.setSecurityCode("ABS.IB");
        related.setCompanyCode("RELATED");
        when(fixture.batch.queryRatingCompanies(checkedCandidates)).thenReturn(Collections.singletonList(related));
        SelfSelectedRightsHolderDto selected = new SelfSelectedRightsHolderDto();
        selected.setCompanyCode("SELECTED");
        selected.setInnerRating("1");
        when(fixture.batch.querySelfSelectedCompanies(Arrays.asList("SELECTED", "NOT_ACTIVE")))
                .thenReturn(Collections.singletonList(selected));
        AdjustCheckReq first = request("abs.ib");
        first.setSelfSelectedRightsHolderCode("SELECTED");
        AdjustCheckReq second = request("abs.ib");
        second.setSelfSelectedRightsHolderCode("NOT_ACTIVE");
        BatchSecurityCheckData data = fixture.service.loadExcelCheckData(Arrays.asList(first, second, request("NOT_FOUND")), false);

        List<String> pageCodes = Arrays.asList("ABS.IB", "NOT_FOUND", "skipped.ib");
        List<String> pageSelf = Arrays.asList("selected", "NOT_ACTIVE", "DISPLAY_ONLY");
        fixture.service.completeExcelRatingCandidates(data, pageCodes, pageSelf);
        fixture.service.completeExcelRatingCandidates(data, pageCodes, pageSelf);

        assertThat(data.resolveExcelSecurityCode("skipped.ib")).isEqualTo("SKIPPED.IB");
        assertThat(data.ratingCompanies.get("ABS.IB")).containsExactly(related);
        assertThat(data.selfSelectedCompanies.get("selected")).isSameAs(selected);
        verify(fixture.batch).querySecurities(checkedCodes);
        verify(fixture.batch).querySecurities(skippedInput);
        verify(fixture.batch, times(2)).querySecurities(anyList());
        verify(fixture.batch).queryRatingCompanies(checkedCandidates);
        verify(fixture.batch).queryRatingCompanies(skippedCodes);
        verify(fixture.batch, times(2)).queryRatingCompanies(anyList());
        verify(fixture.batch).querySelfSelectedCompanies(Arrays.asList("SELECTED", "NOT_ACTIVE"));
        verify(fixture.batch).querySelfSelectedCompanies(Collections.singletonList("DISPLAY_ONLY"));
        verify(fixture.batch, times(2)).querySelfSelectedCompanies(anyList());
    }

    /** ABS 主体选择、在途冲突和同批冲突都使用预加载数据 */
    @Test
    public void checksAbsIdentitiesWithoutReadingSingleSecurityMapper() {
        Fixture fixture = new Fixture();
        SecurityInfoBo abs = new SecurityInfoBo();
        abs.setWindCode("ABS1");
        abs.setSecurityType("abs");
        abs.setAbsFlag(1);
        when(fixture.batch.querySecurities(anyList())).thenReturn(Collections.singletonList(abs));
        Row category = new Row();
        category.setSecurityType("abs");
        category.setCategoryType("bond");
        when(fixture.batch.queryCategories()).thenReturn(Collections.singletonList(category));

        RelatedRatingCompanyDto first = new RelatedRatingCompanyDto();
        first.setSecurityCode("ABS1");
        first.setCompanyCode("A");
        first.setCompanyName("A");
        when(fixture.batch.queryRatingCompanies(anyList())).thenReturn(Collections.singletonList(first));
        SelfSelectedRightsHolderDto self = new SelfSelectedRightsHolderDto();
        self.setCompanyCode("B");
        self.setCompanyName("B");
        when(fixture.batch.querySelfSelectedCompanies(Collections.singletonList("B")))
                .thenReturn(Collections.singletonList(self));
        Row occupied = new Row();
        occupied.setSecurityCode("ABS1");
        occupied.setCompanyCode("A");
        when(fixture.batch.queryAbsIdentities(Collections.singletonList("ABS1")))
                .thenReturn(Collections.singletonList(occupied));

        AdjustCheckReq ordinary = request("ABS1");
        ordinary.setRightsHolderCode("A");
        AdjustCheckReq different = request("ABS1");
        different.setSelfSelectedRightsHolderCode("B");
        List<AdjustCheckDto> results = fixture.service.checkSecurityBatch(Arrays.asList(ordinary, different));

        assertThat(results).allSatisfy(result -> assertThat(result.getItems()).singleElement().satisfies(item -> {
            assertThat(item.isCanAdjust()).isFalse();
            assertThat(item.getFailReasons()).anyMatch(reason -> reason.contains("在同批申请中选择了不同主体"));
        }));
        assertThat(results.get(1).getItems().get(0).getFailReasons())
                .anyMatch(reason -> reason.contains("已绑定或存在在途主体[A]"));
        verify(fixture.batch).queryAbsIdentities(Collections.singletonList("ABS1"));
        verify(fixture.batch).querySelfSelectedCompanies(Collections.singletonList("B"));
        verify(fixture.adjust).querySelfSelectedInnerGradeList(Collections.singletonList("B"));
        verify(fixture.adjust).querySelfSelectedOuterRatingList(Collections.singletonList("B"));
        verifyNoMoreInteractions(fixture.adjust);
    }

    /** 在库未绑定允许空选，有在途主体时即使批量调库也不能清空 */
    @Test
    public void onlyNonEmptyIdentitiesShouldLockAbsSelection() {
        Fixture fixture = new Fixture();
        SecurityInfoBo abs = new SecurityInfoBo();
        abs.setWindCode("ABS1");
        abs.setAbsFlag(1);
        abs.setSecurityType("abs");
        when(fixture.batch.querySecurities(anyList())).thenReturn(Collections.singletonList(abs));
        Row category = new Row();
        category.setSecurityType("abs");
        category.setCategoryType("bond");
        when(fixture.batch.queryCategories()).thenReturn(Collections.singletonList(category));
        Row occupied = new Row();
        occupied.setSecurityCode("ABS1");
        occupied.setCompanyCode("A");
        Row empty = new Row();
        empty.setSecurityCode("ABS2");
        when(fixture.batch.queryAbsIdentities(anyList())).thenReturn(Arrays.asList(occupied, empty));
        assertThat(fixture.service.queryLockedAbsCodes(Arrays.asList("ABS1", "ABS2"))).containsExactly("ABS1");
        List<AdjustCheckDto> results = fixture.service.checkSecurityBatch(Collections.singletonList(request("ABS1")));
        assertThat(results.get(0).getItems().get(0).isCanAdjust()).isFalse();
        assertThat(results.get(0).getItems().get(0).getFailReasons())
                .anyMatch(reason -> reason.contains("不能清空权益人"));
    }

    /** 同一禁止库原因在页面和任务都拦截，任务组间累计实际计划容量 */
    @Test
    public void appliesSharedRulesAndReservesOnlyApprovedGroups() {
        Fixture fixture = new Fixture();
        fixture.target.setMaxCapacity(1L);
        InvestmentPoolBo forbidden = new InvestmentPoolBo();
        forbidden.setId(15L);
        forbidden.setPoolCategory("bond");
        forbidden.setPoolType("forbidden");
        forbidden.setIsDeleted(0);
        when(fixture.pools.queryPoolList()).thenReturn(Arrays.asList(fixture.target, forbidden));
        Row blocked = new Row();
        blocked.setSecurityCode("B1");
        blocked.setPoolId(15L);
        when(fixture.batch.queryActiveStates(Arrays.asList("B1", "B2", "B3", "ISSUER")))
                .thenReturn(Collections.singletonList(blocked));
        List<AdjustCheckReq> requests = Arrays.asList(request("B1"), request("B2"), request("B3"));

        List<AdjustCheckDto> page = fixture.service.checkSecurityBatch(requests);
        // 用同一批请求比较页面和任务的校验结果
        List<AdjustCheckDto> task = fixture.scheduled(requests, "20261119", Collections.emptySet());

        assertThat(page.get(0).getItems().get(0).getFailReasons()).contains("证券当前在禁止池中");
        assertThat(task.get(0).getItems().get(0).getFailReasons())
                .isEqualTo(page.get(0).getItems().get(0).getFailReasons());
        assertThat(task.get(1).getItems().get(0).isCanAdjust()).isTrue();
        assertThat(task.get(2).getItems().get(0).isCanAdjust()).isTrue();
        verify(fixture.pools, never()).queryExistingPoolIdList(anyList());
        verify(fixture.batch).queryScheduledSecurities(anyList());
    }

    /** 同券全部空选不冲突且不补入第一条候选，空选与非空主体混用则判冲突 */
    @Test
    public void emptySelectionShouldConflictWithSelectedButAllowAllEmpty() {
        Fixture fixture = new Fixture();
        BatchSecurityCheckData data = new BatchSecurityCheckData();
        SecurityInfoBo security = new SecurityInfoBo();
        security.setSecurityType("abs");
        security.setAbsFlag(1);
        data.securities.put("ABS1", security);
        RelatedRatingCompanyDto first = new RelatedRatingCompanyDto();
        first.setCompanyCode("A");
        data.ratingCompanies.put("ABS1", Collections.singletonList(first));
        assertThat(fixture.service.findConflictingAbsCodes(Arrays.asList(request("ABS1"), request("ABS1")), data)).isEmpty();
        AdjustCheckReq selected = request("ABS1");
        selected.setSelfSelectedRightsHolderCode("B");
        assertThat(fixture.service.findConflictingAbsCodes(Arrays.asList(request("ABS1"), selected), data))
                .containsExactly("ABS1");
    }

    /** 有主档但是到期或转正资格不通过的债券仍由任务按原原因跳过 */
    @Test
    public void scheduledUsesEligibilityFromTheSameMasterQuery() {
        Fixture fixture = new Fixture();
        ScheduledSecurity ineligible = new ScheduledSecurity();
        ineligible.setWindCode("B1");
        ineligible.setSecurityType("mtn");
        ineligible.setIssuerCode("ISSUER");
        ineligible.setEligibleForFollow(true);
        String futureDelistDate = LocalDate.now().plusDays(1).format(DateTimeFormatter.BASIC_ISO_DATE);
        String cutoff = LocalDate.now().plusDays(2).format(DateTimeFormatter.BASIC_ISO_DATE);
        ineligible.setDelistDate(futureDelistDate);
        when(fixture.batch.queryScheduledSecurities(Collections.singletonList("B1")))
                .thenReturn(Collections.singletonList(ineligible));

        // 该券有主档，但它的摘牌日早于本轮门槛
        AdjustCheckDto result = fixture.scheduled(Collections.singletonList(request("B1")), cutoff, Collections.emptySet())
                .get(0);

        assertThat(result.getItems().get(0).isCanAdjust()).isFalse();
        assertThat(result.getItems().get(0).getFailReasons()).contains("证券不符合定时补债范围或摘牌日早于截止日");
        verify(fixture.batch, never()).querySecurities(anyList());
    }

    /** 补债通过业务校验后直接生效，手工入池仍匹配目标池配置的审批流程 */
    @Test
    public void scheduledInboundDoesNotRequireConfiguredFlowToBeDirect() {
        Fixture fixture = new Fixture();
        fixture.target.setInFlowId(113L);
        fixture.target.setInFlowKey("company:forbidden-inbound");
        List<AdjustCheckReq> requests = Collections.singletonList(request("B1"));

        AdjustCheckDto page = fixture.service.checkSecurityBatch(requests).get(0);
        // 比较相同流程配置下自动任务的调入校验结果
        AdjustCheckDto scheduled = fixture.scheduled(requests, "20261118", Collections.emptySet()).get(0);

        assertThat(page.getItems().get(0).getFlowOptions()).singleElement().satisfies(option ->
                assertThat(option.getFlowId()).isEqualTo(113L));
        assertThat(scheduled.getItems()).singleElement().satisfies(item -> {
            assertThat(item.isCanAdjust()).isTrue();
            assertThat(item.getFailReasons()).isEmpty();
        });
    }

    /** 配套联动也需要满足目标池容量和报告要求 */
    @Test
    public void scheduledDoesNotApplyIncompleteLinkedGroup() {
        Fixture fixture = new Fixture();
        InvestmentPoolBo linked = fixture.withLinkedPool();
        linked.setInReportRestriction("internal");

        // 主目标池可调入，仍需复核配套池的报告要求
        AdjustCheckDto result = fixture.scheduled(Collections.singletonList(request("B1")), "20261118", Collections.emptySet())
                .get(0);

        assertThat(result.getItems()).hasSize(2);
        assertThat(result.getItems().get(1).getFailReasons()).contains("目标池要求研究报告且本次没有可用的报告豁免");
        verify(fixture.pools, never()).queryExistingPoolIdList(anyList());
    }

    /**
     * 验证同券跨市场各自补齐联动池中缺少的调入项
     */
    @Test
    public void scheduledStillIncludesMissingRelatedLinkedInbound() {
        // 1. 配置联动池，只有 B1 已在联动池生效
        Fixture fixture = new Fixture();
        // 为主目标池加一个联动调入池
        InvestmentPoolBo linked = fixture.withLinkedPool();
        Row related = new Row();
        related.setSecurityCode("B1");
        related.setRelatedCode("B2");
        when(fixture.batch.queryRelatedCodes(anyList(), anyList())).thenReturn(Collections.singletonList(related));
        Row existing = new Row();
        existing.setSecurityCode("B1");
        existing.setPoolId(linked.getId());
        when(fixture.batch.queryActiveStates(anyList())).thenReturn(Collections.singletonList(existing));

        // 2. 只提交 B1 作为直接候选，让任务从同券关系找到 B2
        List<AdjustCheckDto> results = fixture.scheduled(Collections.singletonList(request("B1")),
                "20261118", Collections.emptySet());

        // 3. B1 只补主目标池，B2 同时补主目标池和缺少的联动池
        assertThat(results).hasSize(2);
        assertThat(results.get(0).getItems()).singleElement().satisfies(item -> {
            assertThat(item.getSecurityCode()).isEqualTo("B1");
            assertThat(item.getTargetPoolId()).isEqualTo(fixture.target.getId());
            assertThat(item.isCanAdjust()).isTrue();
        });
        assertThat(results.get(1).getItems()).hasSize(2).allSatisfy(item -> {
            assertThat(item.getSecurityCode()).isEqualTo("B2");
            assertThat(item.isCanAdjust()).isTrue();
        });
        assertThat(results.get(1).getItems()).extracting(AdjustCheckDto.CheckResultItem::getTargetPoolId)
                .containsExactly(fixture.target.getId(), linked.getId());
    }

    /**
     * 验证普通补债按摘牌日逐码校验，Excel 主体跟随沿用天数豁免
     */
    @Test
    public void scheduledChecksRelatedDelistDateUnlessCompanyWasImported() {
        // 1. 准备三个同券市场代码，只有 B2 的摘牌日不足两天
        Fixture fixture = new Fixture();
        // 同时配置联动池，验证摘牌门槛会覆盖配套调入项
        fixture.withLinkedPool();
        // 建立三个市场代码的同券关系
        fixture.relateMarkets("B1", "B2", "B3");

        LocalDate today = LocalDate.now();
        String cutoff = today.plusDays(2).format(DateTimeFormatter.BASIC_ISO_DATE);
        ScheduledSecurity primary = new ScheduledSecurity();
        ScheduledSecurity relatedSecurity = new ScheduledSecurity();
        ScheduledSecurity otherMarket = new ScheduledSecurity();
        for (ScheduledSecurity security : Arrays.asList(primary, relatedSecurity, otherMarket)) {
            security.setSecurityType("mtn");
            security.setIssuerCode("ISSUER");
            security.setEligibleForFollow(true);
            security.setMaturityDate("20991231");
        }
        primary.setWindCode("B1");
        primary.setDelistDate(cutoff);
        relatedSecurity.setWindCode("B2");
        relatedSecurity.setDelistDate(today.plusDays(1).format(DateTimeFormatter.BASIC_ISO_DATE));
        otherMarket.setWindCode("B3");
        otherMarket.setDelistDate(cutoff);
        when(fixture.batch.queryScheduledSecurities(anyList())).thenReturn(Arrays.asList(primary, relatedSecurity, otherMarket));

        // 2. 以 B1 发起普通补债，确认只有 B2 因摘牌门槛失败
        AdjustCheckReq request = request("B1");
        List<AdjustCheckReq> requests = Collections.singletonList(request);
        // 按普通主体来源校验同券代码
        List<AdjustCheckDto> ordinary = fixture.scheduled(requests, cutoff, Collections.emptySet());
        assertThat(ordinary.get(0).getItems()).allMatch(AdjustCheckDto.CheckResultItem::isCanAdjust);
        assertThat(ordinary.get(1).getItems()).anySatisfy(item -> {
            assertThat(item.getSecurityCode()).isEqualTo("B2");
            assertThat(item.getFailReasons()).contains("证券不符合定时补债范围或摘牌日早于截止日");
        });
        assertThat(ordinary.get(2).getItems()).allMatch(AdjustCheckDto.CheckResultItem::isCanAdjust);
        // 3. B2 只靠 Excel 来源的 B1 展开时，沿用摘牌天数豁免
        List<AdjustCheckDto> imported = fixture.scheduled(requests, cutoff, Collections.singleton(request));
        assertThat(imported.get(1).getItems()).allMatch(AdjustCheckDto.CheckResultItem::isCanAdjust);

        // 4. B2 有同池直接候选时，仍按自身的普通主体来源校验
        List<ScheduledInboundCheck> mixed = fixture.service.checkCompanyFollowBatch(
                Arrays.asList(request, request("B2")), cutoff, Collections.singleton(request));
        assertThat(mixed).extracting(check -> check.securityCode).containsExactly("B1", "B3", "B2");
        assertThat(mixed.get(2).sourceIndex).isEqualTo(1);
        assertThat(mixed.get(2).result.getItems()).anySatisfy(item ->
                assertThat(item.getFailReasons()).contains("证券不符合定时补债范围或摘牌日早于截止日"));
    }

    /**
     * 验证一只同券代码有在途流程时，其他市场仍能使用池容量
     */
    @Test
    public void scheduledMarketsWithPendingProcessDoNotBlockOtherCodes() {
        // 1. 准备三个同券代码，只有 B1 有在途流程，目标池可容纳两只券
        Fixture fixture = new Fixture();
        // 让任务识别三个代码属于同一只券
        fixture.relateMarkets("B1", "B2", "B3");
        fixture.target.setMaxCapacity(2L);
        Row pending = new Row();
        pending.setSecurityCode("B1");
        pending.setPoolId(fixture.target.getId());
        when(fixture.batch.queryPendingPools(anyList())).thenReturn(Collections.singletonList(pending));
        // 2. 分别让有在途流程的 B1 排在最前和最后
        for (List<AdjustCheckReq> requests : Arrays.asList(
                Arrays.asList(request("B1"), request("B2"), request("B3")),
                Arrays.asList(request("B3"), request("B2"), request("B1")))) {
            List<ScheduledInboundCheck> results = fixture.service.checkCompanyFollowBatch(
                    requests, "20261118", Collections.emptySet());
            // 3. 两种顺序都只阻断 B1，其余两条各自取得通过明细
            assertThat(results).hasSize(3).allSatisfy(check -> {
                assertThat(check.result.getItems()).singleElement().satisfies(item -> {
                    assertThat(item.getSecurityCode()).isEqualTo(check.securityCode);
                    if ("B1".equals(check.securityCode)) {
                        assertThat(item.isCanAdjust()).isFalse();
                        assertThat(item.getFailReasons()).anyMatch(reason -> reason.contains("流程"));
                    } else {
                        assertThat(item.isCanAdjust()).isTrue();
                    }
                });
            });
        }
    }

    /**
     * 验证到期的关联码单独跳过，其他市场继续按自身主档校验
     */
    @Test
    public void scheduledOnlySkipsExpiredMarket() {
        // 1. 准备同券三市场数据，B1 昨天摘牌，其余代码今天摘牌
        Fixture fixture = new Fixture();
        // 从任一直接候选都能展开另外两个市场代码
        fixture.relateMarkets("B1", "B2", "B3");
        String today = LocalDate.now().format(DateTimeFormatter.BASIC_ISO_DATE);
        String yesterday = LocalDate.now().minusDays(1).format(DateTimeFormatter.BASIC_ISO_DATE);
        when(fixture.batch.queryScheduledSecurities(anyList())).thenAnswer(call -> {
            List<String> codes = call.getArgument(0);
            return codes.stream().map(code -> {
                ScheduledSecurity security = new ScheduledSecurity();
                security.setWindCode(code);
                security.setSecurityType("mtn");
                security.setIssuerCode("ISSUER");
                security.setEligibleForFollow(true);
                security.setDelistDate("B1".equals(code) ? yesterday : today);
                return security;
            }).collect(Collectors.toList());
        });

        // 2. 用尚可调入的 B2 发起补债，其他两条只从同券关系发现
        List<ScheduledInboundCheck> results = fixture.service.checkCompanyFollowBatch(
                Collections.singletonList(request("B2")), today, Collections.emptySet());

        // 3. B1 只返回跳过结果，摘牌当天的 B2 和 B3 仍通过校验
        assertThat(results).extracting(check -> check.securityCode).containsExactly("B2", "B1", "B3");
        assertThat(results.get(1).result).isNull();
        for (int index : new int[]{0, 2}) {
            assertThat(results.get(index).result.getItems()).singleElement()
                    .satisfies(item -> assertThat(item.isCanAdjust()).isTrue());
        }
    }

    /**
     * 验证 Excel 入池保护只阻断需要配套调出的市场代码
     */
    @Test
    public void scheduledProtectedMutexOnlyBlocksItsMarket() {
        // 1. 只给 B1 准备一个需配套调出且受 Excel 保护的池状态
        Fixture fixture = new Fixture();
        // B2 和 B3 同属一只券，仍须按各自池状态判断
        fixture.relateMarkets("B1", "B2", "B3");
        InvestmentPoolBo mutex = new InvestmentPoolBo();
        mutex.setId(10L);
        mutex.setStatus("enabled");
        mutex.setPoolCategory("bond");
        mutex.setPoolType("observe");
        PoolRelationBo relation = new PoolRelationBo();
        relation.setPoolId(fixture.target.getId());
        relation.setRelationPoolId(mutex.getId());
        relation.setRelationType("in_mutex");
        when(fixture.pools.queryPoolList()).thenReturn(Arrays.asList(fixture.target, mutex));
        when(fixture.batch.queryPoolRelations()).thenReturn(Collections.singletonList(relation));
        Row active = new Row();
        active.setSecurityCode("B1");
        active.setPoolId(mutex.getId());
        when(fixture.batch.queryActiveStates(anyList())).thenReturn(Collections.singletonList(active));
        when(fixture.adjust.queryExcelProtectedPoolIds("B1")).thenReturn(Collections.singletonList(mutex.getId()));

        // 2. 由 B1 展开同券代码，让任务逐码检查配套调出
        List<AdjustCheckDto> results = fixture.scheduled(
                Collections.singletonList(request("B1")), "20261118", Collections.emptySet());

        // 3. B1 的配套调出保留保护原因，B2 和 B3 仍可调入
        assertThat(results).hasSize(3);
        assertThat(results.get(0).getItems()).hasSize(2).last().satisfies(item -> {
            assertThat(item.getSecurityCode()).isEqualTo("B1");
            assertThat(item.isCanAdjust()).isFalse();
            assertThat(item.getFailReasons()).containsExactly("涉及 Excel 导入保护池，跳过本组调库");
        });
        assertThat(results.subList(1, 3)).allSatisfy(result -> assertThat(result.getItems()).singleElement()
                .satisfies(item -> assertThat(item.isCanAdjust()).isTrue()));
    }

    /**
     * 验证通过校验后的同码同池重复候选只返回空明细
     */
    @Test
    public void scheduledDeduplicatesOnlyAfterSuccessfulCheck() {
        // 1. 准备三个同券市场代码，让 B1 在同一目标池出现两次
        Fixture fixture = new Fixture();
        // 关联关系用于区分重复代码与独立的市场代码
        fixture.relateMarkets("B1", "B2", "B3");
        // 为 B1 生成首次调入请求
        AdjustCheckReq first = request("B1");
        // 模拟其他映射返回同码同池的直接候选
        AdjustCheckReq duplicate = request("B1");
        // 2. 按候选顺序执行校验，先登记首次通过的 B1
        List<ScheduledInboundCheck> results = fixture.service.checkCompanyFollowBatch(
                Arrays.asList(first, duplicate, request("B2"), request("B3")), "20261118", Collections.emptySet());

        // 3. 仅第二条 B1 为空明细，三个实际代码都各有一条可执行结果
        assertThat(results).extracting(check -> check.securityCode).containsExactly("B1", "B1", "B2", "B3");
        assertThat(results.get(1).result.getItems()).isEmpty();
        assertThat(Arrays.asList(results.get(0), results.get(2), results.get(3))).allSatisfy(check ->
                assertThat(check.result.getItems()).singleElement().satisfies(item -> assertThat(item.isCanAdjust()).isTrue()));
    }

    /** 补债跳过已在池的联动项，普通页面继续保留原校验结果 */
    @Test
    public void scheduledSkipsOnlySatisfiedLinkedInbounds() {
        Fixture fixture = new Fixture();
        InvestmentPoolBo linked = fixture.withLinkedPool();
        Row existing = new Row();
        existing.setSecurityCode("B1");
        existing.setPoolId(linked.getId());
        when(fixture.batch.queryActiveStates(anyList())).thenReturn(Collections.singletonList(existing));
        AdjustCheckReq direct = request("B2");
        direct.getItems().get(0).setTargetPoolId(linked.getId());

        // 同时验证历史已在联动池和本轮先写入联动池的两种情况
        List<AdjustCheckDto> results = fixture.scheduled(
                Arrays.asList(request("B1"), direct, request("B2")), "20261118", Collections.emptySet());

        for (int index : new int[]{0, 2}) {
            assertThat(results.get(index).getItems()).singleElement().satisfies(item -> {
                assertThat(item.getTargetPoolId()).isEqualTo(9L);
                assertThat(item.isCanAdjust()).isTrue();
            });
        }
        assertThat(results.get(1).getItems()).singleElement().satisfies(item -> {
            assertThat(item.getTargetPoolId()).isEqualTo(linked.getId());
            assertThat(item.isCanAdjust()).isTrue();
        });

        assertThat(fixture.service.checkSecurityBatch(Collections.singletonList(request("B1"))).get(0).getItems())
                .hasSize(2).last().satisfies(item ->
                        assertThat(item.getFailReasons()).containsExactly(SecurityPoolCheckRules.ALREADY_IN_POOL_FAILURE));

        linked.setLockFlag(1);
        // 已在联动池也要保留锁定等真实校验失败
        assertThat(fixture.scheduled(Collections.singletonList(request("B1")),
                "20261118", Collections.emptySet()).get(0).getItems()).hasSize(2).last().satisfies(item -> {
            assertThat(item.isCanAdjust()).isFalse();
            assertThat(item.getFailReasons()).contains(SecurityPoolCheckRules.ALREADY_IN_POOL_FAILURE, "目标投资池已锁定");
        });
    }

    /** 受 Excel 保护而跳过的组不能给下一组提供已入池状态 */
    @Test
    public void scheduledDoesNotReserveExcelProtectedGroup() {
        Fixture fixture = new Fixture();
        InvestmentPoolBo linked = fixture.withLinkedPool();
        PoolRelationBo linkage = fixture.batch.queryPoolRelations().get(0);
        PoolRelationBo mutex = new PoolRelationBo();
        mutex.setPoolId(linked.getId());
        mutex.setRelationPoolId(11L);
        mutex.setRelationType("in_mutex");
        when(fixture.batch.queryPoolRelations()).thenReturn(Arrays.asList(linkage, mutex));
        InvestmentPoolBo protectedPool = new InvestmentPoolBo();
        protectedPool.setId(11L);
        protectedPool.setStatus("enabled");
        protectedPool.setPoolCategory("bond");
        when(fixture.pools.queryPoolList()).thenReturn(Arrays.asList(fixture.target, linked, protectedPool));
        Row existing = new Row();
        existing.setSecurityCode("B1");
        existing.setPoolId(protectedPool.getId());
        when(fixture.batch.queryActiveStates(anyList())).thenReturn(Collections.singletonList(existing));
        when(fixture.adjust.queryExcelProtectedPoolIds("B1")).thenReturn(Collections.singletonList(protectedPool.getId()));
        AdjustCheckReq direct = request("B1");
        direct.getItems().get(0).setTargetPoolId(linked.getId());

        // 先让配套调出受保护的请求失败，再校验另一组是否仍能补入联动池
        List<AdjustCheckDto> results = fixture.scheduled(
                Arrays.asList(direct, request("B1")), "20261118", Collections.emptySet());

        assertThat(results.get(0).getItems()).hasSize(2).last().satisfies(item -> {
            assertThat(item.isCanAdjust()).isFalse();
            assertThat(item.getFailReasons()).containsExactly("涉及 Excel 导入保护池，跳过本组调库");
        });
        assertThat(results.get(1).getItems()).extracting(AdjustCheckDto.CheckResultItem::getTargetPoolId)
                .containsExactly(9L, linked.getId());
    }

    /** 构建只包含一个目标池的单券请求 */
    private AdjustCheckReq request(String code) {
        AdjustCheckReq request = new AdjustCheckReq();
        request.setSecurityCode(code);
        AdjustCheckReq.CheckItem item = new AdjustCheckReq.CheckItem();
        item.setTargetPoolId(9L);
        item.setAdjustMode(AdjustMode.IN.getCode());
        request.setItems(Collections.singletonList(item));
        return request;
    }

    /** 创建普通债主档 */
    private static SecurityInfoBo bond(String code) {
        SecurityInfoBo security = new SecurityInfoBo();
        security.setWindCode(code);
        security.setSecurityType("mtn");
        security.setIssuerCode("ISSUER");
        return security;
    }

    /** 使用实际规则服务和可计数的 Mapper 模拟数据 */
    private static final class Fixture {
        private final BatchSecurityCheckService service = new BatchSecurityCheckService();
        private final BatchSecurityCheckMapper batch = mock(BatchSecurityCheckMapper.class);
        private final SecurityPoolAdjustMapper adjust = mock(SecurityPoolAdjustMapper.class);
        private final InvestmentPoolMapper pools = mock(InvestmentPoolMapper.class);
        private final SecurityMarketMapper market = mock(SecurityMarketMapper.class);
        private final InvestmentPoolBo target = new InvestmentPoolBo();

        private Fixture() {
            ReflectionTestUtils.setField(service, "batchSecurityCheckMapper", batch);
            ReflectionTestUtils.setField(service, "securityPoolAdjustMapper", adjust);
            AutoAdjustTestSupport.bindExcelExclusion(service);
            ReflectionTestUtils.setField(service, "investmentPoolMapper", pools);
            ReflectionTestUtils.setField(service, "securityMarketMapper", market);
            AbsIdentityService identity = new AbsIdentityService();
            ReflectionTestUtils.setField(service, "absIdentityService", identity);
            SecurityPoolCheckRules rules = new SecurityPoolCheckRules(adjust, null, mock(FlowMapper.class), null, identity, null,
                    mock(RatingDowngradeChecker.class), false);
            ReflectionTestUtils.setField(service, "securityPoolCheckRules", rules);
            target.setId(9L);
            target.setStatus("enabled");
            target.setPoolCategory("bond");
            target.setPoolType("observe");
            target.setMarketCodes("[\"NIB\"]");
            target.setVarietyCodes("[\"bond\"]");
            when(pools.queryPoolList()).thenReturn(Collections.singletonList(target));
            Row category = new Row();
            category.setSecurityType("mtn");
            category.setCategoryType("bond");
            when(batch.queryCategories()).thenReturn(Collections.singletonList(category));
            when(batch.querySecurities(anyList())).thenAnswer(call -> {
                List<String> codes = call.getArgument(0);
                return codes.stream().map(SecurityPoolBatchCheckTest::bond).collect(Collectors.toList());
            });
            when(market.queryMarketMappingList(anyList())).thenAnswer(call -> {
                List<String> codes = call.getArgument(0);
                return codes.stream().map(code -> {
                    SecurityMarketMappingDto mapping = new SecurityMarketMappingDto();
                    mapping.setWindCode(code);
                    mapping.setRawMarketCode("NIB");
                    return mapping;
                }).collect(Collectors.toList());
            });
            when(batch.queryScheduledSecurities(anyList())).thenAnswer(call -> {
                List<String> codes = call.getArgument(0);
                return codes.stream().map(code -> {
                    ScheduledSecurity security = new ScheduledSecurity();
                    security.setWindCode(code);
                    security.setSecurityType("mtn");
                    security.setIssuerCode("ISSUER");
                    security.setEligibleForFollow(true);
                    return security;
                }).collect(Collectors.toList());
            });
        }

        /**
         * 获取各市场代码的校验明细，供只关注校验结果的断言使用
         *
         * @param requests 直接候选请求
         * @param cutoff 本轮摘牌日门槛
         * @param excel 来自 Excel 主体决定的请求
         * @return 与实际市场代码校验顺序一致的明细列表
         */
        private List<AdjustCheckDto> scheduled(List<AdjustCheckReq> requests, String cutoff, Set<AdjustCheckReq> excel) {
            return service.checkCompanyFollowBatch(requests, cutoff, excel).stream()
                    .map(check -> check.result).collect(Collectors.toList());
        }

        /** 模拟一组债券各市场代码之间的同券关系 */
        private void relateMarkets(String... codes) {
            when(batch.queryRelatedCodes(anyList(), anyList())).thenAnswer(call -> {
                List<String> requested = call.getArgument(0);
                return Arrays.stream(codes).filter(requested::contains)
                        .flatMap(source -> Arrays.stream(codes).filter(related -> !source.equals(related))
                                .map(related -> {
                                    Row row = new Row();
                                    row.setSecurityCode(source);
                                    row.setRelatedCode(related);
                                    return row;
                                }))
                        .collect(Collectors.toList());
            });
        }

        /** 为目标池配置一个联动调入池 */
        private InvestmentPoolBo withLinkedPool() {
            InvestmentPoolBo linked = new InvestmentPoolBo();
            linked.setId(10L);
            linked.setStatus("enabled");
            linked.setPoolCategory("bond");
            linked.setPoolType("observe");
            PoolRelationBo relation = new PoolRelationBo();
            relation.setPoolId(target.getId());
            relation.setRelationPoolId(linked.getId());
            relation.setRelationType("in_linked");
            when(pools.queryPoolList()).thenReturn(Arrays.asList(target, linked));
            when(batch.queryPoolRelations()).thenReturn(Collections.singletonList(relation));
            return linked;
        }
    }
}
