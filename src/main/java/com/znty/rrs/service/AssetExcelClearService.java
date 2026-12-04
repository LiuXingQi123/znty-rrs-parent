package com.znty.rrs.service;

import com.znty.rrs.common.enums.AdjustMode;
import com.znty.rrs.common.enums.AdjustType;
import com.znty.rrs.common.enums.HandlerType;
import com.znty.rrs.common.enums.FundInvestmentType;
import com.znty.rrs.common.enums.PermissionType;
import com.znty.rrs.common.enums.RelationType;
import com.znty.rrs.common.util.AdminUserIdUtil;
import com.znty.rrs.entity.bo.InvestmentPoolBo;
import com.znty.rrs.entity.bo.PoolPermissionBo;
import com.znty.rrs.entity.bo.PoolRelationBo;
import com.znty.rrs.entity.excelimport.AssetClearPoolDto;
import com.znty.rrs.entity.excelimport.AssetExcelCheckData.PoolMember;
import com.znty.rrs.entity.excelimport.AssetExcelClearReq;
import com.znty.rrs.exception.BizException;
import com.znty.rrs.mapper.FundPoolExcelImportMapper;
import com.znty.rrs.mapper.InvestmentPoolMapper;
import com.znty.rrs.mapper.StockPoolExcelImportMapper;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;
import javax.annotation.Resource;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 查询基金、股票可清空的投资池，提交时在同一事务内清空所选池
 */
@Service
public class AssetExcelClearService {

    /** 独立清空主项的调整类型 */
    static final String CLEAR_TYPE = AdjustType.CLEAR_POOL.getCode();

    /** 投资池配置和权限查询 */
    @Resource
    private InvestmentPoolMapper investmentPoolMapper;

    /** 基金当前在池成员查询 */
    @Resource
    private FundPoolExcelImportMapper fundPoolExcelImportMapper;

    /** 股票当前在池成员查询 */
    @Resource
    private StockPoolExcelImportMapper stockPoolExcelImportMapper;

    /** 基金校验和直通出库 */
    @Resource
    private FundPoolAdjustService fundPoolAdjustService;

    /** 股票校验和直通出库 */
    @Resource
    private StockPoolAdjustService stockPoolAdjustService;

    /**
     * 查询当前用户可清空的启用叶子池及其当前成员数
     *
     * @param req 当前操作人
     * @param variety 基金或股票的品种编码
     * @return 按池配置顺序排列的可清空池
     */
    public List<AssetClearPoolDto> queryClearPoolList(AssetExcelClearReq req, String variety) {
        List<InvestmentPoolBo> pools = investmentPoolMapper.queryPoolList();
        // 1. 核对可用池和导入、调整权限
        Set<Long> allowed = queryAllowedPoolIds(req.getCurrentUserId(), pools);
        Set<Long> ids = clearablePoolIds(pools, allowed, variety);
        if (ids.isEmpty()) {
            return Collections.emptyList();
        }
        // 2. 集中读取当前成员数，空池按零返回
        Map<Long, AssetClearPoolDto> counts = new LinkedHashMap<>();
        List<Long> keys = new ArrayList<>(ids);
        for (int offset = 0; offset < keys.size(); offset += 1000) {
            List<Long> part = keys.subList(offset, Math.min(offset + 1000, keys.size()));
            List<AssetClearPoolDto> rows = "fund".equals(variety)
                    ? fundPoolExcelImportMapper.queryClearPoolCountList(part)
                    : stockPoolExcelImportMapper.queryClearPoolCountList(part);
            rows.forEach(row -> counts.put(row.getId(), row));
        }
        // 3. 回填每个真实投资池的显示名称
        List<AssetClearPoolDto> result = new ArrayList<>();
        investmentPoolMapper.queryPoolFullNameList().stream().filter(pool -> ids.contains(pool.getId())).forEach(pool -> {
            AssetClearPoolDto row = counts.getOrDefault(pool.getId(), new AssetClearPoolDto());
            row.setId(pool.getId());
            row.setPoolName(pool.getPoolFullName());
            result.add(row);
        });
        return result;
    }

    /**
     * 核对所选投资池，批量加载成员并执行对应的独立直通流程
     *
     * @param req 所选池和操作人，基金清空时包含三项必填信息
     * @param variety 基金或股票的品种编码
     * @return 本次生效的调库日志 ID
     */
    @Transactional(rollbackFor = Exception.class, isolation = Isolation.READ_COMMITTED)
    public List<Long> clearPools(AssetExcelClearReq req, String variety) {
        if (req.getPoolIds() == null || req.getPoolIds().isEmpty()) {
            throw new BizException("请选择需要清空的投资池");
        }
        Set<Long> selected = new LinkedHashSet<>(req.getPoolIds());
        List<InvestmentPoolBo> pools = investmentPoolMapper.queryPoolList();
        // 1. 在本次事务中重新核对池配置和当前操作人权限
        Set<Long> allowed = queryAllowedPoolIds(req.getCurrentUserId(), pools);
        if (!clearablePoolIds(pools, allowed, variety).containsAll(selected)) {
            throw new BizException("所选投资池不存在、已停用或没有清空权限");
        }
        // 2. 分批读取有效在池成员并提交资产专属直通流程
        List<Long> ids = new ArrayList<>(selected);
        Collections.sort(ids);
        List<PoolMember> members = new ArrayList<>();
        boolean fund = "fund".equals(variety);
        if (fund) {
            // 复用基金导入评分精度要求，并检查两项枚举
            FundPoolExcelImportService.parseScore(req.getClearFundScore() == null ? null : req.getClearFundScore().toPlainString());
            if (!FundInvestmentType.isValid(req.getClearFundInvestmentType())
                    || (!Integer.valueOf(0).equals(req.getClearNeedRiskLeaderApproval())
                    && !Integer.valueOf(1).equals(req.getClearNeedRiskLeaderApproval()))) {
                throw new BizException("请选择合法的基金投资类型和风管领导审批选项");
            }
        }
        for (int offset = 0; offset < ids.size(); offset += 1000) {
            Set<Long> part = new LinkedHashSet<>(ids.subList(offset, Math.min(offset + 1000, ids.size())));
            members.addAll(fund ? fundPoolExcelImportMapper.queryExcelPoolMemberList(part)
                    : stockPoolExcelImportMapper.queryExcelPoolMemberList(part));
        }
        Map<String, Set<Long>> byCode = members.stream().collect(Collectors.groupingBy(PoolMember::getObjectCode,
                () -> new TreeMap<>(String.CASE_INSENSITIVE_ORDER),
                Collectors.mapping(PoolMember::getPoolId, Collectors.toCollection(LinkedHashSet::new))));
        return fund ? fundPoolAdjustService.clearExcelPools(req, byCode, allowed)
                : stockPoolAdjustService.clearExcelPools(req, byCode, allowed);
    }

    /**
     * 按证券池独立清空方式整理一只资产的出库和配套操作
     *
     * @param mainPools 本次实际勾选且存在当前成员的主目标池
     * @param currentPools 当前在池的投资池 ID
     * @param relations 本次已加载的池关系
     * @return 按目标池去重的调库项
     */
    static Map<Long, Target> expandTargets(Set<Long> mainPools, Set<Long> currentPools, List<PoolRelationBo> relations) {
        Map<Long, Target> targets = new LinkedHashMap<>();
        for (Long pool : mainPools) {
            targets.put(pool, new Target(pool, AdjustMode.OUT.getCode(), "manual"));
        }
        for (PoolRelationBo relation : relations) {
            if (!mainPools.contains(relation.getPoolId())) {
                continue;
            }
            Long poolId = relation.getRelationPoolId();
            Target item;
            if (RelationType.OUT_LINKED.getCode().equals(relation.getRelationType())) {
                item = new Target(relation.getPoolId(), AdjustMode.OUT.getCode(), "linkage");
            } else if (RelationType.OUT_MUTEX.getCode().equals(relation.getRelationType()) && !currentPools.contains(poolId)) {
                item = new Target(relation.getPoolId(), AdjustMode.IN.getCode(), "mutex");
            } else {
                continue;
            }
            Target previous = targets.putIfAbsent(poolId, item);
            if (previous != null && !previous.mode.equals(item.mode)) {
                throw new BizException("清空展开了方向冲突的调整项，目标池 ID：" + poolId);
            }
        }
        return targets;
    }

    /**
     * 查询当前用户同时拥有导入和调整权限的池
     *
     * @param userId 操作人 ID
     * @param pools 当前有效池配置
     * @return 可操作池 ID
     */
    private Set<Long> queryAllowedPoolIds(String userId, List<InvestmentPoolBo> pools) {
        if (userId == null || userId.trim().isEmpty()) {
            throw new BizException("当前用户 ID 不能为空");
        }
        if (AdminUserIdUtil.isAdminUser(userId.trim())) {
            return pools.stream().map(InvestmentPoolBo::getId).collect(Collectors.toSet());
        }
        Long id;
        try {
            id = Long.valueOf(userId.trim());
        } catch (NumberFormatException exception) {
            throw new BizException("当前用户 ID 不合法");
        }
        Set<Long> roles = new HashSet<>(investmentPoolMapper.queryUserRoleIdList(id));
        // 两种权限各读取一次，清空主项和关系项沿用同一权限判断
        Set<Long> allowed = permissionPoolIds(id, roles, PermissionType.EXCEL_IMPORTABLE);
        allowed.retainAll(permissionPoolIds(id, roles, PermissionType.ADJUSTABLE));
        return allowed;
    }

    /**
     * 提取用户本人及其角色已配置的单类权限
     *
     * @param id 操作人 ID
     * @param roles 操作人角色 ID
     * @param type 待核对的权限类型
     * @return 符合权限的投资池 ID
     */
    private Set<Long> permissionPoolIds(Long id, Set<Long> roles, PermissionType type) {
        return investmentPoolMapper.queryPermissionListByType(type.getCode()).stream()
                .filter(permission -> (HandlerType.USER.getCode().equals(permission.getHandlerType())
                        && id.equals(permission.getHandlerId())) || (HandlerType.ROLE.getCode().equals(permission.getHandlerType())
                        && roles.contains(permission.getHandlerId())))
                .map(PoolPermissionBo::getPoolId).collect(Collectors.toSet());
    }

    /**
     * 选出支持指定品种且没有启用子池的可操作池
     *
     * @param pools 当前有效的池配置
     * @param allowed 同时具备导入和调整权限的池
     * @param variety 基金或股票的品种编码
     * @return 按原顺序排列的池 ID
     */
    private Set<Long> clearablePoolIds(List<InvestmentPoolBo> pools, Set<Long> allowed, String variety) {
        Set<Long> parents = pools.stream().filter(pool -> "enabled".equals(pool.getStatus()))
                .map(InvestmentPoolBo::getParentId).collect(Collectors.toSet());
        String token = "\"" + variety + "\"";
        return pools.stream().filter(pool -> "enabled".equals(pool.getStatus()) && allowed.contains(pool.getId())
                && !parents.contains(pool.getId()) && pool.getVarietyCodes() != null && pool.getVarietyCodes().contains(token))
                .map(InvestmentPoolBo::getId).collect(Collectors.toCollection(LinkedHashSet::new));
    }

    /**
     * 保存清空主项和本次由它触发的配套调整信息
     */
    static final class Target {
        /** 发起当前调整的清空主池 */
        final Long sourcePoolId;

        /** 调库方向 */
        final String mode;

        /** 清空主项、联动或互斥 */
        final String tag;

        Target(Long sourcePoolId, String mode, String tag) {
            this.sourcePoolId = sourcePoolId;
            this.mode = mode;
            this.tag = tag;
        }
    }
}
