package com.znty.rrs.entity.stocksecuritybatchadjust;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.znty.rrs.common.PageRequest;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.util.List;

/**
 * 存量证券批量调整查询请求对象
 */
@Data
@EqualsAndHashCode(callSuper = true)
public class StockSecurityBatchAdjustReq extends PageRequest {

    /** 当前用户 ID，1 视为管理员 */
    private String currentUserId;

    /** 投资池 ID 筛选列表 */
    private List<Long> poolIds;

    /** 目标投资池 ID */
    private Long poolId;

    /**
     * 调整方向
     *
     * in=调入、out=调出
     */
    private String direction;

    /** 证券代码（模糊） */
    private String securityCode;

    /** 证券简称（模糊） */
    private String securityShortName;

    /** 证券全称（模糊搜索） */
    private String securityFullName;

    /** 主体编码（模糊搜索） */
    private String issuerCode;

    /**
     * 市场编码列表
     *
     * SSE=上海证券交易所、SZSE=深圳证券交易所、NIB=银行间市场、BSE=北京证券交易所、COMPANY=主体、OTC=场外市场、
     * HKEX=香港交易所、QDII=其他 QDII 市场、JWCW=JWCW 市场、UNKNOWN=未知、OTHER=其他
     */
    private List<String> marketCodes;

    /**
     * 是否特征多选（勾选即筛「是」，多选 AND）
     *
     * guarant=担保、inright=含权、repurchase=回售、redemption=赎回、yx=永续、private=私募、abs=ABS、cj=次级、stdCredit=标准信用债
     */
    private List<String> bondYesFlags;

    /**
     * 来源池 ID 列表（必选至少一个；须在白名单内）
     * 白名单 pool_code：crmw_root、credit_bond_level_1~3、convertible_bond_core、convertible_bond_focus
     */
    private List<Long> sourcePoolIds;

    /** 本次勾选的 CRMW 来源池 ID，由后端解析 */
    @JsonIgnore
    private Long crmwSourcePoolId;

    /** 主体全称（沿用模糊匹配 issuer、issuer_code） */
    private String issuer;

}
