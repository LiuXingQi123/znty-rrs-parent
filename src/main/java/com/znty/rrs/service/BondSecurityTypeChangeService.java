package com.znty.rrs.service;

import com.znty.rrs.entity.schedule.BondSecurityTypeChangeDto;
import com.znty.rrs.mapper.BondSecurityMaintenanceMapper;
import com.znty.rrs.schedule.RrsScheduledTask;
import com.znty.rrs.schedule.ScheduledTaskResult;
import com.znty.rrs.schedule.TaskDetailLog;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import javax.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.NoTransactionException;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.interceptor.TransactionAspectSupport;

/**
 * 债券类型变更（仅债券）
 *
 * 执行顺序：
 * 1. 按证券主数据查找普通池和 CRMW 池中类型不一致的生效记录
 * 2. 条件更新池状态，随后同步池状态对应的调库日志
 * 3. 补齐已审批通过的历史调库流水类型，汇总修改数量，发生异常时整轮回滚
 */
@Slf4j
@Service
public class BondSecurityTypeChangeService implements RrsScheduledTask {

    /** 任务编码 */
    public static final String TASK_CODE = "bond_security_type_change";

    /** 任务名称 */
    public static final String TASK_NAME = "债券类型变更（ip_pool_status、ip_pool_status_crmw）（仅债券）";

    /** 定时任务页面展示的类型同步范围和数据来源说明 */
    private static final String PARAM_HELP =
            "参数说明：本任务无需扩展参数，请将 param_json 留空\n"
                    + "数据来源：rrs_securityinfo.security_type 为证券主数据最新类型\n"
                    + "处理范围：仅同步新旧类型都属于 dict_security_type.category_type=bond 的生效池状态\n"
                    + "写入范围：ip_pool_status、ip_pool_status_crmw 及当前关联的 ip_adjust_log\n"
                    + "历史流水：主档最新类型属于有效债券大类且与流水类型不同时，补齐已审批通过且未删除的调库流水";

    /** 债券主数据维护 Mapper */
    @Resource
    private BondSecurityMaintenanceMapper bondSecurityMaintenanceMapper;

    /**
     * 返回债券类型变更任务编码
     *
     * 执行顺序：
     * 1. 返回当前任务定义的固定编码
     *
     * @return 任务编码
     */
    @Override
    public String getTaskCode() {
        return TASK_CODE;
    }

    /**
     * 返回债券类型变更任务参数说明
     *
     * 执行顺序：
     * 1. 返回当前任务定义的参数说明
     *
     * @return 任务参数说明
     */
    @Override
    public String getParamHelp() {
        return PARAM_HELP;
    }

    /**
     * 执行债券类型变更
     *
     * 执行顺序：
     * 1. 查询普通池和 CRMW 池候选记录
     * 2. 分别同步两类池状态及当前关联调库日志
     * 3. 补齐已审批通过但类型仍与主数据不一致的历史流水
     * 4. 汇总池状态和补齐的流水数量，发生异常时标记事务回滚并返回失败结果
     *
     * @return 本轮任务执行结果
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public ScheduledTaskResult execute() {
        Date startTime = new Date();
        long begin = System.currentTimeMillis();
        TaskDetailLog detail = new TaskDetailLog();
        detail.line("任务开始：【" + TASK_NAME + "】");
        detail.line("扫描条件：ip_pool_status/ip_pool_status_crmw.is_deleted=0、audit_status=20；"
                + "rrs_securityinfo 按 wind_code 匹配；新旧 security_type 均属于 bond 大类且不相等");
        try {
            // 1. 查询普通池和 CRMW 池中类型发生变化的候选记录
            List<BondSecurityTypeChangeDto> normalRows =
                    bondSecurityMaintenanceMapper.queryPoolSecurityTypeChangeList();
            List<BondSecurityTypeChangeDto> crmwRows =
                    bondSecurityMaintenanceMapper.queryCrmwPoolSecurityTypeChangeList();
            int normalCandidateCount = normalRows == null ? 0 : normalRows.size();
            int crmwCandidateCount = crmwRows == null ? 0 : crmwRows.size();
            detail.line("扫描完成：普通池候选 " + normalCandidateCount
                    + " 条，CRMW 池候选 " + crmwCandidateCount + " 条");
            // 2. 同步普通池证券类型
            int normalCount = editSecurityTypeList(normalRows, false, detail);
            // 3. 同步 CRMW 池标的证券类型
            int crmwCount = editSecurityTypeList(crmwRows, true, detail);
            // 4. 池状态已经更新或证券已经出池时，仍同步剩余的调库流水
            int historyCount = bondSecurityMaintenanceMapper.editApprovedAdjustLogSecurityTypes(new Date());
            int total = normalCount + crmwCount;
            int skippedCount = normalCandidateCount + crmwCandidateCount - total;
            long duration = System.currentTimeMillis() - begin;
            String message = "本轮共同步 " + total + " 条债券池状态类型，补齐 " + historyCount + " 条调库流水类型";
            detail.line("任务结束（成功）：普通池更新 " + normalCount
                    + " 条，CRMW 池更新 " + crmwCount + " 条，跳过 " + skippedCount
                    + " 条，补齐调库流水 " + historyCount + " 条，耗时 " + duration + " 毫秒");
            return ScheduledTaskResult.success(TASK_CODE, TASK_NAME, message, total, startTime,
                    duration, detail.build());
        } catch (Exception e) {
            // 返回失败结果前标记本轮事务回滚，避免池状态与调库流水部分更新
            markTransactionRollbackOnly();
            long duration = System.currentTimeMillis() - begin;
            log.error("{}执行异常", TASK_NAME, e);
            detail.line("ERROR", "执行异常：" + e.getMessage());
            detail.line("ERROR", "任务结束（失败）：类型同步过程异常，耗时 " + duration + " 毫秒");
            return ScheduledTaskResult.failure(TASK_CODE, TASK_NAME, "执行异常: " + e.getMessage(),
                    startTime, duration, detail.build());
        }
    }

    /**
     * 任务捕获异常并返回失败结果时，将当前数据库事务标记为回滚
     *
     * 执行顺序：
     * 1. 将当前事务标记为只回滚，没有事务时仅记调试日志
     */
    private void markTransactionRollbackOnly() {
        try {
            TransactionAspectSupport.currentTransactionStatus().setRollbackOnly();
        } catch (NoTransactionException ignored) {
            log.debug("当前无可回滚事务: {}", TASK_CODE);
        }
    }

    /**
     * 同步一类池状态列表
     *
     * 执行顺序：
     * 1. 按池类型条件更新当前池状态
     * 2. 同步当前池状态关联的调库日志类型
     * 3. 记录并发变化、缺少关联日志和成功更新明细
     *
     * @param sourceList 待同步记录
     * @param crmwPool 是否为 CRMW 池表
     * @param detail 过程日志
     * @return 实际更新池状态条数
     */
    private int editSecurityTypeList(List<BondSecurityTypeChangeDto> sourceList,
                                     boolean crmwPool,
                                     TaskDetailLog detail) {
        List<BondSecurityTypeChangeDto> rows = sourceList == null
                ? Collections.<BondSecurityTypeChangeDto>emptyList() : sourceList;
        int count = 0;
        Date updateTime = new Date();
        for (BondSecurityTypeChangeDto row : rows) {
            // 1. 先条件更新池状态，避免覆盖扫描后的并发变更
            int updated = crmwPool
                    ? bondSecurityMaintenanceMapper.editCrmwPoolSecurityType(row, updateTime)
                    : bondSecurityMaintenanceMapper.editPoolSecurityType(row, updateTime);
            if (updated != 1) {
                detail.line("WARN", "池状态已变化，跳过：表="
                        + (crmwPool ? "ip_pool_status_crmw" : "ip_pool_status")
                        + "，poolStatusId=" + row.getPoolStatusId()
                        + "，证券=" + row.getSecurityCode()
                        + "，待变更类型=" + row.getOldSecurityType() + " → " + row.getNewSecurityType());
                continue;
            }
            if (row.getAdjustLogId() != null) {
                // 2. 同步当前池状态关联的调库日志类型
                int logUpdated = bondSecurityMaintenanceMapper.editAdjustLogSecurityType(
                        row.getAdjustLogId(), row.getNewSecurityType(), updateTime);
                if (logUpdated == 0) {
                    detail.line("WARN", "当前关联调库日志不存在或已删除，adjustLogId=" + row.getAdjustLogId());
                }
            } else {
                detail.line("WARN", "池状态缺少关联调库日志，poolStatusId=" + row.getPoolStatusId());
            }
            count++;
            detail.line("同步成功：表=" + (crmwPool ? "ip_pool_status_crmw" : "ip_pool_status")
                    + "，poolStatusId=" + row.getPoolStatusId()
                    + "，adjustLogId=" + row.getAdjustLogId()
                    + "，证券=" + row.getSecurityCode()
                    + "，类型=" + row.getOldSecurityType() + " → " + row.getNewSecurityType());
        }
        return count;
    }
}
