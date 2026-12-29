package com.znty.rrs.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.znty.rrs.common.enums.MarketCode;
import com.znty.rrs.common.enums.TempOprtSource;
import com.znty.rrs.common.enums.TempStatus;
import com.znty.rrs.common.util.CreditBondRemainTermUtil;
import com.znty.rrs.entity.bo.AdjustSecuritySnapshotBo;
import com.znty.rrs.entity.bo.IpAdjustLogBo;
import com.znty.rrs.entity.bo.IpPoolStatusBo;
import com.znty.rrs.entity.bo.InvestmentPoolBo;
import com.znty.rrs.entity.bo.SecurityInfoBo;
import com.znty.rrs.entity.bo.TempSecurityCodeBo;
import com.znty.rrs.entity.common.SecurityMarketDto;
import com.znty.rrs.entity.securitypooladjust.SecurityInfoDetailDto;
import com.znty.rrs.entity.tempsecuritycode.TempSecurityCodeDto;
import com.znty.rrs.entity.tempsecuritycode.TempSecurityCodeReq;
import com.znty.rrs.exception.BizException;
import com.znty.rrs.mapper.SecurityPoolAdjustMapper;
import com.znty.rrs.mapper.CrmwPoolAdjustMapper;
import com.znty.rrs.mapper.TempSecurityCodeMapper;
import java.text.SimpleDateFormat;
import java.util.Collections;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.List;
import org.junit.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.doAnswer;

/** 临时代码管理服务测试。 */
public class TempSecurityCodeServiceTest {

    /** 验证发行主体弹窗查询在传信用代码或命中满 100 条时不补查 AIS 主体表，否则补查去重 */
    @Test
    public void queryIssuerOptionListShouldFallbackOnlyWhenNeeded() {
        TempSecurityCodeMapper mapper = mock(TempSecurityCodeMapper.class);
        TempSecurityCodeService service = buildService(mapper, mock(SecurityPoolAdjustMapper.class));

        TempSecurityCodeReq.IssuerQueryReq regReq = new TempSecurityCodeReq.IssuerQueryReq();
        regReq.setRegisterNumber("9131");
        when(mapper.queryIssuerOptionList(regReq)).thenReturn(Collections.emptyList());
        assertThat(service.queryIssuerOptionList(regReq)).isEmpty();
        verify(mapper, never()).queryFallbackIssuerOptionList(any());

        TempSecurityCodeReq.IssuerQueryReq fullReq = new TempSecurityCodeReq.IssuerQueryReq();
        List<TempSecurityCodeDto.IssuerOption> fullList = new ArrayList<>();
        for (int i = 0; i < 100; i++) {
            TempSecurityCodeDto.IssuerOption item = new TempSecurityCodeDto.IssuerOption();
            item.setCompanyCode("C" + i);
            fullList.add(item);
        }
        when(mapper.queryIssuerOptionList(fullReq)).thenReturn(fullList);
        assertThat(service.queryIssuerOptionList(fullReq)).hasSize(100);
        verify(mapper, never()).queryFallbackIssuerOptionList(any());

        TempSecurityCodeReq.IssuerQueryReq shortReq = new TempSecurityCodeReq.IssuerQueryReq();
        shortReq.setCompanyFullName("境外");
        TempSecurityCodeDto.IssuerOption existing = new TempSecurityCodeDto.IssuerOption();
        existing.setCompanyCode("C10001");
        existing.setCompanyFullName("Wind主体");
        TempSecurityCodeDto.IssuerOption duplicate = new TempSecurityCodeDto.IssuerOption();
        duplicate.setCompanyCode("C10001");
        duplicate.setCompanyFullName("AIS重复主体");
        TempSecurityCodeDto.IssuerOption offshore = new TempSecurityCodeDto.IssuerOption();
        offshore.setCompanyCode("OFF001");
        offshore.setCompanyFullName("境外特殊债主体");
        when(mapper.queryIssuerOptionList(shortReq)).thenReturn(Collections.singletonList(existing));
        when(mapper.queryFallbackIssuerOptionList(shortReq)).thenReturn(Arrays.asList(duplicate, offshore));

        List<TempSecurityCodeDto.IssuerOption> merged = service.queryIssuerOptionList(shortReq);
        assertThat(merged).extracting(TempSecurityCodeDto.IssuerOption::getCompanyCode)
                .containsExactly("C10001", "OFF001");
        assertThat(merged.get(0).getCompanyFullName()).isEqualTo("Wind主体");
    }

    /** 验证新增临时代码时只查一次主体内评分，并同步写入证券主档 */
    @Test
    public void addTempSecurityCodeShouldSyncSecurityInfo() throws Exception {
        TempSecurityCodeMapper mapper = mock(TempSecurityCodeMapper.class);
        SecurityPoolAdjustMapper adjustMapper = mock(SecurityPoolAdjustMapper.class);
        TempSecurityCodeService service = buildService(mapper, adjustMapper);
        TempSecurityCodeReq req = buildAddReq();
        TempSecurityCodeDto.CompanyOption company = new TempSecurityCodeDto.CompanyOption();
        company.setCompanyCode("C10001");
        company.setFullName("某交投集团");
        when(mapper.queryCompanyByCode("C10001")).thenReturn(company);
        when(mapper.queryCompanyInnerRating("C10001")).thenReturn("2+");
        when(mapper.querySecurityTypeCount("mtn")).thenReturn(1);
        when(mapper.queryTempSecurityCodeCount("TMP001", null)).thenReturn(0);
        when(mapper.querySecurityInfoCount("TMP001")).thenReturn(0);

        service.addTempSecurityCode(req);

        ArgumentCaptor<TempSecurityCodeBo> captor = ArgumentCaptor.forClass(TempSecurityCodeBo.class);
        verify(mapper).addSecurityInfo(captor.capture(), eq(req));
        verify(mapper).queryCompanyInnerRating("C10001");
        assertThat(captor.getValue().getInnerIssuerRating()).isEqualTo("2+");
        assertThat(captor.getValue().getSecurityCode()).isEqualTo("TMP001");
        assertThat(captor.getValue().getSecId()).isEqualTo("TEMP_TMP001");
        ArgumentCaptor<TempSecurityCodeBo> tempCaptor = ArgumentCaptor.forClass(TempSecurityCodeBo.class);
        verify(mapper).addTempSecurityCode(tempCaptor.capture());
        assertThat(tempCaptor.getValue().getSecId()).isEqualTo(captor.getValue().getSecId());
        assertThat(captor.getValue().getTempSecurityFullName()).isEqualTo("某基建集团有限公司临时中期票据");
        assertThat(captor.getValue().getTempSecurityShortName()).isEqualTo("某基建集团临时中票");
        assertThat(captor.getValue().getSecurityMarket()).isEqualTo(MarketCode.NIB.getCode());
        assertThat(captor.getValue().getTempCompanyCode()).isEqualTo("C10001");
        assertThat(captor.getValue().getSecuritySource()).isEqualTo("temporary");
        assertThat(captor.getValue().getDateExistsStr())
                .isEqualTo(CreditBondRemainTermUtil.calculateRemainTermFromToday(captor.getValue().getTempMaturityDate()));
    }

    /** 验证 ABS 新增时发行人写 abs_issuer/abs_issuer_code、权益人写 issuer/issuer_code，且两者均非必填 */
    @Test
    public void addAbsTempSecurityCodeShouldMapAbsIssuerAndRightsHolderAndAllowEmpty() throws Exception {
        TempSecurityCodeMapper mapper = mock(TempSecurityCodeMapper.class);
        SecurityPoolAdjustMapper adjustMapper = mock(SecurityPoolAdjustMapper.class);
        TempSecurityCodeService service = buildService(mapper, adjustMapper);
        when(mapper.querySecurityTypeCount("abs")).thenReturn(1);
        when(mapper.queryTempSecurityCodeCount("TMP_ABS_1", null)).thenReturn(0);
        when(mapper.queryTempSecurityCodeCount("TMP_ABS_2", null)).thenReturn(0);
        when(mapper.querySecurityInfoCount("TMP_ABS_1")).thenReturn(0);
        when(mapper.querySecurityInfoCount("TMP_ABS_2")).thenReturn(0);

        TempSecurityCodeDto.CompanyOption spv = new TempSecurityCodeDto.CompanyOption();
        spv.setCompanyCode("SPV10001");
        spv.setFullName("某信托计划管理人有限公司");
        TempSecurityCodeDto.CompanyOption holder = new TempSecurityCodeDto.CompanyOption();
        holder.setCompanyCode("C10008");
        holder.setFullName("某资产管理股份有限公司");
        when(mapper.queryCompanyByCode("SPV10001")).thenReturn(spv);
        when(mapper.queryCompanyByCode("C10008")).thenReturn(holder);
        when(mapper.queryCompanyInnerRating("C10008")).thenReturn("1");

        TempSecurityCodeReq req = buildAddReq();
        req.setTempSecurityCode("TMP_ABS_1");
        req.setTempSecurityType("abs");
        req.setTempCompanyCode("SPV10001");
        req.setRightsHolderCode("C10008");
        service.addTempSecurityCode(req);

        ArgumentCaptor<TempSecurityCodeBo> tempCaptor = ArgumentCaptor.forClass(TempSecurityCodeBo.class);
        verify(mapper).addTempSecurityCode(tempCaptor.capture());
        assertThat(tempCaptor.getValue().getTempAbsIssuerCode()).isEqualTo("SPV10001");
        assertThat(tempCaptor.getValue().getTempAbsIssuer()).isEqualTo("某信托计划管理人有限公司");
        assertThat(tempCaptor.getValue().getTempRightsHolderCode()).isEqualTo("C10008");
        assertThat(tempCaptor.getValue().getTempRightsHolder()).isEqualTo("某资产管理股份有限公司");

        ArgumentCaptor<TempSecurityCodeBo> secCaptor = ArgumentCaptor.forClass(TempSecurityCodeBo.class);
        verify(mapper).addSecurityInfo(secCaptor.capture(), eq(req));
        assertThat(secCaptor.getValue().getAbsIssuerCode()).isEqualTo("SPV10001");
        assertThat(secCaptor.getValue().getAbsIssuer()).isEqualTo("某信托计划管理人有限公司");
        assertThat(secCaptor.getValue().getIssuerCode()).isEqualTo("C10008");
        assertThat(secCaptor.getValue().getIssuer()).isEqualTo("某资产管理股份有限公司");
        assertThat(secCaptor.getValue().getInnerIssuerRating()).isEqualTo("1");

        // 发行人与权益人均留空时仍可新增成功
        TempSecurityCodeReq emptyReq = buildAddReq();
        emptyReq.setTempSecurityCode("TMP_ABS_2");
        emptyReq.setTempSecurityType("abs");
        emptyReq.setTempCompanyCode("");
        emptyReq.setRightsHolderCode("");
        service.addTempSecurityCode(emptyReq);

        ArgumentCaptor<TempSecurityCodeBo> emptyCaptor = ArgumentCaptor.forClass(TempSecurityCodeBo.class);
        verify(mapper).addSecurityInfo(emptyCaptor.capture(), eq(emptyReq));
        assertThat(emptyCaptor.getValue().getAbsIssuerCode()).isNull();
        assertThat(emptyCaptor.getValue().getIssuerCode()).isNull();
        assertThat(emptyCaptor.getValue().getInnerIssuerRating()).isNull();
    }

    /** 验证临时证券全称、简称和发行日期均为空时仍可正常新增 */
    @Test
    public void addTempSecurityCodeShouldAllowEmptyNamesAndIssueDate() throws Exception {
        TempSecurityCodeMapper mapper = mock(TempSecurityCodeMapper.class);
        SecurityPoolAdjustMapper adjustMapper = mock(SecurityPoolAdjustMapper.class);
        TempSecurityCodeService service = buildService(mapper, adjustMapper);
        TempSecurityCodeReq req = buildAddReq();
        req.setTempSecurityFullName(null);
        req.setTempSecurityShortName("");
        req.setTempIssueDate(null);

        TempSecurityCodeDto.CompanyOption company = new TempSecurityCodeDto.CompanyOption();
        company.setCompanyCode("C10001");
        company.setFullName("某基础设施建设投资集团有限公司");
        when(mapper.queryCompanyByCode("C10001")).thenReturn(company);
        when(mapper.querySecurityTypeCount("mtn")).thenReturn(1);
        when(mapper.queryTempSecurityCodeCount("TMP001", null)).thenReturn(0);
        when(mapper.querySecurityInfoCount("TMP001")).thenReturn(0);

        service.addTempSecurityCode(req);

        ArgumentCaptor<TempSecurityCodeBo> captor = ArgumentCaptor.forClass(TempSecurityCodeBo.class);
        verify(mapper).addSecurityInfo(captor.capture(), eq(req));
        assertThat(captor.getValue().getTempSecurityFullName()).isNull();
        assertThat(captor.getValue().getTempSecurityShortName()).isEmpty();
        assertThat(captor.getValue().getTempIssueDate()).isNull();
    }

    /** 验证新增临时代码时将担保人及八个债券标志持久化写入临时代码表 */
    @Test
    public void addTempSecurityCodeShouldPersistGuarantorAndBondFlagsToTempTable() throws Exception {
        TempSecurityCodeMapper mapper = mock(TempSecurityCodeMapper.class);
        SecurityPoolAdjustMapper adjustMapper = mock(SecurityPoolAdjustMapper.class);
        TempSecurityCodeService service = buildService(mapper, adjustMapper);
        when(mapper.querySecurityTypeCount("mtn")).thenReturn(1);
        when(mapper.queryTempSecurityCodeCount("TMP_FLAG_1", null)).thenReturn(0);
        when(mapper.querySecurityInfoCount("TMP_FLAG_1")).thenReturn(0);

        TempSecurityCodeDto.CompanyOption issuer = new TempSecurityCodeDto.CompanyOption();
        issuer.setCompanyCode("C10001");
        issuer.setFullName("某省交通投资集团有限公司");
        TempSecurityCodeDto.CompanyOption guarantor = new TempSecurityCodeDto.CompanyOption();
        guarantor.setCompanyCode("C10002");
        guarantor.setFullName("某城市投资开发建设有限公司");
        when(mapper.queryCompanyByCode("C10001")).thenReturn(issuer);
        when(mapper.queryCompanyByCode("C10002")).thenReturn(guarantor);

        TempSecurityCodeReq req = buildAddReq();
        req.setTempSecurityCode("TMP_FLAG_1");
        req.setGuarantFlag(1);
        req.setGuarantorId("C10002");
        req.setYxFlag(1);
        req.setCjFlag(0);
        req.setPrivateFlag(1);
        req.setInrightFlag(null);
        req.setRepurchaseFlag(1);
        req.setRedemptionFlag(0);
        req.setStdCreditFlag(1);
        service.addTempSecurityCode(req);

        ArgumentCaptor<TempSecurityCodeBo> tempCaptor = ArgumentCaptor.forClass(TempSecurityCodeBo.class);
        verify(mapper).addTempSecurityCode(tempCaptor.capture());
        TempSecurityCodeBo saved = tempCaptor.getValue();
        assertThat(saved.getGuarantFlag()).isEqualTo(1);
        assertThat(saved.getGuarantorId()).isEqualTo("C10002");
        assertThat(saved.getGuarantor()).isEqualTo("某城市投资开发建设有限公司");
        assertThat(saved.getYxFlag()).isEqualTo(1);
        assertThat(saved.getCjFlag()).isEqualTo(0);
        assertThat(saved.getPrivateFlag()).isEqualTo(1);
        assertThat(saved.getInrightFlag()).isEqualTo(0);
        assertThat(saved.getRepurchaseFlag()).isEqualTo(1);
        assertThat(saved.getRedemptionFlag()).isEqualTo(0);
        assertThat(saved.getStdCreditFlag()).isEqualTo(1);
    }

    /** 验证 CRMW 仅有流程中申请时换码并补快照，不立即出入池。 */
    @Test
    public void editTempSecurityCodeToUpdatedShouldOnlyReplacePendingLogs() {
        TempSecurityCodeMapper mapper = mock(TempSecurityCodeMapper.class);
        SecurityPoolAdjustMapper adjustMapper = mock(SecurityPoolAdjustMapper.class);
        TempSecurityCodeService service = buildService(mapper, adjustMapper);
        TempSecurityCodeReq req = buildUpdateReq();
        TempSecurityCodeBo oldBo = buildOldBo();
        when(mapper.queryTempSecurityCodeById(1L)).thenReturn(oldBo);
        when(mapper.queryFormalSecurityByCode("110001.IB", false)).thenReturn(buildFormalSecurityOption());
        IpAdjustLogBo pending = new IpAdjustLogBo();
        pending.setId(10L);
        pending.setSecurityCode("TMP001");
        pending.setSecurityType("mtn");
        pending.setTargetPoolId(200L);
        pending.setPoolType("crmw");
        pending.setCrmwScode("K.IB");
        pending.setCrmwStype("crmw");
        pending.setAuditStatus("00");
        pending.setAdjustMode("调入");
        pending.setAdjustBatchNo("ORIGINAL");
        when(mapper.queryCrmwPendingLogList(any(TempSecurityCodeBo.class)))
                .thenReturn(Collections.singletonList(pending));
        when(mapper.queryPendingAdjustLogCrmwReferenceIdList(any(TempSecurityCodeBo.class)))
                .thenReturn(Collections.<Long>emptyList());
        when(mapper.queryActivePoolStatusList(any(TempSecurityCodeBo.class)))
                .thenReturn(Collections.<IpPoolStatusBo>emptyList());
        when(mapper.queryPoolStatusCrmwReferenceIdList(any(TempSecurityCodeBo.class)))
                .thenReturn(Collections.<Long>emptyList());
        when(mapper.queryActiveCrmwPoolStatusList(any(TempSecurityCodeBo.class)))
                .thenReturn(Collections.<IpPoolStatusBo>emptyList());
        when(mapper.queryCrmwPoolStatusCrmwReferenceIdList(any(TempSecurityCodeBo.class)))
                .thenReturn(Collections.<Long>emptyList());
        when(mapper.editTempSecurityCodeToUpdated(any(TempSecurityCodeBo.class))).thenReturn(1);

        service.editTempSecurityCodeToUpdated(req);

        verify(mapper).editConversionPendingLog(any(IpAdjustLogBo.class), eq("TMP001"));
        verify(mapper, times(2)).addTempSecurityCodeUpdateLog(any(TempSecurityCodeBo.class));
        // 在途场景不写业务出入库
        verify(adjustMapper, never()).addAdjustLog(any(IpAdjustLogBo.class));
        verify(adjustMapper, never()).addPoolStatus(any(IpAdjustLogBo.class));
        verify(mapper, never()).deletePoolStatusSoftById(anyLong(), any(Date.class));
        verify(mapper).editTempSecurityInfoToDisabled(any(TempSecurityCodeBo.class));
        verify(mapper).editTempSecurityCodeToUpdated(any(TempSecurityCodeBo.class));
    }

    /** 验证已在池时生成临时出库 + 正式入库业务日志。 */
    @Test
    public void editTempSecurityCodeToUpdatedShouldOutAndInWhenInPool() {
        TempSecurityCodeMapper mapper = mock(TempSecurityCodeMapper.class);
        SecurityPoolAdjustMapper adjustMapper = mock(SecurityPoolAdjustMapper.class);
        TempSecurityCodeService service = buildService(mapper, adjustMapper);
        TempSecurityCodeReq req = buildUpdateReq();
        TempSecurityCodeBo oldBo = buildOldBo();
        IpPoolStatusBo poolStatus = buildPoolStatus();
        when(mapper.queryTempSecurityCodeById(1L)).thenReturn(oldBo);
        when(mapper.queryFormalSecurityByCode("110001.IB", false)).thenReturn(buildFormalSecurityOption());
        when(mapper.queryPendingAdjustLogSecurityReferenceIdList(any(TempSecurityCodeBo.class)))
                .thenReturn(Collections.<Long>emptyList());
        when(mapper.queryPendingAdjustLogCrmwReferenceIdList(any(TempSecurityCodeBo.class)))
                .thenReturn(Collections.<Long>emptyList());
        when(mapper.queryActivePoolStatusList(any(TempSecurityCodeBo.class)))
                .thenReturn(Collections.singletonList(poolStatus));
        when(mapper.queryPoolStatusCrmwReferenceIdList(any(TempSecurityCodeBo.class)))
                .thenReturn(Collections.<Long>emptyList());
        when(mapper.queryActiveCrmwPoolStatusList(any(TempSecurityCodeBo.class)))
                .thenReturn(Collections.<IpPoolStatusBo>emptyList());
        when(mapper.queryCrmwPoolStatusCrmwReferenceIdList(any(TempSecurityCodeBo.class)))
                .thenReturn(Collections.<Long>emptyList());
        when(mapper.queryActivePoolStatusCount("110001.IB", "mtn", 100L)).thenReturn(0);
        when(mapper.editTempSecurityCodeToUpdated(any(TempSecurityCodeBo.class))).thenReturn(1);

        service.editTempSecurityCodeToUpdated(req);

        // 出库 + 入库 两条调库日志
        verify(adjustMapper, times(2)).addAdjustLog(any(IpAdjustLogBo.class));
        verify(mapper).deleteOrdinaryPoolStatusForConversion(eq(88L), any(Date.class));
        verify(adjustMapper).addPoolStatus(any(IpAdjustLogBo.class));
        ArgumentCaptor<IpAdjustLogBo> logCaptor = ArgumentCaptor.forClass(IpAdjustLogBo.class);
        verify(adjustMapper, times(2)).addAdjustLog(logCaptor.capture());
        assertThat(logCaptor.getAllValues().get(0).getAdjustReason())
                .isEqualTo("债券临时代码调出（临时代码：TMP001；正式代码：110001.IB）");
        assertThat(logCaptor.getAllValues().get(0).getAdjustAdvice())
                .isEqualTo(logCaptor.getAllValues().get(0).getAdjustReason());
        assertThat(logCaptor.getAllValues().get(0).getAdjustMode()).isEqualTo("调出");
        assertThat(logCaptor.getAllValues().get(1).getSecurityCode()).isEqualTo("110001.IB");
        assertThat(logCaptor.getAllValues().get(1).getAdjustMode()).isEqualTo("调入");
        assertThat(logCaptor.getAllValues().get(1).getAdjustReason())
                .isEqualTo("研究建议（代码替换：TMP001→110001.IB；本条正式代码：110001.IB）");
        assertThat(logCaptor.getAllValues().get(1).getAdjustAdvice())
                .isEqualTo(logCaptor.getAllValues().get(1).getAdjustReason());
    }

    /** 验证正式码已在池时只出不入。 */
    @Test
    public void editTempSecurityCodeToUpdatedShouldOnlyOutWhenFormalAlreadyInPool() {
        TempSecurityCodeMapper mapper = mock(TempSecurityCodeMapper.class);
        SecurityPoolAdjustMapper adjustMapper = mock(SecurityPoolAdjustMapper.class);
        TempSecurityCodeService service = buildService(mapper, adjustMapper);
        TempSecurityCodeReq req = buildUpdateReq();
        when(mapper.queryTempSecurityCodeById(1L)).thenReturn(buildOldBo());
        when(mapper.queryFormalSecurityByCode("110001.IB", false)).thenReturn(buildFormalSecurityOption());
        when(mapper.queryPendingAdjustLogSecurityReferenceIdList(any(TempSecurityCodeBo.class)))
                .thenReturn(Collections.<Long>emptyList());
        when(mapper.queryPendingAdjustLogCrmwReferenceIdList(any(TempSecurityCodeBo.class)))
                .thenReturn(Collections.<Long>emptyList());
        when(mapper.queryActivePoolStatusList(any(TempSecurityCodeBo.class)))
                .thenReturn(Collections.singletonList(buildPoolStatus()));
        when(mapper.queryPoolStatusCrmwReferenceIdList(any(TempSecurityCodeBo.class)))
                .thenReturn(Collections.<Long>emptyList());
        when(mapper.queryActiveCrmwPoolStatusList(any(TempSecurityCodeBo.class)))
                .thenReturn(Collections.<IpPoolStatusBo>emptyList());
        when(mapper.queryCrmwPoolStatusCrmwReferenceIdList(any(TempSecurityCodeBo.class)))
                .thenReturn(Collections.<Long>emptyList());
        // 正式已在池
        IpPoolStatusBo formalStatus = buildPoolStatus();
        formalStatus.setSecurityCode("110001.IB");
        when(mapper.queryFormalGroupPoolStatusList(any())).thenReturn(Collections.singletonList(formalStatus));
        when(mapper.editTempSecurityCodeToUpdated(any(TempSecurityCodeBo.class))).thenReturn(1);

        service.editTempSecurityCodeToUpdated(req);

        // 仅出库一条
        verify(adjustMapper, times(1)).addAdjustLog(any(IpAdjustLogBo.class));
        verify(mapper).deleteOrdinaryPoolStatusForConversion(eq(88L), any(Date.class));
        verify(adjustMapper, never()).addPoolStatus(any(IpAdjustLogBo.class));
    }

    /** 已成功关联的正式代码在人工确认时直接报错，不再查询日志或执行转换 */
    @Test
    public void manualConversionShouldRejectAssociatedFormalCodeBeforeConversion() {
        TempSecurityCodeMapper mapper = mock(TempSecurityCodeMapper.class);
        TempSecurityCodeService service = buildService(mapper, mock(SecurityPoolAdjustMapper.class));
        when(mapper.queryTempSecurityCodeById(1L)).thenReturn(buildOldBo());
        when(mapper.queryFormalSecurityByCode("110001.IB", false)).thenReturn(buildFormalSecurityOption());
        TempSecurityCodeBo associated = new TempSecurityCodeBo();
        associated.setId(2L);
        associated.setTempSecurityCode("TMP002");
        when(mapper.queryAssociatedTempSecurityCode("110001.IB", 1L)).thenReturn(associated);

        assertThatThrownBy(() -> service.editTempSecurityCodeToUpdated(buildUpdateReq()))
                .isInstanceOf(BizException.class).hasMessageContaining("不能重复关联", "110001.IB", "TMP002", "2");
        verify(mapper).queryAssociatedTempSecurityCode("110001.IB", 1L);
        verify(mapper, never()).queryFormalSecurityAdjustHistory(any());
        verify(mapper, never()).queryOrdinaryConversionPoolIdList(any());
        verify(mapper, never()).editTempSecurityCodeToUpdated(any());
        verify(mapper, never()).addTempSecurityCodeUpdateLog(any());
        verify(mapper, never()).editTempSecurityInfoToDisabled(any());
    }

    /** 定时任务不能将另一个临时代码转正到已被占用的正式代码 */
    @Test
    public void jobConversionShouldRejectAssociatedFormalCodeBeforeConversion() {
        TempSecurityCodeMapper mapper = mock(TempSecurityCodeMapper.class);
        TempSecurityCodeService service = buildService(mapper, mock(SecurityPoolAdjustMapper.class));
        TempSecurityCodeBo oldBo = buildOldBo();
        oldBo.setSecurityCode("110001.IB");
        when(mapper.queryTempSecurityCodeById(1L)).thenReturn(oldBo);
        when(mapper.queryFormalSecurityByCode("110001.IB", false)).thenReturn(buildFormalSecurityOption());
        TempSecurityCodeBo associated = new TempSecurityCodeBo();
        associated.setId(2L);
        associated.setTempSecurityCode("TMP002");
        when(mapper.queryAssociatedTempSecurityCode("110001.IB", 1L)).thenReturn(associated);

        assertThatThrownBy(() -> service.editTempSecurityCodeToUpdatedByJob(1L))
                .isInstanceOf(BizException.class).hasMessageContaining("不能重复关联", "TMP002");
        verify(mapper, never()).queryFormalSecurityAdjustHistory(any());
        verify(mapper, never()).editTempSecurityCodeToUpdated(any());
    }

    /** 正式证券已有日志时，在读取转换计划及写入任何业务记录之前拒绝更新。 */
    @Test
    public void manualConversionShouldRejectFormalAdjustHistoryBeforeConversion() {
        TempSecurityCodeMapper mapper = mock(TempSecurityCodeMapper.class);
        SecurityPoolAdjustMapper adjustMapper = mock(SecurityPoolAdjustMapper.class);
        TempSecurityCodeService service = buildService(mapper, adjustMapper);
        when(mapper.queryTempSecurityCodeById(1L)).thenReturn(buildOldBo());
        when(mapper.queryFormalSecurityByCode("110001.IB", false)).thenReturn(buildFormalSecurityOption());
        IpAdjustLogBo history = new IpAdjustLogBo();
        history.setId(27L);
        history.setSecurityCode("110001.IB");
        when(mapper.queryFormalSecurityAdjustHistory(Collections.singletonList("110001.IB"))).thenReturn(history);

        assertThatThrownBy(() -> service.editTempSecurityCodeToUpdated(buildUpdateReq()))
                .isInstanceOf(BizException.class).hasMessageContaining("已有调库操作记录", "110001.IB", "27");
        verify(mapper, never()).queryOrdinaryConversionPoolIdList(any());
        verify(mapper, never()).editTempSecurityCodeToUpdated(any());
        verify(mapper, never()).addTempSecurityCodeUpdateLog(any());
        verify(mapper, never()).editTempSecurityInfoToDisabled(any());
        verify(adjustMapper, never()).addAdjustLog(any());
    }

    /** 临时证券没有业务引用时，也检查同券其他市场代码，并对重复代码去重。 */
    @Test
    public void conversionShouldRejectRelatedMarketHistoryWithoutTemporaryBusiness() {
        TempSecurityCodeMapper mapper = mock(TempSecurityCodeMapper.class);
        TempSecurityCodeService service = buildService(mapper, mock(SecurityPoolAdjustMapper.class));
        when(mapper.queryTempSecurityCodeById(1L)).thenReturn(buildOldBo());
        when(mapper.queryFormalSecurityByCode("110001.IB", false)).thenReturn(buildFormalSecurityOption());
        SecurityMarketService markets = (SecurityMarketService) ReflectionTestUtils.getField(service, "securityMarketService");
        SecurityMarketDto selected = new SecurityMarketDto();
        selected.setWindCode("110001.IB");
        SecurityMarketDto related = new SecurityMarketDto();
        related.setWindCode("110001.SH");
        when(markets.queryRelatedMarketCodes("110001.IB")).thenReturn(Arrays.asList(selected, related, related));
        IpAdjustLogBo history = new IpAdjustLogBo();
        history.setId(28L);
        history.setSecurityCode("110001.SH");
        when(mapper.queryFormalSecurityAdjustHistory(Arrays.asList("110001.IB", "110001.SH"))).thenReturn(history);

        assertThatThrownBy(() -> service.editTempSecurityCodeToUpdated(buildUpdateReq()))
                .isInstanceOf(BizException.class).hasMessageContaining("已有调库操作记录", "110001.SH", "28");
        verify(mapper, never()).queryOrdinaryConversionPoolIdList(any());
        verify(mapper, never()).editTempSecurityCodeToUpdated(any());
    }

    /** 债券临时代码定时转正与人工转正使用同一前置日志判断。 */
    @Test
    public void jobConversionShouldRejectFormalAdjustHistoryBeforeConversion() {
        TempSecurityCodeMapper mapper = mock(TempSecurityCodeMapper.class);
        TempSecurityCodeService service = buildService(mapper, mock(SecurityPoolAdjustMapper.class));
        TempSecurityCodeBo oldBo = buildOldBo();
        oldBo.setSecurityCode("110001.IB");
        when(mapper.queryTempSecurityCodeById(1L)).thenReturn(oldBo);
        when(mapper.queryFormalSecurityByCode("110001.IB", false)).thenReturn(buildFormalSecurityOption());
        IpAdjustLogBo history = new IpAdjustLogBo();
        history.setId(29L);
        history.setSecurityCode("110001.IB");
        when(mapper.queryFormalSecurityAdjustHistory(Collections.singletonList("110001.IB"))).thenReturn(history);

        assertThatThrownBy(() -> service.editTempSecurityCodeToUpdatedByJob(1L))
                .isInstanceOf(BizException.class).hasMessageContaining("已有调库操作记录", "110001.IB");
        verify(mapper, never()).queryOrdinaryConversionPoolIdList(any());
        verify(mapper, never()).editTempSecurityCodeToUpdated(any());
    }

    /** 验证正式证券不存在时转正失败。 */
    @Test
    public void editTempSecurityCodeToUpdatedShouldRejectMissingFormalSecurity() {
        TempSecurityCodeMapper mapper = mock(TempSecurityCodeMapper.class);
        SecurityPoolAdjustMapper adjustMapper = mock(SecurityPoolAdjustMapper.class);
        TempSecurityCodeService service = buildService(mapper, adjustMapper);
        TempSecurityCodeReq req = new TempSecurityCodeReq();
        req.setId(1L);
        req.setSecurityCode("110001.IB");
        when(mapper.queryTempSecurityCodeById(1L)).thenReturn(buildOldBo());
        when(mapper.queryFormalSecurityByCode("110001.IB", false)).thenReturn(null);

        assertThatThrownBy(() -> service.editTempSecurityCodeToUpdated(req))
                .isInstanceOf(BizException.class)
                .hasMessageContaining("正式证券不存在或不可用");
    }

    /** 验证定时任务入口记录 job 来源，且自动调库日志不写调整建议。 */
    @Test
    public void editTempSecurityCodeToUpdatedByJobShouldUseMappedFormalCode() {
        TempSecurityCodeMapper mapper = mock(TempSecurityCodeMapper.class);
        SecurityPoolAdjustMapper adjustMapper = mock(SecurityPoolAdjustMapper.class);
        TempSecurityCodeService service = buildService(mapper, adjustMapper);
        TempSecurityCodeBo oldBo = buildOldBo();
        oldBo.setSecurityCode("110001.IB");
        IpPoolStatusBo crmwPoolStatus = buildPoolStatus();
        crmwPoolStatus.setId(89L);
        crmwPoolStatus.setPoolType("crmw");
        crmwPoolStatus.setTargetPoolId(200L);
        crmwPoolStatus.setCrmwScode("K.IB");
        crmwPoolStatus.setCrmwStype("crmw");
        when(mapper.queryTempSecurityCodeById(1L)).thenReturn(oldBo);
        when(mapper.queryFormalSecurityByCode("110001.IB", false)).thenReturn(buildFormalSecurityOption());
        when(mapper.queryPendingAdjustLogSecurityReferenceIdList(any(TempSecurityCodeBo.class)))
                .thenReturn(Collections.<Long>emptyList());
        when(mapper.queryPendingAdjustLogCrmwReferenceIdList(any(TempSecurityCodeBo.class)))
                .thenReturn(Collections.<Long>emptyList());
        when(mapper.queryActivePoolStatusList(any(TempSecurityCodeBo.class)))
                .thenReturn(Collections.singletonList(buildPoolStatus()));
        when(mapper.queryPoolStatusCrmwReferenceIdList(any(TempSecurityCodeBo.class)))
                .thenReturn(Collections.<Long>emptyList());
        when(mapper.queryActiveCrmwPoolStatusList(any(TempSecurityCodeBo.class)))
                .thenReturn(Collections.singletonList(crmwPoolStatus));
        when(mapper.queryCrmwPoolStatusCrmwReferenceIdList(any(TempSecurityCodeBo.class)))
                .thenReturn(Collections.<Long>emptyList());
        when(mapper.queryActivePoolStatusCount("110001.IB", "mtn", 100L)).thenReturn(0);
        when(mapper.queryActiveCrmwPoolStatusCount("110001.IB", "mtn", 100L)).thenReturn(0);
        when(mapper.editTempSecurityCodeToUpdated(any(TempSecurityCodeBo.class))).thenReturn(1);

        service.editTempSecurityCodeToUpdatedByJob(1L);

        ArgumentCaptor<TempSecurityCodeBo> captor = ArgumentCaptor.forClass(TempSecurityCodeBo.class);
        verify(mapper).editTempSecurityCodeToUpdated(captor.capture());
        assertThat(captor.getValue().getSecurityCode()).isEqualTo("110001.IB");
        assertThat(captor.getValue().getOprtSource()).isEqualTo(TempOprtSource.JOB.getCode());
        ArgumentCaptor<IpAdjustLogBo> logCaptor = ArgumentCaptor.forClass(IpAdjustLogBo.class);
        verify(adjustMapper, times(4)).addAdjustLog(logCaptor.capture());
        assertThat(logCaptor.getAllValues().get(0).getAdjustReason())
                .isEqualTo("【任务名称：债券临时代码替换（ip_pool_status、ip_pool_status_crmw）（仅债券）】债券临时代码调出（临时代码：TMP001；正式代码：110001.IB）");
        assertThat(logCaptor.getAllValues().get(1).getAdjustReason())
                .isEqualTo("【任务名称：债券临时代码替换（ip_pool_status、ip_pool_status_crmw）（仅债券）】研究建议（代码替换：TMP001→110001.IB；本条正式代码：110001.IB）");
        for (IpAdjustLogBo log : logCaptor.getAllValues()) {
            assertThat(log.getAdjustAdvice()).isNull();
            assertThat(log.getAdjusterId()).isEqualTo("0");
            assertThat(log.getAdjusterName()).isEqualTo("系统");
        }
        ArgumentCaptor<IpAdjustLogBo> statusCaptor = ArgumentCaptor.forClass(IpAdjustLogBo.class);
        verify(adjustMapper).addPoolStatus(statusCaptor.capture());
        assertThat(statusCaptor.getValue().getAdjustAdvice()).isNull();
        CrmwPoolAdjustMapper crmwMapper = (CrmwPoolAdjustMapper) ReflectionTestUtils.getField(
                ReflectionTestUtils.getField(service, "businessConverter"), "crmwPoolAdjustMapper");
        ArgumentCaptor<IpAdjustLogBo> crmwStatusCaptor = ArgumentCaptor.forClass(IpAdjustLogBo.class);
        verify(crmwMapper).addPoolStatus(crmwStatusCaptor.capture());
        assertThat(crmwStatusCaptor.getValue().getAdjustAdvice()).isNull();
        verify(crmwMapper).deleteMainPoolStatusSoft("TMP001", 200L);
        verify(crmwMapper).addMainPoolStatus(any(IpAdjustLogBo.class));
        verify(mapper).editTempSecurityInfoToDisabled(any(TempSecurityCodeBo.class));
    }

    /** 验证主表未更新成功时不继续改调库/池状态。 */
    @Test
    public void editTempSecurityCodeToUpdatedShouldRejectWhenMainRowNotUpdated() {
        TempSecurityCodeMapper mapper = mock(TempSecurityCodeMapper.class);
        SecurityPoolAdjustMapper adjustMapper = mock(SecurityPoolAdjustMapper.class);
        TempSecurityCodeService service = buildService(mapper, adjustMapper);
        TempSecurityCodeReq req = buildUpdateReq();
        when(mapper.queryTempSecurityCodeById(1L)).thenReturn(buildOldBo());
        when(mapper.queryFormalSecurityByCode("110001.IB", false)).thenReturn(buildFormalSecurityOption());
        when(mapper.editTempSecurityCodeToUpdated(any(TempSecurityCodeBo.class))).thenReturn(0);

        assertThatThrownBy(() -> service.editTempSecurityCodeToUpdated(req))
                .isInstanceOf(BizException.class)
                .hasMessageContaining("已不是临时状态");
        verify(mapper, never()).queryPendingAdjustLogSecurityReferenceIdList(any(TempSecurityCodeBo.class));
        verify(mapper, never()).editTempSecurityInfoToDisabled(any(TempSecurityCodeBo.class));
        verify(adjustMapper, never()).addAdjustLog(any(IpAdjustLogBo.class));
    }

    /** 无业务引用时映射日志插入零行，不能继续报告转正成功。 */
    @Test
    public void conversionShouldRejectWhenSummaryAuditNotInserted() {
        TempSecurityCodeMapper mapper = mock(TempSecurityCodeMapper.class);
        SecurityPoolAdjustMapper adjustMapper = mock(SecurityPoolAdjustMapper.class);
        TempSecurityCodeService service = buildService(mapper, adjustMapper);
        when(mapper.queryTempSecurityCodeById(1L)).thenReturn(buildOldBo());
        when(mapper.queryFormalSecurityByCode("110001.IB", false)).thenReturn(buildFormalSecurityOption());
        when(mapper.editTempSecurityCodeToUpdated(any())).thenReturn(1);
        when(mapper.addTempSecurityCodeUpdateLog(any())).thenReturn(0);

        assertThatThrownBy(() -> service.editTempSecurityCodeToUpdated(buildUpdateReq()))
                .isInstanceOf(BizException.class).hasMessageContaining("映射日志写入失败", "登记ID=1");
        verify(mapper, never()).editTempSecurityInfoToDisabled(any());
    }

    /** CRMW 凭证引用逐条留痕，使用实际表名标记和被替换记录 ID。 */
    @Test
    public void credentialReferencesShouldRecordEveryChangedRow() {
        TempSecurityCodeMapper mapper = mock(TempSecurityCodeMapper.class);
        SecurityPoolAdjustMapper adjustMapper = mock(SecurityPoolAdjustMapper.class);
        TempSecurityCodeService service = buildService(mapper, adjustMapper);
        when(mapper.queryTempSecurityCodeById(1L)).thenReturn(buildOldBo());
        when(mapper.queryFormalSecurityByCode("110001.IB", false)).thenReturn(buildFormalSecurityOption());
        when(mapper.editTempSecurityCodeToUpdated(any())).thenReturn(1);
        when(mapper.queryPendingAdjustLogCrmwReferenceIdList(any())).thenReturn(Arrays.asList(10L, 11L));
        when(mapper.queryPoolStatusCrmwReferenceIdList(any())).thenReturn(Collections.singletonList(88L));
        when(mapper.queryCrmwPoolStatusCrmwReferenceIdList(any())).thenReturn(Collections.singletonList(89L));
        List<String> auditRows = new ArrayList<>();
        doAnswer(call -> {
            TempSecurityCodeBo audit = call.getArgument(0);
            auditRows.add(audit.getReplaceTableName() + ":" + audit.getReplaceRecordId());
            assertThat(audit.getTempSecurityCode()).isEqualTo("TMP001");
            assertThat(audit.getSecurityCode()).isEqualTo("110001.IB");
            assertThat(audit.getReplaceStatus()).isEqualTo("success");
            return 1;
        }).when(mapper).addTempSecurityCodeUpdateLog(any());

        service.editTempSecurityCodeToUpdated(buildUpdateReq());

        assertThat(auditRows).containsExactlyInAnyOrder("ip_adjust_log.crmw:10", "ip_adjust_log.crmw:11",
                "ip_pool_status.crmw:88", "ip_pool_status_crmw.crmw:89", "rrs_temp_security_code:1");
        verify(mapper).editAdjustLogCrmwReference(any(), eq(Arrays.asList(10L, 11L)));
        verify(mapper).editPoolStatusCrmwReference(any(), eq(Collections.singletonList(88L)));
        verify(mapper).editCrmwPoolStatusCrmwReference(any(), eq(Collections.singletonList(89L)));
    }

    /** CRMW 凭证明细插入零行时应中断转换，不能只留下成功映射。 */
    @Test
    public void credentialConversionShouldRejectWhenDetailAuditNotInserted() {
        TempSecurityCodeMapper mapper = mock(TempSecurityCodeMapper.class);
        SecurityPoolAdjustMapper adjustMapper = mock(SecurityPoolAdjustMapper.class);
        TempSecurityCodeService service = buildService(mapper, adjustMapper);
        when(mapper.queryTempSecurityCodeById(1L)).thenReturn(buildOldBo());
        when(mapper.queryFormalSecurityByCode("110001.IB", false)).thenReturn(buildFormalSecurityOption());
        when(mapper.editTempSecurityCodeToUpdated(any())).thenReturn(1);
        when(mapper.queryPoolStatusCrmwReferenceIdList(any())).thenReturn(Collections.singletonList(88L));
        when(mapper.addTempSecurityCodeUpdateLog(any())).thenReturn(0);

        assertThatThrownBy(() -> service.editTempSecurityCodeToUpdated(buildUpdateReq()))
                .isInstanceOf(BizException.class).hasMessageContaining("明细日志写入失败", "ip_pool_status.crmw", "88");
        verify(mapper, never()).editTempSecurityInfoToDisabled(any());
    }

    /** 验证已被核心调库业务引用的临时代码不允许删除。 */
    @Test
    public void deleteTempSecurityCodeShouldRejectWhenReferenced() {
        TempSecurityCodeMapper mapper = mock(TempSecurityCodeMapper.class);
        SecurityPoolAdjustMapper adjustMapper = mock(SecurityPoolAdjustMapper.class);
        TempSecurityCodeService service = buildService(mapper, adjustMapper);
        TempSecurityCodeBo oldBo = buildOldBo();
        when(mapper.queryTempSecurityCodeById(1L)).thenReturn(oldBo);
        when(mapper.queryCoreReferenceCount(oldBo)).thenReturn(1);
        TempSecurityCodeReq req = new TempSecurityCodeReq();
        req.setId(1L);

        assertThatThrownBy(() -> service.deleteTempSecurityCode(req))
                .isInstanceOf(BizException.class)
                .hasMessageContaining("该临时代码已被调库业务使用，无法删除");
    }

    /** 验证取消发行时同步更新临时证券主数据。 */
    @Test
    public void editTempSecurityCodeToCancelledShouldUpdateSecurityInfo() {
        TempSecurityCodeMapper mapper = mock(TempSecurityCodeMapper.class);
        SecurityPoolAdjustMapper adjustMapper = mock(SecurityPoolAdjustMapper.class);
        TempSecurityCodeService service = buildService(mapper, adjustMapper);
        TempSecurityCodeBo oldBo = buildOldBo();
        when(mapper.queryTempSecurityCodeById(1L)).thenReturn(oldBo);
        TempSecurityCodeReq req = new TempSecurityCodeReq();
        req.setId(1L);

        service.editTempSecurityCodeToCancelled(req);

        ArgumentCaptor<TempSecurityCodeBo> captor = ArgumentCaptor.forClass(TempSecurityCodeBo.class);
        verify(mapper).editSecurityInfoToCancelled(captor.capture());
        assertThat(captor.getValue().getTempSecurityCode()).isEqualTo("TMP001");
        assertThat(captor.getValue().getCancelDate()).matches("\\d{8}");
    }

    /** 验证已入池临时 ABS 转正时将已确认主体五字段同步至正式快照和正式主档。 */
    @Test
    public void editTempSecurityCodeToUpdatedShouldSyncActiveAbsIdentityAndSnapshot() {
        TempSecurityCodeMapper mapper = mock(TempSecurityCodeMapper.class);
        SecurityPoolAdjustMapper adjustMapper = mock(SecurityPoolAdjustMapper.class);
        TempSecurityCodeService service = buildService(mapper, adjustMapper);
        TempSecurityCodeBo oldBo = buildOldBo();
        oldBo.setTempSecurityCode("dm001");
        oldBo.setTempSecurityType("abs");
        TempSecurityCodeDto.FormalSecurityOption formal = buildFormalSecurityOption();
        formal.setSecurityCode("ABN001.IB");
        formal.setSecurityName("25资管ABS");
        formal.setSecurityType("abs");
        formal.setSecurityTypeName("资产支持证券");
        when(mapper.queryTempSecurityCodeById(1L)).thenReturn(oldBo);
        when(mapper.queryFormalSecurityByCode("ABN001.IB", false)).thenReturn(formal);
        when(mapper.editTempSecurityCodeToUpdated(any(TempSecurityCodeBo.class))).thenReturn(1);
        when(mapper.editFormalAbsIdentity(any(SecurityInfoBo.class), any(Date.class))).thenReturn(1);
        when(mapper.queryTempSecurityCodeDetail(1L)).thenReturn(new TempSecurityCodeDto());

        IpPoolStatusBo active = buildPoolStatus();
        active.setSecurityCode("dm001");
        active.setSecurityType("abs");
        active.setAdjustLogId(45L);
        when(mapper.queryActivePoolStatusList(any(TempSecurityCodeBo.class)))
                .thenReturn(Collections.singletonList(active));

        SecurityInfoBo formalMember = new SecurityInfoBo();
        formalMember.setWindCode("ABN001.IB");
        formalMember.setShortName("25资管ABS");
        formalMember.setFullName("25资管ABS01");
        formalMember.setSecurityType("abs");
        formalMember.setAbsFlag(1);
        formalMember.setSecurityStatus("L");
        formalMember.setSecuritySource("official");
        when(adjustMapper.querySecurityBoByCode("ABN001.IB")).thenReturn(formalMember);

        SecurityInfoDetailDto originSnapshot = new SecurityInfoDetailDto();
        originSnapshot.setWindCode("dm001");
        originSnapshot.setIssuerCode("C10001");
        originSnapshot.setIssuer("某省交通投资集团有限公司");
        originSnapshot.setInnerIssuerRating("2+");
        originSnapshot.setRatingBondissuer("AAA");
        originSnapshot.setRatingBondissuerAgency("中诚信");
        originSnapshot.setAbsOriginatorName("某省交通投资集团有限公司");
        originSnapshot.setCompanySelector("某省交通投资集团有限公司");
        when(adjustMapper.querySecuritySnapshotDetailByAdjustLogId(45L, "dm001")).thenReturn(originSnapshot);

        TempSecurityCodeReq req = buildUpdateReq();
        req.setSecurityCode("ABN001.IB");
        service.editTempSecurityCodeToUpdated(req);

        ArgumentCaptor<AdjustSecuritySnapshotBo> snapshotCaptor =
                ArgumentCaptor.forClass(AdjustSecuritySnapshotBo.class);
        verify(adjustMapper).addAdjustSecuritySnapshot(snapshotCaptor.capture());
        assertThat(snapshotCaptor.getValue().getWindCode()).isEqualTo("ABN001.IB");
        assertThat(snapshotCaptor.getValue().getIssuerCode()).isEqualTo("C10001");
        assertThat(snapshotCaptor.getValue().getIssuer()).isEqualTo("某省交通投资集团有限公司");
        assertThat(snapshotCaptor.getValue().getInnerIssuerRating()).isEqualTo("2+");
        assertThat(snapshotCaptor.getValue().getRatingBondissuer()).isEqualTo("AAA");
        assertThat(snapshotCaptor.getValue().getRatingBondissuerAgency()).isEqualTo("中诚信");
        assertThat(snapshotCaptor.getValue().getAbsOriginatorName()).isEqualTo("某省交通投资集团有限公司");
        assertThat(snapshotCaptor.getValue().getCompanySelector()).isEqualTo("某省交通投资集团有限公司");

        ArgumentCaptor<SecurityInfoBo> masterCaptor = ArgumentCaptor.forClass(SecurityInfoBo.class);
        verify(mapper).editFormalAbsIdentity(masterCaptor.capture(), any(Date.class));
        assertThat(masterCaptor.getValue().getWindCode()).isEqualTo("ABN001.IB");
        assertThat(masterCaptor.getValue().getIssuerCode()).isEqualTo("C10001");
        assertThat(masterCaptor.getValue().getIssuer()).isEqualTo("某省交通投资集团有限公司");
        assertThat(masterCaptor.getValue().getInnerIssuerRating()).isEqualTo("2+");
        assertThat(masterCaptor.getValue().getRatingBondissuer()).isEqualTo("AAA");
        assertThat(masterCaptor.getValue().getRatingBondissuerAgency()).isEqualTo("中诚信");
    }

    /** 验证已入池 ABS 发生 Wind 换码时保留原快照权益人展示名，且不覆盖新主档最新评级。 */
    @Test
    public void windCodeChangeShouldPreserveAbsOriginatorNamesWithoutOverwritingCurrentRatings() {
        TempSecurityCodeMapper mapper = mock(TempSecurityCodeMapper.class);
        SecurityPoolAdjustMapper adjustMapper = mock(SecurityPoolAdjustMapper.class);
        TempSecurityCodeService service = buildService(mapper, adjustMapper);
        TempSecurityCodeBusinessConverter converter = (TempSecurityCodeBusinessConverter) ReflectionTestUtils
                .getField(service, "businessConverter");

        IpPoolStatusBo active = buildPoolStatus();
        active.setSecurityCode("108008901.IB");
        active.setSecurityType("abs");
        active.setAdjustLogId(20L);
        when(mapper.queryActivePoolStatusList(any(TempSecurityCodeBo.class)))
                .thenReturn(Collections.singletonList(active));

        SecurityInfoBo newMember = new SecurityInfoBo();
        newMember.setWindCode("108008906.IB");
        newMember.setShortName("25交投ABS新码");
        newMember.setFullName("25交投资产证券化01");
        newMember.setSecurityType("abs");
        newMember.setAbsFlag(1);
        newMember.setSecurityStatus("L");
        newMember.setSecuritySource("official");
        newMember.setIssuerCode("C10008");
        newMember.setIssuer("某资产管理股份有限公司");
        newMember.setInnerIssuerRating("2+");
        newMember.setRatingBondissuer("AAA");
        newMember.setRatingBondissuerAgency("中诚信");
        when(adjustMapper.querySecurityBoByCode("108008906.IB")).thenReturn(newMember);

        SecurityInfoDetailDto originSnapshot = new SecurityInfoDetailDto();
        originSnapshot.setWindCode("108008901.IB");
        originSnapshot.setIssuerCode("C10008");
        originSnapshot.setIssuer("某资产管理股份有限公司");
        originSnapshot.setInnerIssuerRating("1");
        originSnapshot.setAbsOriginatorName("普通权益人候选");
        originSnapshot.setCompanySelector("某资产管理股份有限公司");
        when(adjustMapper.querySecuritySnapshotDetailByAdjustLogId(20L, "108008901.IB")).thenReturn(originSnapshot);

        TempSecurityCodeBo mapping = new TempSecurityCodeBo();
        mapping.setTempSecurityCode("108008901.IB");
        mapping.setTempSecurityType("abs");
        mapping.setSecurityCode("108008906.IB");
        mapping.setSecurityType("abs");
        mapping.setOprtSource(TempOprtSource.JOB.getCode());
        mapping.setUpdateTime(new Date());

        TempSecurityCodeBusinessConverter.ConversionPlan plan = converter.prepareWindCodeConversion(mapping);
        converter.convertOrdinaryPoolBusinessData(plan, mapping);

        ArgumentCaptor<AdjustSecuritySnapshotBo> snapshotCaptor =
                ArgumentCaptor.forClass(AdjustSecuritySnapshotBo.class);
        verify(adjustMapper).addAdjustSecuritySnapshot(snapshotCaptor.capture());
        assertThat(snapshotCaptor.getValue().getWindCode()).isEqualTo("108008906.IB");
        assertThat(snapshotCaptor.getValue().getIssuerCode()).isEqualTo("C10008");
        assertThat(snapshotCaptor.getValue().getInnerIssuerRating()).isEqualTo("2+");
        assertThat(snapshotCaptor.getValue().getAbsOriginatorName()).isEqualTo("普通权益人候选");
        assertThat(snapshotCaptor.getValue().getCompanySelector()).isEqualTo("某资产管理股份有限公司");
        verify(mapper, never()).editFormalAbsIdentity(any(SecurityInfoBo.class), any(Date.class));
    }

    /** 构建测试服务。 */
    private TempSecurityCodeService buildService(TempSecurityCodeMapper mapper,
                                                 SecurityPoolAdjustMapper adjustMapper) {
        TempSecurityCodeService service = new TempSecurityCodeService();
        SecurityMarketService markets = mock(SecurityMarketService.class);
        when(markets.queryMarketCode(anyString())).thenReturn("NIB");
        ReflectionTestUtils.setField(service, "securityMarketService", markets);
        ReflectionTestUtils.setField(service, "tempSecurityCodeMapper", mapper);
        when(mapper.addTempSecurityCodeUpdateLog(any(TempSecurityCodeBo.class))).thenReturn(1);
        when(mapper.queryOrdinaryConversionPoolIdList(any())).thenReturn(new ArrayList<>(Collections.singletonList(100L)));
        when(mapper.deleteOrdinaryPoolStatusForConversion(anyLong(), any(Date.class))).thenReturn(1);
        when(mapper.deleteCrmwPoolStatusSoftById(anyLong(), any(Date.class))).thenReturn(1);
        when(mapper.editConversionPendingLog(any(), anyString())).thenReturn(1);
        when(adjustMapper.addPoolStatus(any())).thenReturn(1);
        when(adjustMapper.addAdjustSecuritySnapshot(any())).thenReturn(1);
        doAnswer(call -> {
            IpAdjustLogBo log = call.getArgument(0);
            log.setId(1000L);
            return 1;
        }).when(adjustMapper).addAdjustLog(any());
        SecurityInfoBo member = new SecurityInfoBo();
        member.setWindCode("110001.IB");
        member.setShortName("26某基建MTN001");
        member.setSecurityType("mtn");
        member.setSecurityStatus("L");
        member.setSecuritySource("official");
        when(adjustMapper.querySecurityBoByCode("110001.IB")).thenReturn(member);
        InvestmentPoolBo pool = new InvestmentPoolBo();
        pool.setId(100L);
        pool.setStatus("enabled");
        InvestmentPoolBo crmwPool = new InvestmentPoolBo();
        crmwPool.setId(200L);
        crmwPool.setPoolType("crmw");
        when(mapper.queryConversionPoolList(any())).thenReturn(Arrays.asList(pool, crmwPool));
        TempSecurityCodeBusinessConverter converter = new TempSecurityCodeBusinessConverter();
        ReflectionTestUtils.setField(converter, "tempSecurityCodeMapper", mapper);
        ReflectionTestUtils.setField(converter, "securityPoolAdjustMapper", adjustMapper);
        CrmwPoolAdjustMapper crmwMapper = mock(CrmwPoolAdjustMapper.class);
        when(crmwMapper.addPoolStatus(any())).thenReturn(1);
        when(crmwMapper.addMainPoolStatus(any())).thenReturn(1);
        when(crmwMapper.addAdjustSecuritySnapshotCrmw(any())).thenReturn(1);
        ReflectionTestUtils.setField(converter, "crmwPoolAdjustMapper", crmwMapper);
        ReflectionTestUtils.setField(converter, "securityMarketService", markets);
        ReflectionTestUtils.setField(service, "businessConverter", converter);
        return service;
    }

    /** 构建新增请求。 */
    private TempSecurityCodeReq buildAddReq() throws Exception {
        TempSecurityCodeReq req = new TempSecurityCodeReq();
        req.setTempSecurityFullName("某基建集团有限公司临时中期票据");
        req.setTempSecurityShortName("某基建集团临时中票");
        req.setTempSecurityCode("TMP001");
        req.setTempSecurityMarket(MarketCode.NIB.getCode());
        req.setTempSecurityType("mtn");
        req.setTempCompanyCode("C10001");
        req.setTempIssueDate(parseDate("2026-07-01"));
        req.setTempMaturityDate(parseDate("2031-07-01"));
        return req;
    }

    /** 构建更新请求（仅需 id + 正式证券代码）。 */
    private TempSecurityCodeReq buildUpdateReq() {
        TempSecurityCodeReq req = new TempSecurityCodeReq();
        req.setId(1L);
        req.setSecurityCode("110001.IB");
        return req;
    }

    /** 构建原始临时代码记录。 */
    private TempSecurityCodeBo buildOldBo() {
        TempSecurityCodeBo bo = new TempSecurityCodeBo();
        bo.setId(1L);
        bo.setTempSecurityFullName("某基建集团有限公司临时中期票据");
        bo.setTempSecurityShortName("某基建集团临时中票");
        bo.setTempSecurityCode("TMP001");
        bo.setTempSecurityMarket(MarketCode.NIB.getCode());
        bo.setTempSecurityType("mtn");
        bo.setTempCompanyCode("C10001");
        bo.setTempCompanyNameSnapshot("某基础设施建设投资集团有限公司");
        bo.setStatus(TempStatus.TEMPORARY.getCode());
        return bo;
    }

    /** 构建正式证券主数据选项。 */
    private TempSecurityCodeDto.FormalSecurityOption buildFormalSecurityOption() {
        TempSecurityCodeDto.FormalSecurityOption option = new TempSecurityCodeDto.FormalSecurityOption();
        option.setSecurityCode("110001.IB");
        option.setSecurityName("26某基建MTN001");
        option.setSecurityMarket(MarketCode.NIB.getCode());
        option.setSecurityType("mtn");
        option.setSecurityTypeName("中期票据");
        return option;
    }

    /** 构建在池状态。 */
    private IpPoolStatusBo buildPoolStatus() {
        IpPoolStatusBo status = new IpPoolStatusBo();
        status.setId(88L);
        status.setSecurityCode("TMP001");
        status.setSecurityShortName("某基建集团临时中票");
        status.setSecurityType("mtn");
        status.setTargetPoolId(100L);
        status.setTargetPoolName("信用债一级库");
        status.setPoolType("credit_bond");
        status.setAdjustType("手工调整");
        status.setAdjustMode("调入");
        status.setAuditStatus("20");
        status.setAdjusterId("u1");
        status.setAdjusterName("张三");
        status.setAdjustReason("研究建议");
        return status;
    }

    /** 解析日期。 */
    private Date parseDate(String value) throws Exception {
        return new SimpleDateFormat("yyyy-MM-dd").parse(value);
    }

    /** 临时代码到期日保留登记接口的日期格式 */
    @Test
    public void tempMaturityDateShouldRoundTripAsRegistrationDate() throws Exception {
        ObjectMapper mapper = new ObjectMapper();
        TempSecurityCodeReq request = mapper.readValue("{\"tempMaturityDate\":\"2031-01-01\"}", TempSecurityCodeReq.class);
        TempSecurityCodeDto result = new TempSecurityCodeDto();
        result.setTempMaturityDate(request.getTempMaturityDate());
        assertThat(mapper.valueToTree(result).get("tempMaturityDate").asText()).isEqualTo("2031-01-01");
    }
}
