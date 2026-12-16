package com.znty.rrs.entity.securitypoolexcelimport;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.znty.rrs.common.PageResult;
import java.util.List;
import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * 证券和主体校验结果分页，附带整批和当前搜索范围内的状态数量
 */
@Getter
public class SecurityPoolExcelImportCheckPage extends PageResult<ObjectNode> {

    /** 应用关键词和同组范围后、选择状态前的各项数量 */
    private final FilterCounts filterCounts;

    /** 当前校验批次各状态的总量 */
    private final FilterCounts batchCounts;

    /**
     * 构造校验结果分页及状态数量统计
     *
     * @param records 当前页校验结果记录
     * @param total 当前状态下的总条数
     * @param pageIndex 当前页码
     * @param pageSize 每页条数
     * @param filterCounts 当前搜索范围内的各状态数量
     * @param batchCounts 当前校验批次的整批各状态数量
     */
    public SecurityPoolExcelImportCheckPage(List<ObjectNode> records, long total, int pageIndex, int pageSize,
            FilterCounts filterCounts, FilterCounts batchCounts) {
        super(records, total, pageIndex, pageSize);
        this.filterCounts = filterCounts;
        this.batchCounts = batchCounts;
    }

    /**
     * 校验结果筛选按钮的数量，部分可调整和有提示的数量可与其他状态重叠
     */
    @Getter
    @AllArgsConstructor
    public static class FilterCounts {

        /** 全部校验项数 */
        private final int all;

        /** 可调整项数 */
        private final int passed;

        /** 不可调整项数 */
        private final int failed;

        /** 所属组部分可调整的项数 */
        private final int partial;

        /** 可调整且有提示的项数 */
        private final int tips;
    }
}
