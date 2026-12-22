package com.znty.rrs.service;

import com.znty.rrs.common.enums.AdjustMode;
import com.znty.rrs.common.enums.AuditStatus;
import com.znty.rrs.common.enums.RelationType;
import com.znty.rrs.common.enums.RuleType;
import com.znty.rrs.entity.bo.PoolRelationBo;
import com.znty.rrs.entity.bo.InvestmentPoolBo;
import com.znty.rrs.entity.bo.SysScheduledTaskBo;
import com.znty.rrs.entity.schedule.ScheduledAdjustCandidateDto;
import com.znty.rrs.exception.BizException;
import com.znty.rrs.mapper.AutoAdjustMapper;
import com.znty.rrs.mapper.InvestmentPoolMapper;
import com.znty.rrs.mapper.ScheduledTaskMapper;
import com.znty.rrs.mapper.SecurityPoolAdjustMapper;
import com.znty.rrs.schedule.RrsScheduledTask;
import com.znty.rrs.schedule.ScheduledTaskResult;
import com.znty.rrs.schedule.TaskDetailLog;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.NoTransactionException;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.interceptor.TransactionAspectSupport;
import org.springframework.util.StringUtils;

import javax.annotation.Resource;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 外评AA-及以下主体自动入池（仅主体）
 *
 * 执行顺序：
 * 1. 通过 {@link ExternalRatingAgencyService} 读取认可外评机构，并合并任务配置与投资池绑定的调入范围
 * 2. 从债券禁止库、近一年外评孰低 AA- 及以下和重点观察名单三类来源合并主体候选
 * 3. 复核调入限制及主体资料，黑名单质押库候选按 {@link PledgeBlacklistRuleService} 检查三项条件
 * 4. 写入通过校验的主体入池记录并汇总实际处理数量
 */
@Slf4j
@Service
public class CompanyOuterRatingAaMinusAutoInService implements RrsScheduledTask {

    /** 任务编码（与库表 task_code 绑定） */
    public static final String TASK_CODE = "company_outer_rating_aa_minus_auto_in";

    /** 系统调库操作人 ID */
    private static final String AUTO_ADJUSTER_ID = "0";

    /** 系统调库操作人名称 */
    private static final String AUTO_ADJUSTER_NAME = "系统";

    /** 任务默认展示名称 */
    private static final String DEFAULT_TASK_NAME = "外评AA-及以下主体自动入池（仅主体）";

    /**
     * 本任务扩展参数说明（配置页按行拆成列表展示）
     */
    private static final String PARAM_HELP =
            "参数格式：JSON 对象，例如 <code>{\"poolIds\":[17]}</code>；也可不填 poolIds，仅扫描投资池关系配置中绑定了本任务的池\n"
                    + PARAM_HELP_TOOLTIP_PREFIX + "数组写法（单池）：<code>{\"poolIds\":[17]}</code>\n"
                    + PARAM_HELP_TOOLTIP_PREFIX + "配置含义：符合质押券黑名单（一）（二）（三）之一、尚未在 17（黑名单质押库）的主体，自动调入 17（黑名单质押库）\n"
                    + PARAM_HELP_TOOLTIP_PREFIX + "数组写法（多池）：<code>{\"poolIds\":[17,16]}</code>\n"
                    + PARAM_HELP_TOOLTIP_PREFIX + "配置含义：符合（一）（二）（三）之一的主体，分别补充调入 17（黑名单质押库）、16（观察池）中尚未在池的目标池\n"
                    + PARAM_HELP_TOOLTIP_PREFIX + "poolIds（主体入池目标池）：可选；与投资池「关系配置 → 自动调入规则」中绑定本任务的池取并集后扫描\n"
                    + "扫描范围：扩展参数 poolIds 与投资池关系配置绑定本任务的池取并集；并集为空时本轮失败\n"
                    + "处理规则：满足下列任一且尚未在目标池则自动入池：（一）当前在公司信用债禁止库 15；（二）近一年认可外评孰低为 AA-及以下；（三）当前在重点观察名单 23\n"
                    + "评级临界：AA-及以下因评级入池；AA及以上不因评级入池；空评级/近一年无认可外评不因评级入池，但命中禁止库 15 或重点观察 23 时仍按相应条件入池\n"
                    + "评级口径：近一年（日历年）内配置表中的有效机构多评级取孰低，一年以前忽略；近一年无认可外评不因（二）入库\n"
                    + "限制规则：主体已在目标池配置的调入限制池时，跳过该条记录\n"
                    + "Excel 调出：目标池最近一次生效的 Excel 决定为调出时跳过\n"
                    + "旗下债券由独立任务同步\n"
                    + "执行方式：直接生效，不走审批；参数格式错误时，本轮任务失败";

    /** 自动调库查询 Mapper */
    @Resource
    private AutoAdjustMapper autoAdjustMapper;

    /** 证券池调库落地 Mapper */
    @Resource
    private SecurityPoolAdjustMapper securityPoolAdjustMapper;

    /** 投资池查询 Mapper */
    @Resource
    private InvestmentPoolMapper investmentPoolMapper;

    /** 定时任务配置 Mapper（param_json / 名称） */
    @Resource
    private ScheduledTaskMapper scheduledTaskMapper;

    /** 扫描池并集（参数 ∪ 关系配置） */
    @Resource
    private AutoAdjustPoolScopeHelper poolScopeHelper;

    /** 黑名单质押库三条件统一判定服务 */
    @Resource
    private PledgeBlacklistRuleService pledgeBlacklistRuleService;

    /** 外部评级机构配置服务 */
    @Resource
    private ExternalRatingAgencyService externalRatingAgencyService;

    /** 读取各目标池的最新生效 Excel 主体决定 */
    @Resource
    private ExcelPoolExclusionService excelPoolExclusionService;

    /**
     * 返回与库表绑定的任务编码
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
     * 向配置页提供本任务扩展参数填写说明（仅 JSON）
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
     * 执行外评AA-及以下主体自动入池
     *
     * 执行顺序：
     * 1. 读取任务配置并准备过程日志
     * 2. 查询并合并三类主体入池候选
     * 3. 对不满足单条业务条件的主体记录原因后跳过
     * 4. 写入主体入池记录
     * 5. 返回任务成功或任务级失败结果
     *
     * @return 本轮任务执行结果
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public ScheduledTaskResult execute() {
        Date startTime = new Date();
        long begin = System.currentTimeMillis();
        TaskDetailLog detail = new TaskDetailLog();
        // 1. 读取任务展示名称
        String taskName = resolveTaskName();
        // 2. 记录任务开始
        infoDetail(detail, "任务开始：" + taskName);
        try {
            // 3. 执行主体自动入池
            AutoInSummary summary = doAutoIn(taskName, detail);
            long duration = System.currentTimeMillis() - begin;
            String message = summary.buildMessage();
            // 4. 记录任务结果并返回成功结果
            infoDetail(detail, "任务结束：" + message + "；耗时 " + duration + " 毫秒");
            return ScheduledTaskResult.success(TASK_CODE, taskName, message, summary.companyCount, startTime, duration,
                    detail.build());
        } catch (BizException e) {
            // 业务错误时标记本轮事务回滚并返回失败结果
            markTransactionRollbackOnly();
            long duration = System.currentTimeMillis() - begin;
            // 写 WARN 级过程日志并同步控制台
            warnDetail(detail, "任务未完成：" + e.getMessage());
            return ScheduledTaskResult.failure(TASK_CODE, taskName, e.getMessage(), startTime, duration,
                    detail.build());
        } catch (Exception e) {
            // 系统错误时标记本轮事务回滚并返回失败结果
            markTransactionRollbackOnly();
            long duration = System.currentTimeMillis() - begin;
            log.error("{} 异常", taskName, e);
            detail.line("任务未完成：系统异常，" + e.getMessage());
            return ScheduledTaskResult.failure(TASK_CODE, taskName,
                    "执行异常: " + e.getMessage(), startTime, duration, detail.build());
        }
    }

    /**
     * 按目标池将满足黑名单三项条件之一且尚未入池的主体自动入池
     *
     * 执行顺序：
     * 1. 读取认可外评机构和目标池配置
     * 2. 按三项条件查询并合并主体候选
     * 3. 逐个检查主体当前状态和调入限制
     * 4. 写入主体入池记录
     * 5. 汇总目标池处理结果
     *
     * @param taskName 任务展示名称
     * @param detail 过程日志
     * @return 本轮主体入池汇总
     */
    private AutoInSummary doAutoIn(String taskName, TaskDetailLog detail) {
        // 1. 读取本轮统一使用的外部评级机构
        List<String> agencyCodes = externalRatingAgencyService.queryRequiredAgencyCodeList();
        // 2. 合并扩展参数和关系配置中的入池目标池
        List<Long> poolIds = resolvePoolIds(taskName, detail);
        ExcelPoolExclusionService.CompanyDecisions excelDecisions = excelPoolExclusionService.loadCompanyDecisions(poolIds, null);
        // 写 INFO 级过程日志并同步控制台
        infoDetail(detail, "扫描范围：目标池编号 " + poolIds);
        // 写 INFO 级过程日志并同步控制台
        infoDetail(detail, "扫描条件：主体尚未在目标池生效，且满足禁止库、低评级或重点观察任一条件");
        // 3. 构建池信息映射
        Map<Long, InvestmentPoolBo> poolMap = buildPoolMap();
        ScheduledAdjustBatchNoContext batchNoContext = new ScheduledAdjustBatchNoContext();
        Date submitTime = batchNoContext.getSubmitTime();
        // 4. 读取全量池关系，供调入限制池校验
        List<PoolRelationBo> allRelations = securityPoolAdjustMapper.queryAllPoolRelationList();
        AutoInSummary summary = new AutoInSummary();
        // 5. 逐个目标池查询和处理主体
        for (Long poolId : poolIds) {
            InvestmentPoolBo pool = poolMap.get(poolId);
            if (pool == null) {
                summary.addSkipped(1);
                // 记录业务上未处理的主体或债券，不把可预期情况写成任务异常
                skipDetail(detail, "目标池【" + poolId + "】不存在，本轮未处理");
                continue;
            }
            // 读取当前目标池的调入限制池
            List<Long> inRestrictPoolIds = AutoAdjustRestrictHelper.resolveRelationPoolIds(
                    poolId, RelationType.IN_RESTRICT.getCode(), allRelations);
            // 查询并合并三类主体入池候选
            List<ScheduledAdjustCandidateDto> companies = queryInboundCandidates(poolId, agencyCodes);
            if (companies == null || companies.isEmpty()) {
                summary.addPool(poolId, pool.getPoolName(), 0, 0, 0);
                // 写 INFO 级过程日志并同步控制台
                infoDetail(detail, "扫描结果：池【" + pool.getPoolName() + "】没有待入池主体");
                continue;
            }
            int poolCount = 0;
            int poolSkippedCount = 0;
            for (ScheduledAdjustCandidateDto company : companies) {
                if (company == null || !StringUtils.hasText(company.getSecurityCode())) {
                    poolSkippedCount++;
                    // 记录业务上未处理的主体或债券，不把可预期情况写成任务异常
                    skipDetail(detail, "扫描结果缺少主体编码，无法处理");
                    continue;
                }
                // 目标池最近一次生效的 Excel 主体决定为调出时不再自动补回
                if (excelDecisions.hasExcelDecision(company.getSecurityCode(), poolId, AdjustMode.OUT)) {
                    poolSkippedCount++;
                    skipDetail(detail, "主体【" + company.getSecurityCode() + "】已通过 Excel 调出目标池，本轮不处理");
                    continue;
                }
                if (PledgeBlacklistRuleService.BLACKLIST_POOL_ID.equals(poolId)
                        && !pledgeBlacklistRuleService.evaluate(company.getSecurityCode()).shouldBeInBlacklist()) {
                    // 记录主体条件变化后的跳过原因
                    poolSkippedCount++;
                    // 记录业务上未处理的主体或债券，不把可预期情况写成任务异常
                    skipDetail(detail, "主体【" + company.getSecurityCode() + "】：当前已不再满足黑名单入池条件，本轮不处理");
                    continue;
                }
                // 对齐老 AdjustPoolByRule.checkSecurityInPoolRelation（关系 11 / 调入限制池），命中时跳过
                if (AutoAdjustRestrictHelper.isInAnyPool(
                        securityPoolAdjustMapper.querySecurityCurrentPoolIdList(company.getSecurityCode()),
                        inRestrictPoolIds)) {
                    poolSkippedCount++;
                    // 记录业务上未处理的主体或债券，不把可预期情况写成任务异常
                    skipDetail(detail, "主体【" + company.getSecurityCode() + "】：当前位于调入限制池，本轮不处理");
                    continue;
                }
                company.setSecurityType("company");
                company.setAdjustType("自动调整");
                company.setAdjustMode(AdjustMode.IN.getCode());
                company.setTargetPoolId(poolId);
                company.setTargetPoolName(pool.getPoolName());
                company.setPoolType(pool.getPoolType());
                company.setAuditStatus(AuditStatus.APPROVED.getCode());
                company.setAdjusterId(AUTO_ADJUSTER_ID);
                company.setAdjusterName(AUTO_ADJUSTER_NAME);
                // 按命中的三项条件拼接调整原因
                String reason = buildAdjustReason(company, taskName);
                company.setAdjustReason(reason);
                // 生成主体入池批次号
                String batchNo = batchNoContext.resolveCompanyBatchNo(
                        company.getSecurityCode(), poolId, AdjustMode.IN.getCode());
                company.setAdjustBatchNo(batchNo);
                company.setSubmitTime(submitTime);
                Date now = new Date();
                company.setAuditTime(now);
                company.setEntryTime(now);
                // 写主体入池日志并更新池状态
                if (securityPoolAdjustMapper.addAdjustLog(company) != 1) {
                    throw new BizException("主体[" + company.getSecurityCode() + "]自动调入日志写入失败");
                }
                company.setAdjustLogId(company.getId());
                int inserted = securityPoolAdjustMapper.addPoolStatus(company);
                if (inserted != 1) {
                    throw new BizException("主体[" + company.getSecurityCode()
                            + "]写入池状态失败（可能并发已入池）");
                }
                poolCount++;
            }
            summary.addPool(poolId, pool.getPoolName(), companies.size(), poolCount, poolSkippedCount);
            // 写 INFO 级过程日志并同步控制台
            infoDetail(detail, "处理结果：池【" + pool.getPoolName() + "】实际入池 "
                    + poolCount + " 个主体，未处理 " + poolSkippedCount + " 个主体");
        }
        return summary;
    }

    /**
     * 汇总本轮低外评主体自动调入结果
     *
     * 按扫描顺序保留各目标池的候选、实际调入和未处理数量，供任务记录
     */
    private static final class AutoInSummary {

        /** 本轮自动入池主体总数 */
        private int companyCount;

        /** 本轮扫描到的主体候选数 */
        private int candidateCount;

        /** 本轮未处理的主体或配置项数量 */
        private int skippedCount;

        /** 按目标池保存入池统计，保持任务扫描顺序 */
        private final Map<Long, PoolAutoInSummary> poolSummaries = new LinkedHashMap<>();

        /**
         * 累加未处理配置项数量
         *
         * 执行顺序：
         * 1. 将新增未处理数量计入本轮入池统计
         *
         * @param count 本次累计的处理条数
         */
        private void addSkipped(int count) {
            skippedCount += count;
        }

        /**
         * 记录一个目标池的主体自动入池结果
         *
         * 执行顺序：
         * 1. 首次遇到目标池时初始化池统计，累计本池候选、入池和未处理数
         * 2. 把本池新增数量同时计入本轮总计
         *
         * @param poolId 本次查询或统计的投资池 ID
         * @param poolName 目标池名称
         * @param candidateCount 本次候选记录数
         * @param companyCount 本目标池实际进出池的主体数
         * @param skippedCount 本次未处理记录数
         */
        private void addPool(Long poolId, String poolName, int candidateCount,
                             int companyCount, int skippedCount) {
            PoolAutoInSummary poolSummary = poolSummaries.get(poolId);
            if (poolSummary == null) {
                poolSummary = new PoolAutoInSummary(poolId, poolName);
                poolSummaries.put(poolId, poolSummary);
            }
            poolSummary.companyCount += companyCount;
            poolSummary.candidateCount += candidateCount;
            poolSummary.skippedCount += skippedCount;
            this.candidateCount += candidateCount;
            this.companyCount += companyCount;
            this.skippedCount += skippedCount;
        }

        /**
         * 生成主体自动入池的结果说明
         *
         * 执行顺序：
         * 1. 先输出所有目标池的候选主体、实际入池及未处理数量
         * 2. 有目标池明细时逐池追加对应统计
         *
         * @return 主体入池任务的总计及分池明细
         */
        private String buildMessage() {
            StringBuilder message = new StringBuilder("任务完成：扫描候选主体 ")
                    .append(candidateCount).append(" 个，实际入池 ")
                    .append(companyCount).append(" 个主体，未处理 ")
                    .append(skippedCount).append(" 个主体");
            if (!poolSummaries.isEmpty()) {
                message.append("；目标池明细：");
                int index = 0;
                for (PoolAutoInSummary poolSummary : poolSummaries.values()) {
                    if (index++ > 0) {
                        message.append("；");
                    }
                    message.append(poolSummary.poolName).append("（")
                            .append(poolSummary.poolId).append("）：扫描 ")
                            .append(poolSummary.candidateCount).append(" 个主体，入池 ")
                            .append(poolSummary.companyCount).append(" 个主体，未处理 ")
                            .append(poolSummary.skippedCount).append(" 个主体");
                }
            }
            return message.toString();
        }
    }

    /**
     * 记录某个目标池的低外评主体调入情况
     *
     * 按目标池保存扫描主体数、实际调入数和未处理数
     */
    private static final class PoolAutoInSummary {

        /** 目标池 ID */
        private final Long poolId;

        /** 目标池名称 */
        private final String poolName;

        /** 目标池主体入池数 */
        private int companyCount;

        /** 目标池扫描主体数 */
        private int candidateCount;

        /** 目标池未处理主体数 */
        private int skippedCount;

        /**
         * 初始化目标池的外评触发自动调入统计
         *
         * 执行顺序：
         * 1. 保存用于归集调入统计的池 ID 和名称
         *
         * @param poolId 目标池 ID
         * @param poolName 目标池名称
         */
        private PoolAutoInSummary(Long poolId, String poolName) {
            this.poolId = poolId;
            this.poolName = poolName;
        }
    }

    /**
     * 分别查询条款（一）（二）（三），按主体代码合并并回填命中标记
     *
     * 执行顺序：
     * 1. 查询当前在禁止库且尚未在目标池的主体
     * 2. 查询当前在重点观察且尚未在目标池的主体
     * 3. 查询近一年孰低 AA-及以下且尚未在目标池的主体
     *
     * @param targetPoolId 入池目标池
     * @param agencyCodes 有效外部评级机构编码
     * @return 去重后的待入池主体
     */
    private List<ScheduledAdjustCandidateDto> queryInboundCandidates(
            Long targetPoolId, List<String> agencyCodes) {
        Map<String, ScheduledAdjustCandidateDto> merged = new LinkedHashMap<>();
        // 1. 查询当前在禁止库且尚未在目标池的主体
        mergeInboundHits(merged, autoAdjustMapper.queryCompanyInPoolNotInTarget(
                AutoAdjustRestrictHelper.COMPANY_FORBIDDEN_POOL_ID, targetPoolId), true, false, false);
        // 2. 查询当前在重点观察且尚未在目标池的主体
        mergeInboundHits(merged, autoAdjustMapper.queryCompanyInPoolNotInTarget(
                AutoAdjustRestrictHelper.KEY_WATCH_POOL_ID, targetPoolId), false, false, true);
        // 3. 查询近一年孰低 AA-及以下且尚未在目标池的主体
        mergeInboundHits(merged, autoAdjustMapper.queryCompanyByLowOuterRatingNotInPool(targetPoolId, agencyCodes),
                false, true, false);
        return new ArrayList<>(merged.values());
    }

    /**
     * 将一批候选并入结果，并按本批命中的条款打标记
     *
     * 执行顺序：
     * 1. 跳过空候选和没有代码的记录，按证券代码合并同一主体
     * 2. 首次加入时初始化各条款标记，已有记录缺外评时用本次外评补齐，再设置该批命中的标记
     *
     * @param merged 按主体代码去重的结果
     * @param rows 本条款查询结果
     * @param forbidden 是否条款（一）
     * @param lowRating 是否条款（二）
     * @param restricted 是否条款（三）
     */
    private void mergeInboundHits(Map<String, ScheduledAdjustCandidateDto> merged,
                                  List<ScheduledAdjustCandidateDto> rows,
                                  boolean forbidden, boolean lowRating, boolean restricted) {
        if (rows == null || rows.isEmpty()) {
            return;
        }
        for (ScheduledAdjustCandidateDto row : rows) {
            if (row == null || !StringUtils.hasText(row.getSecurityCode())) {
                continue;
            }
            ScheduledAdjustCandidateDto exist = merged.get(row.getSecurityCode());
            if (exist == null) {
                exist = row;
                exist.setSecurityType("company");
                exist.setInForbiddenPool(0);
                exist.setInLowOuterRating(0);
                exist.setInRestrictedPool(0);
                merged.put(row.getSecurityCode(), exist);
            } else if (!StringUtils.hasText(exist.getOuterRating())
                    && StringUtils.hasText(row.getOuterRating())) {
                exist.setOuterRating(row.getOuterRating());
            }
            if (forbidden) {
                exist.setInForbiddenPool(1);
            }
            if (lowRating) {
                exist.setInLowOuterRating(1);
            }
            if (restricted) {
                exist.setInRestrictedPool(1);
            }
        }
    }

    /**
     * 调整原因按命中的（一）（二）（三）拼接
     *
     * 执行顺序：
     * 1. 拼接当前在公司信用债禁止库的命中说明
     * 2. 拼接近一年认可外评孰低为 AA-及以下的命中说明
     * 3. 拼接当前在重点观察名单的命中说明
     *
     * @param company 入池候选（含命中标记与孰低外评）
     * @param taskName 任务名称
     * @return 调整原因
     */
    static String buildAdjustReason(ScheduledAdjustCandidateDto company, String taskName) {
        String label = ScheduledAdjustLogHelper.taskLabel(taskName);
        if (company == null) {
            return label;
        }
        List<String> parts = new ArrayList<>();
        // 1. 拼接当前在公司信用债禁止库的命中说明
        if (isFlagHit(company.getInForbiddenPool())) {
            parts.add("公司信用债禁止库内主体");
        }
        // 2. 拼接近一年认可外评孰低为 AA-及以下的命中说明
        if (isLowOuterRatingHit(company)) {
            if (StringUtils.hasText(company.getOuterRating())) {
                parts.add("近一年孰低外评：" + company.getOuterRating().trim());
            } else {
                parts.add("近一年孰低外评为AA-及以下");
            }
        }
        // 3. 拼接当前在重点观察名单的命中说明
        if (isFlagHit(company.getInRestrictedPool())) {
            parts.add("重点观察名单内主体");
        }
        return ScheduledAdjustLogHelper.appendDetails(label, parts.toArray(new String[0]));
    }

    /**
     * 判断查询回填的命中标记是否为 1
     *
     * 执行顺序：
     * 1. 只在标记非空且整数值等于 1 时判为命中
     *
     * @param flag 命中标记
     * @return true=标志值为 1，false=标志为空或不为 1
     */
    private static boolean isFlagHit(Integer flag) {
        return flag != null && flag.intValue() == 1;
    }

    /**
     * 判断是否命中条款（二）；查询未带回标记时，仅有外评文本则按（二）展示
     *
     * 执行顺序：
     * 1. 优先使用 SQL 回填的（二）命中标记
     *
     * @param company 入池候选
     * @return true=命中近一年孰低 AA- 及以下口径，false=未命中该评级口径
     */
    private static boolean isLowOuterRatingHit(ScheduledAdjustCandidateDto company) {
        // 1. 优先使用 SQL 回填的（二）命中标记
        if (isFlagHit(company.getInLowOuterRating())) {
            return true;
        }
        return company.getInLowOuterRating() == null
                && StringUtils.hasText(company.getOuterRating())
                // 判断查询回填的命中标记是否为 1
                && !isFlagHit(company.getInForbiddenPool())
                // 判断查询回填的命中标记是否为 1
                && !isFlagHit(company.getInRestrictedPool());
    }

    /**
     * 解析扫描池：扩展参数 poolIds 与关系配置绑定本任务的池取并集
     *
     * 执行顺序：
     * 1. 按任务编码查询任务配置
     * 2. 合并扩展参数和关系配置绑定池
     *
     * @param taskName 任务展示名称
     * @param detail 过程日志
     * @return 入池目标池 ID
     */
    private List<Long> resolvePoolIds(String taskName, TaskDetailLog detail) {
        SysScheduledTaskBo conf = scheduledTaskMapper.queryTaskByCode(TASK_CODE);
        String paramJson = (conf != null && StringUtils.hasText(conf.getParamJson()))
                ? conf.getParamJson().trim() : null;
        // 写 INFO 级过程日志并同步控制台
        infoDetail(detail, "扩展参数 param_json=" + (paramJson == null ? "" : paramJson));
        // 1. 合并扩展参数和关系配置绑定池
        return poolScopeHelper.resolveUnionPoolIds(paramJson, TASK_CODE, RuleType.AUTO_IN.getCode(), detail);
    }

    /**
     * 解析扩展参数 JSON 为池 ID 列表，格式：{"poolIds":[17]}
     *
     * 执行顺序：
     * 1. 解析 JSON 中的 poolIds 数组
     *
     * @param raw 扩展参数原文
     * @param taskName 任务展示名称
     * @return 池 ID 列表
     */
    List<Long> parsePoolIds(String raw, String taskName) {
        // 1. 解析 JSON 中的 poolIds 数组
        List<Long> ids = AutoAdjustPoolScopeHelper.parseOptionalPoolIds(raw);
        if (ids.isEmpty()) {
            throw new BizException("扩展参数须包含非空 poolIds 数组，示例 {\"poolIds\":[17]}");
        }
        return ids;
    }

    /**
     * 单测入口：解析 poolIds
     *
     * 执行顺序：
     * 1. 带入此任务编码，读取扩展参数指定的扫描池 ID
     *
     * @param raw 扩展参数原文
     * @return 池 ID 列表
     */
    List<Long> parsePoolIds(String raw) {
        return parsePoolIds(raw, TASK_CODE);
    }

    /**
     * 构建池 ID 到投资池对象的映射
     *
     * 执行顺序：
     * 1. 查询投资池列表
     * 2. 构建池 ID 到投资池对象的映射
     *
     * @return 池映射
     */
    private Map<Long, InvestmentPoolBo> buildPoolMap() {
        Map<Long, InvestmentPoolBo> poolMap = new HashMap<>();
        List<InvestmentPoolBo> poolList = investmentPoolMapper.queryPoolList();
        if (poolList != null) {
            for (InvestmentPoolBo pool : poolList) {
                poolMap.put(pool.getId(), pool);
            }
        }
        return poolMap;
    }

    /**
     * 从库表读取任务展示名称，缺失时使用默认任务名称
     *
     * 执行顺序：
     * 1. 按任务编码查询任务配置
     *
     * @return 任务名称
     */
    private String resolveTaskName() {
        try {
            SysScheduledTaskBo conf = scheduledTaskMapper.queryTaskByCode(TASK_CODE);
            if (conf != null && StringUtils.hasText(conf.getTaskName())) {
                return ScheduledAdjustLogHelper.withTaskScope(TASK_CODE, conf.getTaskName());
            }
        } catch (Exception e) {
            log.debug("读取任务名称失败: {}", TASK_CODE);
        }
        return DEFAULT_TASK_NAME;
    }

    /**
     * 写 INFO 级过程日志并同步控制台
     *
     * 执行顺序：
     * 1. 将消息写入应用日志的 INFO 级别
     * 2. 提供任务明细记录器时，将同一条消息写入明细
     *
     * @param detail 过程日志
     * @param line 日志内容
     */
    private void infoDetail(TaskDetailLog detail, String line) {
        log.info(line);
        if (detail != null) {
            detail.line(line);
        }
    }

    /**
     * 写 WARN 级过程日志并同步控制台
     *
     * 执行顺序：
     * 1. 将消息写入应用日志的 WARN 级别
     * 2. 提供任务明细记录器时，将同一条消息写入明细
     *
     * @param detail 过程日志
     * @param line 日志内容
     */
    private void warnDetail(TaskDetailLog detail, String line) {
        log.warn(line);
        if (detail != null) {
            detail.line(line);
        }
    }

    /**
     * 记录业务上未处理的主体或债券，不把可预期情况写成任务异常
     *
     * 执行顺序：
     * 1. 向应用日志记录未处理原因，有任务明细记录器时再加上「未处理」写入明细
     *
     * @param detail 过程日志
     * @param line 未处理原因
     */
    private void skipDetail(TaskDetailLog detail, String line) {
        log.info("定时任务未处理：{}", line);
        if (detail != null) {
            detail.line("未处理：" + line);
        }
    }

    /**
     * 当前任务发生异常时标记事务回滚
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
}
