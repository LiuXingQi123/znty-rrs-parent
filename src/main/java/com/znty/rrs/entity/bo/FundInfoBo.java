package com.znty.rrs.entity.bo;

import com.fasterxml.jackson.annotation.JsonFormat;
import java.math.BigDecimal;
import java.util.Date;
import lombok.Data;

/**
 * 基金基础信息业务对象，对应 rrs_fundinfo
 */
@Data
public class FundInfoBo {

    /** 主键 ID */
    private Long id;

    /** 基金代码 */
    private String fundCode;

    /** 基金全称 */
    private String fundName;

    /** 基金简称 */
    private String fundShortName;

    /** 基金产品类型编码 */
    private String securityType;

    /**
     * 基金状态
     *
     * L=上市、D=退市、N=未上市、U=未知
     */
    private String securityStatus;

    /** 市场编码 */
    private String marketCode;

    /** 币种编码 */
    private String currencyCode;

    /** 成立日期 */
    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss", timezone = "GMT+8")
    private Date establishmentDate;

    /** 上市日期 */
    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss", timezone = "GMT+8")
    private Date listDate;

    /** 退市日期 */
    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss", timezone = "GMT+8")
    private Date delistDate;

    /** 基金管理公司代码 */
    private String fundCompanyCode;

    /** 基金管理公司名称 */
    private String fundCompanyName;

    /**
     * 是否为港股标的
     *
     * 0=否、1=是
     */
    private Integer isH;

    /**
     * 是否属于港股通标的
     *
     * 0=否、1=是
     */
    private Integer isHksc;

    /** 最新单位净值 */
    private BigDecimal latestNav;

    /** 基金经理姓名 */
    private String fundManagerNames;

    /** 基金管理人 */
    private String fundAdministrator;

    /** 基金托管人 */
    private String fundCustodian;

    /** 累计净值 */
    private BigDecimal accumulatedNav;

    /** 投资风格 */
    private String investmentStyle;

    /** 最新交易价格 */
    private BigDecimal tradePrice;

    /** 发行规模（亿元） */
    private BigDecimal issueScale;

    /** 发行期限，保存来源展示值，如：不定期 / 3年 */
    private String issueTerm;

    /** 日万份收益 */
    private BigDecimal dailyTenThousandIncome;

    /** 7日年化收益率(%)，按百分数保存，如：1.25 表示 1.25% */
    private BigDecimal sevenDayAnnualizedYield;

    /** 最新规模（亿元） */
    private BigDecimal latestScale;

    /** 昨收盘价，币种见 currency_code */
    private BigDecimal previousClosePrice;

    /** 折溢价率(%)，正数为溢价 / 负数为折价 */
    private BigDecimal premiumDiscountRate;

    /** 数据日期 */
    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss", timezone = "GMT+8")
    private Date dataDate;

    /** 主档来源系统 */
    private String sourceSystem;

    /**
     * 基金来源
     *
     * official=原始数据（可能含临时代码）、temporary=临时代码占位基金、temp_converted=临时代码转正式基金
     */
    private String securitySource;

    /** 备注 */
    private String memo;

    /**
     * 逻辑删除标志
     *
     * 0=正常、1=已删除
     */
    private Integer isDeleted;

    /** 创建时间 */
    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss", timezone = "GMT+8")
    private Date crteTime;

    /** 记录更新时间 */
    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss", timezone = "GMT+8")
    private Date updtTime;
}
