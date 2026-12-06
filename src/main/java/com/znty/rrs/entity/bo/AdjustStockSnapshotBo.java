package com.znty.rrs.entity.bo;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.math.BigDecimal;
import java.util.Date;
import lombok.Data;

/**
 * 股票调库信息快照业务对象，对应 ip_adjust_stock_snapshot
 */
@Data
public class AdjustStockSnapshotBo {

    /** 主键 ID */
    private Long id;

    /** 关联股票调库日志 ID */
    private Long adjustLogId;

    /** 提交人 ID */
    private String submitterId;

    /** 本条快照提交时间 */
    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss", timezone = "GMT+8")
    private Date submitTime;

    /** 股票代码 */
    private String stockCode;

    /** 股票名称 */
    private String stockName;

    /** 股票简称 */
    private String stockShortName;

    /** 所属行业编码 */
    private String industryCode;

    /** 所属行业名称 */
    private String industryName;

    /** 证券类型编码 */
    private String securityType;

    /**
     * 证券状态
     *
     * L=上市、N=未上市、D=退市、U=未知
     */
    private String securityStatus;

    /** 市场编码 */
    private String marketCode;

    /** 报价币种编码 */
    private String currencyCode;

    /** 上市日期 */
    @JsonFormat(pattern = "yyyy-MM-dd", timezone = "GMT+8")
    private Date listDate;

    /** 退市日期 */
    @JsonFormat(pattern = "yyyy-MM-dd", timezone = "GMT+8")
    private Date delistDate;

    /** 昨收价格 */
    private BigDecimal previousClosePrice;

    /** 最高价格 */
    private BigDecimal highPrice;

    /** 最低价格 */
    private BigDecimal lowPrice;

    /** 平均价格 */
    private BigDecimal averagePrice;

    /** 换手率 */
    private BigDecimal turnoverRate;

    /** 交易总量（手） */
    private BigDecimal tradeVolume;

    /** 当日成交金额（万） */
    private BigDecimal tradeMarketValue;

    /** 总股本（百万） */
    private BigDecimal totalShares;

    /** 总市值（百万） */
    private BigDecimal totalMarketValue;

    /** 流通 A 股（百万） */
    private BigDecimal circulatingAShares;

    /** A 股市值（百万） */
    @JsonProperty("aShareMarketValue")
    private BigDecimal aShareMarketValue;

    /** 最新研究评级快照 */
    private String latestRating;

    /** 上次研究评级快照 */
    private String previousRating;

    /** 行情数据日期 */
    @JsonFormat(pattern = "yyyy-MM-dd", timezone = "GMT+8")
    private Date dataDate;

    /**
     * 逻辑删除标志
     *
     * 0=正常、1=已删除
     */
    private Integer isDeleted;

    /** 创建时间 */
    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss", timezone = "GMT+8")
    private Date crteTime;

    /** 修改时间 */
    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss", timezone = "GMT+8")
    private Date updtTime;
}
