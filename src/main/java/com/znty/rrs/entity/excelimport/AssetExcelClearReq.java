package com.znty.rrs.entity.excelimport;

import java.math.BigDecimal;
import java.util.List;
import lombok.Data;

/**
 * 基金和股票独立清空目标池请求
 */
@Data
public class AssetExcelClearReq {

    /** 已勾选的目标池 ID */
    private List<Long> poolIds;

    /**
     * 是否跳过校验直接清库
     *
     * true=跳过校验直接清库、false=按原规则校验后清库（默认）
     */
    private Boolean skipValidation;

    /** 操作人 ID */
    private String currentUserId;

    /** 操作人姓名 */
    private String currentUserName;

    /** 基金清空项共用的评分 */
    private BigDecimal clearFundScore;

    /** 基金清空项共用的投资类型 */
    private String clearFundInvestmentType;

    /** 基金清空项共用的风管领导审批选项 */
    private Integer clearNeedRiskLeaderApproval;
}
