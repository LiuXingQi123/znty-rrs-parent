package com.znty.rrs.entity.forbiddenabspooladjust;

import com.znty.rrs.entity.bo.SecurityInfoBo;

import com.znty.rrs.entity.securitypooladjust.RatingCompanySelectionReq;

import lombok.Data;

import java.util.List;

/**
 * ABS禁投池调库校验请求
 */
@Data
public class ForbiddenAbsPoolAdjustCheckReq {

    /** 页面已加载的证券详情，直接供本次查询或校验使用 */
    private SecurityInfoBo securityInfo;

    /** 页面已选评级主体，直接复用名称及内外评 */
    private RatingCompanySelectionReq selectedRatingCompany;

    /** 证券代码 */
    private String securityCode;

    /** 证券简称 */
    private String securityShortName;

    /** 证券类型 */
    private String securityType;

    /** 基金评分（基金证券调入校验用，前端传入；空则跳过基金评分校验） */
    private String fundRate;

    /** 前端选中的担保人代码（多担保人时下拉二选一；用于简易流程第⑤条件担保人评级下调判断，空表示无担保人、未选中） */
    private String guarantorCode;

    /** 当前选中的权益人主体代码 */
    private String rightsHolderCode;

    /** 当前选中的自选权益人主体代码 */
    private String selfSelectedRightsHolderCode;

    /** 是否放开主体债入库矩阵规则 */
    private boolean releaseRules;

    /** 待校验的调库项列表 */
    private List<CheckItem> items;

    /**
     * 单个调库项
     */
    @Data
    public static class CheckItem {

        /** 目标投资池 ID */
        private Long targetPoolId;

        /** 目标投资池名称（前端原始名，备用） */
        private String targetPoolName;

        /** 投资池类型 */
        private String poolType;

        /**
         * 调整方向
         *
         * 取值为调入、调出
         */
        private String adjustMode;

        /** 是否已上传本地信评报告文件（前端传入后在预校验阶段校验研报限制） */
        private Boolean hasCreditReportFile;

        /** 已从报告库选择的信评报告来源附件 ID 列表 */
        private List<Long> creditReportSourceAttachmentIds;

        /** 是否已上传本地其他材料文件（前端传入后在预校验阶段校验其他材料限制） */
        private Boolean hasMaterialFile;

        /** 已从报告库选择的其他材料来源附件 ID 列表 */
        private List<Long> materialSourceAttachmentIds;
    }
}
