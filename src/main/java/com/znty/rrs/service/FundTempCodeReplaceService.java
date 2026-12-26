package com.znty.rrs.service;

import com.znty.rrs.entity.bo.TempFundCodeBo;
import com.znty.rrs.mapper.TempFundCodeMapper;
import com.znty.rrs.schedule.RrsScheduledTask;
import com.znty.rrs.schedule.ScheduledTaskResult;
import com.znty.rrs.schedule.TaskDetailLog;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import javax.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * 基金临时代码替换（仅基金）
 *
 * 执行顺序：
 * 1. 扫描已补齐正式基金代码的临时代码登记记录
 * 2. 复用人工转正式业务分叉逐条处理每条记录
 * 3. 记录成功和失败明细，失败记录回滚并保留 temporary 状态供后续重试
 * 4. 汇总本轮候选、成功和失败数量
 */
@Slf4j
@Service
public class FundTempCodeReplaceService implements RrsScheduledTask {

    /** 任务编码 */
    public static final String TASK_CODE = "fund_temp_code_replace";

    /** 任务名称 */
    public static final String TASK_NAME = "基金临时代码替换（ip_pool_status_fund）（仅基金）";

    /** 定时任务页面展示的基金临时代码扫描和转正规则说明 */
    private static final String PARAM_HELP =
            "参数说明：本任务无需扩展参数，请将 param_json 留空\n"
                    + "扫描条件：rrs_temp_fund_code.is_deleted=0、status=temporary，且 fund_code 已由外部数据补齐\n"
                    + "正式数据：按 fund_code 查询 rrs_fundinfo，全称、简称、市场、产品类型均以正式主数据为准\n"
                    + "唯一与历史校验：正式基金未被其他临时代码关联且在 ip_adjust_log_fund 中无任何调库历史记录\n"
                    + "处理规则：流程中申请替换代码继续原审批；已在池记录临时代码调出后正式代码统一入池，并按调入互斥配置处理配套调出\n"
                    + "业务校验：校验目标池存在、正式基金市场匹配、在途方向与池状态无冲突及来源/限制/互斥池关系；不重查容量、启停和冻结期\n"
                    + "日志与审计：即时调库记录调整人为系统（adjuster_id=0），清空流程字段并共用换码批次号；操作来源记为 job，失败回滚本条";

    /** 基金临时代码 Mapper */
    @Resource
    private TempFundCodeMapper tempFundCodeMapper;

    /** 基金临时代码业务服务 */
    @Resource
    private TempFundCodeService tempFundCodeService;

    /**
     * 返回基金临时代码替换任务编码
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
     * 返回基金临时代码替换任务参数说明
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
     * 执行基金临时代码替换
     *
     * 执行顺序：
     * 1. 查询满足条件的基金临时代码候选
     * 2. 逐条复用人工转正式业务处理并标记来源为 job
     * 3. 记录每条成功或失败结果
     * 4. 汇总本轮处理数量并返回任务结果
     *
     * @return 本轮任务执行结果
     */
    @Override
    public ScheduledTaskResult execute() {
        Date startTime = new Date();
        long begin = System.currentTimeMillis();
        TaskDetailLog detail = new TaskDetailLog();
        // 1. 记录任务开始和扫描条件
        detail.line("任务开始：【" + TASK_NAME + "】");
        detail.line("扫描条件：rrs_temp_fund_code.is_deleted=0、status=temporary、"
                + "fund_code IS NOT NULL 且 TRIM 后非空");
        try {
            // 2. 查询待替换基金临时代码
            List<TempFundCodeBo> sourceList = tempFundCodeMapper.queryJobReadyTempFundCodeList();
            List<TempFundCodeBo> rows = sourceList == null ? Collections.emptyList() : sourceList;
            detail.line("扫描完成：待替换候选 " + rows.size() + " 条");
            int successCount = 0;
            int failureCount = 0;
            // 3. 逐条复用人工转正式业务处理
            for (TempFundCodeBo row : rows) {
                try {
                    tempFundCodeService.editTempFundCodeToUpdatedByJob(row.getId());
                    successCount++;
                    detail.line("替换成功：记录ID=" + row.getId()
                            + "，临时代码=" + row.getTempFundCode()
                            + "，正式代码=" + row.getFundCode());
                } catch (Exception e) {
                    failureCount++;
                    log.error("基金临时代码定时替换失败，id={}", row.getId(), e);
                    detail.line("ERROR", "替换失败：记录ID=" + row.getId()
                            + "，临时代码=" + row.getTempFundCode()
                            + "，正式代码=" + row.getFundCode()
                            + "，原因=" + e.getMessage());
                }
            }
            // 4. 汇总结果并返回任务状态
            long duration = System.currentTimeMillis() - begin;
            if (failureCount > 0) {
                String message = "扫描 " + rows.size() + " 条，成功 " + successCount
                        + " 条，失败 " + failureCount + " 条";
                detail.line("ERROR", "任务结束（失败）：候选 " + rows.size()
                        + " 条，成功 " + successCount + " 条，失败 " + failureCount
                        + " 条，耗时 " + duration + " 毫秒");
                return ScheduledTaskResult.failure(TASK_CODE, TASK_NAME, message,
                        startTime, duration, detail.build());
            }
            String message = "本轮共替换 " + successCount + " 条基金临时代码";
            detail.line("任务结束（成功）：候选 " + rows.size() + " 条，成功 "
                    + successCount + " 条，失败 0 条，耗时 " + duration + " 毫秒");
            return ScheduledTaskResult.success(TASK_CODE, TASK_NAME, message, successCount,
                    startTime, duration, detail.build());
        } catch (Exception e) {
            long duration = System.currentTimeMillis() - begin;
            log.error("{}执行异常", TASK_NAME, e);
            detail.line("ERROR", "执行异常：" + e.getMessage());
            detail.line("ERROR", "任务结束（失败）：扫描或处理过程异常，耗时 " + duration + " 毫秒");
            return ScheduledTaskResult.failure(TASK_CODE, TASK_NAME, "执行异常: " + e.getMessage(),
                    startTime, duration, detail.build());
        }
    }
}
