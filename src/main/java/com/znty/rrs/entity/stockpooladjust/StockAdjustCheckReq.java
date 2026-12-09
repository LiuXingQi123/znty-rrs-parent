package com.znty.rrs.entity.stockpooladjust;

import java.util.List;
import lombok.Data;

/**
 * 股票调库校验请求
 */
@Data
public class StockAdjustCheckReq {

    /** 股票代码 */
    private String stockCode;

    /** 当前用户 ID，用于复核池调整权限 */
    private String currentUserId;

    /** 待校验调库项 */
    private List<CheckItem> items;

    /**
     * 单个调库项
     */
    @Data
    public static class CheckItem {

        /** 目标池 ID */
        private Long targetPoolId;

        /** 目标池名称 */
        private String targetPoolName;

        /** 投资池类型 */
        private String poolType;

        /**
         * 调整方向
         *
         * in=调入、out=调出
         */
        private String adjustMode;

        /** 是否已上传本地股票报告文件（前端传入后在预校验阶段校验研报限制） */
        private Boolean hasReportFile;

        /** 已从报告库选择的股票报告来源附件 ID 列表 */
        private List<Long> reportSourceAttachmentIds;

        /** 是否已上传本地其他材料文件（前端传入后在预校验阶段校验其他材料限制） */
        private Boolean hasMaterialFile;

        /** 已从报告库选择的其他材料来源附件 ID 列表 */
        private List<Long> materialSourceAttachmentIds;
    }
}
