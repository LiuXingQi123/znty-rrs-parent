package com.znty.rrs.entity.crmwpooladjust;


import com.znty.rrs.entity.securitypooladjust.RatingCompanySelectionReq;

import com.znty.rrs.entity.bo.SecurityInfoBo;
import com.znty.rrs.entity.common.SecurityMarketDto;
import lombok.Data;

import java.util.List;

/**
 * CRMW池调整提交请求
 */
@Data
public class CrmwPoolAdjustSubmitReq {

    /** 页面已选评级主体，直接复用名称及内外评 */
    private RatingCompanySelectionReq selectedRatingCompany;

    /** 证券代码 */
    private String securityCode;

    /** 批量或导入校验确认的同券调库代码，人工单笔由后端复核同券范围 */
    private List<SecurityMarketDto> relatedMarketCodes;

    /** 证券简称 */
    private String securityShortName;

    /** 证券类型 */
    private String securityType;

    /** CRMW名称 */
    private String crmwName;

    /** CRMW 证券代码 */
    private String crmwScode;

    /** CRMW 证券类型 */
    private String crmwStype;

    /** 调整类型 */
    private String adjustType;

    /** 调整原因 */
    private String adjustReason;

    /** 调整意见 */
    private String adjustAdvice;

    /**
     * 是否放开规则
     *
     * true=是、false=否，未传时为 null
     */
    private Boolean releaseRules;

    /** 证券基础信息 */
    private SecurityInfoBo securityInfo;

    /** 当前选择的担保人 Wind 主体代码 */
    private String guarantorCode;

    /** ABS 当前选中的权益人主体代码 */
    private String rightsHolderCode;

    /** ABS 当前选中的自选权益人主体代码 */
    private String selfSelectedRightsHolderCode;

    /** ABS 普通权益人名称，由后端校验后回填 */
    private String absOriginatorName;

    /** ABS 自选权益人名称，由后端校验后回填 */
    private String companySelector;

    /** 调整人 ID */
    private String adjusterId;

    /** 调整人名称 */
    private String adjusterName;

    /** 调库明细列表 */
    private List<AdjustItem> items;

    /**
     * 单条调库明细
     */
    @Data
    public static class AdjustItem {

        /** 实际标的证券代码；未传时使用请求级主券代码 */
        private String securityCode;

        /** 实际标的证券简称 */
        private String securityShortName;

        /** 实际标的证券类型 */
        private String securityType;

        /** 目标投资池 ID */
        private Long targetPoolId;

        /** 目标投资池名称 */
        private String targetPoolName;

        /** 投资池类型 */
        private String poolType;

        /**
         * 调整模式
         *
         * 取值为调入、调出
         */
        private String adjustMode;

        /**
         * 调整项来源
         *
         * manual=手工、linkage=联动、mutex=互斥、related=关联
         */
        private String itemTag;

        /** 调库分组 Key：手工项及其触发的联动、互斥、关联项共用 */
        private String adjustGroupKey;

        /** 本次选择的流程 ID */
        private Long flowId;

        /** 本次选择的流程 Key */
        private String flowKey;

        /** 本次选择的流程类型 */
        private String flowType;

        /** 调整说明 */
        private String adjustmentNote;

        /** 信评报告附件在 multipart 文件数组中的下标 */
        private List<Integer> creditReportFileIndexes;

        /** 其他材料附件在 multipart 文件数组中的下标 */
        private List<Integer> materialFileIndexes;

        /** 需要复制为信评报告附件的报告库附件 ID */
        private List<Long> creditReportSourceAttachmentIds;

        /** 需要复制为其他材料附件的报告库附件 ID */
        private List<Long> materialSourceAttachmentIds;
    }
}
