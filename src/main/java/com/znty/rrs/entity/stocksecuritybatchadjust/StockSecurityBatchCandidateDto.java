package com.znty.rrs.entity.stocksecuritybatchadjust;

import com.fasterxml.jackson.annotation.JsonIgnore;
import lombok.Data;
import com.znty.rrs.entity.bo.SecurityInfoBo;
import com.znty.rrs.entity.securitypooladjust.SelfSelectedRightsHolderDto;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/**
 * 存量证券批量调整候选证券返回对象
 */
@Data
public class StockSecurityBatchCandidateDto {

    /** 在库或在途占用的 ABS 主体，全部出清后为空 */
    private SecurityInfoBo absIdentity;

    /** ABS 实际发行人展示用评级（未选权益人时仅前端展示，不参与信用债大库矩阵判定） */
    private SelfSelectedRightsHolderDto absIssuerRating;

    /** 证券代码 */
    private String securityCode;

    /** 证券简称 */
    private String securityShortName;

    /** 证券类型 */
    private String securityType;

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

    /**
     * 市场编码列表
     *
     * SSE=上海证券交易所、SZSE=深圳证券交易所、NIB=银行间市场、BSE=北京证券交易所、COMPANY=主体、OTC=场外市场、
     * HKEX=香港交易所、QDII=其他 QDII 市场、JWCW=JWCW 市场、UNKNOWN=未知、OTHER=其他
     */
    private List<String> marketCodes = new ArrayList<>();

    /** SQL 查询返回的市场编码文本 */
    @JsonIgnore
    private String marketCodeText;

    /** 发行人 */
    private String issuer;

    /** 主体编码 */
    private String issuerCode;

    /** 证券全称 */
    private String fullName;

    /** 证券评级 */
    private String ratingBond;

    /** 主体评级 */
    private String ratingBondissuer;

    /** 主体内评分 */
    private String innerIssuerRating;

    /** 担保人（名称，多担保人逗号分隔） */
    private String guarantor;

    /** 担保人ID（代码，多担保人逗号分隔，与 guarantor 按位置配对） */
    private String guarantorId;

    /** 担保人主体内评分 */
    private String innerGuarantorRating;

    /** 到期日期 */
    private String maturityDate;

    /** 剩余期限（天），对应 rrs_securityinfo.date_exists；业务校验仍用天数 */
    private BigDecimal dateExists;

    /** 证券期限（展示串），对应 rrs_securityinfo.date_exists_str */
    private String dateExistsStr;
}
