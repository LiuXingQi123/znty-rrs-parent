package com.znty.rrs.entity.excelimport;

import com.znty.rrs.entity.bo.FlowDefinitionBo;
import com.znty.rrs.entity.bo.FlowEdgeBo;
import com.znty.rrs.entity.bo.FlowNodeBo;
import com.znty.rrs.entity.bo.FlowVersionBo;
import com.znty.rrs.entity.bo.InvestmentPoolBo;
import com.znty.rrs.entity.bo.NodeApprovalConfigBo;
import com.znty.rrs.entity.bo.NodeApprovalHandlerBo;
import com.znty.rrs.entity.bo.PoolRelationBo;
import com.znty.rrs.entity.bo.RoleBo;
import com.znty.rrs.entity.bo.SysImpTmpDetlBo;
import com.znty.rrs.entity.bo.UserBo;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Function;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 保存本轮基金或股票 Excel 校验使用的在池、在途和共用配置
 */
public class AssetExcelCheckData {

    /** 本轮投资池配置 */
    public final Map<Long, InvestmentPoolBo> pools;

    /** 本轮池关系 */
    public final List<PoolRelationBo> relations;

    /** 操作人可调整的投资池 */
    public final Set<Long> adjustablePools;

    /** 操作人有 Excel 导入权限的投资池 */
    public final Set<Long> excelImportablePools;

    /** 本轮已读取的投资池容量 */
    public final Map<Long, Integer> currentCounts = new HashMap<>();

    /** 本轮已读取的投资池开放情况 */
    public final Map<Long, Boolean> openPools = new HashMap<>();

    /** 已查询过的流程定义 ID 集合，包含未命中记录 */
    public final Set<Long> cachedFlowIds = new HashSet<>();

    /** 已查询过的流程 Key 集合，包含未命中记录 */
    public final Set<String> cachedFlowKeys = new HashSet<>();

    /** 按流程 ID 缓存的流程定义 */
    public final Map<Long, FlowDefinitionBo> flowDefinitions = new HashMap<>();

    /** 按流程 Key 缓存的启用流程定义 */
    public final Map<String, FlowDefinitionBo> flowByKey = new HashMap<>();

    /** 已查询过启用版本的流程 ID 集合 */
    public final Set<Long> cachedFlowVersionIds = new HashSet<>();

    /** 按流程 ID 缓存的当前启用版本 */
    public final Map<Long, FlowVersionBo> activeFlowVersions = new HashMap<>();

    /** 按流程版本 ID 缓存的节点列表 */
    public final Map<Long, List<FlowNodeBo>> flowNodes = new HashMap<>();

    /** 按流程版本 ID 缓存的连线列表 */
    public final Map<Long, List<FlowEdgeBo>> flowEdges = new HashMap<>();

    /** 按流程版本 ID 缓存的审批配置映射 */
    public final Map<Long, Map<Long, NodeApprovalConfigBo>> flowApprovalConfigs = new HashMap<>();

    /** 按流程版本 ID 缓存的审批处理人映射 */
    public final Map<Long, Map<Long, List<NodeApprovalHandlerBo>>> flowApprovalHandlers = new HashMap<>();

    /** 本轮缓存的全量角色列表 */
    public List<RoleBo> allRoles;

    /** 本轮按角色集合键缓存的用户列表 */
    public final Map<String, List<UserBo>> roleUsersCache = new HashMap<>();

    /** 按代码和目标池索引的当前在池记录 */
    private final Map<String, Map<Long, Date>> current = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);

    /** 按代码和目标池索引的待审批记录 */
    private final Map<String, Set<Long>> pending = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);

    /** 本轮仍有效的基金临时代码 */
    private final Set<String> temporaryCodes = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);

    /** 本轮提交前同一用户的近期重复申请 */
    private final Map<String, Set<String>> recent = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);

    /**
     * 保存本轮规则校验要共用的池配置和操作权限
     *
     * @param pools 本轮按 ID 读取的投资池
     * @param relations 本轮投资池关系
     * @param adjustablePools 操作人可调整的池 ID
     */
    public AssetExcelCheckData(Map<Long, InvestmentPoolBo> pools, List<PoolRelationBo> relations,
                               Set<Long> adjustablePools) {
        this(pools, relations, adjustablePools, adjustablePools);
    }

    /**
     * 保存本轮规则校验要共用的池配置、调整权限和 Excel 导入权限
     *
     * @param pools 本轮按 ID 读取的投资池
     * @param relations 本轮投资池关系
     * @param adjustablePools 操作人可调整的池 ID
     * @param excelImportablePools 操作人具备 Excel 导入权限的池 ID
     */
    public AssetExcelCheckData(Map<Long, InvestmentPoolBo> pools, List<PoolRelationBo> relations,
                               Set<Long> adjustablePools, Set<Long> excelImportablePools) {
        this.pools = pools;
        this.relations = relations;
        this.adjustablePools = adjustablePools;
        this.excelImportablePools = excelImportablePools;
    }

    /**
     * 去重并分批读取主档，以主档代码匹配 Excel 原始代码
     *
     * @param <T> 基金或股票的主档类型
     * @param codes 待查询代码，允许有空值和重复值
     * @param queryMasterList 批量查询主档的方法
     * @param masterCode 从主档取得当前代码的方法
     * @return 忽略大小写的主档索引
     */
    public static <T> Map<String, T> queryMasters(Collection<String> codes,
            Function<List<String>, List<T>> queryMasterList, Function<T, String> masterCode) {
        Set<String> distinct = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        for (String code : codes) {
            if (code != null && !code.trim().isEmpty()) {
                distinct.add(code.trim());
            }
        }
        List<String> keys = new ArrayList<>(distinct);
        Map<String, T> result = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        for (int offset = 0; offset < keys.size(); offset += 1000) {
            List<T> masters = queryMasterList.apply(keys.subList(offset, Math.min(offset + 1000, keys.size())));
            for (T master : masters) {
                result.putIfAbsent(masterCode.apply(master), master);
            }
        }
        return result;
    }

    /**
     * 按 Excel 原始行序保留同一代码和池的第一行
     *
     * @param rows 已按 Excel 行号排序的来源行
     * @param poolKey 上传时使用父子池名称，校验时使用解析后的池 ID
     * @return 重复行号和对应的第一行行号
     */
    public static Map<Integer, Integer> findDuplicateRows(List<SysImpTmpDetlBo> rows,
            Function<SysImpTmpDetlBo, ?> poolKey) {
        Map<Object, Map<String, Integer>> firstRows = new HashMap<>();
        Map<Integer, Integer> duplicates = new HashMap<>();
        for (SysImpTmpDetlBo row : rows) {
            Object pool = poolKey.apply(row);
            if (pool == null || row.getFld001() == null || row.getFld001().trim().isEmpty()) {
                continue;
            }
            String code = row.getFld001().trim().toUpperCase(Locale.ROOT);
            Integer firstRow = firstRows.computeIfAbsent(pool, key -> new HashMap<>()).putIfAbsent(code, row.getRowNo());
            if (firstRow != null) {
                duplicates.put(row.getRowNo(), firstRow);
            }
        }
        return duplicates;
    }

    /**
     * 按代码归集在途、近期申请、有效临时代码和当前在池记录
     *
     * 当前在池记录按主键从大到小传入，冻结期使用同一代码和池的最新记录
     *
     * @param states 查询返回的状态列表，可以分批加入
     */
    public void addStates(List<State> states) {
        for (State state : states) {
            if ("pending".equals(state.getStateType())) {
                pending.computeIfAbsent(state.getObjectCode(), key -> new HashSet<>()).add(state.getPoolId());
            } else if ("temporary".equals(state.getStateType())) {
                temporaryCodes.add(state.getObjectCode());
            } else if ("recent".equals(state.getStateType())) {
                recent.computeIfAbsent(state.getObjectCode(), key -> new HashSet<>())
                        .add(state.getPoolId() + "|" + state.getAdjustMode());
            } else {
                Map<Long, Date> positions = current.computeIfAbsent(state.getObjectCode(), key -> new HashMap<>());
                if (!positions.containsKey(state.getPoolId())) {
                    positions.put(state.getPoolId(), state.getEntryTime());
                }
            }
        }
    }

    /**
     * 读取代码当前所在的池
     *
     * @param code 基金或股票的主档代码
     * @return 当前池 ID，代码没有在池记录时返回空集合
     */
    public Set<Long> currentPools(String code) {
        return current.getOrDefault(code, Collections.emptyMap()).keySet();
    }

    /**
     * 判断代码在目标池所属顶级池组中是否已有待审批流程
     *
     * @param code 基金或股票的主档代码
     * @param poolId 实际目标池 ID
     * @return true=存在待审批流程，false=不存在待审批流程
     */
    public boolean hasPending(String code, Long poolId) {
        if (code == null || poolId == null) {
            return false;
        }
        Set<Long> pendingPools = pending.get(code);
        if (pendingPools == null || pendingPools.isEmpty()) {
            return false;
        }
        if (pendingPools.contains(poolId)) {
            return true;
        }
        Long targetRoot = resolveRootPoolId(poolId, pools);
        if (targetRoot == null) {
            return false;
        }
        for (Long pendingPoolId : pendingPools) {
            if (targetRoot.equals(resolveRootPoolId(pendingPoolId, pools))) {
                return true;
            }
        }
        return false;
    }

    /**
     * 沿父级关系查找目标池所属的顶级投资池 ID
     *
     * @param poolId 当前目标池 ID
     * @param poolMap 已加载的投资池映射
     * @return 顶级投资池 ID，找不到父级时返回停止时的池 ID
     */
    public static Long resolveRootPoolId(Long poolId, Map<Long, InvestmentPoolBo> poolMap) {
        Long currentId = poolId;
        Set<Long> visited = new HashSet<>();
        while (currentId != null && visited.add(currentId)) {
            InvestmentPoolBo pool = poolMap == null ? null : poolMap.get(currentId);
            if (pool == null || pool.getParentId() == null) {
                return currentId;
            }
            currentId = pool.getParentId();
        }
        return currentId;
    }

    /**
     * 读取当前在池记录的入池时间，供调出冻结期校验
     *
     * @param code 基金或股票的主档代码
     * @param poolId 实际目标池 ID
     * @return 最近一条在池记录的入池时间，没有记录或未登记时间时返回 null
     */
    public Date entryTime(String code, Long poolId) {
        return current.getOrDefault(code, Collections.emptyMap()).get(poolId);
    }

    /**
     * 判断是否为仍有效的基金临时代码
     *
     * @param code 基金主档代码
     * @return true=有效临时代码，false=当前没有有效临时代码登记
     */
    public boolean isTemporaryFund(String code) {
        return temporaryCodes.contains(code);
    }

    /**
     * 判断操作人是否已在查询时间范围内提交过同一调整
     *
     * @param code 基金或股票的主档代码
     * @param poolId 实际目标池 ID
     * @param mode 调入或调出的业务编码
     * @return true=有同代码、同池、同方向的近期申请，false=没有匹配的近期申请
     */
    public boolean hasRecent(String code, Long poolId, String mode) {
        return recent.getOrDefault(code, Collections.emptySet()).contains(poolId + "|" + mode);
    }

    /**
     * 保存批量查询命中的父子池名称及实际投资池
     */
    @Data
    @NoArgsConstructor
    public static class PoolMatch {

        /** Excel 中的父池名称 */
        private String parentPoolName;

        /** Excel 中的子池名称 */
        private String childPoolName;

        /** 命中的池 ID */
        private Long poolId;

        /** 命中的池类型 */
        private String poolType;

        /**
         * 保存 Excel 中填入的父子池名称，供批量匹配
         *
         * @param parentPoolName Excel 原始父池名称
         * @param childPoolName Excel 原始子池名称
         */
        public PoolMatch(String parentPoolName, String childPoolName) {
            this.parentPoolName = parentPoolName;
            this.childPoolName = childPoolName;
        }
    }

    /**
     * 保存目标池清空时读取的在池成员
     */
    @Data
    public static class PoolMember {

        /** 成员所在的目标池 ID */
        private Long poolId;

        /** 成员的基金或股票代码 */
        private String objectCode;
    }

    /**
     * 保存查询返回的一条在池、在途、临时代码或近期申请记录
     */
    @Data
    public static class State {

        /** 基金或股票主档代码 */
        private String objectCode;

        /** 实际投资池 ID */
        private Long poolId;

        /** 在池记录的入池时间 */
        private Date entryTime;

        /**
         * 查询结果类别
         *
         * current=有效在池、pending=待审批、temporary=有效基金临时代码、recent=同一操作人的近期申请
         */
        private String stateType;

        /** 近期申请的调整方向 */
        private String adjustMode;
    }
}
