package com.znty.rrs.service;

import com.znty.rrs.common.enums.AttachmentPurpose;
import com.znty.rrs.common.enums.AttachmentCategory;

import com.znty.rrs.common.util.AdjustStepHandlerExcludeUtil;
import com.znty.rrs.exception.BizException;
import com.znty.rrs.mapper.FlowMapper;
import com.znty.rrs.mapper.CrmwPoolAdjustMapper;
import com.znty.rrs.entity.bo.FlowEdgeBo;
import com.znty.rrs.entity.bo.FlowNodeBo;
import com.znty.rrs.entity.bo.FlowVersionBo;
import com.znty.rrs.entity.bo.IpAdjustLogBo;
import com.znty.rrs.entity.bo.IpAdjustStepBo;
import com.znty.rrs.entity.bo.NodeApprovalConfigBo;
import com.znty.rrs.entity.bo.NodeApprovalHandlerBo;
import com.znty.rrs.entity.crmwpooladjustflow.CrmwPoolAdjustAuditReq;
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

/** CrmwPoolAdjustFlowServiceTest 测试类。 */
public class CrmwPoolAdjustFlowServiceTest {

    /** 普通审批节点不得修改申请人的调整原因和意见。 */
    @Test
    public void submitAdjustAuditShouldRejectReasonAdviceChangesAtApprovalStep() {
        CrmwPoolAdjustMapper mapper = mock(CrmwPoolAdjustMapper.class);
        FlowMapper flowMapper = mock(FlowMapper.class);
        // 构建审批服务与当前用户的正常审批待办
        CrmwPoolAdjustFlowService service = buildService(mapper, flowMapper);
        IpAdjustStepBo step = buildPendingStep(10L, "3", "研究员2");
        CrmwPoolAdjustAuditReq req = buildReq(10L, "3", "研究员2", "同意");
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
        CrmwPoolAdjustMapper mapper = mock(CrmwPoolAdjustMapper.class);
        FlowMapper flowMapper = mock(FlowMapper.class);
        // 构建审批服务与当前用户的正常审批待办
        CrmwPoolAdjustFlowService service = buildService(mapper, flowMapper);
        IpAdjustStepBo step = buildPendingStep(10L, "3", "研究员2");
        CrmwPoolAdjustAuditReq req = buildReq(10L, "3", "研究员2", "同意");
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
        CrmwPoolAdjustMapper mapper = mock(CrmwPoolAdjustMapper.class);
        // 构建流程审批服务实例测试数据
        CrmwPoolAdjustFlowService service = buildService(mapper);
        // 构建待处理流程步骤测试数据
        IpAdjustStepBo otherStep = buildPendingStep(10L, "3", "研究员2");
        // 构建待处理流程步骤测试数据
        IpAdjustStepBo adminStep = buildPendingStep(11L, "10100", "预留管理员");
        // 构建审批请求测试数据
        CrmwPoolAdjustAuditReq req = buildReq(10L, "10100", "预留管理员", "同意");
        when(mapper.queryAdjustStepById(10L)).thenReturn(otherStep);
        when(mapper.queryPendingStepByHandler(1L, "BATCH001", 10103L, "10100")).thenReturn(adminStep);
        when(mapper.editAdjustStepProcess(11L, "approve", "approve", "同意")).thenReturn(1);
        when(mapper.queryPendingStepCountByNode(1L, "BATCH001", 10103L)).thenReturn(1);
        // 构建调库日志测试数据
        when(mapper.queryAdjustLogListForAudit(1L, "BATCH001")).thenReturn(Collections.singletonList(buildLog("00")));

        service.submitAdjustAudit(req);

        verify(mapper).editAdjustStepProcess(11L, "approve", "approve", "同意");
        verify(mapper, never()).editAdjustStepProcess(eq(10L), eq("approve"), eq("approve"), eq("同意"));
    }

    /** 验证 submitAdjustAuditShouldKeepAdminSuffixWhenAdminActsForOtherHandler 测试场景。 */
    @Test
    public void submitAdjustAuditShouldKeepAdminSuffixWhenAdminActsForOtherHandler() {
        CrmwPoolAdjustMapper mapper = mock(CrmwPoolAdjustMapper.class);
        // 构建流程审批服务实例测试数据
        CrmwPoolAdjustFlowService service = buildService(mapper);
        // 构建待处理流程步骤测试数据
        IpAdjustStepBo otherStep = buildPendingStep(10L, "3", "研究员2");
        // 构建审批请求测试数据
        CrmwPoolAdjustAuditReq req = buildReq(10L, "10100", "预留管理员", "同意");
        when(mapper.queryAdjustStepById(10L)).thenReturn(otherStep);
        when(mapper.queryPendingStepByHandler(1L, "BATCH001", 10103L, "10100")).thenReturn(null);
        when(mapper.editAdjustStepProcess(10L, "approve", "approve", "同意（由管理员操作）")).thenReturn(1);
        when(mapper.queryPendingStepCountByNode(1L, "BATCH001", 10103L)).thenReturn(1);
        // 构建调库日志测试数据
        when(mapper.queryAdjustLogListForAudit(1L, "BATCH001")).thenReturn(Collections.singletonList(buildLog("00")));

        service.submitAdjustAudit(req);

        verify(mapper).editAdjustStepProcess(10L, "approve", "approve", "同意（由管理员操作）");
    }

    /** 验证 submitAdjustAuditShouldRejectNormalUserActingForOtherHandler 测试场景。 */
    @Test
    public void submitAdjustAuditShouldRejectNormalUserActingForOtherHandler() {
        CrmwPoolAdjustMapper mapper = mock(CrmwPoolAdjustMapper.class);
        // 构建流程审批服务实例测试数据
        CrmwPoolAdjustFlowService service = buildService(mapper);
        // 构建待处理流程步骤测试数据
        IpAdjustStepBo otherStep = buildPendingStep(10L, "3", "研究员2");
        // 构建审批请求测试数据
        CrmwPoolAdjustAuditReq req = buildReq(10L, "2", "研究员1", "同意");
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
        CrmwPoolAdjustMapper mapper = mock(CrmwPoolAdjustMapper.class);
        // 构建流程审批服务实例测试数据
        CrmwPoolAdjustFlowService service = buildService(mapper);
        // 构建待处理流程步骤测试数据
        IpAdjustStepBo otherStep = buildPendingStep(10L, "3", "研究员2");
        // 构建名称为管理员但 ID 非 1 的审批请求测试数据
        CrmwPoolAdjustAuditReq req = buildReq(10L, "2", "管理员", "同意");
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
        CrmwPoolAdjustMapper mapper = mock(CrmwPoolAdjustMapper.class);
        // 构建流程审批服务实例测试数据
        CrmwPoolAdjustFlowService service = buildService(mapper);
        // 构建发起人后续待处理步骤测试数据
        IpAdjustStepBo step = buildPendingStep(10L, "2", "研究员1");
        // 构建发起人审批请求测试数据
        CrmwPoolAdjustAuditReq req = buildReq(10L, "2", "研究员1", "同意");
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
        CrmwPoolAdjustMapper mapper = mock(CrmwPoolAdjustMapper.class);
        // 构建流程审批服务实例测试数据
        CrmwPoolAdjustFlowService service = buildService(mapper);
        // 构建管理员待处理步骤测试数据
        IpAdjustStepBo step = buildPendingStep(10L, "1", "管理员");
        // 构建管理员审批请求测试数据
        CrmwPoolAdjustAuditReq req = buildReq(10L, "1", "管理员", "同意");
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
        CrmwPoolAdjustMapper mapper = mock(CrmwPoolAdjustMapper.class);
        FlowMapper flowMapper = mock(FlowMapper.class);
        // 构建流程审批服务实例测试数据
        CrmwPoolAdjustFlowService service = buildService(mapper, flowMapper);
        // 构建部门负责人审核节点测试数据
        IpAdjustStepBo step = buildPendingStep(10L, "3", "研究员2");
        step.setApprovalStrategy("preempt");
        step.setNodeLabel("部门负责人审核");
        // 构建审批请求测试数据
        CrmwPoolAdjustAuditReq req = buildReq(10L, "3", "研究员2", "同意");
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

    /** 推进下一审批节点时排除本批次已参与处理人。 */
    @Test
    public void submitAdjustAuditShouldExcludeParticipatedHandlersWhenCreateNextPending() {
        CrmwPoolAdjustMapper mapper = mock(CrmwPoolAdjustMapper.class);
        FlowMapper flowMapper = mock(FlowMapper.class);
        CrmwPoolAdjustFlowService service = buildService(mapper, flowMapper);

        IpAdjustStepBo step = buildPendingStep(10L, "3", "研究员2");
        step.setApprovalStrategy("preempt");
        step.setNodeLabel("部门负责人审核");
        CrmwPoolAdjustAuditReq req = buildReq(10L, "3", "研究员2", "同意");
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
        IpAdjustStepBo processed = buildPendingStep(10L, "3", "研究员2");
        processed.setStepStatus("approve");
        processed.setProcessAction("approve");
        when(mapper.queryAdjustStepByBatchList(1L, "BATCH001")).thenReturn(Collections.singletonList(processed));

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
        CrmwPoolAdjustMapper mapper = mock(CrmwPoolAdjustMapper.class);
        FlowMapper flowMapper = mock(FlowMapper.class);
        CrmwPoolAdjustFlowService service = buildService(mapper, flowMapper);

        IpAdjustStepBo step = buildPendingStep(10L, "3", "研究员2");
        step.setApprovalStrategy("preempt");
        step.setNodeLabel("部门负责人审核");
        CrmwPoolAdjustAuditReq req = buildReq(10L, "3", "研究员2", "同意");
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

    /** 验证发起人驳回后重新提交时将分析内容和转换价值写入本批快照 */
    @Test
    public void submitAdjustAuditShouldAllowSubmitterModifyRejectedProcess() {
        CrmwPoolAdjustMapper mapper = mock(CrmwPoolAdjustMapper.class);
        FlowMapper flowMapper = mock(FlowMapper.class);
        // 构建流程审批服务实例测试数据
        CrmwPoolAdjustFlowService service = buildService(mapper, flowMapper);
        // 构建发起人修改节点待处理步骤测试数据
        IpAdjustStepBo step = buildPendingStep(10L, "2", "研究员1");
        step.setNodeLabel("流程发起人修改");
        step.setApprovalStrategy("initiator");
        // 构建发起人审批请求测试数据
        CrmwPoolAdjustAuditReq req = buildReq(10L, "2", "研究员1", "已修改");
        req.setAdjustReason("补充后的调整原因");
        req.setAdjustAdvice("");
        req.setIssuerAnalysis("补充后的证券分析");
        req.setConvertValue(BigDecimal.ZERO);
        when(mapper.editAdjustLogReasonAdvice(1L, "BATCH001", "补充后的调整原因", "")).thenReturn(1);
        when(mapper.editAdjustSnapshotAnalysis(1L, "BATCH001", "补充后的证券分析")).thenReturn(1);
        when(mapper.queryAdjustStepById(10L)).thenReturn(step);
        when(mapper.editAdjustStepProcess(10L, "submit", "submit", "已修改")).thenReturn(1);
        when(mapper.queryPendingStepCountByNode(1L, "BATCH001", 10103L)).thenReturn(1);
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
        verify(mapper).editAdjustSnapshotExtraFields(1L, "BATCH001", null, BigDecimal.ZERO, null, null, null, null);

        verify(mapper).editAdjustStepProcess(10L, "submit", "submit", "已修改");
    }

    /** 验证驳回待修改提交时保存附件变更。 */
    @Test
    public void submitAdjustAuditShouldSaveAttachmentChangesWhenModifySubmit() {
        CrmwPoolAdjustMapper mapper = mock(CrmwPoolAdjustMapper.class);
        SysAttachmentService attachmentService = mock(SysAttachmentService.class);
        FlowMapper flowMapper = mock(FlowMapper.class);
        // 构建流程审批服务实例测试数据
        CrmwPoolAdjustFlowService service = buildService(mapper, attachmentService, flowMapper);
        // 构建发起人修改节点待处理步骤测试数据
        IpAdjustStepBo step = buildPendingStep(10L, "2", "研究员1");
        step.setNodeLabel("流程发起人修改");
        step.setApprovalStrategy("initiator");
        // 构建发起人审批请求测试数据
        CrmwPoolAdjustAuditReq req = buildReq(10L, "2", "研究员1", "已修改");
        CrmwPoolAdjustAuditReq.AttachmentChange change = new CrmwPoolAdjustAuditReq.AttachmentChange();
        change.setAdjustLogId(1L);
        change.setCreditReportFileIndexes(Collections.singletonList(0));
        change.setMaterialFileIndexes(Collections.singletonList(1));
        change.setCreditReportSourceAttachmentIds(Collections.singletonList(7L));
        change.setMaterialSourceAttachmentIds(Collections.singletonList(8L));
        change.setDeleteAttachmentIds(Collections.singletonList(9L));
        req.setAttachmentChanges(Collections.singletonList(change));
        when(mapper.queryAdjustStepById(10L)).thenReturn(step);
        when(mapper.editAdjustStepProcess(10L, "submit", "submit", "已修改")).thenReturn(1);
        when(mapper.queryPendingStepCountByNode(1L, "BATCH001", 10103L)).thenReturn(1);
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

    /** 验证最终通过时CRMW调入结果写入独立状态表对应Mapper。 */
    @Test
    public void finishAdjustBatchShouldAddCrmwPoolStatusForInbound() {
        CrmwPoolAdjustMapper mapper = mock(CrmwPoolAdjustMapper.class);
        SysAttachmentService attachmentService = mock(SysAttachmentService.class);
        CrmwPoolAdjustFlowService service = buildService(mapper, attachmentService);
        CrmwPoolAdjustService adjustService = (CrmwPoolAdjustService) ReflectionTestUtils.getField(
                service, "crmwPoolAdjustService");
        ReflectionTestUtils.setField(service, "reportService", mock(ReportService.class));
        IpAdjustStepBo step = buildPendingStep(10L, "2", "研究员1");
        IpAdjustLogBo log = buildLog(1L, "00", "16");
        log.setAdjustMode("调入");
        log.setCrmwScode("CRMW24001.IB");
        when(mapper.queryAdjustLogListForAudit(1L, "BATCH001")).thenReturn(Collections.singletonList(log));
        when(mapper.editActiveAdjustLogAuditStatus(1L, "BATCH001", "20")).thenReturn(1);

        ReflectionTestUtils.invokeMethod(service, "finishAdjustBatch", step);

        verify(adjustService).applyPoolStatusChanges(Collections.singletonList(log));
        assertThat(log.getCrmwScode()).isEqualTo("CRMW24001.IB");
    }

    /** 验证最终通过时CRMW调出仅软删除当前凭证与标的证券组合。 */
    @Test
    public void finishAdjustBatchShouldDeleteCrmwPoolStatusForOutbound() {
        CrmwPoolAdjustMapper mapper = mock(CrmwPoolAdjustMapper.class);
        SysAttachmentService attachmentService = mock(SysAttachmentService.class);
        CrmwPoolAdjustFlowService service = buildService(mapper, attachmentService);
        CrmwPoolAdjustService adjustService = (CrmwPoolAdjustService) ReflectionTestUtils.getField(
                service, "crmwPoolAdjustService");
        ReflectionTestUtils.setField(service, "reportService", mock(ReportService.class));
        IpAdjustStepBo step = buildPendingStep(10L, "2", "研究员1");
        IpAdjustLogBo log = buildLog(1L, "00", "16");
        log.setAdjustMode("调出");
        log.setSecurityCode("100001");
        log.setCrmwScode("CRMW24002.IB");
        log.setCrmwMktcode("IB");
        log.setCrmwStype("crmw");
        log.setTargetPoolId(22L);
        when(mapper.queryAdjustLogListForAudit(1L, "BATCH001")).thenReturn(Collections.singletonList(log));
        when(mapper.editActiveAdjustLogAuditStatus(1L, "BATCH001", "20")).thenReturn(1);
        when(mapper.deletePoolStatusSoft("100001", "CRMW24002.IB", "crmw", 22L)).thenReturn(1);

        ReflectionTestUtils.invokeMethod(service, "finishAdjustBatch", step);

        verify(adjustService).applyPoolStatusChanges(Collections.singletonList(log));
    }

    /** 构建流程审批服务实例测试数据。 */
    private CrmwPoolAdjustFlowService buildService(CrmwPoolAdjustMapper mapper) {
        return buildService(mapper, mock(SysAttachmentService.class));
    }

    /** 构建流程审批服务实例测试数据。 */
    private CrmwPoolAdjustFlowService buildService(CrmwPoolAdjustMapper mapper, SysAttachmentService attachmentService) {
        return buildService(mapper, attachmentService, mock(FlowMapper.class));
    }

    /** 构建流程审批服务实例测试数据。 */
    private CrmwPoolAdjustFlowService buildService(CrmwPoolAdjustMapper mapper, SysAttachmentService attachmentService,
                                                   FlowMapper flowMapper) {
        CrmwPoolAdjustFlowService service = new CrmwPoolAdjustFlowService();
        ReflectionTestUtils.setField(service, "crmwPoolAdjustMapper", mapper);
        ReflectionTestUtils.setField(service, "crmwPoolAdjustService", mock(CrmwPoolAdjustService.class));
        ReflectionTestUtils.setField(service, "flowMapper", flowMapper);
        ReflectionTestUtils.setField(service, "sysAttachmentService", attachmentService);
        ReflectionTestUtils.setField(service, "reportService", mock(ReportService.class));
        return service;
    }

    /** 构建流程审批服务实例测试数据。 */
    private CrmwPoolAdjustFlowService buildService(CrmwPoolAdjustMapper mapper, FlowMapper flowMapper) {
        CrmwPoolAdjustFlowService service = new CrmwPoolAdjustFlowService();
        ReflectionTestUtils.setField(service, "crmwPoolAdjustMapper", mapper);
        ReflectionTestUtils.setField(service, "crmwPoolAdjustService", mock(CrmwPoolAdjustService.class));
        ReflectionTestUtils.setField(service, "flowMapper", flowMapper);
        ReflectionTestUtils.setField(service, "sysAttachmentService", mock(SysAttachmentService.class));
        ReflectionTestUtils.setField(service, "reportService", mock(ReportService.class));
        return service;
    }

    /** 构建审批请求测试数据。 */
    private CrmwPoolAdjustAuditReq buildReq(Long stepId, String handlerId, String handlerName, String comment) {
        CrmwPoolAdjustAuditReq req = new CrmwPoolAdjustAuditReq();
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
}
