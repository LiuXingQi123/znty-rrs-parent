package com.znty.rrs.service;

import com.znty.rrs.common.constants.BusinessSwitches;
import com.znty.rrs.common.enums.AttachmentPurpose;
import com.znty.rrs.common.enums.AttachmentCategory;

import com.znty.rrs.common.util.AdjustStepHandlerExcludeUtil;
import com.znty.rrs.exception.BizException;
import com.znty.rrs.mapper.FlowMapper;
import com.znty.rrs.mapper.SecurityPoolAdjustMapper;
import com.znty.rrs.mapper.TempSecurityCodeMapper;
import com.znty.rrs.entity.bo.FlowEdgeBo;
import com.znty.rrs.entity.bo.NodeApprovalConfigBo;
import com.znty.rrs.entity.bo.NodeApprovalHandlerBo;
import com.znty.rrs.entity.bo.FlowNodeBo;
import com.znty.rrs.entity.bo.FlowVersionBo;
import com.znty.rrs.entity.bo.IpAdjustLogBo;
import com.znty.rrs.entity.bo.IpAdjustStepBo;
import com.znty.rrs.entity.bo.InvestmentPoolBo;
import com.znty.rrs.entity.securitypooladjustflow.SecurityPoolAdjustAuditDto;
import com.znty.rrs.entity.securitypooladjustflow.SecurityPoolAdjustAuditReq;
import com.znty.rrs.entity.securitypooladjust.RedirectPoolOptionDto;
import org.junit.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** SecurityPoolAdjustFlowServiceTest 测试类。 */
public class SecurityPoolAdjustFlowServiceTest {

    /** 普通审批节点不得修改申请人的调整原因和意见。 */
    @Test
    public void submitAdjustAuditShouldRejectReasonAdviceChangesAtApprovalStep() {
        SecurityPoolAdjustMapper mapper = mock(SecurityPoolAdjustMapper.class);
        FlowMapper flowMapper = mock(FlowMapper.class);
        // 构建审批服务与当前用户的正常审批待办
        SecurityPoolAdjustFlowService service = buildService(mapper, flowMapper);
        IpAdjustStepBo step = buildPendingStep(10L, "3", "研究员2");
        SecurityPoolAdjustAuditReq req = buildReq(10L, "3", "研究员2", "同意");
        req.setAdjustReason("审批人尝试修改原因");
        when(mapper.queryAdjustStepById(10L)).thenReturn(step);
        when(mapper.queryAdjustLogListForAudit(1L, "BATCH001"))
                .thenReturn(Collections.singletonList(buildLog("00", "2")));

        assertThatThrownBy(() -> service.submitAdjustAudit(req))
                .isInstanceOf(BizException.class)
                .hasMessage("仅驳回待修改提交时允许修改调整原因和意见");
        verify(mapper, never()).editAdjustLogReasonAdvice(any(), any(), any(), any());
        verify(mapper, never()).editAdjustStepProcess(any(), any(), any(), any());
    }

    /** 普通审批节点不得修改申请人的证券分析 */
    @Test
    public void submitAdjustAuditShouldRejectAnalysisChangesAtApprovalStep() {
        SecurityPoolAdjustMapper mapper = mock(SecurityPoolAdjustMapper.class);
        FlowMapper flowMapper = mock(FlowMapper.class);
        // 构建审批服务与当前用户的正常审批待办
        SecurityPoolAdjustFlowService service = buildService(mapper, flowMapper);
        IpAdjustStepBo step = buildPendingStep(10L, "3", "研究员2");
        SecurityPoolAdjustAuditReq req = buildReq(10L, "3", "研究员2", "同意");
        req.setIssuerAnalysis("审批人尝试修改证券分析");
        when(mapper.queryAdjustStepById(10L)).thenReturn(step);
        when(mapper.queryAdjustLogListForAudit(1L, "BATCH001"))
                .thenReturn(Collections.singletonList(buildLog("00", "2")));

        assertThatThrownBy(() -> service.submitAdjustAudit(req))
                .isInstanceOf(BizException.class)
                .hasMessage("仅驳回待修改提交时允许修改主体分析");
        verify(mapper, never()).editAdjustSnapshotAnalysis(any(), any(), any());
        verify(mapper, never()).editAdjustStepProcess(any(), any(), any(), any());
    }

    /** 验证 submitAdjustAuditShouldUseAdminOwnPendingStepWhenAdminIsHandler 测试场景。 */
    @Test
    public void submitAdjustAuditShouldUseAdminOwnPendingStepWhenAdminIsHandler() {
        SecurityPoolAdjustMapper mapper = mock(SecurityPoolAdjustMapper.class);
        // 构建流程审批服务实例测试数据
        SecurityPoolAdjustFlowService service = buildService(mapper);
        // 构建待处理流程步骤测试数据
        IpAdjustStepBo otherStep = buildPendingStep(10L, "3", "研究员2");
        // 构建待处理流程步骤测试数据
        IpAdjustStepBo adminStep = buildPendingStep(11L, "10000", "预留管理员");
        // 构建审批请求测试数据
        SecurityPoolAdjustAuditReq req = buildReq(10L, "10000", "预留管理员", "同意");
        when(mapper.queryAdjustStepById(10L)).thenReturn(otherStep);
        when(mapper.queryPendingStepByHandler(1L, "BATCH001", 10103L, "10000")).thenReturn(adminStep);
        when(mapper.editAdjustStepProcess(11L, "approve", "approve", "同意")).thenReturn(1);
        when(mapper.queryPendingStepCountByNode(1L, "BATCH001", 10103L)).thenReturn(1);
        // 构建调库日志测试数据
        IpAdjustLogBo tempLog = buildLog("00");
        tempLog.setSecurityCode("S001");
        when(mapper.queryAdjustLogListForAudit(1L, "BATCH001")).thenReturn(Collections.singletonList(tempLog));

        service.submitAdjustAudit(req);

        verify(mapper).editAdjustStepProcess(11L, "approve", "approve", "同意");
        verify(mapper, never()).editAdjustStepProcess(eq(10L), eq("approve"), eq("approve"), eq("同意"));
    }

    /** 验证 submitAdjustAuditShouldKeepAdminSuffixWhenAdminActsForOtherHandler 测试场景。 */
    @Test
    public void submitAdjustAuditShouldKeepAdminSuffixWhenAdminActsForOtherHandler() {
        SecurityPoolAdjustMapper mapper = mock(SecurityPoolAdjustMapper.class);
        // 构建流程审批服务实例测试数据
        SecurityPoolAdjustFlowService service = buildService(mapper);
        // 构建待处理流程步骤测试数据
        IpAdjustStepBo otherStep = buildPendingStep(10L, "3", "研究员2");
        // 构建审批请求测试数据
        SecurityPoolAdjustAuditReq req = buildReq(10L, "10000", "预留管理员", "同意");
        when(mapper.queryAdjustStepById(10L)).thenReturn(otherStep);
        when(mapper.queryPendingStepByHandler(1L, "BATCH001", 10103L, "10000")).thenReturn(null);
        when(mapper.editAdjustStepProcess(10L, "approve", "approve", "同意（由管理员操作）")).thenReturn(1);
        when(mapper.queryPendingStepCountByNode(1L, "BATCH001", 10103L)).thenReturn(1);
        // 构建调库日志测试数据
        IpAdjustLogBo tempLog = buildLog("00");
        tempLog.setSecurityCode("S001");
        when(mapper.queryAdjustLogListForAudit(1L, "BATCH001")).thenReturn(Collections.singletonList(tempLog));

        service.submitAdjustAudit(req);

        verify(mapper).editAdjustStepProcess(10L, "approve", "approve", "同意（由管理员操作）");
    }

    /** 验证 submitAdjustAuditShouldRejectNormalUserActingForOtherHandler 测试场景。 */
    @Test
    public void submitAdjustAuditShouldRejectNormalUserActingForOtherHandler() {
        SecurityPoolAdjustMapper mapper = mock(SecurityPoolAdjustMapper.class);
        // 构建流程审批服务实例测试数据
        SecurityPoolAdjustFlowService service = buildService(mapper);
        // 构建待处理流程步骤测试数据
        IpAdjustStepBo otherStep = buildPendingStep(10L, "3", "研究员2");
        // 构建审批请求测试数据
        SecurityPoolAdjustAuditReq req = buildReq(10L, "2", "研究员1", "同意");
        when(mapper.queryAdjustStepById(10L)).thenReturn(otherStep);

        try {
            service.submitAdjustAudit(req);
        } catch (Exception e) {
            assertThat(e).isInstanceOf(BizException.class);
            assertThat(e.getMessage()).contains("当前用户不是该步骤处理人");
            verify(mapper, never()).editAdjustStepProcess(eq(10L), eq("approve"), eq("approve"), eq("同意"));
            return;
        }
        throw new AssertionError("普通用户代办他人步骤时应抛出业务异常");
    }

    /** 验证 submitAdjustAuditShouldRejectAdminNameWithoutAdminId 测试场景。 */
    @Test
    public void submitAdjustAuditShouldRejectAdminNameWithoutAdminId() {
        SecurityPoolAdjustMapper mapper = mock(SecurityPoolAdjustMapper.class);
        // 构建流程审批服务实例测试数据
        SecurityPoolAdjustFlowService service = buildService(mapper);
        // 构建待处理流程步骤测试数据
        IpAdjustStepBo otherStep = buildPendingStep(10L, "3", "研究员2");
        // 构建名称为管理员但 ID 非 1 的审批请求测试数据
        SecurityPoolAdjustAuditReq req = buildReq(10L, "2", "管理员", "同意");
        when(mapper.queryAdjustStepById(10L)).thenReturn(otherStep);

        try {
            service.submitAdjustAudit(req);
        } catch (Exception e) {
            assertThat(e).isInstanceOf(BizException.class);
            assertThat(e.getMessage()).contains("当前用户不是该步骤处理人");
            verify(mapper, never()).editAdjustStepProcess(eq(10L), eq("approve"), eq("approve"), eq("同意"));
            return;
        }
        throw new AssertionError("非 1 用户仅名称为管理员时应抛出业务异常");
    }

    /** 验证 submitAdjustAuditShouldRejectSubmitterProcessLaterStep 测试场景。 */
    @Test
    public void submitAdjustAuditShouldRejectSubmitterProcessLaterStep() {
        SecurityPoolAdjustMapper mapper = mock(SecurityPoolAdjustMapper.class);
        // 构建流程审批服务实例测试数据
        SecurityPoolAdjustFlowService service = buildService(mapper);
        // 构建发起人后续待处理步骤测试数据
        IpAdjustStepBo step = buildPendingStep(10L, "2", "研究员1");
        // 构建发起人审批请求测试数据
        SecurityPoolAdjustAuditReq req = buildReq(10L, "2", "研究员1", "同意");
        when(mapper.queryAdjustStepById(10L)).thenReturn(step);
        when(mapper.queryAdjustLogListForAudit(1L, "BATCH001")).thenReturn(Collections.singletonList(buildLog("00", "2")));

        try {
            service.submitAdjustAudit(req);
        } catch (Exception e) {
            assertThat(e).isInstanceOf(BizException.class);
            assertThat(e.getMessage()).contains("发起人不能参与后续流程操作");
            verify(mapper, never()).editAdjustStepProcess(eq(10L), eq("approve"), eq("approve"), eq("同意"));
            return;
        }
        throw new AssertionError("发起人处理后续步骤时应抛出业务异常");
    }

    /** 验证 submitAdjustAuditShouldAllowAdminSubmitterProcessLaterStep 测试场景。 */
    @Test
    public void submitAdjustAuditShouldAllowAdminSubmitterProcessLaterStep() {
        SecurityPoolAdjustMapper mapper = mock(SecurityPoolAdjustMapper.class);
        // 构建流程审批服务实例测试数据
        SecurityPoolAdjustFlowService service = buildService(mapper);
        // 构建管理员待处理步骤测试数据
        IpAdjustStepBo step = buildPendingStep(10L, "1", "管理员");
        // 构建管理员审批请求测试数据
        SecurityPoolAdjustAuditReq req = buildReq(10L, "1", "管理员", "同意");
        when(mapper.queryAdjustStepById(10L)).thenReturn(step);
        when(mapper.editAdjustStepProcess(10L, "approve", "approve", "同意")).thenReturn(1);
        when(mapper.queryPendingStepCountByNode(1L, "BATCH001", 10103L)).thenReturn(1);
        when(mapper.queryAdjustLogListForAudit(1L, "BATCH001")).thenReturn(Collections.singletonList(buildLog("00", "1")));

        service.submitAdjustAudit(req);

        verify(mapper).editAdjustStepProcess(10L, "approve", "approve", "同意");
    }

    /** 验证中间审核节点通过后仍保持流程中状态。 */
    @Test
    public void submitAdjustAuditShouldKeepProcessingStatusForMiddleApprovalNode() {
        SecurityPoolAdjustMapper mapper = mock(SecurityPoolAdjustMapper.class);
        FlowMapper flowMapper = mock(FlowMapper.class);
        // 构建流程审批服务实例测试数据
        SecurityPoolAdjustFlowService service = buildService(mapper, flowMapper);
        // 构建部门负责人审核节点测试数据
        IpAdjustStepBo step = buildPendingStep(10L, "3", "研究员2");
        step.setApprovalStrategy("preempt");
        step.setNodeLabel("部门负责人审核");
        // 构建审批请求测试数据
        SecurityPoolAdjustAuditReq req = buildReq(10L, "3", "研究员2", "同意");
        when(mapper.queryAdjustStepById(10L)).thenReturn(step);
        when(mapper.editAdjustStepProcess(10L, "approve", "approve", "同意")).thenReturn(1);
        when(mapper.queryAdjustLogListForAudit(1L, "BATCH001")).thenReturn(Collections.singletonList(buildLog("00", "2")));
        // 构建当前审核节点测试数据
        FlowNodeBo currentNode = buildFlowNode(10103L, "n3", "approval", "部门负责人审核");
        // 构建后续审核节点测试数据
        FlowNodeBo nextNode = buildFlowNode(10104L, "n4", "approval", "风控负责人审核");
        // 构建通过流转连线测试数据
        FlowEdgeBo edge = buildFlowEdge(10103L, 10104L, "approve");
        FlowVersionBo version = new FlowVersionBo();
        version.setId(1L);
        when(flowMapper.queryFlowNodeById(10103L)).thenReturn(currentNode);
        when(flowMapper.queryFlowVersionById(1L)).thenReturn(version);
        when(flowMapper.queryFlowNodeListByVersionId(1L)).thenReturn(Arrays.asList(currentNode, nextNode));
        when(flowMapper.queryFlowEdgeListByVersionId(1L)).thenReturn(Collections.singletonList(edge));
        when(flowMapper.queryCondRuleListByVersionId(1L)).thenReturn(Collections.emptyList());
        when(flowMapper.queryApprovalConfigListByVersionId(1L)).thenReturn(Collections.emptyList());
        when(flowMapper.queryApprovalHandlerListByVersionId(1L)).thenReturn(Collections.emptyList());

        service.submitAdjustAudit(req);

        verify(mapper).editAdjustLogAuditStatus(eq(1L), eq("BATCH001"), eq("00"), any());
        verify(mapper, never()).editAdjustLogAuditStatus(eq(1L), eq("BATCH001"), eq("20"), any());
    }

    /** 验证发起人驳回后重新提交时将分析内容和转换价值写入本批快照 */
    @Test
    public void submitAdjustAuditShouldAllowSubmitterModifyRejectedProcess() {
        SecurityPoolAdjustMapper mapper = mock(SecurityPoolAdjustMapper.class);
        FlowMapper flowMapper = mock(FlowMapper.class);
        // 构建流程审批服务实例测试数据
        SecurityPoolAdjustFlowService service = buildService(mapper, flowMapper);
        // 构建发起人修改节点待处理步骤测试数据
        IpAdjustStepBo step = buildPendingStep(10L, "2", "研究员1");
        step.setNodeLabel("流程发起人修改");
        step.setApprovalStrategy("initiator");
        // 构建发起人审批请求测试数据
        SecurityPoolAdjustAuditReq req = buildReq(10L, "2", "研究员1", "已修改");
        req.setAdjustReason("补充后的调整原因");
        req.setAdjustAdvice("");
        req.setIssuerAnalysis("补充后的证券分析");
        req.setConvertValue(new BigDecimal("112.8123"));
        when(mapper.editAdjustLogReasonAdvice(1L, "BATCH001", "补充后的调整原因", "")).thenReturn(1);
        when(mapper.editAdjustSnapshotAnalysis(1L, "BATCH001", "补充后的证券分析")).thenReturn(1);
        when(mapper.queryAdjustStepById(10L)).thenReturn(step);
        when(mapper.editAdjustStepProcess(10L, "submit", "submit", "已修改")).thenReturn(1);
        when(mapper.queryAdjustLogListForAudit(1L, "BATCH001")).thenReturn(Collections.singletonList(buildLog("11", "2")));
        // 构建流程快照：修改节点 -> 复核节点（避免流程直接结束触发落地）
        FlowNodeBo modifyNode = buildFlowNode(10103L, "n4", "approval", "流程发起人修改");
        FlowNodeBo reviewerNode = buildFlowNode(10104L, "n3", "approval", "研究员B复核");
        FlowEdgeBo edge = buildFlowEdge(10103L, 10104L, "resubmit");
        FlowVersionBo version = new FlowVersionBo();
        version.setId(1L);
        when(flowMapper.queryFlowNodeById(10103L)).thenReturn(modifyNode);
        when(flowMapper.queryFlowVersionById(1L)).thenReturn(version);
        when(flowMapper.queryFlowNodeListByVersionId(1L)).thenReturn(Arrays.asList(modifyNode, reviewerNode));
        when(flowMapper.queryFlowEdgeListByVersionId(1L)).thenReturn(Collections.singletonList(edge));
        when(flowMapper.queryCondRuleListByVersionId(1L)).thenReturn(Collections.emptyList());
        when(flowMapper.queryApprovalConfigListByVersionId(1L)).thenReturn(Collections.emptyList());
        when(flowMapper.queryApprovalHandlerListByVersionId(1L)).thenReturn(Collections.emptyList());

        service.submitAdjustAudit(req);

        verify(mapper).editAdjustLogReasonAdvice(1L, "BATCH001", "补充后的调整原因", "");
        verify(mapper).editAdjustSnapshotAnalysis(1L, "BATCH001", "补充后的证券分析");
        verify(mapper).editAdjustSnapshotExtraFields(1L, "BATCH001", null, new BigDecimal("112.8123"), null, null, null, null);

        verify(mapper).editAdjustStepProcess(10L, "submit", "submit", "已修改");
    }

    /** 验证驳回待修改提交时保存附件变更。 */
    @Test
    public void submitAdjustAuditShouldSaveAttachmentChangesWhenModifySubmit() {
        SecurityPoolAdjustMapper mapper = mock(SecurityPoolAdjustMapper.class);
        SysAttachmentService attachmentService = mock(SysAttachmentService.class);
        FlowMapper flowMapper = mock(FlowMapper.class);
        // 构建流程审批服务实例测试数据
        SecurityPoolAdjustFlowService service = new SecurityPoolAdjustFlowService();
        ReflectionTestUtils.setField(service, "reportService", mock(ReportService.class));
        ReflectionTestUtils.setField(service, "securityPoolAdjustMapper", mapper);
        ReflectionTestUtils.setField(service, "flowMapper", flowMapper);
        ReflectionTestUtils.setField(service, "sysAttachmentService", attachmentService);
        // 构建发起人修改节点待处理步骤测试数据
        IpAdjustStepBo step = buildPendingStep(10L, "2", "研究员1");
        step.setNodeLabel("流程发起人修改");
        step.setApprovalStrategy("initiator");
        // 构建发起人审批请求测试数据
        SecurityPoolAdjustAuditReq req = buildReq(10L, "2", "研究员1", "已修改");
        SecurityPoolAdjustAuditReq.AttachmentChange change = new SecurityPoolAdjustAuditReq.AttachmentChange();
        change.setAdjustLogId(1L);
        change.setCreditReportFileIndexes(Collections.singletonList(0));
        change.setMaterialFileIndexes(Collections.singletonList(1));
        change.setCreditReportSourceAttachmentIds(Collections.singletonList(7L));
        change.setMaterialSourceAttachmentIds(Collections.singletonList(8L));
        change.setDeleteAttachmentIds(Collections.singletonList(9L));
        req.setAttachmentChanges(Collections.singletonList(change));
        when(mapper.queryAdjustStepById(10L)).thenReturn(step);
        when(mapper.editAdjustStepProcess(10L, "submit", "submit", "已修改")).thenReturn(1);
        when(mapper.queryAdjustLogListForAudit(1L, "BATCH001")).thenReturn(Collections.singletonList(buildLog(1L, "11", "2")));
        // 构建流程快照：修改节点 -> 复核节点（避免流程直接结束触发落地）
        FlowNodeBo modifyNode = buildFlowNode(10103L, "n4", "approval", "流程发起人修改");
        FlowNodeBo reviewerNode = buildFlowNode(10104L, "n3", "approval", "研究员B复核");
        FlowEdgeBo edge = buildFlowEdge(10103L, 10104L, "resubmit");
        FlowVersionBo version = new FlowVersionBo();
        version.setId(1L);
        when(flowMapper.queryFlowNodeById(10103L)).thenReturn(modifyNode);
        when(flowMapper.queryFlowVersionById(1L)).thenReturn(version);
        when(flowMapper.queryFlowNodeListByVersionId(1L)).thenReturn(Arrays.asList(modifyNode, reviewerNode));
        when(flowMapper.queryFlowEdgeListByVersionId(1L)).thenReturn(Collections.singletonList(edge));
        when(flowMapper.queryCondRuleListByVersionId(1L)).thenReturn(Collections.emptyList());
        when(flowMapper.queryApprovalConfigListByVersionId(1L)).thenReturn(Collections.emptyList());
        when(flowMapper.queryApprovalHandlerListByVersionId(1L)).thenReturn(Collections.emptyList());

        service.submitAdjustAudit(req, Collections.emptyList());

        verify(attachmentService).deleteAdjustLogAttachments(1L, Collections.singletonList(9L));
        verify(attachmentService).bindAttachments(1L, Collections.singletonList(0),
                AttachmentCategory.CREDIT_REPORT_HAND.getCode(), null);
        verify(attachmentService).bindAttachments(1L, Collections.singletonList(1),
                AttachmentCategory.MATERIAL_HAND.getCode(), null);
        verify(attachmentService).copyReportAttachments(1L, Collections.singletonList(7L),
                AttachmentPurpose.CREDIT_REPORT.getCode(), "2");
        verify(attachmentService).copyReportAttachments(1L, Collections.singletonList(8L),
                AttachmentPurpose.MATERIAL.getCode(), "2");
        verify(mapper).editAdjustStepProcess(10L, "submit", "submit", "已修改");
    }

    /** 构建流程审批服务实例测试数据。 */
    private SecurityPoolAdjustFlowService buildService(SecurityPoolAdjustMapper mapper) {
        return buildService(mapper, mock(SysAttachmentService.class));
    }

    /** 构建流程审批服务实例测试数据。 */
    private SecurityPoolAdjustFlowService buildService(SecurityPoolAdjustMapper mapper, SysAttachmentService attachmentService) {
        SecurityPoolAdjustFlowService service = new SecurityPoolAdjustFlowService();
        ReflectionTestUtils.setField(service, "reportService", mock(ReportService.class));
        ReflectionTestUtils.setField(service, "securityPoolAdjustMapper", mapper);
        ReflectionTestUtils.setField(service, "flowMapper", mock(FlowMapper.class));
        ReflectionTestUtils.setField(service, "sysAttachmentService", attachmentService);
        return service;
    }

    /** 构建流程审批服务实例测试数据。 */
    private SecurityPoolAdjustFlowService buildService(SecurityPoolAdjustMapper mapper, FlowMapper flowMapper) {
        SecurityPoolAdjustFlowService service = new SecurityPoolAdjustFlowService();
        ReflectionTestUtils.setField(service, "reportService", mock(ReportService.class));
        ReflectionTestUtils.setField(service, "securityPoolAdjustMapper", mapper);
        ReflectionTestUtils.setField(service, "flowMapper", flowMapper);
        ReflectionTestUtils.setField(service, "sysAttachmentService", mock(SysAttachmentService.class));
        return service;
    }

    /** 构建审批请求测试数据。 */
    private SecurityPoolAdjustAuditReq buildReq(Long stepId, String handlerId, String handlerName, String comment) {
        SecurityPoolAdjustAuditReq req = new SecurityPoolAdjustAuditReq();
        req.setStepId(stepId);
        req.setAdjustLogId(1L);
        req.setAdjustBatchNo("BATCH001");
        req.setProcessAction("approve");
        req.setProcessComment(comment);
        req.setHandlerId(handlerId);
        req.setHandlerName(handlerName);
        return req;
    }

    /** 构建待处理流程步骤测试数据。 */
    private IpAdjustStepBo buildPendingStep(Long id, String handlerId, String handlerName) {
        IpAdjustStepBo step = new IpAdjustStepBo();
        step.setId(id);
        step.setAdjustLogId(1L);
        step.setAdjustBatchNo("BATCH001");
        step.setFlowNodeId(10103L);
        step.setNodeLabel("研究员B复核");
        step.setNodeType("approval");
        step.setApprovalStrategy("all");
        step.setStepStatus("pending");
        step.setHandlerId(handlerId);
        step.setHandlerName(handlerName);
        return step;
    }

    /** 构建流程节点测试数据。 */
    private FlowNodeBo buildFlowNode(Long id, String nodeId, String nodeType, String label) {
        FlowNodeBo node = new FlowNodeBo();
        node.setId(id);
        node.setVersionId(1L);
        node.setFlowId(101L);
        node.setNodeId(nodeId);
        node.setNodeType(nodeType);
        node.setLabel(label);
        node.setSortOrder(1);
        return node;
    }

    /** 构建流程连线测试数据。 */
    private FlowEdgeBo buildFlowEdge(Long fromNodeId, Long toNodeId, String routeAction) {
        FlowEdgeBo edge = new FlowEdgeBo();
        edge.setFromNodeId(fromNodeId);
        edge.setToNodeId(toNodeId);
        edge.setRouteAction(routeAction);
        return edge;
    }

    /** 模拟流程快照查询。 */
    private void mockFlowSnapshot(FlowMapper flowMapper, FlowNodeBo node, FlowEdgeBo edge) {
        FlowVersionBo version = new FlowVersionBo();
        version.setId(1L);
        when(flowMapper.queryFlowNodeById(node.getId())).thenReturn(node);
        when(flowMapper.queryFlowVersionById(1L)).thenReturn(version);
        when(flowMapper.queryFlowNodeListByVersionId(1L)).thenReturn(Collections.singletonList(node));
        when(flowMapper.queryFlowEdgeListByVersionId(1L)).thenReturn(Collections.singletonList(edge));
        when(flowMapper.queryCondRuleListByVersionId(1L)).thenReturn(Collections.emptyList());
        when(flowMapper.queryApprovalConfigListByVersionId(1L)).thenReturn(Collections.emptyList());
        when(flowMapper.queryApprovalHandlerListByVersionId(1L)).thenReturn(Collections.emptyList());
    }

    /** 模拟推进到下一审批节点所需的流程快照。 */
    private void mockFlowAdvance(FlowMapper flowMapper, FlowNodeBo currentNode, FlowNodeBo nextNode,
                                 FlowEdgeBo edge, NodeApprovalConfigBo nextConfig,
                                 List<NodeApprovalHandlerBo> nextHandlers) {
        FlowVersionBo version = new FlowVersionBo();
        version.setId(1L);
        when(flowMapper.queryFlowNodeById(currentNode.getId())).thenReturn(currentNode);
        when(flowMapper.queryFlowVersionById(1L)).thenReturn(version);
        when(flowMapper.queryFlowNodeListByVersionId(1L)).thenReturn(Arrays.asList(currentNode, nextNode));
        when(flowMapper.queryFlowEdgeListByVersionId(1L)).thenReturn(Collections.singletonList(edge));
        when(flowMapper.queryCondRuleListByVersionId(1L)).thenReturn(Collections.emptyList());
        when(flowMapper.queryApprovalConfigListByVersionId(1L)).thenReturn(Collections.singletonList(nextConfig));
        when(flowMapper.queryApprovalHandlerListByVersionId(1L)).thenReturn(nextHandlers);
    }

    /** 构建审批节点配置。 */
    private NodeApprovalConfigBo buildApprovalConfig(Long id, Long nodeId, String strategy) {
        NodeApprovalConfigBo config = new NodeApprovalConfigBo();
        config.setId(id);
        config.setNodeId(nodeId);
        config.setApprovalStrategy(strategy);
        return config;
    }

    /** 构建审批处理人配置（人员）。 */
    private NodeApprovalHandlerBo buildApprovalHandler(Long id, Long approvalConfigId, Long handlerId, String handlerName) {
        NodeApprovalHandlerBo handler = new NodeApprovalHandlerBo();
        handler.setId(id);
        handler.setApprovalConfigId(approvalConfigId);
        handler.setHandlerType("user");
        handler.setHandlerId(handlerId);
        handler.setHandlerName(handlerName);
        return handler;
    }

    /** 构建调库日志测试数据。 */
    private IpAdjustLogBo buildLog(String auditStatus) {
        IpAdjustLogBo log = new IpAdjustLogBo();
        log.setAuditStatus(auditStatus);
        return log;
    }

    /** 构建调库日志测试数据。 */
    private IpAdjustLogBo buildLog(String auditStatus, String adjusterId) {
        IpAdjustLogBo log = buildLog(auditStatus);
        log.setAdjusterId(adjusterId);
        return log;
    }

    /** 构建调库日志测试数据。 */
    private IpAdjustLogBo buildLog(Long id, String auditStatus, String adjusterId) {
        IpAdjustLogBo log = buildLog(auditStatus, adjusterId);
        log.setId(id);
        return log;
    }

    /** 推进下一审批节点时排除本批次已参与处理人。 */
    @Test
    public void submitAdjustAuditShouldExcludeParticipatedHandlersWhenCreateNextPending() {
        SecurityPoolAdjustMapper mapper = mock(SecurityPoolAdjustMapper.class);
        FlowMapper flowMapper = mock(FlowMapper.class);
        SecurityPoolAdjustFlowService service = buildService(mapper, flowMapper);

        IpAdjustStepBo step = buildPendingStep(10L, "3", "研究员2");
        step.setApprovalStrategy("preempt");
        step.setNodeLabel("部门负责人审核");
        SecurityPoolAdjustAuditReq req = buildReq(10L, "3", "研究员2", "同意");
        when(mapper.queryAdjustStepById(10L)).thenReturn(step);
        when(mapper.editAdjustStepProcess(10L, "approve", "approve", "同意")).thenReturn(1);
        when(mapper.queryAdjustLogListForAudit(1L, "BATCH001")).thenReturn(Collections.singletonList(buildLog("00", "2")));

        FlowNodeBo currentNode = buildFlowNode(10103L, "n3", "approval", "部门负责人审核");
        FlowNodeBo nextNode = buildFlowNode(10104L, "n4", "approval", "风控负责人审核");
        FlowEdgeBo edge = buildFlowEdge(10103L, 10104L, "approve");
        NodeApprovalConfigBo nextConfig = buildApprovalConfig(201L, 10104L, "preempt");
        NodeApprovalHandlerBo participatedHandler = buildApprovalHandler(301L, 201L, 3L, "研究员2");
        NodeApprovalHandlerBo availableHandler = buildApprovalHandler(302L, 201L, 4L, "研究员3");
        mockFlowAdvance(flowMapper, currentNode, nextNode, edge, nextConfig,
                Arrays.asList(participatedHandler, availableHandler));

        IpAdjustStepBo submitStep = buildPendingStep(1L, "2", "研究员1");
        submitStep.setStepStatus("submit");
        submitStep.setProcessAction("submit");
        IpAdjustStepBo processed = buildPendingStep(10L, "3", "研究员2");
        processed.setStepStatus("approve");
        processed.setProcessAction("approve");
        when(mapper.queryAdjustStepByBatchList(1L, "BATCH001")).thenReturn(Arrays.asList(submitStep, processed));

        service.submitAdjustAudit(req);

        ArgumentCaptor<IpAdjustStepBo> captor = ArgumentCaptor.forClass(IpAdjustStepBo.class);
        verify(mapper, times(1)).addAdjustStep(captor.capture());
        assertThat(captor.getValue().getHandlerId()).isEqualTo("4");
        assertThat(captor.getValue().getHandlerName()).isEqualTo("研究员3");
        assertThat(captor.getValue().getStepStatus()).isEqualTo("pending");
    }

    /** 下一审批节点配置人全部已真正审核过时抛业务异常且不落步骤。 */
    @Test
    public void submitAdjustAuditShouldRejectWhenNoAvailableHandlerAfterExclude() {
        SecurityPoolAdjustMapper mapper = mock(SecurityPoolAdjustMapper.class);
        FlowMapper flowMapper = mock(FlowMapper.class);
        SecurityPoolAdjustFlowService service = buildService(mapper, flowMapper);

        IpAdjustStepBo step = buildPendingStep(10L, "3", "研究员2");
        step.setApprovalStrategy("preempt");
        step.setNodeLabel("部门负责人审核");
        SecurityPoolAdjustAuditReq req = buildReq(10L, "3", "研究员2", "同意");
        when(mapper.queryAdjustStepById(10L)).thenReturn(step);
        when(mapper.editAdjustStepProcess(10L, "approve", "approve", "同意")).thenReturn(1);
        when(mapper.queryAdjustLogListForAudit(1L, "BATCH001")).thenReturn(Collections.singletonList(buildLog("00", "2")));

        FlowNodeBo currentNode = buildFlowNode(10103L, "n3", "approval", "部门负责人审核");
        FlowNodeBo nextNode = buildFlowNode(10104L, "n4", "approval", "风控负责人审核");
        FlowEdgeBo edge = buildFlowEdge(10103L, 10104L, "approve");
        NodeApprovalConfigBo nextConfig = buildApprovalConfig(201L, 10104L, "preempt");
        NodeApprovalHandlerBo onlyParticipated = buildApprovalHandler(301L, 201L, 3L, "研究员2");
        mockFlowAdvance(flowMapper, currentNode, nextNode, edge, nextConfig,
                Collections.singletonList(onlyParticipated));
        IpAdjustStepBo processed = buildPendingStep(10L, "3", "研究员2");
        processed.setStepStatus("approve");
        processed.setProcessAction("approve");
        when(mapper.queryAdjustStepByBatchList(1L, "BATCH001")).thenReturn(Collections.singletonList(processed));

        try {
            service.submitAdjustAudit(req);
        } catch (Exception e) {
            assertThat(e).isInstanceOf(BizException.class);
            assertThat(e.getMessage()).contains(AdjustStepHandlerExcludeUtil.NO_AVAILABLE_HANDLER_MSG);
            verify(mapper, never()).addAdjustStep(any(IpAdjustStepBo.class));
            return;
        }
        throw new AssertionError("下一节点无可用审批人时应抛出业务异常");
    }

    /** 抢占跳过的人仍可作为下一节点审批人。 */
    @Test
    public void submitAdjustAuditShouldKeepSkippedHandlerForNextNode() {
        SecurityPoolAdjustMapper mapper = mock(SecurityPoolAdjustMapper.class);
        FlowMapper flowMapper = mock(FlowMapper.class);
        SecurityPoolAdjustFlowService service = buildService(mapper, flowMapper);

        IpAdjustStepBo step = buildPendingStep(10L, "3", "研究员2");
        step.setApprovalStrategy("preempt");
        step.setNodeLabel("部门负责人审核");
        SecurityPoolAdjustAuditReq req = buildReq(10L, "3", "研究员2", "同意");
        when(mapper.queryAdjustStepById(10L)).thenReturn(step);
        when(mapper.editAdjustStepProcess(10L, "approve", "approve", "同意")).thenReturn(1);
        when(mapper.queryAdjustLogListForAudit(1L, "BATCH001")).thenReturn(Collections.singletonList(buildLog("00", "2")));

        FlowNodeBo currentNode = buildFlowNode(10103L, "n3", "approval", "部门负责人审核");
        FlowNodeBo nextNode = buildFlowNode(10104L, "n4", "approval", "风控负责人审核");
        FlowEdgeBo edge = buildFlowEdge(10103L, 10104L, "approve");
        NodeApprovalConfigBo nextConfig = buildApprovalConfig(201L, 10104L, "preempt");
        mockFlowAdvance(flowMapper, currentNode, nextNode, edge, nextConfig,
                Collections.singletonList(buildApprovalHandler(301L, 201L, 4L, "研究员3")));

        IpAdjustStepBo processed = buildPendingStep(10L, "3", "研究员2");
        processed.setStepStatus("approve");
        processed.setProcessAction("approve");
        IpAdjustStepBo skipped = buildPendingStep(11L, "4", "研究员3");
        skipped.setStepStatus("approve");
        skipped.setProcessAction("skipped");
        when(mapper.queryAdjustStepByBatchList(1L, "BATCH001")).thenReturn(Arrays.asList(processed, skipped));

        service.submitAdjustAudit(req);

        ArgumentCaptor<IpAdjustStepBo> captor = ArgumentCaptor.forClass(IpAdjustStepBo.class);
        verify(mapper, times(1)).addAdjustStep(captor.capture());
        assertThat(captor.getValue().getHandlerId()).isEqualTo("4");
        assertThat(captor.getValue().getStepStatus()).isEqualTo("pending");
    }

    /** 复核驳回后由发起人修改重提，原驳回人及同节点已通过会签人仍可进入复核节点，发起人保持排除 */
    @Test
    public void submitAdjustAuditShouldKeepRejectedAndSameNodeApprovedHandlersOnResubmit() {
        SecurityPoolAdjustMapper mapper = mock(SecurityPoolAdjustMapper.class);
        FlowMapper flowMapper = mock(FlowMapper.class);
        SecurityPoolAdjustFlowService service = buildService(mapper, flowMapper);

        // 研究员2在修改节点重新提交，流转回研究员B复核节点(10103L)
        IpAdjustStepBo modifyStep = buildPendingStep(20L, "2", "研究员2");
        modifyStep.setFlowNodeId(10104L);
        modifyStep.setApprovalStrategy("initiator");
        modifyStep.setNodeLabel("研究员A修改");
        SecurityPoolAdjustAuditReq req = buildReq(20L, "2", "研究员2", "已补充材料");
        when(mapper.queryAdjustStepById(20L)).thenReturn(modifyStep);
        when(mapper.editAdjustStepProcess(20L, "submit", "submit", "已补充材料")).thenReturn(1);
        when(mapper.queryAdjustLogListForAudit(1L, "BATCH001")).thenReturn(Collections.singletonList(buildLog("11", "2")));

        FlowNodeBo modifyNode = buildFlowNode(10104L, "n4", "approval", "研究员A修改");
        FlowNodeBo reviewNode = buildFlowNode(10103L, "n3", "approval", "研究员B复核");
        FlowEdgeBo resubmitEdge = buildFlowEdge(10104L, 10103L, "resubmit");
        NodeApprovalConfigBo reviewConfig = buildApprovalConfig(201L, 10103L, "preempt");
        mockFlowAdvance(flowMapper, modifyNode, reviewNode, resubmitEdge, reviewConfig,
                Arrays.asList(
                        buildApprovalHandler(301L, 201L, 1L, "研究员1"),
                        buildApprovalHandler(302L, 201L, 2L, "研究员2"),
                        buildApprovalHandler(303L, 201L, 3L, "研究员3"),
                        buildApprovalHandler(304L, 201L, 4L, "研究员4")));

        IpAdjustStepBo initSubmit = buildPendingStep(1L, "2", "研究员2");
        initSubmit.setFlowNodeId(10102L);
        initSubmit.setStepStatus("submit");
        initSubmit.setProcessAction("submit");
        IpAdjustStepBo firstReject = buildPendingStep(2L, "1", "研究员1");
        firstReject.setFlowNodeId(10103L);
        firstReject.setStepStatus("reject");
        firstReject.setProcessAction("reject");
        IpAdjustStepBo sameNodeApprove = buildPendingStep(3L, "3", "研究员3");
        sameNodeApprove.setFlowNodeId(10103L);
        sameNodeApprove.setStepStatus("approve");
        sameNodeApprove.setProcessAction("approve");
        IpAdjustStepBo modifyResubmit = buildPendingStep(20L, "2", "研究员2");
        modifyResubmit.setFlowNodeId(10104L);
        modifyResubmit.setStepStatus("submit");
        modifyResubmit.setProcessAction("submit");
        when(mapper.queryAdjustStepByBatchList(1L, "BATCH001"))
                .thenReturn(Arrays.asList(initSubmit, firstReject, sameNodeApprove, modifyResubmit));

        service.submitAdjustAudit(req);

        ArgumentCaptor<IpAdjustStepBo> captor = ArgumentCaptor.forClass(IpAdjustStepBo.class);
        verify(mapper, times(3)).addAdjustStep(captor.capture());
        assertThat(captor.getAllValues())
                .extracting(IpAdjustStepBo::getHandlerId)
                .containsExactly("1", "3", "4");
    }

    /** 评级联动改判：改判池在矩阵允许列表内时，应更新日志目标池并落地到改判池。 */
    @Test
    public void finishAdjustBatchShouldRedirectToApprovedPool() throws Exception {
        SecurityPoolAdjustMapper mapper = mock(SecurityPoolAdjustMapper.class);
        SysAttachmentService attachmentService = mock(SysAttachmentService.class);
        SecurityPoolAdjustFlowService service = buildService(mapper, attachmentService);
        SecurityPoolAdjustService securityPoolAdjustService = mock(SecurityPoolAdjustService.class);
        ReflectionTestUtils.setField(service, "securityPoolAdjustService", securityPoolAdjustService);

        IpAdjustStepBo step = buildPendingStep(10L, "1", "管理员");
        IpAdjustLogBo log = buildLog(1L, "00", "1");
        log.setSecurityCode("S001");
        log.setAdjustMode("调入");
        log.setTargetPoolId(10L);
        log.setPoolType("credit_bond");
        when(mapper.queryAdjustLogListForAudit(1L, "BATCH001")).thenReturn(Collections.singletonList(log));
        // 改判池在矩阵允许列表内
        RedirectPoolOptionDto redirectPool = new RedirectPoolOptionDto();
        redirectPool.setId(20L);
        redirectPool.setPoolName("一级库");
        redirectPool.setPoolFullName("信用债大库(new)/一级库");
        when(securityPoolAdjustService.queryRedirectPoolOptions("S001", 1L)).thenReturn(Collections.singletonList(redirectPool));
        when(mapper.editAdjustLogTargetPool(1L, 20L, "一级库")).thenReturn(1);
        when(mapper.editActiveAdjustLogAuditStatus(1L, "BATCH001", "20")).thenReturn(1);

        ReflectionTestUtils.invokeMethod(service, "finishAdjustBatch", step, 20L);

        // 验证更新日志目标池为改判池
        verify(mapper).editAdjustLogTargetPool(1L, 20L, "一级库");
        // 验证复用统一落池方法并使用改判池
        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<IpAdjustLogBo>> captor = ArgumentCaptor.forClass((Class) List.class);
        verify(securityPoolAdjustService).applyPoolStatusChanges(captor.capture());
        assertThat(captor.getValue().get(0).getTargetPoolId()).isEqualTo(20L);
    }

    /** 评级联动改判：改判池不在矩阵允许列表内时应抛出异常。 */
    @Test
    public void finishAdjustBatchShouldRejectRedirectPoolNotInMatrix() throws Exception {
        SecurityPoolAdjustMapper mapper = mock(SecurityPoolAdjustMapper.class);
        SysAttachmentService attachmentService = mock(SysAttachmentService.class);
        SecurityPoolAdjustFlowService service = buildService(mapper, attachmentService);
        SecurityPoolAdjustService securityPoolAdjustService = mock(SecurityPoolAdjustService.class);
        ReflectionTestUtils.setField(service, "securityPoolAdjustService", securityPoolAdjustService);

        IpAdjustStepBo step = buildPendingStep(10L, "1", "管理员");
        IpAdjustLogBo log = buildLog(1L, "00", "1");
        log.setSecurityCode("S001");
        log.setAdjustMode("调入");
        log.setPoolType("credit_bond");
        when(mapper.queryAdjustLogListForAudit(1L, "BATCH001")).thenReturn(Collections.singletonList(log));
        // 改判池不在矩阵允许列表内
        when(securityPoolAdjustService.queryRedirectPoolOptions("S001", 1L)).thenReturn(Collections.<RedirectPoolOptionDto>emptyList());

        try {
            ReflectionTestUtils.invokeMethod(service, "finishAdjustBatch", step, 99L);
        } catch (Exception e) {
            assertThat(e).isInstanceOf(BizException.class);
            assertThat(e.getMessage()).contains("改判池不在主体债入库矩阵允许列表内");
            return;
        }
        throw new AssertionError("改判池不在矩阵内时应抛出异常");
    }

    // ===== 节点语义 approval_strategy 判断测试 =====

    /** 验证 O32 节点 approval_strategy=o32 时 isAutoApprovalNode 返回 true。 */
    @Test
    public void isAutoApprovalNodeShouldReturnTrueWhenO32Strategy() {
        SecurityPoolAdjustFlowService service = buildService(mock(SecurityPoolAdjustMapper.class));
        FlowNodeBo node = buildFlowNode(1L, "n6", "approval", "O32自动审批");
        NodeApprovalConfigBo config = new NodeApprovalConfigBo();
        config.setApprovalStrategy("o32");
        Boolean result = ReflectionTestUtils.invokeMethod(service, "isAutoApprovalNode", node, config);
        assertThat(result).isTrue();
    }

    /** 验证 approval_strategy=preempt 时 isAutoApprovalNode 返回 false。 */
    @Test
    public void isAutoApprovalNodeShouldReturnFalseWhenNotO32() {
        SecurityPoolAdjustFlowService service = buildService(mock(SecurityPoolAdjustMapper.class));
        FlowNodeBo node = buildFlowNode(1L, "n6", "approval", "O32自动审批");
        NodeApprovalConfigBo config = new NodeApprovalConfigBo();
        config.setApprovalStrategy("preempt");
        Boolean result = ReflectionTestUtils.invokeMethod(service, "isAutoApprovalNode", node, config);
        assertThat(result).isFalse();
    }

    /** 验证 initiator + submit 出边时识别为发起提交节点。 */
    @Test
    public void isSubmitSemanticStepShouldReturnTrueWhenInitiatorHasSubmitRoute() {
        FlowMapper flowMapper = mock(FlowMapper.class);
        SecurityPoolAdjustFlowService service = buildService(mock(SecurityPoolAdjustMapper.class), flowMapper);
        FlowNodeBo node = buildFlowNode(1L, "n2", "approval", "研究员A发起");
        IpAdjustStepBo step = buildPendingStep(10L, "2", "研究员1");
        step.setFlowNodeId(node.getId());
        step.setApprovalStrategy("initiator");
        mockFlowSnapshot(flowMapper, node, buildFlowEdge(node.getId(), 2L, "submit"));
        Boolean result = ReflectionTestUtils.invokeMethod(service, "isSubmitSemanticStep", step);
        assertThat(result).isTrue();
    }

    /** 验证 initiator + resubmit 出边时识别为驳回修改节点。 */
    @Test
    public void isModifyStepShouldReturnTrueWhenInitiatorHasResubmitRoute() {
        FlowMapper flowMapper = mock(FlowMapper.class);
        SecurityPoolAdjustFlowService service = buildService(mock(SecurityPoolAdjustMapper.class), flowMapper);
        FlowNodeBo node = buildFlowNode(1L, "n4", "approval", "研究员A修改");
        IpAdjustStepBo step = buildPendingStep(10L, "2", "研究员1");
        step.setFlowNodeId(node.getId());
        step.setApprovalStrategy("initiator");
        mockFlowSnapshot(flowMapper, node, buildFlowEdge(node.getId(), 2L, "resubmit"));
        Boolean result = ReflectionTestUtils.invokeMethod(service, "isModifyStep", step);
        assertThat(result).isTrue();
    }

    /** 临时代码进入 O32 时按业务开关的当前配置推进 */
    @Test
    public void temporarySecurityShouldFollowBusinessSwitchAtO32ByDefault() {
        assertO32Progress(null, 1, BusinessSwitches.TEMPORARY_CODE_O32_AUTO_APPROVAL ? "auto_process" : "pending");
    }

    /** 开启开关后，临时代码自动通过 O32 并结束流程 */
    @Test
    public void temporarySecurityShouldFinishThroughO32WhenAutoApprovalIsEnabled() {
        assertO32Progress(true, 1, "auto_process");
    }

    /** 关闭开关后，临时代码的 O32 节点创建人工待办 */
    @Test
    public void temporarySecurityShouldWaitAtO32WhenAutoApprovalIsDisabled() {
        assertO32Progress(false, 1, "pending");
    }

    /** 关闭开关后，正式代码仍自动通过 O32 节点 */
    @Test
    public void officialSecurityShouldFinishThroughO32WhenTemporaryAutoApprovalIsDisabled() {
        assertO32Progress(false, 0, "auto_process");
    }

    /**
     * 通过审批入口推进到 O32，核对指定的步骤结果和流程终态
     *
     * @param autoApproval 临时代码自动审批配置，为 null 时使用默认值
     * @param temporaryCodeCount 有效临时代码登记数量
     * @param expectedStatus 预期 O32 步骤结果
     */
    private void assertO32Progress(Boolean autoApproval, int temporaryCodeCount, String expectedStatus) {
        SecurityPoolAdjustMapper mapper = mock(SecurityPoolAdjustMapper.class);
        FlowMapper flowMapper = mock(FlowMapper.class);
        TempSecurityCodeMapper tempMapper = mock(TempSecurityCodeMapper.class);
        SecurityPoolAdjustService adjustService = mock(SecurityPoolAdjustService.class);
        SecurityPoolAdjustFlowService service = buildService(mapper, flowMapper);
        ReflectionTestUtils.setField(service, "tempSecurityCodeMapper", tempMapper);
        ReflectionTestUtils.setField(service, "securityPoolAdjustService", adjustService);
        if (autoApproval != null) {
            ReflectionTestUtils.setField(service, "temporaryCodeO32AutoApproval", autoApproval);
        }

        // 配置研究总监审批通过后进入 O32，再进入结束节点
        IpAdjustStepBo step = buildPendingStep(10L, "3", "研究总监1");
        step.setApprovalStrategy("preempt");
        when(mapper.queryAdjustStepById(10L)).thenReturn(step);
        when(mapper.editAdjustStepProcess(10L, "approve", "approve", "同意")).thenReturn(1);
        IpAdjustLogBo log = buildLog(1L, "00", "2");
        log.setSecurityCode("S001");
        List<IpAdjustLogBo> logs = Collections.singletonList(log);
        when(mapper.queryAdjustLogListForAudit(1L, "BATCH001")).thenReturn(logs);
        when(tempMapper.queryTemporaryCodeCountBySecurityCode("S001")).thenReturn(temporaryCodeCount);
        when(mapper.editActiveAdjustLogAuditStatus(1L, "BATCH001", "20")).thenReturn(1);

        FlowNodeBo current = buildFlowNode(10103L, "n3", "approval", "研究总监审批");
        FlowNodeBo o32 = buildFlowNode(10104L, "n4", "approval", "O32自动审批");
        FlowNodeBo end = buildFlowNode(10105L, "n5", "end", "结束");
        FlowEdgeBo toO32 = buildFlowEdge(current.getId(), o32.getId(), "approve");
        FlowEdgeBo toEnd = buildFlowEdge(o32.getId(), end.getId(), "auto");
        NodeApprovalConfigBo config = buildApprovalConfig(201L, o32.getId(), "o32");
        NodeApprovalHandlerBo handler = buildApprovalHandler(301L, 201L, 4L, "研究总监2");
        mockFlowAdvance(flowMapper, current, o32, toO32, config, Collections.singletonList(handler));
        when(flowMapper.queryFlowNodeListByVersionId(1L)).thenReturn(Arrays.asList(current, o32, end));
        when(flowMapper.queryFlowEdgeListByVersionId(1L)).thenReturn(Arrays.asList(toO32, toEnd));

        SecurityPoolAdjustAuditDto result = service.submitAdjustAudit(buildReq(10L, "3", "研究总监1", "同意"));

        ArgumentCaptor<IpAdjustStepBo> steps = ArgumentCaptor.forClass(IpAdjustStepBo.class);
        boolean finished = "auto_process".equals(expectedStatus);
        verify(mapper, times(finished ? 2 : 1)).addAdjustStep(steps.capture());
        IpAdjustStepBo o32Step = steps.getAllValues().get(0);
        assertThat(o32Step.getFlowNodeId()).isEqualTo(o32.getId());
        assertThat(o32Step.getStepStatus()).isEqualTo(expectedStatus);
        assertThat(o32Step.getHandlerId()).isEqualTo("4");
        assertThat(result.getAuditStatus()).isEqualTo(finished ? "20" : "00");
        if (finished) {
            assertThat(steps.getAllValues().get(1).getFlowNodeId()).isEqualTo(end.getId());
            verify(adjustService).applyPoolStatusChanges(logs);
        } else {
            verify(adjustService, never()).applyPoolStatusChanges(any());
        }
    }

    // ===== O32 临时代码判断测试（isTemporaryCode）=====

    /** 验证证券代码在临时代码表中时 isTemporaryCode 返回 true。 */
    @Test
    public void isTemporaryCodeShouldReturnTrueWhenSecurityCodeInTempTable() {
        SecurityPoolAdjustMapper mapper = mock(SecurityPoolAdjustMapper.class);
        TempSecurityCodeMapper tempMapper = mock(TempSecurityCodeMapper.class);
        SecurityPoolAdjustFlowService service = buildService(mapper);
        ReflectionTestUtils.setField(service, "tempSecurityCodeMapper", tempMapper);
        IpAdjustStepBo step = buildPendingStep(10L, "3", "研究员2");
        IpAdjustLogBo tempLog = buildLog("00");
        tempLog.setSecurityCode("S001");
        when(mapper.queryAdjustLogListForAudit(1L, "BATCH001")).thenReturn(Collections.singletonList(tempLog));
        when(tempMapper.queryTemporaryCodeCountBySecurityCode("S001")).thenReturn(1);
        Boolean result = ReflectionTestUtils.invokeMethod(service, "isTemporaryCode", step);
        assertThat(result).isTrue();
    }

    /** 验证证券代码不在临时代码表中时 isTemporaryCode 返回 false。 */
    @Test
    public void isTemporaryCodeShouldReturnFalseWhenSecurityCodeNotInTempTable() {
        SecurityPoolAdjustMapper mapper = mock(SecurityPoolAdjustMapper.class);
        TempSecurityCodeMapper tempMapper = mock(TempSecurityCodeMapper.class);
        SecurityPoolAdjustFlowService service = buildService(mapper);
        ReflectionTestUtils.setField(service, "tempSecurityCodeMapper", tempMapper);
        IpAdjustStepBo step = buildPendingStep(10L, "3", "研究员2");
        IpAdjustLogBo tempLog = buildLog("00");
        tempLog.setSecurityCode("S001");
        when(mapper.queryAdjustLogListForAudit(1L, "BATCH001")).thenReturn(Collections.singletonList(tempLog));
        when(tempMapper.queryTemporaryCodeCountBySecurityCode("S001")).thenReturn(0);
        Boolean result = ReflectionTestUtils.invokeMethod(service, "isTemporaryCode", step);
        assertThat(result).isFalse();
    }
}
