package com.znty.rrs.common.util;

import com.znty.rrs.entity.bo.IpAdjustStepBo;
import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/** AdjustStepHandlerExcludeUtil 单元测试 */
public class AdjustStepHandlerExcludeUtilTest {

    /** 收集已实际处理过的非空 handler_id，忽略空白 */
    @Test
    public void collectParticipatedHandlerIdsShouldIgnoreBlank() {
        IpAdjustStepBo submit = buildStep("2", "submit", "submit", 100L);
        IpAdjustStepBo blank = buildStep("  ", "approve", "approve", 101L);
        IpAdjustStepBo nullHandler = buildStep(null, "approve", "approve", 101L);
        IpAdjustStepBo pending = buildStep("3", "pending", null, 101L);

        Set<String> participated = AdjustStepHandlerExcludeUtil.collectParticipatedHandlerIds(
                Arrays.asList(submit, blank, nullHandler, pending), 102L);

        assertThat(participated).containsExactly("2");
    }

    /** 待处理、抢占跳过、系统自动处理和驳回都不算已参与 */
    @Test
    public void collectParticipatedHandlerIdsShouldIgnorePendingSkippedAutoProcessAndReject() {
        IpAdjustStepBo approved = buildStep("3", "approve", "approve", 101L);
        IpAdjustStepBo rejected = buildStep("7", "reject", "reject", 101L);
        IpAdjustStepBo skipped = buildStep("4", "approve", "skipped", 101L);
        IpAdjustStepBo pending = buildStep("5", "pending", null, 101L);
        IpAdjustStepBo autoProcess = buildStep("6", "auto_process", "auto_process", 101L);

        Set<String> participated = AdjustStepHandlerExcludeUtil.collectParticipatedHandlerIds(
                Arrays.asList(approved, rejected, skipped, pending, autoProcess), 102L);

        assertThat(participated).containsExactly("3");
    }

    /** 重入同一目标节点时不排除本节点自身的历史通过人员，仅排除其他节点已提交或通过人员 */
    @Test
    public void collectParticipatedHandlerIdsShouldKeepSameTargetNodeAndExcludeOtherNodes() {
        IpAdjustStepBo initiatorSubmit = buildStep("2", "submit", "submit", 100L);
        IpAdjustStepBo sameNodeApproved = buildStep("3", "approve", "approve", 101L);
        IpAdjustStepBo sameNodeRejected = buildStep("4", "reject", "reject", 101L);
        IpAdjustStepBo otherNodeApproved = buildStep("5", "approve", "approve", 102L);

        Set<String> forReenterReview = AdjustStepHandlerExcludeUtil.collectParticipatedHandlerIds(
                Arrays.asList(initiatorSubmit, sameNodeApproved, sameNodeRejected, otherNodeApproved), 101L);
        Set<String> forNextNode = AdjustStepHandlerExcludeUtil.collectParticipatedHandlerIds(
                Arrays.asList(initiatorSubmit, sameNodeApproved, sameNodeRejected, otherNodeApproved), 103L);

        assertThat(forReenterReview).containsExactly("2", "5");
        assertThat(forNextNode).containsExactly("2", "3", "5");
    }

    /** 按已参与人过滤候选处理人并保持顺序 */
    @Test
    public void excludeParticipatedShouldKeepOrderAndDropMatched() {
        List<String> handlers = Arrays.asList("3", "4", "5");
        Set<String> participated = AdjustStepHandlerExcludeUtil.collectParticipatedHandlerIds(
                Collections.singletonList(buildStep("3", "approve", "approve", 101L)), 102L);

        List<String> filtered = AdjustStepHandlerExcludeUtil.excludeParticipated(
                handlers, participated, id -> id);

        assertThat(filtered).containsExactly("4", "5");
    }

    private IpAdjustStepBo buildStep(String handlerId, String stepStatus, String processAction, Long flowNodeId) {
        IpAdjustStepBo step = new IpAdjustStepBo();
        step.setHandlerId(handlerId);
        step.setStepStatus(stepStatus);
        step.setProcessAction(processAction);
        step.setFlowNodeId(flowNodeId);
        return step;
    }
}
