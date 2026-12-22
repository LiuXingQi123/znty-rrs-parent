package com.znty.rrs.service;

import com.znty.rrs.common.constants.BusinessSwitches;
import com.znty.rrs.common.enums.ApprovalStrategy;
import com.znty.rrs.common.enums.AuditStatus;
import com.znty.rrs.common.enums.HandlerType;
import com.znty.rrs.common.enums.NodeType;
import com.znty.rrs.common.enums.ProcessAction;
import com.znty.rrs.common.enums.StepStatus;
import com.znty.rrs.common.util.AdjustStepHandlerExcludeUtil;
import com.znty.rrs.common.util.AdminUserIdUtil;
import com.znty.rrs.entity.bo.FlowEdgeBo;
import com.znty.rrs.entity.bo.FlowNodeBo;
import com.znty.rrs.entity.bo.FundAdjustLogBo;
import com.znty.rrs.entity.bo.FundAdjustStepBo;
import com.znty.rrs.entity.bo.FundInfoBo;
import com.znty.rrs.entity.bo.InvestmentPoolBo;
import com.znty.rrs.entity.bo.NodeApprovalConfigBo;
import com.znty.rrs.entity.bo.NodeApprovalHandlerBo;
import com.znty.rrs.entity.bo.RoleBo;
import com.znty.rrs.entity.bo.UserBo;
import com.znty.rrs.entity.fundpooladjust.FundPoolAdjustAuditDto;
import com.znty.rrs.entity.fundpooladjust.FundPoolAdjustAuditReq;
import com.znty.rrs.entity.fundpooladjust.FundPoolAdjustSubmitReq;
import com.znty.rrs.exception.BizException;
import com.znty.rrs.mapper.FlowMapper;
import com.znty.rrs.mapper.FundPoolAdjustMapper;
import com.znty.rrs.mapper.InvestmentPoolMapper;
import com.znty.rrs.mapper.TempFundCodeMapper;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import javax.annotation.Resource;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

/**
 * 处理基金池调库审批和流程流转
 *
 * 按申请中的流程快照处理审批、驳回和重新提交，记录步骤结果并确定下一节点
 * 最终审批通过前调用 {@link FundPoolAdjustService} 复核本批申请，再更新基金池状态
 */
@Service
public class FundPoolAdjustFlowService {

    /** 基金池调整数据访问组件 */
    @Resource
    private FundPoolAdjustMapper fundPoolAdjustMapper;

    /** 通用流程定义数据访问组件 */
    @Resource
    private FlowMapper flowMapper;

    /** 基金调库业务校验与当前池落地服务 */
    @Resource
    private FundPoolAdjustService fundPoolAdjustService;

    /** 基金临时代码登记组件，用于 O32 人工审批判断 */
    @Resource
    private TempFundCodeMapper tempFundCodeMapper;

    /** 公共附件服务，用于驳回修改阶段增删和复核基金附件 */
    @Resource
    private SysAttachmentService sysAttachmentService;

    /** 投资池配置数据访问组件 */
    @Resource
    private InvestmentPoolMapper investmentPoolMapper;

    /** 报告服务，终审通过后沉淀手工上传的内部基金报告 */
    @Resource
    private ReportService reportService;

    /** 临时代码是否和正式代码一样自动通过 O32 节点 */
    private boolean temporaryCodeO32AutoApproval = BusinessSwitches.TEMPORARY_CODE_O32_AUTO_APPROVAL;

    /**
     * 提交基金调库审批处理意见并按流程配置推进
     *
     * 执行顺序：
     * 1. JSON 入口不允许引用本地上传文件索引
     * 2. 复用事务内审批处理入口完成流转
     *
     * @param req 当前步骤、处理人及审批动作
     * @return 审批后的批次状态与流程流转结果
     */
    @Transactional(rollbackFor = Exception.class, isolation = Isolation.READ_COMMITTED)
    public FundPoolAdjustAuditDto submitAdjustAudit(FundPoolAdjustAuditReq req) {
        // 1. JSON 入口不允许引用本地上传文件索引
        if (req != null && req.getAttachmentChanges() != null && req.getAttachmentChanges().stream().anyMatch(change ->
                change != null && ((change.getReportFileIndexes() != null && !change.getReportFileIndexes().isEmpty())
                        || (change.getMaterialFileIndexes() != null && !change.getMaterialFileIndexes().isEmpty())))) {
            throw new BizException("本地文件必须通过 multipart 提交");
        }
        // 2. 复用事务内审批处理入口完成流转
        return submitAdjustAuditInternal(req, null);
    }

    /**
     * 驳回待修改阶段 multipart 审核，文件和审批状态在同一事务内提交或回滚
     *
     * 执行顺序：
     * 1. 检查审核请求非空并解析上传文件原始名称
     * 2. 创建本次提交的文件上下文
     * 3. 复用统一审批流转入口完成附件变更与推进
     *
     * @param req 当前步骤、处理人、审批动作及附件变更明细
     * @param files 本次新上传的本地附件文件
     * @param originalFileNameListJson 上传文件原始文件名列表 JSON
     * @return 审批后的批次状态与流程流转结果
     */
    @Transactional(rollbackFor = Exception.class, isolation = Isolation.READ_COMMITTED)
    public FundPoolAdjustAuditDto submitAdjustAudit(FundPoolAdjustAuditReq req, List<MultipartFile> files,
                                                    String originalFileNameListJson) {
        if (req == null) {
            throw new BizException("审核请求不能为空");
        }
        List<String> names = sysAttachmentService.parseOriginalFileNameListJson(originalFileNameListJson);
        SysAttachmentService.SubmissionFiles submission = sysAttachmentService.createSubmissionFiles(
                files, req.getHandlerId(), names);
        // 复用统一审批流转入口，附件变更发生在推进步骤之前
        return submitAdjustAuditInternal(req, submission);
    }

    /**
     * 核实步骤和权限，处理原因及附件变更后推进审批
     *
     * 执行顺序：
     * 1. 校验审批提交参数
     * 2. 管理员同时是处理人时定位其本人的待办步骤
     * 3. 校验步骤状态、上下文和当前处理人
     * 4. 在任何步骤或日志更新前锁定主档，并复核锁等待期间是否发生代码替换
     * 5. 加载当前步骤所属流程版本的快照
     * 6. 驳回待修改重新提交时保存本批次的调整原因、意见和附件变更
     * 7. 处理当前步骤并按流程配置推进
     *
     * @param req 当前步骤、处理人及审批动作
     * @param submission 已校验的本地上传文件上下文，可为空
     * @return 审批后的批次状态与流程流转结果
     */
    private FundPoolAdjustAuditDto submitAdjustAuditInternal(FundPoolAdjustAuditReq req,
                                                             SysAttachmentService.SubmissionFiles submission) {
        // 1. 校验审批提交参数
        validateAuditReq(req);
        FundAdjustStepBo step = fundPoolAdjustMapper.queryAdjustStepById(req.getStepId());
        // 2. 管理员同时是处理人时定位其本人的待办步骤
        step = resolveActualProcessStep(req, step);
        // 3. 校验步骤状态、上下文和当前处理人
        validatePendingStep(req, step);
        // 4. 在任何步骤或日志更新前锁定主档，并复核锁等待期间是否发生代码替换
        lockCurrentBatchFund(step);
        step = fundPoolAdjustMapper.queryAdjustStepById(step.getId());
        // 主档锁等待结束后再次确认当前步骤仍待处理且处理人正确
        validatePendingStep(req, step);
        // 阻止发起人处理后续审批步骤
        validateSubmitterCannotProcess(req, step);

        // 5. 加载当前步骤所属流程版本的快照
        FlowSnapshot snapshot = buildFlowSnapshot(step.getFlowNodeId());
        if (snapshot == null) {
            throw new BizException("审批流程快照不存在");
        }
        FlowNodeBo currentNode = snapshot.nodeMap.get(step.getFlowNodeId());
        if (currentNode == null) {
            throw new BizException("审批流程节点不存在");
        }
        // 6. 驳回待修改重新提交时保存本批次的调整原因和意见变更
        applyReasonAdviceChangesForModifySubmit(req, step, snapshot, currentNode);
        // 同步处理驳回待修改重新提交时的附件删除、上传及报告引用变更
        applyAttachmentChangesForModifySubmit(req, step, snapshot, currentNode, submission);
        // 7. 处理当前步骤并按流程配置推进
        return processAdjustAudit(req, step, snapshot, currentNode);
    }

    /**
     * 在驳回待修改重新提交时核验范围并处理本批次附件变更
     *
     * 执行顺序：
     * 1. 未传附件变更时直接返回
     * 2. 校验当前动作与节点属于驳回待修改重新提交，且仅原发起人或管理员可改本批附件
     * 3. 校验每条变更日志属于当前批次且不重复，按记录删除旧附件并绑定新上传及引用附件
     * 4. 非 Excel 来源批次按最新目标池配置复核已绑定报告要求
     *
     * @param req 当前处理人的审批请求
     * @param step 当前待处理步骤
     * @param snapshot 当前流程版本快照
     * @param node 当前流程节点
     * @param submission 已校验的本地上传文件上下文，可为空
     */
    private void applyAttachmentChangesForModifySubmit(FundPoolAdjustAuditReq req, FundAdjustStepBo step,
                                                       FlowSnapshot snapshot, FlowNodeBo node,
                                                       SysAttachmentService.SubmissionFiles submission) {
        if (req.getAttachmentChanges() == null || req.getAttachmentChanges().isEmpty()) {
            return;
        }
        // 1. 仅驳回待修改重新提交时允许变更基金附件
        if (!ProcessAction.APPROVE.getCode().equals(req.getProcessAction())
                // 判断节点是否为驳回后的发起人修改语义节点
                || !isModifyNode(snapshot, node, snapshot.configMap.get(node.getId()))) {
            throw new BizException("仅驳回待修改提交时允许变更基金附件");
        }
        // 2. 从真实步骤读取本批日志，核对状态和发起人身份
        List<FundAdjustLogBo> logs = queryBatchLogs(step);
        Map<Long, FundAdjustLogBo> byId = new HashMap<>();
        for (FundAdjustLogBo log : logs) {
            if (!AuditStatus.REJECT_MODIFY.getCode().equals(log.getAuditStatus())
                    || (!AdminUserIdUtil.isAdminUser(req.getHandlerId()) && !req.getHandlerId().equals(log.getAdjusterId()))) {
                throw new BizException("仅本批次发起人的修改待办可变更附件");
            }
            byId.put(log.getId(), log);
        }
        // 3. 逐条处理附件删除、本地上传及报告库引用复制
        Set<Long> seen = new HashSet<>();
        for (FundPoolAdjustAuditReq.AttachmentChange change : req.getAttachmentChanges()) {
            if (change == null || !byId.containsKey(change.getAdjustLogId()) || !seen.add(change.getAdjustLogId())) {
                throw new BizException("附件变更日志不属于当前批次或出现重复");
            }
            FundAdjustLogBo log = byId.get(change.getAdjustLogId());
            if (change.getReportSourceAttachmentIds() != null && !change.getReportSourceAttachmentIds().isEmpty()) {
                sysAttachmentService.validateCreditReportSources(change.getReportSourceAttachmentIds(), false);
            }
            sysAttachmentService.deleteAdjustLogAttachments("ip_adjust_log_fund", log.getId(), change.getDeleteAttachmentIds());
            FundPoolAdjustSubmitReq.AdjustItem item = new FundPoolAdjustSubmitReq.AdjustItem();
            item.setReportFileIndexes(change.getReportFileIndexes());
            item.setMaterialFileIndexes(change.getMaterialFileIndexes());
            item.setReportSourceAttachmentIds(change.getReportSourceAttachmentIds());
            item.setMaterialSourceAttachmentIds(change.getMaterialSourceAttachmentIds());
            fundPoolAdjustService.bindAttachments(log.getId(), item, submission, req.getHandlerId());
        }
        // 4. 非 Excel 来源批次按最新目标池配置复核报告要求
        boolean excelImport = logs.stream().anyMatch(log ->
                "Excel导入".equals(log.getAdjustType()) || "Excel清空".equals(log.getAdjustType()));
        if (!excelImport) {
            // 复核主项已绑定报告是否满足目标池报告限制要求
            validateBoundReports(logs);
        }
    }

    /**
     * 复核基金批次主项已绑定报告是否满足目标池报告限制
     *
     * 执行顺序：
     * 1. 加载投资池配置映射
     * 2. 对手工与批量主项按调整方向复核已绑定报告附件
     *
     * @param logs 同一基金调库批次的日志列表
     */
    private void validateBoundReports(List<FundAdjustLogBo> logs) {
        if (investmentPoolMapper == null || sysAttachmentService == null) {
            return;
        }
        Map<Long, InvestmentPoolBo> pools = new HashMap<>();
        for (InvestmentPoolBo pool : investmentPoolMapper.queryPoolList()) {
            if (pool != null && pool.getId() != null) {
                pools.put(pool.getId(), pool);
            }
        }
        for (FundAdjustLogBo log : logs) {
            InvestmentPoolBo pool = pools.get(log.getTargetPoolId());
            if (pool == null) {
                throw new BizException("目标投资池不存在或已删除");
            }
            boolean isManual = "手工调整".equals(log.getAdjustType()) || "手动批量调整".equals(log.getAdjustType());
            String restriction = isManual
                    ? ("调入".equals(log.getAdjustMode()) ? pool.getInReportRestriction() : pool.getOutReportRestriction())
                    : "none";
            sysAttachmentService.validateFundBoundReports(log.getId(), restriction);
            String materialRestriction = isManual
                    ? ("调入".equals(log.getAdjustMode()) ? pool.getInMaterialRestriction() : pool.getOutMaterialRestriction())
                    : "none";
            sysAttachmentService.validateFundBoundMaterials(log.getId(), materialRestriction);
        }
    }

    /**
     * 驳回待修改重新提交时，保存当前步骤所属批次的调整原因和意见
     *
     * 执行顺序：
     * 1. 通过流程语义校验当前操作属于修改后的重新提交
     * 2. 查询当前待办所属批次，避免请求中的批次号扩大修改范围
     *
     * @param req 审批请求，未传的文本字段保持原值
     * @param step 已校验权限的待处理步骤
     * @param snapshot 当前流程版本快照
     * @param currentNode 当前处理节点
     */
    private void applyReasonAdviceChangesForModifySubmit(FundPoolAdjustAuditReq req, FundAdjustStepBo step,
                                                          FlowSnapshot snapshot, FlowNodeBo currentNode) {
        if (req.getAdjustReason() == null && req.getAdjustAdvice() == null) {
            return;
        }
        // 1. 通过流程语义校验当前操作属于修改后的重新提交
        if (!ProcessAction.APPROVE.getCode().equals(req.getProcessAction())
                // 判断节点是否为驳回后的发起人修改语义节点
                || !isModifyNode(snapshot, currentNode, snapshot.configMap.get(currentNode.getId()))) {
            throw new BizException("仅驳回待修改提交时允许修改调整原因和意见");
        }
        if ((req.getAdjustReason() != null && req.getAdjustReason().length() > 1000)
                || (req.getAdjustAdvice() != null && req.getAdjustAdvice().length() > 1000)) {
            throw new BizException("调整原因和意见均不能超过1000字");
        }
        // 2. 查询当前待办所属批次，避免请求中的批次号扩大修改范围
        List<FundAdjustLogBo> logs = queryBatchLogs(step);
        if (logs.isEmpty()) {
            throw new BizException("当前调库批次记录不存在");
        }
        for (FundAdjustLogBo log : logs) {
            if (!AuditStatus.REJECT_MODIFY.getCode().equals(log.getAuditStatus())) {
                throw new BizException("调库记录不处于驳回待修改状态，调库记录 ID：" + log.getId());
            }
            if (!AdminUserIdUtil.isAdminUser(req.getHandlerId()) && !req.getHandlerId().equals(log.getAdjusterId())) {
                throw new BizException("仅发起人可修改调整原因和意见，调库记录 ID：" + log.getId());
            }
        }
        int updated = fundPoolAdjustMapper.editAdjustLogReasonAdvice(
                step.getAdjustBatchNo(), req.getAdjustReason(), req.getAdjustAdvice());
        if (updated != logs.size()) {
            throw new BizException("调库申请状态已发生变化，请刷新后重试");
        }
    }

    /**
     * 校验审批提交参数
     *
     * 执行顺序：
     * 1. 驳回时校验处理意见已填写
     * 2. 校验当前处理人 ID 非空
     *
     * @param req 待校验的审批请求
     */
    private void validateAuditReq(FundPoolAdjustAuditReq req) {
        if (req == null || req.getStepId() == null || req.getStepId() <= 0) {
            throw new BizException("流程步骤 ID 不能为空");
        }
        if (!ProcessAction.APPROVE.getCode().equals(req.getProcessAction())
                && !ProcessAction.REJECT.getCode().equals(req.getProcessAction())) {
            throw new BizException("审批动作不合法");
        }
        // 1. 驳回时校验处理意见已填写
        if (ProcessAction.REJECT.getCode().equals(req.getProcessAction()) && !hasText(req.getProcessComment())) {
            throw new BizException("驳回时处理意见不能为空");
        }
        // 2. 校验当前处理人 ID 非空
        if (!hasText(req.getHandlerId())) {
            throw new BizException("当前处理人 ID 不能为空");
        }
    }

    /**
     * 管理员同时在节点处理人列表中时，优先处理管理员本人的待办步骤
     *
     * 执行顺序：
     * 1. 查找管理员本人在同一节点上的待办步骤
     *
     * @param req 当前处理人的审批请求
     * @param step 请求指定的待办步骤
     * @return 实际由当前处理人办理的步骤
     */
    private FundAdjustStepBo resolveActualProcessStep(FundPoolAdjustAuditReq req, FundAdjustStepBo step) {
        if (step == null || !AdminUserIdUtil.isAdminUser(req.getHandlerId())
                || req.getHandlerId().equals(step.getHandlerId())) {
            return step;
        }
        // 查找管理员本人在同一节点上的待办步骤
        FundAdjustStepBo adminStep = fundPoolAdjustMapper.queryPendingStepByHandler(
                step.getAdjustLogId(), step.getAdjustBatchNo(), step.getFlowNodeId(), req.getHandlerId());
        return adminStep == null ? step : adminStep;
    }

    /**
     * 校验当前步骤及处理人，并补齐步骤关联的调库记录和批次
     *
     * 执行顺序：
     * 1. 普通用户仅可处理本人步骤，管理员可接管其他或未分配步骤
     * 2. 未传批次号时从步骤补齐
     * 3. 未传调库日志 ID 时从步骤补齐
     *
     * @param req 待补齐批次与日志 ID 的审批请求
     * @param step 当前待处理步骤
     */
    private void validatePendingStep(FundPoolAdjustAuditReq req, FundAdjustStepBo step) {
        if (step == null) {
            throw new BizException("流程步骤不存在");
        }
        if (!StepStatus.PENDING.getCode().equals(step.getStepStatus())) {
            throw new BizException("当前流程步骤已处理，请刷新后重试");
        }
        // 1. 普通用户仅可处理本人步骤，管理员可接管其他或未分配步骤
        if ((!hasText(step.getHandlerId()) || !step.getHandlerId().equals(req.getHandlerId()))
                && !AdminUserIdUtil.isAdminUser(req.getHandlerId())) {
            throw new BizException("当前用户不是该步骤处理人");
        }
        // 2. 未传批次号时从步骤补齐
        if (!hasText(req.getAdjustBatchNo())) {
            req.setAdjustBatchNo(step.getAdjustBatchNo());
        }
        // 3. 未传调库日志 ID 时从步骤补齐
        if (req.getAdjustLogId() == null) {
            req.setAdjustLogId(step.getAdjustLogId());
        }
    }

    /**
     * 发起人不能处理后续审批节点，管理员和发起人语义节点除外
     *
     * 执行顺序：
     * 1. 管理员和发起人语义节点不受发起人回避规则限制
     * 2. 查询同批调库记录并核对发起人身份
     *
     * @param req 当前处理人的审批请求
     * @param step 待审核的流程步骤
     */
    private void validateSubmitterCannotProcess(FundPoolAdjustAuditReq req, FundAdjustStepBo step) {
        // 1. 管理员和发起人语义节点不受发起人回避规则限制
        if (AdminUserIdUtil.isAdminUser(req.getHandlerId()) || isInitiatorSemanticStep(step)) {
            return;
        }
        // 2. 查询同批调库记录并核对发起人身份
        for (FundAdjustLogBo log : queryBatchLogs(step)) {
            if (req.getHandlerId().equals(log.getAdjusterId())) {
                throw new BizException("发起人不能参与后续流程操作");
            }
        }
    }

    /**
     * 处理当前审批步骤，并按审批策略和流程路由推进
     *
     * 执行顺序：
     * 1. 将发起人语义节点的通过动作转换为提交步骤状态
     * 2. 构建管理员代办意见并保存当前步骤处理结果
     * 3. 判断会签节点是否仍有待处理人员
     * 4. 将修改节点通过动作映射为重新提交路由
     * 5. 沿流程路由创建下一步骤或到达结束节点
     * 6. 下一审批步骤已创建，保持批次为流程中
     * 7. 返回继续流转的审批结果
     *
     * @param req 当前处理动作与意见
     * @param step 当前待处理步骤
     * @param snapshot 当前流程版本的快照
     * @param currentNode 当前审批节点
     * @return 审批后的批次状态与流程流转结果
     */
    private FundPoolAdjustAuditDto processAdjustAudit(FundPoolAdjustAuditReq req, FundAdjustStepBo step,
                                                       FlowSnapshot snapshot, FlowNodeBo currentNode) {
        String action = req.getProcessAction();
        // 1. 将发起人语义节点的通过动作转换为提交步骤状态
        String stepStatus = resolveStepStatusForProcess(step, snapshot, currentNode, action);
        String storedAction = StepStatus.SUBMIT.getCode().equals(stepStatus)
                ? ProcessAction.SUBMIT.getCode() : action;
        // 2. 构建管理员代办意见并保存当前步骤处理结果
        int updated = fundPoolAdjustMapper.editAdjustStepProcess(step.getId(), stepStatus, storedAction, buildProcessComment(req, step));
        if (updated == 0) {
            throw new BizException("当前流程步骤已处理，请刷新后重试");
        }

        // 3. 判断会签节点是否仍有待处理人员
        if (!completeCurrentApprovalNodeIfNeeded(step, action, stepStatus)) {
            // 返回当前批次状态和仍待会签的处理结果
            return buildAuditDto(step, queryCurrentAuditStatus(step), false, false,
                    "当前会签节点仍有待处理人员");
        }

        // 4. 将修改节点通过动作映射为重新提交路由
        String routeAction = resolveRouteAction(snapshot, currentNode, action);
        // 5. 沿流程路由创建下一步骤或到达结束节点
        FlowAdvanceResult result = advanceToNextAvailableStep(step, snapshot, currentNode, routeAction);
        if (ProcessAction.REJECT.getCode().equals(action)) {
            // 依据原状态判断终止驳回是撤回还是审批驳回
            String auditStatus = result.finished ? resolveTerminalRejectAuditStatus(queryCurrentAuditStatus(step))
                    : AuditStatus.REJECT_MODIFY.getCode();
            // 更新同批调库记录的审核状态（撤回时不修改 audit_time）
            editBatchAuditStatus(step, auditStatus, !AuditStatus.REVOKED.getCode().equals(auditStatus));
            // 返回驳回后的流程处理结果
            return buildAuditDto(step, auditStatus, result.finished, result.nextStepCreated,
                    result.finished ? "审批流程已结束" : "审批已驳回，已流转到修改步骤");
        }
        if (result.finished) {
            // 终审通过后落地同批基金池状态
            finishAdjustBatch(step);
            // 返回调库生效的审批结果
            return buildAuditDto(step, AuditStatus.APPROVED.getCode(), true, false, "审批已通过，调库结果已生效");
        }
        // 6. 下一审批步骤已创建，保持批次为流程中（重新提交不修改 audit_time）
        editBatchAuditStatus(step, AuditStatus.SUBMITTED.getCode(), !"resubmit".equals(routeAction));
        // 7. 返回继续流转的审批结果
        return buildAuditDto(step, AuditStatus.SUBMITTED.getCode(), false, result.nextStepCreated,
                "审批已处理，已流转到下一步骤");
    }

    /**
     * 会签节点需全部通过，其余审批策略由首位处理人决定节点结果
     *
     * 执行顺序：
     * 1. 全员通过策略下收到通过动作时统计剩余待办，全部处理后才继续
     * 2. 其他处理结果按流程规则关闭本节点剩余待办并继续
     *
     * @param step 刚完成处理的审批步骤
     * @param action 当前处理动作
     * @param stepStatus 已写入的步骤状态
     * @return true=当前审批节点已完成，可以继续流转，false=当前节点仍有待处理步骤
     */
    private boolean completeCurrentApprovalNodeIfNeeded(FundAdjustStepBo step, String action, String stepStatus) {
        if (ApprovalStrategy.ALL.getCode().equals(step.getApprovalStrategy())
                && ProcessAction.APPROVE.getCode().equals(action)) {
            // 会签通过时等待同节点其他处理人完成
            return fundPoolAdjustMapper.queryPendingStepCountByNode(
                    step.getAdjustLogId(), step.getAdjustBatchNo(), step.getFlowNodeId()) == 0;
        }
        // 非会签完成或驳回时跳过同节点其余待办
        fundPoolAdjustMapper.editOtherPendingStepSkipped(step.getId(), step.getAdjustLogId(),
                step.getAdjustBatchNo(), step.getFlowNodeId(), stepStatus);
        return true;
    }

    /**
     * 提交或修改语义节点通过时，步骤状态写为 submit
     *
     * 执行顺序：
     * 1. 判断通过动作是否发生在发起提交或驳回修改节点
     *
     * @param step 当前审批步骤
     * @param snapshot 当前流程版本的快照
     * @param node 当前审批节点
     * @param action 当前处理动作
     * @return 应写入的步骤状态
     */
    private String resolveStepStatusForProcess(FundAdjustStepBo step, FlowSnapshot snapshot,
                                               FlowNodeBo node, String action) {
        // 判断通过动作是否发生在发起提交或驳回修改节点
        if (ProcessAction.APPROVE.getCode().equals(action) && isInitiatorSemanticNode(snapshot, node,
                snapshot.configMap.get(node.getId()))) {
            return StepStatus.SUBMIT.getCode();
        }
        return action;
    }

    /**
     * 修改节点通过时，使用 resubmit 路由动作重新进入审批流程
     *
     * 执行顺序：
     * 1. 判断修改节点通过后是否应按重新提交路由流转
     *
     * @param snapshot 当前流程版本的快照
     * @param node 当前审批节点
     * @param action 当前处理动作
     * @return 下一条流程连线的路由动作
     */
    private String resolveRouteAction(FlowSnapshot snapshot, FlowNodeBo node, String action) {
        // 判断修改节点通过后是否应按重新提交路由流转
        if (ProcessAction.APPROVE.getCode().equals(action) && isModifyNode(snapshot, node, snapshot.configMap.get(node.getId()))) {
            return ProcessAction.RESUBMIT.getCode();
        }
        return action;
    }

    /**
     * 管理员代办他人步骤时追加代办标识
     *
     * 执行顺序：
     * 1. 管理员处理他人步骤时标记代办意见
     *
     * @param req 当前审批意见与处理人
     * @param step 实际办理的步骤
     * @return 按代办情况处理后的意见
     */
    private String buildProcessComment(FundPoolAdjustAuditReq req, FundAdjustStepBo step) {
        String comment = req.getProcessComment() == null ? "" : req.getProcessComment().trim();
        // 管理员处理他人步骤时标记代办意见
        if (AdminUserIdUtil.isAdminUser(req.getHandlerId()) && hasText(step.getHandlerId())
                && !step.getHandlerId().equals(req.getHandlerId())) {
            return comment + "（由管理员操作）";
        }
        return comment;
    }

    /**
     * 按流程快照推进自动节点，或为下一人工节点创建待办步骤
     *
     * 执行顺序：
     * 1. 按当前处理动作查找下一节点
     * 2. 逐项插入单条基金流程步骤
     * 3. 为下一审批节点创建人工待办步骤
     *
     * @param step 当前已处理步骤
     * @param snapshot 当前流程版本的快照
     * @param currentNode 当前审批节点
     * @param routeAction 当前处理动作对应的路由动作
     * @return 流程结束或创建后续待办的结果
     */
    private FlowAdvanceResult advanceToNextAvailableStep(FundAdjustStepBo step, FlowSnapshot snapshot,
                                                          FlowNodeBo currentNode, String routeAction) {
        FlowAdvanceResult result = new FlowAdvanceResult();
        Set<Long> visitedNodeIds = new HashSet<>();
        visitedNodeIds.add(currentNode.getId());
        // 按当前处理动作查找下一节点
        FlowNodeBo nextNode = findNextNode(snapshot, currentNode, null, routeAction);
        while (nextNode != null) {
            if (nextNode.getId() == null || !visitedNodeIds.add(nextNode.getId())) {
                throw new BizException("流程配置异常：存在循环节点");
            }
            NodeApprovalConfigBo config = snapshot.configMap.get(nextNode.getId());
            if (NodeType.END.getCode().equals(nextNode.getNodeType())) {
                // 记录流程结束节点的自动处理步骤
                insertStep(step, nextNode, config, StepStatus.AUTO_PROCESS.getCode(), null, null,
                        ProcessAction.AUTO_PROCESS.getCode(), "", new Date());
                result.finished = true;
                return result;
            }
            if (NodeType.APPROVAL.getCode().equals(nextNode.getNodeType())) {
                // 根据节点配置区分自动审批与人工待办
                if (isAutoApprovalNode(config)) {
                    // 关闭临时代码自动审批时，O32 恢复原有人工审批
                    if (!temporaryCodeO32AutoApproval
                            && ApprovalStrategy.O32.getCode().equals(config.getApprovalStrategy())
                            && isTemporaryCode(step)) {
                        // 为临时代码的 O32 节点创建人工待办并停止自动推进
                        createPendingSteps(step, nextNode, config, snapshot);
                        result.nextStepCreated = true;
                        return result;
                    }
                    // 为自动审批节点记录已处理步骤
                    createAutoProcessSteps(step, nextNode, config, snapshot);
                } else {
                    // 为人工审批节点创建待办步骤
                    createPendingSteps(step, nextNode, config, snapshot);
                    result.nextStepCreated = true;
                    return result;
                }
            } else {
                // 记录非审批节点的自动处理步骤
                insertStep(step, nextNode, config, StepStatus.AUTO_PROCESS.getCode(), null, null,
                        ProcessAction.AUTO_PROCESS.getCode(), "", new Date());
            }
            FlowNodeBo processedNode = nextNode;
            String nextAction = NodeType.AUTO.getCode().equals(nextNode.getNodeType())
                    || NodeType.NOTIFY.getCode().equals(nextNode.getNodeType())
                    ? "auto" : ProcessAction.APPROVE.getCode();
            // 按自动处理或通过动作继续查找后继节点
            nextNode = findNextNode(snapshot, processedNode, currentNode, nextAction);
            currentNode = processedNode;
        }
        throw new BizException("流程配置异常：未找到流程结束节点");
    }

    /**
     * 最终审批通过时将同批日志置为通过并落地基金池状态
     *
     * 执行顺序：
     * 1. 查询同批调库日志以执行终审校验和落地
     * 2. 终审前再次校验同批基金调库记录
     * 3. 将同批日志更新为审批通过并核对更新数量
     * 4. 审批通过后将调整结果写入基金池当前状态
     *
     * @param step 当前终审步骤，用于定位调库批次
     */
    private void finishAdjustBatch(FundAdjustStepBo step) {
        // 1. 查询同批调库日志以执行终审校验和落地
        List<FundAdjustLogBo> logs = queryBatchLogs(step);
        if (logs.isEmpty()) {
            throw new BizException("基金调库批次记录不存在");
        }
        // 2. 终审前再次校验同批基金调库记录
        fundPoolAdjustService.recheckBeforeFinalApproval(logs);
        // 3. 将同批日志更新为审批通过并核对更新数量
        int updated = fundPoolAdjustMapper.editAdjustLogAuditStatus(
                step.getAdjustBatchNo(), AuditStatus.APPROVED.getCode(), new Date());
        if (updated != logs.size()) {
            throw new BizException("基金调库申请状态已发生变化，请刷新后重试");
        }
        // 4. 审批通过后将调整结果写入基金池当前状态，并沉淀手工上传的内部基金报告
        fundPoolAdjustService.applyPoolStatusChanges(logs);
        for (FundAdjustLogBo log : logs) {
            log.setAuditStatus(AuditStatus.APPROVED.getCode());
        }
        if (reportService != null) {
            reportService.addInternalFundReportsOnFinish(logs);
        }
    }

    /**
     * 为下一审批节点创建人工待办步骤
     *
     * 执行顺序：
     * 1. 发起人语义节点需要将待办指派给原发起人
     * 2. 解析节点配置中的用户与角色处理人
     * 3. 排除在其他节点已提交或通过的人员，驳回及本节点重入不排除
     *
     * @param currentStep 当前已处理步骤
     * @param node 下一人工审批节点
     * @param config 下一节点的审批配置
     * @param snapshot 当前流程版本的快照
     */
    private void createPendingSteps(FundAdjustStepBo currentStep, FlowNodeBo node,
                                    NodeApprovalConfigBo config, FlowSnapshot snapshot) {
        // 1. 发起人语义节点需要将待办指派给原发起人
        if (isInitiatorSemanticNode(snapshot, node, config)) {
            // 从同批首条调库日志取得发起人信息
            FundAdjustLogBo initiator = queryFirstBatchLog(currentStep);
            // 校验发起人信息可用于创建待办
            if (initiator == null || !hasText(initiator.getAdjusterId())) {
                throw new BizException("基金调库发起人信息不存在");
            }
            // 创建发起人的待办步骤
            insertStep(currentStep, node, config, StepStatus.PENDING.getCode(),
                    initiator.getAdjusterId(), initiator.getAdjusterName(), null, null, new Date());
            return;
        }
        // 2. 解析节点配置中的用户与角色处理人
        List<HandlerTarget> handlers = resolveApprovalHandlers(config, snapshot);
        if (handlers.isEmpty()) {
            // 无指定处理人时创建公共待办步骤
            insertStep(currentStep, node, config, StepStatus.PENDING.getCode(), null, null, null, null, new Date());
            return;
        }
        // 3. 排除在其他节点已提交或通过的人员，驳回及本节点重入不排除
        handlers = excludeParticipatedHandlers(currentStep, node.getId(), handlers);
        for (HandlerTarget handler : handlers) {
            // 为每位可用处理人创建待办步骤
            insertStep(currentStep, node, config, StepStatus.PENDING.getCode(),
                    handler.id, handler.name, null, null, new Date());
        }
    }

    /**
     * 自动审批节点写入可追溯步骤后继续流转
     *
     * 执行顺序：
     * 1. 解析自动审批节点配置的处理人，有候选时过滤其他节点已提交或通过的人
     * 2. 没有可记录的处理人时写一条不挂处理人的系统通过步骤
     * 3. 仍有候选人时为每人写一条系统通过步骤
     *
     * @param currentStep 当前已处理步骤
     * @param node 自动审批节点
     * @param config 自动审批配置
     * @param snapshot 当前流程版本的快照
     */
    private void createAutoProcessSteps(FundAdjustStepBo currentStep, FlowNodeBo node,
                                        NodeApprovalConfigBo config, FlowSnapshot snapshot) {
        // 1. 解析自动审批节点配置的处理人，有候选时过滤其他节点已提交或通过的人
        List<HandlerTarget> handlers = resolveApprovalHandlers(config, snapshot);
        if (!handlers.isEmpty()) {
            // 过滤其他节点已提交或审批通过的人员
            handlers = filterParticipatedHandlers(currentStep, node.getId(), handlers);
        }
        // 2. 没有可记录的处理人时写一条不挂处理人的系统通过步骤
        if (handlers.isEmpty()) {
            // 无可记录人员时写入系统自动审批步骤
            insertStep(currentStep, node, config, StepStatus.AUTO_PROCESS.getCode(), null, null,
                    ProcessAction.AUTO_PROCESS.getCode(), "系统自动审批通过", new Date());
            return;
        }
        // 3. 仍有候选人时为每人写一条系统通过步骤
        for (HandlerTarget handler : handlers) {
            // 为每位可记录人员写入自动审批步骤
            insertStep(currentStep, node, config, StepStatus.AUTO_PROCESS.getCode(), handler.id, handler.name,
                    ProcessAction.AUTO_PROCESS.getCode(), "系统自动审批通过", new Date());
        }
    }

    /**
     * 排除已在同一调库批次其他节点提交或通过的处理人
     *
     * 执行顺序：
     * 1. 筛出同批次在其他节点尚未提交或通过的人员
     * 2. 过滤后无可用审批人时抛出业务异常
     *
     * @param currentStep 当前已处理步骤，用于定位调库批次
     * @param targetFlowNodeId 即将创建待办的目标节点 ID
     * @param handlers 下一节点配置的候选处理人
     * @return 排除其他节点已提交或通过人员后的可用处理人
     */
    private List<HandlerTarget> excludeParticipatedHandlers(FundAdjustStepBo currentStep,
                                                             Long targetFlowNodeId,
                                                             List<HandlerTarget> handlers) {
        // 筛出同批次在其他节点尚未提交或通过的人员
        List<HandlerTarget> available = filterParticipatedHandlers(currentStep, targetFlowNodeId, handlers);
        if (available.isEmpty()) {
            throw new BizException(AdjustStepHandlerExcludeUtil.NO_AVAILABLE_HANDLER_MSG);
        }
        return available;
    }

    /**
     * 按整批其他节点步骤筛选尚未提交或通过的人员
     *
     * 执行顺序：
     * 1. 按批次列表查询调库审批步骤
     * 2. 跳过驳回及目标节点自身历史记录，筛选尚未在其他节点提交或通过的人员
     *
     * @param currentStep 当前已处理步骤，用于定位调库批次
     * @param targetFlowNodeId 即将创建步骤的目标节点 ID
     * @param handlers 待筛选的候选处理人
     * @return 可进入目标节点的候选处理人
     */
    private List<HandlerTarget> filterParticipatedHandlers(FundAdjustStepBo currentStep,
                                                            Long targetFlowNodeId,
                                                            List<HandlerTarget> handlers) {
        Set<String> participatedIds = new HashSet<>();
        for (FundAdjustStepBo step : fundPoolAdjustMapper.queryAdjustStepByBatchList(
                currentStep.getAdjustLogId(), currentStep.getAdjustBatchNo())) {
            // 仅统计在其他节点实际提交或通过的步骤，本节点重入与驳回不排除
            if (!hasText(step.getHandlerId()) || !isActualParticipation(step)) {
                continue;
            }
            if (targetFlowNodeId != null && targetFlowNodeId.equals(step.getFlowNodeId())) {
                continue;
            }
            participatedIds.add(step.getHandlerId().trim());
        }
        List<HandlerTarget> available = new ArrayList<>();
        for (HandlerTarget handler : handlers) {
            if (!participatedIds.contains(handler.id.trim())) {
                available.add(handler);
            }
        }
        return available;
    }

    /**
     * 只将 submit、approve 动作计为实际参与，驳回不算已放行
     *
     * 执行顺序：
     * 1. 无处理动作的步骤不计入实际参与
     * 2. 仅将提交和审批通过动作判为实际参与，驳回和其他动作不计入
     *
     * @param step 待判断的批次步骤
     * @return true=动作是提交或审批通过，false=无处理动作或动作不在上述范围
     */
    private boolean isActualParticipation(FundAdjustStepBo step) {
        // 无处理动作的步骤不计入实际参与
        if (!hasText(step.getProcessAction())) {
            return false;
        }
        String action = step.getProcessAction().trim();
        return ProcessAction.SUBMIT.getCode().equals(action)
                || ProcessAction.APPROVE.getCode().equals(action);
    }

    /**
     * 将审批配置解析为人员及角色下的全部人员
     *
     * 执行顺序：
     * 1. 逐项查询角色字典
     * 2. 递归收集角色本身及其子角色 ID
     *
     * @param config 下一审批节点的处理人配置
     * @param snapshot 当前流程版本的快照
     * @return 去重后的候选处理人，未配置审批或处理人时返回空列表
     */
    private List<HandlerTarget> resolveApprovalHandlers(NodeApprovalConfigBo config, FlowSnapshot snapshot) {
        if (config == null || config.getId() == null) {
            return Collections.emptyList();
        }
        List<NodeApprovalHandlerBo> configuredHandlers = snapshot.handlerMap.get(config.getId());
        if (configuredHandlers == null || configuredHandlers.isEmpty()) {
            return Collections.emptyList();
        }
        Map<String, HandlerTarget> targets = new LinkedHashMap<>();
        List<RoleBo> allRoles = null;
        for (NodeApprovalHandlerBo handler : configuredHandlers) {
            if (handler == null || handler.getHandlerId() == null) {
                continue;
            }
            if (HandlerType.USER.getCode().equals(handler.getHandlerType())) {
                String id = String.valueOf(handler.getHandlerId());
                targets.put(id, new HandlerTarget(id, handler.getHandlerName()));
            } else if (HandlerType.ROLE.getCode().equals(handler.getHandlerType())) {
                if (allRoles == null) {
                    allRoles = flowMapper.queryRoleList();
                }
                List<Long> roleIds = new ArrayList<>();
                // 收集配置角色及其子角色以查询全部处理人
                collectDescendantRoleIds(handler.getHandlerId(), roleIds, allRoles, new HashSet<Long>());
                // 查询配置角色及其子角色对应的处理人
                List<UserBo> users = flowMapper.queryUserList(roleIds, null);
                if (users == null) {
                    continue;
                }
                for (UserBo user : users) {
                    if (user != null && user.getId() != null) {
                        String id = String.valueOf(user.getId());
                        targets.put(id, new HandlerTarget(id, user.getName()));
                    }
                }
            }
        }
        return new ArrayList<>(targets.values());
    }

    /**
     * 递归收集角色本身及其子角色 ID
     *
     * 执行顺序：
     * 1. 跳过空角色和已访问的角色，将当前角色加入结果
     * 2. 按父角色关系递归收集未访问的子角色
     *
     * @param roleId 当前角色 ID
     * @param roleIds 收集到的角色 ID 列表
     * @param allRoles 全部角色及其父子关系
     * @param visitedRoleIds 已遍历角色 ID，用于避免循环
     */
    private void collectDescendantRoleIds(Long roleId, List<Long> roleIds, List<RoleBo> allRoles,
                                          Set<Long> visitedRoleIds) {
        if (roleId == null || !visitedRoleIds.add(roleId)) {
            return;
        }
        roleIds.add(roleId);
        if (allRoles == null) {
            return;
        }
        for (RoleBo role : allRoles) {
            if (role != null && roleId.equals(role.getParentId())) {
                // 递归纳入当前角色的子角色
                collectDescendantRoleIds(role.getId(), roleIds, allRoles, visitedRoleIds);
            }
        }
    }

    /**
     * 插入单条基金流程步骤
     *
     * 执行顺序：
     * 1. 新增调库审批步骤
     *
     * @param currentStep 当前步骤，用于关联调库记录和批次
     * @param node 待记录的流程节点
     * @param config 节点审批配置
     * @param status 新步骤状态
     * @param handlerId 新步骤处理人 ID
     * @param handlerName 新步骤处理人名称
     * @param action 自动处理或审批动作
     * @param comment 步骤处理意见
     * @param now 步骤创建与处理时间
     */
    private void insertStep(FundAdjustStepBo currentStep, FlowNodeBo node, NodeApprovalConfigBo config,
                            String status, String handlerId, String handlerName, String action,
                            String comment, Date now) {
        FundAdjustStepBo step = new FundAdjustStepBo();
        step.setAdjustLogId(currentStep.getAdjustLogId());
        step.setAdjustBatchNo(currentStep.getAdjustBatchNo());
        step.setFlowNodeId(node.getId());
        step.setNodeCode(node.getNodeId());
        step.setNodeLabel(node.getLabel());
        step.setNodeType(node.getNodeType());
        step.setApprovalStrategy(config == null ? null : config.getApprovalStrategy());
        step.setSortOrder(node.getSortOrder() == null ? 1 : node.getSortOrder());
        step.setStepStatus(status);
        step.setHandlerId(handlerId);
        step.setHandlerName(handlerName);
        step.setProcessAction(action);
        step.setProcessComment(comment);
        step.setStartTime(now);
        step.setProcessTime(StepStatus.PENDING.getCode().equals(status) ? null : now);
        fundPoolAdjustMapper.addAdjustStep(step);
    }

    /**
     * 按节点与动作查找下一流程节点
     *
     * 执行顺序：
     * 1. 收集当前节点的所有出口连线
     * 2. 有多条出口时排除返回上一节点的连线
     * 3. 唯一出口无需按动作区分路由
     * 4. 多条出口按当前处理动作选择连线
     *
     * @param snapshot 当前流程版本的快照
     * @param currentNode 当前流程节点
     * @param previousNode 刚经过的上一节点，用于避免原路返回
     * @param processAction 当前处理动作对应的路由动作
     * @return 匹配的下一流程节点
     */
    private FlowNodeBo findNextNode(FlowSnapshot snapshot, FlowNodeBo currentNode,
                                    FlowNodeBo previousNode, String processAction) {
        // 1. 收集当前节点的所有出口连线
        List<FlowEdgeBo> outgoingEdges = new ArrayList<>();
        for (FlowEdgeBo edge : snapshot.edges) {
            if (currentNode.getId().equals(edge.getFromNodeId())) {
                outgoingEdges.add(edge);
            }
        }
        // 2. 有多条出口时排除返回上一节点的连线
        if (previousNode != null && outgoingEdges.size() > 1) {
            List<FlowEdgeBo> forwardEdges = new ArrayList<>();
            for (FlowEdgeBo edge : outgoingEdges) {
                if (!previousNode.getId().equals(edge.getToNodeId())) {
                    forwardEdges.add(edge);
                }
            }
            if (!forwardEdges.isEmpty()) {
                outgoingEdges = forwardEdges;
            }
        }
        // 3. 唯一出口无需按动作区分路由
        if (outgoingEdges.size() == 1) {
            FlowNodeBo nextNode = snapshot.nodeMap.get(outgoingEdges.get(0).getToNodeId());
            if (nextNode != null) {
                return nextNode;
            }
        }
        // 4. 多条出口按当前处理动作选择连线
        for (FlowEdgeBo edge : outgoingEdges) {
            if (processAction.equals(edge.getRouteAction())) {
                FlowNodeBo nextNode = snapshot.nodeMap.get(edge.getToNodeId());
                if (nextNode != null) {
                    return nextNode;
                }
            }
        }
        throw new BizException("流程配置异常：节点[" + currentNode.getLabel() + "]缺少匹配审批动作的下一步连线");
    }

    /**
     * 根据流程节点加载其所属版本的流程快照
     *
     * 执行顺序：
     * 1. 读取当前节点以确定所属流程版本
     * 2. 加载当前流程版本的节点和连线
     * 3. 按节点 ID 建立流程节点索引
     * 4. 按节点建立审批配置索引
     * 5. 按审批配置建立处理人索引
     *
     * @param flowNodeId 当前流程节点 ID
     * @return 当前版本的节点、连线与审批配置快照，节点 ID 缺失或找不到节点所对应的版本 ID 时返回 null
     */
    private FlowSnapshot buildFlowSnapshot(Long flowNodeId) {
        if (flowNodeId == null) {
            return null;
        }
        // 1. 读取当前节点以确定所属流程版本
        FlowNodeBo currentNode = flowMapper.queryFlowNodeById(flowNodeId);
        if (currentNode == null || currentNode.getVersionId() == null) {
            return null;
        }
        // 2. 加载当前流程版本的节点和连线
        List<FlowNodeBo> nodes = flowMapper.queryFlowNodeListByVersionId(currentNode.getVersionId());
        List<FlowEdgeBo> edges = flowMapper.queryFlowEdgeListByVersionId(currentNode.getVersionId());
        // 3. 按节点 ID 建立流程节点索引
        Map<Long, FlowNodeBo> nodeMap = new HashMap<>();
        for (FlowNodeBo node : nodes) {
            nodeMap.put(node.getId(), node);
        }
        // 4. 按节点建立审批配置索引
        Map<Long, NodeApprovalConfigBo> configMap = new HashMap<>();
        for (NodeApprovalConfigBo config : flowMapper.queryApprovalConfigListByVersionId(currentNode.getVersionId())) {
            configMap.put(config.getNodeId(), config);
        }
        // 5. 按审批配置建立处理人索引
        Map<Long, List<NodeApprovalHandlerBo>> handlerMap = new HashMap<>();
        for (NodeApprovalHandlerBo handler : flowMapper.queryApprovalHandlerListByVersionId(currentNode.getVersionId())) {
            handlerMap.computeIfAbsent(handler.getApprovalConfigId(), key -> new ArrayList<>()).add(handler);
        }
        return new FlowSnapshot(nodeMap, edges, configMap, handlerMap);
    }

    /**
     * 查询当前批次未删除的基金调库日志
     *
     * 执行顺序：
     * 1. 取当前审批步骤的批次号，交给 Mapper 查询这一批次的调库日志
     *
     * @param step 当前步骤，用于取得调库批次号
     * @return 同批次调库日志
     */
    private List<FundAdjustLogBo> queryBatchLogs(FundAdjustStepBo step) {
        return fundPoolAdjustMapper.queryAdjustLogListForAudit(step.getAdjustBatchNo());
    }

    /**
     * 在写审批步骤和日志前锁定主档，再确认批次代码未在锁等待期间被替换
     *
     * 执行顺序：
     * 1. 从当前待办所属批次读取待锁定的基金代码
     * 2. 与临时代码转正共用主档锁；锁定查询同时清除锁前的 SqlSession 缓存
     * 3. 以 READ_COMMITTED 和已清除的查询缓存读取最新批次，拒绝代码已变化的审批请求
     *
     * @param step 已确认有效的当前待办步骤
     */
    private void lockCurrentBatchFund(FundAdjustStepBo step) {
        // 1. 从当前待办所属批次读取待锁定的基金代码
        List<FundAdjustLogBo> logs = queryBatchLogs(step);
        if (logs.isEmpty() || logs.get(0).getFundCode() == null || logs.get(0).getFundCode().trim().isEmpty()) {
            throw new BizException("基金调库批次记录不存在或基金代码缺失");
        }
        String fundCode = logs.get(0).getFundCode();
        // 2. 与临时代码转正共用主档锁；锁定查询同时清除锁前的 SqlSession 缓存
        List<FundInfoBo> funds = fundPoolAdjustMapper.queryFundListForUpdate(Collections.singletonList(fundCode));
        if (funds.size() != 1) {
            throw new BizException("基金主档不存在、已删除或代码重复，请刷新后重试");
        }
        // 3. 以 READ_COMMITTED 和已清除的查询缓存读取最新批次，拒绝代码已变化的审批请求
        List<FundAdjustLogBo> currentLogs = queryBatchLogs(step);
        if (currentLogs.isEmpty() || currentLogs.stream().anyMatch(log -> !fundCode.equals(log.getFundCode()))) {
            throw new BizException("基金调库批次代码已发生变化，请刷新后重试");
        }
    }

    /**
     * 判断当前批次是否仍使用有效的基金临时代码
     *
     * 执行顺序：
     * 1. 从当前批次读取基金代码以检查有效临时代码登记
     * 2. 按基金代码查询临时代码数量
     *
     * @param step 当前审批步骤，用于定位批次基金
     * @return true=查到有效临时代码登记，false=未查到有效临时代码登记
     */
    private boolean isTemporaryCode(FundAdjustStepBo step) {
        // 从当前批次读取基金代码以检查有效临时代码登记
        FundAdjustLogBo log = queryFirstBatchLog(step);
        return log != null && log.getFundCode() != null
                && tempFundCodeMapper.queryTemporaryCodeCountByFundCode(log.getFundCode()) > 0;
    }

    /**
     * 查询同批次首条基金调库日志
     *
     * 执行顺序：
     * 1. 取得同批次日志并返回首条记录
     *
     * @param step 当前步骤，用于取得调库批次号
     * @return 首条日志；批次为空时返回 null
     */
    private FundAdjustLogBo queryFirstBatchLog(FundAdjustStepBo step) {
        // 取得同批次日志并返回首条记录
        List<FundAdjustLogBo> logs = queryBatchLogs(step);
        return logs.isEmpty() ? null : logs.get(0);
    }

    /**
     * 读取当前批次审核状态
     *
     * 执行顺序：
     * 1. 读取同批首条日志中的当前审核状态
     *
     * @param step 当前步骤，用于取得调库批次号
     * @return 批次审核状态；批次为空时返回空字符串
     */
    private String queryCurrentAuditStatus(FundAdjustStepBo step) {
        // 读取同批首条日志中的当前审核状态
        FundAdjustLogBo log = queryFirstBatchLog(step);
        return log == null ? "" : log.getAuditStatus();
    }

    /**
     * 更新仍处于流程中的调库批次状态
     *
     * 执行顺序：
     * 1. 按调库批次更新日志审批状态
     * 2. 更新行数为零时，回查当前批次，只有存在日志且全部已是目标状态才继续
     *
     * @param step 当前步骤，用于取得调库批次号
     * @param auditStatus 目标批次审核状态
     */
    private void editBatchAuditStatus(FundAdjustStepBo step, String auditStatus, boolean updateAuditTime) {
        // 1. 按调库批次更新日志审批状态
        int updated = fundPoolAdjustMapper.editAdjustLogAuditStatus(
                step.getAdjustBatchNo(), auditStatus, updateAuditTime ? new Date() : null);
        // 2. 更新行数为零时，回查当前批次，只有存在日志且全部已是目标状态才继续
        if (updated == 0) {
            // 更新数量为零时复查同批日志是否已处于目标状态
            List<FundAdjustLogBo> logs = queryBatchLogs(step);
            boolean alreadySet = !logs.isEmpty();
            for (FundAdjustLogBo log : logs) {
                if (!auditStatus.equals(log.getAuditStatus())) {
                    alreadySet = false;
                    break;
                }
            }
            if (!alreadySet) {
                throw new BizException("基金调库申请状态已发生变化，请刷新后重试");
            }
        }
    }

    /**
     * 判断当前步骤是否为发起人提交或驳回修改语义节点
     *
     * 执行顺序：
     * 1. 加载当前步骤的流程快照以识别发起人语义
     * 2. 判断当前节点是否为发起提交或驳回修改节点
     *
     * @param step 待判断的流程步骤
     * @return true=当前步骤是发起提交或驳回修改步骤，false=当前步骤不属于这两类步骤
     */
    private boolean isInitiatorSemanticStep(FundAdjustStepBo step) {
        if (step == null || !ApprovalStrategy.INITIATOR.getCode().equals(step.getApprovalStrategy())) {
            return false;
        }
        // 1. 加载当前步骤的流程快照以识别发起人语义
        FlowSnapshot snapshot = buildFlowSnapshot(step.getFlowNodeId());
        FlowNodeBo node = snapshot == null ? null : snapshot.nodeMap.get(step.getFlowNodeId());
        // 2. 判断当前节点是否为发起提交或驳回修改节点
        return node != null && isInitiatorSemanticNode(snapshot, node, snapshot.configMap.get(node.getId()));
    }

    /**
     * 判断节点是否为发起提交或驳回修改语义节点
     *
     * 执行顺序：
     * 1. 判断节点是否为发起人提交语义节点
     *
     * @param snapshot 当前流程版本的快照
     * @param node 待判断的流程节点
     * @param config 节点审批配置
     * @return true=当前节点是发起提交或驳回修改节点，false=当前节点不属于这两类节点
     */
    private boolean isInitiatorSemanticNode(FlowSnapshot snapshot, FlowNodeBo node,
                                            NodeApprovalConfigBo config) {
        // 同时识别发起提交和驳回修改两种发起人语义
        return isInitiatorNode(snapshot, node, config) || isModifyNode(snapshot, node, config);
    }

    /**
     * 判断节点是否为发起人提交语义节点
     *
     * 执行顺序：
     * 1. 判断发起人语义审批节点是否存在相应路由
     *
     * @param snapshot 当前流程版本的快照
     * @param node 待判断的流程节点
     * @param config 节点审批配置
     * @return true=节点满足发起人提交条件，false=节点不满足发起人提交条件
     */
    private boolean isInitiatorNode(FlowSnapshot snapshot, FlowNodeBo node, NodeApprovalConfigBo config) {
        // 通过提交路由识别发起人提交节点
        return hasInitiatorRoute(snapshot, node, config, ProcessAction.SUBMIT.getCode());
    }

    /**
     * 判断节点是否为驳回后的发起人修改语义节点
     *
     * 执行顺序：
     * 1. 判断发起人语义审批节点是否存在相应路由
     *
     * @param snapshot 当前流程版本的快照
     * @param node 待判断的流程节点
     * @param config 节点审批配置
     * @return true=节点满足驳回修改条件，false=节点不满足驳回修改条件
     */
    private boolean isModifyNode(FlowSnapshot snapshot, FlowNodeBo node, NodeApprovalConfigBo config) {
        // 通过重新提交路由识别驳回修改节点
        return hasInitiatorRoute(snapshot, node, config, ProcessAction.RESUBMIT.getCode());
    }

    /**
     * 判断发起人语义审批节点是否存在相应路由
     *
     * 执行顺序：
     * 1. 检查当前节点属于发起人审批策略
     * 2. 遍历该节点的出线，判断是否匹配要求的动作
     *
     * @param snapshot 当前流程版本的快照
     * @param node 待判断的流程节点
     * @param config 节点审批配置
     * @param routeAction 待匹配的路由动作
     * @return true=发起人节点存在指定动作的出线，false=发起人配置或出线不匹配
     */
    private boolean hasInitiatorRoute(FlowSnapshot snapshot, FlowNodeBo node,
                                     NodeApprovalConfigBo config, String routeAction) {
        if (snapshot == null || node == null || config == null
                || !NodeType.APPROVAL.getCode().equals(node.getNodeType())
                || !ApprovalStrategy.INITIATOR.getCode().equals(config.getApprovalStrategy())) {
            return false;
        }
        for (FlowEdgeBo edge : snapshot.edges) {
            if (node.getId().equals(edge.getFromNodeId()) && routeAction.equals(edge.getRouteAction())) {
                return true;
            }
        }
        return false;
    }

    /**
     * 判断节点是否为系统自动审批策略
     *
     * 执行顺序：
     * 1. 检查节点是否配置 O32 或系统自动审批
     *
     * @param config 节点审批配置
     * @return true=节点采用 O32 或系统自动审批，false=节点不采用这两种自动审批策略
     */
    private boolean isAutoApprovalNode(NodeApprovalConfigBo config) {
        return config != null && (ApprovalStrategy.AUTO.getCode().equals(config.getApprovalStrategy())
                || ApprovalStrategy.O32.getCode().equals(config.getApprovalStrategy()));
    }

    /**
     * 将拒绝状态映射为审批驳回或发起人撤回
     *
     * 执行顺序：
     * 1. 当前状态为驳回待修改时记为撤回，其余情况记为审批驳回
     *
     * @param currentAuditStatus 驳回前的批次审核状态
     * @return 最终驳回或撤回状态
     */
    private String resolveTerminalRejectAuditStatus(String currentAuditStatus) {
        return AuditStatus.REJECT_MODIFY.getCode().equals(currentAuditStatus)
                ? AuditStatus.REVOKED.getCode() : AuditStatus.REJECTED.getCode();
    }

    /**
     * 构建基金审批处理结果
     *
     * 执行顺序：
     * 1. 依次设置调库日志ID、调库批次号、步骤ID、审批状态等字段
     *
     * @param step 当前审批步骤
     * @param auditStatus 调库批次审核状态
     * @param finished 流程是否结束
     * @param nextStepCreated 是否已创建后续待办
     * @param message 返回给调用方的处理信息
     * @return 审批处理结果
     */
    private FundPoolAdjustAuditDto buildAuditDto(FundAdjustStepBo step, String auditStatus,
                                                  boolean finished, boolean nextStepCreated, String message) {
        FundPoolAdjustAuditDto dto = new FundPoolAdjustAuditDto();
        dto.setAdjustLogId(step.getAdjustLogId());
        dto.setAdjustBatchNo(step.getAdjustBatchNo());
        dto.setStepId(step.getId());
        dto.setAuditStatus(auditStatus);
        dto.setFinished(finished);
        dto.setNextStepCreated(nextStepCreated);
        dto.setMessage(message);
        return dto;
    }

    /**
     * 判断字符串是否包含有效内容
     *
     * 执行顺序：
     * 1. 检查文本是否为空，去掉首尾空白后判断是否仍有内容
     *
     * @param value 待判断的字符串
     * @return true=文本含非空白字符，false=文本为空或只有空白
     */
    private boolean hasText(String value) {
        return value != null && !value.trim().isEmpty();
    }

    /**
     * 保存基金审批推进后的流程状态
     *
     * 记录流程是否已经结束，以及是否为后续人工节点创建待办
     */
    private static class FlowAdvanceResult {

        /** 流程是否已结束 */
        private boolean finished;

        /** 是否创建了后续人工待办 */
        private boolean nextStepCreated;
    }

    /**
     * 保存基金审批推进使用的流程版本快照
     *
     * 保存节点索引、连线列表、审批配置和处理人索引，供本轮流转判断复用
     */
    private static class FlowSnapshot {

        /** 流程节点索引 */
        private final Map<Long, FlowNodeBo> nodeMap;

        /** 流程连线 */
        private final List<FlowEdgeBo> edges;

        /** 节点审批配置索引 */
        private final Map<Long, NodeApprovalConfigBo> configMap;

        /** 审批配置处理人索引 */
        private final Map<Long, List<NodeApprovalHandlerBo>> handlerMap;

        /**
         * 保存当前流程版本的节点、连线、审批配置和处理人索引
         *
         * 执行顺序：
         * 1. 保存当前流程版本的节点和连线，以及审批配置和处理人索引
         *
         * @param nodeMap 流程节点索引
         * @param edges 流程连线
         * @param configMap 节点审批配置索引
         * @param handlerMap 审批配置处理人索引
         */
        FlowSnapshot(Map<Long, FlowNodeBo> nodeMap, List<FlowEdgeBo> edges,
                     Map<Long, NodeApprovalConfigBo> configMap,
                     Map<Long, List<NodeApprovalHandlerBo>> handlerMap) {
            this.nodeMap = nodeMap;
            this.edges = edges;
            this.configMap = configMap;
            this.handlerMap = handlerMap;
        }
    }

    /**
     * 保存基金流程待办使用的审批处理人
     *
     * 将解析到的用户 ID 和姓名成对保存，创建审批步骤时一起写入
     */
    private static class HandlerTarget {

        /** 用户 ID */
        private final String id;

        /** 用户名称 */
        private final String name;

        /**
         * 保存可办理审批的人员信息
         *
         * 执行顺序：
         * 1. 记录审批处理人的 ID 和名称
         *
         * @param id 处理人 ID
         * @param name 处理人名称
         */
        HandlerTarget(String id, String name) {
            this.id = id;
            this.name = name;
        }
    }
}
