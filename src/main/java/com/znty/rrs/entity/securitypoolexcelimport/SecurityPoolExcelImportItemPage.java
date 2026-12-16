package com.znty.rrs.entity.securitypoolexcelimport;

import com.znty.rrs.common.PageResult;
import java.util.List;
import lombok.Data;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * 证券和主体的原始导入明细分页，附带搜索命中数量和整批数量
 */
@Getter
public class SecurityPoolExcelImportItemPage extends PageResult<SecurityPoolExcelImportItemDto> {

    /** 按代码前缀搜索后、选择状态前的各项数量 */
    private final FilterCounts filterCounts;

    /** 原始导入行的整批数量 */
    private final FilterCounts batchCounts;

    /**
     * 构造原始导入明细分页及状态数量统计
     *
     * @param records 当前页导入明细记录
     * @param pageIndex 当前页码
     * @param pageSize 每页条数
     * @param chkRslt 当前筛选的校验状态
     * @param filterCounts 当前搜索条件命中的各状态数量
     * @param batchCounts 整批各状态数量
     */
    public SecurityPoolExcelImportItemPage(List<SecurityPoolExcelImportItemDto> records, int pageIndex, int pageSize,
            String chkRslt, FilterCounts filterCounts, FilterCounts batchCounts) {
        super(records, filterCounts.countFor(chkRslt), pageIndex, pageSize);
        this.filterCounts = filterCounts;
        this.batchCounts = batchCounts;
    }

    /**
     * 按原始导入行的校验状态统计数量
     */
    @Data
    @NoArgsConstructor
    public static class FilterCounts {

        /** 原始导入行数 */
        private int all;

        /** 待校验行数 */
        private int pending;

        /** 通过行数（仅本次校验通过） */
        private int passed;

        /** 失败行数（仅本次校验失败） */
        private int failed;

        /** 预检失败行数（上传阶段重复或格式异常，未参与本次校验） */
        private int preFailed;

        /**
         * 按总行数、通过数和失败数计算各状态数量
         *
         * @param all 原始导入总行数
         * @param passed 校验通过行数
         * @param failed 校验失败行数
         */
        public FilterCounts(int all, int passed, int failed) {
            this(all, passed, failed, 0);
        }

        /**
         * 按总行数、通过数、本次校验失败数和预检失败数计算各状态数量
         *
         * @param all 原始导入总行数
         * @param passed 校验通过行数
         * @param failed 本次校验失败行数
         * @param preFailed 上传预检失败行数
         */
        public FilterCounts(int all, int passed, int failed, int preFailed) {
            this.all = all;
            this.pending = Math.max(0, all - passed - failed - preFailed);
            this.passed = passed;
            this.failed = failed;
            this.preFailed = preFailed;
        }

        /**
         * 按批次汇总计数和是否已完成校验构造整批状态分布
         *
         * 未校验时批次 failCount 为上传预检失败数；已校验时 passCount 和 failCount 仅统计本次校验批次
         *
         * @param all 原始导入总行数
         * @param passed 批次通过数
         * @param failed 未校验时为预检失败数，已校验时为本次校验失败数
         * @param checkDone 是否已完成校验
         * @return 整批各状态数量
         */
        public static FilterCounts forBatch(int all, int passed, int failed, boolean checkDone) {
            return checkDone ? new FilterCounts(all, passed, failed, 0) : new FilterCounts(all, 0, 0, failed);
        }

        /**
         * 取得未参与本次校验的行数（待校验 + 预检失败）
         *
         * @return 未校验总行数
         */
        public int getUnverified() {
            return pending + preFailed;
        }

        /**
         * 取出当前筛选状态对应的分页总数
         *
         * @param chkRslt 校验状态，空值表示全部，0=待校验、1=通过、2=失败、3=预检失败、unverified=未校验
         * @return 此状态下的原始行数
         */
        private int countFor(String chkRslt) {
            if (chkRslt == null) {
                return all;
            }
            switch (chkRslt) {
                case "0":
                    return pending;
                case "1":
                    return passed;
                case "2":
                    return failed;
                case "3":
                    return preFailed;
                case "unverified":
                    return getUnverified();
                default:
                    return 0;
            }
        }
    }
}
