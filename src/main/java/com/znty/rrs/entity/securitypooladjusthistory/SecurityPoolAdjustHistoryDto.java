package com.znty.rrs.entity.securitypooladjusthistory;

import com.fasterxml.jackson.annotation.JsonFormat;
import lombok.Data;

import java.util.Date;

/**
 * 证券池调整历史列表 DTO，用于调整历史查询页面展示调整记录的关键信息
 */
@Data
public class SecurityPoolAdjustHistoryDto {

    /** 记录 ID */
    private Long id;

    /** 调库记录 ID（与 id 同值，供跳转详情使用） */
    private Long adjustLogId;

    /** 证券代码 */
    private String securityCode;

    /** 证券简称 */
    private String securityShortName;

    /** 证券类型编码 */
    private String securityType;

    /** 证券类型名称（关联 dict_security_type 表） */
    private String securityTypeName;

    /** 发行主体名称 */
    private String issuer;

    /** 主体编码 */
    private String issuerCode;

    /** 证券全称 */
    private String fullName;

    /**
     * 是否 ABS
     *
     * 1=是、0=否
     */
    private Integer absFlag;

    /**
     * 是否担保
     *
     * 1=是、0=否
     */
    private Integer guarantFlag;

    /**
     * 是否永续
     *
     * 1=是、0=否
     */
    private Integer yxFlag;

    /**
     * 是否次级
     *
     * 1=是、0=否
     */
    private Integer cjFlag;

    /**
     * 是否私募
     *
     * 1=是、0=否
     */
    private Integer privateFlag;

    /** 发行方式 */
    private String issueType;

    /** 内部分类 */
    private String innerClass;

    /**
     * 是否含权
     *
     * 1=是、0=否
     */
    private Integer inrightFlag;

    /**
     * 是否可赎回
     *
     * 1=是、0=否
     */
    private Integer redemptionFlag;

    /**
     * 可回售性
     *
     * 1=是、0=否
     */
    private Integer repurchaseFlag;

    /**
     * 是否标准信用债
     *
     * 1=是、0=否、null=未判定
     */
    private Integer stdCreditFlag;

    /** 调整类型（手工调整、联动调整等） */
    private String adjustType;

    /**
     * 调整方向
     *
     * 取值为调入、调出
     */
    private String adjustMode;

    /** 投资池路径名称（父级/子级 格式，如"信用债大库/一级库"） */
    private String targetPoolPath;

    /** 目标投资池 ID */
    private Long targetPoolId;

    /** 调库批次号 */
    private String adjustBatchNo;

    /** 投资池类型 */
    private String poolType;

    /**
     * 审核状态码
     *
     * -1=无效、00=流程中、11=驳回待修改、20=审批通过、21=审批驳回、32=O32 自动审批预留、99=发起人已撤回
     */
    private String auditStatus;

    /** 调整人名称 */
    private String adjusterName;

    /** 调整原因 */
    private String adjustReason;

    /** 提交时间 */
    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss", timezone = "GMT+8")
    private Date submitTime;
}
