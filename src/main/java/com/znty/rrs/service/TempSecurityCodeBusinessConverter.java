package com.znty.rrs.service;

import com.znty.rrs.common.enums.AdjustMode;
import com.znty.rrs.common.enums.AdjustType;
import com.znty.rrs.common.enums.AuditStatus;
import com.znty.rrs.common.enums.RelationType;
import com.znty.rrs.common.enums.TempOprtSource;
import com.znty.rrs.common.util.CreditBondSpecialInboundRule;
import com.znty.rrs.common.util.MarketCodeMatchUtil;
import com.znty.rrs.entity.bo.AdjustSecuritySnapshotBo;
import com.znty.rrs.entity.bo.AdjustSecuritySnapshotCrmwBo;
import com.znty.rrs.entity.bo.InvestmentPoolBo;
import com.znty.rrs.entity.bo.IpAdjustLogBo;
import com.znty.rrs.entity.bo.IpPoolStatusBo;
import com.znty.rrs.entity.bo.PoolRelationBo;
import com.znty.rrs.entity.bo.SecurityInfoBo;
import com.znty.rrs.entity.bo.TempSecurityCodeBo;
import com.znty.rrs.entity.common.SecurityMarketDto;
import com.znty.rrs.entity.securitypooladjust.SecurityInfoDetailDto;
import com.znty.rrs.exception.BizException;
import com.znty.rrs.mapper.SecurityPoolAdjustMapper;
import com.znty.rrs.mapper.CrmwPoolAdjustMapper;
import com.znty.rrs.mapper.TempSecurityCodeMapper;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import javax.annotation.Resource;
import org.springframework.beans.BeanUtils;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

/**
 * 换码时迁移旧证券代码关联的在池状态和调库申请
 *
 * 本类是证券换码业务服务，供临时代码转正和 Wind 换码共用，Wind 换码只处理当前变更指定的新代码
 *
 * 1. 准备并校验普通池转换计划，检查信用债独立流程中申请、市场和池关系
 * 2. 普通池处理：按六种情况执行当前在池状态和流程中申请的整组转换
 * 3. CRMW 处理：同一凭证下，按标的债券的全部市场代码处理流程中申请和已在池记录
 */
@Service
public class TempSecurityCodeBusinessConverter {

    /** 转正时临时出库原因（对齐老系统「债券临时代码调出」） */
    private static final String REASON_TEMP_OUT = "债券临时代码调出";

    /** 原在池记录缺少原因时使用的正式代码调入原因 */
    private static final String REASON_FORMAL_IN = "债券正式代码调入";

    /** 系统操作人 ID（对齐老系统 inputId=0） */
    private static final String SYSTEM_ADJUSTER_ID = "0";

    /** 系统操作人名称 */
    private static final String SYSTEM_ADJUSTER_NAME = "系统";

    /** 系统调出类型（对齐老系统 adjustType=5 语义） */
    private static final String ADJUST_TYPE_TEMP_OUT = "临时代码调出";

    /** 与普通证券调库一致的互斥配套调出类型 */
    private static final String ADJUST_TYPE_MUTEX = "互斥调整";

    /** 临时代码与转换运行态访问组件 */
    @Resource
    private TempSecurityCodeMapper tempSecurityCodeMapper;

    /** 调库日志、证券主档及快照访问组件 */
    @Resource
    private SecurityPoolAdjustMapper securityPoolAdjustMapper;

    /** CRMW 池状态及证券快照写入组件 */
    @Resource
    private CrmwPoolAdjustMapper crmwPoolAdjustMapper;

    /** 同券及当前代码市场查询组件 */
    @Resource
    private SecurityMarketService securityMarketService;

    /**
     * 查出临时代码在普通池里的记录，检查正式券在各市场的代码能否接着使用
     *
     * 执行顺序：
     * 1. 查出旧代码在哪些普通池里、有哪些申请还没审批完，再检查新代码的市场和池限制
     *
     * @param mapping 临时代码、目标正式代码、操作来源及更新时间
     * @return 旧代码的在池记录、待审批申请、新代码的证券信息和检查结果
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public ConversionPlan prepareOrdinaryPoolConversion(TempSecurityCodeBo mapping) {
        // 准备普通池转换，CRMW 凭证只使用选中的正式代码
        return prepareConversion(mapping, false);
    }

    /**
     * 查出旧代码在普通池里的记录，检查这次 Wind 提供的新代码能否入池
     *
     * 执行顺序：
     * 1. 查出旧代码在哪些普通池里、有哪些申请还没审批完，再检查新代码的市场和池限制
     *
     * @param mapping 事件旧码、新码、操作来源及更新时间
     * @return 旧代码的在池记录、待审批申请、新代码的证券信息和检查结果
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public ConversionPlan prepareWindCodeConversion(TempSecurityCodeBo mapping) {
        // 使用单码范围查询并校验原业务，后续转换方法再执行写入
        return prepareConversion(mapping, true);
    }

    /**
     * 查出旧代码在哪些普通池里、有哪些申请还没审批完，再检查新代码的市场和池限制
     *
     * 执行顺序：
     * 1. 查出旧代码已入池、或还在审批中的申请所涉及的普通池
     * 2. 查出旧代码现在在哪些池里，后面把旧代码调出、新代码调入
     * 3. 查出旧代码还在审批中的调入、调出申请，后面改成新代码，继续原来的审批
     * 4. 查新代码的证券信息和市场；临时转正还要查同一只券在其他市场的代码
     * 5. 检查新代码是否已经在这些池里，记下已经在池的情况，避免重复调入
     * 6. 新代码在信用债大库及各级库已有 00/11 申请时，先报错，避免同时处理两份申请
     * 7. 检查调入调出是否符合实际在池情况、市场是否允许，以及是否违反池关系配置
     *
     * @param mapping 本次旧新代码映射及操作信息
     * @param singleCode true 仅处理目标新码；false 同时处理目标正式券的其他市场代码
     * @return 查出的记录和检查结果；旧代码没用在普通池时返回空列表，后面再检查 CRMW
     */
    private ConversionPlan prepareConversion(TempSecurityCodeBo mapping, boolean singleCode) {
        ConversionPlan plan = new ConversionPlan();
        plan.singleCode = singleCode;
        plan.crmwCredential = "crmw".equals(mapping.getTempSecurityType()) && "crmw".equals(mapping.getSecurityType());
        if (TempOprtSource.JOB.getCode().equals(mapping.getOprtSource())) {
            plan.taskLabel = ScheduledAdjustLogHelper.taskLabel(
                    singleCode ? WindCodeSyncService.TASK_NAME : BondTempCodeReplaceService.TASK_NAME);
        }
        // 1. 查出旧代码已入池、或还在审批中的申请所涉及的普通池
        List<Long> poolIds = tempSecurityCodeMapper.queryOrdinaryConversionPoolIdList(mapping);
        if (poolIds.isEmpty()) {
            return plan;
        }
        // 查出旧代码现在在哪些池里，后面把旧代码调出、新代码调入
        plan.active = tempSecurityCodeMapper.queryActivePoolStatusList(mapping);
        // 查出旧代码还在审批中的调入、调出申请，后面改成新代码，继续原来的审批
        plan.pending = tempSecurityCodeMapper.queryOrdinaryPendingLogList(mapping);
        if (plan.active.isEmpty() && plan.pending.isEmpty()) {
            return plan;
        }
        // 2. 查新代码的证券信息和市场；临时转正还要查同一只券在其他市场的代码
        List<String> codes = loadFormalGroup(plan, mapping.getSecurityCode());
        // 查投资池配置，后面检查新代码的市场是否允许进入这些池
        Map<Long, InvestmentPoolBo> pools = new HashMap<>();
        for (InvestmentPoolBo pool : tempSecurityCodeMapper.queryConversionPoolList(poolIds)) {
            pools.put(pool.getId(), pool);
        }
        // 查池与池之间的来源、限制和互斥配置，后面据此判断能不能调库
        List<PoolRelationBo> relations = securityPoolAdjustMapper.queryAllPoolRelationList();
        // 3. 检查新代码是否已经在这些池里，记下已经在池的情况，避免重复调入
        readExistingGroupState(plan, codes, poolIds, relations);
        // 4. 新代码在信用债大库及各级库已有 00/11 申请时，先报错，避免同时处理两份申请
        validateCreditBondPending(codes);
        // 5. 检查调入调出是否符合实际在池情况、市场是否允许，以及是否违反池关系配置
        validateConversionPlan(plan, pools, relations);
        return plan;
    }

    /**
     * 查询选中正式码及同券其他市场代码，逐码检查主数据是否可用，保存主数据和市场
     * 例如选中 A，查到同券 B、C，则为后续整组换码准备 A、B、C 的信息
     * 此处查询市场；是否符合目标池允许的市场，在第5步校验
     * Wind 换码和 CRMW 凭证只查询选中的代码
     *
     * 执行顺序：
     * 1. 先加入所选正式代码，允许同券多市场换码时追加关联市场的代码
     * 2. 逐个读取正式证券的主档，确认资料和品种满足转换条件
     * 3. 确定每个正式代码唯一的市场并保存本次换码需要的资料
     *
     * @param plan 存放查出的证券信息和市场；singleCode 决定要不要查其他市场代码
     * @param selectedCode 临时转正选中的正式码，或 Wind 事件指定的新码
     * @return 本次实际处理的目标代码列表，首项为 selectedCode
     */
    private List<String> loadFormalGroup(ConversionPlan plan, String selectedCode) {
        Set<String> codes = new LinkedHashSet<>();
        codes.add(selectedCode);
        if (!plan.singleCode && !plan.crmwCredential) {
            for (SecurityMarketDto related : securityMarketService.queryRelatedMarketCodes(selectedCode)) {
                codes.add(related.getWindCode());
            }
        }
        for (String code : codes) {
            SecurityInfoBo member = securityPoolAdjustMapper.querySecurityBoByCode(code);
            if (member == null || member.getSecurityType() == null || member.getSecurityType().trim().isEmpty()
                    || member.getSecuritySource() == null
                    || "temporary".equals(member.getSecuritySource())
                    || (!plan.singleCode && "D".equals(member.getSecurityStatus()))
                    || (!plan.crmwCredential && "crmw".equals(member.getSecurityType()))
                    || "company".equals(member.getSecurityType())) {
                throw new BizException("正式关联证券不存在或不可用，securityCode=" + code);
            }
            plan.members.add(member);
            plan.markets.put(code, securityMarketService.queryMarketCode(code));
        }
        return new ArrayList<>(codes);
    }

    /**
     * 校验正式代码组的在池数据：每个相关池内必须整组在池或整组不在池，同码不能重复在池
     * 相关池包括临时代码已在池/申请涉及的池，以及与这些池直接存在关系的池
     * 保存正式代码组已完整在池的池 ID，供后续避免重复入池；无关池数据不参与本项校验
     * CRMW 仅核对当前凭证下的标的组，其他凭证的记录不参与本组去重
     *
     * 执行顺序：
     * 1. 查询正式分组CRMW投资池状态列表
     * 2. 查询正式分组投资池状态列表
     * 3. 互斥配套调出也要检查其自身的池关系，提前加载这些池的直接关系池状态
     *
     * @param plan 存放查出的证券信息和市场；singleCode 决定要不要查其他市场代码
     * @param codes 已查询的 ABS 关联主体及本次自选代码
     * @param targetPoolIds 目标投资池ID 列表
     * @param relations 当前投资池关系配置
     */
    private void readExistingGroupState(ConversionPlan plan, List<String> codes, List<Long> targetPoolIds,
                                        List<PoolRelationBo> relations) {
        Set<Long> relevantPools = new HashSet<>(targetPoolIds);
        List<IpPoolStatusBo> formalStates = plan.crmw
                ? tempSecurityCodeMapper.queryFormalGroupCrmwPoolStatusList(codes, plan.crmwScode, plan.crmwStype)
                : tempSecurityCodeMapper.queryFormalGroupPoolStatusList(codes);
        Set<Long> formalPoolIds = new HashSet<>();
        for (IpPoolStatusBo state : formalStates) {
            formalPoolIds.add(state.getTargetPoolId());
        }
        // 互斥配套调出也要检查其自身的池关系，提前加载这些池的直接关系池状态
        Set<Long> adjustmentPools = new HashSet<>(targetPoolIds);
        for (PoolRelationBo relation : relations) {
            if (targetPoolIds.contains(relation.getPoolId())
                    && RelationType.IN_MUTEX.getCode().equals(relation.getRelationType())
                    && formalPoolIds.contains(relation.getRelationPoolId())) {
                adjustmentPools.add(relation.getRelationPoolId());
            }
        }
        for (PoolRelationBo relation : relations) {
            if (adjustmentPools.contains(relation.getPoolId())) {
                relevantPools.add(relation.getRelationPoolId());
            }
            if (adjustmentPools.contains(relation.getRelationPoolId())) {
                relevantPools.add(relation.getPoolId());
            }
        }
        Map<Long, Set<String>> codesByPool = new HashMap<>();
        for (IpPoolStatusBo state : formalStates) {
            if (!relevantPools.contains(state.getTargetPoolId())) {
                continue;
            }
            if (!codesByPool.computeIfAbsent(state.getTargetPoolId(), key -> new HashSet<>())
                    .add(state.getSecurityCode())) {
                throw new BizException("正式代码重复在池，securityCode=" + state.getSecurityCode()
                        + "，投资池：" + state.getTargetPoolName());
            }
            plan.existingStates.computeIfAbsent(state.getTargetPoolId(), key -> new ArrayList<>()).add(state);
        }
        for (Map.Entry<Long, Set<String>> entry : codesByPool.entrySet()) {
            if (entry.getValue().size() != codes.size()) {
                throw new BizException("同券市场代码未整组在池，投资池："
                        + plan.existingStates.get(entry.getKey()).get(0).getTargetPoolName());
            }
            plan.existingPools.add(entry.getKey());
        }
    }

    /**
     * 校验正式代码组是否已有信用债流程中申请（00/11），范围为信用债大库及各级库
     *
     * 执行顺序：
     * 1. 查询正式分组在途日志列表
     *
     * @param codes 已查询的 ABS 关联主体及本次自选代码
     */
    private void validateCreditBondPending(List<String> codes) {
        List<IpAdjustLogBo> conflicts = tempSecurityCodeMapper.queryFormalGroupPendingLogList(codes);
        if (!conflicts.isEmpty()) {
            IpAdjustLogBo conflict = conflicts.get(0);
            throw new BizException("正式代码在信用债大库存在流程中数据，securityCode=" + conflict.getSecurityCode()
                    + "，投资池：" + conflict.getTargetPoolName() + "，logId=" + conflict.getId());
        }
    }

    /**
     * 校验原业务能否换码：当前在池记录不能重复，原申请批次、方向和在池状态必须有效
     * 正式代码组实际新增入池时校验市场；按转正后及原申请批次执行后的池集合校验池关系
     * 保留原申请 ID，供后续换码及补其他市场关联申请使用
     *
     * 执行顺序：
     * 1. 已在池：检查T是否重复在池；正式组需要进入时检查市场和池关系，已完整在池则跳过入池校验
     * 2. 已在池转换：正式组新进入目标池时，安排其原互斥池整组即时调出
     * 3. 流程中：检查批次、方向和重复申请；调入时应未在池，调出时应已在池，并检查调入市场
     * 4. 池关系：模拟每个原批次调入、调出后的池集合，检查来源、限制和互斥关系
     *
     * @param plan 存放查出的证券信息和市场；singleCode 决定要不要查其他市场代码
     * @param pools 按ID索引的投资池
     * @param relations 当前投资池关系配置
     */
    private void validateConversionPlan(ConversionPlan plan, Map<Long, InvestmentPoolBo> pools,
                                        List<PoolRelationBo> relations) {
        Set<Long> afterConversion = new HashSet<>(plan.existingPools);
        Set<Long> tempPools = new HashSet<>();
        // 1. 已在池：检查T是否重复在池；正式组需要进入时检查市场和池关系，已完整在池则跳过入池校验
        for (IpPoolStatusBo active : plan.active) {
            Long poolId = active.getTargetPoolId();
            if (!tempPools.add(poolId)) {
                throw new BizException("临时代码重复在池，投资池：" + active.getTargetPoolName());
            }
            afterConversion.add(poolId);
            // 校验目标池存在；正式代码组需要新进入该池时，再逐码校验市场
            validateMarket(plan, pools.get(poolId), !plan.existingPools.contains(poolId));
        }
        Set<Long> newActivePools = new HashSet<>(tempPools);
        newActivePools.removeAll(plan.existingPools);
        // 已在池转换：正式组新进入目标池时，安排其原互斥池整组即时调出
        Set<Long> activeMutexPools = findMutexOutPools(newActivePools, afterConversion, relations);
        Set<Long> activeSourceContext = new HashSet<>(afterConversion);
        for (Long poolId : activeMutexPools) {
            if (tempPools.contains(poolId)) {
                throw new BizException("临时代码同时在互斥目标池中，存在池关系冲突，投资池：" + pools.get(poolId).getPoolName());
            }
            // 配套调出池也必须存在且类型匹配，不重新校验调入市场
            validateMutexPool(plan, pools, poolId);
            plan.activeMutexOut.addAll(plan.existingStates.get(poolId));
        }
        afterConversion.removeAll(activeMutexPools);
        for (Long poolId : tempPools) {
            if (!plan.existingPools.contains(poolId)) {
                // 检查正式代码组新进入该池后，是否满足来源池要求及限制、互斥关系
                validateRelations(poolId, true, afterConversion, activeSourceContext, relations, pools);
            }
        }
        for (Long poolId : activeMutexPools) {
            // 即时互斥调出仍检查调出限制，不能绕过目标池的关系配置
            validateRelations(poolId, false, afterConversion, afterConversion, relations, pools);
        }
        Map<String, Set<Long>> pendingIn = new LinkedHashMap<>();
        Map<String, Set<Long>> pendingOut = new LinkedHashMap<>();
        Set<String> pendingKeys = new HashSet<>();
        // 流程中：检查批次、方向和重复申请；调入时应未在池，调出时应已在池，并检查调入市场
        for (IpAdjustLogBo pending : plan.pending) {
            if (pending.getAdjustBatchNo() == null || pending.getAdjustBatchNo().trim().isEmpty()) {
                throw new BizException("在途申请缺少审批批次，logId=" + pending.getId());
            }
            Long poolId = pending.getTargetPoolId();
            boolean inbound = AdjustMode.IN.getCode().equals(pending.getAdjustMode());
            if (!inbound && !AdjustMode.OUT.getCode().equals(pending.getAdjustMode())) {
                throw new BizException("在途申请调整方向不合法，logId=" + pending.getId());
            }
            if (!pendingKeys.add(poolId + "_" + pending.getAdjustMode())
                    || inbound == afterConversion.contains(poolId)) {
                throw new BizException("临时代码的流程中申请与转正后的证券池状态冲突，投资池：" + pending.getTargetPoolName());
            }
            // 仅校验调入方向市场，不检查容量、启停、锁定、报告、评级或冻结期
            validateMarket(plan, pools.get(poolId), inbound);
            (inbound ? pendingIn : pendingOut)
                    .computeIfAbsent(pending.getAdjustBatchNo(), key -> new HashSet<>()).add(poolId);
        }
        Set<String> batches = new LinkedHashSet<>(pendingIn.keySet());
        batches.addAll(pendingOut.keySet());
        // 池关系：模拟每个原批次调入、调出后的池集合，检查来源、限制和互斥关系
        for (String batch : batches) {
            Set<Long> finalPools = new HashSet<>(afterConversion);
            Set<Long> inPools = pendingIn.getOrDefault(batch, Collections.emptySet());
            Set<Long> outPools = new HashSet<>(pendingOut.getOrDefault(batch, Collections.emptySet()));
            // 流程中调入：补充正式组原互斥池的调出项，与原调入申请共用审批批次
            for (Long poolId : findMutexOutPools(inPools, afterConversion, relations)) {
                if (outPools.add(poolId)) {
                    if (pendingKeys.contains(poolId + "_" + AdjustMode.OUT.getCode())) {
                        // 提示使用当前池名称，复用已加载配置，缺失时仅查询该池
                        throw new BizException("互斥池已有其他批次的流程中调出申请，投资池：" + queryConversionPoolName(pools, poolId));
                    }
                    // 加载互斥池配置，并从本批调入申请保留发起人、状态和审批信息
                    validateMutexPool(plan, pools, poolId);
                    for (IpAdjustLogBo original : plan.pending) {
                        // 仅为本批调入申请确实配置的互斥池补充调出记录
                        if (batch.equals(original.getAdjustBatchNo()) && inPools.contains(original.getTargetPoolId())
                                && AdjustMode.IN.getCode().equals(original.getAdjustMode())
                                // 判断某个调入申请是否是本条互斥配套调出的来源
                                && hasInMutexRelation(original.getTargetPoolId(), poolId, relations)) {
                            IpAdjustLogBo out = new IpAdjustLogBo();
                            BeanUtils.copyProperties(original, out);
                            out.setTargetPoolId(poolId);
                            out.setTargetPoolName(pools.get(poolId).getPoolName());
                            out.setPoolType(pools.get(poolId).getPoolType());
                            out.setAdjustMode(AdjustMode.OUT.getCode());
                            out.setAdjustType(ADJUST_TYPE_MUTEX);
                            out.setAdjustReason(ScheduledAdjustLogHelper.appendDetails(original.getAdjustReason(),
                                    "调入池：" + pools.get(original.getTargetPoolId()).getPoolName(),
                                    "互斥配套调出池：" + pools.get(poolId).getPoolName()));
                            plan.pendingMutexOut.add(out);
                            pendingKeys.add(poolId + "_" + AdjustMode.OUT.getCode());
                            break;
                        }
                    }
                }
            }
            finalPools.addAll(inPools);
            Set<Long> sourceContext = new HashSet<>(finalPools);
            finalPools.removeAll(outPools);
            for (Long poolId : inPools) {
                // 同批配套调出完成后不得留下限制或互斥双池
                validateRelations(poolId, true, finalPools, sourceContext, relations, pools);
            }
            for (Long poolId : outPools) {
                // 原调出申请仍受池关系约束，但不重新检查冻结期
                validateRelations(poolId, false, finalPools, sourceContext, relations, pools);
            }
        }
    }

    /**
     * 查出目标池主动配置的调入互斥池，仅对已有在池记录安排配套调出，不反向推断关系
     *
     * 执行顺序：
     * 1. 只检查本批拟调入池主动配置的调入互斥关系
     * 2. 关联池已经有生效的在池记录时才加入配套调出集合
     *
     * @param inboundPools 入池投资池集合
     * @param currentPools 当前投资池集合
     * @param relations 当前投资池关系配置
     * @return 互斥调出投资池集合
     */
    private Set<Long> findMutexOutPools(Set<Long> inboundPools, Set<Long> currentPools,
                                        List<PoolRelationBo> relations) {
        Set<Long> result = new LinkedHashSet<>();
        for (PoolRelationBo relation : relations) {
            if (inboundPools.contains(relation.getPoolId()) && currentPools.contains(relation.getRelationPoolId())
                    && RelationType.IN_MUTEX.getCode().equals(relation.getRelationType())) {
                result.add(relation.getRelationPoolId());
            }
        }
        return result;
    }

    /**
     * 判断某个调入申请是否是本条互斥配套调出的来源
     *
     * 执行顺序：
     * 1. 遍历关系配置，池方向与传入调入池和调出池一致且类型为调入互斥时返回 true
     *
     * @param inboundPool 入池投资池
     * @param outboundPool 出池投资池
     * @param relations 当前投资池关系配置
     * @return true=存在对应的调入互斥关系，该申请是配套调出的来源，false=不存在对应关系
     */
    private boolean hasInMutexRelation(Long inboundPool, Long outboundPool, List<PoolRelationBo> relations) {
        for (PoolRelationBo relation : relations) {
            if (inboundPool.equals(relation.getPoolId()) && outboundPool.equals(relation.getRelationPoolId())
                    && RelationType.IN_MUTEX.getCode().equals(relation.getRelationType())) {
                return true;
            }
        }
        return false;
    }

    /**
     * 校验新增配套调出池存在且属于当前链路，配置仅加载一次
     *
     * 执行顺序：
     * 1. 缓存中没有互斥池配置时按 ID 加载
     * 2. 配套调出校验池是否存在及类型是否适用
     *
     * @param plan 存放查出的证券信息和市场；singleCode 决定要不要查其他市场代码
     * @param pools 按ID索引的投资池
     * @param poolId 目标投资池 ID
     */
    private void validateMutexPool(ConversionPlan plan, Map<Long, InvestmentPoolBo> pools, Long poolId) {
        // 1. 缓存中没有互斥池配置时按 ID 加载
        if (!pools.containsKey(poolId)) {
            for (InvestmentPoolBo pool : tempSecurityCodeMapper.queryConversionPoolList(Collections.singletonList(poolId))) {
                pools.put(pool.getId(), pool);
            }
        }
        // 2. 配套调出校验池是否存在及类型是否适用
        validateMarket(plan, pools.get(poolId), false);
    }

    /**
     * 提示使用投资池自身名称，复用已有配置；仅在相关池尚未加载时补查，不拼接层级全名
     *
     * 执行顺序：
     * 1. 缓存中没有关联池配置时按 ID 加载
     * 2. 池存在时返回池名称，找不到时提示配置不存在
     *
     * @param pools 按ID索引的投资池
     * @param poolId 目标投资池 ID
     * @return 换码投资池名称
     */
    private String queryConversionPoolName(Map<Long, InvestmentPoolBo> pools, Long poolId) {
        // 1. 缓存中没有关联池配置时按 ID 加载
        if (!pools.containsKey(poolId)) {
            for (InvestmentPoolBo pool : tempSecurityCodeMapper.queryConversionPoolList(Collections.singletonList(poolId))) {
                pools.put(pool.getId(), pool);
            }
        }
        // 2. 池存在时返回池名称，找不到时提示配置不存在
        InvestmentPoolBo pool = pools.get(poolId);
        if (pool == null) {
            throw new BizException("关联投资池不存在，无法获取投资池名称");
        }
        return pool.getPoolName();
    }

    /**
     * 校验目标池存在且组合使用 CRMW 池；实际新增入池时，逐码检查市场是否符合目标池配置
     *
     * 执行顺序：
     * 1. 目标投资池不存在时终止处理
     *
     * @param plan 存放查出的证券信息和市场；singleCode 决定要不要查其他市场代码
     * @param pool 目标投资池
     * @param inbound 是否为调入
     */
    private void validateMarket(ConversionPlan plan, InvestmentPoolBo pool, boolean inbound) {
        if (pool == null) {
            throw new BizException("目标投资池不存在");
        }
        if (plan.crmw && !"crmw".equals(pool.getPoolType())) {
            throw new BizException("目标投资池类型不符，投资池：" + pool.getPoolName());
        }
        if (inbound) {
            for (SecurityInfoBo member : plan.members) {
                if (!MarketCodeMatchUtil.matchesPoolMarkets(pool.getMarketCodes(), plan.markets.get(member.getWindCode()))) {
                    throw new BizException("正式代码市场不符合目标池，securityCode=" + member.getWindCode()
                            + "，投资池：" + pool.getPoolName());
                }
            }
        }
    }

    /**
     * 校验调入/调出后的池关系是否满足来源池要求，以及限制、互斥关系
     *
     * 执行顺序：
     * 1. 读取目标池配置的来源池及对应方向的限制和互斥关系
     * 2. 拟变更后的池状态命中限制或互斥关系时，按池名称提示具体冲突
     * 3. 调入需要来源池时，检查来源范围与要求的来源池是否有交集
     *
     * @param poolId 目标投资池 ID
     * @param inbound 是否为调入
     * @param finalPools ID集合
     * @param sourceContext 来源上下文集合
     * @param relations 当前投资池关系配置
     * @param pools 按ID索引的投资池
     */
    private void validateRelations(Long poolId, boolean inbound, Set<Long> finalPools,
                                    Set<Long> sourceContext, List<PoolRelationBo> relations,
                                    Map<Long, InvestmentPoolBo> pools) {
        Set<Long> sourcePools = new HashSet<>();
        for (PoolRelationBo relation : relations) {
            if (poolId.equals(relation.getPoolId())) {
                String type = relation.getRelationType();
                if (inbound && RelationType.SOURCE.getCode().equals(type)) {
                    sourcePools.add(relation.getRelationPoolId());
                }
                boolean blocked = inbound
                        ? RelationType.IN_RESTRICT.getCode().equals(type) || RelationType.IN_MUTEX.getCode().equals(type)
                        : RelationType.OUT_RESTRICT.getCode().equals(type) || RelationType.OUT_MUTEX.getCode().equals(type);
                if (blocked && finalPools.contains(relation.getRelationPoolId())) {
                    // 冲突双方均展示投资池名称，不将内部池 ID 暴露到业务提示
                    throw new BizException("正式代码整组转换存在池关系冲突，投资池：" + queryConversionPoolName(pools, poolId)
                            // 提示使用投资池自身名称，复用已有配置
                            + "，关联投资池：" + queryConversionPoolName(pools, relation.getRelationPoolId()));
                }
            }
        }
        if (!sourcePools.isEmpty() && Collections.disjoint(sourcePools, sourceContext)) {
            // 目标池配置已加载，直接读取名称用于提示
            throw new BizException("正式代码整组转换不满足来源池，投资池：" + queryConversionPoolName(pools, poolId));
        }
    }

    /**
     * 执行整组转换：先处理当前状态，再迁移原流程中申请；由调用方事务保证原子性
     * 情况①无普通池业务时两个阶段均为空；情况⑤同时执行两个阶段，不能提前审批调出
     *
     * 执行顺序：
     * 1. 迁移在池记录，正式代码组已完整在池时只清理临时代码
     * 2. 替换在途日志中的证券代码并补齐关联记录，沿用原批次和审批
     *
     * @param plan 前面已经检查过的普通池和 CRMW 记录
     * @param mapping 本次旧新代码映射、操作来源及更新时间
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void convertOrdinaryPoolBusinessData(ConversionPlan plan, TempSecurityCodeBo mapping) {
        // 在池换码会同时记录调库日志、快照和替换审计
        // 对应情况③/④/⑤/⑥；正式代码组已完整在池时，仅临时代码出库，避免重复入库
        // 1. 迁移在池记录，正式代码组已完整在池时只清理临时代码
        convertActiveStates(plan, mapping);
        // 处理流程中的申请：临时代码替换成正式代码，联动调整同券不同市场的其他代码
        // 对应情况②/⑤；原调库日志换码、补关联日志和快照、记录替换审计，沿用原批次与审批
        // 2. 替换在途日志中的证券代码并补齐关联记录，沿用原批次和审批
        convertPendingLogs(plan, mapping);
    }

    /**
     * 检查 CRMW 凭证换码冲突，并准备临时标的的转换数据
     * 每个凭证分开检查和处理，避免把不同凭证下的记录混在一起
     *
     * 执行顺序：
     * 1. 凭证转正时检查正式组合是否与原审批冲突
     * 2. 查询临时标的已在池和流程中的记录，凭证不能作为组合标的
     * 3. 复用普通池已查出的正式代码组，尚未查到时在这里查询
     * 4. 按凭证分组，避免同一标的在不同凭证下相互去重或覆盖申请
     * 5. 每个凭证分别检查整组在池、流程中冲突、市场和池关系
     *
     * @param mapping 新旧证券代码及本次操作信息
     * @param plan 前面查出的数据，这里继续放入各 CRMW 凭证的记录和检查结果
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void prepareCrmwConversion(TempSecurityCodeBo mapping, ConversionPlan plan) {
        // 1. 检查正式组合是否与原审批冲突
        if (plan.crmwCredential && !plan.singleCode) {
            IpAdjustLogBo conflict = tempSecurityCodeMapper.queryCrmwCredentialConflict(mapping);
            if (conflict != null) {
                throw new BizException("正式CRMW凭证下已有同一标的的在池记录或在途申请，凭证代码："
                        + mapping.getSecurityCode() + "，标的代码：" + conflict.getSecurityCode()
                        + "，投资池：" + conflict.getTargetPoolName());
            }
        }
        // 2. 查询临时标的的在池记录和在途申请，凭证不能作为组合标的
        List<IpPoolStatusBo> active = tempSecurityCodeMapper.queryActiveCrmwPoolStatusList(mapping);
        List<IpAdjustLogBo> pending = tempSecurityCodeMapper.queryCrmwPendingLogList(mapping);
        if (active.isEmpty() && pending.isEmpty()) {
            return;
        }
        if (plan.crmwCredential) {
            throw new BizException("CRMW凭证不能作为组合标的，证券代码：" + mapping.getTempSecurityCode());
        }
        // 3. 复用普通池已查出的正式代码组，尚未查到时在这里查询
        List<String> codes = new ArrayList<>();
        if (plan.members.isEmpty()) {
            // 查询并检查正式标的主数据，保存每个代码的市场
            codes = loadFormalGroup(plan, mapping.getSecurityCode());
        } else {
            for (SecurityInfoBo member : plan.members) {
                codes.add(member.getWindCode());
            }
        }
        // 4. 按凭证分组，避免同一标的在不同凭证下相互去重或覆盖申请
        for (IpPoolStatusBo state : active) {
            // 当前凭证单独放一份数据，记下旧标的在哪些池里
            crmwPlanForCredential(plan, state.getCrmwScode(), state.getCrmwStype()).active.add(state);
        }
        for (IpAdjustLogBo log : pending) {
            // 为当前凭证保存原流程中申请，不创建新审批
            crmwPlanForCredential(plan, log.getCrmwScode(), log.getCrmwStype()).pending.add(log);
        }
        List<PoolRelationBo> relations = securityPoolAdjustMapper.queryAllPoolRelationList();
        // 5. 每个凭证分别检查整组在池、流程中冲突、市场和池关系
        for (ConversionPlan group : plan.crmwPlans.values()) {
            Set<Long> poolIds = new LinkedHashSet<>();
            for (IpPoolStatusBo state : group.active) {
                poolIds.add(state.getTargetPoolId());
            }
            for (IpAdjustLogBo log : group.pending) {
                poolIds.add(log.getTargetPoolId());
            }
            Map<Long, InvestmentPoolBo> pools = new HashMap<>();
            for (InvestmentPoolBo pool : tempSecurityCodeMapper.queryConversionPoolList(new ArrayList<>(poolIds))) {
                pools.put(pool.getId(), pool);
            }
            // 同一凭证下正式标的必须整组在池或整组不在池，其他凭证的记录不参与
            readExistingGroupState(group, codes, new ArrayList<>(poolIds), relations);
            // 复用普通池的状态、互斥配套调出、调入市场和池关系校验，使用 CRMW 专属快照表
            validateConversionPlan(group, pools, relations);
            for (IpPoolStatusBo state : group.activeMutexOut) {
                poolIds.add(state.getTargetPoolId());
            }
            for (IpAdjustLogBo out : group.pendingMutexOut) {
                poolIds.add(out.getTargetPoolId());
            }
            for (IpAdjustLogBo conflict : tempSecurityCodeMapper.queryFormalGroupCrmwPendingLogList(
                    codes, group.crmwScode, group.crmwStype)) {
                if (poolIds.contains(conflict.getTargetPoolId())) {
                    throw new BizException("正式代码在CRMW库存在流程中数据，crmwScode=" + group.crmwScode
                            + "，securityCode=" + conflict.getSecurityCode() + "，投资池：" + conflict.getTargetPoolName());
                }
            }
        }
    }

    /**
     * 同一个 CRMW 凭证用一份数据，放入要换的新代码和本次批次号
     *
     * 执行顺序：
     * 1. 验证凭证代码和类型，以两者组合查找计划
     * 2. 首次遇到该凭证时建立独立计划并带入换码所需的证券组和批次信息
     *
     * @param plan 存放查出的证券信息和市场；singleCode 决定要不要查其他市场代码
     * @param code 证券代码
     * @param type 类型
     * @return 换码计划
     */
    private ConversionPlan crmwPlanForCredential(ConversionPlan plan, String code, String type) {
        if (code == null || code.trim().isEmpty() || !"crmw".equals(type)) {
            throw new BizException("CRMW凭证信息不完整，crmwScode=" + code + "，crmwStype=" + type);
        }
        String key = code + "|" + type;
        ConversionPlan group = plan.crmwPlans.get(key);
        if (group == null) {
            group = new ConversionPlan();
            group.crmw = true;
            group.singleCode = plan.singleCode;
            group.taskLabel = plan.taskLabel;
            group.adjusterId = plan.adjusterId;
            group.adjusterName = plan.adjusterName;
            group.crmwScode = code;
            group.crmwStype = type;
            group.active = new ArrayList<>();
            group.pending = new ArrayList<>();
            group.members.addAll(plan.members);
            group.markets.putAll(plan.markets);
            group.batchNo = plan.batchNo;
            plan.crmwPlans.put(key, group);
        }
        return group;
    }

    /**
     * 1 处理已在池的记录：临时代码出库、正式代码组入库，已完整在池时仅清理临时代码
     * 新代码已经全部在池时，只调出旧代码；普通池写 ip_pool_status，CRMW 写 ip_pool_status_crmw
     *
     * 执行顺序：
     * 1. 先执行正式代码组的互斥配套调出，再执行临时码出库和正式码入库，同一事务提交
     * 2. 逐项追加明细
     * 3. 提交调库申请（五阶段流程）
     *
     * @param plan 这次要处理的普通池记录，或某个 CRMW 凭证下的记录
     * @param mapping 旧新代码映射、操作来源及更新时间
     */
    private void convertActiveStates(ConversionPlan plan, TempSecurityCodeBo mapping) {
        // 1. 先执行正式代码组的互斥配套调出，再执行临时码出库和正式码入库，同一事务提交
        convertActiveMutexOut(plan, mapping);
        boolean preserveAbsSelection = plan.members.stream().anyMatch(CreditBondSpecialInboundRule::isAbs)
                && (plan.singleCode || "abs".equals(mapping.getTempSecurityType()));
        Set<String> syncedAbsMasters = new HashSet<>();
        for (IpPoolStatusBo active : plan.active) {
            IpAdjustLogBo out = new IpAdjustLogBo();
            BeanUtils.copyProperties(active, out);
            out.setId(null);
            out.setAdjustLogId(null);
            out.setAdjustMode(AdjustMode.OUT.getCode());
            out.setAdjustType(plan.singleCode ? AdjustType.WIND_CODE_CHANGE_OUT.getCode() : ADJUST_TYPE_TEMP_OUT);
            out.setAdjusterId(plan.adjusterId);
            out.setAdjusterName(plan.adjusterName);
            out.setAdjustBatchNo(plan.batchNo);
            out.setFlowId(null);
            out.setFlowKey(null);
            out.setFlowType(null);
            out.setSubmitTime(mapping.getUpdateTime());
            out.setAuditTime(new Date());
            out.setEntryTime(out.getAuditTime());
            out.setAdjustReason(ScheduledAdjustLogHelper.appendDetails(
                    plan.labelReason(plan.singleCode ? AdjustType.WIND_CODE_CHANGE_OUT.getCode() : REASON_TEMP_OUT),
                    (plan.singleCode ? "旧代码：" : "临时代码：") + mapping.getTempSecurityCode(),
                    (plan.singleCode ? "新代码：" : "正式代码：") + mapping.getSecurityCode()));
            out.setAdjustAdvice(TempOprtSource.JOB.getCode().equals(mapping.getOprtSource()) ? null : out.getAdjustReason());
            if (securityPoolAdjustMapper.addAdjustLog(out) != 1) {
                throw new BizException("临时代码调出日志写入失败，投资池：" + active.getTargetPoolName());
            }
            int deleted = plan.crmw
                    ? tempSecurityCodeMapper.deleteCrmwPoolStatusSoftById(active.getId(), mapping.getUpdateTime())
                    : tempSecurityCodeMapper.deleteOrdinaryPoolStatusForConversion(active.getId(), mapping.getUpdateTime());
            if (deleted != 1) {
                throw new BizException("临时代码在池状态已变化，投资池：" + active.getTargetPoolName());
            }
            // CRMW 旧码组合退出后，同标的同池无剩余有效组合时同步软删主表记录
            if (plan.crmw
                    && crmwPoolAdjustMapper.queryCrmwComboCountBySecurityAndPool(
                    active.getSecurityCode(), active.getTargetPoolId()) == 0) {
                crmwPoolAdjustMapper.deleteMainPoolStatusSoft(active.getSecurityCode(), active.getTargetPoolId());
            }
            // 保存旧码在池状态失效的替换日志
            addAudit(mapping, plan.crmw ? "ip_pool_status_crmw" : "ip_pool_status", active.getId());
            if (plan.existingPools.contains(active.getTargetPoolId())) {
                continue;
            }
            // 按原在池入库快照读取临时 ABS 已确认主体，供同券各正式 ABS 快照和主档同步使用
            SecurityInfoDetailDto selection = preserveAbsSelection
                    ? queryAbsSelection(active.getAdjustLogId(), active.getSecurityCode(), plan.crmw) : null;
            for (SecurityInfoBo member : plan.members) {
                IpAdjustLogBo in = new IpAdjustLogBo();
                BeanUtils.copyProperties(active, in);
                in.setId(null);
                in.setAdjustLogId(null);
                in.setSecurityCode(member.getWindCode());
                in.setSecurityShortName(member.getShortName());
                in.setSecurityType(member.getSecurityType());
                in.setAdjustMode(AdjustMode.IN.getCode());
                if (!mapping.getSecurityCode().equals(member.getWindCode())) {
                    // 复用普通证券调库的关联记录构建
                    in = RelatedMarketAdjustHelper.buildRelatedLog(in, member.getWindCode(), member.getShortName(), member.getSecurityType());
                }
                in.setAdjustBatchNo(plan.batchNo);
                in.setAdjusterId(plan.adjusterId);
                in.setAdjusterName(plan.adjusterName);
                in.setFlowId(null);
                in.setFlowKey(null);
                in.setFlowType(null);
                in.setSubmitTime(mapping.getUpdateTime());
                in.setAuditStatus(AuditStatus.APPROVED.getCode());
                in.setAuditTime(new Date());
                in.setEntryTime(in.getAuditTime());
                in.setAdjustReason(ScheduledAdjustLogHelper.appendDetails(plan.labelReason(active.getAdjustReason() == null
                        ? REASON_FORMAL_IN : active.getAdjustReason()), "代码替换：" + mapping.getTempSecurityCode()
                        + "→" + mapping.getSecurityCode(), "本条正式代码：" + member.getWindCode()));
                in.setAdjustAdvice(TempOprtSource.JOB.getCode().equals(mapping.getOprtSource()) ? null : in.getAdjustReason());
                if (securityPoolAdjustMapper.addAdjustLog(in) != 1) {
                    throw new BizException("正式代码调入日志写入失败，securityCode=" + member.getWindCode());
                }
                in.setAdjustLogId(in.getId());
                int entered = plan.crmw ? crmwPoolAdjustMapper.addPoolStatus(in) : securityPoolAdjustMapper.addPoolStatus(in);
                if (entered != 1) {
                    throw new BizException("正式代码入池失败，securityCode=" + member.getWindCode());
                }
                // CRMW 正式码入池后，主表尚无有效记录时新增主记录，已有则保留首次凭证
                if (plan.crmw
                        && !crmwPoolAdjustMapper.queryMainPoolStatusExists(in.getSecurityCode(), in.getTargetPoolId())) {
                    if (crmwPoolAdjustMapper.addMainPoolStatus(in) != 1) {
                        throw new BizException("正式代码主池状态写入失败，securityCode=" + member.getWindCode());
                    }
                }
                // 正式主档提供证券字段，原 ABS 入池快照提供已确认主体及权益人展示名
                SecurityInfoBo snapshotSecurity = selection != null && CreditBondSpecialInboundRule.isAbs(member)
                        // Wind 换码新主档已复制当前主体与最新评级，仅补齐权益人展示名；主档无主体时一并补齐五字段
                        ? copyAbsSelection(member, selection, plan.singleCode) : member;
                if (plan.crmw) {
                    // 同一凭证下逐市场保存 CRMW 标的证券快照
                    saveCrmwSnapshot(in, snapshotSecurity, mapping);
                } else {
                    // 普通池新日志独立保存证券快照
                    saveSnapshot(in, snapshotSecurity, mapping);
                }
                if (selection != null && CreditBondSpecialInboundRule.isAbs(member)
                        && (!plan.singleCode || !StringUtils.hasText(member.getIssuerCode()))
                        && syncedAbsMasters.add(member.getWindCode())) {
                    // 已入池转正不再走审批通过流程，直接将已确认主体五字段回写正式 ABS 主档
                    if (tempSecurityCodeMapper.editFormalAbsIdentity(snapshotSecurity, mapping.getUpdateTime()) != 1) {
                        throw new BizException("ABS[" + member.getWindCode() + "]转正同步主档主体身份失败");
                    }
                }
                // 替换日志写这条实际使用的新代码
                addMemberAudit(mapping, member, "ip_adjust_log", in.getId());
            }
        }
    }

    /**
     * 2 处理流程中的申请：临时代码替换成正式代码，联动调整同券其他市场代码，沿用原审批
     * 临时转正需要时补充同券其他市场申请；Wind 换码只更新本次指定代码
     *
     * 执行顺序：
     * 1. 逐项查询原申请已选的 ABS 主体和权益人名称
     * 2. 追加明细
     * 3. 补本次转正新增的互斥配套调出，原互斥池在池记录继续保留到审批通过
     *
     * @param plan 这次要改的待审批申请，以及新代码的证券信息
     * @param mapping 旧新代码映射、操作来源及更新时间
     */
    private void convertPendingLogs(ConversionPlan plan, TempSecurityCodeBo mapping) {
        boolean preserveAbsSelection = plan.members.stream().anyMatch(CreditBondSpecialInboundRule::isAbs)
                && (plan.singleCode || "abs".equals(mapping.getTempSecurityType()));
        for (IpAdjustLogBo original : plan.pending) {
            // 按旧代码取本笔申请的主体，供同券各正式 ABS 快照使用
            SecurityInfoDetailDto selection = preserveAbsSelection
                    ? queryAbsSelection(original.getId(), original.getSecurityCode(), plan.crmw) : null;
            for (SecurityInfoBo member : plan.members) {
                boolean selected = mapping.getSecurityCode().equals(member.getWindCode());
                IpAdjustLogBo log = new IpAdjustLogBo();
                BeanUtils.copyProperties(original, log);
                if (!selected) {
                    // 关联项共享原申请批次与流程，不创建独立审批步骤
                    log = RelatedMarketAdjustHelper.buildRelatedLog(original, member.getWindCode(), member.getShortName(), member.getSecurityType());
                    if (TempOprtSource.JOB.getCode().equals(mapping.getOprtSource())) {
                        log.setAdjustAdvice(null);
                    }
                }
                log.setSecurityCode(member.getWindCode());
                log.setSecurityShortName(member.getShortName());
                log.setSecurityType(member.getSecurityType());
                log.setUpdtTime(mapping.getUpdateTime());
                log.setAdjustReason(ScheduledAdjustLogHelper.appendDetails(
                        selected ? original.getAdjustReason() : plan.labelReason(original.getAdjustReason()),
                        "代码替换：" + mapping.getTempSecurityCode() + "→" + mapping.getSecurityCode(),
                        "本条正式代码：" + member.getWindCode()));
                int written = selected ? tempSecurityCodeMapper.editConversionPendingLog(log, mapping.getTempSecurityCode())
                        : securityPoolAdjustMapper.addAdjustLog(log);
                if (written != 1) {
                    throw new BizException("在途调库转换失败，securityCode=" + member.getWindCode());
                }
                // 正式主档提供证券字段，原 ABS 申请提供已选主体
                SecurityInfoBo snapshotSecurity = selection != null && CreditBondSpecialInboundRule.isAbs(member)
                        // 在正式主档的副本上保留原申请已选主体
                        ? copyAbsSelection(member, selection, false) : member;
                if (plan.crmw) {
                    // 保存正式标的的 CRMW 快照
                    saveCrmwSnapshot(log, snapshotSecurity, mapping);
                } else {
                    // 保存正式证券的普通快照
                    saveSnapshot(log, snapshotSecurity, mapping);
                }
                // 每个市场代码独立记录替换日志
                addMemberAudit(mapping, member, "ip_adjust_log", log.getId());
            }
        }
        // 1. 补本次转正新增的互斥配套调出，原互斥池在池记录继续保留到审批通过
        convertPendingMutexOut(plan, mapping);
    }

    /**
     * 查询原调库快照已选的 ABS 主体和权益人名称
     *
     * 执行顺序：
     * 1. 日志 ID 或证券代码缺失时返回空
     * 2. 按调库日志 ID 和旧证券代码查询原快照详情，提取已保存的主体和权益人名称
     *
     * @param adjustLogId 原入池或在途申请的调库日志 ID
     * @param securityCode 转正前的旧证券代码
     * @param crmw 是否读取 CRMW 标的快照
     * @return 原快照中的选择，没有保存主体时为空
     */
    private SecurityInfoDetailDto queryAbsSelection(Long adjustLogId, String securityCode, boolean crmw) {
        // 1. 日志 ID 或证券代码缺失时返回空
        if (adjustLogId == null || !StringUtils.hasText(securityCode)) {
            return null;
        }
        // 2. 按调库日志 ID 和旧证券代码查询原快照详情
        SecurityInfoBo originalSnapshot = crmw
                ? crmwPoolAdjustMapper.querySecuritySnapshotDetailByAdjustLogId(adjustLogId, securityCode)
                : securityPoolAdjustMapper.querySecuritySnapshotDetailByAdjustLogId(adjustLogId, securityCode);
        if (originalSnapshot == null || !StringUtils.hasText(originalSnapshot.getIssuerCode())) {
            return null;
        }
        SecurityInfoDetailDto selection = new SecurityInfoDetailDto();
        BeanUtils.copyProperties(originalSnapshot, selection);
        return selection;
    }

    /**
     * 在正式主档的副本上保留原申请已选主体及权益人展示名
     *
     * 执行顺序：
     * 1. 复制新代码对应的正式证券信息
     * 2. 非 Wind 换码或新主档无主体时，将原申请的 ABS 主体与评级五字段填回副本
     * 3. 保留普通权益人与自选权益人的页面展示名称
     *
     * @param member 当前市场的正式证券主档
     * @param selection 原申请或原入池已有的主体选择
     * @param preserveMemberIssuer true=新主档已有主体时保留新主档的发行人及最新评级（Wind 换码）
     * @return 用于保存本笔正式证券快照的数据
     */
    private SecurityInfoDetailDto copyAbsSelection(SecurityInfoBo member, SecurityInfoDetailDto selection,
                                                   boolean preserveMemberIssuer) {
        // 1. 复制新代码对应的正式证券信息
        SecurityInfoDetailDto snapshot = new SecurityInfoDetailDto();
        BeanUtils.copyProperties(member, snapshot);
        // 2. 非 Wind 换码或新主档无主体时，填回原申请的 ABS 主体与评级五字段
        if (!preserveMemberIssuer || !StringUtils.hasText(member.getIssuerCode())) {
            snapshot.setIssuerCode(selection.getIssuerCode());
            snapshot.setIssuer(selection.getIssuer());
            snapshot.setInnerIssuerRating(selection.getInnerIssuerRating());
            snapshot.setRatingBondissuer(selection.getRatingBondissuer());
            snapshot.setRatingBondissuerAgency(selection.getRatingBondissuerAgency());
        }
        // 3. 保留普通权益人与自选权益人的页面展示名称
        snapshot.setAbsOriginatorName(selection.getAbsOriginatorName());
        snapshot.setCompanySelector(selection.getCompanySelector());
        return snapshot;
    }

    /**
     * 把新代码从互斥池调出，每个代码分别保存调库记录、快照和替换日志
     *
     * 执行顺序：
     * 1. 逐项追加明细
     * 2. 提交调库申请（五阶段流程）
     *
     * @param plan 存放查出的证券信息和市场；singleCode 决定要不要查其他市场代码
     * @param mapping 本次旧新代码映射、操作来源及更新时间
     */
    private void convertActiveMutexOut(ConversionPlan plan, TempSecurityCodeBo mapping) {
        for (IpPoolStatusBo state : plan.activeMutexOut) {
            IpAdjustLogBo out = new IpAdjustLogBo();
            BeanUtils.copyProperties(state, out);
            out.setId(null);
            out.setAdjustLogId(null);
            out.setAdjustMode(AdjustMode.OUT.getCode());
            out.setAdjustType(mapping.getSecurityCode().equals(state.getSecurityCode())
                    ? ADJUST_TYPE_MUTEX : RelatedMarketAdjustHelper.ADJUST_TYPE);
            out.setAdjustBatchNo(plan.batchNo);
            out.setAdjusterId(plan.adjusterId);
            out.setAdjusterName(plan.adjusterName);
            out.setFlowId(null);
            out.setFlowKey(null);
            out.setFlowType(null);
            out.setSubmitTime(mapping.getUpdateTime());
            out.setAuditTime(new Date());
            out.setEntryTime(out.getAuditTime());
            out.setAdjustReason(ScheduledAdjustLogHelper.appendDetails(plan.labelReason("临时代码转正互斥配套调出"),
                    "代码替换：" + mapping.getTempSecurityCode() + "→" + mapping.getSecurityCode(),
                    "本条正式代码：" + state.getSecurityCode(), "互斥配套调出池：" + state.getTargetPoolName()));
            out.setAdjustAdvice(TempOprtSource.JOB.getCode().equals(mapping.getOprtSource()) ? null : out.getAdjustReason());
            if (securityPoolAdjustMapper.addAdjustLog(out) != 1) {
                throw new BizException("互斥配套调出日志写入失败，securityCode=" + state.getSecurityCode());
            }
            int deleted = plan.crmw
                    ? tempSecurityCodeMapper.deleteCrmwPoolStatusSoftById(state.getId(), mapping.getUpdateTime())
                    : tempSecurityCodeMapper.deleteOrdinaryPoolStatusForConversion(state.getId(), mapping.getUpdateTime());
            if (deleted != 1) {
                throw new BizException("互斥配套调出失败，securityCode=" + state.getSecurityCode());
            }
            // CRMW 互斥配套调出后，同标的同池无剩余有效组合时同步软删主表记录
            if (plan.crmw
                    && crmwPoolAdjustMapper.queryCrmwComboCountBySecurityAndPool(
                    state.getSecurityCode(), state.getTargetPoolId()) == 0) {
                crmwPoolAdjustMapper.deleteMainPoolStatusSoft(state.getSecurityCode(), state.getTargetPoolId());
            }
            for (SecurityInfoBo member : plan.members) {
                if (member.getWindCode().equals(state.getSecurityCode())) {
                    if (plan.crmw) {
                        // 互斥调出按当前目标主档新增快照，凭证信息保持本笔业务
                        saveCrmwSnapshot(out, member, mapping);
                    } else {
                        // 普通池互斥调出记录独立快照
                        saveSnapshot(out, member, mapping);
                    }
                    // 逐市场记录实际失效的在池记录与新增调出日志
                    addMemberAudit(mapping, member, plan.crmw ? "ip_pool_status_crmw" : "ip_pool_status", state.getId());
                    // 保留互斥配套调出的新增日志的替换记录
                    addMemberAudit(mapping, member, "ip_adjust_log", out.getId());
                    break;
                }
            }
        }
    }

    /**
     * 流程中转换的互斥配套调出：沿用原调入审批，只新增各市场的调出日志和快照
     *
     * 执行顺序：
     * 1. 逐项追加明细
     * 2. 提交调库申请（五阶段流程）
     *
     * @param plan 存放查出的证券信息和市场；singleCode 决定要不要查其他市场代码
     * @param mapping 本次旧新代码映射、操作来源及更新时间
     */
    private void convertPendingMutexOut(ConversionPlan plan, TempSecurityCodeBo mapping) {
        for (IpAdjustLogBo source : plan.pendingMutexOut) {
            for (SecurityInfoBo member : plan.members) {
                // 复用关联项构建；选中代码保留互斥调整类型，其他代码为关联调整
                IpAdjustLogBo out = RelatedMarketAdjustHelper.buildRelatedLog(source,
                        member.getWindCode(), member.getShortName(), member.getSecurityType());
                if (mapping.getSecurityCode().equals(member.getWindCode())) {
                    out.setAdjustType(ADJUST_TYPE_MUTEX);
                }
                out.setUpdtTime(mapping.getUpdateTime());
                out.setAdjustReason(ScheduledAdjustLogHelper.appendDetails(plan.labelReason(source.getAdjustReason()),
                        "代码替换：" + mapping.getTempSecurityCode() + "→" + mapping.getSecurityCode(),
                        "本条正式代码：" + member.getWindCode()));
                if (TempOprtSource.JOB.getCode().equals(mapping.getOprtSource())) {
                    out.setAdjustAdvice(null);
                }
                if (securityPoolAdjustMapper.addAdjustLog(out) != 1) {
                    throw new BizException("流程中互斥配套调出写入失败，securityCode=" + member.getWindCode());
                }
                if (plan.crmw) {
                    // 保留当前凭证；临时转正的证券信息使用正式主档，不复制审批步骤
                    saveCrmwSnapshot(out, member, mapping);
                } else {
                    // 临时转正和 Wind 换码统一按目标主档新增快照
                    saveSnapshot(out, member, mapping);
                }
                // 每条互斥配套调出独立记录替换日志
                addMemberAudit(mapping, member, "ip_adjust_log", out.getId());
            }
        }
    }

    /**
     * 为目标证券新增独立快照，保留旧快照
     *
     * 执行顺序：
     * 1. 将准备好的正式证券信息复制到新快照
     * 2. 主档 ID 不能当作快照 ID，清空后让数据库生成新 ID，再关联本次调库记录
     * 3. 填入本条目标证券的代码、名称、类型和本次转换时间
     * 4. 补齐这份新快照的提交人、提交时间和创建信息
     * 5. 只新增，不修改旧快照；没有成功写入一条就抛错，让整次转换回滚
     *
     * @param log 本次快照对应的调库记录，提供日志 ID、调整人和提交时间
     * @param member 本次目标证券信息，在途 ABS 转正时带有原申请主体
     * @param mapping 本次旧代码、新代码及转换时间等信息
     */
    private void saveSnapshot(IpAdjustLogBo log, SecurityInfoBo member, TempSecurityCodeBo mapping) {
        // 1. 将准备好的正式证券信息复制到新快照
        AdjustSecuritySnapshotBo snapshot = new AdjustSecuritySnapshotBo();
        BeanUtils.copyProperties(member, snapshot);
        snapshot.setWindCode(member.getWindCode());
        snapshot.setFullName(member.getFullName());
        snapshot.setShortName(member.getShortName());
        snapshot.setSecurityType(member.getSecurityType());
        // 为本次调库日志追加快照
        insertOrdinaryConversionSnapshot(log, snapshot, mapping);
    }

    /**
     * 为普通池的换码调库流水新增快照
     *
     * 执行顺序：
     * 1. 关联本次流水并填写提交信息和时间
     * 2. 新增快照，写入失败时中止转换
     *
     * @param log 本次调库流水
     * @param snapshot 要写入的证券资料
     * @param mapping 本次旧新代码映射和换码时间
     */
    private void insertOrdinaryConversionSnapshot(IpAdjustLogBo log, AdjustSecuritySnapshotBo snapshot,
                                                   TempSecurityCodeBo mapping) {
        // 1. 新快照关联本次调库流水
        snapshot.setId(null);
        snapshot.setAdjustLogId(log.getId());
        snapshot.setUpdtTime(mapping.getUpdateTime());
        snapshot.setSubmitterId(log.getAdjusterId());
        snapshot.setSubmitTime(log.getSubmitTime());
        snapshot.setCrteTime(mapping.getUpdateTime());
        snapshot.setIsDeleted(0);
        // 2. 只新增，保留历史快照
        if (securityPoolAdjustMapper.addAdjustSecuritySnapshot(snapshot) != 1) {
            throw new BizException("转正证券快照写入失败，logId=" + log.getId());
        }
    }

    /**
     * 为本条正式代码建立审计参数，避免污染后续成员的主映射
     *
     * 执行顺序：
     * 1. 查询当前代码的唯一市场
     * 2. 调用日志保存方法，记下本次改了哪条数据
     *
     * @param mapping 本次旧新代码映射、操作来源及更新时间
     * @param member 当前市场的正式证券主档
     * @param table 被替换的基金业务表
     * @param id 登记主键
     */
    private void addMemberAudit(TempSecurityCodeBo mapping, SecurityInfoBo member, String table, Long id) {
        TempSecurityCodeBo audit = new TempSecurityCodeBo();
        BeanUtils.copyProperties(mapping, audit);
        audit.setSecurityCode(member.getWindCode());
        audit.setSecurityName(member.getShortName());
        audit.setSecurityType(member.getSecurityType());
        audit.setSecurityMarket(securityMarketService.queryMarketCode(member.getWindCode()));
        // 调用日志保存方法，记下本次改了哪条数据
        addAudit(audit, table, id);
    }

    /**
     * 写入本次转正实际影响的业务记录
     *
     * 执行顺序：
     * 1. 填写成功状态、受影响业务表和记录 ID
     * 2. 写入换码明细日志，未写入一条记录时报错
     *
     * @param mapping 本次旧新代码映射、操作来源及更新时间
     * @param table 被替换的基金业务表
     * @param id 登记主键
     */
    private void addAudit(TempSecurityCodeBo mapping, String table, Long id) {
        mapping.setReplaceStatus("success");
        mapping.setReplaceTableName(table);
        mapping.setReplaceRecordId(id);
        if (tempSecurityCodeMapper.addTempSecurityCodeUpdateLog(mapping) != 1) {
            throw new BizException("代码转换明细日志写入失败，表=" + table + "，记录ID=" + id
                    + "，旧代码=" + mapping.getTempSecurityCode() + "，新代码=" + mapping.getSecurityCode());
        }
    }

    /**
     * 迁移 CRMW 调库记录中的临时代码
     *
     * 各凭证组合分别处理当前在池记录和在途申请，原审批继续流转
     * 整组换码由调用方事务保证一致性
     *
     * 执行顺序：
     * 1. 按凭证分组迁移当前在池记录并保存换码审计，正式代码组已完整在池时只清理临时标的
     * 2. 替换在途申请的临时标的，补齐关联市场记录并沿用原审批
     * 3. 凭证转正时先迁移当前持仓，再给原在途申请换凭证
     *
     * @param plan 前面按 CRMW 凭证分开查出并检查过的记录
     * @param mapping 本次旧新代码映射、操作来源及更新时间
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void convertCrmwBusinessData(ConversionPlan plan, TempSecurityCodeBo mapping) {
        for (ConversionPlan group : plan.crmwPlans.values()) {
            // 1. 按凭证分组迁移当前在池记录并保存换码审计，正式代码组已完整在池时只清理临时标的
            convertActiveStates(group, mapping);
            // 2. 替换在途申请的临时标的，补齐关联市场记录并沿用原审批
            convertPendingLogs(group, mapping);
        }
        if (plan.crmwCredential && !plan.singleCode) {
            // 3. 临时组合出库、正式组合按需入库，再保留原审批更新凭证
            convertActiveCrmwCredential(plan, mapping, true);
            convertActiveCrmwCredential(plan, mapping, false);
            replacePendingCrmwCredential(mapping);
        } else {
            // 其他换码继续处理凭证字段引用
            replaceCrmwCredentialReferences(mapping);
        }
    }

    /**
     * 将已入库的临时凭证组合调出，再为同一个标的调入正式凭证组合
     *
     * 执行顺序：
     * 1. 读取新旧凭证当前持仓，按标的和池判断正式组合是否已在池
     * 2. 写系统调出日志并使旧持仓失效，正式组合已在池时保留其现有持仓
     * 3. 需要入库时同批写系统调入日志、正式持仓、标的快照及替换明细
     *
     * @param plan 本次转换批次及任务来源
     * @param mapping 临时和正式凭证信息
     * @param crmwPool true 迁移 CRMW 池持仓，false 迁移普通池中的凭证引用持仓
     */
    private void convertActiveCrmwCredential(ConversionPlan plan, TempSecurityCodeBo mapping, boolean crmwPool) {
        List<IpPoolStatusBo> states = tempSecurityCodeMapper.queryActiveCrmwCredentialPoolStatusList(mapping, crmwPool);
        Map<Long, Set<String>> formalCodesByPool = new HashMap<>();
        for (IpPoolStatusBo state : states) {
            if (mapping.getSecurityCode().equals(state.getCrmwScode())) {
                formalCodesByPool.computeIfAbsent(state.getTargetPoolId(), key -> new HashSet<>())
                        .add(state.getSecurityCode());
            }
        }
        String poolTable = crmwPool ? "ip_pool_status_crmw" : "ip_pool_status";
        for (IpPoolStatusBo state : states) {
            if (!mapping.getTempSecurityCode().equals(state.getCrmwScode())) {
                continue;
            }
            IpAdjustLogBo out = new IpAdjustLogBo();
            BeanUtils.copyProperties(state, out, "id", "adjustLogId", "flowId", "flowKey", "flowType");
            out.setAdjustMode(AdjustMode.OUT.getCode());
            out.setAdjustType(ADJUST_TYPE_TEMP_OUT);
            out.setAdjusterId(plan.adjusterId);
            out.setAdjusterName(plan.adjusterName);
            out.setAdjustBatchNo(plan.batchNo);
            out.setSubmitTime(mapping.getUpdateTime());
            out.setAuditStatus(AuditStatus.APPROVED.getCode());
            out.setAuditTime(new Date());
            out.setEntryTime(out.getAuditTime());
            String replacement = "CRMW凭证：" + mapping.getTempSecurityCode() + "→" + mapping.getSecurityCode();
            out.setAdjustReason(ScheduledAdjustLogHelper.appendDetails(plan.labelReason("CRMW临时凭证调出"), replacement));
            out.setAdjustAdvice(TempOprtSource.JOB.getCode().equals(mapping.getOprtSource()) ? null : out.getAdjustReason());
            if (securityPoolAdjustMapper.addAdjustLog(out) != 1) {
                throw new BizException("临时CRMW凭证调出日志写入失败，投资池：" + state.getTargetPoolName());
            }
            int deleted = crmwPool
                    ? tempSecurityCodeMapper.deleteCrmwPoolStatusSoftById(state.getId(), mapping.getUpdateTime())
                    : tempSecurityCodeMapper.deleteOrdinaryPoolStatusForConversion(state.getId(), mapping.getUpdateTime());
            if (deleted != 1) {
                throw new BizException("临时CRMW凭证在池状态已变化，投资池：" + state.getTargetPoolName());
            }
            // 保存旧持仓失效的替换明细
            addAudit(mapping, poolTable + ".crmw", state.getId());
            if (!formalCodesByPool.computeIfAbsent(state.getTargetPoolId(), key -> new HashSet<>())
                    .add(state.getSecurityCode())) {
                continue;
            }

            IpAdjustLogBo in = new IpAdjustLogBo();
            BeanUtils.copyProperties(out, in, "id");
            in.setCrmwName(mapping.getSecurityName());
            in.setCrmwScode(mapping.getSecurityCode());
            in.setCrmwStype(mapping.getSecurityType());
            in.setCrmwMktcode(mapping.getSecurityMarket());
            in.setAdjustType(state.getAdjustType());
            in.setAdjustMode(AdjustMode.IN.getCode());
            String reason = StringUtils.hasText(state.getAdjustReason()) ? state.getAdjustReason() : "CRMW正式凭证调入";
            in.setAdjustReason(ScheduledAdjustLogHelper.appendDetails(plan.labelReason(reason), replacement));
            in.setAdjustAdvice(TempOprtSource.JOB.getCode().equals(mapping.getOprtSource()) ? null : in.getAdjustReason());
            if (securityPoolAdjustMapper.addAdjustLog(in) != 1) {
                throw new BizException("正式CRMW凭证调入日志写入失败，投资池：" + state.getTargetPoolName());
            }
            in.setAdjustLogId(in.getId());
            if (crmwPool) {
                IpPoolStatusBo formalState = new IpPoolStatusBo();
                BeanUtils.copyProperties(in, formalState, "id");
                formalState.setEntryTime(in.getEntryTime());
                formalState.setCrteTime(mapping.getUpdateTime());
                formalState.setUpdtTime(mapping.getUpdateTime());
                if (tempSecurityCodeMapper.addCrmwPoolStatus(formalState) != 1) {
                    throw new BizException("正式CRMW凭证入池失败，投资池：" + state.getTargetPoolName());
                }
            } else if (securityPoolAdjustMapper.addPoolStatus(in) != 1) {
                throw new BizException("正式CRMW凭证入池失败，投资池：" + state.getTargetPoolName());
            }
            // 标的没有换码，正式组合延续原持仓的标的资料
            saveCrmwCredentialEntrySnapshot(state, in, mapping, crmwPool);
            // 新日志按凭证旧新代码写入替换明细
            addAudit(mapping, "ip_adjust_log.crmw", in.getId());
        }
    }

    /**
     * 保存正式凭证入库时的标的快照
     *
     * 执行顺序：
     * 1. 优先沿用旧持仓的标的快照，没有快照时使用标的主档
     * 2. 为新日志保存快照，CRMW 快照使用本次入库的正式凭证信息
     *
     * @param state 临时凭证的原持仓
     * @param log 正式凭证调入日志
     * @param mapping 本次旧新代码映射及更新时间
     * @param crmwPool 是否使用 CRMW 快照表
     */
    private void saveCrmwCredentialEntrySnapshot(IpPoolStatusBo state, IpAdjustLogBo log,
                                                 TempSecurityCodeBo mapping, boolean crmwPool) {
        if (state.getAdjustLogId() != null) {
            if (crmwPool) {
                AdjustSecuritySnapshotCrmwBo original = tempSecurityCodeMapper.queryCrmwConversionSnapshot(state.getAdjustLogId());
                if (original != null) {
                    // 保留原标的快照里已选择的主体和申请资料
                    insertCrmwConversionSnapshot(log, original, mapping);
                    return;
                }
            } else {
                AdjustSecuritySnapshotBo original = tempSecurityCodeMapper.queryConversionSnapshot(state.getAdjustLogId());
                if (original != null) {
                    // 为正式组合原样保留标的快照资料
                    insertOrdinaryConversionSnapshot(log, original, mapping);
                    return;
                }
            }
        }
        SecurityInfoBo member = securityPoolAdjustMapper.querySecurityBoByCode(state.getSecurityCode());
        if (member == null) {
            throw new BizException("CRMW标的缺少快照和主档，证券代码：" + state.getSecurityCode());
        }
        if (crmwPool) {
            // 将正式凭证及原标的资料保存到 CRMW 快照
            saveCrmwSnapshot(log, member, mapping);
        } else {
            // 普通池仍使用普通证券快照
            saveSnapshot(log, member, mapping);
        }
    }

    /**
     * 更新在途申请的凭证，保留原标的资料、批次、状态和审批步骤
     *
     * 执行顺序：
     * 1. 查询未结束申请并替换凭证字段
     * 2. 按原申请 ID 保存换码明细
     *
     * @param mapping 本次旧新凭证信息
     */
    private void replacePendingCrmwCredential(TempSecurityCodeBo mapping) {
        List<Long> pendingIds = tempSecurityCodeMapper.queryPendingAdjustLogCrmwReferenceIdList(mapping);
        if (!pendingIds.isEmpty()) {
            if (tempSecurityCodeMapper.editAdjustLogCrmwReference(mapping, pendingIds) != pendingIds.size()) {
                throw new BizException("CRMW凭证在途申请换码失败，凭证代码：" + mapping.getTempSecurityCode());
            }
            // 保留在途申请的换码明细
            addReplaceLogList(mapping, "ip_adjust_log.crmw", pendingIds);
        }
    }

    /**
     * 更新 CRMW 凭证引用，凭证自身按单码处理
     *
     * 执行顺序：
     * 1. 分别查找在途调库日志、普通池和 CRMW 池中引用临时凭证代码的记录
     * 2. 对查到的记录更新凭证字段，并按原记录 ID 保存换码审计
     *
     * @param mapping 本次旧新代码映射、操作来源及更新时间
     */
    private void replaceCrmwCredentialReferences(TempSecurityCodeBo mapping) {
        List<Long> pendingIds = tempSecurityCodeMapper.queryPendingAdjustLogCrmwReferenceIdList(mapping);
        if (!pendingIds.isEmpty()) {
            tempSecurityCodeMapper.editAdjustLogCrmwReference(mapping, pendingIds);
            // 保存流程中记录凭证字段的替换日志
            addReplaceLogList(mapping, "ip_adjust_log.crmw", pendingIds);
        }
        List<Long> poolIds = tempSecurityCodeMapper.queryPoolStatusCrmwReferenceIdList(mapping);
        if (!poolIds.isEmpty()) {
            tempSecurityCodeMapper.editPoolStatusCrmwReference(mapping, poolIds);
            // 保存普通池当前记录凭证字段的替换日志
            addReplaceLogList(mapping, "ip_pool_status.crmw", poolIds);
        }
        List<Long> crmwIds = tempSecurityCodeMapper.queryCrmwPoolStatusCrmwReferenceIdList(mapping);
        if (!crmwIds.isEmpty()) {
            tempSecurityCodeMapper.editCrmwPoolStatusCrmwReference(mapping, crmwIds);
            // 保存 CRMW 池当前记录凭证字段的替换日志
            addReplaceLogList(mapping, "ip_pool_status_crmw.crmw", crmwIds);
        }
    }

    /**
     * 新增 CRMW 标的快照，保留旧快照及本笔凭证
     *
     * 执行顺序：
     * 1. 将准备好的正式标的信息复制到新快照
     * 2. 清空主档带来的 ID，关联本次调库日志并使用目标证券身份
     * 3. 凭证仍取当前业务记录，避免把证券主档字段当成凭证信息
     * 4. 填写新快照的提交和创建信息，只执行新增，写入失败则整次转换回滚
     *
     * @param log 本次快照对应的调库记录，提供日志 ID、调整人和提交时间
     * @param member 当前市场的正式证券主档
     * @param mapping 本次旧新代码映射、操作来源及更新时间
     */
    private void saveCrmwSnapshot(IpAdjustLogBo log, SecurityInfoBo member, TempSecurityCodeBo mapping) {
        // 1. 将准备好的正式标的信息复制到新快照
        AdjustSecuritySnapshotCrmwBo snapshot = new AdjustSecuritySnapshotCrmwBo();
        BeanUtils.copyProperties(member, snapshot);
        snapshot.setWindCode(member.getWindCode());
        snapshot.setFullName(member.getFullName());
        snapshot.setShortName(member.getShortName());
        snapshot.setSecurityType(member.getSecurityType());
        // 2. 使用本次日志中的凭证身份保存快照
        insertCrmwConversionSnapshot(log, snapshot, mapping);
    }

    /**
     * 为 CRMW 池的换码调库流水新增标的快照
     *
     * 执行顺序：
     * 1. 使用本次调库流水的凭证身份及提交信息
     * 2. 新增快照，写入失败时中止转换
     *
     * @param log 本次 CRMW 调库流水
     * @param snapshot 要写入的标的资料
     * @param mapping 本次旧新代码映射和换码时间
     */
    private void insertCrmwConversionSnapshot(IpAdjustLogBo log, AdjustSecuritySnapshotCrmwBo snapshot,
                                               TempSecurityCodeBo mapping) {
        // 1. 新快照关联本次流水并使用其凭证资料
        snapshot.setId(null);
        snapshot.setAdjustLogId(log.getId());
        snapshot.setCrmwName(log.getCrmwName());
        snapshot.setCrmwScode(log.getCrmwScode());
        snapshot.setCrmwMktcode(log.getCrmwMktcode());
        snapshot.setCrmwStype(log.getCrmwStype());
        snapshot.setUpdtTime(mapping.getUpdateTime());
        snapshot.setSubmitterId(log.getAdjusterId());
        snapshot.setSubmitTime(log.getSubmitTime());
        snapshot.setCrteTime(mapping.getUpdateTime());
        snapshot.setIsDeleted(0);
        // 2. 只新增，保留历史快照
        if (crmwPoolAdjustMapper.addAdjustSecuritySnapshotCrmw(snapshot) != 1) {
            throw new BizException("CRMW转正证券快照写入失败，logId=" + log.getId());
        }
    }

    /**
     * 批量写入替换日志
     *
     * 执行顺序：
     * 1. 逐项写入本次转正实际影响的业务记录
     *
     * @param replaceBo 本次换码记录，包含旧代码、新代码和操作来源
     * @param tableName 附件关联的业务表名
     * @param recordIds 记录ID 列表
     */
    private void addReplaceLogList(TempSecurityCodeBo replaceBo, String tableName, List<Long> recordIds) {
        for (Long recordId : recordIds) {
            // 与普通池及 CRMW 标的共用日志写入校验，任一明细失败时整体回滚
            addAudit(replaceBo, tableName, recordId);
        }
    }

    /**
     * 汇集一次证券换码所需的数据和预检结果
     *
     * 记录待迁移的在池状态与在途申请、正式代码主档及市场，以及预检发现的互斥配套调出
     * CRMW 组合按凭证单独分组，立即生效的转换共用本次批次号，在途申请沿用原审批
     */
    public static final class ConversionPlan {
        /** 本次换码任务的名称标注，人工转换为空 */
        private String taskLabel;

        /** 是否只处理 Wind 这条变更指定的新代码 */
        private boolean singleCode;

        /** 本次换码的证券是否为 CRMW 凭证 */
        private boolean crmwCredential;

        /** 这些记录是否属于某个 CRMW 凭证的标的债券 */
        private boolean crmw;

        /** 当前分组的 CRMW 凭证代码 */
        private String crmwScode;

        /** 当前分组的 CRMW 凭证类型 */
        private String crmwStype;

        /** 每个 CRMW 凭证要改的在池记录和待审批申请 */
        private final Map<String, ConversionPlan> crmwPlans = new LinkedHashMap<>();

        /** 本次旧代码的当前在池记录 */
        private List<IpPoolStatusBo> active = Collections.emptyList();

        /** 本次旧代码尚未完成审批的调入、调出申请 */
        private List<IpAdjustLogBo> pending = Collections.emptyList();

        /** 目标证券主档；临时转正包含同券市场代码，Wind 换码仅包含事件新码 */
        private final List<SecurityInfoBo> members = new ArrayList<>();

        /** 每个新代码所属的市场 */
        private final Map<String, String> markets = new HashMap<>();

        /** 新代码及其同券代码已经全部在池的投资池 */
        private final Set<Long> existingPools = new HashSet<>();

        /** 新代码及其同券代码原来的在池记录，后面从互斥池调出时要用 */
        private final Map<Long, List<IpPoolStatusBo>> existingStates = new HashMap<>();

        /** 这次需要直接从互斥池调出的在池记录 */
        private final List<IpPoolStatusBo> activeMutexOut = new ArrayList<>();

        /** 这次要补的互斥调出申请；ID 暂放原调入申请 ID，保留原申请关联 */
        private final List<IpAdjustLogBo> pendingMutexOut = new ArrayList<>();

        /** 本次即时转换共用批次，不影响流程中审批批次 */
        private String batchNo = UUID.randomUUID().toString().replace("-", "");

        /** 即时转换调库日志的调整人 ID，默认系统 */
        private String adjusterId = SYSTEM_ADJUSTER_ID;

        /** 即时转换调库日志的调整人名称，默认系统 */
        private String adjusterName = SYSTEM_ADJUSTER_NAME;

        /**
         * 设置本次即时转换调库日志的调整人，未传 ID 时保留系统默认
         *
         * @param adjusterId 当前登录用户 ID
         * @param adjusterName 当前登录用户名称
         */
        public void setAdjuster(String adjusterId, String adjusterName) {
            if (StringUtils.hasText(adjusterId)) {
                String trimmedId = adjusterId.trim();
                this.adjusterId = trimmedId;
                this.adjusterName = StringUtils.hasText(adjusterName) ? adjusterName.trim() : trimmedId;
            }
        }

        /**
         * 给换码调库原因加上任务来源
         *
         * 执行顺序：
         * 1. 没有任务标记时保留原原因，原因为空时仅使用任务标记
         * 2. 将原原因追加到任务标记之后，已有任务前缀时注明它是原调整原因
         *
         * @param reason 本次换码前已有的调整原因
         * @return 保留原内容并按需标注换码来源的调整原因
         */
        private String labelReason(String reason) {
            if (taskLabel == null) {
                return reason;
            }
            if (reason == null || reason.trim().isEmpty()) {
                return taskLabel;
            }
            return reason.startsWith("【任务名称：") ? taskLabel + "原调整原因：" + reason : taskLabel + reason;
        }
    }
}
