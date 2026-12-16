package com.znty.rrs.service;

import com.znty.rrs.common.PageResult;
import com.znty.rrs.entity.bo.SysImpTmpChkDetlBo;
import com.znty.rrs.entity.excelimport.ExcelImportCheckReq;
import com.znty.rrs.entity.securitypoolexcelimport.SecurityPoolExcelImportCheckPage.FilterCounts;
import com.znty.rrs.exception.BizException;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import lombok.Data;
import lombok.Getter;

/**
 * 记录证券和主体校验结果的展示位置，按状态翻页时只读取本页的完整快照
 *
 * 位图下标从零开始，对应明细的 sort_no 减一，每个位置只需三个状态位
 * 主键按实际回填值分段记录，其他批次穿插写入时仍能按原顺序定位结果
 */
@Data
class SecurityCheckPageIndex {

    /**
     * 内部只保存当前页主键和统计，读取快照后再组装页面记录
     */
    @Getter
    static class IdPage extends PageResult<Long> {

        /** 搜索范围内的状态数量 */
        private final FilterCounts filterCounts;

        /** 整批状态数量 */
        private final FilterCounts batchCounts;

        /**
         * 构造当前页主键及统计结果
         *
         * @param ids 当前页校验项主键
         * @param total 当前状态下的总条数
         * @param pageIndex 当前页码
         * @param pageSize 每页条数
         * @param filterCounts 搜索范围内的各状态数量
         * @param batchCounts 整批各状态数量
         */
        IdPage(List<Long> ids, int total, int pageIndex, int pageSize, FilterCounts filterCounts, FilterCounts batchCounts) {
            super(ids, total, pageIndex, pageSize);
            this.filterCounts = filterCounts;
            this.batchCounts = batchCounts;
        }
    }

    /** 每段连续主键的起始位置和对应的真实主键 */
    private TreeMap<Integer, Long> firstIds = new TreeMap<>();

    /** 可调整项的位置 */
    private byte[] passed;

    /** 可调整且有调整提示的位置 */
    private byte[] tips;

    /** 同组既有通过又有失败时，组内所有项的位置 */
    private byte[] partial;

    /**
     * 按本次校验顺序记录各个筛选条件命中的位置
     *
     * 执行顺序：
     * 1. 标记可调整项和提示项，收集通过和失败的调整组
     * 2. 对两边都出现的调整组标记全部成员，空分组不参与
     *
     * @param checks 证券或主体校验项
     * @return 本次校验的分页索引
     */
    static SecurityCheckPageIndex build(List<SysImpTmpChkDetlBo> checks) {
        BitSet passed = new BitSet();
        BitSet tips = new BitSet();
        BitSet partial = new BitSet();
        Set<String> passedGroups = new HashSet<>();
        Set<String> failedGroups = new HashSet<>();
        SecurityCheckPageIndex index = new SecurityCheckPageIndex();
        // 1. 旧快照已有主键，新校验统一在批量写入后记录
        for (int i = 0; i < checks.size(); i++) {
            SysImpTmpChkDetlBo check = checks.get(i);
            if (check.getId() != null) {
                index.recordId(i, check.getId());
            }
            if (check.isCanAdjust()) {
                passed.set(i);
                if (check.isAdjustTips()) {
                    tips.set(i);
                }
            }
            String group = check.getAdjustGroupKey();
            if (group != null && !group.isEmpty()) {
                Set<String> groups = check.isCanAdjust() ? passedGroups : failedGroups;
                groups.add(group.toUpperCase(Locale.ROOT));
            }
        }
        // 2. 部分可调整按整组展示，组内各项可以不相邻
        passedGroups.retainAll(failedGroups);
        if (!passedGroups.isEmpty()) {
            for (int i = 0; i < checks.size(); i++) {
                String group = checks.get(i).getAdjustGroupKey();
                if (group != null && passedGroups.contains(group.toUpperCase(Locale.ROOT))) {
                    partial.set(i);
                }
            }
        }
        index.setPassed(passed.toByteArray());
        index.setTips(tips.toByteArray());
        index.setPartial(partial.toByteArray());
        return index;
    }

    /**
     * 记录实际插入的校验项主键
     *
     * 执行顺序：
     * 1. 第一项和主键不连续的项开启新段，连续项沿用上一段
     *
     * @param position 从零开始的展示位置
     * @param id 数据库回填的主键
     */
    void recordId(int position, long id) {
        Map.Entry<Integer, Long> start = firstIds.lastEntry();
        if (start == null || start.getValue() + (position - start.getKey()) != id) {
            firstIds.put(position, id);
        }
    }

    /**
     * 从校验位置还原真实主键
     *
     * @param position 从零开始的展示位置
     * @return 该位置的快照主键
     */
    long resultId(int position) {
        Map.Entry<Integer, Long> start = firstIds.floorEntry(position);
        return start.getValue() + (position - start.getKey());
    }

    /**
     * 将跨页勾选转换成按校验顺序排列的可调整项主键
     *
     * 执行顺序：
     * 1. 根据连续主键段找到勾选或排除的位置，核对主键断点和通过状态
     * 2. 全选时从通过位置中扣除排除项，逐项勾选时只保留指定位置
     *
     * @param ids 逐项勾选或全选后排除的主键
     * @param all 是否默认全选
     * @return 实际勾选的主键
     */
    List<Long> selectedIds(Set<String> ids, boolean all) {
        BitSet eligible = BitSet.valueOf(passed);
        BitSet selected = all ? (BitSet) eligible.clone() : new BitSet();
        // 1. 其他批次可能在两次写入之间插入记录，不能直接用主键减首行主键
        TreeMap<Long, Integer> starts = new TreeMap<>();
        firstIds.forEach((position, id) -> starts.put(id, position));
        for (String value : ids) {
            long id;
            try {
                id = Long.parseLong(value);
            } catch (NumberFormatException e) {
                throw new BizException("提交项与当前校验结果不一致，请重新校验");
            }
            Map.Entry<Long, Integer> start = starts.floorEntry(id);
            if (start == null || !Long.toString(id).equals(value) || id - start.getKey() >= eligible.length()) {
                throw new BizException("提交项与当前校验结果不一致，请重新校验");
            }
            int position = start.getValue() + (int) (id - start.getKey());
            if (!eligible.get(position) || !firstIds.floorKey(position).equals(start.getValue())) {
                throw new BizException("提交项未通过本次校验，请重新选择");
            }
            selected.set(position, !all);
        }
        // 2. 按原始顺序提取实际选择的主键
        List<Long> result = new ArrayList<>(selected.cardinality());
        for (int position = selected.nextSetBit(0); position >= 0; position = selected.nextSetBit(position + 1)) {
            result.add(resultId(position));
        }
        return result;
    }

    /**
     * 按展示顺序取出一页校验项主键
     *
     * 执行顺序：
     * 1. 先统计整批各状态数量，再与本次搜索范围取交集统计命中数量
     * 2. 选出当前按钮的结果，跳过之前各页，按实际插入的主键段还原当前页主键
     *
     * @param req 分页及状态筛选条件
     * @param scope 应用搜索和同组条件后的全部展示位置
     * @param batchSize 本轮校验展开后的总项数
     * @return 当前页的有序主键、筛选总数和各个状态的命中数、整批数
     */
    IdPage queryPage(ExcelImportCheckReq req, BitSet scope, int batchSize) {
        // 1. 先取整批数量，命中全批时两组统计共用同一份结果
        BitSet passedRows = BitSet.valueOf(passed);
        BitSet partialRows = BitSet.valueOf(partial);
        BitSet tipRows = BitSet.valueOf(tips);
        int batchPassed = passedRows.cardinality();
        FilterCounts batchCounts = new FilterCounts(batchSize, batchPassed, batchSize - batchPassed,
                partialRows.cardinality(), tipRows.cardinality());
        int all = scope.cardinality();
        FilterCounts counts = batchCounts;
        if (all != batchSize) {
            passedRows.and(scope);
            partialRows.and(scope);
            tipRows.and(scope);
            int passedCount = passedRows.cardinality();
            counts = new FilterCounts(all, passedCount, all - passedCount,
                    partialRows.cardinality(), tipRows.cardinality());
        }
        // 2. 当前状态只决定返回哪一页明细，不改变其他按钮的计数
        String filter = req.getCheckFilter();
        boolean passedFirstOrder = req.isPassedFirst()
                && (filter == null || filter.isEmpty())
                && !(req.isIncludeGroupItems() && req.hasCheckSearchKeyword());
        int pageSize = req.getPageSize();
        long skip = (req.getPageIndex() - 1L) * pageSize;
        List<Long> ids = new ArrayList<>(pageSize);
        if (passedFirstOrder) {
            // CRMW 全部列表优先展示可调整项，再按原展示顺序拼接不可调整项
            BitSet failedRows = (BitSet) scope.clone();
            failedRows.andNot(passedRows);
            int passedCount = passedRows.cardinality();
            int total = all;
            if (skip < passedCount) {
                // 从可调整位图跳过前序页并采集当前页主键
                collectPageIds(passedRows, skip, pageSize, ids);
                if (ids.size() < pageSize) {
                    // 可调整项不足一页时从不可调整位图补足
                    collectPageIds(failedRows, 0, pageSize, ids);
                }
            } else if (skip < total) {
                // 跳过整段可调整项后，从不可调整位图继续分页
                collectPageIds(failedRows, skip - passedCount, pageSize, ids);
            }
            return new IdPage(ids, total, req.getPageIndex(), pageSize, counts, batchCounts);
        }
        BitSet matches = scope;
        if ("tips".equals(filter)) {
            matches = tipRows;
        } else if ("partial".equals(filter)) {
            matches = partialRows;
        } else if ("passed".equals(filter)) {
            matches = passedRows;
        } else if ("failed".equals(filter)) {
            matches = (BitSet) scope.clone();
            matches.andNot(passedRows);
        }
        int total = matches.cardinality();
        if (skip < total) {
            // 跳过前序页位置并还原当前页主键
            collectPageIds(matches, skip, pageSize, ids);
        }
        return new IdPage(ids, total, req.getPageIndex(), pageSize, counts, batchCounts);
    }

    /**
     * 从命中的位图中跳过前序记录并采集当前页主键
     *
     * 执行顺序：
     * 1. 按位图顺序跳过前 skip 个命中位置
     * 2. 逐个还原真实快照主键直至填满当前页
     *
     * @param matches 命中的展示位置位图
     * @param skip 需要跳过的命中数量
     * @param pageSize 当前页最大条数
     * @param target 接收主键的目标列表
     */
    private void collectPageIds(BitSet matches, long skip, int pageSize, List<Long> target) {
        int position = matches.nextSetBit(0);
        for (long i = 0; i < skip && position >= 0; i++) {
            position = matches.nextSetBit(position + 1);
        }
        while (position >= 0 && target.size() < pageSize) {
            // 按分段主键表还原该位置的真实快照主键
            target.add(resultId(position));
            position = matches.nextSetBit(position + 1);
        }
    }
}
