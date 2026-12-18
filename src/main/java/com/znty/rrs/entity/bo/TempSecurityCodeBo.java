package com.znty.rrs.entity.bo;

import java.util.Date;
import lombok.Data;

/**
 * 临时代码业务对象，对应 rrs_temp_security_code 表
 */
@Data
public class TempSecurityCodeBo {

    /** 主键 ID */
    private Long id;

    /** 证券 ID，新增时生成后保持固定 */
    private String secId;

    /** 临时证券全称 */
    private String tempSecurityFullName;

    /** 临时证券简称 */
    private String tempSecurityShortName;

    /** 临时证券代码 */
    private String tempSecurityCode;

    /** 临时证券市场 */
    private String tempSecurityMarket;

    /** 临时证券类型 */
    private String tempSecurityType;

    /** 临时缓释凭证代码 */
    private String tempMitigationCode;

    /** 临时关联主体代码（wind_compintroduction.COMP_ID） */
    private String tempCompanyCode;

    /** 临时关联主体名称快照 */
    private String tempCompanyNameSnapshot;

    /** 临时 ABS 实际发行人代码（仅临时证券类型为 abs 时有值） */
    private String tempAbsIssuerCode;

    /** 临时 ABS 实际发行人名称快照（仅临时证券类型为 abs 时有值） */
    private String tempAbsIssuer;

    /** 临时 ABS 权益人代码（仅临时证券类型为 abs 时有值） */
    private String tempRightsHolderCode;

    /** 临时 ABS 权益人名称快照（仅临时证券类型为 abs 时有值） */
    private String tempRightsHolder;

    /** 临时发行日期 */
    private Date tempIssueDate;

    /** 临时到期日期 */
    private Date tempMaturityDate;

    /**
     * 是否担保
     *
     * 0=否、1=是
     */
    private Integer guarantFlag;

    /** 担保人主体代码 */
    private String guarantorId;

    /** 担保人名称快照 */
    private String guarantor;

    /**
     * 是否永续
     *
     * 0=否、1=是
     */
    private Integer yxFlag;

    /**
     * 是否次级
     *
     * 0=否、1=是
     */
    private Integer cjFlag;

    /**
     * 是否私募
     *
     * 0=否、1=是
     */
    private Integer privateFlag;

    /**
     * 是否含权
     *
     * 0=否、1=是
     */
    private Integer inrightFlag;

    /**
     * 是否回售
     *
     * 0=否、1=是
     */
    private Integer repurchaseFlag;

    /**
     * 是否赎回
     *
     * 0=否、1=是
     */
    private Integer redemptionFlag;

    /**
     * 是否标准信用债
     *
     * 0=否、1=是
     */
    private Integer stdCreditFlag;

    /** 发行人 / ABS 权益人名称（用于写入临时证券占位主档 issuer） */
    private String issuer;

    /** 发行人 / ABS 权益人代码（用于写入临时证券占位主档 issuer_code） */
    private String issuerCode;

    /** ABS 实际发行人名称（用于写入临时证券占位主档 abs_issuer，非 ABS 为空） */
    private String absIssuer;

    /** ABS 实际发行人代码（用于写入临时证券占位主档 abs_issuer_code，非 ABS 为空） */
    private String absIssuerCode;

    /** 主体内评分（用于写入临时证券占位主档） */
    private String innerIssuerRating;

    /** 担保人主体内评分（用于写入临时证券占位主档） */
    private String innerGuarantorRating;

    /** 证券期限（展示串，写入临时证券占位主档 date_exists_str） */
    private String dateExistsStr;

    /** 正式证券名称 */
    private String securityName;

    /** 正式证券代码 */
    private String securityCode;

    /** 正式证券市场 */
    private String securityMarket;

    /** 正式证券类型 */
    private String securityType;

    /** 证券来源 */
    private String securitySource;

    /** 业务更新时间 */
    private Date updateTime;

    /** 状态 */
    private String status;

    /** 是否删除 */
    private Integer isDeleted;

    /**
     * 操作来源
     *
     * manual=人工、job=定时任务、other=其他
     */
    private String oprtSource;

    /** 备注 */
    private String memo;

    /** 创建时间 */
    private Date crteTime;

    /** 更新时间 */
    private Date updtTime;

    /** 替换日志表名 */
    private String replaceTableName;

    /** 替换日志记录 ID */
    private Long replaceRecordId;

    /** 替换状态 */
    private String replaceStatus;

    /** 取消发行日期，格式 yyyyMMdd */
    private String cancelDate;
}
