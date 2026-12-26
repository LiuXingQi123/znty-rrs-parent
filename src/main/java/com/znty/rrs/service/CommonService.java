package com.znty.rrs.service;

import com.znty.rrs.common.enums.MarketCode;
import com.znty.rrs.entity.common.CommonReq;
import com.znty.rrs.entity.securitypooladjust.RelatedRatingCompanyDto;
import com.znty.rrs.entity.common.GuarantorGradeDto;
import com.znty.rrs.entity.common.GuarantorGradeReq;
import com.znty.rrs.mapper.CommonMapper;
import com.znty.rrs.entity.common.PoolTreeDto;
import org.springframework.stereotype.Service;

import javax.annotation.Resource;
import java.util.List;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/**
 * 提供业务页面共用的投资池、市场和关联主体查询
 *
 * 投资池树结合用户权限和页面筛选保留匹配节点，补齐父节点以便页面完整展开路径
 * 支持查询证券的担保人等关联主体及其最新内评分，ABS 相关候选由 {@link AbsIdentityService} 保存供后续使用
 */
@Service
public class CommonService {

    /** 公共查询数据访问组件 */
    @Resource
    private CommonMapper commonMapper;

    /** ABS 候选复用 */
    @Resource
    private AbsIdentityService absIdentityService;

    /** 投资池业务服务 */
    @Resource
    private InvestmentPoolService investmentPoolService;

    /**
     * 查询投资市场共用代码；同券关联和投资池配置校验使用同一枚举
     *
     * 执行顺序：
     * 1. 查询代码列表
     *
     * @return 市场代码列表
     */
    public List<String> queryMarketCodeList() {
        return MarketCode.queryCodeList();
    }

    /**
     * 查询投资池树节点列表
     *
     * 当 filterByBusinessDomain 为 true 时，先按当前用户业务域过滤投资池大类（管理员查看全部）
     *
     * 执行顺序：
     * 1. 如开启业务域过滤，按当前用户可见业务域筛选节点，无权限时直接返回空列表
     * 2. 如指定 permissionType，查询当前用户拥有的对应投资池权限并补齐祖先
     * 3. 权限裁剪后再按投资池大类、品种或池编码收窄，祖先只从仍可见的节点里补
     *
     * @param req 公共查询请求
     * @return 投资池树节点列表，poolName 为节点名称，poolFullName 为全路径名称
     */
    public List<PoolTreeDto> queryPoolTreeList(CommonReq req) {
        if (req == null) {
            req = new CommonReq();
        }
        List<PoolTreeDto> nodes = commonMapper.queryPoolTreeList(req);
        // 1. 如开启业务域过滤，按当前用户可见的业务域筛选投资池大类
        if (Boolean.TRUE.equals(req.getFilterByBusinessDomain())) {
            Set<String> allowedCategories = investmentPoolService.resolveAllowedPoolCategories(req.getCurrentUserId());
            if (allowedCategories.isEmpty()) {
                return new ArrayList<>();
            }
            List<PoolTreeDto> domainFiltered = new ArrayList<>();
            for (PoolTreeDto node : nodes) {
                if (allowedCategories.contains(node.getPoolCategory())) {
                    domainFiltered.add(node);
                }
            }
            nodes = domainFiltered;
        }
        if (req.getPermissionType() == null || req.getPermissionType().trim().isEmpty()) {
            // 按投资池大类、投资品种或投资池编码收窄可选树，并保留命中节点的祖先
            return retainRequestedPools(nodes, req);
        }
        // 2. 查询当前用户拥有的指定类型投资池权限
        Set<Long> permittedIds = investmentPoolService.queryPermittedPoolIdsByUser(
                req.getCurrentUserId(), req.getPermissionType());
        if (permittedIds == null) {
            // 管理员不做权限裁剪，仍按投资池大类、品种或池编码收窄
            return retainRequestedPools(nodes, req);
        }
        Map<Long, PoolTreeDto> nodeMap = new HashMap<>();
        for (PoolTreeDto node : nodes) {
            nodeMap.put(node.getId(), node);
        }
        Set<Long> retainedIds = new HashSet<>();
        for (Long poolId : permittedIds) {
            PoolTreeDto current = nodeMap.get(poolId);
            while (current != null && retainedIds.add(current.getId())) {
                current = nodeMap.get(current.getParentId());
            }
        }
        List<PoolTreeDto> filtered = new ArrayList<>();
        for (PoolTreeDto node : nodes) {
            if (retainedIds.contains(node.getId())) {
                filtered.add(node);
            }
        }
        // 3. 权限裁剪后再按投资池大类、品种或池编码收窄，祖先只从仍可见的节点里补
        return retainRequestedPools(filtered, req);
    }

    /**
     * 按投资池大类、投资品种、精确池编码或子树根编码保留节点，并补齐命中节点的祖先
     *
     * 执行顺序：
     * 1. 去掉空白编码；空集合表示对应维度不参与过滤
     * 2. 四个条件都没传时保持原树，开放日等未收窄的页面不受影响
     * 3. 按 id 建索引，后面才能沿 parentId 补祖先
     * 4. 精确池编码与子树根编码取并集，再与大类、品种维度取交集；节点已按 sort_path 从父到子有序，单遍遍历即可向下传播子树命中
     * 5. 父级自己可以不直接命中，只要下级命中就留下，树才还能展开
     * 6. 按原查询顺序输出，不打乱 outer_sort / inner_sort
     *
     * @param nodes 当前可见的投资池树节点
     * @param req 公共查询请求
     * @return 收窄后的节点列表；未传大类、品种、精确池编码和子树根编码时原样返回
     */
    private List<PoolTreeDto> retainRequestedPools(List<PoolTreeDto> nodes, CommonReq req) {
        if (nodes == null || nodes.isEmpty()) {
            return nodes == null ? new ArrayList<PoolTreeDto>() : nodes;
        }
        // 1. 去掉空白编码；空集合表示对应维度不参与过滤
        Set<String> poolCategories = normalizeCodes(req.getIncludePoolCategories());
        // 去掉空白编码，得到投资品种匹配集合
        Set<String> varietyCodes = normalizeCodes(req.getIncludeVarietyCodes());
        // 去掉空白编码，得到精确匹配用的编码集合
        Set<String> poolCodes = normalizeCodes(req.getIncludePoolCodes());
        // 去掉空白编码，得到需要向下展开的子树根编码集合
        Set<String> subtreePoolCodes = normalizeCodes(req.getIncludeSubtreePoolCodes());
        // 2. 四个条件都没传时保持原树，开放日等未收窄的页面不受影响
        if (poolCategories.isEmpty() && varietyCodes.isEmpty() && poolCodes.isEmpty() && subtreePoolCodes.isEmpty()) {
            return nodes;
        }
        // 3. 按 id 建索引，后面才能沿 parentId 补祖先
        Map<Long, PoolTreeDto> nodeMap = new HashMap<>();
        for (PoolTreeDto node : nodes) {
            nodeMap.put(node.getId(), node);
        }
        // 4. 精确池编码与子树根编码取并集，再与大类、品种维度取交集；节点按 sort_path 从父到子有序，单遍遍历即可命中子孙
        boolean noPoolCodeFilter = poolCodes.isEmpty() && subtreePoolCodes.isEmpty();
        Set<Long> subtreeMatchedIds = new HashSet<>();
        Set<Long> matchedIds = new HashSet<>();
        for (PoolTreeDto node : nodes) {
            boolean inSubtree = subtreePoolCodes.contains(node.getPoolCode())
                    || subtreeMatchedIds.contains(node.getParentId());
            if (inSubtree) {
                subtreeMatchedIds.add(node.getId());
            }
            boolean categoryMatched = poolCategories.isEmpty() || poolCategories.contains(node.getPoolCategory());
            // 判断该节点的投资品种是否命中请求
            boolean varietyMatched = varietyCodes.isEmpty() || containsAnyVariety(node.getVarietyCodes(), varietyCodes);
            boolean poolCodeMatched = noPoolCodeFilter
                    || poolCodes.contains(node.getPoolCode())
                    || inSubtree;
            if (categoryMatched && varietyMatched && poolCodeMatched) {
                matchedIds.add(node.getId());
            }
        }
        // 5. 父级自己可以不直接命中，只要下级命中就留下，树才还能展开
        Set<Long> retainedIds = new HashSet<>();
        for (Long poolId : matchedIds) {
            PoolTreeDto current = nodeMap.get(poolId);
            while (current != null && retainedIds.add(current.getId())) {
                current = nodeMap.get(current.getParentId());
            }
        }
        // 6. 按原查询顺序输出，不打乱 outer_sort / inner_sort
        List<PoolTreeDto> filtered = new ArrayList<>();
        for (PoolTreeDto node : nodes) {
            if (retainedIds.contains(node.getId())) {
                filtered.add(node);
            }
        }
        return filtered;
    }

    /**
     * 去掉空白编码，得到精确匹配用的编码集合
     *
     * 执行顺序：
     * 1. 跳过空值及仅含空白的编码，按原顺序收集去掉首尾空白后的不同编码
     *
     * @param codes 前端传入的编码列表
     * @return 去空白后的编码集合
     */
    private Set<String> normalizeCodes(List<String> codes) {
        Set<String> normalized = new LinkedHashSet<>();
        if (codes == null) {
            return normalized;
        }
        for (String code : codes) {
            // 池编码和品种编码都按去空白后的原值精确匹配
            if (code != null && !code.trim().isEmpty()) {
                normalized.add(code.trim());
            }
        }
        return normalized;
    }

    /**
     * 判断投资品种 JSON 是否包含任一目标编码
     *
     * 执行顺序：
     * 1. 投资品种或目标编码为空时直接判为不匹配
     * 2. 逐个查找带双引号的完整编码，任一命中即返回
     *
     * @param varietyCodes 投资品种 JSON 数组字符串
     * @param expectedCodes 目标品种编码
     * @return true=包含至少一个目标品种编码，false=未包含目标品种编码
     */
    private boolean containsAnyVariety(String varietyCodes, Set<String> expectedCodes) {
        if (varietyCodes == null || varietyCodes.isEmpty() || expectedCodes == null || expectedCodes.isEmpty()) {
            return false;
        }
        for (String code : expectedCodes) {
            // variety_codes 是 JSON 数组，带引号匹配，避免 bond 命中其他编码的子串
            if (varietyCodes.contains("\"" + code + "\"")) {
                return true;
            }
        }
        return false;
    }

    /**
     * 批量查询证券的四类关系主体及其最新主体内评分
     *
     * 执行顺序：
     * 1. 按去重后的 Wind 证券代码一次性查询四类关系主体及最新内评
     * 2. 批量查询证券的四类关系主体及其最新主体内评分
     *
     * @param req Wind 证券代码列表
     * @return 担保人、差额支付承诺人、权益相关主体、原始权益人，缺少评级时字段保持为空
     */
    public List<GuarantorGradeDto> queryGuarantorGradeList(GuarantorGradeReq req) {
        if (req == null || req.getSecurityCodes() == null || req.getSecurityCodes().isEmpty()) {
            return new ArrayList<>();
        }
        Set<String> normalizedCodes = new LinkedHashSet<>();
        for (String securityCode : req.getSecurityCodes()) {
            if (securityCode != null && !securityCode.trim().isEmpty()) {
                normalizedCodes.add(securityCode.trim());
            }
        }
        if (normalizedCodes.isEmpty()) {
            return new ArrayList<>();
        }
        // 按去重后的 Wind 证券代码一次性查询四类关系主体及最新内评
        List<GuarantorGradeDto> rows = commonMapper.queryGuarantorGradeList(new ArrayList<>(normalizedCodes));
        Map<String, List<RelatedRatingCompanyDto>> candidates = new HashMap<>();
        for (GuarantorGradeDto row : rows) {
            RelatedRatingCompanyDto candidate = new RelatedRatingCompanyDto();
            candidate.setSecurityCode(row.getSecurityCode());
            candidate.setCompanyCode(row.getWindcode());
            candidate.setCompanyName(row.getWindname());
            candidate.setInnerRating(row.getTotalScore());
            candidate.setRatingTime(row.getTs());
            candidate.setRelationTypeCode(row.getGuarantorTypeCode());
            candidate.setRatingBondissuer(row.getRatingBondissuer());
            candidate.setRatingBondissuerAgency(row.getRatingBondissuerAgency());
            candidates.computeIfAbsent(row.getSecurityCode(), key -> new ArrayList<>()).add(candidate);
        }
        for (String code : normalizedCodes) {
            absIdentityService.rememberRelated(code, candidates.get(code));
        }
        return rows;
    }

    /**
     * 查询当前证券下指定的合格担保人及其最新主体内评分
     *
     * 执行顺序：
     * 1. 复用按证券查询，保证页面展示与调库规则使用同一套担保人关系口径
     *
     * @param securityCode 证券 Wind 代码
     * @param guarantorCode 担保人主体代码
     * @return 当前证券下的合格担保人及其最新主体内评分；不存在时返回 null
     */
    public GuarantorGradeDto queryGuarantorGrade(String securityCode, String guarantorCode) {
        if (securityCode == null || securityCode.trim().isEmpty()
                || guarantorCode == null || guarantorCode.trim().isEmpty()) {
            return null;
        }
        List<String> securityCodes = new ArrayList<>();
        securityCodes.add(securityCode.trim());
        // 复用按证券查询，保证页面展示与调库规则使用同一套担保人关系口径
        List<GuarantorGradeDto> records = commonMapper.queryGuarantorGradeList(securityCodes);
        String selectedCode = guarantorCode.trim();
        for (GuarantorGradeDto record : records) {
            if (selectedCode.equals(record.getWindcode())) {
                return record;
            }
        }
        return null;
    }
}
