package com.znty.rrs.service;

import com.znty.rrs.common.enums.AttachmentCategory;
import com.znty.rrs.exception.BizException;
import com.znty.rrs.entity.batchsecuritypooladjust.BatchSecurityInboundAdjustReq;
import com.znty.rrs.entity.batchstockpooladjust.BatchStockAdjustReq;
import com.znty.rrs.entity.bo.InvestmentPoolBo;
import com.znty.rrs.entity.bo.SysAttachmentBo;
import com.znty.rrs.entity.crmwpooladjust.CrmwPoolAdjustSubmitReq;
import com.znty.rrs.entity.forbiddenabspooladjust.ForbiddenAbsPoolAdjustSubmitReq;
import com.znty.rrs.entity.fundpooladjust.FundPoolAdjustSubmitReq;
import com.znty.rrs.entity.investmentpool.InvestmentPoolDto;
import com.znty.rrs.entity.securitypooladjust.AdjustCheckDto;
import com.znty.rrs.entity.securitypooladjust.AdjustCheckReq;
import com.znty.rrs.entity.securitypooladjust.AdjustSharedData;
import com.znty.rrs.entity.securitypooladjust.BatchSecurityCheckData;
import com.znty.rrs.entity.securitypooladjust.SecurityPoolAdjustSubmitReq;
import com.znty.rrs.entity.stockpooladjust.StockAdjustCheckReq;
import com.znty.rrs.entity.stockpooladjust.StockPoolAdjustSubmitReq;
import com.znty.rrs.mapper.SecurityPoolAdjustMapper;
import com.znty.rrs.mapper.SysAttachmentMapper;
import org.junit.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Collections;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 投资池其他材料限制（in_material_restriction / out_material_restriction）全链路单元测试
 */
public class MaterialRestrictionValidationTest {

    private InvestmentPoolBo buildPool(Long id, String name, String inMaterial, String outMaterial) {
        InvestmentPoolBo pool = new InvestmentPoolBo();
        pool.setId(id);
        pool.setPoolName(name);
        pool.setInMaterialRestriction(inMaterial);
        pool.setOutMaterialRestriction(outMaterial);
        return pool;
    }

    /** 投资池复制基础配置和转换 DTO 时应保留调入/调出其他材料限制 */
    @Test
    public void investmentPoolShouldCopyAndExposeMaterialRestriction() {
        InvestmentPoolService service = new InvestmentPoolService();
        InvestmentPoolBo parent = buildPool(1L, "父池", "any", "internal");
        InvestmentPoolBo child = new InvestmentPoolBo();
        ReflectionTestUtils.invokeMethod(service, "copyBaseConfig", parent, child);
        assertThat(child.getInMaterialRestriction()).isEqualTo("any");
        assertThat(child.getOutMaterialRestriction()).isEqualTo("internal");

        InvestmentPoolDto dto = ReflectionTestUtils.invokeMethod(service, "convertPool", parent);
        assertThat(dto.getInMaterialRestriction()).isEqualTo("any");
        assertThat(dto.getOutMaterialRestriction()).isEqualTo("internal");
    }

    /** 证券池调库：any 缺材料应拦阻，且不查询 6 个月入池报告豁免 */
    @Test
    public void securityPoolCheckMaterialRequiredShouldBlockAnyWithoutExemption() {
        SecurityPoolAdjustService service = AbsIdentityTestSupport.withIdentity(new SecurityPoolAdjustService());
        SecurityPoolAdjustMapper mapper = mock(SecurityPoolAdjustMapper.class);
        SysAttachmentService attachmentService = mock(SysAttachmentService.class);
        ReflectionTestUtils.setField(service, "securityPoolAdjustMapper", mapper);
        ReflectionTestUtils.setField(service, "sysAttachmentService", attachmentService);

        SecurityPoolAdjustSubmitReq.AdjustItem item = new SecurityPoolAdjustSubmitReq.AdjustItem();
        InvestmentPoolBo pool = buildPool(10L, "境外债五级库", "any", "none");

        assertThatThrownBy(() -> ReflectionTestUtils.invokeMethod(service, "checkMaterialRequired", item, pool, "any"))
                .isInstanceOf(BizException.class)
                .hasMessageContaining("要求其他材料");
        verifyNoInteractions(mapper);
    }

    /** 证券池调库：internal 仅上传手工附件应拦阻，从内部报告库选择应通过并校验内部来源 */
    @Test
    public void securityPoolCheckMaterialRequiredShouldEnforceInternalSource() {
        SecurityPoolAdjustService service = AbsIdentityTestSupport.withIdentity(new SecurityPoolAdjustService());
        SysAttachmentService attachmentService = mock(SysAttachmentService.class);
        ReflectionTestUtils.setField(service, "sysAttachmentService", attachmentService);

        InvestmentPoolBo pool = buildPool(10L, "境外债五级库", "internal", "none");
        SecurityPoolAdjustSubmitReq.AdjustItem handOnly = new SecurityPoolAdjustSubmitReq.AdjustItem();
        handOnly.setMaterialFileIndexes(Collections.singletonList(0));
        assertThatThrownBy(() -> ReflectionTestUtils.invokeMethod(service, "checkMaterialRequired", handOnly, pool, "internal"))
                .isInstanceOf(BizException.class)
                .hasMessageContaining("内部研究报告");

        SecurityPoolAdjustSubmitReq.AdjustItem internalItem = new SecurityPoolAdjustSubmitReq.AdjustItem();
        internalItem.setMaterialSourceAttachmentIds(Collections.singletonList(99L));
        ReflectionTestUtils.invokeMethod(service, "checkMaterialRequired", internalItem, pool, "internal");
        verify(attachmentService).validateCreditReportSources(Collections.singletonList(99L), true);
    }

    /** 禁投池（主体级）调库：手工提交按配置拦阻，Excel 入口跳过必填但校验已引用来源 */
    @Test
    public void forbiddenPoolCheckMaterialRequiredShouldValidateAndSkipExcel() {
        ForbiddenPoolAdjustService service = new ForbiddenPoolAdjustService();
        SysAttachmentService attachmentService = mock(SysAttachmentService.class);
        ReflectionTestUtils.setField(service, "sysAttachmentService", attachmentService);

        InvestmentPoolBo pool = buildPool(15L, "债券禁止库", "any", "internal");
        SecurityPoolAdjustSubmitReq.AdjustItem emptyItem = new SecurityPoolAdjustSubmitReq.AdjustItem();
        assertThatThrownBy(() -> ReflectionTestUtils.invokeMethod(
                service, "checkMaterialRequired", emptyItem, pool, "any", "手工调整"))
                .isInstanceOf(BizException.class)
                .hasMessageContaining("要求其他材料");

        SecurityPoolAdjustSubmitReq.AdjustItem excelItem = new SecurityPoolAdjustSubmitReq.AdjustItem();
        excelItem.setMaterialSourceAttachmentIds(Collections.singletonList(88L));
        ReflectionTestUtils.invokeMethod(service, "checkMaterialRequired", excelItem, pool, "internal", "Excel导入");
        verify(attachmentService).validateCreditReportSources(Collections.singletonList(88L), false);
    }

    /** 禁投池 ABS 与 CRMW 调库：any 缺材料应拦阻，internal 选择报告库应校验内部来源 */
    @Test
    public void forbiddenAbsAndCrmwCheckMaterialRequiredShouldValidate() {
        SysAttachmentService attachmentService = mock(SysAttachmentService.class);
        InvestmentPoolBo pool = buildPool(20L, "目标池", "any", "internal");

        ForbiddenAbsPoolAdjustService absService = new ForbiddenAbsPoolAdjustService();
        ReflectionTestUtils.setField(absService, "sysAttachmentService", attachmentService);
        ForbiddenAbsPoolAdjustSubmitReq.AdjustItem absEmpty = new ForbiddenAbsPoolAdjustSubmitReq.AdjustItem();
        assertThatThrownBy(() -> ReflectionTestUtils.invokeMethod(absService, "checkMaterialRequired", absEmpty, pool, "any"))
                .isInstanceOf(BizException.class)
                .hasMessageContaining("要求其他材料");

        CrmwPoolAdjustService crmwService = new CrmwPoolAdjustService();
        ReflectionTestUtils.setField(crmwService, "sysAttachmentService", attachmentService);
        CrmwPoolAdjustSubmitReq.AdjustItem crmwInternal = new CrmwPoolAdjustSubmitReq.AdjustItem();
        crmwInternal.setMaterialSourceAttachmentIds(Collections.singletonList(77L));
        ReflectionTestUtils.invokeMethod(crmwService, "checkMaterialRequired", crmwInternal, pool, "internal");
        verify(attachmentService).validateCreditReportSources(Collections.singletonList(77L), true);
    }

    /** 股票池与基金池提交校验：应分别校验调入/调出其他材料限制 */
    @Test
    public void stockAndFundAdjustShouldValidateMaterialRestriction() {
        SysAttachmentService attachmentService = mock(SysAttachmentService.class);
        InvestmentPoolBo pool = buildPool(30L, "权益测试池", "any", "internal");

        StockPoolAdjustService stockService = new StockPoolAdjustService();
        ReflectionTestUtils.setField(stockService, "sysAttachmentService", attachmentService);
        StockPoolAdjustSubmitReq.AdjustItem stockItem = new StockPoolAdjustSubmitReq.AdjustItem();
        stockItem.setItemTag("manual");
        stockItem.setAdjustMode("调入");
        assertThatThrownBy(() -> ReflectionTestUtils.invokeMethod(stockService, "validateReportRestriction", stockItem, pool, "600000.SH"))
                .isInstanceOf(BizException.class)
                .hasMessage("目标池[权益测试池]要求其他材料，请在其他材料处上传附件或选择报告");

        StockPoolAdjustSubmitReq.AdjustItem stockOutItem = new StockPoolAdjustSubmitReq.AdjustItem();
        stockOutItem.setItemTag("manual");
        stockOutItem.setAdjustMode("调出");
        assertThatThrownBy(() -> ReflectionTestUtils.invokeMethod(stockService, "validateReportRestriction", stockOutItem, pool, "600000.SH"))
                .isInstanceOf(BizException.class)
                .hasMessage("目标池[权益测试池]要求其他材料必须为内部研究报告，请在其他材料处从内部报告库选择");

        FundPoolAdjustService fundService = new FundPoolAdjustService();
        ReflectionTestUtils.setField(fundService, "sysAttachmentService", attachmentService);
        FundPoolAdjustSubmitReq.AdjustItem fundItem = new FundPoolAdjustSubmitReq.AdjustItem();
        fundItem.setItemTag("manual");
        fundItem.setAdjustMode("调出");
        fundItem.setMaterialFileIndexes(Collections.singletonList(0));
        assertThatThrownBy(() -> ReflectionTestUtils.invokeMethod(fundService, "validateReportRestriction", fundItem, pool))
                .isInstanceOf(BizException.class)
                .hasMessage("目标池[权益测试池]要求其他材料必须为内部研究报告，请在其他材料处从内部报告库选择");
    }

    /** 股票与基金终审/重提已绑定附件复核：internal 要求内部报告库材料分类 */
    @Test
    public void boundMaterialValidationShouldCheckStockAndFundAttachments() {
        SysAttachmentService attachmentService = new SysAttachmentService();
        SysAttachmentMapper mapper = mock(SysAttachmentMapper.class);
        ReflectionTestUtils.setField(attachmentService, "sysAttachmentMapper", mapper);

        SysAttachmentBo stockHand = new SysAttachmentBo();
        stockHand.setAttachmentCategory(AttachmentCategory.STOCK_MATERIAL_HAND.getCode());
        when(mapper.queryStockAdjustAttachmentList(101L)).thenReturn(Collections.singletonList(stockHand));
        attachmentService.validateStockBoundMaterials(101L, "any");
        assertThatThrownBy(() -> attachmentService.validateStockBoundMaterials(101L, "internal"))
                .isInstanceOf(BizException.class)
                .hasMessageContaining("股票日志其他材料不符合");

        SysAttachmentBo fundInternal = new SysAttachmentBo();
        fundInternal.setAttachmentCategory(AttachmentCategory.FUND_MATERIAL_IN.getCode());
        when(mapper.queryFundAdjustAttachmentList(202L)).thenReturn(Collections.singletonList(fundInternal));
        attachmentService.validateFundBoundMaterials(202L, "internal");
    }

    /** 预校验阶段应直接收集研报与其他材料的未通过原因，且其他材料不走6个月豁免 */
    @Test
    public void checkAdjustShouldRecordReportAndMaterialFailuresInFailReasons() {
        SysAttachmentService attachmentService = new SysAttachmentService();
        InvestmentPoolBo pool = buildPool(10L, "境外债五级库", "any", "none");
        pool.setInReportRestriction("any");

        // 1. 两者都缺失且未豁免时，返回两条失败原因
        List<String> bothMissing = attachmentService.collectRestrictionCheckFailures(
                pool, "any", false, false, null, null, "any", false, null);
        assertThat(bothMissing).hasSize(2);
        assertThat(bothMissing.get(0)).contains("要求研究报告");
        assertThat(bothMissing.get(1)).contains("要求其他材料");

        // 2. 要求内部研究报告且未提供任何附件时，直接提示从内部报告库选择，不提示上传附件
        List<String> internalMissing = attachmentService.collectRestrictionCheckFailures(
                pool, "internal", false, false, null, null, "internal", false, null);
        assertThat(internalMissing).containsExactly(
                "目标池[境外债五级库]要求内部研究报告，请在研究报告处从内部报告库选择",
                "目标池[境外债五级库]要求其他材料必须为内部研究报告，请在其他材料处从内部报告库选择");

        // 3. 证券池预校验：默认关闭6个月豁免开关时，研报与其他材料均写入失败原因
        SecurityPoolAdjustService service = AbsIdentityTestSupport.withIdentity(new SecurityPoolAdjustService());
        SecurityPoolAdjustMapper mapper = mock(SecurityPoolAdjustMapper.class);
        when(mapper.queryHasRecentInboundWithReport("TB001JB")).thenReturn(true);
        ReflectionTestUtils.setField(service, "securityPoolAdjustMapper", mapper);
        ReflectionTestUtils.setField(service, "sysAttachmentService", attachmentService);

        AdjustCheckReq req = new AdjustCheckReq();
        req.setSecurityCode("TB001JB");
        AdjustCheckReq.CheckItem ci = new AdjustCheckReq.CheckItem();
        ci.setTargetPoolId(10L);
        ci.setAdjustMode("调入");
        ci.setHasCreditReportFile(false);
        ci.setHasMaterialFile(false);
        req.setItems(Collections.singletonList(ci));

        AdjustSharedData shared = new AdjustSharedData();
        shared.setPoolMap(Collections.singletonMap(10L, pool));

        AdjustCheckDto.CheckResultItem riClosed = new AdjustCheckDto.CheckResultItem();
        riClosed.setTargetPoolId(10L);
        riClosed.setAdjustMode("调入");
        riClosed.setItemTag("manual");
        riClosed.setSecurityCode("TB001JB");
        riClosed.setCanAdjust(true);

        ReflectionTestUtils.invokeMethod(service, "applyAttachmentRestrictionCheckFailures",
                req, shared, Collections.singletonList(riClosed));
        assertThat(riClosed.isCanAdjust()).isFalse();
        assertThat(riClosed.getFailReasons()).containsExactly(
                "目标池[境外债五级库]要求研究报告，请在研究报告处上传附件或选择报告",
                "目标池[境外债五级库]要求其他材料，请在其他材料处上传附件或选择报告");

        // 4. 开启6个月豁免开关后：命中6个月研报豁免时仅写入其他材料失败原因并置 canAdjust=false
        ReflectionTestUtils.setField(service, "recentInboundReportExemptEnabled", true);
        AdjustCheckDto.CheckResultItem ri = new AdjustCheckDto.CheckResultItem();
        ri.setTargetPoolId(10L);
        ri.setAdjustMode("调入");
        ri.setItemTag("manual");
        ri.setSecurityCode("TB001JB");
        ri.setCanAdjust(true);

        ReflectionTestUtils.invokeMethod(service, "applyAttachmentRestrictionCheckFailures",
                req, shared, Collections.singletonList(ri));
        assertThat(ri.isCanAdjust()).isFalse();
        assertThat(ri.getFailReasons()).containsExactly("目标池[境外债五级库]要求其他材料，请在其他材料处上传附件或选择报告");
    }

    /** 批量调库预校验应透传整批/逐券附件状态，并在 BatchSecurityCheckService 中写入 failReasons */
    @Test
    public void batchCheckAdjustShouldForwardAndValidateAttachmentRestrictions() {
        // 1. 证券批量请求透传附件状态
        BatchSecurityPoolAdjustService batchSecService = new BatchSecurityPoolAdjustService();
        BatchSecurityInboundAdjustReq batchReq = new BatchSecurityInboundAdjustReq();
        batchReq.setPoolId(10L);
        batchReq.setDirection("in");
        batchReq.setHasCreditReportFile(false);
        batchReq.setHasMaterialFile(false);
        batchReq.setMaterialSourceAttachmentIds(Collections.emptyList());
        BatchSecurityInboundAdjustReq.SecurityItem sec = new BatchSecurityInboundAdjustReq.SecurityItem();
        sec.setSecurityCode("TB001JB");
        AdjustCheckReq singleReq = ReflectionTestUtils.invokeMethod(batchSecService, "buildSingleCheckReq", batchReq, sec);
        assertThat(singleReq.getItems().get(0).getHasCreditReportFile()).isFalse();
        assertThat(singleReq.getItems().get(0).getHasMaterialFile()).isFalse();

        // 2. BatchSecurityCheckService 在预校验中记录其他材料未通过原因
        BatchSecurityCheckService batchCheckService = new BatchSecurityCheckService();
        ReflectionTestUtils.setField(batchCheckService, "sysAttachmentService", new SysAttachmentService());
        BatchSecurityCheckData data = new BatchSecurityCheckData();
        InvestmentPoolBo pool = buildPool(10L, "境外债五级库", "any", "none");
        data.pools.put(10L, pool);
        AdjustCheckDto.CheckResultItem ri = new AdjustCheckDto.CheckResultItem();
        ri.setTargetPoolId(10L);
        ri.setAdjustMode("调入");
        ri.setItemTag("manual");
        ri.setSecurityCode("TB001JB");
        ri.setCanAdjust(true);
        ReflectionTestUtils.invokeMethod(batchCheckService, "applyAttachmentRestrictionCheckFailures",
                singleReq, data, Collections.singletonList(ri));
        assertThat(ri.isCanAdjust()).isFalse();
        assertThat(ri.getFailReasons()).containsExactly("目标池[境外债五级库]要求其他材料，请在其他材料处上传附件或选择报告");

        // 3. 股票批量请求透传整批附件与单股票报告引用
        BatchStockPoolAdjustService batchStockService = new BatchStockPoolAdjustService();
        BatchStockAdjustReq stockBatchReq = new BatchStockAdjustReq();
        stockBatchReq.setPoolId(30L);
        stockBatchReq.setDirection("in");
        stockBatchReq.setHasReportFile(false);
        stockBatchReq.setHasMaterialFile(true);
        stockBatchReq.setMaterialSourceAttachmentIds(Collections.singletonList(55L));
        StockAdjustCheckReq stockCheckReq = ReflectionTestUtils.invokeMethod(
                batchStockService, "buildSingleCheckReq", stockBatchReq, "600000.SH", Collections.singletonList(66L));
        assertThat(stockCheckReq.getItems().get(0).getReportSourceAttachmentIds()).containsExactly(66L);
        assertThat(stockCheckReq.getItems().get(0).getMaterialSourceAttachmentIds()).containsExactly(55L);
        assertThat(stockCheckReq.getItems().get(0).getHasMaterialFile()).isTrue();
    }
}
