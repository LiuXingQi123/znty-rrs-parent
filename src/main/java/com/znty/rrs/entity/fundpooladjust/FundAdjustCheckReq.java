package com.znty.rrs.entity.fundpooladjust;

import java.math.BigDecimal;
import java.util.List;
import lombok.Data;

/**
 * 基金调库校验请求
 */
@Data
public class FundAdjustCheckReq {

    /** 基金代码 */
    private String fundCode;

    /** 当前用户 ID，传入时同步核对目标池调整权限 */
    private String currentUserId;

    /** 基金评分，传入时按目标池评分限制校验 */
    private BigDecimal fundScore;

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

        /** 是否已上传本地基金报告文件（前端传入后在预校验阶段校验研报限制） */
        private Boolean hasReportFile;

        /** 已从报告库选择的基金报告来源附件 ID 列表 */
        private List<Long> reportSourceAttachmentIds;

        /** 是否已上传本地其他材料文件（前端传入后在预校验阶段校验其他材料限制） */
        private Boolean hasMaterialFile;

        /** 已从报告库选择的其他材料来源附件 ID 列表 */
        private List<Long> materialSourceAttachmentIds;
    }
}
